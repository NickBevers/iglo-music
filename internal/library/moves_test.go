package library

import (
	"context"
	"fmt"
	"os"
	"path/filepath"
	"slices"
	"testing"
	"time"

	"github.com/NickBevers/iglo-music/api"
)

func TestMoveMatching(t *testing.T) {
	tagged := Meta{Title: "Song", Artist: "Artist", Album: "Album", AlbumArtist: "Band", Number: 1, Disc: 2, Duration: 60}
	before := TrackFor("before.mp3", tagged)
	after := TrackFor("after.mp3", tagged)
	after.Duration += 0.05
	old, next := []api.Track{before}, []api.Track{after}
	check := func(old, next []api.Track, count int) {
		t.Helper()
		if got := updateMoves(nil, taggedIndex(old...), taggedIndex(next...)); len(got) != count {
			t.Fatalf("moves %+v, want %d", got, count)
		}
	}

	check(old, next, 1)
	check(append(old, TrackFor("other-old.mp3", tagged)), next, 0)
	check(old, append(next, TrackFor("other-new.mp3", tagged)), 0)
	check(old, []api.Track{TrackFor("after.opus", tagged)}, 0)

	for _, change := range []func(*api.Track){
		func(t *api.Track) { t.Title = "Other title" },
		func(t *api.Track) { t.Artist = "Other artist" },
		func(t *api.Track) { t.Album = "Other album" },
		func(t *api.Track) { t.AlbumArtist = "Other album artist" },
		func(t *api.Track) { t.Number++ },
		func(t *api.Track) { t.Disc++ },
		func(t *api.Track) { t.Duration += 0.001 },
	} {
		changed := after
		change(&changed)
		check(old, []api.Track{changed}, 0)
	}

}
func TestMoveMatchingUsesKnownSizes(t *testing.T) {
	meta := Meta{Title: "Song", Artist: "Artist", Duration: 60}
	first, second := TrackFor("a.mp3", meta), TrackFor("b.mp3", meta)
	first.Size, second.Size = 100, 200
	newFirst, newSecond := TrackFor("c.mp3", meta), TrackFor("d.mp3", meta)
	newFirst.Size, newSecond.Size = 200, 100
	old := taggedIndex(first, second)
	next := taggedIndex(newFirst, newSecond)
	want := []trackMove{{"a.mp3", "d.mp3"}, {"b.mp3", "c.mp3"}}
	if got := updateMoves(nil, old, next); !slices.Equal(got, want) {
		t.Fatalf("moves %+v, want %+v", got, want)
	}
	newFirst.Size = 0
	if got := updateMoves(nil, old, taggedIndex(newFirst, newSecond)); len(got) != 0 {
		t.Fatalf("unknown size should leave the moves ambiguous: %+v", got)
	}
}

func taggedIndex(tracks ...api.Track) *Index {
	files := make(map[string]*cacheEntry, len(tracks))
	for _, track := range tracks {
		files[track.Path] = &cacheEntry{Meta: Meta{Title: track.Title, Artist: track.Artist, Album: track.Album}}
	}
	return build(tracks, files)
}

func TestMoveStatePersistsAndDropsRestoredPaths(t *testing.T) {
	root, data := t.TempDir(), t.TempDir()
	cache := filepath.Join(data, "library.json")
	probe := func(context.Context, string) (Meta, error) {
		return Meta{Title: "Song", Artist: "Band", Duration: 45, Audio: true}, nil
	}
	l := New(root, cache, probe, nil, t.Logf)
	scan := func() {
		t.Helper()
		if err := l.Scan(context.Background()); err != nil {
			t.Fatal(err)
		}
	}
	write := func(name string) {
		t.Helper()
		if err := os.WriteFile(filepath.Join(root, name), []byte("audio"), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	write("a.opus")
	scan()
	from := "a.opus"
	for _, to := range []string{"b.opus", "c.opus"} {
		if err := os.Rename(filepath.Join(root, from), filepath.Join(root, to)); err != nil {
			t.Fatal(err)
		}
		scan()
		from = to
	}
	l = New(root, cache, probe, nil, t.Logf)
	for _, old := range []string{"a.opus", "b.opus"} {
		if got, ok := l.Index().PlaylistTrackAt(old); !ok || got.Path != "c.opus" || got.Size != 5 || l.Index().moves[old] != "c.opus" {
			t.Fatalf("after restart %+v, %v", got, ok)
		}
	}
	stamp := time.Unix(100, 0)
	if err := os.Chtimes(l.moveFile(), stamp, stamp); err != nil {
		t.Fatal(err)
	}
	scan()
	info, err := os.Stat(l.moveFile())
	if err != nil || !info.ModTime().Equal(stamp) {
		t.Fatalf("unchanged state was written: %v, %v", info, err)
	}

	write("a.opus")
	scan()
	l = New(root, cache, probe, nil, t.Logf)
	if l.Index().moves["a.opus"] != "" || l.Index().moves["b.opus"] != "c.opus" {
		t.Fatalf("after restoring a path: %+v", l.Index().moves)
	}
}

func TestMoveHistoryCapDropsOldest(t *testing.T) {
	tagged := Meta{Title: "Song", Artist: "Band", Duration: 60}
	history := make([]trackMove, maxMoves)
	for i := range history {
		history[i] = trackMove{fmt.Sprintf("%05d.mp3", i), "old.mp3"}
	}
	moves := updateMoves(history, taggedIndex(TrackFor("old.mp3", tagged)), taggedIndex(TrackFor("new.mp3", tagged)))
	if len(moves) != maxMoves {
		t.Fatalf("got %d moves, want %d", len(moves), maxMoves)
	}
	if moves[0] != (trackMove{"00001.mp3", "new.mp3"}) ||
		moves[len(moves)-1] != (trackMove{"old.mp3", "new.mp3"}) {
		t.Fatalf("got %d moves, first %+v, last %+v", len(moves), moves[0], moves[len(moves)-1])
	}
}

func TestScanPrunesMovesWhenTargetsDisappear(t *testing.T) {
	root, data := t.TempDir(), t.TempDir()
	cache := filepath.Join(data, "library.json")
	probe := func(_ context.Context, path string) (Meta, error) {
		title, err := os.ReadFile(path)
		return Meta{Title: string(title), Artist: "Band", Audio: true}, err
	}
	l := New(root, cache, probe, nil, t.Logf)
	scan := func() {
		t.Helper()
		if err := l.Scan(context.Background()); err != nil {
			t.Fatal(err)
		}
	}
	source, target := filepath.Join(root, "first.mp3"), filepath.Join(root, "second.mp3")
	if err := os.WriteFile(source, []byte("Song"), 0o644); err != nil {
		t.Fatal(err)
	}
	scan()
	if err := os.Rename(source, target); err != nil {
		t.Fatal(err)
	}
	scan()
	if track, ok := l.Index().PlaylistTrackAt("first.mp3"); !ok || track.Path != "second.mp3" {
		t.Fatalf("missing move: %+v, %v", track, ok)
	}
	if err := os.Remove(target); err != nil {
		t.Fatal(err)
	}
	scan()
	l = New(root, cache, probe, nil, t.Logf)
	if len(l.Index().moves) != 0 {
		t.Fatalf("stale move persisted: %+v", l.Index().moves)
	}
	if err := os.WriteFile(target, []byte("Unrelated"), 0o644); err != nil {
		t.Fatal(err)
	}
	scan()
	if track, ok := l.Index().PlaylistTrackAt("first.mp3"); ok {
		t.Fatalf("old path resolved to %+v", track)
	}
}

func TestScanIgnoresMovesWithoutRequiredTags(t *testing.T) {
	for _, test := range []struct {
		name string
		meta Meta
	}{
		{"untagged", Meta{}},
		{"title only", Meta{Title: "Song"}},
		{"artist only", Meta{Artist: "Band"}},
		{"album only", Meta{Album: "Album"}},
	} {
		t.Run(test.name, func(t *testing.T) {
			root := t.TempDir()
			l := New(root, "", func(_ context.Context, path string) (Meta, error) {
				m := test.meta
				m.Audio, m.Duration = true, 60
				if filepath.Base(path) == "Other.mp3" {
					m.Duration = 90
				}
				return m, nil
			}, nil, t.Logf)
			old, next := filepath.Join(root, "one"), filepath.Join(root, "two")
			if err := os.Mkdir(old, 0o755); err != nil {
				t.Fatal(err)
			}
			for _, name := range []string{"Song.mp3", "Other.mp3"} {
				if err := os.WriteFile(filepath.Join(old, name), nil, 0o644); err != nil {
					t.Fatal(err)
				}
			}
			if err := l.Scan(context.Background()); err != nil {
				t.Fatal(err)
			}
			if err := os.Rename(old, next); err != nil {
				t.Fatal(err)
			}
			if err := l.Scan(context.Background()); err != nil {
				t.Fatal(err)
			}
			if len(l.Index().tracks) != 2 || len(l.Index().moves) != 0 {
				t.Fatalf("tracks %+v, moves %+v", l.Index().tracks, l.Index().moves)
			}
		})
	}
}

func TestScanSavesCacheWhenMoveFileWriteFails(t *testing.T) {
	root, data := t.TempDir(), t.TempDir()
	cache := filepath.Join(data, "library.json")
	l := New(root, cache, func(context.Context, string) (Meta, error) {
		return Meta{Title: "Song", Album: "Album", Audio: true}, nil
	}, nil, t.Logf)
	if err := os.WriteFile(filepath.Join(root, "old.mp3"), nil, 0o644); err != nil {
		t.Fatal(err)
	}
	if err := l.Scan(context.Background()); err != nil {
		t.Fatal(err)
	}
	if err := os.Mkdir(l.moveFile(), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.Rename(filepath.Join(root, "old.mp3"), filepath.Join(root, "new.mp3")); err != nil {
		t.Fatal(err)
	}
	if err := l.Scan(context.Background()); err == nil {
		t.Fatal("missing move write error")
	}
	cached := l.readCache()
	if cached.Files["new.mp3"] == nil || cached.Files["old.mp3"] != nil || !l.movesDirty {
		t.Fatalf("cache %+v, moves need saving %v", cached.Files, l.movesDirty)
	}
	if err := os.Remove(l.moveFile()); err != nil {
		t.Fatal(err)
	}
	if err := l.Scan(context.Background()); err != nil {
		t.Fatal(err)
	}
	if moves := l.readMoves(); len(moves) != 1 || moves[0] != (trackMove{"old.mp3", "new.mp3"}) {
		t.Fatalf("saved moves %+v", moves)
	}
}
