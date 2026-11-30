// Offline "golden" renders of the real audio engine (app/src/main/cpp/engine.cpp, built on a desktop with a stub for Oboe).
// Each scene is built through the same Engine calls the app makes, rendered with Engine::renderMix, and summarised as
// frames / peak / RMS / a checksum of every output sample. A change to the engine that should not change the sound must leave
// the checksums alone (use --strict); changes that should change it update the golden file on purpose.
//
//   engine_golden --print                    print the table
//   engine_golden --check golden/engine.txt [--strict]   compare (peak and RMS within 0.02 dB; with --strict the checksum too)
//   engine_golden --update golden/engine.txt rewrite the golden file
// Every scene is rendered twice in two engines: a scene whose two renders differ is reported as NONDETERMINISTIC.
#include <cmath>
#include <cstdio>
#include <cstring>
#include <functional>
#include <map>
#include <string>
#include <vector>
#include "../../app/src/main/cpp/engine.h"
#include "../dsp/curve.h"
using namespace zedok;

namespace zedok { namespace {
}}
// the encoders are only used by renderEncoded, which the tests never call
namespace zedok {
bool encodeFlac(const std::vector<float>&, int, int, const std::string&) { return false; }
bool encodeMp3(const std::vector<float>&, int, int, const std::string&) { return false; }
}

static AudioData tone(double hz, double secs, double amp, double rightRatio = 1.0, double phase = 0.0) {
    const int n = (int)(secs * kProjectRate); auto v = std::make_shared<std::vector<float>>(n * 2);
    for (int i = 0; i < n; i++) {
        const double env = std::min(1.0, i / 480.0) * std::min(1.0, (n - i) / 480.0);   // short ramps: no clicks
        const double x = amp * env * std::sin(2 * M_PI * hz * i / kProjectRate + phase);
        (*v)[2 * i] = (float)x; (*v)[2 * i + 1] = (float)(x * rightRatio);
    }
    return v;
}
static void notes(Engine& e, int track, std::vector<std::array<double, 4>> list) {   // {pitch, startSec, lenSec, velocity}
    std::vector<Note> ns;
    for (auto& n : list) { Note x; x.pitch = (uint8_t)n[0]; x.start = (int64_t)(n[1] * kProjectRate); x.length = (int64_t)(n[2] * kProjectRate); x.velocity = (uint8_t)n[3]; ns.push_back(x); }
    e.setNotes(track, std::move(ns));
}

struct Scene { const char* name; double secs; std::function<void(Engine&)> build; };
static std::vector<Scene> scenes() {
    std::vector<Scene> s;
    s.push_back({"clips_mix", 3.0, [](Engine& e) {
        int a = e.addTrack(), b = e.addTrack(), c = e.addTrack();
        e.addClip(a, tone(220, 2.5, 0.5), 0, 0, 2.5 * kProjectRate, 1.f);
        e.addClip(b, tone(330, 2.0, 0.4, 0.6), kProjectRate / 2, 0, 2.0 * kProjectRate, 0.7f);
        e.addClip(c, tone(440, 1.0, 0.3, 1.0, 1.0), kProjectRate, 12000, 0.9 * kProjectRate, 1.2f);
        e.setTrackGain(a, 0.8f); e.setTrackPan(a, -0.5f); e.setTrackPan(b, 0.7f); e.setTrackWidth(b, 1.6f); e.setTrackWidth(c, 0.3f);
        e.setMasterGain(0.9f); e.setMasterWidth(1.2f);
    }});
    s.push_back({"mute_solo", 2.0, [](Engine& e) {
        int a = e.addTrack(), b = e.addTrack(), c = e.addTrack();
        e.addClip(a, tone(200, 1.8, 0.4), 0, 0, 1.8 * kProjectRate, 1.f); e.addClip(b, tone(300, 1.8, 0.4), 0, 0, 1.8 * kProjectRate, 1.f); e.addClip(c, tone(500, 1.8, 0.4), 0, 0, 1.8 * kProjectRate, 1.f);
        e.setTrackMute(a, true); e.setTrackSolo(c, true);
    }});
    s.push_back({"hybrid_notes", 3.5, [](Engine& e) {
        int t = e.addTrack(); e.createNativePlugin(t, "hybrid");
        notes(e, t, {{48, 0.0, 1.0, 100}, {52, 0.0, 1.0, 90}, {55, 0.0, 1.0, 95}, {50, 1.5, 1.0, 110}, {57, 1.5, 1.0, 80}, {60, 2.5, 0.5, 120}});
    }});
    s.push_back({"drums_pattern", 3.0, [](Engine& e) {
        int t = e.addTrack(); e.createNativePlugin(t, "drums");
        std::vector<std::array<double, 4>> n; for (int i = 0; i < 8; i++) { n.push_back({36, i * 0.375, 0.1, 110}); if (i % 2) n.push_back({38, i * 0.375, 0.1, 100}); n.push_back({42, i * 0.375 + 0.1875, 0.05, 80}); }
        notes(e, t, n);
    }});
    s.push_back({"automation", 3.0, [](Engine& e) {
        int t = e.addTrack(); e.createNativePlugin(t, "hybrid");
        notes(e, t, {{45, 0.0, 2.8, 100}});
        AutoLane l; l.param = 0; l.frames = {0, kProjectRate, 2 * kProjectRate}; l.values = {0.2f, 0.9f, 0.4f}; l.shapes = {0, 2, 1};
        e.setAutomation(t, {l});
    }});
    s.push_back({"fx_chain", 3.0, [](Engine& e) {
        int a = e.addTrack(); e.addClip(a, tone(261.6, 2.8, 0.5), 0, 0, 2.8 * kProjectRate, 1.f);
        int f1 = e.addFx(a, 0); e.createNativePlugin(f1, "color"); int f2 = e.addFx(a, 1); e.createNativePlugin(f2, "eqcomp");
        int m = e.addFx(0, 0); e.createNativePlugin(m, "space");
    }});
    s.push_back({"bus_group", 3.0, [](Engine& e) {
        int a = e.addTrack(), b = e.addTrack(), c = e.addTrack();
        e.addClip(a, tone(220, 2.5, 0.4), 0, 0, 2.5 * kProjectRate, 1.f); e.addClip(b, tone(330, 2.5, 0.3, 0.7), 0, 0, 2.5 * kProjectRate, 1.f); e.addClip(c, tone(440, 2.5, 0.3), 0, 0, 2.5 * kProjectRate, 1.f);
        int b1 = e.addBus(), b2 = e.addBus();
        e.setBusGain(b1, 0.8f); e.setBusPan(b1, -0.3f); e.setBusWidth(b2, 1.5f);
        e.setTrackOutput(a, b1); e.setTrackOutput(b, b1); e.setBusOutput(b1, b2);   // a, b -> bus 1 -> bus 2 -> master; c goes straight to the master
        e.setTrackPan(c, 0.5f); e.setMasterGain(0.9f);
    }});
    s.push_back({"bus_mute_solo", 2.0, [](Engine& e) {
        int a = e.addTrack(), b = e.addTrack();
        e.addClip(a, tone(250, 1.8, 0.4), 0, 0, 1.8 * kProjectRate, 1.f); e.addClip(b, tone(350, 1.8, 0.4), 0, 0, 1.8 * kProjectRate, 1.f);
        int m = e.addBus(); e.setTrackOutput(a, m); e.setBusMute(m, true); e.setTrackSolo(b, true);   // the muted bus carries a silent track; solo on b
    }});
    s.push_back({"full_song", 5.0, [](Engine& e) {
        int k = e.addTrack(); e.createNativePlugin(k, "drums");
        int b = e.addTrack(); e.createNativePlugin(b, "hybrid");
        int v = e.addTrack(); e.addClip(v, tone(392, 4.0, 0.3, 0.8), kProjectRate / 4, 0, 4.0 * kProjectRate, 0.9f);
        std::vector<std::array<double, 4>> n; for (int i = 0; i < 12; i++) { n.push_back({36, i * 0.375, 0.1, 115}); if (i % 4 == 2) n.push_back({38, i * 0.375, 0.1, 100}); }
        notes(e, k, n); notes(e, b, {{36, 0.0, 2.0, 100}, {43, 2.25, 1.0, 100}, {41, 3.5, 1.2, 100}});
        e.setTrackGain(k, 0.9f); e.setTrackPan(v, 0.4f); e.setTrackWidth(v, 1.4f);
        int f = e.addFx(v, 0); e.createNativePlugin(f, "space"); int mf = e.addFx(0, 0); e.createNativePlugin(mf, "eqcomp");
        e.setMasterGain(0.85f); e.setTempo(110);
    }});
    return s;
}

struct Result { int64_t frames; double peakDb, rmsDb; uint64_t sum; };
static Result renderScene(const Scene& sc) {
    auto ep = std::make_unique<Engine>(); Engine& e = *ep; sc.build(e);
    std::vector<float> out; const int64_t to = (int64_t)(sc.secs * kProjectRate);
    if (!e.renderMix(0, to, 0, out)) { fprintf(stderr, "%s: renderMix failed\n", sc.name); return {0, 0, 0, 0}; }
    double sq = 0, pk = 0; uint64_t h = 1469598103934665603ull;
    for (float x : out) {
        sq += (double)x * x; pk = std::max(pk, (double)std::fabs(x));
        uint32_t u; memcpy(&u, &x, 4); for (int i = 0; i < 4; i++) { h ^= (u >> (8 * i)) & 0xff; h *= 1099511628211ull; }
    }
    return {(int64_t)out.size() / 2, 20 * log10(pk + 1e-12), 10 * log10(sq / std::max<size_t>(1, out.size()) + 1e-12), h};
}

// ---- routing checks that do not need a golden file ----
static std::vector<float> renderWith(double secs, const std::function<void(Engine&)>& build) {
    auto ep = std::make_unique<Engine>(); build(*ep); std::vector<float> out; ep->renderMix(0, (int64_t)(secs * kProjectRate), 0, out); return out;
}
static double maxDiff(const std::vector<float>& a, const std::vector<float>& b, size_t skip = 0) {   // skip: leading floats to ignore (a gain that starts away from unity ramps during the first block)
    if (a.size() != b.size()) return 1e9; double m = 0; for (size_t i = skip; i < a.size(); i++) m = std::max(m, (double)std::fabs(a[i] - b[i])); return m;
}
static int routingChecks() {
    int fails = 0; auto check = [&](const char* what, bool ok, double v) { printf("routing: %-52s %s (%.3g)\n", what, ok ? "ok" : "FAILED", v); if (!ok) fails++; };
    auto three = [](Engine& e, std::array<int, 3>& t) {
        t = {e.addTrack(), e.addTrack(), e.addTrack()};
        e.addClip(t[0], tone(220, 1.5, 0.4), 0, 0, 1.5 * kProjectRate, 1.f); e.addClip(t[1], tone(330, 1.5, 0.3, 0.6), 0, 0, 1.5 * kProjectRate, 1.f); e.addClip(t[2], tone(440, 1.5, 0.3), 0, 0, 1.5 * kProjectRate, 1.f);
        e.setTrackPan(t[0], -0.4f); e.setTrackWidth(t[1], 1.3f);
    };
    const auto direct = renderWith(2.0, [&](Engine& e) { std::array<int, 3> t; three(e, t); });
    const auto viaUnity = renderWith(2.0, [&](Engine& e) { std::array<int, 3> t; three(e, t); int b = e.addBus(); for (int x : t) e.setTrackOutput(x, b); });
    check("a unity bus changes nothing (<= 1e-5)", maxDiff(direct, viaUnity) < 1e-5, maxDiff(direct, viaUnity));
    const auto removed = renderWith(2.0, [&](Engine& e) { std::array<int, 3> t; three(e, t); int b = e.addBus(); for (int x : t) e.setTrackOutput(x, b); e.removeBus(b); });
    check("removing the bus sends its tracks back to the master, bit for bit", maxDiff(direct, removed) == 0.0, maxDiff(direct, removed));
    const auto halfBus = renderWith(2.0, [&](Engine& e) { std::array<int, 3> t; three(e, t); int b = e.addBus(); e.setBusGain(b, 0.5f); for (int x : t) e.setTrackOutput(x, b); });
    std::vector<float> half = direct; for (auto& x : half) x *= 0.5f;
    check("a bus at gain 0.5 halves the mix after the first block (<= 1e-5)", maxDiff(half, halfBus, 1024) < 1e-5, maxDiff(half, halfBus, 1024));
    // a chain declared against the flow: tracks -> bus3 -> bus2 -> bus1 -> master, buses created 1, 2, 3
    const auto chainA = renderWith(2.0, [&](Engine& e) { std::array<int, 3> t; three(e, t); int b1 = e.addBus(), b2 = e.addBus(), b3 = e.addBus(); e.setBusGain(b2, 0.7f); e.setBusPan(b1, 0.3f);
        for (int x : t) e.setTrackOutput(x, b3); e.setBusOutput(b3, b2); e.setBusOutput(b2, b1); });
    const auto chainB = renderWith(2.0, [&](Engine& e) { std::array<int, 3> t; three(e, t); int b3 = e.addBus(), b2 = e.addBus(), b1 = e.addBus(); e.setBusGain(b2, 0.7f); e.setBusPan(b1, 0.3f);
        for (int x : t) e.setTrackOutput(x, b3); e.setBusOutput(b3, b2); e.setBusOutput(b2, b1); });
    double peakA = 0; for (float x : chainA) peakA = std::max(peakA, (double)std::fabs(x));
    check("a chain created against the flow sounds the same (<= 1e-6)", maxDiff(chainA, chainB) < 1e-6 && peakA > 0.1, maxDiff(chainA, chainB));
    { auto ep = std::make_unique<Engine>(); Engine& e = *ep; int b1 = e.addBus(), b2 = e.addBus(), b3 = e.addBus();
      check("a bus can feed another", e.setBusOutput(b1, b2) && e.setBusOutput(b2, b3), 0);
      check("a loop is refused (3 -> 1)", !e.setBusOutput(b3, b1), 0);
      check("a bus cannot feed itself", !e.setBusOutput(b2, b2), 0);
      check("an unknown bus or track is refused", !e.setBusOutput(b1, 99) && !e.setTrackOutput(1, 99) && !e.setTrackOutput(77, b1), 0);
      int n = 3; while (e.addBus()) n++; check("the bus limit is enforced", n == kMaxBuses, n); }
    // sends: a send is a copy of the track at the send level, mixed into a bus
    const auto one = [&](Engine& e, int& t) { t = e.addTrack(); e.addClip(t, tone(330, 1.5, 0.4), 0, 0, 1.5 * kProjectRate, 1.f); e.setTrackPan(t, 0.3f); e.setTrackGain(t, 0.8f); };
    const auto plain = renderWith(2.0, [&](Engine& e) { int t; one(e, t); });
    const auto postSend = renderWith(2.0, [&](Engine& e) { int t; one(e, t); int b = e.addBus(); e.setSend(t, b, 1.f, false); });
    std::vector<float> twice = plain; for (auto& x : twice) x *= 2.f;
    check("a post-fader send at 1 doubles the track (output + copy) (<= 1e-5)", maxDiff(twice, postSend) < 1e-5, maxDiff(twice, postSend));
    const auto sendOnly = renderWith(2.0, [&](Engine& e) { int t; one(e, t); int b = e.addBus(), q = e.addBus(); e.setTrackOutput(t, q); e.setBusMute(q, true); e.setSend(t, b, 0.5f, false); });
    std::vector<float> halfCopy = plain; for (auto& x : halfCopy) x *= 0.5f;
    check("output muted: only a send at 0.5 is heard, half of the track (<= 1e-5)", maxDiff(halfCopy, sendOnly, 1024) < 1e-5, maxDiff(halfCopy, sendOnly, 1024));
    const auto preSend = renderWith(2.0, [&](Engine& e) { int t; one(e, t); int b = e.addBus(), q = e.addBus(); e.setTrackOutput(t, q); e.setBusMute(q, true); e.setSend(t, b, 1.f, true); e.setTrackGain(t, 0.4f); });
    const auto preRef = renderWith(2.0, [&](Engine& e) { int t; one(e, t); int b = e.addBus(), q = e.addBus(); e.setTrackOutput(t, q); e.setBusMute(q, true); e.setSend(t, b, 1.f, true); });
    check("a pre-fader send ignores the track fader but follows the pan of the bus only (<= 1e-5)", maxDiff(preRef, preSend, 1024) < 1e-5, maxDiff(preRef, preSend, 1024));
    const auto postFader = renderWith(2.0, [&](Engine& e) { int t; one(e, t); int b = e.addBus(), q = e.addBus(); e.setTrackOutput(t, q); e.setBusMute(q, true); e.setSend(t, b, 1.f, false); e.setTrackGain(t, 0.4f); });
    double dpre = maxDiff(preRef, postFader, 1024); check("a post-fader send does follow the fader", dpre > 0.05, dpre);
    const auto muted = renderWith(2.0, [&](Engine& e) { int t; one(e, t); int b = e.addBus(), q = e.addBus(); e.setTrackOutput(t, q); e.setBusMute(q, true); e.setSend(t, b, 1.f, true); e.setTrackMute(t, true); });
    double mpk = 0; for (size_t i = 8192; i < muted.size(); i++) mpk = std::max(mpk, (double)std::fabs(muted[i]));   // the first block ramps from the initial unity gain check("a muted track sends nothing, even pre-fader", mpk < 1e-6, mpk);
    // delay compensation: effects add latency (one callback each); every path to the master is brought to the longest one
    {
        auto ep = std::make_unique<Engine>(); Engine& e = *ep;
        int a = e.addTrack(), b = e.addTrack(), c2 = e.addTrack(); int bus1 = e.addBus(), bus2 = e.addBus();
        check("no effect anywhere: no latency", e.totalLatency() == 0 && e.trackOutDelay(a) == 0, e.totalLatency());
        e.addFx(a, 0); e.addFx(a, 1);                                     // track a: 2 effects
        check("a track chain of 2: total 2, the others wait 2", e.totalLatency() == 2 && e.trackOutDelay(a) == 0 && e.trackOutDelay(b) == 2, e.totalLatency());
        e.setTrackOutput(b, bus1); e.addFx(-bus1, 0);                      // b -> bus1 (1 effect) -> master
        check("an effect on a bus delays only what goes through it", e.trackOutDelay(b) == 1 && e.trackOutDelay(a) == 0 && e.trackOutDelay(c2) == 2, e.trackOutDelay(b));
        e.setBusOutput(bus1, bus2); e.addFx(-bus2, 0); e.addFx(-bus2, 1); e.addFx(-bus2, 2);   // bus1 -> bus2 (3 effects)
        check("a chain of buses adds up: b has 1 + 3 = 4, so total 4", e.totalLatency() == 4 && e.trackOutDelay(b) == 0 && e.trackOutDelay(a) == 2 && e.trackOutDelay(c2) == 4, e.totalLatency());
        e.setSend(c2, bus2, 1.f, false);                                   // a send of c to bus2 (3 effects): path 3, the output of c goes straight to the master (0)
        check("a send is delayed by its own path (4 - 3 = 1), the output by 4", e.trackSendDelay(c2, bus2) == 1 && e.trackOutDelay(c2) == 4, e.trackSendDelay(c2, bus2));
        e.removeBus(bus2);
        check("removing a bus gives the latency back", e.totalLatency() == 2, e.totalLatency());
    }
    // freeze: the raw render of a track, played back as a frozen clip, sounds like the live track (fader, pan, width and routing stay live)
    {
        const int64_t N = (int64_t)(2.0 * kProjectRate);
        auto build = [&](Engine& e, int& t, int& u) {
            t = e.addTrack(); u = e.addTrack();
            e.addClip(t, tone(220, 1.5, 0.4), 0, 0, 1.5 * kProjectRate, 1.f); e.addClip(t, tone(277, 1.0, 0.3), 0.8 * kProjectRate, 0, 1.0 * kProjectRate, 0.7f);
            e.addClip(u, tone(440, 1.5, 0.3), 0, 0, 1.5 * kProjectRate, 1.f);
            e.setTrackPan(t, -0.5f); e.setTrackGain(t, 0.6f); e.setTrackWidth(t, 1.4f); e.setTrackGain(u, 0.9f);
        };
        auto ep = std::make_unique<Engine>(); Engine& e = *ep; int t, u; build(e, t, u);
        std::vector<float> live; e.renderMix(0, N, 0, live);
        std::vector<float> raw; e.renderMix(0, N, -t, raw);
        double rawPk = 0; for (float x : raw) rawPk = std::max(rawPk, (double)std::fabs(x));
        auto data = std::make_shared<std::vector<float>>(raw);
        int cid = e.addClip(t, data, 0, 0, (int64_t)(raw.size() / 2), 1.f); e.setClipFrozen(cid, true); e.setTrackFrozen(t, true);
        std::vector<float> frozen; e.renderMix(0, N, 0, frozen);
        { size_t at = 0; double m = 0; for (size_t i = 0; i < live.size(); i++) { double d = std::fabs(live[i] - frozen[i]); if (d > m) { m = d; at = i; } } printf("max diff at float %zu (frame %zu): live %g frozen %g raw %g\n", at, at / 2, live[at], frozen[at], raw[at]); }
        check("freeze: the frozen track sounds like the live one (<= 1e-5)", maxDiff(live, frozen) < 1e-5 && rawPk > 0.1, maxDiff(live, frozen));
        e.setTrackFrozen(t, false);
        std::vector<float> back; e.renderMix(0, N, 0, back);
        check("unfreezing brings the original back (frozen clip silent) (<= 1e-6)", maxDiff(live, back) < 1e-6, maxDiff(live, back));
        e.setTrackFrozen(t, true); e.setTrackGain(t, 0.3f);
        std::vector<float> quieter; e.renderMix(0, N, 0, quieter);
        check("freeze: the fader of a frozen track still works", maxDiff(live, quieter) > 0.05, maxDiff(live, quieter));
    }
    { auto ep = std::make_unique<Engine>(); Engine& e = *ep; int t = e.addTrack(), b = e.addBus();
      check("a send needs a known track and bus", !e.setSend(t, 99, 1.f, false) && !e.setSend(77, b, 1.f, false), 0);
      check("a bus can be sent to once, then updated", e.setSend(t, b, 1.f, false) && e.setSend(t, b, 0.5f, true), 0);
      int b2 = e.addBus(), b3 = e.addBus(), b4 = e.addBus(), b5 = e.addBus();
      check("four sends at most", e.setSend(t, b2, 1.f, false) && e.setSend(t, b3, 1.f, false) && e.setSend(t, b4, 1.f, false) && !e.setSend(t, b5, 1.f, false), 0);
      check("a send can be removed, and removing a bus removes its sends", e.removeSend(t, b) && e.removeBus(b2) && e.setSend(t, b5, 1.f, false), 0);
      int g1 = e.addBus(); e.removeBus(g1); int g2 = e.addBus(); check("a removed bus id is reused (sessions with many project switches)", g2 == g1, g2); }
    return fails;
}

// ---- clip fades and crossfades ----
static AudioData dc(double secs, double v) { auto d = std::make_shared<std::vector<float>>((size_t)(secs * kProjectRate) * 2, (float)v); return d; }
static int fadeChecks() {
    int fails = 0; auto check = [&](const char* what, bool ok, double v) { printf("fades: %-66s %s (%.4g)\n", what, ok ? "ok" : "FAILED", v); if (!ok) fails++; };
    const int64_t R = kProjectRate; const size_t skip = 4096;
    auto at = [&](const std::vector<float>& o, double sec) { return o[(size_t)(sec * R) * 2]; };
    const auto plain = renderWith(2.0, [&](Engine& e) { int t = e.addTrack(); e.addClip(t, dc(1.5, 0.5), 0, 0, 1.5 * R, 1.f); });
    const auto lin = renderWith(2.0, [&](Engine& e) { int t = e.addTrack(); int c = e.addClip(t, dc(1.5, 0.5), 0, 0, 1.5 * R, 1.f); e.setClipFade(c, R / 2, R / 2, 0, 0); });
    check("no fade: unchanged", std::fabs(at(plain, 0.5) - 0.5f) < 1e-3, at(plain, 0.5));
    check("linear fade-in: half way is half the level", std::fabs(at(lin, 0.25) - 0.25f) < 2e-3, at(lin, 0.25));
    check("full level between the fades", std::fabs(at(lin, 0.75) - 0.5f) < 1e-3, at(lin, 0.75));
    check("linear fade-out: a quarter before the end is half the level", std::fabs(at(lin, 1.25) - 0.25f) < 2e-3, at(lin, 1.25));
    check("a fade starts silent and ends silent", std::fabs(at(lin, 0.0)) < 1e-3 && std::fabs(at(lin, 1.4999)) < 2e-3, at(lin, 1.4999));
    for (int sh = 1; sh <= 3; sh++) {
        const auto o = renderWith(2.0, [&](Engine& e) { int t = e.addTrack(); int c = e.addClip(t, dc(1.5, 0.5), 0, 0, 1.5 * R, 1.f); e.setClipFade(c, R, 0, sh, 0); });
        const float want = 0.5f * fadeCurve(sh, 0.5f); char m[80]; snprintf(m, sizeof m, "shape %d: level at the middle of the fade", sh);
        check(m, std::fabs(at(o, 0.5) - want) < 2e-3, at(o, 0.5));
    }
    // crossfade: A 0..1.5 s, B starts at 1.0 s: overlap 0.5 s, equal power -> sum of squares stays constant for equal-level material
    const auto xf = [&](bool on) { return renderWith(3.0, [&](Engine& e) { int t = e.addTrack(); e.addClip(t, dc(1.5, 0.5), 0, 0, 1.5 * R, 1.f); e.addClip(t, dc(1.5, 0.5), 1.0 * R, 0, 1.5 * R, 1.f); e.setAutoCrossfade(on); }); };
    const auto off = xf(false), on = xf(true);
    check("without the option an overlap simply adds (0.5 + 0.5)", std::fabs(at(off, 1.25) - 1.0f) < 1e-3, at(off, 1.25));
    const float a = at(on, 1.25); check("crossfade: the middle of the overlap is sin+cos of 45 degrees (0.707)", std::fabs(a - 0.5f * 1.41421356f) < 3e-3, a);
    check("crossfade: outside the overlap nothing changes", std::fabs(at(on, 0.5) - 0.5f) < 1e-3 && std::fabs(at(on, 2.0) - 0.5f) < 1e-3, at(on, 2.0));
    (void)skip;
    // split: the same audio cut in two clips plays exactly like the whole clip
    const auto whole = renderWith(2.0, [&](Engine& e) { int t = e.addTrack(); e.addClip(t, tone(220, 1.5, 0.5), 0, 0, 1.5 * R, 1.f); });
    const auto split = renderWith(2.0, [&](Engine& e) { int t = e.addTrack(); auto a = tone(220, 1.5, 0.5); int c = e.addClip(t, a, 0, 0, 1.5 * R, 1.f);
        const int64_t cut = (int64_t)(0.6 * R); int d = e.cloneClip(c, cut, cut, 1.5 * R - cut); e.setClipRange(c, 0, cut); (void)d; });
    check("split: two halves of one clip sound like the whole (<= 1e-6)", maxDiff(whole, split) < 1e-6, maxDiff(whole, split));
    const auto trimmed = renderWith(2.0, [&](Engine& e) { int t = e.addTrack(); int c = e.addClip(t, dc(1.5, 0.5), 0, 0, 1.5 * R, 1.f); e.setClipRange(c, R / 2, R / 2); });
    check("trim: only the chosen part plays (0.5 s, silence after)", std::fabs(at(trimmed, 0.25) - 0.5f) < 1e-3 && std::fabs(at(trimmed, 0.75)) < 1e-6, at(trimmed, 0.75));
    // volume envelope: points (0, 0) (0.5 s, 1) (1 s, 0.5); flat after the last point
    const auto envd = renderWith(2.0, [&](Engine& e) { int t = e.addTrack(); int c = e.addClip(t, dc(1.5, 0.5), 0, 0, 1.5 * R, 1.f); e.setClipEnvelope(c, {0, R / 2, R}, {0.f, 1.f, 0.5f}); });
    check("envelope: rising segment (0.25 s: half of 0.5)", std::fabs(at(envd, 0.25) - 0.25f) < 2e-3, at(envd, 0.25));
    check("envelope: at a point (0.5 s: full)", std::fabs(at(envd, 0.5) - 0.5f) < 2e-3, at(envd, 0.5));
    check("envelope: falling segment (0.75 s: 0.75 of 0.5)", std::fabs(at(envd, 0.75) - 0.375f) < 2e-3, at(envd, 0.75));
    check("envelope: flat after the last point (1.25 s: 0.5 of 0.5)", std::fabs(at(envd, 1.25) - 0.25f) < 2e-3, at(envd, 1.25));
    return fails;
}

// ---- LFO automation lanes through the whole engine (tempo-synced, follows setTempo) ----
static int lfoChecks() {
    int fails = 0; auto check = [&](const char* what, bool ok, double v) { printf("lfo engine: %-70s %s (%.3f)\n", what, ok ? "ok" : "FAILED", v); if (!ok) fails++; };
    auto build = [&](double bpm, Engine& e) {
        e.setTempo(bpm); int t = e.addTrack(); e.createNativePlugin(t, "hybrid"); notes(e, t, {{45, 0.0, 3.8, 100}});
        int vol = -1; for (int i = 0; i < e.paramCount(t); i++) { std::string n, u; float d = 0; int st = 0; if (e.paramInfo(t, i, &n, &u, &d, &st) && n == "Volume") vol = i; }
        AutoLane l; l.param = vol; l.lfo = true; l.lfoShape = 4; l.lfoCycles = 1.f; l.lfoDepth = 0.4f; l.lfoCenter = 0.5f; e.setAutomation(t, {l}); return vol;
    };
    auto rmsWin = [&](const std::vector<float>& o, double a, double b) { double sum = 0; size_t n = 0; for (size_t i = (size_t)(a * kProjectRate); i < (size_t)(b * kProjectRate) && 2 * i < o.size(); i++, n++) sum += (double)o[2 * i] * o[2 * i]; return std::sqrt(sum / std::max<size_t>(1, n)); };
    { auto ep = std::make_unique<Engine>(); const int vol = build(120.0, *ep); check("the hybrid has a Volume parameter", vol >= 0, vol);
      std::vector<float> o; ep->renderMix(0, 4 * kProjectRate, 0, o);
      // square wave, 1 cycle per beat at 120 BPM = 0.5 s per cycle: first quarter second high (+3 dB), second quarter second low (-21 dB)
      const double hi1 = rmsWin(o, 0.10, 0.22), lo1 = rmsWin(o, 0.35, 0.47), hi2 = rmsWin(o, 0.60, 0.72), lo2 = rmsWin(o, 0.85, 0.97);
      check("120 BPM: high / low alternate every 0.25 s (>= 15 dB apart)", 20 * std::log10(hi1 / lo1) > 15 && 20 * std::log10(hi2 / lo2) > 15 && std::fabs(20 * std::log10(hi1 / hi2)) < 1.5, 20 * std::log10(hi1 / lo1)); }
    { auto ep = std::make_unique<Engine>(); build(60.0, *ep); std::vector<float> o; ep->renderMix(0, 4 * kProjectRate, 0, o);
      const double hiA = rmsWin(o, 0.20, 0.45), loA = rmsWin(o, 0.60, 0.95), hiB = rmsWin(o, 1.20, 1.45);
      check("60 BPM: the same lane runs at half the speed (high until 0.5 s, low until 1 s, high again at 1 s)", 20 * std::log10(hiA / loA) > 15 && std::fabs(20 * std::log10(hiA / hiB)) < 1.5, 20 * std::log10(hiA / loA)); }
    return fails;
}

// ---- peak controller: a track's level drives a parameter of another track (ducking) ----
static int peakChecks() {
    int fails = 0; auto check = [&](const char* what, bool ok, double v) { printf("peak ctl: %-70s %s (%.3f)\n", what, ok ? "ok" : "FAILED", v); if (!ok) fails++; };
    const auto rmsWin = [&](const std::vector<float>& o, double a, double b) { double sum = 0; size_t n = 0; for (size_t i = (size_t)(a * kProjectRate); i < (size_t)(b * kProjectRate) && 2 * i < o.size(); i++, n++) sum += (double)o[2 * i] * o[2 * i]; return std::sqrt(sum / std::max<size_t>(1, n)); };
    for (int inv = 1; inv >= 0; inv--) {
        auto ep = std::make_unique<Engine>(); Engine& e = *ep;
        int a = e.addTrack(); e.addClip(a, tone(220, 1.0, 0.5), 0, 0, 1.0 * kProjectRate, 1.f); e.setTrackMute(a, true);   // the "kick": loud for the first second, muted so that only its level is used
        int b = e.addTrack(); e.createNativePlugin(b, "hybrid"); notes(e, b, {{45, 0.0, 3.8, 100}});
        int vol = -1; for (int i = 0; i < e.paramCount(b); i++) { std::string n, u; float d = 0; int st = 0; if (e.paramInfo(b, i, &n, &u, &d, &st) && n == "Volume") vol = i; }
        AutoLane l; l.param = vol; l.peak = true; l.peakSrc = a; l.peakAtk = 5.f; l.peakRel = 100.f; l.peakLo = 0.1f; l.peakHi = 0.9f; l.peakBoost = 4.f; l.peakInv = inv != 0; e.setAutomation(b, {l});
        std::vector<float> o; e.renderMix(0, 3 * kProjectRate, 0, o);
        const double during = rmsWin(o, 0.40, 0.90), after = rmsWin(o, 1.60, 2.60); char t[120];
        if (inv) { snprintf(t, sizeof t, "inverted: the plugin is ducked while the track is loud, back to full after (>= 15 dB)"); check(t, 20 * std::log10(after / during) > 15, 20 * std::log10(after / during)); }
        else { snprintf(t, sizeof t, "not inverted: the plugin is loud with the track, quiet after (>= 15 dB)"); check(t, 20 * std::log10(during / after) > 15, 20 * std::log10(during / after)); }
        if (inv) { const double early = rmsWin(o, 1.02, 1.08), late = rmsWin(o, 1.9, 2.0); check("release: still ducked 20-80 ms after the track stops, recovered a second later", early < 0.7 * late, early / late); }
    }
    return fails;
}

// ---- link lanes: one parameter drives another (the source may be automated) ----
static int linkChecks() {
    int fails = 0; auto check = [&](const char* what, bool ok, double v) { printf("link: %-72s %s (%.3f)\n", what, ok ? "ok" : "FAILED", v); if (!ok) fails++; };
    const auto rmsWin = [&](const std::vector<float>& o, double a, double b) { double sum = 0; size_t n = 0; for (size_t i = (size_t)(a * kProjectRate); i < (size_t)(b * kProjectRate) && 2 * i < o.size(); i++, n++) sum += (double)o[2 * i] * o[2 * i]; return std::sqrt(sum / std::max<size_t>(1, n)); };
    const auto volOf = [&](Engine& e, int t) { int v = -1; for (int i = 0; i < e.paramCount(t); i++) { std::string n, u; float d = 0; int st = 0; if (e.paramInfo(t, i, &n, &u, &d, &st) && n == "Volume") v = i; } return v; };
    for (int inv = 0; inv < 2; inv++) {
        auto ep = std::make_unique<Engine>(); Engine& e = *ep;
        int a = e.addTrack(); e.createNativePlugin(a, "hybrid");                    // the source: silent, but its Volume is driven by a square LFO (0.9 / 0.1, 2 Hz at 120 BPM)
        int b = e.addTrack(); e.createNativePlugin(b, "hybrid"); notes(e, b, {{45, 0.0, 3.8, 100}});
        const int va = volOf(e, a), vb = volOf(e, b);
        AutoLane src; src.param = va; src.lfo = true; src.lfoShape = 4; src.lfoCycles = 1.f; src.lfoDepth = 0.4f; src.lfoCenter = 0.5f; e.setAutomation(a, {src});
        AutoLane lk; lk.param = vb; lk.link = true; lk.linkSrcTrack = a; lk.linkSrcParam = va; lk.linkInLo = 0.f; lk.linkInHi = 1.f; lk.linkOutLo = 0.1f; lk.linkOutHi = 0.9f; lk.linkInv = inv != 0; e.setAutomation(b, {lk});
        std::vector<float> o; e.renderMix(0, 4 * kProjectRate, 0, o);
        const double h1 = rmsWin(o, 0.10, 0.22), l1 = rmsWin(o, 0.35, 0.47);   // LFO high first (0..0.25 s), low second (0.25..0.5 s)
        char t[120]; snprintf(t, sizeof t, inv ? "inverted link: the target is quiet while the source is high (>= 15 dB)" : "link: the target follows the automated source: loud while it is high (>= 15 dB)");
        const double d = inv ? 20 * std::log10(l1 / h1) : 20 * std::log10(h1 / l1); check(t, d > 15, d);
    }
    { auto ep = std::make_unique<Engine>(); Engine& e = *ep;   // the source is not automated: its value is the one the plugin has (set by the user)
        int a = e.addTrack(); e.createNativePlugin(a, "hybrid"); int b = e.addTrack(); e.createNativePlugin(b, "hybrid"); notes(e, b, {{45, 0.0, 3.8, 100}});
        const int va = volOf(e, a), vb = volOf(e, b); e.setParam(a, va, 0.15f);
        AutoLane lk; lk.param = vb; lk.link = true; lk.linkSrcTrack = a; lk.linkSrcParam = va; lk.linkOutLo = 0.0f; lk.linkOutHi = 1.0f; e.setAutomation(b, {lk});
        std::vector<float> o; e.renderMix(0, 2 * kProjectRate, 0, o); const double low = rmsWin(o, 0.5, 1.5);
        auto ep2 = std::make_unique<Engine>(); Engine& e2 = *ep2; int a2 = e2.addTrack(); e2.createNativePlugin(a2, "hybrid"); int b2 = e2.addTrack(); e2.createNativePlugin(b2, "hybrid"); notes(e2, b2, {{45, 0.0, 3.8, 100}});
        e2.setParam(a2, volOf(e2, a2), 0.85f); AutoLane lk2 = lk; lk2.linkSrcTrack = a2; lk2.param = volOf(e2, b2); lk2.linkSrcParam = volOf(e2, a2); e2.setAutomation(b2, {lk2});
        std::vector<float> o2; e2.renderMix(0, 2 * kProjectRate, 0, o2); const double high = rmsWin(o2, 0.5, 1.5);
        check("a static source value (0.15 vs 0.85) scales the target (>= 10 dB apart)", 20 * std::log10(high / low) > 10, 20 * std::log10(high / low)); }
    return fails;
}

// ---- automation segment shapes through the engine (Volume of a Hybrid, a note held for the whole render) ----
static int curveEngineChecks() {
    int fails = 0; auto check = [&](const char* what, bool ok, double v) { printf("curve engine: %-68s %s (%.3f)\n", what, ok ? "ok" : "FAILED", v); if (!ok) fails++; };
    const auto rmsWin = [&](const std::vector<float>& o, double a, double b) { double sum = 0; size_t n = 0; for (size_t i = (size_t)(a * kProjectRate); i < (size_t)(b * kProjectRate) && 2 * i < o.size(); i++, n++) sum += (double)o[2 * i] * o[2 * i]; return std::sqrt(sum / std::max<size_t>(1, n)); };
    const auto run = [&](uint8_t shapeByte) { auto ep = std::make_unique<Engine>(); Engine& e = *ep; int t = e.addTrack(); e.createNativePlugin(t, "hybrid"); notes(e, t, {{45, 0.0, 3.8, 100}});
        int vol = -1; for (int i = 0; i < e.paramCount(t); i++) { std::string n, u; float d = 0; int st = 0; if (e.paramInfo(t, i, &n, &u, &d, &st) && n == "Volume") vol = i; }
        AutoLane l; l.param = vol; l.frames = {0, 2 * kProjectRate}; l.values = {0.2f, 0.9f}; l.shapes = {shapeByte, 0}; e.setAutomation(t, {l});
        std::vector<float> o; e.renderMix(0, 3 * kProjectRate, 0, o); return o; };
    const auto line = run(zdsp::curveByte(zdsp::kCurveLine, 0.f)), slow = run(zdsp::curveByte(zdsp::kCurveSlow, 0.f)), fast = run(zdsp::curveByte(zdsp::kCurveFast, 0.f)), step = run(zdsp::curveByte(zdsp::kCurveStep, 0.f)), tens = run(zdsp::curveByte(zdsp::kCurveLine, 0.8f));
    const double m = 0.9;   // around 0.9 s the line is at 0.2 + 0.7 * 0.45
    check("slow start is quieter than a line at 0.9 s", rmsWin(slow, 0.8, 1.0) < 0.85 * rmsWin(line, 0.8, 1.0), rmsWin(slow, 0.8, 1.0) / rmsWin(line, 0.8, 1.0));
    check("fast start is louder than a line at 0.9 s", rmsWin(fast, 0.8, 1.0) > 1.15 * rmsWin(line, 0.8, 1.0), rmsWin(fast, 0.8, 1.0) / rmsWin(line, 0.8, 1.0));
    check("step holds the first value (quiet) until the second point", rmsWin(step, 1.5, 1.9) < 0.6 * rmsWin(line, 1.5, 1.9), rmsWin(step, 1.5, 1.9) / rmsWin(line, 1.5, 1.9));
    check("positive tension on a line behaves like a slow start", rmsWin(tens, 0.8, 1.0) < 0.85 * rmsWin(line, 0.8, 1.0), rmsWin(tens, 0.8, 1.0) / rmsWin(line, 0.8, 1.0));
    check("every shape ends at the same value (the last 0.5 s are alike)", std::fabs(20 * std::log10(rmsWin(slow, 2.3, 2.8) / rmsWin(line, 2.3, 2.8))) < 0.5 && std::fabs(20 * std::log10(rmsWin(fast, 2.3, 2.8) / rmsWin(line, 2.3, 2.8))) < 0.5, 0); (void)m;
    return fails;
}

// ---- formula lanes through the engine (Volume of a Hybrid; the formula follows the tempo) ----
static int formulaChecks() {
    int fails = 0; auto check = [&](const char* what, bool ok, double v) { printf("formula engine: %-66s %s (%.3f)\n", what, ok ? "ok" : "FAILED", v); if (!ok) fails++; };
    const auto rmsWin = [&](const std::vector<float>& o, double a, double b) { double sum = 0; size_t n = 0; for (size_t i = (size_t)(a * kProjectRate); i < (size_t)(b * kProjectRate) && 2 * i < o.size(); i++, n++) sum += (double)o[2 * i] * o[2 * i]; return std::sqrt(sum / std::max<size_t>(1, n)); };
    const auto run = [&](const char* expr, double bpm) { auto ep = std::make_unique<Engine>(); Engine& e = *ep; e.setTempo(bpm); int t = e.addTrack(); e.createNativePlugin(t, "hybrid"); notes(e, t, {{45, 0.0, 3.8, 100}});
        int vol = -1; for (int i = 0; i < e.paramCount(t); i++) { std::string n, u; float d = 0; int st = 0; if (e.paramInfo(t, i, &n, &u, &d, &st) && n == "Volume") vol = i; }
        std::string err; AutoLane l; l.param = vol; l.formula = true; l.fx = zdsp::Formula::compile(expr, &err); e.setAutomation(t, {l});
        std::vector<float> o; e.renderMix(0, 4 * kProjectRate, 0, o); return o; };
    // square wave of one cycle per beat, high in the first half: 120 BPM = 0.5 s per beat
    const auto a = run("0.5 + 0.4 * sqr(t)", 120.0), b = run("0.5 + 0.4 * sqr(t)", 60.0);
    check("120 BPM: 0.25 s high then 0.25 s low (>= 15 dB)", 20 * std::log10(rmsWin(a, 0.10, 0.22) / rmsWin(a, 0.35, 0.47)) > 15, 20 * std::log10(rmsWin(a, 0.10, 0.22) / rmsWin(a, 0.35, 0.47)));
    check("60 BPM: the same formula runs twice as slowly (high until 0.5 s, low until 1 s)", 20 * std::log10(rmsWin(b, 0.20, 0.45) / rmsWin(b, 0.60, 0.95)) > 15, 20 * std::log10(rmsWin(b, 0.20, 0.45) / rmsWin(b, 0.60, 0.95)));
    const auto c = run("ease(t / 4)", 120.0);   // rises over 4 beats = 2 s
    check("a ramp is quiet at the start and louder at 1.8 s (> 12 dB)", 20 * std::log10(rmsWin(c, 1.7, 1.9) / rmsWin(c, 0.05, 0.25)) > 12, 20 * std::log10(rmsWin(c, 1.7, 1.9) / rmsWin(c, 0.05, 0.25)));
    return fails;
}

// ---- envelope controller: the notes of one track drive a parameter of another ----
static int envelopeChecks() {
    int fails = 0; auto check = [&](const char* what, bool ok, double v) { printf("envelope ctl: %-68s %s (%.3f)\n", what, ok ? "ok" : "FAILED", v); if (!ok) fails++; };
    const auto rmsWin = [&](const std::vector<float>& o, double a, double b) { double sum = 0; size_t n = 0; for (size_t i = (size_t)(a * kProjectRate); i < (size_t)(b * kProjectRate) && 2 * i < o.size(); i++, n++) sum += (double)o[2 * i] * o[2 * i]; return std::sqrt(sum / std::max<size_t>(1, n)); };
    auto ep = std::make_unique<Engine>(); Engine& e = *ep;
    int a = e.addTrack(); e.createNativePlugin(a, "hybrid"); e.setTrackMute(a, true); notes(e, a, {{60, 1.0, 1.0, 100}});       // the trigger: a note from 1 s to 2 s (muted: only its notes are used)
    int b = e.addTrack(); e.createNativePlugin(b, "hybrid"); notes(e, b, {{45, 0.0, 3.8, 100}});
    int vol = -1; for (int i = 0; i < e.paramCount(b); i++) { std::string n, u; float d = 0; int st = 0; if (e.paramInfo(b, i, &n, &u, &d, &st) && n == "Volume") vol = i; }
    AutoLane l; l.param = vol; l.envelope = true; l.envSrc = a; l.envP.attack = 0.2f; l.envP.hold = 0.f; l.envP.decay = 0.f; l.envP.sustain = 1.f; l.envP.release = 0.5f; l.envLo = 0.05f; l.envHi = 0.9f; e.setAutomation(b, {l});
    std::vector<float> o; e.renderMix(0, 4 * kProjectRate, 0, o);
    const double before = rmsWin(o, 0.3, 0.8), up = rmsWin(o, 1.4, 1.9), rel = rmsWin(o, 2.2, 2.3), after = rmsWin(o, 3.0, 3.6);
    check("before the note the parameter sits at its low value (quiet)", 20 * std::log10(up / before) > 15, 20 * std::log10(up / before));
    check("while the note is down it reaches the high value (the sustain)", up > 5 * before, up / before);
    check("after the note ends it falls back: still above the floor at 0.25 s, back to the floor after 0.5 s", rel > 2 * after && std::fabs(20 * std::log10(after / before)) < 2.0, 20 * std::log10(after / before));
    return fails;
}

// ---- per-note properties (pan, fine pitch, cutoff, release) through the whole chain: project note -> engine event -> instrument ----
static void oneNote(Engine& e, const char* plugin, int pitch, double lenSec, int8_t pan, int8_t cutoff, int8_t res, int8_t fine, int8_t release) {
    int t = e.addTrack(); e.createNativePlugin(t, plugin);
    Note n; n.start = 0; n.length = (int64_t)(lenSec * kProjectRate); n.pitch = (uint8_t)pitch; n.velocity = 110; n.pan = pan; n.cutoff = cutoff; n.res = res; n.fine = fine; n.release = release;
    e.setNotes(t, {n});
}
static double rms(const std::vector<float>& v, int ch, size_t from, size_t to) { double s = 0; size_t k = 0; for (size_t i = from; i < to && 2 * i + ch < v.size(); i++, k++) s += (double)v[2 * i + ch] * v[2 * i + ch]; return std::sqrt(s / std::max<size_t>(1, k)); }
static double upCrossHz(const std::vector<float>& v, size_t from, size_t to) {   // rising zero crossings per second of the left channel
    int c = 0; for (size_t i = from + 1; i < to; i++) if (v[2 * (i - 1)] < 0.f && v[2 * i] >= 0.f) c++; return c / ((to - from) / (double)kProjectRate);
}
static int notePropChecks() {
    int fails = 0; auto check = [&](const char* what, bool ok, double v) { printf("note props: %-56s %s (%.4g)\n", what, ok ? "ok" : "FAILED", v); if (!ok) fails++; };
    const size_t a = kProjectRate / 4, b = kProjectRate * 3 / 4;
    for (const char* plug : {"hybrid", "sampler", "piano", "drums"}) {
        if (!strcmp(plug, "sampler") || !strcmp(plug, "piano")) continue;   // need a sample / the sound pack on disk: checked by hand on the phone
        const int pitch = !strcmp(plug, "drums") ? 36 : 57;
        char name[96];
        const auto left = renderWith(1.0, [&](Engine& e) { oneNote(e, plug, pitch, 0.6, -127, 0, 0, 0, 0); });
        const auto right = renderWith(1.0, [&](Engine& e) { oneNote(e, plug, pitch, 0.6, 127, 0, 0, 0, 0); });
        const auto mid = renderWith(1.0, [&](Engine& e) { oneNote(e, plug, pitch, 0.6, 0, 0, 0, 0, 0); });
        snprintf(name, sizeof name, "%s: pan -127 sounds only on the left", plug); const double lr = rms(left, 1, 0, 24000) / (rms(left, 0, 0, 24000) + 1e-12); check(name, lr < 0.05 && rms(left, 0, 0, 24000) > 0.01, lr);
        snprintf(name, sizeof name, "%s: pan +127 sounds only on the right", plug); const double rl = rms(right, 0, 0, 24000) / (rms(right, 1, 0, 24000) + 1e-12); check(name, rl < 0.05 && rms(right, 1, 0, 24000) > 0.01, rl);
        snprintf(name, sizeof name, "%s: all-zero properties change nothing, bit for bit", plug);
        const auto zero = renderWith(1.0, [&](Engine& e) { int t = e.addTrack(); e.createNativePlugin(t, plug); Note n; n.length = (int64_t)(0.6 * kProjectRate); n.pitch = (uint8_t)pitch; n.velocity = 110; e.setNotes(t, {n}); });
        check(name, maxDiff(mid, zero) == 0.0, maxDiff(mid, zero));
    }
    {   // hybrid fine pitch: +127 = +100 cents = x1.0595
        const auto base = renderWith(1.0, [&](Engine& e) { oneNote(e, "hybrid", 57, 0.9, 0, 0, 0, 0, 0); });
        const auto up = renderWith(1.0, [&](Engine& e) { oneNote(e, "hybrid", 57, 0.9, 0, 0, 0, 127, 0); });
        const auto down = renderWith(1.0, [&](Engine& e) { oneNote(e, "hybrid", 57, 0.9, 0, 0, 0, -127, 0); });
        const double f0 = upCrossHz(base, 4800, 40000), f1 = upCrossHz(up, 4800, 40000), f2 = upCrossHz(down, 4800, 40000);
        check("hybrid: fine +127 raises the pitch by about 100 cents", std::fabs(f1 / f0 - 1.0595) < 0.02, f1 / f0);
        check("hybrid: fine -127 lowers the pitch by about 100 cents", std::fabs(f2 / f0 - 0.9439) < 0.02, f2 / f0);
        // cutoff: a lower cutoff removes highs (fewer zero crossings, less energy), a higher one keeps them
        const auto dark = renderWith(1.0, [&](Engine& e) { oneNote(e, "hybrid", 57, 0.9, 0, -127, 0, 0, 0); });
        const auto bright = renderWith(1.0, [&](Engine& e) { oneNote(e, "hybrid", 57, 0.9, 0, 127, 0, 0, 0); });
        auto brightness = [&](const std::vector<float>& v) { double d = 0, e = 0; for (size_t i = 4801; i < 40000; i++) { const double x = v[2 * i], y = v[2 * (i - 1)]; d += (x - y) * (x - y); e += x * x; } return std::sqrt(d / std::max(1e-12, e)); };   // high-frequency content relative to the level
        check("hybrid: cutoff -127 is darker than cutoff +127", brightness(dark) < brightness(bright) * 0.7, brightness(dark) / std::max(1e-9, brightness(bright)));
        // release: the tail after the note-off is longer with release +127 (x4) than with -127 (x1/4)
        const auto shortRel = renderWith(2.0, [&](Engine& e) { oneNote(e, "hybrid", 57, 0.3, 0, 0, 0, 0, -127); });
        const auto longRel = renderWith(2.0, [&](Engine& e) { oneNote(e, "hybrid", 57, 0.3, 0, 0, 0, 0, 127); });
        const size_t t0 = kProjectRate * 7 / 10, t1 = kProjectRate * 12 / 10;
        check("hybrid: release +127 leaves a longer tail than -127", rms(longRel, 0, t0, t1) > 4.0 * rms(shortRel, 0, t0, t1) + 1e-6, rms(longRel, 0, t0, t1) / std::max(1e-9, rms(shortRel, 0, t0, t1)));
    }
    {   // slide: the second note glides from the first one's voice (no new attack), and ends up at its own pitch
        auto twoNotes = [&](bool slide) { return renderWith(2.0, [&](Engine& e) {
            int t = e.addTrack(); e.createNativePlugin(t, "hybrid");
            Note p; p.start = 0; p.length = kProjectRate / 2; p.pitch = 57; p.velocity = 110;
            Note s; s.start = kProjectRate / 2; s.length = kProjectRate; s.pitch = 64; s.velocity = 110; s.slide = slide;
            e.setNotes(t, {p, s}); }); };
        const auto sl = twoNotes(true), plain = twoNotes(false);
        const auto ref = renderWith(2.0, [&](Engine& e) { oneNote(e, "hybrid", 64, 1.0, 0, 0, 0, 0, 0); });
        const double fs = upCrossHz(sl, 48000 * 11 / 10, 48000 * 14 / 10), fr = upCrossHz(ref, 48000 * 11 / 10, 48000 * 14 / 10);
        check("slide: the glided note ends at the pitch of its own note", std::fabs(fs / fr - 1.0) < 0.02, fs / fr);
        const double dipSlide = rms(sl, 0, 48000 * 49 / 100, 48000 * 56 / 100), dipPlain = rms(plain, 0, 48000 * 49 / 100, 48000 * 56 / 100), before = rms(sl, 0, 48000 * 3 / 10, 48000 * 4 / 10);
        check("slide: no new attack (the level does not dip at the join)", dipSlide > 0.7 * before, dipSlide / std::max(1e-9, before));
        check("slide: differs from two separate notes", maxDiff(sl, plain) > 0.01, maxDiff(sl, plain));
        (void)dipPlain;
    }
    return fails;
}

static int tempoMapChecks() {
    int fails = 0; auto check = [&](const char* what, bool ok, double v) { printf("tempo map: %-56s %s (%.6g)\n", what, ok ? "ok" : "FAILED", v); if (!ok) fails++; };
    auto ep = std::make_unique<Engine>(); Engine& e = *ep; double bpm, ppq;
    e.setTempo(100); e.transportAtFrame(96000, bpm, ppq);
    check("no map: the constant tempo, ppq = frames / rate * bpm / 60", bpm == 100.0 && ppq == (double)96000 / kProjectRate * 100.0 / 60.0, ppq);
    e.setTempoMap({96000, 240000}, {120, 60, 90});   // 120 BPM for 2 s (4 beats), 60 BPM for 3 s (3 beats), then 90 BPM
    e.transportAtFrame(48000, bpm, ppq); check("first segment: 120 BPM, 2 beats after 1 s", bpm == 120.0 && std::fabs(ppq - 2.0) < 1e-9, ppq);
    e.transportAtFrame(96000, bpm, ppq); check("at the first change: 60 BPM, beat 4", bpm == 60.0 && std::fabs(ppq - 4.0) < 1e-9, ppq);
    e.transportAtFrame(144000, bpm, ppq); check("1 s into the slow segment: beat 5", bpm == 60.0 && std::fabs(ppq - 5.0) < 1e-9, ppq);
    e.transportAtFrame(240000, bpm, ppq); check("at the second change: 90 BPM, beat 7", bpm == 90.0 && std::fabs(ppq - 7.0) < 1e-9, ppq);
    e.transportAtFrame(288000, bpm, ppq); check("1 s into the last segment: beat 8.5", std::fabs(ppq - 8.5) < 1e-9, ppq);
    e.setTempoMap({}, {80}); e.transportAtFrame(48000, bpm, ppq); check("clearing the map goes back to a constant tempo", bpm == 80.0 && std::fabs(ppq - 80.0 / 60.0) < 1e-9, ppq);
    return fails;
}

int main(int argc, char** argv) {
    std::string mode = argc > 1 ? argv[1] : "--print", file = argc > 2 ? argv[2] : ""; bool strict = false;
    for (int i = 1; i < argc; i++) if (!strcmp(argv[i], "--strict")) strict = true;
    std::map<std::string, std::string> golden;
    if (mode == "--check") {
        FILE* f = fopen(file.c_str(), "r"); if (!f) { fprintf(stderr, "cannot open %s\n", file.c_str()); return 2; }
        char n[64], line[512]; while (fgets(line, sizeof line, f)) { if (sscanf(line, "%63s", n) == 1 && n[0] != '#') golden[n] = line; } fclose(f);
    }
    int fails = 0; std::string table = "# scene frames peak_dBFS rms_dBFS checksum (FNV-1a over the float bits of the output)\n";
    for (auto& sc : scenes()) {
        const Result r = renderScene(sc), r2 = renderScene(sc);
        char line[256]; snprintf(line, sizeof line, "%s %lld %.3f %.3f %016llx\n", sc.name, (long long)r.frames, r.peakDb, r.rmsDb, (unsigned long long)r.sum);
        table += line; printf("%s", line);
        if (r.sum != r2.sum || r.frames != r2.frames) { printf("  NONDETERMINISTIC: two renders of this scene differ\n"); fails++; }
        if (r.frames == 0) fails++;
        if (mode == "--check") {
            auto it = golden.find(sc.name); if (it == golden.end()) { printf("  missing from the golden file\n"); fails++; continue; }
            char n[64]; long long fr; double pk, rms; unsigned long long sum;
            if (sscanf(it->second.c_str(), "%63s %lld %lf %lf %llx", n, &fr, &pk, &rms, &sum) != 5) { printf("  bad golden line\n"); fails++; continue; }
            if (fr != r.frames) { printf("  FRAMES %lld != %lld\n", (long long)r.frames, fr); fails++; }
            if (std::fabs(pk - r.peakDb) > 0.02 || std::fabs(rms - r.rmsDb) > 0.02) { printf("  LEVEL peak %.3f vs %.3f, rms %.3f vs %.3f\n", r.peakDb, pk, r.rmsDb, rms); fails++; }
            else if (strict && sum != r.sum) { printf("  CHECKSUM %016llx != %016llx (levels match: not bit-exact)\n", (unsigned long long)r.sum, sum); fails++; }
        }
    }
    fails += routingChecks();
    fails += fadeChecks();
    fails += lfoChecks();
    fails += peakChecks();
    fails += linkChecks();
    fails += curveEngineChecks();
    fails += formulaChecks();
    fails += envelopeChecks();
    fails += notePropChecks();
    fails += tempoMapChecks();
    if (mode == "--update") { FILE* f = fopen(file.c_str(), "w"); if (!f) return 2; fputs(table.c_str(), f); fclose(f); printf("wrote %s\n", file.c_str()); }
    printf(fails ? "FAILED (%d)\n" : "ok\n", fails);
    return fails ? 1 : 0;
}
