package downloader

import (
	"context"
	"errors"
	"io"
	"os"
	"path/filepath"
	"strings"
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

// copyAccount gives one run its own copy of the cookies. yt-dlp 2026.12.12
// truncates and rewrites its cookie file when it closes (YoutubeDL.py close,
// cookies.py save, checked 2026-12-17), so the credential stays out of its
// reach. The copy goes to dir, a tmpfs. The caller removes it as soon as
// yt-dlp ends.
func copyAccount(src, dir string) (string, error) {
	in, err := os.Open(src)
	if err != nil {
		return "", err
	}
	defer in.Close()
	data, err := io.ReadAll(io.LimitReader(in, maxAccountBytes+1))
	if err != nil {
		return "", err
	}
	if len(data) == 0 || len(data) > maxAccountBytes {
		return "", errors.New("the saved YouTube account is empty or too large")
	}
	f, err := os.CreateTemp(dir, "account-*")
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
