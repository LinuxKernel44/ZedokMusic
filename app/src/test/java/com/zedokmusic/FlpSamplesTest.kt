package com.zedokmusic

import com.zedokmusic.model.Flp
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Writes the test projects to open in FL Studio (build/flp-samples/). Each is read back by our own reader here; whether FL Studio accepts them is checked by the user. */
class FlpSamplesTest {
    private fun n(ch: Int, key: Int, start: Long, len: Long, vel: Int = 100) = Flp.Note(ch, key, start, len, vel)
    private fun out(name: String, s: Flp.Song) {
        val f = File("build/flp-samples/$name"); f.parentFile.mkdirs(); val b = Flp.write(s); f.writeBytes(b)
        val r = Flp.read(b); assertEquals(s.title, r.title); assertEquals(s.patterns.sumOf { it.notes.size }, r.patterns.sumOf { it.notes.size })
    }

    @Test fun writeSamples() {
        // 1: the smallest useful project: C major scale, one channel, one block
        val scale = (0 until 8).map { n(0, 60 + intArrayOf(0, 2, 4, 5, 7, 9, 11, 12)[it], it * 96L, 96) }
        out("01-minimal.flp", Flp.Song("Zedok test 1 - minimal", 120.0, 4, 4, 96, listOf(Flp.Chan("Lead", 0x3DDCC4)), listOf(Flp.Pattern(1, "C major scale", 0x3DDCC4, scale)), listOf(Flp.Item(1, null, 0, 768, 0)), emptyList()))

        // 2: a small song: three instrument channels, three patterns, markers, an audio clip (zedok-test-loop.wav beside the file)
        val lead = listOf(72, 74, 76, 79, 76, 74, 72, 67).mapIndexed { i, k -> n(0, k, i * 48L, 48, 90 + (i % 3) * 10) }
        val bass = listOf(36, 36, 43, 41).mapIndexed { i, k -> n(1, k, i * 96L, 90, 110) }
        val chords = listOf(listOf(60, 64, 67), listOf(60, 65, 69), listOf(59, 62, 67), listOf(60, 64, 67)).flatMapIndexed { i, ch -> ch.map { k -> n(2, k, i * 96L, 96, 80) } }
        val song = Flp.Song("Zedok test 2 - small song", 128.5, 4, 4, 96,
            listOf(Flp.Chan("Lead", 0x3DDCC4), Flp.Chan("Bass", 0xFF7A59), Flp.Chan("Chords", 0xFFC857), Flp.Chan("Loop", 0x8E7CFF, "zedok-test-loop.wav")),
            listOf(Flp.Pattern(1, "Intro", 0x3DDCC4, lead), Flp.Pattern(2, "Verse", 0xFF7A59, bass + chords), Flp.Pattern(3, "Chorus", 0x8E7CFF, lead + bass + chords)),
            listOf(Flp.Item(1, null, 0, 384, 0), Flp.Item(2, null, 384, 384, 0), Flp.Item(2, null, 768, 384, 1), Flp.Item(3, null, 1152, 384, 0), Flp.Item(3, null, 1152, 384, 1), Flp.Item(null, 3, 0, 1536, 3)),
            listOf(Flp.Marker(0, "Intro"), Flp.Marker(384, "Verse"), Flp.Marker(1152, "Chorus")))
        out("02-small-song.flp", song)

        // 3: 3/4 with a 7/8 signature marker at bar 5
        val waltz = (0 until 6).map { n(0, 60 + it * 2, it * 96L, 96) }
        out("03-signatures.flp", Flp.Song("Zedok test 3 - 3/4 then 7/8", 90.0, 3, 4, 96, listOf(Flp.Chan("Lead", 0x3DDCC4)), listOf(Flp.Pattern(1, "Waltz", 0x3DDCC4, waltz)), listOf(Flp.Item(1, null, 0, 576, 0), Flp.Item(1, null, 576, 576, 0)),
            listOf(Flp.Marker(1152, "7/8 here", 7 to 8))))

        // 4: timebase 960 with notes that are not on a 1/96 beat (thirds of a sixteenth, a 7-tuplet)
        val odd = (0 until 7).map { n(0, 60 + it, (it * 960L) / 7 * 4, 400, 100) } + listOf(n(0, 72, 3840, 3840 / 3), n(0, 74, 3840 + 1280, 1280), n(0, 76, 3840 + 2560, 1280))
        out("04-timebase-960.flp", Flp.Song("Zedok test 4 - timebase 960", 100.0, 4, 4, 960, listOf(Flp.Chan("Lead", 0x3DDCC4)), listOf(Flp.Pattern(1, "Odd timing", 0x3DDCC4, odd)), listOf(Flp.Item(1, null, 0, 7680, 0)), emptyList()))
    }
}
