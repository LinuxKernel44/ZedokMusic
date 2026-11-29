#include "stretch.h"
#include "third_party/soundtouch/include/SoundTouch.h"
#include <algorithm>
#include <cmath>

namespace zedok {
std::vector<float> stretch(const float* in, int frames, int channels, int rate, double tempo, double semitones, int profile) {
    const long want = std::max(1L, std::lround(frames / tempo));
    std::vector<float> out; out.reserve((size_t)(want + 4096) * channels);
    soundtouch::SoundTouch st;
    st.setSampleRate(rate); st.setChannels(channels);
    st.setTempo((float)tempo); st.setPitchSemiTones((float)semitones);
    switch (profile) {
        case kStretchRhythmic: st.setSetting(SETTING_SEQUENCE_MS, 20); st.setSetting(SETTING_SEEKWINDOW_MS, 8); st.setSetting(SETTING_OVERLAP_MS, 5); break;
        case kStretchTonal: st.setSetting(SETTING_USE_QUICKSEEK, 0); st.setSetting(SETTING_SEQUENCE_MS, 120); st.setSetting(SETTING_SEEKWINDOW_MS, 30); st.setSetting(SETTING_OVERLAP_MS, 14); break;
        case kStretchVoice: st.setSetting(SETTING_SEQUENCE_MS, 40); st.setSetting(SETTING_SEEKWINDOW_MS, 15); st.setSetting(SETTING_OVERLAP_MS, 8); break;
        default: break;
    }
    std::vector<float> tmp(4096 * (size_t)channels);
    auto drain = [&]() { unsigned n; while ((n = st.receiveSamples(tmp.data(), 4096)) > 0) out.insert(out.end(), tmp.begin(), tmp.begin() + (size_t)n * channels); };
    for (int i = 0; i < frames; i += 4096) { st.putSamples(in + (size_t)i * channels, (unsigned)std::min(4096, frames - i)); drain(); }
    st.flush(); drain();
    out.resize((size_t)want * channels, 0.f);   // exact length: SoundTouch's own tail or shortfall is a few ms
    return out;
}
}
