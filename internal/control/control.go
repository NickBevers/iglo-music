// Package control serves the player's API and the library proxy.
package control

import (
	"bytes"
	"context"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/json"
	"errors"
	"io"
	"mime"
	"net/http"
	"net/http/httputil"
	"net/url"
	"path"
	"strings"
	"time"

	"github.com/NickBevers/iglo-music/api"
	"github.com/NickBevers/iglo-music/internal/libclient"
)

// Player is the part of the playback core used by the API.
type Player interface {
	State() api.PlayerState
	Snapshot() (api.PlayerState, <-chan struct{})
	Play(context.Context, api.PlayRequest) error
	Add(context.Context, api.AddRequest) error
	Pause() error
	Resume() error
	Toggle() error
	Stop() error
	Next() error
	Previous() error
	Seek(api.SeekRequest) error
	Jump(api.IndexRequest) error
	Remove(api.IndexRequest) error
	Move(api.MoveRequest) error
	Clear() error
	Shuffle(api.ShuffleRequest) error
	Repeat(api.RepeatRequest) error
	Volume(api.VolumeRequest) error
}

// Options supplies the core, the phone files and the upstream library.
type Options struct {
	Player       Player
	LibraryURL   string
	LibraryToken string
	Token        string
	Phone        http.Handler
	Transport    http.RoundTripper
	Pairing      PairingOptions
	// ErrorStatus maps core errors to HTTP status codes. Unknown errors are 502.
	ErrorStatus func(error) int
	// KeepAlive defaults to the contract's 30 seconds.
	KeepAlive time.Duration
}

// Server owns the event streams. Close it before HTTP shutdown.
type Server struct {
	opts              Options
	proxy             http.Handler
	ctx               context.Context
	cancel            context.CancelFunc
	pair              *pairing
	pairLibraryOrigin string
}

// New validates the fixed upstream address. Request paths never choose a host.
func New(opts Options) (*Server, error) {
	if opts.Player == nil {
		return nil, errors.New("a player is needed")
	}
	u, err := url.Parse(opts.LibraryURL)
	if err != nil || u.Host == "" || (u.Scheme != "http" && u.Scheme != "https") || u.User != nil || u.RawQuery != "" || u.Fragment != "" {
		return nil, errors.New("the library address must be an HTTP or HTTPS URL without credentials, query or fragment")
	}
	if opts.KeepAlive <= 0 {
		opts.KeepAlive = 30 * time.Second
	}
	ctx, cancel := context.WithCancel(context.Background())
	s := &Server{opts: opts, ctx: ctx, cancel: cancel}
	if opts.Pairing.Fingerprint != "" {
		s.pair = newPairing(opts.Pairing)
		if u.Scheme == "https" && u.Hostname() != "" && !u.ForceQuery &&
			(u.EscapedPath() == "" || u.EscapedPath() == "/") && opts.Pairing.LibraryFingerprint != "" {
			s.pairLibraryOrigin = (&url.URL{Scheme: u.Scheme, Host: u.Host}).String()
		}
	}
	s.proxy = &httputil.ReverseProxy{
		Transport: opts.Transport,
		Rewrite: func(pr *httputil.ProxyRequest) {
			// Use EscapedPath so a playlist name containing a slash stays one segment.
			escaped := strings.TrimSuffix(u.EscapedPath(), "/") + strings.TrimPrefix(pr.In.URL.EscapedPath(), "/library")
			path, _ := url.PathUnescape(escaped)
			pr.Out.URL.Scheme = u.Scheme
			pr.Out.URL.Host = u.Host
			pr.Out.URL.Path = path
			pr.Out.URL.RawPath = escaped
			pr.Out.URL.RawQuery = pr.In.URL.RawQuery
			pr.Out.Host = u.Host
			pr.Out.Header.Del("Authorization")
			pr.Out.Header.Del("Proxy-Authorization")
			if opts.LibraryToken != "" {
				pr.Out.Header.Set("Authorization", "Bearer "+opts.LibraryToken)
			}
		},
		ModifyResponse: func(r *http.Response) error {
			// Never let an upstream redirect send a browser to another origin.
			if r.StatusCode >= 300 && r.StatusCode < 400 {
				if r.StatusCode != http.StatusNotModified {
					return errors.New("the library redirected the request")
				}
			}
			r.Header.Del("Authorization")
			r.Header.Del("Proxy-Authorization")
			return nil
		},
		ErrorHandler: func(w http.ResponseWriter, _ *http.Request, err error) {
			message := "the library did not answer"
			if errors.Is(err, libclient.ErrKeyChanged) {
				message = libclient.ErrKeyChanged.Error()
			}
			fail(w, http.StatusBadGateway, message)
		},
	}
	return s, nil
}

// Close ends every event stream. It is safe to call more than once.
func (s *Server) Close() error {
	s.cancel()
	return nil
}

// Handler serves the HTTP listener.
func (s *Server) Handler() http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		s.serveHTTP(w, r, false)
	})
}

// HTTPSHandler serves the HTTPS listener, including pairing.
func (s *Server) HTTPSHandler() http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		s.serveHTTP(w, r, true)
	})
}

func (s *Server) serveHTTP(w http.ResponseWriter, r *http.Request, https bool) {
	if r.URL.Path == "/api/pair" {
		if !https || s.pair == nil {
			fail(w, http.StatusNotFound, "no call here")
			return
		}
		s.redeemPairCode(w, r)
		return
	}
	phone := r.URL.Path == "/" || strings.HasPrefix(r.URL.Path, "/phone/")
	if phone && (r.Method == http.MethodGet || r.Method == http.MethodHead) {
		if s.opts.Phone == nil {
			fail(w, http.StatusNotFound, "no page here")
			return
		}
		s.opts.Phone.ServeHTTP(w, r)
		return
	}
	if s.opts.Token != "" {
		got, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
		a, b := sha256.Sum256([]byte(got)), sha256.Sum256([]byte(s.opts.Token))
		if !ok || subtle.ConstantTimeCompare(a[:], b[:]) != 1 {
			fail(w, http.StatusUnauthorized, "a token is needed")
			return
		}
	}
	if r.Method != http.MethodGet && r.Method != http.MethodHead && r.Method != http.MethodOptions && r.Header.Get("X-Iglo-Request") != "1" {
		fail(w, http.StatusForbidden, "X-Iglo-Request: 1 is needed")
		return
	}
	if r.URL.Path == "/api/pair/code" {
		s.makePairCode(w, r)
		return
	}
	if id, ok := strings.CutPrefix(r.URL.Path, "/api/pair/status/"); ok {
		s.pairStatus(w, r, id)
		return
	}
	if strings.HasPrefix(r.URL.Path, "/library/") {
		// The proxy adds the library token, and the player token is
		// optional. A delete of songs is for good, so it never goes through
		// here: the phone sends it to the library over HTTPS itself.
		if r.Method == http.MethodDelete && libraryDelete(r.URL) {
			fail(w, http.StatusForbidden, "delete songs and albums on the library itself")
			return
		}
		switch r.Method {
		case http.MethodGet, http.MethodHead, http.MethodPost, http.MethodPut, http.MethodDelete:
			s.proxy.ServeHTTP(w, r)
		default:
			methodError(w, "GET, HEAD, POST, PUT, DELETE")
		}
		return
	}
	if r.URL.Path == "/api/state" || r.URL.Path == "/api/events" {
		if r.Method != http.MethodGet {
			methodError(w, "GET")
			return
		}
		if r.URL.Path == "/api/events" {
			s.events(w, r)
			return
		}
		state := s.opts.Player.State()
		state.Error = s.safeError(state.Error)
		send(w, state)
		return
	}
	op := s.operation(r.URL.Path)
	if op == nil {
		fail(w, http.StatusNotFound, "no call here")
		return
	}
	if r.Method != http.MethodPost {
		methodError(w, "POST")
		return
	}
	if err := op(w, r); err != nil {
		code := http.StatusBadGateway
		if s.opts.ErrorStatus != nil {
			code = s.opts.ErrorStatus(err)
		}
		message := "the library did not answer"
		switch code {
		case http.StatusBadRequest:
			message = "the request is not valid for the current queue"
		case http.StatusServiceUnavailable:
			message = "the player is closing"
		default:
			code = http.StatusBadGateway
		}
		fail(w, code, message)
		return
	}
	// A decoder already wrote its error response when it returned false.
}

func (s *Server) safeError(message string) string {
	for _, token := range []string{s.opts.Token, s.opts.LibraryToken} {
		if token != "" {
			message = strings.ReplaceAll(message, token, "[redacted]")
		}
	}
	return message
}

type operation func(http.ResponseWriter, *http.Request) error

func (s *Server) operation(path string) operation {
	p := s.opts.Player
	switch path {
	case "/api/play":
		return bodyOperation(func(ctx context.Context, v api.PlayRequest) error { return p.Play(ctx, v) })
	case "/api/queue/add":
		return bodyOperation(func(ctx context.Context, v api.AddRequest) error { return p.Add(ctx, v) })
	case "/api/seek":
		return bodyOperation(func(_ context.Context, v api.SeekRequest) error { return p.Seek(v) })
	case "/api/jump":
		return bodyOperation(func(_ context.Context, v api.IndexRequest) error { return p.Jump(v) })
	case "/api/queue/remove":
		return bodyOperation(func(_ context.Context, v api.IndexRequest) error { return p.Remove(v) })
	case "/api/queue/move":
		return bodyOperation(func(_ context.Context, v api.MoveRequest) error { return p.Move(v) })
	case "/api/shuffle":
		return bodyOperation(func(_ context.Context, v api.ShuffleRequest) error { return p.Shuffle(v) })
	case "/api/repeat":
		return bodyOperation(func(_ context.Context, v api.RepeatRequest) error { return p.Repeat(v) })
	case "/api/volume":
		return bodyOperation(func(_ context.Context, v api.VolumeRequest) error { return p.Volume(v) })
	}
	var call func() error
	switch path {
	case "/api/pause":
		call = p.Pause
	case "/api/resume":
		call = p.Resume
	case "/api/toggle":
		call = p.Toggle
	case "/api/stop":
		call = p.Stop
	case "/api/next":
		call = p.Next
	case "/api/previous":
		call = p.Previous
	case "/api/queue/clear":
		call = p.Clear
	default:
		return nil
	}
	return func(w http.ResponseWriter, _ *http.Request) error {
		if err := call(); err != nil {
			return err
		}
		w.WriteHeader(http.StatusNoContent)
		return nil
	}
}

func bodyOperation[T any](call func(context.Context, T) error) operation {
	return func(w http.ResponseWriter, r *http.Request) error {
		var body T
		if !receive(w, r, &body, 1<<20) {
			return nil
		}
		if err := call(r.Context(), body); err != nil {
			return err
		}
		w.WriteHeader(http.StatusNoContent)
		return nil
	}
}

func receive(w http.ResponseWriter, r *http.Request, body any, maxBytes int64) bool {
	mediaType, _, err := mime.ParseMediaType(r.Header.Get("Content-Type"))
	if err != nil || mediaType != "application/json" {
		fail(w, http.StatusUnsupportedMediaType, "send JSON")
		return false
	}
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, maxBytes))
	dec.DisallowUnknownFields()
	var raw json.RawMessage
	if err := dec.Decode(&raw); err != nil || bytes.Equal(bytes.TrimSpace(raw), []byte("null")) {
		fail(w, http.StatusBadRequest, "the body is not the JSON this call takes")
		return false
	}
	fields := json.NewDecoder(bytes.NewReader(raw))
	fields.DisallowUnknownFields()
	if err := fields.Decode(body); err != nil {
		fail(w, http.StatusBadRequest, "the body is not the JSON this call takes")
		return false
	}
	var extra any
	if err := dec.Decode(&extra); err != io.EOF {
		fail(w, http.StatusBadRequest, "send one JSON body")
		return false
	}
	return true
}

func methodError(w http.ResponseWriter, allow string) {
	w.Header().Set("Allow", allow)
	fail(w, http.StatusMethodNotAllowed, "this call needs another method")
}

func send(w http.ResponseWriter, value any) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	json.NewEncoder(w).Encode(value)
}

func fail(w http.ResponseWriter, code int, message string) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(code)
	json.NewEncoder(w).Encode(map[string]string{"error": message})
}

// libraryDelete says whether a request deletes songs or albums. It reads
// the escaped path too, so %2F or dot segments can't hide it.
func libraryDelete(u *url.URL) bool {
	for _, raw := range []string{u.Path, u.EscapedPath()} {
		clean := path.Clean("/" + raw)
		if unescaped, err := url.PathUnescape(clean); err == nil {
			clean = path.Clean(unescaped)
		}
		if strings.HasPrefix(clean, "/library/api/tracks/") || strings.HasPrefix(clean, "/library/api/albums/") {
			return true
		}
	}
	return false
}
