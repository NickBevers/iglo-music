package api

import "time"

// The control API of iglo-music-player. docs/player-api.md describes the
// calls; these are their bodies. iglo-home imports them for its Music screen.

// PlayState is what the player does now.
type PlayState string

const (
	Stopped PlayState = "stopped"
	Playing PlayState = "playing"
	Paused  PlayState = "paused"
	// Loading is the time between a play and the first sound, and a stream
	// that waits for the library service.
	Loading PlayState = "loading"
)

// Repeat is what happens at the end of a track or the queue.
type Repeat string

const (
	RepeatOff Repeat = "off"
	RepeatOne Repeat = "one"
	RepeatAll Repeat = "all"
)

// PlayerState is GET /api/state.
type PlayerState struct {
	State PlayState `json:"state"`
	// Track is the current track, or nil when the queue is empty.
	Track *Track `json:"track"`
	// Position is how far the current track has played, in seconds, as heard
	// (what the output still buffers is taken off).
	Position float64 `json:"position"`
	Queue    []Track `json:"queue"`
	// Index is the place of Track in Queue, or -1.
	Index   int    `json:"index"`
	Shuffle bool   `json:"shuffle"`
	Repeat  Repeat `json:"repeat"`
	// Volume is 0 to 100. The player scales the samples; the soundbar or TV
	// keeps its own volume.
	Volume int `json:"volume"`
	// Error is the last problem, like a library that doesn't answer, until
	// the next track plays.
	Error string `json:"error,omitempty"`
	// Version goes up on every change, so a client sees if it missed one.
	Version uint64 `json:"version"`
}

// PlayRequest is POST /api/play: replace the queue with Tracks and play
// Tracks[Index]. With Shuffle, the queue is shuffled with that track first.
type PlayRequest struct {
	Tracks  []string `json:"tracks"`
	Index   int      `json:"index"`
	Shuffle bool     `json:"shuffle"`
}

// AddRequest is POST /api/queue/add: add Tracks at the end, or right after
// the current track with Next.
type AddRequest struct {
	Tracks []string `json:"tracks"`
	Next   bool     `json:"next"`
}

// IndexRequest is POST /api/queue/remove and /api/jump.
type IndexRequest struct {
	Index int `json:"index"`
}

// MoveRequest is POST /api/queue/move.
type MoveRequest struct {
	From int `json:"from"`
	To   int `json:"to"`
}

// SeekRequest is POST /api/seek, in seconds from the start of the track.
type SeekRequest struct {
	Position float64 `json:"position"`
}

// ShuffleRequest is POST /api/shuffle.
type ShuffleRequest struct {
	On bool `json:"on"`
}

// RepeatRequest is POST /api/repeat.
type RepeatRequest struct {
	Mode Repeat `json:"mode"`
}

// VolumeRequest is POST /api/volume.
type VolumeRequest struct {
	Volume int `json:"volume"`
}

// PairCode is the answer to POST /api/pair/code.
type PairCode struct {
	Code        string    `json:"code"`
	Status      string    `json:"status"`
	ExpiresAt   time.Time `json:"expiresAt"`
	Fingerprint string    `json:"fingerprint"`
	Origins     []string  `json:"origins"`
	URI         string    `json:"uri"`
}

// PairState describes the state of an issued pairing code.
type PairState string

const (
	PairWaiting  PairState = "waiting"
	PairPaired   PairState = "paired"
	PairExpired  PairState = "expired"
	PairReplaced PairState = "replaced"
)

// PairStatus is the answer to GET /api/pair/status/{status}.
type PairStatus struct {
	State     PairState  `json:"state"`
	ExpiresAt time.Time  `json:"expiresAt"`
	PairedAt  *time.Time `json:"pairedAt,omitempty"`
}

// PairRequest is the JSON body of POST /api/pair. The body is at most 256 bytes.
type PairRequest struct {
	// Code has 16 ASCII characters. Letters a to z match their uppercase forms.
	Code string `json:"code"`
}

// PairToken is the answer to POST /api/pair. Token is empty if the player has none.
type PairToken struct {
	Token   string       `json:"token"`
	Library *PairLibrary `json:"library,omitempty"`
}

// PairLibrary holds the pinned HTTPS connection offered during pairing.
type PairLibrary struct {
	Origin      string `json:"origin"`
	Fingerprint string `json:"fingerprint"`
	Token       string `json:"token,omitempty"`
}

// The event stream GET /api/events sends only this name when the state
// changed; a client then reads GET /api/state.
const EventState = "state"
