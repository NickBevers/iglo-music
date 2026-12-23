package downloader

import (
	"context"
	"os"
	"path/filepath"
	"slices"
	"testing"
)

func saveAccount(t *testing.T, text string) string {
	t.Helper()
	path := filepath.Join(t.TempDir(), accountCredential)
	if err := os.WriteFile(path, []byte(text), 0o400); err != nil {
		t.Fatal(err)
	}
	return path
}

func TestAccountArguments(t *testing.T) {
	plugins := t.TempDir()
	old := pluginDir
	pluginDir = plugins
	t.Cleanup(func() { pluginDir = old })
	in := Input{URL: "https://www.youtube.com/watch?v=12345678901"}
	args := downloadCommand(t.Context(), "/bin/false", in, t.TempDir(), "", "/stage/.account-cookies").Args
	for _, want := range [][]string{
		{"--plugin-dirs", plugins},
		{"--cookies", "/stage/.account-cookies"},
		{"--extractor-args", "youtube:player_client=default,web_music"},
		{"--sleep-requests", "1"},
	} {
		i := slices.Index(args, want[0])
		if i < 0 || i+1 >= len(args) || args[i+1] != want[1] {
			t.Fatalf("missing %v in %v", want, args)
		}
	}
	// --no-plugin-dirs comes first, so only this folder is loaded.
	if slices.Index(args, "--no-plugin-dirs") > slices.Index(args, "--plugin-dirs") {
		t.Fatalf("plugin folders in the wrong order: %v", args)
	}
	without := downloadCommand(t.Context(), "/bin/false", in, t.TempDir(), "", "").Args
	if slices.Contains(without, "--cookies") || slices.Contains(without, "--extractor-args") {
		t.Fatalf("account arguments without an account: %v", without)
	}
	pluginDir = filepath.Join(plugins, "missing")
	if slices.Contains(downloadCommand(t.Context(), "/bin/false", in, t.TempDir(), "", "").Args, "--plugin-dirs") {
		t.Fatal("passed a missing plugin folder")
	}
}

// yt-dlp rewrites its cookie file, so it gets a private copy.
func TestAccountCopyIsPrivate(t *testing.T) {
	src := saveAccount(t, "# Netscape HTTP Cookie File\n.youtube.com\tTRUE\t/\tTRUE\t0\tSID\tx\n")
	run := t.TempDir()
	copied, err := checkoutAccount(account{path: src, dir: run})
	if err != nil {
		t.Fatal(err)
	}
	info, err := os.Stat(copied)
	if err != nil || info.Mode().Perm() != 0o600 || filepath.Dir(copied) != run {
		t.Fatalf("copy %s: %v %v", copied, info, err)
	}
	if _, err := checkoutAccount(account{path: saveAccount(t, ""), dir: t.TempDir()}); err == nil {
		t.Fatal("copied an empty account")
	}
	// A crash leaves a copy. The next start removes it.
	clearAccountCopies(run)
	if _, err := os.Stat(copied); !os.IsNotExist(err) {
		t.Fatalf("copy left after a restart: %v", err)
	}
	t.Setenv("RUNTIME_DIRECTORY", "")
	if accountDir() != "" {
		t.Fatal("an account folder without a tmpfs")
	}
}

func TestAccountRefusal(t *testing.T) {
	for _, line := range []string{
		"WARNING: [youtube] The provided YouTube account cookies are no longer valid. They have likely been rotated",
		"ERROR: failed to load cookies",
	} {
		if !accountRefused(line) {
			t.Fatalf("missed %q", line)
		}
	}
	if accountRefused("ERROR: [youtube] 12345678901: Video unavailable") {
		t.Fatal("an unavailable video is not a refused account")
	}
	bot := "ERROR: [youtube] x: Sign in to confirm you're not a bot"
	if !retryWithoutAccount(bot, false) || retryWithoutAccount(bot, true) {
		t.Fatal("over the VPN a sign in check is a block, not an account problem")
	}
	if !signInAsked("ERROR: [youtube] x: Sign in to confirm you're not a bot. Use --cookies-from-browser or --cookies for the authentication") {
		t.Fatal("missed the sign in check")
	}
}

// Only YouTube jobs get the account. When it fails, the job runs once more
// without it, and a refused account shows as needing renewal until a new one
// is saved.
func TestAccountRetryAndRenewal(t *testing.T) {
	s := fixture(t)
	os.WriteFile(filepath.Join(s.Dir, "admit-until"), []byte("-1"), 0o644)
	path := saveAccount(t, "cookies")
	s.Account = func() string { return path }
	s.AccountDir = t.TempDir()
	if got := s.Status().YouTubeAccount; got != AccountSignedIn {
		t.Fatalf("state = %q", got)
	}
	var runs []bool
	s.Execute = func(ctx context.Context, in Input, stage, _ string) error {
		a, signedIn := accountFrom(ctx)
		runs = append(runs, signedIn)
		if signedIn {
			a.refused()
			return errAccount
		}
		return os.WriteFile(filepath.Join(stage, "clip.m4a"), []byte("song"), 0o600)
	}
	if _, err := s.Submit(Input{URL: "https://www.youtube.com/watch?v=12345678901"}); err != nil {
		t.Fatal(err)
	}
	for s.step(context.Background()) {
	}
	if !slices.Equal(runs, []bool{true, false}) {
		t.Fatalf("runs with the account: %v", runs)
	}
	view := s.Status()
	if view.Jobs[0].State != "succeeded" || !view.Jobs[0].WithoutAccount || view.YouTubeAccount != AccountRenew {
		t.Fatalf("view = %+v", view)
	}
	// A refused account is not offered to the next YouTube job.
	runs = nil
	s.Submit(Input{URL: "https://youtu.be/abcdefghijk"})
	for s.step(context.Background()) {
	}
	if !slices.Equal(runs, []bool{false}) {
		t.Fatalf("runs after the refusal: %v", runs)
	}
	// A new account comes with a restart.
	restarted, err := New(s.Dir, s.Library)
	if err != nil {
		t.Fatal(err)
	}
	restarted.Account = s.Account
	if got := restarted.Status().YouTubeAccount; got != AccountSignedIn {
		t.Fatalf("state after a restart = %q", got)
	}
	// Archive.org never gets it.
	runs = nil
	s.Submit(Input{URL: "https://archive.org/details/test_item"})
	for s.step(context.Background()) {
	}
	if !slices.Equal(runs, []bool{false}) {
		t.Fatalf("archive.org runs: %v", runs)
	}
	s.Account = func() string { return "" }
	if got := s.Status().YouTubeAccount; got != "" {
		t.Fatalf("state without an account = %q", got)
	}
}

// YouTube rotates its cookies. The next run gets what yt-dlp saved, not the
// export again, until a new export arrives or YouTube refuses the jar.
func TestAccountKeepsRotatedCookies(t *testing.T) {
	const header = "# Netscape HTTP Cookie File\n"
	src := filepath.Join(t.TempDir(), accountCredential)
	os.WriteFile(src, []byte(header+"export one\n"), 0o600)
	a := account{path: src, dir: t.TempDir()}
	read := func() string {
		t.Helper()
		copied, err := checkoutAccount(a)
		if err != nil {
			t.Fatal(err)
		}
		data, _ := os.ReadFile(copied)
		os.Remove(copied)
		return string(data)
	}
	run := func(saved string, refused bool) {
		t.Helper()
		copied, err := checkoutAccount(a)
		if err != nil {
			t.Fatal(err)
		}
		os.WriteFile(copied, []byte(saved), 0o600) // what yt-dlp writes on close
		checkinAccount(a, copied, refused)
		if _, err := os.Stat(copied); !os.IsNotExist(err) {
			t.Fatal("the copy was kept")
		}
	}
	if got := read(); got != header+"export one\n" {
		t.Fatalf("first run got %q", got)
	}
	run(header+"rotated\n", false)
	if got := read(); got != header+"rotated\n" {
		t.Fatalf("the rotated cookies were not kept: %q", got)
	}
	run("not a cookie file", false)
	if got := read(); got != header+"rotated\n" {
		t.Fatalf("a broken save replaced the jar: %q", got)
	}
	os.WriteFile(src, []byte(header+"export two\n"), 0o600)
	if got := read(); got != header+"export two\n" {
		t.Fatalf("a new export did not replace the jar: %q", got)
	}
	run(header+"rotated again\n", true)
	if got := read(); got != header+"export two\n" {
		t.Fatalf("refused cookies stayed in the jar: %q", got)
	}
	clearAccountCopies(a.dir)
	if _, err := os.Stat(filepath.Join(a.dir, jarFile)); err != nil {
		t.Fatal("clearing copies removed the jar", err)
	}
}
