package library

import (
	"cmp"
	"crypto/sha256"
	"encoding/hex"
	"path/filepath"
	"slices"
	"strings"

	"github.com/NickBevers/iglo-music/api"
	"github.com/NickBevers/iglo-music/internal/tempo"
)

// Index is the library at one moment. It never changes after Build: a scan
// makes a new one, so readers need no lock.
type Index struct {
	tracks  map[string]api.Track
	order   []string // track IDs by artist, album, disc, number, title
	byPath  map[string]trackPath
	covers  folderCovers
	moves   map[string]string
	missing map[string]*missingTrack
	albums  map[string]*group[api.Album]
	artists map[string]*group[api.Artist]
	genres  map[string]*group[api.Genre]
}

type trackPath struct {
	id       string
	tagged   bool
	embedded bool
}

// group is an album, artist or genre with its tracks and albums, in order.
type group[T any] struct {
	item   T
	tracks []string
	albums []string
}

const (
	unknownArtist = "Unknown artist"
	singles       = "Singles"
)

// id is a short stable ID of a name of a kind.
func id(kind, name string) string {
	sum := sha256.Sum256([]byte(kind + "\x00" + name))
	return hex.EncodeToString(sum[:8])
}

// TrackID gives the ID of a path relative to the library.
func TrackID(path string) string { return id("track", path) }

// TrackFor makes the track of a file at path, relative to the library, from
// its tags. A song without tags still gets a title, an artist and an album.
func TrackFor(path string, m Meta) api.Track {
	t := api.Track{
		ID: TrackID(path), Path: path,
		Title: m.Title, Artist: m.Artist, AlbumArtist: m.AlbumArtist, Album: m.Album,
		Genres: m.Genres, Number: m.Number, Disc: m.Disc, Year: m.Year,
		Duration: m.Duration, Cover: m.Cover, BPM: m.BPM,
	}
	if t.Title == "" {
		t.Title = strings.TrimSuffix(filepath.Base(path), filepath.Ext(path))
	}
	if t.Artist == "" {
		t.Artist = cmp.Or(t.AlbumArtist, unknownArtist)
	}
	if t.Album == "" {
		t.Album = singles
	}
	owner := cmp.Or(t.AlbumArtist, t.Artist)
	t.ArtistID = id("artist", fold(owner))
	t.AlbumID = id("album", fold(owner)+"\x00"+fold(t.Album))
	return t
}

// Build makes the index of tracks.
func Build(tracks []api.Track) *Index {
	return build(tracks, nil)
}

func build(tracks []api.Track, files map[string]*cacheEntry) *Index {
	x := &Index{
		tracks:  make(map[string]api.Track, len(tracks)),
		byPath:  make(map[string]trackPath, len(tracks)),
		albums:  map[string]*group[api.Album]{},
		artists: map[string]*group[api.Artist]{},
		genres:  map[string]*group[api.Genre]{},
	}
	sorted := slices.Clone(tracks)
	slices.SortFunc(sorted, compareTracks)
	for _, t := range sorted {
		x.tracks[t.ID] = t
		path := trackPath{id: t.ID, embedded: t.Cover}
		if entry := files[t.Path]; entry != nil {
			m := entry.Meta
			path.tagged = strings.TrimSpace(m.Title) != "" &&
				(strings.TrimSpace(m.Artist) != "" || strings.TrimSpace(m.Album) != "")
		}
		x.byPath[t.Path] = path
		x.order = append(x.order, t.ID)

		owner := cmp.Or(t.AlbumArtist, t.Artist)
		artist := x.artists[t.ArtistID]
		if artist == nil {
			artist = &group[api.Artist]{item: api.Artist{ID: t.ArtistID, Name: owner}}
			x.artists[t.ArtistID] = artist
		}
		artist.tracks = append(artist.tracks, t.ID)
		album := x.albums[t.AlbumID]
		if album == nil {
			album = &group[api.Album]{item: api.Album{ID: t.AlbumID, Name: t.Album, Artist: owner, ArtistID: t.ArtistID}}
			x.albums[t.AlbumID] = album
			artist.albums = append(artist.albums, t.AlbumID)
		}
		album.tracks = append(album.tracks, t.ID)
		a := &album.item
		a.Tracks++
		a.Duration += t.Duration
		a.Year = max(a.Year, t.Year)
		if a.Cover == "" && t.Cover {
			a.Cover = t.ID
		}
		for _, name := range t.Genres {
			a.Genres = appendFold(a.Genres, name)
			gid := id("genre", fold(name))
			genre := x.genres[gid]
			if genre == nil {
				genre = &group[api.Genre]{item: api.Genre{ID: gid, Name: name}}
				x.genres[gid] = genre
			}
			genre.tracks = append(genre.tracks, t.ID)
			if !slices.Contains(genre.albums, t.AlbumID) {
				genre.albums = append(genre.albums, t.AlbumID)
			}
		}
	}
	for _, a := range x.artists {
		a.item.Albums, a.item.Tracks = len(a.albums), len(a.tracks)
	}
	for _, g := range x.genres {
		g.item.Albums, g.item.Tracks = len(g.albums), len(g.tracks)
	}
	return x
}

// compareTracks orders by artist, album, disc, number, then title and path.
func compareTracks(a, b api.Track) int {
	return cmp.Or(
		cmp.Compare(sortKey(cmp.Or(a.AlbumArtist, a.Artist)), sortKey(cmp.Or(b.AlbumArtist, b.Artist))),
		cmp.Compare(sortKey(a.Album), sortKey(b.Album)),
		cmp.Compare(a.Disc, b.Disc),
		cmp.Compare(a.Number, b.Number),
		cmp.Compare(sortKey(a.Title), sortKey(b.Title)),
		cmp.Compare(a.Path, b.Path),
	)
}

// fold is a name for comparing: lower case, single spaces.
func fold(s string) string { return strings.ToLower(clean(s)) }

// sortKey sorts "The Beatles" under B.
func sortKey(s string) string {
	s = fold(s)
	if rest, ok := strings.CutPrefix(s, "the "); ok && rest != "" {
		return rest
	}
	return s
}

func appendFold(list []string, name string) []string {
	for _, have := range list {
		if strings.EqualFold(have, name) {
			return list
		}
	}
	return append(list, name)
}

// Status counts the index.
func (x *Index) counts() (tracks, albums, artists, genres int) {
	return len(x.tracks), len(x.albums), len(x.artists), len(x.genres)
}

// Track is the track with id.
func (x *Index) Track(id string) (api.Track, bool) {
	t, ok := x.tracks[id]
	return t, ok
}

// TrackAt is the track of a file, relative to the library.
func (x *Index) TrackAt(path string) (api.Track, bool) {
	entry, ok := x.byPath[path]
	if !ok {
		return api.Track{}, false
	}
	return x.tracks[entry.id], true
}

// PlaylistTrackAt finds a track at its current or former path.
func (x *Index) PlaylistTrackAt(path string) (api.Track, bool) {
	if track, ok := x.TrackAt(path); ok {
		return track, true
	}
	return x.TrackAt(x.moves[path])
}

// Tracks are all tracks, in library order.
func (x *Index) Tracks() []api.Track { return x.list(x.order) }

func (x *Index) list(ids []string) []api.Track {
	out := make([]api.Track, 0, len(ids))
	for _, id := range ids {
		if t, ok := x.tracks[id]; ok {
			out = append(out, t)
		}
	}
	return out
}

// Artists are all artists, by name.
func (x *Index) Artists() []api.Artist {
	return sortedItems(x.artists, func(a api.Artist) string { return a.Name })
}

// Albums are all albums, by artist and name.
func (x *Index) Albums() []api.Album {
	return sortedItems(x.albums, func(a api.Album) string { return sortKey(a.Artist) + "\x00" + sortKey(a.Name) })
}

// Genres are all genres, by name.
func (x *Index) Genres() []api.Genre {
	return sortedItems(x.genres, func(g api.Genre) string { return g.Name })
}

func sortedItems[T any](groups map[string]*group[T], key func(T) string) []T {
	out := make([]T, 0, len(groups))
	for _, g := range groups {
		out = append(out, g.item)
	}
	slices.SortFunc(out, func(a, b T) int { return cmp.Compare(sortKey(key(a)), sortKey(key(b))) })
	return out
}

// Artist is an artist with its albums, newest first.
func (x *Index) Artist(id string) (api.ArtistView, bool) {
	g, ok := x.artists[id]
	if !ok {
		return api.ArtistView{}, false
	}
	albums := x.albumList(g.albums)
	slices.SortStableFunc(albums, func(a, b api.Album) int { return cmp.Compare(b.Year, a.Year) })
	return api.ArtistView{Artist: g.item, AlbumList: albums}, true
}

// Album is an album with its tracks.
func (x *Index) Album(id string) (api.AlbumView, bool) {
	g, ok := x.albums[id]
	if !ok {
		return api.AlbumView{}, false
	}
	return api.AlbumView{Album: g.item, TrackList: x.list(g.tracks)}, true
}

// Genre is a genre with its albums.
func (x *Index) Genre(id string) (api.GenreView, bool) {
	g, ok := x.genres[id]
	if !ok {
		return api.GenreView{}, false
	}
	return api.GenreView{Genre: g.item, AlbumList: x.albumList(g.albums)}, true
}

// GenreTracks are the tracks of a genre, for playing all of it.
func (x *Index) GenreTracks(id string) []api.Track {
	if g, ok := x.genres[id]; ok {
		return x.list(g.tracks)
	}
	return nil
}

// ArtistTracks are the tracks of an artist, for playing all of it.
func (x *Index) ArtistTracks(id string) []api.Track {
	if g, ok := x.artists[id]; ok {
		return x.list(g.tracks)
	}
	return nil
}

func (x *Index) albumList(ids []string) []api.Album {
	out := make([]api.Album, 0, len(ids))
	for _, id := range ids {
		out = append(out, x.albums[id].item)
	}
	return out
}

// Tempo are the tracks from lo to hi BPM, also at half or double their
// tempo, in a genre when genre isn't empty. A detector can count a song at
// either speed, and so can a listener.
func (x *Index) Tempo(lo, hi float64, genre string) []api.Track {
	ids := x.order
	if genre != "" {
		g, ok := x.genres[genre]
		if !ok {
			return []api.Track{}
		}
		ids = g.tracks
	}
	out := []api.Track{}
	for _, id := range ids {
		if t := x.tracks[id]; tempo.Matches(t.BPM, lo, hi) {
			out = append(out, t)
		}
	}
	return out
}

// Search finds artists, albums and tracks whose names hold every word of
// query, at most limit of each.
func (x *Index) Search(query string, limit int) api.SearchResult {
	words := strings.Fields(fold(query))
	result := api.SearchResult{Artists: []api.Artist{}, Albums: []api.Album{}, Tracks: []api.Track{}}
	if len(words) == 0 {
		return result
	}
	match := func(fields ...string) bool {
		text := fold(strings.Join(fields, " "))
		for _, w := range words {
			if !strings.Contains(text, w) {
				return false
			}
		}
		return true
	}
	for _, a := range x.Artists() {
		if len(result.Artists) < limit && match(a.Name) {
			result.Artists = append(result.Artists, a)
		}
	}
	for _, a := range x.Albums() {
		if len(result.Albums) < limit && match(a.Name, a.Artist) {
			result.Albums = append(result.Albums, a)
		}
	}
	for _, id := range x.order {
		t := x.tracks[id]
		if len(result.Tracks) < limit && match(t.Title, t.Artist, t.Album) {
			result.Tracks = append(result.Tracks, t)
		}
	}
	return result
}
