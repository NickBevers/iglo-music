package tlscert

import (
	"bytes"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/sha256"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"syscall"
	"testing"
	"time"
)

func TestLoadOrCreate(t *testing.T) {
	dir := t.TempDir()
	before := time.Now().Truncate(time.Second)
	pair, fingerprint, err := LoadOrCreate(dir, "iglo-music-library")
	if err != nil {
		t.Fatal(err)
	}
	info, err := os.Stat(filepath.Join(dir, keyFile))
	if err != nil {
		t.Fatal(err)
	}
	if info.Mode().Perm() != 0o600 {
		t.Errorf("key mode is %o, want 600", info.Mode().Perm())
	}
	certInfo, err := os.Stat(filepath.Join(dir, certFile))
	if err != nil {
		t.Fatal(err)
	}
	existing, reused, err := LoadOrCreate(dir, "iglo-music-player")
	if err != nil {
		t.Fatal(err)
	}
	if reused != fingerprint || !bytes.Equal(existing.Leaf.Raw, pair.Leaf.Raw) {
		t.Fatal("the requested name changed the existing TLS pair")
	}
	for file, oldInfo := range map[string]os.FileInfo{certFile: certInfo, keyFile: info} {
		newInfo, err := os.Stat(filepath.Join(dir, file))
		if err != nil {
			t.Fatal(err)
		}
		if !os.SameFile(oldInfo, newInfo) || !newInfo.ModTime().Equal(oldInfo.ModTime()) {
			t.Errorf("%s was rewritten", file)
		}
	}
	if !regexp.MustCompile(`^[0-9A-F]{4}( [0-9A-F]{4}){15}$`).MatchString(fingerprint) {
		t.Fatalf("bad fingerprint format %q", fingerprint)
	}
	leaf := pair.Leaf
	want := fmt.Sprintf("%X", sha256.Sum256(leaf.RawSubjectPublicKeyInfo))
	if strings.ReplaceAll(fingerprint, " ", "") != want {
		t.Errorf("fingerprint %q does not match SPKI hash %s", fingerprint, want)
	}
	pub, ok := leaf.PublicKey.(*ecdsa.PublicKey)
	if !ok || pub.Curve != elliptic.P256() {
		t.Errorf("public key is not ECDSA P-256: %T", leaf.PublicKey)
	}
	if leaf.Subject.CommonName != "iglo-music-library" || leaf.Issuer.String() != leaf.Subject.String() {
		t.Errorf("subject %s, issuer %s", leaf.Subject, leaf.Issuer)
	}
	if err := leaf.CheckSignature(leaf.SignatureAlgorithm, leaf.RawTBSCertificate, leaf.Signature); err != nil {
		t.Error(err)
	}
	if leaf.NotBefore.Before(before) || leaf.NotBefore.After(time.Now()) || !leaf.NotAfter.Equal(leaf.NotBefore.AddDate(20, 0, 0)) {
		t.Errorf("unexpected validity from %s to %s", leaf.NotBefore, leaf.NotAfter)
	}
	hostname, err := os.Hostname()
	if err != nil {
		t.Fatal(err)
	}
	for _, name := range []string{"localhost", hostname} {
		if !slices.Contains(leaf.DNSNames, name) {
			t.Errorf("no DNS SAN for %q", name)
		}
	}
	for _, ip := range []string{"127.0.0.1", "::1"} {
		if err := leaf.VerifyHostname(ip); err != nil {
			t.Error(err)
		}
	}
}

func TestDamagedPairIsPreserved(t *testing.T) {
	for _, file := range []string{certFile, keyFile} {
		t.Run(file, func(t *testing.T) {
			dir := filepath.Join(t.TempDir(), "tls")
			if _, _, err := LoadOrCreate(dir, "iglo-music-player"); err != nil {
				t.Fatal(err)
			}
			path := filepath.Join(dir, file)
			if err := os.WriteFile(path, []byte("broken PEM"), 0o600); err != nil {
				t.Fatal(err)
			}
			saved := make(map[string][]byte)
			for _, name := range []string{certFile, keyFile} {
				content, err := os.ReadFile(filepath.Join(dir, name))
				if err != nil {
					t.Fatal(err)
				}
				saved[name] = content
			}
			if _, _, err := LoadOrCreate(dir, "iglo-music-player"); err == nil ||
				!strings.Contains(err.Error(), "failed to find any PEM data") || strings.Contains(err.Error(), dir) {
				t.Errorf("got %v, want a PEM error without a path", err)
			}
			for name, want := range saved {
				got, err := os.ReadFile(filepath.Join(dir, name))
				if err != nil || !bytes.Equal(got, want) {
					t.Errorf("%s changed: %v", name, err)
				}
			}
			if err := os.Remove(path); err != nil {
				t.Fatal(err)
			}
			if _, _, err := LoadOrCreate(dir, "iglo-music-player"); !errors.Is(err, os.ErrNotExist) ||
				strings.Contains(err.Error(), dir) {
				t.Errorf("got %v, want a missing file error without a path", err)
			}
			if _, err := os.Lstat(path); !os.IsNotExist(err) {
				t.Errorf("missing file was recreated: %v", err)
			}
		})
	}
}

func TestWithoutPathKeepsCause(t *testing.T) {
	for _, tt := range []struct {
		err   error
		cause error
	}{
		{&os.PathError{Op: "open", Path: "/private/cert.pem", Err: syscall.EACCES}, syscall.EACCES},
		{&os.LinkError{Op: "rename", Old: "/private/tmp", New: "/private/tls", Err: syscall.ENOSPC}, syscall.ENOSPC},
	} {
		if got := withoutPath(tt.err); !errors.Is(got, tt.cause) || got.Error() != tt.cause.Error() {
			t.Errorf("got %v, want %v", got, tt.cause)
		}
	}
}

func TestConcurrentCreation(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "tls")
	type result struct {
		fingerprint string
		err         error
	}
	const callers = 8
	results := make(chan result, callers)
	for range callers {
		go func() {
			_, fp, err := LoadOrCreate(dir, "iglo-music-library")
			results <- result{fp, err}
		}()
	}
	var want string
	for range callers {
		got := <-results
		if got.err != nil {
			t.Error(got.err)
			continue
		}
		if want == "" {
			want = got.fingerprint
		}
		if got.fingerprint != want {
			t.Errorf("got %s, want %s", got.fingerprint, want)
		}
	}
}
