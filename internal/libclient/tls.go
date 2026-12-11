package libclient

import (
	"crypto/sha256"
	"crypto/subtle"
	"crypto/tls"
	"encoding/hex"
	"errors"
	"log"
	"strings"
	"sync"

	"github.com/NickBevers/iglo-music/internal/tlscert"
)

var ErrKeyChanged = errors.New("the library's key changed")

func libraryTLS(scheme, fingerprint string) (*tls.Config, error) {
	if scheme == "http" {
		if fingerprint != "" {
			return nil, errors.New("-library-fingerprint requires an HTTPS library address")
		}
		return nil, nil
	}
	if fingerprint == "" {
		return nil, errors.New("an HTTPS library address requires -library-fingerprint")
	}
	pin, err := parseFingerprint(fingerprint)
	if err != nil {
		return nil, err
	}
	var warn sync.Once
	return &tls.Config{
		MinVersion: tls.VersionTLS12,
		// The library uses a self-signed key. VerifyConnection authenticates
		// the leaf by its pinned public key in place of chain and name checks.
		InsecureSkipVerify: true,
		VerifyConnection: func(state tls.ConnectionState) error {
			if len(state.PeerCertificates) == 0 {
				return errors.New("the library sent no TLS certificate")
			}
			got := tlscert.Fingerprint(state.PeerCertificates[0])
			if subtle.ConstantTimeCompare(got[:], pin[:]) != 1 {
				warn.Do(func() {
					log.Print("the library's key changed. Run iglo-music-library -fingerprint as the library service user. Check the key and update LIBRARY_FINGERPRINT or -library-fingerprint.")
				})
				return ErrKeyChanged
			}
			return nil
		},
	}, nil
}

func parseFingerprint(value string) ([sha256.Size]byte, error) {
	var pin [sha256.Size]byte
	invalid := errors.New("invalid -library-fingerprint. Use 64 hex digits or 16 groups of 4 hex digits separated by spaces or colons")
	value = strings.TrimSpace(value)
	if i := strings.IndexAny(value, " :"); i >= 0 {
		groups := strings.Split(value, value[i:i+1])
		if len(groups) != 16 {
			return pin, invalid
		}
		for _, group := range groups {
			if len(group) != 4 {
				return pin, invalid
			}
		}
		value = strings.Join(groups, "")
	}
	if len(value) != hex.EncodedLen(len(pin)) {
		return pin, invalid
	}
	if _, err := hex.Decode(pin[:], []byte(value)); err != nil {
		return pin, invalid
	}
	return pin, nil
}
