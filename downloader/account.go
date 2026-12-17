package downloader

import (
	"context"
	"errors"
	"io"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

// The YouTube account is the cookies of a signed-in browser session. systemd
// passes them as the credential youtube_cookies (LoadCredential), unsealed in
// RAM on the host. Iglo-OS adds that line to the unit only while an account
// is saved, so most installs have none.
const accountCredential = "youtube_cookies"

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

// accountID tells one saved account from the next, so a new paste clears
// the need to renew without a restart.
func accountID(path string) string {
	info, err := os.Stat(path)
	if err != nil {
		return ""
	}
	return info.ModTime().UTC().Format(time.RFC3339Nano) + "/" + strconv.FormatInt(info.Size(), 10)
}

type accountKey struct{}

// account is what a job needs to know about the account: where it is, and
// how to say that YouTube no longer accepts it.
type account struct {
	path    string
	refused func()
}

func withAccount(ctx context.Context, a account) context.Context {
	return context.WithValue(ctx, accountKey{}, a)
}

func accountFrom(ctx context.Context) (account, bool) {
	a, ok := ctx.Value(accountKey{}).(account)
	return a, ok && a.path != ""
}

// copyAccount gives one run its own copy of the cookies. yt-dlp 2026.12.12
// truncates and rewrites its cookie file when it closes (YoutubeDL.py close,
// cookies.py save, checked 2026-12-17), so the credential stays out of its
// reach. The caller removes the copy as soon as yt-dlp ends.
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
	out := filepath.Join(dir, ".account-cookies")
	if err := os.WriteFile(out, data, 0o600); err != nil {
		os.Remove(out)
		return "", err
	}
	return out, nil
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
