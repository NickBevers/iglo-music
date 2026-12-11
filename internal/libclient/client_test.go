package libclient

import (
	"context"
	"crypto/sha256"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math"
	"net/http"
	"net/http/httptest"
	"net/http/httputil"
	"strconv"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"github.com/NickBevers/iglo-music/api"
	"github.com/NickBevers/iglo-music/internal/tlscert"
)

func TestTracksPreservesOrderDuplicatesAndBatches(t *testing.T) {
	var requests atomic.Int32
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		requests.Add(1)
		if r.Header.Get("Authorization") != "Bearer secret" {
			t.Error("token missing")
		}
		if len(r.RequestURI) > 4500 {
			t.Error("unbounded request URI")
		}
		ids := strings.Split(r.URL.Query().Get("ids"), ",")
		var tracks []api.Track
		for i := len(ids) - 1; i >= 0; i-- {
			if ids[i] != "missing" {
				tracks = append(tracks, api.Track{ID: ids[i]})
			}
		}
		json.NewEncoder(w).Encode(tracks)
	}))
	defer server.Close()
	c, err := New(server.URL, "secret")
	if err != nil {
		t.Fatal(err)
	}
	ids := make([]string, 250)
	for i := range ids {
		ids[i] = fmt.Sprintf("track%d", i%17)
	}
	got, err := c.Tracks(context.Background(), ids)
	if err != nil {
		t.Fatal(err)
	}
	for i, tg := range got {
		if tg.ID != ids[i] {
			t.Fatal(i, tg.ID)
		}
	}
	if requests.Load() != 3 {
		t.Fatal(requests.Load())
	}
	if _, err = c.Tracks(context.Background(), []string{"track0", "missing"}); !errors.Is(err, ErrMissingTrack) {
		t.Fatal(err)
	}
}
func TestRejectsUnsafeOriginsAndIDs(t *testing.T) {
	for _, address := range []string{"ftp://host", "http://user:secret@host", "http://host/path", "http://host?token=secret", "http://host#fragment", "//host"} {
		if _, err := New(address, "secret"); err == nil {
			t.Fatal(address)
		}
	}
	c, _ := New("http://localhost:1", "")
	for _, id := range []string{"", "..", "a/b", "a,b", "a%2fb", "a?b", "a\\b", "a\nb"} {
		if _, err := c.Tracks(context.Background(), []string{id}); !errors.Is(err, ErrMissingTrack) {
			t.Fatal(id, err)
		}
	}
}
func TestRedirectCannotSendTokenElsewhere(t *testing.T) {
	var hits atomic.Int32
	destination := httptest.NewServer(http.HandlerFunc(func(http.ResponseWriter, *http.Request) { hits.Add(1) }))
	defer destination.Close()
	server := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer secret" {
			t.Error("initial request did not carry the token")
		}
		http.Redirect(w, r, destination.URL, http.StatusFound)
	}))
	defer server.Close()
	c, err := NewWithFingerprint(server.URL, "secret", fmt.Sprintf("%x", tlscert.Fingerprint(server.Certificate())))
	if err != nil {
		t.Fatal(err)
	}
	_, err = c.Tracks(context.Background(), []string{"a"})
	if err == nil || err.Error() != "library returned status 302" || hits.Load() != 0 {
		t.Fatal(err, hits.Load())
	}
}

func TestPinnedLibraryRequests(t *testing.T) {
	var requests atomic.Int32
	server := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		requests.Add(1)
		if r.Header.Get("Authorization") != "Bearer secret" {
			t.Error("token missing")
		}
		switch r.URL.Path {
		case "/api/tracks":
			io.WriteString(w, `[{"id":"a"}]`)
		case "/api/tracks/a/pcm":
			io.WriteString(w, "pcm")
		default:
			t.Errorf("unexpected request %s", r.URL.Path)
		}
	}))
	defer server.Close()
	for _, tt := range []struct {
		name string
		hash [sha256.Size]byte
		want error
	}{
		{"public key pin", tlscert.Fingerprint(server.Certificate()), nil},
		{"wrong pin", sha256.Sum256(server.Certificate().Raw), ErrKeyChanged},
	} {
		t.Run(tt.name, func(t *testing.T) {
			c, err := NewWithFingerprint(server.URL, "secret", fmt.Sprintf("%X", tt.hash))
			if err != nil {
				t.Fatal(err)
			}
			t.Cleanup(c.http.CloseIdleConnections)
			ctx := context.Background()
			tracks, err := c.Tracks(ctx, []string{"a"})
			if !errors.Is(err, tt.want) || (tt.want == nil && (len(tracks) != 1 || tracks[0].ID != "a")) {
				t.Fatalf("tracks: %v, %v", tracks, err)
			}
			stream, err := c.PCM(ctx, "a", 0)
			if !errors.Is(err, tt.want) {
				t.Fatalf("PCM: %v", err)
			}
			if stream != nil {
				defer stream.Close()
				data, err := io.ReadAll(stream)
				if err != nil || string(data) != "pcm" {
					t.Fatalf("PCM body: %q, %v", data, err)
				}
			}
		})
	}
	if got := requests.Load(); got != 2 {
		t.Fatalf("library received %d requests, want 2", got)
	}
}

func TestParseFingerprint(t *testing.T) {
	plain := strings.Repeat("aBcD", 16)
	spaced := strings.TrimSpace(strings.Repeat("ABCD ", 16))
	colons := strings.ReplaceAll(strings.ToLower(spaced), " ", ":")
	var want [sha256.Size]byte
	for i := 0; i < len(want); i += 2 {
		want[i], want[i+1] = 0xab, 0xcd
	}
	for _, value := range []string{plain, spaced, colons, "\t" + spaced + "\n"} {
		got, err := parseFingerprint(value)
		if err != nil || got != want {
			t.Errorf("parse %q: %x, %v", value, got, err)
		}
	}
	for _, value := range []string{"", plain[:63], plain + "a", "Z" + plain[1:], strings.Replace(spaced, " ", ":", 1), strings.Replace(spaced, " ", "  ", 1), "A " + plain[1:]} {
		if _, err := parseFingerprint(value); err == nil {
			t.Errorf("accepted %q", value)
		}
	}
}

func TestProxyWaitsForSlowLibraryHeaders(t *testing.T) {
	const headerTimeout = 20 * time.Millisecond
	upstream := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		select {
		case <-r.Context().Done():
			return
		case <-time.After(5 * headerTimeout):
			io.WriteString(w, "cover")
		}
	}))
	defer upstream.Close()
	c, err := NewWithFingerprint(upstream.URL, "", fmt.Sprintf("%x", tlscert.Fingerprint(upstream.Certificate())))
	if err != nil {
		t.Fatal(err)
	}
	defer c.http.CloseIdleConnections()
	c.http.Transport.(*http.Transport).ResponseHeaderTimeout = headerTimeout
	if _, err := c.Tracks(context.Background(), []string{"a"}); err == nil || err.Error() != "library did not answer" {
		t.Fatalf("direct request error = %v, want header timeout", err)
	}

	proxy := httputil.NewSingleHostReverseProxy(c.base)
	transport := c.ProxyTransport()
	defer transport.CloseIdleConnections()
	proxy.Transport = transport
	w := httptest.NewRecorder()
	proxy.ServeHTTP(w, httptest.NewRequest(http.MethodGet, "/api/albums/a/cover", nil))
	if w.Code != http.StatusOK || w.Body.String() != "cover" {
		t.Fatalf("proxy returned %d %q", w.Code, w.Body)
	}
}

func TestPCMSineAndCancellation(t *testing.T) {
	canceled := make(chan struct{})
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/api/tracks/a/pcm" || r.URL.Query().Get("start") != "1.25" {
			t.Error(r.URL.String())
		}
		b := make([]byte, 3840)
		for i := 0; i < len(b)/4; i++ {
			v := uint16(int16(10000 * math.Sin(float64(i)*2*math.Pi*440/48000)))
			binary.LittleEndian.PutUint16(b[i*4:], v)
			binary.LittleEndian.PutUint16(b[i*4+2:], v)
		}
		w.Write(b)
		w.(http.Flusher).Flush()
		<-r.Context().Done()
		close(canceled)
	}))
	defer server.Close()
	c, _ := New(server.URL, "secret")
	stream, err := c.PCM(context.Background(), "a", 1.25)
	if err != nil {
		t.Fatal(err)
	}
	b := make([]byte, 3840)
	if n, err := io.ReadFull(stream, b); err != nil || n != 3840 {
		t.Fatal(n, err)
	}
	stream.Close()
	select {
	case <-canceled:
	case <-time.After(3 * time.Second):
		t.Fatal("stream was not canceled")
	}
}
func TestPCMParentCancellationAndHeaderTimeout(t *testing.T) {
	for _, mode := range []string{"context", "headers"} {
		t.Run(mode, func(t *testing.T) {
			server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { <-r.Context().Done() }))
			defer server.Close()
			c, _ := New(server.URL, "secret")
			ctx := context.Background()
			if mode == "headers" {
				c.http.Transport.(*http.Transport).ResponseHeaderTimeout = 20 * time.Millisecond
			} else {
				var cancel context.CancelFunc
				ctx, cancel = context.WithTimeout(ctx, 20*time.Millisecond)
				defer cancel()
			}
			_, err := c.PCM(ctx, "a", 0)
			if err == nil || strings.Contains(err.Error(), "secret") {
				t.Fatal(err)
			}
		})
	}
}
func TestHealthyStreamHasNoTotalDeadline(t *testing.T) {
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.(http.Flusher).Flush()
		for i := 0; i < 5; i++ {
			select {
			case <-r.Context().Done():
				return
			case <-time.After(15 * time.Millisecond):
			}
			io.WriteString(w, strconv.Itoa(i))
			w.(http.Flusher).Flush()
		}
	}))
	defer server.Close()
	c, _ := New(server.URL, "")
	c.http.Transport.(*http.Transport).ResponseHeaderTimeout = 20 * time.Millisecond
	stream, err := c.PCM(context.Background(), "a", 0)
	if err != nil {
		t.Fatal(err)
	}
	defer stream.Close()
	b, err := io.ReadAll(stream)
	if err != nil || string(b) != "01234" {
		t.Fatal(string(b), err)
	}
}
