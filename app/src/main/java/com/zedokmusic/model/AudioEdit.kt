package com.zedokmusic.model

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Destructive edits of audio, as pure functions: every one returns a new [Pcm] and leaves its input alone. Ranges are [a, b) in frames and are clamped. */
object AudioEdit {
    private fun clampRange(p: Pcm, a: Int, b: Int): Pair<Int, Int> { val s = a.coerceIn(0, p.frames); val e = b.coerceIn(s, p.frames); return s to e }
    private fun copyOf(p: Pcm) = Pcm(p.rate, Array(p.channels) { p.data[it].copyOf() })

    /** The part [a, b) as its own audio. */
    fun slice(p: Pcm, a: Int, b: Int): Pcm { val (s, e) = clampRange(p, a, b); return Pcm(p.rate, Array(p.channels) { p.data[it].copyOfRange(s, e) }) }
    /** Removes [a, b): what follows moves up. */
    fun delete(p: Pcm, a: Int, b: Int): Pcm { val (s, e) = clampRange(p, a, b); return Pcm(p.rate, Array(p.channels) { c -> p.data[c].copyOfRange(0, s) + p.data[c].copyOfRange(e, p.frames) }) }
    /** Keeps only [a, b). */
    fun crop(p: Pcm, a: Int, b: Int) = slice(p, a, b)
    /** Inserts [clip] at frame [at] (what follows moves down). The clip is converted to the channel count and rate of [p] (rate: nearest-sample, only used for pasting between files of the same project). */
    fun insert(p: Pcm, at: Int, clip: Pcm): Pcm {
        val i = at.coerceIn(0, p.frames)
        val src = Array(p.channels) { c -> val d = clip.data[min(c, clip.channels - 1)]; if (clip.rate == p.rate) d else FloatArray((d.size.toLong() * p.rate / clip.rate).toInt()) { k -> d[min(d.size - 1, (k.toLong() * clip.rate / p.rate).toInt())] } }
        return Pcm(p.rate, Array(p.channels) { c -> p.data[c].copyOfRange(0, i) + src[c] + p.data[c].copyOfRange(i, p.frames) })
    }
    /** Replaces [a, b) by silence. */
    fun silence(p: Pcm, a: Int, b: Int): Pcm { val (s, e) = clampRange(p, a, b); val o = copyOf(p); for (c in o.data) java.util.Arrays.fill(c, s, e, 0f); return o }
    fun reverse(p: Pcm, a: Int, b: Int): Pcm { val (s, e) = clampRange(p, a, b); val o = copyOf(p); for (c in o.data) { var i = s; var j = e - 1; while (i < j) { val t = c[i]; c[i] = c[j]; c[j] = t; i++; j-- } }; return o }
    fun gain(p: Pcm, a: Int, b: Int, db: Float): Pcm { val (s, e) = clampRange(p, a, b); val g = 10f.pow(db / 20f); val o = copyOf(p); for (c in o.data) for (i in s until e) c[i] *= g; return o }
    /** Fade over [a, b): in goes from silence to full, out from full to silence; [shape] as in the clip fades (0 linear, 1 exponential, 2 S, 3 equal power). */
    fun fade(p: Pcm, a: Int, b: Int, fadeIn: Boolean, shape: Int = 0): Pcm {
        val (s, e) = clampRange(p, a, b); val n = e - s; if (n < 2) return p
        val o = copyOf(p)
        for (c in o.data) for (i in 0 until n) { val t = (i + 0.5f) / n; c[s + i] *= com.zedokmusic.engine.fadeShape(shape, if (fadeIn) t else 1f - t) }
        return o
    }
    /** Loudest absolute sample of [a, b) over all channels. */
    fun peak(p: Pcm, a: Int, b: Int): Float { val (s, e) = clampRange(p, a, b); var m = 0f; for (c in p.data) for (i in s until e) m = max(m, abs(c[i])); return m }
    /** Scales the whole file so that the loudest sample of [a, b) reaches [targetDb] dBFS (every channel by the same amount). A silent range is left alone. */
    fun normalize(p: Pcm, a: Int, b: Int, targetDb: Float = -1f): Pcm {
        val pk = peak(p, a, b); if (pk < 1e-6f) return p
        val g = 10f.pow(targetDb / 20f) / pk; val o = copyOf(p); for (c in o.data) for (i in c.indices) c[i] *= g; return o
    }
    /** Subtracts the average of [a, b) from the whole file, channel by channel (a constant offset has no sound but eats headroom). */
    fun removeDc(p: Pcm, a: Int, b: Int): Pcm {
        val (s, e) = clampRange(p, a, b); if (e - s < 1) return p
        val o = copyOf(p); for (c in o.data) { var m = 0.0; for (i in s until e) m += c[i]; val d = (m / (e - s)).toFloat(); for (i in c.indices) c[i] -= d }; return o
    }
    /** Where the nearest zero crossing is, searching [radius] frames each way from [at] (so a cut does not click); [at] itself when there is none. */
    fun nearestZeroCrossing(p: Pcm, at: Int, radius: Int = 1500): Int {
        val d = p.data[0]; val c0 = at.coerceIn(1, max(1, p.frames - 1))
        for (r in 0..radius) { for (i in intArrayOf(c0 - r, c0 + r)) if (i in 1 until p.frames && (d[i - 1] <= 0f) != (d[i] <= 0f)) return i }
        return at
    }
}
