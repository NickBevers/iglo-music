package control

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"reflect"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/NickBevers/iglo-music/api"
	"github.com/NickBevers/iglo-music/internal/libclient"
	"github.com/NickBevers/iglo-music/internal/tlscert"
)

type fakePlayer struct {
	mu      sync.Mutex
	state   api.PlayerState
	changed chan struct{}
	call    string
	body    any
	err     error
}

func (p *fakePlayer) State() api.PlayerState { v, _ := p.Snapshot(); return v }
func (p *fakePlayer) Snapshot() (api.PlayerState, <-chan struct{}) {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.changed == nil {
		p.changed = make(chan struct{})
	}
	return p.state, p.changed
}
func (p *fakePlayer) change() {
	p.mu.Lock()
	defer p.mu.Unlock()
	p.state.Version++
	close(p.changed)
	p.changed = make(chan struct{})
}
func (p *fakePlayer) record(call string, body any) error              { p.call, p.body = call, body; return p.err }
func (p *fakePlayer) Play(_ context.Context, v api.PlayRequest) error { return p.record("play", v) }
func (p *fakePlayer) Add(_ context.Context, v api.AddRequest) error   { return p.record("add", v) }
func (p *fakePlayer) Pause() error                                    { return p.record("pause", nil) }
func (p *fakePlayer) Resume() error                                   { return p.record("resume", nil) }
func (p *fakePlayer) Toggle() error                                   { return p.record("toggle", nil) }
func (p *fakePlayer) Stop() error                                     { return p.record("stop", nil) }
func (p *fakePlayer) Next() error                                     { return p.record("next", nil) }
func (p *fakePlayer) Previous() error                                 { return p.record("previous", nil) }
func (p *fakePlayer) Seek(v api.SeekRequest) error                    { return p.record("seek", v) }
func (p *fakePlayer) Jump(v api.IndexRequest) error                   { return p.record("jump", v) }
func (p *fakePlayer) Remove(v api.IndexRequest) error                 { return p.record("remove", v) }
func (p *fakePlayer) Move(v api.MoveRequest) error                    { return p.record("move", v) }
func (p *fakePlayer) Clear() error                                    { return p.record("clear", nil) }
func (p *fakePlayer) Shuffle(v api.ShuffleRequest) error              { return p.record("shuffle", v) }
func (p *fakePlayer) Repeat(v api.RepeatRequest) error                { return p.record("repeat", v) }
func (p *fakePlayer) Volume(v api.VolumeRequest) error                { return p.record("volume", v) }

func newServer(t *testing.T, opts Options) *Server {
	t.Helper()
	if opts.Player == nil {
		opts.Player = &fakePlayer{}
	}
	if opts.LibraryURL == "" {
		opts.LibraryURL = "http://library.invalid"
	}
	s, err := New(opts)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { s.Close() })
	return s
}

func request(s *Server, method, path, body string) *httptest.ResponseRecorder {
	r := httptest.NewRequest(method, path, strings.NewReader(body))
	r.Header.Set("Content-Type", "application/json")
	r.Header.Set("X-Iglo-Request", "1")
	w := httptest.NewRecorder()
	s.Handler().ServeHTTP(w, r)
	return w
}

func TestEveryPlayerCall(t *testing.T) {
	for _, tt := range []struct {
		path, call, body string
		want             any
	}{
		{"/api/play", "play", `{"tracks":["a","b"],"index":1,"shuffle":true}`, api.PlayRequest{Tracks: []string{"a", "b"}, Index: 1, Shuffle: true}},
		{"/api/queue/add", "add", `{"tracks":["c"],"next":true}`, api.AddRequest{Tracks: []string{"c"}, Next: true}},
		{"/api/pause", "pause", "", nil}, {"/api/resume", "resume", "", nil},
		{"/api/toggle", "toggle", "", nil}, {"/api/stop", "stop", "", nil},
		{"/api/next", "next", "", nil}, {"/api/previous", "previous", "", nil},
		{"/api/queue/clear", "clear", "", nil},
		{"/api/seek", "seek", `{"position":12.5}`, api.SeekRequest{Position: 12.5}},
		{"/api/jump", "jump", `{"index":2}`, api.IndexRequest{Index: 2}},
		{"/api/queue/remove", "remove", `{"index":3}`, api.IndexRequest{Index: 3}},
		{"/api/queue/move", "move", `{"from":2,"to":4}`, api.MoveRequest{From: 2, To: 4}},
		{"/api/shuffle", "shuffle", `{"on":true}`, api.ShuffleRequest{On: true}},
		{"/api/repeat", "repeat", `{"mode":"all"}`, api.RepeatRequest{Mode: api.RepeatAll}},
		{"/api/volume", "volume", `{"volume":72}`, api.VolumeRequest{Volume: 72}},
	} {
		t.Run(tt.call, func(t *testing.T) {
			p := &fakePlayer{}
			s := newServer(t, Options{Player: p})
			w := request(s, "POST", tt.path, tt.body)
			if w.Code != 204 || p.call != tt.call || !reflect.DeepEqual(p.body, tt.want) {
				t.Fatalf("status %d body %s call %q value %#v", w.Code, w.Body, p.call, p.body)
			}
			w = request(s, "GET", tt.path, "")
			if w.Code != 405 || w.Header().Get("Allow") != "POST" {
				t.Fatalf("method: %d %s", w.Code, w.Body)
			}
		})
	}
}

func TestStateAndPhoneAuthentication(t *testing.T) {
	p := &fakePlayer{state: api.PlayerState{State: api.Paused, Index: -1, Volume: 80, Version: 42, Error: "upstream-secret"}}
	s := newServer(t, Options{Player: p, Token: "player-secret", LibraryToken: "upstream-secret", Phone: http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) { io.WriteString(w, "phone") })})
	for _, path := range []string{"/", "/phone/app.js"} {
		w := request(s, "GET", path, "")
		if w.Code != 200 || w.Body.String() != "phone" {
			t.Fatalf("phone: %d %s", w.Code, w.Body)
		}
	}
	for _, path := range []string{"/api/state", "/api/events", "/library/api/albums"} {
		if w := request(s, "GET", path, ""); w.Code != 401 {
			t.Fatalf("%s: %d", path, w.Code)
		}
	}
	r := httptest.NewRequest("GET", "/api/state", nil)
	r.Header.Set("Authorization", "Bearer player-secret")
	w := httptest.NewRecorder()
	s.Handler().ServeHTTP(w, r)
	var state api.PlayerState
	if err := json.Unmarshal(w.Body.Bytes(), &state); err != nil {
		t.Fatal(err)
	}
	if w.Code != 200 || state.Version != 42 || state.Error != "[redacted]" {
		t.Fatalf("state: %d %#v", w.Code, state)
	}
	for _, token := range []string{"wrong", "player-secret-more", ""} {
		r.Header.Set("Authorization", "Bearer "+token)
		w = httptest.NewRecorder()
		s.Handler().ServeHTTP(w, r)
		if w.Code != 401 {
			t.Fatalf("bad token: %d", w.Code)
		}
	}
}

func TestWriteGuardAndJSONErrors(t *testing.T) {
	p := &fakePlayer{}
	s := newServer(t, Options{Player: p})
	for _, path := range []string{"/api/pause", "/library/api/playlists"} {
		for _, header := range []string{"", "0", "true"} {
			r := httptest.NewRequest("POST", path, nil)
			r.Header.Set("X-Iglo-Request", header)
			w := httptest.NewRecorder()
			s.Handler().ServeHTTP(w, r)
			if w.Code != 403 {
				t.Fatalf("%s guard: %d", path, w.Code)
			}
		}
	}
	for _, body := range []string{"", "{", "null", `{"oops":1}`, `{"volume":2} {}`, `{"volume":"2"}`, `{"volume":` + strings.Repeat("1", 1<<20) + `}`} {
		w := request(s, "POST", "/api/volume", body)
		if w.Code != 400 || p.call != "" {
			t.Fatalf("body %.50q: %d %s", body, w.Code, w.Body)
		}
		var value map[string]string
		if json.Unmarshal(w.Body.Bytes(), &value) != nil || value["error"] == "" {
			t.Fatalf("bad error: %s", w.Body)
		}
	}
	r := httptest.NewRequest("POST", "/api/play", strings.NewReader(`{}`))
	r.Header.Set("X-Iglo-Request", "1")
	r.Header.Set("Content-Type", "application/jsonish")
	w := httptest.NewRecorder()
	s.Handler().ServeHTTP(w, r)
	if w.Code != 415 {
		t.Fatalf("content type: %d", w.Code)
	}
	if w := request(s, "GET", "/absent", ""); w.Code != 404 || w.Header().Get("Content-Type") != "application/json" {
		t.Fatalf("404: %d", w.Code)
	}
}

func TestCoreErrorsDoNotExposeTokens(t *testing.T) {
	for _, code := range []int{400, 503, 502, 42} {
		s := newServer(t, Options{Player: &fakePlayer{err: errors.New("secret")}, ErrorStatus: func(error) int { return code }})
		w := request(s, "POST", "/api/pause", "")
		want := code
		if code == 42 {
			want = 502
		}
		if w.Code != want || strings.Contains(w.Body.String(), "secret") {
			t.Fatalf("status %d body %s", w.Code, w.Body)
		}
	}
}

type roundTripFunc func(*http.Request) (*http.Response, error)

func (f roundTripFunc) RoundTrip(r *http.Request) (*http.Response, error) { return f(r) }

func TestProxyPreservesPathsAndUsesOnlyLibraryToken(t *testing.T) {
	for _, path := range []string{"/library/api/playlists/A%2FB%20%25%3F?x=%2F", "/library//other.invalid/api/tracks", "/library/api/playlists/%2e%2e"} {
		t.Run(path, func(t *testing.T) {
			var got *http.Request
			s := newServer(t, Options{LibraryURL: "http://library.invalid/base", LibraryToken: "upstream", Token: "incoming", Transport: roundTripFunc(func(r *http.Request) (*http.Response, error) {
				got = r.Clone(r.Context())
				return &http.Response{StatusCode: 201, Header: http.Header{"Content-Type": {"application/json"}}, Body: io.NopCloser(strings.NewReader(`{"ok":true}`))}, nil
			})})
			r := httptest.NewRequest("PUT", path, strings.NewReader(`{"tracks":[]}`))
			r.Header.Set("Authorization", "Bearer incoming")
			r.Header.Set("Proxy-Authorization", "secret")
			r.Header.Set("X-Iglo-Request", "1")
			w := httptest.NewRecorder()
			s.Handler().ServeHTTP(w, r)
			if w.Code != 201 || got == nil {
				t.Fatalf("proxy: %d %s", w.Code, w.Body)
			}
			if got.URL.Host != "library.invalid" || got.Host != "library.invalid" || got.URL.Scheme != "http" {
				t.Fatalf("origin: %s", got.URL)
			}
			if got.URL.EscapedPath() != "/base"+strings.TrimPrefix(r.URL.EscapedPath(), "/library") || got.URL.RawQuery != r.URL.RawQuery {
				t.Fatalf("path: %s", got.URL)
			}
			if got.Header.Get("Authorization") != "Bearer upstream" || got.Header.Get("Proxy-Authorization") != "" {
				t.Fatalf("auth: %v", got.Header)
			}
			if got.Header.Get("X-Iglo-Request") != "1" {
				t.Fatal("missing write guard")
			}
		})
	}
}

// TestProxyPassesCoverSize asks for a small cover through the proxy, as the
// phone does, and checks the size reaches the library and the JPEG comes back.
func TestProxyPassesCoverSize(t *testing.T) {
	var got string
	s := newServer(t, Options{Transport: roundTripFunc(func(r *http.Request) (*http.Response, error) {
		got = r.Method + " " + r.URL.RequestURI()
		return &http.Response{StatusCode: 200, Header: http.Header{"Content-Type": {"image/jpeg"}}, Body: io.NopCloser(strings.NewReader("\xff\xd8jpeg"))}, nil
	})})
	w := httptest.NewRecorder()
	s.Handler().ServeHTTP(w, httptest.NewRequest("GET", "/library/api/albums/abc/cover?size=320", nil))
	if got != "GET /api/albums/abc/cover?size=320" {
		t.Fatalf("upstream got %q", got)
	}
	if w.Code != 200 || w.Body.String() != "\xff\xd8jpeg" || w.Header().Get("Content-Type") != "image/jpeg" {
		t.Fatalf("answer: %d %q %v", w.Code, w.Body, w.Header())
	}
}

func TestProxyUsesPinnedLibraryTransport(t *testing.T) {
	const token = "upstream-secret"
	upstream := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/api/albums" || r.Header.Get("Authorization") != "Bearer "+token {
			t.Error("proxy did not forward the path and library token")
		}
		io.WriteString(w, "[]")
	}))
	defer upstream.Close()
	pin := tlscert.Fingerprint(upstream.Certificate())
	for _, tt := range []struct {
		name string
		code int
		body string
	}{
		{"matching pin", http.StatusOK, "[]"},
		{"wrong pin", http.StatusBadGateway, "the library's key changed"},
	} {
		t.Run(tt.name, func(t *testing.T) {
			c, err := libclient.NewWithFingerprint(upstream.URL, token, fmt.Sprintf("%x", pin))
			if err != nil {
				t.Fatal(err)
			}
			transport := c.ProxyTransport()
			t.Cleanup(transport.CloseIdleConnections)
			s := newServer(t, Options{LibraryURL: upstream.URL, LibraryToken: token, Transport: transport})
			w := request(s, "GET", "/library/api/albums", "")
			if w.Code != tt.code || !strings.Contains(w.Body.String(), tt.body) {
				t.Fatalf("proxy: %d %q", w.Code, w.Body)
			}
		})
		pin[0] ^= 1
	}
}

func TestProxyWithoutLibraryTokenAndSafeFailures(t *testing.T) {
	for _, mode := range []string{"ok", "error", "redirect", "not-modified"} {
		s := newServer(t, Options{Transport: roundTripFunc(func(r *http.Request) (*http.Response, error) {
			if r.Header.Get("Authorization") != "" {
				t.Fatal("inbound token was sent upstream")
			}
			if mode == "error" {
				return nil, errors.New("upstream-secret")
			}
			status := 200
			if mode == "redirect" {
				status = 302
			}
			if mode == "not-modified" {
				status = 304
			}
			return &http.Response{StatusCode: status, Header: http.Header{"Location": {"https://elsewhere.invalid/upstream-secret"}}, Body: io.NopCloser(strings.NewReader(""))}, nil
		})})
		r := httptest.NewRequest("GET", "/library/api/albums", nil)
		r.Header.Set("Authorization", "Bearer incoming")
		w := httptest.NewRecorder()
		s.Handler().ServeHTTP(w, r)
		if mode == "error" || mode == "redirect" {
			if w.Code != 502 || strings.Contains(w.Body.String(), "secret") || w.Header().Get("Location") != "" {
				t.Fatalf("failure: %d %s", w.Code, w.Body)
			}
		}
	}
}

func TestRejectInvalidUpstreamURL(t *testing.T) {
	for _, address := range []string{"", "ftp://host", "http://user:secret@host", "http://host/?token=secret", "http://host/#secret", ":bad"} {
		if _, err := New(Options{Player: &fakePlayer{}, LibraryURL: address}); err == nil || strings.Contains(err.Error(), "secret") {
			t.Fatalf("address %q: %v", address, err)
		}
	}
}

type flushRecorder struct {
	*httptest.ResponseRecorder
	flush func()
}

func (w *flushRecorder) Flush() { w.ResponseRecorder.Flush(); w.flush() }

func TestEventsCaptureBeforeFirstFlushAndCancel(t *testing.T) {
	p := &fakePlayer{}
	s := newServer(t, Options{Player: p})
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	r := httptest.NewRequest("GET", "/api/events", nil).WithContext(ctx)
	w := &flushRecorder{ResponseRecorder: httptest.NewRecorder()}
	count := 0
	w.flush = func() {
		count++
		if count == 1 {
			p.change()
		}
		if count == 2 {
			cancel()
		}
	}
	s.Handler().ServeHTTP(w, r)
	if w.Code != 200 || w.Header().Get("Content-Type") != "text/event-stream" || w.Body.String() != "event: state\ndata:\n\nevent: state\ndata:\n\n" {
		t.Fatalf("events: %d %s", w.Code, w.Body)
	}
}

func TestEventsKeepAliveAndServerClose(t *testing.T) {
	s := newServer(t, Options{KeepAlive: time.Millisecond})
	w := &flushRecorder{ResponseRecorder: httptest.NewRecorder()}
	count := 0
	w.flush = func() {
		count++
		if count == 2 {
			s.Close()
		}
	}
	done := make(chan struct{})
	go func() { s.Handler().ServeHTTP(w, httptest.NewRequest("GET", "/api/events", nil)); close(done) }()
	select {
	case <-done:
	case <-time.After(time.Second):
		t.Fatal("event stream did not close")
	}
	if !strings.Contains(w.Body.String(), ": keepalive\n\n") {
		t.Fatalf("keepalive missing: %s", w.Body)
	}
}

func TestProxyNeverDeletesSongs(t *testing.T) {
	forwarded := []string{}
	s := newServer(t, Options{LibraryToken: "library-token", Transport: roundTripFunc(func(r *http.Request) (*http.Response, error) {
		forwarded = append(forwarded, r.Method+" "+r.URL.Path)
		return &http.Response{StatusCode: 204, Header: http.Header{}, Body: io.NopCloser(strings.NewReader(""))}, nil
	})})
	for _, target := range []string{
		"/library/api/tracks/abc", "/library/api/albums/abc", "/library/api//albums/abc",
		"/library/api/x/../tracks/abc", "/library/api%2Ftracks%2Fabc", "/library/api/%74racks/abc",
	} {
		r := httptest.NewRequest("DELETE", target, nil)
		r.Header.Set("X-Iglo-Request", "1")
		w := httptest.NewRecorder()
		s.Handler().ServeHTTP(w, r)
		if w.Code != http.StatusForbidden {
			t.Errorf("%s: %d", target, w.Code)
		}
	}
	r := httptest.NewRequest("DELETE", "/library/api/playlists/Mix", nil)
	r.Header.Set("X-Iglo-Request", "1")
	s.Handler().ServeHTTP(httptest.NewRecorder(), r)
	if len(forwarded) != 1 || forwarded[0] != "DELETE /api/playlists/Mix" {
		t.Fatalf("forwarded %v", forwarded)
	}
}
