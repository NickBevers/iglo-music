package library

import (
	"encoding/json"
	"errors"
	"math"
	"os"
	"path/filepath"
	"slices"

	"github.com/NickBevers/iglo-music/api"
)

const maxMissing = 10000

type missingTrack struct {
	Path     string  `json:"path"`
	Title    string  `json:"title"`
	Artist   string  `json:"artist"`
	Duration float64 `json:"duration"`
	Added    int64   `json:"added,omitempty"`
}

// MissingTrackAt gives the last known metadata of a former path.
func (x *Index) MissingTrackAt(path string) (api.UnavailableTrack, bool) {
	track := x.missing[path]
	if track == nil || track.Title == "" {
		return api.UnavailableTrack{}, false
	}
	return api.UnavailableTrack{
		ID: TrackID(path), Title: track.Title, Artist: track.Artist, Duration: track.Duration,
	}, true
}

func (x *Index) setMissing(history []missingTrack) {
	if len(history) == 0 {
		return
	}
	x.missing = make(map[string]*missingTrack, len(history))
	for i := range history {
		x.missing[history[i].Path] = &history[i]
	}
}

func updateMissing(history []missingTrack, old, next *Index) []missingTrack {
	var gone []string
	for path, entry := range old.byPath {
		_, present := next.byPath[path]
		_, remembered := old.missing[path]
		if !present && !remembered && (entry.tagged || old.tracks[entry.id].Added != "") {
			gone = append(gone, path)
		}
	}
	restored := func(track missingTrack) bool {
		_, ok := next.byPath[track.Path]
		return ok
	}
	if len(gone) == 0 && !slices.ContainsFunc(history, restored) {
		return history
	}
	slices.Sort(gone)
	missing := slices.DeleteFunc(slices.Clone(history), restored)
	for _, path := range gone {
		track, _ := old.TrackAt(path)
		entry := missingTrack{Path: path, Added: parseAdded(track.Added)}
		if old.byPath[path].tagged {
			entry.Title, entry.Artist = track.Title, track.Artist
			if !math.IsNaN(track.Duration) && !math.IsInf(track.Duration, 0) {
				entry.Duration = track.Duration
			}
		}
		missing = append(missing, entry)
	}
	if len(missing) > maxMissing {
		missing = slices.Clone(missing[len(missing)-maxMissing:])
	}
	return missing
}

func (l *Library) missingFile() string {
	return filepath.Join(filepath.Dir(l.CacheFile), "missing-tracks.json")
}

func (l *Library) readMissing() []missingTrack {
	if l.CacheFile == "" {
		return nil
	}
	data, err := os.ReadFile(l.missingFile())
	if errors.Is(err, os.ErrNotExist) {
		return nil
	}
	var missing []missingTrack
	if err != nil || json.Unmarshal(data, &missing) != nil || len(missing) > maxMissing {
		l.logf("could not read missing tracks")
		return nil
	}
	seen := make(map[string]bool, len(missing))
	for _, track := range missing {
		if !filepath.IsLocal(track.Path) || seen[track.Path] {
			l.logf("could not read missing tracks")
			return nil
		}
		seen[track.Path] = true
	}
	return missing
}

func (l *Library) writeMissing() error {
	if l.CacheFile == "" {
		return nil
	}
	data, err := json.Marshal(l.missing)
	if err != nil {
		return err
	}
	return WriteFileAtomic(l.missingFile(), data, 0o600)
}
