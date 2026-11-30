package com.zedokmusic

import com.zedokmusic.model.TapTempo
import org.junit.Assert.*
import org.junit.Test

class TapTempoTest {
    @Test fun steadyTapsGiveTheTempo() {
        val t = TapTempo(); assertNull(t.tap(1000)); assertEquals(120f, t.tap(1500)!!, 1e-3f); assertEquals(120f, t.tap(2000)!!, 1e-3f)
        val u = TapTempo(); u.tap(0); assertEquals(100f, u.tap(600)!!, 1e-3f)
    }
    @Test fun jitterIsAveraged() {
        val t = TapTempo(); var bpm = 0f; var now = 0L; val gaps = listOf(0, 520, 480, 505, 495, 510, 490)
        for (g in gaps) { now += g; t.tap(now)?.let { bpm = it } }
        assertEquals(120f, bpm, 1.5f)    // 3000 ms for 6 gaps = 500 ms
    }
    @Test fun aPauseStartsOver() {
        val t = TapTempo(); t.tap(0); t.tap(500); assertEquals(2, t.count)
        assertNull(t.tap(10_000)); assertEquals(1, t.count); assertEquals(60f, t.tap(11_000)!!, 1e-3f)
    }
    @Test fun onlyTheLastTapsCountAndTheRangeIsClamped() {
        val t = TapTempo(maxTaps = 4); var now = 0L; var bpm = 0f
        for (i in 0 until 6) { now += 1000; t.tap(now)?.let { bpm = it } }     // 60 BPM
        for (i in 0 until 4) { now += 400; t.tap(now)?.let { bpm = it } }      // then 150 BPM: the last 4 taps are all 400 ms apart
        assertEquals(150f, bpm, 1e-3f); assertEquals(4, t.count)
        val slow = TapTempo(resetMs = 100_000); slow.tap(0); assertEquals(30f, slow.tap(10_000)!!, 1e-3f)
        val fast = TapTempo(); fast.tap(0); assertEquals(300f, fast.tap(50)!!, 1e-3f)
    }
    @Test fun aClockGoingBackwardsStartsOver() { val t = TapTempo(); t.tap(5000); assertNull(t.tap(100)); assertEquals(1, t.count) }
    @Test fun sameInstantTwiceGivesNothing() { val t = TapTempo(); t.tap(1000); assertNull(t.tap(1000)) }
}
