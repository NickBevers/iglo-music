package output

import (
	"context"
	"errors"
	"fmt"
	"io"
	"os"
	"os/exec"
	"sync"
	"time"
)

// DefaultDevice is the first HDMI output of the Pi 4.
const DefaultDevice = "plughw:CARD=vc4hdmi0,DEV=0"

const (
	alsaBuffer = BytesPerSecond / 5
	alsaPeriod = BytesPerSecond / 50
	alsaStart  = 3 * alsaPeriod
)

// OpenAPLay sends PCM to aplay. An empty device selects DefaultDevice.
func OpenAPLay(ctx context.Context, device string) (Output, error) {
	return openAPLay(ctx, device, exec.Command)
}

func aplayArgs(device string) []string {
	if device == "" {
		device = DefaultDevice
	}
	// Checked against Debian 13 trixie arm64 alsa-utils 1.2.14-1 on
	// 2026-12-10. See https://packages.debian.org/trixie/arm64/alsa-utils
	// and https://manpages.debian.org/trixie/alsa-utils/aplay.1.en.html.
	// Start after three periods. A busy device or an xrun must fail
	// rather than wait or recover behind the player's position clock.
	return []string{"-q", "-D", device, "-t", "raw", "-f", "S16_LE", "-r", "48000", "-c", "2",
		"--buffer-time=200000", "--period-time=20000", "--start-delay=60000", "--nonblock", "--fatal-errors"}
}

type aplay struct {
	ctx   context.Context
	cmd   *exec.Cmd
	stdin *os.File
	done  chan struct{}
	stop  sync.Once
	write sync.Mutex
	mu    sync.Mutex

	closed   bool
	draining bool
	waitErr  error
	closeErr error
	stderr   limitedError
	queued   int
	started  bool
	frozen   bool
	updated  time.Time
	limit    int
}

func openAPLay(ctx context.Context, device string, command func(string, ...string) *exec.Cmd) (Output, error) {
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	reader, writer, err := os.Pipe()
	if err != nil {
		return nil, fmt.Errorf("aplay pipe: %w", err)
	}
	capacity, err := limitAPLayPipe(writer)
	if err != nil {
		reader.Close()
		writer.Close()
		return nil, fmt.Errorf("aplay pipe size: %w", err)
	}
	o := &aplay{ctx: ctx, stdin: writer, done: make(chan struct{}), limit: alsaBuffer + alsaPeriod + capacity}
	o.cmd = command("aplay", aplayArgs(device)...)
	o.cmd.Stdin = reader
	o.cmd.Stdout = io.Discard
	o.cmd.Stderr = &o.stderr
	o.cmd.WaitDelay = time.Second
	if err := o.cmd.Start(); err != nil {
		reader.Close()
		writer.Close()
		return nil, fmt.Errorf("start aplay: %w", err)
	}
	reader.Close()
	go func() {
		err := o.cmd.Wait()
		// Close unblocks a writer even if the child exited without reading.
		o.stdin.Close()
		o.mu.Lock()
		if err != nil {
			err = fmt.Errorf("aplay: %w: %s", err, o.stderr.data)
		}
		o.waitErr = err
		if err == nil && o.draining {
			o.queued = 0
			o.frozen = true
		} else {
			o.freezeLocked(time.Now())
		}
		close(o.done)
		o.mu.Unlock()
	}()
	go func() {
		select {
		case <-ctx.Done():
			o.Close()
		case <-o.done:
		}
	}()
	return o, nil
}

func (o *aplay) Write(p []byte) (int, error) {
	o.write.Lock()
	defer o.write.Unlock()
	total := 0
	for len(p) > 0 {
		o.mu.Lock()
		err := o.writableLocked()
		o.mu.Unlock()
		if err != nil {
			return total, err
		}
		// Small writes keep the estimate current while a long call blocks.
		size := min(len(p), alsaPeriod)
		n, err := o.stdin.Write(p[:size])
		o.mu.Lock()
		now := time.Now()
		o.queued = min(o.bufferedLocked(now)+n, o.limit)
		if o.queued >= alsaStart {
			o.started = true
		}
		o.updated = now
		o.mu.Unlock()
		total += n
		p = p[n:]
		if err != nil {
			// A failed pipe cannot be used again. Reap the child and include
			// its error, without waiting forever for a child that kept alive.
			o.Close()
			o.mu.Lock()
			err = errors.Join(err, o.waitErr, o.ctx.Err())
			o.mu.Unlock()
			return total, fmt.Errorf("write aplay: %w", err)
		}
	}
	return total, nil
}

func (o *aplay) writableLocked() error {
	if err := o.ctx.Err(); err != nil {
		return err
	}
	if o.closed || o.draining {
		return io.ErrClosedPipe
	}
	select {
	case <-o.done:
		if o.waitErr != nil {
			return o.waitErr
		}
		return io.ErrClosedPipe
	default:
		return nil
	}
}

// Buffered estimates bytes still unheard. aplay has no delay report over
// stdin. Count accepted bytes, decay them at the PCM rate, and cap them at
// the ALSA buffer plus one period plus the pipe capacity. On Linux this is
// about 242 ms. Before the 60 ms start threshold it holds all accepted bytes.
// The estimate can differ by its capacity during normal playback.
// A stalled device or a child that is not scheduled has no time bound.
// A failed or closed output keeps its last estimate for the retry position.
// Drain waits for the real device drain and clears the estimate on success.
func (o *aplay) Buffered() int {
	o.mu.Lock()
	defer o.mu.Unlock()
	return o.bufferedLocked(time.Now())
}

func (o *aplay) bufferedLocked(now time.Time) int {
	if o.frozen || !o.started || o.updated.IsZero() {
		return o.queued
	}
	elapsed := now.Sub(o.updated)
	if elapsed <= 0 {
		return o.queued
	}
	// Avoid overflow after a long pause.
	if elapsed >= time.Second {
		return 0
	}
	return max(0, o.queued-int(elapsed.Nanoseconds()*BytesPerSecond/int64(time.Second)))
}

// freezeLocked preserves unheard bytes after sound stops. Writes already in
// flight may still add accepted bytes, but no more bytes decay with time.
func (o *aplay) freezeLocked(now time.Time) {
	o.queued = o.bufferedLocked(now)
	o.frozen = true
}

// Drain sends EOF so aplay pads the final partial period and drains ALSA.
// Close or cancellation interrupts the wait and discards queued audio.
func (o *aplay) Drain() error {
	o.write.Lock()
	o.mu.Lock()
	if o.closed {
		o.mu.Unlock()
		o.write.Unlock()
		return o.closedError()
	}
	o.draining = true
	o.mu.Unlock()
	err := o.stdin.Close()
	o.write.Unlock()
	<-o.done
	o.mu.Lock()
	defer o.mu.Unlock()
	if o.closed {
		if ctxErr := o.ctx.Err(); ctxErr != nil {
			return ctxErr
		}
		return io.ErrClosedPipe
	}
	// Wait closes stdin too, and repeated Drain is harmless.
	if errors.Is(err, os.ErrClosed) {
		err = nil
	}
	return errors.Join(err, o.waitErr)
}

func (o *aplay) closedError() error {
	if err := o.ctx.Err(); err != nil {
		return err
	}
	return io.ErrClosedPipe
}

// Close kills the process before waiting. It never waits on the write lock.
func (o *aplay) Close() error {
	o.stop.Do(func() {
		o.mu.Lock()
		o.freezeLocked(time.Now())
		o.closed = true
		finished := false
		select {
		case <-o.done:
			finished = true
		default:
		}
		o.mu.Unlock()
		var err error
		if !finished {
			err = o.cmd.Process.Kill()
			if errors.Is(err, os.ErrProcessDone) {
				err = nil
			}
		}
		o.stdin.Close()
		<-o.done
		o.mu.Lock()
		if finished || (o.cmd.ProcessState != nil && o.cmd.ProcessState.ExitCode() >= 0) {
			err = errors.Join(err, o.waitErr)
		}
		o.closeErr = err
		o.mu.Unlock()
	})
	o.mu.Lock()
	defer o.mu.Unlock()
	return o.closeErr
}

// limitedError keeps diagnostics small even when a child repeats an error.
// Only the command's stderr copier writes it. Read it after Wait returns.
type limitedError struct {
	data []byte
}

func (b *limitedError) Write(p []byte) (int, error) {
	n := len(p)
	left := 4096 - len(b.data)
	b.data = append(b.data, p[:min(left, len(p))]...)
	return n, nil
}
