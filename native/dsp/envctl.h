// Envelope controller for automation: an attack / hold / decay / sustain / release curve that follows the notes (or clips) of another track:
// every note start is a trigger, every note end lets go. Computed from the position alone, so it plays and renders the same way every time.
#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

namespace zdsp {

struct EnvParams { float attack = 0.01f, hold = 0.f, decay = 0.2f, sustain = 0.6f, release = 0.3f; };   // seconds; sustain 0..1

/** The notes of a track as gates, sorted by start; [maxEnd] is the running maximum of the ends (the gate is open at p while maxEnd[i] > p, i = the last gate that started at or before p). */
struct EnvGates {
    std::vector<int64_t> start, end, maxEnd;
    void add(int64_t s, int64_t e) { start.push_back(s); end.push_back(e > s ? e : s + 1); }
    void finish() {
        std::vector<size_t> idx(start.size()); for (size_t i = 0; i < idx.size(); i++) idx[i] = i;
        std::sort(idx.begin(), idx.end(), [&](size_t a, size_t b) { return start[a] < start[b]; });
        std::vector<int64_t> s2, e2; for (size_t i : idx) { s2.push_back(start[i]); e2.push_back(end[i]); }
        start = std::move(s2); end = std::move(e2); maxEnd.resize(start.size());
        int64_t m = 0; for (size_t i = 0; i < start.size(); i++) { m = std::max(m, end[i]); maxEnd[i] = m; }
    }
};

/** The level 0..1 of the held part: attack (linear), hold, decay (linear down to the sustain level), then the sustain level; [t] seconds after the trigger. */
inline float envHeld(const EnvParams& p, double t) {
    if (t < 0) return 0.f;
    if (p.attack > 1e-4f && t < p.attack) return (float)(t / p.attack);
    t -= std::max(0.f, p.attack); if (t < p.hold) return 1.f; t -= p.hold;
    if (p.decay > 1e-4f && t < p.decay) return 1.f + (p.sustain - 1.f) * (float)(t / p.decay);
    return p.sustain;
}

/** The envelope at frame [pos] (sample rate [rate]); 0 before the first note. */
inline float envelopeAt(const EnvGates& g, const EnvParams& p, int64_t pos, double rate) {
    const size_t n = g.start.size(); if (n == 0 || pos < g.start[0]) return 0.f;
    const size_t i = (size_t)(std::upper_bound(g.start.begin(), g.start.end(), pos) - g.start.begin()) - 1;
    if (g.maxEnd[i] > pos) return envHeld(p, (double)(pos - g.start[i]) / rate);              // a note is sounding: time since the latest trigger
    const int64_t r = g.maxEnd[i];                                                              // the last note ended at r
    const size_t j = (size_t)(std::upper_bound(g.start.begin(), g.start.end(), r - 1) - g.start.begin()) - 1;   // the latest trigger before r
    const float level = envHeld(p, (double)(r - g.start[j]) / rate);
    const double since = (double)(pos - r) / rate;
    if (p.release <= 1e-4f) return 0.f;
    return since >= p.release ? 0.f : level * (1.f - (float)(since / p.release));
}

}  // namespace zdsp
