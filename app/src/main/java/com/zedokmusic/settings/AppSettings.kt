package com.zedokmusic.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/** One persisted integer setting (booleans are 0/1). Reading [value] from composition makes the UI follow changes. */
class Setting(private val key: String, val default: Int) {
    var value by mutableIntStateOf(default); private set
    val on get() = value != 0
    fun set(v: Int) { value = v; AppSettings.save(key, v) }
    fun set(v: Boolean) = set(if (v) 1 else 0)
    internal fun load(sp: SharedPreferences) { value = sp.getInt(key, default) }
    fun reset() = set(default)
}

/** All user settings (Settings screen). Call [init] once before use. */
object AppSettings {
    private var sp: SharedPreferences? = null
    private val all = ArrayList<Setting>()
    private fun s(key: String, def: Int) = Setting(key, def).also { all.add(it) }
    private fun b(key: String, def: Boolean) = s(key, if (def) 1 else 0)

    // Audio
    val outputDevice = s("audio.output", 0)        // AudioDeviceInfo id, 0 = automatic
    val inputDevice = s("audio.input", 0)
    val latency = s("audio.latency", 0)            // 0 lowest, 1 balanced, 2 safe
    val exclusive = b("audio.exclusive", true)
    // Project
    val autosave = b("project.autosave", true)
    val follow = b("project.follow", true)
    val snap = s("roll.snap2", 0)                  // index into [SNAP_LABELS]: 0 = Auto (follows the zoom), then fixed steps
    val noteLength = s("roll.length", 2)           // index into [NOTE_BEATS]
    val exportFormat = s("export.format", 1)       // same codes as the export dialog
    // Plugins
    val editorFps = s("plugin.fps", 30)
    val wineLog = b("plugin.winelog", false)
    val gpu = s("plugin.gpu", 0)                    // graphics for Direct3D plugin windows: 0 automatic (phone GPU when there is one), 1 phone GPU, 2 software
    val dxvk = b("plugin.dxvk", true)               // Direct3D 9-11 for plugin windows through DXVK (Vulkan)
    // Height of the on-screen keyboard in dp (0 = the default for the screen); set by dragging its handle
    val keysHeight = s("keys.height", 0)
    // Hybrid presets: the note played when a preset is chosen (0 = C4, 1 = C5, 2 = nothing)
    val presetPreviewNote = s("plugin.previewnote", 1)   // 0 C3, 1 C4, 2 C5, 3 off
    // Sound browser (Tracks view): docked beside the tracks (1) or a drawer over them (0)
    val browserDocked = b("browser.docked", true)
    // MIDI
    val midiAuto = b("midi.auto", true)
    val midiChannel = s("midi.channel", 0)         // 0 = all, 1..16
    val syncIn = b("midiin.sync", false)           // follow the MIDI clock, start / stop and song position of a connected device
    val outClock = b("midiout.clock", true)        // MIDI out: clock, start / stop and song position while the song plays
    val outNotes = b("midiout.notes", false)       // MIDI out: the notes of the selected instrument track (playing and live)
    val outChannel = s("midiout.channel", 1)       // 1..16
    // Updates
    val updAuto = b("update.auto", true)           // look for a newer version once a day
    val updPre = b("update.pre", false)            // from 1.0 on, only stable releases unless the user opts in (alpha testers still get 1.0.0: it is stable)
    // Display
    val keepOn = s("display.keepon", 0)            // 0 never, 1 while playing, 2 always
    val orientation = s("display.orientation", 2)  // 0 automatic (rotates with the phone), 1 portrait, 2 landscape; landscape without rotation by default
    // Defaults since 0.20: landscape, full screen, drawing under the notch. People who already chose something keep their choice.
    val immersive = b("display.immersive", true)
    val blockCapture = b("display.blockcapture", false)   // no system screenshots / screen recording of the app (also stops OnePlus' three-finger screenshot from acting while you play)
    val cornerMargin = s("display.corners", 0)   // side margin for rounded screen corners: 0 automatic (from the phone), 1 none, 2 small, 3 medium, 4 large
    val ignoreCutout = b("display.cutout", true)  // draw under the notch / camera cutout

    /** Index 0 is Auto: the grid follows the zoom (finer steps appear as you zoom in, down to 1/64, and go away as you zoom out). The rest are fixed steps. */
    val SNAP_BEATS = floatArrayOf(0f, 0.0625f, 0.125f, 0.25f, 0.5f, 1f)
    val SNAP_LABELS = listOf("Auto", "1/64", "1/32", "1/16", "1/8", "1/4")
    /** The steps Auto picks from (beats), coarse to fine, and the least room (dp) a step needs between two grid lines. */
    private val AUTO_STEPS = floatArrayOf(1f, 0.5f, 0.25f, 0.125f, 0.0625f)
    const val AUTO_MIN_DP = 14f
    val NOTE_BEATS = floatArrayOf(0.25f, 0.5f, 1f, 2f)
    val NOTE_LABELS = listOf("¼ beat", "½ beat", "1 beat", "2 beats")
    /** AAudio buffer size in bursts for each latency choice. */
    val BUFFER_BURSTS = intArrayOf(2, 3, 5)

    /** The snap step (beats) for a view that shows [dpPerBeat] dp per beat. Auto uses the finest step that still has [AUTO_MIN_DP] dp between its lines. */
    fun snapFor(dpPerBeat: Float): Float {
        val i = snap.value.coerceIn(0, SNAP_BEATS.size - 1)
        if (i > 0) return SNAP_BEATS[i]
        var best = AUTO_STEPS[0]
        for (st in AUTO_STEPS) if (st * dpPerBeat >= AUTO_MIN_DP) best = st
        return best
    }
    /** Snap step for views that have no zoom of their own (arrangement, drops): Auto means 1/16. */
    val snapBeats get() = SNAP_BEATS[snap.value.coerceIn(0, SNAP_BEATS.size - 1)].takeIf { it > 0f } ?: 0.25f
    val noteLengthBeats get() = NOTE_BEATS[noteLength.value.coerceIn(0, NOTE_BEATS.size - 1)]
    val bufferBursts get() = BUFFER_BURSTS[latency.value.coerceIn(0, BUFFER_BURSTS.size - 1)]

    fun init(ctx: Context) {
        if (sp != null) return
        val p = ctx.applicationContext.getSharedPreferences("zedok_settings", Context.MODE_PRIVATE)
        sp = p
        // One-time migration (0.20): the display defaults changed to landscape / full screen / under the notch. Values saved before this version
        // (often just a test) are dropped once so that everybody starts from the new defaults; changes made afterwards are kept.
        if (p.getInt("display.defaults", 0) < 1) p.edit().remove("display.orientation").remove("display.immersive").remove("display.cutout").putInt("display.defaults", 1).apply()
        all.forEach { it.load(p) }
    }
    fun getString(key: String, def: String = ""): String = sp?.getString(key, def) ?: def
    fun putString(key: String, v: String) { sp?.edit()?.putString(key, v)?.apply() }
    internal fun save(key: String, v: Int) { sp?.edit()?.putInt(key, v)?.apply() }
    fun resetAll() { all.forEach { it.reset() } }
}
