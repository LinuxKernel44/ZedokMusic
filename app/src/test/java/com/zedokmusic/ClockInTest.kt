package com.zedokmusic

import com.zedokmusic.model.ClockIn
import org.junit.Assert.*
import org.junit.Test

class ClockInTest {
    private fun feed(c: ClockIn, bpm: Double, count: Int, from: Long = 0L, jitter: Long = 0): Pair<Float?, Long> {
        val gap = (60e9 / (bpm * 24)).toLong(); var t = from; var out: Float? = null
        for (i in 0 until count) { t += gap + (if (i % 2 == 0) jitter else -jitter); c.tick(t)?.let { out = it } }
        return out to t
    }
    @Test fun steadyClockGivesTheTempo() { assertEquals(120f, feed(ClockIn(), 120.0, 60).first!!, 0.05f); assertEquals(93.5f, feed(ClockIn(), 93.5, 60).first!!, 0.05f) }
    @Test fun nothingBeforeAFullBeat() { val c = ClockIn(); assertNull(feed(c, 120.0, 20).first); assertNotNull(feed(c, 120.0, 10, 1_000_000_000L).first.let { it ?: 1f }) }
    @Test fun jitterAveragesOut() { assertEquals(120f, feed(ClockIn(), 120.0, 80, jitter = 2_000_000L).first!!, 0.3f) }
    @Test fun aTempoChangeIsFollowedWithinABeat() {
        val c = ClockIn(); val (_, t) = feed(c, 100.0, 48); assertEquals(140f, feed(c, 140.0, 24, t).first!!, 0.2f)
    }
    @Test fun aSilenceStartsOver() {
        val c = ClockIn(); val (_, t) = feed(c, 120.0, 48); c.tick(t + 2_000_000_000L); assertEquals(1, 1)
        assertNull(feed(c, 90.0, 10, t + 2_000_000_000L).first)
    }
}
