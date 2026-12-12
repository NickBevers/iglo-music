package playlist

import (
	"errors"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/NickBevers/iglo-music/api"
)

func store(t *testing.T) *Store {
	share := t.TempDir()
	return &Store{Dir: filepath.Join(share, "playlists"), Library: filepath.Join(share, "audio")}
}

func TestWriteAndReadRelativeToTheShare(t *testing.T) {
	s := store(t)
	if _, err := s.Create("Road trip"); err != nil {
		t.Fatal(err)
	}
	if _, err := s.Create("Road trip"); !errors.Is(err, ErrExists) {
		t.Fatalf("second create: %v", err)
	}
	tracks := []api.Track{{Path: "b/one.m4a", Artist: "Band", Title: "One", Duration: 61.6}, {Path: "two.opus", Artist: "Solo", Title: "Two\nlines"}}
	_, err := s.Update("Road trip", "", func([]Entry) ([]Entry, error) {
		var entries []Entry
		for _, track := range tracks {
			entry, err := s.TrackEntry(track)
			if err != nil {
				return nil, err
			}
			entries = append(entries, entry)
		}
		return append(entries, Entry{line: "http://radio.example/stream"}), nil
	})
	if err != nil {
		t.Fatal(err)
	}
	data, _ := os.ReadFile(filepath.Join(s.Dir, "Road trip.m3u8"))
	want := "#EXTM3U\n#EXTINF:62,Band - One\n../audio/b/one.m4a\n#EXTINF:0,Solo - Two lines\n../audio/two.opus\nhttp://radio.example/stream\n"
	if string(data) != want {
		t.Fatalf("file:\n%s", data)
	}
	file, err := s.Read("Road trip")
	if err != nil {
		t.Fatal(err)
	}
	entries := file.Entries
	if len(entries) != 3 || entries[0].Path != "b/one.m4a" || entries[1].Path != "two.opus" || entries[2].Path != "" {
		t.Fatalf("entries %+v", entries)
	}
}

func TestReadKeepsOnlyLinesInsideTheLibrary(t *testing.T) {
	s := store(t)
	os.MkdirAll(s.Dir, 0o755)
	// A playlist from another player has a BOM, CRLF and absolute paths.
	content := "\ufeff#EXTM3U\r\n" + filepath.Join(s.Library, "abs.m4a") + "\r\n../audio/../secret.txt\r\n/etc/passwd\r\n../audio/ok.mp3\r\n"
	os.WriteFile(filepath.Join(s.Dir, "Mixed.m3u8"), []byte(content), 0o644)
	file, err := s.Read("Mixed")
	if err != nil {
		t.Fatal(err)
	}
	got := []string{}
	for _, e := range file.Entries {
		got = append(got, e.Path)
	}
	if strings.Join(got, "|") != "abs.m4a|||ok.mp3" {
		t.Fatalf("paths %q", got)
	}
}

func TestNamesRenameAndDelete(t *testing.T) {
	s := store(t)
	if files, err := s.List(); err != nil || len(files) != 0 {
		t.Fatalf("no folder yet: %v %v", files, err)
	}
	for _, name := range []string{"b", "A", "c"} {
		if _, err := s.Create(name); err != nil {
			t.Fatal(err)
		}
	}
	os.WriteFile(filepath.Join(s.Dir, ".hidden.m3u8"), nil, 0o644)
	os.WriteFile(filepath.Join(s.Dir, "notes.txt"), nil, 0o644)
	files, _ := s.List()
	var names []string
	for _, file := range files {
		names = append(names, file.Name)
	}
	if strings.Join(names, ",") != "A,b,c" {
		t.Fatalf("names %v", names)
	}
	if _, err := s.Rename("b", "c", ""); !errors.Is(err, ErrExists) {
		t.Fatalf("rename onto another: %v", err)
	}
	if _, err := s.Rename("b", "B", ""); err != nil {
		t.Fatalf("rename case: %v", err)
	}
	if _, err := s.Delete("B", ""); err != nil {
		t.Fatal(err)
	}
	if _, err := s.Delete("B", ""); !errors.Is(err, ErrNotFound) {
		t.Fatalf("delete twice: %v", err)
	}
	if _, err := s.Update("missing", "", nil); !errors.Is(err, ErrNotFound) {
		t.Fatalf("write missing: %v", err)
	}
}

func TestNamesAndTracksThatCouldEscape(t *testing.T) {
	for _, name := range []string{"", " x", "../x", "a/b", `a\b`, ".x", "a\nb", strings.Repeat("x", 101)} {
		if ValidName(name) == nil {
			t.Errorf("%q was allowed", name)
		}
	}
	if ValidName("Zomer 2026: café") != nil {
		t.Fatal("a normal name was refused")
	}
	s := store(t)
	for _, path := range []string{"../outside.m4a", "inside.m4a\n../../outside.m4a"} {
		if _, err := s.TrackEntry(api.Track{Path: path}); err == nil {
			t.Fatalf("track path %q was allowed", path)
		}
	}
}

func TestReadsShareTheLock(t *testing.T) {
	s := store(t)
	created, err := s.Create("Mix")
	if err != nil {
		t.Fatal(err)
	}
	s.mu.RLock()
	defer s.mu.RUnlock()

	done := make(chan error, 2)
	go func() {
		file, err := s.Read("Mix")
		if err == nil && file.ID != created.ID {
			err = errors.New("read returned a different ID")
		}
		done <- err
	}()
	go func() {
		files, err := s.List()
		if err == nil && (len(files) != 1 || files[0].ID != created.ID) {
			err = errors.New("list returned a different playlist")
		}
		done <- err
	}()

	timeout := time.After(5 * time.Second)
	for range 2 {
		select {
		case err := <-done:
			if err != nil {
				t.Fatal(err)
			}
		case <-timeout:
			t.Fatal("a read waited for the other read lock to be released")
		}
	}
}
