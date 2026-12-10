// Package player keeps the queue and plays library PCM through an output.
package player

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math"
	"os"
	"slices"
	"sync"
	"time"

	"github.com/NickBevers/iglo-music/api"
	"github.com/NickBevers/iglo-music/internal/libclient"
	"github.com/NickBevers/iglo-music/internal/library"
	"github.com/NickBevers/iglo-music/internal/output"
)

var ErrInvalid = errors.New("invalid player request")
var ErrClosed = errors.New("player is closed")

// Library resolves IDs in order and opens streams that honor context cancellation.
type Library interface {
	Tracks(context.Context, []string) ([]api.Track, error)
	PCM(context.Context, string, float64) (io.ReadCloser, error)
}

// Clock supplies scheduling and persistence time.
type Clock interface {
	Now() time.Time
	After(time.Duration) <-chan time.Time
}
type wallClock struct{}

func (wallClock) Now() time.Time                         { return time.Now() }
func (wallClock) After(d time.Duration) <-chan time.Time { return time.After(d) }

// Options supplies the library, sound device and optional state storage.
type Options struct {
	Library    Library
	OpenOutput output.OpenFunc
	StateFile  string
	Clock      Clock
	RetryDelay time.Duration
}

type entry struct {
	Track api.Track `json:"track"`
	Key   uint64    `json:"key"`
}
type saved struct {
	Queue    []entry    `json:"queue"`
	Original []entry    `json:"original"`
	Index    int        `json:"index"`
	Position float64    `json:"position"`
	Shuffle  bool       `json:"shuffle"`
	Repeat   api.Repeat `json:"repeat"`
	Volume   int        `json:"volume"`
}
type session struct {
	heard   float64
	cancel  context.CancelFunc
	out     output.Output
	written int64
	start   float64
}

type Player struct {
	mu       sync.Mutex
	opts     Options
	state    api.PlayerState
	queue    []entry
	original []entry
	key      uint64
	changed  chan struct{}
	session  *session
	closed   bool
	done     chan struct{}
	wg       sync.WaitGroup
	lastSave time.Time
	lastData []byte
}

func New(opts Options) (*Player, error) {
	if opts.Library == nil || opts.OpenOutput == nil {
		return nil, errors.New("library and output are required")
	}
	if opts.Clock == nil {
		opts.Clock = wallClock{}
	}
	if opts.RetryDelay <= 0 {
		opts.RetryDelay = 2 * time.Second
	}
	p := &Player{opts: opts, state: api.PlayerState{State: api.Stopped, Index: -1, Volume: 100, Repeat: api.RepeatOff}, changed: make(chan struct{}), done: make(chan struct{})}
	if opts.StateFile != "" {
		data, err := os.ReadFile(opts.StateFile)
		if err != nil && !errors.Is(err, os.ErrNotExist) {
			return nil, errors.New("could not read player state")
		}
		if err == nil {
			var s saved
			if json.Unmarshal(data, &s) != nil || !validSaved(s) {
				return nil, errors.New("invalid player state file")
			}
			p.queue = s.Queue
			p.original = s.Original
			for _, e := range append(slices.Clone(s.Queue), s.Original...) {
				if e.Key > p.key {
					p.key = e.Key
				}
			}
			p.state.Index = s.Index
			p.state.Position = s.Position
			p.state.Shuffle = s.Shuffle
			p.state.Repeat = s.Repeat
			p.state.Volume = s.Volume
			if len(p.queue) > 0 {
				p.state.State = api.Paused
			}
			p.lastData = data
		}
	}
	p.wg.Add(1)
	go p.maintain()
	return p, nil
}

func validSaved(s saved) bool {
	if s.Index < -1 || s.Index >= len(s.Queue) || (len(s.Queue) > 0 && s.Index < 0) || s.Volume < 0 || s.Volume > 100 || !finite(s.Position) || s.Position < 0 || (s.Repeat != api.RepeatOff && s.Repeat != api.RepeatOne && s.Repeat != api.RepeatAll) {
		return false
	}
	keys := map[uint64]bool{}
	for _, e := range s.Queue {
		if e.Key == 0 || keys[e.Key] || e.Track.ID == "" {
			return false
		}
		keys[e.Key] = true
	}
	if s.Shuffle {
		if len(s.Original) != len(s.Queue) {
			return false
		}
		for _, e := range s.Original {
			if !keys[e.Key] {
				return false
			}
			delete(keys, e.Key)
		}
	}
	return true
}
func finite(v float64) bool { return !math.IsNaN(v) && !math.IsInf(v, 0) }

// Snapshot takes the state and its next change notification under one lock.
func (p *Player) Snapshot() (api.PlayerState, <-chan struct{}) {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.snapshotLocked(), p.changed
}

// Changes returns the next change notification without copying the queue.
func (p *Player) Changes() <-chan struct{} { p.mu.Lock(); defer p.mu.Unlock(); return p.changed }

func (p *Player) State() api.PlayerState { s, _ := p.Snapshot(); return s }
func cloneTrack(t api.Track) api.Track   { t.Genres = slices.Clone(t.Genres); return t }
func (p *Player) snapshotLocked() api.PlayerState {
	s := p.state
	s.Position = p.positionLocked()
	s.Queue = make([]api.Track, len(p.queue))
	for i, e := range p.queue {
		s.Queue[i] = cloneTrack(e.Track)
	}
	if s.Index >= 0 && s.Index < len(s.Queue) {
		t := cloneTrack(s.Queue[s.Index])
		s.Track = &t
	}
	return s
}
func (p *Player) positionLocked() float64 {
	if s := p.session; s != nil && s.out != nil {
		buffered := int64(s.out.Buffered())
		if buffered < 0 {
			buffered = 0
		}
		heard := s.written - buffered
		if heard < 0 {
			heard = 0
		}
		pos := s.start + float64(heard)/output.BytesPerSecond
		if p.state.Index >= 0 {
			d := p.queue[p.state.Index].Track.Duration
			if d > 0 && pos > d {
				pos = d
			}
		}
		if pos < s.heard {
			pos = s.heard
		}
		s.heard = pos
		return pos
	}
	return p.state.Position
}
func (p *Player) notifyLocked() {
	p.state.Version++
	close(p.changed)
	p.changed = make(chan struct{})
	p.saveLocked(false)
}
func (p *Player) saveLocked(force bool) {
	if p.opts.StateFile == "" {
		return
	}
	if !force && (p.state.State == api.Playing || p.state.State == api.Loading) && !p.lastSave.IsZero() && p.opts.Clock.Now().Sub(p.lastSave) < 5*time.Second {
		return
	}
	s := saved{Queue: p.queue, Original: p.original, Index: p.state.Index, Position: p.positionLocked(), Shuffle: p.state.Shuffle, Repeat: p.state.Repeat, Volume: p.state.Volume}
	data, err := json.Marshal(s)
	if err != nil || slices.Equal(data, p.lastData) {
		return
	}
	if library.WriteFileAtomic(p.opts.StateFile, data, 0600) != nil {
		p.state.Error = "could not save player state"
		return
	}
	p.lastData = data
	p.lastSave = p.opts.Clock.Now()
}
func (p *Player) maintain() {
	defer p.wg.Done()
	for {
		select {
		case <-p.done:
			return
		case <-p.opts.Clock.After(time.Second):
			p.mu.Lock()
			if !p.closed && p.state.State == api.Playing {
				pos := p.positionLocked()
				if pos != p.state.Position {
					p.state.Position = pos
					p.notifyLocked()
				}
			}
			if !p.closed {
				p.saveLocked(false)
			}
			p.mu.Unlock()
		}
	}
}
func (p *Player) cancelLocked() {
	if s := p.session; s != nil {
		p.state.Position = p.positionLocked()
		p.session = nil
		s.cancel()
		if s.out != nil {
			s.out.Close()
		}
	}
}
func (p *Player) startLocked() {
	p.cancelLocked()
	if len(p.queue) == 0 || p.state.Index < 0 {
		p.state.State = api.Stopped
		return
	}
	ctx, cancel := context.WithCancel(context.Background())
	s := &session{cancel: cancel, start: p.state.Position}
	p.session = s
	p.state.State = api.Loading
	track := p.queue[p.state.Index].Track
	p.wg.Add(1)
	go p.run(ctx, s, track)
}
func (p *Player) Close() error {
	p.mu.Lock()
	if p.closed {
		p.mu.Unlock()
		return nil
	}
	p.cancelLocked()
	p.closed = true
	close(p.done)
	p.saveLocked(true)
	close(p.changed)
	p.mu.Unlock()
	p.wg.Wait()
	return nil
}
func (p *Player) entries(tracks []api.Track) []entry {
	es := make([]entry, len(tracks))
	for i, t := range tracks {
		p.key++
		es[i] = entry{Track: cloneTrack(t), Key: p.key}
	}
	return es
}
func (p *Player) lookup(ctx context.Context, ids []string) ([]api.Track, error) {
	if len(ids) == 0 || len(ids) > 10000 {
		return nil, ErrInvalid
	}
	ts, err := p.opts.Library.Tracks(ctx, ids)
	if errors.Is(err, libclient.ErrMissingTrack) {
		return nil, fmt.Errorf("%w: a track is missing", ErrInvalid)
	}
	if err != nil {
		return nil, errors.New("library did not answer")
	}
	if len(ts) != len(ids) {
		return nil, fmt.Errorf("%w: a track is missing", ErrInvalid)
	}
	for i, t := range ts {
		if t.ID != ids[i] {
			return nil, fmt.Errorf("%w: a track is missing", ErrInvalid)
		}
	}
	return ts, nil
}
func (p *Player) Play(ctx context.Context, r api.PlayRequest) error {
	if r.Index < 0 || r.Index >= len(r.Tracks) {
		return ErrInvalid
	}
	ts, err := p.lookup(ctx, r.Tracks)
	if err != nil {
		return err
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed {
		return ErrClosed
	}
	p.cancelLocked()
	p.queue = p.entries(ts)
	p.original = nil
	p.state.Index = r.Index
	p.state.Position = 0
	p.state.Shuffle = false
	if r.Shuffle {
		p.shufflePlayLocked()
	}
	p.startLocked()
	p.notifyLocked()
	return nil
}
func (p *Player) Add(ctx context.Context, r api.AddRequest) error {
	ts, err := p.lookup(ctx, r.Tracks)
	if err != nil {
		return err
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed {
		return ErrClosed
	}
	if len(p.queue)+len(ts) > 10000 {
		return ErrInvalid
	}
	es := p.entries(ts)
	at := len(p.queue)
	if r.Next && p.state.Index >= 0 {
		at = p.state.Index + 1
	}
	p.queue = slices.Insert(p.queue, at, es...)
	if p.state.Shuffle {
		oi := len(p.original)
		if r.Next && p.state.Index >= 0 {
			key := p.queue[p.state.Index].Key
			oi = slices.IndexFunc(p.original, func(e entry) bool { return e.Key == key }) + 1
		}
		p.original = slices.Insert(p.original, oi, es...)
	}
	if p.state.Index < 0 {
		p.state.Index = 0
	}
	p.notifyLocked()
	return nil
}
func (p *Player) Pause() error {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed {
		return ErrClosed
	}
	if p.state.State == api.Playing || p.state.State == api.Loading {
		p.cancelLocked()
		p.state.State = api.Paused
		p.notifyLocked()
	}
	return nil
}
func (p *Player) resumeLocked() {
	if len(p.queue) > 0 && p.state.State != api.Playing && p.state.State != api.Loading {
		p.startLocked()
		p.notifyLocked()
	}
}
func (p *Player) Resume() error {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed {
		return ErrClosed
	}
	p.resumeLocked()
	return nil
}
func (p *Player) Toggle() error {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed {
		return ErrClosed
	}
	if p.state.State == api.Playing || p.state.State == api.Loading {
		p.cancelLocked()
		p.state.State = api.Paused
		p.notifyLocked()
	} else {
		p.resumeLocked()
	}
	return nil
}
func (p *Player) Stop() error {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed {
		return ErrClosed
	}
	if p.state.State != api.Stopped || p.state.Position != 0 {
		p.cancelLocked()
		p.state.State = api.Stopped
		p.state.Position = 0
		p.notifyLocked()
	}
	return nil
}
func (p *Player) nextLocked(automatic bool) {
	p.cancelLocked()
	p.state.Position = 0
	if len(p.queue) == 0 {
		p.state.State = api.Stopped
		return
	}
	if automatic && p.state.Repeat == api.RepeatOne {
		p.startLocked()
		return
	}
	if p.state.Index+1 < len(p.queue) {
		p.state.Index++
		p.startLocked()
	} else if p.state.Repeat == api.RepeatAll {
		p.state.Index = 0
		p.startLocked()
	} else {
		p.state.State = api.Stopped
	}
}
func (p *Player) Next() error {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed {
		return ErrClosed
	}
	p.nextLocked(false)
	p.notifyLocked()
	return nil
}
func (p *Player) Previous() error {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed {
		return ErrClosed
	}
	if len(p.queue) == 0 {
		return nil
	}
	pos := p.positionLocked()
	p.cancelLocked()
	if pos <= 3 && p.state.Index > 0 {
		p.state.Index--
	}
	p.state.Position = 0
	p.startLocked()
	p.notifyLocked()
	return nil
}
func (p *Player) Seek(r api.SeekRequest) error {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed {
		return ErrClosed
	}
	if p.state.Index < 0 || !finite(r.Position) || r.Position < 0 {
		return ErrInvalid
	}
	d := p.queue[p.state.Index].Track.Duration
	if d > 0 && r.Position > d {
		return ErrInvalid
	}
	active := p.state.State == api.Playing || p.state.State == api.Loading
	p.cancelLocked()
	p.state.Position = r.Position
	if active {
		p.startLocked()
	}
	p.notifyLocked()
	return nil
}
func (p *Player) Jump(r api.IndexRequest) error {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed {
		return ErrClosed
	}
	if r.Index < 0 || r.Index >= len(p.queue) {
		return ErrInvalid
	}
	p.cancelLocked()
	p.state.Index = r.Index
	p.state.Position = 0
	p.startLocked()
	p.notifyLocked()
	return nil
}
func (p *Player) Clear() error {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed {
		return ErrClosed
	}
	if len(p.queue) == 0 {
		return nil
	}
	p.cancelLocked()
	p.queue = nil
	p.original = nil
	p.state.Index = -1
	p.state.Position = 0
	p.state.State = api.Stopped
	p.notifyLocked()
	return nil
}
func (p *Player) Remove(r api.IndexRequest) error {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed {
		return ErrClosed
	}
	if r.Index < 0 || r.Index >= len(p.queue) {
		return ErrInvalid
	}
	key := p.queue[r.Index].Key
	current := r.Index == p.state.Index
	if current {
		p.cancelLocked()
	}
	p.queue = slices.Delete(p.queue, r.Index, r.Index+1)
	p.original = slices.DeleteFunc(p.original, func(e entry) bool { return e.Key == key })
	if len(p.queue) == 0 {
		p.state.Index = -1
		p.state.State = api.Stopped
		p.state.Position = 0
	} else if current {
		p.state.Position = 0
		if p.state.Index >= len(p.queue) {
			p.state.Index = 0
			if p.state.Repeat != api.RepeatAll {
				p.state.Index = len(p.queue) - 1
				p.state.State = api.Stopped
			} else {
				p.startLocked()
			}
		} else {
			p.startLocked()
		}
	} else if r.Index < p.state.Index {
		p.state.Index--
	}
	p.notifyLocked()
	return nil
}
func move(es []entry, from, to int) []entry {
	e := es[from]
	es = slices.Delete(es, from, from+1)
	return slices.Insert(es, to, e)
}
func (p *Player) Move(r api.MoveRequest) error {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed {
		return ErrClosed
	}
	if r.From < 0 || r.To < 0 || r.From >= len(p.queue) || r.To >= len(p.queue) {
		return ErrInvalid
	}
	if r.From == r.To {
		return nil
	}
	key := p.queue[p.state.Index].Key
	p.queue = move(p.queue, r.From, r.To)
	p.state.Index = slices.IndexFunc(p.queue, func(e entry) bool { return e.Key == key })
	p.notifyLocked()
	return nil
}
func (p *Player) Shuffle(r api.ShuffleRequest) error {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed {
		return ErrClosed
	}
	if p.state.Shuffle != r.On {
		p.shuffleLocked(r.On)
		p.notifyLocked()
	}
	return nil
}
func (p *Player) Repeat(r api.RepeatRequest) error {
	if r.Mode != api.RepeatOff && r.Mode != api.RepeatOne && r.Mode != api.RepeatAll {
		return ErrInvalid
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed {
		return ErrClosed
	}
	if p.state.Repeat != r.Mode {
		p.state.Repeat = r.Mode
		p.notifyLocked()
	}
	return nil
}
func (p *Player) Volume(r api.VolumeRequest) error {
	if r.Volume < 0 || r.Volume > 100 {
		return ErrInvalid
	}
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.closed {
		return ErrClosed
	}
	if p.state.Volume != r.Volume {
		p.state.Volume = r.Volume
		p.notifyLocked()
	}
	return nil
}
