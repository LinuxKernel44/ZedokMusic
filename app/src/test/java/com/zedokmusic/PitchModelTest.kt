package com.zedokmusic

import com.zedokmusic.model.PitchModel
import com.zedokmusic.model.PitchNote
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.pow

class PitchModelTest {
    private fun hz(m: Double) = (440.0 * 2.0.pow((m - 69) / 12)).toFloat()
    /** [parts]: (midi, points) pairs; midi < 0 means unvoiced */
    private fun track(vararg parts: Pair<Double, Int>, vibrato: Double = 0.0): FloatArray {
        val l = ArrayList<Float>(); var t = 0
        for ((m, n) in parts) for (i in 0 until n) { l.add(if (m < 0) 0f else hz(m + vibrato * Math.sin(t * 0.35))); t++ }
        return l.toFloatArray()
    }
    @Test fun threeNotesWithPausesAreFound() {
        val n = PitchModel.segment(track(60.0 to 30, -1.0 to 10, 64.0 to 30, -1.0 to 10, 67.0 to 30))
        assertEquals(3, n.size); assertEquals(60f, n[0].midi, 0.01f); assertEquals(64f, n[1].midi, 0.01f); assertEquals(67f, n[2].midi, 0.01f)
        assertEquals(0, n[0].first); assertEquals(29, n[0].last)
    }
    @Test fun aSlurredJumpSplitsTheNote() {
        val n = PitchModel.segment(track(60.0 to 30, 62.0 to 30))
        assertEquals(2, n.size); assertEquals(60f, n[0].midi, 0.02f); assertEquals(62f, n[1].midi, 0.02f); assertTrue(abs(n[1].first - 30) <= 1)
    }
    @Test fun vibratoDoesNotSplitAndTheMedianIsTheCentre() {
        val n = PitchModel.segment(track(65.0 to 80, vibrato = 0.35))
        assertEquals(1, n.size); assertEquals(65f, n[0].midi, 0.08f)
    }
    @Test fun shortBlipsAndShortGapsAreHandled() {
        assertEquals(0, PitchModel.segment(track(60.0 to 4)).size)
        assertEquals(1, PitchModel.segment(track(60.0 to 20, -1.0 to 2, 60.0 to 20)).size)
        assertEquals(2, PitchModel.segment(track(60.0 to 20, -1.0 to 3, 60.0 to 20)).size)
    }
    @Test fun nearestInScaleUsesTheProjectScale() {
        // C major (type with steps 0 2 4 5 7 9 11 is expected at index 1 of Theory.SCALES; check with whatever the project has)
        assertEquals(60f, PitchModel.nearestInScale(60.2f, 0, 0), 0.001f)   // "no scale": nothing is outside, the semitone is kept
        val cMinor = com.zedokmusic.model.Theory.SCALES.indexOfFirst { it.label.contains("minor", true) && !it.label.contains("harm", true) && !it.label.contains("melod", true) && !it.label.contains("pent", true) }
        assertTrue(cMinor > 0)
        assertEquals(63f, PitchModel.nearestInScale(64.0f, 0, cMinor), 0.001f)   // E is not in C minor: Eb is the nearest (a tie goes down)
        assertEquals(67f, PitchModel.nearestInScale(66.6f, 0, cMinor), 0.001f)
    }
    @Test fun correctToScaleHonoursTheStrength() {
        val cMinor = com.zedokmusic.model.Theory.SCALES.indexOfFirst { it.label.contains("minor", true) && !it.label.contains("harm", true) && !it.label.contains("melod", true) && !it.label.contains("pent", true) }
        val n = listOf(PitchNote(0, 10, 64.0f)); PitchModel.correctToScale(n, 0, cMinor, 1f); assertEquals(63f, n[0].target, 0.001f)
        PitchModel.correctToScale(n, 0, cMinor, 0.5f); assertEquals(63.5f, n[0].target, 0.001f)
    }
    @Test fun ratioCurveMovesTheNoteToItsTarget() {
        val f0 = track(60.2 to 40); val n = PitchModel.segment(f0); n[0].target = 62f
        val r = PitchModel.ratioCurve(f0, n, 240, 48000, 0f, 0f)
        for (p in 5 until 35) assertEquals(2.0.pow((62 - 60.2) / 12).toFloat(), r[p], 1e-3f)
    }
    @Test fun flattenRemovesTheVibratoAndSpeedSlowsTheMove() {
        val f0 = track(60.0 to 80, vibrato = 0.4); val n = PitchModel.segment(f0); n[0].target = n[0].midi
        val r = PitchModel.ratioCurve(f0, n, 240, 48000, 0f, 1f)
        for (p in 5 until 75) assertEquals(n[0].midi.toDouble(), PitchModel.midiOf(f0[p] * r[p]).toDouble(), 0.01)   // f0 after = a straight line at the note's pitch
        val none = PitchModel.ratioCurve(f0, n, 240, 48000, 0f, 0f); for (p in 0 until 80) assertEquals(1f, none[p], 1e-4f)
        n[0].target = n[0].midi + 2f; val slow = PitchModel.ratioCurve(f0, n, 240, 48000, 200f, 0f)
        assertTrue(slow[2] < slow[40] && slow[40] < slow[75]); assertTrue(slow[75] < 2.0.pow(2 / 12.0).toFloat() + 0.02f)
    }
    @Test fun pointsOutsideNotesKeepRatioOne() {
        val f0 = track(60.0 to 20, -1.0 to 10, 64.0 to 20); val n = PitchModel.segment(f0); n[0].target = 61f
        val r = PitchModel.ratioCurve(f0, n, 240, 48000, 0f, 0f); assertEquals(1f, r[25], 0f); assertEquals(1f, r[45], 1e-4f)
    }
}
