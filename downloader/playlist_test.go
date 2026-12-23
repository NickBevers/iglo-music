package downloader

import (
	"context"
	"errors"
	"os"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"testing"

	"github.com/NickBevers/iglo-music/internal/playlist"
)

const testPlaylist = "PLRBp0Fe2GpgmgoscNFLxNyBVSFVdYmFkq"

func TestPlaylistLinks(t *testing.T) {
	for raw, want := range map[string]string{
		"https://music.youtube.com/playlist?list=" + testPlaylist:                  youtubePlaylist + testPlaylist,
		"https://www.youtube.com/playlist?list=" + testPlaylist + "&si=x":          youtubePlaylist + testPlaylist,
		"https://music.youtube.com/playlist?list=OLAK5uy_l1m0thk3g31NmIIz_vMIbWty": youtubePlaylist + "OLAK5uy_l1m0thk3g31NmIIz_vMIbWty",
	} {
		if got, err := Canonical(raw); err != nil || got != want {
			t.Errorf("%s: %q %v", raw, got, err)
		}
	}
	for _, raw := range []string{
		"https://music.youtube.com/playlist?list=RDCLAK5uy_kmPRjHDECIcuVwnKsx2Ng7fyNgFKWNJFs",
		"https://music.youtube.com/playlist?list=LM",
		"https://music.youtube.com/playlist?list=" + testPlaylist + "&list=" + testPlaylist,
		"https://youtu.be/playlist?list=" + testPlaylist,
		"https://music.youtube.com/playlist/?list=" + testPlaylist,
	} {
		if got, err := Canonical(raw); err == nil {
			t.Errorf("accepted %s as %s", raw, got)
		}
	}
	if !IsPlaylist(youtubePlaylist+testPlaylist) || IsAlbum(youtubePlaylist+testPlaylist) {
		t.Fatal("a PL list is a playlist")
	}
	if album := youtubePlaylist + "OLAK5uy_l1m0thk3g31NmIIz_vMIbWty"; IsPlaylist(album) || !IsAlbum(album) {
		t.Fatal("an OLAK5uy_ list is an album")
	}
	results, err := fixture(t).SubmitBatch(Batch{Links: []string{"https://music.youtube.com/playlist?list=" + testPlaylist}, Video: true})
	if err != nil || results[0].Job != nil || !strings.Contains(results[0].Error, "audio only") {
		t.Fatalf("queued a video playlist: %+v %v", results, err)
	}
}

func TestPlaylistAlbumUsesTheTabExtractor(t *testing.T) {
	cmd := downloadCommand(context.Background(), "yt-dlp", Input{URL: youtubePlaylist + "OLAK5uy_l1m0thk3g31NmIIz_vMIbWty"}, t.TempDir(), "", "")
	args := strings.Join(cmd.Args, " ")
	if !strings.Contains(args, "--use-extractors youtube,youtube:tab") || !strings.Contains(args, "--yes-playlist") {
		t.Fatal(args)
	}
}

func TestParseListing(t *testing.T) {
	out := listSongPrefix + `aaaaaaaaaaa "Two Hour Mix"` + "\n" + listSongPrefix + "not-an-id\n" + listSongPrefix + "aaaaaaaaaaa\n" +
		"[youtube:tab] noise\n" + listSongPrefix + "bbbbbbbbbbb NA\r\n" + listTitlePrefix + `"Road \u0007Trip"` + "\n"
	listing, err := parseListing([]byte(out))
	if err != nil || listing.Title != "Road Trip" || !slices.Equal(listing.IDs, []string{"aaaaaaaaaaa", "bbbbbbbbbbb"}) ||
		!slices.Equal(listing.Titles, []string{"Two Hour Mix", ""}) {
		t.Fatalf("%+v %v", listing, err)
	}
	if _, err := parseListing([]byte(listTitlePrefix + `"Empty"`)); err == nil {
		t.Fatal("accepted a playlist without songs")
	}
}

// playlistFixture is a signed-in worker with a fake playlist of the IDs.
func playlistFixture(t *testing.T, ids ...string) (*Service, *[]string) {
	t.Helper()
	s := fixture(t)
	os.WriteFile(filepath.Join(s.Dir, "admit-until"), []byte("-1"), 0644)
	cookies := saveAccount(t, "cookies")
	s.Account = func() string { return cookies }
	s.AccountDir = t.TempDir()
	s.List = func(ctx context.Context, link, _ string) (Listing, error) {
		if _, signedIn := accountFrom(ctx); !signedIn || link != youtubePlaylist+testPlaylist {
			t.Errorf("listed %s, signed in %v", link, signedIn)
		}
		return Listing{Title: "Road Trip", IDs: ids}, nil
	}
	var downloads []string
	s.Execute = func(ctx context.Context, in Input, stage, _ string) error {
		if _, signedIn := accountFrom(ctx); !signedIn {
			t.Error("a playlist song ran without the account")
		}
		id := strings.TrimPrefix(in.URL, youtubeWatch)
		downloads = append(downloads, id)
		ReportTrack(ctx, TrackUpdate{Index: 1, Count: 1, Title: "Song " + id[:1], Artist: "Artist " + id[:1]})
		return os.WriteFile(filepath.Join(stage, "clip.m4a"), []byte("song "+id), 0600)
	}
	if _, err := s.Submit(Input{URL: "https://music.youtube.com/playlist?list=" + testPlaylist}); err != nil {
		t.Fatal(err)
	}
	return s, &downloads
}

func TestPlaylistDownloadsEachSongAndWritesTheList(t *testing.T) {
	s, downloads := playlistFixture(t, "aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc")
	execute := s.Execute
	s.Execute = func(ctx context.Context, in Input, stage, proxy string) error {
		if strings.HasSuffix(in.URL, "bbbbbbbbbbb") {
			*downloads = append(*downloads, "bbbbbbbbbbb")
			return errors.New("The download failed")
		}
		return execute(ctx, in, stage, proxy)
	}
	s.step(context.Background())
	job := s.Status().Jobs[0]
	if job.State != "succeeded" || job.File != "playlists/Road Trip.m3u8" || job.Metadata == nil || job.Metadata.Title != "Road Trip" {
		t.Fatalf("%+v", job)
	}
	data, err := os.ReadFile(filepath.Join(s.Library, job.File))
	want := "#EXTM3U\n../audio/Artist a/Song a.m4a\n../audio/Artist c/Song c.m4a\n"
	if err != nil || string(data) != want {
		t.Fatalf("%q %v", data, err)
	}
	if got, err := os.ReadFile(filepath.Join(s.Library, "audio", "Artist c", "Song c.m4a")); err != nil || string(got) != "song ccccccccccc" {
		t.Fatal("the song is not in its artist folder", err)
	}
	if len(job.Songs) != 3 || !job.Songs[1].Failed || job.Songs[1].Error != "The download failed" || job.Songs[1].File != "" ||
		job.Songs[2].File != "audio/Artist c/Song c.m4a" || job.Songs[2].Error != "" {
		t.Fatalf("%+v", job.Songs)
	}
}

func TestPlaylistGoesOnWhereItStopped(t *testing.T) {
	s, downloads := playlistFixture(t, "aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc")
	listed := 0
	list := s.List
	s.List = func(ctx context.Context, link, proxy string) (Listing, error) {
		listed++
		return list(ctx, link, proxy)
	}
	execute := s.Execute
	limited := true
	s.Execute = func(ctx context.Context, in Input, stage, proxy string) error {
		if limited && strings.HasSuffix(in.URL, "bbbbbbbbbbb") {
			return BlockedError("The site is limiting requests")
		}
		return execute(ctx, in, stage, proxy)
	}
	s.step(context.Background())
	job := s.Status().Jobs[0]
	if job.State != "blocked" || job.Songs[0].File == "" || job.Songs[1].File != "" || job.Songs[1].Failed {
		t.Fatalf("a block must stop the playlist, not skip the song: %+v", job)
	}
	restarted, err := New(s.Dir, s.Library)
	if err != nil || len(restarted.Status().Jobs[0].Songs) != 3 {
		t.Fatal("the songs were not saved", err)
	}
	limited = false
	if err := s.Approve(job.ID); err != nil {
		t.Fatal(err)
	}
	s.step(context.Background())
	job = s.Status().Jobs[0]
	if job.State != "succeeded" || listed != 1 || !slices.Equal(*downloads, []string{"aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc"}) {
		t.Fatalf("listed %d times, downloaded %v: %+v", listed, *downloads, job)
	}
	if entries, _ := os.ReadDir(filepath.Join(s.Library, "audio")); len(entries) != 3 {
		t.Fatalf("a song was downloaded twice: %v", entries)
	}
}

func TestPlaylistWaitsWhilePaused(t *testing.T) {
	s, downloads := playlistFixture(t, "aaaaaaaaaaa", "bbbbbbbbbbb")
	execute := s.Execute
	s.Execute = func(ctx context.Context, in Input, stage, proxy string) error {
		s.Pause(true)
		return execute(ctx, in, stage, proxy)
	}
	s.step(context.Background())
	if job := s.Status().Jobs[0]; job.State != "queued" || len(*downloads) != 1 {
		t.Fatalf("a pause must hold the playlist after the song: %+v", job)
	}
	s.Execute = execute
	s.Pause(false)
	s.step(context.Background())
	if job := s.Status().Jobs[0]; job.State != "succeeded" || len(*downloads) != 2 {
		t.Fatalf("%v %+v", *downloads, job)
	}
}

func TestPlaylistReusesSongsOnTheShare(t *testing.T) {
	s, downloads := playlistFixture(t, "aaaaaaaaaaa", "bbbbbbbbbbb")
	single := Job{ID: strings.Repeat("1", 32), Input: Input{URL: youtubeWatch + "bbbbbbbbbbb"}, State: "succeeded", File: "audio/Old/Song b.opus"}
	os.MkdirAll(filepath.Join(s.Library, "audio", "Old"), 0700)
	os.WriteFile(filepath.Join(s.Library, single.File), []byte("old"), 0600)
	s.mu.Lock()
	s.state.Jobs = append(s.state.Jobs, single)
	s.mu.Unlock()
	s.step(context.Background())
	job := s.Status().Jobs[0]
	if job.State != "succeeded" || !slices.Equal(*downloads, []string{"aaaaaaaaaaa"}) || job.Songs[1].File != single.File {
		t.Fatalf("%v %+v", *downloads, job)
	}
}

func TestPlaylistFileNeverReplacesOne(t *testing.T) {
	library := t.TempDir()
	first, err := writePlaylist(library, "Mix", []string{"audio/A/a.m4a"}, "")
	if err != nil || first != "playlists/Mix.m3u8" {
		t.Fatal(first, err)
	}
	second, err := writePlaylist(library, "Mix", []string{"audio/B/b.m4a"}, "")
	if err != nil || second != "playlists/Mix (2).m3u8" {
		t.Fatal(second, err)
	}
	if data, _ := os.ReadFile(filepath.Join(library, first)); string(data) != "#EXTM3U\n../audio/A/a.m4a\n" {
		t.Fatalf("%q", data)
	}

	escaped := t.TempDir()
	library = t.TempDir()
	os.Symlink(escaped, filepath.Join(library, playlistFolder))
	if _, err := writePlaylist(library, "Mix", []string{"audio/A/a.m4a"}, ""); err == nil {
		t.Fatal("followed a link out of the library")
	}
	if entries, _ := os.ReadDir(escaped); len(entries) != 0 {
		t.Fatal("wrote outside the library")
	}
}

func TestPlaylistProgressCountsEverySong(t *testing.T) {
	ids := make([]string, 60)
	for i := range ids {
		ids[i] = "a" + strings.Repeat("0", 10-len(strconv.Itoa(i))) + strconv.Itoa(i)
	}
	s, downloads := playlistFixture(t, ids...)
	var last Progress
	execute := s.Execute
	s.Execute = func(ctx context.Context, in Input, stage, proxy string) error {
		err := execute(ctx, in, stage, proxy)
		if p := s.Status().Jobs[0].Progress; p != nil {
			last = *p
		}
		return err
	}
	s.step(context.Background())
	if len(*downloads) != 60 || last.TrackCount != 60 || last.TrackIndex != 60 {
		t.Fatalf("%d songs, progress %+v", len(*downloads), last)
	}
}

// The library service reads the file as the share is laid out on the host:
// songs under audio, playlists next to it.
func TestPlaylistFileOpensInTheLibraryService(t *testing.T) {
	library := t.TempDir()
	rel, err := writePlaylist(library, "Road Trip", []string{"audio/Artist a/Song a.m4a", "audio/Artist c/Song c.m4a"}, "")
	if err != nil {
		t.Fatal(err)
	}
	store := &playlist.Store{Dir: filepath.Join(library, playlistFolder), Library: filepath.Join(library, "audio"), StateFile: filepath.Join(t.TempDir(), "ids.json")}
	file, err := store.Read(strings.TrimSuffix(filepath.Base(rel), ".m3u8"))
	if err != nil || len(file.Entries) != 2 || file.Entries[0].Path != "Artist a/Song a.m4a" || file.Entries[1].Path != "Artist c/Song c.m4a" {
		t.Fatalf("%+v %v", file, err)
	}
}

func TestPlaylistCancelBeforeTheFileWritesNothing(t *testing.T) {
	s, _ := playlistFixture(t, "aaaaaaaaaaa", "bbbbbbbbbbb")
	execute := s.Execute
	s.Execute = func(ctx context.Context, in Input, stage, proxy string) error {
		err := execute(ctx, in, stage, proxy)
		if strings.HasSuffix(in.URL, "bbbbbbbbbbb") {
			id := s.Status().Jobs[0].ID
			if result, actErr := s.Act(Action{ID: id, Kind: "cancel"}); actErr != nil || result.Error != "" {
				t.Errorf("cancel refused: %+v %v", result, actErr)
			}
		}
		return err
	}
	s.step(context.Background())
	if job := s.Status().Jobs[0]; job.State != "canceled" {
		t.Fatalf("%+v", job)
	}
	if entries, _ := os.ReadDir(filepath.Join(s.Library, playlistFolder)); len(entries) != 0 {
		t.Fatalf("a canceled playlist wrote its file: %v", entries)
	}
}

func TestPlaylistUndoOfACancelKeepsTheNewSongs(t *testing.T) {
	s, _ := playlistFixture(t, "aaaaaaaaaaa", "bbbbbbbbbbb")
	id := s.Status().Jobs[0].ID
	s.Act(Action{ID: id, Kind: "cancel"})
	s.recordSongs(id, []Song{{ID: "aaaaaaaaaaa", File: "audio/A/a.m4a"}, {ID: "bbbbbbbbbbb"}}, "Road Trip")
	if result, err := s.Act(Action{ID: id, Kind: "undo"}); err != nil || result.Error != "" {
		t.Fatal(result, err)
	}
	if job := s.Status().Jobs[0]; job.State != "queued" || len(job.Songs) != 2 || job.Songs[0].File == "" {
		t.Fatalf("undo put back an old song list: %+v", job)
	}
}

func TestPlaylistSongRetriesWithoutTheAccountAlone(t *testing.T) {
	s, _ := playlistFixture(t, "aaaaaaaaaaa", "bbbbbbbbbbb")
	var signedIn []bool
	s.Execute = func(ctx context.Context, in Input, stage, proxy string) error {
		_, ok := accountFrom(ctx)
		signedIn = append(signedIn, ok)
		if ok && strings.HasSuffix(in.URL, "aaaaaaaaaaa") {
			return errAccount
		}
		id := strings.TrimPrefix(in.URL, youtubeWatch)
		ReportTrack(ctx, TrackUpdate{Index: 1, Title: "Song " + id[:1], Artist: "Artist " + id[:1]})
		return os.WriteFile(filepath.Join(stage, "clip.m4a"), []byte("song"), 0600)
	}
	s.step(context.Background())
	job := s.Status().Jobs[0]
	if job.State != "succeeded" || job.WithoutAccount || !slices.Equal(signedIn, []bool{true, false, true}) {
		t.Fatalf("signed in %v: %+v", signedIn, job)
	}
}

func TestAgeGateEndsOnlyTheSong(t *testing.T) {
	err := downloadError("ERROR: [youtube] aaaaaaaaaaa: Sign in to confirm your age. This video may be inappropriate for some users.\n", true)
	if !songFailure(err) {
		t.Fatalf("%v stops the playlist", err)
	}
	for _, line := range []string{"ERROR: [youtube] x: Sign in to confirm you're not a bot\n", "ERROR: unable to download: HTTP Error 429: Too Many Requests\n", "ERROR: Unable to connect to proxy\n"} {
		if songFailure(downloadError(line, true)) {
			t.Errorf("%q skips the song instead of stopping", line)
		}
	}
	if !songFailure(downloadError("ERROR: [youtube] x: Video unavailable\n", true)) || !songFailure(geoBlocked) {
		t.Fatal("a song problem stops the playlist")
	}
}

func TestPlaylistStopsAfterUnexplainedFailuresAndRetriesThem(t *testing.T) {
	s, downloads := playlistFixture(t, "aaaaaaaaaaa", "bbbbbbbbbbb", "ccccccccccc", "ddddddddddd", "eeeeeeeeeee")
	execute := s.Execute
	offline := true
	s.Execute = func(ctx context.Context, in Input, stage, proxy string) error {
		if offline && !strings.HasSuffix(in.URL, "aaaaaaaaaaa") {
			return errors.New("The download failed")
		}
		return execute(ctx, in, stage, proxy)
	}
	s.step(context.Background())
	job := s.Status().Jobs[0]
	if job.State != "failed" || job.Songs[4].Failed || !job.Songs[3].Failed {
		t.Fatalf("did not stop after three: %+v", job)
	}
	offline = false
	s.Act(Action{ID: job.ID, Kind: "retry"})
	s.step(context.Background())
	if job = s.Status().Jobs[0]; job.State != "succeeded" || failedSongs(job) || len(*downloads) != 5 {
		t.Fatalf("%v %+v", *downloads, job)
	}
}

func TestPlaylistRetryOfASkippedSongRewritesItsFile(t *testing.T) {
	s, _ := playlistFixture(t, "aaaaaaaaaaa", "bbbbbbbbbbb")
	execute := s.Execute
	gone := true
	s.Execute = func(ctx context.Context, in Input, stage, proxy string) error {
		if gone && strings.HasSuffix(in.URL, "bbbbbbbbbbb") {
			return errors.New("The video is age-restricted")
		}
		return execute(ctx, in, stage, proxy)
	}
	s.step(context.Background())
	job := s.Status().Jobs[0]
	if job.State != "succeeded" || !failedSongs(job) {
		t.Fatalf("%+v", job)
	}
	gone = false
	if result, _ := s.Act(Action{ID: job.ID, Kind: "retry"}); result.Error != "" {
		t.Fatal(result.Error)
	}
	s.step(context.Background())
	job = s.Status().Jobs[0]
	entries, _ := os.ReadDir(filepath.Join(s.Library, playlistFolder))
	data, _ := os.ReadFile(filepath.Join(s.Library, job.File))
	if job.File != "playlists/Road Trip.m3u8" || len(entries) != 1 || strings.Count(string(data), "\n") != 3 {
		t.Fatalf("%s %v %q", job.File, entries, data)
	}
}

func TestLongPlaylistNamesStayValid(t *testing.T) {
	name := strings.Repeat("a", 89) + " b"
	rel, err := writePlaylist(t.TempDir(), name, []string{"audio/A/a.m4a"}, "")
	if err != nil {
		t.Fatal(err)
	}
	if base := strings.TrimSuffix(filepath.Base(rel), ".m3u8"); playlist.ValidName(base) != nil {
		t.Fatalf("%q is not a valid playlist name", base)
	}
}

func TestBlockedJobRetriesOverTheVPN(t *testing.T) {
	s := fixture(t)
	os.WriteFile(filepath.Join(s.Dir, "admit-until"), []byte("-1"), 0644)
	blocked := true
	s.Execute = func(_ context.Context, _ Input, stage, proxy string) error {
		if blocked {
			return BlockedError("The site asked for a sign in or a safety check")
		}
		if proxy == "" {
			t.Error("the retry left the VPN")
		}
		return os.WriteFile(filepath.Join(stage, "clip.m4a"), []byte("song"), 0600)
	}
	job, _ := s.Submit(Input{URL: "https://youtu.be/12345678901"})
	s.step(context.Background())
	if got := s.Status().Jobs[0]; got.State != "blocked" {
		t.Fatalf("%+v", got)
	}
	blocked = false
	if result, err := s.Act(Action{ID: job.ID, Kind: "retry"}); err != nil || result.Error != "" {
		t.Fatal(result, err)
	}
	s.step(context.Background())
	if got := s.Status().Jobs[0]; got.State != "succeeded" || got.WithoutVPN {
		t.Fatalf("%+v", got)
	}
}

func TestSongReasonsWithAndWithoutTheVPN(t *testing.T) {
	for line, want := range map[string]string{
		"ERROR: [youtube] x: Private video. Sign in if you've been granted access to this video\n": "The video is private",
		"ERROR: [youtube] x: Video unavailable. This video has been removed by the uploader\n":     "The video is unavailable or removed",
		"ERROR: [youtube] x: Join this channel to get access to members-only content\n":            "The video is for channel members only",
		"ERROR: [youtube] x: Sign in to confirm your age\n":                                        "The video is age-restricted",
	} {
		for _, vpn := range []bool{true, false} {
			if err := downloadError(line, vpn); err.Error() != want || !songFailure(err) {
				t.Errorf("vpn %v, %q: %v", vpn, line, err)
			}
		}
	}
	for _, line := range []string{"ERROR: [youtube] x: Sign in to confirm you're not a bot\n", "ERROR: HTTP Error 429: Too Many Requests\n"} {
		if err := downloadError(line, false); songFailure(err) {
			t.Errorf("%q without the VPN skips the song instead of stopping: %v", line, err)
		}
	}
	if !strings.Contains(durationFilter, "duration <=? 10800 ") {
		t.Fatal(durationFilter)
	}
}
