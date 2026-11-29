// Offline checks of zedok::stretch (SoundTouch): length, pitch and level on a sine, for every profile.
#include "../../app/src/main/cpp/stretch.h"
#include <cmath>
#include <cstdio>
static int fails = 0;
static void check(const char* what, bool ok, double v) { printf("stretch: %-66s %s (%.3f)\n", what, ok ? "ok" : "FAILED", v); if (!ok) fails++; }
static double hz(const std::vector<float>& o, int ch, int rate, size_t from, size_t to) { int c = 0; for (size_t i = from + 1; i < to; i++) if (o[(i - 1) * ch] < 0.f && o[i * ch] >= 0.f) c++; return c / ((to - from) / (double)rate); }
static double rms(const std::vector<float>& o, int ch, size_t from, size_t to) { double s = 0; for (size_t i = from; i < to; i++) s += (double)o[i * ch] * o[i * ch]; return std::sqrt(s / (to - from)); }
int main() {
    const int R = 48000, N = 2 * R, ch = 2;
    std::vector<float> in(N * ch); for (int i = 0; i < N; i++) in[2 * i] = in[2 * i + 1] = 0.5f * (float)std::sin(2 * M_PI * 440.0 * i / R);
    const char* names[] = {"music", "rhythmic", "tonal", "voice"};
    for (int p = 0; p < 4; p++) {
        char t[96];
        auto a = zedok::stretch(in.data(), N, ch, R, 2.0, 0.0, p);
        snprintf(t, sizeof t, "%s: tempo 2 halves the length", names[p]); check(t, a.size() == (size_t)(N / 2) * ch, (double)a.size() / ch);
        snprintf(t, sizeof t, "%s: ... and keeps 440 Hz", names[p]); double f = hz(a, ch, R, R / 8, R / 2); check(t, std::fabs(f - 440) < 6, f);
        snprintf(t, sizeof t, "%s: ... and the level (rms 0.354 +-10%%)", names[p]); double r = rms(a, ch, R / 8, R / 2); check(t, std::fabs(r - 0.3535) < 0.035, r);
        auto b = zedok::stretch(in.data(), N, ch, R, 0.5, 0.0, p);
        snprintf(t, sizeof t, "%s: tempo 0.5 doubles the length, 440 Hz", names[p]); f = hz(b, ch, R, R / 4, R); check(t, b.size() == (size_t)(N * 2) * ch && std::fabs(f - 440) < 6, f);
        auto c = zedok::stretch(in.data(), N, ch, R, 1.0, 12.0, p);
        snprintf(t, sizeof t, "%s: +12 semitones: same length, 880 Hz", names[p]); f = hz(c, ch, R, R / 4, R); check(t, c.size() == (size_t)N * ch && std::fabs(f - 880) < 12, f);
        auto d = zedok::stretch(in.data(), N, ch, R, 1.25, -5.0, p);
        snprintf(t, sizeof t, "%s: tempo 1.25 and -5 semitones: 329.6 Hz, length / 1.25", names[p]); f = hz(d, ch, R, R / 8, R / 2); check(t, std::fabs(f - 329.63) < 6 && d.size() == (size_t)std::lround(N / 1.25) * ch, f);
    }
    return fails ? 1 : 0;
}
