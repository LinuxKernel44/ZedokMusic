package com.zedokmusic

import com.zedokmusic.model.*
import org.junit.Assert.*
import org.junit.Test

class MidiSyncTest {
    @Test fun twentyFourTicksPerBeatAndNoneTwice() {
        assertEquals(0 until 24, MidiSync.ticks(0.0, 1.0))
        val a = MidiSync.ticks(0.3, 0.7); val b = MidiSync.ticks(0.7, 1.4)    // consecutive windows never repeat or skip a tick
        assertEquals(a.last + 1, b.first); assertTrue(MidiSync.ticks(1.0, 1.0).isEmpty())
        assertEquals(96, MidiSync.ticks(0.0, 4.0).count())
    }
    @Test fun songPositionCountsSixteenths() {
        assertArrayEquals(byteArrayOf(0xF2.toByte(), 0, 0), MidiSync.songPosition(0.0))
        assertArrayEquals(byteArrayOf(0xF2.toByte(), 16, 0), MidiSync.songPosition(4.0))       // bar 2 = 16 sixteenths
        val s = MidiSync.songPosition(1000.0); assertEquals(4000, (s[1].toInt() and 0x7F) or ((s[2].toInt() and 0x7F) shl 7))
        val big = MidiSync.songPosition(1e9); assertEquals(16383, (big[1].toInt() and 0x7F) or ((big[2].toInt() and 0x7F) shl 7))
    }
    @Test fun notesComeOutInOrderWithOffsFirst() {
        val notes = listOf(NoteM(60, 0f, 1f, 90), NoteM(60, 1f, 1f, 100), NoteM(64, 0.5f, 0.25f, 0))
        val ev = MidiSync.noteEvents(notes, 0.0, 4.0, 2)
        assertEquals(listOf(0.0, 0.5, 0.75, 1.0, 1.0, 2.0), ev.map { it.beat })
        assertEquals(0x92, ev[0].bytes[0].toInt() and 0xFF); assertEquals(90, ev[0].bytes[2].toInt())
        assertEquals(0x82, ev[3].bytes[0].toInt() and 0xFF)    // the off of the first C at beat 1 before the on of the second
        assertEquals(0x92, ev[4].bytes[0].toInt() and 0xFF)
    }
    @Test fun windowsSplitTheSameNotesWithoutLossOrRepeat() {
        val notes = (0 until 16).map { NoteM(48 + it, it * 0.25f, 0.2f, 100) }
        val whole = MidiSync.noteEvents(notes, 0.0, 4.0, 0).size
        var split = 0; var t = 0.0; while (t < 4.0) { split += MidiSync.noteEvents(notes, t, t + 0.0371, 0).size; t += 0.0371 }
        split += MidiSync.noteEvents(notes, t, 4.0, 0).size
        assertEquals(whole, split); assertEquals(32, whole)
    }
}
