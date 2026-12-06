package com.zedokmusic.model

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Writer of FL Studio project files (.flp). Pure Kotlin, no Android dependency.
 *
 * The format is not documented by Image-Line. This writer is based on public analyses of the file layout (the event types and the layout of the note and playlist structures, as described by
 * the PyFLP project's documentation) and on the byte layout of a project and of channel presets written by FL Studio 20.8.4, which were read as DATA: what this file writes is the sequence of
 * events, with the default values FL Studio itself writes for a default channel, filled with this app's own notes, names, colors and times. No code or resource of FL Studio or PyFLP is used.
 * It writes the file as FL Studio 20.8.4 (32-byte playlist items), which later versions read.
 *
 * What it writes: tempo, time signature, title; patterns with their notes; one channel per instrument track (a Sampler channel without a sample: the user chooses the instrument in FL Studio)
 * and one audio-clip channel per audio file; the playlist (pattern blocks and audio clips); markers and time-signature markers.
 * What it does not write: plugins and their presets, the mixer, automation (tempo changes, lanes), effects. Opened in FL Studio 2026.2 on 2026-12-06 (four small projects, no message): the initial time signature (events 17 and 18) is not applied there, a signature marker later in the song is.
 */
object Flp {
    const val BUILD = 2576
    const val VERSION = "20.8.4.2576"
    const val PATTERN_BASE = 20480   // playlist item index = pattern number + this; below it the item is a channel (audio clip)
    const val MAX_TRACKS = 500       // playlist rows FL Studio 20 has (a row is stored from the bottom: 499 - row)

    /** [sample] null: an instrument channel (a Sampler without a sample); else an audio clip channel that plays that file (a path or just a file name). [color] is 0xRRGGBB. */
    class Chan(val name: String, val color: Int, val sample: String? = null)
    /** One note: [channel] index in [Song.channels]; [start] / [length] in ticks; the properties are FL Studio's raw bytes: pan 0..127 (64 center), modX / modY 0..255 (128 center), fine 0..240 (120 = none), release 0..127 (64 = none). */
    class Note(val channel: Int, val key: Int, val start: Long, val length: Long, val velocity: Int = 100, val pan: Int = 64, val modX: Int = 128, val modY: Int = 128, val fine: Int = 120, val release: Int = 64, val slide: Boolean = false)
    class Pattern(val id: Int, val name: String, val color: Int, val notes: List<Note>)
    /** A playlist item: a pattern block ([pattern] = its id) or an audio clip ([channel] = index in [Song.channels]) on [row] (0 = the top track), [start] and [length] in ticks. */
    class Item(val pattern: Int?, val channel: Int?, val start: Long, val length: Long, val row: Int)
    /** A marker at [tick]; [sig] makes it a time signature marker (numerator, denominator). */
    class Marker(val tick: Long, val name: String, val sig: Pair<Int, Int>? = null)
    class Song(val title: String, val bpm: Double, val num: Int, val den: Int, val ppq: Int, val channels: List<Chan>, val patterns: List<Pattern>, val items: List<Item>, val markers: List<Marker>)

    val VALID_PPQ = listOf(24, 48, 72, 96, 120, 144, 168, 192, 384, 768, 960)

    /** [96] when every time in [beats] falls on a 1/96 beat (within 1/1000 of a tick), else 960 (both are timebases FL Studio offers). */
    fun choosePpq(beats: Collection<Double>): Int {
        for (ppq in listOf(96, 960)) if (beats.all { val t = it * ppq; Math.abs(t - Math.rint(t)) < 0.001 }) return ppq
        return 960
    }

    fun write(s: Song): ByteArray {
        require(s.ppq in VALID_PPQ) { "unsupported PPQ ${s.ppq}" }
        require(s.channels.size <= 4000 && s.patterns.size < 999) { "too many channels or patterns" }
        val ev = Events()
        ev.ascii(199, VERSION); ev.u32(159, BUILD.toLong())
        ev.u32(156, Math.round(s.bpm.coerceIn(10.0, 522.0) * 1000.0))
        ev.u16(67, 1)                       // the pattern selected
        ev.u8(9, 0); ev.u8(11, 0); ev.u16(80, 0)   // loop active, swing, master pitch
        ev.u8(17, s.num.coerceIn(1, 32)); ev.u8(18, s.den.coerceIn(1, 32)); ev.u8(23, 0); ev.u8(30, 1); ev.u8(10, 1)
        ev.text(194, s.title.take(120))
        // the channel rack's filter tabs: a channel names the tab it sits in (0 Audio, 1 Generators, 2 Unsorted); FL Studio writes these three by default
        for (g in listOf("Audio", "Generators", "Unsorted")) ev.text(231, g)
        ev.u32(146, 0xFFFFFFFFL)
        // the notes of the patterns that have some, then the channel rack, then the names and colors of every pattern (the order FL Studio itself writes)
        for (p in s.patterns) if (p.notes.isNotEmpty()) { ev.u16(65, p.id); ev.data(224, notesBytes(p.notes)) }
        s.channels.forEachIndexed { i, c -> channel(ev, i, c) }
        for (p in s.patterns) { ev.u16(65, p.id); ev.text(193, p.name.take(60)); ev.u32(150, rgb(p.color)) }
        // the arrangement: its name, the playlist, the markers, then the 500 playlist tracks
        ev.u16(99, 0); ev.text(241, "Arrangement"); ev.u8(36, 0)
        ev.data(233, playlistBytes(s.items))
        for (m in s.markers.sortedBy { it.tick }) {
            val sig = m.sig
            ev.u32(148, if (sig != null) 0x08000000L + m.tick else m.tick)
            ev.u8(33, sig?.first?.coerceIn(1, 32) ?: s.num.coerceIn(1, 32)); ev.u8(34, sig?.second?.coerceIn(1, 32) ?: s.den.coerceIn(1, 32))
            ev.text(205, m.name.take(60))
        }
        for (t in 1..MAX_TRACKS) ev.data(238, trackInfo(t))
        ev.u16(100, 0)                      // the current arrangement
        val body = ev.bytes()
        val out = ByteArrayOutputStream(body.size + 32)
        fun le(v: Long, n: Int) { for (i in 0 until n) out.write(((v shr (8 * i)) and 255).toInt()) }
        out.write("FLhd".toByteArray()); le(6, 4); le(0, 2); le(s.channels.size.toLong(), 2); le(s.ppq.toLong(), 2)
        out.write("FLdt".toByteArray()); le(body.size.toLong(), 4); out.write(body)
        return out.toByteArray()
    }

    private fun rgb(c: Int): Long = ((c shr 16 and 255) or (c and 0xFF00) or ((c and 255) shl 16)).toLong()   // FL Studio stores a color as R, G, B bytes then 0, read here as a little-endian number
    private fun hex(h: String): ByteArray = ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    private fun utf16(s: String): ByteArray = (s + "\u0000").toByteArray(Charsets.UTF_16LE)

    private fun channel(ev: Events, index: Int, c: Chan) {
        ev.u16(64, index)
        for ((id, h) in if (c.sample == null) SAMPLER else AUDIO) when (id) {
            203 -> ev.data(203, utf16(c.name.take(60)))
            128 -> ev.raw(128, byteArrayOf((c.color shr 16).toByte(), (c.color shr 8).toByte(), c.color.toByte(), 0))
            22 -> ev.u8(22, 0)                      // routed to the master insert
            132 -> ev.raw(132, ByteArray(4))        // no cut group
            196 -> ev.data(196, utf16(c.sample ?: ""))   // the sample path (the audio clip template ends with this event)
            else -> ev.raw(id, hex(h))
        }
    }

    private fun notesBytes(notes: List<Note>): ByteArray {
        val b = ByteBuffer.allocate(notes.size * 24).order(ByteOrder.LITTLE_ENDIAN)
        for (n in notes.sortedWith(compareBy({ it.start }, { it.key }, { it.channel }))) {
            b.putInt(n.start.coerceIn(0, 0x7FFFFFFF).toInt()); b.putShort((0x4000 or (if (n.slide) 8 else 0)).toShort()); b.putShort(n.channel.toShort())
            b.putInt(n.length.coerceIn(1, 0x7FFFFFFF).toInt()); b.putShort(n.key.coerceIn(0, 131).toShort()); b.putShort(0)
            b.put(n.fine.coerceIn(0, 240).toByte()); b.put(0); b.put(n.release.coerceIn(0, 127).toByte()); b.put(0)
            b.put(n.pan.coerceIn(0, 127).toByte()); b.put(n.velocity.coerceIn(0, 127).toByte()); b.put(n.modX.coerceIn(0, 255).toByte()); b.put(n.modY.coerceIn(0, 255).toByte())
        }
        return b.array()
    }

    private fun playlistBytes(items: List<Item>): ByteArray {
        val sorted = items.sortedWith(compareBy({ it.start }, { it.row }))
        val b = ByteBuffer.allocate(sorted.size * 32).order(ByteOrder.LITTLE_ENDIAN)
        for (it in sorted) {
            b.putInt(it.start.coerceIn(0, 0x7FFFFFFF).toInt()); b.putShort(PATTERN_BASE.toShort())
            b.putShort((if (it.pattern != null) PATTERN_BASE + it.pattern else it.channel!!).toShort())
            b.putInt(it.length.coerceIn(1, 0x7FFFFFFF).toInt()); b.putShort((MAX_TRACKS - 1 - it.row.coerceIn(0, MAX_TRACKS - 1)).toShort()); b.putShort(0)
            b.put(120); b.put(0); b.putShort(64); b.put(64); b.put(100); b.put(128.toByte()); b.put(128.toByte())
            if (it.pattern != null) { b.putInt(-1); b.putInt(-1) } else { b.putFloat(-1f); b.putFloat(-1f) }   // pattern blocks: no offsets (all ones); clips: the whole sample (-1, -1)
        }
        return b.array()
    }

    /** The 66 bytes FL Studio writes for a playlist track it has not customised; the first four are the track number (1..500). */
    private fun trackInfo(n: Int): ByteArray = hex(TRACK).also { it[0] = n.toByte(); it[1] = (n shr 8).toByte() }

    /** The events of the file: id byte, then the size and layout the id's range calls for (1, 2, 4 bytes, or a variable length prefixed by 7-bit groups). */
    private class Events {
        val o = ByteArrayOutputStream()
        fun u8(id: Int, v: Int) { require(id < 64); o.write(id); o.write(v and 255) }
        fun u16(id: Int, v: Int) { require(id in 64..127); o.write(id); o.write(v and 255); o.write(v shr 8 and 255) }
        fun u32(id: Int, v: Long) { require(id in 128..191); o.write(id); for (i in 0 until 4) o.write((v shr (8 * i) and 255).toInt()) }
        fun data(id: Int, d: ByteArray) {
            require(id >= 192); o.write(id); var n = d.size
            do { var b = n and 127; n = n ushr 7; if (n > 0) b = b or 128; o.write(b) } while (n > 0)
            o.write(d)
        }
        fun text(id: Int, s: String) = data(id, utf16(s))
        fun ascii(id: Int, s: String) = data(id, (s + "\u0000").toByteArray(Charsets.US_ASCII))
        /** An event whose size follows from its id (the data comes from a template). */
        fun raw(id: Int, d: ByteArray) {
            when { id < 64 -> require(d.size == 1); id < 128 -> require(d.size == 2); id < 192 -> require(d.size == 4) }
            if (id >= 192) data(id, d) else { o.write(id); o.write(d) }
        }
        fun bytes(): ByteArray = o.toByteArray()
    }

    // ------------------------------------------------------------------ reading
    const val MAX_BYTES = 64 * 1024 * 1024
    private const val MAX_EVENTS = 4_000_000

    class RChan(val index: Int, val type: Int, val name: String, val color: Int, val sample: String?)
    class RNote(val channel: Int, val key: Int, val start: Long, val length: Long, val velocity: Int, val pan: Int, val modX: Int, val modY: Int, val fine: Int, val release: Int, val slide: Boolean)
    class RPattern(val id: Int, var name: String, var color: Int, val notes: ArrayList<RNote> = ArrayList())
    class RItem(val pattern: Int?, val channel: Int?, val start: Long, val length: Long, val row: Int)
    class RMarker(val tick: Long, var name: String, var sig: Pair<Int, Int>?, val isSignature: Boolean)
    class RArrangement(val index: Int, var name: String) { val items = ArrayList<RItem>(); val markers = ArrayList<RMarker>() }
    class Project(val version: String, val ppq: Int, val bpm: Double, val title: String, val num: Int, val den: Int, val channels: List<RChan>, val patterns: List<RPattern>, val arrangements: List<RArrangement>, val currentArrangement: Int, val warnings: List<String>) {
        /** The arrangement to import: the one the project had selected if it has anything in it, else the one with the most items. */
        val arrangement: RArrangement? get() = arrangements.getOrNull(currentArrangement)?.takeIf { it.items.isNotEmpty() } ?: arrangements.maxByOrNull { it.items.size }
    }

    /** Reads an .flp project. Throws [IllegalArgumentException] with a message the user can read when the file is not a usable FL Studio project. Notes with their time, the patterns, the channels with names and colors, the playlist, markers, tempo and time signature are read; everything else (plugins, mixer, automation) is skipped. */
    fun read(d: ByteArray): Project {
        require(d.size <= MAX_BYTES) { "the file is larger than 64 MB" }
        require(d.size >= 22 && String(d, 0, 4, Charsets.ISO_8859_1) == "FLhd") { "not an FL Studio file (no FLhd header)" }
        fun u16(p: Int) = (d[p].toInt() and 255) or ((d[p + 1].toInt() and 255) shl 8)
        fun u32(p: Int): Long = (u16(p).toLong()) or (u16(p + 2).toLong() shl 16)
        require(u32(4) == 6L) { "the FL Studio header is damaged" }
        val format = u16(8).toShort().toInt(); val ppq = u16(12)
        require(format == 0) { "this is an FL Studio " + (when (format) { 16 -> "score"; 32 -> "automation"; 48 -> "channel preset"; 64, 80, 96 -> "plugin preset"; 112 -> "mixer insert preset"; else -> "file of type $format" }) + " file, not a project" }
        require(ppq in VALID_PPQ) { "the file's timebase ($ppq ticks per beat) is not one FL Studio uses" }
        require(String(d, 14, 4, Charsets.ISO_8859_1) == "FLdt") { "the FL Studio data chunk is missing" }
        val size = u32(18); var p = 22; val end = minOf(d.size.toLong(), 22L + size).toInt()
        val warnings = ArrayList<String>(); if (22L + size != d.size.toLong()) warnings.add("the file's size does not match its header (damaged or cut short)")

        var version = ""; var unicode = true; var bpm = 120.0; var title = ""; var num = 4; var den = 4; var currentArr = 0
        val chans = ArrayList<RChan>(); val patterns = LinkedHashMap<Int, RPattern>(); val arrs = ArrayList<RArrangement>()
        var curPat: RPattern? = null; var arr: RArrangement? = null; var markerSkip = true
        // the channel being read
        var chIdx = -1; var chType = 0; var chName: String? = null; var chName2: String? = null; var chColor = 0x808080; var chSample: String? = null
        fun closeChannel() {
            if (chIdx >= 0) chans.add(RChan(chIdx, chType, chName ?: chName2 ?: "Channel ${chIdx + 1}", chColor, chSample))
            chIdx = -1; chType = 0; chName = null; chName2 = null; chColor = 0x808080; chSample = null
        }
        fun text(b: ByteArray): String = if (unicode) String(b, Charsets.UTF_16LE).substringBefore('\u0000') else String(b, Charsets.ISO_8859_1).substringBefore('\u0000')
        fun colorOf(v: Long): Int = ((v and 255).toInt() shl 16) or (v shr 8 and 255).toInt().shl(8) or (v shr 16 and 255).toInt()   // R, G, B bytes -> 0xRRGGBB
        fun arrangement(): RArrangement { if (arr == null) { arr = RArrangement(arrs.size, "Arrangement").also { arrs.add(it) } }; return arr!! }
        var events = 0
        while (p < end) {
            require(++events <= MAX_EVENTS) { "the file has too many events" }
            val id = d[p++].toInt() and 255
            val n: Int
            if (id < 64) n = 1 else if (id < 128) n = 2 else if (id < 192) n = 4 else {
                var len = 0L; var shift = 0
                while (true) { if (p >= end) throw IllegalArgumentException("the file ends in the middle of an event"); val c = d[p++].toInt() and 255; len = len or ((c and 127).toLong() shl shift); shift += 7; if (c and 128 == 0) break; if (shift > 28) throw IllegalArgumentException("a size in the file is damaged") }
                require(len <= end - p) { "an event is larger than the rest of the file" }; n = len.toInt()
            }
            require(p + n <= end) { "the file ends in the middle of an event" }
            val v = d.copyOfRange(p, p + n); p += n
            fun num32(): Long { var r = 0L; for (i in v.indices.reversed()) r = (r shl 8) or (v[i].toLong() and 255); return r }
            when (id) {
                199 -> { version = String(v, Charsets.ISO_8859_1).substringBefore('\u0000'); val m = Regex("^(\\d+)\\.(\\d+)").find(version); if (m != null) { val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt(); unicode = a > 11 || (a == 11 && b >= 5) } }
                156 -> bpm = num32() / 1000.0
                66 -> if (bpm == 120.0 && v.size == 2) bpm = num32().toDouble()
                194 -> title = text(v)
                17 -> if (v.size == 1) num = v[0].toInt() and 255
                18 -> if (v.size == 1) den = v[0].toInt() and 255
                100 -> currentArr = num32().toInt()
                64 -> { closeChannel(); chIdx = num32().toInt(); curPat = null }
                21 -> if (chIdx >= 0) chType = v[0].toInt() and 255
                203 -> if (chIdx >= 0) chName = text(v)
                192 -> if (chIdx >= 0) chName2 = text(v)
                128 -> if (chIdx >= 0 && v.size == 4) chColor = colorOf(num32())
                196 -> if (chIdx >= 0) chSample = text(v)
                65 -> { closeChannel(); val pid = num32().toInt(); curPat = patterns.getOrPut(pid) { RPattern(pid, "Pattern $pid", 0x808080) } }
                193 -> curPat?.name = text(v)
                150 -> curPat?.color = colorOf(num32())
                224 -> curPat?.let { pat ->
                    if (v.size % 24 != 0) warnings.add("pattern ${pat.id}: the note list is cut short")
                    var q = 0
                    while (q + 24 <= v.size) {
                        fun w(o: Int) = (v[q + o].toInt() and 255) or ((v[q + o + 1].toInt() and 255) shl 8)
                        fun l(o: Int) = (w(o).toLong() or (w(o + 2).toLong() shl 16))
                        pat.notes.add(RNote(w(6), w(12), l(0), l(8), v[q + 21].toInt() and 255, v[q + 20].toInt() and 255, v[q + 22].toInt() and 255, v[q + 23].toInt() and 255, v[q + 16].toInt() and 255, v[q + 18].toInt() and 255, (w(4) and 8) != 0))
                        q += 24
                    }
                }
                99 -> { closeChannel(); arr = RArrangement(arrs.size, "Arrangement ${arrs.size + 1}").also { arrs.add(it) } }
                241 -> arrangement().name = text(v)
                233 -> { closeChannel(); val a = arrangement(); val sz = if (v.size % 60 == 0 && v.size > 0 && v.size % 32 != 0) 60 else 32
                    if (v.size % sz != 0) warnings.add("the playlist is cut short")
                    var q = 0
                    while (q + sz <= v.size) {
                        fun w(o: Int) = (v[q + o].toInt() and 255) or ((v[q + o + 1].toInt() and 255) shl 8)
                        fun l(o: Int) = (w(o).toLong() or (w(o + 2).toLong() shl 16))
                        val base = w(4); val idx = w(6); val rv = w(12)
                        a.items.add(RItem(if (idx > base) idx - base else null, if (idx <= base) idx else null, l(0), l(8), (MAX_TRACKS - 1 - rv).coerceIn(0, MAX_TRACKS - 1)))
                        q += sz
                    }
                }
                148 -> { closeChannel(); val x = num32(); val kind = (x shr 24).toInt()   // 0: a text marker, 8: a time signature; other kinds (loop, selection, punch...) are not imported; before any arrangement these are a pattern's own markers
                    markerSkip = arr == null || (kind != 0 && kind != 8)
                    if (!markerSkip) arr!!.markers.add(RMarker(x and 0xFFFFFF, "", null, kind == 8)) }
                33 -> if (!markerSkip) arr?.markers?.lastOrNull()?.let { m -> m.sig = (v[0].toInt() and 255) to (m.sig?.second ?: 4) }
                34 -> if (!markerSkip) arr?.markers?.lastOrNull()?.let { m -> m.sig = (m.sig?.first ?: 4) to (v[0].toInt() and 255) }
                205 -> if (!markerSkip) arr?.markers?.lastOrNull()?.name = text(v)
            }
        }
        closeChannel()
        require(chans.isNotEmpty() || patterns.isNotEmpty() || arrs.isNotEmpty()) { "the file has no channels, patterns or playlist" }
        return Project(version, ppq, bpm.coerceIn(10.0, 999.0), title, num.coerceIn(1, 32), den.coerceIn(1, 32), chans, patterns.values.sortedBy { it.id }, arrs, currentArr, warnings)
    }

    // ---- default values FL Studio 20.8.4 writes for a default channel (read from files it wrote) ----
    private val SAMPLER = listOf<Pair<Int, String>>(
        21 to "00",
        201 to "0000",
        212 to "0000000000000000ffffffff00000000500000000000000000000000000000000000000074000000c80000000000000000000000",
        203 to "530061006d0070006c00650072000000",
        155 to "00000000",
        128 to "5c656a00",
        0 to "01",
        209 to "0000000000190000000000000400000090000000",
        138 to "80008000",
        139 to "00000100",
        89 to "0000",
        97 to "8000",
        69 to "8000",
        86 to "0001",
        71 to "0004",
        83 to "0000",
        74 to "0000",
        75 to "0000",
        76 to "0000",
        85 to "0008",
        131 to "00008000",
        70 to "0000",
        22 to "00",
        219 to "001900001027000000000000000100000000000000000000",
        229 to "0000000000320000000000000000000000000000",
        221 to "00000000f401000000",
        215 to "ffffffff0000000001000001ffffffff3c0000000000803f0000803f0000803f0000803f0000803f0000000001000000ffffffff000400003000000000000100a7050000000000000001000000000000000000000000000000000000010000000000000000000000000000000000000002000000feffffffffffffff000000000000000000000000000000000000f03f0000000000000000ffffffff0101",
        132 to "02000200",
        144 to "00000000",
        145 to "02000000",
        32 to "00",
        228 to "64000000000000000000000000000000",
        228 to "3c000000000000000000000000000000",
        218 to "000000000000000064000000204e0000204e00003075000032000000204e00000000000064000000204e000000000000b680000000000000000000000000000000000000",
        218 to "040000000000000064000000204e0000204e00003075000032000000204e00000000000064000000204e000000000000b68000000000000000000000000000009bffffff",
        218 to "000000000000000064000000204e0000204e00003075000032000000204e00000000000064000000204e000000000000b680000000000000000000000000000000000000",
        218 to "000000000000000064000000204e0000204e00003075000032000000204e00000000000064000000204e000000000000b680000000000000000000000000000000000000",
        218 to "000000000000000064000000204e0000204e00003075000032000000204e00000000000064000000204e000000000000b680000000000000000000000000000000000000",
        143 to "0a000000",
        20 to "00",
    )

    private val AUDIO = listOf<Pair<Int, String>>(
        21 to "04",
        201 to "0000",
        212 to "0000000000000000ffffffff000000005100000003000000000000000000000000000000a8000000fc0000000000000000000000",
        203 to "3200320069006e0020004b00690063006b000000",
        155 to "00000000",
        128 to "5c656a00",
        0 to "01",
        209 to "0000000000190000000000000400000090000000",
        138 to "80008000",
        139 to "00000100",
        89 to "0000",
        97 to "8000",
        69 to "8000",
        86 to "0001",
        71 to "0004",
        83 to "0000",
        74 to "0000",
        75 to "0000",
        76 to "0000",
        85 to "0008",
        131 to "00008000",
        70 to "0000",
        22 to "00",
        219 to "001900001027000000000000000100000000000000000000",
        229 to "0000000000320000000000000000000000000000",
        221 to "00000000f401000000",
        215 to "8c0000000000000001000000ffffffff3c0000000000803f0000803f0000803f0000803f0000803f000000000300000000000000000400003000000000000100a7050000000000000001000000000000000000010000000000000000010000000000000000000000000000000000000002000000feffffffffffffff000000000000000000000000000000000000f03f0000000000000000ffffffff0101",
        132 to "00000000",
        144 to "00000000",
        145 to "00000000",
        228 to "64000000000000000000000000000000",
        228 to "3c000000000000000000000000000000",
        218 to "000000000000000064000000204e0000204e00003075000032000000204e00000000000064000000204e000000000000b680000000000000000000000000000000000000",
        218 to "040000000000000064000000204e0000204e00003075000032000000204e00000000000064000000204e000000000000b68000000000000000000000000000009bffffff",
        218 to "000000000000000064000000204e0000204e00003075000032000000204e00000000000064000000204e000000000000b680000000000000000000000000000000000000",
        218 to "000000000000000064000000204e0000204e00003075000032000000204e00000000000064000000204e000000000000b680000000000000000000000000000000000000",
        218 to "000000000000000064000000204e0000204e00003075000032000000204e00000000000064000000204e000000000000b680000000000000000000000000000000000000",
        143 to "02000000",
        20 to "00",
        196 to "250046004c00530074007500640069006f0046006100630074006f0072007900440061007400610025005c0044006100740061005c0050006100740063006800650073005c005000610063006b0073005c004400720075006d0073005c004b00690063006b0073005c003200320069006e0020004b00690063006b002e007700610076000000",
    )

    private const val TRACK = "010000004851560000000000010000803ff0ffffff0000000000000000000500000000000000010000000000000000000000000000ffffffffffffffff0100000000"
}
