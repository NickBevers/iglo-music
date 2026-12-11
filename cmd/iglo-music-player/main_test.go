package main

import (
	"bytes"
	"context"
	"log"
	"os"
	"path/filepath"
	"strings"
	"testing"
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
			})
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
			})
			if err == nil || !strings.Contains(err.Error(), tt.message) {
				t.Fatalf("got %v, want %q", err, tt.message)
			}
		})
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
	if _, err := readToken(filepath.Join(t.TempDir(), "missing")); err == nil {
		t.Fatal("missing token file was accepted")
	}
}
