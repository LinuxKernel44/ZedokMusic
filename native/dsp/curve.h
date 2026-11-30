// Shape of one automation segment between two points: t in 0..1 -> position in 0..1 (the value goes from the first point to the second along it).
#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>

namespace zdsp {

enum CurveShape { kCurveLine = 0, kCurveStep = 1, kCurveSmooth = 2, kCurveSlow = 3, kCurveFast = 4, kCurveSine = 5, kCurveDouble = 6 };

/** Byte of a point: bits 0..2 the shape, bits 3..7 the tension (0 = none, 1..31 = -15..15 over 15, i.e. -1..1). */
inline int curveShape(uint8_t b) { return b & 7; }
inline float curveTension(uint8_t b) { const int f = b >> 3; return f == 0 ? 0.f : (float)(f - 16) / 15.f; }
inline uint8_t curveByte(int shape, float tension) { const int q = (int)std::lround(std::clamp(tension, -1.f, 1.f) * 15.f); return (uint8_t)((q == 0 ? 0 : (q + 16) << 3) | (shape & 7)); }

/** Tension bends the segment: above 0 it starts slowly and ends fast, below 0 the other way round (exponent 2^(3 * tension): from 1/8 to 8). Smooth, Slow, Fast, Sine and Double use it too, around their own shape. */
inline float segmentCurve(int shape, float tension, float t) {
    t = std::clamp(t, 0.f, 1.f);
    const float g = std::exp2(3.f * std::clamp(tension, -1.f, 1.f));
    switch (shape) {
        case kCurveStep: return 0.f;
        case kCurveSmooth: { const float s = t * t * (3.f - 2.f * t); return tension == 0.f ? s : std::pow(s, g); }
        case kCurveSlow: return std::pow(t, 2.f * g);                 // ease in
        case kCurveFast: return 1.f - std::pow(1.f - t, 2.f * g);     // ease out
        case kCurveSine: { const float s = 0.5f - 0.5f * std::cos((float)M_PI * t); return tension == 0.f ? s : std::pow(s, g); }
        case kCurveDouble: return t < 0.5f ? 0.5f * std::pow(2.f * t, g) : 1.f - 0.5f * std::pow(2.f * (1.f - t), g);   // two bends, meeting in the middle
        default: return tension == 0.f ? t : std::pow(t, g);
    }
}

}  // namespace zdsp
