package library

import (
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

// Meta is what a probe reads from one file.
type Meta struct {
	Format      string `json:"-"`
	Title       string
	Artist      string
	AlbumArtist string
	Album       string
	Genres      []string
	Number      int
	Disc        int
	Year        int
	Duration    float64
	Cover       bool
	// Audio says the file has an audio stream. A file without one is no song.
	Audio bool
	// BPM is the tempo from the tags, or measured by an Analyzer.
	BPM float64
	// Analyzed says the tempo was read or measured, also when it came out 0.
	Analyzed bool
}

// Prober reads the tags of a file. Tests replace FFprobe.
type Prober func(ctx context.Context, path string) (Meta, error)

// Analyzer measures the tempo of a song of duration seconds. The service uses
// media.Tempo.
type Analyzer func(ctx context.Context, path string, duration float64) (float64, error)

// probeOutput is the part of the JSON of ffprobe that we read.
type probeOutput struct {
	Format struct {
		Name     string            `json:"format_name"`
		Duration string            `json:"duration"`
		Tags     map[string]string `json:"tags"`
	} `json:"format"`
	Streams []struct {
		CodecType   string            `json:"codec_type"`
		Tags        map[string]string `json:"tags"`
		Disposition struct {
			AttachedPic int `json:"attached_pic"`
		} `json:"disposition"`
	} `json:"streams"`
}

// FFprobe reads the tags, the duration and whether there is a cover, with one
// ffprobe of at most 20 seconds.
func FFprobe(ctx context.Context, path string) (Meta, error) {
	ctx, cancel := context.WithTimeout(ctx, 20*time.Second)
	defer cancel()
	var out, errOut bytes.Buffer
	args := []string{"-v", "error", "-print_format", "json", "-show_format", "-show_streams"}
	staged := filepath.Base(filepath.Dir(path)) == incoming
	if staged {
		// Reject playlists before they can open other files or network streams.
		args = append(args, "-protocol_whitelist", "file", "-format_whitelist", "mov,mp4,m4a,3gp,3g2,mj2,aac,ogg,mp3,flac,wav,asf,aiff")
	}
	cmd := exec.CommandContext(ctx, "ffprobe", append(args, "--", path)...)
	cmd.Stdout, cmd.Stderr = &out, &errOut
	if staged {
		cmd.Stdout = probeBuffer{&out, 1 << 20}
		cmd.Stderr = probeBuffer{&errOut, 4096}
	}
	if err := cmd.Run(); err != nil {
		return Meta{}, fmt.Errorf("ffprobe: %w: %s", err, strings.TrimSpace(firstLine(errOut.String())))
	}
	return parseProbe(out.Bytes())
}

func parseProbe(data []byte) (Meta, error) {
	var p probeOutput
	if err := json.Unmarshal(data, &p); err != nil {
		return Meta{}, fmt.Errorf("ffprobe output: %w", err)
	}
	// Tags are in the format for most files, but in the audio stream for Ogg
	// and Opus. Their names differ in case between formats.
	tags := map[string]string{}
	m := Meta{Format: p.Format.Name}
	for _, s := range p.Streams {
		switch {
		case s.Disposition.AttachedPic == 1:
			m.Cover = true
		case s.CodecType == "audio":
			if !m.Audio {
				for k, v := range s.Tags {
					tags[strings.ToLower(k)] = v
				}
			}
			m.Audio = true
		}
	}
	for k, v := range p.Format.Tags {
		tags[strings.ToLower(k)] = v
	}
	m.Duration, _ = strconv.ParseFloat(p.Format.Duration, 64)
	m.Title = clean(tags["title"])
	m.Artist = clean(tags["artist"])
	m.AlbumArtist = clean(first(tags["album_artist"], tags["albumartist"], tags["album artist"]))
	m.Album = clean(tags["album"])
	m.Genres = splitGenres(tags["genre"])
	m.Number = leadingInt(first(tags["track"], tags["tracknumber"]))
	m.Disc = leadingInt(first(tags["disc"], tags["discnumber"]))
	m.Year = leadingInt(first(tags["date"], tags["year"], tags["originaldate"]))
	if m.Year < 1000 || m.Year > 9999 {
		m.Year = 0
	}
	if bpm, err := strconv.ParseFloat(strings.TrimSpace(first(tags["tbpm"], tags["bpm"])), 64); err == nil && bpm > 0 && bpm < 400 {
		m.BPM, m.Analyzed = bpm, true
	}
	return m, nil
}

// splitGenres splits "Rock; Pop" and "Rock/Pop" into their genres, without
// doubles.
func splitGenres(raw string) []string {
	var genres []string
	for _, g := range strings.FieldsFunc(raw, func(r rune) bool { return r == ';' || r == '/' || r == ',' || r == '\x00' }) {
		g = clean(g)
		if g == "" {
			continue
		}
		double := false
		for _, have := range genres {
			if strings.EqualFold(have, g) {
				double = true
				break
			}
		}
		if !double {
			genres = append(genres, g)
		}
	}
	return genres
}

// leadingInt reads "3/12" as 3 and "2019-05-01" as 2019.
func leadingInt(s string) int {
	s = strings.TrimSpace(s)
	end := 0
	for end < len(s) && s[end] >= '0' && s[end] <= '9' {
		end++
	}
	n, _ := strconv.Atoi(s[:end])
	return n
}

func first(values ...string) string {
	for _, v := range values {
		if strings.TrimSpace(v) != "" {
			return v
		}
	}
	return ""
}

func clean(s string) string { return strings.Join(strings.Fields(s), " ") }

func firstLine(s string) string {
	line, _, _ := strings.Cut(s, "\n")
	return line
}

// probeBuffer bounds the output from an untrusted file.
type probeBuffer struct {
	buf   *bytes.Buffer
	limit int
}

func (b probeBuffer) Write(p []byte) (int, error) {
	if len(p) > b.limit-b.buf.Len() {
		return 0, fmt.Errorf("too much probe output")
	}
	return b.buf.Write(p)
}
