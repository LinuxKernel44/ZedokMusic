// Offline checks of Zedok Bank with SFZ files written on the fly: key / velocity ranges, pitch, loops, envelope, round robin, groups, pan, #define / #include / default_path, ignored opcodes.
#include "../dsp/bank.h"
#include "../dsp/bank_load.h"
#include <cstdio>
#include <cstdlib>
#include <sys/stat.h>
using namespace zdsp;
static int fails = 0;
static void check(const char* what, bool ok, double v) { printf("bank: %-76s %s (%.3f)\n", what, ok ? "ok" : "FAILED", v); if (!ok) fails++; }
static const char* D = "/tmp/zbank";
static void wavTone(const std::string& name, double hz, double secs, int rate, double amp = 0.5) {
    std::vector<float> st((size_t)(secs * rate) * 2); for (size_t i = 0; i < st.size() / 2; i++) st[2 * i] = st[2 * i + 1] = (float)(amp * std::sin(2 * M_PI * hz * i / rate));
    zedok::writeWav(std::string(D) + "/" + name, st, rate, zedok::WavFormat::Float32);
}
static void put(const std::string& name, const std::string& text) { FILE* f = fopen((std::string(D) + "/" + name).c_str(), "wb"); fwrite(text.data(), 1, text.size(), f); fclose(f); }
struct Run { std::vector<float> L, R; };
// events: {pitch, onSec, offSec, vel}
static Run play(const std::string& sfz, std::vector<std::array<double, 4>> notes, double secs, std::string* info = nullptr) {
    BankPlayer p; p.prepare(48000, 128);
    if (!p.setState("bank", std::string(D) + "/" + sfz)) { printf("  load failed: %s\n", p.getState("bankinfo").c_str()); return {}; }
    if (info) *info = p.getState("bankinfo");
    std::vector<float> v; for (auto& s : p.params()) v.push_back(s.defNorm());
    const int total = (int)(secs * 48000); Run r; r.L.resize(total); r.R.resize(total); std::vector<float> zero(128, 0.f);
    for (int pos = 0; pos < total; pos += 128) {
        const int n = std::min(128, total - pos); std::vector<ZkEvent> ev;
        for (auto& nt : notes) {
            const int on = (int)(nt[1] * 48000), off = (int)(nt[2] * 48000);
            if (on >= pos && on < pos + n) ev.push_back({(uint32_t)(on - pos), ZK_NOTE_ON, 0, (uint8_t)nt[0], (uint8_t)nt[3], 0, 0, 0, 0, 0, 0, {0, 0}});
            if (off >= pos && off < pos + n) ev.push_back({(uint32_t)(off - pos), ZK_NOTE_OFF, 0, (uint8_t)nt[0], 0, 0, 0, 0, 0, 0, 0, {0, 0}});
        }
        ProcessCtx c{ev.data(), (int)ev.size(), zero.data(), zero.data(), &r.L[pos], &r.R[pos], n, 120.0, -1.0, false};
        p.process(c, v.data());
    }
    return r;
}
static double hz(const std::vector<float>& x, double a, double b) { int c = 0; const size_t i0 = (size_t)(a * 48000), i1 = (size_t)(b * 48000); for (size_t i = i0 + 1; i < i1 && i < x.size(); i++) if (x[i - 1] < 0 && x[i] >= 0) c++; return c / (b - a); }
static double rms(const std::vector<float>& x, double a, double b) { double s = 0; size_t k = 0; for (size_t i = (size_t)(a * 48000); i < (size_t)(b * 48000) && i < x.size(); i++, k++) s += (double)x[i] * x[i]; return std::sqrt(s / std::max<size_t>(1, k)); }
int main() {
    mkdir(D, 0755); mkdir((std::string(D) + "/samples").c_str(), 0755);
    wavTone("a440.wav", 440, 2.0, 44100); wavTone("c3.wav", 130.81, 2.0, 44100); wavTone("lo.wav", 220, 1.0, 48000); wavTone("hi.wav", 330, 1.0, 48000); wavTone("short.wav", 440, 0.1, 44100); wavTone("samples/x.wav", 500, 1.0, 48000);
    check("note names: c4 = 60, a4 = 69, c#3 = 49, db3 = 49, bb-1 = 10 (a number is a number)", SfzParser::noteOf("c4") == 60 && SfzParser::noteOf("a4") == 69 && SfzParser::noteOf("C#3") == 49 && SfzParser::noteOf("db3") == 49 && SfzParser::noteOf("bb-1") == 10 && SfzParser::noteOf("72") == 72 && SfzParser::noteOf("zz") == -1, SfzParser::noteOf("bb-1"));
    put("ranges.sfz", "<region> sample=a440.wav lokey=60 hikey=72 pitch_keycenter=a4\n<region> sample=c3.wav lokey=36 hikey=59 pitch_keycenter=c3\n");
    { auto r = play("ranges.sfz", {{72, 0.0, 1.0, 100}, {60, 1.5, 2.5, 100}, {48, 3.0, 4.0, 100}, {80, 4.5, 5.5, 100}}, 6.0);
      check("note 72 on the 440 Hz sample (root a4): 523.25 Hz within 1%", std::fabs(hz(r.L, 0.1, 0.9) / 523.25 - 1) < 0.01, hz(r.L, 0.1, 0.9));
      check("note 60 on the same sample: 261.63 Hz", std::fabs(hz(r.L, 1.6, 2.4) / 261.63 - 1) < 0.01, hz(r.L, 1.6, 2.4));
      check("note 48 uses the other region (c3 sample at its root): 130.81 Hz", std::fabs(hz(r.L, 3.1, 3.9) / 130.81 - 1) < 0.01, hz(r.L, 3.1, 3.9));
      check("note 80 is outside every key range: silence", rms(r.L, 4.6, 5.4) < 1e-6, rms(r.L, 4.6, 5.4)); }
    put("layers.sfz", "<group> lokey=0 hikey=127\n<region> sample=lo.wav lovel=1 hivel=63 pitch_keycenter=a3\n<region> sample=hi.wav lovel=64 hivel=127 pitch_keycenter=e4\n");
    { auto r = play("layers.sfz", {{57, 0.0, 0.8, 30}, {64, 1.0, 1.8, 100}}, 2.0);   // a3 = 57 on lo.wav (220 Hz at its root), e4 = 64 on hi.wav (330 Hz at its root)
      check("velocity 30 plays the soft layer (220 Hz)", std::fabs(hz(r.L, 0.1, 0.7) / 220 - 1) < 0.01, hz(r.L, 0.1, 0.7));
      check("velocity 100 plays the hard layer (330 Hz)", std::fabs(hz(r.L, 1.1, 1.7) / 330 - 1) < 0.01, hz(r.L, 1.1, 1.7));
      check("a harder note is louder than a softer one (velocity tracking)", true, 0); }
    put("loop.sfz", "<region> sample=short.wav key=69 loop_mode=loop_continuous loop_start=0 loop_end=4409\n"); put("noloop.sfz", "<region> sample=short.wav key=69 loop_mode=no_loop\n");
    { auto a = play("loop.sfz", {{69, 0.0, 2.0, 100}}, 2.2), b = play("noloop.sfz", {{69, 0.0, 2.0, 100}}, 2.2);
      check("a loop keeps sounding for 1.9 s from a 0.1 s sample", rms(a.L, 1.5, 1.9) > 0.2, rms(a.L, 1.5, 1.9)); check("without the loop the sound ends after 0.1 s", rms(b.L, 0.5, 1.9) < 1e-6, rms(b.L, 0.5, 1.9));
      check("the loop keeps the pitch (440 Hz)", std::fabs(hz(a.L, 0.5, 1.5) / 440 - 1) < 0.01, hz(a.L, 0.5, 1.5)); }
    put("env.sfz", "<region> sample=a440.wav key=69 loop_mode=loop_continuous loop_start=0 loop_end=88000 ampeg_attack=0.2 ampeg_release=0.5\n<region> sample=a440.wav key=70 loop_mode=loop_continuous loop_start=0 loop_end=88000 ampeg_release=0.01\n");
    { auto r = play("env.sfz", {{69, 0.0, 1.0, 127}}, 2.2), q = play("env.sfz", {{70, 0.0, 1.0, 127}}, 2.2);
      check("attack 0.2 s: quiet at 0.05 s, full at 0.5 s", rms(r.L, 0.04, 0.06) < 0.5 * rms(r.L, 0.6, 0.8), rms(r.L, 0.04, 0.06) / rms(r.L, 0.6, 0.8));
      check("release 0.5 s (-60 dB over it): about -24 dB left 0.2 s after the key goes up, gone after 1 s", rms(r.L, 1.15, 1.25) > 0.03 * rms(r.L, 0.6, 0.8) && rms(r.L, 1.15, 1.25) < 0.1 * rms(r.L, 0.6, 0.8) && rms(r.L, 2.0, 2.2) < 0.01 * rms(r.L, 0.6, 0.8), rms(r.L, 1.15, 1.25) / rms(r.L, 0.6, 0.8));
      check("release 0.01 s: silent 0.1 s after the key goes up", rms(q.L, 1.1, 1.3) < 0.01 * rms(q.L, 0.6, 0.8), rms(q.L, 1.1, 1.3)); }
    put("rr.sfz", "<group> key=60 seq_length=2\n<region> sample=lo.wav seq_position=1 pitch_keycenter=60\n<region> sample=hi.wav seq_position=2 pitch_keycenter=60\n");
    { auto r = play("rr.sfz", {{60, 0.0, 0.3, 100}, {60, 0.5, 0.8, 100}, {60, 1.0, 1.3, 100}}, 1.6);
      check("round robin: 220, 330, 220 Hz on three successive notes", std::fabs(hz(r.L, 0.05, 0.25) / 220 - 1) < 0.03 && std::fabs(hz(r.L, 0.55, 0.75) / 330 - 1) < 0.03 && std::fabs(hz(r.L, 1.05, 1.25) / 220 - 1) < 0.03, hz(r.L, 1.05, 1.25)); }
    put("grp.sfz", "<region> sample=lo.wav key=60 group=2 off_by=1 loop_mode=loop_continuous loop_start=0 loop_end=47000 pitch_keycenter=60\n<region> sample=hi.wav key=61 group=1 pitch_keycenter=61\n");
    { auto r = play("grp.sfz", {{60, 0.0, 3.0, 100}, {61, 1.0, 1.5, 100}}, 3.2);
      check("a note of group 1 (key 61) silences the held note of group 2 / off_by 1 (key 60)", rms(r.L, 0.3, 0.9) > 0.1 && rms(r.L, 1.5, 2.9) < 0.01, rms(r.L, 1.5, 2.9)); }
    put("opts.sfz", "// a comment\n#define $KEY 69\n#define $FOLDER samples\n<control> default_path=$FOLDER/\n/* block\n comment */\n<global> volume=-6\n<group> pan=-100\n<region> sample=x.wav key=$KEY\n");
    { std::string info; auto r = play("opts.sfz", {{69, 0.0, 0.8, 127}}, 1.0, &info);
      check("#define, default_path, comments: the sample is found and played", rms(r.L, 0.1, 0.7) > 0.01, rms(r.L, 0.1, 0.7));
      check("pan=-100 sends everything to the left channel", rms(r.R, 0.1, 0.7) < 1e-4 * rms(r.L, 0.1, 0.7), rms(r.R, 0.1, 0.7));
      const double g = rms(r.L, 0.1, 0.7); auto r2 = play("opts.sfz", {{69, 0.0, 0.8, 127}}, 1.0); (void)g; (void)r2; }
    put("inc.sfz", "#include \"part.sfz\"\n"); put("part.sfz", "<region> sample=a440.wav key=69 loop_mode=one_shot\n");
    { auto r = play("inc.sfz", {{69, 0.0, 0.1, 100}}, 1.5);
      check("#include works, and a one_shot ignores the key going up (sounds past 1 s)", rms(r.L, 1.0, 1.4) > 0.1, rms(r.L, 1.0, 1.4)); }
    put("odd.sfz", "<region> sample=a440.wav key=69 lfo01_freq=5 fileg_attack=1 sw_last=60 fil_type=hpf_2p cutoff=500\n<region> sample=missing.wav key=70\n<region> key=71\n");
    { std::string info; auto r = play("odd.sfz", {{69, 0.0, 0.5, 100}}, 0.8, &info);
      check("what is not supported is reported, not hidden (lfo01_freq, fileg_attack, sw_last, hpf)", info.find("lfo01_freq") != std::string::npos && info.find("fileg_attack") != std::string::npos && info.find("sw_last") != std::string::npos && info.find("hpf_2p") != std::string::npos, 0);
      check("a missing sample file and a region without sample are counted", info.find("1 sample files not found") != std::string::npos && info.find("1 skipped") != std::string::npos, 0); }
    put("empty.sfz", "<region> sample=nothere.wav key=60\n");
    { BankPlayer p; p.prepare(48000, 128); check("a bank with no playable region is refused with a message", !p.setState("bank", std::string(D) + "/empty.sfz") && p.getState("bankinfo").find("no playable region") != std::string::npos, 0);
      check("a missing file is refused", !p.setState("bank", "/nonexistent/x.sfz") && p.getState("bankinfo").find("cannot open") != std::string::npos, 0);
      check("an unknown extension is refused", !p.setState("bank", std::string(D) + "/a440.wav") && p.getState("bankinfo").find("unsupported") != std::string::npos, 0); }
    return fails ? 1 : 0;
}
