// Package playlist keeps playlists as .m3u8 files on the share, next to the
// songs. Any player can read them, and they outlive this program.
//
// A line points at a song relative to the playlist file, like
// ../audio/abc.m4a. Lines that point outside the library, or at no file, are
// kept when the playlist is read, so a song that comes back plays again.
package playlist

import (
	"bufio"
	"bytes"
	"errors"
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"unicode"
	"unicode/utf8"

	"github.com/NickBevers/iglo-music/internal/library"
)

const ext = ".m3u8"

// ErrNotFound is a playlist that is not there.
var ErrNotFound = errors.New("no playlist of that name")

// ErrExists is a playlist name that is taken.
var ErrExists = errors.New("a playlist of that name exists")

// Store is the folder of the playlists, and the library they point into.
type Store struct {
	Dir     string
	Library string
	mu      sync.Mutex // one write at a time
}

// Entry is one song of a playlist, as a path relative to the library. Path
// is empty for a line outside the library; Line keeps it.
type Entry struct {
	Path string
	Line string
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

func (s *Store) path(name string) (string, error) {
	if err := ValidName(name); err != nil {
		return "", err
	}
	return filepath.Join(s.Dir, name+ext), nil
}

// Names are the playlists, by name.
func (s *Store) Names() ([]string, error) {
	entries, err := os.ReadDir(s.Dir)
	if errors.Is(err, fs.ErrNotExist) {
		return []string{}, nil
	}
	if err != nil {
		return nil, err
	}
	names := []string{}
	for _, e := range entries {
		name, ok := strings.CutSuffix(e.Name(), ext)
		if ok && e.Type().IsRegular() && ValidName(name) == nil {
			names = append(names, name)
		}
	}
	slices.SortFunc(names, func(a, b string) int { return strings.Compare(strings.ToLower(a), strings.ToLower(b)) })
	return names, nil
}

// Read reads a playlist.
func (s *Store) Read(name string) ([]Entry, error) {
	path, err := s.path(name)
	if err != nil {
		return nil, err
	}
	data, err := os.ReadFile(path)
	if errors.Is(err, fs.ErrNotExist) {
		return nil, ErrNotFound
	}
	if err != nil {
		return nil, err
	}
	var entries []Entry
	scanner := bufio.NewScanner(bytes.NewReader(data))
	scanner.Buffer(make([]byte, 0, 4096), 64*1024)
	for scanner.Scan() {
		line := strings.TrimSpace(strings.TrimPrefix(scanner.Text(), "\ufeff"))
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		entries = append(entries, Entry{Path: s.inLibrary(line), Line: line})
	}
	return entries, scanner.Err()
}

// inLibrary is the path of a playlist line relative to the library, or empty
// when it points outside it.
func (s *Store) inLibrary(line string) string {
	if strings.Contains(line, "://") {
		return ""
	}
	target := filepath.FromSlash(line)
	if !filepath.IsAbs(target) {
		target = filepath.Join(s.Dir, target)
	}
	rel, err := filepath.Rel(s.Library, target)
	if err != nil || !filepath.IsLocal(rel) {
		return ""
	}
	return filepath.ToSlash(rel)
}

// Song is what Write needs of a track: where it is and what to show.
type Song struct {
	Path     string
	Artist   string
	Title    string
	Duration float64
}

// Create makes an empty playlist.
func (s *Store) Create(name string) error {
	path, err := s.path(name)
	if err != nil {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if _, err := os.Stat(path); err == nil {
		return ErrExists
	}
	return s.write(path, nil, nil)
}

// Write replaces the songs of a playlist that exists. kept are lines from
// outside the library to keep at the end, from Read.
func (s *Store) Write(name string, songs []Song, kept []string) error {
	path, err := s.path(name)
	if err != nil {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if _, err := os.Stat(path); errors.Is(err, fs.ErrNotExist) {
		return ErrNotFound
	}
	return s.write(path, songs, kept)
}

func (s *Store) write(path string, songs []Song, kept []string) error {
	var b strings.Builder
	b.WriteString("#EXTM3U\n")
	for _, song := range songs {
		if !filepath.IsLocal(filepath.FromSlash(song.Path)) {
			return fmt.Errorf("%q is outside the library", song.Path)
		}
		rel, err := filepath.Rel(s.Dir, filepath.Join(s.Library, filepath.FromSlash(song.Path)))
		if err != nil {
			return err
		}
		fmt.Fprintf(&b, "#EXTINF:%d,%s - %s\n%s\n", int(song.Duration+0.5), oneLine(song.Artist), oneLine(song.Title), filepath.ToSlash(rel))
	}
	for _, line := range kept {
		if line = oneLine(line); line != "" {
			b.WriteString(line + "\n")
		}
	}
	if err := os.MkdirAll(s.Dir, 0o775); err != nil {
		return err
	}
	return library.WriteFileAtomic(path, []byte(b.String()), 0o664)
}

// Rename gives a playlist another name.
func (s *Store) Rename(from, to string) error {
	src, err := s.path(from)
	if err != nil {
		return err
	}
	dst, err := s.path(to)
	if err != nil {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if _, err := os.Stat(src); errors.Is(err, fs.ErrNotExist) {
		return ErrNotFound
	}
	// A name that only changes case is the same file on some shares.
	if _, err := os.Stat(dst); err == nil && !strings.EqualFold(from, to) {
		return ErrExists
	}
	return os.Rename(src, dst)
}

// Delete removes a playlist. The songs stay.
func (s *Store) Delete(name string) error {
	path, err := s.path(name)
	if err != nil {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if err := os.Remove(path); errors.Is(err, fs.ErrNotExist) {
		return ErrNotFound
	} else {
		return err
	}
}

func oneLine(s string) string {
	return strings.Join(strings.FieldsFunc(s, func(r rune) bool { return r == '\n' || r == '\r' }), " ")
}
