package main

import (
	"context"
	"crypto/sha256"
	"crypto/tls"
	"errors"
	"fmt"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"syscall"
	"testing"
	"time"

	"github.com/NickBevers/iglo-music/internal/tlscert"
)

func TestRunServesHTTPAndHTTPS(t *testing.T) {
	share := t.TempDir()
	data := t.TempDir()
	const token = "test-library-token"
	tokenFile := filepath.Join(data, "token")
	if err := os.WriteFile(tokenFile, []byte(token+"\n"), 0o600); err != nil {
		t.Fatal(err)
	}

	type binding struct {
		address           string
		readHeaderTimeout time.Duration
	}
	bound := make(chan binding, 2)
	done := make(chan error, 1)
	ctx, cancel := context.WithTimeout(t.Context(), 10*time.Second)
	go func() {
		done <- run(ctx, share, share, data, "127.0.0.1:0", "127.0.0.1:0", tokenFile, 0,
			func(addr net.Addr, srv *http.Server) {
				bound <- binding{addr.String(), srv.ReadHeaderTimeout}
			})
	}()
	defer func() {
		cancel()
		select {
		case err := <-done:
			if err != nil {
				t.Errorf("run: %v", err)
			}
		case <-time.After(6 * time.Second):
			t.Error("run did not stop after cancellation")
		}
	}()

	var fingerprint string
	tlsConfig := &tls.Config{
		MinVersion: tls.VersionTLS12,
		MaxVersion: tls.VersionTLS12,
		// The pin replaces CA and hostname verification for this client.
		InsecureSkipVerify: true,
		VerifyConnection: func(state tls.ConnectionState) error {
			cert := state.PeerCertificates[0]
			if got := cert.Subject.CommonName; got != "iglo-music-library" {
				return fmt.Errorf("unexpected library certificate name %q", got)
			}
			actual := sha256.Sum256(cert.RawSubjectPublicKeyInfo)
			if fmt.Sprintf("%X", actual) != strings.ReplaceAll(fingerprint, " ", "") {
				return errors.New("wrong TLS fingerprint")
			}
			return nil
		},
	}
	transport := &http.Transport{TLSClientConfig: tlsConfig}
	defer transport.CloseIdleConnections()
	client := &http.Client{Transport: transport, Timeout: 3 * time.Second}
	var tlsAddress string
	for _, scheme := range []string{"http", "https"} {
		var listener binding
		select {
		case listener = <-bound:
		case <-ctx.Done():
			t.Fatalf("%s listener did not bind", scheme)
		}
		if listener.readHeaderTimeout != 10*time.Second {
			t.Errorf("%s ReadHeaderTimeout = %v, want 10s", scheme, listener.readHeaderTimeout)
		}
		if scheme == "https" {
			tlsAddress = listener.address
			_, fp, err := tlscert.Load(filepath.Join(data, "tls"))
			if err != nil {
				t.Fatal(err)
			}
			fingerprint = fp
		}
		checkTokenRequests(t, client, scheme+"://"+listener.address, token)
	}

	tls11 := tlsConfig.Clone()
	tls11.MinVersion = tls.VersionTLS11
	tls11.MaxVersion = tls.VersionTLS11
	dialer := &net.Dialer{Timeout: 3 * time.Second}
	conn, err := tls.DialWithDialer(dialer, "tcp", tlsAddress, tls11)
	if err == nil {
		conn.Close()
		t.Fatal("HTTPS accepted TLS 1.1")
	}
	if !strings.Contains(err.Error(), "remote error: tls: protocol version not supported") {
		t.Fatalf("TLS 1.1 handshake failed with an unexpected error: %v", err)
	}
}

func checkTokenRequests(t *testing.T, client *http.Client, url, token string) {
	t.Helper()
	for _, test := range []struct {
		bearer string
		status int
	}{
		{"", http.StatusUnauthorized},
		{"wrong-token", http.StatusUnauthorized},
		{token, http.StatusOK},
	} {
		req, err := http.NewRequest(http.MethodGet, url+"/api/status", nil)
		if err != nil {
			t.Fatal(err)
		}
		if test.bearer != "" {
			req.Header.Set("Authorization", "Bearer "+test.bearer)
		}
		resp, err := client.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		resp.Body.Close()
		if resp.StatusCode != test.status {
			t.Errorf("%s returned HTTP %d, want %d", url, resp.StatusCode, test.status)
		}
	}
}

func TestRunClosesHTTPListenerWhenHTTPSBindFails(t *testing.T) {
	occupied, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer occupied.Close()

	share, data := t.TempDir(), t.TempDir()
	ctx, cancel := context.WithTimeout(t.Context(), 5*time.Second)
	defer cancel()
	var address net.Addr
	err = run(ctx, share, share, data, "127.0.0.1:0", occupied.Addr().String(), "", 0,
		func(addr net.Addr, srv *http.Server) {
			if srv.TLSConfig == nil {
				address = addr
			}
		})
	if !errors.Is(err, syscall.EADDRINUSE) || !strings.HasPrefix(err.Error(), "listen HTTPS:") {
		t.Fatalf("run returned %v, want an HTTPS bind error", err)
	}
	if address == nil {
		t.Fatal("HTTP did not bind before the HTTPS error")
	}
	listener, err := net.Listen("tcp", address.String())
	if err != nil {
		t.Fatalf("HTTP address %s is still in use: %v", address, err)
	}
	defer listener.Close()
}
