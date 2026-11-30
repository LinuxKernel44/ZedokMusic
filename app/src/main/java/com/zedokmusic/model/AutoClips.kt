package com.zedokmusic.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.max
import kotlin.math.min

/**
 * An automation clip: a curve of one parameter ([paramName] of [track]) of [length] beats, drawn once and placed in the playlist any number of times ([AutoPlaceM]).
 * Every placement plays the same curve: edit the clip and all of them change. Points are relative to the start of a placement (beat 0 .. [length]).
 */
class AutoClipM(val id: Int, name: String, val track: TrackM, val paramName: String, length: Float) {
    var name by mutableStateOf(name)
    var length by mutableFloatStateOf(length)
    val points = mutableStateListOf<AutoPoint>()
}

/** A placement of an automation clip in the playlist. [length] null = the clip's own length; a longer placement repeats the curve, a shorter one cuts it. */
class AutoPlaceM(val clip: AutoClipM, start: Float, length: Float? = null) {
    var start by mutableFloatStateOf(start)
    var length by mutableStateOf(length)
    fun len() = length ?: clip.length
}

object AutoClipMath {
    /** What one placement looks like to the compiler: where it starts, how long it plays, and the clip it repeats. */
    class Placed(val start: Float, val length: Float, val clipLength: Float, val points: List<AutoPoint>)

    /**
     * The points of a lane made of [placed] placements of clips (all for the same parameter). Each placement lays its curve (repeated every [Placed.clipLength] beats) from its start up to its end
     * or the start of the next placement, whichever comes first; the last point of every repeat holds its value (a step), so that the value stays where the curve ended until the next one starts
     * and does not glide between two clips. Points are sorted and strictly increasing in time.
     */
    fun compile(placed: List<Placed>): List<AutoPoint> {
        val out = ArrayList<AutoPoint>()
        val list = placed.filter { it.clipLength > 0f && it.length > 0f && it.points.isNotEmpty() }.sortedBy { it.start }
        for ((i, p) in list.withIndex()) {
            val limit = min(p.start + p.length, if (i + 1 < list.size) list[i + 1].start else Float.MAX_VALUE)
            val pts = p.points.sortedBy { it.beat }.filter { it.beat < p.clipLength + 1e-4f }
            var tile = p.start
            while (tile < limit - 1e-4f) {
                val tileEnd = min(tile + p.clipLength, limit)
                val inTile = ArrayList<AutoPoint>()
                for (q in pts) { val b = tile + max(0f, q.beat); if (b < tileEnd - 1e-4f || (inTile.isEmpty() && q === pts.first() && b < limit - 1e-4f)) inTile.add(AutoPoint(b, q.value, q.shape, q.tension)) }
                if (inTile.isNotEmpty()) inTile[inTile.size - 1] = inTile.last().copy(shape = 1)
                for (q in inTile) { if (out.isNotEmpty() && q.beat <= out.last().beat + 1e-5f) out[out.size - 1] = q else out.add(q) }
                tile += p.clipLength
            }
        }
        return out
    }

    /**
     * Where beat [b] falls inside a placement of a clip: the position in the clip (0 until [clipLength]), the curve repeating every [clipLength] beats; null when [b] is before [start] or at / after its end.
     */
    fun relativeBeat(start: Float, length: Float, clipLength: Float, b: Float): Float? {
        if (clipLength <= 0f || b < start - 1e-4f || b >= start + length - 1e-4f) return null
        val r = (b - start) % clipLength
        return if (r < 0f) r + clipLength else r
    }

    /** Recording a knob into a clip's points: what lies just ahead of [rel] (up to [ahead] beats) is overwritten, everything behind it is kept, and the new point goes in. */
    fun record(points: List<AutoPoint>, rel: Float, value: Float, clipLength: Float, ahead: Float = 0.25f): List<AutoPoint> {
        val kept = points.filter { !(it.beat > rel - 0.001f && it.beat <= rel + ahead) }.toMutableList()
        kept.add(AutoPoint(rel.coerceIn(0f, clipLength), value.coerceIn(0f, 1f)))
        return kept.sortedBy { it.beat }.distinctBy { it.beat }
    }

    /** The clip made from a lane's points: [start] is the beat the clip begins at (a placement there reproduces the lane), the clip is a whole number of bars long (at least one). */
    fun fromLane(points: List<AutoPoint>): Pair<Float, Pair<Float, List<AutoPoint>>> {
        val first = points.minOf { it.beat }; val last = points.maxOf { it.beat }
        val start = Math.floor((first / 4f).toDouble()).toFloat() * 4f
        val len = max(4f, Math.ceil(((last - start) / 4f - 1e-4f).toDouble()).toFloat() * 4f)
        return start to (len to points.sortedBy { it.beat }.map { it.copy(beat = it.beat - start) })
    }
}
