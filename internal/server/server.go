// Package server is the HTTP API of the library service. docs/api.md
// describes it.
package server

import (
	"context"
	"crypto/subtle"
	"encoding/json"
	"errors"
	"io"
	"log"
	"net/http"
	"os"
	"strconv"
	"strings"

	"github.com/NickBevers/iglo-music/api"
	"github.com/NickBevers/iglo-music/internal/library"
	"github.com/NickBevers/iglo-music/internal/media"
	"github.com/NickBevers/iglo-music/internal/playlist"
)

// maxStreams is how many songs play at once. A home has a few players; more
// would only be a mistake that takes the CPU of the container.
const maxStreams = 4

// Server serves a library.
type Server struct {
	Library   *library.Library
	Playlists *playlist.Store
	Covers    *media.Covers
	// Token, when set, is needed on every request as a bearer token.
	Token string
	// Scan starts a scan in the background. The service sets it.
	Scan func()
	// PCM is media.PCM; tests replace it.
	PCM func(ctx context.Context, file string, start float64, w io.Writer) error

	streams chan struct{}
}

// Handler is the API.
func (s *Server) Handler() http.Handler {
	s.streams = make(chan struct{}, maxStreams)
	if s.PCM == nil {
		s.PCM = media.PCM
	}
	mux := http.NewServeMux()
	mux.HandleFunc("GET /api/status", func(w http.ResponseWriter, r *http.Request) { send(w, s.Library.Status()) })
	mux.HandleFunc("POST /api/scan", s.scan)
	mux.HandleFunc("GET /api/artists", func(w http.ResponseWriter, r *http.Request) { send(w, s.Library.Index().Artists()) })
	mux.HandleFunc("GET /api/artists/{id}", s.artist)
	mux.HandleFunc("GET /api/artists/{id}/tracks", func(w http.ResponseWriter, r *http.Request) {
		send(w, nonNil(s.Library.Index().ArtistTracks(r.PathValue("id"))))
	})
	mux.HandleFunc("GET /api/albums", func(w http.ResponseWriter, r *http.Request) { send(w, s.Library.Index().Albums()) })
	mux.HandleFunc("GET /api/albums/{id}", s.album)
	mux.HandleFunc("GET /api/albums/{id}/cover", s.cover)
	mux.HandleFunc("GET /api/genres", func(w http.ResponseWriter, r *http.Request) { send(w, s.Library.Index().Genres()) })
	mux.HandleFunc("GET /api/genres/{id}", s.genre)
	mux.HandleFunc("GET /api/genres/{id}/tracks", func(w http.ResponseWriter, r *http.Request) {
		send(w, nonNil(s.Library.Index().GenreTracks(r.PathValue("id"))))
	})
	mux.HandleFunc("GET /api/tracks", s.tracks)
	mux.HandleFunc("GET /api/tracks/{id}", s.track)
	mux.HandleFunc("GET /api/tracks/{id}/pcm", s.pcm)
	mux.HandleFunc("GET /api/tracks/{id}/file", s.file)
	mux.HandleFunc("GET /api/search", s.search)
	mux.HandleFunc("GET /api/playlists", s.playlists)
	mux.HandleFunc("POST /api/playlists", s.createPlaylist)
	mux.HandleFunc("GET /api/playlists/{name}", s.playlist)
	mux.HandleFunc("PUT /api/playlists/{name}", s.writePlaylist)
	mux.HandleFunc("POST /api/playlists/{name}/rename", s.renamePlaylist)
	mux.HandleFunc("DELETE /api/playlists/{name}", s.deletePlaylist)
	return s.auth(mux)
}

// auth checks the token, when there is one.
func (s *Server) auth(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if s.Token != "" {
			got, ok := strings.CutPrefix(r.Header.Get("Authorization"), "Bearer ")
			if !ok || subtle.ConstantTimeCompare([]byte(got), []byte(s.Token)) != 1 {
				fail(w, http.StatusUnauthorized, "a token is needed")
				return
			}
		}
		next.ServeHTTP(w, r)
	})
}

func (s *Server) scan(w http.ResponseWriter, r *http.Request) {
	if s.Scan != nil {
		s.Scan()
	}
	w.WriteHeader(http.StatusAccepted)
}

func (s *Server) artist(w http.ResponseWriter, r *http.Request) {
	if v, ok := s.Library.Index().Artist(r.PathValue("id")); ok {
		send(w, v)
		return
	}
	fail(w, http.StatusNotFound, "no artist with that ID")
}

func (s *Server) album(w http.ResponseWriter, r *http.Request) {
	if v, ok := s.Library.Index().Album(r.PathValue("id")); ok {
		send(w, v)
		return
	}
	fail(w, http.StatusNotFound, "no album with that ID")
}

func (s *Server) genre(w http.ResponseWriter, r *http.Request) {
	if v, ok := s.Library.Index().Genre(r.PathValue("id")); ok {
		send(w, v)
		return
	}
	fail(w, http.StatusNotFound, "no genre with that ID")
}

// tracks are all tracks, or the ones of ?ids=a,b,c in that order, or the
// ones of ?bpm=LO-HI, optionally in ?genre=ID.
func (s *Server) tracks(w http.ResponseWriter, r *http.Request) {
	x := s.Library.Index()
	q := r.URL.Query()
	if bpm := q.Get("bpm"); bpm != "" {
		lo, hi, ok := bpmRange(bpm)
		if !ok {
			fail(w, http.StatusBadRequest, "bpm is a range like 120-130")
			return
		}
		send(w, x.Tempo(lo, hi, q.Get("genre")))
		return
	}
	ids := q.Get("ids")
	if ids == "" {
		send(w, x.Tracks())
		return
	}
	out := []api.Track{}
	for _, id := range strings.Split(ids, ",") {
		if t, ok := x.Track(id); ok {
			out = append(out, t)
		}
	}
	send(w, out)
}

// bpmRange reads "120-130", or "128" for 127 to 129.
func bpmRange(s string) (lo, hi float64, ok bool) {
	a, b, isRange := strings.Cut(s, "-")
	lo, err := strconv.ParseFloat(a, 64)
	if err != nil {
		return 0, 0, false
	}
	hi = lo
	if isRange {
		if hi, err = strconv.ParseFloat(b, 64); err != nil {
			return 0, 0, false
		}
	} else {
		lo, hi = lo-1, hi+1
	}
	return lo, hi, lo > 0 && hi >= lo && hi <= 400
}

func (s *Server) track(w http.ResponseWriter, r *http.Request) {
	if t, ok := s.Library.Index().Track(r.PathValue("id")); ok {
		send(w, t)
		return
	}
	fail(w, http.StatusNotFound, "no track with that ID")
}

// pcm streams a track as raw PCM, from ?start= seconds.
func (s *Server) pcm(w http.ResponseWriter, r *http.Request) {
	t, ok := s.Library.Index().Track(r.PathValue("id"))
	if !ok {
		fail(w, http.StatusNotFound, "no track with that ID")
		return
	}
	start := 0.0
	if v := r.URL.Query().Get("start"); v != "" {
		var err error
		if start, err = strconv.ParseFloat(v, 64); err != nil || start < 0 || start > t.Duration+1 {
			fail(w, http.StatusBadRequest, "start is a number of seconds within the track")
			return
		}
	}
	file, err := s.Library.File(t)
	if err != nil {
		fail(w, http.StatusNotFound, err.Error())
		return
	}
	select {
	case s.streams <- struct{}{}:
		defer func() { <-s.streams }()
	default:
		fail(w, http.StatusServiceUnavailable, "too many songs play at once")
		return
	}
	h := w.Header()
	h.Set("Content-Type", "application/octet-stream")
	h.Set("X-Sample-Rate", strconv.Itoa(api.SampleRate))
	h.Set("X-Channels", strconv.Itoa(api.Channels))
	h.Set("X-Sample-Format", "s16le")
	if err := s.PCM(r.Context(), file, start, w); err != nil && r.Context().Err() == nil {
		// The status is sent with the first bytes; the player sees a short
		// stream and the log says why.
		log.Printf("streaming %s: %v", t.Path, err)
	}
}

// file is the song as it is, for a browser or a phone to play.
func (s *Server) file(w http.ResponseWriter, r *http.Request) {
	t, ok := s.Library.Index().Track(r.PathValue("id"))
	if !ok {
		fail(w, http.StatusNotFound, "no track with that ID")
		return
	}
	path, err := s.Library.File(t)
	if err != nil {
		fail(w, http.StatusNotFound, err.Error())
		return
	}
	f, err := os.Open(path)
	if err != nil {
		fail(w, http.StatusNotFound, "the file is not there")
		return
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil {
		fail(w, http.StatusInternalServerError, err.Error())
		return
	}
	http.ServeContent(w, r, info.Name(), info.ModTime(), f)
}

func (s *Server) cover(w http.ResponseWriter, r *http.Request) {
	size := media.CoverSize
	if q := r.URL.Query(); q.Has("size") {
		n, err := strconv.Atoi(q.Get("size"))
		if err != nil || n < 1 {
			fail(w, http.StatusBadRequest, "size is a number of pixels, from 1")
			return
		}
		size = media.CoverBucket(n)
	}
	x := s.Library.Index()
	album, ok := x.Album(r.PathValue("id"))
	if !ok || album.Cover == "" {
		fail(w, http.StatusNotFound, "no cover")
		return
	}
	t, _ := x.Track(album.Cover)
	path, err := s.Covers.Cover(r.Context(), s.Library, t, size)
	if err != nil {
		log.Printf("cover of %s: %v", t.Path, err)
		fail(w, http.StatusNotFound, "no cover")
		return
	}
	w.Header().Set("Cache-Control", "max-age=86400")
	http.ServeFile(w, r, path)
}

func (s *Server) search(w http.ResponseWriter, r *http.Request) {
	send(w, s.Library.Index().Search(r.URL.Query().Get("q"), 50))
}

func (s *Server) playlists(w http.ResponseWriter, r *http.Request) {
	names, err := s.Playlists.Names()
	if err != nil {
		fail(w, http.StatusInternalServerError, err.Error())
		return
	}
	out := make([]api.Playlist, 0, len(names))
	for _, name := range names {
		p, err := s.readPlaylist(name)
		if err != nil {
			continue
		}
		p.Tracks = nil
		out = append(out, p)
	}
	send(w, out)
}

// readPlaylist reads a playlist with its tracks from the index.
func (s *Server) readPlaylist(name string) (api.Playlist, error) {
	entries, err := s.Playlists.Read(name)
	if err != nil {
		return api.Playlist{}, err
	}
	x := s.Library.Index()
	p := api.Playlist{Name: name, Tracks: []api.Track{}}
	for _, e := range entries {
		if t, ok := x.TrackAt(e.Path); ok && e.Path != "" {
			p.Tracks = append(p.Tracks, t)
		} else {
			p.Missing++
		}
	}
	p.Count = len(p.Tracks)
	return p, nil
}

func (s *Server) playlist(w http.ResponseWriter, r *http.Request) {
	p, err := s.readPlaylist(r.PathValue("name"))
	if err != nil {
		playlistError(w, err)
		return
	}
	send(w, p)
}

func (s *Server) createPlaylist(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Name string `json:"name"`
	}
	if !receive(w, r, &body) {
		return
	}
	if err := s.Playlists.Create(body.Name); err != nil {
		playlistError(w, err)
		return
	}
	w.WriteHeader(http.StatusCreated)
	send(w, api.Playlist{Name: body.Name})
}

// writePlaylist replaces the tracks of a playlist with ?tracks, by ID, in
// order. Adding, removing and moving are all this one call. Lines that point
// outside the library stay at the end, and lines of songs that are gone for
// now stay too, so they play again when the song comes back.
func (s *Server) writePlaylist(w http.ResponseWriter, r *http.Request) {
	name := r.PathValue("name")
	var body struct {
		Tracks []string `json:"tracks"`
	}
	if !receive(w, r, &body) {
		return
	}
	if len(body.Tracks) > 10000 {
		fail(w, http.StatusBadRequest, "a playlist has at most 10000 tracks")
		return
	}
	entries, err := s.Playlists.Read(name)
	if err != nil {
		playlistError(w, err)
		return
	}
	x := s.Library.Index()
	songs := make([]playlist.Song, 0, len(body.Tracks))
	for _, id := range body.Tracks {
		t, ok := x.Track(id)
		if !ok {
			fail(w, http.StatusBadRequest, "no track with ID "+id)
			return
		}
		songs = append(songs, playlist.Song{Path: t.Path, Artist: t.Artist, Title: t.Title, Duration: t.Duration})
	}
	var kept []string
	for _, e := range entries {
		if _, ok := x.TrackAt(e.Path); !ok || e.Path == "" {
			kept = append(kept, e.Line)
		}
	}
	if err := s.Playlists.Write(name, songs, kept); err != nil {
		playlistError(w, err)
		return
	}
	s.playlist(w, r)
}

func (s *Server) renamePlaylist(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Name string `json:"name"`
	}
	if !receive(w, r, &body) {
		return
	}
	if err := s.Playlists.Rename(r.PathValue("name"), body.Name); err != nil {
		playlistError(w, err)
		return
	}
	send(w, api.Playlist{Name: body.Name})
}

func (s *Server) deletePlaylist(w http.ResponseWriter, r *http.Request) {
	if err := s.Playlists.Delete(r.PathValue("name")); err != nil {
		playlistError(w, err)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func playlistError(w http.ResponseWriter, err error) {
	switch {
	case errors.Is(err, playlist.ErrNotFound):
		fail(w, http.StatusNotFound, err.Error())
	case errors.Is(err, playlist.ErrExists):
		fail(w, http.StatusConflict, err.Error())
	case isNameError(err):
		fail(w, http.StatusBadRequest, err.Error())
	default:
		log.Printf("playlist: %v", err)
		fail(w, http.StatusInternalServerError, "the playlist could not be saved")
	}
}

func isNameError(err error) bool { return strings.HasPrefix(err.Error(), "a playlist name") }

// receive reads a JSON body of at most 1 MiB.
func receive(w http.ResponseWriter, r *http.Request, v any) bool {
	if !strings.HasPrefix(r.Header.Get("Content-Type"), "application/json") {
		fail(w, http.StatusUnsupportedMediaType, "send JSON")
		return false
	}
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<20))
	dec.DisallowUnknownFields()
	if err := dec.Decode(v); err != nil {
		fail(w, http.StatusBadRequest, "the body is not the JSON this call takes")
		return false
	}
	return true
}

func send(w http.ResponseWriter, v any) {
	w.Header().Set("Content-Type", "application/json")
	json.NewEncoder(w).Encode(v)
}

func fail(w http.ResponseWriter, code int, message string) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	json.NewEncoder(w).Encode(map[string]string{"error": message})
}

func nonNil[T any](list []T) []T {
	if list == nil {
		return []T{}
	}
	return list
}
