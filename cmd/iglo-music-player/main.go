// Command iglo-music-player plays library streams and serves the phone page.
package main

import (
	"context"
	"crypto/tls"
	"errors"
	"flag"
	"fmt"
	"io"
	"log"
	"net"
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
	"github.com/NickBevers/iglo-music/internal/tlscert"
)

const defaultStateFile = "/var/lib/iglo-music-player/state.json"
const maxTokenFileSize = 4 * 1024

type config struct {
	library, libraryTokenFile, device, listen, listenTLS, state, tokenFile string
	libraryFingerprint, pairHost                                           string
}

func main() {
	var cfg config
	flag.StringVar(&cfg.library, "library", "", "address of the library service (required)")
	flag.StringVar(&cfg.libraryFingerprint, "library-fingerprint", "", "public key fingerprint (required for HTTPS)")
	flag.StringVar(&cfg.libraryTokenFile, "library-token-file", "", "file with the library token (optional)")
	flag.StringVar(&cfg.device, "device", output.DefaultDevice, "ALSA output device")
	flag.StringVar(&cfg.listen, "listen", ":8791", "address of the player's API")
	flag.StringVar(&cfg.listenTLS, "listen-tls", ":8793", "HTTPS address of the player's API, empty to turn off TLS")
	flag.StringVar(&cfg.pairHost, "pair-host", "", "preferred host name for QR pairing")
	flag.StringVar(&cfg.state, "state", defaultStateFile, "file for the saved player state")
	flag.StringVar(&cfg.tokenFile, "token-file", "", "file with the player token (optional)")
	fingerprint := flag.Bool("fingerprint", false, "print the TLS fingerprint and exit")
	flag.Parse()
	log.SetFlags(0)
	if *fingerprint {
		_, fp, err := tlscert.Load(tlsDir(cfg.state))
		if errors.Is(err, tlscert.ErrNoPair) {
			log.Fatal("no player TLS pair exists. The service creates the key on its first start with HTTPS enabled.")
		}
		if err != nil {
			log.Fatal(err)
		}
		fmt.Println(fp)
		return
	}
	ctx, cancel := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer cancel()
	if err := run(ctx, cfg, nil); err != nil {
		log.Fatal(err)
	}
}

func tlsDir(state string) string {
	if state == "" {
		state = defaultStateFile
	}
	return filepath.Join(filepath.Dir(state), "tls")
}

func run(ctx context.Context, cfg config, onListen func(httpAddr, httpsAddr net.Addr)) (result error) {
	if !control.ValidPairHost(cfg.pairHost) {
		return errors.New("-pair-host must be a DNS name or an IP address without a zone")
	}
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
	httpServer := &http.Server{
		ReadHeaderTimeout: 10 * time.Second,
		IdleTimeout:       60 * time.Second,
	}
	if cfg.listen == "" {
		cfg.listen = ":http"
	}
	httpListener, err := net.Listen("tcp", cfg.listen)
	if err != nil {
		return err
	}
	defer httpListener.Close()
	servers := []*http.Server{httpServer}
	var tlsListener net.Listener
	var tlsAddr net.Addr
	var httpsServer *http.Server
	pairing := control.PairingOptions{Host: cfg.pairHost, LibraryFingerprint: cfg.libraryFingerprint}
	if cfg.libraryTokenFile != "" {
		pairing.ReadLibraryToken = func() (string, error) { return readToken(cfg.libraryTokenFile) }
	}
	if cfg.listenTLS != "" {
		tlsListener, err = net.Listen("tcp", cfg.listenTLS)
		if err != nil {
			return fmt.Errorf("open HTTPS listener %s: %w", cfg.listenTLS, err)
		}
		defer tlsListener.Close()
		tlsAddr = tlsListener.Addr()
		pair, fp, err := tlscert.LoadOrCreate(tlsDir(cfg.state), "iglo-music-player")
		if err != nil {
			return err
		}
		pairing.Fingerprint = fp
		bound := tlsAddr.(*net.TCPAddr).AddrPort()
		pairing.Port = int(bound.Port())
		pairing.BoundIP = bound.Addr().Unmap()
		httpsServer = &http.Server{
			ReadHeaderTimeout: httpServer.ReadHeaderTimeout,
			IdleTimeout:       httpServer.IdleTimeout,
			TLSConfig: &tls.Config{
				MinVersion:   tls.VersionTLS12,
				Certificates: []tls.Certificate{pair},
			},
		}
		servers = append(servers, httpsServer)
	}
	api, err := control.New(control.Options{
		Player: p, LibraryURL: cfg.library, LibraryToken: libraryToken,
		Token: token, Phone: phone.Handler(), Transport: proxyTransport, Pairing: pairing,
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
	httpServer.Handler = api.Handler()
	if httpsServer != nil {
		httpsServer.Handler = api.HTTPSHandler()
	}

	served := make(chan error, len(servers))
	log.Printf("serving the player on %s", cfg.listen)
	go func() { served <- httpServer.Serve(httpListener) }()
	if tlsListener != nil {
		log.Printf("TLS on %s, fingerprint %s", tlsAddr, pairing.Fingerprint)
		go func() { served <- httpsServer.ServeTLS(tlsListener, "", "") }()
	}
	if onListen != nil {
		onListen(httpListener.Addr(), tlsAddr)
	}
	select {
	case err := <-served:
		if !errors.Is(err, http.ErrServerClosed) {
			result = err
		}
	case <-ctx.Done():
	}
	// SSE requests finish before Shutdown waits for active handlers.
	api.Close()
	shutdown, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	shutdownErrors := make(chan error, len(servers))
	for _, srv := range servers {
		go func() {
			err := srv.Shutdown(shutdown)
			if err != nil {
				srv.Close()
			}
			shutdownErrors <- err
		}()
	}
	for range servers {
		result = errors.Join(result, <-shutdownErrors)
	}
	return result
}

func readToken(path string) (string, error) {
	if path == "" {
		return "", nil
	}
	info, err := os.Stat(path)
	if err != nil {
		return "", errors.New("the token file could not be read")
	}
	if !info.Mode().IsRegular() {
		return "", errors.New("the token file must be a regular file")
	}
	// A file can be replaced between Stat and OpenFile. A FIFO must never wait for a writer.
	file, err := os.OpenFile(path, os.O_RDONLY|syscall.O_NONBLOCK, 0)
	if err != nil {
		return "", errors.New("the token file could not be read")
	}
	defer file.Close()
	info, err = file.Stat()
	if err != nil || !info.Mode().IsRegular() {
		return "", errors.New("the token file must be a regular file")
	}
	raw, err := io.ReadAll(io.LimitReader(file, maxTokenFileSize+1))
	if err != nil {
		return "", errors.New("the token file could not be read")
	}
	if len(raw) > maxTokenFileSize {
		return "", errors.New("the token file exceeds 4 KiB")
	}
	token := strings.Trim(string(raw), " \r\n")
	if len(token) < 16 {
		return "", errors.New("the token has at least 16 characters")
	}
	for _, c := range token {
		if c < ' ' || c > '~' {
			return "", errors.New("the token must contain only printable ASCII characters")
		}
	}
	return token, nil
}
