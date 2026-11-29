// Offline time stretch / pitch shift of a clip with SoundTouch (LGPL, linked as libsoundtouch.so).
#pragma once
#include <vector>

namespace zedok {
// Profiles: 0 music (SoundTouch defaults), 1 rhythmic (short windows, keeps transients), 2 tonal (long windows, polyphonic), 3 voice.
enum { kStretchMusic = 0, kStretchRhythmic = 1, kStretchTonal = 2, kStretchVoice = 3 };
/** Interleaved float in, interleaved float out. tempo > 1 = faster (shorter); the output has round(frames / tempo) frames. */
std::vector<float> stretch(const float* in, int frames, int channels, int rate, double tempo, double semitones, int profile);
}
