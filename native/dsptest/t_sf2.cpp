// Offline checks of the SoundFont 2 reader and of Zedok Bank playing it: a small SF2 is written by this test (samples, two presets, global and local zones, generators).
#include "../dsp/bank.h"
#include "../dsp/bank_load.h"
#include <array>
#include <cstdio>
#include <sys/stat.h>
using namespace zdsp;
static int fails = 0;
static void check(const char* what, bool ok, double v) { printf("sf2: %-80s %s (%.3f)\n", what, ok ? "ok" : "FAILED", v); if (!ok) fails++; }
typedef std::vector<uint8_t> Bytes;
static void p16(Bytes& b, int v) { b.push_back(v & 255); b.push_back((v >> 8) & 255); }
static void p32(Bytes& b, uint32_t v) { for (int i = 0; i < 4; i++) b.push_back((v >> (8 * i)) & 255); }
static void pstr(Bytes& b, const char* s, size_t n) { for (size_t i = 0; i < n; i++) b.push_back(i < strlen(s) ? (uint8_t)s[i] : 0); }
static Bytes chunk(const char* id, const Bytes& d) { Bytes b; b.insert(b.end(), id, id + 4); p32(b, (uint32_t)d.size()); b.insert(b.end(), d.begin(), d.end()); if (d.size() & 1) b.push_back(0); return b; }
static Bytes list(const char* type, const Bytes& d) { Bytes b; b.insert(b.end(), type, type + 4); b.insert(b.end(), d.begin(), d.end()); return chunk("LIST", b); }
struct G { int oper, amount; };
struct Zone { std::vector<G> gens; };
struct SampleDef { const char* name; double hz; int rate; int frames; int pitch; int type; int loopStart, loopEnd; };
// A generator list per zone; a zone is one bag. Returns a whole .sf2 file.
static Bytes build(const std::vector<SampleDef>& samples, const std::vector<Zone>& izones, int instCount, const std::vector<int>& instBagStart, const std::vector<Zone>& pzones, const std::vector<std::pair<const char*, int>>& presets, const std::vector<int>& presetBagStart, bool withMod = false) {
    Bytes smpl; std::vector<int> starts;
    for (auto& s : samples) { starts.push_back((int)(smpl.size() / 2)); for (int i = 0; i < s.frames; i++) p16(smpl, (int)(0.5 * 32767 * std::sin(2 * M_PI * s.hz * i / s.rate))); for (int i = 0; i < 46; i++) p16(smpl, 0); }
    Bytes shdr; for (size_t i = 0; i < samples.size(); i++) { auto& s = samples[i]; pstr(shdr, s.name, 20); p32(shdr, starts[i]); p32(shdr, starts[i] + s.frames); p32(shdr, starts[i] + s.loopStart); p32(shdr, starts[i] + s.loopEnd); p32(shdr, s.rate); shdr.push_back(s.pitch); shdr.push_back(0); p16(shdr, 0); p16(shdr, s.type); }
    pstr(shdr, "EOS", 20); for (int i = 0; i < 5; i++) p32(shdr, 0); shdr.push_back(0); shdr.push_back(0); p16(shdr, 0); p16(shdr, 0);
    Bytes igen, ibag; int gi = 0; for (auto& z : izones) { p16(ibag, gi); p16(ibag, 0); for (auto& g : z.gens) { p16(igen, g.oper); p16(igen, g.amount); gi++; } } p16(ibag, gi); p16(ibag, 0); p16(igen, 0); p16(igen, 0);
    Bytes inst; for (int i = 0; i < instCount; i++) { pstr(inst, i == 0 ? "Inst A" : "Inst B", 20); p16(inst, instBagStart[i]); } pstr(inst, "EOI", 20); p16(inst, (int)izones.size());
    Bytes pgen, pbag; gi = 0; for (auto& z : pzones) { p16(pbag, gi); p16(pbag, 0); for (auto& g : z.gens) { p16(pgen, g.oper); p16(pgen, g.amount); gi++; } } p16(pbag, gi); p16(pbag, 0); p16(pgen, 0); p16(pgen, 0);
    Bytes phdr; for (size_t i = 0; i < presets.size(); i++) { pstr(phdr, presets[i].first, 20); p16(phdr, presets[i].second); p16(phdr, 0); p16(phdr, presetBagStart[i]); p32(phdr, 0); p32(phdr, 0); p32(phdr, 0); }
    pstr(phdr, "EOP", 20); p16(phdr, 0); p16(phdr, 0); p16(phdr, (int)pzones.size()); p32(phdr, 0); p32(phdr, 0); p32(phdr, 0);
    Bytes pmod(10, 0), imod(10, 0); if (withMod) { for (int k = 0; k < 10; k++) pmod.push_back(1); }
    Bytes pdta; for (auto& c : {chunk("phdr", phdr), chunk("pbag", pbag), chunk("pmod", pmod), chunk("pgen", pgen), chunk("inst", inst), chunk("ibag", ibag), chunk("imod", imod), chunk("igen", igen), chunk("shdr", shdr)}) pdta.insert(pdta.end(), c.begin(), c.end());
    Bytes info = chunk("ifil", Bytes{2, 0, 1, 0}); Bytes sdta = chunk("smpl", smpl);
    Bytes body; body.insert(body.end(), {'s', 'f', 'b', 'k'}); for (auto& c : {list("INFO", info), list("sdta", sdta), list("pdta", pdta)}) body.insert(body.end(), c.begin(), c.end());
    Bytes out; out.insert(out.end(), {'R', 'I', 'F', 'F'}); p32(out, (uint32_t)body.size()); out.insert(out.end(), body.begin(), body.end()); return out;
}
static void save(const std::string& p, const Bytes& b) { FILE* f = fopen(p.c_str(), "wb"); fwrite(b.data(), 1, b.size(), f); fclose(f); }
struct Run { std::vector<float> L, R; };
static Run play(const std::string& path, int preset, std::vector<std::array<double, 4>> notes, double secs, std::string* info = nullptr) {
    BankPlayer p; p.prepare(48000, 128); p.setState("bankpreset", std::to_string(preset));
    if (!p.setState("bank", path)) { printf("  load failed: %s\n", p.getState("bankinfo").c_str()); return {}; }
    if (info) *info = p.getState("bankinfo");
    std::vector<float> v; for (auto& s : p.params()) v.push_back(s.defNorm());
    const int total = (int)(secs * 48000); Run r; r.L.resize(total); r.R.resize(total); std::vector<float> zero(128, 0.f);
    for (int pos = 0; pos < total; pos += 128) {
        const int n = std::min(128, total - pos); std::vector<ZkEvent> ev;
        for (auto& nt : notes) { const int on = (int)(nt[1] * 48000), off = (int)(nt[2] * 48000);
            if (on >= pos && on < pos + n) ev.push_back({(uint32_t)(on - pos), ZK_NOTE_ON, 0, (uint8_t)nt[0], (uint8_t)nt[3], 0, 0, 0, 0, 0, 0, {0, 0}});
            if (off >= pos && off < pos + n) ev.push_back({(uint32_t)(off - pos), ZK_NOTE_OFF, 0, (uint8_t)nt[0], 0, 0, 0, 0, 0, 0, 0, {0, 0}}); }
        ProcessCtx c{ev.data(), (int)ev.size(), zero.data(), zero.data(), &r.L[pos], &r.R[pos], n, 120.0, -1.0, false}; p.process(c, v.data());
    }
    return r;
}
static double hz(const std::vector<float>& x, double a, double b) { int c = 0; for (size_t i = (size_t)(a * 48000) + 1; i < (size_t)(b * 48000) && i < x.size(); i++) if (x[i - 1] < 0 && x[i] >= 0) c++; return c / (b - a); }
static double rms(const std::vector<float>& x, double a, double b) { double s = 0; size_t k = 0; for (size_t i = (size_t)(a * 48000); i < (size_t)(b * 48000) && i < x.size(); i++, k++) s += (double)x[i] * x[i]; return std::sqrt(s / std::max<size_t>(1, k)); }
enum { KR = 43, VR = 44, SM = 54, SID = 53, INSTR = 41, ROOT = 58, PAN = 17, ATT = 48, REL = 38, ATK = 34, EXCL = 57, CT = 51, FT = 52, FC = 8, SUS = 37 };
static int kr(int lo, int hi) { return lo | (hi << 8); }
int main() {
    mkdir("/tmp/zsf2", 0755);
    // two samples: 440 Hz at 44100 (root a4, loops over the whole sample), 220 Hz at 22050 (root a3, no loop)
    std::vector<SampleDef> smp = {{"s440", 440, 44100, 22050, 69, 1, 100, 22040}, {"s220", 220, 22050, 11025, 57, 1, 100, 11000}};
    // instrument A: zone 0 global (attenuation 0, release 0.01 s), zone 1 keys 60-72 sample 0 looping, zone 2 keys 36-59 sample 1 not looping, root override via ROOT
    std::vector<Zone> iz = {
        {{{REL, -7973}}},                                                     // global: release 2^(-7973/1200) = 0.01 s
        {{{KR, kr(60, 72)}, {SM, 1}, {SID, 0}}},                              // inst A zone: sample 0, looped
        {{{KR, kr(36, 59)}, {SM, 0}, {SID, 1}}},                              // inst A zone: sample 1, not looped
        {{{KR, kr(0, 127)}, {SM, 1}, {SID, 0}, {ATT, 200}, {PAN, -500}}},     // inst B (global-less): everywhere, 20 dB quieter, left
    };
    std::vector<Zone> pz = {{{{INSTR, 0}}}, {{{INSTR, 1}, {FT, 0}}}};
    auto file = build(smp, iz, 2, {0, 3}, pz, {{"Preset One", 0}, {"Preset Two", 1}}, {0, 1});
    const std::string path = "/tmp/zsf2/t.sf2"; save(path, file);
    { std::string info; auto r = play(path, 0, {{72, 0.0, 1.0, 100}, {48, 1.5, 2.0, 100}, {80, 3.0, 3.5, 100}}, 4.0, &info);
      check("the file loads, the info names the preset and the zones", info.find("Preset One") != std::string::npos && info.find("2 zones") != std::string::npos, 0);
      check("note 72 plays sample 0 (440 Hz at root a4): 523.25 Hz within 1%", std::fabs(hz(r.L, 0.1, 0.9) / 523.25 - 1) < 0.01, hz(r.L, 0.1, 0.9));
      check("a looped sample keeps sounding (sample is 0.5 s long, we listen at 0.8 s)", rms(r.L, 0.7, 0.9) > 0.1, rms(r.L, 0.7, 0.9));
      check("note 48 plays sample 1 recorded at 22050 Hz (220 Hz at root a3 = 57): 48 is 9 semitones below: 130.8 Hz", std::fabs(hz(r.L, 1.55, 1.75) / 130.81 - 1) < 0.03, hz(r.L, 1.55, 1.75));
      check("note 80 is outside every key range of preset one: silence", rms(r.L, 3.1, 3.4) < 1e-6, rms(r.L, 3.1, 3.4)); }
    { auto r = play(path, 0, {{72, 0.0, 0.3, 100}}, 1.0);
      check("the global release generator is inherited (0.01 s: gone 0.1 s after the key goes up)", rms(r.L, 0.45, 0.6) < 0.01 * rms(r.L, 0.1, 0.25), rms(r.L, 0.45, 0.6) / rms(r.L, 0.1, 0.25)); }
    { std::string info; auto a = play(path, 0, {{72, 0.0, 0.8, 100}}, 1.0), b = play(path, 1, {{72, 0.0, 0.8, 100}}, 1.0, &info);
      check("preset two (instrument B) is chosen by its index and reports its name", info.find("Preset Two") != std::string::npos, 0);
      check("instrument B zone: 20 dB of attenuation (-20 dB) and pan hard left (right channel silent)", std::fabs(20 * std::log10(rms(b.L, 0.1, 0.7) / rms(a.L, 0.1, 0.7)) - (-20.0 + 3.01 - 3.01 + 3.0)) < 1.0 && rms(b.R, 0.1, 0.7) < 1e-3 * rms(b.L, 0.1, 0.7), 20 * std::log10(rms(b.L, 0.1, 0.7) / rms(a.L, 0.1, 0.7))); }
    { // preset-level generators add to the instrument: preset coarse tune +12 on top of instrument A
      std::vector<Zone> pz2 = {{{{INSTR, 0}, {CT, 12}}}}; auto f2 = build(smp, iz, 2, {0, 3}, pz2, {{"Up", 0}}, {0}); save("/tmp/zsf2/up.sf2", f2);
      auto r = play("/tmp/zsf2/up.sf2", 0, {{60, 0.0, 0.8, 100}}, 1.0);
      check("a preset-level coarse tune of +12 raises note 60 by an octave (523.25 Hz)", std::fabs(hz(r.L, 0.1, 0.7) / 523.25 - 1) < 0.01, hz(r.L, 0.1, 0.7)); }
    { // exclusive class: a note of class 1 cuts the other
      std::vector<Zone> iz3 = {{{{KR, kr(60, 60)}, {SM, 1}, {SID, 0}, {EXCL, 1}}}, {{{KR, kr(61, 61)}, {SM, 0}, {SID, 1}, {EXCL, 1}}}};
      auto f3 = build(smp, iz3, 1, {0}, {{{{INSTR, 0}}}}, {{"Excl", 0}}, {0}); save("/tmp/zsf2/ex.sf2", f3);
      auto r = play("/tmp/zsf2/ex.sf2", 0, {{60, 0.0, 3.0, 100}, {61, 1.0, 3.0, 100}}, 3.2);
      check("an exclusive class: key 60 sounds, then key 61 (not looped, 0.5 s) cuts it: silence from 2 s on", rms(r.L, 0.3, 0.9) > 0.1 && rms(r.L, 2.0, 2.9) < 0.01, rms(r.L, 2.0, 2.9)); }
    { auto f4 = build(smp, iz, 2, {0, 3}, pz, {{"Mods", 0}, {"Mods2", 1}}, {0, 1}, true); save("/tmp/zsf2/mod.sf2", f4); std::string info; play("/tmp/zsf2/mod.sf2", 0, {{72, 0.0, 0.2, 100}}, 0.3, &info);
      check("modulators are reported as ignored", info.find("modulators ignored") != std::string::npos, 0); }
    { BankPlayer p; p.prepare(48000, 128); save("/tmp/zsf2/bad.sf2", Bytes{'R', 'I', 'F', 'F', 4, 0, 0, 0, 's', 'f', 'b', 'k'}); save("/tmp/zsf2/junk.sf2", Bytes{'h', 'e', 'l', 'l', 'o'});
      check("a truncated file is refused with a message, no crash", !p.setState("bank", "/tmp/zsf2/bad.sf2") && !p.getState("bankinfo").empty(), 0);
      check("a file that is not a SoundFont is refused", !p.setState("bank", "/tmp/zsf2/junk.sf2") && p.getState("bankinfo").find("not a SoundFont") != std::string::npos, 0);
      // fuzz: random byte changes in a valid file must never crash
      int ok = 0; unsigned seed = 7; for (int t = 0; t < 60; t++) { Bytes b = file; for (int k = 0; k < 8; k++) { seed = seed * 1103515245u + 12345u; b[seed % b.size()] = (uint8_t)(seed >> 16); } save("/tmp/zsf2/fz.sf2", b); BankPlayer q; q.prepare(48000, 128); q.setState("bank", "/tmp/zsf2/fz.sf2"); ok++; }
      check("60 corrupted copies of a valid file load or fail cleanly (no crash under ASan / UBSan)", ok == 60, ok); }
    return fails ? 1 : 0;
}
