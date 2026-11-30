package com.zedokmusic.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

enum class TrackKind { Instrument, Audio, Effect }  // Effect: an insert effect (not a mixer track of its own; it lives in TrackM.fx or VM.masterFx)

/** A MIDI note. Positions are in beats (quarter notes) so the arrangement survives tempo changes. */
/**
 * A note. [pan], [cutoff], [res], [fine] and [release] are per-note properties (like FL Studio's): each is -127..127 with 0 = no change.
 * [slide]: the note glides from the note that is still sounding (Hybrid, Sampler). pan -127 left .. +127 right; cutoff / res: offset of the instrument's filter; fine: -127..127 = -100..+100 cents; release: scales the release time (x1/4 .. x4).
 */
class NoteM(val pitch: Int, val start: Float, val length: Float, val velocity: Int = 100,
            val pan: Int = 0, val cutoff: Int = 0, val res: Int = 0, val fine: Int = 0, val release: Int = 0, val slide: Boolean = false) {
    fun copy(pitch: Int = this.pitch, start: Float = this.start, length: Float = this.length, velocity: Int = this.velocity,
             pan: Int = this.pan, cutoff: Int = this.cutoff, res: Int = this.res, fine: Int = this.fine, release: Int = this.release, slide: Boolean = this.slide) =
        NoteM(pitch, start, length, velocity, pan, cutoff, res, fine, release, slide)
    val hasProps get() = pan != 0 || cutoff != 0 || res != 0 || fine != 0 || release != 0 || slide
}

/** One point of a clip's volume envelope: [frame] from the start of the played part, linear [gain] (1 = unchanged). */
data class EnvPt(val frame: Long, val gain: Float)

class ClipM(val engineId: Int, path: String, val name: String, start: Float, val fileFrames: Long) {
    /** Frames of the file that play: a clip cut by Split plays a part of its file, starting at [offsetFrames]. */
    var offsetFrames by androidx.compose.runtime.mutableLongStateOf(0L)
    var lengthFrames by androidx.compose.runtime.mutableLongStateOf(fileFrames)
    val trimmed get() = offsetFrames != 0L || lengthFrames != fileFrames
    /** Volume envelope, ascending by frame; empty = none. */
    var envelope by androidx.compose.runtime.mutableStateOf<List<EnvPt>>(emptyList())
    var start by mutableFloatStateOf(start)  // beats
    /** The WAV file; changes when the project is renamed, saved as another project or its samples are collected. */
    var path by androidx.compose.runtime.mutableStateOf(path)
    /** The original recording / sample. [path] is the file the engine plays: this one, or a processed copy when pitch / speed were changed. */
    var src by androidx.compose.runtime.mutableStateOf(path)
    /** Clip gain in dB (applied live by the engine). */
    var gainDb by mutableFloatStateOf(0f)
    /** Pitch shift in semitones (with decimals for cents). */
    var semis by mutableFloatStateOf(0f)
    /** Playback speed: 1 = as recorded, 2 = twice as fast (half as long). */
    var speed by mutableFloatStateOf(1f)
    /** 0 = resample (pitch and speed together), 1 = stretch (independent). See AudioFx. */
    var mode by androidx.compose.runtime.mutableIntStateOf(1)
    /** Tempo of the original recording, for "fit to project BPM" (0 = unknown). */
    var srcBpm by mutableFloatStateOf(0f)
    /** True while a processed copy is being rendered. */
    var busy by androidx.compose.runtime.mutableStateOf(false)
    /** Fade-in / fade-out lengths in milliseconds and their shapes (0 linear, 1 exponential, 2 S-curve, 3 equal power). */
    var fadeInMs by mutableFloatStateOf(0f)
    var fadeOutMs by mutableFloatStateOf(0f)
    var fadeInShape by androidx.compose.runtime.mutableIntStateOf(0)
    var fadeOutShape by androidx.compose.runtime.mutableIntStateOf(0)
    val hasFades get() = fadeInMs > 0f || fadeOutMs > 0f
    val edited get() = gainDb != 0f || semis != 0f || speed != 1f
    /** Set when this clip object was replaced (by an edit, or by an undo that put the clip back): history entries follow it to the clip that stands for it now. */
    var replacedBy: ClipM? = null
}

/** A send of a track to a bus: a copy of the track's signal at [gain] (0..2), taken before the fader ([pre]) or after it. */
class SendM(val bus: Int, gain: Float, pre: Boolean) {
    var gain by mutableFloatStateOf(gain)
    var pre by mutableStateOf(pre)
}

/** A mixer bus: the tracks (and buses) routed to it are summed, then it goes to the master or to another bus. [id] is the engine's id for the session. */
class BusM(val id: Int, name: String, val color: Color) {
    var name by mutableStateOf(name)
    var gain by mutableFloatStateOf(1f)
    var pan by mutableFloatStateOf(0f)
    var stereo by mutableFloatStateOf(0f)
    var mute by mutableStateOf(false)
    /** 0 = the master, else the id of the bus this one is mixed into. */
    var output by mutableIntStateOf(0)
    /** Insert effects on the bus's sum, in series, before its fader. */
    val fx = mutableStateListOf<TrackM>()
}

class TrackM(val id: Int, name: String, val kind: TrackKind, val color: Color, val pluginPath: String?) {
    var name by mutableStateOf(name)
    var gain by mutableFloatStateOf(1f)
    var pan by mutableFloatStateOf(0f)
    /** Stereo separation wheel, -1 (twice as wide) .. 0 (unchanged) .. +1 (mono). */
    var stereo by mutableFloatStateOf(0f)
    var mute by mutableStateOf(false)
    var solo by mutableStateOf(false)
    /** Where the track is mixed: 0 = the master, else a bus id. */
    var output by mutableIntStateOf(0)
    val sends = mutableStateListOf<SendM>()
    /** Frozen: the track plays its rendered audio ([frozenFile]) instead of its notes, clips, instrument and effects; unfreezing brings them back. */
    var frozen by mutableStateOf(false)
    var frozenFile: java.io.File? = null
    var frozenClip = 0   // the engine's id of the frozen render
    /** 0 none, 1 starting, 2 ready, 3 error */
    var pluginState by mutableIntStateOf(0)
    var pluginName by mutableStateOf("")
    var meter by mutableFloatStateOf(0f)
    var missed = 0   // consecutive checks in which the plugin's Wine process was not found
    /** Parameter values the user changed (index -> normalized value); saved with the project and re-applied when the plugin starts. */
    val paramOverrides = androidx.compose.runtime.mutableStateMapOf<Int, Float>()
    var paramNames: Map<Int, String> = emptyMap()
    val notes = mutableStateListOf<NoteM>()
    val clips = mutableStateListOf<ClipM>()
    val lanes = mutableStateListOf<AutoLane>()
    /** The plugin's own editor window is open (it stays open while you look at other tracks). */
    var editorOpen by mutableStateOf(false)
    /** Insert effects of this track, in series after the clips and the instrument. */
    val fx = mutableStateListOf<TrackM>()
    /** For an insert effect: processing is skipped (the audio passes through). */
    var bypass by mutableStateOf(false)
    /** Built-in plugins: the preset last loaded or saved (shown in the preset bar), and the two A/B comparison snapshots. */
    var presetName by mutableStateOf("")
    var presetKey by mutableStateOf("")
    var abSlot by mutableIntStateOf(0)
    /** Built-in plugins: extra state that is not a parameter (the sample a granular synth plays), saved with the project. */
    val states = androidx.compose.runtime.mutableStateMapOf<String, String>()
    val abStore = arrayOfNulls<Map<Int, Float>>(2)

    /** End of the content in beats, rounded up to whole bars (min 1 bar). */
    fun lengthBeats(bpm: Float): Float {
        var end = 0f
        notes.forEach { end = maxOf(end, it.start + it.length) }
        clips.forEach { end = maxOf(end, it.start + it.lengthFrames / 48000f * bpm / 60f) }
        return maxOf(4f, kotlin.math.ceil(end / 4f) * 4f)
    }
}

/** One automation breakpoint: [value] is the normalized parameter value (0..1) at [beat]. */
/** [shape] describes the segment that starts at this point: 0 line, 1 step (hold), 2 smooth (S), 3 slow start, 4 fast start, 5 sine, 6 double curve; [tension] -1..1 bends it (see AutoCurve). */
data class AutoPoint(val beat: Float, val value: Float, val shape: Int = 0, val tension: Float = 0f)

/** Same curves as native/dsp/curve.h (drawing and tests; the engine has its own copy). */
object AutoCurve {
    val NAMES = listOf("Line", "Step", "Smooth", "Slow", "Fast", "Sine", "Double")
    fun at(shape: Int, tension: Float, t: Float): Float {
        val x = t.coerceIn(0f, 1f); val g = Math.pow(2.0, 3.0 * tension.coerceIn(-1f, 1f).toDouble()).toFloat()
        fun p(a: Float, e: Float) = Math.pow(a.toDouble(), e.toDouble()).toFloat()
        return when (shape) {
            1 -> 0f
            2 -> { val s = x * x * (3f - 2f * x); if (tension == 0f) s else p(s, g) }
            3 -> p(x, 2f * g)
            4 -> 1f - p(1f - x, 2f * g)
            5 -> { val s = 0.5f - 0.5f * Math.cos(Math.PI * x).toFloat(); if (tension == 0f) s else p(s, g) }
            6 -> if (x < 0.5f) 0.5f * p(2f * x, g) else 1f - 0.5f * p(2f * (1f - x), g)
            else -> if (tension == 0f) x else p(x, g)
        }
    }
    /** The byte the engine reads (see curve.h): shape in bits 0..2, tension in bits 3..7 (0 = none). */
    fun byteOf(shape: Int, tension: Float): Byte { val q = Math.round(tension.coerceIn(-1f, 1f) * 15f); return (((if (q == 0) 0 else q + 16) shl 3) or (shape and 7)).toByte() }
}

/** Automation of one plugin parameter over the timeline (linear between points). */
/** A tempo-synced LFO driving a parameter: [shape] 0 sine, 1 triangle, 2 saw up, 3 saw down, 4 square, 5 random (sample and hold); [cycles] cycles per beat (1 = one per quarter note);
 *  the value is [center] + [depth] x wave, kept in 0..1; [phase] is the starting point in cycles. */
data class LfoSpec(val shape: Int = 0, val cycles: Float = 1f, val depth: Float = 0.25f, val center: Float = 0.5f, val phase: Float = 0f)

/** A peak controller: the parameter follows the level of the track with engine id [source] (before its fader), mapped onto [lo]..[hi] of the parameter's range; [invert] makes loud = low (ducking).
 *  [attackMs] / [releaseMs] set how fast it follows, [boostDb] how sensitive it is (a quiet track still moves the parameter all the way). */
data class PeakSpec(val source: Int, val attackMs: Float = 5f, val releaseMs: Float = 150f, val lo: Float = 0f, val hi: Float = 1f, val invert: Boolean = true, val boostDb: Float = 0f)

/** A link: the parameter is a function of another one (parameter [srcParam] of the track with engine id [srcTrack], which may itself be automated): the source is read between [inLo] and [inHi],
 *  optionally inverted, bent by the curve [gamma] (1 = straight, above 1 = slow start, below 1 = fast start) and mapped onto [outLo]..[outHi] of this parameter. */
data class LinkSpec(val srcTrack: Int, val srcParam: Int, val srcName: String, val inLo: Float = 0f, val inHi: Float = 1f, val outLo: Float = 0f, val outHi: Float = 1f, val invert: Boolean = false, val gamma: Float = 1f)

/** An envelope controller: attack / hold / decay (ms), sustain 0..1 and release (ms) triggered by the notes (an audio track: the clips) of the track with engine id [source]; the parameter moves from [lo] (no note) to [hi]
 *  (lo above hi inverts it). */
data class EnvSpec(val source: Int, val attackMs: Float = 20f, val holdMs: Float = 0f, val decayMs: Float = 300f, val sustain: Float = 0.6f, val releaseMs: Float = 400f, val lo: Float = 0f, val hi: Float = 1f)

class AutoLane(val paramName: String, var paramIndex: Int) {
    /** Not null: this lane is an envelope controller following the notes of another track (its points are ignored). */
    var envelope by androidx.compose.runtime.mutableStateOf<EnvSpec?>(null)
    /** Not null: this lane is a formula (an expression of the position in beats, see native/dsp/formula.h); its points are ignored. */
    var formula by androidx.compose.runtime.mutableStateOf<String?>(null)
    /** True while automation clips of the playlist drive this lane: its points are generated from them (see DawViewModel.syncAutoClips) and are not saved with the lane. */
    var fromClips by androidx.compose.runtime.mutableStateOf(false)
    /** Not null: this lane is a link to another parameter (its points are ignored). */
    var link by androidx.compose.runtime.mutableStateOf<LinkSpec?>(null)
    /** Not null: this lane is a peak controller (its points are ignored). */
    var peak by androidx.compose.runtime.mutableStateOf<PeakSpec?>(null)
    val points = androidx.compose.runtime.mutableStateListOf<AutoPoint>()
    /** Not null: this lane is an LFO (its points are ignored). */
    var lfo by androidx.compose.runtime.mutableStateOf<LfoSpec?>(null)
    var lastWrite = -1f  // recording: beat of the last point written in the current pass
}

class ParamM(val index: Int, val name: String, val units: String, val default: Float, val steps: Int) { var group: String = "" }

/** kind: 0 unknown (offered as instrument and as effect), 1 instrument, 2 effect. [detected] is what the plugin reported; [manual] = the user chose [kind] in the plugin manager. */
class PluginInfo(val name: String, val path: String, val kind: Int = 0, val blurb: String = "", val detected: Int = kind, val manual: Boolean = false, val hidden: Boolean = false)

val TrackColors = listOf(
    Color(0xFF3DDCC4), Color(0xFFFF7A59), Color(0xFF8E7CFF), Color(0xFFFFC857),
    Color(0xFF5CC8FF), Color(0xFFFF6FA5), Color(0xFF9BE564), Color(0xFFFFA24C),
)

/** Fader position (0..1) <-> linear gain. 0.75 = unity (0 dB), 1.0 = about +4.4 dB, 0 = silence. */
fun faderToGain(p: Float): Float { val x = p / 0.75f; return x * x }
fun gainToFader(g: Float): Float = (kotlin.math.sqrt(g.coerceAtLeast(0f)) * 0.75f).coerceIn(0f, 1f)
fun gainToDb(g: Float): String = if (g < 0.001f) "-∞" else "%.1f".format(20f * kotlin.math.log10(g))

/** A named flag on the timeline: tap it to jump there. */
class MarkerM(val beat: Float, name: String) { var name by mutableStateOf(name) }
