package library

import (
	"context"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestScanBackfillsCachedAddedDate(t *testing.T) {
	root, data := t.TempDir(), t.TempDir()
	cache := filepath.Join(data, "library.json")
	path := filepath.Join(root, "cached.mp3")
	modified := time.Date(2020, 3, 4, 5, 6, 7, 0, time.UTC)
	now := time.Date(2026, 1, 2, 12, 4, 5, 0, time.FixedZone("test", 3600))
	write(t, path)
	if err := os.Chtimes(path, modified, modified); err != nil {
		t.Fatal(err)
	}
	info, err := os.Stat(path)
	if err != nil {
		t.Fatal(err)
	}
	meta := Meta{Title: "Cached song", Artist: "Artist", Audio: true}
	lib := New(root, cache, nil, nil, t.Logf)
	if err := lib.writeCache(cacheFile{Version: cacheVersion, Files: map[string]*cacheEntry{
		"cached.mp3": {Size: info.Size(), ModTime: info.ModTime().UnixNano(), Meta: meta},
	}}); err != nil {
		t.Fatal(err)
	}
	lib = New(root, cache, nil, nil, t.Logf)
	lib.now = func() time.Time { return now }
	checkAdded(t, lib, "cached.mp3", "")
	scanAddedTest(t, lib)
	checkAdded(t, lib, "cached.mp3", "2020-03-04T05:06:07Z")

	probe := func(context.Context, string) (Meta, error) { return meta, nil }
	lib = New(root, cache, probe, nil, t.Logf)
	lib.now = func() time.Time { return now }
	checkAdded(t, lib, "cached.mp3", "2020-03-04T05:06:07Z")
	if err := os.Chtimes(path, now, now); err != nil {
		t.Fatal(err)
	}
	write(t, filepath.Join(root, "new.mp3"))
	scanAddedTest(t, lib)
	checkAdded(t, lib, "cached.mp3", "2020-03-04T05:06:07Z")
	checkAdded(t, lib, "new.mp3", "2026-01-02T11:04:05Z")
}

func TestScanKeepsAddedDateThroughMovesAndTagEdits(t *testing.T) {
	root, data := t.TempDir(), t.TempDir()
	cache := filepath.Join(data, "library.json")
	title := "Song"
	probe := func(context.Context, string) (Meta, error) {
		return Meta{Title: title, Artist: "Artist", Audio: true}, nil
	}
	lib := New(root, cache, probe, nil, t.Logf)
	now := time.Date(2026, 1, 2, 3, 4, 5, 0, time.UTC)
	lib.now = func() time.Time { return now }
	from := "first.mp3"
	write(t, filepath.Join(root, from))
	scanAddedTest(t, lib)
	const added = "2026-01-02T03:04:05Z"
	checkAdded(t, lib, from, added)

	for _, to := range []string{"second.mp3", "third.mp3"} {
		now = now.Add(time.Hour)
		if err := os.Rename(filepath.Join(root, from), filepath.Join(root, to)); err != nil {
			t.Fatal(err)
		}
		scanAddedTest(t, lib)
		checkAdded(t, lib, to, added)
		from = to
	}
	if track, ok := lib.Index().PlaylistTrackAt("first.mp3"); !ok || track.Path != from || track.Added != added {
		t.Fatalf("track at former path = %+v, found = %v", track, ok)
	}

	title = "New title"
	now = now.Add(time.Hour)
	if err := os.WriteFile(filepath.Join(root, from), []byte("new tags"), 0o644); err != nil {
		t.Fatal(err)
	}
	scanAddedTest(t, lib)
	checkAdded(t, lib, from, added)
	track, _ := lib.Index().TrackAt(from)
	if track.Title != title {
		t.Fatalf("title = %q, want %q", track.Title, title)
	}

	lib = New(root, cache, probe, nil, t.Logf)
	lib.now = func() time.Time { return now.Add(time.Hour) }
	checkAdded(t, lib, from, added)

	stamp := time.Unix(100, 0)
	stateFiles := []string{cache, lib.moveFile(), lib.missingFile()}
	for _, path := range stateFiles {
		if err := os.Chtimes(path, stamp, stamp); err != nil {
			t.Fatal(err)
		}
	}
	scanAddedTest(t, lib)
	for _, path := range stateFiles {
		info, err := os.Stat(path)
		if err != nil {
			t.Fatal(err)
		}
		if !info.ModTime().Equal(stamp) {
			t.Errorf("%s was written during an idle scan", filepath.Base(path))
		}
	}
}

func TestScanRetriesAddedDateAfterCacheWriteFails(t *testing.T) {
	root, data := t.TempDir(), t.TempDir()
	cache := filepath.Join(data, "library.json")
	probe := func(context.Context, string) (Meta, error) {
		return Meta{Audio: true}, nil
	}
	var writeLogs []string
	lib := New(root, cache, probe, nil, func(format string, args ...any) {
		if message := fmt.Sprintf(format, args...); strings.Contains(message, "could not write the library cache") {
			writeLogs = append(writeLogs, message)
		}
	})
	now := time.Date(2026, 1, 2, 3, 4, 5, 0, time.UTC)
	lib.now = func() time.Time { return now }
	write(t, filepath.Join(root, "new.mp3"))
	if err := os.Mkdir(cache, 0o755); err != nil {
		t.Fatal(err)
	}
	for range 3 {
		if err := lib.Scan(context.Background()); err == nil || lib.Status().Error == "" {
			t.Fatal("expected a cache write error")
		}
		now = now.Add(time.Hour)
	}
	if len(writeLogs) != 1 {
		t.Fatalf("cache write logs = %v, want one", writeLogs)
	}
	if err := os.Remove(cache); err != nil {
		t.Fatal(err)
	}
	scanAddedTest(t, lib)
	if lib.Status().Error != "" {
		t.Fatalf("scan error after recovery = %q", lib.Status().Error)
	}
	checkAdded(t, New(root, cache, probe, nil, t.Logf), "new.mp3", "2026-01-02T03:04:05Z")
	renameAddedTestFile(t, cache, cache+".saved")
	if err := os.Mkdir(cache, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := lib.Scan(context.Background()); err == nil {
		t.Fatal("expected a new cache write error")
	}
	if len(writeLogs) != 2 {
		t.Fatalf("cache write logs = %v, want two", writeLogs)
	}
}

func TestScanRestoresAddedDatesAfterAnEmptyScan(t *testing.T) {
	root, data := t.TempDir(), t.TempDir()
	cache := filepath.Join(data, "library.json")
	probe := func(_ context.Context, path string) (Meta, error) {
		if filepath.Base(path) == "tagged.mp3" {
			return Meta{Title: "Song", Artist: "Artist", Audio: true}, nil
		}
		return Meta{Audio: true}, nil
	}
	now := time.Date(2026, 1, 2, 3, 4, 5, 0, time.UTC)
	lib := New(root, cache, probe, nil, t.Logf)
	lib.now = func() time.Time { return now }
	dates := map[string]string{
		"tagged.mp3":   "2026-01-02T03:04:05Z",
		"untagged.mp3": "2026-01-02T04:04:05Z",
	}
	write(t, filepath.Join(root, "tagged.mp3"))
	scanAddedTest(t, lib)
	now = now.Add(time.Hour)
	write(t, filepath.Join(root, "untagged.mp3"))
	scanAddedTest(t, lib)

	for path := range dates {
		renameAddedTestFile(t, filepath.Join(root, path), filepath.Join(data, path))
	}
	now = now.Add(time.Hour)
	scanAddedTest(t, lib)
	if lib.Status().Tracks != 0 {
		t.Fatal("the scan did not see an empty library")
	}
	if _, ok := lib.Index().MissingTrackAt("untagged.mp3"); ok {
		t.Fatal("untagged file supplied playlist metadata")
	}

	lib = New(root, cache, probe, nil, t.Logf)
	now = now.Add(time.Hour)
	lib.now = func() time.Time { return now }
	for path := range dates {
		renameAddedTestFile(t, filepath.Join(data, path), filepath.Join(root, path))
	}
	scanAddedTest(t, lib)
	for path, date := range dates {
		checkAdded(t, lib, path, date)
	}
}

func TestScanBackfillUsesPlausibleModificationTimes(t *testing.T) {
	root := t.TempDir()
	cache := filepath.Join(t.TempDir(), "library.json")
	now := time.Date(2026, 1, 2, 3, 4, 5, 0, time.UTC)
	cached := cacheFile{Version: cacheVersion, Files: map[string]*cacheEntry{}}
	for _, file := range []struct {
		path     string
		modified time.Time
		audio    bool
	}{
		{"future.mp3", now.Add(time.Hour), true},
		{"old.mp3", time.Date(1999, 12, 31, 23, 59, 59, 0, time.UTC), true},
		{"became-audio.mp3", time.Date(2000, 1, 1, 0, 0, 0, 0, time.UTC), false},
	} {
		path := filepath.Join(root, file.path)
		write(t, path)
		if err := os.Chtimes(path, file.modified, file.modified); err != nil {
			t.Fatal(err)
		}
		info, err := os.Stat(path)
		if err != nil {
			t.Fatal(err)
		}
		size := info.Size()
		if !file.audio {
			size--
		}
		cached.Files[file.path] = &cacheEntry{Size: size, ModTime: info.ModTime().UnixNano(), Meta: Meta{Audio: file.audio}}
	}
	lib := New(root, cache, nil, nil, t.Logf)
	if err := lib.writeCache(cached); err != nil {
		t.Fatal(err)
	}
	lib = New(root, cache, func(context.Context, string) (Meta, error) {
		return Meta{Audio: true}, nil
	}, nil, t.Logf)
	calls := 0
	lib.now = func() time.Time {
		calls++
		return now.Add(time.Duration(calls-1) * time.Hour)
	}
	scanAddedTest(t, lib)
	checkAdded(t, lib, "future.mp3", "2026-01-02T03:04:05Z")
	checkAdded(t, lib, "old.mp3", "2026-01-02T03:04:05Z")
	checkAdded(t, lib, "became-audio.mp3", "2000-01-01T00:00:00Z")
	if calls != 1 || lib.Status().Scanned != "2026-01-02T03:04:05Z" {
		t.Fatalf("clock called %d times, scan time = %q", calls, lib.Status().Scanned)
	}
}

func TestScanDatesAfterRenames(t *testing.T) {
	for _, test := range []struct {
		name    string
		count   int
		retag   bool
		restart bool
		upgrade bool
		want    string
	}{
		{name: "identical files", count: 2, want: "2026-01-02T04:04:05Z"},
		{name: "move and retag", count: 1, retag: true, want: "2026-01-02T04:04:05Z"},
		{name: "rename while down", count: 1, restart: true, want: "2026-01-02T03:04:05Z"},
		{name: "move during upgrade", count: 1, upgrade: true, want: "2020-03-04T05:06:07Z"},
	} {
		t.Run(test.name, func(t *testing.T) {
			root := t.TempDir()
			cache := filepath.Join(t.TempDir(), "library.json")
			title := "Song"
			probe := func(context.Context, string) (Meta, error) {
				return Meta{Title: title, Artist: "Artist", Audio: true}, nil
			}
			now := time.Date(2026, 1, 2, 3, 4, 5, 0, time.UTC)
			modified := time.Date(2020, 3, 4, 5, 6, 7, 0, time.UTC)
			lib := New(root, cache, probe, nil, t.Logf)
			lib.now = func() time.Time { return now }
			for i := range test.count {
				path := filepath.Join(root, fmt.Sprintf("before%d.mp3", i))
				if err := os.WriteFile(path, []byte("same audio"), 0o644); err != nil {
					t.Fatal(err)
				}
				if err := os.Chtimes(path, modified, modified); err != nil {
					t.Fatal(err)
				}
			}
			scanAddedTest(t, lib)
			if test.upgrade {
				cached := lib.readCache()
				for _, entry := range cached.Files {
					entry.Added = 0
				}
				if err := lib.writeCache(cached); err != nil {
					t.Fatal(err)
				}
			}
			for i := range test.count {
				from := filepath.Join(root, fmt.Sprintf("before%d.mp3", i))
				to := filepath.Join(root, fmt.Sprintf("after%d.mp3", i))
				renameAddedTestFile(t, from, to)
			}
			if test.retag {
				title = "New title"
			}
			if test.restart || test.upgrade {
				lib = New(root, cache, probe, nil, t.Logf)
				lib.now = func() time.Time { return now }
			}
			now = now.Add(time.Hour)
			scanAddedTest(t, lib)
			for i := range test.count {
				checkAdded(t, lib, fmt.Sprintf("after%d.mp3", i), test.want)
			}
		})
	}
}

func TestScanMigratesStringAddedDates(t *testing.T) {
	root := t.TempDir()
	cache := filepath.Join(t.TempDir(), "library.json")
	path := filepath.Join(root, "song.mp3")
	write(t, path)
	info, err := os.Stat(path)
	if err != nil {
		t.Fatal(err)
	}
	const added = "2024-01-02T03:04:05Z"
	legacy, err := json.Marshal(map[string]any{
		"version": cacheVersion,
		"files": map[string]any{"song.mp3": map[string]any{
			"size": info.Size(), "mod": info.ModTime().UnixNano(), "meta": Meta{Audio: true}, "added": added,
		}},
	})
	if err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(cache, legacy, 0o600); err != nil {
		t.Fatal(err)
	}
	lib := New(root, cache, nil, nil, t.Logf)
	checkAdded(t, lib, "song.mp3", added)
	scanAddedTest(t, lib)
	data, err := os.ReadFile(cache)
	if err != nil {
		t.Fatal(err)
	}
	var migrated cacheFile
	if err := json.Unmarshal(data, &migrated); err != nil {
		t.Fatal(err)
	}
	if entry := migrated.Files["song.mp3"]; entry == nil || entry.Added != parseAdded(added) {
		t.Fatalf("migrated cache entry = %+v", entry)
	}
}

func renameAddedTestFile(t *testing.T, from, to string) {
	t.Helper()
	if err := os.Rename(from, to); err != nil {
		t.Fatal(err)
	}
}

func scanAddedTest(t *testing.T, lib *Library) {
	t.Helper()
	if err := lib.Scan(context.Background()); err != nil {
		t.Fatal(err)
	}
}

func checkAdded(t *testing.T, lib *Library, path, want string) {
	t.Helper()
	if track, ok := lib.Index().TrackAt(path); !ok || track.Added != want {
		t.Fatalf("track %q added = %q, found = %v, want %q", path, track.Added, ok, want)
	}
}
