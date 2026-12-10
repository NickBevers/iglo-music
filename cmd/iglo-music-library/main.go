// Command iglo-music-library indexes the songs of the Music share and serves
// them to the players. It runs in the Music container of Iglo-OS.
package main

import (
	"context"
	"errors"
	"flag"
	"log"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"strings"
	"syscall"
	"time"

	"github.com/NickBevers/iglo-music/internal/library"
	"github.com/NickBevers/iglo-music/internal/media"
	"github.com/NickBevers/iglo-music/internal/playlist"
	"github.com/NickBevers/iglo-music/internal/server"
)

func main() {
	var (
		root      = flag.String("library", "/data/music/audio", "folder of the songs, read-only")
		playlists = flag.String("playlists", "/data/music/playlists", "folder of the .m3u8 playlists")
		data      = flag.String("data", "/var/lib/iglo-music-library", "folder for the cache and the covers")
		listen    = flag.String("listen", ":8790", "address of the API")
		tokenFile = flag.String("token-file", "", "file with the token that every request needs (optional)")
		rescan    = flag.Duration("rescan", 15*time.Minute, "how often to look for new songs, 0 for never")
	)
	flag.Parse()
	log.SetFlags(0)
	if err := run(*root, *playlists, *data, *listen, *tokenFile, *rescan); err != nil {
		log.Fatal(err)
	}
}

func run(root, playlists, data, listen, tokenFile string, rescan time.Duration) error {
	token := ""
	if tokenFile != "" {
		raw, err := os.ReadFile(tokenFile)
		if err != nil {
			return err
		}
		if token = strings.TrimSpace(string(raw)); len(token) < 16 {
			return errors.New("the token has at least 16 characters")
		}
	}
	if err := os.MkdirAll(data, 0o700); err != nil {
		return err
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	lib := library.New(root, filepath.Join(data, "library.json"), library.FFprobe, media.Tempo, log.Printf)
	// A scan asked for while one runs waits as one more, not as many.
	wake := make(chan struct{}, 1)
	scan := func() {
		select {
		case wake <- struct{}{}:
		default:
		}
	}
	go func() {
		var tick <-chan time.Time
		if rescan > 0 {
			ticker := time.NewTicker(rescan)
			defer ticker.Stop()
			tick = ticker.C
		}
		for {
			if err := lib.Scan(ctx); err != nil && ctx.Err() == nil {
				log.Printf("scan: %v", err)
			}
			select {
			case <-ctx.Done():
				return
			case <-wake:
			case <-tick:
			}
		}
	}()

	srv := &server.Server{
		Library:   lib,
		Playlists: &playlist.Store{Dir: playlists, Library: root},
		Covers:    &media.Covers{Dir: filepath.Join(data, "covers")},
		Token:     token,
		Scan:      scan,
	}
	httpServer := &http.Server{Addr: listen, Handler: srv.Handler(), ReadHeaderTimeout: 10 * time.Second}
	go func() {
		<-ctx.Done()
		shutdown, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		httpServer.Shutdown(shutdown)
	}()
	log.Printf("serving %s on %s", root, listen)
	if err := httpServer.ListenAndServe(); !errors.Is(err, http.ErrServerClosed) {
		return err
	}
	return nil
}
