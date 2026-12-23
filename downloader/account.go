package downloader

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"io"
	"os"
	"path/filepath"
	"strings"
	"sync"
)

// The YouTube account is the cookies of a signed-in browser session. systemd
// passes them as the credential youtube_cookies (LoadCredential), unsealed in
// RAM on the host. Iglo-OS adds that line to the unit only while an account
// is saved, so most installs have none.
const accountCredential = "youtube_cookies"

// youtubeWatch starts every canonical YouTube video URL, and
// youtubePlaylist every playlist and album (Canonical).
const (
	youtubeWatch    = "https://www.youtube.com/watch?v="
	youtubePlaylist = "https://www.youtube.com/playlist?list="
)

// maxAccountBytes caps the copy. A YouTube session export is a few KiB.
const maxAccountBytes = 256 << 10

// The account states in View.YouTubeAccount.
const (
	AccountSignedIn = "signed-in"
	AccountRenew    = "renew"
)

func accountPath() string {
	dir := os.Getenv("CREDENTIALS_DIRECTORY")
	if dir == "" {
		return ""
	}
	path := filepath.Join(dir, accountCredential)
	info, err := os.Stat(path)
	if err != nil || !info.Mode().IsRegular() || info.Size() == 0 {
		return ""
	}
	return path
}

// accountDir is where a run's copy of the cookies lives: the worker's
// RuntimeDirectory, a tmpfs under /run, so the session never reaches the
// container's disk or a backup. Without it the account is not used.
func accountDir() string {
	dir := os.Getenv("RUNTIME_DIRECTORY")
	if dir == "" || strings.Contains(dir, ":") || !filepath.IsAbs(dir) {
		return ""
	}
	return dir
}

// clearAccountCopies removes copies a crash left behind.
func clearAccountCopies(dir string) {
	if dir == "" {
		return
	}
	matches, _ := filepath.Glob(filepath.Join(dir, "account-*"))
	for _, m := range matches {
		os.Remove(m)
	}
}

type accountKey struct{}

// account is what a job needs to know about the account: where it is, and
// how to say that YouTube no longer accepts it.
type account struct {
	path    string
	dir     string
	refused func()
}

func withAccount(ctx context.Context, a account) context.Context {
	return context.WithValue(ctx, accountKey{}, a)
}

func accountFrom(ctx context.Context) (account, bool) {
	a, ok := ctx.Value(accountKey{}).(account)
	return a, ok && a.path != "" && a.dir != ""
}

// YouTube rotates the sign in cookies as a security measure, and yt-dlp
// 2026.12.12 writes the rotated ones back to its cookie file when it closes
// (YoutubeDL.py close and save_cookies). A run that starts from the
// original export again, after another run rotated it, shows YouTube an old
// cookie, and YouTube ends the session ("They have likely been rotated",
// extractor/youtube/_base.py). Checked 2026-12-23.
//
// So the worker keeps the newest cookies in the jar, in its tmpfs runtime
// folder, next to the hash of the export they came from. A new export
// starts a new jar. The jar never reaches a disk.
const (
	jarFile    = "jar-current"
	jarSource  = "jar-source"
	jarHeader  = "# Netscape HTTP Cookie File"
	jarHeader2 = "# HTTP Cookie File"
)

var jarMu sync.Mutex

// checkoutAccount gives one run its own copy of the newest cookies. yt-dlp
// truncates and rewrites that copy, so the export stays out of its reach.
// The copy goes to dir, a tmpfs. checkinAccount takes it back.
func checkoutAccount(a account) (string, error) {
	jarMu.Lock()
	defer jarMu.Unlock()
	export, err := readBounded(a.path)
	if err != nil {
		return "", err
	}
	sum := sha256.Sum256(export)
	source := hex.EncodeToString(sum[:])
	data := export
	if saved, err := os.ReadFile(filepath.Join(a.dir, jarSource)); err == nil && string(saved) == source {
		if jar, err := readBounded(filepath.Join(a.dir, jarFile)); err == nil && validJar(jar) {
			data = jar
		}
	} else if err := writeJar(a.dir, export, source); err != nil {
		return "", err
	}
	return writeTemp(a.dir, "account-*", data)
}

// checkinAccount keeps what yt-dlp saved in the copy as the newest cookies,
// and removes the copy. Cookies that YouTube refused clear the jar, so the
// next run starts from the export.
func checkinAccount(a account, copy string, refused bool) {
	jarMu.Lock()
	defer jarMu.Unlock()
	defer os.Remove(copy)
	if refused {
		os.Remove(filepath.Join(a.dir, jarFile))
		os.Remove(filepath.Join(a.dir, jarSource))
		return
	}
	data, err := readBounded(copy)
	source, sourceErr := os.ReadFile(filepath.Join(a.dir, jarSource))
	if err != nil || sourceErr != nil || !validJar(data) {
		return
	}
	writeJar(a.dir, data, string(source))
}

func validJar(data []byte) bool {
	return bytes.HasPrefix(data, []byte(jarHeader)) || bytes.HasPrefix(data, []byte(jarHeader2))
}

// writeJar replaces the jar and its source through renames, so a crash
// leaves the old jar or the new one.
func writeJar(dir string, data []byte, source string) error {
	temp, err := writeTemp(dir, ".jar-*", data)
	if err != nil {
		return err
	}
	if err := os.Rename(temp, filepath.Join(dir, jarFile)); err != nil {
		os.Remove(temp)
		return err
	}
	temp, err = writeTemp(dir, ".jar-*", []byte(source))
	if err != nil {
		return err
	}
	if err := os.Rename(temp, filepath.Join(dir, jarSource)); err != nil {
		os.Remove(temp)
		return err
	}
	return nil
}

func readBounded(path string) ([]byte, error) {
	in, err := os.Open(path)
	if err != nil {
		return nil, err
	}
	defer in.Close()
	data, err := io.ReadAll(io.LimitReader(in, maxAccountBytes+1))
	if err != nil {
		return nil, err
	}
	if len(data) == 0 || len(data) > maxAccountBytes {
		return nil, errors.New("the saved YouTube account is empty or too large")
	}
	return data, nil
}

func writeTemp(dir, pattern string, data []byte) (string, error) {
	f, err := os.CreateTemp(dir, pattern)
	if err != nil {
		return "", err
	}
	_, err = f.Write(data)
	if closeErr := f.Close(); err == nil {
		err = closeErr
	}
	if err != nil {
		os.Remove(f.Name())
		return "", err
	}
	return f.Name(), nil
}

// accountRefused reports whether yt-dlp said the cookies don't work. The
// strings are from yt-dlp 2026.12.12: extractor/youtube/_base.py ("no longer
// valid") and cookies.py ("failed to load cookies"), checked 2026-12-17.
// Cookies that are already invalid when loaded print nothing special.
func accountRefused(output string) bool {
	lower := strings.ToLower(output)
	return strings.Contains(lower, "the provided youtube account cookies are no longer valid") ||
		strings.Contains(lower, "failed to load cookies")
}
