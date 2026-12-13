package library

import (
	"encoding/json"
	"errors"
	"math"
	"os"
	"path/filepath"
	"slices"
	"sort"
	"strings"

	"github.com/NickBevers/iglo-music/api"
)

const maxMoves = 10000

type trackMove struct {
	From string `json:"from"`
	To   string `json:"to"`
}

type moveKey struct {
	title, artist, album, albumArtist, ext string
	number, disc                           int
}

func (x *Index) setMoves(moves []trackMove) {
	if len(moves) == 0 {
		return
	}
	x.moves = make(map[string]string, len(moves))
	for _, move := range moves {
		x.moves[move.From] = move.To
	}
}

// changedTracks groups the paths in x that are absent from other.
func changedTracks(x, other *Index) map[moveKey][]api.Track {
	groups := map[moveKey][]api.Track{}
	for path, entry := range x.byPath {
		if _, exists := other.byPath[path]; exists || !entry.tagged {
			continue
		}
		t := x.tracks[entry.id]
		if math.IsNaN(t.Duration) || math.IsInf(t.Duration, 0) {
			continue
		}
		key := moveKey{t.Title, t.Artist, t.Album, t.AlbumArtist, strings.ToLower(filepath.Ext(t.Path)), t.Number, t.Disc}
		groups[key] = append(groups[key], t)
	}
	for _, tracks := range groups {
		sort.Slice(tracks, func(i, j int) bool { return tracks[i].Duration < tracks[j].Duration })
	}
	return groups
}

func soleMatch(tracks []api.Track, track api.Track) (api.Track, bool) {
	// Allow for rounding at the ends of the duration range.
	const tolerance = 0.05 + 1e-9
	i := sort.Search(len(tracks), func(i int) bool { return tracks[i].Duration >= track.Duration-tolerance })
	var match api.Track
	for ; i < len(tracks) && tracks[i].Duration <= track.Duration+tolerance; i++ {
		candidate := tracks[i]
		if track.Size > 0 && candidate.Size > 0 && track.Size != candidate.Size {
			continue
		}
		if match.Path != "" {
			return api.Track{}, false
		}
		match = candidate
	}
	return match, match.Path != ""
}

func matchMoves(old, next *Index) map[string]string {
	gone, added := changedTracks(old, next), changedTracks(next, old)
	found := map[string]string{}
	for key, before := range gone {
		after := added[key]
		for _, t := range before {
			if target, ok := soleMatch(after, t); ok {
				if source, ok := soleMatch(before, target); ok && source.Path == t.Path {
					found[t.Path] = target.Path
				}
			}
		}
	}
	return found
}

func updateMoves(history []trackMove, old, next *Index, found map[string]string) []trackMove {
	stale := func(move trackMove) bool {
		_, sourceExists := next.byPath[move.From]
		_, hadTarget := old.byPath[move.To]
		_, hasTarget := next.byPath[move.To]
		return sourceExists || !hadTarget || (!hasTarget && found[move.To] == "")
	}
	if len(found) == 0 && !slices.ContainsFunc(history, stale) {
		return history
	}
	moves := make([]trackMove, 0, len(history)+len(found))
	for _, move := range history {
		if stale(move) || found[move.From] != "" {
			continue
		}
		if target, ok := found[move.To]; ok {
			move.To = target
		}
		moves = append(moves, move)
	}
	paths := make([]string, 0, len(found))
	for path := range found {
		paths = append(paths, path)
	}
	slices.Sort(paths)
	for _, path := range paths {
		moves = append(moves, trackMove{path, found[path]})
	}
	if len(moves) > maxMoves {
		moves = slices.Clone(moves[len(moves)-maxMoves:])
	}
	return moves
}

func (l *Library) moveFile() string {
	return filepath.Join(filepath.Dir(l.CacheFile), "track-moves.json")
}

func (l *Library) readMoves() []trackMove {
	if l.CacheFile == "" {
		return nil
	}
	data, err := os.ReadFile(l.moveFile())
	if errors.Is(err, os.ErrNotExist) {
		return nil
	}
	var moves []trackMove
	if err != nil || json.Unmarshal(data, &moves) != nil || len(moves) > maxMoves {
		l.logf("could not read track moves")
		return nil
	}
	seen := make(map[string]bool, len(moves))
	for _, move := range moves {
		if !filepath.IsLocal(move.From) || !filepath.IsLocal(move.To) || move.From == move.To || seen[move.From] {
			l.logf("could not read track moves")
			return nil
		}
		seen[move.From] = true
	}
	return moves
}

func (l *Library) writeMoves() error {
	if l.CacheFile == "" {
		return nil
	}
	data, err := json.Marshal(l.moves)
	if err != nil {
		return err
	}
	return WriteFileAtomic(l.moveFile(), data, 0o600)
}
