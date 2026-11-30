// Last step of an export: level (peak or loudness normalization with a true-peak ceiling) and the rounding to 16 bits with dither.
// Interleaved stereo float buffers. No allocation except the meter's own, no state outside the objects: deterministic for a given seed.
#pragma once
#include <cmath>
#include <cstdint>
#include <vector>
#include <algorithm>
#include "loudness.h"

namespace zdsp {

struct LevelResult {
    bool applied = false;     // false: nothing was changed (silence, or too short to measure)
    float gainDb = 0.f;       // gain applied
    float lufsBefore = LoudnessMeter::kNone, lufsAfter = LoudnessMeter::kNone;   // integrated loudness
    float truePeakAfterDb = LoudnessMeter::kNone;
    bool limitedByPeak = false;   // the loudness target could not be reached without passing the true-peak ceiling
};

/** Peak normalization: the highest sample is brought to [targetDb] dBFS. */
inline LevelResult normalizePeak(std::vector<float>& st, double sr, float targetDb) {
    LevelResult r; float pk = 0.f; for (float x : st) { const float a = std::fabs(x); if (a > pk && a == a) pk = a; }
    if (pk < 1e-6f) return r;
    const float g = std::pow(10.f, targetDb / 20.f) / pk; for (float& x : st) x *= g;
    r.applied = true; r.gainDb = 20.f * std::log10(g);
    LoudnessMeter m; m.prepare(sr); m.process(st.data(), (int)(st.size() / 2)); r.lufsAfter = m.integrated(); r.truePeakAfterDb = m.truePeakDb();
    return r;
}

/** Loudness normalization: integrated loudness (BS.1770 / EBU R128) brought to [targetLufs], without letting the true peak go above [ceilingDb]; if it would, the gain stops there and limitedByPeak is set. */
inline LevelResult normalizeLoudness(std::vector<float>& st, double sr, float targetLufs, float ceilingDb) {
    LevelResult r; if (st.size() < 2) return r;
    LoudnessMeter m; m.prepare(sr); m.process(st.data(), (int)(st.size() / 2));
    r.lufsBefore = m.integrated(); const float tp = m.truePeakDb();
    if (r.lufsBefore <= -150.f || tp <= -150.f) return r;   // silent, or shorter than one gating block
    float g = targetLufs - r.lufsBefore;
    if (tp + g > ceilingDb) { g = ceilingDb - tp; r.limitedByPeak = true; }
    const float lin = std::pow(10.f, g / 20.f); for (float& x : st) x *= lin;
    r.applied = true; r.gainDb = g; r.lufsAfter = r.lufsBefore + g; r.truePeakAfterDb = tp + g;
    return r;
}

enum class Dither { Off = 0, Tpdf = 1, Shaped = 2 };

/**
 * Rounds every sample to the grid of a [bits]-bit signed integer file (full scale = [scale], by default 2^(bits-1) - 1) and returns it as a float on that grid, so that the writer's own rounding gives
 * back exactly these integers. Dither is triangular (TPDF, two uniform numbers of one least-significant bit each); "Shaped" adds a first-order error feedback (noise transfer function 1 - z^-1), which moves the
 * rounding noise away from the low and middle frequencies, where the ear is most sensitive, towards the highest ones. Samples are clipped to full scale.
 */
inline void quantize(std::vector<float>& st, int bits, Dither mode, uint32_t seed = 12345u, double scale = 0.0) {
    const double top = (double)((1LL << (bits - 1)) - 1), bottom = -(double)(1LL << (bits - 1));
    const double full = scale > 0.0 ? scale : top;   // the writers disagree by one step: WAV uses 2^(bits-1)-1, FLAC 2^(bits-1)
    const double hi = std::min(top, full), lo = std::max(bottom, -full);   // never beyond what the writer maps back to full scale
    uint64_t s = 0x9E3779B97F4A7C15ull ^ seed;
    auto rnd = [&]() { s ^= s << 13; s ^= s >> 7; s ^= s << 17; return (double)(s >> 11) * (1.0 / 9007199254740992.0); };   // [0,1)
    double err[2] = {0, 0};
    for (size_t i = 0; i < st.size(); i++) {
        const int c = (int)(i & 1);
        double x = std::clamp((double)st[i], -1.0, 1.0) * full;
        if (x != x) x = 0;
        double v = x;
        if (mode == Dither::Shaped) v -= err[c];
        if (mode != Dither::Off) v += (rnd() - 0.5) + (rnd() - 0.5);
        double q = std::nearbyint(v); q = std::clamp(q, lo, hi);
        if (mode == Dither::Shaped) err[c] = std::clamp(q - (x - err[c]), -2.0, 2.0);   // the error of this rounding, kept bounded
        st[i] = (float)(q / full);
    }
}

} // namespace zdsp
