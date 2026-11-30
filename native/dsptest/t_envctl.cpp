#include "../dsp/envctl.h"
#include <cstdio>
using namespace zdsp;
static int fails = 0;
static void check(const char* what, bool ok, double v) { printf("envctl: %-72s %s (%.4f)\n", what, ok ? "ok" : "FAILED", v); if (!ok) fails++; }
static const double R = 48000;
static bool near(float a, float b, float t = 0.01f) { return std::fabs(a - b) < t; }
int main() {
    EnvGates g; g.add((int64_t)(1.0 * R), (int64_t)(3.0 * R)); g.finish();    // one note from 1 s to 3 s
    EnvParams p; p.attack = 0.2f; p.hold = 0.1f; p.decay = 0.4f; p.sustain = 0.5f; p.release = 0.5f;
    auto at = [&](double s) { return envelopeAt(g, p, (int64_t)(s * R), R); };
    check("silent before the note", at(0.5) == 0.f && at(0.999) == 0.f, at(0.5));
    check("attack: half way up after 0.1 s, full at 0.2 s", near(at(1.1), 0.5f) && near(at(1.2), 1.f), at(1.1));
    check("hold: stays at 1 until 0.3 s", near(at(1.25), 1.f) && near(at(1.299), 1.f, 0.02f), at(1.25));
    check("decay: from 1 to the sustain level 0.5 over 0.4 s (0.75 half way)", near(at(1.5), 0.75f) && near(at(1.7), 0.5f), at(1.5));
    check("sustain: 0.5 until the note ends", near(at(2.0), 0.5f) && near(at(2.99), 0.5f), at(2.0));
    check("release: 0.5 falls to 0 over 0.5 s (0.25 half way), 0 after", near(at(3.25), 0.25f) && at(3.5) == 0.f && at(4.0) == 0.f, at(3.25));
    // a note that ends during the attack releases from the level it reached
    EnvGates g2; g2.add((int64_t)(1.0 * R), (int64_t)(1.1 * R)); g2.finish();
    check("a short note releases from the level it had reached (0.5 at 0.1 s: 0.25 at 0.25 s later)", near(envelopeAt(g2, p, (int64_t)(1.35 * R), R), 0.25f), envelopeAt(g2, p, (int64_t)(1.35 * R), R));
    // two notes: the second retriggers
    EnvGates g3; g3.add((int64_t)(1.0 * R), (int64_t)(2.0 * R)); g3.add((int64_t)(3.0 * R), (int64_t)(4.0 * R)); g3.finish();
    check("a second note triggers again from 0 after the release", near(envelopeAt(g3, p, (int64_t)(3.1 * R), R), 0.5f) && envelopeAt(g3, p, (int64_t)(2.8 * R), R) == 0.f, envelopeAt(g3, p, (int64_t)(3.1 * R), R));
    // overlapping notes: the gate stays open until the last one ends
    EnvGates g4; g4.add((int64_t)(1.0 * R), (int64_t)(2.0 * R)); g4.add((int64_t)(1.5 * R), (int64_t)(3.0 * R)); g4.finish();
    check("overlapping notes: still held at 2.5 s (the second is still down), retriggered at 1.5 s", near(envelopeAt(g4, p, (int64_t)(2.5 * R), R), 0.5f) && near(envelopeAt(g4, p, (int64_t)(1.6 * R), R), 0.5f), envelopeAt(g4, p, (int64_t)(2.5 * R), R));
    // unsorted input gets sorted
    EnvGates g5; g5.add((int64_t)(3.0 * R), (int64_t)(4.0 * R)); g5.add((int64_t)(1.0 * R), (int64_t)(2.0 * R)); g5.finish();
    check("gates given out of order are sorted", near(envelopeAt(g5, p, (int64_t)(1.5 * R), R), 0.75f) && near(envelopeAt(g5, p, (int64_t)(3.5 * R), R), 0.75f), envelopeAt(g5, p, (int64_t)(1.5 * R), R));
    EnvGates none; none.finish(); check("no notes at all: always 0", envelopeAt(none, p, 1000, R) == 0.f, 0);
    EnvParams z; z.attack = 0.f; z.decay = 0.f; z.sustain = 1.f; z.release = 0.f;
    check("zero times: a gate (1 while the note is down, 0 after), no division by zero", envelopeAt(g, z, (int64_t)(1.0 * R), R) == 1.f && envelopeAt(g, z, (int64_t)(2.9 * R), R) == 1.f && envelopeAt(g, z, (int64_t)(3.0 * R), R) == 0.f, 0);
    return fails ? 1 : 0;
}
