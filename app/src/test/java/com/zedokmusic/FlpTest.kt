package com.zedokmusic

import com.zedokmusic.model.Flp
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class FlpTest {
    class Ev(val id: Int, val data: ByteArray) { val u: Long get() { var v = 0L; for (i in data.indices.reversed()) v = (v shl 8) or (data[i].toLong() and 255); return v }; val text: String get() = String(data, Charsets.UTF_16LE).trimEnd('\u0000') }
    /** An independent reader written from the format's description: header, then events (1, 2, 4 bytes or a 7-bit length prefix). */
    private fun parse(b: ByteArray): Triple<IntArray, List<Ev>, Int> {
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("FLhd", String(b, 0, 4)); assertEquals(6, bb.getInt(4)); val fmt = bb.getShort(8).toInt(); val nch = bb.getShort(10).toInt() and 0xFFFF; val ppq = bb.getShort(12).toInt() and 0xFFFF
        assertEquals("FLdt", String(b, 14, 4)); val size = bb.getInt(18); assertEquals(b.size - 22, size)
        var p = 22; val out = ArrayList<Ev>()
        while (p < b.size) {
            val id = b[p++].toInt() and 255
            val n = when { id < 64 -> 1; id < 128 -> 2; id < 192 -> 4; else -> { var len = 0; var sh = 0; while (true) { val c = b[p++].toInt() and 255; len = len or ((c and 127) shl sh); sh += 7; if (c and 128 == 0) break }; len } }
            out.add(Ev(id, b.copyOfRange(p, p + n))); p += n
        }
        assertEquals(b.size, p)
        return Triple(intArrayOf(fmt, nch, ppq), out, size)
    }
    private fun song(ppq: Int = 96) = Flp.Song("My Song", 123.456, 3, 4, ppq,
        listOf(Flp.Chan("Lead", 0x112233), Flp.Chan("Bass", 0xFF8800), Flp.Chan("Audio 1", 0x00FF00, "C:\\Music\\Song - Audio 1.wav")),
        listOf(Flp.Pattern(1, "Verse", 0xAA5500, listOf(Flp.Note(0, 60, 0, 96, 100), Flp.Note(1, 36, 96, 48, 80, pan = 10, slide = true), Flp.Note(0, 64, 96, 96, 127))), Flp.Pattern(2, "Empty", 0x808080, emptyList())),
        listOf(Flp.Item(1, null, 0, 384, 0), Flp.Item(1, null, 384, 192, 0), Flp.Item(null, 2, 0, 1536, 2)),
        listOf(Flp.Marker(96, "Verse start"), Flp.Marker(384, "3/4", 3 to 4)))

    @Test fun fileFramingParsesBackExactly() {
        val (h, ev, _) = parse(Flp.write(song()))
        assertEquals(0, h[0]); assertEquals(3, h[1]); assertEquals(96, h[2])
        assertEquals("20.8.4.2576", String(ev.first { it.id == 199 }.data).trimEnd('\u0000')); assertEquals(2576L, ev.first { it.id == 159 }.u)
        assertEquals(123456L, ev.first { it.id == 156 }.u); assertEquals("My Song", ev.first { it.id == 194 }.text)
        assertEquals(3L, ev.first { it.id == 17 }.u); assertEquals(4L, ev.first { it.id == 18 }.u)
        assertEquals(listOf("Audio", "Generators", "Unsorted"), ev.filter { it.id == 231 }.map { it.text }); assertTrue(ev.indexOfFirst { it.id == 231 } < ev.indexOfFirst { it.id == 64 })
    }
    @Test fun channelsPatternsAndOrder() {
        val (_, ev, _) = parse(Flp.write(song()))
        val ids = ev.map { it.id }
        assertEquals(listOf(0, 1, 2), ev.filter { it.id == 64 }.map { it.u.toInt() })
        assertEquals(listOf("Lead", "Bass", "Audio 1"), ev.filter { it.id == 203 }.map { it.text })
        assertEquals("C:\\Music\\Song - Audio 1.wav", ev.single { it.id == 196 }.text)
        assertEquals(listOf(4L, 0L, 0L).sorted(), ev.filter { it.id == 21 }.map { it.u }.sorted().let { listOf(it[2], it[0], it[1]).sorted() })   // two sampler channels (0) and one audio clip channel (4)
        // channel rack after the notes of the patterns, pattern names after the channels, arrangement last
        assertTrue(ids.indexOf(224) < ids.indexOf(64)); assertTrue(ids.indexOf(64) < ids.lastIndexOf(193)); assertTrue(ids.lastIndexOf(193) < ids.indexOf(99)); assertTrue(ids.indexOf(99) < ids.indexOf(233) && ids.indexOf(233) < ids.indexOf(238))
        assertEquals(500, ids.count { it == 238 }); assertEquals(listOf("Verse", "Empty"), ev.filter { it.id == 193 }.map { it.text }); assertEquals(1, ids.count { it == 224 })
        // the color 0x112233 is written R, G, B
        assertArrayEquals(byteArrayOf(0x11, 0x22, 0x33, 0), ev.filter { it.id == 128 }[0].data)
    }
    @Test fun noteStructureIs24BytesWithTheDocumentedFields() {
        val (_, ev, _) = parse(Flp.write(song())); val d = ev.single { it.id == 224 }.data
        assertEquals(3 * 24, d.size); val b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN)
        // sorted by start, then key: (0, C5), (96, E... 36 then 64)
        assertEquals(0, b.getInt(0)); assertEquals(0x4000, b.getShort(4).toInt()); assertEquals(0, b.getShort(6).toInt()); assertEquals(96, b.getInt(8)); assertEquals(60, b.getShort(12).toInt()); assertEquals(120, b[16].toInt()); assertEquals(64, b[18].toInt()); assertEquals(64, b[20].toInt()); assertEquals(100, b[21].toInt()); assertEquals(128, b[22].toInt() and 255)
        assertEquals(96, b.getInt(24)); assertEquals(0x4008, b.getShort(28).toInt()); assertEquals(1, b.getShort(30).toInt()); assertEquals(48, b.getInt(32)); assertEquals(36, b.getShort(36).toInt()); assertEquals(10, b[44].toInt()); assertEquals(80, b[45].toInt())
        assertEquals(64, b.getShort(12 + 48).toInt()); assertEquals(127, b[21 + 48].toInt())
    }
    @Test fun playlistItemsAre32BytesWithPatternBaseAndReversedRows() {
        val (_, ev, _) = parse(Flp.write(song())); val d = ev.single { it.id == 233 }.data
        assertEquals(3 * 32, d.size); val b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0, b.getInt(0)); assertEquals(20480, b.getShort(4).toInt() and 0xFFFF); assertEquals(20481, b.getShort(6).toInt() and 0xFFFF); assertEquals(384, b.getInt(8)); assertEquals(499, b.getShort(12).toInt()); assertEquals(120, b[16].toInt()); assertEquals(64, b.getShort(18).toInt())
        assertEquals(-1, b.getInt(24)); assertEquals(-1, b.getInt(28))                      // a pattern block: offsets all ones
        // sorted by start then row: the block at 0, the audio clip at 0 (row 2), the block at 384
        assertEquals(2, b.getShort(32 + 6).toInt()); assertEquals(1536, b.getInt(32 + 8)); assertEquals(497, b.getShort(32 + 12).toInt()); assertEquals(-1f, b.getFloat(32 + 24), 0f)   // the audio clip: channel 2, row 2
        assertEquals(384, b.getInt(64)); assertEquals(192, b.getInt(64 + 8)); assertEquals(20481, b.getShort(64 + 6).toInt() and 0xFFFF)
    }
    @Test fun markersAndSignatures() {
        val (_, ev, _) = parse(Flp.write(song()))
        val pos = ev.filter { it.id == 148 }; assertEquals(2, pos.size); assertEquals(96L, pos[0].u); assertEquals(0x08000000L + 384, pos[1].u)
        assertEquals(listOf("Verse start", "3/4"), ev.filter { it.id == 205 }.map { it.text }); assertEquals(3L, ev.filter { it.id == 33 }[1].u); assertEquals(4L, ev.filter { it.id == 34 }[1].u)
    }
    @Test fun trackInfoNumbersAndSize() {
        val (_, ev, _) = parse(Flp.write(song())); val t = ev.filter { it.id == 238 }
        assertTrue(t.all { it.data.size == 66 }); assertEquals(1L, ByteBuffer.wrap(t[0].data).order(ByteOrder.LITTLE_ENDIAN).getInt(0).toLong()); assertEquals(500L, ByteBuffer.wrap(t[499].data).order(ByteOrder.LITTLE_ENDIAN).getInt(0).toLong())
    }
    @Test fun longTextUsesTheVariableLength() {
        val s = Flp.Song("x", 120.0, 4, 4, 96, listOf(Flp.Chan("c", 0)), listOf(Flp.Pattern(1, "p", 0, (0 until 400).map { Flp.Note(0, 60, it * 10L, 5) })), emptyList(), emptyList())
        val (_, ev, _) = parse(Flp.write(s)); assertEquals(400 * 24, ev.single { it.id == 224 }.data.size)    // 9600 bytes: a two-byte length
    }
    @Test fun ppqChoice() {
        assertEquals(96, Flp.choosePpq(listOf(0.0, 0.25, 1.0 / 3.0 + 0.0, 4.0, 1.0 / 96))); assertEquals(96, Flp.choosePpq(listOf(0.5, 3.75)))
        assertEquals(960, Flp.choosePpq(listOf(1.0 / 960 * 7))); assertEquals(960, Flp.choosePpq(listOf(0.123456)))
        try { Flp.write(Flp.Song("x", 120.0, 4, 4, 100, emptyList(), emptyList(), emptyList(), emptyList())); fail() } catch (e: IllegalArgumentException) { }
    }
    @Test fun writesASampleForExternalCheckers() {   // read back by tools/check-flp.py with an independent parser (PyFLP) when it is installed
        val f = File("build/flp-sample.flp"); f.parentFile.mkdirs(); f.writeBytes(Flp.write(song()))
        assertTrue(f.length() > 30000)
    }
}
