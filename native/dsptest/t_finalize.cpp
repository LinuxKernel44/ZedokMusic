#include "../dsp/finalize.h"
#include <cstdio>
#include <random>
using namespace zdsp;
static int fails = 0;
#define CHECK(c, ...) do { if (!(c)) { fails++; printf("FAIL line %d: ", __LINE__); printf(__VA_ARGS__); printf("\n"); } } while (0)
static std::vector<float> noise(int frames, float amp, unsigned seed, double sr = 48000) {
    std::mt19937 g(seed); std::normal_distribution<float> n(0.f, 1.f); std::vector<float> v(frames * 2); float lp = 0;
    for (int i = 0; i < frames; i++) { lp = 0.9f * lp + 0.1f * n(g); v[i * 2] = amp * 3.f * lp + 0.3f * amp * std::sin(i * 0.02f); v[i * 2 + 1] = v[i * 2] * 0.9f; }
    (void)sr; return v;
}
// amplitude of a frequency in a mono signal (single-bin DFT)
static double bin(const std::vector<double>& x, double f, double sr) {
    double re = 0, im = 0; for (size_t i = 0; i < x.size(); i++) { re += x[i] * std::cos(2 * M_PI * f * i / sr); im += x[i] * std::sin(2 * M_PI * f * i / sr); } return 2.0 * std::sqrt(re * re + im * im) / x.size();
}
int main() {
    const double sr = 48000; const double full = 32767.0;
    // 1. a tone of 0.3 LSB: without dither the rounding erases it, with dither it is still there on average
    {
        const int N = 48000; std::vector<float> in(N * 2); for (int i = 0; i < N; i++) { float v = (float)(0.3 / full * std::sin(2 * M_PI * 1000.0 * i / sr)); in[i * 2] = in[i * 2 + 1] = v; }
        for (int mode = 0; mode < 3; mode++) {
            auto o = in; quantize(o, 16, (Dither)mode); std::vector<double> l(N); for (int i = 0; i < N; i++) l[i] = o[i * 2] * full;
            const double a = bin(l, 1000.0, sr) ; printf("tone 0.3 LSB, mode %d: recovered amplitude %.3f LSB\n", mode, a);
            if (mode == 0) CHECK(a < 0.01, "undithered should lose the tone (%.3f)", a); else CHECK(a > 0.24 && a < 0.36, "dithered tone amplitude %.3f", a);
            for (int i = 0; i < N * 2; i++) { const double q = o[i] * full; CHECK(std::fabs(q - std::nearbyint(q)) < 1e-3, "not on the grid at %d", i); if (std::fabs(q - std::nearbyint(q)) >= 1e-3) break; }
        }
    }
    // 2. noise shaping: less noise in the middle and low frequencies than plain TPDF, more at the top
    {
        const int N = 96000; std::vector<float> in(N * 2, 0.f); for (int i = 0; i < N; i++) in[i * 2] = in[i * 2 + 1] = (float)(0.1 * std::sin(2 * M_PI * 440.0 * i / sr) / 1.0);
        auto err = [&](Dither m, double f0, double f1) { auto o = in; quantize(o, 16, m); std::vector<double> e(N); for (int i = 0; i < N; i++) e[i] = (o[i * 2] - in[i * 2]) * full;
            double t = 0; int k = 0; for (double f = f0; f < f1; f += 311.0, k++) t += std::pow(bin(e, f, sr), 2); return 10 * std::log10(t / k + 1e-30); };
        const double lowT = err(Dither::Tpdf, 1000, 4000), lowS = err(Dither::Shaped, 1000, 4000), hiT = err(Dither::Tpdf, 18000, 23000), hiS = err(Dither::Shaped, 18000, 23000);
        printf("noise 1-4 kHz: tpdf %.1f dB, shaped %.1f dB; 18-23 kHz: tpdf %.1f dB, shaped %.1f dB\n", lowT, lowS, hiT, hiS);
        CHECK(lowS < lowT - 6.0, "shaping should lower the 1-4 kHz noise by at least 6 dB"); CHECK(hiS > hiT + 3.0, "shaping should raise the top noise");
    }
    // 3. determinism and range
    { auto a = noise(5000, 0.5f, 1), b = a; quantize(a, 16, Dither::Tpdf, 7); quantize(b, 16, Dither::Tpdf, 7); CHECK(a == b, "same seed, same result");
      auto c = noise(5000, 2.0f, 2); quantize(c, 16, Dither::Shaped); for (float x : c) CHECK(x >= -1.f && x <= 1.f, "out of range"); 
      std::vector<float> nan = {NAN, 0.5f, INFINITY, -INFINITY}; quantize(nan, 16, Dither::Tpdf); for (float x : nan) CHECK(x == x && std::fabs(x) <= 1.f, "nan/inf not tamed"); }
    // 4. peak normalization
    { auto v = noise(48000 * 3, 0.1f, 3); auto r = normalizePeak(v, sr, -1.f); float pk = 0; for (float x : v) pk = std::max(pk, std::fabs(x));
      printf("peak norm: gain %.2f dB, peak %.3f dBFS\n", r.gainDb, 20 * std::log10(pk)); CHECK(r.applied && std::fabs(20 * std::log10(pk) + 1.f) < 0.01, "peak at -1 dBFS"); }
    // 5. loudness normalization: reaches the target, and stops at the true-peak ceiling when the material is peaky
    { auto v = noise(48000 * 10, 0.05f, 4); auto r = normalizeLoudness(v, sr, -14.f, -1.f); LoudnessMeter m; m.prepare(sr); m.process(v.data(), (int)v.size() / 2);
      printf("loudness norm: before %.2f LUFS, gain %.2f dB, after %.2f LUFS (limited %d), TP %.2f\n", r.lufsBefore, r.gainDb, m.integrated(), r.limitedByPeak, m.truePeakDb());
      CHECK(r.applied && !r.limitedByPeak && std::fabs(m.integrated() + 14.f) < 0.1f, "loudness target reached (%.2f)", m.integrated());
      auto p = noise(48000 * 10, 0.05f, 5); for (int i = 0; i < 10; i++) { p[(i * 48000 + 100) * 2] = 0.9f; }   // sparse loud clicks: a high peak for little loudness
      auto r2 = normalizeLoudness(p, sr, -10.f, -1.f); LoudnessMeter m2; m2.prepare(sr); m2.process(p.data(), (int)p.size() / 2);
      printf("peaky: before %.2f LUFS, gain %.2f dB, after %.2f LUFS (limited %d), TP %.2f\n", r2.lufsBefore, r2.gainDb, m2.integrated(), r2.limitedByPeak, m2.truePeakDb());
      CHECK(r2.limitedByPeak && m2.truePeakDb() <= -0.95f && m2.truePeakDb() >= -1.2f, "true peak held at the ceiling (%.2f)", m2.truePeakDb()); }
    // 6. silence and tiny inputs are left alone
    { std::vector<float> z(48000 * 2, 0.f); CHECK(!normalizePeak(z, sr, -1.f).applied && !normalizeLoudness(z, sr, -14.f, -1.f).applied, "silence untouched");
      std::vector<float> s(100 * 2, 0.1f); CHECK(!normalizeLoudness(s, sr, -14.f, -1.f).applied, "too short to measure: untouched"); std::vector<float> e; CHECK(!normalizeLoudness(e, sr, -14.f, -1.f).applied, "empty"); quantize(e, 16, Dither::Tpdf); }
    printf(fails ? "t_finalize: %d FAILED\n" : "t_finalize: all ok\n", fails); return fails != 0;
}
