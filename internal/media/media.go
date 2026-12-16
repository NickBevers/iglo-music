// Package media turns songs into what the player and the phone need, with
// FFmpeg: a PCM stream to play, a small JPEG cover, and the samples to
// measure the tempo of.
package media

import (
	"bytes"
	"context"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"math"
	"os"
	"os/exec"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/NickBevers/iglo-music/api"
	"github.com/NickBevers/iglo-music/internal/library"
	"github.com/NickBevers/iglo-music/internal/tempo"
)

// PCM writes the audio of file from start seconds to w, in the format of
// package api: 48 kHz, 16-bit, stereo. It stops when ctx ends, which is when
// the player hangs up.
func PCM(ctx context.Context, file string, start float64, w io.Writer) error {
	args := []string{"-nostdin", "-v", "error"}
	if start > 0 {
		args = append(args, "-ss", strconv.FormatFloat(start, 'f', 3, 64))
	}
	args = append(args, "-i", file, "-map", "0:a:0", "-vn", "-sn", "-dn",
		"-f", "s16le", "-acodec", "pcm_s16le",
		"-ar", strconv.Itoa(api.SampleRate), "-ac", strconv.Itoa(api.Channels),
		"-threads", "1", "pipe:1")
	var errOut bytes.Buffer
	cmd := exec.CommandContext(ctx, "ffmpeg", args...)
	cmd.Stdout, cmd.Stderr = w, &limited{w: &errOut, n: 4096}
	cmd.WaitDelay = 2 * time.Second
	if err := cmd.Run(); err != nil {
		if ctx.Err() != nil {
			return ctx.Err()
		}
		return fmt.Errorf("ffmpeg: %w: %s", err, strings.TrimSpace(errOut.String()))
	}
	return nil
}

// limited keeps the first n bytes, so a chatty FFmpeg can't fill the memory.
type limited struct {
	w io.Writer
	n int
}

func (l *limited) Write(p []byte) (int, error) {
	if l.n > 0 {
		k := min(len(p), l.n)
		l.w.Write(p[:k])
		l.n -= k
	}
	return len(p), nil
}

// Covers makes and keeps the covers, at most CoverSize pixels a side, and
// smaller copies of them in the sizes of CoverSizes.
type Covers struct {
	Dir string
	// Scale makes a JPEG of the picture in src, at most size pixels a side.
	// It is ScaleJPEG; tests replace it.
	Scale func(ctx context.Context, src string, size int) ([]byte, error)
	mu    sync.Mutex // one FFmpeg for covers at a time
}

// CoverSize fits the TV and the phone.
const CoverSize = 600

// CoverSizes are the sizes a cover comes in, smallest first. They are few,
// so the folder of covers holds at most this many files for each album.
var CoverSizes = []int{160, 320, CoverSize}

// CoverBucket is the smallest of CoverSizes that is at least size. A size
// above CoverSize gets CoverSize.
func CoverBucket(size int) int {
	for _, b := range CoverSizes {
		if size <= b {
			return b
		}
	}
	return CoverSize
}

// Cover is the path of the cover of track at size, which is one of
// CoverSizes. The full cover is made from the picture in the file the first
// time, and a smaller one from the full cover. They are named after the track
// and the source file time, so a changed picture gets new covers.
func (c *Covers) Cover(ctx context.Context, lib *library.Library, t api.Track, size int) (string, error) {
	if !slices.Contains(CoverSizes, size) {
		return "", fmt.Errorf("no cover size %d", size)
	}
	file, err := lib.File(t)
	if err != nil {
		return "", err
	}
	picture, err := lib.OpenFolderCover(t)
	if err != nil {
		return "", err
	}
	var name string
	if picture != nil {
		defer picture.Close()
		file = picture.Name()
		info, err := picture.Stat()
		if err != nil {
			return "", err
		}
		name = fmt.Sprintf("%s-%s-%d-%d", t.ID, filepath.Base(file), info.ModTime().UnixNano(), info.Size())
	} else {
		info, err := os.Stat(file)
		if err != nil {
			return "", err
		}
		name = fmt.Sprintf("%s-%d", t.ID, info.ModTime().Unix())
	}
	full := filepath.Join(c.Dir, name+".jpg")
	if err := c.make(ctx, file, full, CoverSize, picture); err != nil || size == CoverSize {
		return full, err
	}
	out := filepath.Join(c.Dir, fmt.Sprintf("%s-%d.jpg", name, size))
	return out, c.make(ctx, full, out, size, nil)
}

// make writes out from the picture in src at size, unless out is there.
func (c *Covers) make(ctx context.Context, src, out string, size int, picture *os.File) error {
	if _, err := os.Stat(out); err == nil {
		return nil
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	if _, err := os.Stat(out); err == nil {
		return nil
	}
	if err := os.MkdirAll(c.Dir, 0o700); err != nil {
		return err
	}
	var img []byte
	var err error
	if c.Scale != nil {
		img, err = c.Scale(ctx, src, size)
	} else {
		img, err = scaleJPEG(ctx, src, size, picture)
	}
	if err != nil {
		return err
	}
	return library.WriteFileAtomic(out, img, 0o600)
}

// ScaleJPEG makes a JPEG of the first picture in src, at most size pixels a
// side. A smaller picture keeps its size.
func ScaleJPEG(ctx context.Context, src string, size int) ([]byte, error) {
	return scaleJPEG(ctx, src, size, nil)
}

func scaleJPEG(ctx context.Context, src string, size int, picture *os.File) ([]byte, error) {
	ctx, cancel := context.WithTimeout(ctx, 20*time.Second)
	defer cancel()
	scale := fmt.Sprintf("scale='min(%d,iw)':'min(%d,ih)':force_original_aspect_ratio=decrease", size, size)
	var out, errOut bytes.Buffer
	args := []string{"-nostdin", "-v", "error"}
	if picture != nil {
		// Read the file opened under os.Root even if its path has since changed.
		args = append(args, "-f", "image2pipe")
		src = "pipe:0"
	}
	args = append(args, "-i", src,
		"-map", "0:v:0", "-an", "-frames:v", "1", "-vf", scale, "-q:v", "3", "-f", "image2", "-c:v", "mjpeg", "pipe:1")
	cmd := exec.CommandContext(ctx, "ffmpeg", args...)
	if picture != nil {
		cmd.Stdin = picture
	}
	cmd.Stdout, cmd.Stderr = &out, &limited{w: &errOut, n: 4096}
	if err := cmd.Run(); err != nil {
		return nil, fmt.Errorf("ffmpeg: %w: %s", err, strings.TrimSpace(errOut.String()))
	}
	if out.Len() == 0 {
		return nil, errors.New("ffmpeg made no picture")
	}
	return out.Bytes(), nil
}

// Tempo measures the beats per minute of a song of duration seconds. It
// decodes one minute from the middle, mono at the rate of package tempo, and
// returns 0 when it finds no clear beat.
func Tempo(ctx context.Context, file string, duration float64) (float64, error) {
	ctx, cancel := context.WithTimeout(ctx, 60*time.Second)
	defer cancel()
	start := 0.0
	if duration > 90 {
		start = duration/2 - 30
	}
	var out, errOut bytes.Buffer
	cmd := exec.CommandContext(ctx, "ffmpeg", "-nostdin", "-v", "error",
		"-ss", strconv.FormatFloat(start, 'f', 1, 64), "-t", "60", "-i", file,
		"-map", "0:a:0", "-vn", "-ac", "1", "-ar", strconv.Itoa(tempo.SampleRate),
		"-f", "f32le", "-threads", "1", "pipe:1")
	cmd.Stdout, cmd.Stderr = &out, &limited{w: &errOut, n: 4096}
	if err := cmd.Run(); err != nil {
		return 0, fmt.Errorf("ffmpeg: %w: %s", err, strings.TrimSpace(errOut.String()))
	}
	data := out.Bytes()
	samples := make([]float32, len(data)/4)
	for i := range samples {
		samples[i] = math.Float32frombits(binary.LittleEndian.Uint32(data[i*4:]))
	}
	bpm, confidence := tempo.Estimate(samples)
	if confidence < minConfidence {
		return 0, nil
	}
	return bpm, nil
}

// minConfidence is how sure a tempo must be to be kept. Below it, a song
// shows no BPM rather than a wrong one.
const minConfidence = 0.2
