package com.zedokmusic

import com.zedokmusic.model.AutoCurve
import org.junit.Assert.*
import org.junit.Test

class AutoCurveTest {
    @Test fun everyShapeGoesFromZeroToOne() { for (s in 0..6) for (t in listOf(-1f, -0.3f, 0f, 0.5f, 1f)) { if (s == 1) continue; assertEquals(0f, AutoCurve.at(s, t, 0f), 1e-6f); assertEquals(1f, AutoCurve.at(s, t, 1f), 1e-6f) } }
    @Test fun valuesMatchTheNativeCurves() {
        assertEquals(0.5f, AutoCurve.at(0, 0f, 0.5f), 1e-6f); assertEquals(0f, AutoCurve.at(1, 0f, 0.99f), 0f)
        assertEquals(0.5f, AutoCurve.at(2, 0f, 0.5f), 1e-6f); assertEquals(0.0244717f, AutoCurve.at(5, 0f, 0.1f), 1e-5f)
        assertEquals(Math.pow(0.5, 8.0).toFloat(), AutoCurve.at(0, 1f, 0.5f), 1e-6f)
        assertEquals(0.09f, AutoCurve.at(3, 0f, 0.3f), 1e-6f); assertEquals(1f - 0.49f, AutoCurve.at(4, 0f, 0.3f), 1e-6f)
        assertEquals(0.5f, AutoCurve.at(6, 0.7f, 0.5f), 1e-6f)
    }
    @Test fun theByteRoundTripsLikeTheEngineExpects() {
        assertEquals(2, AutoCurve.byteOf(2, 0f).toInt() and 255)          // no tension: the plain old byte
        val b = AutoCurve.byteOf(3, 1f).toInt() and 255; assertEquals(3, b and 7); assertEquals(31, b shr 3)   // +1 -> field 31
        val c = AutoCurve.byteOf(0, -1f).toInt() and 255; assertEquals(0, c and 7); assertEquals(1, c shr 3)    // -1 -> field 1
    }
}
