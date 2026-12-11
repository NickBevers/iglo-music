// Package libclient reads tracks and PCM from one fixed library service.
package libclient

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"github.com/NickBevers/iglo-music/api"
)

var ErrMissingTrack = errors.New("a track is missing from the library")

// Client keeps the library token on requests to its configured origin only.
type Client struct {
	base  *url.URL
	token string
	http  *http.Client
}

func New(address, token string) (*Client, error) {
	return NewWithFingerprint(address, token, "")
}

// NewWithFingerprint requires a public key fingerprint for HTTPS.
func NewWithFingerprint(address, token, fingerprint string) (*Client, error) {
	u, err := url.Parse(address)
	if err != nil || u.Host == "" || u.Hostname() == "" || u.ForceQuery || (u.Scheme != "http" && u.Scheme != "https") || u.User != nil || u.RawQuery != "" || u.Fragment != "" || (u.Path != "" && u.Path != "/") {
		return nil, errors.New("library must be an HTTP origin without credentials or a path")
	}
	tlsConfig, err := libraryTLS(u.Scheme, fingerprint)
	if err != nil {
		return nil, err
	}
	t := http.DefaultTransport.(*http.Transport).Clone()
	t.ResponseHeaderTimeout = 10 * time.Second
	if tlsConfig != nil {
		t.TLSClientConfig = tlsConfig
	}
	return &Client{base: u, token: token, http: &http.Client{Transport: t, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}}, nil
}

// ProxyTransport makes a separate transport with the same TLS checks.
// Cover requests can wait for other covers to finish before sending headers.
func (c *Client) ProxyTransport() *http.Transport {
	t := c.http.Transport.(*http.Transport).Clone()
	t.ResponseHeaderTimeout = 0
	return t
}

func (c *Client) request(ctx context.Context, path string, query url.Values) (*http.Response, error) {
	u := *c.base
	u.Path = path
	u.RawPath = ""
	u.RawQuery = query.Encode()
	r, err := http.NewRequestWithContext(ctx, http.MethodGet, u.String(), nil)
	if err != nil {
		return nil, errors.New("could not make library request")
	}
	if c.token != "" {
		r.Header.Set("Authorization", "Bearer "+c.token)
	}
	res, err := c.http.Do(r)
	if err != nil {
		if errors.Is(err, ErrKeyChanged) {
			return nil, ErrKeyChanged
		}
		return nil, errors.New("library did not answer")
	}
	if res.StatusCode != http.StatusOK {
		res.Body.Close()
		return nil, fmt.Errorf("library returned status %d", res.StatusCode)
	}
	return res, nil
}

// Tracks preserves the request order and duplicates. Missing IDs reject the whole request.
func (c *Client) Tracks(ctx context.Context, ids []string) ([]api.Track, error) {
	if len(ids) == 0 {
		return []api.Track{}, nil
	}
	for _, id := range ids {
		if !validID(id) {
			return nil, ErrMissingTrack
		}
	}
	ctx, cancel := context.WithTimeout(ctx, 30*time.Second)
	defer cancel()
	byID := make(map[string]api.Track, len(ids))
	// Batches keep URLs within ordinary HTTP request limits.
	for offset := 0; offset < len(ids); {
		end := offset
		size := 0
		for end < len(ids) && end-offset < 100 && size+len(url.QueryEscape(ids[end])) < 4000 {
			size += len(url.QueryEscape(ids[end])) + 3
			end++
		}
		if end == offset {
			return nil, ErrMissingTrack
		}
		res, err := c.request(ctx, "/api/tracks", url.Values{"ids": {strings.Join(ids[offset:end], ",")}})
		if err != nil {
			return nil, err
		}
		var tracks []api.Track
		err = json.NewDecoder(io.LimitReader(res.Body, 16<<20)).Decode(&tracks)
		res.Body.Close()
		if err != nil {
			return nil, errors.New("library sent invalid tracks")
		}
		for _, t := range tracks {
			byID[t.ID] = t
		}
		offset = end
	}
	result := make([]api.Track, len(ids))
	for i, id := range ids {
		t, ok := byID[id]
		if !ok {
			return nil, ErrMissingTrack
		}
		result[i] = t
	}
	return result, nil
}

func validID(s string) bool {
	return s != "" && !strings.ContainsAny(s, "/,\\?#%\r\n") && s != "." && s != ".."
}

// PCM has a header timeout and a read idle timeout, but no total stream deadline.
func (c *Client) PCM(ctx context.Context, id string, start float64) (io.ReadCloser, error) {
	if !validID(id) {
		return nil, ErrMissingTrack
	}
	if math.IsNaN(start) || math.IsInf(start, 0) || start < 0 {
		return nil, errors.New("invalid stream position")
	}
	ctx, cancel := context.WithCancel(ctx)
	res, err := c.request(ctx, "/api/tracks/"+id+"/pcm", url.Values{"start": {strconv.FormatFloat(start, 'f', -1, 64)}})
	if err != nil {
		cancel()
		return nil, err
	}
	return &stream{ReadCloser: res.Body, cancel: cancel}, nil
}

type stream struct {
	io.ReadCloser
	cancel context.CancelFunc
}

func (s *stream) Read(p []byte) (int, error) {
	timer := time.AfterFunc(15*time.Second, s.cancel)
	defer timer.Stop()
	n, err := s.ReadCloser.Read(p)
	if err != nil && err != io.EOF {
		return n, errors.New("library stream stopped answering")
	}
	return n, err
}
func (s *stream) Close() error { s.cancel(); return s.ReadCloser.Close() }
