// Package library indexes a folder of songs. The files on the share are the
// truth for which songs are present. The index lives in memory. The cache
// keeps track metadata and dates across restarts.
package library

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"maps"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"

	"github.com/NickBevers/iglo-music/api"
)

// Extensions are the files a scan reads. The Iglo-OS music worker writes
// .m4a, .opus, .mp3, .flac, .ogg and .wav.
var Extensions = []string{".m4a", ".mp4", ".aac", ".opus", ".ogg", ".oga", ".mp3", ".flac", ".wav", ".wma", ".aiff", ".aif"}

// probeWorkers is how many files are read at once. Two keep a scan from
// taking the container.
const probeWorkers = 2

// Library is the index of the songs under Root.
type Library struct {
	Root string
	// CacheFile keeps track metadata and dates from the last scan.
	CacheFile string
	Probe     Prober
	// Analyze measures the tempo of songs without a BPM tag, once. Nil
	// leaves it out.
	Analyze Analyzer
	Logf    func(format string, args ...any)

	index        atomic.Pointer[Index]
	scan         sync.Mutex // one scan at a time
	scanning     atomic.Bool
	now          func() time.Time
	pendingCache *cacheFile
	moves        []trackMove
	movesDirty   bool
	missing      []missingTrack
	missingDirty bool
	mu           sync.Mutex
	scanned      time.Time
	lastErr      string
}

// cacheEntry is one file of the cache.
type cacheEntry struct {
	Size    int64 `json:"size"`
	ModTime int64 `json:"mod"`
	Meta    Meta  `json:"meta"`
	Added   int64 `json:"added,omitempty"`
}

type cacheFile struct {
	Version int                    `json:"version"`
	Files   map[string]*cacheEntry `json:"files"`
	Covers  folderCovers           `json:"covers,omitempty"`
	legacy  bool
}

const cacheVersion = 1

// New makes a library with the index of its cache, so it answers at once
// after a restart. Scan brings it up to date.
func New(root, cacheFile string, probe Prober, analyze Analyzer, logf func(string, ...any)) *Library {
	l := &Library{Root: root, CacheFile: cacheFile, Probe: probe, Analyze: analyze, Logf: logf}
	x, _ := l.readCache().index(nil, 0)
	l.moves = l.readMoves()
	x.setMoves(l.moves)
	l.missing = l.readMissing()
	x.setMissing(l.missing)
	l.index.Store(x)
	return l
}

// Index is the index now. It never changes; a scan replaces it.
func (l *Library) Index() *Index { return l.index.Load() }

// Status counts the library and says how the last scan went.
func (l *Library) Status() api.Status {
	tracks, albums, artists, genres := l.Index().counts()
	l.mu.Lock()
	defer l.mu.Unlock()
	s := api.Status{Tracks: tracks, Albums: albums, Artists: artists, Genres: genres, Scanning: l.scanning.Load(), Error: l.lastErr}
	if !l.scanned.IsZero() {
		s.Scanned = l.scanned.UTC().Format(time.RFC3339)
	}
	return s
}

// File is the full path of a track, checked to be inside the library.
func (l *Library) File(t api.Track) (string, error) {
	if !filepath.IsLocal(t.Path) {
		return "", fmt.Errorf("%q is outside the library", t.Path)
	}
	return filepath.Join(l.Root, t.Path), nil
}

// Scan reads the folder again. Files whose size and time didn't change keep
// what the cache has; only new and changed files are probed.
func (l *Library) Scan(ctx context.Context) error {
	l.scan.Lock()
	defer l.scan.Unlock()
	return l.scanLocked(ctx, "", Meta{})
}

func (l *Library) scanLocked(ctx context.Context, uploaded string, meta Meta) error {
	l.scanning.Store(true)
	defer l.scanning.Store(false)
	start := time.Now()
	scanTime := start
	if l.now != nil {
		scanTime = l.now()
	}
	retryingCache := l.pendingCache != nil
	scanErr, cacheErr := l.doScan(ctx, scanTime.Unix(), uploaded, meta)
	err := errors.Join(scanErr, cacheErr)
	l.mu.Lock()
	l.scanned = scanTime
	l.lastErr = ""
	if err != nil {
		l.lastErr = err.Error()
	}
	l.mu.Unlock()
	if err == nil {
		l.logf("scanned %d tracks in %s", len(l.Index().tracks), time.Since(start).Round(time.Millisecond))
	} else if ctx.Err() == nil {
		if scanErr != nil {
			l.logf("scan: %v", scanErr)
		}
		if cacheErr != nil && !retryingCache {
			l.logf("scan: could not write the library cache: %v", cacheErr)
		}
	}
	return err
}

func (l *Library) doScan(ctx context.Context, scanDate int64, uploaded string, meta Meta) (scanErr, cacheErr error) {
	if info, err := os.Stat(l.Root); err != nil || !info.IsDir() {
		return fmt.Errorf("the library folder %s is not there", l.Root), nil
	}
	var old cacheFile
	if l.pendingCache != nil {
		old = *l.pendingCache
	} else {
		old = l.readCache()
	}
	next := cacheFile{Covers: folderCovers{}, Version: cacheVersion, Files: map[string]*cacheEntry{}}
	var todo []job
	err := filepath.WalkDir(l.Root, func(path string, d fs.DirEntry, err error) error {
		if err != nil {
			l.logf("skipping %s: %v", path, err)
			return nil
		}
		if ctx.Err() != nil {
			return ctx.Err()
		}
		// Hidden files are skipped: the music worker publishes through a
		// hidden temporary file, and a half-written song is no song.
		if strings.HasPrefix(d.Name(), ".") && path != l.Root {
			if d.IsDir() {
				return filepath.SkipDir
			}
			return nil
		}
		if d.IsDir() || !d.Type().IsRegular() {
			return nil
		}
		if !slices.Contains(Extensions, strings.ToLower(filepath.Ext(path))) {
			next.Covers.consider(l.Root, path, d)
			return nil
		}
		info, err := d.Info()
		if err != nil {
			return nil
		}
		rel, err := filepath.Rel(l.Root, path)
		if err != nil {
			return nil
		}
		rel = filepath.ToSlash(rel)
		entry := &cacheEntry{Size: info.Size(), ModTime: info.ModTime().UnixNano()}
		was := old.Files[rel]
		switch {
		case rel == uploaded:
			entry.Meta = meta
		case was != nil && was.Size == entry.Size && was.ModTime == entry.ModTime:
			entry.Meta = was.Meta
		default:
			todo = append(todo, job{path: rel, probe: true})
		}
		if l.Analyze != nil && entry.Meta.Audio && !entry.Meta.Analyzed {
			todo = append(todo, job{path: rel})
		}
		next.Files[rel] = entry
		return nil
	})
	if err != nil {
		return err, nil
	}
	l.probeAll(ctx, todo, next.Files)
	if ctx.Err() != nil {
		return ctx.Err(), nil
	}
	previous := l.Index()
	cacheChanged := uploaded != "" || old.legacy || !maps.Equal(next.Covers, old.Covers) || len(todo) > 0 || len(next.Files) != len(old.Files)
	for path, entry := range next.Files {
		was := old.Files[path]
		if was != nil {
			entry.Added = was.Added
		}
		if entry.Added != 0 || !entry.Meta.Audio {
			continue
		}
		if missing := previous.missing[path]; missing != nil {
			entry.Added = missing.Added
		}
		if entry.Added == 0 {
			if was != nil {
				entry.Added = entry.backfillAdded(scanDate)
			} else if track, ok := previous.TrackAt(path); ok {
				entry.Added = parseAdded(track.Added)
			}
		}
		if entry.Added == 0 {
			entry.Added = scanDate
		}
		cacheChanged = true
	}
	x, matched := next.index(previous, scanDate)
	if !cacheChanged {
		for _, path := range matched {
			if was := old.Files[path]; was == nil || was.Added != next.Files[path].Added {
				cacheChanged = true
				break
			}
		}
	}
	moves := updateMoves(l.moves, previous, x, matched)
	if slices.Equal(l.moves, moves) {
		x.moves = previous.moves
	} else {
		l.moves = moves
		l.movesDirty = true
		x.setMoves(moves)
	}
	missing := updateMissing(l.missing, previous, x)
	if slices.Equal(l.missing, missing) {
		x.missing = previous.missing
	} else {
		l.missing = missing
		l.missingDirty = true
		x.setMissing(missing)
	}
	l.index.Store(x)
	var moveErr, missingErr error
	if l.movesDirty {
		moveErr = l.writeMoves()
		l.movesDirty = moveErr != nil
	}
	if l.missingDirty {
		missingErr = l.writeMissing()
		l.missingDirty = missingErr != nil
	}
	if cacheChanged || l.pendingCache != nil {
		cacheErr = l.writeCache(next)
		l.pendingCache = nil
		if cacheErr != nil {
			l.pendingCache = &next
		}
	}
	return errors.Join(moveErr, missingErr), cacheErr
}

func (entry *cacheEntry) backfillAdded(scanDate int64) int64 {
	const year2000 = 946684800
	modified := time.Unix(0, entry.ModTime).Unix()
	if modified < year2000 {
		return scanDate
	}
	return min(modified, scanDate)
}

func parseAdded(value string) int64 {
	date, err := time.Parse(time.RFC3339, value)
	if err != nil {
		return 0
	}
	return date.Unix()
}

func (c cacheFile) index(previous *Index, scanDate int64) (*Index, map[string]string) {
	tracks := make([]api.Track, 0, len(c.Files))
	for path, entry := range c.Files {
		if entry.Meta.Audio {
			track := TrackFor(path, entry.Meta)
			track.Size = entry.Size
			tracks = append(tracks, track)
		}
	}
	x := build(tracks, c.Files)
	x.setFolderCovers(c.Covers)
	var matched map[string]string
	if previous != nil {
		matched = matchMoves(previous, x)
		for from, to := range matched {
			source, _ := previous.TrackAt(from)
			entry := c.Files[to]
			entry.Added = parseAdded(source.Added)
			if entry.Added == 0 {
				entry.Added = entry.backfillAdded(scanDate)
			}
		}
	}
	for id, track := range x.tracks {
		if added := c.Files[track.Path].Added; added != 0 {
			track.Added = time.Unix(added, 0).UTC().Format(time.RFC3339)
			x.tracks[id] = track
		}
	}
	return x, matched
}

// job is a file to read: its tags and its tempo, or only its tempo.
type job struct {
	path  string
	probe bool
}

// probeAll reads the files of todo into files, a few at a time. A file that
// can't be read stays out of the index until it changes. A tempo that can't
// be measured stays 0, and is not tried again until the file changes.
func (l *Library) probeAll(ctx context.Context, todo []job, files map[string]*cacheEntry) {
	work := make(chan job)
	var wg sync.WaitGroup
	for range probeWorkers {
		wg.Go(func() {
			for j := range work {
				path := filepath.Join(l.Root, filepath.FromSlash(j.path))
				// Each worker writes only its own entry, made before the walk.
				entry := files[j.path]
				if j.probe {
					meta, err := l.Probe(ctx, path)
					if err != nil && ctx.Err() == nil {
						l.logf("can't read %s: %v", j.path, err)
					}
					entry.Meta = meta
				}
				if l.Analyze == nil || !entry.Meta.Audio || entry.Meta.Analyzed {
					continue
				}
				bpm, err := l.Analyze(ctx, path, entry.Meta.Duration)
				if ctx.Err() != nil {
					continue
				}
				if err != nil {
					l.logf("can't measure the tempo of %s: %v", j.path, err)
				}
				entry.Meta.BPM, entry.Meta.Analyzed = bpm, true
			}
		})
	}
	for _, j := range todo {
		if ctx.Err() != nil {
			break
		}
		work <- j
	}
	close(work)
	wg.Wait()
}

func (l *Library) readCache() cacheFile {
	empty := cacheFile{Version: cacheVersion, Files: map[string]*cacheEntry{}}
	if l.CacheFile == "" {
		return empty
	}
	data, err := os.ReadFile(l.CacheFile)
	if err != nil {
		if !errors.Is(err, fs.ErrNotExist) {
			l.logf("reading the cache: %v", err)
		}
		return empty
	}
	var c cacheFile
	if err := json.Unmarshal(data, &c); err != nil {
		c = readStringDates(data)
	}
	if c.Version != cacheVersion || c.Files == nil {
		l.logf("the cache is old or broken; the next scan reads every file")
		return empty
	}
	for path, entry := range c.Files {
		if entry == nil || !filepath.IsLocal(path) {
			delete(c.Files, path)
		}
	}
	return c
}

// readStringDates loads caches that stored the added date as text.
func readStringDates(data []byte) cacheFile {
	var legacy struct {
		Version int
		Files   map[string]*struct {
			cacheEntry
			Added string `json:"added"`
		}
	}
	if err := json.Unmarshal(data, &legacy); err != nil || legacy.Files == nil {
		return cacheFile{}
	}
	c := cacheFile{Version: legacy.Version, Files: make(map[string]*cacheEntry, len(legacy.Files)), legacy: true}
	for path, entry := range legacy.Files {
		if entry != nil {
			entry.cacheEntry.Added = parseAdded(entry.Added)
			c.Files[path] = &entry.cacheEntry
		}
	}
	return c
}

func (l *Library) writeCache(c cacheFile) error {
	if l.CacheFile == "" {
		return nil
	}
	data, err := json.Marshal(c)
	if err != nil {
		return err
	}
	return WriteFileAtomic(l.CacheFile, data, 0o600)
}

func (l *Library) logf(format string, args ...any) {
	if l.Logf != nil {
		l.Logf(format, args...)
	}
}

var chmodTemp = (*os.File).Chmod

func setTempMode(tmp *os.File, perm os.FileMode) error {
	err := chmodTemp(tmp, perm)
	if err != nil && !errors.Is(err, fs.ErrPermission) && !errors.Is(err, syscall.ENOTSUP) {
		return err
	}
	// CIFS can reject chmod when the mount already supplies the mode.
	// Always check private files before writing, even if chmod reports success.
	if err == nil && perm != 0o600 {
		return nil
	}
	info, statErr := tmp.Stat()
	if statErr != nil {
		return statErr
	}
	if info.Mode().Perm() != perm {
		if err != nil {
			return err
		}
		return fmt.Errorf("chmod %s: got %04o, want %04o: %w", tmp.Name(), info.Mode().Perm(), perm, fs.ErrPermission)
	}
	return nil
}

// WriteFileAtomic writes a file through a temporary file in the same folder
// and a rename, so a reader never sees half of it.
func WriteFileAtomic(path string, data []byte, perm os.FileMode) error {
	tmp, err := os.CreateTemp(filepath.Dir(path), "."+filepath.Base(path)+".*")
	if err != nil {
		return err
	}
	defer os.Remove(tmp.Name())
	if err := setTempMode(tmp, perm); err != nil {
		tmp.Close()
		return err
	}
	if _, err := tmp.Write(data); err != nil {
		tmp.Close()
		return err
	}
	if err := tmp.Sync(); err != nil {
		tmp.Close()
		return err
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	return os.Rename(tmp.Name(), path)
}
