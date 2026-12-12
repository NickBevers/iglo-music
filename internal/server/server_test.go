package server

import (
	"bytes"
	"context"
	"encoding/binary"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"os/exec"
	"path/filepath"
	"slices"
	"strings"
	"testing"

	"github.com/NickBevers/iglo-music/api"
	"github.com/NickBevers/iglo-music/internal/library"
	"github.com/NickBevers/iglo-music/internal/media"
	"github.com/NickBevers/iglo-music/internal/playlist"
)

type fixture struct {
	srv  *httptest.Server
	lib  *library.Library
	root string
}

// newFixture serves a library of the files in meta, read with a fake probe.
func newFixture(t *testing.T, meta map[string]library.Meta, s *Server) *fixture {
	t.Helper()
	share := t.TempDir()
	root := filepath.Join(share, "audio")
	for name := range meta {
		os.MkdirAll(filepath.Dir(filepath.Join(root, name)), 0o755)
		os.WriteFile(filepath.Join(root, name), []byte("audio"), 0o644)
	}
	probe := func(_ context.Context, path string) (library.Meta, error) {
		rel, _ := filepath.Rel(root, path)
		return meta[filepath.ToSlash(rel)], nil
	}
	lib := library.New(root, "", probe, nil, t.Logf)
	if err := lib.Scan(context.Background()); err != nil {
		t.Fatal(err)
	}
	s.Library = lib
	s.Playlists = &playlist.Store{Dir: filepath.Join(share, "playlists"), Library: root}
	s.Covers = &media.Covers{Dir: t.TempDir()}
	srv := httptest.NewServer(s.Handler())
	t.Cleanup(srv.Close)
	return &fixture{srv: srv, lib: lib, root: root}
}

func (f *fixture) call(t *testing.T, method, path string, body any, out any) int {
	t.Helper()
	var reader io.Reader
	if body != nil {
		data, _ := json.Marshal(body)
		reader = bytes.NewReader(data)
	}
	req, _ := http.NewRequest(method, f.srv.URL+path, reader)
	if method != http.MethodGet {
		req.Header.Set("X-Iglo-Request", "1")
	}
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if out != nil && resp.StatusCode < 300 {
		if err := json.NewDecoder(resp.Body).Decode(out); err != nil {
			t.Fatalf("%s %s: %v", method, path, err)
		}
	}
	return resp.StatusCode
}

var meta = map[string]library.Meta{
	"beatles/1.m4a": {Title: "One", Artist: "The Beatles", Album: "Abbey Road", Number: 1, Genres: []string{"Rock"}, Duration: 60, Audio: true, BPM: 100, Analyzed: true},
	"beatles/2.m4a": {Title: "Two", Artist: "The Beatles", Album: "Abbey Road", Number: 2, Genres: []string{"Rock"}, Duration: 90, Audio: true},
	"adele.opus":    {Title: "Blue", Artist: "Adele", Album: "21", Genres: []string{"Pop"}, Duration: 200, Audio: true, BPM: 121, Analyzed: true},
}

func TestBrowse(t *testing.T) {
	f := newFixture(t, meta, &Server{})
	var status api.Status
	if f.call(t, "GET", "/api/status", nil, &status); status.Tracks != 3 || status.Albums != 2 || status.Genres != 2 {
		t.Fatalf("status %+v", status)
	}
	var artists []api.Artist
	f.call(t, "GET", "/api/artists", nil, &artists)
	if len(artists) != 2 || artists[1].Name != "The Beatles" {
		t.Fatalf("artists %+v", artists)
	}
	var artist api.ArtistView
	f.call(t, "GET", "/api/artists/"+artists[1].ID, nil, &artist)
	if len(artist.AlbumList) != 1 {
		t.Fatalf("artist %+v", artist)
	}
	var album api.AlbumView
	f.call(t, "GET", "/api/albums/"+artist.AlbumList[0].ID, nil, &album)
	if len(album.TrackList) != 2 || album.TrackList[0].Title != "One" {
		t.Fatalf("album %+v", album)
	}
	var genres []api.Genre
	f.call(t, "GET", "/api/genres", nil, &genres)
	var rock []api.Track
	f.call(t, "GET", "/api/genres/"+genres[1].ID+"/tracks", nil, &rock)
	if genres[1].Name != "Rock" || len(rock) != 2 {
		t.Fatalf("rock %+v %+v", genres, rock)
	}
	var some []api.Track
	f.call(t, "GET", "/api/tracks?ids="+album.TrackList[1].ID+",nope,"+album.TrackList[0].ID, nil, &some)
	if len(some) != 2 || some[0].Title != "Two" {
		t.Fatalf("tracks by id %+v", some)
	}
	var slow []api.Track
	if code := f.call(t, "GET", "/api/tracks?bpm=118-122", nil, &slow); code != 200 || len(slow) != 1 || slow[0].Title != "Blue" {
		t.Fatalf("bpm list %d %+v", code, slow)
	}
	// 50 BPM finds One at 100, its double; Blue is not rock.
	if code := f.call(t, "GET", "/api/tracks?bpm=50&genre="+genres[1].ID, nil, &slow); code != 200 || len(slow) != 1 || slow[0].Title != "One" {
		t.Fatalf("bpm list in rock %d %+v", code, slow)
	}
	for _, bad := range []string{"fast", "130-120", "0-10", "100-500"} {
		if code := f.call(t, "GET", "/api/tracks?bpm="+bad, nil, nil); code != 400 {
			t.Errorf("bpm=%s: %d", bad, code)
		}
	}
	var found api.SearchResult
	f.call(t, "GET", "/api/search?q=road+two", nil, &found)
	if len(found.Tracks) != 1 || found.Tracks[0].Title != "Two" {
		t.Fatalf("search %+v", found)
	}
	for _, path := range []string{"/api/artists/x", "/api/albums/x", "/api/genres/x", "/api/tracks/x", "/api/tracks/x/pcm", "/api/albums/x/cover"} {
		if code := f.call(t, "GET", path, nil, nil); code != 404 {
			t.Errorf("%s: %d", path, code)
		}
	}
}

// TestCoverSizes asks for covers with and without a size, with a fake
// scaler that says what it was asked.
func TestCoverSizes(t *testing.T) {
	withCover := map[string]library.Meta{
		"a/1.m4a": {Title: "One", Artist: "A", Album: "Pictures", Audio: true, Cover: true},
	}
	s := &Server{}
	f := newFixture(t, withCover, s)
	type call struct {
		src  string
		size int
	}
	var calls []call
	s.Covers.Scale = func(_ context.Context, src string, size int) ([]byte, error) {
		calls = append(calls, call{filepath.Base(src), size})
		return fmt.Appendf([]byte{0xff, 0xd8}, "%d", size), nil
	}
	var albums []api.Album
	f.call(t, "GET", "/api/albums", nil, &albums)
	if len(albums) != 1 || albums[0].Cover == "" {
		t.Fatalf("albums %+v", albums)
	}
	cover := f.srv.URL + "/api/albums/" + albums[0].ID + "/cover"
	get := func(query string) (int, string) {
		t.Helper()
		resp, err := http.Get(cover + query)
		if err != nil {
			t.Fatal(err)
		}
		defer resp.Body.Close()
		body, _ := io.ReadAll(resp.Body)
		return resp.StatusCode, string(body)
	}

	// No size is the full cover, made from the song, as before.
	if code, body := get(""); code != 200 || body != "\xff\xd8600" {
		t.Fatalf("no size: %d %q", code, body)
	}
	if len(calls) != 1 || calls[0].src != "1.m4a" || calls[0].size != 600 {
		t.Fatalf("no size made %+v", calls)
	}
	calls = nil

	// A size goes up to the next of 160, 320 and 600, made from the full
	// cover, and is kept: 200 and 320 make one file.
	for _, c := range []struct {
		query string
		want  int
	}{{"?size=200", 320}, {"?size=320", 320}, {"?size=1", 160}, {"?size=600", 600}, {"?size=4000", 600}} {
		if code, body := get(c.query); code != 200 || body != fmt.Sprintf("\xff\xd8%d", c.want) {
			t.Errorf("%s: %d %q", c.query, code, body)
		}
	}
	info, err := os.Stat(filepath.Join(f.root, "a", "1.m4a"))
	if err != nil {
		t.Fatal(err)
	}
	full := fmt.Sprintf("%s-%d.jpg", albums[0].Cover, info.ModTime().Unix())
	if want := []call{{full, 320}, {full, 160}}; !slices.Equal(calls, want) {
		t.Fatalf("sizes made %+v, want %+v", calls, want)
	}
	files, _ := filepath.Glob(filepath.Join(s.Covers.Dir, "*.jpg"))
	if len(files) != 3 {
		t.Fatalf("cover files %v", files)
	}
	calls = nil

	for _, bad := range []string{"?size=", "?size=0", "?size=-5", "?size=big", "?size=1.5", "?size=99999999999999999999"} {
		if code, _ := get(bad); code != 400 {
			t.Errorf("%s: %d", bad, code)
		}
	}
	if code, _ := get("?size=320"); code != 200 || len(calls) != 0 {
		t.Fatalf("cached: %d %+v", code, calls)
	}
	if code := f.call(t, "GET", "/api/albums/x/cover?size=320", nil, nil); code != 404 {
		t.Fatalf("no album: %d", code)
	}
}

func TestPlaylists(t *testing.T) {
	f := newFixture(t, meta, &Server{})
	var tracks []api.Track
	f.call(t, "GET", "/api/tracks", nil, &tracks)
	if code := f.call(t, "POST", "/api/playlists", map[string]string{"name": "Mix"}, nil); code != 201 {
		t.Fatalf("create: %d", code)
	}
	if code := f.call(t, "POST", "/api/playlists", map[string]string{"name": "../Mix"}, nil); code != 400 {
		t.Fatalf("bad name: %d", code)
	}
	var p api.Playlist
	if code := f.call(t, "PUT", "/api/playlists/Mix", map[string]any{"tracks": []string{tracks[2].ID, tracks[0].ID, tracks[2].ID}}, &p); code != 200 {
		t.Fatalf("write: %d", code)
	}
	if p.Count != 3 || p.Tracks[0].ID != tracks[2].ID || p.Tracks[1].ID != tracks[0].ID {
		t.Fatalf("playlist %+v", p)
	}
	if code := f.call(t, "PUT", "/api/playlists/Mix", map[string]any{"tracks": []string{"nope"}}, nil); code != 400 {
		t.Fatalf("unknown track: %d", code)
	}

	// A song that is gone stays in the file and counts as missing; it plays
	// again when it comes back.
	os.Remove(filepath.Join(f.root, "adele.opus"))
	f.lib.Scan(context.Background())
	p = api.Playlist{}
	f.call(t, "GET", "/api/playlists/Mix", nil, &p)
	// The list was Two, Blue, Two; Blue is gone.
	if p.Count != 2 || p.Missing != 1 {
		t.Fatalf("after removal %+v", p)
	}
	var kept api.Playlist
	f.call(t, "PUT", "/api/playlists/Mix", map[string]any{"tracks": []string{tracks[1].ID}}, &kept)
	os.WriteFile(filepath.Join(f.root, "adele.opus"), []byte("audio"), 0o644)
	f.lib.Scan(context.Background())
	p = api.Playlist{}
	f.call(t, "GET", "/api/playlists/Mix", nil, &p)
	// Now One, then Blue, kept from before and back.
	if p.Count != 2 || p.Missing != 0 || p.Tracks[0].ID != tracks[1].ID || p.Tracks[1].ID != tracks[0].ID {
		t.Fatalf("after return %+v", p)
	}

	var list []api.Playlist
	f.call(t, "GET", "/api/playlists", nil, &list)
	if len(list) != 1 || list[0].Count != 2 || list[0].Tracks != nil {
		t.Fatalf("list %+v", list)
	}
	if code := f.call(t, "POST", "/api/playlists/Mix/rename", map[string]string{"name": "Party"}, nil); code != 200 {
		t.Fatalf("rename: %d", code)
	}
	if code := f.call(t, "DELETE", "/api/playlists/Party", nil, nil); code != 204 {
		t.Fatalf("delete: %d", code)
	}
	if code := f.call(t, "GET", "/api/playlists/Party", nil, nil); code != 404 {
		t.Fatalf("after delete: %d", code)
	}
}

func TestTokenAndStreamLimits(t *testing.T) {
	block := make(chan struct{})
	s := &Server{Token: "0123456789abcdef", PCM: func(ctx context.Context, file string, start float64, w io.Writer) error {
		fmt.Fprintf(w, "%s@%g", filepath.Base(file), start)
		w.(http.Flusher).Flush()
		select {
		case <-block:
		case <-ctx.Done():
		}
		return nil
	}}
	f := newFixture(t, meta, s)
	if code := f.call(t, "GET", "/api/status", nil, nil); code != 401 {
		t.Fatalf("without token: %d", code)
	}
	get := func(path string) *http.Response {
		req, _ := http.NewRequest("GET", f.srv.URL+path, nil)
		req.Header.Set("Authorization", "Bearer 0123456789abcdef")
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		return resp
	}
	var tracks []api.Track
	resp := get("/api/tracks")
	json.NewDecoder(resp.Body).Decode(&tracks)
	resp.Body.Close()
	id := tracks[0].ID
	if resp := get("/api/tracks/" + id + "/pcm?start=999"); resp.StatusCode != 400 {
		t.Fatalf("start past the end: %d", resp.StatusCode)
	}
	var open []*http.Response
	for range maxStreams {
		resp := get("/api/tracks/" + id + "/pcm?start=12.5")
		head := make([]byte, 64)
		n, _ := resp.Body.Read(head)
		if resp.Header.Get("X-Sample-Rate") != "48000" || !strings.HasSuffix(string(head[:n]), "@12.5") {
			t.Fatalf("stream %q %v", head[:n], resp.Header)
		}
		open = append(open, resp)
	}
	if resp := get("/api/tracks/" + id + "/pcm"); resp.StatusCode != 503 {
		t.Fatalf("one stream too many: %d", resp.StatusCode)
	}
	close(block)
	for _, resp := range open {
		io.Copy(io.Discard, resp.Body)
		resp.Body.Close()
	}
}

// TestRealFiles makes tagged songs with FFmpeg, and reads, streams and
// covers them as the service does.
func TestRealFiles(t *testing.T) {
	if _, err := exec.LookPath("ffmpeg"); err != nil {
		t.Skip("no ffmpeg")
	}
	if _, err := exec.LookPath("ffprobe"); err != nil {
		t.Skip("no ffprobe")
	}
	share := t.TempDir()
	root := filepath.Join(share, "audio")
	os.MkdirAll(root, 0o755)
	cover := filepath.Join(share, "cover.png")
	run(t, "ffmpeg", "-v", "error", "-f", "lavfi", "-i", "color=c=red:s=800x800", "-frames:v", "1", cover)
	// An M4A at 44.1 kHz with a cover, as yt-dlp makes them, and an Opus file
	// with its tags on the stream.
	run(t, "ffmpeg", "-v", "error", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100:duration=2", "-i", cover,
		"-map", "0:a", "-map", "1:v", "-c:a", "aac", "-c:v", "png", "-disposition:v", "attached_pic",
		"-metadata", "title=Sine", "-metadata", "artist=Lab", "-metadata", "album=Tones", "-metadata", "genre=Test; Noise", "-metadata", "track=1",
		filepath.Join(root, "sine.m4a"))
	run(t, "ffmpeg", "-v", "error", "-f", "lavfi", "-i", "sine=frequency=220:duration=1", "-c:a", "libopus",
		"-metadata", "title=Low", "-metadata", "artist=Lab", "-metadata", "album=Tones", "-metadata", "track=2",
		filepath.Join(root, "low.opus"))

	// Ten seconds of a kick drum at 120 BPM: a short low thump every half second.
	run(t, "ffmpeg", "-v", "error", "-f", "lavfi", "-i", "aevalsrc=0.8*sin(2*PI*60*t)*exp(-mod(t\\,0.5)*25):s=44100:d=20",
		"-c:a", "aac", "-metadata", "title=Kick", "-metadata", "artist=Lab", "-metadata", "album=Beats", filepath.Join(root, "kick.m4a"))
	lib := library.New(root, filepath.Join(share, "cache.json"), library.FFprobe, media.Tempo, t.Logf)
	if err := lib.Scan(context.Background()); err != nil {
		t.Fatal(err)
	}
	s := &Server{Library: lib, Playlists: &playlist.Store{Dir: filepath.Join(share, "playlists"), Library: root}, Covers: &media.Covers{Dir: filepath.Join(share, "covers")}}
	srv := httptest.NewServer(s.Handler())
	defer srv.Close()

	var beats []api.Track
	getJSON(t, srv.URL+"/api/tracks?bpm=119-121", &beats)
	if len(beats) != 1 || beats[0].Title != "Kick" {
		t.Fatalf("kick at 120 BPM: %+v", beats)
	}
	var albums []api.Album
	getJSON(t, srv.URL+"/api/albums?", &albums)
	albums = slices.DeleteFunc(albums, func(a api.Album) bool { return a.Name == "Beats" })
	if len(albums) != 1 || albums[0].Tracks != 2 || albums[0].Cover == "" || len(albums[0].Genres) != 2 {
		t.Fatalf("albums %+v", albums)
	}
	var album api.AlbumView
	getJSON(t, srv.URL+"/api/albums/"+albums[0].ID, &album)
	sine := album.TrackList[0]
	if sine.Title != "Sine" || sine.Duration < 1.9 || sine.Duration > 2.2 {
		t.Fatalf("sine %+v", sine)
	}

	// Two seconds at 48 kHz stereo 16-bit is about 384000 bytes, resampled
	// from 44.1 kHz.
	resp, err := http.Get(srv.URL + "/api/tracks/" + sine.ID + "/pcm")
	if err != nil {
		t.Fatal(err)
	}
	pcm, _ := io.ReadAll(resp.Body)
	resp.Body.Close()
	frames := len(pcm) / api.BytesPerFrame
	if len(pcm)%api.BytesPerFrame != 0 || frames < 2*api.SampleRate-4800 || frames > 2*api.SampleRate+4800 {
		t.Fatalf("pcm: %d bytes", len(pcm))
	}
	var peak int16
	for i := 0; i+1 < len(pcm); i += 2 {
		peak = max(peak, int16(binary.LittleEndian.Uint16(pcm[i:])))
	}
	if peak < 1000 {
		t.Fatalf("the stream is silent: peak %d", peak)
	}
	// From 1.5 s, a quarter of it is left.
	resp, _ = http.Get(srv.URL + "/api/tracks/" + sine.ID + "/pcm?start=1.5")
	tail, _ := io.ReadAll(resp.Body)
	resp.Body.Close()
	if len(tail) > len(pcm)/3 || len(tail) < len(pcm)/6 {
		t.Fatalf("seek: %d of %d bytes", len(tail), len(pcm))
	}

	resp, _ = http.Get(srv.URL + "/api/albums/" + albums[0].ID + "/cover")
	img, _ := io.ReadAll(resp.Body)
	resp.Body.Close()
	if resp.StatusCode != 200 || !bytes.HasPrefix(img, []byte{0xff, 0xd8}) {
		t.Fatalf("cover: %d, %d bytes", resp.StatusCode, len(img))
	}
	out, _ := exec.Command("ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=width", "-of", "csv=p=0", filepath.Join(share, "covers", mustOne(t, filepath.Join(share, "covers", "*.jpg")))).Output()
	if strings.TrimSpace(string(out)) != "600" {
		t.Fatalf("cover width %q", out)
	}
	resp, _ = http.Get(srv.URL + "/api/albums/" + albums[0].ID + "/cover?size=300")
	img, _ = io.ReadAll(resp.Body)
	resp.Body.Close()
	thumb := filepath.Join(t.TempDir(), "thumb.jpg")
	os.WriteFile(thumb, img, 0o644)
	out, _ = exec.Command("ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=width,height", "-of", "csv=p=0", thumb).Output()
	if resp.StatusCode != 200 || strings.TrimSpace(string(out)) != "320,320" {
		t.Fatalf("small cover: %d, %q", resp.StatusCode, out)
	}

	resp, _ = http.Get(srv.URL + "/api/tracks/" + sine.ID + "/file")
	resp.Body.Close()
	if resp.StatusCode != 200 || resp.Header.Get("Accept-Ranges") != "bytes" {
		t.Fatalf("file: %d %v", resp.StatusCode, resp.Header)
	}
}

func run(t *testing.T, name string, args ...string) {
	t.Helper()
	if out, err := exec.Command(name, args...).CombinedOutput(); err != nil {
		t.Fatalf("%s: %v: %s", name, err, out)
	}
}

func getJSON(t *testing.T, url string, out any) {
	t.Helper()
	resp, err := http.Get(url)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if err := json.NewDecoder(resp.Body).Decode(out); err != nil {
		t.Fatal(err)
	}
}

func mustOne(t *testing.T, pattern string) string {
	t.Helper()
	matches, _ := filepath.Glob(pattern)
	if len(matches) != 1 {
		t.Fatalf("%s: %v", pattern, matches)
	}
	return filepath.Base(matches[0])
}
