package downloader

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"os"
	"path"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	// maxPlaylistSongs caps one playlist link. Each song is its own yt-dlp
	// run, so 200 songs take one to two hours.
	maxPlaylistSongs = 200
	// songTimeout is the limit of one song, the same as a single link.
	songTimeout = jobTimeout
	// playlistTimeout bounds the whole playlist job.
	playlistTimeout = 12 * time.Hour
	// playlistFolder is where the library service reads the playlists.
	playlistFolder = "playlists"
	// maxUnknownFailures stops a playlist after that many unexplained
	// failures in a row.
	maxUnknownFailures = 3
)

// Song is one song of a playlist job. File is where it went in the
// library. A retry skips the songs that have a file.
type Song struct {
	ID string `json:"id"`
	// Title is the title the playlist lists, before the song downloads.
	Title  string `json:"title,omitempty"`
	File   string `json:"file,omitempty"`
	Failed bool   `json:"failed,omitempty"`
	// Error says why a failed song was skipped.
	Error string `json:"error,omitempty"`
}

// Listing is what a playlist holds: its title and the IDs of its videos,
// with their titles in the same order.
type Listing struct {
	Title  string
	IDs    []string
	Titles []string
}

// errHeld stops a playlist between two songs when the queue is paused, the
// host holds new work or the share is gone. The job waits as queued and
// goes on from the next song.
var errHeld = errors.New("held between two songs")

// geoBlocked is a block for one song, not for the whole playlist.
const geoBlocked BlockedError = "The site does not offer this media in the VPN region"

const (
	listSongPrefix  = "iglo-song "
	listTitlePrefix = "iglo-title "
)

// listPlaylist asks yt-dlp for the videos of a playlist without opening
// them. With --flat-playlist each entry prints its video templates, and the
// playlist: templates print once at the end (YoutubeDL.py
// process_ie_result and __process_playlist of yt-dlp 2026.12.12, checked
// 2026-12-23).
func listPlaylist(ctx context.Context, link, proxy string) (Listing, error) {
	if err := dialProxy(ctx, proxy); err != nil {
		return Listing{}, err
	}
	args := []string{
		"--ignore-config", "--no-plugin-dirs", "--no-remote-components", "--use-extractors", "youtube:tab",
		"--no-cache-dir", "--no-color", "--flat-playlist", "--playlist-end", strconv.Itoa(maxPlaylistSongs),
		"--socket-timeout", "20", "--retries", "0", "--extractor-retries", "0",
		"--print", listSongPrefix + "%(id)s %(title)j", "--print", "playlist:" + listTitlePrefix + "%(title)j",
	}
	acct, signedIn := accountFrom(ctx)
	cookies := ""
	if signedIn {
		var err error
		if cookies, err = checkoutAccount(acct); err != nil {
			return Listing{}, errAccount
		}
		args = append(args, "--cookies", cookies, "--sleep-requests", "1")
	}
	ctx, cancel := context.WithTimeout(ctx, 5*time.Minute)
	defer cancel()
	cmd := ytDLP(ctx, "/usr/local/bin/yt-dlp", args, link, proxy)
	var out capped
	var diagnostics tail
	cmd.Stdout = &out
	cmd.Stderr = &diagnostics
	err := cmd.Run()
	if cookies != "" {
		refused := accountRefused(string(diagnostics.data))
		checkinAccount(acct, cookies, refused)
		if refused && acct.refused != nil {
			acct.refused()
		}
		if err != nil && retryWithoutAccount(string(diagnostics.data), proxy != "") {
			return Listing{}, errAccount
		}
	}
	if err != nil {
		if errors.Is(ctx.Err(), context.DeadlineExceeded) {
			return Listing{}, errors.New("Listing the playlist timed out")
		}
		if failure := downloadError(string(diagnostics.data), proxy != ""); failure.Error() != "The download failed" {
			return Listing{}, failure
		}
		return Listing{}, errors.New("The playlist could not be read. Is it private?")
	}
	return parseListing(out.Bytes())
}

func parseListing(data []byte) (Listing, error) {
	var listing Listing
	seen := map[string]bool{}
	for line := range strings.Lines(string(data)) {
		line = strings.TrimRight(line, "\r\n")
		if entry, ok := strings.CutPrefix(line, listSongPrefix); ok {
			id, title, _ := strings.Cut(entry, " ")
			if videoID.MatchString(id) && !seen[id] && len(listing.IDs) < maxPlaylistSongs {
				seen[id] = true
				var text string
				if json.Unmarshal([]byte(title), &text) != nil {
					text = ""
				}
				listing.IDs = append(listing.IDs, id)
				listing.Titles = append(listing.Titles, metadataText(text))
			}
		} else if title, ok := strings.CutPrefix(line, listTitlePrefix); ok {
			var text string
			if json.Unmarshal([]byte(title), &text) == nil {
				listing.Title = metadataText(text)
			}
		}
	}
	if len(listing.IDs) == 0 {
		return Listing{}, errors.New("The playlist has no songs")
	}
	return listing, nil
}

// capped keeps the first 256 KiB of the output. 200 IDs and a title fit
// many times over.
type capped struct{ bytes.Buffer }

func (c *capped) Write(p []byte) (int, error) {
	if room := 256<<10 - c.Len(); room > 0 {
		c.Buffer.Write(p[:min(len(p), room)])
	}
	return len(p), nil
}

// processPlaylist downloads the songs of a playlist one by one, each as a
// single under its own artist, then writes the playlist as a .m3u8 file.
// The songs stay in the library when the job stops halfway, and a retry
// goes on where it stopped.
func (s *Service) processPlaylist(ctx context.Context, j Job, proxy string, run *runningJob) (string, error) {
	songs := slices.Clone(j.Songs)
	title := ""
	if j.Metadata != nil {
		title = j.Metadata.Title
	}
	if len(songs) == 0 {
		listing, err := s.List(withAccount(ctx, s.jobAccount(j)), j.URL, proxy)
		if errors.Is(err, errAccount) {
			listing, err = s.List(withAccount(ctx, account{}), j.URL, proxy)
		}
		if err != nil {
			return "", err
		}
		title = listing.Title
		for i, id := range listing.IDs {
			song := Song{ID: id}
			if i < len(listing.Titles) {
				song.Title = listing.Titles[i]
			}
			songs = append(songs, song)
		}
		if err := s.recordSongs(j.ID, songs, title); err != nil {
			return "", err
		}
	}
	s.mu.Lock()
	run.metadata = &Metadata{Title: title, Album: title, Tracks: make([]string, len(songs))}
	s.mu.Unlock()
	stage := filepath.Join(s.Dir, "staging", j.ID)
	unknown := 0
	for i := range songs {
		if err := ctx.Err(); err != nil {
			return "", err
		}
		if songs[i].File != "" {
			s.report(run, TrackUpdate{Index: i + 1, Count: len(songs), Done: true})
			continue
		}
		if !s.mayContinue() {
			return "", errHeld
		}
		songs[i].Failed, songs[i].Error = false, ""
		if file := s.knownSong(songs[i].ID, j.ID, j.Video); file != "" {
			songs[i].File = file
		} else {
			file, err := s.playlistSong(ctx, j, run, filepath.Join(stage, strconv.Itoa(i+1)), proxy, i, len(songs), songs[i].ID)
			switch {
			case err == nil:
				songs[i].File = file
				unknown = 0
			case ctx.Err() != nil:
				return "", ctx.Err()
			case songFailure(err):
				songs[i].Failed, songs[i].Error = true, err.Error()
				// Errors yt-dlp gives no reason for, many in a row, are more
				// likely the network than the songs. Stop and let a retry
				// try them again.
				if err.Error() == "The download failed" {
					unknown++
				}
				if unknown >= maxUnknownFailures {
					s.recordSongs(j.ID, songs, title)
					return "", errors.New("Several songs in a row failed. Retry goes on with them")
				}
			default:
				return "", err
			}
		}
		if err := s.recordSongs(j.ID, songs, title); err != nil {
			return "", err
		}
		s.report(run, TrackUpdate{Index: i + 1, Count: len(songs), Done: true})
	}
	var files []string
	for _, song := range songs {
		if song.File != "" {
			files = append(files, song.File)
		}
	}
	if len(files) == 0 {
		return "", errors.New("No song of the playlist could be downloaded")
	}
	if !s.MountOK() {
		return "", errors.New("output share is unavailable; the playlist file was not written")
	}
	// The write goes through commit, so a cancel can't land during or after
	// it and leave a file that a retry writes again.
	name := safeName(title, safeName(strings.TrimPrefix(j.URL, youtubePlaylist), "YouTube playlist"))
	var written string
	err := s.commit(ctx, run, func() error {
		var err error
		written, err = writePlaylist(s.Library, name, files, j.Playlist)
		return err
	})
	return written, err
}

// playlistSong downloads and publishes one song, like a single link.
func (s *Service) playlistSong(ctx context.Context, j Job, run *runningJob, stage, proxy string, index, count int, id string) (string, error) {
	ctx, cancel := context.WithTimeout(ctx, songTimeout)
	defer cancel()
	if err := os.MkdirAll(stage, 0700); err != nil {
		return "", err
	}
	defer os.RemoveAll(stage)
	var mu sync.Mutex
	meta := &Metadata{}
	ctx = context.WithValue(ctx, reportKey{}, progressReporter(func(update TrackUpdate) {
		artist := metadataText(update.Artist)
		if track := cleanTrackTitle(metadataText(firstText(update.Track, update.Title)), artist); track != "" {
			mu.Lock()
			meta.Title, meta.Artist = track, artist
			mu.Unlock()
		}
		update.Index, update.Count, update.Done = index+1, count, false
		s.report(run, update)
	}))
	song := Input{URL: youtubeWatch + id, Video: j.Video}
	// The account is looked up per song, so one that YouTube refused is
	// left out of the songs after it.
	err := s.Execute(withAccount(ctx, s.jobAccount(j)), song, stage, proxy)
	if errors.Is(err, errAccount) {
		// Like a single, try this song once without the account. The songs
		// after it keep the account.
		if err = os.RemoveAll(stage); err == nil {
			if err = os.MkdirAll(stage, 0700); err == nil {
				err = s.Execute(withAccount(ctx, account{}), song, stage, proxy)
			}
		}
	}
	if err != nil {
		if errors.Is(ctx.Err(), context.DeadlineExceeded) {
			return "", errors.New("The download timed out")
		}
		return "", err
	}
	mu.Lock()
	published := *meta
	mu.Unlock()
	return publishDownload(ctx, stage, s.Library, Job{Input: song}, &published, s.MountOK, func(publish func() error) error {
		return s.commitSong(ctx, run, publish)
	})
}

// songFailure says whether an error ends only this song. A block, a VPN
// failure, the account or the share stop the whole playlist, so a retry can
// go on where it stopped.
func songFailure(err error) bool {
	var blocked BlockedError
	var retry proxyRetry
	switch {
	case errors.Is(err, errAccount), errors.Is(err, refusedDestination), errors.As(err, &retry),
		errors.Is(err, errDirectLimited), errors.Is(err, errDirectSignIn):
		return false
	case errors.As(err, &blocked):
		return blocked == geoBlocked
	case strings.Contains(err.Error(), "share is unavailable"), strings.Contains(err.Error(), "symbolic link"):
		return false
	}
	return true
}

// mayContinue is the check of step, between two songs.
func (s *Service) mayContinue() bool {
	s.mu.Lock()
	paused := s.state.Paused
	s.mu.Unlock()
	return !paused && s.admitted() && s.MountOK()
}

// commitSong publishes one song. Unlike commit, the job can still be
// canceled afterwards, between two songs.
func (s *Service) commitSong(ctx context.Context, run *runningJob, publish func() error) error {
	s.mu.Lock()
	if err := ctx.Err(); err != nil {
		s.mu.Unlock()
		return err
	}
	run.committing = true
	s.mu.Unlock()
	err := publish()
	s.mu.Lock()
	run.committing = false
	s.mu.Unlock()
	return err
}

// recordSongs saves the songs of a running playlist, so a retry, a restart
// or a cancel keeps what was done.
func (s *Service) recordSongs(id string, songs []Song, title string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	index := slices.IndexFunc(s.state.Jobs, func(job Job) bool { return job.ID == id })
	if index < 0 {
		return nil
	}
	previous := s.state.Jobs[index]
	s.state.Jobs[index].Songs = slices.Clone(songs)
	if title != "" {
		s.state.Jobs[index].Metadata = &Metadata{Title: title, Album: title}
	}
	if err := s.save(); err != nil {
		s.state.Jobs[index] = previous
		return err
	}
	return nil
}

// knownSong finds a song that the queue already downloaded in the same
// mode, as a single or in another playlist, and that is still on the share.
func (s *Service) knownSong(id, except string, video bool) string {
	s.mu.Lock()
	var candidates []string
	for _, job := range s.state.Jobs {
		if job.ID == except || job.Video != video {
			continue
		}
		if job.State == "succeeded" && job.URL == youtubeWatch+id && job.File != "" {
			candidates = append(candidates, job.File)
		}
		for _, song := range job.Songs {
			if song.ID == id && song.File != "" {
				candidates = append(candidates, song.File)
			}
		}
	}
	s.mu.Unlock()
	root, err := os.OpenRoot(s.Library)
	if err != nil {
		return ""
	}
	defer root.Close()
	for _, file := range candidates {
		info, err := root.Lstat(file)
		if err == nil && info.Mode().IsRegular() && filepath.IsLocal(file) {
			return file
		}
	}
	return ""
}

// writePlaylist writes name.m3u8 in the playlists folder, with lines
// relative to that folder like the library service writes them. It never
// replaces a file of someone else: a taken name gets a suffix such as
// " (2)". previous is the file this job wrote before, which a retry
// replaces.
func writePlaylist(library, name string, files []string, previous string) (string, error) {
	var body strings.Builder
	body.WriteString("#EXTM3U\n")
	for _, file := range files {
		body.WriteString(path.Join("..", filepath.ToSlash(file)) + "\n")
	}
	root, err := os.OpenRoot(library)
	if err != nil {
		return "", err
	}
	defer root.Close()
	if err := root.Mkdir(playlistFolder, 0o775); err != nil && !errors.Is(err, fs.ErrExist) {
		return "", err
	}
	if info, err := root.Lstat(playlistFolder); err != nil || !info.IsDir() {
		return "", errors.New("the playlists folder is not a folder")
	}
	if previous != "" {
		dir, base := path.Split(previous)
		if info, err := root.Lstat(filepath.FromSlash(previous)); err == nil && info.Mode().IsRegular() &&
			dir == playlistFolder+"/" && strings.HasSuffix(base, ".m3u8") && !strings.HasPrefix(base, ".") {
			return previous, replaceFile(root, filepath.FromSlash(previous), body.String())
		}
	}
	// The library service shows only names that playlist.ValidName takes.
	name = strings.Trim(limitText(name, 90), ". ")
	if name == "" {
		name = "YouTube playlist"
	}
	for n := 1; n <= 100; n++ {
		candidate := name
		if n > 1 {
			candidate = fmt.Sprintf("%s (%d)", name, n)
		}
		rel := filepath.Join(playlistFolder, candidate+".m3u8")
		f, err := root.OpenFile(rel, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0o664)
		if errors.Is(err, fs.ErrExist) {
			continue
		}
		if err != nil {
			return "", err
		}
		_, err = f.WriteString(body.String())
		if closeErr := f.Close(); err == nil {
			err = closeErr
		}
		if err != nil {
			root.Remove(rel)
			return "", err
		}
		return filepath.ToSlash(rel), nil
	}
	return "", errors.New("too many playlists of this name")
}

// replaceFile writes a hidden file next to rel and renames it over rel.
func replaceFile(root *os.Root, rel, body string) error {
	temp := filepath.Join(filepath.Dir(rel), "."+filepath.Base(rel)+".tmp")
	f, err := root.OpenFile(temp, os.O_WRONLY|os.O_CREATE|os.O_TRUNC, 0o664)
	if err != nil {
		return err
	}
	_, err = f.WriteString(body)
	if closeErr := f.Close(); err == nil {
		err = closeErr
	}
	if err == nil {
		err = root.Rename(temp, rel)
	}
	if err != nil {
		root.Remove(temp)
	}
	return err
}

// failedSongs says whether a playlist job skipped a song.
func failedSongs(j Job) bool {
	return slices.ContainsFunc(j.Songs, func(song Song) bool { return song.Failed })
}
