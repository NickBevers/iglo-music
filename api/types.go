// Package api holds the types that the library service sends and the player
// reads. Both sides build from this package, so they can't drift apart.
package api

// Track is one song of the library.
type Track struct {
	ID          string   `json:"id"`
	Path        string   `json:"path"`
	Title       string   `json:"title"`
	Artist      string   `json:"artist"`
	AlbumArtist string   `json:"albumArtist"`
	Album       string   `json:"album"`
	AlbumID     string   `json:"albumId"`
	ArtistID    string   `json:"artistId"`
	Genres      []string `json:"genres,omitempty"`
	Number      int      `json:"number,omitempty"`
	Disc        int      `json:"disc,omitempty"`
	Year        int      `json:"year,omitempty"`
	// Duration is in seconds.
	Duration float64 `json:"duration"`
	// Cover says the song has a picture in the file or its folder.
	Cover bool `json:"cover,omitempty"`
	// BPM is the tempo, from the tags or measured; 0 when unknown. It can
	// be half or double what a listener counts.
	BPM  float64 `json:"bpm,omitempty"`
	Size int64   `json:"size,omitempty"`
	// Added is when the library first saw the song, in RFC 3339 UTC.
	Added string `json:"added,omitempty"`
}

// Album is a group of tracks with the same album and album artist.
type Album struct {
	ID       string   `json:"id"`
	Name     string   `json:"name"`
	Artist   string   `json:"artist"`
	ArtistID string   `json:"artistId"`
	Year     int      `json:"year,omitempty"`
	Genres   []string `json:"genres,omitempty"`
	Tracks   int      `json:"tracks"`
	Duration float64  `json:"duration"`
	// Cover is the track whose picture is the cover, or empty for none.
	Cover string `json:"cover,omitempty"`
}

// Artist is an album artist, or the artist of tracks without one.
type Artist struct {
	ID     string `json:"id"`
	Name   string `json:"name"`
	Albums int    `json:"albums"`
	Tracks int    `json:"tracks"`
}

// Genre is a genre from the tags. A track can have several.
type Genre struct {
	ID     string `json:"id"`
	Name   string `json:"name"`
	Albums int    `json:"albums"`
	Tracks int    `json:"tracks"`
}

// Playlist is a playlist on the share, by its name.
type Playlist struct {
	Name   string  `json:"name"`
	Tracks []Track `json:"tracks,omitempty"`
	Count  int     `json:"count"`
	// Missing counts the lines that point at no track of the library.
	Missing     int                `json:"missing,omitempty"`
	ID          string             `json:"id"`
	Version     string             `json:"version"`
	Unavailable []UnavailableTrack `json:"unavailable,omitempty"`
}

// UnavailableTrack is a playlist line for a song absent from the index.
type UnavailableTrack struct {
	Position int     `json:"position"`
	ID       string  `json:"id"`
	Title    string  `json:"title"`
	Artist   string  `json:"artist"`
	Duration float64 `json:"duration"`
}

// Status is the state of the library.
type Status struct {
	Tracks   int    `json:"tracks"`
	Albums   int    `json:"albums"`
	Artists  int    `json:"artists"`
	Genres   int    `json:"genres"`
	Scanning bool   `json:"scanning"`
	Scanned  string `json:"scanned,omitempty"`
	Error    string `json:"error,omitempty"`
}

// ArtistView is an artist with its albums.
type ArtistView struct {
	Artist
	AlbumList []Album `json:"albumList"`
}

// AlbumView is an album with its tracks, in disc and track order.
type AlbumView struct {
	Album
	TrackList []Track `json:"trackList"`
}

// GenreView is a genre with its albums.
type GenreView struct {
	Genre
	AlbumList []Album `json:"albumList"`
}

// SearchResult is what a search finds, at most a page of each.
type SearchResult struct {
	Artists []Artist `json:"artists"`
	Albums  []Album  `json:"albums"`
	Tracks  []Track  `json:"tracks"`
}

// The stream format of /api/tracks/{id}/pcm: signed 16-bit little endian,
// interleaved stereo.
const (
	SampleRate = 48000
	Channels   = 2
	// BytesPerFrame is one sample for each channel.
	BytesPerFrame = 4
)

// UploadRequest holds the query for POST /api/upload. The body is the file.
type UploadRequest struct {
	Name string `json:"name"`
}

// UploadResult gives the new song or the one already in the library.
type UploadResult struct {
	Duplicate bool  `json:"duplicate"`
	Track     Track `json:"track"`
}
