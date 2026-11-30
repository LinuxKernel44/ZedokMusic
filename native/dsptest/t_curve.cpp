#include "../dsp/curve.h"
#include <cstdio>
using namespace zdsp;
static int fails = 0;
static void check(const char* what, bool ok, double v) { printf("curve: %-70s %s (%.4f)\n", what, ok ? "ok" : "FAILED", v); if (!ok) fails++; }
int main() {
    for (int s = 0; s <= 6; s++) for (float tn : {-1.f, -0.4f, 0.f, 0.5f, 1.f}) {
        if (s == kCurveStep) continue;
        const float a = segmentCurve(s, tn, 0.f), b = segmentCurve(s, tn, 1.f); bool mono = true; float prev = -1.f;
        for (int i = 0; i <= 100; i++) { const float v = segmentCurve(s, tn, i / 100.f); if (v < prev - 1e-6f || v < -1e-6f || v > 1.f + 1e-6f) mono = false; prev = v; }
        char t[100]; snprintf(t, sizeof t, "shape %d tension %+.1f: goes 0 -> 1, monotonic, inside 0..1", s, tn); check(t, std::fabs(a) < 1e-6f && std::fabs(b - 1.f) < 1e-6f && mono, b);
    }
    check("line: halfway is half", std::fabs(segmentCurve(kCurveLine, 0.f, 0.5f) - 0.5f) < 1e-6f, segmentCurve(kCurveLine, 0.f, 0.5f));
    check("step: holds the first value until the end", segmentCurve(kCurveStep, 0.f, 0.99f) == 0.f, 0);
    check("smooth: halfway is half, slow at both ends", std::fabs(segmentCurve(kCurveSmooth, 0.f, 0.5f) - 0.5f) < 1e-6f && segmentCurve(kCurveSmooth, 0.f, 0.1f) < 0.05f, segmentCurve(kCurveSmooth, 0.f, 0.1f));
    check("positive tension on a line: below the straight line at the middle (slow start)", segmentCurve(kCurveLine, 0.6f, 0.5f) < 0.3f, segmentCurve(kCurveLine, 0.6f, 0.5f));
    check("negative tension: above it (fast start)", segmentCurve(kCurveLine, -0.6f, 0.5f) > 0.7f, segmentCurve(kCurveLine, -0.6f, 0.5f));
    check("tension 1 on a line: t^8", std::fabs(segmentCurve(kCurveLine, 1.f, 0.5f) - std::pow(0.5f, 8.f)) < 1e-6f, segmentCurve(kCurveLine, 1.f, 0.5f));
    check("slow starts slowly, fast starts quickly", segmentCurve(kCurveSlow, 0.f, 0.3f) < 0.3f && segmentCurve(kCurveFast, 0.f, 0.3f) > 0.3f, segmentCurve(kCurveFast, 0.f, 0.3f));
    check("slow and fast mirror each other", std::fabs(segmentCurve(kCurveSlow, 0.f, 0.3f) - (1.f - segmentCurve(kCurveFast, 0.f, 0.7f))) < 1e-6f, 0);
    check("sine: halfway is half, a half cosine (0.0245 at t = 0.1)", std::fabs(segmentCurve(kCurveSine, 0.f, 0.5f) - 0.5f) < 1e-6f && std::fabs(segmentCurve(kCurveSine, 0.f, 0.1f) - 0.02447f) < 1e-4f, segmentCurve(kCurveSine, 0.f, 0.1f));
    check("double: passes through the middle, symmetric (f(t) + f(1 - t) = 1)", std::fabs(segmentCurve(kCurveDouble, 0.7f, 0.5f) - 0.5f) < 1e-6f && std::fabs(segmentCurve(kCurveDouble, 0.7f, 0.2f) + segmentCurve(kCurveDouble, 0.7f, 0.8f) - 1.f) < 1e-6f, 0);
    for (int s = 0; s <= 6; s++) for (float tn : {-1.f, -0.2f, 0.f, 0.4f, 1.f}) { const uint8_t b = curveByte(s, tn); if (curveShape(b) != s || std::fabs(curveTension(b) - std::round(tn * 15.f) / 15.f) > 1e-6f) { check("byte round trip", false, s); } }
    check("a plain old shape byte (0, 1, 2) means no tension", curveTension(2) == 0.f && curveShape(2) == 2, 0);
    return fails ? 1 : 0;
}
