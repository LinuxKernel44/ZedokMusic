package com.zedokmusic

import com.zedokmusic.model.AutoClipMath
import com.zedokmusic.model.AutoClipMath.Placed
import com.zedokmusic.model.AutoPoint
import org.junit.Assert.*
import org.junit.Test

class AutoClipMathTest {
    private val ramp = listOf(AutoPoint(0f, 0f), AutoPoint(2f, 1f))
    @Test fun onePlacementShiftsTheCurve() {
        val r = AutoClipMath.compile(listOf(Placed(8f, 4f, 4f, ramp)))
        assertEquals(listOf(8f, 10f), r.map { it.beat }); assertEquals(listOf(0f, 1f), r.map { it.value }); assertEquals(1, r.last().shape)   // the end holds
    }
    @Test fun aLongerPlacementRepeatsTheClip() {
        val r = AutoClipMath.compile(listOf(Placed(0f, 12f, 4f, ramp)))
        assertEquals(listOf(0f, 2f, 4f, 6f, 8f, 10f), r.map { it.beat })
        assertTrue(r.indices.all { (it % 2 == 1) == (r[it].shape == 1) })
    }
    @Test fun aShorterPlacementCutsTheCurve() {
        val r = AutoClipMath.compile(listOf(Placed(0f, 1f, 4f, ramp)))
        assertEquals(listOf(0f), r.map { it.beat })
    }
    @Test fun twoPlacementsKeepTheirOwnCurvesAndStepBetween() {
        val r = AutoClipMath.compile(listOf(Placed(8f, 4f, 4f, ramp), Placed(0f, 4f, 4f, ramp)))
        assertEquals(listOf(0f, 2f, 8f, 10f), r.map { it.beat }); assertEquals(1, r[1].shape)   // placement order does not matter; the first curve holds its end until the second starts
    }
    @Test fun anOverlapEndsTheEarlierPlacementAtTheNextStart() {
        val r = AutoClipMath.compile(listOf(Placed(0f, 8f, 8f, listOf(AutoPoint(0f, 0.2f), AutoPoint(3f, 0.8f), AutoPoint(6f, 0.4f))), Placed(4f, 4f, 4f, listOf(AutoPoint(0f, 0.9f)))))
        assertEquals(listOf(0f, 3f, 4f), r.map { it.beat }); assertEquals(0.9f, r.last().value, 0f)   // the 6-beat point of the first one is cut off by the second start at 4
    }
    @Test fun anEmptyClipOrZeroLengthGivesNothing() { assertTrue(AutoClipMath.compile(listOf(Placed(0f, 4f, 4f, emptyList()), Placed(4f, 0f, 4f, ramp))).isEmpty()) }
    @Test fun strictlyIncreasingTimes() {
        val r = AutoClipMath.compile(listOf(Placed(0f, 16f, 4f, listOf(AutoPoint(0f, 0.1f), AutoPoint(4f, 0.9f))), Placed(16f, 4f, 4f, ramp)))
        for (i in 1 until r.size) assertTrue(r[i].beat > r[i - 1].beat)
    }
    @Test fun fromLaneStartsOnABarAndKeepsTheShape() {
        val (start, rest) = AutoClipMath.fromLane(listOf(AutoPoint(9f, 0.5f, 2), AutoPoint(13.5f, 0.2f)))
        assertEquals(8f, start, 0f); assertEquals(8f, rest.first, 0f); assertEquals(1f, rest.second.first().beat, 0f); assertEquals(2, rest.second.first().shape); assertEquals(5.5f, rest.second.last().beat, 0f)
        val back = AutoClipMath.compile(listOf(Placed(start, rest.first, rest.first, rest.second)))
        assertEquals(listOf(9f, 13.5f), back.map { it.beat })   // a placement where the clip came from reproduces the points
    }
}

class AutoClipRecordTest {
    @Test fun relativeBeatRepeatsTheClip() {
        assertEquals(1f, AutoClipMath.relativeBeat(8f, 12f, 4f, 9f)!!, 1e-5f)
        assertEquals(1f, AutoClipMath.relativeBeat(8f, 12f, 4f, 13f)!!, 1e-5f)    // second repeat
        assertEquals(3.5f, AutoClipMath.relativeBeat(8f, 12f, 4f, 19.5f)!!, 1e-5f)
        assertNull(AutoClipMath.relativeBeat(8f, 12f, 4f, 7.9f)); assertNull(AutoClipMath.relativeBeat(8f, 12f, 4f, 20f))
    }
    @Test fun recordingOverwritesWhatIsJustAheadAndKeepsTheRest() {
        val pts = listOf(AutoPoint(0f, 0.1f), AutoPoint(1.1f, 0.5f), AutoPoint(1.2f, 0.6f), AutoPoint(3f, 0.9f))
        val r = AutoClipMath.record(pts, 1f, 0.7f, 4f)
        assertEquals(listOf(0f, 1f, 3f), r.map { it.beat }); assertEquals(0.7f, r[1].value, 0f); assertEquals(0.9f, r[2].value, 0f)   // 1.1 and 1.2 are eaten, 0 and 3 stay
    }
    @Test fun recordingKeepsValuesInRangeAndSorted() {
        val r = AutoClipMath.record(listOf(AutoPoint(2f, 0.5f)), 5f, 1.4f, 4f); assertEquals(listOf(2f, 4f), r.map { it.beat }); assertEquals(1f, r.last().value, 0f)
    }
}
