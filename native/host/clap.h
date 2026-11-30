// CLAP host side of zhost.exe: loads a 64-bit CLAP plugin (.clap, a Windows DLL that exports `clap_entry`) and serves it through the same shared-memory bridge as VST3 / VST2.
// Uses the official CLAP headers (MIT, native/host/clap_inc). Included by zhost.cpp after the helpers it uses (gB, fail, serve).
#pragma once
#include <string>
#include <vector>
#include <cmath>
#include <clap/clap.h>

namespace clapx {
static const clap_plugin_t* gP = nullptr; static const clap_plugin_params_t* gPar = nullptr; static const clap_plugin_gui_t* gGui = nullptr;
static HWND gEditWnd = nullptr; static double gRate = 44100; static int gFrames = 128; static double gPpq = 0;
static DWORD gMainTid = 0, gAudioTid = 0; static volatile bool gServing = false; static bool gDumping = false;
struct ParamDesc { clap_id id; double lo, hi, def; bool stepped; };
static std::vector<ParamDesc> gParams;
static std::vector<clap_event_param_value_t> gPending;   // values changed by the plugin's own editor, not yet mirrored into the bridge

// ---------------------------------------------------------------- host callbacks
static bool tcMain(const clap_host_t*) { const DWORD t = GetCurrentThreadId(); return t == gMainTid || !gServing || t != gAudioTid || true; }
static bool tcAudio(const clap_host_t*) { return gServing && GetCurrentThreadId() == gAudioTid; }
static const clap_host_thread_check_t kThreadCheck = {tcMain, tcAudio};
static void hpRescan(const clap_host_t*, clap_param_rescan_flags) {}
static void hpClear(const clap_host_t*, clap_id, clap_param_clear_flags) {}
static void hpFlush(const clap_host_t*) {}
static const clap_host_params_t kHostParams = {hpRescan, hpClear, hpFlush};
static void hgHints(const clap_host_t*) {}
static bool hgResize(const clap_host_t*, uint32_t w, uint32_t h) {
    if (gEditWnd && w > 0 && h > 0) {
        RECT rc{0, 0, (LONG)w, (LONG)h}; LONG st = GetWindowLongA(gEditWnd, GWL_STYLE); AdjustWindowRect(&rc, st, FALSE);
        SetWindowPos(gEditWnd, nullptr, 0, 0, rc.right - rc.left, rc.bottom - rc.top, SWP_NOMOVE | SWP_NOZORDER | SWP_NOACTIVATE);
        if (gB) { gB->gui_w = w; gB->gui_h = h; }
    }
    return true;
}
static bool hgShow(const clap_host_t*) { return true; } static bool hgHide(const clap_host_t*) { return true; } static void hgClosed(const clap_host_t*, bool) {}
static const clap_host_gui_t kHostGui = {hgHints, hgResize, hgShow, hgHide, hgClosed};
static void hlLog(const clap_host_t*, clap_log_severity sev, const char* msg) { if (gDumping) printf("[plugin log %d] %s\n", (int)sev, msg ? msg : ""); }
static const clap_host_log_t kHostLog = {hlLog};
static const void* hostExt(const clap_host_t*, const char* id) {
    if (!id) return nullptr;
    if (!strcmp(id, CLAP_EXT_THREAD_CHECK)) return &kThreadCheck; if (!strcmp(id, CLAP_EXT_PARAMS)) return &kHostParams;
    if (!strcmp(id, CLAP_EXT_GUI)) return &kHostGui; if (!strcmp(id, CLAP_EXT_LOG)) return &kHostLog;
    return nullptr;
}
static void hostRestart(const clap_host_t*) {} static void hostProcess(const clap_host_t*) {} static void hostCallback(const clap_host_t*) {}
static const clap_host_t kHost = {CLAP_VERSION_INIT, nullptr, "ZedokMusic", "ZedokMusic", "", "1", hostExt, hostRestart, hostProcess, hostCallback};

// ---------------------------------------------------------------- loading
struct Loaded { const clap_plugin_entry_t* entry = nullptr; const clap_plugin_factory_t* fac = nullptr; const clap_plugin_descriptor_t* desc = nullptr; };
static bool hasFeature(const clap_plugin_descriptor_t* d, const char* f) { if (!d || !d->features) return false; for (const char* const* p = d->features; *p; p++) if (!strcmp(*p, f)) return true; return false; }
static int kindOf(const clap_plugin_descriptor_t* d) { return hasFeature(d, CLAP_PLUGIN_FEATURE_INSTRUMENT) ? 1 : (hasFeature(d, CLAP_PLUGIN_FEATURE_AUDIO_EFFECT) ? 2 : (hasFeature(d, CLAP_PLUGIN_FEATURE_NOTE_EFFECT) ? 0 : 0)); }
static bool load(HMODULE m, const char* path, Loaded& L) {
    L.entry = (const clap_plugin_entry_t*)GetProcAddress(m, "clap_entry"); if (!L.entry || !L.entry->init || !L.entry->get_factory) return false;
    if (!L.entry->init(path)) return false;
    L.fac = (const clap_plugin_factory_t*)L.entry->get_factory(CLAP_PLUGIN_FACTORY_ID); if (!L.fac || !L.fac->get_plugin_count || L.fac->get_plugin_count(L.fac) == 0) return false;
    // the first plugin that is an instrument or an effect (a file can hold several)
    const uint32_t n = L.fac->get_plugin_count(L.fac);
    for (uint32_t i = 0; i < n; i++) { const clap_plugin_descriptor_t* d = L.fac->get_plugin_descriptor(L.fac, i); if (d && kindOf(d)) { L.desc = d; return true; } }
    L.desc = L.fac->get_plugin_descriptor(L.fac, 0); return L.desc != nullptr;
}
static bool create(Loaded& L) {
    gP = L.fac->create_plugin(L.fac, &kHost, L.desc->id); if (!gP) return false;
    if (!gP->init(gP)) { gP->destroy(gP); gP = nullptr; return false; }
    gPar = (const clap_plugin_params_t*)gP->get_extension(gP, CLAP_EXT_PARAMS); gGui = (const clap_plugin_gui_t*)gP->get_extension(gP, CLAP_EXT_GUI);
    return true;
}

// `--probe` for a CLAP file: kind (1 instrument, 2 effect, 0 unknown) and name; -1 when the DLL is not a CLAP plugin.
static int probe(HMODULE m, const char* path, const char* outFile) {
    int kind = -1; char name[64] = ""; Loaded L;
    if (load(m, path, L)) { kind = kindOf(L.desc); snprintf(name, sizeof name, "%s", L.desc->name ? L.desc->name : "CLAP plugin"); }
    FILE* f = fopen(outFile, "w"); if (!f) return 3;
    fprintf(f, "%d\t%s\n", kind, name); fclose(f);
    fflush(stdout); TerminateProcess(GetCurrentProcess(), 0);
    return 0;
}

// ---------------------------------------------------------------- events and audio
struct EvBuf {   // the input events of one block: notes and parameter values, sorted by time
    static constexpr int kMax = ZK_MAX_EVENTS + 140 + ZK_MAX_PARAM_CHANGES;
    union Any { clap_event_note_t note; clap_event_param_value_t pv; clap_event_midi_t midi; clap_event_transport_t tr; }; Any ev[kMax]; int n = 0;
    clap_event_header_t* at(int i) { return &ev[i].note.header; }
};
static EvBuf gEv; static EvBuf gOut;
static uint32_t inSize(const clap_input_events_t*) { return (uint32_t)gEv.n; }
static const clap_event_header_t* inGet(const clap_input_events_t*, uint32_t i) { return i < (uint32_t)gEv.n ? gEv.at((int)i) : nullptr; }
static bool outPush(const clap_output_events_t*, const clap_event_header_t* h) {
    if (h && h->type == CLAP_EVENT_PARAM_VALUE && h->size >= sizeof(clap_event_param_value_t)) gPending.push_back(*(const clap_event_param_value_t*)h);
    return true;
}
static void textOf(uint32_t index, double value, char* out, size_t cap) {
    out[0] = 0; if (!gPar || index >= gParams.size()) return;
    char t[64] = ""; if (gPar->value_to_text && gPar->value_to_text(gP, gParams[index].id, value, t, sizeof t)) snprintf(out, cap, "%s", t); else snprintf(out, cap, "%.3g", value);
}
static float toNorm(uint32_t i, double v) { const ParamDesc& p = gParams[i]; return p.hi > p.lo ? (float)std::min(1.0, std::max(0.0, (v - p.lo) / (p.hi - p.lo))) : 0.f; }
static double toReal(uint32_t i, float n) { const ParamDesc& p = gParams[i]; double v = p.lo + (double)std::min(1.f, std::max(0.f, n)) * (p.hi - p.lo); if (p.stepped) v = std::floor(v + 0.5); return v; }

static void readParams(uint32_t& np) {
    gParams.clear(); np = 0; if (!gPar || !gPar->count) return;
    const uint32_t n = std::min<uint32_t>(gPar->count(gP), ZK_MAX_PARAMS);
    for (uint32_t i = 0; i < n; i++) { clap_param_info_t pi{}; if (!gPar->get_info(gP, i, &pi)) { pi.id = CLAP_INVALID_ID; }
        ParamDesc d{pi.id, pi.min_value, pi.max_value, pi.default_value, (pi.flags & CLAP_PARAM_IS_STEPPED) != 0}; if (pi.flags & CLAP_PARAM_IS_HIDDEN) d.lo = d.hi = 0;
        gParams.push_back(d); }
    np = n;
}

// The process call. [in] / [out] are stereo (the plugin gets what it declares through audio ports; everything else is silent).
struct Audio { int nIn = 0, nOut = 0; std::vector<float> inL, inR, outL, outR; };
static void process(Audio& a, int n, const ZkEvent* ev, int nev, const ZkParamChange* ch, int nch, const ZkBridge* B) {
    gEv.n = 0;
    auto push = [&](int type, uint32_t off, auto fill) { if (gEv.n >= EvBuf::kMax) return; auto& e = gEv.ev[gEv.n]; memset(&e, 0, sizeof e); e.note.header.size = sizeof(e.note); e.note.header.time = std::min<uint32_t>(off, (uint32_t)n - 1);
        e.note.header.space_id = CLAP_CORE_EVENT_SPACE_ID; e.note.header.type = (uint16_t)type; fill(e); gEv.n++; };
    for (int i = 0; i < nch && ch; i++) if (ch[i].index < gParams.size()) {
        const uint32_t idx = ch[i].index; const double v = toReal(idx, ch[i].value);
        push(CLAP_EVENT_PARAM_VALUE, 0, [&](EvBuf::Any& e) { e.pv.header.size = sizeof(e.pv); e.pv.param_id = gParams[idx].id; e.pv.cookie = nullptr; e.pv.note_id = -1; e.pv.port_index = -1; e.pv.channel = -1; e.pv.key = -1; e.pv.value = v; });
        if (gB) { gB->values[idx] = ch[i].value; textOf(idx, v, gB->texts[idx], sizeof gB->texts[0]); }
    }
    for (int i = 0; i < nev; i++) {
        if (ev[i].type == ZK_NOTE_ON || ev[i].type == ZK_NOTE_OFF) {
            push(ev[i].type == ZK_NOTE_ON ? CLAP_EVENT_NOTE_ON : CLAP_EVENT_NOTE_OFF, ev[i].offset, [&](EvBuf::Any& e) { e.note.note_id = -1; e.note.port_index = 0; e.note.channel = (int16_t)(ev[i].channel & 15); e.note.key = ev[i].pitch; e.note.velocity = ev[i].type == ZK_NOTE_ON ? ev[i].velocity / 127.0 : 0.0; });
        } else if (ev[i].type == ZK_ALL_NOTES_OFF) {   // CC 123 (all notes off) and 120 (all sound off) as MIDI events, which plugins that take notes through MIDI understand
            for (int cc : {123, 120}) push(CLAP_EVENT_MIDI, ev[i].offset, [&](EvBuf::Any& e) { e.midi.header.size = sizeof(e.midi); e.midi.port_index = 0; e.midi.data[0] = (uint8_t)(0xB0 | (ev[i].channel & 15)); e.midi.data[1] = (uint8_t)cc; e.midi.data[2] = 0; });
        }
    }
    // the transport, for plugins that follow the host's tempo and position
    clap_event_transport_t tr{}; tr.header.size = sizeof tr; tr.header.time = 0; tr.header.space_id = CLAP_CORE_EVENT_SPACE_ID; tr.header.type = CLAP_EVENT_TRANSPORT;
    const double bpm = B && B->tempo >= 20.0 && B->tempo <= 400.0 ? B->tempo : 120.0; const bool playing = B && B->ppq >= 0.0;
    tr.flags = CLAP_TRANSPORT_HAS_TEMPO | CLAP_TRANSPORT_HAS_BEATS_TIMELINE | CLAP_TRANSPORT_HAS_SECONDS_TIMELINE | CLAP_TRANSPORT_HAS_TIME_SIGNATURE | (playing ? CLAP_TRANSPORT_IS_PLAYING : 0);
    tr.tempo = bpm; tr.song_pos_beats = (clap_beattime)std::llround(gPpq * (double)CLAP_BEATTIME_FACTOR); tr.song_pos_seconds = (clap_sectime)std::llround(gPpq * 60.0 / bpm * (double)CLAP_SECTIME_FACTOR);
    tr.tsig_num = B && B->sig_num ? (uint16_t)B->sig_num : 4; tr.tsig_denom = B && B->sig_den ? (uint16_t)B->sig_den : 4;
    clap_input_events_t in{nullptr, inSize, inGet}; clap_output_events_t out{nullptr, outPush};
    std::fill(a.outL.begin(), a.outL.end(), 0.f); std::fill(a.outR.begin(), a.outR.end(), 0.f);
    float* inCh[2] = {a.inL.data(), a.inR.data()}; float* outCh[2] = {a.outL.data(), a.outR.data()};
    clap_audio_buffer_t ib{}, ob{}; ib.channel_count = 2; ib.data32 = inCh; ob.channel_count = 2; ob.data32 = outCh;
    clap_process_t p{}; p.steady_time = -1; p.frames_count = (uint32_t)n; p.transport = &tr; p.audio_inputs = a.nIn ? &ib : nullptr; p.audio_inputs_count = a.nIn ? 1 : 0; p.audio_outputs = &ob; p.audio_outputs_count = 1; p.in_events = &in; p.out_events = &out;
    if (gP->process(gP, &p) == CLAP_PROCESS_ERROR) std::fill(a.outL.begin(), a.outL.end(), 0.f);
    if (!playing) gPpq += n / gRate * bpm / 60.0; else gPpq = B->ppq;
    if (gB) for (auto& pv : gPending) for (uint32_t i = 0; i < gParams.size(); i++) if (gParams[i].id == pv.param_id) { gB->values[i] = toNorm(i, pv.value); textOf(i, pv.value, gB->texts[i], sizeof gB->texts[0]);
        uint32_t h = gB->edit_head; gB->edits[h % ZK_EDIT_RING] = ZkParamChange{i, gB->values[i]}; MemoryBarrier(); gB->edit_head = h + 1; }
    gPending.clear();
}

// ---------------------------------------------------------------- activation shared by run / dump / edit
static bool activate(double rate, int frames, int& nIn) {
    gRate = rate; gFrames = frames; nIn = 0;
    if (auto ap = (const clap_plugin_audio_ports_t*)gP->get_extension(gP, CLAP_EXT_AUDIO_PORTS)) if (ap->count) nIn = ap->count(gP, true) > 0 ? 1 : 0;
    if (!gP->activate(gP, rate, 1, (uint32_t)frames)) return false;
    return gP->start_processing ? gP->start_processing(gP) : true;
}

// ---------------------------------------------------------------- the editor
static bool guiSize(uint32_t& w, uint32_t& h) { return gGui && gGui->get_size && gGui->get_size(gP, &w, &h); }
static DWORD WINAPI guiThread(LPVOID) {
    WNDCLASSA wc{}; wc.lpfnWndProc = DefWindowProcA; wc.hInstance = GetModuleHandleA(nullptr); wc.lpszClassName = "ZedokClapEditor"; wc.hbrBackground = (HBRUSH)GetStockObject(BLACK_BRUSH);
    RegisterClassA(&wc); gMainTid = GetCurrentThreadId();
    bool open = false;
    auto closeView = [&]() {
        if (open && gGui) { gGui->hide(gP); gGui->destroy(gP); open = false; }
        if (gEditWnd) { DestroyWindow(gEditWnd); gEditWnd = nullptr; }
        gB->gui_w = gB->gui_h = 0; InterlockedExchange((volatile LONG*)&gB->gui_state, ZK_GUI_CLOSED);
    };
    while (!gB->quit) {
        MSG m; while (PeekMessageA(&m, nullptr, 0, 0, PM_REMOVE)) { TranslateMessage(&m); DispatchMessageA(&m); }
        const uint32_t cmd = gB->gui_cmd;
        if (cmd == ZK_GUI_OPEN) {
            InterlockedExchange((volatile LONG*)&gB->gui_cmd, ZK_GUI_NONE);
            if (!open) {
                const int px = (int)gB->gui_x_pos_req, py = (int)gB->gui_y_pos_req;
                bool ok = gGui && gGui->is_api_supported(gP, CLAP_WINDOW_API_WIN32, false) && gGui->create(gP, CLAP_WINDOW_API_WIN32, false);
                uint32_t w = 400, h = 300;
                if (ok) { guiSize(w, h); gEditWnd = CreateWindowExA(WS_EX_TOOLWINDOW, "ZedokClapEditor", "Editor", WS_POPUP, px, py, (int)w, (int)h, nullptr, nullptr, wc.hInstance, nullptr);
                    clap_window_t cw{}; cw.api = CLAP_WINDOW_API_WIN32; cw.win32 = gEditWnd; ok = gEditWnd && gGui->set_parent(gP, &cw);
                    if (!ok) gGui->destroy(gP); }
                if (!ok) { if (gEditWnd) { DestroyWindow(gEditWnd); gEditWnd = nullptr; } InterlockedExchange((volatile LONG*)&gB->gui_state, ZK_GUI_FAILED); }
                else {
                    open = true; guiSize(w, h); gGui->show(gP);
                    SetWindowPos(gEditWnd, HWND_TOP, px, py, (int)w, (int)h, SWP_NOACTIVATE | SWP_SHOWWINDOW);
                    gB->gui_x = px; gB->gui_y = py; gB->gui_w = w; gB->gui_h = h; InterlockedExchange((volatile LONG*)&gB->gui_state, ZK_GUI_OPENED);
                }
            }
        } else if (cmd == ZK_GUI_CLOSE) { InterlockedExchange((volatile LONG*)&gB->gui_cmd, ZK_GUI_NONE); closeView(); }
        MsgWaitForMultipleObjects(0, nullptr, FALSE, 16, QS_ALLINPUT);
    }
    closeView();
    return 0;
}

// `--edit` for a CLAP file: the editor in a normal window (licences, one-time setup), no audio.
static LRESULT CALLBACK editProc(HWND h, UINT msg, WPARAM w, LPARAM l) {
    if (msg == WM_CLOSE) { DestroyWindow(h); return 0; } if (msg == WM_DESTROY) { PostQuitMessage(0); return 0; }
    return DefWindowProcA(h, msg, w, l);
}
static int edit(HMODULE m, const char* path) {
    static ZkBridge dummy; gB = &dummy; gMainTid = GetCurrentThreadId(); Loaded L;
    if (!load(m, path, L)) { MessageBoxA(nullptr, "This is not a VST or CLAP plugin.", "ZedokMusic", MB_OK); return 21; }
    if (!create(L)) { MessageBoxA(nullptr, "The plugin did not start.", "ZedokMusic", MB_OK); return 23; }
    int nIn; activate(44100, 512, nIn);
    if (!gGui || !gGui->is_api_supported(gP, CLAP_WINDOW_API_WIN32, false) || !gGui->create(gP, CLAP_WINDOW_API_WIN32, false)) { MessageBoxA(nullptr, "This plugin has no editor.", "ZedokMusic", MB_OK); return 24; }
    uint32_t w = 400, h = 300; guiSize(w, h);
    WNDCLASSA wc{}; wc.lpfnWndProc = editProc; wc.hInstance = GetModuleHandleA(nullptr); wc.lpszClassName = "ZedokClapWindow"; wc.hbrBackground = (HBRUSH)GetStockObject(BLACK_BRUSH); wc.hCursor = LoadCursor(nullptr, IDC_ARROW);
    RegisterClassA(&wc); RECT rc{0, 0, (LONG)w, (LONG)h}; AdjustWindowRect(&rc, WS_OVERLAPPED | WS_CAPTION | WS_SYSMENU, FALSE);
    std::string title = std::string(L.desc->name ? L.desc->name : "CLAP plugin") + " (plugin)";
    gEditWnd = CreateWindowExA(0, "ZedokClapWindow", title.c_str(), WS_OVERLAPPED | WS_CAPTION | WS_SYSMENU | WS_VISIBLE, 16, 16, rc.right - rc.left, rc.bottom - rc.top, nullptr, nullptr, wc.hInstance, nullptr);
    clap_window_t cw{}; cw.api = CLAP_WINDOW_API_WIN32; cw.win32 = gEditWnd;
    if (!gEditWnd || !gGui->set_parent(gP, &cw)) { MessageBoxA(nullptr, "The editor could not be attached.", "ZedokMusic", MB_OK); return 26; }
    gGui->show(gP);
    MSG msg; while (GetMessageA(&msg, nullptr, 0, 0)) { TranslateMessage(&msg); DispatchMessageA(&msg); }
    fflush(stdout); TerminateProcess(GetCurrentProcess(), 0);
    return 0;
}

// `--clapdump <file.clap>`: a self-test with no bridge: lists the plugin and its parameters, plays a note through it and prints what came out (used by the offline tests).
static int dump(HMODULE m, const char* path) {
    gDumping = true; gMainTid = GetCurrentThreadId(); gAudioTid = gMainTid; Loaded L;
    if (!load(m, path, L)) { printf("NOT_CLAP\n"); return 21; }
    printf("name=%s id=%s kind=%d\n", L.desc->name ? L.desc->name : "", L.desc->id ? L.desc->id : "", kindOf(L.desc));
    if (!create(L)) { printf("CREATE_FAILED\n"); return 23; }
    uint32_t np = 0; readParams(np); printf("params=%u gui=%d\n", np, gGui ? 1 : 0);
    for (uint32_t i = 0; i < np; i++) { clap_param_info_t pi{}; gPar->get_info(gP, i, &pi); printf("param %u id=%u name=%s range=%g..%g default=%g stepped=%d\n", i, pi.id, pi.name, pi.min_value, pi.max_value, pi.default_value, (pi.flags & CLAP_PARAM_IS_STEPPED) ? 1 : 0); }
    int nIn = 0; if (!activate(48000, 128, nIn)) { printf("ACTIVATE_FAILED\n"); return 24; }
    gServing = true; Audio a; a.nIn = nIn; a.inL.assign(128, 0.f); a.inR.assign(128, 0.f); a.outL.assign(128, 0.f); a.outR.assign(128, 0.f); static ZkBridge B{}; B.tempo = 120; B.ppq = -1.0;
    auto rms = [&](int blocks, const ZkEvent* ev, int nev, const ZkParamChange* ch, int nch) { double s = 0; for (int b = 0; b < blocks; b++) { process(a, 128, b == 0 ? ev : nullptr, b == 0 ? nev : 0, b == 0 ? ch : nullptr, b == 0 ? nch : 0, &B); for (int i = 0; i < 128; i++) s += (double)a.outL[i] * a.outL[i]; } return std::sqrt(s / (blocks * 128.0)); };
    printf("silent_rms=%.5f\n", rms(20, nullptr, 0, nullptr, 0));
    ZkEvent on{0, ZK_NOTE_ON, 0, 69, 100}; printf("note_rms=%.5f\n", rms(60, &on, 1, nullptr, 0));
    if (np > 0) { ZkParamChange c{0, 0.f}; printf("param0_zero_rms=%.5f\n", rms(30, nullptr, 0, &c, 1)); ZkParamChange c1{0, 1.f}; printf("param0_full_rms=%.5f\n", rms(30, nullptr, 0, &c1, 1)); }
    ZkEvent off{0, ZK_NOTE_OFF, 0, 69, 0}; rms(1, &off, 1, nullptr, 0); printf("after_off_rms=%.5f\n", rms(200, nullptr, 0, nullptr, 0));
    printf("DONE\n"); fflush(stdout); TerminateProcess(GetCurrentProcess(), 0);
    return 0;
}

// Normal start: sets the plugin up, publishes its parameters, warms it up and serves blocks.
static int run(ZkBridge* B, HMODULE m, const char* path, int frames, double rate) {
    Loaded L; gB = B; gMainTid = GetCurrentThreadId(); gAudioTid = gMainTid;
    if (!load(m, path, L)) return fail(B, 21, "no clap_entry / GetPluginFactory (not a plugin?)");
    if (!create(L)) return fail(B, 23, "the CLAP plugin did not start");
    snprintf(B->plugin_name, sizeof B->plugin_name, "%s", L.desc->name ? L.desc->name : "CLAP plugin"); B->plugin_kind = kindOf(L.desc);
    uint32_t np = 0; readParams(np);
    for (uint32_t i = 0; i < np; i++) { clap_param_info_t pi{}; gPar->get_info(gP, i, &pi); ZkParamInfo& o = B->params[i]; o.id = pi.id; o.flags = 0;
        o.step_count = (pi.flags & CLAP_PARAM_IS_STEPPED) && pi.max_value > pi.min_value ? (uint32_t)std::lround(pi.max_value - pi.min_value) : 0;
        if (pi.module[0]) snprintf(o.name, sizeof o.name, "%s/%s", pi.module, pi.name); else snprintf(o.name, sizeof o.name, "%s", pi.name); if (!o.name[0]) snprintf(o.name, sizeof o.name, "Param %u", i + 1);
        o.units[0] = 0; o.default_norm = toNorm(i, pi.default_value); double v = pi.default_value; gPar->get_value(gP, pi.id, &v); B->values[i] = toNorm(i, v); textOf(i, v, B->texts[i], sizeof B->texts[0]); }
    B->n_params = np;
    int nIn = 0; if (!activate(rate, frames, nIn)) return fail(B, 24, "the CLAP plugin could not be activated");
    B->in_channels = nIn ? 2 : 0; B->out_channels = 2;
    Audio a; a.nIn = nIn; a.inL.assign(frames, 0.f); a.inR.assign(frames, 0.f); a.outL.assign(frames, 0.f); a.outR.assign(frames, 0.f);
    ZkEvent on{0, ZK_NOTE_ON, 0, 60, 100}, off{0, ZK_NOTE_OFF, 0, 60, 0};
    for (int b = 0; b < 300; b++) { if (b == 5) process(a, frames, &on, 1, nullptr, 0, B); else if (b == 150) process(a, frames, &off, 1, nullptr, 0, B); else process(a, frames, nullptr, 0, nullptr, 0, B); }   // warm the dynarec up before going realtime
    ZkEvent panic{0, ZK_ALL_NOTES_OFF, 0, 0, 0}; process(a, frames, &panic, 1, nullptr, 0, B); for (int b = 0; b < 100; b++) process(a, frames, nullptr, 0, nullptr, 0, B);
    gServing = true;
    printf("zhost ready (CLAP): %s, frames=%d rate=%.0f in=%d params=%u\n", L.desc->name ? L.desc->name : "", frames, rate, nIn, np); fflush(stdout);
    InterlockedExchange((volatile LONG*)&B->host_state, ZK_HOST_READY);
    CreateThread(nullptr, 0, guiThread, nullptr, 0, nullptr);   // always: a plugin without an editor must answer "failed" to the app, not leave it waiting
    serve(B, frames, rate, nIn, [&](int n, int nev, int nch) {
        if (nIn) { memcpy(a.inL.data(), B->in[0], n * 4); memcpy(a.inR.data(), B->in[1], n * 4); }
        process(a, n, B->events, nev, B->changes, nch, B);
        memcpy(B->out[0], a.outL.data(), n * 4); memcpy(B->out[1], a.outR.data(), n * 4);
    });
    gServing = false; if (gP->stop_processing) gP->stop_processing(gP); gP->deactivate(gP); gP->destroy(gP);
    return 0;
}
}  // namespace clapx
