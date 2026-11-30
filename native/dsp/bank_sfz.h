// SFZ reader for Zedok Bank: <control> <global> <master> <group> <region>, #define / #include, and the common opcodes (see handled() for the list).
// Everything else is counted and reported in Bank::info, never silently dropped.
#pragma once
#include <cctype>
#include <cstdlib>
#include <fstream>
#include <functional>
#include <map>
#include <set>
#include <sstream>
#include "bank.h"

namespace zdsp {

struct SfzParser {
    using Loader = std::function<std::shared_ptr<const BankSample>(const std::string& path)>;
    using Reader = std::function<bool(const std::string& path, std::string& text)>;   // for #include
    Loader load; Reader read;
    std::map<std::string, std::string> defs;
    std::set<std::string> ignored; int regions = 0, skipped = 0, missing = 0; std::string defaultPath;

    static std::string lower(std::string s) { for (auto& c : s) c = (char)std::tolower((unsigned char)c); return s; }
    static std::string trim(const std::string& s) { size_t a = 0, b = s.size(); while (a < b && std::isspace((unsigned char)s[a])) a++; while (b > a && std::isspace((unsigned char)s[b - 1])) b--; return s.substr(a, b - a); }
    static std::string dirOf(const std::string& p) { const size_t k = p.find_last_of("/\\"); return k == std::string::npos ? "" : p.substr(0, k + 1); }
    static std::string joinPath(const std::string& dir, std::string rel) { for (auto& c : rel) if (c == '\\') c = '/'; if (!rel.empty() && rel[0] == '/') return rel; return dir + rel; }

    /** "c4" "C#3" "db2" "60" -> MIDI note (c4 = 60), -1 when it is not a note. */
    static int noteOf(const std::string& v0) {
        const std::string v = lower(trim(v0)); if (v.empty()) return -1;
        if (std::isdigit((unsigned char)v[0]) || v[0] == '-') { char* e = nullptr; const long n = std::strtol(v.c_str(), &e, 10); return e == v.c_str() ? -1 : (int)std::max(-1L, std::min(127L, n)); }
        static const int base[7] = {9, 11, 0, 2, 4, 5, 7};   // a b c d e f g
        if (v[0] < 'a' || v[0] > 'g') return -1;
        int n = base[v[0] - 'a']; size_t i = 1;
        if (i < v.size() && (v[i] == '#' || v[i] == 'b')) { n += v[i] == '#' ? 1 : -1; i++; }
        if (i >= v.size()) return -1; char* e = nullptr; const long oct = std::strtol(v.c_str() + i, &e, 10); if (e == v.c_str() + i) return -1;
        return (int)std::max(0L, std::min(127L, (long)(n + (oct + 1) * 12)));
    }

    /** Removes comments, expands #include (max depth 4) and #define substitution. */
    std::string preprocess(const std::string& text, const std::string& dir, int depth) {
        std::string out; std::istringstream in(text); std::string line; bool block = false;
        while (std::getline(in, line)) {
            // comments
            std::string clean; for (size_t i = 0; i < line.size(); i++) {
                if (block) { if (line.compare(i, 2, "*/") == 0) { block = false; i++; } continue; }
                if (line.compare(i, 2, "/*") == 0) { block = true; i++; continue; }
                if (line.compare(i, 2, "//") == 0) break;
                clean += line[i];
            }
            const std::string t = trim(clean);
            if (t.rfind("#define", 0) == 0) { std::istringstream ls(t.substr(7)); std::string name, val; ls >> name; std::getline(ls, val); defs[name] = trim(val); continue; }
            if (t.rfind("#include", 0) == 0) {
                const size_t a = t.find('"'), b = t.rfind('"');
                if (a != std::string::npos && b > a && depth < 4 && read) { std::string inc; if (read(joinPath(dir, t.substr(a + 1, b - a - 1)), inc)) out += preprocess(inc, dir, depth + 1) + "\n"; else ignored.insert("#include (file not found)"); }
                continue;
            }
            out += substitute(clean) + "\n";
        }
        return out;
    }
    std::string substitute(std::string s) {
        for (const auto& d : defs) { size_t p = 0; while ((p = s.find(d.first, p)) != std::string::npos) { s.replace(p, d.first.size(), d.second); p += d.second.size(); } }
        return s;
    }

    struct Op { std::string k, v; };
    using Ops = std::map<std::string, std::string>;

    /** Reads the bank. [sfzPath] is only used to find the samples next to it. */
    std::shared_ptr<Bank> parse(const std::string& text, const std::string& sfzPath) {
        auto bank = std::make_shared<Bank>(); const std::string dir = dirOf(sfzPath);
        const std::string src = preprocess(text, dir, 0);
        Ops control, global, master, group; Ops* cur = nullptr; Ops region; bool inRegion = false;
        auto flush = [&]() { if (!inRegion) return; Ops all = global; for (auto* o : {&master, &group, &region}) for (auto& kv : *o) all[kv.first] = kv.second; addRegion(*bank, all, dir); inRegion = false; region.clear(); };
        size_t i = 0; const size_t n = src.size();
        while (i < n) {
            if (std::isspace((unsigned char)src[i])) { i++; continue; }
            if (src[i] == '<') {
                const size_t e = src.find('>', i); if (e == std::string::npos) break;
                const std::string h = lower(src.substr(i + 1, e - i - 1)); i = e + 1;
                if (h == "region") { flush(); inRegion = true; region.clear(); cur = &region; }
                else if (h == "group") { flush(); group.clear(); cur = &group; }
                else if (h == "master") { flush(); master.clear(); group.clear(); cur = &master; }
                else if (h == "global") { flush(); global.clear(); master.clear(); group.clear(); cur = &global; }
                else if (h == "control") { flush(); cur = &control; }
                else { flush(); ignored.insert("<" + h + ">"); cur = nullptr; }
                continue;
            }
            // opcode=value: the value runs until the next "name=" (it may contain spaces)
            size_t eq = src.find('=', i); if (eq == std::string::npos) break;
            std::string key = lower(trim(src.substr(i, eq - i)));
            size_t j = eq + 1, vend = n;
            for (size_t q = j; q < n; q++) { if (src[q] == '<') { vend = q; break; } if (src[q] == '=') { size_t b = q; while (b > j && !std::isspace((unsigned char)src[b - 1])) b--; vend = b; break; } }
            std::string val = trim(src.substr(j, vend - j)); i = vend;
            if (cur) (*cur)[key] = val;
            if (cur == &control && key == "default_path") defaultPath = val;
        }
        flush();
        bank->name = trim(sfzPath.substr(sfzPath.find_last_of("/\\") == std::string::npos ? 0 : sfzPath.find_last_of("/\\") + 1));
        std::string info = std::to_string(bank->zones.size()) + " regions";
        if (skipped) info += ", " + std::to_string(skipped) + " skipped (no sample)";
        if (missing) info += ", " + std::to_string(missing) + " sample files not found";
        if (!ignored.empty()) { info += "; not supported (ignored): "; int c = 0; for (const auto& o : ignored) { if (c++) info += ", "; if (c > 24) { info += "..."; break; } info += o; } }
        bank->info = info; return bank;
    }

    static float num(const Ops& o, const char* k, float d) { auto it = o.find(k); if (it == o.end()) return d; char* e = nullptr; const float v = std::strtof(it->second.c_str(), &e); return e == it->second.c_str() ? d : v; }
    static bool has(const Ops& o, const char* k) { return o.count(k) > 0; }
    static std::string str(const Ops& o, const char* k) { auto it = o.find(k); return it == o.end() ? "" : it->second; }

    void addRegion(Bank& bank, const Ops& o, const std::string& dir) {
        regions++;
        static const std::set<std::string> known = {"sample", "key", "lokey", "hikey", "lovel", "hivel", "pitch_keycenter", "tune", "transpose", "volume", "pan", "loop_mode", "loopmode", "loop_start", "loopstart", "loop_end", "loopend",
            "offset", "end", "ampeg_attack", "ampeg_decay", "ampeg_sustain", "ampeg_release", "ampeg_hold", "ampeg_delay", "cutoff", "resonance", "fil_type", "filtype", "trigger", "seq_length", "seq_position", "group", "off_by", "amp_veltrack",
            "pitch_keytrack", "lorand", "hirand", "default_path", "loop_type", "count"};
        for (const auto& kv : o) if (!known.count(kv.first)) ignored.insert(kv.first);
        const std::string sample = str(o, "sample");
        if (sample.empty()) { skipped++; return; }
        BankZone z;
        std::string path = joinPath(dir, defaultPath.empty() ? sample : (defaultPath + (defaultPath.back() == '/' || defaultPath.back() == '\\' ? "" : "/") + sample));
        z.s = load ? load(path) : nullptr; if (!z.s) { missing++; return; }
        if (has(o, "key")) { const int k = noteOf(str(o, "key")); z.lokey = z.hikey = z.root = k < 0 ? 60 : k; }
        if (has(o, "lokey")) { const int k = noteOf(str(o, "lokey")); if (k >= 0) z.lokey = k; }
        if (has(o, "hikey")) { const int k = noteOf(str(o, "hikey")); if (k >= 0) z.hikey = k; }
        if (has(o, "pitch_keycenter")) { const int k = noteOf(str(o, "pitch_keycenter")); if (k >= 0) z.root = k; }
        z.lovel = (int)num(o, "lovel", 1); z.hivel = (int)num(o, "hivel", 127);
        z.tune = num(o, "tune", 0.f) + num(o, "transpose", 0.f) * 100.f; z.volDb = num(o, "volume", 0.f); z.pan = std::max(-1.f, std::min(1.f, num(o, "pan", 0.f) / 100.f));
        z.veltrack = std::max(0.f, std::min(1.f, num(o, "amp_veltrack", 100.f) / 100.f)); z.keytrack = num(o, "pitch_keytrack", 100.f);
        std::string lm = lower(str(o, has(o, "loop_mode") ? "loop_mode" : "loopmode"));
        z.loop = lm == "loop_continuous" ? kLoopContinuous : lm == "loop_sustain" ? kLoopSustain : lm == "one_shot" ? kLoopOneShot : kLoopOff;
        const int64_t N = z.s->n;
        z.loopStart = (int64_t)num(o, has(o, "loop_start") ? "loop_start" : "loopstart", 0.f); z.loopEnd = (int64_t)num(o, has(o, "loop_end") ? "loop_end" : "loopend", (float)(N - 1));
        z.offset = (int64_t)num(o, "offset", 0.f); z.end = (int64_t)num(o, "end", 0.f);
        z.loopEnd = std::min<int64_t>(z.loopEnd, N - 3);   // the player reads two frames past the position
        if ((z.loop == kLoopContinuous || z.loop == kLoopSustain) && z.loopEnd <= z.loopStart) z.loop = kLoopOff;
        z.delay = num(o, "ampeg_delay", 0.f); z.attack = num(o, "ampeg_attack", 0.f); z.hold = num(o, "ampeg_hold", 0.f); z.decay = num(o, "ampeg_decay", 0.f);
        z.sustain = std::max(0.f, std::min(1.f, num(o, "ampeg_sustain", 100.f) / 100.f)); z.release = num(o, "ampeg_release", 0.001f);
        const std::string ft = lower(str(o, has(o, "fil_type") ? "fil_type" : "filtype"));
        if (has(o, "cutoff") && (ft.empty() || ft.rfind("lpf", 0) == 0)) { z.cutoff = num(o, "cutoff", 0.f); z.resonance = std::max(0.f, std::min(1.f, num(o, "resonance", 0.f) / 24.f)); }
        else if (has(o, "cutoff")) ignored.insert("fil_type=" + ft + " (only low-pass filters)");
        z.onRelease = lower(str(o, "trigger")) == "release";
        z.seqLen = std::max(1, (int)num(o, "seq_length", 1.f)); z.seqPos = std::max(1, (int)num(o, "seq_position", 1.f));
        z.loRand = num(o, "lorand", 0.f); z.hiRand = num(o, "hirand", 1.f); if (z.hiRand <= z.loRand) z.hiRand = z.loRand + 1e-4f;
        z.group = (int)num(o, "group", 0.f); z.offBy = (int)num(o, "off_by", 0.f);
        bank.megabytes += 0;   // counted by the loader
        bank.zones.push_back(std::move(z));
    }
};

/** Loads a .sfz and its samples from disk (WAV only for now). [maxMegabytes] caps the decoded audio. Returns null with [err] filled on failure. */
inline std::shared_ptr<Bank> loadSfzFile(const std::string& path, const std::function<bool(const std::string&, std::vector<float>&, int&)>& readWav, double maxMegabytes, std::string& err) {
    std::ifstream f(path, std::ios::binary); if (!f) { err = "cannot open " + path; return nullptr; }
    std::stringstream ss; ss << f.rdbuf();
    std::map<std::string, std::shared_ptr<const BankSample>> cache; double mb = 0; bool tooBig = false; int unreadable = 0;
    SfzParser p;
    p.read = [](const std::string& pth, std::string& text) { std::ifstream g(pth, std::ios::binary); if (!g) return false; std::stringstream t; t << g.rdbuf(); text = t.str(); return true; };
    p.load = [&](const std::string& sp) -> std::shared_ptr<const BankSample> {
        auto it = cache.find(sp); if (it != cache.end()) return it->second;
        if (tooBig) return nullptr;
        std::vector<float> st; int rate = 0; if (!readWav(sp, st, rate) || rate <= 0 || st.size() < 8) { unreadable++; return nullptr; }
        mb += st.size() * 4.0 / 1048576.0; if (mb > maxMegabytes) { tooBig = true; return nullptr; }
        auto b = std::make_shared<BankSample>(); b->n = (int)(st.size() / 2); b->rate = rate; b->L.resize(b->n); b->R.resize(b->n);
        for (int i = 0; i < b->n; i++) { b->L[i] = st[(size_t)i * 2]; b->R[i] = st[(size_t)i * 2 + 1]; }
        cache[sp] = b; return b;
    };
    auto bank = p.parse(ss.str(), path); bank->megabytes = mb;
    if (tooBig) bank->info += "; STOPPED: the samples need more than " + std::to_string((int)maxMegabytes) + " MB of memory";
    if (unreadable) bank->info += "; " + std::to_string(unreadable) + " samples could not be read (only WAV files are supported yet)";
    if (bank->zones.empty()) { err = "no playable region in " + path + (bank->info.empty() ? "" : " (" + bank->info + ")"); return nullptr; }
    return bank;
}

}  // namespace zdsp
