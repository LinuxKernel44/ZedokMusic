#include <jni.h>
#include <cmath>
#include "engine.h"
#include "extract.h"
#include "recorder.h"
#include "stretch.h"
#include "../../../../native/dsp/pitch.h"
using namespace zedok;
static Engine& eng() { static Engine e; return e; }
#define J(ret, name, ...) extern "C" JNIEXPORT ret JNICALL Java_com_zedokmusic_engine_NativeEngine_##name(JNIEnv* env, jobject, ##__VA_ARGS__)
static std::string str(JNIEnv* env, jstring s) { const char* c = env->GetStringUTFChars(s, nullptr); std::string r(c); env->ReleaseStringUTFChars(s, c); return r; }

J(jboolean, start) { return eng().start(); }
J(void, stop) { eng().stop(); }
J(jint, addFx, jint track, jint position) { return eng().addFx(track, position); }
J(jboolean, removeFx, jint id) { return eng().removeFx(id); }
J(jboolean, moveFx, jint id, jint index) { return eng().moveFx(id, index); }
J(jboolean, setFxBypass, jint id, jboolean bypass) { return eng().setFxBypass(id, bypass); }
J(jint, pluginKind, jint id) { return eng().pluginKind(id); }
J(void, releaseRetired) { eng().releaseRetired(); }
J(void, panic, jint track) { eng().panic(track); }
J(void, silence, jint track) { eng().silence(track); }
J(jint, trackIdsUsed) { return eng().trackIdsUsed(); }
J(jboolean, resetTrackIds) { return eng().resetTrackIds(); }
J(void, configure, jint outDevice, jint bufferMult, jboolean exclusive) { eng().configure(outDevice, bufferMult, exclusive); }
J(jint, addTrack) { return eng().addTrack(); }
J(jboolean, removeTrack, jint id) { return eng().removeTrack(id); }
// Returns [clipId, frames] or null when the file cannot be read.
J(jlongArray, loadClip, jint track, jstring path, jlong start) {
    int64_t frames = 0; int id = eng().loadClip(track, str(env, path), start, &frames);
    if (!id) return nullptr;
    jlong v[2] = {id, frames}; jlongArray a = env->NewLongArray(2); env->SetLongArrayRegion(a, 0, 2, v); return a;
}
J(jboolean, removeClip, jint id) { return eng().removeClip(id); }
J(jboolean, moveClip, jint id, jlong start) { return eng().moveClip(id, start); }
J(jboolean, setClipFade, jint id, jlong fi, jlong fo, jint si, jint so) { return eng().setClipFade(id, fi, fo, si, so); }
J(void, setAutoCrossfade, jboolean on) { eng().setAutoCrossfade(on); }
J(jint, cloneClip, jint id, jlong start, jlong offset, jlong length) { return eng().cloneClip(id, start, offset, length); }
J(jboolean, setClipRange, jint id, jlong offset, jlong length) { return eng().setClipRange(id, offset, length); }
J(jboolean, setClipEnvelope, jint id, jlongArray frames, jfloatArray gains) {
    const jsize n = frames ? env->GetArrayLength(frames) : 0; std::vector<int64_t> f(n); std::vector<float> g(n);
    if (n) { env->GetLongArrayRegion(frames, 0, n, reinterpret_cast<jlong*>(f.data())); env->GetFloatArrayRegion(gains, 0, n, g.data()); }
    return eng().setClipEnvelope(id, f, g);
}
J(jboolean, setClipFrozen, jint id, jboolean f) { return eng().setClipFrozen(id, f); }
J(void, setTrackFrozen, jint id, jboolean f) { eng().setTrackFrozen(id, f); }
J(jboolean, setClipGain, jint id, jfloat g) { return eng().setClipGain(id, g); }
// SoundTouch time stretch / pitch shift of interleaved float audio (see stretch.h); null on failure.
J(jfloatArray, stretch, jfloatArray in, jint channels, jint rate, jdouble tempo, jdouble semis, jint profile) {
    if (!in || channels < 1 || channels > 2 || tempo < 0.05 || tempo > 20.0) return nullptr;
    const jsize n = env->GetArrayLength(in); const int frames = n / channels;
    std::vector<float> src(n); env->GetFloatArrayRegion(in, 0, n, src.data());
    std::vector<float> out = zedok::stretch(src.data(), frames, channels, rate, tempo, semis, profile);
    jfloatArray a = env->NewFloatArray((jsize)out.size()); if (a) env->SetFloatArrayRegion(a, 0, (jsize)out.size(), out.data()); return a;
}
// Formula check and preview: "" when [expr] compiles, else the message; evalFormula gives its value (0..1) at each of [beats].
J(jstring, checkFormula, jstring expr) { const char* cs = env->GetStringUTFChars(expr, nullptr); std::string err; auto f = zdsp::Formula::compile(cs, &err); env->ReleaseStringUTFChars(expr, cs); return env->NewStringUTF(f ? "" : (err.empty() ? "invalid" : err.c_str())); }
J(jfloatArray, evalFormula, jstring expr, jdoubleArray beats) {
    const char* cs = env->GetStringUTFChars(expr, nullptr); std::string err; auto f = zdsp::Formula::compile(cs, &err); env->ReleaseStringUTFChars(expr, cs);
    const jsize n = env->GetArrayLength(beats); std::vector<jdouble> b(n); env->GetDoubleArrayRegion(beats, 0, n, b.data()); std::vector<float> o(n, 0.f); if (f) for (jsize i = 0; i < n; i++) o[i] = f->eval(b[i]);
    jfloatArray a = env->NewFloatArray(n); env->SetFloatArrayRegion(a, 0, n, o.data()); return a;
}
// Pitch tracking (YIN) of mono audio: returns [hop, f0 of frame 0, f0 of frame 1, ...] (Hz, 0 = unvoiced); null on failure.
J(jfloatArray, pitchTrack, jfloatArray mono, jint rate) {
    if (!mono || rate < 8000) return nullptr;
    const jsize n = env->GetArrayLength(mono); std::vector<float> x(n); env->GetFloatArrayRegion(mono, 0, n, x.data());
    zdsp::PitchTrack tr = zdsp::yinTrack(x.data(), n, rate);
    std::vector<float> out(tr.f0.size() + 1); out[0] = (float)tr.hop; std::copy(tr.f0.begin(), tr.f0.end(), out.begin() + 1);
    jfloatArray a = env->NewFloatArray((jsize)out.size()); if (a) env->SetFloatArrayRegion(a, 0, (jsize)out.size(), out.data()); return a;
}
// PSOLA pitch change of interleaved audio (1 or 2 channels): f0 = the array pitchTrack returned, ratio = one factor per analysis point (target f0 / original f0). Returns interleaved audio of the same length.
J(jfloatArray, psola, jfloatArray inter, jint channels, jint rate, jfloatArray f0, jfloatArray ratio) {
    if (!inter || !f0 || channels < 1 || channels > 2) return nullptr;
    const jsize n = env->GetArrayLength(inter) / channels, nf = env->GetArrayLength(f0), nr = ratio ? env->GetArrayLength(ratio) : 0; if (nf < 2) return nullptr;
    std::vector<float> src((size_t)n * channels), tf(nf), rt(nr); env->GetFloatArrayRegion(inter, 0, n * channels, src.data()); env->GetFloatArrayRegion(f0, 0, nf, tf.data()); if (nr) env->GetFloatArrayRegion(ratio, 0, nr, rt.data());
    zdsp::PitchTrack tr; tr.hop = (int)tf[0]; tr.f0.assign(tf.begin() + 1, tf.end());
    std::vector<std::vector<float>> ch(channels, std::vector<float>(n)); for (int c = 0; c < channels; c++) for (int i = 0; i < n; i++) ch[c][i] = src[(size_t)i * channels + c];
    std::vector<const float*> in; for (auto& v : ch) in.push_back(v.data());
    auto out = zdsp::psola(in, n, rate, tr, rt);
    std::vector<float> res((size_t)n * channels); for (int c = 0; c < channels; c++) for (int i = 0; i < n; i++) res[(size_t)i * channels + c] = out[c][i];
    jfloatArray a = env->NewFloatArray((jsize)res.size()); if (a) env->SetFloatArrayRegion(a, 0, (jsize)res.size(), res.data()); return a;
}
// Test helper: generates a sine clip (stereo) of `seconds` at `freq` Hz.
J(jint, addToneClip, jint track, jlong start, jdouble seconds, jdouble freq, jdouble amp) {
    int64_t n = (int64_t)(seconds * kProjectRate);
    auto v = std::make_shared<std::vector<float>>(n * 2);
    for (int64_t i = 0; i < n; i++) { float s = (float)(amp * sin(2 * M_PI * freq * i / kProjectRate)); (*v)[i * 2] = s; (*v)[i * 2 + 1] = s; }
    return eng().addClip(track, v, start, 0, n, 1.f);
}
J(void, setTrackGain, jint id, jfloat g) { eng().setTrackGain(id, g); }
J(void, setTrackPan, jint id, jfloat p) { eng().setTrackPan(id, p); }
J(void, setTrackWidth, jint id, jfloat w) { eng().setTrackWidth(id, w); }
J(void, setMasterWidth, jfloat w) { eng().setMasterWidth(w); }
J(jint, addBus) { return eng().addBus(); }
J(jboolean, removeBus, jint id) { return eng().removeBus(id); }
J(void, setBusGain, jint id, jfloat g) { eng().setBusGain(id, g); }
J(void, setBusPan, jint id, jfloat v) { eng().setBusPan(id, v); }
J(void, setBusWidth, jint id, jfloat v) { eng().setBusWidth(id, v); }
J(void, setBusMute, jint id, jboolean m) { eng().setBusMute(id, m); }
J(jboolean, setTrackOutput, jint track, jint bus) { return eng().setTrackOutput(track, bus); }
J(jboolean, setBusOutput, jint bus, jint dest) { return eng().setBusOutput(bus, dest); }
J(jboolean, setSend, jint track, jint bus, jfloat g, jboolean pre) { return eng().setSend(track, bus, g, pre); }
J(jboolean, removeSend, jint track, jint bus) { return eng().removeSend(track, bus); }
J(void, setTrackMute, jint id, jboolean m) { eng().setTrackMute(id, m); }
J(void, setTrackSolo, jint id, jboolean s) { eng().setTrackSolo(id, s); }
J(void, setMasterGain, jfloat g) { eng().setMasterGain(g); }
J(void, setLoop, jboolean on, jlong s, jlong e) { eng().setLoop(on, s, e); }
J(void, play) { eng().play(); }
J(void, pause) { eng().pause(); }
J(void, seek, jlong f) { eng().seek(f); }
J(jboolean, isPlaying) { return eng().playing(); }
J(jlong, position) { return eng().position(); }
J(jlong, projectLength) { return eng().projectLength(); }
J(jfloat, peak, jint track) { return eng().peak(track); }
// Renders to WAV, FLAC or MP3 (see Engine::renderEncoded for the format codes); [track] > 0 renders a single track (a stem).
J(jboolean, renderEncoded, jstring path, jlong from, jlong to, jint format, jint track, jint norm, jfloat normTarget, jint dither) { return eng().renderEncoded(str(env, path), from, to, format, track, norm, normTarget, dither); }
// What the last render did to the level (see Engine::lastExportInfo).
J(jfloatArray, exportInfo) { float v[6]; eng().lastExportInfo(v); jfloatArray a = env->NewFloatArray(6); env->SetFloatArrayRegion(a, 0, 6, v); return a; }
// Renders one track on its own (a stem).
J(jboolean, renderTrackToWav, jstring path, jlong from, jlong to, jint fmt, jint track) {
    return eng().renderToWav(str(env, path), from, to, fmt == 0 ? WavFormat::Pcm16 : fmt == 1 ? WavFormat::Pcm24 : WavFormat::Float32, track);
}
J(jboolean, renderToWav, jstring path, jlong from, jlong to, jint fmt) {
    return eng().renderToWav(str(env, path), from, to, fmt == 0 ? WavFormat::Pcm16 : fmt == 1 ? WavFormat::Pcm24 : WavFormat::Float32);
}
J(jfloatArray, spectrum, jint bands) { std::vector<float> v(bands); eng().spectrum(v.data(), bands); jfloatArray a = env->NewFloatArray(bands); env->SetFloatArrayRegion(a, 0, bands, v.data()); return a; }
J(jfloatArray, loudness) { float v[7]; eng().loudness(v); jfloatArray a = env->NewFloatArray(7); env->SetFloatArrayRegion(a, 0, 7, v); return a; }
J(void, resetLoudness) { eng().resetLoudness(); }
J(jfloatArray, stats) {
    auto s = eng().stats();
    float v[8] = {(float)s.sampleRate, (float)s.burst, (float)s.bufferSize, (float)s.xruns, s.avgUs, s.maxUs, s.latencyMs, s.exclusive ? 1.f : 0.f};
    jfloatArray a = env->NewFloatArray(8); env->SetFloatArrayRegion(a, 0, 8, v); return a;
}

J(jint, callbackFrames) { return kCallbackFrames; }
J(jboolean, addNote, jint track, jlong start, jlong len, jint pitch, jint vel) { return eng().addNote(track, start, len, pitch, vel); }
J(void, clearNotes, jint track) { eng().clearNotes(track); }
J(jboolean, createPluginBridge, jint track, jstring path) { return eng().createPluginBridge(track, str(env, path), kCallbackFrames); }
J(jboolean, createNativePlugin, jint track, jstring id) { return eng().createNativePlugin(track, str(env, id)); }
J(void, setDataDir, jstring dir) { zdsp::dataDir() = str(env, dir); }
J(jboolean, setPluginState, jint track, jstring key, jstring value) { return eng().setPluginState(track, str(env, key), str(env, value)); }
J(jstring, getPluginState, jint track, jstring key) { return env->NewStringUTF(eng().getPluginState(track, str(env, key)).c_str()); }
J(jfloatArray, pluginTelemetry, jint track, jint what) {
    float buf[1024]; int n = eng().pluginTelemetry(track, what, buf, 1024);
    jfloatArray a = env->NewFloatArray(n); if (n > 0) env->SetFloatArrayRegion(a, 0, n, buf); return a;
}
J(jstring, paramGroup, jint track, jint index) { return env->NewStringUTF(eng().paramGroup(track, index).c_str()); }
J(jstring, paramTextAt, jint track, jint index, jfloat norm) { return env->NewStringUTF(eng().paramTextAt(track, index, norm).c_str()); }
J(void, setTempo, jdouble bpm) { eng().setTempo(bpm); }
// Tempo map: frames = the start frame of every segment after the first, bpms = one tempo per segment (frames.size() + 1 values).
J(void, setTempoMap, jlongArray frames, jdoubleArray bpms) {
    std::vector<int64_t> f(env->GetArrayLength(frames)); std::vector<double> b(env->GetArrayLength(bpms));
    if (!f.empty()) env->GetLongArrayRegion(frames, 0, (jsize)f.size(), reinterpret_cast<jlong*>(f.data()));
    if (!b.empty()) env->GetDoubleArrayRegion(bpms, 0, (jsize)b.size(), b.data());
    eng().setTempoMap(std::move(f), std::move(b));
}
// The built-in plugins: "id|name|kind|description" (kind 1 instrument, 2 effect).
J(jobjectArray, nativePlugins) {
    const auto& l = zdsp::pluginList(); jclass sc = env->FindClass("java/lang/String"); jobjectArray a = env->NewObjectArray((jsize)l.size(), sc, nullptr);
    for (size_t i = 0; i < l.size(); i++) { std::string s = std::string(l[i].id) + "|" + l[i].name + "|" + (l[i].instrument ? "1" : "2") + "|" + l[i].blurb; env->SetObjectArrayElement(a, (jsize)i, env->NewStringUTF(s.c_str())); }
    return a;
}
J(jboolean, detachPlugin, jint track) { return eng().detachPlugin(track); }
J(jint, pluginState, jint track) { return eng().pluginState(track); }
J(jstring, pluginName, jint track) { return env->NewStringUTF(eng().pluginName(track).c_str()); }
J(void, liveNote, jint track, jboolean on, jint pitch, jint vel) { eng().liveNote(track, on, pitch, vel); }
J(jlongArray, pluginStats, jint track) {
    auto s = eng().pluginStats(track); jlong v[5] = {s.late, s.blocks, s.waited, s.waitNsTotal, s.waitNsMax};
    jlongArray a = env->NewLongArray(5); env->SetLongArrayRegion(a, 0, 5, v); return a;
}

static std::atomic<int64_t> g_extractProgress{0};
// Extracts an uncompressed .tar.zst asset (given as fd/offset/length) into destDir. Returns "" on success or an error message.
J(jstring, extractTarZst, jint fd, jlong offset, jlong length, jstring dest) {
    g_extractProgress.store(0);
    return env->NewStringUTF(extractTarZst(fd, offset, length, str(env, dest), &g_extractProgress).c_str());
}
J(jlong, extractProgress) { return g_extractProgress.load(); }

// data = 10 longs per note: startFrame, lengthFrames, pitch, velocity, pan, cutoff, res, fine, release (-127..127, 0 = unchanged), slide (0 / 1)
J(void, setNotes, jint track, jlongArray data) {
    jsize n = env->GetArrayLength(data) / 10; std::vector<jlong> raw(n * 10);
    env->GetLongArrayRegion(data, 0, n * 10, raw.data());
    std::vector<Note> notes(n);
    for (jsize i = 0; i < n; i++) {
        const jlong* r = &raw[i * 10];
        notes[i].start = r[0]; notes[i].length = std::max<jlong>(1, r[1]);
        notes[i].pitch = (uint8_t)std::clamp<jlong>(r[2], 0, 127); notes[i].velocity = (uint8_t)std::clamp<jlong>(r[3], 1, 127);
        notes[i].pan = (int8_t)std::clamp<jlong>(r[4], -127, 127); notes[i].cutoff = (int8_t)std::clamp<jlong>(r[5], -127, 127); notes[i].res = (int8_t)std::clamp<jlong>(r[6], -127, 127);
        notes[i].fine = (int8_t)std::clamp<jlong>(r[7], -127, 127); notes[i].release = (int8_t)std::clamp<jlong>(r[8], -127, 127); notes[i].slide = r[9] != 0;
    }
    eng().setNotes(track, std::move(notes));
}

J(jint, paramCount, jint track) { return eng().paramCount(track); }
// Returns [name, units] or null; def/steps go to the out array [default, steps].
J(jobjectArray, paramInfo, jint track, jint index, jfloatArray out) {
    std::string name, units; float def = 0; int steps = 0;
    if (!eng().paramInfo(track, index, &name, &units, &def, &steps)) return nullptr;
    jfloat v[2] = {def, (jfloat)steps}; env->SetFloatArrayRegion(out, 0, 2, v);
    jclass sc = env->FindClass("java/lang/String"); jobjectArray a = env->NewObjectArray(2, sc, nullptr);
    env->SetObjectArrayElement(a, 0, env->NewStringUTF(name.c_str())); env->SetObjectArrayElement(a, 1, env->NewStringUTF(units.c_str())); return a;
}
J(jfloat, paramValue, jint track, jint index) { return eng().paramValue(track, index); }
J(void, guiCommand, jint track, jint cmd, jint x, jint y) { eng().guiCommand(track, cmd, x, y); }
J(jintArray, guiState, jint track) {  // [state, width, height, x, y]
    int w, h, x, y; int st = eng().guiState(track, &w, &h, &x, &y); jint v[5] = {st, w, h, x, y};
    jintArray a = env->NewIntArray(5); env->SetIntArrayRegion(a, 0, 5, v); return a;
}
// meta = [param, pointCount, kind] per lane (kind 1 = LFO lane, 2 = peak controller lane, 3 = link, 4 = formula, 5 = envelope controller); frames/values are the concatenated points; ctl = 8 floats per lane, read for kinds 1 and 2:
// LFO [shape, cyclesPerBeat, depth, centre, phase], envelope controller [source track id, attack ms, hold ms, decay ms, sustain, release ms, lo, hi (lo > hi inverts)], peak controller [source track id, attack ms, release ms, lo, hi, invert, boost (linear)].
J(void, setAutomation, jint track, jlongArray meta, jlongArray frames, jfloatArray values, jbyteArray shapes, jfloatArray ctl, jobjectArray formulas) {
    const int nm = env->GetArrayLength(meta) / 3;
    std::vector<jlong> m(nm * 3), f(env->GetArrayLength(frames)); std::vector<jfloat> v(env->GetArrayLength(values)), lf(env->GetArrayLength(ctl)); std::vector<jbyte> sh(env->GetArrayLength(shapes));
    env->GetLongArrayRegion(meta, 0, nm * 3, m.data()); env->GetLongArrayRegion(frames, 0, (jsize)f.size(), f.data()); env->GetFloatArrayRegion(values, 0, (jsize)v.size(), v.data()); env->GetByteArrayRegion(shapes, 0, (jsize)sh.size(), sh.data()); env->GetFloatArrayRegion(ctl, 0, (jsize)lf.size(), lf.data());
    std::vector<AutoLane> lanes; size_t o = 0;
    for (int i = 0; i < nm && i < kMaxLanes; i++) {
        AutoLane l; l.param = (int)m[i * 3]; const size_t c = (size_t)m[i * 3 + 1]; const float* q = (size_t)(i * 8 + 7) < lf.size() ? &lf[i * 8] : nullptr;
        for (size_t k = 0; k < c && o + k < f.size(); k++) { l.frames.push_back(f[o + k]); l.values.push_back(v[o + k]); l.shapes.push_back(o + k < sh.size() ? (uint8_t)sh[o + k] : 0); }
        o += c;
        if (m[i * 3 + 2] == 1 && q) { l.lfo = true; l.lfoShape = (uint8_t)std::clamp((int)q[0], 0, 5); l.lfoCycles = std::clamp(q[1], 0.01f, 64.f); l.lfoDepth = std::clamp(q[2], 0.f, 1.f); l.lfoCenter = std::clamp(q[3], 0.f, 1.f); l.lfoPhase = q[4]; lanes.push_back(std::move(l)); }
        else if (m[i * 3 + 2] == 2 && q) { l.peak = true; l.peakSrc = (int)q[0]; l.peakAtk = std::clamp(q[1], 0.f, 2000.f); l.peakRel = std::clamp(q[2], 0.f, 5000.f); l.peakLo = std::clamp(q[3], 0.f, 1.f); l.peakHi = std::clamp(q[4], 0.f, 1.f); l.peakInv = q[5] > 0.5f; l.peakBoost = std::clamp(q[6], 0.f, 64.f); lanes.push_back(std::move(l)); }
        else if (m[i * 3 + 2] == 5 && q) {
            l.envelope = true; l.envSrc = (int)q[0]; l.envP.attack = std::clamp(q[1], 0.f, 5000.f) * 0.001f; l.envP.hold = std::clamp(q[2], 0.f, 5000.f) * 0.001f; l.envP.decay = std::clamp(q[3], 0.f, 10000.f) * 0.001f;
            l.envP.sustain = std::clamp(q[4], 0.f, 1.f); l.envP.release = std::clamp(q[5], 0.f, 10000.f) * 0.001f; l.envLo = std::clamp(q[6], 0.f, 1.f); l.envHi = std::clamp(q[7], 0.f, 1.f); lanes.push_back(std::move(l));
        }
        else if (m[i * 3 + 2] == 4 && formulas && i < env->GetArrayLength(formulas)) {
            jstring js = (jstring)env->GetObjectArrayElement(formulas, i); const char* cs = js ? env->GetStringUTFChars(js, nullptr) : nullptr;
            std::string err; auto fx = cs ? zdsp::Formula::compile(cs, &err) : nullptr; if (cs) env->ReleaseStringUTFChars(js, cs); if (js) env->DeleteLocalRef(js);
            if (fx) { l.formula = true; l.fx = fx; lanes.push_back(std::move(l)); }   // a formula that does not compile is dropped (the app checks it first)
        }
        else if (m[i * 3 + 2] == 3 && q) { l.link = true; l.linkSrcTrack = (int)q[0]; l.linkSrcParam = (int)q[1]; l.linkInLo = std::clamp(q[2], 0.f, 1.f); l.linkInHi = std::clamp(q[3], 0.f, 1.f); l.linkOutLo = std::clamp(q[4], 0.f, 1.f); l.linkOutHi = std::clamp(q[5], 0.f, 1.f); l.linkInv = q[6] > 0.5f; l.linkGamma = std::clamp(q[7], 0.1f, 10.f); lanes.push_back(std::move(l)); }
        else if (!l.frames.empty()) lanes.push_back(std::move(l));
    }
    eng().setAutomation(track, std::move(lanes));
}
// Edits made in the plugin editor since the last call: [index, value, index, value, ...].
J(jfloatArray, pollEdits, jint track) {
    ZkParamChange ch[ZK_EDIT_RING]; int n = eng().pollEdits(track, ch, ZK_EDIT_RING);
    std::vector<jfloat> v(n * 2); for (int i = 0; i < n; i++) { v[i * 2] = (float)ch[i].index; v[i * 2 + 1] = ch[i].value; }
    jfloatArray a = env->NewFloatArray(n * 2); if (n) env->SetFloatArrayRegion(a, 0, n * 2, v.data()); return a;
}
J(jstring, paramText, jint track, jint index) { return env->NewStringUTF(eng().paramText(track, index).c_str()); }
J(void, setParam, jint track, jint index, jfloat v) { eng().setParam(track, index, v); }

static Recorder& rec() { static Recorder r; return r; }
// Returns "" on success or an error message.
J(jstring, recStart, jstring path, jint deviceId) { return env->NewStringUTF(rec().start(str(env, path), kProjectRate, deviceId).c_str()); }
// Returns [frames, dropped, inputBufferFrames, channels, ok].
J(jlongArray, recStop) {
    auto r = rec().stop(); jlong v[5] = {r.frames, r.dropped, r.inputBufferFrames, r.channels, r.ok ? 1 : 0};
    jlongArray a = env->NewLongArray(5); env->SetLongArrayRegion(a, 0, 5, v); return a;
}
J(jboolean, recActive) { return rec().active(); }
J(jfloat, recLevel) { return rec().level(); }
