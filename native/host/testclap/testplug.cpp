// A tiny CLAP instrument used to test the CLAP host of zhost.exe: a sine / square synth with two parameters (Volume 0..1, Wave 0..1 stepped) and a note port.
// Built with native/host/testclap/build.sh into testplug.clap (a Windows DLL that exports clap_entry). Not shipped with the app.
#define _USE_MATH_DEFINES
#include <clap/clap.h>
#include <cmath>
#include <cstring>
#include <cstdio>
#include <cstdint>

struct Plug { clap_plugin_t plugin; const clap_host_t* host; double rate = 48000, ph = 0, freq = 0, env = 0; int key = -1; float vol = 0.5f; int wave = 0; };
static const char* kFeatures[] = {CLAP_PLUGIN_FEATURE_INSTRUMENT, CLAP_PLUGIN_FEATURE_SYNTHESIZER, nullptr};
static const clap_plugin_descriptor_t kDesc = {CLAP_VERSION_INIT, "zedok.test.synth", "Zedok Test Synth", "ZedokMusic", "", "", "", "1.0", "a test instrument", kFeatures};

static uint32_t paramsCount(const clap_plugin_t*) { return 2; }
static bool paramsInfo(const clap_plugin_t*, uint32_t i, clap_param_info_t* p) {
    memset(p, 0, sizeof *p);
    if (i == 0) { p->id = 100; p->flags = CLAP_PARAM_IS_AUTOMATABLE; strcpy(p->name, "Volume"); p->min_value = 0; p->max_value = 1; p->default_value = 0.5; return true; }
    if (i == 1) { p->id = 200; p->flags = CLAP_PARAM_IS_AUTOMATABLE | CLAP_PARAM_IS_STEPPED; strcpy(p->name, "Wave"); strcpy(p->module, "Osc"); p->min_value = 0; p->max_value = 1; p->default_value = 0; return true; }
    return false;
}
static bool paramsValue(const clap_plugin_t* pl, clap_id id, double* v) { Plug* s = (Plug*)pl->plugin_data; if (id == 100) *v = s->vol; else if (id == 200) *v = s->wave; else return false; return true; }
static bool paramsText(const clap_plugin_t*, clap_id id, double v, char* out, uint32_t n) { if (id == 200) snprintf(out, n, "%s", v < 0.5 ? "Sine" : "Square"); else snprintf(out, n, "%.0f%%", v * 100); return true; }
static bool paramsFromText(const clap_plugin_t*, clap_id, const char*, double*) { return false; }
static void handle(Plug* s, const clap_event_header_t* h) {
    if (h->space_id != CLAP_CORE_EVENT_SPACE_ID) return;
    if (h->type == CLAP_EVENT_NOTE_ON) { auto* n = (const clap_event_note_t*)h; s->key = n->key; s->freq = 440.0 * std::pow(2.0, (n->key - 69) / 12.0); s->env = n->velocity; }
    else if (h->type == CLAP_EVENT_NOTE_OFF) { auto* n = (const clap_event_note_t*)h; if (n->key == s->key) { s->key = -1; } }
    else if (h->type == CLAP_EVENT_PARAM_VALUE) { auto* p = (const clap_event_param_value_t*)h; if (p->param_id == 100) s->vol = (float)p->value; else if (p->param_id == 200) s->wave = p->value >= 0.5 ? 1 : 0; }
    else if (h->type == CLAP_EVENT_MIDI) { auto* m = (const clap_event_midi_t*)h; if ((m->data[0] & 0xF0) == 0xB0 && (m->data[1] == 123 || m->data[1] == 120)) s->key = -1; }
}
static void paramsFlush(const clap_plugin_t* pl, const clap_input_events_t* in, const clap_output_events_t*) { Plug* s = (Plug*)pl->plugin_data; for (uint32_t i = 0; i < in->size(in); i++) handle(s, in->get(in, i)); }
static const clap_plugin_params_t kParams = {paramsCount, paramsInfo, paramsValue, paramsText, paramsFromText, paramsFlush};
static uint32_t apCount(const clap_plugin_t*, bool isInput) { return isInput ? 0 : 1; }
static bool apGet(const clap_plugin_t*, uint32_t i, bool isInput, clap_audio_port_info_t* info) { if (isInput || i) return false; memset(info, 0, sizeof *info); info->id = 0; strcpy(info->name, "out"); info->channel_count = 2; info->flags = CLAP_AUDIO_PORT_IS_MAIN; info->port_type = CLAP_PORT_STEREO; return true; }
static const clap_plugin_audio_ports_t kAudioPorts = {apCount, apGet};
static uint32_t npCount(const clap_plugin_t*, bool isInput) { return isInput ? 1 : 0; }
static bool npGet(const clap_plugin_t*, uint32_t i, bool isInput, clap_note_port_info_t* info) { if (!isInput || i) return false; memset(info, 0, sizeof *info); info->id = 0; strcpy(info->name, "notes"); info->supported_dialects = CLAP_NOTE_DIALECT_CLAP | CLAP_NOTE_DIALECT_MIDI; info->preferred_dialect = CLAP_NOTE_DIALECT_CLAP; return true; }
static const clap_plugin_note_ports_t kNotePorts = {npCount, npGet};

static bool pInit(const clap_plugin_t*) { return true; } static void pDestroy(const clap_plugin_t* pl) { delete (Plug*)pl->plugin_data; }
static bool pActivate(const clap_plugin_t* pl, double sr, uint32_t, uint32_t) { ((Plug*)pl->plugin_data)->rate = sr; return true; }
static void pDeactivate(const clap_plugin_t*) {} static bool pStart(const clap_plugin_t*) { return true; } static void pStop(const clap_plugin_t*) {} static void pReset(const clap_plugin_t*) {}
static clap_process_status pProcess(const clap_plugin_t* pl, const clap_process_t* pr) {
    Plug* s = (Plug*)pl->plugin_data; const uint32_t n = pr->frames_count; uint32_t next = 0; const uint32_t ne = pr->in_events->size(pr->in_events);
    float* L = pr->audio_outputs[0].data32[0]; float* R = pr->audio_outputs[0].data32[1];
    for (uint32_t i = 0; i < n; i++) {
        while (next < ne) { const clap_event_header_t* h = pr->in_events->get(pr->in_events, next); if (h->time > i) break; handle(s, h); next++; }
        double v = 0;
        if (s->key >= 0) { s->ph += s->freq / s->rate; s->ph -= std::floor(s->ph); v = s->wave ? (s->ph < 0.5 ? 1.0 : -1.0) : std::sin(2 * M_PI * s->ph); }
        L[i] = R[i] = (float)(v * 0.5 * s->vol);
    }
    return CLAP_PROCESS_CONTINUE;
}
static const void* pExt(const clap_plugin_t*, const char* id) { if (!strcmp(id, CLAP_EXT_PARAMS)) return &kParams; if (!strcmp(id, CLAP_EXT_AUDIO_PORTS)) return &kAudioPorts; if (!strcmp(id, CLAP_EXT_NOTE_PORTS)) return &kNotePorts; return nullptr; }
static void pMain(const clap_plugin_t*) {}

static uint32_t fCount(const clap_plugin_factory_t*) { return 1; }
static const clap_plugin_descriptor_t* fDesc(const clap_plugin_factory_t*, uint32_t i) { return i == 0 ? &kDesc : nullptr; }
static const clap_plugin_t* fCreate(const clap_plugin_factory_t*, const clap_host_t* host, const char* id) {
    if (strcmp(id, kDesc.id)) return nullptr; Plug* s = new Plug(); s->host = host;
    s->plugin = {&kDesc, s, pInit, pDestroy, pActivate, pDeactivate, pStart, pStop, pReset, pProcess, pExt, pMain}; return &s->plugin;
}
static const clap_plugin_factory_t kFactory = {fCount, fDesc, fCreate};
static bool eInit(const char*) { return true; } static void eDeinit() {}
static const void* eFactory(const char* id) { return !strcmp(id, CLAP_PLUGIN_FACTORY_ID) ? &kFactory : nullptr; }
extern "C" CLAP_EXPORT const clap_plugin_entry_t clap_entry = {CLAP_VERSION_INIT, eInit, eDeinit, eFactory};
