// SoundFont 2 reader for Zedok Bank: presets -> instruments -> zones with their generators, turned into the common [Bank] zones.
// Supported: key / velocity ranges, root key and tuning (coarse, fine, scale, sample correction), attenuation, pan, the volume envelope (delay, attack, hold, decay, sustain, release),
// a low-pass filter (cutoff, Q), loops (sampleModes 1 and 3), sample start / end / loop offsets, exclusive classes, global zones, 16 and 24-bit samples.
// Not supported (and reported): modulators, LFOs, modulation envelope, key-number-to-envelope scaling, reverb / chorus sends, velocity / key overrides (generators 46, 47).
#pragma once
#include <cstdint>
#include <cstring>
#include <fstream>
#include <map>
#include <set>
#include "bank.h"

namespace zdsp {

struct Sf2File {
    struct Phdr { char name[21]; uint16_t preset, bank, bag; };
    struct Gen { uint16_t oper; int16_t amount; };
    struct Bag { uint16_t gen, mod; };
    struct Inst { char name[21]; uint16_t bag; };
    struct Shdr { char name[21]; uint32_t start, end, startLoop, endLoop, rate; uint8_t pitch; int8_t correction; uint16_t link, type; };
    std::string path; uint64_t smplOff = 0, smplLen = 0, sm24Off = 0, sm24Len = 0;
    std::vector<Phdr> phdr; std::vector<Bag> pbag, ibag; std::vector<Gen> pgen, igen; std::vector<Inst> inst; std::vector<Shdr> shdr; uint32_t modCount = 0;
    std::string error;

    static uint16_t u16(const uint8_t* p) { return (uint16_t)(p[0] | (p[1] << 8)); }
    static uint32_t u32(const uint8_t* p) { return (uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24); }
    static void name20(char* dst, const uint8_t* p) { std::memcpy(dst, p, 20); dst[20] = 0; for (int i = 19; i >= 0 && (dst[i] == 0 || dst[i] == ' '); i--) dst[i] = 0; }

    bool open(const std::string& p) {
        path = p; std::ifstream f(p, std::ios::binary); if (!f) { error = "cannot open " + p; return false; }
        uint8_t h[12]; f.read((char*)h, 12); if (f.gcount() != 12 || std::memcmp(h, "RIFF", 4) || std::memcmp(h + 8, "sfbk", 4)) { error = "not a SoundFont 2 file"; return false; }
        f.seekg(0, std::ios::end); const uint64_t fileSize = (uint64_t)f.tellg(); uint64_t pos = 12;
        while (pos + 8 <= fileSize) {
            f.seekg((std::streamoff)pos); uint8_t ch[12]; f.read((char*)ch, 12); if (f.gcount() < 8) break;
            const uint64_t size = u32(ch + 4); const bool isList = !std::memcmp(ch, "LIST", 4) && f.gcount() == 12;
            if (isList && !std::memcmp(ch + 8, "sdta", 4)) readSdta(f, pos + 12, pos + 8 + size);
            else if (isList && !std::memcmp(ch + 8, "pdta", 4)) { if (!readPdta(f, pos + 12, pos + 8 + size)) return false; }
            pos += 8 + size + (size & 1);
        }
        if (smplLen == 0 || phdr.size() < 2 || inst.size() < 2 || shdr.size() < 2) { error = "the SoundFont has no samples or no presets"; return false; }
        return true;
    }
    void readSdta(std::ifstream& f, uint64_t pos, uint64_t end) {
        while (pos + 8 <= end) { f.seekg((std::streamoff)pos); uint8_t ch[8]; f.read((char*)ch, 8); if (f.gcount() < 8) break; const uint64_t size = u32(ch + 4);
            if (!std::memcmp(ch, "smpl", 4)) { smplOff = pos + 8; smplLen = size; } else if (!std::memcmp(ch, "sm24", 4)) { sm24Off = pos + 8; sm24Len = size; }
            pos += 8 + size + (size & 1); }
    }
    bool readPdta(std::ifstream& f, uint64_t pos, uint64_t end) {
        while (pos + 8 <= end) {
            f.seekg((std::streamoff)pos); uint8_t ch[8]; f.read((char*)ch, 8); if (f.gcount() < 8) break; const uint64_t size = u32(ch + 4);
            if (size > 64ull * 1024 * 1024) { error = "a SoundFont table is too large"; return false; }
            std::vector<uint8_t> d((size_t)size); f.read((char*)d.data(), (std::streamsize)size); if ((uint64_t)f.gcount() < size) { error = "the SoundFont is truncated"; return false; }
            const std::string id((char*)ch, 4);
            if (id == "phdr") for (size_t i = 0; i + 38 <= d.size(); i += 38) { Phdr x; name20(x.name, &d[i]); x.preset = u16(&d[i + 20]); x.bank = u16(&d[i + 22]); x.bag = u16(&d[i + 24]); phdr.push_back(x); }
            else if (id == "pbag") for (size_t i = 0; i + 4 <= d.size(); i += 4) pbag.push_back({u16(&d[i]), u16(&d[i + 2])});
            else if (id == "pgen") for (size_t i = 0; i + 4 <= d.size(); i += 4) pgen.push_back({u16(&d[i]), (int16_t)u16(&d[i + 2])});
            else if (id == "inst") for (size_t i = 0; i + 22 <= d.size(); i += 22) { Inst x; name20(x.name, &d[i]); x.bag = u16(&d[i + 20]); inst.push_back(x); }
            else if (id == "ibag") for (size_t i = 0; i + 4 <= d.size(); i += 4) ibag.push_back({u16(&d[i]), u16(&d[i + 2])});
            else if (id == "igen") for (size_t i = 0; i + 4 <= d.size(); i += 4) igen.push_back({u16(&d[i]), (int16_t)u16(&d[i + 2])});
            else if (id == "pmod" || id == "imod") modCount += (uint32_t)(d.size() / 10);
            else if (id == "shdr") for (size_t i = 0; i + 46 <= d.size(); i += 46) { Shdr x; name20(x.name, &d[i]); x.start = u32(&d[i + 20]); x.end = u32(&d[i + 24]); x.startLoop = u32(&d[i + 28]); x.endLoop = u32(&d[i + 32]);
                x.rate = u32(&d[i + 36]); x.pitch = d[i + 40]; x.correction = (int8_t)d[i + 41]; x.link = u16(&d[i + 42]); x.type = u16(&d[i + 44]); shdr.push_back(x); }
            pos += 8 + size + (size & 1);
        }
        return true;
    }
    int presetCount() const { return (int)phdr.size() - 1; }   // the last record is the terminator
    /** The preset indices ordered by bank then preset number (the order a keyboard of presets is shown in). */
    std::vector<int> presetOrder() const { std::vector<int> o; for (int i = 0; i < presetCount(); i++) o.push_back(i); std::sort(o.begin(), o.end(), [&](int a, int b) { return phdr[a].bank != phdr[b].bank ? phdr[a].bank < phdr[b].bank : phdr[a].preset < phdr[b].preset; }); return o; }

    /** Reads frames [start, end) of sample [idx] as floats (16 or 24 bit) or null when out of range. */
    bool readSamples(std::ifstream& f, uint32_t start, uint32_t end, std::vector<float>& out) const {
        if (end <= start || (uint64_t)end * 2 > smplLen) return false;
        const uint32_t n = end - start; std::vector<int16_t> raw(n);
        f.seekg((std::streamoff)(smplOff + (uint64_t)start * 2)); f.read((char*)raw.data(), (std::streamsize)n * 2); if ((uint64_t)f.gcount() < (uint64_t)n * 2) return false;
        out.resize(n); for (uint32_t i = 0; i < n; i++) out[i] = raw[i] / 32768.f;
        if (sm24Off && sm24Len >= end) { std::vector<uint8_t> lo(n); f.seekg((std::streamoff)(sm24Off + start)); f.read((char*)lo.data(), n); if (f.gcount() == (std::streamsize)n) for (uint32_t i = 0; i < n; i++) out[i] = ((raw[i] * 256) + lo[i]) / 8388608.f; }
        return true;
    }
};

namespace sf2 { enum Gen { StartAddrsOffset = 0, EndAddrsOffset = 1, StartLoopOffset = 2, EndLoopOffset = 3, StartAddrsCoarse = 4, FilterFc = 8, FilterQ = 9, EndAddrsCoarse = 12, Pan = 17,
    DelayVol = 33, AttackVol = 34, HoldVol = 35, DecayVol = 36, SustainVol = 37, ReleaseVol = 38, Instrument = 41, KeyRange = 43, VelRange = 44, StartLoopCoarse = 45, KeyNum = 46, Velocity = 47,
    Attenuation = 48, EndLoopCoarse = 50, CoarseTune = 51, FineTune = 52, SampleID = 53, SampleModes = 54, ScaleTuning = 56, Exclusive = 57, RootKey = 58 }; }

inline float sf2Seconds(int tc) { return std::exp2((float)tc / 1200.f); }

/** Turns preset [presetIdx] (an index into Sf2File::presetOrder()) into zones. Returns null with [err] on failure. */
inline std::shared_ptr<Bank> loadSf2File(const std::string& path, int presetIdx, double maxMegabytes, std::string& err) {
    Sf2File sf; if (!sf.open(path)) { err = sf.error; return nullptr; }
    auto order = sf.presetOrder(); if (order.empty()) { err = "the SoundFont has no preset"; return nullptr; }
    presetIdx = std::max(0, std::min((int)order.size() - 1, presetIdx)); const int pi = order[(size_t)presetIdx];
    auto bank = std::make_shared<Bank>(); bank->name = sf.phdr[pi].name; bank->preset = presetIdx;
    for (int o : order) { char b[64]; std::snprintf(b, sizeof b, "%03d:%03d ", sf.phdr[o].bank, sf.phdr[o].preset); bank->presets.push_back(std::string(b) + sf.phdr[o].name); }
    std::ifstream f(path, std::ios::binary); std::map<int, std::shared_ptr<const BankSample>> cache; double mb = 0; bool tooBig = false; int unreadable = 0, zonesSkipped = 0;
    using Gens = std::map<int, int>;
    auto collect = [&](const std::vector<Sf2File::Bag>& bag, const std::vector<Sf2File::Gen>& gen, int b0, int b1, std::vector<Gens>& zones, Gens& global, bool isInstrumentLevel) {
        for (int b = b0; b < b1 && b + 1 < (int)bag.size(); b++) {
            Gens g; for (int k = bag[b].gen; k < bag[b + 1].gen && k < (int)gen.size(); k++) g[gen[k].oper] = gen[k].amount;
            const int last = isInstrumentLevel ? sf2::SampleID : sf2::Instrument;
            if (!g.count(last)) { if (b == b0) { global = g; continue; } zonesSkipped++; continue; }
            zones.push_back(g);
        }
    };
    const int pb0 = sf.phdr[pi].bag, pb1 = sf.phdr[pi + 1].bag;
    std::vector<Gens> pzones; Gens pglobal; collect(sf.pbag, sf.pgen, pb0, pb1, pzones, pglobal, false);
    auto rng = [](int amount, int& lo, int& hi) { lo = std::max(lo, amount & 0xFF); hi = std::min(hi, (amount >> 8) & 0xFF); };
    for (auto& pz : pzones) {
        const int ii = pz.at(sf2::Instrument); if (ii < 0 || ii + 1 >= (int)sf.inst.size()) continue;
        Gens pall = pglobal; for (auto& kv : pz) pall[kv.first] = kv.second;
        std::vector<Gens> izones; Gens iglobal; collect(sf.ibag, sf.igen, sf.inst[ii].bag, sf.inst[ii + 1].bag, izones, iglobal, true);
        for (auto& iz : izones) {
            Gens g = iglobal; for (auto& kv : iz) g[kv.first] = kv.second;
            int lokey = 0, hikey = 127, lovel = 0, hivel = 127;
            if (g.count(sf2::KeyRange)) rng(g[sf2::KeyRange], lokey, hikey); if (pall.count(sf2::KeyRange)) rng(pall[sf2::KeyRange], lokey, hikey);
            if (g.count(sf2::VelRange)) rng(g[sf2::VelRange], lovel, hivel); if (pall.count(sf2::VelRange)) rng(pall[sf2::VelRange], lovel, hivel);
            if (lokey > hikey || lovel > hivel) continue;
            const int sid = g.at(sf2::SampleID); if (sid < 0 || sid + 1 >= (int)sf.shdr.size()) continue;
            const auto& sh = sf.shdr[(size_t)sid]; if (sh.type & 0x8000) continue;   // ROM samples
            auto add = [&](int k, int def) { int v = g.count(k) ? g[k] : def; if (pall.count(k)) v += pall[k]; return v; };
            const int startOff = (g.count(sf2::StartAddrsOffset) ? g[sf2::StartAddrsOffset] : 0) + 32768 * (g.count(sf2::StartAddrsCoarse) ? g[sf2::StartAddrsCoarse] : 0);
            const int endOff = (g.count(sf2::EndAddrsOffset) ? g[sf2::EndAddrsOffset] : 0) + 32768 * (g.count(sf2::EndAddrsCoarse) ? g[sf2::EndAddrsCoarse] : 0);
            const int sloop = (g.count(sf2::StartLoopOffset) ? g[sf2::StartLoopOffset] : 0) + 32768 * (g.count(sf2::StartLoopCoarse) ? g[sf2::StartLoopCoarse] : 0);
            const int eloop = (g.count(sf2::EndLoopOffset) ? g[sf2::EndLoopOffset] : 0) + 32768 * (g.count(sf2::EndLoopCoarse) ? g[sf2::EndLoopCoarse] : 0);
            auto it = cache.find(sid); std::shared_ptr<const BankSample> bs;
            const int64_t s0 = (int64_t)sh.start + startOff, s1 = (int64_t)sh.end + endOff;
            if (it != cache.end()) bs = it->second;
            else {
                if (tooBig) continue;
                std::vector<float> mono; if (s0 < 0 || s1 <= s0 || !sf.readSamples(f, (uint32_t)s0, (uint32_t)s1, mono) || mono.size() < 8) { unreadable++; continue; }
                mb += mono.size() * 8.0 / 1048576.0; if (mb > maxMegabytes) { tooBig = true; continue; }
                auto b = std::make_shared<BankSample>(); b->n = (int)mono.size(); b->rate = sh.rate > 0 ? sh.rate : 44100; b->L = mono; b->R = mono; bs = b; cache[sid] = bs;
            }
            BankZone z; z.s = bs; z.lokey = lokey; z.hikey = hikey; z.lovel = std::max(1, lovel); z.hivel = hivel;
            int root = g.count(sf2::RootKey) && g[sf2::RootKey] >= 0 ? g[sf2::RootKey] : sh.pitch; if (root > 127) root = 60; z.root = root;
            z.keytrack = (float)add(sf2::ScaleTuning, 100) - (pall.count(sf2::ScaleTuning) ? 0 : 0);
            z.tune = (float)(add(sf2::CoarseTune, 0) * 100 + add(sf2::FineTune, 0) + sh.correction);
            z.volDb = -(float)add(sf2::Attenuation, 0) / 10.f; z.pan = std::max(-1.f, std::min(1.f, (float)add(sf2::Pan, 0) / 500.f));
            z.veltrack = 1.f;
            const int modes = g.count(sf2::SampleModes) ? g[sf2::SampleModes] : 0;
            // loop points are relative to the start of what was read
            const int64_t ls = (int64_t)sh.startLoop + sloop - s0, le = (int64_t)sh.endLoop + eloop - s0;
            z.loop = (modes & 3) == 1 ? kLoopContinuous : (modes & 3) == 3 ? kLoopSustain : kLoopOff; z.loopStart = std::max<int64_t>(0, ls); z.loopEnd = std::min<int64_t>(le, bs->n - 3);
            if (z.loop != kLoopOff && z.loopEnd <= z.loopStart + 1) z.loop = kLoopOff;
            z.delay = sf2Seconds(add(sf2::DelayVol, -12000)); z.attack = sf2Seconds(add(sf2::AttackVol, -12000)); z.hold = sf2Seconds(add(sf2::HoldVol, -12000));
            z.decay = sf2Seconds(add(sf2::DecayVol, -12000)); z.release = sf2Seconds(add(sf2::ReleaseVol, -12000));
            if (z.delay < 0.002f) z.delay = 0.f; if (z.attack < 0.002f) z.attack = 0.f; if (z.hold < 0.002f) z.hold = 0.f; if (z.decay < 0.002f) z.decay = 0.f;
            z.sustain = std::pow(10.f, -std::max(0, std::min(1440, add(sf2::SustainVol, 0))) / 200.f);
            const int fc = add(sf2::FilterFc, 13500); if (fc < 13000) { z.cutoff = 8.176f * std::exp2((float)fc / 1200.f); z.resonance = std::max(0.f, std::min(1.f, (float)add(sf2::FilterQ, 0) / 960.f)); }
            const int ex = g.count(sf2::Exclusive) ? g[sf2::Exclusive] : 0; z.group = ex; z.offBy = ex;
            bank->zones.push_back(std::move(z));
        }
    }
    bank->megabytes = mb;
    std::string info = "preset " + (bank->presets.empty() ? std::string("?") : bank->presets[(size_t)presetIdx]) + ": " + std::to_string(bank->zones.size()) + " zones (" + std::to_string(order.size()) + " presets in the file)";
    if (sf.modCount > 0) info += "; modulators ignored (" + std::to_string(sf.modCount) + ")";
    if (zonesSkipped) info += "; " + std::to_string(zonesSkipped) + " zones without sample or instrument skipped";
    if (unreadable) info += "; " + std::to_string(unreadable) + " samples could not be read";
    if (tooBig) info += "; STOPPED: the samples of this preset need more than " + std::to_string((int)maxMegabytes) + " MB of memory";
    bank->info = info;
    if (bank->zones.empty()) { err = "no playable zone in preset " + (bank->presets.empty() ? std::string("?") : bank->presets[(size_t)presetIdx]); return nullptr; }
    return bank;
}

}  // namespace zdsp
