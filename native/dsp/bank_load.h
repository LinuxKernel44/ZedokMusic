// Loading banks from disk for Zedok Bank: picks the reader from the file extension.
#pragma once
#include "bank.h"
#include "bank_sfz.h"
#include "bank_sf2.h"
#include "bank_dspreset.h"
#include "../../app/src/main/cpp/wav.h"

namespace zdsp {
inline std::shared_ptr<Bank> loadBankFile(const std::string& path, int preset, std::string& err) {
    std::string ext; const size_t k = path.find_last_of('.'); if (k != std::string::npos) for (size_t i = k; i < path.size(); i++) ext += (char)std::tolower((unsigned char)path[i]);
    if (ext == ".sfz") return loadSfzFile(path, [](const std::string& p, std::vector<float>& st, int& rate) { return zedok::readWav(p, st, rate); }, 700.0, err);
    if (ext == ".dspreset") return loadDspresetFile(path, [](const std::string& p, std::vector<float>& st, int& rate) { return zedok::readWav(p, st, rate); }, 700.0, err);
    if (ext == ".sf2") return loadSf2File(path, preset, 700.0, err);
    err = "unsupported bank format '" + ext + "' (SFZ, SF2 and Decent Sampler)"; return nullptr;
}
}  // namespace zdsp
