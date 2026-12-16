package library

import (
	"context"
	"fmt"
	"os"
	"path/filepath"
	"testing"
)

func BenchmarkFolderCoverScan(b *testing.B) {
	root := b.TempDir()
	for i := range 500 {
		dir := filepath.Join(root, fmt.Sprintf("album%03d", i))
		if err := os.Mkdir(dir, 0755); err != nil {
			b.Fatal(err)
		}
		for j := range 11 {
			name := fmt.Sprintf("%02d.mp3", j)
			if j == 10 {
				name = "cover.jpg"
			}
			if err := os.WriteFile(filepath.Join(dir, name), []byte("file"), 0644); err != nil {
				b.Fatal(err)
			}
		}
	}
	lib := New(root, filepath.Join(b.TempDir(), "cache"), func(_ context.Context, path string) (Meta, error) {
		return Meta{Audio: true, Album: filepath.Base(filepath.Dir(path))}, nil
	}, nil, nil)
	if err := lib.Scan(b.Context()); err != nil {
		b.Fatal(err)
	}
	b.ReportAllocs()
	b.ResetTimer()
	for range b.N {
		if err := lib.Scan(b.Context()); err != nil {
			b.Fatal(err)
		}
	}
}
