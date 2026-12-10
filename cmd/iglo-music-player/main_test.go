package main

import (
	"os"
	"path/filepath"
	"testing"
)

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
