// Package output sends signed 16 bit little endian stereo PCM at 48 kHz to a sound device.
package output

import "context"

// BytesPerSecond is the PCM data rate.
const BytesPerSecond = 48000 * 2 * 2

// Output accepts PCM. Buffered reports bytes that have not yet been heard.
// Close may run during Write. It interrupts Write and discards queued audio.
type Output interface {
	Write([]byte) (int, error)
	Buffered() int
	Close() error
}

// OpenFunc opens a fresh output for a playback session.
type OpenFunc func(context.Context) (Output, error)

// Drainer flushes the last partial period and waits until all audio is heard.
// Closing the output interrupts Drain.
type Drainer interface {
	Drain() error
}
