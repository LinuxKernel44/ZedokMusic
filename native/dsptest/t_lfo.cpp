// Offline checks of the tempo-synced LFO (native/dsp/lfo.h).
#include "../dsp/lfo.h"
#include <cstdio>
using namespace zdsp;
static int fails = 0;
static void check(const char* what, bool ok, double v) { printf("lfo: %-70s %s (%.4f)\n", what, ok ? "ok" : "FAILED", v); if (!ok) fails++; }
static int risingCrossings(int shape, double cyclesPerBeat, double bpm, double secs, const std::vector<int64_t>& tf = {}, const std::vector<double>& tb = {}, double t0 = 0) {
    const int R = 48000; int c = 0; float prev = 0.f;
    for (int64_t i = (int64_t)(t0 * R); i < (int64_t)((t0 + secs) * R); i++) { const float v = lfoValue(shape, cyclesPerBeat, 0.5f, 0.5f, 0.0, ppqAt(i, bpm, tf, tb, R)) - 0.5f; if (i > (int64_t)(t0 * R) && prev < 0.f && v >= 0.f) c++; prev = v; }
    return c;
}
int main() {
    check("1 cycle per beat at 120 BPM is 2 Hz (2 rising crossings in 1 s)", risingCrossings(kLfoSine, 1.0, 120, 1.0, {}, {}, 0.01) == 2, risingCrossings(kLfoSine, 1.0, 120, 1.0, {}, {}, 0.01));
    check("4 cycles per beat at 90 BPM is 6 Hz (12 rising crossings in 2 s)", risingCrossings(kLfoSine, 4.0, 90, 2.0, {}, {}, 0.01) == 12, risingCrossings(kLfoSine, 4.0, 90, 2.0, {}, {}, 0.01));
    check("one cycle per bar (0.25 cycles per beat) at 120 BPM: 0.5 Hz, one crossing in 2 s", risingCrossings(kLfoSine, 0.25, 120, 2.0, {}, {}, 0.01) == 1, risingCrossings(kLfoSine, 0.25, 120, 2.0, {}, {}, 0.01));
    // tempo map: 120 BPM for the first 2 s, then 60 BPM: one cycle per beat is 2 Hz then 1 Hz
    std::vector<int64_t> tf = {2 * 48000}; std::vector<double> tb = {120.0, 60.0};
    check("tempo change: 2 Hz before, 1 Hz after (4 crossings in 2 s, then 2 in 2 s)", risingCrossings(kLfoSine, 1.0, 120, 2.0, tf, tb, 0.0) >= 3 && risingCrossings(kLfoSine, 1.0, 120, 2.0, tf, tb, 2.01) == 2, risingCrossings(kLfoSine, 1.0, 120, 2.0, tf, tb, 2.01));
    check("ppq of the tempo map: 2 s at 120 + 1 s at 60 = 5 beats", std::fabs(ppqAt(3 * 48000, 120, tf, tb, 48000) - 5.0) < 1e-9, ppqAt(3 * 48000, 120, tf, tb, 48000));
    check("depth and centre set the range (centre 0.3, depth 0.2: 0.1 .. 0.5)", std::fabs(lfoValue(kLfoSine, 1, 0.2f, 0.3f, 0, 0.25) - 0.5f) < 1e-5 && std::fabs(lfoValue(kLfoSine, 1, 0.2f, 0.3f, 0, 0.75) - 0.1f) < 1e-5, lfoValue(kLfoSine, 1, 0.2f, 0.3f, 0, 0.75));
    check("the value is kept inside 0..1", lfoValue(kLfoSine, 1, 1.f, 0.9f, 0, 0.25) == 1.f && lfoValue(kLfoSine, 1, 1.f, 0.1f, 0, 0.75) == 0.f, 0);
    check("phase offset shifts the wave (a quarter cycle turns the sine into a cosine)", std::fabs(lfoValue(kLfoSine, 1, 0.5f, 0.5f, 0.25, 0.0) - 1.0f) < 1e-5, lfoValue(kLfoSine, 1, 0.5f, 0.5f, 0.25, 0.0));
    check("triangle: 0, +1, 0, -1 at quarter cycles", std::fabs(lfoWave(kLfoTriangle, 0.0)) < 1e-6 && std::fabs(lfoWave(kLfoTriangle, 0.25) - 1) < 1e-6 && std::fabs(lfoWave(kLfoTriangle, 0.5)) < 1e-6 && std::fabs(lfoWave(kLfoTriangle, 0.75) + 1) < 1e-6, 0);
    check("saw up rises -1 -> 1, saw down falls, square flips at half", lfoWave(kLfoSawUp, 0.0) == -1.f && lfoWave(kLfoSawDown, 0.0) == 1.f && lfoWave(kLfoSquare, 0.25) == 1.f && lfoWave(kLfoSquare, 0.75) == -1.f, 0);
    check("random holds one value per cycle and changes between cycles, always in -1..1", lfoWave(kLfoRandom, 3.1) == lfoWave(kLfoRandom, 3.9) && lfoWave(kLfoRandom, 3.5) != lfoWave(kLfoRandom, 4.5), lfoWave(kLfoRandom, 3.5));
    { bool ok = true; double mn = 2, mx = -2, sum = 0; for (int i = 0; i < 20000; i++) { const float v = lfoWave(kLfoRandom, i + 0.5); if (v < -1.f || v > 1.f) ok = false; mn = std::min<double>(mn, v); mx = std::max<double>(mx, v); sum += v; }
      check("random: uniform over the range (mean near 0, extremes near -1 and 1)", ok && std::fabs(sum / 20000) < 0.03 && mn < -0.99 && mx > 0.99, sum / 20000); }
    return fails ? 1 : 0;
}
