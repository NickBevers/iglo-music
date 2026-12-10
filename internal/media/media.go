// Package media turns songs into what the player and the phone need, with
// FFmpeg: a PCM stream to play, a small JPEG cover, and the samples to
// measure the tempo of.
package media

import (
	"bytes"
	"context"
	"encoding/binary"
	"fmt"
	"io"
	"math"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/NickBevers/iglo-music/internal/api"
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

// Covers makes and keeps the covers, at most CoverSize pixels a side.
type Covers struct {
	Dir string
	mu  sync.Mutex // one FFmpeg for covers at a time
}

// CoverSize fits the TV and the phone.
const CoverSize = 600

// Cover is the path of the cover of track, made from the picture in its file
// the first time. It is named after the track and its file's time, so a
// changed file gets a new cover.
func (c *Covers) Cover(ctx context.Context, lib *library.Library, t api.Track) (string, error) {
	file, err := lib.File(t)
	if err != nil {
		return "", err
	}
	info, err := os.Stat(file)
	if err != nil {
		return "", err
	}
	out := filepath.Join(c.Dir, fmt.Sprintf("%s-%d.jpg", t.ID, info.ModTime().Unix()))
	if _, err := os.Stat(out); err == nil {
		return out, nil
	}
	c.mu.Lock()
	defer c.mu.Unlock()
	if _, err := os.Stat(out); err == nil {
		return out, nil
	}
	if err := os.MkdirAll(c.Dir, 0o700); err != nil {
		return "", err
	}
	ctx, cancel := context.WithTimeout(ctx, 20*time.Second)
	defer cancel()
	tmp := filepath.Join(c.Dir, "."+filepath.Base(out))
	defer os.Remove(tmp)
	scale := fmt.Sprintf("scale='min(%d,iw)':'min(%d,ih)':force_original_aspect_ratio=decrease", CoverSize, CoverSize)
	var errOut bytes.Buffer
	cmd := exec.CommandContext(ctx, "ffmpeg", "-nostdin", "-v", "error", "-y", "-i", file,
		"-map", "0:v:0", "-an", "-frames:v", "1", "-vf", scale, "-q:v", "3", "-f", "image2", "-c:v", "mjpeg", tmp)
	cmd.Stderr = &limited{w: &errOut, n: 4096}
	if err := cmd.Run(); err != nil {
		return "", fmt.Errorf("ffmpeg: %w: %s", err, strings.TrimSpace(errOut.String()))
	}
	return out, os.Rename(tmp, out)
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
