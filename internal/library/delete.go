package library

import (
	"context"
	"errors"
	"io/fs"
	"os"
	"path/filepath"
	"slices"
	"strings"

	"github.com/NickBevers/iglo-music/api"
)

// ErrNotIndexed is a delete of a track that the index doesn't have.
var ErrNotIndexed = errors.New("the track is not in the library")

// Delete removes the files of tracks from the share for good, then scans so
// the index forgets them. A folder that holds nothing else afterwards, or
// only a folder cover, goes too, up to the folder of the library. Playlists
// keep their lines, which show as unavailable.
func (l *Library) Delete(ctx context.Context, tracks []api.Track) error {
	if len(tracks) == 0 {
		return ErrNotIndexed
	}
	l.scan.Lock()
	defer l.scan.Unlock()
	root, err := os.OpenRoot(l.Root)
	if err != nil {
		return err
	}
	defer root.Close()
	index := l.Index()
	var folders []string
	var removed error
	for _, t := range tracks {
		// Check again under the lock: a scan may have replaced the index.
		current, ok := index.Track(t.ID)
		if !ok || current.Path != t.Path || !filepath.IsLocal(t.Path) {
			removed = errors.Join(removed, ErrNotIndexed)
			continue
		}
		info, err := root.Lstat(t.Path)
		if err == nil && !info.Mode().IsRegular() {
			err = errors.New("not a regular file")
		}
		if err == nil {
			err = root.Remove(t.Path)
		}
		if err != nil && !errors.Is(err, fs.ErrNotExist) {
			removed = errors.Join(removed, err)
			continue
		}
		if dir := filepath.Dir(t.Path); dir != "." && !slices.Contains(folders, dir) {
			folders = append(folders, dir)
		}
	}
	// Deepest first, so an album folder goes before its artist folder.
	slices.SortFunc(folders, func(a, b string) int {
		return strings.Count(b, string(filepath.Separator)) - strings.Count(a, string(filepath.Separator))
	})
	for _, dir := range folders {
		for d := dir; d != "." && d != string(filepath.Separator); d = filepath.Dir(d) {
			if !removeLeftFolder(root, d) {
				break
			}
		}
	}
	// Index what is left even when the request is gone.
	scanErr := l.scanLocked(context.WithoutCancel(ctx), "", Meta{})
	return errors.Join(removed, scanErr)
}

// removeLeftFolder removes dir when it holds nothing, or only folder covers.
// Anything else, like a hidden file or another song, keeps it.
func removeLeftFolder(root *os.Root, dir string) bool {
	info, err := root.Lstat(dir)
	if err != nil || !info.IsDir() {
		return false
	}
	f, err := root.Open(dir)
	if err != nil {
		return false
	}
	entries, err := f.ReadDir(-1)
	f.Close()
	if err != nil {
		return false
	}
	for _, entry := range entries {
		if !entry.Type().IsRegular() || !slices.Contains(coverNames, strings.ToLower(entry.Name())) {
			return false
		}
	}
	for _, entry := range entries {
		if root.Remove(filepath.Join(dir, entry.Name())) != nil {
			return false
		}
	}
	return root.Remove(dir) == nil
}
