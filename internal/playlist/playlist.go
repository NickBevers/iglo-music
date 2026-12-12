// Package playlist keeps playlists as .m3u8 files on the share, next to the
// songs. Any player can read them, and they outlive this program.
package playlist

import (
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"math"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"
	"unicode"
	"unicode/utf8"

	"github.com/NickBevers/iglo-music/api"
	"github.com/NickBevers/iglo-music/internal/library"
)

const ext = ".m3u8"

var (
	ErrNotFound = errors.New("no playlist of that name")
	ErrExists   = errors.New("a playlist of that name exists")
	ErrVersion  = errors.New("the playlist version changed")
)

// Store is the folder of the playlists, and the library they point into.
type Store struct {
	Dir       string
	Library   string
	StateFile string
	Logf      func(string, ...any)

	mu              sync.RWMutex
	snapshotNumber  atomic.Uint64
	idsMu           sync.Mutex
	appliedSnapshot uint64
	ids             map[string]identity
	dirty           bool
	saveFailed      bool
}

// File is a snapshot of a playlist.
type File struct {
	Name    string
	ID      string
	Version string
	Entries []Entry
}

// Entry is one playlist line. Path is relative to the library and is empty
// for a line outside it. The original line and its EXTINF travel together.
type Entry struct {
	Path string
	line string
	info string
}

// Unavailable gives the metadata of a line whose song is absent.
func (e Entry) Unavailable(position int) api.UnavailableTrack {
	title := strings.TrimSuffix(filepath.Base(e.Path), filepath.Ext(e.Path))
	t := api.UnavailableTrack{Position: position, ID: library.TrackID(e.Path), Title: title}
	if e.info != "" {
		value := strings.TrimPrefix(strings.TrimSpace(e.info), "#EXTINF:")
		if duration, label, ok := strings.Cut(value, ","); ok {
			if artist, title, ok := strings.Cut(label, " - "); ok {
				t.Artist, t.Title = strings.TrimSpace(artist), strings.TrimSpace(title)
			} else {
				t.Title = strings.TrimSpace(label)
			}
			if d, err := strconv.ParseFloat(strings.TrimSpace(duration), 64); err == nil && !math.IsNaN(d) && !math.IsInf(d, 0) {
				t.Duration = d
			}
		}
	}
	return t
}

// ValidName checks a playlist name: 1 to 100 characters on one line, no
// slashes, and not starting with a dot.
func ValidName(name string) error {
	switch {
	case strings.TrimSpace(name) != name || name == "":
		return errors.New("a playlist name can't be empty or start or end with a space")
	case utf8.RuneCountInString(name) > 100:
		return errors.New("a playlist name has at most 100 characters")
	case strings.HasPrefix(name, "."):
		return errors.New("a playlist name can't start with a dot")
	case strings.ContainsAny(name, `/\`):
		return errors.New("a playlist name can't have a slash")
	case strings.ContainsFunc(name, unicode.IsControl):
		return errors.New("a playlist name is one line of text")
	}
	return nil
}

// List reads the playlists and checks for renames made on the share.
func (s *Store) List() ([]File, error) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	files, err := s.list()
	if files != nil {
		s.idsMu.Lock()
		defer s.idsMu.Unlock()
		s.saveIDs()
	}
	return files, err
}

type folderSnapshot struct {
	number  uint64
	files   []File
	present map[string]bool
}

func (s *Store) list() ([]File, error) {
	for {
		snapshot, err := s.readAll()
		if err != nil || snapshot.files == nil {
			return nil, err
		}
		if s.applySnapshot(snapshot) {
			return snapshot.files, nil
		}
	}
}

func (s *Store) readAll() (folderSnapshot, error) {
	snapshot := folderSnapshot{number: s.snapshotNumber.Add(1)}
	entries, err := os.ReadDir(s.Dir)
	if errors.Is(err, fs.ErrNotExist) {
		return snapshot, nil
	}
	if err != nil {
		return snapshot, err
	}
	snapshot.files = make([]File, 0, len(entries))
	snapshot.present = make(map[string]bool, len(entries))
	for _, e := range entries {
		name, ok := strings.CutSuffix(e.Name(), ext)
		if !ok || !e.Type().IsRegular() || ValidName(name) != nil {
			continue
		}
		snapshot.present[name] = true
		if file, err := s.read(name); err == nil {
			snapshot.files = append(snapshot.files, file)
		}
	}
	return snapshot, nil
}

func (s *Store) applySnapshot(snapshot folderSnapshot) bool {
	s.idsMu.Lock()
	defer s.idsMu.Unlock()
	if snapshot.number <= s.appliedSnapshot {
		return false
	}
	s.reconcile(snapshot.files, snapshot.present)
	s.appliedSnapshot = snapshot.number
	return true
}

// Read reads one playlist.
func (s *Store) Read(name string) (File, error) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	file, err := s.readIdentified(name)
	if err == nil {
		s.idsMu.Lock()
		defer s.idsMu.Unlock()
		s.saveIDs()
	}
	return file, err
}

func (s *Store) readIdentified(name string) (File, error) {
	file, err := s.read(name)
	if err != nil {
		return File{}, err
	}
	s.idsMu.Lock()
	s.loadIDs()
	if _, ok := s.ids[name]; ok || len(s.ids) == 0 {
		defer s.idsMu.Unlock()
		return s.identify(file), nil
	}
	s.idsMu.Unlock()

	// Check for a hand rename when the new name is opened directly.
	if files, err := s.list(); err == nil {
		for _, current := range files {
			if current.Name == name {
				return current, nil
			}
		}
	}
	s.idsMu.Lock()
	defer s.idsMu.Unlock()
	return s.identify(file), nil
}

func (s *Store) read(name string) (File, error) {
	if err := ValidName(name); err != nil {
		return File{}, err
	}
	data, err := s.readBytes(name)
	if err != nil {
		return File{}, err
	}
	return s.parse(name, data), nil
}

func (s *Store) readBytes(name string) ([]byte, error) {
	root, err := os.OpenRoot(s.Dir)
	if errors.Is(err, fs.ErrNotExist) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	defer root.Close()
	info, err := root.Lstat(name + ext)
	if errors.Is(err, fs.ErrNotExist) || (err == nil && !info.Mode().IsRegular()) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	f, err := root.Open(name + ext)
	if errors.Is(err, fs.ErrNotExist) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	defer f.Close()
	return io.ReadAll(f)
}

func (s *Store) parse(name string, data []byte) File {
	sum := sha256.Sum256(data)
	file := File{Name: name, Version: hex.EncodeToString(sum[:8])}
	var info string
	for raw := range strings.Lines(strings.TrimPrefix(string(data), "\ufeff")) {
		raw = strings.TrimRight(raw, "\r\n")
		line := strings.TrimSpace(raw)
		switch {
		case strings.HasPrefix(line, "#EXTINF:"):
			info = raw
		case line != "" && !strings.HasPrefix(line, "#"):
			file.Entries = append(file.Entries, Entry{Path: s.inLibrary(line), line: raw, info: info})
			info = ""
		}
	}
	return file
}

func (s *Store) inLibrary(line string) string {
	if strings.Contains(line, "://") {
		return ""
	}
	target := filepath.FromSlash(line)
	if !filepath.IsAbs(target) {
		target = filepath.Join(s.Dir, target)
	}
	rel, err := filepath.Rel(s.Library, target)
	if err != nil || !filepath.IsLocal(rel) || rel == "." {
		return ""
	}
	return filepath.ToSlash(rel)
}

// TrackEntry makes a playlist line for a track from the index.
func (s *Store) TrackEntry(track api.Track) (Entry, error) {
	if !filepath.IsLocal(filepath.FromSlash(track.Path)) || strings.ContainsAny(track.Path, "\r\n") {
		return Entry{}, errors.New("the track is outside the library")
	}
	rel, err := filepath.Rel(s.Dir, filepath.Join(s.Library, filepath.FromSlash(track.Path)))
	if err != nil {
		return Entry{}, err
	}
	return Entry{
		Path: track.Path,
		line: filepath.ToSlash(rel),
		info: fmt.Sprintf("#EXTINF:%d,%s - %s", int(track.Duration+0.5), oneLine(track.Artist), oneLine(track.Title)),
	}, nil
}

// Create makes an empty playlist.
func (s *Store) Create(name string) (File, error) {
	if err := ValidName(name); err != nil {
		return File{}, err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	path := filepath.Join(s.Dir, name+ext)
	if _, err := os.Lstat(path); err == nil {
		return File{}, ErrExists
	} else if !errors.Is(err, fs.ErrNotExist) {
		return File{}, err
	}
	if err := os.MkdirAll(s.Dir, 0o775); err != nil {
		return File{}, err
	}
	data := []byte("#EXTM3U\n")
	if err := library.WriteFileAtomic(path, data, 0o664); err != nil {
		return File{}, err
	}
	s.idsMu.Lock()
	defer s.idsMu.Unlock()
	file := s.identify(s.parse(name, data))
	s.saveIDs()
	return file, nil
}

// Update edits a playlist using the entries read under the write lock.
func (s *Store) Update(name, match string, edit func([]Entry) ([]Entry, error)) (File, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	file, err := s.check(name, match)
	if err != nil {
		return file, err
	}
	entries, err := edit(file.Entries)
	if err != nil {
		return File{}, err
	}
	var b strings.Builder
	b.WriteString("#EXTM3U\n")
	for _, e := range entries {
		if e.info != "" {
			b.WriteString(e.info + "\n")
		}
		b.WriteString(e.line + "\n")
	}
	data := []byte(b.String())
	next := s.parse(name, data)
	if next.Version != file.Version {
		if err := library.WriteFileAtomic(filepath.Join(s.Dir, name+ext), data, 0o664); err != nil {
			return File{}, err
		}
	}
	s.idsMu.Lock()
	defer s.idsMu.Unlock()
	next = s.identify(next)
	s.saveIDs()
	return next, nil
}

// Rename gives a playlist another name and keeps its ID.
func (s *Store) Rename(from, to, match string) (File, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	file, err := s.check(from, match)
	if err != nil {
		return file, err
	}
	if err := ValidName(to); err != nil {
		return File{}, err
	}
	s.idsMu.Lock()
	defer s.idsMu.Unlock()
	if from != to {
		src, dst := filepath.Join(s.Dir, from+ext), filepath.Join(s.Dir, to+ext)
		if target, err := os.Lstat(dst); err == nil {
			// A case change can refer to the same file on some shares.
			source, err := os.Lstat(src)
			if err != nil || !strings.EqualFold(from, to) || !os.SameFile(source, target) {
				return File{}, ErrExists
			}
		} else if !errors.Is(err, fs.ErrNotExist) {
			return File{}, err
		}
		if err := os.Rename(src, dst); err != nil {
			return File{}, err
		}
		id := s.ids[from]
		id.Name = to
		delete(s.ids, from)
		s.ids[to] = id
		s.dirty = true
		file.Name = to
	}
	s.saveIDs()
	return file, nil
}

// Delete removes a playlist. The songs stay.
func (s *Store) Delete(name, match string) (File, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	file, err := s.check(name, match)
	if err != nil {
		return file, err
	}
	if err := os.Remove(filepath.Join(s.Dir, name+ext)); err != nil {
		return File{}, err
	}
	s.idsMu.Lock()
	defer s.idsMu.Unlock()
	s.markAbsent(name, time.Now().UnixNano())
	s.pruneAbsent()
	s.saveIDs()
	return file, nil
}

func (s *Store) check(name, match string) (File, error) {
	file, err := s.readIdentified(name)
	if err != nil {
		return File{}, err
	}
	if !matchesVersion(match, file.Version) {
		return file, ErrVersion
	}
	return file, nil
}

func oneLine(s string) string {
	return strings.Join(strings.FieldsFunc(s, func(r rune) bool { return r == '\n' || r == '\r' }), " ")
}
