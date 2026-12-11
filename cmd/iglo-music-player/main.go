// Command iglo-music-player plays library streams and serves the phone page.
package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"log"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"strings"
	"syscall"
	"time"

	"github.com/NickBevers/iglo-music/internal/control"
	"github.com/NickBevers/iglo-music/internal/libclient"
	"github.com/NickBevers/iglo-music/internal/output"
	"github.com/NickBevers/iglo-music/internal/phone"
	"github.com/NickBevers/iglo-music/internal/player"
)

type config struct {
	library, libraryTokenFile, device, listen, state, tokenFile string
	libraryFingerprint                                          string
}

func main() {
	var cfg config
	flag.StringVar(&cfg.library, "library", "", "address of the library service (required)")
	flag.StringVar(&cfg.libraryFingerprint, "library-fingerprint", "", "public key fingerprint (required for HTTPS)")
	flag.StringVar(&cfg.libraryTokenFile, "library-token-file", "", "file with the library token (optional)")
	flag.StringVar(&cfg.device, "device", output.DefaultDevice, "ALSA output device")
	flag.StringVar(&cfg.listen, "listen", ":8791", "address of the player's API")
	flag.StringVar(&cfg.state, "state", "/var/lib/iglo-music-player/state.json", "file for the saved player state")
	flag.StringVar(&cfg.tokenFile, "token-file", "", "file with the player token (optional)")
	flag.Parse()
	log.SetFlags(0)
	ctx, cancel := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer cancel()
	if err := run(ctx, cfg); err != nil {
		log.Fatal(err)
	}
}

func run(ctx context.Context, cfg config) (result error) {
	if cfg.library == "" {
		return errors.New("set -library to the library service address")
	}
	libraryToken, err := readToken(cfg.libraryTokenFile)
	if err != nil {
		return fmt.Errorf("library token file: %w", err)
	}
	token, err := readToken(cfg.tokenFile)
	if err != nil {
		return fmt.Errorf("player token file: %w", err)
	}
	lib, err := libclient.NewWithFingerprint(cfg.library, libraryToken, cfg.libraryFingerprint)
	if err != nil {
		return err
	}
	if cfg.libraryFingerprint == "" && libraryToken != "" {
		log.Print("warning: the library token travels in plain text over HTTP")
	}
	if cfg.state != "" {
		if err := os.MkdirAll(filepath.Dir(cfg.state), 0o700); err != nil {
			return fmt.Errorf("state folder: %w", err)
		}
	}
	p, err := player.New(player.Options{
		Library: lib,
		OpenOutput: func(ctx context.Context) (output.Output, error) {
			return output.OpenAPLay(ctx, cfg.device)
		},
		StateFile: cfg.state,
	})
	if err != nil {
		return fmt.Errorf("player state: %w", err)
	}
	defer func() { result = errors.Join(result, p.Close()) }()
	proxyTransport := lib.ProxyTransport()
	defer proxyTransport.CloseIdleConnections()
	api, err := control.New(control.Options{
		Player: p, LibraryURL: cfg.library, LibraryToken: libraryToken,
		Token: token, Phone: phone.Handler(), Transport: proxyTransport,
		ErrorStatus: func(err error) int {
			switch {
			case errors.Is(err, player.ErrInvalid):
				return http.StatusBadRequest
			case errors.Is(err, player.ErrClosed):
				return http.StatusServiceUnavailable
			default:
				return http.StatusBadGateway
			}
		},
	})
	if err != nil {
		return err
	}
	defer api.Close()
	srv := &http.Server{
		Addr: cfg.listen, Handler: api.Handler(),
		ReadHeaderTimeout: 10 * time.Second,
		IdleTimeout:       60 * time.Second,
	}
	served := make(chan error, 1)
	go func() { served <- srv.ListenAndServe() }()
	log.Printf("serving the player on %s", cfg.listen)
	select {
	case err := <-served:
		if !errors.Is(err, http.ErrServerClosed) {
			return err
		}
		return nil
	case <-ctx.Done():
	}
	// SSE requests finish before Shutdown waits for active handlers.
	api.Close()
	shutdown, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	if err := srv.Shutdown(shutdown); err != nil {
		srv.Close()
		return err
	}
	return nil
}

func readToken(path string) (string, error) {
	if path == "" {
		return "", nil
	}
	raw, err := os.ReadFile(path)
	if err != nil {
		return "", errors.New("the token file could not be read")
	}
	token := strings.TrimSpace(string(raw))
	if len(token) < 16 {
		return "", errors.New("the token has at least 16 characters")
	}
	if strings.ContainsAny(token, "\r\n") {
		return "", errors.New("the token must fit on one line")
	}
	return token, nil
}
