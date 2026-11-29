package com.zedokmusic.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** One sung or played note found in a pitch track: analysis points [first]..[last] (inclusive), its pitch [midi] (median, fractional) and the pitch it should have ([target]). */
class PitchNote(val first: Int, val last: Int, val midi: Float) {
    var target by androidx.compose.runtime.mutableFloatStateOf(midi)
    val shifted get() = abs(target - midi) > 0.005f
}

/** Pitch correction logic without any audio: turns a pitch track into notes and a per-point ratio curve for the PSOLA re-synthesis. */
object PitchModel {
    fun midiOf(hz: Float): Float = 69f + 12f * (ln(hz / 440f) / ln(2f))

    /**
     * Cuts a pitch track (Hz per analysis point, 0 = unvoiced) into notes: a note ends at a gap of more than [maxGap] unvoiced points or when the pitch stays more than
     * [splitSemis] away from the pitch of the note so far for [holdPoints] points (a new note starts where that began). Notes shorter than [minPoints] are dropped.
     */
    fun segment(f0: FloatArray, maxGap: Int = 2, splitSemis: Float = 0.7f, holdPoints: Int = 5, minPoints: Int = 8): List<PitchNote> {
        val notes = ArrayList<PitchNote>()
        fun median(a: List<Float>): Float { val s = a.sorted(); return s[s.size / 2] }
        var i = 0
        while (i < f0.size) {
            if (f0[i] <= 0f) { i++; continue }
            var e = i; var gap = 0; var k = i
            while (k < f0.size) { if (f0[k] > 0f) { e = k; gap = 0 } else { gap++; if (gap > maxGap) break }; k++ }
            // voiced run [i, e]: split on sustained jumps
            var start = i; val cur = ArrayList<Float>(); var off = 0; var offStart = -1
            for (p in i..e) {
                if (f0[p] <= 0f) continue
                val m = midiOf(f0[p])
                if (cur.size >= 3 && abs(m - median(cur.takeLast(12))) > splitSemis) { if (off == 0) offStart = p; off++ } else { off = 0; offStart = -1 }
                if (off >= holdPoints) {
                    val cut = offStart
                    val seg = (start until cut).filter { f0[it] > 0f }.map { midiOf(f0[it]) }
                    if (seg.size >= minPoints) notes.add(PitchNote(start, cut - 1, median(seg)))
                    start = cut; cur.clear(); off = 0; offStart = -1
                    for (q in cut..p) if (f0[q] > 0f) cur.add(midiOf(f0[q]))
                    continue
                }
                if (off == 0) cur.add(m)
            }
            val seg = (start..e).filter { f0[it] > 0f }.map { midiOf(f0[it]) }
            if (seg.size >= minPoints) notes.add(PitchNote(start, e, median(seg)))
            i = e + 1
        }
        return notes
    }

    /** The in-scale pitch nearest to [midi] (fractional pitches are rounded to semitones first); [midi] itself when the scale is "none". */
    fun nearestInScale(midi: Float, root: Int, type: Int): Float {
        val base = midi.roundToInt()
        for (d in 0..6) for (s in intArrayOf(0, -1, 1)) { if (d == 0 && s != 0) continue; val c = base + s * d; if (Theory.inScale(c, root, type)) return c.toFloat() }
        return midi
    }
    /** Moves the target of every note toward the nearest scale note by [strength] (0 = nowhere, 1 = onto it). */
    fun correctToScale(notes: List<PitchNote>, root: Int, type: Int, strength: Float) { for (n in notes) n.target = n.midi + (nearestInScale(n.midi, root, type) - n.midi) * strength.coerceIn(0f, 1f) }

    /**
     * Per-analysis-point ratio (target f0 / original f0) for [notes]. [speedMs] is how fast the pitch moves to its target (0 = at once), [flatten] 0..1 removes that share of the
     * pitch's own movement around the note (vibrato, drift). Points outside the notes keep ratio 1.
     */
    fun ratioCurve(f0: FloatArray, notes: List<PitchNote>, hop: Int, rate: Int, speedMs: Float, flatten: Float): FloatArray {
        val ratio = FloatArray(f0.size) { 1f }
        val dt = hop.toFloat() / rate; val alpha = if (speedMs <= 0.5f) 1f else 1f - exp(-dt / (speedMs / 1000f))
        var offset = 0f; var lastEnd = -1000
        for (n in notes.sortedBy { it.first }) {
            if (n.first - lastEnd > 6) offset = 0f     // after a pause the correction starts from the note's own pitch, not from the previous note's shift
            for (p in n.first..min(n.last, f0.size - 1)) {
                if (f0[p] <= 0f) continue
                val m = midiOf(f0[p]); val desired = n.target + (m - n.midi) * (1f - flatten.coerceIn(0f, 1f)); val instant = desired - m
                offset += (instant - offset) * alpha; ratio[p] = 2f.pow(offset / 12f)
            }
            lastEnd = n.last
        }
        // unvoiced points inside a note (short gaps) take the ratio of their neighbours so the interpolation stays smooth
        for (n in notes) for (p in n.first..min(n.last, f0.size - 1)) if (f0[p] <= 0f) { var a = p - 1; while (a >= n.first && f0[a] <= 0f) a--; var b = p + 1; while (b <= n.last && b < f0.size && f0[b] <= 0f) b++; ratio[p] = if (a >= n.first) ratio[a] else if (b <= n.last && b < f0.size) ratio[b] else 1f }
        return ratio
    }
}
