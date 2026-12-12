// Command iglo-music-library indexes the songs of the Music share and serves
// them to the players. It runs in the Music container of Iglo-OS.
package main

import (
	"context"
	"crypto/tls"
	"errors"
	"flag"
	"fmt"
	"log"
	"net"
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
	"github.com/NickBevers/iglo-music/internal/tlscert"
)

func main() {
	var (
		root        = flag.String("library", "/data/music/audio", "folder of the songs, read-only")
		playlists   = flag.String("playlists", "/data/music/playlists", "folder of the .m3u8 playlists")
		data        = flag.String("data", "/var/lib/iglo-music-library", "folder for the cache, covers and TLS pair")
		listen      = flag.String("listen", ":8790", "HTTP address of the API")
		listenTLS   = flag.String("listen-tls", ":8792", "HTTPS address of the API, empty to turn off TLS")
		fingerprint = flag.Bool("fingerprint", false, "print the TLS fingerprint and exit")
		tokenFile   = flag.String("token-file", "", "file with the token that every request needs (optional)")
		rescan      = flag.Duration("rescan", 15*time.Minute, "how often to look for new songs, 0 for never")
	)
	flag.Parse()
	log.SetFlags(0)
	if *fingerprint {
		_, fp, err := tlscert.LoadOrCreate(filepath.Join(*data, "tls"), "iglo-music-library")
		if err != nil {
			log.Fatal(err)
		}
		fmt.Println(fp)
		return
	}
	if err := run(context.Background(), *root, *playlists, *data, *listen, *listenTLS, *tokenFile, *rescan, nil); err != nil {
		log.Fatal(err)
	}
}

func run(ctx context.Context, root, playlists, data, listen, listenTLS, tokenFile string, rescan time.Duration, onListen func(net.Addr, *http.Server)) error {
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
	var pair tls.Certificate
	var fingerprint string
	if listenTLS != "" {
		var err error
		pair, fingerprint, err = tlscert.LoadOrCreate(filepath.Join(data, "tls"), "iglo-music-library")
		if err != nil {
			return err
		}
	}
	ctx, stop := signal.NotifyContext(ctx, os.Interrupt, syscall.SIGTERM)
	defer stop()

	httpServer := &http.Server{ReadHeaderTimeout: 10 * time.Second}
	servers := []*http.Server{httpServer}
	if listen == "" {
		listen = ":http"
	}
	httpListener, err := net.Listen("tcp", listen)
	if err != nil {
		return fmt.Errorf("listen HTTP: %w", err)
	}
	defer httpListener.Close()
	if onListen != nil {
		onListen(httpListener.Addr(), httpServer)
	}
	var tlsListener net.Listener
	var httpsServer *http.Server
	if listenTLS != "" {
		tlsListener, err = net.Listen("tcp", listenTLS)
		if err != nil {
			return fmt.Errorf("listen HTTPS: %w", err)
		}
		defer tlsListener.Close()
		httpsServer = &http.Server{
			ReadHeaderTimeout: 10 * time.Second,
			TLSConfig: &tls.Config{
				MinVersion:   tls.VersionTLS12,
				Certificates: []tls.Certificate{pair},
			},
		}
		servers = append(servers, httpsServer)
		if onListen != nil {
			onListen(tlsListener.Addr(), httpsServer)
		}
	}

	lib := library.New(root, filepath.Join(data, "library.json"), library.FFprobe, media.Tempo, log.Printf)
	// A scan request during a scan queues one more scan.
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
		Playlists: &playlist.Store{Dir: playlists, Library: root, StateFile: filepath.Join(data, "playlists.json"), Logf: log.Printf},
		Covers:    &media.Covers{Dir: filepath.Join(data, "covers")},
		Token:     token,
		Scan:      scan,
	}
	handler := srv.Handler()
	for _, srv := range servers {
		srv.Handler = handler
	}
	serveErr := make(chan error, 2)
	log.Printf("serving %s on %s", root, loggedAddress(listen, httpListener))
	go func() { serveErr <- httpServer.Serve(httpListener) }()
	if tlsListener != nil {
		log.Printf("TLS on %s, fingerprint %s", loggedAddress(listenTLS, tlsListener), fingerprint)
		go func() { serveErr <- httpsServer.ServeTLS(tlsListener, "", "") }()
	}
	var runErr error
	select {
	case <-ctx.Done():
	case runErr = <-serveErr:
		if errors.Is(runErr, http.ErrServerClosed) {
			runErr = nil
		}
	}
	stop()
	shutdown, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	shutdownErr := make(chan error, len(servers))
	for _, srv := range servers {
		go func() { shutdownErr <- srv.Shutdown(shutdown) }()
	}
	for range servers {
		runErr = errors.Join(runErr, <-shutdownErr)
	}
	return runErr
}

func loggedAddress(address string, listener net.Listener) string {
	if _, port, _ := net.SplitHostPort(address); port == "0" {
		return listener.Addr().String()
	}
	return address
}
