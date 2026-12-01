package com.zedokmusic.model

/** Small demo projects that open from File → Open demo. Notes are (pitch, start beat, length in beats, velocity). */
object Demos {
    class Part(val plugin: String, val name: String, val preset: String?, val notes: List<NoteM>)
    class Demo(val id: String, val title: String, val blurb: String, val bpm: Float, val root: Int, val scaleType: Int, val parts: List<Part>)

    private fun n(p: Int, s: Float, l: Float, v: Int = 96) = NoteM(p, s, l, v)
    private fun chord(ps: List<Int>, bar: Int, len: Float = 4f, v: Int = 84) = ps.map { n(it, bar * 4f, len, v) }

    /** Slow piano in A minor: Am - F - C - G, a bass note and a simple right hand. */
    private val ballad: Demo get() {
        val chords = listOf(listOf(57, 60, 64) to 45, listOf(53, 57, 60) to 41, listOf(55, 60, 64) to 48, listOf(55, 59, 62) to 43)
        val keys = chords.flatMapIndexed { bar, (c, bass) -> chord(c, bar, 4f, 80) + n(bass, bar * 4f, 4f, 90) }
        val melody = listOf(76 to 0f, 72 to 1f, 74 to 1.5f, 76 to 2f, 77 to 4f, 74 to 5f, 72 to 5.5f, 69 to 6f, 72 to 8f, 76 to 9f, 79 to 10f, 76 to 11f, 74 to 12f, 71 to 13f, 67 to 14f)
            .map { (p, s) -> n(p, s, if (s % 4f == 0f) 1f else 0.75f, 100) }
        return Demo("ballad", "Piano ballad", "Zedok Piano, 72 BPM, A minor: four chords and a melody.", 72f, 9, 2,
            listOf(Part("zedok:piano", "Piano", "Concert Grand", keys + melody)))
    }

    /** A 100 BPM beat in C minor: drums, a bass and a pad. Drum pads of the default kit: 36 kick, 39 snare, 40 clap, 42 hat, 46 open hat. */
    private val beat: Demo get() {
        val drums = (0 until 4).flatMap { bar ->
            val o = bar * 4f
            listOf(n(36, o, 0.25f, 110), n(36, o + 1.75f, 0.25f, 96), n(36, o + 2.5f, 0.25f, 104), n(39, o + 1f, 0.25f, 108), n(39, o + 3f, 0.25f, 108), n(40, o + 3f, 0.25f, 70)) +
                (0 until 8).map { n(42, o + it * 0.5f, 0.2f, if (it % 2 == 0) 92 else 66) } + n(46, o + 3.5f, 0.25f, 80)
        }
        val roots = listOf(36, 32, 34, 31)
        val bass = roots.flatMapIndexed { bar, r -> val o = bar * 4f; listOf(n(r, o, 1.5f, 104), n(r, o + 1.75f, 0.5f, 96), n(r + 12, o + 2.5f, 0.5f, 92), n(r, o + 3f, 0.75f, 100)) }
        val pads = chord(listOf(60, 63, 67), 0, v = 70) + chord(listOf(56, 60, 63), 1, v = 70) + chord(listOf(58, 62, 65), 2, v = 70) + chord(listOf(55, 58, 62), 3, v = 70)
        return Demo("beat", "Beat, bass and pad", "Zedok Drums, Zedok Hybrid bass and pad, 100 BPM, C minor.", 100f, 0, 2,
            listOf(Part("zedok:drums", "Drums", null, drums), Part("zedok:hybrid", "Bass", "Moog Round", bass), Part("zedok:hybrid", "Pad", "Warm Analog Pad", pads)))
    }

    val all: List<Demo> get() = listOf(ballad, beat)
}
