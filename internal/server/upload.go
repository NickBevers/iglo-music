package server

import (
	"encoding/json"
	"errors"
	"net/http"

	"github.com/NickBevers/iglo-music/api"
	"github.com/NickBevers/iglo-music/internal/library"
)

const maxUpload = 1 << 30

func (s *Server) upload(w http.ResponseWriter, r *http.Request) {
	if s.Token == "" {
		fail(w, http.StatusForbidden, "Uploads need a library token. Set one with -token-file.")
		return
	}
	changing(func(w http.ResponseWriter, r *http.Request) {
		s.uploadWithLimit(w, r, maxUpload)
	})(w, r)
}

func (s *Server) uploadWithLimit(w http.ResponseWriter, r *http.Request, limit int64) {
	if r.ContentLength > limit {
		fail(w, http.StatusRequestEntityTooLarge, "the file exceeds 1 GiB")
		return
	}
	req := api.UploadRequest{Name: r.URL.Query().Get("name")}
	result, err := s.Library.Upload(r.Context(), req, http.MaxBytesReader(w, r.Body, limit))
	var tooLarge *http.MaxBytesError
	switch {
	case errors.As(err, &tooLarge):
		fail(w, http.StatusRequestEntityTooLarge, "the file exceeds 1 GiB")
	case errors.Is(err, library.ErrUploadFormat):
		fail(w, http.StatusUnsupportedMediaType, err.Error())
	case errors.Is(err, library.ErrUploadName):
		fail(w, http.StatusBadRequest, err.Error())
	case errors.Is(err, library.ErrNameTaken):
		fail(w, http.StatusConflict, err.Error())
	case err != nil:
		fail(w, http.StatusInternalServerError, "the song could not be saved")
	default:
		w.Header().Set("Content-Type", "application/json")
		if !result.Duplicate {
			w.WriteHeader(http.StatusCreated)
		}
		json.NewEncoder(w).Encode(result)
	}
}
