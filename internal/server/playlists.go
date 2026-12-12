package server

import (
	"encoding/json"
	"errors"
	"net/http"
	"strconv"
	"strings"

	"github.com/NickBevers/iglo-music/api"
	"github.com/NickBevers/iglo-music/internal/library"
	"github.com/NickBevers/iglo-music/internal/playlist"
)

func changing(handler http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("X-Iglo-Request") != "1" {
			fail(w, http.StatusForbidden, "X-Iglo-Request: 1 is needed")
			return
		}
		handler(w, r)
	}
}

func (s *Server) playlists(w http.ResponseWriter, r *http.Request) {
	files, err := s.Playlists.List()
	if err != nil {
		fail(w, http.StatusInternalServerError, err.Error())
		return
	}
	x := s.Library.Index()
	out := make([]api.Playlist, 0, len(files))
	for _, file := range files {
		p := playlistView(x, file, false)
		out = append(out, p)
	}
	send(w, out)
}

func playlistView(x *library.Index, file playlist.File, detail bool) api.Playlist {
	p := api.Playlist{Name: file.Name, ID: file.ID, Version: file.Version}
	position := 0
	for _, e := range file.Entries {
		if e.Path == "" {
			p.Missing++
			continue
		}
		if t, ok := x.PlaylistTrackAt(e.Path); ok {
			p.Count++
			if detail {
				p.Tracks = append(p.Tracks, t)
			}
		} else {
			p.Missing++
			if detail {
				missing, ok := x.MissingTrackAt(e.Path)
				if ok {
					missing.Position = position
				} else {
					missing = e.Unavailable(position)
				}
				p.Unavailable = append(p.Unavailable, missing)
			}
		}
		position++
	}
	return p
}

func sendPlaylist(w http.ResponseWriter, status int, p api.Playlist) {
	w.Header().Set("ETag", strconv.Quote(p.Version))
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	json.NewEncoder(w).Encode(p)
}

func (s *Server) playlist(w http.ResponseWriter, r *http.Request) {
	file, err := s.Playlists.Read(r.PathValue("name"))
	if err != nil {
		playlistError(w, err)
		return
	}
	sendPlaylist(w, http.StatusOK, playlistView(s.Library.Index(), file, true))
}

func (s *Server) createPlaylist(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Name string `json:"name"`
	}
	if !receive(w, r, &body) {
		return
	}
	file, err := s.Playlists.Create(body.Name)
	if err != nil {
		playlistError(w, err)
		return
	}
	sendPlaylist(w, http.StatusCreated, api.Playlist{Name: file.Name, ID: file.ID, Version: file.Version})
}

func (s *Server) writePlaylist(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Tracks []string `json:"tracks"`
		Exact  bool     `json:"exact"`
	}
	if !receive(w, r, &body) {
		return
	}
	if len(body.Tracks) > 10000 {
		fail(w, http.StatusBadRequest, "a playlist has at most 10000 tracks")
		return
	}
	var x *library.Index
	file, err := s.Playlists.Update(r.PathValue("name"), ifMatch(r), func(entries []playlist.Entry) ([]playlist.Entry, error) {
		x = s.Library.Index()
		return s.playlistEntries(x, entries, body.Tracks, body.Exact)
	})
	var unknown unknownTrack
	if errors.As(err, &unknown) {
		fail(w, http.StatusBadRequest, "no track with ID "+string(unknown))
		return
	}
	if err != nil {
		s.playlistMutationError(w, file, err)
		return
	}
	sendPlaylist(w, http.StatusOK, playlistView(x, file, true))
}

type unknownTrack string

func (id unknownTrack) Error() string { return "unknown track" }

func (s *Server) playlistEntries(x *library.Index, entries []playlist.Entry, ids []string, exact bool) ([]playlist.Entry, error) {
	unavailable := map[string][]playlist.Entry{}
	var kept []playlist.Entry
	for _, e := range entries {
		if e.Path == "" {
			kept = append(kept, e)
		} else if _, ok := x.PlaylistTrackAt(e.Path); !ok {
			if exact {
				id := library.TrackID(e.Path)
				unavailable[id] = append(unavailable[id], e)
			} else {
				kept = append(kept, e)
			}
		}
	}
	out := make([]playlist.Entry, 0, len(ids)+len(kept))
	for _, id := range ids {
		if track, ok := x.Track(id); ok {
			entry, err := s.Playlists.TrackEntry(track)
			if err != nil {
				return nil, err
			}
			out = append(out, entry)
		} else if lines := unavailable[id]; len(lines) > 0 {
			out = append(out, lines[0])
			if len(lines) > 1 {
				unavailable[id] = lines[1:]
			}
		} else {
			return nil, unknownTrack(id)
		}
	}
	return append(out, kept...), nil
}

func (s *Server) renamePlaylist(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Name string `json:"name"`
	}
	if !receive(w, r, &body) {
		return
	}
	file, err := s.Playlists.Rename(r.PathValue("name"), body.Name, ifMatch(r))
	if err != nil {
		s.playlistMutationError(w, file, err)
		return
	}
	sendPlaylist(w, http.StatusOK, playlistView(s.Library.Index(), file, false))
}

func (s *Server) deletePlaylist(w http.ResponseWriter, r *http.Request) {
	file, err := s.Playlists.Delete(r.PathValue("name"), ifMatch(r))
	if err != nil {
		s.playlistMutationError(w, file, err)
		return
	}
	w.WriteHeader(http.StatusNoContent)
}

func (s *Server) playlistMutationError(w http.ResponseWriter, file playlist.File, err error) {
	if errors.Is(err, playlist.ErrVersion) {
		sendPlaylist(w, http.StatusPreconditionFailed, playlistView(s.Library.Index(), file, true))
		return
	}
	playlistError(w, err)
}

func ifMatch(r *http.Request) string {
	return strings.Join(r.Header.Values("If-Match"), ",")
}
