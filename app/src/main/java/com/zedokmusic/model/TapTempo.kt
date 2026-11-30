package com.zedokmusic.model

/** Tempo from taps: the average gap between the last taps. A pause longer than [resetMs] starts over; it takes two taps to give a tempo. No Android dependency. */
class TapTempo(private val maxTaps: Int = 8, private val resetMs: Long = 2000L) {
    private val taps = ArrayDeque<Long>()
    val count get() = taps.size
    fun reset() = taps.clear()
    /** Records a tap at [nowMs] (any clock in milliseconds) and returns the tempo in BPM (30..300), or null while there is only one tap. */
    fun tap(nowMs: Long): Float? {
        if (taps.isNotEmpty() && (nowMs - taps.last() > resetMs || nowMs < taps.last())) taps.clear()
        taps.addLast(nowMs); while (taps.size > maxTaps) taps.removeFirst()
        if (taps.size < 2) return null
        val mean = (taps.last() - taps.first()).toDouble() / (taps.size - 1)
        if (mean <= 0.0) return null
        return (60000.0 / mean).toFloat().coerceIn(30f, 300f)
    }
}
