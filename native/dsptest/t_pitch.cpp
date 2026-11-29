// Offline checks of zdsp::yinTrack and zdsp::psola on synthetic voiced signals.
#include "../dsp/pitch.h"
#include <cstdio>
#include <random>
using namespace zdsp;
static int fails = 0;
static void check(const char* what, bool ok, double v) { printf("pitch: %-72s %s (%.3f)\n", what, ok ? "ok" : "FAILED", v); if (!ok) fails++; }
static const int R = 48000;
// a "vowel": harmonics of f0 shaped by two fixed formants (700 Hz and 1200 Hz)
static std::vector<float> vowel(double secs, const std::vector<std::pair<double, double>>& f0s /* time -> Hz */, double amp = 0.3) {
    const int n = (int)(secs * R); std::vector<float> x(n); double ph = 0;
    for (int i = 0; i < n; i++) {
        double t = (double)i / R, f = f0s.back().second; for (size_t k = 1; k < f0s.size(); k++) if (t < f0s[k].first) { const double u = (t - f0s[k - 1].first) / (f0s[k].first - f0s[k - 1].first); f = f0s[k - 1].second + (f0s[k].second - f0s[k - 1].second) * u; break; }
        ph += 2 * M_PI * f / R; double s = 0;
        for (int h = 1; h * f < 5000; h++) { const double hz = h * f; s += std::sin(h * ph) * (std::exp(-std::pow((hz - 700) / 220, 2)) + 0.6 * std::exp(-std::pow((hz - 1200) / 260, 2)) + 0.02) / h * 3.0; }
        x[i] = (float)(amp * s);
    }
    return x;
}
static double median(std::vector<float> v) { std::sort(v.begin(), v.end()); return v.empty() ? 0 : v[v.size() / 2]; }
static double hz(const std::vector<float>& o, int a, int b) { std::vector<float> seg(o.begin() + a, o.begin() + b); auto t = yinTrack(seg.data(), (int)seg.size(), R); std::vector<float> v; for (size_t i = 4; i + 4 < t.f0.size(); i++) v.push_back(t.f0[i]); return median(v); }
// the strength of the harmonic content near a frequency, to find the formant peak after shifting: energy in [lo, hi] Hz by a naive DFT of a stretch
static double band(const std::vector<float>& x, int a, int len, double lo, double hi) { double e = 0; for (double f = lo; f <= hi; f += 25) { double re = 0, im = 0; for (int i = 0; i < len; i++) { const double w = 0.5 - 0.5 * std::cos(2 * M_PI * i / len); re += w * x[a + i] * std::cos(2 * M_PI * f * i / R); im += w * x[a + i] * std::sin(2 * M_PI * f * i / R); } e += re * re + im * im; } return e; }
int main() {
    { auto x = vowel(2.0, {{0, 220}}); auto tr = yinTrack(x.data(), (int)x.size(), R);
      std::vector<float> v; for (size_t i = 20; i + 20 < tr.f0.size(); i++) v.push_back(tr.f0[i]); const double m = median(v); int unv = 0; for (float f : v) if (f <= 0) unv++;
      check("YIN: a steady 220 Hz vowel is tracked within 2 cents", std::fabs(1200 * std::log2(m / 220.0)) < 2.0, m); check("YIN: ... voiced in every analysed frame", unv == 0, unv); }
    { std::vector<float> x(R * 2); std::mt19937 g(1); std::uniform_real_distribution<float> u(-0.3f, 0.3f); for (auto& s : x) s = u(g); auto tr = yinTrack(x.data(), (int)x.size(), R);
      int voiced = 0; for (float f : tr.f0) if (f > 0) voiced++; check("YIN: white noise is mostly unvoiced (< 10% of frames)", voiced < (int)tr.f0.size() / 10, voiced); }
    { std::vector<float> x(R * 2, 0.f); auto tr = yinTrack(x.data(), (int)x.size(), R); int voiced = 0; for (float f : tr.f0) if (f > 0) voiced++; check("YIN: silence is unvoiced", voiced == 0, voiced); }
    { auto x = vowel(2.0, {{0, 110}, {2, 110}}); auto tr = yinTrack(x.data(), (int)x.size(), R); std::vector<float> v; for (size_t i = 20; i + 20 < tr.f0.size(); i++) v.push_back(tr.f0[i]);
      check("YIN: a low 110 Hz voice (no octave error)", std::fabs(1200 * std::log2(median(v) / 110.0)) < 3.0, median(v)); }
    { auto x = vowel(2.0, {{0, 200}, {2, 300}}); auto tr = yinTrack(x.data(), (int)x.size(), R);
      const double a = tr.f0[(int)(0.5 * R / tr.hop)], b = tr.f0[(int)(1.5 * R / tr.hop)]; check("YIN: follows a glide (0.5 s: 225 Hz, 1.5 s: 275 Hz, within 2%)", std::fabs(a / 225 - 1) < 0.02 && std::fabs(b / 275 - 1) < 0.02, a); }
    // PSOLA
    auto x = vowel(2.0, {{0, 200}, {2, 200}}); auto tr = yinTrack(x.data(), (int)x.size(), R); const std::vector<const float*> in = {x.data()}; const int N = (int)x.size();
    { std::vector<float> one(tr.f0.size(), 1.0003f); auto o = zdsp::psola(in, N, R, tr, one); double e1 = 0, e2 = 0; for (int i = 8000; i < N - 8000; i++) { e1 += (double)x[i] * x[i]; e2 += (double)o[0][i] * o[0][i]; }
      const double db = 10 * std::log10(e2 / e1), f = hz(o[0], R / 2, R * 3 / 2);
      check("PSOLA: ratio ~1 keeps level (within 1 dB) and pitch (within 0.3%)", std::fabs(db) < 1.0 && std::fabs(f / 200 - 1) < 0.003, db); }
    for (double semis : {2.0, 5.0, -3.0, -7.0}) {
        std::vector<float> r(tr.f0.size(), (float)std::pow(2.0, semis / 12)); auto o = zdsp::psola(in, N, R, tr, r); char t[100];
        const double want = 200 * std::pow(2.0, semis / 12), got = hz(o[0], R / 2, R * 3 / 2);
        snprintf(t, sizeof t, "PSOLA: %+.0f semitones: pitch %.1f Hz (within 1%%), length unchanged", semis, want); check(t, std::fabs(got / want - 1) < 0.01 && (int)o[0].size() == N, got);
        const double e1 = band(x, R / 2, 4096, 500, 900), e2 = band(x, R / 2, 4096, 1000, 1400), o1 = band(o[0], R / 2, 4096, 500, 900), o2 = band(o[0], R / 2, 4096, 1000, 1400);
        snprintf(t, sizeof t, "PSOLA: %+.0f semitones keeps the formants (700 / 1200 Hz band ratio within 4 dB)", semis); check(t, std::fabs(10 * std::log10((o1 / o2) / (e1 / e2))) < 4.0, 10 * std::log10((o1 / o2) / (e1 / e2)));
    }
    { std::vector<float> r(tr.f0.size(), 1.f); for (size_t i = 0; i < r.size(); i++) { const double t = (double)i * tr.hop / R; r[i] = (float)std::pow(2.0, (t < 1.0 ? 0.0 : 2.0) / 12); }   // a step at 1 s
      auto o = zdsp::psola(in, N, R, tr, r); check("PSOLA: a pitch step: 200 Hz before, 224.5 Hz after", std::fabs(hz(o[0], R / 4, R * 3 / 4) / 200 - 1) < 0.01 && std::fabs(hz(o[0], R * 5 / 4, R * 7 / 4) / 224.5 - 1) < 0.01, hz(o[0], R * 5 / 4, R * 7 / 4)); }
    { std::vector<float> st(2 * R / 2, 0.f), z(R / 2, 0.f); std::vector<float> a(R / 2), b(R / 2); for (int i = 0; i < R / 2; i++) { a[i] = (float)(0.3 * std::sin(2 * M_PI * 220.0 * i / R)); b[i] = a[i] * 0.5f; }
      auto t2 = yinTrack(a.data(), R / 2, R); std::vector<float> r(t2.f0.size(), 1.2f); auto o = zdsp::psola({a.data(), b.data()}, R / 2, R, t2, r);
      double ra = 0, rb = 0; for (int i = 6000; i < R / 2 - 6000; i++) { ra += o[0][i] * o[0][i]; rb += o[1][i] * o[1][i]; } check("PSOLA: stereo keeps the balance between channels (right = half of left)", std::fabs(std::sqrt(rb / ra) - 0.5) < 0.03, std::sqrt(rb / ra)); }
    return fails ? 1 : 0;
}
