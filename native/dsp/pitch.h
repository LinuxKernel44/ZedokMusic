// Monophonic pitch tracking (YIN) and pitch-synchronous re-synthesis (TD-PSOLA) for pitch correction of voices and solo instruments.
// PSOLA moves the pitch by re-spacing the glottal / string periods of the signal itself, so the spectral envelope (the formants) stays where it was.
#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

namespace zdsp {

struct PitchTrack {
    int hop = 240;            // frames of the original audio between two analysis points
    std::vector<float> f0;    // Hz at sample i * hop, 0 = unvoiced / silent
};

/** YIN pitch tracking of a mono signal. fmin / fmax bound the search (Hz). */
inline PitchTrack yinTrack(const float* x, int n, int rate, float fmin = 70.f, float fmax = 1000.f, float thr = 0.15f) {
    PitchTrack tr; tr.hop = std::max(1, rate / 200);
    const int D = 2;                                   // decimation: the search runs at half the rate
    const int m = n / D; if (m < 2048) return tr;
    std::vector<float> y(m);
    for (int i = 0; i < m; i++) { const int j = i * D; auto at = [&](int k) { return x[std::min(std::max(k, 0), n - 1)]; }; y[i] = 0.125f * at(j - 1) + 0.375f * at(j) + 0.375f * at(j + 1) + 0.125f * at(j + 2); }
    const int dr = rate / D, W = 1024;
    const int tmin = std::max(2, (int)(dr / fmax)), tmax = std::min(W - 2, (int)(dr / fmin));
    const int frames = n / tr.hop + 1; tr.f0.assign(frames, 0.f);
    std::vector<float> d(tmax + 2), cm(tmax + 2);
    for (int f = 0; f < frames; f++) {
        const int centre = f * tr.hop / D, a = centre - W / 2;
        if (a < 0 || a + W + tmax + 2 > m) continue;
        double e = 0; for (int j = 0; j < W; j++) e += (double)y[a + j] * y[a + j];
        if (std::sqrt(e / W) < 0.0015) continue;       // below about -56 dBFS: silence
        for (int t = 1; t <= tmax + 1; t++) { double s = 0; const float* p = &y[a]; const float* q = &y[a + t]; for (int j = 0; j < W; j++) { const float v = p[j] - q[j]; s += (double)v * v; } d[t] = (float)s; }
        double run = 0; cm[0] = 1.f;
        for (int t = 1; t <= tmax + 1; t++) { run += d[t]; cm[t] = run > 0 ? (float)(d[t] * t / run) : 1.f; }
        int best = -1;
        for (int t = tmin; t <= tmax; t++) if (cm[t] < thr) { while (t + 1 <= tmax && cm[t + 1] < cm[t]) t++; best = t; break; }
        if (best < 0) { int g = tmin; for (int t = tmin; t <= tmax; t++) if (cm[t] < cm[g]) g = t; if (cm[g] < 0.30f) best = g; }
        if (best < 0) continue;
        double tau = best;                              // parabolic interpolation around the minimum
        if (best > tmin && best < tmax) { const double s0 = cm[best - 1], s1 = cm[best], s2 = cm[best + 1], den = s0 - 2 * s1 + s2; if (std::fabs(den) > 1e-9) tau = best + 0.5 * (s0 - s2) / den; }
        tr.f0[f] = (float)(dr / tau);
    }
    // an isolated frame whose pitch jumps by an octave or more from both neighbours is an analysis error: drop it
    for (int f = 1; f + 1 < frames; f++) if (tr.f0[f] > 0 && tr.f0[f - 1] > 0 && tr.f0[f + 1] > 0) {
        const float r1 = tr.f0[f] / tr.f0[f - 1], r2 = tr.f0[f] / tr.f0[f + 1];
        if ((r1 > 1.7f || r1 < 0.59f) && (r2 > 1.7f || r2 < 0.59f)) tr.f0[f] = 0.5f * (tr.f0[f - 1] + tr.f0[f + 1]);
    }
    // the first / last frame of a voiced run whose pitch jumps by more than a third from its neighbour is the analysis stumbling on the edge of the sound: drop it (repeatedly)
    for (int f = 0; f < frames; f++) {
        if (tr.f0[f] <= 0.f) continue;
        int e = f; while (e + 1 < frames && tr.f0[e + 1] > 0.f) e++;
        while (e > f && (tr.f0[e] / tr.f0[e - 1] > 1.26f || tr.f0[e] / tr.f0[e - 1] < 0.79f)) tr.f0[e--] = 0.f;
        while (f < e && (tr.f0[f] / tr.f0[f + 1] > 1.26f || tr.f0[f] / tr.f0[f + 1] < 0.79f)) tr.f0[f++] = 0.f;
        if (e - f < 2) for (int k = f; k <= e; k++) tr.f0[k] = 0.f;   // two frames or fewer (10 ms) are not a pitch
        f = e;
    }
    return tr;
}

namespace detail {
inline float f0At(const PitchTrack& tr, double s) {   // linear interpolation between analysis points (0 if either side is unvoiced)
    const double p = s / tr.hop; const int i = (int)std::floor(p); if (i < 0 || i + 1 >= (int)tr.f0.size()) return 0.f;
    const float a = tr.f0[i], b = tr.f0[i + 1]; if (a <= 0.f || b <= 0.f) return 0.f; const float u = (float)(p - i); return a + (b - a) * u;
}
inline float ratioAt(const std::vector<float>& r, int hop, double s) {
    if (r.empty()) return 1.f; const double p = s / hop; int i = (int)std::floor(p); if (i < 0) return r.front(); if (i + 1 >= (int)r.size()) return r.back();
    const float u = (float)(p - i); return r[i] + (r[i + 1] - r[i]) * u;
}
}

/**
 * TD-PSOLA. [in] has [nch] channels (separate arrays) of [n] frames; the analysis uses channel 0 summed with the others. [ratio] has one value per analysis point
 * (f0 target / f0 original; 1 = unchanged). Voiced parts are rebuilt period by period at the new spacing; everything else is copied. The length never changes.
 */
inline std::vector<std::vector<float>> psola(const std::vector<const float*>& in, int n, int rate, const PitchTrack& tr, const std::vector<float>& ratio) {
    const int nch = (int)in.size();
    std::vector<std::vector<float>> out(nch); for (int c = 0; c < nch; c++) out[c].assign(in[c], in[c] + n);
    std::vector<float> mono(n); for (int i = 0; i < n; i++) { float s = 0; for (int c = 0; c < nch; c++) s += in[c][i]; mono[i] = s / nch; }
    const int hop = tr.hop, nf = (int)tr.f0.size();
    int f = 0;
    while (f < nf) {
        if (tr.f0[f] <= 0.f) { f++; continue; }
        int e = f; while (e + 1 < nf && tr.f0[e + 1] > 0.f) e++;                // voiced run [f, e]
        const int s0 = f * hop, s1 = std::min(n - 1, e * hop);
        bool changed = false; for (int k = f; k <= e && k < (int)ratio.size(); k++) if (std::fabs(ratio[k] - 1.f) > 1e-4f) { changed = true; break; }
        if (changed && s1 - s0 > 4 * hop) {
            // analysis marks: positive peaks one period apart
            std::vector<int> mk; { const float T0 = rate / detail::f0At(tr, s0 + 1.0); int a = s0, b = std::min(s1, s0 + (int)T0); int p = a; for (int i = a; i <= b; i++) if (mono[i] > mono[p]) p = i; mk.push_back(p); }
            while (true) {
                const float fz = detail::f0At(tr, mk.back()); if (fz <= 0.f) break; const float T = rate / fz;
                const int pred = mk.back() + (int)std::lround(T); if (pred > s1) break;
                const int r = std::max(1, (int)(T * 0.2f)); int p = std::max(pred - r, mk.back() + 1); const int q = std::min(pred + r, n - 1);
                for (int i = p; i <= q; i++) if (mono[i] > mono[p]) p = i;
                mk.push_back(p);
            }
            if (mk.size() >= 3) {
                std::vector<std::vector<float>> acc(nch, std::vector<float>(s1 - s0 + 1, 0.f)); std::vector<float> wsum(s1 - s0 + 1, 0.f);
                double ts = mk.front(); size_t k = 0;
                while (ts <= s1) {
                    while (k + 1 < mk.size() && std::fabs(mk[k + 1] - ts) <= std::fabs(mk[k] - ts)) k++;
                    const int Tk = (int)std::max<double>(8.0, k + 1 < mk.size() ? mk[k + 1] - mk[k] : mk[k] - mk[k - 1]);
                    for (int j = -Tk; j <= Tk; j++) {
                        const int src = mk[k] + j, dst = (int)std::lround(ts) + j - s0; if (src < 0 || src >= n || dst < 0 || dst > s1 - s0) continue;
                        const float w = 0.5f + 0.5f * std::cos((float)M_PI * j / (Tk + 1)); wsum[dst] += w; for (int c = 0; c < nch; c++) acc[c][dst] += w * in[c][src];
                    }
                    const float fz = detail::f0At(tr, ts); const float rt = detail::ratioAt(ratio, hop, ts); const float Tt = (fz > 0 ? rate / fz : (float)Tk) / std::max(0.25f, std::min(4.f, rt));
                    ts += std::max(8.0f, Tt);
                }
                const int fade = std::min(192, (s1 - s0) / 4);
                for (int i = 0; i <= s1 - s0; i++) {
                    if (wsum[i] < 1e-3f) continue;
                    float g = 1.f; if (i < fade) g = (float)i / fade; else if (s1 - s0 - i < fade) g = (float)(s1 - s0 - i) / fade;   // crossfade with the untouched audio at both ends
                    for (int c = 0; c < nch; c++) out[c][s0 + i] = in[c][s0 + i] * (1.f - g) + acc[c][i] / wsum[i] * g;
                }
            }
        }
        f = e + 1;
    }
    return out;
}

}  // namespace zdsp
