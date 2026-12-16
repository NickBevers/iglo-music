package library

import (
	"os"
	"path/filepath"
	"testing"
)

func coverLibrary(t *testing.T) (*Library, *fakeProbe) {
	t.Helper()
	root := t.TempDir()
	write(t, filepath.Join(root, "song.mp3"))
	probe := &fakeProbe{meta: map[string]Meta{"song.mp3": {Audio: true, Number: 1}}}
	return New(root, filepath.Join(t.TempDir(), "cache"), probe.probe, nil, t.Logf), probe
}

func checkCover(t *testing.T, lib *Library, want string) {
	t.Helper()
	if err := lib.Scan(t.Context()); err != nil {
		t.Fatal(err)
	}
	x := lib.Index()
	song, ok := x.TrackAt("song.mp3")
	if !ok || song.Cover != (want != "") {
		t.Fatalf("song %+v, want cover %q", song, want)
	}
	album, ok := x.Album(song.AlbumID)
	if !ok || (want == "" && album.Cover != "") || (want != "" && album.Cover != song.ID) {
		t.Fatalf("album %+v", album)
	}
	if got := x.covers["."]; got != want {
		t.Fatalf("cover %q, want %q", got, want)
	}
}

func TestFolderCoverPreference(t *testing.T) {
	lib, probe := coverLibrary(t)
	var names []string
	for _, base := range []string{"CoVer", "FoLDER", "FrOnt", "ALbum"} {
		for _, ext := range []string{".JpG", ".jPEG", ".PNG"} {
			name := base + ext
			names = append(names, name)
			write(t, filepath.Join(lib.Root, name))
		}
	}
	for _, name := range names {
		checkCover(t, lib, name)
		if err := os.Remove(filepath.Join(lib.Root, name)); err != nil {
			t.Fatal(err)
		}
	}
	checkCover(t, lib, "")
	if probe.calls.Load() != 1 {
		t.Fatal("probed unchanged song")
	}
}

func TestFolderCoverRescan(t *testing.T) {
	lib, probe := coverLibrary(t)
	checkCover(t, lib, "")
	write(t, filepath.Join(lib.Root, "cover.jpg"))
	checkCover(t, lib, "cover.jpg")
	again := New(lib.Root, lib.CacheFile, probe.probe, nil, t.Logf)
	song, _ := again.Index().TrackAt("song.mp3")
	if !song.Cover || probe.calls.Load() != 1 {
		t.Fatal("missing cached cover or extra probe")
	}
}

func TestEmbeddedCoverWins(t *testing.T) {
	lib, probe := coverLibrary(t)
	write(t, filepath.Join(lib.Root, "cover.png"))
	write(t, filepath.Join(lib.Root, "second.mp3"))
	probe.meta["second.mp3"] = Meta{Audio: true, Cover: true, Number: 2}
	if err := lib.Scan(t.Context()); err != nil {
		t.Fatal(err)
	}
	song, _ := lib.Index().TrackAt("second.mp3")
	album, _ := lib.Index().Album(song.AlbumID)
	if album.Cover != song.ID {
		t.Fatal("album did not prefer embedded picture")
	}
	f, err := lib.OpenFolderCover(song)
	if f != nil {
		f.Close()
		t.Fatal("folder art replaced embedded picture")
	}
	if err != nil {
		t.Fatal(err)
	}
}

func TestFolderCoverLimits(t *testing.T) {
	lib, _ := coverLibrary(t)
	write(t, filepath.Join(lib.Root, "nested", "front.png"))
	big := filepath.Join(lib.Root, "folder.jpeg")
	write(t, big)
	if err := os.Truncate(big, maxCoverSize+1); err != nil {
		t.Fatal(err)
	}
	checkCover(t, lib, "")
	path := filepath.Join(lib.Root, "cover.jpg")
	write(t, path)
	checkCover(t, lib, "cover.jpg")
	outside := filepath.Join(t.TempDir(), "outside.jpg")
	write(t, outside)
	if err := os.Remove(path); err != nil {
		t.Fatal(err)
	}
	if err := os.Symlink(outside, path); err != nil {
		t.Fatal(err)
	}
	song, _ := lib.Index().TrackAt("song.mp3")
	if f, err := lib.OpenFolderCover(song); err == nil {
		if f != nil {
			f.Close()
		}
		t.Fatal("accepted a link after the scan")
	}
	checkCover(t, lib, "")
}
