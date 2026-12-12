package server

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"reflect"
	"strconv"
	"strings"
	"testing"
	"time"

	"github.com/NickBevers/iglo-music/api"
	"github.com/NickBevers/iglo-music/internal/library"
)

func playlistRequest(h http.Handler, method, path, body, match, stamp string) *httptest.ResponseRecorder {
	r := httptest.NewRequest(method, path, strings.NewReader(body))
	r.Header.Set("Content-Type", "application/json")
	r.Header.Set("If-Match", match)
	r.Header.Set("X-Iglo-Request", stamp)
	w := httptest.NewRecorder()
	h.ServeHTTP(w, r)
	return w
}

func decodePlaylist(t *testing.T, w *httptest.ResponseRecorder, code int) api.Playlist {
	t.Helper()
	var p api.Playlist
	if w.Code != code || json.Unmarshal(w.Body.Bytes(), &p) != nil {
		t.Fatalf("want %d, got %d: %s", code, w.Code, w.Body)
	}
	if w.Header().Get("ETag") != strconv.Quote(p.Version) {
		t.Fatalf("ETag %q for version %q", w.Header().Get("ETag"), p.Version)
	}
	return p
}

func playlistBytes(t *testing.T, path string) []byte {
	t.Helper()
	data, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	return data
}

func TestPlaylistVersions(t *testing.T) {
	s := &Server{}
	newFixture(t, meta, s)
	s.Playlists.StateFile = filepath.Join(filepath.Dir(s.Playlists.Dir), "ids.json")
	h := s.Handler()
	const list = "/api/playlists"
	const mix = list + "/Mix"
	body := `{"tracks":["` + library.TrackID("adele.opus") + `"]}`
	p := decodePlaylist(t, playlistRequest(h, "POST", list, `{"name":"Mix"}`, "", "1"), 201)
	path := filepath.Join(s.Playlists.Dir, "Mix.m3u8")
	sum := sha256.Sum256(playlistBytes(t, path))
	if p.Version != hex.EncodeToString(sum[:8]) || p.ID == "" {
		t.Fatalf("create %+v", p)
	}
	get := decodePlaylist(t, playlistRequest(h, "GET", mix, "", "", ""), 200)
	if !reflect.DeepEqual(get, p) {
		t.Fatalf("get %+v, create %+v", get, p)
	}
	w := playlistRequest(h, "GET", list, "", "", "")
	var files []api.Playlist
	if w.Code != 200 || json.Unmarshal(w.Body.Bytes(), &files) != nil || len(files) != 1 || files[0].Version != p.Version || files[0].ID != p.ID {
		t.Fatalf("list %d: %s", w.Code, w.Body)
	}
	saved := decodePlaylist(t, playlistRequest(h, "PUT", mix, body, strconv.Quote(p.Version), "1"), 200)
	if saved.Version == p.Version || saved.ID != p.ID || saved.Count != 1 {
		t.Fatalf("write %+v", saved)
	}

	// A hand edit changes the version without touching the service state.
	if err := os.WriteFile(path, []byte("#EXTM3U\n#EXTINF:12,Missing\n../audio/gone.mp3\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	before := playlistBytes(t, path)
	state := playlistBytes(t, s.Playlists.StateFile)
	for _, change := range []struct{ method, path, body string }{
		{"PUT", mix, body},
		{"POST", mix + "/rename", `{"name":"Party"}`},
		{"DELETE", mix, ""},
	} {
		got := decodePlaylist(t, playlistRequest(h, change.method, change.path, change.body, saved.Version, "1"), 412)
		if got.Name != "Mix" || got.ID != p.ID || got.Version == saved.Version || len(got.Unavailable) != 1 {
			t.Fatalf("conflict %+v", got)
		}
		if !bytes.Equal(playlistBytes(t, path), before) || !bytes.Equal(playlistBytes(t, s.Playlists.StateFile), state) {
			t.Fatal("the conflict changed a file")
		}
	}
	now := decodePlaylist(t, playlistRequest(h, "GET", mix, "", "", ""), 200)
	conflict := decodePlaylist(t, playlistRequest(h, "PUT", mix, body, saved.Version, "1"), 412)
	if !reflect.DeepEqual(conflict, now) {
		t.Fatalf("conflict %+v, get %+v", conflict, now)
	}
	for _, match := range []string{
		"W/" + now.Version,
		"W/" + strconv.Quote(now.Version),
		"W/" + strconv.Quote(now.Version) + ", " + saved.Version,
		strconv.Quote("bad," + now.Version + ",still bad"),
	} {
		decodePlaylist(t, playlistRequest(h, "PUT", mix, body, match, "1"), 412)
	}
	for _, match := range []string{
		now.Version, strings.ToUpper(now.Version), strconv.Quote(strings.ToUpper(now.Version)),
		saved.Version + ", " + strconv.Quote(strings.ToUpper(now.Version)),
		"W/" + strconv.Quote(now.Version) + ", " + now.Version,
		"*",
	} {
		decodePlaylist(t, playlistRequest(h, "PUT", mix, `{"tracks":[]}`, match, "1"), 200)
	}
	saved = decodePlaylist(t, playlistRequest(h, "PUT", mix, body, now.Version, "1"), 200)
	renamed := decodePlaylist(t, playlistRequest(h, "POST", mix+"/rename", `{"name":"Party"}`, "*", "1"), 200)
	if renamed.Name != "Party" || renamed.ID != p.ID || renamed.Version != saved.Version ||
		renamed.Count != 1 || renamed.Missing != 1 || len(renamed.Tracks) != 0 || len(renamed.Unavailable) != 0 {
		t.Fatalf("rename %+v", renamed)
	}
	for _, method := range []string{"PUT", "DELETE", "POST"} {
		path, body := mix, body
		if method == "POST" {
			path, body = mix+"/rename", `{"name":"Party"}`
		}
		if w := playlistRequest(h, method, path, body, "*", "1"); w.Code != 404 {
			t.Fatalf("%s missing: %d %s", method, w.Code, w.Body)
		}
	}
	if w := playlistRequest(h, "DELETE", list+"/Party", "", renamed.Version, "1"); w.Code != 204 {
		t.Fatalf("delete: %d %s", w.Code, w.Body)
	}
}

func TestConcurrentPlaylistWrites(t *testing.T) {
	s := &Server{}
	newFixture(t, meta, s)
	h := s.Handler()
	const path = "/api/playlists/Mix"
	p := decodePlaylist(t, playlistRequest(h, "POST", "/api/playlists", `{"name":"Mix"}`, "", "1"), 201)
	ready := make(chan struct{})
	done := make(chan *httptest.ResponseRecorder, 2)
	for _, track := range []string{"adele.opus", "beatles/1.m4a"} {
		go func() {
			<-ready
			body := `{"tracks":["` + library.TrackID(track) + `"]}`
			done <- playlistRequest(h, "PUT", path, body, p.Version, "1")
		}()
	}
	close(ready)
	a, b := <-done, <-done
	if a.Code == 412 {
		a, b = b, a
	}
	winner := decodePlaylist(t, a, 200)
	conflict := decodePlaylist(t, b, 412)
	if !reflect.DeepEqual(winner, conflict) {
		t.Fatalf("winner %+v, conflict %+v", winner, conflict)
	}
}

func TestExactPlaylistOrderAndPaths(t *testing.T) {
	s := &Server{}
	newFixture(t, meta, s)
	h := s.Handler()
	const mix = "/api/playlists/Mix"
	decodePlaylist(t, playlistRequest(h, "POST", "/api/playlists", `{"name":"Mix"}`, "", "1"), 201)
	path := filepath.Join(s.Playlists.Dir, "Mix.m3u8")
	const original = "#EXTM3U\n../audio/beatles/1.m4a\n#EXTINF:10.25,Band - Song - Live\n../audio/gone.mp3\n#EXTINF:5,Just a title\n../audio/other.mp3\n../audio/../outside.mp3\n../audio/fallback.opus\n../audio/adele.opus\n"
	if err := os.WriteFile(path, []byte(original), 0o644); err != nil {
		t.Fatal(err)
	}
	p := decodePlaylist(t, playlistRequest(h, "GET", mix, "", "", ""), 200)
	want := []api.UnavailableTrack{
		{Position: 1, ID: library.TrackID("gone.mp3"), Title: "Song - Live", Artist: "Band", Duration: 10.25},
		{Position: 2, ID: library.TrackID("other.mp3"), Title: "Just a title", Duration: 5},
		{Position: 3, ID: library.TrackID("fallback.opus"), Title: "fallback"},
	}
	if !reflect.DeepEqual(p.Unavailable, want) || p.Count != 2 || p.Missing != 4 {
		t.Fatalf("playlist %+v", p)
	}

	put := func(exact bool, ids ...string) *httptest.ResponseRecorder {
		t.Helper()
		body, err := json.Marshal(map[string]any{"tracks": ids, "exact": exact})
		if err != nil {
			t.Fatal(err)
		}
		return playlistRequest(h, "PUT", mix, string(body), "", "1")
	}
	for _, id := range []string{library.TrackID("never.mp3"), library.TrackID("../outside.mp3"), "../outside.mp3"} {
		if w := put(true, id); w.Code != 400 {
			t.Fatalf("unexpected ID %q: %d %s", id, w.Code, w.Body)
		}
	}
	if w := put(false, want[0].ID); w.Code != 400 {
		t.Fatalf("old PUT accepted a missing track: %d", w.Code)
	}
	if got := string(playlistBytes(t, path)); got != original {
		t.Fatalf("rejected PUT changed playlist: %s", got)
	}

	p = decodePlaylist(t, put(true, p.Tracks[1].ID, want[0].ID, p.Tracks[0].ID), 200)
	if len(p.Unavailable) != 1 || p.Unavailable[0] != want[0] || p.Count != 2 || p.Missing != 2 {
		t.Fatalf("exact playlist %+v", p)
	}
	data := string(playlistBytes(t, path))
	kept := "#EXTINF:10.25,Band - Song - Live\n../audio/gone.mp3\n"
	if !strings.Contains(data, "../audio/adele.opus\n"+kept) ||
		strings.Contains(data, "other.mp3") || strings.Contains(data, "fallback.opus") ||
		!strings.HasSuffix(data, "../audio/../outside.mp3\n") {
		t.Fatalf("file %s", data)
	}
	p = decodePlaylist(t, put(false, p.Tracks[1].ID, p.Tracks[0].ID), 200)
	if len(p.Unavailable) != 1 || p.Unavailable[0].Position != 2 ||
		!strings.HasSuffix(string(playlistBytes(t, path)), kept+"../audio/../outside.mp3\n") {
		t.Fatalf("legacy playlist %+v", p)
	}
}

func TestPlaylistMutationsNeedRequestHeader(t *testing.T) {
	s := &Server{}
	newFixture(t, meta, s)
	h := s.Handler()
	const list = "/api/playlists"
	const mix = list + "/Mix"
	decodePlaylist(t, playlistRequest(h, "POST", list, `{"name":"Mix"}`, "", "1"), 201)
	for _, change := range []struct{ method, path, body string }{
		{"POST", list, `{"name":"Other"}`},
		{"PUT", mix, `{"tracks":[]}`},
		{"POST", mix + "/rename", `{"name":"Party"}`},
		{"DELETE", mix, ""},
		{"POST", "/api/scan", ""},
	} {
		for _, stamp := range []string{"", "0"} {
			w := playlistRequest(h, change.method, change.path, change.body, "", stamp)
			if w.Code != 403 {
				t.Fatalf("%s %s: %d %s", change.method, change.path, w.Code, w.Body)
			}
		}
	}
}

func TestPlaylistNameTraversalAndSymlinks(t *testing.T) {
	s := &Server{}
	newFixture(t, meta, s)
	h := s.Handler()
	const list = "/api/playlists"
	decodePlaylist(t, playlistRequest(h, "POST", list, `{"name":"Mix"}`, "", "1"), 201)
	outside := filepath.Join(s.Playlists.Dir, "..", "outside.m3u8")
	const original = "#EXTM3U\n../audio/adele.opus\n"
	if err := os.WriteFile(outside, []byte(original), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.Symlink(outside, filepath.Join(s.Playlists.Dir, "Link.m3u8")); err != nil {
		t.Fatal(err)
	}
	for _, method := range []string{"GET", "PUT", "DELETE", "POST"} {
		suffix, body := "", ""
		if method == "PUT" {
			body = `{"tracks":[]}`
		}
		if method == "POST" {
			suffix, body = "/rename", `{"name":"Other"}`
		}
		for name, code := range map[string]int{"..%2Foutside": 400, "Link": 404} {
			w := playlistRequest(h, method, list+"/"+name+suffix, body, "", "1")
			if w.Code != code {
				t.Fatalf("%s %s: %d %s", method, name, w.Code, w.Body)
			}
		}
	}
	w := playlistRequest(h, "POST", list+"/Mix/rename", `{"name":"../outside"}`, "", "1")
	if w.Code != 400 || string(playlistBytes(t, outside)) != original {
		t.Fatalf("rename: %d %s", w.Code, w.Body)
	}
}

func TestPlaylistResolvesMovesUntilSaved(t *testing.T) {
	s := &Server{}
	m := library.Meta{Title: "Song", Artist: "Band", Album: "Album", Duration: 42, Audio: true}
	f := newFixture(t, map[string]library.Meta{"old.opus": m, "new.opus": m, "newer.opus": m}, s)
	h := s.Handler()
	const mix = "/api/playlists/Mix"
	if err := os.Remove(filepath.Join(f.root, "new.opus")); err != nil {
		t.Fatal(err)
	}
	if err := os.Remove(filepath.Join(f.root, "newer.opus")); err != nil {
		t.Fatal(err)
	}
	if err := f.lib.Scan(context.Background()); err != nil {
		t.Fatal(err)
	}
	decodePlaylist(t, playlistRequest(h, "POST", "/api/playlists", `{"name":"Mix"}`, "", "1"), 201)
	p := decodePlaylist(t, playlistRequest(h, "PUT", mix, `{"tracks":["`+library.TrackID("old.opus")+`"]}`, "", "1"), 200)
	path := filepath.Join(s.Playlists.Dir, "Mix.m3u8")
	before := playlistBytes(t, path)
	from := "old.opus"
	for _, to := range []string{"new.opus", "newer.opus"} {
		if err := os.Rename(filepath.Join(f.root, from), filepath.Join(f.root, to)); err != nil {
			t.Fatal(err)
		}
		if err := f.lib.Scan(context.Background()); err != nil {
			t.Fatal(err)
		}
		got := decodePlaylist(t, playlistRequest(h, "GET", mix, "", "", ""), 200)
		if got.Count != 1 || got.Missing != 0 || got.Tracks[0].Path != to || got.Version != p.Version ||
			!bytes.Equal(playlistBytes(t, path), before) {
			t.Fatalf("after move %+v", got)
		}
		from = to
	}
	decodePlaylist(t, playlistRequest(h, "PUT", mix, `{"tracks":["`+library.TrackID(from)+`"],"exact":true}`, p.Version, "1"), 200)
	if data := string(playlistBytes(t, path)); !strings.HasSuffix(data, "../audio/newer.opus\n") {
		t.Fatalf("saved file %s", data)
	}
}

func TestPlaylistUsesRememberedMetadataForUnavailableTrack(t *testing.T) {
	s := &Server{}
	const artist = "Simon - Garfunkel"
	const song = "song.mp3"
	f := newFixture(t, map[string]library.Meta{
		song: {Title: "The Song", Artist: artist, Duration: 61.25, Audio: true},
	}, s)
	data := t.TempDir()
	cache := filepath.Join(data, "library.json")
	scan := func() {
		t.Helper()
		if err := s.Library.Scan(context.Background()); err != nil {
			t.Fatal(err)
		}
	}
	s.Library = library.New(f.root, cache, f.lib.Probe, nil, t.Logf)
	scan()
	h := s.Handler()
	const list = "/api/playlists"
	const mix = list + "/Mix"
	decodePlaylist(t, playlistRequest(h, "POST", list, `{"name":"Mix"}`, "", "1"), 201)
	body := `{"tracks":["` + library.TrackID(song) + `"]}`
	decodePlaylist(t, playlistRequest(h, "PUT", mix, body, "", "1"), 200)

	path := filepath.Join(f.root, song)
	if err := os.Remove(path); err != nil {
		t.Fatal(err)
	}
	scan()
	s.Library = library.New(f.root, cache, f.lib.Probe, nil, t.Logf)
	got := decodePlaylist(t, playlistRequest(h, "GET", mix, "", "", ""), 200)
	want := []api.UnavailableTrack{{ID: library.TrackID(song), Title: "The Song", Artist: artist, Duration: 61.25}}
	if !reflect.DeepEqual(got.Unavailable, want) {
		t.Fatalf("unavailable %+v, want %+v", got.Unavailable, want)
	}

	state := filepath.Join(data, "missing-tracks.json")
	stamp := time.Unix(100, 0)
	if err := os.Chtimes(state, stamp, stamp); err != nil {
		t.Fatal(err)
	}
	scan()
	info, err := os.Stat(state)
	if err != nil || !info.ModTime().Equal(stamp) {
		t.Fatalf("unchanged state was written: %v, %v", info, err)
	}

	if err := os.WriteFile(path, []byte("audio"), 0o644); err != nil {
		t.Fatal(err)
	}
	scan()
	s.Library = library.New(f.root, cache, f.lib.Probe, nil, t.Logf)
	if _, ok := s.Library.Index().MissingTrackAt(song); ok {
		t.Fatal("restored path is still in the missing track state")
	}
}

func TestPlaylistUsesEXTINFForUnavailableUntaggedTrack(t *testing.T) {
	s := &Server{}
	const song = "untagged.mp3"
	f := newFixture(t, map[string]library.Meta{song: {Duration: 199.5, Audio: true}}, s)
	h := s.Handler()
	const mix = "/api/playlists/Mix"
	decodePlaylist(t, playlistRequest(h, "POST", "/api/playlists", `{"name":"Mix"}`, "", "1"), 201)
	path := filepath.Join(s.Playlists.Dir, "Mix.m3u8")
	data := "#EXTM3U\n#EXTINF:200,Real Artist - Real Title\n../audio/" + song + "\n"
	if err := os.WriteFile(path, []byte(data), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.Remove(filepath.Join(f.root, song)); err != nil {
		t.Fatal(err)
	}
	if err := f.lib.Scan(context.Background()); err != nil {
		t.Fatal(err)
	}
	got := decodePlaylist(t, playlistRequest(h, "GET", mix, "", "", ""), 200)
	want := []api.UnavailableTrack{{ID: library.TrackID(song), Title: "Real Title", Artist: "Real Artist", Duration: 200}}
	if !reflect.DeepEqual(got.Unavailable, want) {
		t.Fatalf("unavailable %+v, want %+v", got.Unavailable, want)
	}
}
