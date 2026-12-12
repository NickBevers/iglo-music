// Package tlscert keeps a service's TLS identity between starts.
package tlscert

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/pem"
	"errors"
	"fmt"
	"io/fs"
	"net"
	"os"
	"path/filepath"
	"strings"
	"syscall"
	"time"

	"github.com/NickBevers/iglo-music/internal/library"
)

const (
	certFile = "cert.pem"
	keyFile  = "key.pem"
)

// ErrNoPair means neither file of the TLS pair exists.
var ErrNoPair = errors.New("no TLS pair exists")

// LoadOrCreate returns the pair in dir and the fingerprint of its public key.
// It uses commonName only when creating a pair.
func LoadOrCreate(dir, commonName string) (tls.Certificate, string, error) {
	dir = filepath.Clean(dir)
	pair, fingerprint, err := Load(dir)
	if !errors.Is(err, ErrNoPair) {
		return pair, fingerprint, err
	}
	if err := create(dir, commonName); err != nil {
		return tls.Certificate{}, "", fmt.Errorf("create TLS pair: %w", withoutPath(err))
	}
	return Load(dir)
}

// Load reads an existing pair and returns its public key fingerprint.
func Load(dir string) (tls.Certificate, string, error) {
	certPath := filepath.Join(dir, certFile)
	keyPath := filepath.Join(dir, keyFile)
	_, certErr := os.Lstat(certPath)
	_, keyErr := os.Lstat(keyPath)
	if errors.Is(certErr, fs.ErrNotExist) && errors.Is(keyErr, fs.ErrNotExist) {
		return tls.Certificate{}, "", ErrNoPair
	}
	pair, err := tls.LoadX509KeyPair(certPath, keyPath)
	if err != nil {
		return tls.Certificate{}, "", fmt.Errorf("load TLS pair: %w", withoutPath(err))
	}
	if pair.Leaf == nil {
		pair.Leaf, err = x509.ParseCertificate(pair.Certificate[0])
		if err != nil {
			return tls.Certificate{}, "", fmt.Errorf("parse TLS certificate: %w", err)
		}
	}
	sum := Fingerprint(pair.Leaf)
	groups := make([]string, 0, len(sum)/2)
	for i := 0; i < len(sum); i += 2 {
		groups = append(groups, fmt.Sprintf("%X", sum[i:i+2]))
	}
	return pair, strings.Join(groups, " "), nil
}

func withoutPath(err error) error {
	switch err := err.(type) {
	case *fs.PathError:
		return err.Err
	case *os.LinkError:
		return err.Err
	default:
		return err
	}
}

// Fingerprint returns the SHA-256 hash of the certificate's public key info.
func Fingerprint(cert *x509.Certificate) [sha256.Size]byte {
	return sha256.Sum256(cert.RawSubjectPublicKeyInfo)
}

func create(dir, commonName string) error {
	hostname, err := os.Hostname()
	if err != nil {
		return err
	}
	addrs, err := net.InterfaceAddrs()
	if err != nil {
		return err
	}
	ips := []net.IP{net.IPv4(127, 0, 0, 1), net.IPv6loopback}
	for _, addr := range addrs {
		ip, ok := addr.(*net.IPNet)
		if ok && !ip.IP.IsLoopback() {
			ips = append(ips, ip.IP)
		}
	}
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		return err
	}
	now := time.Now().UTC().Truncate(time.Second)
	cert := &x509.Certificate{
		Subject:     pkix.Name{CommonName: commonName},
		NotBefore:   now,
		NotAfter:    now.AddDate(20, 0, 0),
		DNSNames:    []string{"localhost", hostname},
		IPAddresses: ips,
		KeyUsage:    x509.KeyUsageDigitalSignature,
		ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
	}
	certDER, err := x509.CreateCertificate(rand.Reader, cert, cert, &key.PublicKey, key)
	if err != nil {
		return err
	}
	keyDER, err := x509.MarshalECPrivateKey(key)
	if err != nil {
		return err
	}

	// Publish both files together so an interrupted start leaves a complete
	// pair or no pair. A concurrent start cannot replace a nonempty directory.
	parent := filepath.Dir(dir)
	if err := os.MkdirAll(parent, 0o700); err != nil {
		return err
	}
	tmp, err := os.MkdirTemp(parent, ".tls.*")
	if err != nil {
		return err
	}
	defer os.RemoveAll(tmp)
	if err := library.WriteFileAtomic(filepath.Join(tmp, certFile), pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: certDER}), 0o644); err != nil {
		return err
	}
	if err := library.WriteFileAtomic(filepath.Join(tmp, keyFile), pem.EncodeToMemory(&pem.Block{Type: "EC PRIVATE KEY", Bytes: keyDER}), 0o600); err != nil {
		return err
	}
	err = os.Rename(tmp, dir)
	// Some filesystems reject the rename when the destination is empty.
	if err != nil && syscall.Rmdir(dir) == nil {
		err = os.Rename(tmp, dir)
	}
	if err != nil {
		if _, loadErr := tls.LoadX509KeyPair(filepath.Join(dir, certFile), filepath.Join(dir, keyFile)); loadErr != nil {
			return err
		}
	}
	return nil
}
