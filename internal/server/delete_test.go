package server

import (
	"context"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/NickBevers/iglo-music/internal/library"
)

// deleteServer has two albums of one artist, one with a folder cover, and a
// playlist with a song of the first album.
func deleteServer(t *testing.T, token string) *Server {
	t.Helper()
	root := t.TempDir()
	files := map[string]string{
		"Artist/First/01 One.m4a": "First", "Artist/First/02 Two.m4a": "First",
		"Artist/Second/01 Three.m4a": "Second",
	}
	for path := range files {
		os.MkdirAll(filepath.Join(root, filepath.Dir(path)), 0o755)
		os.WriteFile(filepath.Join(root, path), []byte(path), 0o644)
	}
	os.WriteFile(filepath.Join(root, "Artist/First/cover.jpg"), []byte("jpeg"), 0o644)
	probe := func(_ context.Context, path string) (library.Meta, error) {
		rel, _ := filepath.Rel(root, path)
		return library.Meta{Title: strings.TrimSuffix(filepath.Base(rel), ".m4a"), Artist: "Artist", Album: files[filepath.ToSlash(rel)], Audio: true, Duration: 60}, nil
	}
	s := &Server{Token: token, Library: library.New(root, "", probe, nil, t.Logf)}
	if err := s.Library.Scan(context.Background()); err != nil {
		t.Fatal(err)
	}
	return s
}

func deleteRequest(h http.Handler, path string, headers bool) *httptest.ResponseRecorder {
	r := httptest.NewRequest("DELETE", path, nil)
	if headers {
		r.Header.Set("X-Iglo-Request", "1")
		r.Header.Set("Authorization", "Bearer test-library-token")
	}
	w := httptest.NewRecorder()
	h.ServeHTTP(w, r)
	return w
}

func albumID(t *testing.T, s *Server, name string) string {
	t.Helper()
	for _, a := range s.Library.Index().Albums() {
		if a.Name == name {
			return a.ID
		}
	}
	t.Fatalf("no album %s", name)
	return ""
}

func TestDeleteTrackRemovesTheFileAndKeepsItsFolder(t *testing.T) {
	s := deleteServer(t, "test-library-token")
	h := s.Handler()
	track, _ := s.Library.Index().TrackAt("Artist/First/01 One.m4a")
	if w := deleteRequest(h, "/api/tracks/"+track.ID, true); w.Code != http.StatusNoContent {
		t.Fatal(w.Code, w.Body)
	}
	if _, err := os.Stat(filepath.Join(s.Library.Root, track.Path)); !os.IsNotExist(err) {
		t.Fatal("the file is still there")
	}
	if _, ok := s.Library.Index().Track(track.ID); ok {
		t.Fatal("the index still has the track")
	}
	if _, err := os.Stat(filepath.Join(s.Library.Root, "Artist/First/02 Two.m4a")); err != nil {
		t.Fatal("the other song of the album went too", err)
	}
	if w := deleteRequest(h, "/api/tracks/"+track.ID, true); w.Code != http.StatusNotFound {
		t.Fatal("a second delete:", w.Code)
	}
}

func TestDeleteAlbumRemovesItsFolderAndCover(t *testing.T) {
	s := deleteServer(t, "test-library-token")
	if w := deleteRequest(s.Handler(), "/api/albums/"+albumID(t, s, "First"), true); w.Code != http.StatusNoContent {
		t.Fatal(w.Code, w.Body)
	}
	if _, err := os.Stat(filepath.Join(s.Library.Root, "Artist/First")); !os.IsNotExist(err) {
		t.Fatal("the album folder with only its cover left is still there")
	}
	if _, err := os.Stat(filepath.Join(s.Library.Root, "Artist/Second/01 Three.m4a")); err != nil {
		t.Fatal("the other album went too", err)
	}
	if n := len(s.Library.Index().Tracks()); n != 1 {
		t.Fatalf("%d tracks left", n)
	}
	// The last album takes the artist folder with it, never the library.
	if w := deleteRequest(s.Handler(), "/api/albums/"+albumID(t, s, "Second"), true); w.Code != http.StatusNoContent {
		t.Fatal(w.Code, w.Body)
	}
	if _, err := os.Stat(filepath.Join(s.Library.Root, "Artist")); !os.IsNotExist(err) {
		t.Fatal("the empty artist folder is still there")
	}
	if _, err := os.Stat(s.Library.Root); err != nil {
		t.Fatal("the library folder went", err)
	}
}

func TestDeleteKeepsAFolderWithOtherFiles(t *testing.T) {
	s := deleteServer(t, "test-library-token")
	os.WriteFile(filepath.Join(s.Library.Root, "Artist/First/notes.txt"), []byte("keep"), 0o644)
	if w := deleteRequest(s.Handler(), "/api/albums/"+albumID(t, s, "First"), true); w.Code != http.StatusNoContent {
		t.Fatal(w.Code, w.Body)
	}
	if _, err := os.Stat(filepath.Join(s.Library.Root, "Artist/First/notes.txt")); err != nil {
		t.Fatal("deleted a file that is not a song or a cover", err)
	}
}

func TestDeleteNeedsTheHeaderAndAToken(t *testing.T) {
	s := deleteServer(t, "test-library-token")
	track, _ := s.Library.Index().TrackAt("Artist/First/01 One.m4a")
	if w := deleteRequest(s.Handler(), "/api/tracks/"+track.ID, false); w.Code == http.StatusNoContent {
		t.Fatal("deleted without the headers")
	}
	open := deleteServer(t, "")
	track, _ = open.Library.Index().TrackAt("Artist/First/01 One.m4a")
	r := httptest.NewRequest("DELETE", "/api/tracks/"+track.ID, nil)
	r.Header.Set("X-Iglo-Request", "1")
	w := httptest.NewRecorder()
	open.Handler().ServeHTTP(w, r)
	if w.Code != http.StatusForbidden {
		t.Fatal("a service without a token deleted:", w.Code)
	}
	if _, err := os.Stat(filepath.Join(open.Library.Root, track.Path)); err != nil {
		t.Fatal(err)
	}
}

func TestDeleteRefusesALinkOutOfTheLibrary(t *testing.T) {
	s := deleteServer(t, "test-library-token")
	outside := filepath.Join(t.TempDir(), "keep.m4a")
	os.WriteFile(outside, []byte("outside"), 0o644)
	track, _ := s.Library.Index().TrackAt("Artist/First/01 One.m4a")
	path := filepath.Join(s.Library.Root, track.Path)
	os.Remove(path)
	os.Symlink(outside, path)
	if w := deleteRequest(s.Handler(), "/api/tracks/"+track.ID, true); w.Code != http.StatusInternalServerError {
		t.Fatal("a link was reported as deleted:", w.Code)
	}
	if _, err := os.Stat(outside); err != nil {
		t.Fatal("followed a link out of the library", err)
	}
	if info, err := os.Lstat(path); err != nil || info.Mode()&os.ModeSymlink == 0 {
		t.Fatal("the link itself went", err)
	}
}

func TestDeleteAlbumOnlyInOneFolderAndAsConfirmed(t *testing.T) {
	s := deleteServer(t, "test-library-token")
	id := albumID(t, s, "First")
	if w := deleteRequest(s.Handler(), "/api/albums/"+id+"?count=3", true); w.Code != http.StatusConflict {
		t.Fatal("deleted more songs than were confirmed:", w.Code)
	}
	// A second copy of the album in another folder has the same tags.
	copyPath := filepath.Join(s.Library.Root, "Copies/First/01 One.m4a")
	os.MkdirAll(filepath.Dir(copyPath), 0o755)
	os.WriteFile(copyPath, []byte("copy"), 0o644)
	probe := s.Library.Probe
	s.Library.Probe = func(ctx context.Context, path string) (library.Meta, error) {
		m, err := probe(ctx, path)
		if strings.Contains(path, "Copies") {
			m.Album = "First"
		}
		return m, err
	}
	s.Library.Scan(context.Background())
	if w := deleteRequest(s.Handler(), "/api/albums/"+id, true); w.Code != http.StatusConflict {
		t.Fatal("deleted an album spread over two folders:", w.Code)
	}
	for _, p := range []string{copyPath, filepath.Join(s.Library.Root, "Artist/First/01 One.m4a")} {
		if _, err := os.Stat(p); err != nil {
			t.Fatal(err)
		}
	}
	os.RemoveAll(filepath.Join(s.Library.Root, "Copies"))
	s.Library.Scan(context.Background())
	if w := deleteRequest(s.Handler(), "/api/albums/"+id+"?count=2", true); w.Code != http.StatusNoContent {
		t.Fatal(w.Code, w.Body)
	}
}
