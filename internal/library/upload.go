package library

import (
	"bytes"
	"cmp"
	"context"
	"crypto/rand"
	"crypto/sha256"
	"errors"
	"io"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"unicode"

	"github.com/NickBevers/iglo-music/api"
)

const incoming = ".iglo-incoming"

var (
	ErrUploadName   = errors.New("a file name is needed")
	ErrUploadFormat = errors.New("send an audio file with a matching supported extension")
	ErrNameTaken    = errors.New("name_taken")
)

// uploadPart keeps a single visible component short enough for the share.
func uploadPart(raw string) string {
	var b strings.Builder
	for _, r := range raw {
		if unicode.IsControl(r) {
			continue
		}
		// The share is SMB, which refuses these in names.
		if strings.ContainsRune(`/\:*?"<>|`, r) {
			r = ' '
		}
		if r == ' ' && strings.HasSuffix(b.String(), " ") {
			continue
		}
		if r == '.' && strings.HasSuffix(b.String(), ".") {
			continue
		}
		if b.Len() >= 180 {
			break
		}
		b.WriteRune(r)
	}
	return strings.TrimFunc(b.String(), func(r rune) bool { return r == '.' || unicode.IsSpace(r) })
}

func matchesFormat(ext, format string) bool {
	family := strings.TrimPrefix(ext, ".")
	switch ext {
	case ".m4a", ".mp4":
		family = "mov"
	case ".oga", ".opus":
		family = "ogg"
	case ".aif":
		family = "aiff"
	case ".wma":
		family = "asf"
	}
	return slices.Contains(strings.Split(format, ","), family)
}

// uploadDir refuses links even inside the root. The scan skips them.
func uploadDir(root *os.Root, path string) error {
	err := root.Mkdir(path, 0o775)
	if errors.Is(err, os.ErrExist) {
		info, err := root.Lstat(path)
		if err != nil {
			return err
		}
		if !info.IsDir() {
			return ErrNameTaken
		}
		return nil
	}
	if err != nil {
		return err
	}
	dir, err := root.Open(path)
	if err != nil {
		return err
	}
	defer dir.Close()
	return setTempMode(dir, 0o775)
}

// Upload stages the bounded request body while computing its digest.
func (l *Library) Upload(ctx context.Context, req api.UploadRequest, body io.Reader) (api.UploadResult, error) {
	var result api.UploadResult
	name := strings.TrimSpace(req.Name)
	suffix := filepath.Ext(name)
	base := uploadPart(strings.TrimSuffix(name, suffix))
	if base == "" {
		return result, ErrUploadName
	}
	ext := strings.ToLower(suffix)
	if !slices.Contains(Extensions, ext) {
		return result, ErrUploadFormat
	}

	root, err := os.OpenRoot(l.Root)
	if err != nil {
		return result, err
	}
	defer root.Close()
	if err := uploadDir(root, incoming); err != nil {
		return result, err
	}
	temp := filepath.Join(incoming, "."+rand.Text())
	f, err := root.OpenFile(temp, os.O_CREATE|os.O_EXCL|os.O_WRONLY, 0o600)
	if err != nil {
		return result, err
	}
	defer root.Remove(temp)
	hash := sha256.New()
	err = setTempMode(f, 0o664)
	if err == nil {
		_, err = io.Copy(io.MultiWriter(f, hash), body)
	}
	if closeErr := f.Close(); err == nil {
		err = closeErr
	}
	if err != nil {
		return result, err
	}
	if err := ctx.Err(); err != nil {
		return result, err
	}
	m, err := l.Probe(ctx, filepath.Join(l.Root, temp))
	if err != nil || !m.Audio || !matchesFormat(ext, m.Format) {
		return result, ErrUploadFormat
	}

	artist := cmp.Or(uploadPart(m.AlbumArtist), uploadPart(m.Artist), unknownArtist)
	album := cmp.Or(uploadPart(m.Album), "Unknown album")
	path := filepath.Join(artist, album, base+suffix)
	track := TrackFor(path, m)
	if _, err := l.File(track); err != nil {
		return result, err
	}

	// Keep the duplicate checks, rename and index change together.
	l.scan.Lock()
	defer l.scan.Unlock()
	if err := ctx.Err(); err != nil {
		return result, err
	}
	sum := hash.Sum(nil)
	info, err := root.Lstat(path)
	switch {
	case err == nil:
		if !info.Mode().IsRegular() {
			return result, ErrNameTaken
		}
		same, err := sameSong(root, path, sum)
		if err != nil {
			return result, err
		}
		if !same {
			return result, ErrNameTaken
		}
		result.Duplicate = true
		if existing, ok := l.Index().TrackAt(path); ok {
			result.Track = existing
			return result, nil
		}
	case errors.Is(err, os.ErrNotExist):
		existing, err := l.Index().duplicate(root, track, sum)
		if err != nil {
			return result, err
		}
		if existing.ID != "" {
			return api.UploadResult{Duplicate: true, Track: existing}, nil
		}
		for _, dir := range []string{artist, filepath.Dir(path)} {
			if err := uploadDir(root, dir); err != nil {
				return result, err
			}
		}
		if err := ctx.Err(); err != nil {
			return result, err
		}
		if _, err := root.Lstat(path); err == nil {
			return result, ErrNameTaken
		} else if !errors.Is(err, os.ErrNotExist) {
			return result, err
		}
		if err := root.Rename(temp, path); err != nil {
			return result, err
		}
	default:
		return result, err
	}

	// Finish indexing after publication even if the phone hangs up.
	err = l.scanLocked(context.WithoutCancel(ctx), path, m)
	indexed, ok := l.Index().TrackAt(path)
	if !ok {
		return result, cmp.Or(err, errors.New("the scan missed the song"))
	}
	result.Track = indexed
	return result, nil
}

func (x *Index) duplicate(root *os.Root, track api.Track, sum []byte) (api.Track, error) {
	for _, id := range x.order {
		existing := x.tracks[id]
		if existing.Title != track.Title || existing.Artist != track.Artist || existing.Album != track.Album {
			continue
		}
		same, err := sameSong(root, existing.Path, sum)
		if errors.Is(err, os.ErrNotExist) {
			continue
		}
		if err != nil {
			return api.Track{}, err
		}
		if same {
			return existing, nil
		}
	}
	return api.Track{}, nil
}

func sameSong(root *os.Root, path string, sum []byte) (bool, error) {
	f, err := root.Open(path)
	if err != nil {
		return false, err
	}
	defer f.Close()
	h := sha256.New()
	if _, err := io.Copy(h, f); err != nil {
		return false, err
	}
	return bytes.Equal(h.Sum(nil), sum), nil
}
