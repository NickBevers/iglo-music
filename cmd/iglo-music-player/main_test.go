package main

import (
	"bufio"
	"bytes"
	"context"
	"crypto/sha256"
	"crypto/tls"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"syscall"
	"testing"
	"time"

	"github.com/NickBevers/iglo-music/api"
	"github.com/NickBevers/iglo-music/internal/tlscert"
)

func TestRunWarnsOnceForHTTPWithToken(t *testing.T) {
	const token = "test-library-token"
	tokenFile := filepath.Join(t.TempDir(), "library.token")
	if err := os.WriteFile(tokenFile, []byte(token), 0o600); err != nil {
		t.Fatal(err)
	}
	var output bytes.Buffer
	writer := log.Writer()
	log.SetOutput(&output)
	t.Cleanup(func() { log.SetOutput(writer) })

	for _, tt := range []struct {
		name, address, fingerprint, tokenFile string
		warnings                              int
	}{
		{"HTTP with token", "http://library.invalid:8790", "", tokenFile, 1},
		{"HTTP without token", "http://library.invalid:8790", "", "", 0},
		{"HTTPS with token", "https://library.invalid:8792", strings.Repeat("1234", 16), tokenFile, 0},
	} {
		t.Run(tt.name, func(t *testing.T) {
			output.Reset()
			err := run(context.Background(), config{
				library: tt.address, libraryFingerprint: tt.fingerprint, libraryTokenFile: tt.tokenFile, listen: "invalid-listen-address",
			}, nil)
			if err == nil || !strings.Contains(err.Error(), "missing port") {
				t.Fatalf("got %v, want a listen address error", err)
			}
			if logs := output.String(); strings.Count(logs, "the library token travels in plain text") != tt.warnings || strings.Contains(logs, token) {
				t.Fatal("unexpected startup log")
			}
		})
	}
}

func TestRunRejectsInvalidLibraryTLSConfig(t *testing.T) {
	for _, tt := range []struct {
		name, address, fingerprint, message string
	}{
		{"missing fingerprint", "https://library.invalid:8792", "", "an HTTPS library address requires -library-fingerprint"},
		{"pin over HTTP", "http://library.invalid:8790", strings.Repeat("1234", 16), "-library-fingerprint requires an HTTPS library address"},
		{"invalid fingerprint", "https://library.invalid:8792", "broken", "invalid -library-fingerprint"},
	} {
		t.Run(tt.name, func(t *testing.T) {
			err := run(context.Background(), config{
				library: tt.address, libraryFingerprint: tt.fingerprint, listen: "invalid-listen-address",
			}, nil)
			if err == nil || !strings.Contains(err.Error(), tt.message) {
				t.Fatalf("got %v, want %q", err, tt.message)
			}
		})
	}
}

func TestRunValidatesPairHost(t *testing.T) {
	for _, tt := range []struct {
		host    string
		message string
	}{
		{"a/b", "-pair-host must be a DNS name or an IP address without a zone"},
		{"x@10.0.0.2", "-pair-host must be a DNS name or an IP address without a zone"},
		{"fe80::1%wlan0", "-pair-host must be a DNS name or an IP address without a zone"},
		{"pi.example", "missing port"},
		{"10.0.0.2", "missing port"},
		{"2001:db8::1", "missing port"},
	} {
		t.Run(tt.host, func(t *testing.T) {
			err := run(t.Context(), config{
				library: "http://library.invalid:8790", listen: "invalid-listen-address", pairHost: tt.host,
			}, nil)
			if err == nil || !strings.Contains(err.Error(), tt.message) {
				t.Fatalf("got %v, want %q", err, tt.message)
			}
		})
	}
}

func TestRunHTTPS(t *testing.T) {
	dir := t.TempDir()
	cfg := config{
		library: "http://library.invalid:8790", listen: "127.0.0.1:0", listenTLS: "127.0.0.1:0",
		state: filepath.Join(dir, "state.json"), pairHost: "player.example",
	}
	const token = "test-player-token"
	const originalLibraryToken = "original-test-library-token"
	const rotatedLibraryToken = "rotated-test-library-token"
	tokenFile := filepath.Join(dir, "player.token")
	if err := os.WriteFile(tokenFile, []byte(token), 0o600); err != nil {
		t.Fatal(err)
	}
	var logs bytes.Buffer
	writer := log.Writer()
	log.SetOutput(&logs)
	t.Cleanup(func() { log.SetOutput(writer) })

	var firstFingerprint string
	for _, withToken := range []bool{false, true} {
		logs.Reset()
		if withToken {
			cfg.tokenFile = tokenFile
			cfg.library = "https://library.invalid:8792"
			cfg.libraryFingerprint = strings.Repeat("1234", 16)
			cfg.libraryTokenFile = filepath.Join(dir, "library.token")
			if err := os.WriteFile(cfg.libraryTokenFile, []byte(originalLibraryToken), 0o600); err != nil {
				t.Fatal(err)
			}
		}
		httpAddr, httpsAddr, stop := startPlayer(t, cfg)
		if httpsAddr == nil {
			t.Fatal("HTTPS listener did not start")
		}
		_, fingerprint, err := tlscert.Load(tlsDir(cfg.state))
		if err != nil {
			t.Fatal(err)
		}
		if withToken && fingerprint != firstFingerprint {
			t.Fatal("fingerprint changed after restart")
		}
		firstFingerprint = fingerprint
		pin := strings.ReplaceAll(fingerprint, " ", "")
		transport := &http.Transport{TLSClientConfig: &tls.Config{
			InsecureSkipVerify: true,
			VerifyConnection: func(state tls.ConnectionState) error {
				cert := state.PeerCertificates[0]
				if got := cert.Subject.CommonName; got != "iglo-music-player" {
					return fmt.Errorf("unexpected player certificate name %q", got)
				}
				sum := sha256.Sum256(cert.RawSubjectPublicKeyInfo)
				if got := fmt.Sprintf("%X", sum); got != pin {
					return fmt.Errorf("unexpected public key fingerprint %s", got)
				}
				return nil
			},
		}}
		defer transport.CloseIdleConnections()
		client := &http.Client{Transport: transport, Timeout: 3 * time.Second}
		base := "https://" + httpsAddr.String()
		bearer := ""
		if withToken {
			checkPlayerStatus(t, client, http.MethodGet, base+"/api/state", "", http.StatusUnauthorized)
			bearer = token
			checkPlayerStatus(t, client, http.MethodPost, base+"/api/stop", bearer, http.StatusForbidden)
		}
		checkPlayerStatus(t, client, http.MethodGet, base+"/api/state", bearer, http.StatusOK)
		checkPlayerStatus(t, client, http.MethodGet, "http://"+httpAddr.String()+"/api/state", bearer, http.StatusOK)
		var code api.PairCode
		httpBase := "http://" + httpAddr.String()
		playerPairPost(t, client, httpBase+"/api/pair/code", bearer, "", http.StatusOK, &code)
		wantOrigin := fmt.Sprintf("https://player.example:%d", httpsAddr.(*net.TCPAddr).Port)
		if code.Code == "" || code.Fingerprint != fingerprint {
			t.Fatal("pairing code is missing the listener details")
		}
		if len(code.Origins) != 2 || code.Origins[0] != wantOrigin || code.Origins[1] != base {
			t.Fatalf("pairing origins = %v, want %v", code.Origins, []string{wantOrigin, base})
		}
		bodyJSON, err := json.Marshal(api.PairRequest{Code: code.Code})
		if err != nil {
			t.Fatal(err)
		}
		playerPairPost(t, client, httpBase+"/api/pair", "", string(bodyJSON), http.StatusNotFound, nil)
		if withToken {
			if err := os.WriteFile(cfg.libraryTokenFile, []byte(rotatedLibraryToken+"\n"), 0o600); err != nil {
				t.Fatal(err)
			}
		}
		var paired api.PairToken
		playerPairPost(t, client, base+"/api/pair", "", string(bodyJSON), http.StatusOK, &paired)
		if paired.Token != bearer {
			t.Fatal("wrong pairing token")
		}
		if withToken {
			want := api.PairLibrary{Origin: cfg.library, Fingerprint: cfg.libraryFingerprint, Token: rotatedLibraryToken}
			if paired.Library == nil || *paired.Library != want {
				t.Fatal("wrong library pairing details")
			}
			checkPairingWithInvalidLibraryTokenFile(t, client, base, bearer, cfg.libraryTokenFile)
		} else if paired.Library != nil {
			t.Fatal("HTTP library appeared in the pairing response")
		}
		status := requestPlayer(t, client, http.MethodGet, httpBase+"/api/pair/status/"+code.Status, bearer, http.StatusOK)
		statusBody, err := io.ReadAll(status.Body)
		status.Body.Close()
		if err != nil {
			t.Fatal(err)
		}
		for _, secret := range []string{token, rotatedLibraryToken, code.Code, code.URI} {
			if bytes.Contains(statusBody, []byte(secret)) {
				t.Fatal("pairing status exposed pairing details")
			}
		}
		phone := requestPlayer(t, client, http.MethodGet, base+"/", "", http.StatusOK)
		body, err := io.ReadAll(phone.Body)
		phone.Body.Close()
		if err != nil || bytes.Contains(body, []byte(token)) || bytes.Contains(body, []byte(rotatedLibraryToken)) {
			t.Fatal("could not read the phone page or it exposed the token")
		}
		events := requestPlayer(t, client, http.MethodGet, base+"/api/events", bearer, http.StatusOK)
		event, err := bufio.NewReader(events.Body).ReadString('\n')
		if err != nil || event != "event: state\n" {
			events.Body.Close()
			t.Fatalf("first event = %q, error = %v", event, err)
		}
		stop()
		events.Body.Close()
		line := fmt.Sprintf("TLS on %s, fingerprint %s\n", httpsAddr, fingerprint)
		if got := logs.String(); !strings.Contains(got, line) || strings.Contains(got, dir) ||
			strings.Contains(got, token) || strings.Contains(got, code.Code) || strings.Contains(got, code.Status) ||
			strings.Contains(got, originalLibraryToken) || strings.Contains(got, rotatedLibraryToken) {
			t.Fatal("unexpected player log")
		}
	}
}

func checkPairingWithInvalidLibraryTokenFile(t *testing.T, client *http.Client, base, bearer, path string) {
	t.Helper()
	tests := []struct {
		name     string
		setToken func() error
	}{
		{"missing file", func() error { return os.Remove(path) }},
		{"short token", func() error { return os.WriteFile(path, []byte("short"), 0o600) }},
		{"oversized file", func() error {
			return os.WriteFile(path, bytes.Repeat([]byte("a"), maxTokenFileSize+1), 0o600)
		}},
		{"nonprintable token", func() error {
			return os.WriteFile(path, []byte("invalid\ttest_library_token"), 0o600)
		}},
		{"FIFO", func() error {
			if err := os.Remove(path); err != nil {
				return err
			}
			return syscall.Mkfifo(path, 0o600)
		}},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			if err := tt.setToken(); err != nil {
				t.Fatal(err)
			}
			var code api.PairCode
			playerPairPost(t, client, base+"/api/pair/code", bearer, "", http.StatusOK, &code)
			body, err := json.Marshal(api.PairRequest{Code: code.Code})
			if err != nil {
				t.Fatal(err)
			}
			var paired api.PairToken
			playerPairPost(t, client, base+"/api/pair", "", string(body), http.StatusOK, &paired)
			if paired.Token != bearer || paired.Library != nil {
				t.Fatal("expected only the player token")
			}
		})
	}
}

func playerPairPost(t *testing.T, client *http.Client, url, token, body string, status int, out any) {
	t.Helper()
	req, err := http.NewRequest(http.MethodPost, url, strings.NewReader(body))
	if err != nil {
		t.Fatal(err)
	}
	req.Header.Set("X-Iglo-Request", "1")
	req.Header.Set("Content-Type", "application/json")
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	resp, err := client.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != status {
		t.Fatalf("%s returned %d, want %d", url, resp.StatusCode, status)
	}
	if out != nil {
		if err := json.NewDecoder(resp.Body).Decode(out); err != nil {
			t.Fatal("invalid pairing response")
		}
	}
}

func TestRunWithHTTPSDisabled(t *testing.T) {
	dir := t.TempDir()
	httpAddr, httpsAddr, stop := startPlayer(t, config{
		library: "http://library.invalid:8790", listen: "127.0.0.1:0", listenTLS: "",
		state: filepath.Join(dir, "state.json"),
	})
	if httpsAddr != nil {
		t.Fatal("an HTTPS listener started")
	}
	client := &http.Client{Timeout: 3 * time.Second}
	checkPlayerStatus(t, client, http.MethodGet, "http://"+httpAddr.String()+"/api/state", "", http.StatusOK)
	playerPairPost(t, client, "http://"+httpAddr.String()+"/api/pair/code", "", "", http.StatusConflict, nil)
	stop()
	if _, err := os.Stat(filepath.Join(dir, "tls")); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("TLS folder stat error = %v, want not exist", err)
	}
}

func TestRunReportsHTTPSBindError(t *testing.T) {
	occupied, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer occupied.Close()
	address := occupied.Addr().String()
	err = run(t.Context(), config{
		library: "http://library.invalid:8790", listen: "127.0.0.1:0", listenTLS: address,
		state: filepath.Join(t.TempDir(), "state.json"),
	}, nil)
	if !errors.Is(err, syscall.EADDRINUSE) || !strings.HasPrefix(err.Error(), "open HTTPS listener "+address+":") {
		t.Fatalf("got %v, want address in use error naming %s", err, address)
	}
}

func TestRunReportsTLSCauseWithoutPaths(t *testing.T) {
	dir := t.TempDir()
	if err := os.WriteFile(filepath.Join(dir, "tls"), nil, 0o600); err != nil {
		t.Fatal(err)
	}
	err := run(t.Context(), config{
		library: "http://library.invalid:8790", listen: "127.0.0.1:0", listenTLS: "127.0.0.1:0",
		state: filepath.Join(dir, "state.json"),
	}, nil)
	if !errors.Is(err, syscall.ENOTDIR) || !strings.Contains(err.Error(), syscall.ENOTDIR.Error()) || strings.Contains(err.Error(), dir) {
		t.Fatalf("got %v, want not a directory error without the state folder path", err)
	}
}

func TestFingerprintCommand(t *testing.T) {
	const commandEnv = "IGLO_TEST_FINGERPRINT_COMMAND"
	if os.Getenv(commandEnv) == "1" {
		os.Args = append(os.Args[:1], flag.Args()...)
		flag.CommandLine = flag.NewFlagSet(os.Args[0], flag.ExitOnError)
		main()
		os.Exit(0)
	}

	dir := t.TempDir()
	state := filepath.Join(dir, "player", "state.json")
	fingerprintCommand := func() *exec.Cmd {
		cmd := exec.CommandContext(t.Context(), os.Args[0], "-test.run=^TestFingerprintCommand$", "--", "-fingerprint", "-state", state)
		cmd.Env = append(os.Environ(), commandEnv+"=1")
		return cmd
	}
	stdout, err := fingerprintCommand().Output()
	var exit *exec.ExitError
	if !errors.As(err, &exit) || exit.ExitCode() != 1 || len(stdout) != 0 ||
		!bytes.Contains(exit.Stderr, []byte("The service creates the key on its first start")) {
		t.Fatalf("missing pair: stdout = %q, error = %v", stdout, err)
	}
	entries, err := os.ReadDir(dir)
	if err != nil || len(entries) != 0 {
		t.Fatalf("fingerprint changed the state directory: %v, %v", entries, err)
	}

	_, fingerprint, err := tlscert.LoadOrCreate(tlsDir(state), "iglo-music-player")
	if err != nil {
		t.Fatal(err)
	}
	stdout, err = fingerprintCommand().Output()
	if err != nil || string(stdout) != fingerprint+"\n" {
		t.Fatalf("saved pair: stdout = %q, error = %v", stdout, err)
	}
}

func startPlayer(t *testing.T, cfg config) (net.Addr, net.Addr, func()) {
	t.Helper()
	ctx, cancel := context.WithCancel(context.Background())
	ready := make(chan [2]net.Addr, 1)
	done := make(chan error, 1)
	go func() {
		done <- run(ctx, cfg, func(httpAddr, httpsAddr net.Addr) {
			ready <- [2]net.Addr{httpAddr, httpsAddr}
		})
	}()
	stop := func() {
		if ctx.Err() != nil {
			return
		}
		cancel()
		if err := <-done; err != nil {
			t.Errorf("player stopped with %v", err)
		}
	}
	t.Cleanup(stop)
	select {
	case addrs := <-ready:
		return addrs[0], addrs[1], stop
	case err := <-done:
		cancel()
		t.Fatalf("player failed to start: %v", err)
	case <-time.After(5 * time.Second):
		t.Fatal("player did not start")
	}
	return nil, nil, nil
}

func requestPlayer(t *testing.T, client *http.Client, method, url, token string, want int) *http.Response {
	t.Helper()
	req, err := http.NewRequest(method, url, nil)
	if err != nil {
		t.Fatal(err)
	}
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	resp, err := client.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	if resp.StatusCode != want {
		resp.Body.Close()
		t.Fatalf("%s %s returned %d, want %d", method, url, resp.StatusCode, want)
	}
	return resp
}

func checkPlayerStatus(t *testing.T, client *http.Client, method, url, token string, want int) {
	t.Helper()
	resp := requestPlayer(t, client, method, url, token, want)
	defer resp.Body.Close()
	if _, err := io.Copy(io.Discard, resp.Body); err != nil {
		t.Fatal(err)
	}
}

func TestReadToken(t *testing.T) {
	if token, err := readToken(""); err != nil || token != "" {
		t.Fatalf("optional token: %q %v", token, err)
	}
	path := filepath.Join(t.TempDir(), "token")
	for _, tt := range []struct {
		contents string
		valid    bool
	}{
		{"  abcdef0123456789\n", true},
		{"short", false},
		{"", false},
		{"abcdef0123456789\nsecond", false},
		{"\tabcdef0123456789", false},
		{"abcdef0123456789é", false},
	} {
		if err := os.WriteFile(path, []byte(tt.contents), 0o600); err != nil {
			t.Fatal(err)
		}
		token, err := readToken(path)
		if (err == nil) != tt.valid {
			t.Fatalf("valid %v: token %q error %v", tt.valid, token, err)
		}
		if tt.valid && token != "abcdef0123456789" {
			t.Fatalf("untrimmed token %q", token)
		}
	}
	if err := os.WriteFile(path, bytes.Repeat([]byte("a"), maxTokenFileSize), 0o600); err != nil {
		t.Fatal(err)
	}
	if token, err := readToken(path); err != nil || len(token) != maxTokenFileSize {
		t.Fatal("a token at the file size limit was rejected")
	}
	if _, err := readToken(filepath.Join(t.TempDir(), "missing")); err == nil {
		t.Fatal("missing token file was accepted")
	}
}
