package tlscert

import (
	"bytes"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/sha256"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"testing"
	"time"
)

func TestLoadOrCreate(t *testing.T) {
	dir := t.TempDir()
	before := time.Now().Truncate(time.Second)
	pair, fingerprint, err := LoadOrCreate(dir)
	if err != nil {
		t.Fatal(err)
	}
	_, reused, err := LoadOrCreate(dir)
	if err != nil {
		t.Fatal(err)
	}
	if reused != fingerprint {
		t.Fatalf("fingerprint changed from %s to %s", fingerprint, reused)
	}
	info, err := os.Stat(filepath.Join(dir, keyFile))
	if err != nil {
		t.Fatal(err)
	}
	if info.Mode().Perm() != 0o600 {
		t.Errorf("key mode is %o, want 600", info.Mode().Perm())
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
			if _, _, err := LoadOrCreate(dir); err != nil {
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
			if _, _, err := LoadOrCreate(dir); err == nil {
				t.Error("loaded a corrupt pair")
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
			if _, _, err := LoadOrCreate(dir); err == nil {
				t.Error("loaded an incomplete pair")
			}
			if _, err := os.Lstat(path); !os.IsNotExist(err) {
				t.Errorf("missing file was recreated: %v", err)
			}
		})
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
			_, fp, err := LoadOrCreate(dir)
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
