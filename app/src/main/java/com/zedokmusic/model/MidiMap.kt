package com.zedokmusic.model

/** What a MIDI controller (CC) can drive. Stored as text: "master", "gain", "pan" (the selected track) or "param:<index>" (a parameter of the selected track's plugin). */
object MidiTarget {
    const val MASTER = "master"
    const val GAIN = "gain"
    const val PAN = "pan"
    fun param(i: Int) = "param:$i"
    fun paramIndex(t: String): Int? = if (t.startsWith("param:")) t.substring(6).toIntOrNull()?.takeIf { it >= 0 } else null
    fun valid(t: String) = t == MASTER || t == GAIN || t == PAN || paramIndex(t) != null

    /** The value a CC position (0..127) gives the target: a fader position for volumes, -1..1 for pan (64 is exactly the centre), 0..1 for a parameter. */
    fun value(t: String, cc: Int): Float {
        val x = cc.coerceIn(0, 127)
        return when {
            t == MASTER || t == GAIN -> faderToGain(x / 127f)
            t == PAN -> if (x == 64) 0f else (x / 127f * 2f - 1f)
            else -> x / 127f
        }
    }
}

/** One controller link: the CC number on a MIDI channel (0..15, or -1 for any channel) drives [target]. */
data class MidiLink(val channel: Int, val cc: Int, val target: String)

/** The controller links ("MIDI learn"). A CC drives one target, a target has one CC: learning again replaces the old link. */
class MidiMap(links: List<MidiLink> = emptyList()) {
    private val list = ArrayList<MidiLink>(links)
    val links: List<MidiLink> get() = list

    fun learn(channel: Int, cc: Int, target: String) {
        if (cc !in 0..127 || !MidiTarget.valid(target)) return
        list.removeAll { it.target == target || (it.cc == cc && (it.channel == channel || it.channel < 0 || channel < 0)) }
        list.add(MidiLink(channel.coerceIn(-1, 15), cc, target))
    }
    fun forget(target: String) { list.removeAll { it.target == target } }
    fun clear() = list.clear()
    fun of(target: String): MidiLink? = list.firstOrNull { it.target == target }
    /** The targets a controller message drives (normally one). */
    fun targets(channel: Int, cc: Int): List<String> = list.filter { it.cc == cc && (it.channel < 0 || it.channel == channel) }.map { it.target }

    fun encode(): String = list.joinToString("|") { "${it.channel},${it.cc},${it.target}" }
    companion object {
        fun decode(s: String): MidiMap {
            val m = MidiMap()
            for (part in s.split('|')) {
                val f = part.split(',', limit = 3); if (f.size != 3) continue
                val ch = f[0].toIntOrNull() ?: continue; val cc = f[1].toIntOrNull() ?: continue
                if (ch !in -1..15 || cc !in 0..127 || !MidiTarget.valid(f[2])) continue
                m.list.add(MidiLink(ch, cc, f[2]))
            }
            return m
        }
    }
}
