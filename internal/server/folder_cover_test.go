package server

import (
	"context"
	"image/jpeg"
	"net/http/httptest"
	"os"
	"os/exec"
	"path/filepath"
	"testing"
	"time"

	"github.com/NickBevers/iglo-music/internal/library"
	"github.com/NickBevers/iglo-music/internal/media"
)

func folderServer(t *testing.T) *Server {
	t.Helper()
	root := t.TempDir()
	if err := os.WriteFile(filepath.Join(root, "song.mp3"), []byte("song"), 0644); err != nil {
		t.Fatal(err)
	}
	lib := library.New(root, filepath.Join(t.TempDir(), "cache"), func(context.Context, string) (library.Meta, error) {
		return library.Meta{Audio: true}, nil
	}, nil, t.Logf)
	return &Server{Library: lib, Covers: &media.Covers{Dir: t.TempDir()}}
}

func TestFolderCoverEndpoint(t *testing.T) {
	s := folderServer(t)
	path := filepath.Join(s.Library.Root, "cover.jpg")
	var sources []string
	s.Covers.Scale = func(_ context.Context, src string, size int) ([]byte, error) {
		sources = append(sources, src)
		if len(sources)%2 == 1 && (src != path || size != 600) || len(sources)%2 == 0 && (filepath.Dir(src) != s.Covers.Dir || size != 320) {
			t.Fatalf("scale %q at %d", src, size)
		}
		return os.ReadFile(src)
	}
	handler := s.Handler()
	for i, body := range []string{"red", "tan"} {
		if err := os.WriteFile(path, []byte(body), 0644); err != nil {
			t.Fatal(err)
		}
		stamp := time.Unix(1700000000+int64(i), 0)
		if err := os.Chtimes(path, stamp, stamp); err != nil {
			t.Fatal(err)
		}
		if err := s.Library.Scan(t.Context()); err != nil {
			t.Fatal(err)
		}
		album := s.Library.Index().Albums()[0]
		for range 2 {
			w := httptest.NewRecorder()
			handler.ServeHTTP(w, httptest.NewRequest("GET", "/api/albums/"+album.ID+"/cover?size=320", nil))
			if w.Code != 200 || w.Body.String() != body {
				t.Fatalf("response %d %q", w.Code, w.Body.String())
			}
		}
	}
	if len(sources) != 4 || sources[1] == sources[3] {
		t.Fatalf("scale sources %v", sources)
	}
}

func TestFolderCoverFFmpeg(t *testing.T) {
	if _, err := exec.LookPath("ffmpeg"); err != nil {
		t.Skip("no ffmpeg")
	}
	for _, name := range []string{"cover.png", "front.jpg"} {
		s := folderServer(t)
		run(t, "ffmpeg", "-v", "error", "-f", "lavfi", "-i", "color=c=red:s=800x800", "-frames:v", "1", filepath.Join(s.Library.Root, name))
		if err := s.Library.Scan(t.Context()); err != nil {
			t.Fatal(err)
		}
		song, _ := s.Library.Index().TrackAt("song.mp3")
		path, err := s.Covers.Cover(t.Context(), s.Library, song, 160)
		if err != nil {
			t.Fatal(err)
		}
		f, err := os.Open(path)
		if err != nil {
			t.Fatal(err)
		}
		cfg, err := jpeg.DecodeConfig(f)
		f.Close()
		if err != nil || cfg.Width != 160 || cfg.Height != 160 {
			t.Fatalf("%s: %+v %v", name, cfg, err)
		}
	}
}
