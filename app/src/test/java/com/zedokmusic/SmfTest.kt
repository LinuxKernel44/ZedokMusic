package com.zedokmusic

import com.zedokmusic.model.Smf
import org.junit.Assert.*
import org.junit.Test

class SmfTest {
    private fun song() = Smf.Song(960, listOf(
        Smf.Track("Lead", 0, listOf(Smf.Note(0, 60, 100, 0, 960), Smf.Note(0, 64, 80, 960, 1920), Smf.Note(0, 60, 90, 1920, 2400))),
        Smf.Track("Drums", 9, listOf(Smf.Note(9, 36, 127, 0, 480), Smf.Note(9, 36, 127, 480, 960)))),
        listOf(Smf.Tempo(0, 500000), Smf.Tempo(1920, 400000)), listOf(Smf.Sig(0, 4, 4), Smf.Sig(3840, 3, 8)), listOf(Smf.Marker(960, "Verse")), emptyList())

    @Test fun writeThenReadGivesTheSameSong() {
        val r = Smf.read(Smf.write(song()))
        assertEquals(960, r.ppq); assertEquals(2, r.tracks.size)
        assertEquals("Lead", r.tracks[0].name); assertEquals(3, r.tracks[0].notes.size)
        val n = r.tracks[0].notes; assertEquals(listOf(60, 64, 60), n.map { it.key }); assertEquals(listOf(0L, 960L, 1920L), n.map { it.startTick }); assertEquals(listOf(960L, 1920L, 2400L), n.map { it.endTick }); assertEquals(listOf(100, 80, 90), n.map { it.velocity })
        assertEquals(9, r.tracks[1].channel); assertEquals(2, r.tracks[1].notes.size)
        assertEquals(listOf(500000, 400000), r.tempos.map { it.microsPerQuarter }); assertEquals(120.0, r.tempos[0].bpm, 1e-9); assertEquals(150.0, r.tempos[1].bpm, 1e-9)
        assertEquals(listOf(4 to 4, 3 to 8), r.sigs.map { it.num to it.den }); assertEquals(3840L, r.sigs[1].tick)
        assertEquals("Verse", r.markers[0].text); assertEquals(960L, r.markers[0].tick)
    }
    @Test fun aRepeatedNoteIsNotCutShort() {   // the same key off and on at the same tick: the off must go first
        val s = Smf.Song(480, listOf(Smf.Track("A", 0, listOf(Smf.Note(0, 60, 100, 0, 480), Smf.Note(0, 60, 100, 480, 960)))), emptyList(), emptyList(), emptyList(), emptyList())
        val r = Smf.read(Smf.write(s)); assertEquals(listOf(0L to 480L, 480L to 960L), r.tracks[0].notes.map { it.startTick to it.endTick })
    }
    @Test fun headerIsAStandardFormat1File() {
        val b = Smf.write(song()); assertEquals("MThd", String(b, 0, 4)); assertEquals(6, b[7].toInt()); assertEquals(1, b[9].toInt()); assertEquals(3, b[11].toInt()); assertEquals(960, (b[12].toInt() and 255 shl 8) or (b[13].toInt() and 255))
    }
    @Test fun runningStatusAndNoteOnWithZeroVelocity() {
        // hand-written: MThd format 0, 1 track, 96 ppq; note on 60 vel 100 at 0 (status 0x90), running status note 64, note-off as 0x90 vel 0 for both, end
        val track = byteArrayOf(0x00, 0x90.toByte(), 60, 100, 0x00, 64, 90, 0x60, 60, 0, 0x00, 64, 0, 0x00, 0xFF.toByte(), 0x2F, 0)
        val f = "MThd".toByteArray() + byteArrayOf(0, 0, 0, 6, 0, 0, 0, 1, 0, 96) + "MTrk".toByteArray() + byteArrayOf(0, 0, 0, track.size.toByte()) + track
        val r = Smf.read(f); assertEquals(1, r.tracks.size); assertEquals(listOf(60, 64), r.tracks[0].notes.map { it.key }); assertEquals(96L, r.tracks[0].notes[0].endTick); assertEquals(96L, r.tracks[0].notes[1].endTick)
    }
    @Test fun unclosedNotesEndWithTheTrack() {
        val track = byteArrayOf(0x00, 0x90.toByte(), 60, 100, 0x81.toByte(), 0x00, 0xFF.toByte(), 0x2F, 0)   // delta 128 before the end
        val f = "MThd".toByteArray() + byteArrayOf(0, 0, 0, 6, 0, 0, 0, 1, 0, 96) + "MTrk".toByteArray() + byteArrayOf(0, 0, 0, track.size.toByte()) + track
        assertEquals(128L, Smf.read(f).tracks[0].notes[0].endTick)
    }
    @Test fun aTrackWithSeveralChannelsIsSplit() {
        val s = Smf.Song(480, listOf(Smf.Track("Mixed", 0, listOf(Smf.Note(0, 60, 100, 0, 100), Smf.Note(1, 62, 100, 0, 100)))), emptyList(), emptyList(), emptyList(), emptyList())
        // written as two tracks (one channel each) by us; build one track with both channels by hand to test the splitting
        val track = byteArrayOf(0x00, 0x90.toByte(), 60, 100, 0x00, 0x91.toByte(), 62, 100, 0x10, 0x80.toByte(), 60, 0, 0x00, 0x81.toByte(), 62, 0, 0x00, 0xFF.toByte(), 0x2F, 0)
        val f = "MThd".toByteArray() + byteArrayOf(0, 0, 0, 6, 0, 0, 0, 1, 1, 0xE0.toByte()) + "MTrk".toByteArray() + byteArrayOf(0, 0, 0, track.size.toByte()) + track
        val r = Smf.read(f); assertEquals(2, r.tracks.size); assertEquals(listOf(0, 1), r.tracks.map { it.channel }); assertTrue(r.tracks[0].name.contains("ch 1")); assertNotNull(s)
    }
    @Test fun brokenFilesAreRefusedWithAMessage() {
        for (bytes in listOf(ByteArray(0), "hello world, not midi".toByteArray(), "MThd".toByteArray() + byteArrayOf(0, 0, 0, 6, 0, 1, 0, 1, 0x80.toByte(), 0xE7.toByte()))) {
            try { Smf.read(bytes); fail("should be refused") } catch (e: IllegalArgumentException) { assertTrue(e.message!!.isNotEmpty()) }
        }
    }
    @Test fun truncatedAndCorruptedFilesNeverCrash() {
        val good = Smf.write(song()); val rnd = java.util.Random(5)
        for (len in 0 until good.size step 7) try { Smf.read(good.copyOf(len)) } catch (e: IllegalArgumentException) { }
        repeat(300) { val b = good.copyOf(); repeat(6) { b[rnd.nextInt(b.size)] = rnd.nextInt(256).toByte() }; try { Smf.read(b) } catch (e: IllegalArgumentException) { } }
    }
    @Test fun aHugeFileIsRefused() { try { Smf.read(ByteArray(Smf.MAX_BYTES + 1)); fail() } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("16 MB")) } }
}
