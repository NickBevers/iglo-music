package playlist

import (
	"cmp"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"os"
	"slices"
	"strings"
	"time"

	"github.com/NickBevers/iglo-music/internal/library"
)

const maxAbsentIDs = 1000

type identity struct {
	ID          string `json:"-"`
	Name        string `json:"name"`
	Version     string `json:"version"`
	AbsentSince int64  `json:"absentSince,omitempty"`
}

func (s *Store) loadIDs() {
	if s.ids != nil {
		return
	}
	s.ids = map[string]identity{}
	if s.StateFile == "" {
		return
	}
	var saved map[string]identity
	data, err := os.ReadFile(s.StateFile)
	if errors.Is(err, os.ErrNotExist) {
		return
	}
	if err == nil && json.Unmarshal(data, &saved) == nil && saved != nil {
		ids := make(map[string]identity, len(saved))
		for id, entry := range saved {
			if !shortHex(id) || !shortHex(entry.Version) || ValidName(entry.Name) != nil || ids[entry.Name].ID != "" {
				s.logID("could not read playlist IDs")
				return
			}
			entry.ID = id
			ids[entry.Name] = entry
		}
		s.ids = ids
		return
	}
	s.logID("could not read playlist IDs")
}

func shortHex(s string) bool {
	_, err := hex.DecodeString(s)
	return len(s) == 16 && err == nil
}

func (s *Store) identify(file File) File {
	s.loadIDs()
	entry := s.ids[file.Name]
	if entry.ID == "" {
		var raw [8]byte
		rand.Read(raw[:])
		entry.ID = hex.EncodeToString(raw[:])
	}
	entry.Name, entry.Version, entry.AbsentSince = file.Name, file.Version, 0
	if entry != s.ids[file.Name] {
		s.ids[file.Name] = entry
		s.dirty = true
	}
	file.ID = entry.ID
	return file
}

func (s *Store) markAbsent(name string, now int64) {
	entry := s.ids[name]
	if entry.AbsentSince == 0 {
		entry.AbsentSince = now
		s.ids[name] = entry
		s.dirty = true
	}
}

func (s *Store) pruneAbsent() {
	var absent []identity
	for _, entry := range s.ids {
		if entry.AbsentSince != 0 {
			absent = append(absent, entry)
		}
	}
	if len(absent) <= maxAbsentIDs {
		return
	}
	slices.SortFunc(absent, func(a, b identity) int {
		return cmp.Or(cmp.Compare(a.AbsentSince, b.AbsentSince), strings.Compare(a.Name, b.Name))
	})
	for _, entry := range absent[:len(absent)-maxAbsentIDs] {
		delete(s.ids, entry.Name)
		s.dirty = true
	}
}

func (s *Store) reconcile(files []File, present map[string]bool) {
	s.loadIDs()
	now := time.Now().UnixNano()
	gone := map[string][]identity{}
	for name, entry := range s.ids {
		if !present[name] {
			s.markAbsent(name, now)
			gone[entry.Version] = append(gone[entry.Version], entry)
		} else if entry.AbsentSince != 0 {
			entry.AbsentSince = 0
			s.ids[name] = entry
			s.dirty = true
		}
	}
	added := map[string]int{}
	for _, file := range files {
		if _, ok := s.ids[file.Name]; !ok {
			added[file.Version]++
		}
	}
	for i, file := range files {
		// Match one absent entry to one new name with the same version.
		// Empty playlists can share a version without being related.
		if _, ok := s.ids[file.Name]; !ok && len(file.Entries) > 0 && len(gone[file.Version]) == 1 && added[file.Version] == 1 {
			entry := gone[file.Version][0]
			delete(s.ids, entry.Name)
			s.ids[file.Name] = entry
			s.dirty = true
		}
		files[i] = s.identify(file)
	}
	s.pruneAbsent()
	slices.SortFunc(files, func(a, b File) int {
		return strings.Compare(strings.ToLower(a.Name), strings.ToLower(b.Name))
	})
}

func (s *Store) saveIDs() {
	if s.StateFile == "" || !s.dirty {
		return
	}
	saved := make(map[string]identity, len(s.ids))
	for _, entry := range s.ids {
		saved[entry.ID] = entry
	}
	data, err := json.Marshal(saved)
	if err != nil || library.WriteFileAtomic(s.StateFile, data, 0o600) != nil {
		if !s.saveFailed {
			s.logID("could not save playlist IDs")
			s.saveFailed = true
		}
		return
	}
	s.saveFailed = false
	s.dirty = false
}

func (s *Store) logID(message string) {
	if s.Logf != nil {
		s.Logf("%s", message)
	}
}
