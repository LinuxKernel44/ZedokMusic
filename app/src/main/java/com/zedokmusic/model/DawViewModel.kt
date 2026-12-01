package com.zedokmusic.model

import androidx.compose.ui.graphics.toArgb
import kotlin.math.roundToInt
import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zedokmusic.settings.AppSettings
import com.zedokmusic.wine.deleteTree
import com.zedokmusic.engine.NativeEngine
import com.zedokmusic.engine.MidiInput
import com.zedokmusic.engine.AacEncoder
import com.zedokmusic.engine.PluginHost
import com.zedokmusic.wine.StorageFolder
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Holds the project (in beats), mirrors it into the native engine, and runs the UI ticker (playhead, meters, plugin state). */
class DawViewModel(app: Application) : AndroidViewModel(app) {
    private val e = NativeEngine
    private val host = PluginHost(app)
    val workspace: File? = StorageFolder.saved(app)
    /** Project folders (FL Studio style: one folder per project, see [ProjectStore]). */
    val store: ProjectStore? = workspace?.let { ProjectStore(it).also { s -> s.root.mkdirs(); s.migrateLegacy() } }
    private val prefs = app.getSharedPreferences("zedok", 0)
    var projectName by mutableStateOf(store?.let { s -> prefs.getString("project", null)?.takeIf { s.exists(it) } ?: s.list().firstOrNull()?.name } ?: "Untitled"); private set
    /** True while another project is being opened. */
    var projectBusy by mutableStateOf(false); private set
    /** True when the open project was written by a newer app: it is shown empty and never saved, so the newer file is not overwritten. */
    private var formatLocked = false
    /** Project-wide undo / redo (see [History]). Declared before the init block because load() runs from the constructor. */
    private val hist = History()
    var historyRev by mutableIntStateOf(0); private set
    val undoLabel: String? get() { historyRev; return hist.undoName }
    val redoLabel: String? get() { historyRev; return hist.redoName }
    private fun record(name: String, key: String? = null, undo: () -> Unit, redo: () -> Unit) { hist.record(name, key, undo, redo); historyRev++ }
    fun undo() { val n = hist.undo() ?: return; historyRev++; dirty = true; message = "Undo: $n" }
    fun redo() { val n = hist.redo() ?: return; historyRev++; dirty = true; message = "Redo: $n" }
    private fun clearHistory() { hist.clear(); historyRev++ }

    // ---------- patterns and the playlist (declared before the init block: load() runs from the constructor) ----------
    val patterns = androidx.compose.runtime.mutableStateListOf<PatternM>()
    val playlist = androidx.compose.runtime.mutableStateListOf<PatternClipM>()
    // automation clips (declared here, before the init block: load() runs from the constructor)
    val autoClips = androidx.compose.runtime.mutableStateListOf<AutoClipM>()
    val autoPlaces = androidx.compose.runtime.mutableStateListOf<AutoPlaceM>()
    var selectedAutoClip by mutableStateOf<AutoClipM?>(null)
    private var autoClipCounter = 0
    /** The pattern the piano roll edits (its notes are the instrument tracks' [TrackM.notes]). */
    var currentPattern by mutableStateOf<PatternM?>(null); private set
    /** The placement picked in the playlist's pattern lane. */
    var selectedPatternClip by mutableStateOf<PatternClipM?>(null)
    /** The pitch the step sequencer uses for a melodic track (track id -> MIDI note; default C4). */
    val stepPitches = androidx.compose.runtime.mutableStateMapOf<Int, Int>()
    fun stepPitch(t: TrackM): Int = stepPitches[t.id] ?: 60
    fun setStepPitch(t: TrackM, p: Int) { stepPitches[t.id] = p.coerceIn(0, 127) }
    /** true = the playlist plays (Song); false = the current pattern alone, looped, and the audio clips are silent (Pattern mode, like FL Studio's). */
    var songMode by mutableStateOf(true); private set
    fun switchSongMode(on: Boolean) {
        if (songMode == on) return
        songMode = on; applyLoop(); syncAllNotes(); applyClipGains(); dirty = true
    }
    private fun applyClipGains() { for (t in tracks) for (c in t.clips) e.setClipGain(c.engineId, if (songMode) Math.pow(10.0, c.gainDb / 20.0).toFloat() else 0f) }
    /** Tempo changes after beat 0 (the tempo from the start is [bpm]) and the markers of the timeline; saved with the project. */
    val tempoChanges = androidx.compose.runtime.mutableStateListOf<TempoPoint>()
    val markers = androidx.compose.runtime.mutableStateListOf<MarkerM>()
    private var tm = TempoMap(DEFAULT_BPM)
    /** Time signature changes after beat 0 (4/4 at the start); they set the bar lines of the arrangement ruler and are saved with the project. */
    val sigChanges = androidx.compose.runtime.mutableStateListOf<SigPoint>()
    /** The marker whose rename dialog is open. */
    var renameMarkerDialog by mutableStateOf<MarkerM?>(null)
    private var patternCounter = 0
    private var lastPatLen = 0f
    private val projectFile get() = store?.file(projectName)
    fun projectDir(): File? = store?.dir(projectName)
    /** Samples that belong to this project: imports and recordings are stored here, not in a shared library. */
    fun projectSamplesDir(): File? = store?.samples(projectName)
    fun projectExportsDir(): File? = store?.exports(projectName)
    fun projectPresetsDir(): File? = store?.presets(projectName)

    val tracks = mutableStateListOf<TrackM>()
    /** Clips that overlap on a track crossfade (equal power) over the overlap. */
    var autoCrossfade by mutableStateOf(true)
    var bpm by mutableFloatStateOf(DEFAULT_BPM); private set
    var playing by mutableStateOf(false); private set
    /** The project's scale: root (0 = C ... 11 = B) and type (index in Theory.SCALES, 0 = none). Shown in the piano roll grid and saved with the project. */
    var scaleRoot by mutableIntStateOf(0); private set        // every project keeps its own scale; a new project starts in C minor
    var scaleType by mutableIntStateOf(2); private set
    fun setScale(root: Int, type: Int) {
        val or = scaleRoot; val ot = scaleType
        scaleRoot = root.coerceIn(0, 11); scaleType = type.coerceIn(0, Theory.SCALES.size - 1); dirty = true
        val nr = scaleRoot; val nt = scaleType
        if (or != nr || ot != nt) record("Change scale", undo = { scaleRoot = or; scaleType = ot }, redo = { scaleRoot = nr; scaleType = nt })
    }
    /**
     * When on (and the scale is not "none"), notes played live on the MIDI keyboard or the on-screen keyboard land on the nearest note of the project scale (a tie goes to the lower one).
     * Only those two: notes drawn or previewed in the piano roll, the rack and the drum pads are never moved. Saved with the project.
     */
    var scaleSnap by mutableStateOf(false); private set
    fun changeScaleSnap(on: Boolean) {
        val o = scaleSnap; if (o == on) return
        scaleSnap = on; dirty = true
        record("Snap live notes to scale", undo = { scaleSnap = o; dirty = true }, redo = { scaleSnap = on; dirty = true })
    }
    /** The pitch a live key should sound: [pitch] itself, or the nearest note of the project scale when [scaleSnap] is on. */
    fun snapPitch(pitch: Int): Int {
        return if (scaleSnap) Theory.nearestInScale(pitch, scaleRoot, scaleType) else pitch
    }
    /** Which pitch a key pressed on the keyboard is sounding, so that its release (even after the option or the scale changed) stops the same note: track id * 128 + key -> pitch. */
    private val liveKeyMap = HashMap<Int, Int>()
    /** A key of the MIDI keyboard or the on-screen keyboard: applies the scale snap, then plays (and records) it. */
    fun playKey(t: TrackM, on: Boolean, key: Int, velocity: Int = 105) {
        val id = t.id * 128 + key.coerceIn(0, 127)
        if (on) { val p = snapPitch(key); liveKeyMap[id] = p; keyEvent(t, true, p, velocity) }
        else { val p = liveKeyMap.remove(id) ?: snapPitch(key); keyEvent(t, false, p, 0) }
    }
    var loop by mutableStateOf(false); private set
    /** The timelines scroll along with the play cursor. */
    var followPlayhead: Boolean get() = AppSettings.follow.on; set(v) { AppSettings.follow.set(v) }
    var loopBars by mutableIntStateOf(4); private set
    var playhead by mutableFloatStateOf(0f); private set
    var selected by mutableStateOf<TrackM?>(null)
    var masterGain by mutableFloatStateOf(1f); private set
    val buses = mutableStateListOf<BusM>()   // declared up here: load() runs from the constructor
    var masterStereo by mutableFloatStateOf(0f); private set   // declared up here: load() runs from the constructor
    var masterMeter by mutableFloatStateOf(0f); private set
    var engineInfo by mutableStateOf("")
    var message by mutableStateOf<String?>(null)
    var engineOk by mutableStateOf(false); private set

    // ---------- recording and MIDI input ----------
    val midi = MidiInput(app) { st, d1, d2 -> onMidi(st, d1, d2) }
    var recording by mutableStateOf(false); private set
    var recLevel by mutableFloatStateOf(0f); private set
    private var recMidi = false
    private var recTrack: TrackM? = null
    private var recPath: File? = null
    private var recStartBeat = 0f
    private val openNotes = HashMap<Int, Pair<Float, Int>>()  // pitch -> (start beat, velocity)

    private fun onMidi(status: Int, d1: Int, d2: Int) {
        val cmd = status and 0xF0
        if (status == 0xF2) { if (AppSettings.syncIn.on) seekBeat(((d1 and 0x7F) or ((d2 and 0x7F) shl 7)) / 4f); return }
        if (cmd == 0xB0) { onController(status and 0x0F, d1, d2); return }
        val only = AppSettings.midiChannel.value
        if (only > 0 && cmd < 0xF0 && (status and 0x0F) != only - 1) return  // channel filter
        val t = selected?.takeIf { it.kind == TrackKind.Instrument } ?: tracks.firstOrNull { it.kind == TrackKind.Instrument } ?: return
        if (cmd == 0x90 && d2 > 0) playKey(t, true, d1, d2) else if (cmd == 0x80 || cmd == 0x90) playKey(t, false, d1, 0)
    }
    // ---------- MIDI clock in: follow another device (tempo from the clock, start / stop / song position) ----------
    private val clockIn = ClockIn()
    private var clockBeat = 0
    /** The tempo heard on the clock, 0 when none. */
    var syncBpm by mutableFloatStateOf(0f); private set
    private fun onRealtime(b: Int, nanos: Long) {
        if (!AppSettings.syncIn.on) return
        when (b) {
            0xF8 -> clockIn.tick(nanos)?.let { v -> if (++clockBeat % 4 == 0) main.post { syncBpm = v; if (Math.abs(v - bpm) >= 0.3f) applyBpm(Math.round(v * 10f) / 10f) } }
            0xFA -> main.post { clockIn.reset(); clockBeat = 0; e.pause(); e.seek(0); e.play(); playing = e.isPlaying() }
            0xFB -> main.post { if (!e.isPlaying()) e.play(); playing = e.isPlaying() }
            0xFC -> main.post { e.pause(); playing = false; syncBpm = 0f; clockIn.reset() }
        }
    }
    init { midi.onRealtime = { b, t -> onRealtime(b, t) } }

    // ---------- MIDI out: clock, transport and the notes of the selected track ----------
    val midiOut = com.zedokmusic.engine.MidiOut(app) { midi.openWithInput() }
    private var outCache: Triple<Int, Long, List<NoteM>>? = null
    private val outDriver = com.zedokmusic.engine.MidiOutDriver(midiOut, { e.isPlaying() }, { e.position() }, { tm.beat(it) }, { tm.frames(it.toFloat()) },
        loopEnd = { if (!songMode) currentPattern?.let { patternLength(it).toDouble() } else if (loop) loopBars * 4.0 else null },
        clockOn = { AppSettings.outClock.on },
        notesOf = {
            if (!AppSettings.outNotes.on) null else {
                val t = selected?.takeIf { it.kind == TrackKind.Instrument }
                if (t == null) null else {
                    val now = System.currentTimeMillis(); val c = outCache
                    if (c != null && c.first == t.id && now - c.second < 250) t.id to c.third
                    else (try { notesOnTimeline(t) } catch (_: Exception) { c?.third ?: emptyList() }).let { outCache = Triple(t.id, now, it); t.id to it }
                }
            }
        },
        channel = { AppSettings.outChannel.value - 1 })
    fun chooseMidiOut(name: String?) {
        AppSettings.putString("midiout.name", name ?: "")
        if (name == null) midiOut.disconnect() else midiOut.connect(name)
    }
    private fun startMidiOut() {
        midiOut.refresh(); AppSettings.getString("midiout.name").takeIf { it.isNotBlank() }?.let { midiOut.connect(it) }
        outDriver.start()
    }

    // ---------- MIDI learn: controllers (CC) drive the master volume, the selected track and the parameters of its plugin ----------
    var midiMap by mutableStateOf(MidiMap.decode(AppSettings.getString("midi.map"))); private set
    /** The target waiting for a knob to be moved (MIDI learn), or null. */
    var learning by mutableStateOf<String?>(null); private set
    /** The last controller message heard, for the MIDI dialog: "CC 74 on channel 1". */
    var lastCc by mutableStateOf(""); private set
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    fun startLearn(target: String) { learning = if (learning == target) null else target }
    fun forgetLink(target: String) { midiMap = MidiMap(midiMap.links).also { it.forget(target) }; saveMidiMap() }
    fun clearLinks() { midiMap = MidiMap(); saveMidiMap() }
    private fun saveMidiMap() { AppSettings.putString("midi.map", midiMap.encode()) }
    private fun onController(ch: Int, cc: Int, value: Int) = main.post {
        lastCc = "CC $cc on channel ${ch + 1}"
        val want = learning
        if (want != null) {
            midiMap = MidiMap(midiMap.links).also { it.learn(ch, cc, want) }; learning = null; saveMidiMap(); return@post
        }
        for (target in midiMap.targets(ch, cc)) {
            val v = MidiTarget.value(target, value)
            when {
                target == MidiTarget.MASTER -> setMaster(v)
                target == MidiTarget.GAIN -> selected?.let { setGain(it, v) }
                target == MidiTarget.PAN -> selected?.let { setPan(it, v) }
                else -> MidiTarget.paramIndex(target)?.let { i -> selected?.takeIf { it.kind == TrackKind.Instrument }?.let { setParam(it, i, v) } }
            }
        }
    }
    /** Single entry point for notes played live (MIDI keyboard or on-screen keys): sounds the plugin and, when recording, captures the note. */
    /** Notes held right now by a finger, a MIDI keyboard or a preview: track id * 128 + pitch -> how many. The keyboards light these keys. */
    private val liveHeld = androidx.compose.runtime.mutableStateMapOf<Int, Int>()
    /** Keys to light on a keyboard of [t]: played live (finger, MIDI, preview) or sounding from the notes of the track at the playhead. */
    fun activePitches(t: TrackM): Set<Int> {
        val out = HashSet<Int>()
        for ((k, n) in liveHeld) if (n > 0 && k / 128 == t.id) out.add(k % 128)
        if (playing) { val ph = playhead; for (n in t.notes) if (ph >= n.start && ph < n.start + n.length) out.add(n.pitch) }
        return out
    }
    /** The key (track id * 128 + pitch) the preset preview is holding right now, -1 when none: it is not "the user playing". */
    private var previewKey = -1
    /**
     * True while [t] is sounding notes that are not the preset preview: the song is playing and has a note at the playhead on this track, or a finger / MIDI keyboard is holding a key on it.
     * Other tracks (other plugins, or other instances of the same plugin) do not count.
     */
    fun isPlayingNotes(t: TrackM): Boolean {
        for ((k, n) in liveHeld) if (k / 128 == t.id && n - (if (k == previewKey) 1 else 0) > 0) return true
        if (playing) { val ph = playhead; for (n in t.notes) if (ph >= n.start && ph < n.start + n.length) return true }
        return false
    }
    fun keyEvent(t: TrackM, on: Boolean, pitch: Int, velocity: Int) {
        val hk = t.id * 128 + pitch.coerceIn(0, 127)
        if (on) liveHeld[hk] = (liveHeld[hk] ?: 0) + 1 else (liveHeld[hk] ?: 0).let { c -> if (c <= 1) liveHeld.remove(hk) else liveHeld[hk] = c - 1 }
        e.liveNote(t.id, on, pitch, if (velocity > 0) velocity else 100)
        if (AppSettings.outNotes.on && midiOut.connected && t == selected) midiOut.send(byteArrayOf(((if (on) 0x90 else 0x80) or (AppSettings.outChannel.value - 1)).toByte(), pitch.coerceIn(0, 127).toByte(), (if (on) (if (velocity > 0) velocity else 100).coerceIn(1, 127) else 0).toByte()))
        if (!recording || !recMidi || recTrack != t || !e.isPlaying()) return
        if (on) openNotes[pitch] = playhead to velocity.coerceIn(1, 127)
        else openNotes.remove(pitch)?.let { (st, v) -> addNote(t, pitch, st, maxOf(0.0625f, playhead - st), v) }
    }

    /** Starts recording into the selected track (audio track = microphone/interface input, instrument track = MIDI). Returns an error message or null. */
    fun startRecording(): String? {
        recControllerWarned = false; recClipWarned = false
        val t = selected ?: return "Select a track to record into."
        recTrack = t; recStartBeat = playhead; openNotes.clear()
        if (t.kind == TrackKind.Instrument) { recMidi = true }
        else {
            recMidi = false
            val dir = projectSamplesDir()?.let { File(it, "Recordings") } ?: return "No workspace folder."
            dir.mkdirs()
            val f = File(dir, "Take_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date()) + ".wav")
            val err = e.recStart(f.absolutePath, AppSettings.inputDevice.value)
            if (err.isNotEmpty()) return err
            recPath = f
        }
        recording = true
        if (!e.isPlaying()) e.play()
        return null
    }

    fun stopRecording() {
        if (!recording) return
        recording = false
        val t = recTrack; e.pause()
        if (recMidi) {
            if (t != null) for ((p, sv) in openNotes) addNote(t, p, sv.first, maxOf(0.0625f, playhead - sv.first), sv.second)
            openNotes.clear()
        } else {
            val r = e.recStop(); val f = recPath
            if (t != null && f != null && r[4] == 1L && r[0] > 0) {
                // The performer heard the output one output-buffer late and the input arrives one input-buffer late: shift the take earlier.
                val comp = e.stats()[2].toDouble() + r[2].toDouble()
                importClip(t, f, maxOf(0f, tm.beat(tm.frames(recStartBeat) - comp).toFloat()))
                if (r[1] > 0) message = "Recorded with ${r[1]} dropped frames (storage too slow)."
            } else message = "Nothing was recorded."
        }
        recLevel = 0f
    }

    /** Song beats -> engine frames (and back) through the tempo map. */
    private fun fr(beat: Float): Long = tm.frames(beat).toLong()
    /** How many beats an audio clip covers (its length is fixed in time, so it depends on the tempo where it plays). */
    fun clipBeats(c: ClipM): Float = tm.beatsFor(c.start, c.lengthFrames)
    /** Rebuilds the tempo map from [bpm] and [tempoChanges], gives it to the engine and, when [reflow], puts every clip, note, lane and the loop at the right frame again. */
    private fun rebuildTempo(reflow: Boolean) {
        val beat = playhead
        tm = TempoMap(bpm, tempoChanges.toList())
        e.setTempo(bpm.toDouble())
        e.setTempoMap(LongArray(tm.segments - 1) { tm.startFrame(it + 1) }, DoubleArray(tm.segments) { tm.bpmOf(it).toDouble() })
        if (!reflow) return
        tracks.forEach { syncNotes(it); syncLanes(it); it.clips.forEach { c -> e.moveClip(c.engineId, fr(c.start)) } }
        applyLoop(); e.seek(fr(beat)); dirty = true
    }
    fun addTempoChange(beat: Float, newBpm: Float) {
        val b = Math.round(beat * 4f) / 4f; if (b <= 0f) { changeBpm(newBpm); return }
        val old = tempoChanges.firstOrNull { it.beat == b }; val p = TempoPoint(b, newBpm.coerceIn(30f, 300f))
        val at = tempoChanges.indexOf(old)
        if (old != null) tempoChanges[at] = p else tempoChanges.add(p)
        rebuildTempo(true)
        record("Tempo change", undo = { if (old != null) tempoChanges[tempoChanges.indexOf(p)] = old else tempoChanges.remove(p); rebuildTempo(true) }, redo = { if (old != null) tempoChanges[tempoChanges.indexOf(old)] = p else tempoChanges.add(p); rebuildTempo(true) })
    }
    fun removeTempoChange(p: TempoPoint) {
        val at = tempoChanges.indexOf(p); if (at < 0) return
        tempoChanges.remove(p); rebuildTempo(true)
        record("Delete tempo change", undo = { tempoChanges.add(at.coerceAtMost(tempoChanges.size), p); rebuildTempo(true) }, redo = { tempoChanges.remove(p); rebuildTempo(true) })
    }
    fun addSigChange(beat: Float, num: Int, den: Int) {
        val b = Math.round(beat); if (b <= 0) return
        val old = sigChanges.firstOrNull { it.beat == b.toFloat() }; val p = SigPoint(b.toFloat(), num.coerceIn(1, 32), den)
        val at = sigChanges.indexOf(old)
        if (old != null) sigChanges[at] = p else sigChanges.add(p); dirty = true
        record("Time signature", undo = { if (old != null) sigChanges[sigChanges.indexOf(p)] = old else sigChanges.remove(p); dirty = true }, redo = { if (old != null) sigChanges[sigChanges.indexOf(old)] = p else sigChanges.add(p); dirty = true })
    }
    fun removeSigChange(p: SigPoint) {
        val at = sigChanges.indexOf(p); if (at < 0) return
        sigChanges.remove(p); dirty = true
        record("Delete time signature", undo = { sigChanges.add(at.coerceAtMost(sigChanges.size), p); dirty = true }, redo = { sigChanges.remove(p); dirty = true })
    }
    fun addMarker(beat: Float, name: String): MarkerM {
        val m = MarkerM(Math.round(beat * 4f) / 4f, name.ifBlank { "Marker ${markers.size + 1}" }.trim().take(40)); markers.add(m); dirty = true
        record("Add marker", undo = { markers.remove(m); dirty = true }, redo = { markers.add(m); dirty = true })
        return m
    }
    fun renameMarker(m: MarkerM, name: String) {
        val n = name.trim().take(40); val o = m.name; if (n.isEmpty() || n == o) return
        m.name = n; dirty = true; record("Rename marker", undo = { m.name = o; dirty = true }, redo = { m.name = n; dirty = true })
    }
    fun removeMarker(m: MarkerM) {
        val at = markers.indexOf(m); if (at < 0) return
        markers.remove(m); dirty = true
        record("Delete marker", undo = { markers.add(at.coerceAtMost(markers.size), m); dirty = true }, redo = { markers.remove(m); dirty = true })
    }
    private var dirty = false

    // Declared before init: load() runs from init and fills them.
    private class Lane3(val name: String, val points: List<AutoPoint>, val lfo: LfoSpec?, val peak: FloatArray?, val link: JSONArray?, val formula: String? = null, val envelope: JSONArray? = null)
    private val pendingLanes = HashMap<Int, List<Lane3>>()
    private val pendingParams = HashMap<Int, List<Pair<String, Float>>>()
    private val pendingStates = HashMap<Int, Pair<String, Map<String, String>>>()   // preset name + extra state (sample path...) of built-in plugins
    // ---- view state, saved with the project: zoom (pixels per beat) and where each timeline is scrolled to ----
    /** Height factor of the arrangement's track rows (pinch vertically to change it). */
    var rowScale by mutableFloatStateOf(1f)
    /** Height factor of the piano roll's note rows (pinch vertically to change it). */
    var rollRowScale by mutableFloatStateOf(1f)
    /** The velocity lane under the piano roll is shown (off by default; the "Vel" button toggles it). */
    var velocityPane by mutableStateOf(false)
    /** What the lane under the piano roll shows: 0 velocity, 1 pan, 2 cutoff, 3 resonance, 4 fine pitch, 5 release. */
    var noteLane by mutableIntStateOf(0)
    private var ppbValue by mutableFloatStateOf(44f)
    var ppb: Float get() = ppbValue; set(v) { if (v != ppbValue) { ppbValue = v; viewDirty = true } }
    var arrangeX = 0; var arrangeY = 0; var rollX = 0; var rollY = -1   // -1: the piano roll's own default (around C5)
    /** Bumped when another project's view was loaded, so the open timelines scroll to it. */
    var viewRevision by mutableIntStateOf(0); private set
    @Volatile var viewDirty = false
    fun viewScrolled(ax: Int, ay: Int) { if (ax != arrangeX || ay != arrangeY) { arrangeX = ax; arrangeY = ay; viewDirty = true } }
    fun rollScrolled(x: Int, y: Int) { if (x != rollX || y != rollY) { rollX = x; rollY = y; viewDirty = true } }
    /** The master's insert effects (a track's own are in [TrackM.fx]). Declared before init: load() fills it. */
    val masterFx = mutableStateListOf<TrackM>()
    /** The plugin the Plugin and Auto panels show: an effect picked in the mixer, otherwise the selected instrument. */
    var pluginTarget by mutableStateOf<TrackM?>(null)
    init {
        android.os.Handler(android.os.Looper.getMainLooper()).post { scanStorage() }  // after construction: the scan's fields are initialised below this block
        current = this
        store?.create(projectName)
        e.configure(AppSettings.outputDevice.value, AppSettings.bufferBursts, AppSettings.exclusive.on)
        PianoPack.ensure(getApplication())
        e.setTempo(bpm.toDouble())
        engineOk = e.start()
        midi.autoConnect = { AppSettings.midiAuto.on }
        midi.start(); startMidiOut()
        if (!engineOk) message = "Audio output could not be started."
        load()
        viewModelScope.launch { ticker() }
    }

    // ---------- ticker ----------
    private suspend fun ticker() {
        var n = 0
        while (true) {
            delay(33)
            playing = e.isPlaying()
            playhead = tm.beat(e.position().toDouble()).toFloat()
            for (t in tracks) { t.meter = maxOf(e.peak(t.id), t.meter * 0.86f) }
            masterMeter = maxOf(e.peak(-1), masterMeter * 0.86f)
            val plugins = allPlugins()
            for (t in plugins) if (t.pluginState == 2) pollEditorEdits(t)
            if (!playing) for (t in plugins) for (l in t.lanes) l.lastWrite = -1f
            if (recording && !recMidi) recLevel = maxOf(e.recLevel(), recLevel * 0.86f)
            if (++n % 15 == 0) {
                for (t in plugins) if (t.pluginPath != null && t.pluginState < 2) {
                    t.pluginState = e.pluginState(t.id)
                    if (t.pluginState == 2) { t.pluginName = e.pluginName(t.id); applyPending(t); rememberKind(t) }
                }
                // A plugin that was running and whose Wine process is gone has crashed: show it (red dot) instead of a stuck editor.
                for (t in plugins) if (t.pluginPath != null && t.pluginState == 2) {
                    if (host.isRunning(t.id)) t.missed = 0 else if (++t.missed >= 3) { t.pluginState = 3; t.editorOpen = false; message = "${t.pluginName.ifBlank { t.name }} stopped unexpectedly. See Logs in your ZedokMusic folder." }
                }
                val s = e.stats()
                if (s[0] > 0) engineInfo = "%d Hz · %.1f ms · %d xruns".format(s[0].toInt(), s[6], s[3].toInt())
                if ((dirty || viewDirty) && !playing && AppSettings.autosave.on) { save(); dirty = false }
            }
        }
    }

    // ---------- audio settings ----------
    /** Re-opens the audio output with the current settings (device, buffer size, exclusive mode). Stops playback first. */
    fun restartAudio() {
        if (recording) stopRecording()
        e.pause(); playing = false
        e.stop()
        e.configure(AppSettings.outputDevice.value, AppSettings.bufferBursts, AppSettings.exclusive.on)
        engineOk = e.start()
        message = if (engineOk) null else "Audio output could not be restarted."
    }
    /** Short description of the running audio stream for the Settings screen. */
    fun audioStatus(): String {
        val s = e.stats()
        if (s[0] <= 0f) return "Audio is not running."
        return "%d Hz · burst %d · buffer %d frames (%.1f ms) · %s · %d xruns · callback avg %.0f µs, max %.0f µs"
            .format(s[0].toInt(), s[1].toInt(), s[2].toInt(), s[6], if (s[7] > 0f) "exclusive" else "shared", s[3].toInt(), s[4], s[5])
    }

    // ---------- transport ----------
    fun togglePlay() { if (e.isPlaying()) e.pause() else e.play(); playing = e.isPlaying() }
    fun stop() { e.pause(); e.seek(0); playing = false; playhead = 0f }
    private var lastSeekFrame = -1L
    /** Moves the play cursor. The same place asked twice in a row (a finger resting on the ruler) is only sent once while playing: every seek restarts the audio block. */
    fun seekBeat(beat: Float) {
        val b = beat.coerceAtLeast(0f); val f = fr(b)
        if (playing && f == lastSeekFrame) return
        lastSeekFrame = f; e.seek(f); playhead = b
    }
    fun toggleLoop() { loop = !loop; applyLoop() }
    fun changeLoopBars(b: Int) { loopBars = b.coerceIn(1, 512); applyLoop() }
    /** Makes the loop region cover everything, from the start to the end of the last note or clip (whole bars), and turns looping on. */
    fun fitLoopToContent() {
        val filled = tracks.filter { notesOnTimeline(it).isNotEmpty() || it.clips.isNotEmpty() }
        if (filled.isEmpty()) { message = "Nothing to loop yet: add notes or clips first."; return }
        val bars = Math.round(filled.maxOf { it.lengthBeats(bpm) } / 4f).coerceAtLeast(1)
        loop = true; changeLoopBars(bars)
        message = "Loop set to $bars bar${if (bars > 1) "s" else ""}, the length of your content."
        dirty = true
    }
    private fun applyLoop() {
        val p = currentPattern
        if (!songMode && p != null) e.setLoop(true, 0, fr(patternLength(p)))   // Pattern mode: the pattern loops on itself
        else e.setLoop(loop, 0, fr(loopBars * 4f))
    }
    fun changeBpm(v: Float) {
        val old = bpm; applyBpm(v); val now = bpm
        if (old != now) record("Change tempo", "tempo", undo = { applyBpm(old) }, redo = { applyBpm(now) })
    }
    private fun applyBpm(v: Float) {
        val old = bpm; bpm = v.coerceIn(30f, 300f)
        if (old == bpm) { e.setTempo(bpm.toDouble()); return }
        rebuildTempo(true)
    }

    // ---------- tracks ----------
    private fun newColor() = TrackColors[tracks.size % TrackColors.size]
    fun addInstrument(plugin: PluginInfo) {
        val id = e.addTrack(); if (id == 0) { message = "Track limit reached."; return }
        val t = TrackM(id, plugin.name, TrackKind.Instrument, newColor(), plugin.path)
        tracks.add(t); selected = t
        t.pluginState = 1
        if (!host.launch(id, plugin.path)) { t.pluginState = 3; message = "Could not start the plugin host." }
        dirty = true
    }
    fun addAudioTrack(): TrackM? {
        val id = e.addTrack(); if (id == 0) { message = "Track limit reached."; return null }
        val t = TrackM(id, "Audio ${tracks.count { it.kind == TrackKind.Audio } + 1}", TrackKind.Audio, newColor(), null)
        tracks.add(t); selected = t; dirty = true; return t
    }
    fun renameTrack(t: TrackM, name: String) {
        val n = name.trim().take(40); val o = t.name
        if (n.isNotEmpty() && n != o) { t.name = n; dirty = true; record("Rename track", undo = { t.name = o; dirty = true }, redo = { t.name = n; dirty = true }) }
    }
    fun removeTrack(t: TrackM) {
        clearHistory()   // removing a track cannot be undone yet, and older actions may refer to it
        t.fx.toList().forEach { removeEffect(t, it) }
        t.frozenFile?.delete()
        if (t.pluginPath != null) { closeEditor(t); host.stop(t.id) }
        autoPlaces.removeAll { it.clip.track === t }; autoClips.removeAll { it.track === t }; if (selectedAutoClip?.track === t) selectedAutoClip = null
        e.removeTrack(t.id); tracks.remove(t); if (selected == t) selected = tracks.firstOrNull(); dirty = true
    }
    fun importClip(t: TrackM, wav: File, startBeat: Float = 0f): ClipM? {
        val r = e.loadClip(t.id, wav.absolutePath, fr(startBeat))
        if (r == null) { message = "Could not read ${wav.name} (WAV only)."; return null }
        val c = ClipM(r[0].toInt(), wav.absolutePath, wav.nameWithoutExtension, startBeat, r[1])
        t.clips.add(c); if (!songMode) e.setClipGain(c.engineId, 0f); dirty = true; return c
    }

    // ---------- clip selection (like the notes of the piano roll) ----------
    /** The selected clips and the Select tool of the arrangement. */
    val clipSelection = androidx.compose.runtime.mutableStateListOf<ClipM>()
    var clipSelectMode by mutableStateOf(false)
    /** While a selected clip is dragged: how far (in beats) every selected clip follows it. */
    var clipDragBeats by mutableFloatStateOf(0f)
    var clipDragging by mutableStateOf(false)
    fun trackOf(c: ClipM): TrackM? = tracks.firstOrNull { c in it.clips }
    fun liveSelection(): List<ClipM> = clipSelection.filter { c -> tracks.any { c in it.clips } }
    fun clearClipSelection() = clipSelection.clear()
    /** A copy of [c] on [t] at [start] (same processed file, same gain / pitch / speed settings). */
    private fun addClipLike(t: TrackM, c: ClipM, start: Float): ClipM? {
        val n = importClip(t, File(c.path), start.coerceAtLeast(0f)) ?: return null
        n.src = c.src; n.semis = c.semis; n.speed = c.speed; n.mode = c.mode; n.srcBpm = c.srcBpm
        setClipGainDb(n, c.gainDb); n.fadeInMs = c.fadeInMs; n.fadeOutMs = c.fadeOutMs; n.fadeInShape = c.fadeInShape; n.fadeOutShape = c.fadeOutShape; pushFade(n)
        n.offsetFrames = c.offsetFrames; n.lengthFrames = minOf(c.lengthFrames, n.fileFrames - c.offsetFrames).coerceAtLeast(1L); if (n.trimmed) pushRange(n)
        n.envelope = c.envelope; if (c.envelope.isNotEmpty()) pushEnvelope(n)
        return n
    }
    private fun pushRange(c: ClipM) { e.setClipRange(c.engineId, c.offsetFrames, c.lengthFrames); dirty = true }
    private fun pushEnvelope(c: ClipM) { e.setClipEnvelope(c.engineId, LongArray(c.envelope.size) { c.envelope[it].frame }, FloatArray(c.envelope.size) { c.envelope[it].gain }); dirty = true }
    /** Replaces the volume envelope of [c] (a drag of a point is one undo step). */
    fun setClipEnvelope(c: ClipM, points: List<EnvPt>) {
        val old = c.envelope; val nw = points.sortedBy { it.frame }.map { EnvPt(it.frame.coerceIn(0L, c.lengthFrames), it.gain.coerceIn(0f, 4f)) }
        if (old == nw) return
        c.envelope = nw; pushEnvelope(c)
        record("Clip envelope", "cenv" + c.engineId, undo = { live(c).let { l -> l.envelope = old; pushEnvelope(l) } }, redo = { live(c).let { l -> l.envelope = nw; pushEnvelope(l) } })
    }

    // ---------- split ----------
    private class SplitOp(val left: ClipM, val oldLen: Long, val oldFadeOutMs: Float, val oldFadeOutShape: Int, val oldEnv: List<EnvPt>, var right: ClipM, val beat: Float)
    /** Cuts [c] at [beat]: [c] keeps the first part, a new clip (returned) the rest. Null when the beat is not inside the clip. */
    private fun splitOne(t: TrackM, c: ClipM, beat: Float): SplitOp? {
        val s0 = fr(c.start); val cut = fr(beat) - s0
        if (cut < 64 || cut > c.lengthFrames - 64) return null
        val id = e.cloneClip(c.engineId, s0 + cut, c.offsetFrames + cut, c.lengthFrames - cut); if (id == 0) return null
        val r = ClipM(id, c.path, c.name, beat, c.fileFrames); r.src = c.src; r.gainDb = c.gainDb; r.semis = c.semis; r.speed = c.speed; r.mode = c.mode; r.srcBpm = c.srcBpm
        r.offsetFrames = c.offsetFrames + cut; r.lengthFrames = c.lengthFrames - cut
        r.fadeOutMs = c.fadeOutMs; r.fadeOutShape = c.fadeOutShape; r.fadeInMs = 0f; r.fadeInShape = c.fadeInShape
        val env = c.envelope
        r.envelope = env.map { EnvPt(it.frame - cut, it.gain) }.filter { it.frame >= 0 }.let { rest ->   // keep the level the envelope has at the cut, as the first point of the right part
            if (env.isEmpty()) rest else listOf(EnvPt(0L, envAt(env, cut))) + rest.filter { it.frame > 0 } }
        val op = SplitOp(c, c.lengthFrames, c.fadeOutMs, c.fadeOutShape, env, r, beat)
        c.lengthFrames = cut; c.fadeOutMs = 0f
        c.envelope = env.filter { it.frame < cut }.let { head -> if (env.isEmpty()) head else head + EnvPt(cut, envAt(env, cut)) }
        pushRange(c); pushFade(c); pushEnvelope(c); pushEnvelope(r); pushFade(r)
        e.setClipGain(r.engineId, Math.pow(10.0, r.gainDb / 20.0).toFloat()); t.clips.add(r); dirty = true
        return op
    }
    private fun envAt(env: List<EnvPt>, f: Long): Float {
        if (f <= env.first().frame) return env.first().gain
        for (i in 1 until env.size) if (f <= env[i].frame) { val a = env[i - 1]; val b = env[i]; return a.gain + (b.gain - a.gain) * ((f - a.frame).toFloat() / (b.frame - a.frame).coerceAtLeast(1L)) }
        return env.last().gain
    }
    /** Cuts every clip of [list] at each of [beats] that falls inside it (one undo step). Returns all the pieces. */
    fun splitClips(list: List<ClipM>, beats: List<Float>, name: String = "Split clips"): List<ClipM> {
        val ops = ArrayList<SplitOp>(); val pieces = ArrayList<ClipM>()
        for (c0 in list) {
            val t = trackOf(c0) ?: continue
            var cur = c0; pieces.add(cur)
            for (b in beats.sorted()) { if (b <= cur.start || b >= cur.start + clipBeats(cur)) continue
                val op = splitOne(t, cur, b) ?: continue; ops.add(op); cur = op.right; pieces.add(cur) }
        }
        if (ops.isEmpty()) { message = "Nothing to split here."; return emptyList() }
        clipSelection.clear(); clipSelection.addAll(pieces)
        record(name, undo = {
            for (op in ops.reversed()) { drop(live(op.right)); val l = live(op.left); l.lengthFrames = op.oldLen; l.fadeOutMs = op.oldFadeOutMs; l.fadeOutShape = op.oldFadeOutShape; l.envelope = op.oldEnv; pushRange(l); pushFade(l); pushEnvelope(l) }
        }, redo = {
            for (op in ops) { val l = live(op.left); val t = trackOf(l) ?: continue; val again = splitOne(t, l, op.beat) ?: continue; op.right.replacedBy = again.right; op.right = again.right }
        })
        return pieces
    }
    /** Cuts at the playhead the selected clips, or the ones under it when nothing is selected. */
    fun splitAtPlayhead(): List<ClipM> {
        val sel = liveSelection().ifEmpty { tracks.flatMap { it.clips }.filter { playhead > it.start && playhead < it.start + clipBeats(it) } }
        return splitClips(sel, listOf(playhead), "Split at playhead")
    }
    /** Cuts [list] every [step] beats counted from the start of each clip's first bar boundary (multiples of [step]). */
    fun splitOnGrid(list: List<ClipM>, step: Float): List<ClipM> {
        if (step <= 0f) return emptyList()
        val beats = ArrayList<Float>(); for (c in list) { var b = (Math.floor((c.start / step).toDouble()).toFloat() + 1f) * step; val end = c.start + clipBeats(c); while (b < end && beats.size < 2000) { beats.add(b); b += step } }
        return splitClips(list, beats.distinct(), "Split on grid")
    }
    /** Cuts [c] at the given moments, in seconds from the start of its FILE (what [AudioFx.onsets] returns); the ones outside the played part are ignored. */
    fun sliceAtFileSeconds(c: ClipM, seconds: List<Double>): List<ClipM> {
        val s0 = fr(c.start)
        val beats = seconds.mapNotNull { sec -> val rel = sec * 48000.0 - c.offsetFrames; if (rel > 64 && rel < c.lengthFrames - 64) tm.beat(s0 + rel).toFloat() else null }
        return splitClips(listOf(c), beats, "Slice by transients")
    }
    /**
     * Puts the transient slices of a clip's file on the keys of a new Zedok Sampler track: the sample is the clip's file, the cuts are [seconds] from its start
     * (what [AudioFx.onsets] finds), slice 1 plays from the Root Note, slice 2 from the next key, and so on. Returns the track, or null.
     */
    fun sendSlicesToSampler(c: ClipM, seconds: List<Double>, fileSeconds: Double): TrackM? {
        if (seconds.isEmpty() || fileSeconds <= 0.0) return null
        val info = nativePlugins().firstOrNull { it.path == PluginHost.NATIVE_PREFIX + "sampler" } ?: run { message = "The Zedok Sampler is not available."; return null }
        addInstrument(info); val t = selected ?: return null
        setPluginState(t, "sample", c.path)
        setPluginState(t, "slicepts", seconds.joinToString(",") { "%.6f".format(java.util.Locale.ROOT, it / fileSeconds) })
        message = "${seconds.size + 1} slices on the keys of ${t.name}, from the Root Note (C4 by default)."
        return t
    }
    fun splitAtMarkers(list: List<ClipM>): List<ClipM> = splitClips(list, markers.map { it.beat }, "Split at markers")
    private fun pushFade(c: ClipM) { e.setClipFade(c.engineId, (c.fadeInMs * 48f).toLong(), (c.fadeOutMs * 48f).toLong(), c.fadeInShape, c.fadeOutShape); dirty = true }
    fun setAutoCrossfadeOn(on: Boolean) { autoCrossfade = on; e.setAutoCrossfade(on); dirty = true }
    /** Fades of every clip in [list] (one slider drag = one undo step). */
    fun setClipsFade(list: List<ClipM>, inMs: Float, outMs: Float, shapeIn: Int, shapeOut: Int) {
        class F(val i: Float, val o: Float, val si: Int, val so: Int)
        val olds = list.map { it to F(it.fadeInMs, it.fadeOutMs, it.fadeInShape, it.fadeOutShape) }
        val nw = F(inMs.coerceIn(0f, 5000f), outMs.coerceIn(0f, 5000f), shapeIn, shapeOut)
        fun put(c: ClipM, f: F) { c.fadeInMs = f.i; c.fadeOutMs = f.o; c.fadeInShape = f.si; c.fadeOutShape = f.so; pushFade(c) }
        for (c in list) put(c, nw)
        record("Clip fades", "cfade" + list.joinToString(",") { it.engineId.toString() }, undo = { olds.forEach { (c, f) -> put(live(c), f) } }, redo = { list.forEach { put(live(it), nw) } })
    }
    /** The clip that stands for [c] now: clip objects are replaced when a clip is edited or put back by an undo, and old history entries still name the old object. */
    private fun live(c: ClipM): ClipM { var x = c; while (true) x = x.replacedBy ?: return x }
    private fun reAdd(t: TrackM, c: ClipM) { val l = live(c); val n = addClipLike(t, l, l.start) ?: return; l.replacedBy = n }
    private fun drop(c: ClipM) { val l = live(c); trackOf(l)?.let { removeClip(it, l) }; clipSelection.remove(l) }
    private fun recordAdded(name: String, made: List<ClipM>) {
        val owned = made.mapNotNull { c -> trackOf(c)?.let { it to c } }
        if (owned.isEmpty()) return
        record(name, undo = { owned.forEach { (_, c) -> drop(c) } }, redo = { owned.forEach { (t, c) -> reAdd(t, c) } })
    }
    /** Imports several WAV files as clips of [t] (one undo step). */
    fun importClips(t: TrackM, files: List<Pair<File, Float>>, name: String = "Add clips"): List<ClipM> {
        val made = files.mapNotNull { (f, b) -> importClip(t, f, b) }
        recordAdded(name, made); return made
    }
    fun moveClips(list: List<ClipM>, delta: Float) {
        if (list.isEmpty()) return
        val olds = list.map { it to it.start }
        val d = maxOf(delta, -(list.minOf { it.start })); for (c in list) moveClip(c, c.start + d)
        val news = list.map { it to it.start }
        if (olds != news) record("Move clips", undo = { olds.forEach { (c, s) -> moveClip(live(c), s) } }, redo = { news.forEach { (c, s) -> moveClip(live(c), s) } })
    }
    fun removeClips(list: List<ClipM>, name: String = "Delete clips") {
        val owned = list.mapNotNull { c -> trackOf(c)?.let { it to c } }
        for ((t, c) in owned) removeClip(t, c)
        clipSelection.removeAll(list.toSet())
        if (owned.isNotEmpty()) record(name, undo = { owned.forEach { (t, c) -> reAdd(t, c) } }, redo = { owned.forEach { (_, c) -> drop(c) } })
    }
    /** Sets the gain of every clip of [list] (a slider drag is one undo step). */
    fun setClipsGain(list: List<ClipM>, db: Float) {
        val olds = list.map { it to it.gainDb }
        for (c in list) setClipGainDb(c, db)
        val news = list.map { it to it.gainDb }
        if (olds != news) record("Clip gain", "cgain" + list.joinToString(",") { it.engineId.toString() }, undo = { olds.forEach { (c, g) -> setClipGainDb(live(c), g) } }, redo = { news.forEach { (c, g) -> setClipGainDb(live(c), g) } })
    }
    /** Clone (Ctrl+B in FL Studio): copies the selection right after its end. Returns the copies, which become the selection. */
    fun cloneClips(sel: List<ClipM>): List<ClipM> {
        if (sel.isEmpty()) return emptyList()
        val span = sel.maxOf { it.start + clipBeats(it) } - sel.minOf { it.start }
        return sel.mapNotNull { c -> trackOf(c)?.let { addClipLike(it, c, c.start + span) } }.also { recordAdded("Clone clips", it) }
    }
    class ClipCopy(val track: TrackM, val src: ClipM, val rel: Float)
    var clipClip by mutableStateOf<List<ClipCopy>>(emptyList()); private set
    fun copyClips(sel: List<ClipM>) { if (sel.isEmpty()) return; val lo = sel.minOf { it.start }; clipClip = sel.mapNotNull { c -> trackOf(c)?.let { ClipCopy(it, c, c.start - lo) } } }
    fun cutClips(sel: List<ClipM>) { copyClips(sel); removeClips(sel, "Cut clips") }
    fun pasteClips(at: Float): List<ClipM> = clipClip.mapNotNull { cc -> (if (cc.track in tracks) cc.track else tracks.firstOrNull { it.kind == TrackKind.Audio })?.let { addClipLike(it, cc.src, at + cc.rel) } }.also { recordAdded("Paste clips", it) }
    /** Edits (pitch, speed) of the whole selection. */
    fun applyClipEdits(list: List<ClipM>, semis: Float, speed: Float, mode: Int, srcBpm: Float) { for (c in list) trackOf(c)?.let { applyClipEdit(it, c, semis, speed, mode, srcBpm) } }

    // ---------- clip editing: gain (live), pitch and speed (a processed copy of the sample, the original is kept) ----------
    private fun processedDir() = projectSamplesDir()?.let { File(it, ".processed") }
    private fun peaksDir() = projectDir()?.let { File(it, "Cache/Peaks") }
    /** The waveform of a clip: min / max per [AudioFx.PEAK_FRAMES] frames, cached in the project's Cache folder (computed once). */
    fun clipPeaks(c: ClipM): ByteArray? = AudioFx.peaks(File(c.path), peaksDir())
    fun setClipGainDb(c: ClipM, db: Float) { c.gainDb = db.coerceIn(-48f, 24f); e.setClipGain(c.engineId, Math.pow(10.0, c.gainDb / 20.0).toFloat()); dirty = true }

    /** Renders [c] with the pitch / speed / mode given (from its original file) and puts the result in its place. Runs in the background. */
    fun applyClipEdit(t: TrackM, c: ClipM, semis: Float, speed: Float, mode: Int, srcBpm: Float, recordIt: Boolean = true) {
        if (c.busy) return
        if (c.trimmed && (Math.abs(semis - c.semis) > 1e-3f || Math.abs(speed - c.speed) > 1e-4f)) { message = "Pitch and speed apply to a whole clip: set them before splitting."; return }
        val oSemis = c.semis; val oSpeed = c.speed; val oMode = c.mode; val oBpm = c.srcBpm
        val sp = speed.coerceIn(0.25f, 4f); val se = semis.coerceIn(-48f, 48f)
        c.busy = true
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            var target: File? = File(c.src); var err: String? = null
            if (Math.abs(se) > 1e-3f || Math.abs(sp - 1f) > 1e-4f) {
                val dir = processedDir()
                if (dir == null) err = "There is no project folder."
                else {
                    val name = File(c.src).nameWithoutExtension.replace(Regex("[^A-Za-z0-9 _.()+-]"), "_").take(40)
                    val sf = File(c.src)
                    val tag = Integer.toHexString((sf.absolutePath + "|" + sf.length() + "|" + sf.lastModified()).hashCode())
                    val out = File(dir, "$name  %+.2f st  x%.5f  m$mode  $tag.wav".format(se, sp))
                    if (!out.exists() || out.length() < 44) {
                        val pcm = AudioFx.readWav(File(c.src))
                        if (pcm == null) err = "Could not read ${File(c.src).name}."
                        else {
                            dir.mkdirs(); val tmp = File(dir, out.name + ".tmp")
                            runCatching { AudioFx.writeWav(tmp, AudioFx.process(pcm, 0f, se, sp, mode)); if (!tmp.renameTo(out)) error("rename failed") }.onFailure { tmp.delete(); err = "Could not process the clip: ${it.message}" }
                        }
                    }
                    target = out
                }
            }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                c.busy = false
                if (err != null) { message = err; return@withContext }
                val f = target ?: return@withContext
                val i = t.clips.indexOf(c); if (i < 0) return@withContext
                val r = e.loadClip(t.id, f.absolutePath, fr(c.start))
                if (r == null) { message = "Could not load the processed clip."; return@withContext }
                e.removeClip(c.engineId)
                val n = ClipM(r[0].toInt(), f.absolutePath, c.name, c.start, r[1])
                n.offsetFrames = c.offsetFrames; n.lengthFrames = minOf(c.lengthFrames, n.fileFrames - c.offsetFrames).coerceAtLeast(1L); if (n.trimmed) pushRange(n)
                n.envelope = c.envelope; if (c.envelope.isNotEmpty()) pushEnvelope(n)
                n.src = c.src; n.gainDb = c.gainDb; n.fadeInMs = c.fadeInMs; n.fadeOutMs = c.fadeOutMs; n.fadeInShape = c.fadeInShape; n.fadeOutShape = c.fadeOutShape; n.semis = se; n.speed = sp; n.mode = mode; n.srcBpm = srcBpm
                e.setClipGain(n.engineId, Math.pow(10.0, n.gainDb / 20.0).toFloat()); pushFade(n)
                t.clips[i] = n; dirty = true; c.replacedBy = n
                if (recordIt) record("Edit clip", undo = { applyClipEdit(t, live(n), oSemis, oSpeed, oMode, oBpm, false) }, redo = { applyClipEdit(t, live(n), se, sp, mode, srcBpm, false) })
                val si = clipSelection.indexOf(c); if (si >= 0) clipSelection[si] = n
                if (clipClip.any { it.src === c }) clipClip = clipClip.map { if (it.src === c) ClipCopy(it.track, n, it.rel) else it }
            }
        }
    }
    // ---------- destructive audio edits (the audio editor) ----------
    /** Everything that makes a clip what it is: restoring it puts the clip back exactly (the file it plays, its settings and the part of the file that plays). */
    class ClipSnap(val path: String, val src: String, val semis: Float, val speed: Float, val mode: Int, val srcBpm: Float, val offset: Long, val length: Long, val env: List<EnvPt>,
                   val gainDb: Float, val fadeInMs: Float, val fadeOutMs: Float, val fadeInShape: Int, val fadeOutShape: Int)
    private fun snapOf(c: ClipM) = ClipSnap(c.path, c.src, c.semis, c.speed, c.mode, c.srcBpm, c.offsetFrames, c.lengthFrames, c.envelope, c.gainDb, c.fadeInMs, c.fadeOutMs, c.fadeInShape, c.fadeOutShape)
    /** Swaps [c] for a clip playing what [s] says, at the same position. Returns it, or null when the file cannot be loaded. */
    private fun applySnap(t: TrackM, c: ClipM, s: ClipSnap): ClipM? {
        val i = t.clips.indexOf(c); if (i < 0) return null
        val r = e.loadClip(t.id, s.path, fr(c.start)) ?: run { message = "Could not load ${File(s.path).name}."; return null }
        e.removeClip(c.engineId)
        val n = ClipM(r[0].toInt(), s.path, c.name, c.start, r[1]); n.src = s.src; n.semis = s.semis; n.speed = s.speed; n.mode = s.mode; n.srcBpm = s.srcBpm
        n.offsetFrames = s.offset; n.lengthFrames = minOf(s.length, n.fileFrames - s.offset).coerceAtLeast(1L); if (n.trimmed) pushRange(n)
        n.envelope = s.env; if (s.env.isNotEmpty()) pushEnvelope(n)
        n.gainDb = s.gainDb; n.fadeInMs = s.fadeInMs; n.fadeOutMs = s.fadeOutMs; n.fadeInShape = s.fadeInShape; n.fadeOutShape = s.fadeOutShape
        e.setClipGain(n.engineId, Math.pow(10.0, n.gainDb / 20.0).toFloat()); pushFade(n)
        t.clips[i] = n; c.replacedBy = n; dirty = true
        val si = clipSelection.indexOf(c); if (si >= 0) clipSelection[si] = n
        if (clipClip.any { it.src === c }) clipClip = clipClip.map { if (it.src === c) ClipCopy(it.track, n, it.rel) else it }
        return n
    }
    /** The audio a clip plays, as the audio editor shows it: the played part of its file. Null when the file cannot be read. */
    fun clipAudio(c: ClipM): Pcm? {
        val p = AudioFx.readWav(File(c.path)) ?: return null
        if (!c.trimmed) return p
        val a = (c.offsetFrames * p.rate / 48000L).toInt(); val b = ((c.offsetFrames + c.lengthFrames) * p.rate / 48000L).toInt()
        return AudioEdit.slice(p, a, b)
    }
    /** Replaces what clip [c] plays by [pcm] (written to a new file next to the project's samples; the old file stays), as one undo step. The clip's pitch / speed settings are folded in, its envelope is cleared. */
    fun replaceClipAudio(t: TrackM, c: ClipM, pcm: Pcm) {
        if (c.busy) return
        val dir = projectSamplesDir(); if (dir == null) { message = "There is no project folder."; return }
        c.busy = true
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            val base = File(c.src).nameWithoutExtension.replace(Regex(" edited( \\(\\d+\\))?$"), "")
            var out = File(dir, "$base edited.wav"); var k = 2
            while (out.exists()) out = File(dir, "$base edited ($k).wav").also { k++ }
            val err = runCatching { AudioFx.writeWav(out, pcm) }.exceptionOrNull()?.message
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                c.busy = false
                if (err != null) { message = "Could not save the edited audio: $err"; return@withContext }
                val before = snapOf(c)
                val after = ClipSnap(out.absolutePath, out.absolutePath, 0f, 1f, c.mode, c.srcBpm, 0L, Long.MAX_VALUE, emptyList(), c.gainDb, c.fadeInMs, c.fadeOutMs, c.fadeInShape, c.fadeOutShape)
                val n = applySnap(t, c, after) ?: return@withContext
                record("Edit audio", undo = { trackOf(live(n))?.let { applySnap(it, live(n), before) } }, redo = { trackOf(live(n))?.let { applySnap(it, live(n), after) } })
            }
        }
    }
    fun moveClip(c: ClipM, startBeat: Float) {
        c.start = startBeat.coerceAtLeast(0f); e.moveClip(c.engineId, fr(c.start)); dirty = true
    }
    fun removeClip(t: TrackM, c: ClipM) { e.removeClip(c.engineId); t.clips.remove(c); dirty = true }

    private fun applyGain(t: TrackM, g: Float) { t.gain = g; e.setTrackGain(t.id, g); dirty = true }
    fun setGain(t: TrackM, g: Float) { val o = t.gain; applyGain(t, g); if (o != g) record("Track volume", "gain${t.id}", undo = { applyGain(t, o) }, redo = { applyGain(t, g) }) }
    private fun applyPan(t: TrackM, p: Float) { t.pan = p; e.setTrackPan(t.id, p); dirty = true }
    fun setPan(t: TrackM, p: Float) { val o = t.pan; applyPan(t, p); if (o != p) record("Pan", "pan${t.id}", undo = { applyPan(t, o) }, redo = { applyPan(t, p) }) }
    /** The wheel value (-1 wide .. +1 mono) as the width factor of the engine (2 .. 0). */
    private fun widthOf(s: Float) = 1f - s
    private fun putStereo(t: TrackM, s: Float) { t.stereo = s.coerceIn(-1f, 1f); e.setTrackWidth(t.id, widthOf(t.stereo)); dirty = true }
    fun setStereo(t: TrackM, s: Float) { val o = t.stereo; putStereo(t, s); val n = t.stereo; if (o != n) record("Stereo width", "stereo${t.id}", undo = { putStereo(t, o) }, redo = { putStereo(t, n) }) }
    fun readLoudness(): FloatArray = e.loudness()
    fun resetLoudness() = e.resetLoudness()
    fun checkFormula(expr: String): String = e.checkFormula(expr)
    fun evalFormula(expr: String, beats: DoubleArray): FloatArray = e.evalFormula(expr, beats)
    fun readSpectrum(bands: Int): FloatArray = e.spectrum(bands)

    // ---- freeze: render a track (instrument, notes, clips and effects, with a neutral fader) to a file and play that instead ----
    var freezing by mutableStateOf<TrackM?>(null); private set
    private fun freezeDir() = projectDir()?.let { File(it, "Cache/Freeze") }
    private fun applyFrozen(t: TrackM, f: File): Boolean {
        val r = e.loadClip(t.id, f.absolutePath, 0L) ?: return false
        e.setTrackFrozen(t.id, true); e.setClipFrozen(r[0].toInt(), true)   // the track first: until then the new clip stays silent
        t.frozenFile = f; t.frozenClip = r[0].toInt(); t.frozen = true; return true
    }
    fun freezeTrack(t: TrackM) {
        if (t.frozen || freezing != null || exporting || recording) return
        if (t.kind == TrackKind.Audio && t.clips.isEmpty()) { message = "${t.name} has nothing to freeze."; return }
        val dir = freezeDir() ?: run { message = "No project folder."; return }
        val to = fr(songBeats()) + 2 * 48000L
        e.pause(); playing = false; clearHistory(); dir.mkdirs()
        freezing = t; message = "Freezing ${t.name}…"
        Thread {
            val f = File(dir, t.name.replace(Regex("[^A-Za-z0-9 _.-]"), "_") + "_${t.id}_${System.currentTimeMillis()}.wav")
            val ok = try { e.renderEncoded(f.absolutePath, 0L, to, 2, -t.id) } catch (ex: Throwable) { false }
            if (ok && t in tracks && applyFrozen(t, f)) { dirty = true; message = "${t.name} frozen." } else { f.delete(); message = "Could not freeze ${t.name}." }
            freezing = null
        }.start()
    }
    fun unfreezeTrack(t: TrackM) {
        if (!t.frozen) return
        clearHistory()
        e.setTrackFrozen(t.id, false); e.removeClip(t.frozenClip)
        t.frozenFile?.delete(); t.frozenFile = null; t.frozenClip = 0; t.frozen = false; dirty = true; message = "${t.name} unfrozen."
    }

    // ---- mixer routing: buses, track / bus outputs, sends ----
    fun busById(id: Int) = buses.firstOrNull { it.id == id }
    fun addBus(): BusM? {
        val id = e.addBus(); if (id == 0) { message = "No more buses (the limit is 16)."; return null }
        clearHistory()   // removing a bus is not undoable, and older actions may name its id
        val b = BusM(id, "Bus ${buses.size + 1}", TrackColors[id % TrackColors.size]); buses.add(b); dirty = true; return b
    }
    fun removeBus(b: BusM) {
        clearHistory(); b.fx.toList().forEach { removeEffect(null, it, b) }; e.removeBus(b.id); buses.remove(b)
        for (t in tracks) { if (t.output == b.id) t.output = 0; t.sends.removeAll { it.bus == b.id } }
        for (o in buses) if (o.output == b.id) o.output = 0
        dirty = true
    }
    private fun putBusGain(b: BusM, g: Float) { b.gain = g.coerceIn(0f, 4f); e.setBusGain(b.id, b.gain); dirty = true }
    fun setBusGain(b: BusM, g: Float) { val o = b.gain; putBusGain(b, g); val n = b.gain; if (o != n) record("Bus volume", "busgain${b.id}", undo = { putBusGain(b, o) }, redo = { putBusGain(b, n) }) }
    private fun putBusPan(b: BusM, v: Float) { b.pan = v.coerceIn(-1f, 1f); e.setBusPan(b.id, b.pan); dirty = true }
    fun setBusPan(b: BusM, v: Float) { val o = b.pan; putBusPan(b, v); val n = b.pan; if (o != n) record("Bus pan", "buspan${b.id}", undo = { putBusPan(b, o) }, redo = { putBusPan(b, n) }) }
    private fun putBusStereo(b: BusM, s: Float) { b.stereo = s.coerceIn(-1f, 1f); e.setBusWidth(b.id, widthOf(b.stereo)); dirty = true }
    fun setBusStereo(b: BusM, s: Float) { val o = b.stereo; putBusStereo(b, s); val n = b.stereo; if (o != n) record("Bus stereo width", "busstereo${b.id}", undo = { putBusStereo(b, o) }, redo = { putBusStereo(b, n) }) }
    private fun putBusMute(b: BusM, m: Boolean) { b.mute = m; e.setBusMute(b.id, m); dirty = true }
    fun setBusMute(b: BusM, m: Boolean) { val o = b.mute; if (o == m) return; putBusMute(b, m); record(if (m) "Mute bus" else "Unmute bus", "busmute${b.id}", undo = { putBusMute(b, o) }, redo = { putBusMute(b, m) }) }
    fun renameBus(b: BusM, name: String) { b.name = name.trim().ifEmpty { b.name }; dirty = true }
    private fun putTrackOutput(t: TrackM, bus: Int): Boolean { if (!e.setTrackOutput(t.id, bus)) return false; t.output = bus; dirty = true; return true }
    fun setTrackOutput(t: TrackM, bus: Int) { val o = t.output; if (o == bus) return; if (putTrackOutput(t, bus)) record("Track output", "out${t.id}", undo = { putTrackOutput(t, o) }, redo = { putTrackOutput(t, bus) }) }
    private fun putBusOutput(b: BusM, dest: Int): Boolean { if (!e.setBusOutput(b.id, dest)) return false; b.output = dest; dirty = true; return true }
    fun setBusOutput(b: BusM, dest: Int) {
        val o = b.output; if (o == dest) return
        if (!putBusOutput(b, dest)) { message = "That would send the bus back into itself (a routing loop)."; return }
        record("Bus output", "busout${b.id}", undo = { putBusOutput(b, o) }, redo = { putBusOutput(b, dest) })
    }
    /** Buses that [b] could be routed into without a loop. */
    fun busTargets(b: BusM): List<BusM> = buses.filter { x -> var at = x.id; var ok = true; var hops = 0; while (at != 0 && hops++ <= 16) { if (at == b.id) { ok = false; break }; at = busById(at)?.output ?: 0 }; ok }
    private fun putSend(t: TrackM, bus: Int, gain: Float, pre: Boolean): Boolean {
        if (!e.setSend(t.id, bus, gain, pre)) return false
        val s = t.sends.firstOrNull { it.bus == bus }
        if (s == null) t.sends.add(SendM(bus, gain, pre)) else { s.gain = gain; s.pre = pre }
        dirty = true; return true
    }
    private fun dropSend(t: TrackM, bus: Int) { e.removeSend(t.id, bus); t.sends.removeAll { it.bus == bus }; dirty = true }
    fun setSend(t: TrackM, bus: Int, gain: Float, pre: Boolean? = null) {
        val old = t.sends.firstOrNull { it.bus == bus }; val og = old?.gain; val op = old?.pre ?: false
        val np = pre ?: op; val ng = gain.coerceIn(0f, 2f)
        if (!putSend(t, bus, ng, np)) { message = "A track can have at most 4 sends."; return }
        record("Send level", "send${t.id}_$bus", undo = { if (og == null) dropSend(t, bus) else putSend(t, bus, og, op) }, redo = { putSend(t, bus, ng, np) })
    }
    fun removeSend(t: TrackM, bus: Int) {
        val old = t.sends.firstOrNull { it.bus == bus } ?: return; val og = old.gain; val op = old.pre
        dropSend(t, bus)
        record("Remove send", "rmsend${t.id}_$bus", undo = { putSend(t, bus, og, op) }, redo = { dropSend(t, bus) })
    }

    private fun putMasterStereo(s: Float) { masterStereo = s.coerceIn(-1f, 1f); e.setMasterWidth(widthOf(masterStereo)); dirty = true }
    fun applyMasterStereo(s: Float) { val o = masterStereo; putMasterStereo(s); val n = masterStereo; if (o != n) record("Master stereo width", "mstereo", undo = { putMasterStereo(o) }, redo = { putMasterStereo(n) }) }
    private fun putMute(t: TrackM, m: Boolean) { t.mute = m; e.setTrackMute(t.id, m); dirty = true }
    fun setMute(t: TrackM, m: Boolean) { val o = t.mute; putMute(t, m); if (o != m) record(if (m) "Mute" else "Unmute", undo = { putMute(t, o) }, redo = { putMute(t, m) }) }
    private fun putSolo(t: TrackM, s: Boolean) { t.solo = s; e.setTrackSolo(t.id, s); dirty = true }
    fun setSolo(t: TrackM, s: Boolean) { val o = t.solo; putSolo(t, s); if (o != s) record(if (s) "Solo" else "Unsolo", undo = { putSolo(t, o) }, redo = { putSolo(t, s) }) }
    private fun putMaster(g: Float) { masterGain = g; e.setMasterGain(g); dirty = true }
    fun setMaster(g: Float) { val o = masterGain; putMaster(g); if (o != g) record("Master volume", "master", undo = { putMaster(o) }, redo = { putMaster(g) }) }

    // ---------- insert effects ----------
    /** Every plugin of the project: instruments, then each track's effects, then the master's. */
    fun allPlugins(): List<TrackM> = tracks.flatMap { t -> (if (t.pluginPath != null) listOf(t) else emptyList()) + t.fx } + buses.flatMap { it.fx } + masterFx
    fun fxOf(owner: TrackM?, bus: BusM? = null): MutableList<TrackM> = bus?.fx ?: owner?.fx ?: masterFx
    /** The plugin the Plugin and Auto panels work on. */
    fun panelPlugin(): TrackM? {
        val tg = pluginTarget; val sel = selected
        if (tg != null && (tg === sel || sel?.fx?.contains(tg) == true || masterFx.contains(tg) || buses.any { it.fx.contains(tg) })) return tg
        return sel?.takeIf { it.kind == TrackKind.Instrument } ?: sel?.fx?.firstOrNull() ?: tracks.firstOrNull { it.kind == TrackKind.Instrument } ?: masterFx.firstOrNull()
    }

    /** Adds [plugin] at the end of the chain of [owner] (null = the master) and starts its Wine host. */
    fun addEffect(owner: TrackM?, plugin: PluginInfo, bus: BusM? = null): TrackM? = addEffectInternal(owner, plugin.name, plugin.path, bus).also { if (it != null) { pluginTarget = it; dirty = true } }
    private fun addEffectInternal(owner: TrackM?, name: String, path: String, bus: BusM? = null): TrackM? {
        val list = fxOf(owner, bus)
        if (list.size >= 10) { message = "At most 10 effects per mixer track."; return null }
        val id = e.addFx(if (bus != null) -bus.id else owner?.id ?: 0, list.size)
        if (id == 0) { message = "Could not add the effect."; return null }
        val t = TrackM(id, name, TrackKind.Effect, bus?.color ?: owner?.color ?: Color(0xFFE6E8EE), path)
        list.add(t)
        t.pluginState = 1
        if (!host.launch(id, path)) { t.pluginState = 3; message = "Could not start the plugin host." }
        return t
    }
    fun removeEffect(owner: TrackM?, fx: TrackM, bus: BusM? = null) {
        closeEditor(fx); host.stop(fx.id)
        e.removeFx(fx.id); fxOf(owner, bus).remove(fx)
        if (pluginTarget === fx) pluginTarget = null
        dirty = true
    }
    /** Moves an effect one place earlier (delta -1) or later (+1) in its chain. */
    fun moveEffect(owner: TrackM?, fx: TrackM, delta: Int, bus: BusM? = null) {
        val list = fxOf(owner, bus); val i = list.indexOf(fx); val j = i + delta
        if (i < 0 || j < 0 || j >= list.size) return
        if (e.moveFx(fx.id, j)) { list.removeAt(i); list.add(j, fx); dirty = true }
    }
    fun setBypass(fx: TrackM, bypass: Boolean) { fx.bypass = bypass; e.setFxBypass(fx.id, bypass); dirty = true }

    // ---------- notes ----------
    // Every edit of the notes of a track first stores the notes as they were (undo / redo, 50 steps per track).
    /** Records the notes of [t] as they are now; call it just before changing them. What the notes become is read back when the action is undone. */
    private fun snapshot(t: TrackM, name: String = "Edit notes") {
        val before = t.notes.toList(); var after: List<NoteM> = before; val pat = currentPattern
        record(name, undo = { pat?.let { ensurePattern(it) }; after = t.notes.toList(); restoreNotes(t, before) }, redo = { pat?.let { ensurePattern(it) }; restoreNotes(t, after) })
    }
    private fun restoreNotes(t: TrackM, notes: List<NoteM>) { if (e.isPlaying()) e.panic(t.id); t.notes.clear(); t.notes.addAll(notes); syncNotes(t); dirty = true }

    fun addNote(t: TrackM, pitch: Int, start: Float, length: Float, velocity: Int = 100) { snapshot(t, "Add note"); t.notes.add(NoteM(pitch, start, length, velocity)); syncNotes(t); dirty = true }
    /** A note that is sounding right now loses its Note Off when it is deleted or changed: release the track's notes so it cannot hang. */
    private fun releaseIfSounding(t: TrackM, n: NoteM) { if (e.isPlaying() && playhead >= n.start && playhead <= n.start + n.length) e.panic(t.id) }
    fun removeNote(t: TrackM, n: NoteM) { snapshot(t, "Delete note"); releaseIfSounding(t, n); t.notes.remove(n); syncNotes(t); dirty = true }
    fun replaceNote(t: TrackM, old: NoteM, new: NoteM) { val i = t.notes.indexOf(old); if (i >= 0) { snapshot(t); releaseIfSounding(t, old); t.notes[i] = new; syncNotes(t); dirty = true } }

    // ---- several notes at once (one undo step each)
    /** Replaces every note of [changes] (old -> new) at once. */
    fun replaceNotes(t: TrackM, changes: Map<NoteM, NoteM>, name: String = "Edit notes") {
        if (changes.isEmpty()) return
        snapshot(t, name); if (e.isPlaying()) e.panic(t.id)
        for ((o, n) in changes) { val i = t.notes.indexOf(o); if (i >= 0) t.notes[i] = n }
        syncNotes(t); dirty = true
    }
    fun removeNotes(t: TrackM, list: List<NoteM>) { if (list.isEmpty()) return; snapshot(t, "Delete notes"); if (e.isPlaying()) e.panic(t.id); t.notes.removeAll(list.toSet()); syncNotes(t); dirty = true }
    /** Removes [remove] and adds [add] in one undo step (the piano roll tools). */
    fun editNotes(t: TrackM, remove: Collection<NoteM>, add: List<NoteM>, name: String) {
        if (remove.isEmpty() && add.isEmpty()) return
        snapshot(t, name); if (e.isPlaying()) e.panic(t.id)
        t.notes.removeAll(remove.toSet()); t.notes.addAll(add); syncNotes(t); dirty = true
    }
    /** The piano roll shows the notes of the other instrument tracks faintly behind its own. */
    var ghostNotes by mutableStateOf(false)
    fun addNotes(t: TrackM, list: List<NoteM>) { if (list.isEmpty()) return; snapshot(t, "Add notes"); t.notes.addAll(list); syncNotes(t); dirty = true }
    /** Clone (Ctrl+B in FL Studio): copies [sel] right after its end, shifted by the length of the whole selection. Returns the copies. */
    fun cloneNotes(t: TrackM, sel: List<NoteM>): List<NoteM> {
        if (sel.isEmpty()) return emptyList()
        val span = sel.maxOf { it.start + it.length } - sel.minOf { it.start }
        val copies = sel.map { it.copy(start = it.start + span) }
        addNotes(t, copies); return copies
    }
    /** The notes last copied or cut (any track); Paste puts them back. */
    var noteClip by mutableStateOf<List<NoteM>>(emptyList()); private set
    fun copyNotes(sel: List<NoteM>) { if (sel.isNotEmpty()) noteClip = sel.toList() }
    fun cutNotes(t: TrackM, sel: List<NoteM>) { copyNotes(sel); removeNotes(t, sel) }
    /** Pastes the clipboard so that its first note starts at [at] (beats); pitches are kept. Returns the new notes. */
    fun pasteNotes(t: TrackM, at: Float): List<NoteM> {
        val clip = noteClip; if (clip.isEmpty()) return emptyList()
        val lo = clip.minOf { it.start }
        val copies = clip.map { it.copy(start = (it.start - lo + at).coerceAtLeast(0f)) }
        addNotes(t, copies); return copies
    }
    /** Sends the notes the playlist puts on [t]'s timeline to the engine (and those of the other tracks when the current pattern changed length). */
    private fun syncNotes(t: TrackM) {
        pushNotes(t)
        val len = currentPattern?.let { patternLength(it) } ?: 0f
        if (len != lastPatLen) { lastPatLen = len; for (o in tracks) if (o !== t && o.kind == TrackKind.Instrument) pushNotes(o); if (!songMode) applyLoop() }
    }
    private fun syncAllNotes() { lastPatLen = currentPattern?.let { patternLength(it) } ?: 0f; for (t in tracks) if (t.kind == TrackKind.Instrument) pushNotes(t) }
    private fun pushNotes(t: TrackM) {
        val list = derivedNotes(t)
        val d = LongArray(list.size * 10)   // per note: start, length, pitch, velocity, pan, cutoff, res, fine, release, slide
        list.forEachIndexed { i, n ->
            val o = i * 10
            val f0 = fr(n.start); d[o] = f0; d[o + 1] = maxOf(1L, fr(n.start + n.length) - f0); d[o + 2] = n.pitch.toLong(); d[o + 3] = n.velocity.toLong()
            d[o + 4] = n.pan.toLong(); d[o + 5] = n.cutoff.toLong(); d[o + 6] = n.res.toLong(); d[o + 7] = n.fine.toLong(); d[o + 8] = n.release.toLong(); d[o + 9] = if (n.slide) 1L else 0L
        }
        e.setNotes(t.id, d)
    }

    // ---------- patterns ----------
    /** The notes of pattern [p] on track [t]: the live list for the pattern being edited, the stored one for the others. */
    fun notesOf(p: PatternM, t: TrackM): List<NoteM> = if (p === currentPattern) t.notes.toList() else p.stored[t.id] ?: emptyList()
    fun patternLength(p: PatternM): Float = PatternMath.length(tracks.flatMap { notesOf(p, it) }, p.fixedLength)
    fun clipLength(c: PatternClipM): Float = c.length ?: patternLength(c.pattern)
    /** What the arrangement draws on a track's row: the notes of every placement on the timeline. */
    fun notesOnTimeline(t: TrackM): List<NoteM> = derivedNotes(t)
    private fun derivedNotes(t: TrackM): List<NoteM> {
        if (t.kind != TrackKind.Instrument) return emptyList()
        if (!songMode) { val p = currentPattern ?: return emptyList(); val pl = patternLength(p); return PatternMath.place(notesOf(p, t), pl, 0f, pl) }   // Pattern mode
        val out = ArrayList<NoteM>()
        for (c in playlist) out += PatternMath.place(notesOf(c.pattern, t), patternLength(c.pattern), c.start, clipLength(c))
        return out
    }
    /** End of the song in beats: the last pattern clip or audio clip, whole bars, at least one bar. */
    fun songBeats(): Float {
        var end = 0f
        for (c in playlist) end = maxOf(end, c.start + clipLength(c))
        for (t in tracks) for (c in t.clips) end = maxOf(end, c.start + clipBeats(c))
        return maxOf(4f, kotlin.math.ceil(end / 4f) * 4f)
    }
    /** The position of the playhead inside the current pattern (while a placement of it plays), else -1. */
    fun patternPlayhead(): Float {
        val cur = currentPattern ?: return -1f
        if (!songMode) return playhead % patternLength(cur)   // Pattern mode: the pattern plays on its own, from 0
        val c = playlist.firstOrNull { it.pattern === cur && playhead >= it.start && playhead < it.start + clipLength(it) } ?: return -1f
        return (playhead - c.start) % patternLength(cur)
    }
    /** Seeks to [beat] of the current pattern, in the placement the playhead is in, or in the first placement. */
    fun seekPatternBeat(beat: Float) {
        val cur = currentPattern
        if (!songMode) { seekBeat(beat); return }
        val c = playlist.firstOrNull { it.pattern === cur && playhead >= it.start && playhead < it.start + clipLength(it) } ?: playlist.filter { it.pattern === cur }.minByOrNull { it.start }
        seekBeat((c?.start ?: 0f) + beat)
    }
    /** Makes [p] the pattern the piano roll edits: every instrument track's notes list becomes the notes of that pattern. */
    fun selectPattern(p: PatternM) {
        val cur = currentPattern; if (cur === p) return
        if (cur != null) for (t in tracks) if (t.kind == TrackKind.Instrument) cur.stored[t.id] = t.notes.toList()
        for (t in tracks) if (t.kind == TrackKind.Instrument) { t.notes.clear(); t.notes.addAll(p.stored[t.id] ?: emptyList()); p.stored.remove(t.id) }
        currentPattern = p; lastPatLen = patternLength(p)
        if (!songMode) { syncAllNotes(); applyLoop() }
    }
    private fun ensurePattern(p: PatternM) { if (currentPattern !== p && p in patterns) selectPattern(p) }
    private fun resetPatterns() {
        patterns.clear(); playlist.clear(); patternCounter = 0; selectedPatternClip = null
        val p = PatternM(++patternCounter, "Pattern 1", TrackColors[0]); patterns.add(p); currentPattern = p
        playlist.add(PatternClipM(p, 0f, null, 0)); lastPatLen = 0f
    }
    fun newPattern(): PatternM {
        val id = ++patternCounter; val p = PatternM(id, "Pattern $id", TrackColors[(id - 1) % TrackColors.size])
        val prev = currentPattern
        patterns.add(p); selectPattern(p); dirty = true
        record("New pattern", undo = { prev?.let { ensurePattern(it) }; patterns.remove(p) }, redo = { patterns.add(p); selectPattern(p) })
        return p
    }
    fun duplicatePattern(src: PatternM): PatternM {
        val id = ++patternCounter; val p = PatternM(id, src.name + " copy", src.color); p.fixedLength = src.fixedLength
        for (t in tracks) if (t.kind == TrackKind.Instrument) p.stored[t.id] = notesOf(src, t)
        val prev = currentPattern
        patterns.add(p); selectPattern(p); dirty = true
        record("Duplicate pattern", undo = { prev?.let { ensurePattern(it) }; patterns.remove(p) }, redo = { patterns.add(p); selectPattern(p) })
        return p
    }
    fun renamePattern(p: PatternM, name: String) {
        val n = name.trim().take(40); val o = p.name; if (n.isEmpty() || n == o) return
        p.name = n; dirty = true; record("Rename pattern", undo = { p.name = o; dirty = true }, redo = { p.name = n; dirty = true })
    }
    fun setPatternLength(p: PatternM, beats: Float?) {
        val o = p.fixedLength; p.fixedLength = beats; syncAllNotes(); applyLoop(); dirty = true
        record("Pattern length", undo = { p.fixedLength = o; syncAllNotes(); applyLoop(); dirty = true }, redo = { p.fixedLength = beats; syncAllNotes(); applyLoop(); dirty = true })
    }
    fun deletePattern(p: PatternM): Boolean {
        if (patterns.size <= 1 || p !in patterns) { message = "A project keeps at least one pattern."; return false }
        val index = patterns.indexOf(p); val gone = playlist.filter { it.pattern === p }; val goneAt = gone.map { playlist.indexOf(it) }
        val wasCurrent = currentPattern === p
        if (wasCurrent) { for (t in tracks) if (t.kind == TrackKind.Instrument) p.stored[t.id] = t.notes.toList(); selectPattern(patterns.first { it !== p }) }   // its notes stay in `stored` so an undo brings them back
        playlist.removeAll(gone.toSet()); patterns.remove(p); syncAllNotes(); dirty = true
        record("Delete pattern", undo = { patterns.add(index.coerceAtMost(patterns.size), p); gone.forEachIndexed { k, c -> playlist.add(goneAt[k].coerceIn(0, playlist.size), c) }; if (wasCurrent) selectPattern(p); syncAllNotes(); dirty = true },
            redo = { if (currentPattern === p) selectPattern(patterns.first { it !== p }); playlist.removeAll(gone.toSet()); patterns.remove(p); syncAllNotes(); dirty = true })
        return true
    }

    // ---------- the playlist ----------
    fun addPatternClip(p: PatternM, start: Float, row: Int, length: Float? = null): PatternClipM {
        val c = PatternClipM(p, start.coerceAtLeast(0f), length, row.coerceAtLeast(0)); playlist.add(c); syncAllNotes(); dirty = true
        record("Place pattern", undo = { playlist.remove(c); syncAllNotes(); dirty = true }, redo = { playlist.add(c); syncAllNotes(); dirty = true })
        return c
    }
    fun movePatternClip(c: PatternClipM, start: Float, row: Int) {
        val os = c.start; val or = c.row; val ns = start.coerceAtLeast(0f); val nr = row.coerceAtLeast(0)
        if (os == ns && or == nr) return
        c.start = ns; c.row = nr; syncAllNotes(); dirty = true
        record("Move pattern clip", undo = { c.start = os; c.row = or; syncAllNotes(); dirty = true }, redo = { c.start = ns; c.row = nr; syncAllNotes(); dirty = true })
    }
    /** [length] null = back to the pattern's own length. */
    fun resizePatternClip(c: PatternClipM, length: Float?) {
        val o = c.length; val n = length?.coerceAtLeast(0.25f); if (o == n) return
        c.length = n; syncAllNotes(); dirty = true
        record("Resize pattern clip", undo = { c.length = o; syncAllNotes(); dirty = true }, redo = { c.length = n; syncAllNotes(); dirty = true })
    }
    fun removePatternClip(c: PatternClipM) {
        val at = playlist.indexOf(c); if (at < 0) return
        playlist.remove(c); syncAllNotes(); dirty = true
        record("Delete pattern clip", undo = { playlist.add(at.coerceAtMost(playlist.size), c); syncAllNotes(); dirty = true }, redo = { playlist.remove(c); syncAllNotes(); dirty = true })
    }
    /** Gives the clip its own copy of the pattern, so editing it no longer changes the other placements. Returns the copy. */
    fun makeClipUnique(c: PatternClipM): PatternM? {
        val at = playlist.indexOf(c); if (at < 0) return null
        val src = c.pattern; val id = ++patternCounter; val p = PatternM(id, src.name + " (unique)", src.color); p.fixedLength = src.fixedLength
        for (t in tracks) if (t.kind == TrackKind.Instrument) p.stored[t.id] = notesOf(src, t)
        val nc = PatternClipM(p, c.start, c.length, c.row)
        patterns.add(p); playlist[at] = nc; syncAllNotes(); dirty = true
        record("Make unique", undo = { playlist[playlist.indexOf(nc).coerceAtLeast(0)] = c; patterns.remove(p); syncAllNotes(); dirty = true }, redo = { patterns.add(p); playlist[playlist.indexOf(c).coerceAtLeast(0)] = nc; syncAllNotes(); dirty = true })
        return p
    }
    fun liveNote(t: TrackM, on: Boolean, pitch: Int) = keyEvent(t, on, pitch, 105)

    // ---------- plugin editor (GUI) ----------
    /** Wide screens: the plugin panel takes the whole area under the transport (the arrangement is hidden). */
    var panelExpanded by mutableStateOf(false)
    val guiAvailable get() = host.gui.available
    private val editorSlots = LinkedHashMap<Int, Int>()  // track id -> slot (vertical band of the shared X screen), oldest first
    /** Opens the plugin's editor; up to three stay open at once (the oldest is closed to make room). */
    fun openEditor(t: TrackM) {
        if (editorSlots.containsKey(t.id)) { t.editorOpen = true; return }
        if (editorSlots.size >= 3) allPlugins().firstOrNull { it.id == editorSlots.keys.first() }?.let { closeEditor(it) }
        val slot = (0..2).first { it !in editorSlots.values }
        editorSlots[t.id] = slot
        e.guiCommand(t.id, 1, 0, slot * com.zedokmusic.wine.GuiServer.SLOT_HEIGHT)
        t.editorOpen = true
    }
    fun closeEditor(t: TrackM) { if (editorSlots.remove(t.id) != null) e.guiCommand(t.id, 2, 0, 0); t.editorOpen = false }
    fun editorState(t: TrackM): IntArray = e.guiState(t.id)

    // ---------- plugin parameters ----------
    fun loadParams(t: TrackM): List<ParamM> {
        val n = e.paramCount(t.id); val out = FloatArray(2); val list = ArrayList<ParamM>(n)
        val nat = t.pluginPath?.let { PluginHost.isNative(it) } == true
        for (i in 0 until n) e.paramInfo(t.id, i, out)?.let { list.add(ParamM(i, it[0], it[1], out[0], out[1].toInt()).also { p -> if (nat) p.group = e.paramGroup(t.id, i) }) }
        t.paramNames = list.associate { it.index to it.name }
        return list
    }
    fun paramValue(t: TrackM, i: Int) = e.paramValue(t.id, i)
    fun paramText(t: TrackM, i: Int) = e.paramText(t.id, i)
    fun setParam(t: TrackM, i: Int, v: Float) { e.setParam(t.id, i, v); t.paramOverrides[i] = v; dirty = true; recordAutomation(t, i, v) }
    /** The value a control goes back to on a double tap: the one of the loaded preset (which is not always the default), or the default in Init. */
    fun resetTarget(t: TrackM, p: ParamM): Float {
        val preset = nativeId(t)?.takeIf { t.presetKey.isNotBlank() }?.let { id -> presetLibrary.all(id).firstOrNull { it.key == t.presetKey } }
        return preset?.values?.get(p.name) ?: p.default
    }
    fun resetParam(t: TrackM, p: ParamM): Float {
        val v = resetTarget(t, p)
        e.setParam(t.id, p.index, v)
        if (Math.abs(v - p.default) > 1e-4f) t.paramOverrides[p.index] = v else t.paramOverrides.remove(p.index)
        dirty = true; return v
    }
    // ---------- parameter automation ----------
    var laneSelected by mutableStateOf<AutoLane?>(null)
    private fun paramNameOf(t: TrackM, index: Int): String? {
        if (t.paramNames.isEmpty()) loadParams(t)
        return t.paramNames[index]
    }
    /** Creates the lane (seeded with the parameter's current value at beat 0) or returns the existing one. */
    fun addLane(t: TrackM, index: Int): AutoLane? {
        val name = paramNameOf(t, index) ?: return null
        t.lanes.firstOrNull { it.paramIndex == index }?.let { return it }
        if (t.lanes.size >= 32) { message = "At most 32 automation lanes per track."; return null }
        val l = AutoLane(name, index); l.points.add(AutoPoint(0f, e.paramValue(t.id, index)))
        t.lanes.add(l); syncLanes(t); dirty = true
        record("Add automation lane", undo = { t.lanes.remove(l); if (laneSelected == l) laneSelected = null; syncLanes(t); dirty = true }, redo = { t.lanes.add(l); syncLanes(t); dirty = true })
        return l
    }
    fun removeLane(t: TrackM, l: AutoLane) {
        val at = t.lanes.indexOf(l); if (at < 0) return
        t.lanes.remove(l); if (laneSelected == l) laneSelected = null; syncLanes(t); dirty = true
        record("Delete automation lane", undo = { t.lanes.add(at.coerceAtMost(t.lanes.size), l); syncLanes(t); dirty = true },
            redo = { t.lanes.remove(l); if (laneSelected == l) laneSelected = null; syncLanes(t); dirty = true })
    }
    /** A parameter has one controller: points, LFO, peak or link. Refuses (with a message) when it already has another one or points the user drew (a single point is the empty lane just created). */
    private fun canTakeController(t: TrackM, index: Int): Boolean {
        val l = t.lanes.firstOrNull { it.paramIndex == index } ?: return true
        if (l.lfo != null || l.peak != null || l.link != null || l.formula != null || l.envelope != null) { message = "That parameter already has a controller: delete it first."; return false }
        if (l.points.size > 1) { message = "That parameter has drawn automation: delete the lane first."; return false }
        return true
    }
    /** Makes the lane for parameter [index] an LFO (creating it if needed); one undo step. */
    fun addLfoLane(t: TrackM, index: Int): AutoLane? {
        t.lanes.firstOrNull { it.paramIndex == index && it.lfo != null }?.let { return it }   // already an LFO: just select it
        if (!canTakeController(t, index)) return null
        val l = addLane(t, index) ?: return null
        val base = e.paramValue(t.id, index).coerceIn(0f, 1f)
        setLaneLfo(t, l, LfoSpec(0, 1f, 0.25f, base.coerceIn(0.25f, 0.75f), 0f)); return l
    }
    /** Sets or clears ([spec] null) the LFO of a lane. A drag of a slider is one undo step. */
    fun setLaneLfo(t: TrackM, l: AutoLane, spec: LfoSpec?) {
        val old = l.lfo; if (old == spec) return
        l.lfo = spec; syncLanes(t); dirty = true
        record("LFO", "lfo${System.identityHashCode(l)}", undo = { l.lfo = old; syncLanes(t); dirty = true }, redo = { l.lfo = spec; syncLanes(t); dirty = true })
    }
    /** A peak controller lane on parameter [index] following [source] (ducking by default); one undo step. */
    fun addPeakLane(t: TrackM, index: Int, source: TrackM): AutoLane? {
        t.lanes.firstOrNull { it.paramIndex == index && it.peak != null }?.let { l -> setLanePeak(t, l, PeakSpec(source.id, l.peak!!.attackMs, l.peak!!.releaseMs, l.peak!!.lo, l.peak!!.hi, l.peak!!.invert, l.peak!!.boostDb)); return l }   // already a peak controller: point it at the new source
        if (!canTakeController(t, index)) return null
        val l = addLane(t, index) ?: return null
        setLanePeak(t, l, PeakSpec(source.id, 5f, 150f, 0f, e.paramValue(t.id, index).coerceIn(0.3f, 1f), true, 12f)); return l
    }
    fun setLanePeak(t: TrackM, l: AutoLane, spec: PeakSpec?) {
        val old = l.peak; if (old == spec) return
        l.peak = spec; syncLanes(t); dirty = true
        record("Peak controller", "peak${System.identityHashCode(l)}", undo = { l.peak = old; syncLanes(t); dirty = true }, redo = { l.peak = spec; syncLanes(t); dirty = true })
    }
    /** An envelope controller on parameter [index] triggered by the notes (clips) of [source]; one undo step. */
    fun addEnvelopeLane(t: TrackM, index: Int, source: TrackM): AutoLane? {
        if (t.lanes.firstOrNull { it.paramIndex == index && it.envelope != null }?.let { l -> setLaneEnvelope(t, l, l.envelope!!.copy(source = source.id)); return l } != null) return null
        if (!canTakeController(t, index)) return null
        val l = addLane(t, index) ?: return null
        val base = e.paramValue(t.id, index).coerceIn(0f, 1f)
        setLaneEnvelope(t, l, EnvSpec(source.id, lo = (base * 0.3f), hi = base.coerceAtLeast(0.6f))); return l
    }
    fun setLaneEnvelope(t: TrackM, l: AutoLane, spec: EnvSpec?) {
        val old = l.envelope; if (old == spec) return
        l.envelope = spec; syncLanes(t); dirty = true
        record("Envelope controller", "env${System.identityHashCode(l)}", undo = { l.envelope = old; syncLanes(t); dirty = true }, redo = { l.envelope = spec; syncLanes(t); dirty = true })
    }
    /** A formula lane on parameter [index]: the value is [expr] evaluated at the position in beats. Refused (message) when the expression does not compile. */
    fun addFormulaLane(t: TrackM, index: Int, expr: String): AutoLane? {
        val err = e.checkFormula(expr); if (err.isNotEmpty()) { message = "Formula: $err"; return null }
        t.lanes.firstOrNull { it.paramIndex == index && it.formula != null }?.let { setLaneFormula(t, it, expr); return it }
        if (!canTakeController(t, index)) return null
        val l = addLane(t, index) ?: return null
        setLaneFormula(t, l, expr); return l
    }
    fun setLaneFormula(t: TrackM, l: AutoLane, expr: String?) {
        if (expr != null && e.checkFormula(expr).isNotEmpty()) return
        val old = l.formula; if (old == expr) return
        l.formula = expr; syncLanes(t); dirty = true
        record("Formula", "formula${System.identityHashCode(l)}", undo = { l.formula = old; syncLanes(t); dirty = true }, redo = { l.formula = expr; syncLanes(t); dirty = true })
    }
    /** A link lane on parameter [index] of [t] that follows parameter [srcParam] of [src]; one undo step. */
    fun addLinkLane(t: TrackM, index: Int, src: TrackM, srcParam: Int): AutoLane? {
        if (src === t && srcParam == index) { message = "A parameter cannot follow itself."; return null }
        val name = loadParams(src).firstOrNull { it.index == srcParam }?.name ?: "#$srcParam"
        if (!canTakeController(t, index)) return null
        val l = addLane(t, index) ?: return null
        setLaneLink(t, l, LinkSpec(src.id, srcParam, name)); return l
    }
    fun setLaneLink(t: TrackM, l: AutoLane, spec: LinkSpec?) {
        val old = l.link; if (old == spec) return
        l.link = spec; syncLanes(t); dirty = true
        record("Link", "link${System.identityHashCode(l)}", undo = { l.link = old; syncLanes(t); dirty = true }, redo = { l.link = spec; syncLanes(t); dirty = true })
    }
    // ---------- automation clips (placed in the playlist, linked like patterns) ----------
    private class AutoSnap(val clips: List<AutoClipM>, val clipState: List<Triple<String, Float, List<AutoPoint>>>, val places: List<Triple<AutoClipM, Float, Float?>>, val lanes: List<Triple<AutoLane, Boolean, List<AutoPoint>>>)
    private fun captureAuto() = AutoSnap(autoClips.toList(), autoClips.map { Triple(it.name, it.length, it.points.toList()) }, autoPlaces.map { Triple(it.clip, it.start, it.length) },
        tracks.flatMap { t -> t.lanes.map { l -> Triple(l, l.fromClips, l.points.toList()) } })
    private fun restoreAuto(s: AutoSnap) {
        autoClips.clear(); autoClips.addAll(s.clips); s.clips.forEachIndexed { i, c -> val st = s.clipState[i]; c.name = st.first; c.length = st.second; c.points.clear(); c.points.addAll(st.third) }
        autoPlaces.clear(); autoPlaces.addAll(s.places.map { AutoPlaceM(it.first, it.second, it.third) })
        if (selectedAutoClip !in autoClips) selectedAutoClip = null
        for ((l, from, pts) in s.lanes) { l.fromClips = from; if (from.not()) { l.points.clear(); l.points.addAll(pts) } }
        syncAutoClips(); for (t in tracks) syncLanes(t); dirty = true
    }
    /** One undoable change to the automation clips (the snapshot covers clips, placements and the lanes they drive). */
    private fun autoOp(label: String, key: String? = null, change: () -> Unit) {
        val before = captureAuto(); change(); val after = captureAuto()
        syncAutoClips(); dirty = true
        record(label, key, undo = { restoreAuto(before) }, redo = { restoreAuto(after) })
    }
    /** Rebuilds the lanes that automation clips drive from the placements (a lane whose last placement is gone is removed). */
    fun syncAutoClips() {
        val by = autoPlaces.groupBy { it.clip.track to it.clip.paramName }
        for (t in tracks) for (l in t.lanes.toList()) if (l.fromClips && (t to l.paramName) !in by) { t.lanes.remove(l); if (laneSelected == l) laneSelected = null; syncLanes(t) }
        for ((key, list) in by) {
            val (t, name) = key; if (t.pluginState != 2 || t !in tracks) continue
            val pm = loadParams(t).firstOrNull { it.name == name } ?: continue
            val l = t.lanes.firstOrNull { it.paramIndex == pm.index } ?: AutoLane(name, pm.index).also { t.lanes.add(it) }
            l.fromClips = true; l.lfo = null; l.peak = null; l.link = null; l.formula = null; l.envelope = null
            val pts = AutoClipMath.compile(list.map { AutoClipMath.Placed(it.start, it.len(), it.clip.length, it.clip.points.toList()) })
            l.points.clear(); l.points.addAll(pts); syncLanes(t)
        }
    }
    /** Turns the points of a drawn lane into an automation clip placed where they were: the lane becomes clip-driven. Returns the clip. */
    fun makeClipFromLane(t: TrackM, l: AutoLane): AutoClipM? {
        if (l.fromClips || l.lfo != null || l.peak != null || l.link != null || l.points.size < 2) { message = "Draw at least two points first (an LFO, peak or link lane cannot become a clip)."; return null }
        var made: AutoClipM? = null
        autoOp("Make automation clip") {
            val (start, rest) = AutoClipMath.fromLane(l.points.toList())
            val c = AutoClipM(++autoClipCounter, "${l.paramName} ${autoClips.count { it.track === t && it.paramName == l.paramName } + 1}", t, l.paramName, rest.first)
            c.points.addAll(rest.second); autoClips.add(c); autoPlaces.add(AutoPlaceM(c, start)); made = c; selectedAutoClip = c
        }
        return made
    }
    fun placeAutoClip(c: AutoClipM, start: Float) = autoOp("Place automation clip") { autoPlaces.add(AutoPlaceM(c, Math.floor(start.toDouble()).toFloat().coerceAtLeast(0f))); selectedAutoClip = c }
    fun moveAutoPlace(p: AutoPlaceM, start: Float) { if (p !in autoPlaces) return; val s = start.coerceAtLeast(0f); if (s == p.start) return; autoOp("Move automation clip") { p.start = s } }
    fun resizeAutoPlace(p: AutoPlaceM, length: Float?) { if (p !in autoPlaces) return; autoOp("Resize automation clip") { p.length = length?.coerceAtLeast(1f)?.takeIf { it != p.clip.length } } }
    fun duplicateAutoPlace(p: AutoPlaceM) { if (p !in autoPlaces) return; autoOp("Duplicate automation clip") { autoPlaces.add(AutoPlaceM(p.clip, p.start + p.len(), p.length)) } }
    fun deleteAutoPlace(p: AutoPlaceM) { if (p !in autoPlaces) return; autoOp("Delete automation clip") { autoPlaces.remove(p) } }
    fun deleteAutoClip(c: AutoClipM) { autoOp("Delete automation clip and its placements") { autoPlaces.removeAll { it.clip === c }; autoClips.remove(c); if (selectedAutoClip === c) selectedAutoClip = null } }
    /** Gives a placement its own copy of the clip (no longer linked to the others). */
    fun makeAutoPlaceUnique(p: AutoPlaceM) {
        if (p !in autoPlaces || autoPlaces.count { it.clip === p.clip } < 2) return
        autoOp("Make automation clip unique") { val c = AutoClipM(++autoClipCounter, p.clip.name + " (copy)", p.clip.track, p.clip.paramName, p.clip.length); c.points.addAll(p.clip.points); autoClips.add(c); autoPlaces.remove(p); autoPlaces.add(AutoPlaceM(c, p.start, p.length)); selectedAutoClip = c }
    }
    fun setAutoClipPoints(c: AutoClipM, pts: List<AutoPoint>) {
        val sorted = pts.sortedBy { it.beat }.map { it.copy(beat = it.beat.coerceIn(0f, c.length), value = it.value.coerceIn(0f, 1f)) }
        if (sorted == c.points.toList()) return
        autoOp("Edit automation clip", "acp${c.id}") { c.points.clear(); c.points.addAll(sorted) }
    }
    fun setAutoClipLength(c: AutoClipM, length: Float) { val len = length.coerceAtLeast(1f); if (len == c.length) return; autoOp("Automation clip length", "acl${c.id}") { c.length = len; val keep = c.points.filter { it.beat <= len }; c.points.clear(); c.points.addAll(keep) } }
    fun renameAutoClip(c: AutoClipM, name: String) { val n = name.trim().take(40); if (n.isEmpty() || n == c.name) return; autoOp("Rename automation clip") { c.name = n } }
    private fun autoClipsJson() = JSONObject().put("clips", JSONArray().also { a -> autoClips.forEach { c -> a.put(JSONObject().put("id", c.id).put("name", c.name).put("track", tracks.indexOf(c.track)).put("param", c.paramName).put("length", c.length.toDouble())
        .put("points", JSONArray().also { pa -> c.points.forEach { p -> pa.put(JSONArray().put(p.beat.toDouble()).put(p.value.toDouble()).put(p.shape).also { q -> if (p.tension != 0f) q.put(p.tension.toDouble()) }) } })) } })
        .put("places", JSONArray().also { a -> autoPlaces.forEach { p -> a.put(JSONArray().put(p.clip.id).put(p.start.toDouble()).put(p.length?.toDouble() ?: -1.0)) } })
    private fun loadAutoClips(o: JSONObject?) {
        autoClips.clear(); autoPlaces.clear(); selectedAutoClip = null; autoClipCounter = 0
        if (o == null) return
        val ca = o.optJSONArray("clips") ?: return; val byId = HashMap<Int, AutoClipM>()
        for (k in 0 until ca.length()) { val x = ca.getJSONObject(k); val tr = tracks.getOrNull(x.optInt("track", -1)) ?: continue
            val c = AutoClipM(x.getInt("id"), x.optString("name", "Clip"), tr, x.getString("param"), x.optDouble("length", 4.0).toFloat().coerceAtLeast(1f))
            val pa = x.optJSONArray("points"); if (pa != null) for (q in 0 until pa.length()) pa.getJSONArray(q).let { p -> c.points.add(AutoPoint(p.getDouble(0).toFloat(), p.getDouble(1).toFloat(), p.optInt(2, 0).coerceIn(0, 6), p.optDouble(3, 0.0).toFloat())) }
            autoClips.add(c); byId[c.id] = c; autoClipCounter = maxOf(autoClipCounter, c.id) }
        o.optJSONArray("places")?.let { pl -> for (k in 0 until pl.length()) { val x = pl.getJSONArray(k); val c = byId[x.getInt(0)] ?: continue; autoPlaces.add(AutoPlaceM(c, x.getDouble(1).toFloat(), x.optDouble(2, -1.0).toFloat().takeIf { it > 0f })) } }
    }
    private fun putLanePoints(t: TrackM, l: AutoLane, pts: List<AutoPoint>) { l.points.clear(); l.points.addAll(pts); syncLanes(t); dirty = true }
    fun setLanePoints(t: TrackM, l: AutoLane, pts: List<AutoPoint>) {
        val before = l.points.toList(); val after = pts.sortedBy { it.beat }
        putLanePoints(t, l, after)
        if (before != after) record("Edit automation", "lane${System.identityHashCode(l)}", undo = { putLanePoints(t, l, before) }, redo = { putLanePoints(t, l, after) })
    }
    private fun syncLanes(t: TrackM) {
        val lanes = t.lanes.filter { it.points.isNotEmpty() || it.lfo != null || it.peak != null || it.link != null || it.formula != null || it.envelope != null }
        val meta = LongArray(lanes.size * 3); val frames = ArrayList<Long>(); val values = ArrayList<Float>(); val shapes = ArrayList<Byte>(); val lfo = FloatArray(lanes.size * 8)
        lanes.forEachIndexed { i, l -> val sp = l.lfo; val pk = l.peak; val lk = l.link; val fm = l.formula; val ev = l.envelope; meta[i * 3] = l.paramIndex.toLong(); meta[i * 3 + 1] = if (sp != null || pk != null || lk != null || fm != null || ev != null) 0L else l.points.size.toLong(); meta[i * 3 + 2] = if (sp != null) 1L else if (pk != null) 2L else if (lk != null) 3L else if (fm != null) 4L else if (ev != null) 5L else 0L
            if (sp != null) { lfo[i * 8] = sp.shape.toFloat(); lfo[i * 8 + 1] = sp.cycles; lfo[i * 8 + 2] = sp.depth; lfo[i * 8 + 3] = sp.center; lfo[i * 8 + 4] = sp.phase }
            else if (ev != null) { lfo[i * 8] = ev.source.toFloat(); lfo[i * 8 + 1] = ev.attackMs; lfo[i * 8 + 2] = ev.holdMs; lfo[i * 8 + 3] = ev.decayMs; lfo[i * 8 + 4] = ev.sustain; lfo[i * 8 + 5] = ev.releaseMs; lfo[i * 8 + 6] = ev.lo; lfo[i * 8 + 7] = ev.hi }
            else if (lk != null) { lfo[i * 8] = lk.srcTrack.toFloat(); lfo[i * 8 + 1] = lk.srcParam.toFloat(); lfo[i * 8 + 2] = lk.inLo; lfo[i * 8 + 3] = lk.inHi; lfo[i * 8 + 4] = lk.outLo; lfo[i * 8 + 5] = lk.outHi; lfo[i * 8 + 6] = if (lk.invert) 1f else 0f; lfo[i * 8 + 7] = lk.gamma }
            else if (pk != null) { lfo[i * 8] = pk.source.toFloat(); lfo[i * 8 + 1] = pk.attackMs; lfo[i * 8 + 2] = pk.releaseMs; lfo[i * 8 + 3] = pk.lo; lfo[i * 8 + 4] = pk.hi; lfo[i * 8 + 5] = if (pk.invert) 1f else 0f; lfo[i * 8 + 6] = Math.pow(10.0, pk.boostDb / 20.0).toFloat() }
            else l.points.forEach { frames.add(fr(it.beat)); values.add(it.value); shapes.add(AutoCurve.byteOf(it.shape, it.tension)) } }
        e.setAutomation(t.id, meta, frames.toLongArray(), values.toFloatArray(), shapes.toByteArray(), lfo, Array(lanes.size) { lanes[it].formula ?: "" })
    }
    /** While recording (transport running), writes the touched parameter into its lane at the playhead. */
    private var recControllerWarned = false
    /** Recording on a lane that automation clips drive: the move goes into the clip under the playhead (every placement of that clip follows, like editing its curve), at the position inside the clip. */
    private fun recordIntoClip(t: TrackM, l: AutoLane, v: Float) {
        val b = playhead
        for (p in autoPlaces) { if (p.clip.track !== t || p.clip.paramName != l.paramName) continue
            val rel = AutoClipMath.relativeBeat(p.start, p.len(), p.clip.length, b) ?: continue
            val c = p.clip; val last = c.points.lastOrNull { it.beat <= rel }
            if (last != null && rel - last.beat < 0.06f && kotlin.math.abs(last.value - v) < 0.004f) return
            setAutoClipPoints(c, AutoClipMath.record(c.points.toList(), rel, v, c.length)); return }
        if (!recClipWarned) { recClipWarned = true; message = "The playhead is not on a placement of the automation clip of ${l.paramName}: place the clip there first." }
    }
    private var recClipWarned = false
    private fun recordAutomation(t: TrackM, index: Int, v: Float) {
        if (!recording || !e.isPlaying()) return
        val existing = t.lanes.firstOrNull { it.paramIndex == index }
        if (existing != null && (existing.lfo != null || existing.peak != null || existing.link != null || existing.formula != null || existing.envelope != null)) {   // a controller owns this parameter: the knob moves are not recorded over it
            if (!recControllerWarned) { recControllerWarned = true; message = "${existing.paramName} is driven by a controller: delete it to record automation on it." }
            return
        }
        if (existing != null && existing.fromClips) { recordIntoClip(t, existing, v); return }
        val l = addLane(t, index) ?: return
        val b = playhead
        val last = l.points.lastOrNull { it.beat <= b }
        if (last != null && b - last.beat < 0.06f && kotlin.math.abs(last.value - v) < 0.004f) return
        // Overwrite what lies just ahead of the playhead (older points are eaten as the pass advances); keep everything behind it.
        val kept = l.points.filter { !(it.beat > b - 0.001f && it.beat <= b + 0.25f) }.toMutableList()
        kept.add(AutoPoint(b, v)); l.lastWrite = b
        setLanePoints(t, l, kept.distinctBy { it.beat })
    }
    /** Drains the edits made inside the plugin's own editor: they count as changed parameters and are recorded when armed. */
    private fun pollEditorEdits(t: TrackM) {
        val ed = e.pollEdits(t.id)
        var i = 0
        while (i + 1 < ed.size) {
            val idx = ed[i].toInt(); val v = ed[i + 1]; i += 2
            t.paramOverrides[idx] = v; dirty = true
            recordAutomation(t, idx, v)
        }
    }
    /** Re-applies saved values once the plugin is up (matching by name, so a plugin update that shifts indices stays safe). */
    /** A saved bank path that no longer exists (the project was moved or copied) is looked up again in this project's Banks folder. */
    private fun relocateBank(key: String, path: String): String = if (key == "bank" || key == "sample") relocate(path) else path
    /**
     * A saved path that no longer exists (the project was copied, renamed, or came in a zip from another machine) is looked up again in this project's own Samples, Banks and Kits folders:
     * ".../Projects/Other/Samples/a/b.wav" becomes "<this project>/Samples/a/b.wav" when that file exists.
     */
    private fun relocate(path: String): String {
        if (path.isBlank() || File(path).exists()) return path
        val s = store ?: return path; val n = path.replace('\\', '/')
        for (part in listOf("Samples", "Banks", "Kits")) {
            val k = n.indexOf("/$part/"); if (k < 0) continue
            val f = File(File(s.dir(projectName), part), n.substring(k + part.length + 2)); if (f.exists()) return f.absolutePath
        }
        return path
    }
    private fun applyPending(t: TrackM) {
        try { applyPendingInner(t) } finally { if (autoPlaces.any { it.clip.track === t }) syncAutoClips() }   // the lanes that automation clips drive exist once the plugin is up
    }
    private fun applyPendingInner(t: TrackM) {
        pendingStates.remove(t.id)?.let { (preset, st) -> t.presetName = preset; st.forEach { (k0, x0) -> val x = relocateBank(k0, x0); t.states[k0] = x; sendPluginState(t, k0, x) } }
        val lanes = pendingLanes.remove(t.id)
        val pending = pendingParams.remove(t.id)
        if (lanes == null && pending == null) return
        val byName = loadParams(t).associateBy { it.name }
        lanes?.forEach { ln -> byName[ln.name]?.let { p -> val l = AutoLane(ln.name, p.index); l.points.addAll(ln.points); l.lfo = ln.lfo; l.formula = ln.formula; ln.envelope?.let { x -> tracks.getOrNull(x.getInt(0))?.let { src -> l.envelope = EnvSpec(src.id, x.getDouble(1).toFloat(), x.getDouble(2).toFloat(), x.getDouble(3).toFloat(), x.getDouble(4).toFloat(), x.getDouble(5).toFloat(), x.getDouble(6).toFloat(), x.getDouble(7).toFloat()) } }; ln.peak?.let { q -> tracks.getOrNull(q[0].toInt())?.let { src -> l.peak = PeakSpec(src.id, q[1], q[2], q[3], q[4], q[5] > 0.5f, q[6]) } }; ln.link?.let { x -> tracks.getOrNull(x.getInt(0))?.let { src -> l.link = LinkSpec(src.id, x.optString(2).let { nm -> loadParams(src).firstOrNull { it.name == nm }?.index } ?: x.getInt(1), x.optString(2), x.getDouble(3).toFloat(), x.getDouble(4).toFloat(), x.getDouble(5).toFloat(), x.getDouble(6).toFloat(), x.optBoolean(7), x.optDouble(8, 1.0).toFloat()) } }; t.lanes.add(l) } }
        if (lanes != null) syncLanes(t)
        if (pending == null) return
        for ((name, v) in pending) byName[name]?.let { e.setParam(t.id, it.index, v); t.paramOverrides[it.index] = v }
    }

    // ---------- plugins ----------
    fun pluginDir(): File? = workspace?.let { File(it, "Plugins/VST3") }
    /** Where Windows installers put VST3 plugins: C:\Program Files\Common Files\VST3. */
    private fun installedPluginDir(): File? = workspace?.let { File(it, "C/Program Files/Common Files/VST3") }
    /** The built-in Zedok plugins (path "zedok:id"). */
    fun nativePlugins(): List<PluginInfo> = e.nativePlugins().mapNotNull { s -> s.split('|').takeIf { it.size >= 4 }?.let { PluginInfo(it[1], PluginHost.NATIVE_PREFIX + it[0], it[2].toInt(), it[3]) } }
    // ---------- plugins found anywhere on the phone storage (F: in Wine) ----------
    @Volatile private var storagePlugins: List<File> = emptyList()
    private var storageScanning = false
    /** Looks for .vst3 files in the phone storage (a few levels deep, skipping Android/, hidden folders and the ZedokMusic folder that is scanned anyway). Runs in the background; the pickers refresh when done. */
    fun scanStorage() {
        if (storageScanning) return
        storageScanning = true
        Thread {
            val found = ArrayList<File>()
            val root = File("/storage/emulated/0"); val skip = workspace?.let { runCatching { it.canonicalFile }.getOrNull() }
            fun walk(d: File, depth: Int) {
                val kids = d.listFiles() ?: return
                for (f in kids) {
                    if (f.name.startsWith(".")) continue
                    if (f.isFile && f.name.endsWith(".dll", true) && f.path.contains("vst", true)) found.add(f)   // VST2 plugins in a folder with "vst" in its path
                    else if (f.isFile && f.name.endsWith(".clap", true)) found.add(f)                            // CLAP plugins: the extension is enough
                    else if (f.name.endsWith(".vst3", true)) {
                        val dll = if (f.isFile) f else f.walkTopDown().maxDepth(4).firstOrNull { it.isFile && it.name.endsWith(".vst3", true) && it.path.contains("x86_64-win") }
                        if (dll != null) found.add(dll)
                    } else if (f.isDirectory && depth < 4 && !(depth == 0 && f.name == "Android") && (skip == null || runCatching { f.canonicalFile }.getOrNull() != skip)) walk(f, depth + 1)
                }
            }
            runCatching { walk(root, 0) }
            storagePlugins = found; storageScanning = false
            android.os.Handler(android.os.Looper.getMainLooper()).post { pluginsVersion++ }
        }.start()
    }

    /** 64-bit VST2 plugins are .dll files; every .dll of the usual plugin folders (and of the phone storage, in folders named vst...) is a candidate until a probe says whether it is a plugin. */
    private fun dllCandidates(): List<File> {
        val ws = workspace ?: return storagePlugins.filter { it.name.endsWith(".dll", true) }
        val dirs = listOf("Plugins/VST2", "Plugins/VST3", "Plugins/CLAP", "C/Program Files/VSTPlugins", "C/Program Files/Steinberg/VstPlugins", "C/Program Files/Common Files/VST2",
            "C/Program Files/Common Files/Steinberg/VST2", "C/Program Files/Common Files/VST3").map { File(ws, it) }
        val out = ArrayList<File>()
        fun walk(d: File, depth: Int) { d.listFiles()?.sortedBy { it.name.lowercase() }?.forEach { f -> if (f.isFile && f.name.endsWith(".dll", true)) out.add(f) else if (f.isDirectory && depth < 2 && !f.name.endsWith(".vst3", true)) walk(f, depth + 1) } }
        dirs.forEach { if (it.isDirectory) walk(it, 0) }
        out.addAll(storagePlugins.filter { it.name.endsWith(".dll", true) && out.none { o -> o.path == it.path } })
        return out
    }
    /** The plugins offered in the pickers: built-in ones and the Windows plugins found, with the type the user chose in the plugin manager (if any) and without the hidden ones. */
    fun scanPlugins(includeHidden: Boolean = false): List<PluginInfo> {
        val out = ArrayList<PluginInfo>(nativePlugins())
        val clapDirs = workspace?.let { ws -> listOf("Plugins/CLAP", "C/Program Files/Common Files/CLAP").map { File(ws, it) } }.orEmpty()
        for (c in clapDirs) if (c.isDirectory) c.walkTopDown().maxDepth(3).filter { it.isFile && it.name.endsWith(".clap", true) }.sortedBy { it.name.lowercase() }.forEach { f -> if (out.none { it.path == f.path }) {
            val detected = kindOfPath(f.path); val ov = pluginOverride(f.path); val hidden = isPluginHidden(f.path)
            if (!(hidden && !includeHidden)) out.add(PluginInfo(f.nameWithoutExtension, f.path, ov ?: detected, "CLAP", detected, ov != null, hidden)) } }
        for (dir in listOfNotNull(pluginDir(), installedPluginDir())) {
            dir.listFiles()?.sortedBy { it.name.lowercase() }?.forEach { f ->
                if (!f.name.endsWith(".vst3", true) && !(f.isFile && f.name.endsWith(".clap", true))) return@forEach
                val dll = if (f.isFile) f else f.walkTopDown().firstOrNull { it.isFile && it.name.endsWith(".vst3", true) && it.path.contains("x86_64-win") }
                if (dll != null && out.none { it.path == dll.path }) {
                    val detected = kindOfPath(dll.path); val ov = pluginOverride(dll.path); val hidden = isPluginHidden(dll.path)
                    if (hidden && !includeHidden) return@forEach
                    out.add(PluginInfo(f.nameWithoutExtension.replace(Regex("\\s*\\((x64|64-?bit)\\)$", RegexOption.IGNORE_CASE), ""), dll.path, ov ?: detected, "", detected, ov != null, hidden))  // u-he installers name the 64-bit file "Name(x64).vst3"
                }
            }
        }
        for (dll in dllCandidates()) {
            if (out.any { it.path == dll.path }) continue
            val detected = kindOfPath(dll.path)
            if (detected == 0 || detected == 4) continue     // not checked yet (probeUnknown does it) or not a plugin at all
            val ov = pluginOverride(dll.path); val hidden = isPluginHidden(dll.path)
            if (hidden && !includeHidden) continue
            out.add(PluginInfo(dll.nameWithoutExtension, dll.path, ov ?: detected, "", detected, ov != null, hidden))
        }
        for (dll in storagePlugins) {
            if (dll.name.endsWith(".dll", true) || out.any { it.path == dll.path }) continue
            val name = (if (dll.name.endsWith(".clap", true)) dll.nameWithoutExtension else if (dll.path.contains("x86_64-win")) dll.parentFile?.parentFile?.parentFile?.name ?: dll.name else dll.name).removeSuffix(".vst3").replace(Regex("\\s*\\((x64|64-?bit)\\)$", RegexOption.IGNORE_CASE), "")
            val detected = kindOfPath(dll.path); val ov = pluginOverride(dll.path); val hidden = isPluginHidden(dll.path)
            if (hidden && !includeHidden) continue
            out.add(PluginInfo(name, dll.path, ov ?: detected, "", detected, ov != null, hidden))
        }
        return out
    }

    // ---------- plugin manager: what the user decided about each Windows plugin ----------
    private val overrideFile get() = File(getApplication<Application>().filesDir, "plugin_overrides.json")
    private var overrideCache: JSONObject? = null
    private fun overrides(): JSONObject = overrideCache ?: (runCatching { JSONObject(overrideFile.readText()) }.getOrNull() ?: JSONObject()).also { overrideCache = it }
    private fun saveOverrides() { runCatching { overrideFile.writeText(overrides().toString()) }; pluginsVersion++ }
    /** null = automatic (what the plugin reports); 0 = offered both as instrument and effect; 1 = instrument only; 2 = effect only. */
    fun pluginOverride(path: String): Int? = overrides().optJSONObject(path)?.takeIf { it.has("kind") }?.optInt("kind")
    fun isPluginHidden(path: String): Boolean = overrides().optJSONObject(path)?.optBoolean("hidden") == true
    fun setPluginOverride(path: String, kind: Int?) {
        val o = overrides(); val e = o.optJSONObject(path) ?: JSONObject()
        if (kind == null) e.remove("kind") else e.put("kind", kind)
        if (e.length() == 0) o.remove(path) else o.put(path, e); saveOverrides()
    }
    fun setPluginHidden(path: String, hidden: Boolean) {
        val o = overrides(); val e = o.optJSONObject(path) ?: JSONObject()
        if (hidden) e.put("hidden", true) else e.remove("hidden")
        if (e.length() == 0) o.remove(path) else o.put(path, e); saveOverrides()
    }
    /** Forgets what was learned about a plugin's type and asks the plugin again (it is started briefly in Wine, without its window). */
    fun redetectPlugin(path: String) {
        kinds().remove(path); runCatching { kindFile.writeText(kinds().toString()) }; pluginsVersion++
        probeUnknown(scanPlugins().filter { it.path == path })
    }

    // ---------- plugin kinds: instrument or effect ----------
    private val kindFile get() = File(getApplication<Application>().filesDir, "plugin_kinds.json")
    private var kindCache: JSONObject? = null
    private fun kinds(): JSONObject = kindCache ?: (runCatching { JSONObject(kindFile.readText()) }.getOrNull() ?: JSONObject()).also { kindCache = it }
    private fun stamp(f: File) = "${f.length()}:${f.lastModified()}"
    /** 0 = not checked yet, 1 instrument, 2 effect, 3 checked but the plugin does not say, 4 not a plugin (a .dll that is no VST2). Stale when the file changed. */
    fun kindOfPath(path: String): Int { val a = kinds().optJSONArray(path) ?: return 0; return if (a.optString(0) == stamp(File(path))) a.optInt(1) else 0 }
    private fun setKind(path: String, kind: Int) { kinds().put(path, JSONArray().put(stamp(File(path))).put(kind)); runCatching { kindFile.writeText(kinds().toString()) } }
    /** Bumped when plugin kinds become known, so open pickers re-list. */
    var pluginsVersion by mutableIntStateOf(0); private set
    fun refreshPlugins() { pluginsVersion++; scanStorage() }
    private fun rememberKind(t: TrackM) {
        val p = t.pluginPath ?: return
        if (PluginHost.isNative(p)) return
        val k = e.pluginKind(t.id)
        if (k in 1..2 && kindOfPath(p) != k) { setKind(p, k); pluginsVersion++ }
    }
    var probing by mutableStateOf(false); private set
    /** Reads the type (instrument / effect) of plugins not seen before, one by one, without starting them. */
    fun probeUnknown(plugins: List<PluginInfo>) {
        val todo = plugins.filter { it.kind == 0 && !it.manual && !PluginHost.isNative(it.path) } +
            dllCandidates().filter { d -> kindOfPath(d.path) == 0 && plugins.none { it.path == d.path } }.map { PluginInfo(it.nameWithoutExtension, it.path) }
        if (probing || todo.isEmpty()) return
        probing = true
        Thread {
            try { for (p in todo) { val k = host.probe(p.path); setKind(p.path, if (k in 1..2) k else if (k < 0) 4 else 3); pluginsVersion++ } }
            finally { probing = false }
        }.start()
    }

    // ---------- full Windows desktop ----------
    var desktopOpen by mutableStateOf(false); private set
    var desktopStarting by mutableStateOf(false); private set
    var desktopW by mutableIntStateOf(0); private set
    var desktopH by mutableIntStateOf(0); private set

    /** Opens a complete Windows desktop (taskbar, file manager, registry...). The project is saved and its plugins are stopped: the desktop needs the whole X screen, and they come back when it closes. */
    fun openDesktop(w: Int, h: Int, pluginPath: String? = null) {
        if (desktopOpen || desktopStarting || projectBusy) return
        if (recording) stopRecording()
        e.pause(); playing = false
        save()
        desktopStarting = true; desktopW = w; desktopH = h
        closeCurrent()
        Thread {
            Thread.sleep(2500)  // let the stopped plugins' Wine processes end
            val ok = host.startDesktop(w, h, pluginPath)
            if (ok) { desktopOpen = true } else { message = "Could not start the Windows desktop."; host.stopDesktop(); reloadCurrent() }
            desktopStarting = false
        }.start()
    }
    fun closeDesktop() {
        if (!desktopOpen) return
        desktopOpen = false; desktopStarting = true
        Thread { host.stopDesktop(); desktopStarting = false; viewModelScope.launch { reloadCurrent() } }.start()
    }

    // ---------- Windows plugin installers ----------
    /** Name of the installer whose screen is shown (null = none). */
    var installerName by mutableStateOf<String?>(null); private set
    var installerRunning by mutableStateOf(false); private set
    var installerCopying by mutableStateOf(false); private set
    fun installersDir(): File? = workspace?.let { File(it, "Installers") }
    fun installerFiles(): List<File> = installersDir()?.listFiles { f -> f.isFile && f.extension.lowercase() in setOf("exe", "msi") }?.sortedBy { it.name.lowercase() } ?: emptyList()

    /** Copies a file chosen with the system picker into the Installers folder (Wine can only reach the workspace). */
    fun importInstaller(uri: android.net.Uri) {
        val dir = installersDir() ?: run { message = "No workspace folder."; return }
        if (installerCopying) return
        installerCopying = true
        Thread {
            try {
                dir.mkdirs()
                val cr = getApplication<android.app.Application>().contentResolver
                val name = cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                    ?: uri.lastPathSegment?.substringAfterLast('/') ?: "installer.exe"
                val safe = name.replace(Regex("[^A-Za-z0-9 _.()+-]"), "_")
                if (safe.substringAfterLast('.', "").lowercase() !in setOf("exe", "msi")) { message = "Choose a Windows installer (.exe or .msi)."; return@Thread }
                val out = File(dir, safe)
                cr.openInputStream(uri)?.use { i -> out.outputStream().use { o -> i.copyTo(o, 1 shl 20) } } ?: run { message = "Cannot read that file."; return@Thread }
                message = "Copied $safe to the Installers folder."
            } catch (e: Exception) { message = "Could not copy the installer: ${e.message}" }
            finally { installerCopying = false }
        }.start()
    }

    fun deleteInstaller(f: File) { f.delete() }

    fun runInstaller(f: File) {
        if (installerRunning) return
        e.pause(); playing = false
        tracks.filter { it.editorOpen }.forEach { closeEditor(it) }  // the installer's desktop uses the top of the same X screen
        installerName = f.name; installerRunning = true
        host.runInstaller(f,
            onStarted = { ok -> if (!ok) { installerRunning = false; installerName = null; message = "Could not start the installer. Is the Windows runtime installed?" } },
            onExit = { code -> installerRunning = false; message = if (code == 0) "Installer finished. Plugins it installed appear in Add → Instrument track." else "Installer ended (code $code)." })
    }
    fun stopInstaller() { host.stopInstaller() }
    /** Leaves the installer screen (only once it has ended). */
    fun closeInstaller() { if (!installerRunning) installerName = null }
    /** Bumped when files are copied into the project's Samples folder, so open lists refresh. */
    var samplesVersion by mutableIntStateOf(0); private set
    private fun wavs(dir: File?) = dir?.takeIf { it.isDirectory }?.walkTopDown()?.filter { f -> f.isFile && f.extension.equals("wav", true) && !f.path.contains("/.processed/") }?.sortedBy { f -> f.name.lowercase() }?.toList() ?: emptyList()
    /** WAV files of this project (its own Samples folder, recordings included). */
    fun samplesChanged() { samplesVersion++ }
    /** Where the sound pack of Zedok Piano is on the phone (the app copies it there at the first start). */
    fun pianoPackPath(): String = java.io.File(getApplication<Application>().filesDir, "plugin-data/piano.zpk").path
    fun projectSamples(): List<File> { samplesVersion; return wavs(projectSamplesDir()) }
    /** WAV files of the shared library (workspace/Samples), kept from before samples became per project. */
    fun sharedSamples(): List<File> { samplesVersion; return wavs(workspace?.let { File(it, "Samples") }) }

    /** Copies the chosen files into this project's Samples folder (the originals are left where they are). */
    /** Banks the project already has: every .sfz found under its Banks folder (relative path -> file). */
    fun projectBanks(): List<File> = store?.banks(projectName)?.walkTopDown()?.filter { it.isFile && (it.extension.lowercase() in bankExts) }?.sortedBy { it.path }?.toList() ?: emptyList()
    private val bankExts = setOf("sfz", "sf2", "dspreset")
    var bankImporting by mutableStateOf("")
    /** Copies the folder the user picked (the .sfz files and their samples) into the project's Banks folder, then loads the first .sfz found (or [onMany] gets the list when there are several). */
    fun importBankFolder(t: TrackM, tree: android.net.Uri, onMany: (List<File>) -> Unit) {
        val root = store?.banks(projectName) ?: run { message = "No workspace folder."; return }
        bankImporting = "Copying the bank…"
        Thread {
            var files = 0; var err: String? = null; var target: File? = null
            try {
                val doc = androidx.documentfile.provider.DocumentFile.fromTreeUri(getApplication(), tree) ?: error("cannot read that folder")
                val name = (doc.name ?: "Bank").replace(Regex("[^A-Za-z0-9 _.()+-]"), "_").take(60)
                var dst = File(root, name); var k = 2; while (dst.exists()) dst = File(root, "$name ($k)").also { k++ }
                val cr = getApplication<Application>().contentResolver
                var bytes = 0L
                fun copy(d: androidx.documentfile.provider.DocumentFile, to: File, depth: Int) {
                    if (depth > 6) return; to.mkdirs()
                    for (c in d.listFiles()) {
                        val n = (c.name ?: continue).replace(Regex("[^A-Za-z0-9 _.()+\\-]"), "_")
                        if (c.isDirectory) copy(c, File(to, n), depth + 1)
                        else { val ext = n.substringAfterLast('.', "").lowercase(); if (ext !in bankExts + setOf("wav", "txt")) continue
                            if (bytes > 1_500_000_000L) error("the folder is larger than 1.5 GB")
                            cr.openInputStream(c.uri)?.use { i -> File(to, n).outputStream().use { o -> bytes += i.copyTo(o, 1 shl 20) } }; files++ }
                    }
                }
                copy(doc, dst, 0)
                val sfz = dst.walkTopDown().filter { it.isFile && (it.extension.lowercase() in bankExts) }.sortedBy { it.path }.toList()
                if (sfz.isEmpty()) { dst.deleteRecursively(); error("no .sfz, .sf2 or .dspreset file in that folder") }
                target = sfz.first(); if (sfz.size > 1) { viewModelScope.launch { onMany(sfz) } }
            } catch (ex: Exception) { err = ex.message ?: "failed" }
            viewModelScope.launch {
                bankImporting = ""
                if (err != null) message = "Could not import the bank: $err" else target?.let { f -> loadBank(t, f) }
            }
        }.start()
    }
    /** Copies one file the user picked (a SoundFont) into the project's Banks folder and loads it. */
    fun importBankFile(t: TrackM, uri: android.net.Uri) {
        val root = store?.banks(projectName) ?: run { message = "No workspace folder."; return }
        bankImporting = "Copying the SoundFont…"
        Thread {
            var err: String? = null; var target: File? = null
            try {
                val cr = getApplication<Application>().contentResolver
                val name = (cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "bank.sf2").replace(Regex("[^A-Za-z0-9 _.()+-]"), "_")
                if (!name.endsWith(".sf2", true)) error("only SoundFont (.sf2) files can be picked here: pick a folder for SFZ")
                var dir = File(root, name.substringBeforeLast('.')); var k = 2; while (dir.exists()) dir = File(root, name.substringBeforeLast('.') + " ($k)").also { k++ }
                dir.mkdirs(); val out = File(dir, name)
                cr.openInputStream(uri)?.use { i -> out.outputStream().use { o -> i.copyTo(o, 1 shl 20) } } ?: error("cannot read the file")
                target = out
            } catch (ex: Exception) { err = ex.message ?: "failed" }
            viewModelScope.launch { bankImporting = ""; if (err != null) message = "Could not import the SoundFont: $err" else target?.let { f -> loadBank(t, f) } }
        }.start()
    }
    /** Chooses the instrument (preset) of a SoundFont already loaded. */
    fun setBankPreset(t: TrackM, index: Int) {
        bankImporting = "Loading the preset…"
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            e.setPluginState(t.id, "bankpreset", index.toString())
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { bankImporting = ""; t.states["bankpreset"] = index.toString(); dirty = true; bankInfoTick++ }
        }
    }
    /** Loads a .sfz into a Zedok Bank track; says what happened (the plugin reports what it could not read). */
    fun loadBank(t: TrackM, f: File) {
        bankImporting = "Loading ${f.name}…"
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            e.setPluginState(t.id, "bankpreset", "0"); t.states["bankpreset"] = "0"
            e.setPluginState(t.id, "bank", f.absolutePath)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                bankImporting = ""; t.states["bank"] = if (e.getPluginState(t.id, "bank") == f.absolutePath) f.absolutePath else (t.states["bank"] ?: ""); dirty = true
                val info = e.getPluginState(t.id, "bankinfo")
                if (e.getPluginState(t.id, "bank") != f.absolutePath) message = "Could not load ${f.name}: $info" else bankInfoTick++
            }
        }
    }
    var bankInfoTick by mutableIntStateOf(0)
    fun importSamples(uris: List<android.net.Uri>) {
        val dir = projectSamplesDir() ?: run { message = "No workspace folder."; return }
        Thread {
            var ok = 0; var skipped = 0
            try {
                dir.mkdirs()
                val cr = getApplication<Application>().contentResolver
                for (uri in uris) {
                    val name = cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                        ?: uri.lastPathSegment?.substringAfterLast('/') ?: "sample.wav"
                    val safe = name.replace(Regex("[^A-Za-z0-9 _.()+-]"), "_")
                    if (!safe.endsWith(".wav", true)) { skipped++; continue }
                    var out = File(dir, safe); var n = 2
                    while (out.exists()) out = File(dir, safe.substringBeforeLast('.') + " ($n)." + safe.substringAfterLast('.')).also { n++ }
                    cr.openInputStream(uri)?.use { i -> out.outputStream().use { o -> i.copyTo(o, 1 shl 20) } }?.let { ok++ }
                }
            } catch (e: Exception) { message = "Could not copy the sample: ${e.message}"; return@Thread }
            samplesVersion++
            message = when { ok > 0 && skipped == 0 -> "Copied $ok sample(s) into this project."; ok > 0 -> "Copied $ok; $skipped skipped (only WAV files are supported)."; else -> "Only WAV files are supported." }
        }.start()
    }

    // ---------- export ----------
    // ---------- FL Studio projects ----------
    /** An FL Studio project read and waiting for the user's choices (see [applyFlpImport]). */
    var flpPending by mutableStateOf<Flp.Project?>(null); private set
    var flpPendingName by mutableStateOf("")
    fun cancelFlpImport() { flpPending = null }
    fun pickFlp(uri: android.net.Uri) {
        Thread {
            val cr = getApplication<Application>().contentResolver
            val name = cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "project.flp"
            val result = try {
                val bytes = cr.openInputStream(uri)?.use { inp ->
                    val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(65536); var total = 0
                    while (total <= Flp.MAX_BYTES) { val n = inp.read(buf, 0, minOf(buf.size, Flp.MAX_BYTES + 1 - total)); if (n < 0) break; out.write(buf, 0, n); total += n }
                    out.toByteArray()
                } ?: error("cannot read the file"); Result.success(Flp.read(bytes))
            } catch (ex: Throwable) { Result.failure(ex) }
            viewModelScope.launch { result.onSuccess { flpPending = it; flpPendingName = name.removeSuffix(".flp") }.onFailure { message = "Could not import the FL Studio project: ${it.message}" } }
        }.start()
    }
    /**
     * Brings the pending FL Studio project into this one: a Zedok Hybrid instrument track for every channel that has notes (named like the channel; the instrument itself is not carried over), its patterns with their notes
     * and the playlist's pattern blocks. [useTempo] also replaces the tempo, the time signature changes and the markers. Audio clips and automation of the playlist are not imported. Clears the undo history.
     */
    fun applyFlpImport(useTempo: Boolean) {
        val pr = flpPending ?: return; flpPending = null
        clearHistory()
        val warn = ArrayList<String>(pr.warnings); val ppq = pr.ppq.toDouble(); val arr = pr.arrangement
        if (useTempo) {
            tempoChanges.clear(); sigChanges.clear(); markers.clear()
            val old = bpm; bpm = pr.bpm.toFloat().coerceIn(30f, 300f); rebuildTempo(true); if (old == bpm) e.setTempo(bpm.toDouble())
            if (pr.num != 4 || pr.den != 4) warn.add("the project starts in ${pr.num}/${pr.den}: the first bar stays 4/4 here")
            val sg = java.util.TreeMap<Int, Pair<Int, Int>>()
            for (m in arr?.markers.orEmpty()) {
                val beat = (Math.round(m.tick / ppq * 4.0) / 4.0).toFloat()
                if (m.isSignature) { val sig = m.sig ?: continue; val b = Math.round(m.tick / ppq).toInt(); if (b > 0) sg[b] = sig.first.coerceIn(1, 32) to sig.second else warn.add("a time signature at the very start (${sig.first}/${sig.second}) is not applied") }
                else markers.add(MarkerM(beat, m.name.ifBlank { "Marker" }.take(40)))
            }
            for ((b, v) in sg) sigChanges.add(SigPoint(b.toFloat(), v.first, v.second))
        }
        val hybrid = nativePlugins().firstOrNull { it.path == PluginHost.NATIVE_PREFIX + "hybrid" }
        val chanByIdx = pr.channels.associateBy { it.index }
        val used = pr.patterns.flatMap { p -> p.notes.map { it.channel } }.toSortedSet()
        val trackOf = LinkedHashMap<Int, TrackM>()
        for (idx in used) {
            val info = hybrid ?: break
            val before = tracks.size; addInstrument(info); if (tracks.size == before) { warn.add("track limit reached: some channels were not imported"); break }
            val t = tracks.last(); renameTrack(t, (chanByIdx[idx]?.name ?: "Channel ${idx + 1}").ifBlank { "Channel ${idx + 1}" }.take(40)); trackOf[idx] = t
        }
        val skipped = pr.channels.filter { it.index !in trackOf && it.type != 5 && it.sample == null && it.index in used }.size
        if (skipped > 0) warn.add("$skipped channel(s) could not be imported")
        fun note(n: Flp.RNote): NoteM = NoteM(n.key.coerceIn(0, 127), (n.start / ppq).toFloat(), (maxOf(1L, n.length) / ppq).toFloat(), n.velocity.coerceIn(1, 127),
            pan = ((n.pan - 64) * 127.0 / 63).roundToInt().coerceIn(-127, 127), cutoff = (n.modX - 128).coerceIn(-127, 127), res = (n.modY - 128).coerceIn(-127, 127),
            fine = ((n.fine - 120) * 127.0 / 120).roundToInt().coerceIn(-127, 127), release = ((n.release - 64) * 127.0 / 63).roundToInt().coerceIn(-127, 127), slide = n.slide)
        val made = LinkedHashMap<Int, PatternM>()
        val items = arr?.items.orEmpty()
        for (fp in pr.patterns) {
            val has = fp.notes.any { it.channel in trackOf }
            if (!has && items.none { it.pattern == fp.id }) continue
            val pm = PatternM(++patternCounter, fp.name.ifBlank { "Pattern ${fp.id}" }.take(40), androidx.compose.ui.graphics.Color(0xFF000000.toInt() or fp.color)); patterns.add(pm)
            for ((idx, t) in trackOf) { val ns = fp.notes.filter { it.channel == idx }.map(::note); if (ns.isNotEmpty()) pm.stored[t.id] = ns }
            made[fp.id] = pm
        }
        // the playlist: the pattern blocks, rows packed under the ones that exist; without a playlist the patterns that have notes are laid end to end
        val baseRow = (playlist.maxOfOrNull { it.row } ?: -1) + 1
        val blocks = items.filter { it.pattern != null && made.containsKey(it.pattern) }
        var placed = 0
        if (blocks.isNotEmpty()) {
            val rowMap = blocks.map { it.row }.distinct().sorted().withIndex().associate { it.value to it.index }
            for (b in blocks.sortedBy { it.start }) { playlist.add(PatternClipM(made.getValue(b.pattern!!), (b.start / ppq).toFloat(), (maxOf(1L, b.length) / ppq).toFloat(), baseRow + rowMap.getValue(b.row))); placed++ }
        } else {
            var at = 0f
            for (pm in made.values) { if (pm.stored.isEmpty()) continue; playlist.add(PatternClipM(pm, at, null, baseRow)); at += patternLength(pm); placed++ }
        }
        val audioClips = items.count { it.channel != null }
        if (audioClips > 0) warn.add("$audioClips audio or automation clip(s) of the playlist are not imported")
        syncAllNotes(); dirty = true
        val total = made.values.sumOf { p -> p.stored.values.sumOf { it.size } }
        message = "FL Studio project imported: ${trackOf.size} track${if (trackOf.size != 1) "s" else ""}, ${made.size} pattern${if (made.size != 1) "s" else ""}, $total notes, $placed playlist block${if (placed != 1) "s" else ""}" + (if (useTempo) ", tempo and time signatures" else "") + (if (warn.isNotEmpty()) ". " + warn.joinToString("; ") else ".")
    }

    // ---------- project zip ----------
    /** Saves the project and writes it as one zip (project file, Samples, Presets, Kits, Banks) in its Exports folder, to carry it to a PC or another phone. */
    fun exportProjectZip() {
        val s = store ?: run { message = "No workspace folder."; return }
        if (projectBusy || exporting) return
        if (formatLocked) { message = "This project comes from a newer version of ZedokMusic: it is not saved, so it cannot be zipped."; return }
        save(); val name = projectName; val dir = s.dir(name); val exp = s.exports(name); exp.mkdirs()
        var out = File(exp, "$name.zip"); var n = 2; while (out.exists()) out = File(exp, "$name ($n).zip").also { n++ }
        message = "Zipping the project…"
        Thread {
            val msg = try { val r = out.outputStream().use { ProjectZip.write(name, dir, it) }; "Project zip saved: ${out.name} (${r.files} files, %.1f MB) in the project's Exports folder.".format(out.length() / 1048576.0) }
            catch (t: Throwable) { out.delete(); "Could not zip the project: ${t.message}" }
            viewModelScope.launch { message = msg }
        }.start()
    }
    /** Reads a project zip the user picked into a new project (renamed if the name is taken) and opens it. */
    fun importProjectZip(uri: android.net.Uri) {
        val s = store ?: run { message = "No workspace folder."; return }
        if (projectBusy) return
        message = "Importing the project…"
        Thread {
            val cr = getApplication<Application>().contentResolver
            val result = try { cr.openInputStream(uri)?.use { Result.success(ProjectZip.read(it, s.root, { n -> s.uniqueName(n) })) } ?: Result.failure(IllegalStateException("cannot read the file")) } catch (t: Throwable) { Result.failure(t) }
            viewModelScope.launch {
                result.onSuccess { r -> openProject(r.name); message = "Project imported as \"${r.name}\" (${r.files} files, %.1f MB) and opened.".format(r.bytes / 1048576.0) }
                    .onFailure { message = "Could not import the project: ${it.message}" }
            }
        }.start()
    }

    // ---------- MIDI files ----------
    /** Writes the arranged song (the playlist's notes, every instrument track) as a Standard MIDI File in the project's Exports folder: tempo map, time signatures, markers, one named track per instrument. */
    fun exportMidi(name: String, into: File? = null, quiet: Boolean = false): File? {
        val dir = into ?: projectExportsDir() ?: run { message = "No workspace folder."; return null }
        val ppq = 960
        fun tk(beat: Float) = Math.round(beat.toDouble() * ppq)
        val trs = ArrayList<Smf.Track>(); var next = 0
        for (t in tracks) {
            if (t.kind != TrackKind.Instrument) continue
            val notes = ArrayList<NoteM>(); for (c in playlist) notes += PatternMath.place(notesOf(c.pattern, t), patternLength(c.pattern), c.start, clipLength(c))
            if (notes.isEmpty()) continue
            val drums = nativeId(t) == "drums"; val ch = if (drums) 9 else { if (next == 9) next++; (next++ % 16).let { if (it == 9) 10 else it } }
            trs.add(Smf.Track(t.name, ch, notes.sortedBy { it.start }.map { n -> Smf.Note(ch, n.pitch, n.velocity, tk(n.start), maxOf(tk(n.start + n.length), tk(n.start) + 1)) }))
        }
        if (trs.isEmpty()) { if (!quiet) message = "Nothing to export: no instrument track has notes."; return null }
        val tempos = ArrayList<Smf.Tempo>(); tempos.add(Smf.Tempo(0, Math.round(60_000_000.0 / DEFAULT_BPM_FOR(bpm)).toInt())); for (p in tempoChanges.sortedBy { it.beat }) tempos.add(Smf.Tempo(tk(p.beat), Math.round(60_000_000.0 / p.bpm).toInt()))
        val sigs = ArrayList<Smf.Sig>(); sigs.add(Smf.Sig(0, 4, 4)); for (p in sigChanges.sortedBy { it.beat }) sigs.add(Smf.Sig(tk(p.beat), p.num, p.den))
        val song = Smf.Song(ppq, trs, tempos, sigs, markers.sortedBy { it.beat }.map { Smf.Marker(tk(it.beat), it.name) }, emptyList())
        val base = name.trim().ifEmpty { projectName }.replace(Regex("[^A-Za-z0-9 _.-]"), "_")
        dir.mkdirs(); var f = File(dir, "$base.mid"); var n = 2; while (f.exists()) f = File(dir, "$base ($n).mid").also { n++ }
        return try { f.writeBytes(Smf.write(song)); if (!quiet) message = "MIDI file saved: ${f.name} (${trs.size} track${if (trs.size > 1) "s" else ""}, ${trs.sumOf { it.notes.size }} notes) in the Exports folder."; f }
        catch (ex: Exception) { message = "Could not save the MIDI file: ${ex.message}"; null }
    }

    /**
     * "Export for FL Studio": a folder Exports/<name>_FL with one 24-bit WAV per track (all from the very start, all the same length, so they line up when dropped at bar 1 in FL Studio),
     * the arrangement as a .mid file and a README.txt with the tempo, the time signatures, the markers and where each track came from.
     */
    fun exportForFl(name: String, pcFolder: String = "", withAudio: Boolean = true) {
        val root = projectExportsDir() ?: run { message = "No workspace folder."; return }
        if (exporting) return
        val base = name.trim().ifEmpty { projectName }.replace(Regex("[^A-Za-z0-9 _.-]"), "_")
        var dir = File(root, base + "_FL"); var n = 2; while (dir.exists()) dir = File(root, base + "_FL ($n)").also { n++ }
        if (!dir.mkdirs()) { message = "Could not create the folder ${dir.name}."; return }
        val rows = tracks.map { t -> Triple(t, notesOnTimeline(t).isNotEmpty() || t.clips.isNotEmpty(), nativeId(t)) }
        val stems = HashMap<Int, File>()
        fun finish() {
            val mid = exportMidi(base, dir, quiet = true)
            // the FL Studio project
            var flpNote = ""
            val flp = try { buildFlp(stems, pcFolder).let { (song, warnings) -> val f = File(dir, "$base.flp"); f.writeBytes(Flp.write(song)); flpNote = warnings.joinToString("\n"); f } } catch (t: Throwable) { flpNote = "The FL Studio project could not be written: ${t.message}"; null }
            // the bar a beat falls in, with the time signature changes taken into account (so a change at beat 4 in 4/4 is "bar 2")
            fun barOf(beat: Float): Double {
                val starts = TimeSig.barStarts(sigChanges.toList(), beat + 1f).lastOrNull { it.first <= beat + 1e-3f } ?: (0f to 1)
                val (num, den) = TimeSig.at(sigChanges.toList(), beat)
                return starts.second + (beat - starts.first) / (num * 4.0 / den)
            }
            val sb = StringBuilder()
            sb.append("$projectName: export for FL Studio, made by ZedokMusic ${runCatching { getApplication<Application>().packageManager.getPackageInfo(getApplication<Application>().packageName, 0).versionName }.getOrNull() ?: ""}\n\n")
            sb.append("HOW TO USE IT IN FL STUDIO\n")
            if (flp != null) {
                sb.append("1. Open ${flp.name} in FL Studio. It has the tempo, the patterns with their notes, the playlist, the markers" + (if (stems.isNotEmpty()) ", and the audio tracks as clips" else "") + ". Each instrument track is an empty Sampler channel with the name of the track: load your own instrument into it (right-click the channel > Replace, or drop a plugin on it).\n")
                if (stems.isNotEmpty()) sb.append("   The audio clips point to the .wav files of this folder${if (pcFolder.isBlank()) " by file name: keep the .flp and the .wav files together in one folder, and if FL Studio asks for a missing sample, point it to this folder" else " in $pcFolder"}.\n")
                sb.append("   This file was written without FL Studio at hand: if FL Studio refuses it or shows something wrong, tell the author what it says (the .mid and the .wav files below do not depend on it).\n")
            }
            if (stems.isNotEmpty() || !withAudio) sb.append("2. The .wav files are every track as it sounds here, effects of the track included, all from the very beginning and the same length: drag them onto the Playlist at bar 1 and they line up.\n")
            if (mid != null) sb.append("3. The notes also come as ${mid.name} (drag it into FL Studio, or File > Import > MIDI file), one channel per instrument track.\n")
            sb.append("\nTEMPO AND TIME\n")
            sb.append("Start tempo: %.2f BPM\n".format(bpm))
            for (p in tempoChanges.sortedBy { it.beat }) sb.append("  tempo change at beat %.2f (bar %.2f): %.2f BPM (not in the .flp: draw it with a tempo automation clip)\n".format(p.beat, barOf(p.beat), p.bpm))
            sb.append("Time signature at the start: 4/4\n")
            for (p in sigChanges.sortedBy { it.beat }) sb.append("  time signature change at beat %.2f (bar %.2f): %d/%d\n".format(p.beat, barOf(p.beat), p.num, p.den))
            if (markers.isNotEmpty()) { sb.append("\nMARKERS\n"); for (m in markers.sortedBy { it.beat }) sb.append("  bar %.2f  %s\n".format(barOf(m.beat), m.name)) }
            sb.append("\nTRACKS\n")
            for ((t, has, nid) in rows) if (has) sb.append("  ${t.name}: ${if (t.kind == TrackKind.Audio) "audio track" else "instrument " + (nid?.let { "Zedok $it" } ?: t.pluginPath?.substringAfterLast('/') ?: "none")}${if (t.mute) " (muted in the project)" else ""}\n")
            if (flpNote.isNotBlank()) sb.append("\nNOTES ON THE FL STUDIO PROJECT\n").append(flpNote).append("\n")
            sb.append("\nWHAT IS NOT IN THIS FOLDER\n")
            sb.append("Plugins, presets and their settings, the mixer, automation and effects cannot be carried over to FL Studio: the .wav files are the sound as it played here. The master effects are not applied to the separate tracks.\n")
            try { File(dir, "README.txt").writeText(sb.toString()) } catch (_: Exception) { }
            val wavs = dir.listFiles()?.count { it.extension == "wav" } ?: 0
            message = "Exported for FL Studio: folder ${dir.name} (${if (flp != null) "project, " else ""}$wavs audio files, MIDI, README) in the Exports folder."
        }
        if (withAudio) exportAudio(0, 1, base, true, dir, whenDone = { ok -> if (ok) finish() }, stemOut = stems) else finish()
    }

    /**
     * The FL Studio project for [exportForFl]: one channel per instrument track that has notes, one audio clip channel per audio track with a rendered stem in [stems], every pattern with its notes,
     * the playlist, the markers and the time signature changes. Returns the song and the things that did not fit, for the README.
     */
    private fun buildFlp(stems: Map<Int, File>, pcFolder: String): Pair<Flp.Song, List<String>> {
        val warnings = ArrayList<String>()
        fun rgb(c: androidx.compose.ui.graphics.Color) = c.toArgb() and 0xFFFFFF
        val instr = tracks.filter { t -> t.kind == TrackKind.Instrument && (patterns.any { notesOf(it, t).isNotEmpty() }) }
        val chans = ArrayList<Flp.Chan>(); val chanOf = HashMap<Int, Int>()
        for (t in instr) { chanOf[t.id] = chans.size; chans.add(Flp.Chan(t.name, rgb(t.color))) }
        val audio = tracks.filter { it.kind == TrackKind.Audio && stems.containsKey(it.id) && !it.mute && it.clips.isNotEmpty() }
        val audioChan = HashMap<Int, Int>()
        val folder = pcFolder.trim().replace('/', '\\').trimEnd('\\')
        for (t in audio) { audioChan[t.id] = chans.size; val fn = stems.getValue(t.id).name; chans.add(Flp.Chan(t.name, rgb(t.color), if (folder.isEmpty()) fn else "$folder\\$fn")) }
        for (t in tracks) if (t.kind == TrackKind.Audio && t.mute && t.clips.isNotEmpty()) warnings.add("Audio track \"${t.name}\" is muted in the project: it is not in the .flp (its .wav is in the folder).")
        // every time that goes into the file, in beats, to choose the timebase
        val beats = ArrayList<Double>()
        val songLen = songBeats()
        val pats = patterns.mapIndexed { k, p ->
            val notes = ArrayList<Flp.Note>()
            for (t in instr) for (n in notesOf(p, t)) { beats.add(n.start.toDouble()); beats.add(n.length.toDouble()) }
            Triple(k + 1, p, notes)
        }
        for (c in playlist) { beats.add(c.start.toDouble()); beats.add(clipLength(c).toDouble()) }
        for (m in markers) beats.add(m.beat.toDouble()); for (g in sigChanges) beats.add(g.beat.toDouble())
        val ppq = Flp.choosePpq(beats)
        fun tk(b: Float) = Math.round(b.toDouble() * ppq)
        fun pan(v: Int) = (64 + v * 63.0 / 127).roundToInt().coerceIn(0, 127)
        fun mod(v: Int) = (128 + v * 127.0 / 127).roundToInt().coerceIn(0, 255)
        val flpPatterns = pats.map { (id, p, notes) ->
            for (t in instr) for (n in notesOf(p, t)) notes.add(Flp.Note(chanOf.getValue(t.id), n.pitch, tk(n.start), maxOf(1L, tk(n.length)), n.velocity.coerceIn(1, 127), pan(n.pan), mod(n.cutoff), mod(n.res),
                (120 + n.fine * 120.0 / 127).roundToInt().coerceIn(0, 240), (64 + n.release * 63.0 / 127).roundToInt().coerceIn(0, 127), n.slide))
            val auto = PatternMath.length(instr.flatMap { notesOf(p, it) }, null)
            if (p.fixedLength != null && Math.abs(p.fixedLength!! - auto) > 1e-3f) warnings.add("Pattern \"${p.name}\" has a fixed length of ${p.fixedLength} beats; FL Studio sizes a pattern from its notes (${auto} beats), so it repeats differently when its playlist block is longer.")
            Flp.Pattern(id, p.name, rgb(p.color), notes)
        }
        val idOf = pats.associate { it.second to it.first }
        val items = ArrayList<Flp.Item>()
        for (c in playlist) items.add(Flp.Item(idOf.getValue(c.pattern), null, tk(c.start), maxOf(1L, tk(clipLength(c))), c.row.coerceIn(0, Flp.MAX_TRACKS - 1)))
        var row = (playlist.maxOfOrNull { it.row } ?: -1) + 1
        for (t in audio) { items.add(Flp.Item(null, audioChan.getValue(t.id), 0, maxOf(1L, tk(songLen)), row.coerceAtMost(Flp.MAX_TRACKS - 1))); row++ }
        val marks = markers.map { Flp.Marker(tk(it.beat), it.name) } + sigChanges.map { Flp.Marker(tk(it.beat), "${it.num}/${it.den}", it.num to it.den) }
        if (tempoChanges.isNotEmpty()) warnings.add("The tempo changes are not in the .flp (only the start tempo is).")
        if (ppq != 96) warnings.add("Some notes sit between the 1/96 beat grid: the project uses the finer 960 ticks per beat timebase (Options > Project general settings > Timebase in FL Studio).")
        return Flp.Song(projectName, bpm.toDouble(), 4, 4, ppq, chans, flpPatterns, items, marks) to warnings
    }
    private fun DEFAULT_BPM_FOR(b: Float) = b.toDouble().coerceIn(30.0, 300.0)

    /** A MIDI file read and waiting for the user's choices (see [applyMidiImport]). */
    var midiPending by mutableStateOf<Smf.Song?>(null); private set
    var midiPendingName by mutableStateOf("")
    fun cancelMidiImport() { midiPending = null }
    /** Reads the picked file (off the main thread); the import dialog opens when it is ready. */
    fun pickMidi(uri: android.net.Uri) {
        Thread {
            val cr = getApplication<Application>().contentResolver
            val name = cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "song.mid"
            val result = try { val bytes = cr.openInputStream(uri)?.use { inp ->
                    // read at most one byte more than the limit (InputStream.readNBytes does not exist on older Android versions)
                    val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(65536); var total = 0
                    while (total <= Smf.MAX_BYTES) { val n = inp.read(buf, 0, minOf(buf.size, Smf.MAX_BYTES + 1 - total)); if (n < 0) break; out.write(buf, 0, n); total += n }
                    out.toByteArray()
                } ?: error("cannot read the file"); Result.success(Smf.read(bytes)) } catch (ex: Throwable) { Result.failure(ex) }
            viewModelScope.launch { result.onSuccess { midiPending = it; midiPendingName = name.removeSuffix(".mid").removeSuffix(".midi") }.onFailure { message = "Could not import the MIDI file: ${it.message}" } }
        }.start()
    }
    /**
     * Brings the pending MIDI file into the project: one instrument track per MIDI track (channel 10 becomes Zedok Drums, the rest Zedok Hybrid), all their notes in a new pattern placed at the start of the playlist.
     * [useTempo] also replaces the tempo map and time signatures by the file's and adds its markers. [quantize] snaps starts and lengths to that many beats (0 = leave them as they are).
     * It clears the undo history (adding tracks cannot be undone yet).
     */
    fun applyMidiImport(useTempo: Boolean, quantize: Float) {
        val s = midiPending ?: return; midiPending = null
        val ppq = s.ppq.toDouble(); clearHistory()
        fun q(b: Double) = if (quantize > 0f) Math.round(b / quantize) * quantize.toDouble() else b
        val warn = ArrayList<String>(s.warnings)
        if (useTempo) {
            tempoChanges.clear(); sigChanges.clear()
            val first = s.tempos.firstOrNull { it.tick == 0L }?.bpm ?: s.tempos.firstOrNull()?.bpm ?: 120.0
            val old = bpm; bpm = first.toFloat().coerceIn(30f, 300f)
            val seen = HashMap<Float, Float>(); for (t in s.tempos) { if (t.tick <= 0L) continue; val b = (Math.round(t.tick / ppq * 4.0) / 4.0).toFloat(); if (b > 0f) seen[b] = t.bpm.toFloat().coerceIn(30f, 300f) }
            for ((b, v) in seen.toSortedMap()) tempoChanges.add(TempoPoint(b, v))
            rebuildTempo(true); if (old == bpm) e.setTempo(bpm.toDouble())
            val sg = HashMap<Int, Pair<Int, Int>>(); for (x in s.sigs) { val b = Math.round(x.tick / ppq).toInt(); if (b > 0) sg[b] = x.num.coerceIn(1, 32) to x.den else if (x.num != 4 || x.den != 4) warn.add("the file starts in ${x.num}/${x.den}: the project's first bar stays 4/4") }
            for ((b, v) in sg.toSortedMap()) sigChanges.add(SigPoint(b.toFloat(), v.first, v.second))
            for (m in s.markers) markers.add(MarkerM((Math.round(m.tick / ppq * 4.0) / 4.0).toFloat(), m.text.ifBlank { "Marker" }.take(40)))
        }
        val hybrid = nativePlugins().firstOrNull { it.path == PluginHost.NATIVE_PREFIX + "hybrid" }; val drumsInfo = nativePlugins().firstOrNull { it.path == PluginHost.NATIVE_PREFIX + "drums" }
        val made = ArrayList<Pair<TrackM, List<NoteM>>>()
        for (tr in s.tracks) {
            val info = (if (tr.channel == 9) drumsInfo ?: hybrid else hybrid) ?: break
            val before = tracks.size; addInstrument(info); if (tracks.size == before) { warn.add("track limit reached: some tracks were not imported"); break }
            val t = tracks.last(); renameTrack(t, if (tr.channel == 9 && !tr.name.contains("rum", true)) "${tr.name} (drums)" else tr.name)
            val notes = tr.notes.map { n -> val st = q(n.startTick / ppq); val len = maxOf((n.endTick - n.startTick) / ppq, if (quantize > 0f) quantize.toDouble() else 1.0 / 64); NoteM(n.key, st.toFloat(), (if (quantize > 0f) maxOf(q(len), quantize.toDouble()) else len).toFloat(), n.velocity.coerceIn(1, 127)) }
            made.add(t to notes)
        }
        if (made.isNotEmpty()) {
            val p = newPattern(); p.name = midiPendingName.ifBlank { "MIDI import" }.take(40)
            for ((t, notes) in made) { t.notes.addAll(notes); syncNotes(t) }
            val row = ((playlist.maxOfOrNull { it.row } ?: -1) + 1).coerceAtMost(5)
            addPatternClip(p, 0f, row)
            clearHistory()
        }
        dirty = true
        val total = made.sumOf { it.second.size }
        message = "MIDI imported: ${made.size} track${if (made.size != 1) "s" else ""}, $total notes" + (if (useTempo) ", tempo and time signatures from the file" else "") + (if (warn.isNotEmpty()) ". " + warn.joinToString("; ") else ".")
    }

    var exporting by mutableStateOf(false); private set
    // ---------- mastering: measure the whole mix and set the master volume to a target loudness ----------
    var measured by mutableStateOf<MixMeasure?>(null); private set
    var measuring by mutableStateOf(false); private set
    var masterNote by mutableStateOf(""); private set
    /** Renders the whole mix (master effects and volume included) to a scratch file and reads its integrated loudness and true peak. */
    fun measureMix() {
        if (measuring || exporting) return
        val to = fr(songBeats()) + 2 * 48000L
        if (to <= 0 || tracks.all { notesOnTimeline(it).isEmpty() && it.clips.isEmpty() }) { masterNote = "Nothing to measure: add notes or clips first."; return }
        e.pause(); playing = false; measuring = true; masterNote = ""
        val f = File(getApplication<Application>().cacheDir, "measure_tmp.wav")
        Thread {
            var m: MixMeasure? = null; var note = ""
            try {
                if (e.renderEncoded(f.absolutePath, 0L, to, 2, 0, 2, -14f, 0)) {
                    val i = e.exportInfo()
                    if (i.size >= 6 && i[0] != 0f) m = MixMeasure(i[2], i[4] - i[1]) else note = "The mix is silent or too short to measure."
                } else note = "Measuring failed."
            } catch (ex: Throwable) { note = "Measuring failed: ${ex.message}" }
            f.delete()
            main.post { measured = m; measuring = false; masterNote = note }
        }.start()
    }
    /** Moves the master volume so that the mix measured by [measureMix] reaches [target] LUFS (as far as the true-peak ceiling allows). */
    fun matchMasterTo(target: Float) {
        val m = measured ?: return
        val p = Mastering.plan(m, target, masterGain)
        setMaster(p.newMaster)
        measured = MixMeasure(p.lufsAfter, p.peakAfter)
        masterNote = "Master volume %+.1f dB: now about %.1f LUFS, true peak %.1f dBTP.".format(p.gainDb, p.lufsAfter, p.peakAfter) +
            if (p.reached) "" else " The peaks stop it short of %.0f LUFS (true peak must stay under -1 dBTP): tame them with a limiter on the master (preset Streaming Ready).".format(target)
    }
    /**
     * Renders to Exports/. [range] 0 = whole project (+2 s tail), 1 = loop region. [format] 0 = WAV 16-bit, 1 = WAV 24-bit, 2 = WAV float,
     * 3 = AAC (.m4a, 256 kbps), 4/5 = FLAC 16/24-bit, 6/7 = MP3 320/192 kbps. [stems]: one file per track instead of the mix.
     */
    fun exportAudio(range: Int, format: Int, name: String, stems: Boolean, into: File? = null, whenDone: ((Boolean) -> Unit)? = null, level: Int = 0, dither: Int = 0, stemOut: MutableMap<Int, File>? = null) {
        val dir = into ?: projectExportsDir() ?: run { message = "No workspace folder."; return }
        if (exporting) return
        val to = if (range == 1) fr(loopBars * 4f)
            else fr(songBeats()) + 2 * 48000L
        if (to <= 0 || tracks.all { notesOnTimeline(it).isEmpty() && it.clips.isEmpty() }) { message = "Nothing to export: add notes or clips first."; return }
        e.pause(); playing = false
        dir.mkdirs()
        val base = name.trim().ifEmpty { "Mix" }.replace(Regex("[^A-Za-z0-9 _.-]"), "_")
        val ext = when (format) { 3 -> "m4a"; 4, 5 -> "flac"; 6, 7 -> "mp3"; else -> "wav" }
        val taken = HashSet<String>()   // names already given in this export: two tracks with the same name must not overwrite each other
        fun unique(stem: String): File { var f = File(dir, "$stem.$ext"); var n = 2; while (f.exists() || f.name in taken) f = File(dir, "$stem (${n++}).$ext"); taken.add(f.name); return f }
        val jobs: List<Pair<File, Int>> = if (stems) tracks.filter { notesOnTimeline(it).isNotEmpty() || it.clips.isNotEmpty() }
            .map { unique("$base - " + it.name.replace(Regex("[^A-Za-z0-9 _.-]"), "_")) to it.id } else listOf(unique(base) to 0)
        if (jobs.isEmpty()) { message = "No track has anything to export."; return }
        if (stems) for ((f, id) in jobs) stemOut?.put(id, f)
        exporting = true; message = null
        var levelNote = ""
        Thread {
            var done = 0; var err: String? = null; var bytes = 0L
            for ((out, track) in jobs) {
                try {
                    val wav = if (format == 3) File(getApplication<Application>().cacheDir, "export_tmp.wav") else out
                    val wavFmt = if (format == 3) 0 else format
                    // track 0 = the full mix; the level options apply to it only (stems keep their balance)
                    val norm = if (track == 0) ExportLevels.norm(level) else 0
                    val ok = e.renderEncoded(wav.absolutePath, 0L, to, wavFmt, track, norm, ExportLevels.target(level), dither)
                    if (ok && track == 0 && norm != 0) levelNote = ExportLevels.describe(e.exportInfo(), norm, ExportLevels.target(level))
                    if (!ok) { err = "Render failed."; break }
                    if (format == 3) { err = AacEncoder.encode(wav, out); wav.delete(); if (err != null) break }
                    done++; bytes += out.length()
                } catch (ex: Throwable) { err = "Export failed: ${ex.message}"; break }
            }
            exporting = false
            if (whenDone != null) { whenDone(err == null); if (err != null) message = err; return@Thread }
            message = if (err == null) (if (done == 1) "Exported ${jobs[0].first.name}" else "Exported $done files") + " (%.1f MB) to Exports".format(bytes / 1048576.0) + levelNote else err
        }.start()
    }

    /** Files in the workspace's Exports folder, newest first. */
    private val audioExt = setOf("wav", "flac", "mp3", "m4a")
    /** This project's rendered files, then those left in the old shared Exports folder; newest first within each. */
    fun exportedFiles(): List<File> {
        fun list(d: File?) = d?.listFiles { f -> f.isFile && f.extension.lowercase() in audioExt }?.sortedByDescending { it.lastModified() } ?: emptyList()
        return list(projectExportsDir()) + list(workspace?.let { File(it, "Exports") })
    }
    fun isSharedExport(f: File) = workspace != null && f.parentFile?.canonicalPath == File(workspace, "Exports").canonicalPath

    // ---------- persistence ----------
    /** Writes the project when something changed, including the zoom and scroll positions (called when the app leaves the screen). */
    fun flush() { if (!projectBusy && !formatLocked && (dirty || viewDirty) && AppSettings.autosave.on && !recording) { save(); dirty = false } }

    /** The File → Save command: says so when the project cannot be saved (written by a newer app). */
    fun saveByHand() { if (formatLocked) message = "This project comes from a newer version of ZedokMusic: it is not saved, so the newer file stays intact." else { save(); message = "Project saved" } }

    fun save() {
        val f = projectFile ?: return
        if (formatLocked) return
        viewDirty = false
        store?.backup(projectName)
        store?.create(projectName)
        write(f)
        sweepProcessed()
    }

    /** Deletes processed renders that no clip uses any more (kept for a minute in case one is still being loaded). */
    private fun sweepProcessed() {
        val dir = processedDir() ?: return
        if (tracks.any { t -> t.clips.any { it.busy } }) return
        val used = tracks.flatMap { t -> t.clips.map { File(it.path).absolutePath } }.toSet()
        val now = System.currentTimeMillis()
        dir.listFiles()?.forEach { f -> if (f.isFile && f.absolutePath !in used && now - f.lastModified() > 60_000) f.delete() }
    }

    /** Writes the project to [f]; [mapPath] rewrites sample paths (used when the project moves to another folder). */
    private fun write(f: File, mapPath: (String) -> String = { it }) {
        val root = JSONObject().put("version", ProjectFormat.CURRENT).put("bpm", bpm.toDouble()).put("master", masterGain.toDouble()).put("masterStereo", masterStereo.toDouble()).put("loopBars", loopBars).put("loop", loop).also { o -> if (scaleSnap) o.put("scaleSnap", true) }.put("autoCrossfade", autoCrossfade).put("scale", JSONObject().put("root", scaleRoot).put("type", scaleType))
            .put("view", JSONObject().put("ppb", ppb.toDouble()).put("ax", arrangeX).put("ay", arrangeY).put("rx", rollX).put("ry", rollY))
        val arr = JSONArray()
        for (t in tracks) arr.put(JSONObject().put("name", t.name).put("kind", t.kind.name).put("gain", t.gain.toDouble()).put("pan", t.pan.toDouble()).put("stereo", t.stereo.toDouble())
            .put("mute", t.mute).put("solo", t.solo).put("plugin", t.pluginPath ?: JSONObject.NULL)
            .also { o -> t.frozenFile?.let { ff -> if (t.frozen) o.put("frozen", mapPath(ff.absolutePath)) }; if (t.output != 0) o.put("output", busPos(t.output)); if (t.sends.isNotEmpty()) o.put("sends", JSONArray().also { a -> t.sends.forEach { s -> a.put(JSONObject().put("bus", busPos(s.bus)).put("gain", s.gain.toDouble()).put("pre", s.pre)) } }) }
            .put("params", paramsJson(t)).put("lanes", lanesJson(t)).put("fx", fxJson(t.fx)).put("preset", t.presetName).put("nstate", JSONObject(t.states.toMap()))
            .put("clips", JSONArray().also { a -> t.clips.forEach { c -> a.put(JSONObject().put("path", mapPath(c.path)).put("src", mapPath(c.src)).put("start", c.start.toDouble())
                .put("gain", c.gainDb.toDouble()).put("semis", c.semis.toDouble()).put("speed", c.speed.toDouble()).put("mode", c.mode).put("srcBpm", c.srcBpm.toDouble())
                .also { o -> if (c.trimmed) o.put("offset", c.offsetFrames).put("length", c.lengthFrames); if (c.envelope.isNotEmpty()) o.put("env", JSONArray().also { ea -> c.envelope.forEach { p -> ea.put(JSONArray().put(p.frame).put(p.gain.toDouble())) } }); if (c.hasFades) o.put("fadeIn", c.fadeInMs.toDouble()).put("fadeOut", c.fadeOutMs.toDouble()).put("fadeInShape", c.fadeInShape).put("fadeOutShape", c.fadeOutShape) }) } }))
        root.put("tracks", arr).put("masterFx", fxJson(masterFx))
        if (buses.isNotEmpty()) root.put("buses", JSONArray().also { a -> buses.forEach { b -> a.put(JSONObject().put("name", b.name).put("gain", b.gain.toDouble()).put("pan", b.pan.toDouble()).put("stereo", b.stereo.toDouble()).put("mute", b.mute).put("output", busPos(b.output)).also { o -> if (b.fx.isNotEmpty()) o.put("fx", fxJson(b.fx)) }) } })
        val pats = JSONArray()
        for (pt in patterns) {
            val per = JSONObject()
            tracks.forEachIndexed { i, t -> if (t.kind == TrackKind.Instrument) { val ns = notesOf(pt, t); if (ns.isNotEmpty()) per.put(i.toString(), JSONArray().also { a -> ns.forEach { n -> a.put(noteJson(n)) } }) } }
            pats.put(JSONObject().put("id", pt.id).put("name", pt.name).put("color", TrackColors.indexOf(pt.color).coerceAtLeast(0)).also { o -> pt.fixedLength?.let { o.put("length", it.toDouble()) } }.put("tracks", per))
        }
        root.put("sigChanges", JSONArray().also { a -> sigChanges.forEach { a.put(JSONArray().put(it.beat.toDouble()).put(it.num).put(it.den)) } })
        root.put("tempoChanges", JSONArray().also { a -> tempoChanges.forEach { a.put(JSONArray().put(it.beat.toDouble()).put(it.bpm.toDouble())) } })
            .put("markers", JSONArray().also { a -> markers.forEach { a.put(JSONObject().put("beat", it.beat.toDouble()).put("name", it.name)) } })
        if (autoClips.isNotEmpty()) root.put("autoClips", autoClipsJson())
        root.put("patterns", pats).put("currentPattern", currentPattern?.id ?: 1)
            .put("playlist", JSONArray().also { a -> playlist.forEach { c -> a.put(JSONObject().put("pattern", c.pattern.id).put("start", c.start.toDouble()).put("row", c.row).also { o -> c.length?.let { o.put("length", it.toDouble()) } }) } })
        try { AtomicWrite.text(f, root.toString(1)) } catch (ex: Exception) { message = "Could not save the project: ${ex.message}" }
    }

    /** A bus as saved: its 1-based position in the bus list (engine ids change from one session to the next), 0 = the master. */
    private fun busPos(id: Int) = if (id == 0) 0 else buses.indexOfFirst { it.id == id } + 1

    /** A note as saved: [pitch, start, length, velocity] and, when it has properties, pan, cutoff, res, fine, release, slide. */
    private fun noteJson(n: NoteM) = JSONArray().put(n.pitch).put(n.start.toDouble()).put(n.length.toDouble()).put(n.velocity).also { r -> if (n.hasProps) r.put(n.pan).put(n.cutoff).put(n.res).put(n.fine).put(n.release).put(if (n.slide) 1 else 0) }
    private fun noteFrom(n: JSONArray) = NoteM(n.getInt(0), n.getDouble(1).toFloat(), n.getDouble(2).toFloat(), n.getInt(3), n.optInt(4, 0), n.optInt(5, 0), n.optInt(6, 0), n.optInt(7, 0), n.optInt(8, 0), n.optInt(9, 0) != 0)
    private fun paramsJson(t: TrackM) = JSONArray().also { a -> t.paramOverrides.forEach { (i, v) -> t.paramNames[i]?.let { nm -> a.put(JSONArray().put(nm).put(v.toDouble())) } } }
    private fun lanesJson(t: TrackM) = JSONArray().also { a -> t.lanes.filter { !it.fromClips }.forEach { l -> a.put(JSONObject().put("param", l.paramName).also { o -> l.formula?.let { f -> o.put("formula", f) } }.also { o -> l.envelope?.let { s -> o.put("envelope", JSONArray().put(tracks.indexOfFirst { x -> x.id == s.source }).put(s.attackMs.toDouble()).put(s.holdMs.toDouble()).put(s.decayMs.toDouble()).put(s.sustain.toDouble()).put(s.releaseMs.toDouble()).put(s.lo.toDouble()).put(s.hi.toDouble())) } }.also { o -> l.link?.let { s -> o.put("link", JSONArray().put(tracks.indexOfFirst { x -> x.id == s.srcTrack }).put(s.srcParam).put(s.srcName).put(s.inLo.toDouble()).put(s.inHi.toDouble()).put(s.outLo.toDouble()).put(s.outHi.toDouble()).put(s.invert).put(s.gamma.toDouble())) } }.also { o -> l.peak?.let { s -> o.put("peak", JSONArray().put(tracks.indexOfFirst { x -> x.id == s.source }).put(s.attackMs.toDouble()).put(s.releaseMs.toDouble()).put(s.lo.toDouble()).put(s.hi.toDouble()).put(s.invert).put(s.boostDb.toDouble())) } }.also { o -> l.lfo?.let { s -> o.put("lfo", JSONArray().put(s.shape).put(s.cycles.toDouble()).put(s.depth.toDouble()).put(s.center.toDouble()).put(s.phase.toDouble())) } }.put("points", JSONArray().also { pa -> l.points.forEach { p -> pa.put(JSONArray().put(p.beat.toDouble()).put(p.value.toDouble()).put(p.shape).also { q -> if (p.tension != 0f) q.put(p.tension.toDouble()) }) } })) } }
    private fun fxJson(list: List<TrackM>) = JSONArray().also { a -> list.forEach { f -> a.put(JSONObject().put("plugin", f.pluginPath).put("name", f.name).put("bypass", f.bypass).put("params", paramsJson(f)).put("lanes", lanesJson(f)).put("preset", f.presetName).put("nstate", JSONObject(f.states.toMap()))) } }
    /** Saved parameter values and automation, applied once the plugin is up (see applyPending). */
    private fun readPluginState(t: TrackM, o: JSONObject) {
        val st = HashMap<String, String>(); o.optJSONObject("nstate")?.let { s -> s.keys().forEach { k -> st[k] = s.getString(k) } }
        if (st.isNotEmpty() || o.optString("preset").isNotEmpty()) pendingStates[t.id] = o.optString("preset") to st
        o.optJSONArray("lanes")?.let { la -> pendingLanes[t.id] = (0 until la.length()).map { k -> val lo = la.getJSONObject(k); val pa = lo.getJSONArray("points")
            Lane3(lo.getString("param"), (0 until pa.length()).map { q -> pa.getJSONArray(q).let { x -> AutoPoint(x.getDouble(0).toFloat(), x.getDouble(1).toFloat(), x.optInt(2, 0).coerceIn(0, 6), x.optDouble(3, 0.0).toFloat()) } },
                lo.optJSONArray("lfo")?.let { x -> LfoSpec(x.getInt(0).coerceIn(0, 5), x.getDouble(1).toFloat(), x.getDouble(2).toFloat(), x.getDouble(3).toFloat(), x.getDouble(4).toFloat()) },
                lo.optJSONArray("peak")?.let { x -> floatArrayOf(x.getInt(0).toFloat(), x.getDouble(1).toFloat(), x.getDouble(2).toFloat(), x.getDouble(3).toFloat(), x.getDouble(4).toFloat(), if (x.optBoolean(5, true)) 1f else 0f, x.getDouble(6).toFloat()) }, lo.optJSONArray("link"), lo.optString("formula").takeIf { it.isNotEmpty() }, lo.optJSONArray("envelope")) } }
        o.optJSONArray("params")?.let { pa -> pendingParams[t.id] = (0 until pa.length()).map { k -> pa.getJSONArray(k).let { x -> x.getString(0) to x.getDouble(1).toFloat() } } }
    }
    private fun loadFx(owner: TrackM?, arr: JSONArray?, bus: BusM? = null) {
        if (arr == null) return
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val path = o.optString("plugin").takeIf { it.isNotEmpty() && (PluginHost.isNative(it) || File(it).exists()) } ?: continue
            val fx = addEffectInternal(owner, o.optString("name", File(path).nameWithoutExtension), path, bus) ?: continue
            if (o.optBoolean("bypass")) { fx.bypass = true; e.setFxBypass(fx.id, true) }
            readPluginState(fx, o)
        }
    }

    // ---------- projects (FL Studio style: File menu) ----------
    fun projects(): List<ProjectStore.Info> = store?.list() ?: emptyList()

    /** Saves, empties the workspace and makes [name] current; the project is then loaded (or created empty). */
    private fun switchProject(name: String, create: Boolean, populate: (() -> Unit)? = null) {
        if (projectBusy) return
        projectBusy = true
        if (recording) stopRecording()
        e.pause(); playing = false
        save()
        closeCurrent()
        projectName = name; prefs.edit().putString("project", name).apply()
        viewModelScope.launch {
            // Track ids are only reused after the removed tracks' plugin hosts are gone.
            if (e.trackIdsUsed() > 100) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { kotlinx.coroutines.delay(3500) }; e.resetTrackIds() }
            if (create) { store?.create(name); store?.file(name)?.let { write(it) } } else load()  // a new project exists on disk at once
            if (create && populate != null) { populate(); store?.file(name)?.let { write(it) } }
            selected = tracks.firstOrNull(); dirty = false; projectBusy = false
        }
    }
    private fun closeCurrent() {
        formatLocked = false
        resetPatterns()
        tracks.toList().forEach { removeTrack(it) }
        masterFx.toList().forEach { removeEffect(null, it) }
        buses.toList().forEach { b -> b.fx.toList().forEach { removeEffect(null, it, b) }; e.removeBus(b.id) }; buses.clear()
        pluginTarget = null; panelExpanded = false
        editorSlots.clear()
        loop = false; ppbValue = 44f; arrangeX = 0; arrangeY = 0; rollX = 0; rollY = -1; viewRevision++
        tempoChanges.clear(); markers.clear(); sigChanges.clear(); bpm = DEFAULT_BPM; rebuildTempo(false); scaleRoot = 0; scaleType = 2; scaleSnap = false; loopBars = 4; masterGain = 1f; e.setMasterGain(1f); masterStereo = 0f; e.setMasterWidth(1f); applyLoop()
        pendingLanes.clear(); pendingParams.clear(); pendingStates.clear()
        autoClips.clear(); autoPlaces.clear(); selectedAutoClip = null
        e.seek(0); playhead = 0f; selected = null; laneSelected = null; dirty = false
    }
    /** The name pre-filled when creating or saving a project (the user can type anything else). */
    fun suggestProjectName(): String = store?.nextProjectName() ?: "Project_1"
    /** Bumped for each new project: the screen then goes back to its starting layout (tab, on-screen keys, octave). */
    var newProjectRevision by mutableIntStateOf(0); private set
    /** Opens a demo project (File → Open demo…) as a new project of its own, so nothing of yours is touched. */
    fun openDemo(d: Demos.Demo) {
        val s = store ?: return
        newProjectRevision++
        switchProject(s.uniqueName("Demo - " + d.title), create = true) {
            changeBpm(d.bpm); setScale(d.root, d.scaleType)
            val infos = nativePlugins()
            for (part in d.parts) {
                val info = infos.firstOrNull { it.path == part.plugin } ?: continue
                addInstrument(info); val t = selected ?: continue
                renameTrack(t, part.name)
                part.preset?.let { pn -> nativeId(t)?.let { id -> presetLibrary.all(id).firstOrNull { it.name == pn }?.let { applyPreset(t, it) } } }
                addNotes(t, part.notes)
            }
            clearHistory()
        }
    }
    fun newProject(name: String) { val s = store ?: return; newProjectRevision++; switchProject(s.uniqueName(name), create = true) }
    fun openProject(name: String) { if (name != projectName && store?.exists(name) == true) switchProject(name, create = false) }
    /** Re-reads the current project from disk (after restoring a backup). */
    private fun reloadCurrent() {
        if (projectBusy) return
        projectBusy = true; e.pause(); playing = false; closeCurrent()
        viewModelScope.launch { load(); selected = tracks.firstOrNull(); dirty = false; projectBusy = false }
    }

    /** Pointing every clip that lives in [from] at [to] (same file name), in memory. */
    private fun repoint(from: File, to: File) {
        val fp = from.absolutePath + "/"
        tracks.forEach { t -> t.clips.forEach { c -> if (c.path.startsWith(fp)) c.path = File(to, c.path.removePrefix(fp)).absolutePath; if (c.src.startsWith(fp)) c.src = File(to, c.src.removePrefix(fp)).absolutePath } }
    }

    /** Save as: a new project folder with a copy of this project's samples and presets; it becomes the current project. */
    fun saveAs(name: String) {
        val s = store ?: return
        if (projectBusy) return
        if (formatLocked) { message = "This project was saved by a newer version of ZedokMusic and cannot be saved by this one."; return }
        val old = projectName; val n = s.uniqueName(name)
        save()
        s.create(n)
        runCatching { s.samples(old).copyRecursively(s.samples(n), overwrite = false); s.presets(old).copyRecursively(s.presets(n), overwrite = false); s.kits(old).copyRecursively(s.kits(n), overwrite = false) }
        val oldSamples = s.samples(old).absolutePath + "/"
        write(s.file(n)) { p -> if (p.startsWith(oldSamples)) File(s.samples(n), p.removePrefix(oldSamples)).absolutePath else p }
        repoint(s.samples(old), s.samples(n))
        projectName = n; prefs.edit().putString("project", n).apply(); dirty = false
        message = "Saved as \"$n\"."
    }
    /** FL Studio's "Save new version": Song -> Song_2 -> Song_3, keeping the earlier ones. */
    fun saveNewVersion() { val s = store ?: return; saveAs(s.nextVersionName(projectName)) }

    fun renameProject(name: String) {
        val s = store ?: return
        val n = s.sanitize(name)
        if (n.isEmpty() || n == projectName) return
        if (s.dir(n).exists()) { message = "A project named \"$n\" already exists."; return }
        save()
        val old = projectName
        val oldDir = s.dir(old)
        if (!oldDir.renameTo(s.dir(n))) { message = "Could not rename the project folder."; return }
        File(s.dir(n), "$old.zedok").renameTo(s.file(n))
        repoint(File(oldDir, "Samples"), s.samples(n))
        projectName = n; prefs.edit().putString("project", n).apply()
        save(); message = "Renamed to \"$n\"."
    }

    fun deleteProject(name: String) {
        val s = store ?: return
        if (name == projectName) { message = "Open another project first."; return }
        s.dir(name).deleteTree()
    }

    /** Copies every sample used by the project that lives elsewhere into its own Samples folder. Returns how many were copied. */
    fun collectSamples(): Int {
        val dir = projectSamplesDir() ?: return 0
        dir.mkdirs()
        var n = 0
        val moved = HashMap<String, String>()
        for (t in tracks) for (c in t.clips) {
            val oldPath = c.path
            fun bring(p: String): String? {
                val f = File(p)
                if (!f.exists()) return null
                if (f.absolutePath.startsWith(dir.absolutePath + "/")) return p
                moved[p]?.let { return it }
                var out = File(dir, f.name); var k = 2
                while (out.exists()) out = File(dir, f.nameWithoutExtension + " ($k)." + f.extension).also { k++ }
                return runCatching { f.copyTo(out); n++; out.absolutePath.also { moved[p] = it } }.getOrNull()
            }
            val np = bring(oldPath)
            if (np != null) c.path = np
            // the original recording follows (an unedited clip's original is the clip's own file)
            val ns = if (c.src == oldPath) np else bring(c.src)
            if (ns != null) c.src = ns
        }
        if (n > 0) { save(); samplesVersion++ }
        message = if (n > 0) "Copied $n sample(s) into this project." else "Every sample is already in this project."
        return n
    }

    fun backups(): List<File> = store?.listBackups(projectName) ?: emptyList()
    /** Replaces the project with an earlier save. The current state is kept as a backup first. */
    fun restoreBackup(f: File) {
        val dest = projectFile ?: return
        store?.backup(projectName, minGapMs = 0)
        runCatching { f.copyTo(dest, overwrite = true) }.onFailure { message = "Could not restore: ${it.message}"; return }
        reloadCurrent(); message = "Restored ${f.name}."
    }

    // ---------- presets of the built-in plugins ----------
    val presetLibrary = PresetLibrary(app, workspace)
    fun nativeId(t: TrackM): String? = t.pluginPath?.takeIf { PluginHost.isNative(it) }?.removePrefix(PluginHost.NATIVE_PREFIX)
    /**
     * Applies a preset: every parameter takes the preset's value, or returns to its default when the preset does not list it.
     * Instruments are hard-silenced first (a short fade, then every voice and effect tail is forgotten), so the previous sound can never ring on or colour the new one.
     * [preview] plays a short phrase of the new sound; only the preset browser asks for it, the arrows do not.
     */
    fun applyPreset(t: TrackM, p: Preset, preview: Boolean = false) {
        presetPreview?.cancel()
        if (isNativeInstrument(t)) { e.silence(t.id); lastPreviewAt = 0 }
        for (pm in loadParams(t)) {
            val target = p.values[pm.name] ?: pm.default
            e.setParam(t.id, pm.index, target)
            if (Math.abs(target - pm.default) > 1e-4f) t.paramOverrides[pm.index] = target else t.paramOverrides.remove(pm.index)
        }
        p.state.forEach { (k, x) -> sendPluginState(t, k, x); t.states[k] = x }
        t.presetName = p.name; t.presetKey = p.key
        paramsRevision++; dirty = true
        if (preview) previewPresetNote(t)
    }
    private fun isNativeInstrument(t: TrackM) = nativeId(t) in setOf("hybrid", "grain", "drums", "sampler", "piano")
    private var presetPreview: kotlinx.coroutines.Job? = null
    private var lastPreviewAt = 0L
    /** Stops a preview that is still playing (the preset browser was closed): the notes are released, never cut. */
    fun stopPreview() { presetPreview?.cancel(); presetPreview = null }
    /**
     * Plays a short phrase so the chosen preset can be heard (Settings -> Plugins: C4, C5 or off). One preview at a time: a new preset (or closing the browser) ends the previous one.
     * Synths and the piano play one note; Zedok Drums a kick, a snare and a hat; the sampler its own root note.
     */
    private fun previewPresetNote(t: TrackM) {
        val setting = com.zedokmusic.settings.AppSettings.presetPreviewNote.value
        val base = when (setting) { 0 -> 48; 1 -> 60; 2 -> 72; else -> return }
        val id = nativeId(t) ?: return
        val notes: List<Pair<Int, Long>>   // pitch, how long it is held (ms)
        val pitch = if (id == "sampler") (loadParams(t).firstOrNull { it.name == "Root Note" }?.let { paramValue(t, it.index) * 127f }?.toInt() ?: base) else base
        notes = when (id) {
            "drums" -> listOf(36 to 120L, 38 to 120L, 42 to 120L)
            "piano" -> listOf(pitch to 1500L)
            "grain" -> listOf(pitch to 1500L)
            else -> listOf(pitch to 900L)
        }
        if (isPlayingNotes(t)) return   // this plugin is playing the song or the user's keyboard: the preview would be mixed into it. Other plugins do not matter.
        lastPreviewAt = System.currentTimeMillis()
        presetPreview = viewModelScope.launch {
            kotlinx.coroutines.delay(140)   // the old sound fades out and the new values reach the plugin first
            var held = -1
            try {
                for ((i, n) in notes.withIndex()) {
                    if (isPlayingNotes(t)) break   // playback or a key started meanwhile: stop previewing
                    held = n.first; previewKey = t.id * 128 + n.first.coerceIn(0, 127); liveNote(t, true, n.first)
                    kotlinx.coroutines.delay(n.second)
                    liveNote(t, false, n.first); held = -1; previewKey = -1
                    if (id == "drums" && i < notes.size - 1) kotlinx.coroutines.delay(110)
                }
            } finally { if (held >= 0) liveNote(t, false, held); previewKey = -1 }
        }
    }
    /** True when the user changed the current sound: a control differs from what the selected preset (or the defaults) gives, or something was loaded into the plugin (samples, a kit, ...). */
    fun isTouched(t: TrackM): Boolean {
        val preset = nativeId(t)?.let { id -> presetLibrary.all(id).firstOrNull { it.key == t.presetKey } }
        for (pm in loadParams(t)) if (Math.abs(paramValue(t, pm.index) - (preset?.values?.get(pm.name) ?: pm.default)) > 1e-4f) return true
        return t.states.any { (k, x) -> x.isNotBlank() && x != (preset?.state?.get(k) ?: "") }
    }
    /** "Init preset": every control back to its default and everything loaded in the plugin removed (samples, kit...). Files stay in the project folder. Sent in small batches (the engine's queue is short). */
    fun initPlugin(t: TrackM) {
        // a toast: the preset browser is a full-screen dialog that would hide the snackbar
        android.widget.Toast.makeText(getApplication<Application>(), "Init preset loaded: every control is back to its default.", android.widget.Toast.LENGTH_SHORT).show()
        if (isNativeInstrument(t)) { presetPreview?.cancel(); e.silence(t.id) }
        for (k in t.states.keys.toList()) sendPluginState(t, k, "")
        t.states.clear(); t.presetName = ""; t.presetKey = ""; t.abStore[0] = null; t.abStore[1] = null; t.abSlot = 0
        val params = loadParams(t)
        viewModelScope.launch {
            var sent = 0
            for (p in params) {
                if (Math.abs(paramValue(t, p.index) - p.default) < 1e-4f) { t.paramOverrides.remove(p.index); continue }
                e.setParam(t.id, p.index, p.default); t.paramOverrides.remove(p.index)
                if (++sent % 64 == 0) kotlinx.coroutines.delay(25)
            }
            paramsRevision++; dirty = true; message = "${t.pluginName.ifBlank { t.name }} reset to Init."
        }
        paramsRevision++; dirty = true
    }
    /** The parameters that differ from their defaults, by name (what a user preset stores). */
    fun changedValues(t: TrackM): Map<String, Float> = loadParams(t).filter { Math.abs(paramValue(t, it.index) - it.default) > 1e-4f }.associate { it.name to paramValue(t, it.index) }
    /** A/B comparison: switches between two snapshots of every parameter (the first switch keeps the current sound in the other slot). */
    fun toggleAB(t: TrackM) {
        val params = loadParams(t)
        t.abStore[t.abSlot] = params.associate { it.index to paramValue(t, it.index) }
        val next = 1 - t.abSlot
        val snap = t.abStore[next] ?: t.abStore[t.abSlot]!!
        for (pm in params) { val v = snap[pm.index] ?: pm.default; e.setParam(t.id, pm.index, v); if (Math.abs(v - pm.default) > 1e-4f) t.paramOverrides[pm.index] = v else t.paramOverrides.remove(pm.index) }
        t.abSlot = next; paramsRevision++; dirty = true
    }
    /** Drum kits: the pad states hold project-relative paths ("Kits/Name/kick.wav"); the engine gets absolute ones. Loading audio takes a moment, so it runs on the kit worker. */
    internal fun sendPluginState(t: TrackM, key: String, value: String) {
        if (key.length > 3 && key.startsWith("pad") && key[3].isDigit()) {
            val dir = projectDir()?.absolutePath ?: return
            val abs = value.lines().joinToString("\n") { l -> val p = l.split(',', limit = 4); if (p.size == 4 && !p[3].startsWith("/")) "${p[0]},${p[1]},${p[2]},$dir/${p[3]}" else l }
            kits.run { e.setPluginState(t.id, key, abs) }
        } else e.setPluginState(t.id, key, value)
    }
    val kits = KitManager(this, app)
    /** The sound browser of the Tracks view is open. */
    var browserOpen by mutableStateOf(false)
    internal fun markDirty() { dirty = true }
    internal fun bumpParams() { paramsRevision++ }
    fun pluginState(t: TrackM, key: String) = e.getPluginState(t.id, key)
    fun pluginTelemetry(t: TrackM, what: Int): FloatArray = e.pluginTelemetry(t.id, what)
    fun setPluginState(t: TrackM, key: String, value: String) { e.setPluginState(t.id, key, value); t.states[key] = value; dirty = true }

    // ---------- plugin presets (per project) ----------
    private fun presetDir(t: TrackM): File? = projectPresetsDir()?.let { File(it, (t.pluginName.ifBlank { t.name }).replace(Regex("[^A-Za-z0-9 _.()+-]"), "_")) }
    fun presets(t: TrackM): List<File> = presetDir(t)?.listFiles { f -> f.isFile && f.extension == "zpreset" }?.sortedBy { it.name.lowercase() } ?: emptyList()

    /** Stores every parameter that differs from its default (the plugin's own state is not exposed to the host). */
    fun savePreset(t: TrackM, name: String): Boolean {
        val dir = presetDir(t) ?: return false
        val safe = name.trim().replace(Regex("[^A-Za-z0-9 _.()+-]"), "_").trim('.', ' ').take(60)
        if (safe.isEmpty()) { message = "Give the preset a name."; return false }
        val params = loadParams(t)
        val vals = JSONArray()
        for (p in params) { val v = paramValue(t, p.index); if (Math.abs(v - p.default) > 1e-4f) vals.put(JSONArray().put(p.index).put(v.toDouble())) }
        val o = JSONObject().put("format", 1).put("plugin", t.pluginName).put("params", params.size).put("values", vals)
        return try { dir.mkdirs(); AtomicWrite.text(File(dir, "$safe.zpreset"), o.toString()); message = "Preset \"$safe\" saved in this project."; true } catch (ex: Exception) { message = "Could not save the preset: ${ex.message}"; false }
    }
    fun deletePreset(f: File) { f.delete() }
    /** Bumped when parameters change behind the sliders' back (a preset was loaded) so the parameter list re-reads them. */
    var paramsRevision by mutableIntStateOf(0); private set
    /** Applies a preset: listed parameters get their values, all others return to their defaults. Sent in small batches (the engine's queue is short). */
    fun loadPreset(t: TrackM, f: File) {
        val o = try { JSONObject(f.readText()) } catch (ex: Exception) { message = "Could not read the preset."; return }
        val params = loadParams(t)
        if (o.optInt("params", params.size) != params.size) { message = "This preset is for a different version of the plugin."; return }
        val stored = HashMap<Int, Float>(); o.getJSONArray("values").let { a -> for (i in 0 until a.length()) a.getJSONArray(i).let { x -> stored[x.getInt(0)] = x.getDouble(1).toFloat() } }
        viewModelScope.launch {
            var sent = 0
            for (p in params) {
                val target = stored[p.index] ?: p.default
                if (Math.abs(paramValue(t, p.index) - target) < 1e-4f) continue
                e.setParam(t.id, p.index, target)
                if (Math.abs(target - p.default) > 1e-4f) t.paramOverrides[p.index] = target else t.paramOverrides.remove(p.index)
                if (++sent % 64 == 0) kotlinx.coroutines.delay(25)
            }
            paramsRevision++; dirty = true; message = "Loaded preset \"${f.nameWithoutExtension}\"."
        }
    }

    private fun loadTempo(root: JSONObject) {
        tempoChanges.clear(); markers.clear(); sigChanges.clear()
        root.optJSONArray("sigChanges")?.let { a -> for (i in 0 until a.length()) a.optJSONArray(i)?.let { sigChanges.add(SigPoint(it.getDouble(0).toFloat(), it.getInt(1), it.getInt(2))) } }
        root.optJSONArray("tempoChanges")?.let { a -> for (i in 0 until a.length()) a.optJSONArray(i)?.let { tempoChanges.add(TempoPoint(it.getDouble(0).toFloat(), it.getDouble(1).toFloat())) } }
        root.optJSONArray("markers")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { markers.add(MarkerM(it.optDouble("beat", 0.0).toFloat(), it.optString("name", "Marker"))) } }
        rebuildTempo(false)
    }

    /** Reads the patterns and the playlist; the notes of the current pattern go into the tracks' note lists, the others stay stored in their pattern. */
    private fun loadPatterns(root: JSONObject) {
        patterns.clear(); playlist.clear(); currentPattern = null
        val arr = root.optJSONArray("patterns") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i); val id = o.optInt("id", i + 1); patternCounter = maxOf(patternCounter, id)
            val p = PatternM(id, o.optString("name", "Pattern $id"), TrackColors[o.optInt("color", 0).coerceIn(0, TrackColors.size - 1)])
            if (o.has("length")) p.fixedLength = o.getDouble("length").toFloat()
            val per = o.optJSONObject("tracks")
            if (per != null) for (key in per.keys()) { val t = tracks.getOrNull(key.toIntOrNull() ?: -1) ?: continue; val na = per.getJSONArray(key); p.stored[t.id] = (0 until na.length()).map { noteFrom(na.getJSONArray(it)) } }
            patterns.add(p)
        }
        if (patterns.isEmpty()) patterns.add(PatternM(++patternCounter, "Pattern 1", TrackColors[0]))
        val cur = patterns.firstOrNull { it.id == root.optInt("currentPattern", 1) } ?: patterns.first()
        val pl = root.optJSONArray("playlist") ?: JSONArray()
        for (i in 0 until pl.length()) {
            val o = pl.getJSONObject(i); val p = patterns.firstOrNull { it.id == o.optInt("pattern") } ?: continue
            playlist.add(PatternClipM(p, o.optDouble("start", 0.0).toFloat(), if (o.has("length")) o.getDouble("length").toFloat() else null, o.optInt("row", 0)))
        }
        for (t in tracks) if (t.kind == TrackKind.Instrument) { t.notes.clear(); t.notes.addAll(cur.stored[t.id] ?: emptyList()); cur.stored.remove(t.id) }
        currentPattern = cur
        syncAllNotes()
    }

    private fun busAt(pos: Int) = if (pos in 1..buses.size) buses[pos - 1].id else 0
    private fun loadBuses(a: JSONArray?) {
        if (a == null) return
        for (i in 0 until a.length()) {
            val id = e.addBus(); if (id == 0) break
            val b = BusM(id, a.getJSONObject(i).optString("name", "Bus ${i + 1}"), TrackColors[id % TrackColors.size]); buses.add(b)
        }
        for (i in buses.indices) {
            val o = a.getJSONObject(i); val b = buses[i]
            b.gain = o.optDouble("gain", 1.0).toFloat(); b.pan = o.optDouble("pan", 0.0).toFloat(); b.stereo = o.optDouble("stereo", 0.0).toFloat(); b.mute = o.optBoolean("mute")
            e.setBusGain(b.id, b.gain); e.setBusPan(b.id, b.pan); e.setBusWidth(b.id, widthOf(b.stereo)); e.setBusMute(b.id, b.mute)
            val dest = busAt(o.optInt("output", 0)); if (dest != 0 && e.setBusOutput(b.id, dest)) b.output = dest
            loadFx(null, o.optJSONArray("fx"), b)
        }
    }
    private fun loadRouting(t: TrackM, o: JSONObject) {
        val out = busAt(o.optInt("output", 0)); if (out != 0 && e.setTrackOutput(t.id, out)) t.output = out
        val sa = o.optJSONArray("sends") ?: return
        for (k in 0 until sa.length()) { val s = sa.getJSONObject(k); val bus = busAt(s.optInt("bus", 0)); val g = s.optDouble("gain", 1.0).toFloat(); val pre = s.optBoolean("pre")
            if (bus != 0 && e.setSend(t.id, bus, g, pre)) t.sends.add(SendM(bus, g, pre)) }
    }

    private fun load() {
        formatLocked = false
        clearHistory()
        val f = projectFile ?: return
        if (!f.exists()) return
        try {
            val root = try { ProjectFormat.migrate(JSONObject(f.readText())) } catch (ex: ProjectFormat.TooNew) { formatLocked = true; message = ex.message; dirty = false; return }
            bpm = root.optDouble("bpm", 120.0).toFloat(); loadTempo(root); masterGain = root.optDouble("master", 1.0).toFloat(); e.setMasterGain(masterGain); masterStereo = root.optDouble("masterStereo", 0.0).toFloat(); e.setMasterWidth(widthOf(masterStereo))
            loopBars = root.optInt("loopBars", 4); loop = root.optBoolean("loop", false); applyLoop(); scaleSnap = root.optBoolean("scaleSnap", false)
            root.optJSONObject("scale").let { sc -> scaleRoot = sc?.optInt("root", 0)?.coerceIn(0, 11) ?: 0; scaleType = sc?.optInt("type", 0)?.coerceIn(0, Theory.SCALES.size - 1) ?: 0 }
            root.optJSONObject("view")?.let { v ->
                ppbValue = v.optDouble("ppb", 44.0).toFloat().coerceIn(ZOOM_MIN, ZOOM_MAX)
                arrangeX = v.optInt("ax"); arrangeY = v.optInt("ay"); rollX = v.optInt("rx"); rollY = v.optInt("ry", -1)
            } ?: run { ppbValue = 44f; arrangeX = 0; arrangeY = 0; rollX = 0; rollY = -1 }
            viewRevision++
            autoCrossfade = root.optBoolean("autoCrossfade", false); e.setAutoCrossfade(autoCrossfade)
            loadBuses(root.optJSONArray("buses"))
            val arr = root.getJSONArray("tracks")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val plugin = if (o.isNull("plugin")) null else o.getString("plugin")
                val t: TrackM
                if (plugin != null) {
                    val id = e.addTrack(); t = TrackM(id, o.getString("name"), TrackKind.Instrument, newColor(), plugin); tracks.add(t)
                    t.pluginState = 1; if (!host.launch(id, plugin)) t.pluginState = 3
                } else { val id = e.addTrack(); t = TrackM(id, o.getString("name"), TrackKind.Audio, newColor(), null); tracks.add(t) }
                t.gain = o.optDouble("gain", 1.0).toFloat(); t.pan = o.optDouble("pan", 0.0).toFloat(); t.stereo = o.optDouble("stereo", 0.0).toFloat(); e.setTrackWidth(t.id, widthOf(t.stereo))
                t.mute = o.optBoolean("mute"); t.solo = o.optBoolean("solo")
                e.setTrackGain(t.id, t.gain); e.setTrackPan(t.id, t.pan); e.setTrackMute(t.id, t.mute); e.setTrackSolo(t.id, t.solo)
                loadRouting(t, o)
                o.optString("frozen").takeIf { it.isNotEmpty() }?.let { fp -> File(fp).takeIf { it.exists() }?.let { applyFrozen(t, it) } }
                readPluginState(t, o)
                loadFx(t, o.optJSONArray("fx"))
                val ca = o.getJSONArray("clips")
                for (k in 0 until ca.length()) { val c = ca.getJSONObject(k); val src = File(relocate(c.optString("src", c.getString("path")))); val w = File(relocate(c.getString("path"))).takeIf { it.exists() } ?: src.takeIf { it.exists() }
                    if (w != null) importClip(t, w, c.getDouble("start").toFloat())?.let { cl ->
                        cl.src = src.absolutePath; cl.semis = c.optDouble("semis", 0.0).toFloat(); cl.speed = c.optDouble("speed", 1.0).toFloat(); cl.mode = c.optInt("mode", 1); cl.srcBpm = c.optDouble("srcBpm", 0.0).toFloat()
                        if (w == src && (cl.semis != 0f || cl.speed != 1f)) { cl.semis = 0f; cl.speed = 1f }   // the processed copy is gone: back to the original
                        setClipGainDb(cl, c.optDouble("gain", 0.0).toFloat())
                        cl.fadeInMs = c.optDouble("fadeIn", 0.0).toFloat(); cl.fadeOutMs = c.optDouble("fadeOut", 0.0).toFloat(); cl.fadeInShape = c.optInt("fadeInShape", 0); cl.fadeOutShape = c.optInt("fadeOutShape", 0); if (cl.hasFades) pushFade(cl)
                        if (c.has("offset")) { cl.offsetFrames = c.optLong("offset"); cl.lengthFrames = c.optLong("length", cl.fileFrames).coerceIn(1L, (cl.fileFrames - cl.offsetFrames).coerceAtLeast(1L)); pushRange(cl) }
                        c.optJSONArray("env")?.let { ea -> cl.envelope = List(ea.length()) { k -> val q = ea.getJSONArray(k); EnvPt(q.getLong(0), q.getDouble(1).toFloat()) }; pushEnvelope(cl) }
                        dirty = false
                    } }
            }
            loadFx(null, root.optJSONArray("masterFx"))
            loadPatterns(root)
            loadAutoClips(root.optJSONObject("autoClips"))
            selected = tracks.firstOrNull()
        } catch (ex: Exception) { android.util.Log.e("Zedok", "project load failed", ex); formatLocked = true; dirty = false; viewDirty = false; message = "Could not open the saved project: ${ex.message}. It is left untouched and nothing is saved over it; File → Project info & backups restores an earlier copy." }
        dirty = false
    }

    companion object { const val DEFAULT_BPM = 130f; @Volatile var current: DawViewModel? = null; const val ZOOM_MIN = 4f; const val ZOOM_MAX = 400f }

    override fun onCleared() { current = null; stopRecording(); midi.stop(); outDriver.stop(); midiOut.disconnect(); save(); host.stopAll(); e.pause(); e.stop() }
}

/** The level choices of the export dialog: 0 none, 1 peak -1 dBFS, 2 loudness -14 LUFS (streaming), 3 loudness -16 LUFS, 4 loudness -23 LUFS (EBU R128 broadcast). */
object ExportLevels {
    fun norm(level: Int) = when (level) { 1 -> 1; 2, 3, 4 -> 2; else -> 0 }
    fun target(level: Int) = when (level) { 1 -> -1f; 2 -> -14f; 3 -> -16f; 4 -> -23f; else -> 0f }
    /** The sentence added to the "Exported" message: what was done to the level, from [Engine.exportInfo]. */
    fun describe(info: FloatArray, norm: Int, target: Float): String {
        if (info.size < 6 || info[0] == 0f) return if (norm == 2) ". Level left as it was: the mix is silent or too short to measure its loudness." else ". Level left as it was: the mix is silent."
        val gain = "%+.1f dB".format(info[1])
        return if (norm == 1) ". Level: $gain, peak at %.1f dBFS.".format(target)
        else ". Level: $gain (%.1f → %.1f LUFS, true peak %.1f dBTP)".format(info[2], info[3], info[4]) + (if (info[5] != 0f) ". The target %.0f LUFS could not be reached without passing -1 dBTP.".format(target) else ".")
    }
}
