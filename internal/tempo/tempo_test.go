package tempo

import (
	"math"
	"math/cmplx"
	"math/rand/v2"
	"testing"
)

// drums makes seconds of a beat at bpm: a kick on 1 and 3, a snare on 2 and
// 4, closed hats on every eighth, a bass note under it and some noise, as in
// most pop and rock.
func drums(bpm float64, seconds int, seed uint64) []float32 {
	r := rand.New(rand.NewPCG(seed, 1))
	out := make([]float32, seconds*SampleRate)
	beat := 60 / bpm * SampleRate
	add := func(at int, length int, sound func(i int) float64) {
		for i := 0; i < length && at+i < len(out); i++ {
			out[at+i] += float32(sound(i))
		}
	}
	for n := 0; float64(n)*beat/2 < float64(len(out)); n++ {
		at := int(float64(n) * beat / 2)
		// Hats on every eighth.
		add(at, SampleRate/40, func(i int) float64 { return 0.15 * (r.Float64()*2 - 1) * math.Exp(-float64(i)/80) })
		if n%2 != 0 {
			continue
		}
		switch (n / 2) % 4 {
		case 0, 2: // kick
			add(at, SampleRate/5, func(i int) float64 {
				t := float64(i) / SampleRate
				return 0.9 * math.Sin(2*math.Pi*(55+60*math.Exp(-t*30))*t) * math.Exp(-t*12)
			})
		case 1, 3: // snare
			add(at, SampleRate/8, func(i int) float64 { return 0.5 * (r.Float64()*2 - 1) * math.Exp(-float64(i)/600) })
		}
	}
	for i := range out {
		t := float64(i) / SampleRate
		out[i] += float32(0.1*math.Sin(2*math.Pi*82*t) + 0.03*(r.Float64()*2-1))
	}
	return out
}

// sameTempo says got is want, or its half or double, within a BPM.
func sameTempo(got, want float64) bool {
	for _, w := range []float64{want, want * 2, want / 2} {
		if math.Abs(got-w) <= 1 {
			return true
		}
	}
	return false
}

func TestEstimateFindsTheBeat(t *testing.T) {
	for i, want := range []float64{75, 84, 92, 100, 108, 117.5, 120, 128, 135, 142, 150, 165, 174} {
		got, confidence := Estimate(drums(want, 40, uint64(i)))
		// From 90 to 150 BPM, where most songs are, the tempo itself. Slower
		// and faster ones may be counted at double or half.
		if want >= 90 && want <= 150 && math.Abs(got-want) > 1 || !sameTempo(got, want) {
			t.Errorf("%g BPM: got %g", want, got)
		}
		if !Matches(got, want-2, want+2) {
			t.Errorf("%g BPM: %g doesn't match its own list", want, got)
		}
		if confidence < 0.3 {
			t.Errorf("%g BPM: confidence %.2f", want, confidence)
		}
	}
}

func TestEstimateWithoutABeat(t *testing.T) {
	if bpm, _ := Estimate(make([]float32, 3*SampleRate)); bpm != 0 {
		t.Fatalf("3 seconds gave %g", bpm)
	}
	if bpm, _ := Estimate(make([]float32, 20*SampleRate)); bpm != 0 {
		t.Fatalf("silence gave %g", bpm)
	}
	// A held chord has no beat.
	tone := make([]float32, 20*SampleRate)
	for i := range tone {
		t := float64(i) / SampleRate
		tone[i] = float32(0.3*math.Sin(2*math.Pi*220*t) + 0.2*math.Sin(2*math.Pi*277*t))
	}
	if bpm, _ := Estimate(tone); bpm != 0 {
		t.Fatalf("a held chord gave %g", bpm)
	}
}

func TestFFT(t *testing.T) {
	x := make([]complex128, 16)
	for i := range x {
		x[i] = complex(math.Cos(2*math.Pi*3*float64(i)/16), 0)
	}
	fft(x)
	for k, v := range x {
		want := 0.0
		if k == 3 || k == 13 {
			want = 8
		}
		if math.Abs(cmplx.Abs(v)-want) > 1e-9 {
			t.Fatalf("bin %d: %v", k, v)
		}
	}
}

func TestMatches(t *testing.T) {
	for _, c := range []struct {
		bpm, lo, hi float64
		want        bool
	}{
		{125, 120, 130, true},
		{62.5, 120, 130, true}, // half
		{250, 120, 130, true},  // double
		{100, 120, 130, false},
		{0, 0, 300, false},
	} {
		if Matches(c.bpm, c.lo, c.hi) != c.want {
			t.Errorf("%+v", c)
		}
	}
}

func BenchmarkEstimate(b *testing.B) {
	samples := drums(120, 60, 1)
	for b.Loop() {
		Estimate(samples)
	}
}
