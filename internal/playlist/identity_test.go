package playlist

import (
	"fmt"
	"os"
	"path/filepath"
	"slices"
	"testing"
	"time"
)

func TestPlaylistIDsPersistAndFollowHandRename(t *testing.T) {
	s := store(t)
	s.StateFile = filepath.Join(filepath.Dir(s.Dir), "ids.json")
	first, err := s.Create("First")
	if err != nil || !shortHex(first.ID) {
		t.Fatalf("create %+v, %v", first, err)
	}
	first = writeNonemptyPlaylist(t, s, "First")
	second, err := s.Create("Second")
	if err != nil || !shortHex(second.ID) || second.ID == first.ID {
		t.Fatalf("second %+v, %v", second, err)
	}
	restart := func() *Store {
		return &Store{Dir: s.Dir, Library: s.Library, StateFile: s.StateFile}
	}
	stamp := time.Unix(100, 0)
	if err := os.Chtimes(s.StateFile, stamp, stamp); err != nil {
		t.Fatal(err)
	}
	s = restart()
	if file, err := s.Read("First"); err != nil || file.ID != first.ID {
		t.Fatalf("after restart %+v, %v", file, err)
	}
	if _, err := s.List(); err != nil {
		t.Fatal(err)
	}
	info, err := os.Stat(s.StateFile)
	if err != nil || !info.ModTime().Equal(stamp) {
		t.Fatalf("unchanged state was written: %v, %v", info, err)
	}

	if err := os.Rename(filepath.Join(s.Dir, "First.m3u8"), filepath.Join(s.Dir, "By hand.m3u8")); err != nil {
		t.Fatal(err)
	}
	files, err := s.List()
	if err != nil || len(files) != 2 || files[0].Name != "By hand" || files[0].ID != first.ID || files[1].ID != second.ID {
		t.Fatalf("hand rename %+v, %v", files, err)
	}
	renamed, err := s.Rename("By hand", "By API", first.Version)
	if err != nil || renamed.ID != first.ID || renamed.Version != first.Version {
		t.Fatalf("API rename %+v, %v", renamed, err)
	}
	s = restart()
	if file, err := s.Read("By API"); err != nil || file.ID != first.ID {
		t.Fatalf("API rename after restart %+v, %v", file, err)
	}
	if _, err := s.Delete("By API", "*"); err != nil {
		t.Fatal(err)
	}
	s = restart()
	if file, err := s.Create("By API"); err != nil || file.ID != first.ID {
		t.Fatalf("recreated %+v, %v", file, err)
	}
}

func TestPlaylistIDsIgnoreBrokenState(t *testing.T) {
	s := store(t)
	first, err := s.Create("First")
	if err != nil {
		t.Fatal(err)
	}
	state := filepath.Join(filepath.Dir(s.Dir), "ids.json")
	for _, contents := range []string{"{", `{"bad":{"name":"First","version":"oops"}}`} {
		if err := os.WriteFile(state, []byte(contents), 0o600); err != nil {
			t.Fatal(err)
		}
		reset := &Store{Dir: s.Dir, Library: s.Library, StateFile: state, Logf: t.Logf}
		file, err := reset.Read("First")
		if err != nil || !shortHex(file.ID) || file.ID == first.ID {
			t.Fatalf("reset %+v, %v", file, err)
		}
		fresh := &Store{Dir: s.Dir, Library: s.Library, StateFile: state}
		again, err := fresh.Read("First")
		if err != nil || again.ID != file.ID {
			t.Fatalf("repaired state %+v, %v", again, err)
		}
	}
}

func TestPlaylistIDsIgnoreAmbiguousHandRenames(t *testing.T) {
	s := store(t)
	var oldIDs []string
	for _, name := range []string{"One", "Two"} {
		file := writeNonemptyPlaylist(t, s, name)
		oldIDs = append(oldIDs, file.ID)
	}
	for from, to := range map[string]string{"One": "New one", "Two": "New two"} {
		if err := os.Rename(filepath.Join(s.Dir, from+ext), filepath.Join(s.Dir, to+ext)); err != nil {
			t.Fatal(err)
		}
	}
	files, err := s.List()
	if err != nil || len(files) != 2 {
		t.Fatalf("list %+v, %v", files, err)
	}
	for _, file := range files {
		if !shortHex(file.ID) || slices.Contains(oldIDs, file.ID) {
			t.Fatalf("ambiguous rename reused an old ID: %+v", file)
		}
	}
}

func writeNonemptyPlaylist(t *testing.T, s *Store, name string) File {
	t.Helper()
	if err := os.MkdirAll(s.Dir, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(s.Dir, name+ext), []byte("#EXTM3U\n../audio/song.mp3\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	file, err := s.Read(name)
	if err != nil {
		t.Fatal(err)
	}
	return file
}

func TestPlaylistIDsSurviveAnEmptyOrMissingFolder(t *testing.T) {
	s := store(t)
	s.StateFile = filepath.Join(filepath.Dir(s.Dir), "ids.json")
	first := writeNonemptyPlaylist(t, s, "First")
	second := writeNonemptyPlaylist(t, s, "Second")
	dir := s.Dir + "-saved"
	if err := os.Rename(s.Dir, dir); err != nil {
		t.Fatal(err)
	}
	stamp := time.Unix(100, 0)
	if err := os.Chtimes(s.StateFile, stamp, stamp); err != nil {
		t.Fatal(err)
	}
	if files, err := s.List(); err != nil || len(files) != 0 {
		t.Fatalf("missing folder: %+v, %v", files, err)
	}
	if info, err := os.Stat(s.StateFile); err != nil || !info.ModTime().Equal(stamp) {
		t.Fatalf("missing folder changed state: %v, %v", info, err)
	}
	if err := os.Mkdir(s.Dir, 0o755); err != nil {
		t.Fatal(err)
	}
	if files, err := s.List(); err != nil || len(files) != 0 {
		t.Fatalf("empty folder: %+v, %v", files, err)
	}
	if s.ids[first.Name].AbsentSince == 0 || s.ids[second.Name].AbsentSince == 0 {
		t.Fatalf("missing absent marks: %+v", s.ids)
	}
	for _, name := range []string{first.Name, second.Name} {
		if err := os.Rename(filepath.Join(dir, name+ext), filepath.Join(s.Dir, name+ext)); err != nil {
			t.Fatal(err)
		}
	}
	s = &Store{Dir: s.Dir, Library: s.Library, StateFile: s.StateFile}
	files, err := s.List()
	if err != nil || len(files) != 2 || files[0].ID != first.ID || files[1].ID != second.ID {
		t.Fatalf("restored folder: %+v, %v", files, err)
	}
	if s.ids[first.Name].AbsentSince != 0 || s.ids[second.Name].AbsentSince != 0 {
		t.Fatalf("stale absent marks: %+v", s.ids)
	}
}

func TestPlaylistIDsPruneOldestAbsentNames(t *testing.T) {
	s := store(t)
	active := writeNonemptyPlaylist(t, s, "Active")
	const extra = 3
	for i := 1; i <= maxAbsentIDs+extra; i++ {
		name := fmt.Sprintf("missing-%04d", i)
		s.ids[name] = identity{ID: fmt.Sprintf("%016x", i), Name: name, Version: active.Version, AbsentSince: int64(i)}
	}
	if _, err := s.List(); err != nil {
		t.Fatal(err)
	}
	if len(s.ids) != maxAbsentIDs+1 || s.ids[active.Name].ID != active.ID {
		t.Fatalf("%d identities, active %+v", len(s.ids), s.ids[active.Name])
	}
	for i := 1; i <= maxAbsentIDs+extra; i++ {
		name := fmt.Sprintf("missing-%04d", i)
		if _, ok := s.ids[name]; ok != (i > extra) {
			t.Fatalf("name %q present: %v", name, ok)
		}
	}
}

func TestPlaylistIDsDoNotMatchEmptyHandRename(t *testing.T) {
	s := store(t)
	first, err := s.Create("First")
	if err != nil {
		t.Fatal(err)
	}
	if err := os.Rename(filepath.Join(s.Dir, "First.m3u8"), filepath.Join(s.Dir, "New.m3u8")); err != nil {
		t.Fatal(err)
	}
	files, err := s.List()
	if err != nil || len(files) != 1 || files[0].ID == first.ID || files[0].Version != first.Version {
		t.Fatalf("empty rename: %+v, %v", files, err)
	}
	again, err := s.Create("First")
	if err != nil || again.ID != first.ID {
		t.Fatalf("recreated empty playlist: %+v, %v", again, err)
	}
}

func TestPlaylistIDsDoNotMatchMultipleNewNames(t *testing.T) {
	s := store(t)
	first := writeNonemptyPlaylist(t, s, "First")
	if err := os.Remove(filepath.Join(s.Dir, "First.m3u8")); err != nil {
		t.Fatal(err)
	}
	for _, name := range []string{"New one", "New two"} {
		if err := os.WriteFile(filepath.Join(s.Dir, name+ext), []byte("#EXTM3U\n../audio/song.mp3\n"), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	files, err := s.List()
	if err != nil || len(files) != 2 || files[0].ID == first.ID || files[1].ID == first.ID {
		t.Fatalf("ambiguous new names: %+v, %v", files, err)
	}
}

func TestPlaylistIDSaveLogsOncePerFailureStreak(t *testing.T) {
	s := store(t)
	data := filepath.Join(filepath.Dir(s.Dir), "state")
	s.StateFile = filepath.Join(data, "ids.json")
	var messages []string
	s.Logf = func(format string, args ...any) { messages = append(messages, fmt.Sprintf(format, args...)) }
	first := writeNonemptyPlaylist(t, s, "First")
	read := func() {
		t.Helper()
		if file, err := s.Read("First"); err != nil || file.ID != first.ID {
			t.Fatalf("read: %+v, %v", file, err)
		}
	}
	read()
	read()
	if !slices.Equal(messages, []string{"could not save playlist IDs"}) {
		t.Fatalf("first streak: %v", messages)
	}
	if err := os.Mkdir(data, 0o755); err != nil {
		t.Fatal(err)
	}
	read()
	if s.dirty {
		t.Fatal("state was not saved after recovery")
	}
	if err := os.Rename(data, data+"-saved"); err != nil {
		t.Fatal(err)
	}
	writeNonemptyPlaylist(t, s, "Second")
	read()
	if !slices.Equal(messages, []string{"could not save playlist IDs", "could not save playlist IDs"}) {
		t.Fatalf("second streak: %v", messages)
	}
}

func TestOlderFolderSnapshotCannotUndoReconciliation(t *testing.T) {
	s := store(t)
	s.StateFile = filepath.Join(filepath.Dir(s.Dir), "ids.json")
	if _, err := s.Create("First"); err != nil {
		t.Fatal(err)
	}
	first := writeNonemptyPlaylist(t, s, "First")
	older, err := s.readAll()
	if err != nil {
		t.Fatal(err)
	}
	if err := os.Rename(filepath.Join(s.Dir, "First.m3u8"), filepath.Join(s.Dir, "Second.m3u8")); err != nil {
		t.Fatal(err)
	}
	newer, err := s.List()
	if err != nil || len(newer) != 1 || newer[0].ID != first.ID || newer[0].Name != "Second" {
		t.Fatalf("newer snapshot did not follow rename: %+v, %v", newer, err)
	}

	if s.applySnapshot(older) {
		t.Fatal("older snapshot was applied")
	}
	entry := s.ids["Second"]
	if len(s.ids) != 1 || entry.ID != first.ID || entry.AbsentSince != 0 || s.dirty {
		t.Fatalf("older snapshot changed the saved identity: %+v", s.ids)
	}
}
