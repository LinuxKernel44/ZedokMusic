package com.zedokmusic.model

import kotlin.math.ceil
import kotlin.math.floor

/** One MIDI message to send at [beat] (a song position in quarter notes). */
class OutEvent(val beat: Double, val bytes: ByteArray)

/** The arithmetic of MIDI out: clock ticks (24 per quarter note), Song Position Pointer and the notes of a track. No Android here, so it can be tested. */
object MidiSync {
    const val CLOCK = 0xF8; const val START = 0xFA; const val CONTINUE = 0xFB; const val STOP = 0xFC; const val SPP = 0xF2

    /** The clock ticks (numbered from the start of the song, tick k is at beat k / 24) that fall in [from, to). */
    fun ticks(from: Double, to: Double): IntRange {
        val a = ceil(from.coerceAtLeast(0.0) * 24.0 - 1e-9).toInt(); val b = ceil(to.coerceAtLeast(0.0) * 24.0 - 1e-9).toInt()
        return a until maxOf(a, b)
    }
    /** Song Position Pointer message for [beat]: the position counts MIDI beats (sixteenth notes), 14 bits. */
    fun songPosition(beat: Double): ByteArray {
        val s = floor(beat.coerceAtLeast(0.0) * 4.0 + 1e-9).toInt().coerceIn(0, 16383)
        return byteArrayOf(SPP.toByte(), (s and 0x7F).toByte(), ((s shr 7) and 0x7F).toByte())
    }
    /** Note on / note off messages of [notes] that fall in [from, to), in time order; at the same beat the note offs come first so that repeated notes retrigger. [channel] is 0..15. */
    fun noteEvents(notes: List<NoteM>, from: Double, to: Double, channel: Int): List<OutEvent> {
        val ch = channel.coerceIn(0, 15); val out = ArrayList<OutEvent>(); var order = 0
        val keyed = ArrayList<Triple<Double, Int, OutEvent>>()
        for (n in notes) {
            val p = n.pitch.coerceIn(0, 127)
            val s = n.start.toDouble(); val e = n.start + maxOf(n.length, 0.01f).toDouble()
            if (s >= from && s < to) keyed.add(Triple(s, 1, OutEvent(s, byteArrayOf((0x90 or ch).toByte(), p.toByte(), n.velocity.coerceIn(1, 127).toByte()))))
            if (e >= from && e < to) keyed.add(Triple(e, 0, OutEvent(e, byteArrayOf((0x80 or ch).toByte(), p.toByte(), 0))))
        }
        keyed.sortWith(compareBy({ it.first }, { it.second }))
        for (k in keyed) { out.add(k.third); order++ }
        return out
    }
    fun allNotesOff(channel: Int): ByteArray = byteArrayOf((0xB0 or channel.coerceIn(0, 15)).toByte(), 123, 0)
}
