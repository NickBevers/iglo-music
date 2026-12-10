package control

import (
	"fmt"
	"net/http"
	"time"

	"github.com/NickBevers/iglo-music/api"
)

func (s *Server) events(w http.ResponseWriter, r *http.Request) {
	if _, ok := w.(http.Flusher); !ok {
		fail(w, http.StatusInternalServerError, "streaming is not available")
		return
	}
	// Capture the change channel before opening the stream so no change is lost.
	changed := s.changes()
	w.Header().Set("Content-Type", "text/event-stream")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("X-Accel-Buffering", "no")
	controller := http.NewResponseController(w)
	write := func(event bool) bool {
		// A slow browser must not hold shutdown open forever.
		controller.SetWriteDeadline(time.Now().Add(10 * time.Second))
		var err error
		if event {
			_, err = fmt.Fprintf(w, "event: %s\ndata:\n\n", api.EventState)
		} else {
			_, err = fmt.Fprint(w, ": keepalive\n\n")
		}
		return err == nil && controller.Flush() == nil
	}
	// An initial event covers changes between a client's state read and connect.
	if !write(true) {
		return
	}
	ticker := time.NewTicker(s.opts.KeepAlive)
	defer ticker.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case <-s.ctx.Done():
			return
		case <-changed:
			changed = s.changes()
			if !write(true) {
				return
			}
		case <-ticker.C:
			if !write(false) {
				return
			}
		}
	}
}

func (s *Server) changes() <-chan struct{} {
	// A core that offers this avoids copying the queue for each notification.
	if p, ok := s.opts.Player.(interface{ Changes() <-chan struct{} }); ok {
		return p.Changes()
	}
	_, changed := s.opts.Player.Snapshot()
	return changed
}
