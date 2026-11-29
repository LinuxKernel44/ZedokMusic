// Tempo-synced LFO for parameter automation: a function of the position in beats, so it follows the tempo map.
#pragma once
#include <cmath>
#include <cstdint>
#include <vector>

namespace zdsp {

/** Beats (quarter notes) at frame [pos]: [bpm0] until the first tempo change, then tempoBpm[i] after tempoFrames[i - 1] (tempoBpm has one more entry than tempoFrames). */
inline double ppqAt(int64_t pos, double bpm0, const std::vector<int64_t>& tempoFrames, const std::vector<double>& tempoBpm, int rate) {
    if (pos < 0) pos = 0;
    if (tempoFrames.empty() || tempoBpm.size() != tempoFrames.size() + 1) return (double)pos / rate * bpm0 / 60.0;
    size_t seg = 0; while (seg < tempoFrames.size() && tempoFrames[seg] <= pos) seg++;
    double q = 0.0; int64_t from = 0;
    for (size_t k = 0; k < seg; k++) { q += (double)(tempoFrames[k] - from) / rate * tempoBpm[k] / 60.0; from = tempoFrames[k]; }
    return q + (double)(pos - from) / rate * tempoBpm[seg] / 60.0;
}

enum LfoShape { kLfoSine = 0, kLfoTriangle = 1, kLfoSawUp = 2, kLfoSawDown = 3, kLfoSquare = 4, kLfoRandom = 5 };

/** Waveform -1..1 at [cycles] (any real number: only the fractional part matters, except for the random shape, which holds a new value on every integer). */
inline float lfoWave(int shape, double cycles) {
    const double ph = cycles - std::floor(cycles);
    switch (shape) {
        case kLfoTriangle: return (float)(ph < 0.25 ? 4 * ph : ph < 0.75 ? 2 - 4 * ph : 4 * ph - 4);
        case kLfoSawUp: return (float)(2 * ph - 1);
        case kLfoSawDown: return (float)(1 - 2 * ph);
        case kLfoSquare: return ph < 0.5 ? 1.f : -1.f;
        case kLfoRandom: { uint64_t h = (uint64_t)(int64_t)std::floor(cycles) * 0x9E3779B97F4A7C15ull; h ^= h >> 29; h *= 0xBF58476D1CE4E5B9ull; h ^= h >> 32; return (float)((double)(h & 0xFFFFFF) / 8388607.5 - 1.0); }
        default: return (float)std::sin(2.0 * M_PI * ph);
    }
}

/** The automation value 0..1: center + depth * wave, at [ppq] beats, [cyclesPerBeat] cycles per beat (1 = one cycle per quarter note), starting at [phase0] cycles. */
inline float lfoValue(int shape, double cyclesPerBeat, float depth, float center, double phase0, double ppq) {
    const float v = center + depth * lfoWave(shape, ppq * cyclesPerBeat + phase0);
    return v < 0.f ? 0.f : v > 1.f ? 1.f : v;
}

}  // namespace zdsp
