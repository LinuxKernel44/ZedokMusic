package com.zedokmusic.model

import java.io.ByteArrayOutputStream

/** Standard MIDI File (SMF) reader and writer, without any Android dependency. Format 0 and 1 are read (2 is read track by track); format 1 is written. */
object Smf {
    class Note(val channel: Int, val key: Int, val velocity: Int, val startTick: Long, val endTick: Long)
    class Tempo(val tick: Long, val microsPerQuarter: Int) { val bpm get() = 60_000_000.0 / microsPerQuarter }
    class Sig(val tick: Long, val num: Int, val den: Int)
    class Marker(val tick: Long, val text: String)
    class Track(val name: String, val channel: Int, val notes: List<Note>)
    class Song(val ppq: Int, val tracks: List<Track>, val tempos: List<Tempo>, val sigs: List<Sig>, val markers: List<Marker>, val warnings: List<String>) { val lengthTicks get() = tracks.flatMap { it.notes }.maxOfOrNull { it.endTick } ?: 0L }

    const val MAX_BYTES = 16 * 1024 * 1024
    private const val MAX_EVENTS = 3_000_000

    // ------------------------------------------------------------------ writing
    /** What to write: ticks are in [Song.ppq] per quarter note. Track 0 of the file carries the tempo map, the time signatures and the markers. */
    fun write(song: Song): ByteArray {
        val out = ByteArrayOutputStream()
        fun u16(v: Int) { out.write(v shr 8 and 255); out.write(v and 255) }
        fun u32(v: Int) { u16(v ushr 16 and 0xFFFF); u16(v and 0xFFFF) }
        out.write("MThd".toByteArray()); u32(6); u16(1); u16(song.tracks.size + 1); u16(song.ppq)
        fun chunk(body: ByteArray) { out.write("MTrk".toByteArray()); u32(body.size); out.write(body) }
        // conductor track
        run {
            val t = TrackWriter(); t.meta(0, 0x03, "Conductor".toByteArray())
            class Ev(val tick: Long, val order: Int, val write: (TrackWriter) -> Unit)
            val evs = ArrayList<Ev>()
            for (s in song.sigs) evs.add(Ev(s.tick, 0) { w -> var p = 0; var d = s.den; while (d > 1) { d = d shr 1; p++ }; w.meta(s.tick, 0x58, byteArrayOf(s.num.coerceIn(1, 255).toByte(), p.toByte(), 24, 8)) })
            for (x in song.tempos) evs.add(Ev(x.tick, 1) { w -> val m = x.microsPerQuarter.coerceIn(1, 0xFFFFFF); w.meta(x.tick, 0x51, byteArrayOf((m shr 16).toByte(), (m shr 8).toByte(), m.toByte())) })
            for (m in song.markers) evs.add(Ev(m.tick, 2) { w -> w.meta(m.tick, 0x06, m.text.toByteArray(Charsets.UTF_8)) })
            evs.sortedWith(compareBy({ it.tick }, { it.order })).forEach { it.write(t) }
            chunk(t.finish())
        }
        for (tr in song.tracks) {
            val t = TrackWriter(); t.meta(0, 0x03, tr.name.take(120).toByteArray(Charsets.UTF_8))
            class N(val tick: Long, val on: Boolean, val note: Note)
            val evs = ArrayList<N>(); for (n in tr.notes) { evs.add(N(n.startTick, true, n)); evs.add(N(maxOf(n.endTick, n.startTick + 1), false, n)) }
            for (e in evs.sortedWith(compareBy<N>({ it.tick }, { if (it.on) 1 else 0 }))) {   // at the same tick the note-offs go first, so a repeated note is not cut short
                t.event(e.tick, (if (e.on) 0x90 else 0x80) or (e.note.channel and 15), e.note.key.coerceIn(0, 127), if (e.on) e.note.velocity.coerceIn(1, 127) else 0)
            }
            chunk(t.finish())
        }
        return out.toByteArray()
    }

    private class TrackWriter {
        val b = ByteArrayOutputStream(); var last = 0L
        fun vlq(v0: Long) { var v = v0.coerceIn(0, 0x0FFFFFFF); val tmp = ArrayList<Int>(); tmp.add((v and 0x7F).toInt()); v = v shr 7; while (v > 0) { tmp.add(((v and 0x7F) or 0x80).toInt()); v = v shr 7 }; for (i in tmp.indices.reversed()) b.write(tmp[i]) }
        fun delta(tick: Long) { vlq(maxOf(0L, tick - last)); last = maxOf(last, tick) }
        fun meta(tick: Long, type: Int, data: ByteArray) { delta(tick); b.write(0xFF); b.write(type); vlq(data.size.toLong()); b.write(data) }
        fun event(tick: Long, status: Int, d1: Int, d2: Int) { delta(tick); b.write(status); b.write(d1); b.write(d2) }
        fun finish(): ByteArray { delta(last); b.write(0xFF); b.write(0x2F); b.write(0); return b.toByteArray() }
    }

    // ------------------------------------------------------------------ reading
    /** Reads a file; throws [IllegalArgumentException] with a message the user can read when it is not a usable MIDI file. */
    fun read(data: ByteArray): Song {
        require(data.size <= MAX_BYTES) { "the MIDI file is larger than 16 MB" }
        require(data.size >= 14 && String(data, 0, 4, Charsets.ISO_8859_1) == "MThd") { "not a MIDI file (no MThd header)" }
        fun u16(p: Int) = (data[p].toInt() and 255 shl 8) or (data[p + 1].toInt() and 255)
        fun u32(p: Int) = (u16(p).toLong() shl 16) or u16(p + 2).toLong()
        val hl = u32(4).toInt(); require(hl >= 6 && 8 + hl <= data.size) { "the MIDI header is damaged" }
        val format = u16(8); val nTracks = u16(10); val division = u16(12)
        require(division and 0x8000 == 0) { "SMPTE time division is not supported (only ticks per quarter note)" }
        require(division > 0) { "the MIDI file has no time resolution" }
        require(format <= 2) { "unknown MIDI file format $format" }
        val warnings = ArrayList<String>(); val tempos = ArrayList<Tempo>(); val sigs = ArrayList<Sig>(); val markers = ArrayList<Marker>(); val tracks = ArrayList<Track>()
        var pos = 8 + hl; var events = 0; var chunks = 0
        while (pos + 8 <= data.size && chunks < nTracks + 64) {
            val id = String(data, pos, 4, Charsets.ISO_8859_1); val len = u32(pos + 4); pos += 8
            val end = minOf(data.size.toLong(), pos + len).toInt(); chunks++
            if (id != "MTrk") { pos = end; continue }
            if (pos + len > data.size) warnings.add("a track is cut short (the file is truncated)")
            // one pass over the track
            var p = pos; var tick = 0L; var running = 0; var name = ""; val open = HashMap<Int, ArrayDeque<Pair<Long, Int>>>()
            val notes = ArrayList<Note>(); var ended = false
            fun vlq(): Long { var v = 0L; var n = 0; while (p < end) { val c = data[p++].toInt() and 255; v = (v shl 7) or (c and 0x7F).toLong(); if (c and 0x80 == 0) return v; if (++n >= 4) break }; throw IllegalArgumentException("a variable-length number is damaged") }
            try {
                while (p < end && !ended) {
                    require(++events < MAX_EVENTS) { "the MIDI file has too many events" }
                    tick += vlq(); if (p >= end) break
                    var st = data[p].toInt() and 255
                    if (st < 0x80) { require(running != 0) { "a MIDI event has no status byte" }; st = running } else { p++; if (st < 0xF0) running = st }
                    when {
                        st == 0xFF -> { if (p >= end) break; val type = data[p++].toInt() and 255; val l = vlq().toInt(); require(l >= 0 && p + l <= end) { "a meta event is cut short" }
                            when (type) {
                                0x2F -> ended = true
                                0x03 -> if (name.isEmpty()) name = String(data, p, l, Charsets.UTF_8).trim()
                                0x06 -> markers.add(Marker(tick, String(data, p, l, Charsets.UTF_8).trim()))
                                0x51 -> if (l == 3) { val m = (data[p].toInt() and 255 shl 16) or (data[p + 1].toInt() and 255 shl 8) or (data[p + 2].toInt() and 255); if (m > 0) tempos.add(Tempo(tick, m)) }
                                0x58 -> if (l >= 2) sigs.add(Sig(tick, data[p].toInt() and 255, 1 shl (data[p + 1].toInt() and 31).coerceAtMost(7)))
                            }
                            p += l }
                        st == 0xF0 || st == 0xF7 -> { val l = vlq().toInt(); require(l >= 0 && p + l <= end) { "a system-exclusive event is cut short" }; p += l; running = 0 }
                        st >= 0xF1 -> { running = 0; if (st == 0xF2) p += 2 else if (st == 0xF1 || st == 0xF3) p += 1 }
                        else -> {
                            val ch = st and 15; val kind = st and 0xF0; val n = if (kind == 0xC0 || kind == 0xD0) 1 else 2
                            require(p + n <= end) { "a MIDI event is cut short" }
                            val d1 = data[p].toInt() and 127; val d2 = if (n == 2) data[p + 1].toInt() and 127 else 0; p += n
                            if (kind == 0x90 && d2 > 0) open.getOrPut(ch * 128 + d1) { ArrayDeque() }.addLast(tick to d2)
                            else if (kind == 0x80 || kind == 0x90) open[ch * 128 + d1]?.let { q -> if (q.isNotEmpty()) { val (s, v) = q.removeFirst(); notes.add(Note(ch, d1, v, s, maxOf(tick, s + 1))) } }
                        }
                    }
                }
            } catch (e: IllegalArgumentException) { warnings.add("part of a track could not be read: ${e.message}") }
            for ((k, q) in open) for ((s, v) in q) notes.add(Note(k / 128, k % 128, v, s, maxOf(tick, s + 1)))   // notes never closed end where the track ends
            if (notes.isNotEmpty()) {
                val byChannel = notes.groupBy { it.channel }
                for ((ch, list) in byChannel.toSortedMap()) tracks.add(Track(if (byChannel.size > 1) (name.ifEmpty { "Track ${tracks.size + 1}" } + " ch ${ch + 1}") else name.ifEmpty { "Track ${tracks.size + 1}" }, ch, list.sortedWith(compareBy({ it.startTick }, { it.key }))))
            }
            pos = end
        }
        require(tracks.isNotEmpty() || tempos.isNotEmpty() || markers.isNotEmpty()) { "the MIDI file has no notes" }
        return Song(division, tracks, tempos.sortedBy { it.tick }, sigs.sortedBy { it.tick }, markers.sortedBy { it.tick }, warnings)
    }
}
