package player

import (
	"context"
	"encoding/binary"
	"errors"
	"io"
	"math/rand/v2"
	"slices"
	"time"

	"github.com/NickBevers/iglo-music/api"
	"github.com/NickBevers/iglo-music/internal/output"
)

func (p *Player) shufflePlayLocked() {
	p.original = slices.Clone(p.queue)
	current := p.queue[p.state.Index]
	rest := slices.Delete(slices.Clone(p.queue), p.state.Index, p.state.Index+1)
	rand.Shuffle(len(rest), func(i, j int) { rest[i], rest[j] = rest[j], rest[i] })
	p.queue = append([]entry{current}, rest...)
	p.state.Index = 0
	p.state.Shuffle = true
}

func (p *Player) shuffleLocked(on bool) {
	if len(p.queue) == 0 {
		p.state.Shuffle = on
		return
	}
	key := p.queue[p.state.Index].Key
	if on {
		p.original = slices.Clone(p.queue)
		// Keep the played prefix and current track in place.
		rest := slices.Clone(p.queue[p.state.Index+1:])
		rand.Shuffle(len(rest), func(i, j int) { rest[i], rest[j] = rest[j], rest[i] })
		copy(p.queue[p.state.Index+1:], rest)
	} else {
		p.queue = slices.Clone(p.original)
		p.original = nil
		p.state.Index = slices.IndexFunc(p.queue, func(e entry) bool { return e.Key == key })
	}
	p.state.Shuffle = on
}

func (p *Player) run(ctx context.Context, s *session, track api.Track) {
	defer p.wg.Done()
	for {
		err := p.play(ctx, s, track)
		if ctx.Err() != nil {
			return
		}
		p.mu.Lock()
		if p.session != s || p.closed {
			p.mu.Unlock()
			return
		}
		if err == nil {
			p.nextLocked(true)
			p.notifyLocked()
			p.mu.Unlock()
			return
		}
		position := p.positionLocked()
		if s.out != nil {
			s.out.Close()
			s.out = nil
		}
		p.state.Position = position
		s.start = position
		s.heard = position
		s.written = 0
		p.state.State = api.Loading
		p.state.Error = "playback interrupted; trying the library again"
		p.notifyLocked()
		p.mu.Unlock()
		select {
		case <-ctx.Done():
			return
		case <-p.opts.Clock.After(p.opts.RetryDelay):
		}
	}
}

func (p *Player) play(ctx context.Context, s *session, track api.Track) error {
	p.mu.Lock()
	start := s.start
	p.mu.Unlock()
	stream, err := p.opts.Library.PCM(ctx, track.ID, start)
	if err != nil {
		return err
	}
	defer stream.Close()
	out, err := p.opts.OpenOutput(ctx)
	if err != nil {
		return err
	}
	p.mu.Lock()
	if p.session != s || ctx.Err() != nil {
		p.mu.Unlock()
		out.Close()
		return context.Canceled
	}
	s.out = out
	p.mu.Unlock()
	// Chunks hold 20 ms, so volume changes become audible promptly.
	buf := make([]byte, 3840)
	for {
		n, readErr := io.ReadFull(stream, buf)
		if n%api.BytesPerFrame != 0 {
			return errors.New("incomplete PCM frame")
		}
		if n > 0 {
			if ctx.Err() != nil {
				return ctx.Err()
			}
			p.mu.Lock()
			volume := p.state.Volume
			p.mu.Unlock()
			scale(buf[:n], volume)
			left := buf[:n]
			for len(left) > 0 {
				nw, writeErr := out.Write(left)
				if nw < 0 || nw > len(left) {
					return errors.New("invalid output write")
				}
				p.mu.Lock()
				if p.session != s {
					p.mu.Unlock()
					return context.Canceled
				}
				s.written += int64(nw)
				if nw > 0 && p.state.State != api.Playing {
					p.state.State = api.Playing
					p.state.Error = ""
					p.notifyLocked()
				}
				p.mu.Unlock()
				left = left[nw:]
				if writeErr != nil {
					return writeErr
				}
				if nw == 0 {
					return io.ErrNoProgress
				}
			}
		}
		if readErr != nil {
			if readErr != io.EOF && readErr != io.ErrUnexpectedEOF {
				return errors.New("library stream was interrupted")
			}
			p.mu.Lock()
			end := s.start + float64(s.written)/output.BytesPerSecond
			p.mu.Unlock()
			if track.Duration > 0 && end < track.Duration-1 {
				return errors.New("library stream ended early")
			}
			if drainer, ok := out.(output.Drainer); ok {
				return drainer.Drain()
			}
			for out.Buffered() > 0 {
				select {
				case <-ctx.Done():
					return ctx.Err()
				case <-p.opts.Clock.After(10 * time.Millisecond):
				}
			}
			return nil
		}
	}
}

func scale(buf []byte, volume int) {
	if volume == 100 {
		return
	}
	for i := 0; i+1 < len(buf); i += 2 {
		sample := int32(int16(binary.LittleEndian.Uint16(buf[i:])))
		binary.LittleEndian.PutUint16(buf[i:], uint16(int16(sample*int32(volume)/100)))
	}
}
