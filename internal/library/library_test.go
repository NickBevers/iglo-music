package library

import (
	"context"
	"errors"
	"os"
	"path/filepath"
	"slices"
	"sync/atomic"
	"testing"

	"github.com/NickBevers/iglo-music/internal/api"
)

func TestParseProbeReadsFormatAndStreamTags(t *testing.T) {
	// An M4A from yt-dlp: tags in the format, the cover as a picture stream.
	m4a := `{"format":{"duration":"212.4","tags":{"title":"Song","artist":"Band","album":"Record","genre":"Rock; Pop","track":"3/12","date":"2019-05-01"}},
	"streams":[{"codec_type":"audio"},{"codec_type":"video","disposition":{"attached_pic":1}}]}`
	m, err := parseProbe([]byte(m4a))
	if err != nil {
		t.Fatal(err)
	}
	if m.Title != "Song" || m.Artist != "Band" || m.Album != "Record" || m.Number != 3 || m.Year != 2019 || !m.Cover || !m.Audio || m.Duration != 212.4 {
		t.Fatalf("m4a: %+v", m)
	}
	if !slices.Equal(m.Genres, []string{"Rock", "Pop"}) {
		t.Fatalf("genres: %v", m.Genres)
	}
	// An Opus file: the tags are on the audio stream, in upper case.
	opus := `{"format":{"duration":"10"},"streams":[{"codec_type":"audio","tags":{"TITLE":"Quiet","ARTIST":"Solo","ALBUMARTIST":"Various","GENRE":"Jazz/jazz","TRACKNUMBER":"7","DISCNUMBER":"2"}}]}`
	m, err = parseProbe([]byte(opus))
	if err != nil {
		t.Fatal(err)
	}
	if m.Title != "Quiet" || m.AlbumArtist != "Various" || m.Number != 7 || m.Disc != 2 || m.Cover || !slices.Equal(m.Genres, []string{"Jazz"}) {
		t.Fatalf("opus: %+v", m)
	}
	// A BPM tag, as DJ software writes it.
	m, _ = parseProbe([]byte(`{"format":{"tags":{"TBPM":"128.00"}},"streams":[{"codec_type":"audio"}]}`))
	if m.BPM != 128 || !m.Analyzed {
		t.Fatalf("bpm tag: %+v", m)
	}
	// A picture alone is no song.
	m, _ = parseProbe([]byte(`{"format":{},"streams":[{"codec_type":"video"}]}`))
	if m.Audio {
		t.Fatal("a file without audio counted as a song")
	}
}

func TestTrackForFillsWhatTagsLack(t *testing.T) {
	tr := TrackFor("folder/abc123.m4a", Meta{Audio: true})
	if tr.Title != "abc123" || tr.Artist != unknownArtist || tr.Album != singles {
		t.Fatalf("untagged: %+v", tr)
	}
	// The same album with other case and spaces is one album.
	a := TrackFor("a.m4a", Meta{Artist: "The Band", Album: "Live  At Home"})
	b := TrackFor("b.m4a", Meta{Artist: "the band", Album: "live at home"})
	if a.AlbumID != b.AlbumID || a.ArtistID != b.ArtistID || a.ID == b.ID {
		t.Fatal("album or artist IDs differ by case")
	}
	// The album artist owns a compilation, not each track's artist.
	c := TrackFor("c.m4a", Meta{Artist: "Guest", AlbumArtist: "Various", Album: "Hits"})
	d := TrackFor("d.m4a", Meta{Artist: "Other", AlbumArtist: "Various", Album: "Hits"})
	if c.AlbumID != d.AlbumID || c.ArtistID != d.ArtistID {
		t.Fatal("a compilation split by track artist")
	}
}

func sampleTracks() []Meta {
	return []Meta{
		{Title: "Two", Artist: "The Beatles", Album: "Abbey Road", Number: 2, Year: 1969, Genres: []string{"Rock"}, Duration: 100, Audio: true},
		{Title: "One", Artist: "The Beatles", Album: "Abbey Road", Number: 1, Year: 1969, Genres: []string{"Rock"}, Duration: 50, Cover: true, Audio: true},
		{Title: "Blue", Artist: "Adele", Album: "21", Number: 1, Year: 2011, Genres: []string{"Pop", "Soul"}, Audio: true},
		{Title: "Early", Artist: "Adele", Album: "19", Number: 1, Year: 2008, Genres: []string{"pop"}, Audio: true},
	}
}

func sampleIndex() *Index {
	var tracks = []string{"b2.m4a", "b1.m4a", "a21.m4a", "a19.m4a"}
	var list []api.Track
	for i, m := range sampleTracks() {
		list = append(list, TrackFor(tracks[i], m))
	}
	return Build(list)
}

func TestIndexGroupsAndOrders(t *testing.T) {
	x := sampleIndex()
	tracks, albums, artists, genres := x.counts()
	if tracks != 4 || albums != 3 || artists != 2 || genres != 3 {
		t.Fatalf("counts %d %d %d %d", tracks, albums, artists, genres)
	}
	// "The Beatles" sorts under B, after Adele.
	if names := artistNames(x.Artists()); !slices.Equal(names, []string{"Adele", "The Beatles"}) {
		t.Fatalf("artists %v", names)
	}
	abbey := x.Albums()[2]
	view, ok := x.Album(abbey.ID)
	if !ok || view.Name != "Abbey Road" || view.Tracks != 2 || view.Duration != 150 || view.TrackList[0].Title != "One" {
		t.Fatalf("album %+v", view)
	}
	if view.Cover != view.TrackList[0].ID {
		t.Fatal("the cover is not the track with a picture")
	}
	// The newest album of an artist comes first.
	adele, _ := x.Artist(x.Artists()[0].ID)
	if adele.AlbumList[0].Name != "21" || adele.AlbumList[1].Name != "19" {
		t.Fatalf("artist albums %+v", adele.AlbumList)
	}
	// "Pop" and "pop" are one genre with both albums.
	for _, g := range x.Genres() {
		if g.Name == "Pop" && (g.Albums != 2 || g.Tracks != 2) {
			t.Fatalf("pop %+v", g)
		}
	}
}

func artistNames(list []api.Artist) []string {
	var out []string
	for _, a := range list {
		out = append(out, a.Name)
	}
	return out
}

func TestSearchNeedsEveryWord(t *testing.T) {
	x := sampleIndex()
	r := x.Search("beatles one", 10)
	if len(r.Tracks) != 1 || r.Tracks[0].Title != "One" || len(r.Artists) != 0 {
		t.Fatalf("search %+v", r)
	}
	if r := x.Search("ADELE", 10); len(r.Artists) != 1 || len(r.Albums) != 2 || len(r.Tracks) != 2 {
		t.Fatalf("search adele %+v", r)
	}
	if r := x.Search("  ", 10); len(r.Tracks) != 0 || r.Tracks == nil {
		t.Fatal("an empty search found something or sent null")
	}
}

// fakeProbe answers from a map of file names, and counts its calls.
type fakeProbe struct {
	meta  map[string]Meta
	calls atomic.Int32
}

func (f *fakeProbe) probe(_ context.Context, path string) (Meta, error) {
	f.calls.Add(1)
	m, ok := f.meta[filepath.Base(path)]
	if !ok {
		return Meta{}, errors.New("unreadable")
	}
	return m, nil
}

func write(t *testing.T, path string) {
	t.Helper()
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, []byte(path), 0o644); err != nil {
		t.Fatal(err)
	}
}

func TestScanUsesTheCacheAndSkipsHiddenFiles(t *testing.T) {
	root, data := t.TempDir(), t.TempDir()
	meta := sampleTracks()
	probe := &fakeProbe{meta: map[string]Meta{"b2.m4a": meta[0], "b1.opus": meta[1], "broken.mp3": {}}}
	write(t, filepath.Join(root, "beatles", "b2.m4a"))
	write(t, filepath.Join(root, "beatles", "b1.opus"))
	write(t, filepath.Join(root, "broken.mp3"))
	write(t, filepath.Join(root, "cover.jpg"))
	// The worker publishes through a hidden file; it is never read.
	write(t, filepath.Join(root, ".b3.m4a.tmp.m4a"))
	write(t, filepath.Join(root, ".hidden", "x.m4a"))
	cache := filepath.Join(data, "library.json")

	lib := New(root, cache, probe.probe, nil, t.Logf)
	if err := lib.Scan(context.Background()); err != nil {
		t.Fatal(err)
	}
	if s := lib.Status(); s.Tracks != 2 || s.Albums != 1 || s.Scanned == "" || s.Error != "" {
		t.Fatalf("status %+v", s)
	}
	if probe.calls.Load() != 3 {
		t.Fatalf("probed %d files, want 3", probe.calls.Load())
	}

	// A restart answers from the cache before any scan, and a scan probes
	// nothing that didn't change.
	again := New(root, cache, probe.probe, nil, t.Logf)
	if s := again.Status(); s.Tracks != 2 {
		t.Fatalf("from cache: %+v", s)
	}
	info, _ := os.Stat(cache)
	if err := again.Scan(context.Background()); err != nil {
		t.Fatal(err)
	}
	if probe.calls.Load() != 3 {
		t.Fatalf("a second scan probed again: %d", probe.calls.Load())
	}
	if after, _ := os.Stat(cache); !after.ModTime().Equal(info.ModTime()) {
		t.Fatal("the cache was written without a change")
	}

	// A new file is probed; a removed one leaves the index.
	probe.meta["a21.flac"] = meta[2]
	write(t, filepath.Join(root, "adele", "a21.flac"))
	os.Remove(filepath.Join(root, "beatles", "b2.m4a"))
	if err := again.Scan(context.Background()); err != nil {
		t.Fatal(err)
	}
	if s := again.Status(); s.Tracks != 2 || s.Artists != 2 || probe.calls.Load() != 4 {
		t.Fatalf("after changes %+v, %d probes", s, probe.calls.Load())
	}
	if _, ok := again.Index().TrackAt("adele/a21.flac"); !ok {
		t.Fatal("new file missing")
	}
}

func TestScanWithoutTheFolderKeepsTheIndex(t *testing.T) {
	root := t.TempDir()
	probe := &fakeProbe{meta: map[string]Meta{"b1.m4a": sampleTracks()[1]}}
	write(t, filepath.Join(root, "b1.m4a"))
	lib := New(root, "", probe.probe, nil, t.Logf)
	if err := lib.Scan(context.Background()); err != nil {
		t.Fatal(err)
	}
	// The share drops: the songs stay listed, and the status says why.
	lib.Root = filepath.Join(root, "gone")
	if err := lib.Scan(context.Background()); err == nil {
		t.Fatal("no error for a missing folder")
	}
	if s := lib.Status(); s.Tracks != 1 || s.Error == "" {
		t.Fatalf("status %+v", s)
	}
}

func TestFileStaysInsideTheLibrary(t *testing.T) {
	lib := New("/music", "", nil, nil, nil)
	for _, path := range []string{"../etc/passwd", "/etc/passwd", "a/../../b"} {
		if _, err := lib.File(TrackFor(path, Meta{})); err == nil {
			t.Errorf("%s was allowed", path)
		}
	}
	if got, err := lib.File(TrackFor("a/b.m4a", Meta{})); err != nil || got != "/music/a/b.m4a" {
		t.Fatalf("%s %v", got, err)
	}
}

func TestTempoIsMeasuredOnce(t *testing.T) {
	root, data := t.TempDir(), t.TempDir()
	cache := filepath.Join(data, "library.json")
	tagged := Meta{Title: "Tagged", Audio: true, Duration: 100}
	probe := &fakeProbe{meta: map[string]Meta{"a.m4a": {Title: "A", Audio: true, Duration: 100}, "b.m4a": {Title: "B", Audio: true, Duration: 100}}}
	write(t, filepath.Join(root, "a.m4a"))
	write(t, filepath.Join(root, "b.m4a"))

	// A library from before tempos: scanned without an analyzer.
	if err := New(root, cache, probe.probe, nil, t.Logf).Scan(context.Background()); err != nil {
		t.Fatal(err)
	}
	var analyzed atomic.Int32
	analyze := func(_ context.Context, path string, duration float64) (float64, error) {
		analyzed.Add(1)
		if filepath.Base(path) == "b.m4a" {
			return 0, errors.New("no audio")
		}
		return 128, nil
	}
	lib := New(root, cache, probe.probe, analyze, t.Logf)
	if err := lib.Scan(context.Background()); err != nil {
		t.Fatal(err)
	}
	// Both are measured without being probed again; b failed and stays 0.
	if analyzed.Load() != 2 || probe.calls.Load() != 2 {
		t.Fatalf("%d analyzed, %d probed", analyzed.Load(), probe.calls.Load())
	}
	if a, _ := lib.Index().TrackAt("a.m4a"); a.BPM != 128 {
		t.Fatalf("a: %+v", a)
	}
	// Nothing is measured twice, also not the one that failed.
	if err := New(root, cache, probe.probe, analyze, t.Logf).Scan(context.Background()); err != nil {
		t.Fatal(err)
	}
	if analyzed.Load() != 2 {
		t.Fatalf("measured again: %d", analyzed.Load())
	}
	// A BPM tag wins and needs no measuring.
	tagged.BPM, tagged.Analyzed = 92, true
	probe.meta["c.m4a"] = tagged
	write(t, filepath.Join(root, "c.m4a"))
	lib.Scan(context.Background())
	if c, _ := lib.Index().TrackAt("c.m4a"); c.BPM != 92 || analyzed.Load() != 2 {
		t.Fatalf("tagged: %+v, %d analyzed", c, analyzed.Load())
	}
	// A BPM list takes half and double tempos, within a genre too.
	if got := lib.Index().Tempo(60, 66, ""); len(got) != 1 || got[0].Title != "A" {
		t.Fatalf("64 BPM list: %+v", got)
	}
	if got := lib.Index().Tempo(60, 66, "nope"); len(got) != 0 {
		t.Fatalf("unknown genre: %+v", got)
	}
}
