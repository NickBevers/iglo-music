package server

import (
	"bytes"
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
	"unicode"
	"unicode/utf8"

	"github.com/NickBevers/iglo-music/api"
	"github.com/NickBevers/iglo-music/internal/library"
)

func uploadServer(t *testing.T, m library.Meta) *Server {
	t.Helper()
	probe := func(context.Context, string) (library.Meta, error) { return m, nil }
	return &Server{Token: "test-library-token", Library: library.New(t.TempDir(), "", probe, nil, t.Logf)}
}

func uploadRequest(name string, body io.Reader) *http.Request {
	r := httptest.NewRequest("POST", "/api/upload?name="+url.QueryEscape(name), body)
	r.Header.Set("X-Iglo-Request", "1")
	r.Header.Set("Authorization", "Bearer test-library-token")
	r.Header.Set("Content-Type", "text/plain")
	return r
}

func postSong(h http.Handler, r *http.Request) *httptest.ResponseRecorder {
	w := httptest.NewRecorder()
	h.ServeHTTP(w, r)
	return w
}

func uploadReply(t *testing.T, w *httptest.ResponseRecorder, status int) api.Track {
	t.Helper()
	var result api.UploadResult
	if w.Code != status || json.Unmarshal(w.Body.Bytes(), &result) != nil || result.Duplicate != (status == 200) || result.Track.ID == "" || !bytes.Contains(w.Body.Bytes(), []byte(`"duplicate"`)) {
		t.Fatalf("got %d %s, want %d", w.Code, w.Body, status)
	}
	return result.Track
}

func stagingEmpty(t *testing.T, s *Server) {
	t.Helper()
	entries, err := os.ReadDir(filepath.Join(s.Library.Root, ".iglo-incoming"))
	if !os.IsNotExist(err) && (err != nil || len(entries) != 0) {
		t.Fatalf("staging %v, %v", entries, err)
	}
}

func TestUploadTaggedSong(t *testing.T) {
	for _, tool := range []string{"ffprobe", "ffmpeg"} {
		if _, err := exec.LookPath(tool); err != nil {
			t.Skip("missing " + tool)
		}
	}
	path := filepath.Join(t.TempDir(), "song.m4a")
	run(t, "ffmpeg", "-v", "error", "-f", "lavfi", "-i", "sine=duration=1", "-metadata", "title=Song", "-metadata", "artist=Guest", "-metadata", "album_artist=Band", "-metadata", "album=Live", path)
	data, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	s := uploadServer(t, library.Meta{})
	s.Library.Probe = library.FFprobe
	h := s.Handler()
	for name, body := range map[string][]byte{"wrong.mp3": data, "bad.m4a": []byte("bad file")} {
		if w := postSong(h, uploadRequest(name, bytes.NewReader(body))); w.Code != 415 {
			t.Fatalf("%s: %d %s", name, w.Code, w.Body)
		}
		stagingEmpty(t, s)
	}
	track := uploadReply(t, postSong(h, uploadRequest("My Song.M4A", bytes.NewReader(data))), 201)
	if track.Path != "Band/Live/My Song.M4A" || track.Title != "Song" || track.Artist != "Guest" || track.Size != int64(len(data)) || track.Added == "" {
		t.Fatalf("%+v", track)
	}
	got, err := os.ReadFile(filepath.Join(s.Library.Root, track.Path))
	if err != nil || !bytes.Equal(got, data) {
		t.Fatalf("saved file differs: %v", err)
	}
	get := httptest.NewRequest("GET", "/api/tracks", nil)
	get.Header.Set("Authorization", "Bearer "+s.Token)
	w := postSong(h, get)
	var tracks []api.Track
	if json.Unmarshal(w.Body.Bytes(), &tracks) != nil || len(tracks) != 1 || tracks[0].ID != track.ID {
		t.Fatalf("tracks %s", w.Body)
	}
	stagingEmpty(t, s)
}

func TestUploadNeedsHeaders(t *testing.T) {
	for _, tc := range []struct {
		name       string
		configured bool
		auth       string
		change     bool
		status     int
		message    string
	}{
		{"disabled", false, "", true, 403, "Uploads need a library token. Set one with -token-file."},
		{"disabled without headers", false, "", false, 403, "Uploads need a library token. Set one with -token-file."},
		{"missing token", true, "", true, 401, "a token is needed"},
		{"wrong token", true, "Bearer wrong", true, 401, "a token is needed"},
		{"missing request header", true, "Bearer test-library-token", false, 403, "X-Iglo-Request: 1 is needed"},
		{"authorized", true, "Bearer test-library-token", true, 201, ""},
	} {
		t.Run(tc.name, func(t *testing.T) {
			s := uploadServer(t, library.Meta{Audio: true, Format: "mp3"})
			if !tc.configured {
				s.Token = ""
			}
			body := strings.NewReader("song")
			r := uploadRequest("song.mp3", body)
			r.Header.Del("Authorization")
			if tc.auth != "" {
				r.Header.Set("Authorization", tc.auth)
			}
			if !tc.change {
				r.Header.Del("X-Iglo-Request")
			}
			w := postSong(s.Handler(), r)
			if tc.status == 201 {
				track := uploadReply(t, w, 201)
				if data, err := os.ReadFile(filepath.Join(s.Library.Root, track.Path)); err != nil || string(data) != "song" {
					t.Fatalf("saved song %q, %v", data, err)
				}
				return
			}
			var reply map[string]string
			if w.Code != tc.status || json.Unmarshal(w.Body.Bytes(), &reply) != nil || reply["error"] != tc.message {
				t.Fatalf("got %d %s, want %d %q", w.Code, w.Body, tc.status, tc.message)
			}
			if body.Len() != len("song") {
				t.Fatal("read the body of a refused upload")
			}
			if entries, err := os.ReadDir(s.Library.Root); err != nil || len(entries) != 0 {
				t.Fatalf("library after refusal %v, %v", entries, err)
			}
		})
	}
}

func TestUploadInterrupted(t *testing.T) {
	s := uploadServer(t, library.Meta{Audio: true, Format: "mp3"})
	h := s.Handler()
	r := uploadRequest("large.mp3", nil)
	r.ContentLength = 1<<30 + 1
	if w := postSong(h, r); w.Code != 413 {
		t.Fatalf("size: %d", w.Code)
	}
	// Exercise the streaming error with a small limit.
	w := httptest.NewRecorder()
	r = uploadRequest("large.mp3", io.LimitReader(silence{}, 5))
	s.uploadWithLimit(w, r, 4)
	if w.Code != 413 {
		t.Fatalf("stream: %d", w.Code)
	}
	stagingEmpty(t, s)
	reader, writer := io.Pipe()
	go func() {
		writer.Write([]byte("partial"))
		writer.CloseWithError(io.ErrUnexpectedEOF)
	}()
	if w := postSong(h, uploadRequest("lost.mp3", reader)); w.Code < 400 {
		t.Fatal("accepted a partial file")
	}
	stagingEmpty(t, s)
	if entries, err := os.ReadDir(s.Library.Root); err != nil || len(entries) != 1 || entries[0].Name() != ".iglo-incoming" {
		t.Fatalf("leftovers %v %v", entries, err)
	}
}

func TestUploadFormats(t *testing.T) {
	formats := map[string]string{".mp3": "mp3", ".aac": "aac", ".wav": "wav", ".flac": "flac", ".mp4": "mov,mp4,m4a,3gp,3g2,mj2", ".m4a": "mov,mp4,m4a,3gp,3g2,mj2", ".opus": "ogg", ".ogg": "ogg", ".oga": "ogg", ".aiff": "aiff", ".aif": "aiff", ".wma": "asf"}
	for _, ext := range library.Extensions {
		s := uploadServer(t, library.Meta{Audio: true, Format: formats[ext]})
		uploadReply(t, postSong(s.Handler(), uploadRequest("song"+ext, strings.NewReader("song"))), 201)
	}
	for _, m := range []library.Meta{{Format: "mp3"}, {Audio: true, Format: "matroska"}, {Audio: true, Format: "wav"}} {
		s := uploadServer(t, m)
		if w := postSong(s.Handler(), uploadRequest("song.mp3", strings.NewReader("song"))); w.Code != 415 {
			t.Fatalf("%+v: %d", m, w.Code)
		}
		stagingEmpty(t, s)
	}
}

func TestUploadPaths(t *testing.T) {
	for _, raw := range []string{"../outside", "/root", ".hidden", "a..b", "..\\..\\name", "  x\x00y\n", strings.Repeat("音", 400), `Why?: Live "1" <a|b>*`, "", "..", "\x00"} {
		s := uploadServer(t, library.Meta{Audio: true, Format: "mp3", Artist: raw, Album: raw})
		name := raw + ".mp3"
		if raw == "" || raw == ".." || raw == "\x00" {
			if w := postSong(s.Handler(), uploadRequest(raw, nil)); w.Code != 400 {
				t.Fatalf("empty name %q: %d", raw, w.Code)
			}
			name = "fallback.mp3"
		}
		track := uploadReply(t, postSong(s.Handler(), uploadRequest(name, strings.NewReader("song"))), 201)
		parts := strings.Split(track.Path, "/")
		if len(parts) != 3 || !filepath.IsLocal(track.Path) || !strings.HasSuffix(track.Path, ".mp3") {
			t.Fatalf("unsafe %q", track.Path)
		}
		for _, part := range parts {
			if part == "" || strings.HasPrefix(part, ".") || strings.Contains(part, "..") || strings.ContainsAny(part, `\:*?"<>|`) || strings.ContainsFunc(part, unicode.IsControl) || strings.TrimSpace(part) != part || !utf8.ValidString(part) || len(part) > 200 {
				t.Fatalf("unsafe %q", part)
			}
		}
		if name == "fallback.mp3" && track.Path != "Unknown artist/Unknown album/fallback.mp3" {
			t.Fatal(track.Path)
		}
		if _, err := os.Stat(filepath.Join(s.Library.Root, track.Path)); err != nil {
			t.Fatal(err)
		}
	}
}

func TestUploadRefusesLinks(t *testing.T) {
	for _, link := range []string{".iglo-incoming", "Band", "Band/Live", "Band/Live/song.mp3"} {
		s := uploadServer(t, library.Meta{Audio: true, Format: "mp3", Artist: "Band", Album: "Live"})
		outside := t.TempDir()
		path := filepath.Join(s.Library.Root, link)
		if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.Symlink(outside, path); err != nil {
			t.Fatal(err)
		}
		if w := postSong(s.Handler(), uploadRequest("song.mp3", strings.NewReader("song"))); w.Code < 400 {
			t.Fatalf("followed %q", link)
		}
		if files, err := os.ReadDir(outside); err != nil || len(files) != 0 {
			t.Fatalf("outside %v %v", files, err)
		}
	}
}

func TestUploadDuplicates(t *testing.T) {
	s := uploadServer(t, library.Meta{Audio: true, Format: "mp3", Title: "Song", Artist: "Band", Album: "Live"})
	h := s.Handler()
	post := func(name, data string) *httptest.ResponseRecorder {
		return postSong(h, uploadRequest(name, strings.NewReader(data)))
	}
	first := uploadReply(t, post("song.mp3", "audio"), 201)
	for _, name := range []string{"song.mp3", "copy.mp3"} {
		if track := uploadReply(t, post(name, "audio"), 200); track.ID != first.ID {
			t.Fatal(track)
		}
		stagingEmpty(t, s)
	}
	if w := post("song.mp3", "other"); w.Code != 409 || strings.TrimSpace(w.Body.String()) != `{"error":"name_taken"}` {
		t.Fatalf("%d %s", w.Code, w.Body)
	}
	if data, err := os.ReadFile(filepath.Join(s.Library.Root, first.Path)); err != nil || string(data) != "audio" {
		t.Fatalf("original %s %v", data, err)
	}
	uploadReply(t, post("copy.mp3", "other"), 201)
	stagingEmpty(t, s)
}

func TestUploadConcurrent(t *testing.T) {
	s := uploadServer(t, library.Meta{Audio: true, Format: "mp3"})
	h := s.Handler()
	replies := make(chan int, 2)
	for _, body := range []string{"one", "two"} {
		go func() { replies <- postSong(h, uploadRequest("song.mp3", strings.NewReader(body))).Code }()
	}
	a, b := <-replies, <-replies
	if min(a, b) != 201 || max(a, b) != 409 {
		t.Fatalf("%d %d", a, b)
	}
	stagingEmpty(t, s)
}

type silence struct{}

func (silence) Read(p []byte) (int, error) { clear(p); return len(p), nil }

func TestUploadMemory(t *testing.T) {
	const size = 50 << 20
	s := uploadServer(t, library.Meta{Audio: true, Format: "wav"})
	h := s.Handler()
	r := uploadRequest("song.wav", io.LimitReader(silence{}, size))
	var before, after runtime.MemStats
	runtime.GC()
	runtime.ReadMemStats(&before)
	w := postSong(h, r)
	runtime.ReadMemStats(&after)
	if track := uploadReply(t, w, 201); track.Size != size {
		t.Fatal(track.Size)
	}
	allocated := after.TotalAlloc - before.TotalAlloc
	t.Logf("50 MiB: heap before %d, after %d, total allocated %d bytes", before.HeapAlloc, after.HeapAlloc, allocated)
	if allocated > 4<<20 {
		t.Fatal("upload allocated more than 4 MiB")
	}
}
