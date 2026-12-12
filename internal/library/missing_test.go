package library

import (
	"context"
	"os"
	"path/filepath"
	"testing"
)

func TestScanSavesCacheWhenMissingTrackWriteFails(t *testing.T) {
	root, data := t.TempDir(), t.TempDir()
	cache := filepath.Join(data, "library.json")
	probe := func(_ context.Context, path string) (Meta, error) {
		return Meta{Title: filepath.Base(path), Artist: "Artist", Audio: true}, nil
	}
	l := New(root, cache, probe, nil, t.Logf)
	old := filepath.Join(root, "old.mp3")
	next := filepath.Join(root, "new.mp3")
	if err := os.WriteFile(old, []byte("audio"), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := l.Scan(context.Background()); err != nil {
		t.Fatal(err)
	}
	if err := os.Mkdir(l.missingFile(), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.Rename(old, next); err != nil {
		t.Fatal(err)
	}
	if err := l.Scan(context.Background()); err == nil {
		t.Fatal("missing history write error")
	}
	cached := l.readCache()
	if cached.Files["new.mp3"] == nil || cached.Files["old.mp3"] != nil {
		t.Fatalf("cache did not record the changed paths: %v", cached.Files)
	}
	if !l.missingDirty {
		t.Fatal("missing history write was not queued for retry")
	}
	if err := os.Remove(l.missingFile()); err != nil {
		t.Fatal(err)
	}
	if err := l.Scan(context.Background()); err != nil {
		t.Fatal(err)
	}
	if missing := l.readMissing(); len(missing) != 1 || missing[0].Path != "old.mp3" {
		t.Fatalf("missing history after retry: %+v", missing)
	}
}
