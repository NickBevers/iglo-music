package library_test

import (
	"errors"
	"os"
	"path/filepath"
	"syscall"
	"testing"

	"github.com/NickBevers/iglo-music/api"
	"github.com/NickBevers/iglo-music/internal/library"
	"github.com/NickBevers/iglo-music/internal/playlist"
)

func fixedMode(t *testing.T, mode os.FileMode, failure error) {
	library.SetTempChmodForTest(t, func(f *os.File, perm os.FileMode) error {
		info, err := f.Stat()
		if err != nil {
			t.Fatal(err)
		}
		if info.Size() != 0 {
			t.Fatal("data written before checking permissions")
		}
		if err := f.Chmod(mode); err != nil {
			t.Fatal(err)
		}
		if failure == nil {
			return nil
		}
		return &os.PathError{Op: "chmod", Path: f.Name(), Err: failure}
	})
}

func TestWriteFileAtomic(t *testing.T) {
	for _, tc := range []struct {
		name              string
		want, mount       os.FileMode
		chmodErr, wantErr error
	}{
		{"normal", 0o664, 0, nil, nil},
		{"matching", 0o664, 0o664, syscall.EPERM, nil},
		{"unsupported", 0o664, 0o664, syscall.ENOTSUP, nil},
		{"mismatch", 0o664, 0o644, syscall.EPERM, syscall.EPERM},
		{"private", 0o600, 0o664, syscall.EPERM, syscall.EPERM},
		{"ignored", 0o600, 0o664, nil, os.ErrPermission},
		{"io", 0o664, 0o664, syscall.EIO, syscall.EIO},
	} {
		t.Run(tc.name, func(t *testing.T) {
			dir := t.TempDir()
			path := filepath.Join(dir, "file")
			if err := os.WriteFile(path, []byte("old"), 0o600); err != nil {
				t.Fatal(err)
			}
			if tc.mount != 0 {
				fixedMode(t, tc.mount, tc.chmodErr)
			}
			err := library.WriteFileAtomic(path, []byte("new"), tc.want)
			if !errors.Is(err, tc.wantErr) {
				t.Fatalf("got %v, want %v", err, tc.wantErr)
			}
			files, err := os.ReadDir(dir)
			if err != nil || len(files) != 1 {
				t.Fatalf("files %v, error %v", files, err)
			}
			want, mode := "new", tc.want
			if tc.wantErr != nil {
				want, mode = "old", 0o600
			}
			data, err := os.ReadFile(path)
			if err != nil || string(data) != want {
				t.Fatalf("content %q, error %v", data, err)
			}
			info, err := os.Stat(path)
			if err != nil || info.Mode().Perm() != mode {
				t.Fatalf("file %v, want mode %04o, error %v", info, mode, err)
			}
		})
	}
}

func TestPlaylistStoreOnFixedModeShare(t *testing.T) {
	fixedMode(t, 0o664, syscall.EPERM)
	root := t.TempDir()
	s := &playlist.Store{Dir: filepath.Join(root, "playlists"), Library: filepath.Join(root, "audio"), StateFile: filepath.Join(root, "ids.json")}
	file, err := s.Create("Mix")
	if err != nil {
		t.Fatal(err)
	}
	_, err = s.Update("Mix", file.Version, func(entries []playlist.Entry) ([]playlist.Entry, error) {
		for _, path := range []string{"two.mp3", "one.mp3"} {
			entry, err := s.TrackEntry(api.Track{Path: path})
			if err != nil {
				return nil, err
			}
			entries = append(entries, entry)
		}
		return entries, nil
	})
	if err != nil {
		t.Fatal(err)
	}
	got, err := s.Read("Mix")
	if err != nil {
		t.Fatal(err)
	}
	if len(got.Entries) != 2 || got.Entries[0].Path != "two.mp3" || got.Entries[1].Path != "one.mp3" {
		t.Fatalf("entries %+v", got.Entries)
	}
	if _, err := os.Stat(s.StateFile); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("expected no private state on the share, got %v", err)
	}
}
