package library

import (
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"syscall"

	"github.com/NickBevers/iglo-music/api"
)

const maxCoverSize = 20 << 20

var coverNames = []string{
	"cover.jpg", "cover.jpeg", "cover.png",
	"folder.jpg", "folder.jpeg", "folder.png",
	"front.jpg", "front.jpeg", "front.png",
	"album.jpg", "album.jpeg", "album.png",
}

// folderCovers keeps one file name per folder, separate from the song tags.
type folderCovers map[string]string

func (covers folderCovers) consider(root, path string, d fs.DirEntry) {
	rank := slices.Index(coverNames, strings.ToLower(d.Name()))
	if rank < 0 {
		return
	}
	rel, err := filepath.Rel(root, path)
	if err != nil || !filepath.IsLocal(rel) {
		return
	}
	dir := filepath.Dir(rel)
	if old := covers[dir]; old != "" && slices.Index(coverNames, strings.ToLower(old)) <= rank {
		return
	}
	if info, err := d.Info(); err == nil && info.Mode().IsRegular() && info.Size() <= maxCoverSize {
		covers[dir] = d.Name()
	}
}

// Apply folder art after build has chosen the first embedded picture on each album.
func (x *Index) setFolderCovers(covers folderCovers) {
	if len(covers) == 0 {
		return
	}
	x.covers = covers
	for _, id := range x.order {
		t := x.tracks[id]
		if t.Cover {
			continue
		}
		name := covers[filepath.Dir(t.Path)]
		if name == "" {
			continue
		}
		t.Cover = true
		x.tracks[id] = t
		album := x.albums[t.AlbumID]
		if album.item.Cover == "" {
			album.item.Cover = id
		}
	}
}

// OpenFolderCover returns nil for a track without folder art.
// Check the open file too, since the share can change after the scan.
func (l *Library) OpenFolderCover(t api.Track) (*os.File, error) {
	x := l.Index()
	if x.byPath[t.Path].embedded {
		return nil, nil
	}
	name := x.covers[filepath.Dir(t.Path)]
	if name == "" {
		return nil, nil
	}
	if !slices.Contains(coverNames, strings.ToLower(name)) || !filepath.IsLocal(t.Path) {
		return nil, fmt.Errorf("invalid cover path")
	}
	root, err := os.OpenRoot(l.Root)
	if err != nil {
		return nil, err
	}
	defer root.Close()
	path := filepath.Join(filepath.Dir(t.Path), name)
	info, err := root.Lstat(path)
	if err != nil {
		return nil, err
	}
	if !info.Mode().IsRegular() || info.Size() > maxCoverSize {
		return nil, fmt.Errorf("invalid folder cover")
	}
	f, err := root.OpenFile(path, os.O_RDONLY|syscall.O_NONBLOCK, 0)
	if err != nil {
		return nil, err
	}
	actual, err := f.Stat()
	if err != nil || !os.SameFile(info, actual) || actual.Size() > maxCoverSize {
		f.Close()
		return nil, fmt.Errorf("folder cover changed while opening")
	}
	return f, nil
}
