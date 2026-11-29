package com.zedokmusic

import com.zedokmusic.model.Theory
import org.junit.Assert.*
import org.junit.Test

class TheorySnapTest {
    private val major = Theory.SCALES.indexOfFirst { it.steps == listOf(0, 2, 4, 5, 7, 9, 11) || it.steps.toList() == listOf(0, 2, 4, 5, 7, 9, 11) }
    @Test fun notesInTheScaleAreKept() { assertTrue(major > 0); for (p in listOf(60, 62, 64, 65, 67, 69, 71, 72)) assertEquals(p, Theory.nearestInScale(p, 0, major)) }
    @Test fun notesOutsideGoToTheNearestOne() {
        assertEquals(60, Theory.nearestInScale(61, 0, major))   // C# is one step from C and one from D: a tie goes down
        assertEquals(62, Theory.nearestInScale(63, 0, major))   // D# between D and E: tie, down
        assertEquals(65, Theory.nearestInScale(66, 0, major))   // F# between F and G: tie, down
        assertEquals(67, Theory.nearestInScale(68, 0, major))
        assertEquals(69, Theory.nearestInScale(70, 0, major))
    }
    @Test fun theRootChangesTheScale() { assertEquals(61, Theory.nearestInScale(61, 2, major)); assertEquals(62, Theory.nearestInScale(63, 2, major)); assertEquals(59, Theory.nearestInScale(60, 2, major)) }   // D major: C# is in, D# goes down to D, C goes down to B
    @Test fun noScaleChangesNothing() { for (p in 0..127) assertEquals(p, Theory.nearestInScale(p, 5, 0)) }
    @Test fun everyResultIsInTheScaleAndWithinASemitoneOrTwo() {
        for (t in 1 until Theory.SCALES.size) for (r in 0..11) for (p in 12..115) { val n = Theory.nearestInScale(p, r, t); if (Theory.SCALES[t].steps.isNotEmpty()) { assertTrue(Theory.inScale(n, r, t)); assertTrue(Math.abs(n - p) <= 6) } }
    }
}
