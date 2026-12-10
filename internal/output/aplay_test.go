package output

import (
	"bytes"
	"context"
	"errors"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"slices"
	"strings"
	"testing"
	"time"
)

func TestAPLayHelper(t *testing.T) {
	mode := os.Getenv("IGLO_APLAY_HELPER")
	if mode == "" {
		return
	}
	switch mode {
	case "consume":
		data, err := io.ReadAll(os.Stdin)
		if err != nil {
			os.Exit(2)
		}
		if file := os.Getenv("IGLO_APLAY_CAPTURE"); file != "" {
			if os.WriteFile(file, data, 0600) != nil {
				os.Exit(3)
			}
		}
		os.Exit(0)
	case "accept-fail":
		if _, err := io.CopyN(io.Discard, os.Stdin, 8); err != nil {
			os.Exit(5)
		}
		os.Exit(19)
	case "fail":
		os.Stderr.WriteString("device unavailable")
		os.Exit(17)
	case "flood":
		os.Stderr.Write(bytes.Repeat([]byte("x"), 1024*1024))
		os.Exit(18)
	case "drain":
		io.Copy(io.Discard, os.Stdin)
	case "block":
	default:
		os.Exit(4)
	}
	for {
		time.Sleep(time.Hour)
	}
}

func helperCommand(mode, capture string) func(string, ...string) *exec.Cmd {
	return func(_ string, _ ...string) *exec.Cmd {
		cmd := exec.Command(os.Args[0], "-test.run=^TestAPLayHelper$")
		cmd.Env = append(os.Environ(), "IGLO_APLAY_HELPER="+mode, "IGLO_APLAY_CAPTURE="+capture)
		return cmd
	}
}

func TestAPLayArgs(t *testing.T) {
	args := aplayArgs("")
	for _, flag := range []string{DefaultDevice, "S16_LE", "48000", "2", "--buffer-time=200000", "--period-time=20000", "--start-delay=60000", "--nonblock", "--fatal-errors"} {
		if !slices.Contains(args, flag) {
			t.Errorf("missing argument %q in %v", flag, args)
		}
	}
	if !slices.Contains(aplayArgs("hw:1,0"), "hw:1,0") {
		t.Fatal("custom device was lost")
	}
}

func TestAPLayShortDrain(t *testing.T) {
	file := filepath.Join(t.TempDir(), "pcm")
	out, err := openAPLay(context.Background(), "", helperCommand("consume", file))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { out.Close() })
	pcm := []byte{1, 2, 3, 4, 5, 6, 7, 8}
	if n, err := out.Write(pcm); n != len(pcm) || err != nil {
		t.Fatalf("write = %d, %v", n, err)
	}
	if err := out.(Drainer).Drain(); err != nil {
		t.Fatal(err)
	}
	if err := out.(Drainer).Drain(); err != nil {
		t.Fatalf("second drain: %v", err)
	}
	got, err := os.ReadFile(file)
	if err != nil || !bytes.Equal(got, pcm) {
		t.Fatalf("captured %v, %v", got, err)
	}
	if got := out.Buffered(); got != 0 {
		t.Fatalf("buffered after drain = %d", got)
	}
	if _, err := out.Write(pcm); !errors.Is(err, io.ErrClosedPipe) {
		t.Fatalf("write after drain = %v", err)
	}
}

func TestAPLayCloseInterruptsWrite(t *testing.T) {
	out, err := openAPLay(context.Background(), "", helperCommand("block", ""))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { out.Close() })
	written := make(chan error, 1)
	go func() {
		_, err := out.Write(make([]byte, 1024*1024))
		written <- err
	}()
	select {
	case err := <-written:
		t.Fatalf("write returned before close: %v", err)
	case <-time.After(30 * time.Millisecond):
	}
	closed := make(chan error, 1)
	go func() { closed <- out.Close() }()
	if err := awaitAPLay(t, closed); err != nil {
		t.Fatal(err)
	}
	if err := awaitAPLay(t, written); err == nil {
		t.Fatal("blocked write succeeded after close")
	}
	if err := out.Close(); err != nil {
		t.Fatalf("second close: %v", err)
	}
}

func TestAPLayCancellationInterruptsDrain(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	t.Cleanup(cancel)
	out, err := openAPLay(ctx, "", helperCommand("drain", ""))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { out.Close() })
	if _, err := out.Write([]byte{0, 0, 0, 0}); err != nil {
		t.Fatal(err)
	}
	drained := make(chan error, 1)
	go func() { drained <- out.(Drainer).Drain() }()
	select {
	case err := <-drained:
		t.Fatalf("drain returned before cancellation: %v", err)
	case <-time.After(30 * time.Millisecond):
	}
	cancel()
	if err := awaitAPLay(t, drained); !errors.Is(err, context.Canceled) {
		t.Fatalf("drain = %v", err)
	}
}

func TestAPLayProcessErrors(t *testing.T) {
	for _, mode := range []string{"fail", "flood"} {
		t.Run(mode, func(t *testing.T) {
			out, err := openAPLay(context.Background(), "", helperCommand(mode, ""))
			if err != nil {
				t.Fatal(err)
			}
			t.Cleanup(func() { out.Close() })
			err = out.(Drainer).Drain()
			var exit *exec.ExitError
			if !errors.As(err, &exit) {
				t.Fatalf("expected command exit error, got %v", err)
			}
			if mode == "fail" && !strings.Contains(err.Error(), "device unavailable") {
				t.Fatalf("missing child diagnostic: %v", err)
			}
			if len(err.Error()) > 4300 {
				t.Fatalf("error grew to %d bytes", len(err.Error()))
			}
		})
	}
}

func TestAPLayStartError(t *testing.T) {
	_, err := openAPLay(context.Background(), "", func(_ string, _ ...string) *exec.Cmd {
		return exec.Command(filepath.Join(t.TempDir(), "missing-aplay"))
	})
	if err == nil {
		t.Fatal("missing command succeeded")
	}
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	if _, err := OpenAPLay(ctx, ""); !errors.Is(err, context.Canceled) {
		t.Fatalf("open with canceled context: %v", err)
	}
}

func TestAPLayBufferEstimate(t *testing.T) {
	now := time.Now()
	o := &aplay{queued: alsaBuffer, started: true, updated: now, done: make(chan struct{})}
	for _, tc := range []struct {
		elapsed time.Duration
		want    int
	}{
		{0, alsaBuffer},
		{100 * time.Millisecond, alsaBuffer / 2},
		{200 * time.Millisecond, 0},
		{48 * time.Hour, 0},
	} {
		if got := o.bufferedLocked(now.Add(tc.elapsed)); got != tc.want {
			t.Errorf("after %v: got %d, want %d", tc.elapsed, got, tc.want)
		}
	}
	o.started = false
	if got := o.bufferedLocked(now.Add(time.Hour)); got != alsaBuffer {
		t.Fatalf("startup buffer decayed before playback: %d", got)
	}
	o.freezeLocked(now)
	o.closed = true
	if got := o.Buffered(); got != alsaBuffer {
		t.Fatalf("closed buffer = %d", got)
	}
}

func TestAPLayPipeLimit(t *testing.T) {
	r, w, err := os.Pipe()
	if err != nil {
		t.Fatal(err)
	}
	defer r.Close()
	defer w.Close()
	size, err := limitAPLayPipe(w)
	if err != nil || size < 4096 || size > 65536 {
		t.Fatalf("pipe size = %d, %v", size, err)
	}
}

func awaitAPLay(t *testing.T, result <-chan error) error {
	t.Helper()
	select {
	case err := <-result:
		return err
	case <-time.After(5 * time.Second):
		t.Fatal("aplay did not stop")
		return nil
	}
}

func TestAPLayFailureKeepsUnheardBytes(t *testing.T) {
	for _, action := range []string{"wait", "write", "pipe", "drain", "close"} {
		t.Run(action, func(t *testing.T) {
			out, err := openAPLay(context.Background(), "", helperCommand("accept-fail", ""))
			if err != nil {
				t.Fatal(err)
			}
			t.Cleanup(func() { out.Close() })
			pcm := make([]byte, 8)
			if n, err := out.Write(pcm); n != len(pcm) || err != nil {
				t.Fatalf("initial write = %d, %v", n, err)
			}
			o := out.(*aplay)
			switch action {
			case "drain":
				if err := o.Drain(); err == nil {
					t.Fatal("drain succeeded after child failed")
				}
			case "pipe":
				// Force the Write error path while Wait may still be running.
				o.stdin.Close()
				if n, err := o.Write(pcm); n != 0 || err == nil {
					t.Fatalf("write to closed pipe = %d, %v", n, err)
				}
			case "close":
				// Close and Wait may acquire the state lock in either order.
				o.Close()
			default:
				select {
				case <-o.done:
				case <-time.After(5 * time.Second):
					t.Fatal("child did not fail")
				}
				if action == "write" {
					if n, err := o.Write(pcm); n != 0 || err == nil {
						t.Fatalf("write after failure = %d, %v", n, err)
					}
				}
			}
			if got := o.Buffered(); got != len(pcm) {
				t.Fatalf("unheard bytes = %d, want %d", got, len(pcm))
			}
			// Frozen bytes must survive time passing before the core retries.
			o.mu.Lock()
			got := o.bufferedLocked(time.Now().Add(time.Hour))
			o.mu.Unlock()
			if got != len(pcm) {
				t.Fatalf("unheard bytes decayed after failure: %d", got)
			}
		})
	}
}
