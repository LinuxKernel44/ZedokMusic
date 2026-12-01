package com.zedokmusic.model

/** Estimates the tempo from incoming MIDI clock ticks (24 per quarter note): the mean gap of the last 24 ticks, i.e. one beat. A silence of half a second starts over. */
class ClockIn {
    private val gaps = LongArray(24); private var n = 0; private var head = 0; private var sum = 0L; private var last = -1L
    val ticks get() = n

    fun reset() { n = 0; head = 0; sum = 0; last = -1 }
    /** A tick at [nanos]; returns the tempo once a full beat of ticks has been heard, otherwise null. */
    fun tick(nanos: Long): Float? {
        val prev = last; last = nanos
        if (prev < 0 || nanos - prev > 500_000_000L || nanos <= prev) { if (prev >= 0 && nanos > prev) { n = 0; head = 0; sum = 0 }; return null }
        val g = nanos - prev
        if (n == gaps.size) sum -= gaps[head] else n++
        gaps[head] = g; sum += g; head = (head + 1) % gaps.size
        if (n < gaps.size) return null
        return (60e9 / (sum.toDouble() / n * 24.0)).toFloat()
    }
}
