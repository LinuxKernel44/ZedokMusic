// Zedok Bank: a multi-sample instrument that plays sound banks (SFZ, later SoundFont and Decent Sampler): many zones, each with a key and velocity range,
// a root note, tuning, loop, volume envelope and filter. The parsers (bank_sfz.h and friends) read a bank into the common [Bank] below.
#pragma once
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdlib>
#include <memory>
#include <string>
#include <vector>
#include "processor.h"
#include "zdsp.h"

namespace zdsp {

struct BankSample { std::vector<float> L, R; int n = 0; double rate = 44100.0; };

enum BankLoop { kLoopOff = 0, kLoopContinuous = 1, kLoopSustain = 2, kLoopOneShot = 3 };

struct BankZone {
    std::shared_ptr<const BankSample> s;
    int lokey = 0, hikey = 127, lovel = 1, hivel = 127;
    int root = 60;                 // key at which the sample sounds as recorded
    float keytrack = 100.f;        // cents per key
    float tune = 0.f;              // cents (transpose and fine tune included)
    float volDb = 0.f, pan = 0.f;  // pan -1..1
    float veltrack = 1.f;          // 0..1
    int loop = kLoopOff; int64_t loopStart = 0, loopEnd = 0; int64_t offset = 0, end = 0;   // frames; end 0 = whole sample
    float delay = 0.f, attack = 0.f, hold = 0.f, decay = 0.f, sustain = 1.f, release = 0.05f;   // seconds; sustain 0..1
    float cutoff = 0.f, resonance = 0.f;   // Hz (0 = no filter), 0..1
    bool onRelease = false;        // plays when the key is released (release samples)
    int seqLen = 1, seqPos = 1;    // round robin
    float loRand = 0.f, hiRand = 1.f;
    int group = 0, offBy = 0;      // a note of group g silences the voices of zones whose off_by is g
};

struct Bank {
    std::string name, info;        // info: what was loaded and what was ignored, shown to the user
    std::vector<BankZone> zones;
    double megabytes = 0;
    std::vector<std::string> presets; int preset = 0;   // banks that hold several instruments (SoundFont): their names and the one loaded
};

/** Reads a bank file (.sfz now) and its samples; defined in bank_load.h. Null with [err] on failure. */
std::shared_ptr<Bank> loadBankFile(const std::string& path, int preset, std::string& err);

class BankPlayer : public Processor {
public:
    static constexpr int kVoices = 32;
    BankPlayer() {
        ix.volume = add(lin("Main", "Volume", -36.f, 6.f, 0.f, "dB", 1));
        ix.pan = add(lin("Main", "Pan", -1.f, 1.f, 0.f));
        ix.transpose = add(lin("Main", "Transpose", -24.f, 24.f, 0.f, "st", 0));
        ix.fine = add(lin("Main", "Fine", -100.f, 100.f, 0.f, "ct", 0));
        ix.velSens = add(lin("Main", "Velocity Sens", 0.f, 1.f, 1.f));
        ix.bendRange = add(lin("Main", "Bend Range", 1.f, 24.f, 2.f, "st", 0));
        ix.bend = add(lin("Main", "Pitch Bend", -1.f, 1.f, 0.f));
        ix.attack = add(pw("Envelope", "Attack Add", 0.f, 2000.f, 0.f, 2.5f, "ms", 0));
        ix.release = add(logp("Envelope", "Release Scale", 0.25f, 4.f, 1.f, "x", 2));
        ix.cutoff = add(lin("Filter", "Cutoff Offset", -4.f, 4.f, 0.f, "oct", 1));
    }
    const char* name() const override { return "Zedok Bank"; }
    bool isInstrument() const override { return true; }
    void prepare(double sr, int maxFrames) override { sr_ = sr; (void)maxFrames; reset(); }
    void reset() override { for (auto& v : voices_) v = Voice(); for (auto& h : held_) h = Held(); }

    /** Replaces the bank (any thread but the audio thread). The previous bank stays alive a little: the audio thread may still hold it. */
    void setBank(std::shared_ptr<const Bank> b, const std::string& path) {
        keep_[keepW_++ % 3] = std::atomic_load(&bank_);
        std::atomic_store(&bank_, std::move(b)); path_ = path;
    }
    std::shared_ptr<const Bank> bank() const { return std::atomic_load(&bank_); }
    // state "bank" = path of the bank file (loading happens here, on the thread that sets the state, never on the audio thread); "bankinfo" (read only) says what was loaded and what was not supported
    bool setState(const std::string& key, const std::string& value) override {
        if (key == "bankpreset") { const int p = std::atoi(value.c_str()); if (p == preset_) return true; preset_ = std::max(0, p); if (path_.empty()) return true; return load(path_); }
        if (key != "bank") return false;
        if (value.empty()) { setBank(nullptr, ""); info_ = ""; return true; }
        return load(value);
    }
    bool load(const std::string& path) {
        std::string err; auto b = loadBankFile(path, preset_, err);
        if (!b) { info_ = err; return false; }
        info_ = b->info; presets_ = b->presets; setBank(std::move(b), path); return true;
    }
    std::string getState(const std::string& key) const override {
        if (key == "bank") return path_; if (key == "bankinfo") return info_; if (key == "bankpreset") return std::to_string(preset_);
        if (key == "bankpresets") { std::string s; for (size_t i = 0; i < presets_.size(); i++) { if (i) s += "\n"; s += presets_[i]; } return s; }
        return "";
    }
    std::vector<std::string> stateKeys() const override { return {"bank", "bankpreset"}; }
    int telemetry(int what, float* out, int cap) override {
        auto b = std::atomic_load(&bank_); if (!b || cap < 2 || what != 0) return 0;
        out[0] = (float)b->zones.size(); out[1] = (float)b->megabytes; return 2;
    }

    void process(const ProcessCtx& c, const float* vals) override {
        const float volDb = real(vals, ix.volume), pan = real(vals, ix.pan), trans = real(vals, ix.transpose), fine = real(vals, ix.fine);
        P_.velSens = real(vals, ix.velSens); P_.bend = real(vals, ix.bend) * real(vals, ix.bendRange); P_.attAdd = real(vals, ix.attack) * 0.001f; P_.relScale = real(vals, ix.release); P_.cutOct = real(vals, ix.cutoff);
        P_.pitch = trans + fine * 0.01f;
        cur_ = std::atomic_load(&bank_);
        const float mg = std::pow(10.f, volDb / 20.f), pa = (pan * 0.5f + 0.5f) * 1.5707963f, mpl = std::cos(pa) * 1.4142136f, mpr = std::sin(pa) * 1.4142136f;
        int ei = 0;
        for (int i = 0; i < c.frames; i++) {
            while (ei < c.nEvents && (int)c.events[ei].offset <= i) handle(c.events[ei++]);
            float l = 0.f, r = 0.f;
            for (auto& v : voices_) if (v.active) tick(v, l, r);
            c.outL[i] = l * mg * mpl; c.outR[i] = r * mg * mpr;
        }
    }

private:
    float real(const float* v, int i) const { return specs_[i].toReal(v[i]); }
    struct Ix { int volume, pan, transpose, fine, velSens, bendRange, bend, attack, release, cutoff; } ix;
    struct Params { float velSens = 1.f, bend = 0.f, attAdd = 0.f, relScale = 1.f, cutOct = 0.f, pitch = 0.f; } P_;
    struct Voice {
        bool active = false, gate = false, kill = false, looping = false, useF = false;
        const BankZone* z = nullptr; int note = 60, group = 0, offBy = 0, stage = 0; uint64_t age = 0;
        double pos = 0.0; float gain = 1.f, gl = 1.f, gr = 1.f, env = 0.f, t = 0.f, killGain = 1.f, relScale = 1.f, noteFine = 0.f, noteCut = 0.f, relCoef = 0.999f; SVF f, fr; float lastCut = 0.f;
    };
    struct Held { bool on = false; int vel = 0; };
    Voice voices_[kVoices]; Held held_[128]; uint64_t age_ = 0; int rr_[128] = {}; uint32_t rnd_ = 12345u;
    std::shared_ptr<const Bank> bank_, cur_, keep_[3]; int keepW_ = 0; std::string path_, info_; int preset_ = 0; std::vector<std::string> presets_;

    float rand01() { rnd_ = rnd_ * 1664525u + 1013904223u; return (float)(rnd_ >> 8) / 16777216.f; }
    void handle(const ZkEvent& e) {
        if (e.type == ZK_ALL_NOTES_OFF) { for (auto& v : voices_) if (v.active) { if (e.pitch == 1) v.kill = true; else release(v); } return; }
        if (e.type == ZK_NOTE_ON && e.velocity > 0) noteOn(e.pitch, e.velocity, NoteMod::from(e));
        else if (e.type == ZK_NOTE_OFF || (e.type == ZK_NOTE_ON && e.velocity == 0)) noteOff(e.pitch);
    }
    void noteOn(int note, int vel, const NoteMod& nm) {
        if (!cur_) return; note = std::min(127, std::max(0, note));
        held_[note].on = true; held_[note].vel = vel;
        const int seqN = rr_[note]++; const float rnd = rand01();
        for (const auto& z : cur_->zones) {
            if (z.onRelease || note < z.lokey || note > z.hikey || vel < z.lovel || vel > z.hivel || !z.s) continue;
            if (rnd < z.loRand || rnd >= z.hiRand) continue;
            if (z.seqLen > 1 && (seqN % z.seqLen) + 1 != z.seqPos) continue;
            start(z, note, vel, nm);
        }
    }
    void noteOff(int note) {
        if (note < 0 || note > 127) return;
        const bool was = held_[note].on; const int vel = held_[note].vel; held_[note].on = false;
        for (auto& v : voices_) if (v.active && v.note == note && v.gate) release(v);
        if (was && cur_) for (const auto& z : cur_->zones) {
            if (!z.onRelease || note < z.lokey || note > z.hikey || vel < z.lovel || vel > z.hivel || !z.s) continue;
            start(z, note, vel, NoteMod());
        }
    }
    void release(Voice& v) {
        if (!v.gate) return; v.gate = false;
        if (v.z && v.z->loop == kLoopOneShot) return;      // one shots play to the end
        v.stage = 4; v.looping = false;
        const float rel = std::max(0.002f, (v.z ? v.z->release : 0.05f) * P_.relScale * v.relScale);
        v.relCoef = std::exp(-6.9078f / (rel * (float)sr_));   // -60 dB over the release time
    }
    void start(const BankZone& z, int note, int vel, const NoteMod& nm) {
        if (z.group > 0) for (auto& o : voices_) if (o.active && o.offBy == z.group) o.kill = true;
        Voice* slot = nullptr;
        for (auto& v : voices_) if (!v.active) { slot = &v; break; }
        if (!slot) { uint64_t oldest = ~0ull; for (auto& v : voices_) if (v.age < oldest) { oldest = v.age; slot = &v; } }
        Voice& v = *slot; v = Voice(); v.active = true; v.gate = !z.onRelease; v.z = &z; v.note = note; v.group = z.group; v.offBy = z.offBy; v.age = ++age_;
        const float vf = vel / 127.f, vt = clampf(z.veltrack * P_.velSens, 0.f, 1.f); v.gain = ((1.f - vt) + vt * vf * vf) * std::pow(10.f, z.volDb / 20.f);
        const float pp = clampf(z.pan + nm.pan, -1.f, 1.f), pa = (pp * 0.5f + 0.5f) * 1.5707963f; v.gl = std::cos(pa) * 1.4142136f; v.gr = std::sin(pa) * 1.4142136f;
        v.pos = (double)z.offset; v.stage = z.delay > 0.f ? -1 : 0; v.relScale = nm.relScale; v.noteFine = nm.fine; v.noteCut = nm.cutoff * 2.f;
        v.useF = z.cutoff > 0.f; v.f.reset(); v.fr.reset(); v.looping = z.loop == kLoopContinuous || z.loop == kLoopSustain;
        if (z.onRelease) { v.gate = false; v.looping = false; }   // a release sample plays through (its own attack and sustain), nobody lets go of it
    }
    void tick(Voice& v, float& outL, float& outR) {
        const BankZone& z = *v.z; const BankSample& s = *z.s; const float dt = 1.f / (float)sr_;
        if (v.kill) { v.killGain -= dt / 0.005f; if (v.killGain <= 0.f) { v.active = false; return; } }
        // envelope: delay, attack (linear), hold, decay (exponential to sustain), sustain, release (exponential)
        switch (v.stage) {
            case -1: v.t += dt; if (v.t >= z.delay) { v.stage = 0; v.t = 0.f; } break;
            case 0: { const float a = z.attack + P_.attAdd; if (a <= 1e-4f) { v.env = 1.f; v.stage = z.hold > 0.f ? 1 : 2; v.t = 0.f; } else { v.env += dt / a; if (v.env >= 1.f) { v.env = 1.f; v.stage = z.hold > 0.f ? 1 : 2; v.t = 0.f; } } break; }
            case 1: v.t += dt; if (v.t >= z.hold) { v.stage = 2; v.t = 0.f; } break;
            case 2: { if (z.decay > 1e-4f && v.env > z.sustain) { v.env = z.sustain + (v.env - z.sustain) * std::exp(-4.6f * dt / z.decay); if (v.env - z.sustain < 1e-4f) v.env = z.sustain; } else v.env = z.sustain; break; }
            case 3: case 4: v.env *= v.relCoef; if (v.env < 1e-4f) { v.active = false; return; } break;
        }
        if (v.stage == -1) return;
        // position
        const int64_t endF = z.end > 0 ? std::min<int64_t>(z.end, s.n - 3) : s.n - 3;
        if (v.pos >= (double)endF) { v.active = false; return; }
        const int i = (int)v.pos; const float f = (float)(v.pos - i);
        auto herm = [&](const std::vector<float>& d) { const float ym1 = i > 0 ? d[i - 1] : d[0], y0 = d[i], y1 = d[i + 1], y2 = d[i + 2];
            const float c1 = 0.5f * (y1 - ym1), c2 = ym1 - 2.5f * y0 + 2.f * y1 - 0.5f * y2, c3 = 0.5f * (y2 - ym1) + 1.5f * (y0 - y1); return ((c3 * f + c2) * f + c1) * f + y0; };
        float l = herm(s.L), r = herm(s.R);
        const float semis = (v.note - z.root) * z.keytrack * 0.01f + z.tune * 0.01f + P_.pitch + P_.bend + v.noteFine * 0.01f;
        v.pos += s.rate / sr_ * std::exp2(semis * (1.f / 12.f));
        if (v.looping && z.loopEnd > z.loopStart && v.pos >= (double)z.loopEnd) v.pos -= (double)(z.loopEnd - z.loopStart);
        if (v.useF) { const float cut = z.cutoff * std::exp2(P_.cutOct + v.noteCut); if (std::fabs(cut - v.lastCut) > 0.002f * cut) { v.f.set(sr_, cut, z.resonance); v.fr.set(sr_, cut, z.resonance); v.lastCut = cut; } l = v.f.tick(l).lp; r = v.fr.tick(r).lp; }
        float g = v.gain * v.env * (v.kill ? v.killGain : 1.f);
        outL += l * g * v.gl; outR += r * g * v.gr;
    }
};

}  // namespace zdsp
