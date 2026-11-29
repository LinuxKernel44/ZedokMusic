package com.zedokmusic

import com.zedokmusic.model.AudioEdit
import com.zedokmusic.model.Pcm
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class AudioEditTest {
    private fun ramp(n: Int) = Pcm(48000, arrayOf(FloatArray(n) { it / n.toFloat() }, FloatArray(n) { -it / n.toFloat() }))
    private fun constant(n: Int, v: Float) = Pcm(48000, arrayOf(FloatArray(n) { v }))

    @Test fun deleteAndInsertMoveWhatFollows() {
        val p = ramp(100); val d = AudioEdit.delete(p, 20, 50)
        assertEquals(70, d.frames); assertEquals(p.data[0][50], d.data[0][20], 0f); assertEquals(p.data[1][99], d.data[1][69], 0f)
        val i = AudioEdit.insert(d, 20, AudioEdit.slice(p, 20, 50)); assertEquals(100, i.frames)
        for (k in 0 until 100) assertEquals(p.data[0][k], i.data[0][k], 0f)
    }
    @Test fun cropKeepsTheRangeOnly() { val c = AudioEdit.crop(ramp(100), 10, 30); assertEquals(20, c.frames); assertEquals(0.10f, c.data[0][0], 1e-6f) }
    @Test fun rangesAreClamped() { assertEquals(0, AudioEdit.slice(ramp(10), 20, 30).frames); assertEquals(10, AudioEdit.delete(ramp(10), 50, 60).frames); assertEquals(10, AudioEdit.crop(ramp(10), -5, 99).frames) }
    @Test fun silenceOnlyTouchesTheRange() { val s = AudioEdit.silence(constant(100, 0.5f), 10, 20); assertEquals(0.5f, s.data[0][9], 0f); assertEquals(0f, s.data[0][10], 0f); assertEquals(0f, s.data[0][19], 0f); assertEquals(0.5f, s.data[0][20], 0f) }
    @Test fun reverseTwiceIsTheIdentity() { val p = ramp(101); val r = AudioEdit.reverse(AudioEdit.reverse(p, 5, 77), 5, 77); for (k in 0 until 101) assertEquals(p.data[0][k], r.data[0][k], 0f); assertEquals(p.data[0][76], AudioEdit.reverse(p, 5, 77).data[0][5], 0f) }
    @Test fun gainIsInDecibels() { val g = AudioEdit.gain(constant(10, 0.5f), 0, 10, -6.0206f); assertEquals(0.25f, g.data[0][3], 1e-4f) }
    @Test fun fadesGoFromSilenceToFullAndBack() {
        val i = AudioEdit.fade(constant(1000, 1f), 0, 1000, true); assertTrue(i.data[0][0] < 0.01f); assertTrue(i.data[0][999] > 0.99f); assertEquals(0.5f, i.data[0][500], 0.01f)
        val o = AudioEdit.fade(constant(1000, 1f), 0, 1000, false); assertTrue(o.data[0][0] > 0.99f); assertTrue(o.data[0][999] < 0.01f)
        val pw = AudioEdit.fade(constant(1000, 1f), 0, 1000, true, 3); assertEquals(Math.sin(Math.PI / 4).toFloat(), pw.data[0][500], 0.01f)
    }
    @Test fun normalizeReachesTheTargetAndKeepsTheBalance() {
        val p = Pcm(48000, arrayOf(floatArrayOf(0.1f, -0.2f, 0.05f), floatArrayOf(0.05f, 0.1f, -0.1f)))
        val n = AudioEdit.normalize(p, 0, 3, -6.0206f); assertEquals(0.5f, AudioEdit.peak(n, 0, 3), 1e-4f); assertEquals(-0.5f, n.data[0][1], 1e-4f); assertEquals(0.25f, n.data[1][1], 1e-4f)
        assertSame(p, AudioEdit.normalize(Pcm(48000, arrayOf(FloatArray(5))), 0, 5).let { p })   // silence stays silence
        assertEquals(0f, AudioEdit.peak(AudioEdit.normalize(Pcm(48000, arrayOf(FloatArray(5))), 0, 5), 0, 5), 0f)
    }
    @Test fun removeDcCentresTheSignal() {
        val p = Pcm(48000, arrayOf(FloatArray(1000) { 0.3f + 0.2f * Math.sin(it * 0.1).toFloat() }))
        val d = AudioEdit.removeDc(p, 0, 1000); var m = 0.0; for (v in d.data[0]) m += v; assertTrue(abs(m / 1000) < 0.01)
    }
    @Test fun zeroCrossingIsFoundNearby() {
        val p = Pcm(48000, arrayOf(FloatArray(2000) { Math.sin(it * 0.05).toFloat() })); val z = AudioEdit.nearestZeroCrossing(p, 700)
        assertTrue(abs(p.data[0][z]) < 0.06f && abs(z - 700) < 70)
    }
    @Test fun insertConvertsChannelsAndKeepsLengthsRight() {
        val st = ramp(10); val mono = constant(5, 0.9f); val r = AudioEdit.insert(st, 4, mono)
        assertEquals(15, r.frames); assertEquals(2, r.channels); assertEquals(0.9f, r.data[1][4], 0f); assertEquals(st.data[1][4], r.data[1][9], 0f)
    }
}
