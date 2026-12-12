// Package library indexes a folder of songs. The files on the share are the
// truth: the index lives in memory, and a cache file only saves reading every
// file again after a restart.
package library

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"sync/atomic"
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
	// CacheFile keeps what the last scan read, by path, size and time.
	CacheFile string
	Probe     Prober
	// Analyze measures the tempo of songs without a BPM tag, once. Nil
	// leaves it out.
	Analyze Analyzer
	Logf    func(format string, args ...any)

	index        atomic.Pointer[Index]
	scan         sync.Mutex // one scan at a time
	scanning     atomic.Bool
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
}

type cacheFile struct {
	Version int                    `json:"version"`
	Files   map[string]*cacheEntry `json:"files"`
}

const cacheVersion = 1

// New makes a library with the index of its cache, so it answers at once
// after a restart. Scan brings it up to date.
func New(root, cacheFile string, probe Prober, analyze Analyzer, logf func(string, ...any)) *Library {
	l := &Library{Root: root, CacheFile: cacheFile, Probe: probe, Analyze: analyze, Logf: logf}
	x := l.readCache().index()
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
	l.scanning.Store(true)
	defer l.scanning.Store(false)
	start := time.Now()
	err := l.doScan(ctx)
	l.mu.Lock()
	l.scanned = time.Now()
	l.lastErr = ""
	if err != nil {
		l.lastErr = err.Error()
	}
	l.mu.Unlock()
	if err == nil {
		l.logf("scanned %d tracks in %s", len(l.Index().tracks), time.Since(start).Round(time.Millisecond))
	}
	return err
}

func (l *Library) doScan(ctx context.Context) error {
	if info, err := os.Stat(l.Root); err != nil || !info.IsDir() {
		return fmt.Errorf("the library folder %s is not there", l.Root)
	}
	old := l.readCache()
	next := cacheFile{Version: cacheVersion, Files: map[string]*cacheEntry{}}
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
		if d.IsDir() || !d.Type().IsRegular() || !slices.Contains(Extensions, strings.ToLower(filepath.Ext(path))) {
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
		if was := old.Files[rel]; was != nil && was.Size == entry.Size && was.ModTime == entry.ModTime {
			entry.Meta = was.Meta
			// A song from before tempos were measured gets only that.
			if l.Analyze != nil && entry.Meta.Audio && !entry.Meta.Analyzed {
				todo = append(todo, job{path: rel})
			}
		} else {
			todo = append(todo, job{path: rel, probe: true})
		}
		next.Files[rel] = entry
		return nil
	})
	if err != nil {
		return err
	}
	l.probeAll(ctx, todo, next.Files)
	if ctx.Err() != nil {
		return ctx.Err()
	}
	x := next.index()
	previous := l.Index()
	moves := updateMoves(l.moves, previous, x)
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
	var moveErr, missingErr, cacheErr error
	if l.movesDirty {
		moveErr = l.writeMoves()
		l.movesDirty = moveErr != nil
	}
	if l.missingDirty {
		missingErr = l.writeMissing()
		l.missingDirty = missingErr != nil
	}
	if len(todo) > 0 || len(next.Files) != len(old.Files) {
		cacheErr = l.writeCache(next)
	}
	return errors.Join(moveErr, missingErr, cacheErr)
}

func (c cacheFile) index() *Index {
	tracks := make([]api.Track, 0, len(c.Files))
	for path, entry := range c.Files {
		if entry.Meta.Audio {
			track := TrackFor(path, entry.Meta)
			track.Size = entry.Size
			tracks = append(tracks, track)
		}
	}
	return build(tracks, c.Files)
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
	if err := json.Unmarshal(data, &c); err != nil || c.Version != cacheVersion || c.Files == nil {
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

// WriteFileAtomic writes a file through a temporary file in the same folder
// and a rename, so a reader never sees half of it.
func WriteFileAtomic(path string, data []byte, perm os.FileMode) error {
	tmp, err := os.CreateTemp(filepath.Dir(path), "."+filepath.Base(path)+".*")
	if err != nil {
		return err
	}
	defer os.Remove(tmp.Name())
	if _, err := tmp.Write(data); err != nil {
		tmp.Close()
		return err
	}
	if err := tmp.Chmod(perm); err != nil {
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
