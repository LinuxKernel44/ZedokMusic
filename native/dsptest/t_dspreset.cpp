// Offline checks of the Decent Sampler reader and of Zedok Bank playing it (presets written on the fly).
#include "../dsp/bank.h"
#include "../dsp/bank_load.h"
#include <array>
#include <cstdio>
#include <sys/stat.h>
using namespace zdsp;
static int fails = 0;
static void check(const char* what, bool ok, double v) { printf("dspreset: %-78s %s (%.3f)\n", what, ok ? "ok" : "FAILED", v); if (!ok) fails++; }
static const char* D = "/tmp/zdsp";
static void wavTone(const std::string& name, double hz, double secs, int rate) { std::vector<float> st((size_t)(secs * rate) * 2); for (size_t i = 0; i < st.size() / 2; i++) st[2 * i] = st[2 * i + 1] = (float)(0.5 * std::sin(2 * M_PI * hz * i / rate)); zedok::writeWav(std::string(D) + "/" + name, st, rate, zedok::WavFormat::Float32); }
static void put(const std::string& name, const std::string& text) { FILE* f = fopen((std::string(D) + "/" + name).c_str(), "wb"); fwrite(text.data(), 1, text.size(), f); fclose(f); }
struct Run { std::vector<float> L, R; };
static Run play(const std::string& file, std::vector<std::array<double, 4>> notes, double secs, std::string* info = nullptr) {
    BankPlayer p; p.prepare(48000, 128);
    if (!p.setState("bank", std::string(D) + "/" + file)) { printf("  load failed: %s\n", p.getState("bankinfo").c_str()); return {}; }
    if (info) *info = p.getState("bankinfo");
    std::vector<float> v; for (auto& s : p.params()) v.push_back(s.defNorm());
    const int total = (int)(secs * 48000); Run r; r.L.resize(total); r.R.resize(total); std::vector<float> zero(128, 0.f);
    for (int pos = 0; pos < total; pos += 128) { const int n = std::min(128, total - pos); std::vector<ZkEvent> ev;
        for (auto& nt : notes) { const int on = (int)(nt[1] * 48000), off = (int)(nt[2] * 48000);
            if (on >= pos && on < pos + n) ev.push_back({(uint32_t)(on - pos), ZK_NOTE_ON, 0, (uint8_t)nt[0], (uint8_t)nt[3], 0, 0, 0, 0, 0, 0, {0, 0}});
            if (off >= pos && off < pos + n) ev.push_back({(uint32_t)(off - pos), ZK_NOTE_OFF, 0, (uint8_t)nt[0], 0, 0, 0, 0, 0, 0, 0, {0, 0}}); }
        ProcessCtx c{ev.data(), (int)ev.size(), zero.data(), zero.data(), &r.L[pos], &r.R[pos], n, 120.0, -1.0, false}; p.process(c, v.data()); }
    return r;
}
static double hz(const std::vector<float>& x, double a, double b) { int c = 0; for (size_t i = (size_t)(a * 48000) + 1; i < (size_t)(b * 48000) && i < x.size(); i++) if (x[i - 1] < 0 && x[i] >= 0) c++; return c / (b - a); }
static double rms(const std::vector<float>& x, double a, double b) { double s = 0; size_t k = 0; for (size_t i = (size_t)(a * 48000); i < (size_t)(b * 48000) && i < x.size(); i++, k++) s += (double)x[i] * x[i]; return std::sqrt(s / std::max<size_t>(1, k)); }
int main() {
    mkdir(D, 0755); mkdir((std::string(D) + "/Samples").c_str(), 0755);
    wavTone("a440.wav", 440, 2.0, 44100); wavTone("Samples/lo.wav", 220, 1.0, 48000); wavTone("Samples/hi.wav", 330, 1.0, 48000);
    // XML reader
    { XmlNode n; std::string t = "<?xml version=\"1.0\"?><!-- c --><A x='1' y=\"a&amp;b\"><B/><C z=\"2\"><![CDATA[ <ignored> ]]><D/></C>text</A>"; XmlReader r(t);
      check("XML: declaration, comment, quotes, entities, CDATA, nesting and self-closing tags", r.parse(n) && n.name == "A" && n.attr["y"] == "a&b" && n.kids.size() == 2 && n.kids[1].kids.size() == 1 && n.kids[1].attr["z"] == "2", n.kids.size()); }
    { int bad = 0; for (const char* t : {"", "<a", "<a b>", "<a b=1/>", "<a></b", "<a><b></a>", "<!-- x", "<a b=\"x/>"}) { XmlNode n; XmlReader r(t); if (!r.parse(n) && !r.err.empty()) bad++; } check("XML: eight broken inputs are refused with a message", bad == 8, bad);
      std::string deep; for (int i = 0; i < 100; i++) deep += "<a>"; XmlNode n; XmlReader r(deep); check("XML: 100 nested elements are refused (not a stack overflow)", !r.parse(n), 0); }
    check("volume: 0.5 linear = -6.02 dB, '3dB' = 3, '-6 dB' = -6, 0 = silent (-96)", std::fabs(DspParser::volumeDb("0.5", 0) + 6.02f) < 0.01f && DspParser::volumeDb("3dB", 0) == 3.f && DspParser::volumeDb("-6 dB", 0) == -6.f && DspParser::volumeDb("0", 0) == -96.f, DspParser::volumeDb("0.5", 0));
    put("a.dspreset", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<DecentSampler minVersion=\"1.0.0\">\n <ui><tab name=\"main\"/></ui>\n <groups attack=\"0.0\" release=\"0.01\">\n  <group name=\"layers\">\n   <sample path=\"Samples/lo.wav\" rootNote=\"57\" loNote=\"0\" hiNote=\"127\" loVel=\"1\" hiVel=\"63\"/>\n   <sample path=\"Samples/hi.wav\" rootNote=\"e4\" loNote=\"0\" hiNote=\"127\" loVel=\"64\" hiVel=\"127\" tuning=\"0\"/>\n  </group>\n </groups>\n <effects><effect type=\"lowpass\" frequency=\"2000\"/></effects>\n</DecentSampler>\n");
    { std::string info; auto r = play("a.dspreset", {{57, 0.0, 0.8, 30}, {64, 1.0, 1.8, 100}}, 2.0, &info);
      check("velocity 30 plays the soft sample (220 Hz at its root a3 = 57)", std::fabs(hz(r.L, 0.1, 0.7) / 220 - 1) < 0.01, hz(r.L, 0.1, 0.7));
      check("velocity 100 plays the hard sample (330 Hz at its root e4 = 64; the note name is understood)", std::fabs(hz(r.L, 1.1, 1.7) / 330 - 1) < 0.01, hz(r.L, 1.1, 1.7));
      check("the group's release is inherited (0.01 s: gone 0.1 s after the key goes up)", rms(r.L, 0.95, 0.99) < 0.01 * rms(r.L, 0.1, 0.5), rms(r.L, 0.95, 0.99) / rms(r.L, 0.1, 0.5));
      check("<ui> and <effects> are reported as ignored, not hidden", info.find("<ui>") != std::string::npos && info.find("<effects>") != std::string::npos && info.find("2 samples") != std::string::npos, 0); }
    put("pitch.dspreset", "<DecentSampler><groups><group tuning=\"12\" volume=\"-6dB\" pan=\"-100\"><sample path=\"a440.wav\" rootNote=\"69\" loNote=\"60\" hiNote=\"60\" loopEnabled=\"true\" loopStart=\"100\" loopEnd=\"80000\"/></group></groups></DecentSampler>");
    { auto r = play("pitch.dspreset", {{60, 0.0, 2.5, 100}}, 3.0); const double a440 = 440.0;
      check("group tuning +12 semitones and a looped sample: note 60 on an a4 sample + 12 = 261.63 * 2 * (440 / 440 at 69 -> -9 st) = 523.25 Hz", std::fabs(hz(r.L, 0.5, 2.0) / (a440 * std::exp2((60 - 69 + 12) / 12.0)) - 1) < 0.01, hz(r.L, 0.5, 2.0));
      check("a loop keeps sounding past the sample length (1.8 s long played for 2.5 s)", rms(r.L, 2.2, 2.4) > 0.05, rms(r.L, 2.2, 2.4));
      check("pan=-100 puts the sound on the left and volume -6 dB lowers it", rms(r.R, 0.5, 2.0) < 1e-4 * rms(r.L, 0.5, 2.0), rms(r.R, 0.5, 2.0)); }
    put("rr.dspreset", "<DecentSampler><groups seqMode=\"round_robin\"><group><sample path=\"Samples/lo.wav\" rootNote=\"60\" seqPosition=\"1\"/><sample path=\"Samples/hi.wav\" rootNote=\"60\" seqPosition=\"2\"/></group></groups></DecentSampler>");
    { auto r = play("rr.dspreset", {{60, 0.0, 0.3, 100}, {60, 0.5, 0.8, 100}, {60, 1.0, 1.3, 100}}, 1.6);
      check("round robin: 220, 330, 220 Hz on three notes", std::fabs(hz(r.L, 0.05, 0.25) / 220 - 1) < 0.03 && std::fabs(hz(r.L, 0.55, 0.75) / 330 - 1) < 0.03 && std::fabs(hz(r.L, 1.05, 1.25) / 220 - 1) < 0.03, hz(r.L, 0.55, 0.75)); }
    put("tags.dspreset", "<DecentSampler><groups><group tags=\"open\" silencedByTags=\"closed\" loopEnabled=\"true\" loopStart=\"10\" loopEnd=\"40000\"><sample path=\"Samples/lo.wav\" rootNote=\"60\" loNote=\"60\" hiNote=\"60\"/></group><group tags=\"closed\"><sample path=\"Samples/hi.wav\" rootNote=\"61\" loNote=\"61\" hiNote=\"61\"/></group></groups></DecentSampler>");
    { auto r = play("tags.dspreset", {{60, 0.0, 3.0, 100}, {61, 1.0, 1.5, 100}}, 3.2);
      check("tags / silencedByTags: the closed hat (61) cuts the open one (60)", rms(r.L, 0.3, 0.9) > 0.1 && rms(r.L, 2.0, 2.9) < 0.01, rms(r.L, 2.0, 2.9)); }
    put("rel.dspreset", "<DecentSampler><groups><group><sample path=\"Samples/lo.wav\" rootNote=\"60\" loNote=\"60\" hiNote=\"60\" loopEnabled=\"true\" loopStart=\"10\" loopEnd=\"40000\"/><sample path=\"Samples/hi.wav\" rootNote=\"60\" loNote=\"60\" hiNote=\"60\" trigger=\"release\"/></group></groups></DecentSampler>");
    { auto r = play("rel.dspreset", {{60, 0.0, 0.5, 100}}, 1.2);
      check("trigger=release plays a sample when the key goes up (330 Hz after 0.5 s)", std::fabs(hz(r.L, 0.6, 0.9) / 330 - 1) < 0.03, hz(r.L, 0.6, 0.9)); }
    put("odd.dspreset", "<DecentSampler><midi><note/></midi><groups><group glide=\"1\" weird=\"x\"><sample path=\"Samples/lo.wav\" rootNote=\"60\"/><sample path=\"nothere.wav\"/><sample rootNote=\"1\"/></group></groups></DecentSampler>");
    { std::string info; play("odd.dspreset", {{60, 0.0, 0.3, 100}}, 0.5, &info);
      check("unknown attributes and elements, a missing file and a sample without path are all reported", info.find("<midi>") != std::string::npos && info.find("weird") != std::string::npos && info.find("1 sample files not found") != std::string::npos && info.find("1 skipped") != std::string::npos, 0); }
    put("bad.dspreset", "<DecentSampler><groups>"); put("none.dspreset", "<DecentSampler><groups><group><sample path=\"nope.wav\"/></group></groups></DecentSampler>");
    { BankPlayer p; p.prepare(48000, 128);
      check("a broken XML file is refused with a message", !p.setState("bank", std::string(D) + "/bad.dspreset") && p.getState("bankinfo").find("not a valid") != std::string::npos, 0);
      check("a preset with no playable sample is refused", !p.setState("bank", std::string(D) + "/none.dspreset") && p.getState("bankinfo").find("no playable sample") != std::string::npos, 0); }
    return fails ? 1 : 0;
}
