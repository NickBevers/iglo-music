package player

import (
	"bytes"
	"context"
	"encoding/binary"
	"encoding/json"
	"errors"
	"io"
	"math"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"reflect"
	"slices"
	"sync"
	"testing"
	"time"

	"github.com/NickBevers/iglo-music/api"
	"github.com/NickBevers/iglo-music/internal/libclient"
	"github.com/NickBevers/iglo-music/internal/output"
)

type fakeLibrary struct {
	pcm func(context.Context, string, float64) (io.ReadCloser, error)
}

func (f fakeLibrary) Tracks(_ context.Context, ids []string) ([]api.Track, error) {
	out := make([]api.Track, len(ids))
	for i, id := range ids {
		out[i] = api.Track{ID: id, Duration: 100}
	}
	return out, nil
}
func (f fakeLibrary) PCM(ctx context.Context, id string, pos float64) (io.ReadCloser, error) {
	if f.pcm != nil {
		return f.pcm(ctx, id, pos)
	}
	return &waitingBody{ctx: ctx}, nil
}

type waitingBody struct{ ctx context.Context }

func (b *waitingBody) Read([]byte) (int, error) { <-b.ctx.Done(); return 0, b.ctx.Err() }
func (b *waitingBody) Close() error             { return nil }

type fakeOutput struct {
	mu       sync.Mutex
	data     []byte
	buffered int
	closed   bool
	drain    chan struct{}
	done     chan struct{}
	once     sync.Once
}

func (o *fakeOutput) Write(b []byte) (int, error) {
	o.mu.Lock()
	defer o.mu.Unlock()
	if o.closed {
		return 0, io.ErrClosedPipe
	}
	o.data = append(o.data, b...)
	return len(b), nil
}
func (o *fakeOutput) Buffered() int { o.mu.Lock(); defer o.mu.Unlock(); return o.buffered }
func (o *fakeOutput) Close() error {
	o.mu.Lock()
	o.closed = true
	o.buffered = 0
	o.mu.Unlock()
	o.once.Do(func() {
		if o.done != nil {
			close(o.done)
		}
	})
	return nil
}
func newPlayer(t *testing.T, lib Library, options ...func(*Options)) *Player {
	t.Helper()
	opts := Options{Library: lib, OpenOutput: func(context.Context) (output.Output, error) { return &fakeOutput{}, nil }}
	for _, fn := range options {
		fn(&opts)
	}
	p, err := New(opts)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { p.Close() })
	return p
}
func play(t *testing.T, p *Player, ids ...string) {
	t.Helper()
	if err := p.Play(context.Background(), api.PlayRequest{Tracks: ids}); err != nil {
		t.Fatal(err)
	}
}
func ids(s api.PlayerState) []string {
	out := make([]string, len(s.Queue))
	for i, t := range s.Queue {
		out[i] = t.ID
	}
	return out
}
func waitState(t *testing.T, p *Player, pred func(api.PlayerState) bool) api.PlayerState {
	t.Helper()
	deadline := time.NewTimer(3 * time.Second)
	defer deadline.Stop()
	for {
		s, ch := p.Snapshot()
		if pred(s) {
			return s
		}
		select {
		case <-ch:
		case <-deadline.C:
			t.Fatalf("state did not arrive: %+v", s)
		}
	}
}

func TestQueueRules(t *testing.T) {
	tests := []struct {
		name  string
		act   func(*Player) error
		want  []string
		index int
		state api.PlayState
	}{
		{"add", func(p *Player) error { return p.Add(context.Background(), api.AddRequest{Tracks: []string{"d", "e"}}) }, []string{"a", "b", "c", "d", "e"}, 0, api.Loading},
		{"add next", func(p *Player) error {
			return p.Add(context.Background(), api.AddRequest{Tracks: []string{"d", "e"}, Next: true})
		}, []string{"a", "d", "e", "b", "c"}, 0, api.Loading},
		{"next", func(p *Player) error { return p.Next() }, []string{"a", "b", "c"}, 1, api.Loading},
		{"previous", func(p *Player) error { p.Next(); return p.Previous() }, []string{"a", "b", "c"}, 0, api.Loading},
		{"previous restarts after three", func(p *Player) error { p.Next(); p.Pause(); p.Seek(api.SeekRequest{Position: 4}); return p.Previous() }, []string{"a", "b", "c"}, 1, api.Loading},
		{"jump", func(p *Player) error { return p.Jump(api.IndexRequest{Index: 2}) }, []string{"a", "b", "c"}, 2, api.Loading},
		{"remove before current", func(p *Player) error { p.Next(); return p.Remove(api.IndexRequest{Index: 0}) }, []string{"b", "c"}, 0, api.Loading},
		{"remove current", func(p *Player) error { return p.Remove(api.IndexRequest{Index: 0}) }, []string{"b", "c"}, 0, api.Loading},
		{"move current", func(p *Player) error { return p.Move(api.MoveRequest{From: 0, To: 2}) }, []string{"b", "c", "a"}, 2, api.Loading},
		{"queue end", func(p *Player) error { p.Jump(api.IndexRequest{Index: 2}); return p.Next() }, []string{"a", "b", "c"}, 2, api.Stopped},
		{"repeat all", func(p *Player) error {
			p.Repeat(api.RepeatRequest{Mode: api.RepeatAll})
			p.Jump(api.IndexRequest{Index: 2})
			return p.Next()
		}, []string{"a", "b", "c"}, 0, api.Loading},
		{"manual next ignores repeat one", func(p *Player) error { p.Repeat(api.RepeatRequest{Mode: api.RepeatOne}); return p.Next() }, []string{"a", "b", "c"}, 1, api.Loading},
		{"clear", func(p *Player) error { return p.Clear() }, []string{}, -1, api.Stopped},
		{"stop retains queue", func(p *Player) error { return p.Stop() }, []string{"a", "b", "c"}, 0, api.Stopped},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			p := newPlayer(t, fakeLibrary{})
			play(t, p, "a", "b", "c")
			if err := tt.act(p); err != nil {
				t.Fatal(err)
			}
			s := p.State()
			if !reflect.DeepEqual(ids(s), tt.want) || s.Index != tt.index || s.State != tt.state {
				t.Fatalf("got %v index %d state %s", ids(s), s.Index, s.State)
			}
		})
	}
}

func TestShuffleRestoresDuplicatesAndMutations(t *testing.T) {
	p := newPlayer(t, fakeLibrary{})
	play(t, p, "a", "b", "a", "c")
	p.Jump(api.IndexRequest{Index: 1})
	p.Shuffle(api.ShuffleRequest{On: true})
	s := p.State()
	if s.Index != 1 || s.Queue[1].ID != "b" {
		t.Fatal(s)
	}
	p.Move(api.MoveRequest{From: 3, To: 2})
	p.Add(context.Background(), api.AddRequest{Tracks: []string{"d"}, Next: true})
	p.Shuffle(api.ShuffleRequest{On: false})
	s = p.State()
	if !reflect.DeepEqual(ids(s), []string{"a", "b", "d", "a", "c"}) || s.Index != 1 {
		t.Fatal(ids(s), s.Index)
	}
	if err := p.Play(context.Background(), api.PlayRequest{Tracks: []string{"a", "b", "c"}, Index: 2, Shuffle: true}); err != nil {
		t.Fatal(err)
	}
	if s = p.State(); s.Index != 0 || s.Queue[0].ID != "c" {
		t.Fatal(s)
	}
	p.Shuffle(api.ShuffleRequest{On: false})
	if s = p.State(); s.Index != 2 || !reflect.DeepEqual(ids(s), []string{"a", "b", "c"}) {
		t.Fatal(s)
	}
}

func TestValidationAndNotifications(t *testing.T) {
	p := newPlayer(t, fakeLibrary{})
	play(t, p, "a")
	s, ch := p.Snapshot()
	if err := p.Volume(api.VolumeRequest{Volume: 101}); !errors.Is(err, ErrInvalid) {
		t.Fatal(err)
	}
	if err := p.Seek(api.SeekRequest{Position: math.NaN()}); !errors.Is(err, ErrInvalid) {
		t.Fatal(err)
	}
	p.Volume(api.VolumeRequest{Volume: 50})
	select {
	case <-ch:
	default:
		t.Fatal("change not sent")
	}
	if p.State().Version <= s.Version {
		t.Fatal("version not raised")
	}
	s = p.State()
	p.Volume(api.VolumeRequest{Volume: 50})
	if p.State().Version != s.Version {
		t.Fatal("no-op raised version")
	}
	s.Queue[0].Title = "changed"
	if p.State().Queue[0].Title == "changed" {
		t.Fatal("mutable snapshot")
	}
}

func TestScaleSignedSamples(t *testing.T) {
	buf := make([]byte, 8)
	for i, v := range []int16{-32768, -1000, 1000, 32767} {
		binary.LittleEndian.PutUint16(buf[i*2:], uint16(v))
	}
	scale(buf, 50)
	for i, want := range []int16{-16384, -500, 500, 16383} {
		if got := int16(binary.LittleEndian.Uint16(buf[i*2:])); got != want {
			t.Fatal(got, want)
		}
	}
	scale(buf, 0)
	if !bytes.Equal(buf, make([]byte, len(buf))) {
		t.Fatal(buf)
	}
}

type manualClock struct {
	mu     sync.Mutex
	now    time.Time
	timers []clockTimer
}
type clockTimer struct {
	at time.Time
	ch chan time.Time
}

func (c *manualClock) Now() time.Time { c.mu.Lock(); defer c.mu.Unlock(); return c.now }
func (c *manualClock) After(d time.Duration) <-chan time.Time {
	c.mu.Lock()
	defer c.mu.Unlock()
	ch := make(chan time.Time, 1)
	c.timers = append(c.timers, clockTimer{c.now.Add(d), ch})
	return ch
}
func (c *manualClock) advance(d time.Duration) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.now = c.now.Add(d)
	kept := c.timers[:0]
	for _, t := range c.timers {
		if !t.at.After(c.now) {
			t.ch <- c.now
		} else {
			kept = append(kept, t)
		}
	}
	c.timers = kept
}
func TestPersistChangedAtMostEveryFiveSecondsAndRestorePaused(t *testing.T) {
	clock := &manualClock{now: time.Unix(100, 0)}
	file := filepath.Join(t.TempDir(), "state.json")
	p := newPlayer(t, fakeLibrary{}, func(o *Options) { o.Clock = clock; o.StateFile = file })
	play(t, p, "a", "b")
	before, err := os.ReadFile(file)
	if err != nil {
		t.Fatal(err)
	}
	p.Volume(api.VolumeRequest{Volume: 30})
	after, _ := os.ReadFile(file)
	if !bytes.Equal(before, after) {
		t.Fatal("wrote within five seconds")
	}
	clock.advance(5 * time.Second)
	p.mu.Lock()
	p.saveLocked(false)
	p.mu.Unlock()
	after, _ = os.ReadFile(file)
	if bytes.Equal(before, after) {
		t.Fatal("did not save changed state")
	}
	var savedState saved
	if json.Unmarshal(after, &savedState) != nil || savedState.Volume != 30 {
		t.Fatal(string(after))
	}
	p.Pause()
	p.Seek(api.SeekRequest{Position: 4})
	p.Close()
	restored := newPlayer(t, fakeLibrary{}, func(o *Options) { o.StateFile = file })
	s := restored.State()
	if s.State != api.Paused || s.Position != 4 || s.Volume != 30 || !reflect.DeepEqual(ids(s), []string{"a", "b"}) {
		t.Fatal(s)
	}
}

type drainOutput struct {
	fakeOutput
	release chan struct{}
	entered chan struct{}
}

func (o *drainOutput) Drain() error {
	close(o.entered)
	select {
	case <-o.release:
		o.mu.Lock()
		o.buffered = 0
		o.mu.Unlock()
		return nil
	case <-o.done:
		return io.ErrClosedPipe
	}
}
func sine() []byte {
	b := make([]byte, 3840)
	for i := 0; i < len(b)/4; i++ {
		v := int16(16000 * math.Sin(float64(i)*2*math.Pi*440/48000))
		binary.LittleEndian.PutUint16(b[i*4:], uint16(v))
		binary.LittleEndian.PutUint16(b[i*4+2:], uint16(v))
	}
	return b
}
func TestHeardPositionPauseResumeAndSeek(t *testing.T) {
	pcm := sine()
	starts := make(chan float64, 10)
	outputs := make(chan *fakeOutput, 10)
	lib := fakeLibrary{pcm: func(ctx context.Context, _ string, pos float64) (io.ReadCloser, error) {
		starts <- pos
		return io.NopCloser(io.MultiReader(bytes.NewReader(pcm), &waitingBody{ctx: ctx})), nil
	}}
	p := newPlayer(t, lib, func(opts *Options) {
		opts.OpenOutput = func(context.Context) (output.Output, error) {
			o := &fakeOutput{buffered: 1920}
			outputs <- o
			return o, nil
		}
	})
	p.Volume(api.VolumeRequest{Volume: 50})
	play(t, p, "a")
	waitState(t, p, func(s api.PlayerState) bool { return s.State == api.Playing })
	o := <-outputs
	if pos := p.State().Position; math.Abs(pos-.01) > 1e-8 {
		t.Fatal(pos)
	}
	o.mu.Lock()
	if !bytes.Equal(o.data, func() []byte { b := bytes.Clone(pcm); scale(b, 50); return b }()) {
		t.Fatal("volume did not scale PCM")
	}
	o.mu.Unlock()
	p.Pause()
	s := p.State()
	if s.State != api.Paused || math.Abs(s.Position-.01) > 1e-8 {
		t.Fatal(s)
	}
	p.Resume()
	waitState(t, p, func(s api.PlayerState) bool { return s.State == api.Playing })
	if first, second := <-starts, <-starts; first != 0 || math.Abs(second-.01) > 1e-8 {
		t.Fatal(first, second)
	}
	p.Seek(api.SeekRequest{Position: 4})
	waitState(t, p, func(s api.PlayerState) bool { return s.State == api.Playing })
	if got := <-starts; got != 4 {
		t.Fatal(got)
	}
}
func TestEOFWaitsForOutputDrainAndPauseInterruptsIt(t *testing.T) {
	for _, pause := range []bool{false, true} {
		t.Run(map[bool]string{false: "advance", true: "pause"}[pause], func(t *testing.T) {
			out := &drainOutput{fakeOutput: fakeOutput{buffered: 3840, done: make(chan struct{})}, release: make(chan struct{}), entered: make(chan struct{})}
			lib := fakeLibrary{pcm: func(ctx context.Context, id string, _ float64) (io.ReadCloser, error) {
				if id == "a" {
					return io.NopCloser(bytes.NewReader(sine())), nil
				}
				return &waitingBody{ctx: ctx}, nil
			}}
			p := newPlayer(t, lib, func(opts *Options) {
				opts.OpenOutput = func(context.Context) (output.Output, error) { return out, nil }
			})
			// The fake library gives all tracks a long duration. Override the first duration for natural EOF.
			p.mu.Lock()
			p.queue = p.entries([]api.Track{{ID: "a", Duration: .02}, {ID: "b", Duration: 100}})
			p.state.Index = 0
			p.startLocked()
			p.notifyLocked()
			p.mu.Unlock()
			select {
			case <-out.entered:
			case <-time.After(3 * time.Second):
				t.Fatal("did not drain")
			}
			if s := p.State(); s.Index != 0 || s.Position != 0 || s.State != api.Playing {
				t.Fatal(s)
			}
			if pause {
				p.Pause()
				if s := p.State(); s.State != api.Paused || s.Index != 0 {
					t.Fatal(s)
				}
			} else {
				close(out.release)
				waitState(t, p, func(s api.PlayerState) bool { return s.Index == 1 })
			}
		})
	}
}
func TestRepeatOneAtEOF(t *testing.T) {
	out := &drainOutput{fakeOutput: fakeOutput{done: make(chan struct{})}, release: make(chan struct{}), entered: make(chan struct{})}
	calls := make(chan string, 10)
	var mu sync.Mutex
	count := 0
	lib := fakeLibrary{pcm: func(ctx context.Context, id string, _ float64) (io.ReadCloser, error) {
		mu.Lock()
		count++
		n := count
		mu.Unlock()
		calls <- id
		if n == 1 {
			return io.NopCloser(bytes.NewReader(sine())), nil
		}
		return &waitingBody{ctx: ctx}, nil
	}}
	p := newPlayer(t, lib, func(opts *Options) {
		opts.OpenOutput = func(context.Context) (output.Output, error) { return out, nil }
	})
	p.Repeat(api.RepeatRequest{Mode: api.RepeatOne})
	p.mu.Lock()
	p.queue = p.entries([]api.Track{{ID: "a", Duration: .02}, {ID: "b", Duration: 100}})
	p.state.Index = 0
	p.startLocked()
	p.notifyLocked()
	p.mu.Unlock()
	<-calls
	select {
	case <-out.entered:
	case <-time.After(3 * time.Second):
		t.Fatal("did not drain")
	}
	close(out.release)
	select {
	case got := <-calls:
		if got != "a" {
			t.Fatal(got)
		}
	case <-time.After(3 * time.Second):
		t.Fatal("did not repeat")
	}
}
func TestRetryWithInjectedClock(t *testing.T) {
	clock := &manualClock{now: time.Unix(100, 0)}
	var mu sync.Mutex
	attempts := 0
	lib := fakeLibrary{pcm: func(ctx context.Context, _ string, _ float64) (io.ReadCloser, error) {
		mu.Lock()
		attempts++
		n := attempts
		mu.Unlock()
		if n == 1 {
			return nil, errors.New("private network failure")
		}
		return io.NopCloser(io.MultiReader(bytes.NewReader(sine()), &waitingBody{ctx: ctx})), nil
	}}
	p := newPlayer(t, lib, func(opts *Options) { opts.Clock = clock })
	play(t, p, "a")
	waitState(t, p, func(s api.PlayerState) bool { return s.Error != "" })
	deadline := time.Now().Add(3 * time.Second)
	for {
		clock.mu.Lock()
		hasRetry := false
		for _, timer := range clock.timers {
			if timer.at.Equal(clock.now.Add(2 * time.Second)) {
				hasRetry = true
			}
		}
		clock.mu.Unlock()
		if hasRetry {
			break
		}
		if time.Now().After(deadline) {
			t.Fatal("retry timer missing")
		}
		time.Sleep(time.Millisecond)
	}
	clock.advance(2 * time.Second)
	s := waitState(t, p, func(s api.PlayerState) bool { return s.State == api.Playing })
	if s.Error != "" {
		t.Fatal(s.Error)
	}
}

func TestLibraryPCMEndToEnd(t *testing.T) {
	pcm := sine()
	canceled := make(chan struct{})
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer library-secret" {
			t.Error("library token missing")
		}
		if r.URL.Path == "/api/tracks" {
			json.NewEncoder(w).Encode([]api.Track{{ID: "sine", Duration: 100}})
			return
		}
		if r.URL.Path != "/api/tracks/sine/pcm" {
			t.Error("unexpected path", r.URL.Path)
		}
		w.Write(pcm)
		w.(http.Flusher).Flush()
		<-r.Context().Done()
		close(canceled)
	}))
	t.Cleanup(server.Close)
	client, err := libclient.New(server.URL, "library-secret")
	if err != nil {
		t.Fatal(err)
	}
	out := &fakeOutput{}
	p := newPlayer(t, client, func(opts *Options) {
		opts.OpenOutput = func(context.Context) (output.Output, error) { return out, nil }
	})
	play(t, p, "sine")
	waitState(t, p, func(s api.PlayerState) bool { return s.State == api.Playing })
	out.mu.Lock()
	equal := bytes.Equal(out.data, pcm)
	out.mu.Unlock()
	if !equal {
		t.Fatal("PCM changed at full volume")
	}
	p.Pause()
	select {
	case <-canceled:
	case <-time.After(3 * time.Second):
		t.Fatal("pause left the stream open")
	}
}
func TestRemoveShuffledDuplicateKeepsCanonicalIdentity(t *testing.T) {
	p := newPlayer(t, fakeLibrary{})
	play(t, p, "a", "b", "a", "c")
	p.Shuffle(api.ShuffleRequest{On: true})
	// The first entry stays current. Remove the other occurrence by its unique key.
	p.mu.Lock()
	remove := slices.IndexFunc(p.queue, func(e entry) bool { return e.Track.ID == "a" && e.Key != p.queue[0].Key })
	p.mu.Unlock()
	if remove < 0 {
		t.Fatal("duplicate disappeared")
	}
	p.Remove(api.IndexRequest{Index: remove})
	p.Shuffle(api.ShuffleRequest{On: false})
	s := p.State()
	if !reflect.DeepEqual(ids(s), []string{"a", "b", "c"}) || s.Index != 0 {
		t.Fatal(s)
	}
}
