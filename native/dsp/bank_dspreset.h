// Decent Sampler (.dspreset) reader for Zedok Bank. The format is XML: <groups> (defaults) / <group> / <sample>.
// Supported: path, rootNote, loNote / hiNote, loVel / hiVel, start / end, loopStart / loopEnd / loopEnabled, tuning (semitones), volume (linear or "dB"), pan (-100..100),
// attack / decay / sustain / release (group level, inherited), ampVelTrack, pitchKeyTrack, trigger="release", seqMode (round_robin, random), seqPosition, tags / silencedByTags.
// Everything else (the <ui>, <effects>, <modulators>, <midi> bindings, .dslibrary archives...) is listed in Bank::info, never skipped silently.
#pragma once
#include <cctype>
#include <cstdlib>
#include <fstream>
#include <map>
#include <set>
#include <sstream>
#include "bank.h"
#include "bank_sfz.h"

namespace zdsp {

struct XmlNode { std::string name; std::map<std::string, std::string> attr; std::vector<XmlNode> kids; };

/** A small, bounded XML reader: elements, attributes, comments, CDATA, the XML declaration and the five standard entities; at most 20000 elements and 64 levels. */
struct XmlReader {
    std::string s; size_t pos = 0; int count = 0; std::string err;   // a copy: the reader must not depend on the caller's string staying alive
    explicit XmlReader(std::string t) : s(std::move(t)) {}
    static std::string decode(const std::string& v) {
        std::string o; for (size_t i = 0; i < v.size(); i++) { if (v[i] != '&') { o += v[i]; continue; }
            const size_t e = v.find(';', i); if (e == std::string::npos || e - i > 8) { o += v[i]; continue; } const std::string n = v.substr(i + 1, e - i - 1);
            if (n == "amp") o += '&'; else if (n == "lt") o += '<'; else if (n == "gt") o += '>'; else if (n == "quot") o += '"'; else if (n == "apos") o += '\''; else { o += v.substr(i, e - i + 1); } i = e; }
        return o;
    }
    void skipWs() { while (pos < s.size() && std::isspace((unsigned char)s[pos])) pos++; }
    bool skipMisc() {   // comments, <?...?>, <!DOCTYPE...>, CDATA between elements
        for (;;) { skipWs();
            if (s.compare(pos, 4, "<!--") == 0) { const size_t e = s.find("-->", pos + 4); if (e == std::string::npos) { err = "unterminated comment"; return false; } pos = e + 3; }
            else if (s.compare(pos, 2, "<?") == 0) { const size_t e = s.find("?>", pos + 2); if (e == std::string::npos) { err = "unterminated declaration"; return false; } pos = e + 2; }
            else if (s.compare(pos, 9, "<![CDATA[") == 0) { const size_t e = s.find("]]>", pos + 9); if (e == std::string::npos) { err = "unterminated CDATA"; return false; } pos = e + 3; }
            else if (s.compare(pos, 2, "<!") == 0) { const size_t e = s.find('>', pos + 2); if (e == std::string::npos) { err = "bad declaration"; return false; } pos = e + 1; }
            else return true; }
    }
    bool parseElement(XmlNode& n, int depth) {
        if (depth > 64) { err = "elements nested too deeply"; return false; } if (++count > 20000) { err = "too many elements"; return false; }
        if (pos >= s.size() || s[pos] != '<') { err = "expected '<' at " + std::to_string(pos); return false; } pos++;
        size_t b = pos; while (pos < s.size() && !std::isspace((unsigned char)s[pos]) && s[pos] != '>' && s[pos] != '/') pos++; n.name = s.substr(b, pos - b); if (n.name.empty()) { err = "empty element name"; return false; }
        for (;;) { skipWs(); if (pos >= s.size()) { err = "unexpected end inside <" + n.name + ">"; return false; }
            if (s[pos] == '/') { if (s.compare(pos, 2, "/>") != 0) { err = "bad '/' in <" + n.name + ">"; return false; } pos += 2; return true; }
            if (s[pos] == '>') { pos++; break; }
            b = pos; while (pos < s.size() && s[pos] != '=' && !std::isspace((unsigned char)s[pos]) && s[pos] != '>' && s[pos] != '/') pos++; std::string key = s.substr(b, pos - b); skipWs();
            if (pos >= s.size() || s[pos] != '=') { err = "attribute '" + key + "' has no value"; return false; } pos++; skipWs();
            if (pos >= s.size() || (s[pos] != '"' && s[pos] != '\'')) { err = "attribute '" + key + "' is not quoted"; return false; } const char q = s[pos++]; const size_t e = s.find(q, pos); if (e == std::string::npos) { err = "unterminated attribute"; return false; }
            n.attr[key] = decode(s.substr(pos, e - pos)); pos = e + 1; }
        for (;;) { if (!skipMisc()) return false; if (pos >= s.size()) { err = "missing </" + n.name + ">"; return false; }
            if (s.compare(pos, 2, "</") == 0) { const size_t e = s.find('>', pos); if (e == std::string::npos) { err = "bad closing tag"; return false; } pos = e + 1; return true; }
            if (s[pos] == '<') { XmlNode k; if (!parseElement(k, depth + 1)) return false; n.kids.push_back(std::move(k)); }
            else { const size_t e = s.find('<', pos); if (e == std::string::npos) { err = "missing </" + n.name + ">"; return false; } pos = e; } }   // text between elements: ignored
    }
    bool parse(XmlNode& root) { if (!skipMisc()) return false; if (pos >= s.size()) { err = "empty file"; return false; } return parseElement(root, 0); }
};

struct DspParser {
    SfzParser::Loader load; std::set<std::string> ignored; int samples = 0, missing = 0, skipped = 0; std::map<std::string, int> tagIds;
    static float num(const std::map<std::string, std::string>& a, const char* k, float d) { auto it = a.find(k); if (it == a.end()) return d; char* e = nullptr; const float v = std::strtof(it->second.c_str(), &e); return e == it->second.c_str() ? d : v; }
    static bool has(const std::map<std::string, std::string>& a, const char* k) { return a.count(k) > 0; }
    static std::string get(const std::map<std::string, std::string>& a, const char* k) { auto it = a.find(k); return it == a.end() ? "" : it->second; }
    /** A Decent Sampler volume: "3dB" / "-6 dB" are decibels, a plain number is a linear amplitude. */
    static float volumeDb(const std::string& v, float d) {
        if (v.empty()) return d; char* e = nullptr; const float x = std::strtof(v.c_str(), &e); if (e == v.c_str()) return d;
        std::string rest = SfzParser::lower(SfzParser::trim(std::string(e))); if (rest == "db") return x; return x <= 1e-5f ? -96.f : 20.f * std::log10(x);
    }
    int tagId(const std::string& list) { const size_t c = list.find(','); const std::string t = SfzParser::trim(list.substr(0, c)); if (t.empty()) return 0; if (c != std::string::npos) ignored.insert("several tags in one group (only the first is used)"); auto it = tagIds.find(t); if (it != tagIds.end()) return it->second; const int id = (int)tagIds.size() + 1; tagIds[t] = id; return id; }

    struct Defaults { std::map<std::string, std::string> a; };
    static std::map<std::string, std::string> merged(const std::map<std::string, std::string>& base, const std::map<std::string, std::string>& over) { auto m = base; for (auto& kv : over) m[kv.first] = kv.second; return m; }

    std::shared_ptr<Bank> parse(const XmlNode& root, const std::string& dir, const std::string& name) {
        auto bank = std::make_shared<Bank>(); bank->name = name;
        if (root.name != "DecentSampler") { ignored.insert("root element is <" + root.name + ">, not <DecentSampler>"); }
        for (const auto& k : root.kids) { if (k.name == "groups") continue; if (k.name == "ui" || k.name == "effects" || k.name == "modulators" || k.name == "midi" || k.name == "tags" || k.name == "keyboard") ignored.insert("<" + k.name + ">"); else ignored.insert("<" + k.name + ">"); }
        for (const auto& gs : root.kids) if (gs.name == "groups") {
            for (const auto& k : gs.kids) if (k.name != "group") ignored.insert("<" + k.name + "> inside <groups>");
            for (const auto& g : gs.kids) if (g.name == "group") addGroup(*bank, merged(gs.attr, {}), g, dir);
        }
        std::string info = std::to_string(bank->zones.size()) + " samples";
        if (skipped) info += ", " + std::to_string(skipped) + " skipped (no path)"; if (missing) info += ", " + std::to_string(missing) + " sample files not found";
        if (!ignored.empty()) { info += "; not supported (ignored): "; int c = 0; for (const auto& o : ignored) { if (c++) info += ", "; if (c > 24) { info += "..."; break; } info += o; } }
        bank->info = info; return bank;
    }
    void addGroup(Bank& bank, const std::map<std::string, std::string>& base, const XmlNode& g, const std::string& dir) {
        const auto ga = merged(base, g.attr);
        static const std::set<std::string> known = {"path", "rootNote", "loNote", "hiNote", "loVel", "hiVel", "start", "end", "loopStart", "loopEnd", "loopEnabled", "tuning", "volume", "pan", "attack", "decay", "sustain", "release",
            "ampVelTrack", "pitchKeyTrack", "trigger", "seqMode", "seqPosition", "tags", "silencedByTags", "name", "enabled", "loopCrossfade", "loopCrossfadeMode", "glideTime", "pitchKeyTrack", "attackCurve", "decayCurve", "releaseCurve", "ampVelTrack"};
        for (const auto& kv : ga) if (!known.count(kv.first)) ignored.insert(kv.first);
        for (const auto& k : g.kids) if (k.name != "sample") ignored.insert("<" + k.name + "> inside <group>");
        int seqMax = 1; const std::string seqMode = SfzParser::lower(get(ga, "seqMode"));
        std::vector<const XmlNode*> members; for (const auto& k : g.kids) if (k.name == "sample") members.push_back(&k);
        if (seqMode == "round_robin" || seqMode == "random") for (auto* m : members) seqMax = std::max(seqMax, (int)num(merged(ga, m->attr), "seqPosition", 1.f));
        else if (!seqMode.empty() && seqMode != "always") ignored.insert("seqMode=" + seqMode);
        for (auto* m : members) {
            const auto a = merged(ga, m->attr); samples++;
            if (SfzParser::lower(get(a, "enabled")) == "false") continue;
            const std::string path = get(a, "path"); if (path.empty()) { skipped++; continue; }
            BankZone z; z.s = load ? load(SfzParser::joinPath(dir, path)) : nullptr; if (!z.s) { missing++; continue; }
            auto noteOr = [&](const char* k, int d) { if (!has(a, k)) return d; const int n = SfzParser::noteOf(get(a, k)); return n < 0 ? d : n; };
            z.root = noteOr("rootNote", 60); z.lokey = noteOr("loNote", 0); z.hikey = noteOr("hiNote", 127); z.lovel = std::max(1, (int)num(a, "loVel", 0.f)); z.hivel = (int)num(a, "hiVel", 127.f);
            z.tune = num(a, "tuning", 0.f) * 100.f; z.volDb = volumeDb(get(a, "volume"), 0.f); z.pan = std::max(-1.f, std::min(1.f, num(a, "pan", 0.f) / 100.f));
            z.veltrack = std::max(0.f, std::min(1.f, num(a, "ampVelTrack", 1.f))); z.keytrack = SfzParser::lower(get(a, "pitchKeyTrack")) == "0" ? 0.f : 100.f * num(a, "pitchKeyTrack", 1.f);
            const int64_t N = z.s->n; z.offset = (int64_t)num(a, "start", 0.f); z.end = (int64_t)num(a, "end", 0.f);
            z.loopStart = (int64_t)num(a, "loopStart", 0.f); z.loopEnd = std::min<int64_t>((int64_t)num(a, "loopEnd", (float)(N - 3)), N - 3);
            z.loop = SfzParser::lower(get(a, "loopEnabled")) == "true" && z.loopEnd > z.loopStart ? kLoopContinuous : kLoopOff;
            z.attack = num(a, "attack", 0.f); z.decay = num(a, "decay", 0.f); z.sustain = std::max(0.f, std::min(1.f, num(a, "sustain", 1.f))); z.release = std::max(0.001f, num(a, "release", 0.05f));
            z.onRelease = SfzParser::lower(get(a, "trigger")) == "release";
            if (seqMode == "round_robin") { z.seqLen = seqMax; z.seqPos = std::max(1, (int)num(a, "seqPosition", 1.f)); }
            else if (seqMode == "random") { const int p = std::max(1, (int)num(a, "seqPosition", 1.f)); z.loRand = (float)(p - 1) / seqMax; z.hiRand = (float)p / seqMax; }
            z.group = tagId(get(a, "tags")); z.offBy = tagId(get(a, "silencedByTags"));
            bank.zones.push_back(std::move(z));
        }
    }
};

/** Loads a .dspreset and its WAV samples from disk. */
inline std::shared_ptr<Bank> loadDspresetFile(const std::string& path, const std::function<bool(const std::string&, std::vector<float>&, int&)>& readWav, double maxMegabytes, std::string& err) {
    std::ifstream f(path, std::ios::binary); if (!f) { err = "cannot open " + path; return nullptr; }
    std::stringstream ss; ss << f.rdbuf(); const std::string text = ss.str(); if (text.size() > 16 * 1024 * 1024) { err = "the preset file is too large"; return nullptr; }
    XmlNode root; XmlReader xr(text); if (!xr.parse(root)) { err = "not a valid Decent Sampler preset: " + xr.err; return nullptr; }
    std::map<std::string, std::shared_ptr<const BankSample>> cache; double mb = 0; bool tooBig = false; int unreadable = 0;
    DspParser p;
    p.load = [&](const std::string& sp) -> std::shared_ptr<const BankSample> {
        auto it = cache.find(sp); if (it != cache.end()) return it->second; if (tooBig) return nullptr;
        std::vector<float> st; int rate = 0; if (!readWav(sp, st, rate) || rate <= 0 || st.size() < 8) { unreadable++; return nullptr; }
        mb += st.size() * 4.0 / 1048576.0; if (mb > maxMegabytes) { tooBig = true; return nullptr; }
        auto b = std::make_shared<BankSample>(); b->n = (int)(st.size() / 2); b->rate = rate; b->L.resize(b->n); b->R.resize(b->n);
        for (int i = 0; i < b->n; i++) { b->L[i] = st[(size_t)i * 2]; b->R[i] = st[(size_t)i * 2 + 1]; }
        cache[sp] = b; return b; };
    const size_t k = path.find_last_of("/\\"); auto bank = p.parse(root, SfzParser::dirOf(path), k == std::string::npos ? path : path.substr(k + 1)); bank->megabytes = mb;
    if (tooBig) bank->info += "; STOPPED: the samples need more than " + std::to_string((int)maxMegabytes) + " MB of memory";
    if (unreadable) bank->info += "; " + std::to_string(unreadable) + " samples could not be read (only WAV files are supported yet)";
    if (bank->zones.empty()) { err = "no playable sample in " + bank->name + (bank->info.empty() ? "" : " (" + bank->info + ")"); return nullptr; }
    return bank;
}

}  // namespace zdsp
