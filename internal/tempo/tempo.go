// Package tempo estimates the beats per minute of a piece of music.
//
// It is the classic way, small enough to read in one go:
//
//  1. Cut the mono signal in short frames and take the spectrum of each.
//  2. The onset strength of a frame is how much louder it got than the frame
//     before, summed over all frequencies (spectral flux). Drums and new
//     notes make peaks.
//  3. The tempo is the beat period at which those peaks repeat best: the
//     autocorrelation of the onsets at that period, times a preference for
//     tempos near 120 BPM. The preference settles between a tempo and its
//     double or half, like every detector of this kind has to.
//  4. The period is then refined over eight beats, for a tenth of a BPM.
//
// A song can honestly be counted at two speeds: 75 BPM with hats on every
// eighth sounds like 150 too. So a BPM list should also take half and double
// tempos; see Matches.
package tempo

import (
	"math"
	"math/cmplx"
)

// Range is the tempo range that Estimate answers in.
const (
	MinBPM = 60
	MaxBPM = 200
)

const (
	// SampleRate is the rate that Estimate expects. Beats are below a few
	// kHz, and fewer samples make it fast.
	SampleRate = 11025
	frameSize  = 1024
	hop        = 128
	// fps is how many onset values a second of music gives, about 86.
	fps = float64(SampleRate) / hop
	// quiet is the mean onset strength below which there is no beat to find.
	// Music measures 20 to 50, a held chord about 2.
	quiet = 4
)

// Estimate returns the tempo of mono samples at SampleRate, and a confidence
// from 0 to 1. It returns 0 for less than 6 seconds of music, or for music
// without a beat to find.
func Estimate(samples []float32) (bpm, confidence float64) {
	if len(samples) < 6*SampleRate {
		return 0, 0
	}
	env := onsets(samples)
	if mean(env) < quiet {
		return 0, 0
	}
	ac := autocorrelate(env, int(math.Ceil(fps*60/MinBPM*8))+2)
	if ac[0] <= 0 {
		return 0, 0
	}
	// Score every tempo from MinBPM to MaxBPM in steps of 0.5.
	best, bestScore := 0.0, 0.0
	for b := MinBPM * 2; b <= MaxBPM*2; b++ {
		t := float64(b) / 2
		if s := at(ac, fps*60/t) * prior(t); s > bestScore {
			best, bestScore = t, s
		}
	}
	if bestScore <= 0 {
		return 0, 0
	}
	// Refine within 2 percent, where eight beats show a small error eight
	// times as large.
	refined, refinedScore := best, 0.0
	for t := best * 0.98; t <= best*1.02; t += 0.05 {
		if s := comb(ac, t); s > refinedScore {
			refined, refinedScore = t, s
		}
	}
	// How strongly the onsets repeat at one beat, against at no delay.
	confidence = math.Max(0, math.Min(1, at(ac, fps*60/refined)/ac[0]*2))
	return math.Round(refined*10) / 10, confidence
}

// comb is the autocorrelation at one to eight beats of bpm.
func comb(ac []float64, bpm float64) float64 {
	lag := fps * 60 / bpm
	s := 0.0
	for k := 1; k <= 8; k++ {
		s += at(ac, lag*float64(k))
	}
	return s
}

func mean(x []float64) float64 {
	s := 0.0
	for _, v := range x {
		s += v
	}
	return s / float64(len(x))
}

// prior prefers tempos near 120 BPM, with a spread of half an octave, as
// listeners do when a beat could be counted at two speeds.
func prior(bpm float64) float64 {
	d := math.Log2(bpm / 120)
	return math.Exp(-0.5 * d * d / (0.5 * 0.5))
}

// at reads ac between two lags.
func at(ac []float64, lag float64) float64 {
	i := int(lag)
	if i+1 >= len(ac) {
		return 0
	}
	f := lag - float64(i)
	return ac[i]*(1-f) + ac[i+1]*f
}

// onsets is the onset strength of each frame: the spectral flux of the log
// magnitude, with its slow trend taken out.
func onsets(samples []float32) []float64 {
	window := make([]float64, frameSize)
	for i := range window {
		window[i] = 0.5 - 0.5*math.Cos(2*math.Pi*float64(i)/frameSize)
	}
	frames := (len(samples)-frameSize)/hop + 1
	env := make([]float64, frames)
	buf := make([]complex128, frameSize)
	prev := make([]float64, frameSize/2)
	cur := make([]float64, frameSize/2)
	for f := range frames {
		start := f * hop
		for i := range buf {
			buf[i] = complex(float64(samples[start+i])*window[i], 0)
		}
		fft(buf)
		flux := 0.0
		for k := range cur {
			cur[k] = math.Log1p(100 * cmplx.Abs(buf[k]))
			if f > 0 && cur[k] > prev[k] {
				flux += cur[k] - prev[k]
			}
		}
		env[f] = flux
		prev, cur = cur, prev
	}
	// Take out the moving average of half a second, and keep the peaks
	// above it.
	half := int(math.Round(fps / 4))
	trend := make([]float64, frames)
	acc := 0.0
	for i := range frames + half {
		if i < frames {
			acc += env[i]
		}
		if i-2*half-1 >= 0 {
			acc -= env[i-2*half-1]
		}
		if c := i - half; c >= 0 && c < frames {
			lo, hi := max(0, c-half), min(frames-1, c+half)
			trend[c] = acc / float64(hi-lo+1)
		}
	}
	for i := range env {
		env[i] = math.Max(0, env[i]-trend[i])
	}
	return env
}

// autocorrelate is the autocorrelation of x for lags 0 to n-1, each divided
// by the number of products in it.
func autocorrelate(x []float64, n int) []float64 {
	ac := make([]float64, n)
	for lag := range min(n, len(x)) {
		s := 0.0
		for i := 0; i+lag < len(x); i++ {
			s += x[i] * x[i+lag]
		}
		ac[lag] = s / float64(len(x)-lag)
	}
	return ac
}

// fft is an in-place radix-2 FFT. len(x) is a power of two.
func fft(x []complex128) {
	n := len(x)
	for i, j := 1, 0; i < n; i++ {
		bit := n >> 1
		for ; j&bit != 0; bit >>= 1 {
			j ^= bit
		}
		j ^= bit
		if i < j {
			x[i], x[j] = x[j], x[i]
		}
	}
	for size := 2; size <= n; size <<= 1 {
		step := cmplx.Exp(complex(0, -2*math.Pi/float64(size)))
		for start := 0; start < n; start += size {
			w := complex(1, 0)
			for k := range size / 2 {
				a, b := x[start+k], x[start+k+size/2]*w
				x[start+k], x[start+k+size/2] = a+b, a-b
				w *= step
			}
		}
	}
}

// Matches says a track at bpm fits a list from lo to hi, also at half or
// double its tempo, since a detector can count either.
func Matches(bpm, lo, hi float64) bool {
	if bpm <= 0 {
		return false
	}
	for _, b := range []float64{bpm, bpm * 2, bpm / 2} {
		if b >= lo && b <= hi {
			return true
		}
	}
	return false
}
