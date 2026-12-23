package downloader

import (
	"context"
	"errors"
	"io"
	"net"
	"net/netip"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"syscall"
	"time"
)

const (
	maxTracks = 50
	// maxSeconds lets a DJ mix of two hours and more through. At YouTube's
	// 256 kbps, three hours is about 350 MB, under the 512 MiB file cap.
	maxSeconds = 3 * 60 * 60
	// jobTimeout is the limit of one link, or of one song of a playlist.
	jobTimeout = 90 * time.Minute
	proxyPort  = "8878"
)

var (
	ErrVPNDown       = errors.New("The VPN is not connected")
	ErrNoVPN         = errors.New("The media stack has no VPN set up")
	errVPNRefreshing = errors.New("waiting for the VPN connection refresh")
	passwordPattern  = regexp.MustCompile(`^[a-f0-9]{64}$`)
)

func vpnProxy() (string, error) {
	return vpnProxyFile("/run/iglo-music-vpn/connection")
}

func vpnProxyFile(path string) (string, error) {
	file, err := os.Open(path)
	if err != nil {
		return "", errVPNRefreshing
	}
	defer file.Close()
	info, err := file.Stat()
	if err != nil || time.Since(info.ModTime()) > 6*time.Minute {
		return "", errVPNRefreshing
	}
	data, err := io.ReadAll(io.LimitReader(file, 256))
	if err != nil {
		return "", errVPNRefreshing
	}
	proxy, err := proxyFromConnection(string(data))
	if proxy != "" && time.Since(info.ModTime()) > 100*time.Second {
		return "", errVPNRefreshing
	}
	return proxy, err
}

func proxyFromConnection(connection string) (string, error) {
	fields := strings.Fields(connection)
	if len(fields) == 1 && fields[0] == "off" {
		return "", ErrNoVPN
	}
	if len(fields) != 2 || !passwordPattern.MatchString(fields[1]) {
		return "", ErrVPNDown
	}
	addr, err := netip.ParseAddr(fields[0])
	if err != nil || !addr.Is4() || !addr.IsGlobalUnicast() {
		return "", ErrVPNDown
	}
	u := url.URL{Scheme: "http", Host: net.JoinHostPort(addr.String(), proxyPort), User: url.UserPassword("music", fields[1])}
	return u.String(), nil
}

// errAccount sends the job back to the queue to run once without the account.
var errAccount = errors.New("The download with the YouTube account failed")

func retryWithoutAccount(output string, viaVPN bool) bool {
	return accountRefused(output) || (!viaVPN && signInAsked(output))
}

func signInAsked(output string) bool {
	lower := strings.ToLower(output)
	return strings.Contains(lower, "sign in to confirm") || strings.Contains(lower, "are being asked to sign in")
}

type BlockedError string

func (e BlockedError) Error() string { return string(e) }

type proxyRetry string

func (e proxyRetry) Error() string { return string(e) }

const (
	proxyAuth        proxyRetry = "The VPN proxy did not accept its credentials"
	proxyUpstream    proxyRetry = "The VPN proxy could not reach the site"
	proxyUnavailable proxyRetry = "The VPN is not connected"
)

var refusedDestination = errors.New("The VPN proxy refused this destination")

// Use fixed messages for recognized yt-dlp 2026.10.21 diagnostics. Checked
// networking/exceptions.py, networking/_urllib.py and extractor/youtube/_video.py
// on 2026-12-13. A refused CONNECT is distinct from a site's HTTPS response.
func downloadError(output string, viaVPN bool) error {
	if viaVPN {
		for line := range strings.Lines(strings.ToLower(output)) {
			if !strings.HasPrefix(line, "error:") {
				continue
			}
			tunnel := strings.Contains(line, "tunnel") || strings.Contains(line, "proxyerror") ||
				strings.Contains(line, "unable to connect to proxy")
			switch {
			case strings.Contains(line, "http error 421"), tunnel && strings.Contains(line, "421"):
				return refusedDestination
			case strings.Contains(line, "http error 407"), tunnel && strings.Contains(line, "407"):
				return proxyAuth
			case strings.Contains(line, "http error 502"), tunnel && strings.Contains(line, "502"):
				return proxyUpstream
			case tunnel, strings.Contains(line, "http error 503"),
				strings.Contains(line, "connection refused"), strings.Contains(line, "connection reset by peer"):
				return proxyUnavailable
			case strings.Contains(line, "sign in to confirm") && !strings.Contains(line, "confirm your age"), strings.Contains(line, "requiring a captcha challenge"):
				return BlockedError("The site asked for a sign in or a safety check")
			case strings.Contains(line, "http error 403"):
				return BlockedError("The site refused the request (HTTP 403)")
			case strings.Contains(line, "http error 429"), strings.Contains(line, "has been rate-limited by youtube"):
				return BlockedError("The site is limiting requests")
			case strings.Contains(line, "not made this video available in your country"),
				strings.Contains(line, "not available from your location due to geo restriction"):
				return BlockedError("The site does not offer this media in the VPN region")
			}
		}
	}
	// Reasons about the video itself, with or without the VPN. YouTube's
	// playability reason reaches the error line as it is, as in the tests
	// of extractor/youtube/_video.py of yt-dlp 2026.12.12 (checked
	// 2026-12-23).
	for line := range strings.Lines(strings.ToLower(output)) {
		if !strings.HasPrefix(line, "error:") {
			continue
		}
		switch {
		case strings.Contains(line, "confirm your age"), strings.Contains(line, "age-restricted"):
			return errors.New("The video is age-restricted")
		case strings.Contains(line, "private video"):
			return errors.New("The video is private")
		case strings.Contains(line, "video unavailable"), strings.Contains(line, "has been removed"),
			strings.Contains(line, "this video is not available"):
			return errors.New("The video is unavailable or removed")
		case strings.Contains(line, "join this channel"), strings.Contains(line, "members-only"):
			return errors.New("The video is for channel members only")
		case strings.Contains(line, "not made this video available in your country"),
			strings.Contains(line, "not available from your location"):
			// Over the VPN this was a block above. Directly it is the
			// home country, which another try won't change.
			return errors.New("The video is not offered in this country")
		case !viaVPN && (strings.Contains(line, "http error 429") || strings.Contains(line, "rate-limited")):
			return errDirectLimited
		case !viaVPN && strings.Contains(line, "sign in to confirm"):
			return errDirectSignIn
		}
	}
	return errors.New("The download failed")
}

// Without the VPN these are about the home address, so they stop a whole
// playlist instead of skipping every song after them.
var (
	errDirectLimited = errors.New("YouTube is limiting requests from this address. Try again later")
	errDirectSignIn  = errors.New("YouTube asked for a sign in. Sign in again, then retry")
)

var durationFilter = "duration <=? " + strconv.Itoa(maxSeconds) + " & !is_live"

func durationRejected(err error, output string) bool {
	// yt-dlp 2026.10.21 __init__.py returns 101 for DownloadCancelled.
	// This command's only break condition is its duration and live filter.
	var exit *exec.ExitError
	return (errors.As(err, &exit) && exit.ExitCode() == 101) ||
		strings.Contains(output, "does not pass filter ("+durationFilter+")")
}

type tail struct{ data []byte }

func (t *tail) Write(p []byte) (int, error) {
	const limit = 8192
	if len(p) >= limit {
		t.data = slices.Clone(p[len(p)-limit:])
	} else {
		t.data = append(t.data, p...)
		if len(t.data) > limit {
			t.data = slices.Clone(t.data[len(t.data)-limit:])
		}
	}
	return len(p), nil
}

// pluginDir holds the PO token plugin that Iglo-OS installs. yt-dlp 2026.12.12
// loads plugins from --plugin-dirs in the PyInstaller binary too (plugins.py,
// checked 2026-12-17). --no-plugin-dirs before it drops the default folders.
var pluginDir = "/usr/local/lib/iglo-music/yt-dlp-plugins"

func downloadCommand(ctx context.Context, binary string, in Input, stage, proxy, cookies string) *exec.Cmd {
	u, _ := url.Parse(in.URL)
	extractors, format := "youtube", "bestaudio"
	switch {
	case u.Host == "archive.org":
		extractors = `archive[.]org`
		// In yt-dlp 2026.10.21, archiveorg.py groups derivatives under the
		// original and sets format_note to the Archive.org source. It returns
		// one entry directly and multiple entries as a playlist. Bandcamp.py
		// returns track URLs from the album. Checked 2026-12-13.
		// It sets no vcodec and gives an mp3 the size of its cover, so plain
		// bestaudio, which needs vcodec none, matches nothing. ba* only needs
		// an audio codec (YoutubeDL.py _build_selector_function), checked
		// against badpanda009 and DWK149 on 2026-12-13.
		format = "ba*[format_note=original][ext=flac]/ba*[format_note=original][ext=mp3]/ba*"
	case bandcampHost.MatchString(u.Host):
		extractors = "bandcamp,bandcamp:album"
	case u.Path == "/playlist":
		// A YouTube album is a playlist, which youtube:tab lists
		// (extractor/youtube/_tab.py of yt-dlp 2026.12.12). --use-extractors
		// matches whole names (utils/_utils.py orderedSet_from_options),
		// so youtube alone would refuse it. Checked 2026-12-23.
		extractors = "youtube,youtube:tab"
	}

	args := []string{
		"--ignore-config", "--no-plugin-dirs", "--no-remote-components", "--use-extractors", extractors,
		"--downloader", "native", "--ffmpeg-location", "/usr/local/lib/iglo-music",
		"--no-js-runtimes", "--js-runtimes", "deno:/usr/local/lib/iglo-music/deno",
		"--no-cache-dir", "--no-color", "--no-overwrites",
		"--no-simulate", "--progress", "--newline", "--progress-delta", "0.5",
		"--output-na-placeholder", "null", "--print", trackTemplate, "--print", doneTemplate,
		"--progress-template", tickTemplate,
		"--socket-timeout", "20", "--retries", "0", "--fragment-retries", "0", "--extractor-retries", "0",
		"--abort-on-error", "--abort-on-unavailable-fragments", "--concurrent-fragments", "1",
		"--max-filesize", "512M", "--break-on-reject", "--match-filters", durationFilter,
		"--paths", stage, "--embed-metadata", "--embed-thumbnail", "--convert-thumbnails", "jpg",
		"--postprocessor-args", "ffmpeg:-threads 2",
	}
	if IsAlbum(in.URL) {
		args = append(args, "--yes-playlist", "--playlist-end", strconv.Itoa(maxTracks),
			"--print-to-file", "before_dl:%(autonumber)03d", filepath.Join(stage, "tracks.txt"),
			"--output", "%(autonumber)03d.%(ext)s")
	} else {
		args = append(args, "--no-playlist", "--playlist-end", "1", "--output", "clip.%(ext)s")
	}
	if in.Video {
		format = "bestvideo[height<=1080]+bestaudio/best[height<=1080]"
		args = append(args, "--merge-output-format", "mp4", "--recode-video", "mp4")
	} else {
		args = append(args, "--extract-audio", "--audio-format", "best")
	}
	args = append(args, "--format", format)
	if info, err := os.Stat(pluginDir); err == nil && info.IsDir() {
		args = append(args, "--plugin-dirs", pluginDir)
	}
	if cookies != "" {
		// With account cookies and the web_music client, YouTube serves a
		// Premium account its 256 kbps AAC stream, format 141
		// (extractor/youtube/_video.py of yt-dlp 2026.12.12, checked
		// 2026-12-17). Whether bestaudio ranks it over Opus depends on the
		// audio quality YouTube reports, to be seen on a real run. The pause
		// between requests keeps the account from looking like a bot.
		args = append(args, "--cookies", cookies,
			"--extractor-args", "youtube:player_client=default,web_music", "--sleep-requests", "1")
	}
	return ytDLP(ctx, binary, args, in.URL, proxy)
}

// ytDLP starts yt-dlp for one URL with the proxy, a clean environment and
// its own process group, so a cancel stops its helpers too.
func ytDLP(ctx context.Context, binary string, args []string, link, proxy string) *exec.Cmd {
	config := ""
	if proxy != "" {
		// yt-dlp 2026.10.21 options.py and utils/_utils.py accept explicit
		// configuration on stdin with --ignore-config. YoutubeDL.py applies
		// this proxy to every request scheme. Checked 2026-12-13.
		args = append(args, "--config-locations", "-")
		config = "--proxy " + proxy + "\n"
	} else {
		args = append(args, "--proxy", "")
	}
	args = append(args, "--", link)
	cmd := exec.CommandContext(ctx, binary, args...)
	cmd.Env = []string{"PATH=/usr/local/bin:/usr/bin:/bin", "HOME=/var/lib/iglo-music", "LANG=C.UTF-8"}
	cmd.Stdin = strings.NewReader(config)
	cmd.SysProcAttr = &syscall.SysProcAttr{Setpgid: true}
	cmd.Cancel = func() error {
		if cmd.Process == nil {
			return os.ErrProcessDone
		}
		return syscall.Kill(-cmd.Process.Pid, syscall.SIGKILL)
	}
	cmd.WaitDelay = 5 * time.Second
	return cmd
}

// dialProxy checks that the proxy listens before yt-dlp starts.
func dialProxy(ctx context.Context, proxy string) error {
	if proxy == "" {
		return nil
	}
	u, err := url.Parse(proxy)
	if err != nil {
		return proxyUnavailable
	}
	dialer := net.Dialer{Timeout: 2 * time.Second}
	conn, err := dialer.DialContext(ctx, "tcp4", u.Host)
	if err != nil {
		return proxyUnavailable
	}
	return conn.Close()
}

func download(ctx context.Context, in Input, stage, proxy string) error {
	if err := dialProxy(ctx, proxy); err != nil {
		return err
	}
	cookies := ""
	acct, signedIn := accountFrom(ctx)
	if signedIn {
		var err error
		if cookies, err = checkoutAccount(acct); err != nil {
			return errAccount
		}
	}
	cmd := downloadCommand(ctx, "/usr/local/bin/yt-dlp", in, stage, proxy, cookies)
	output := downloadOutput{report: func(update TrackUpdate) { ReportTrack(ctx, update) }}
	cmd.Stdout = &output
	cmd.Stderr = &output
	err := cmd.Run()
	output.flush()
	if cookies != "" {
		refused := accountRefused(string(output.data))
		checkinAccount(acct, cookies, refused)
		if refused && acct.refused != nil {
			acct.refused()
		}
		// With the account, a refusal is tried once more without it. Over the
		// VPN a sign in check is about the address, not the account: that
		// stays a block, and Run without VPN keeps the account.
		if err != nil && retryWithoutAccount(string(output.data), proxy != "") {
			return errAccount
		}
	}
	if durationRejected(err, string(output.data)) {
		return errors.New("A track is live or longer than 3 hours")
	}
	if err != nil {
		if errors.Is(ctx.Err(), context.DeadlineExceeded) {
			return errors.New("The download timed out")
		}
		return downloadError(string(output.data), proxy != "")
	}
	entries, err := os.ReadDir(stage)
	if err != nil {
		return err
	}
	var tracks []string
	for _, entry := range entries {
		ext := filepath.Ext(entry.Name())
		if !audioExtension(ext) && ext != ".mp4" {
			continue
		}
		path := filepath.Join(stage, entry.Name())
		tracks = append(tracks, strings.TrimSuffix(entry.Name(), ext))
		if !boundedFile(path) {
			return errors.New("The download did not produce a valid bounded media file")
		}
		probe := exec.CommandContext(ctx, "/usr/local/lib/iglo-music/ffprobe", "-v", "error", "-show_entries",
			"format=duration", "-of", "csv=p=0", path)
		data, err := probe.Output()
		seconds, parseErr := strconv.ParseFloat(strings.TrimSpace(string(data)), 64)
		if err != nil || parseErr != nil || !(seconds > 0 && seconds <= maxSeconds) {
			return errors.New("The file has an unknown duration or is longer than 3 hours")
		}
	}
	if IsAlbum(in.URL) {
		data, err := os.ReadFile(filepath.Join(stage, "tracks.txt"))
		if err != nil || len(tracks) == 0 || !slices.Equal(strings.Fields(string(data)), tracks) {
			return errors.New("The album download did not finish every selected track")
		}
	}
	return nil
}
