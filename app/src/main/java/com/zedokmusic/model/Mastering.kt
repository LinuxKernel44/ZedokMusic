package com.zedokmusic.model

import kotlin.math.pow

/** The result of measuring the whole mix: integrated loudness (LUFS) and the true peak (dBTP). */
class MixMeasure(val lufs: Float, val truePeak: Float)

/** What to do to the master volume to bring a measured mix to a target loudness without passing the true-peak ceiling. */
class MasterPlan(val gainDb: Float, val reached: Boolean, val newMaster: Float, val peakAfter: Float, val lufsAfter: Float)

object Mastering {
    const val CEILING = -1f          // dBTP
    const val MAX_MASTER = 3.98f     // +12 dB over unity: the most the master volume is moved automatically

    /** Plans the change: [m] is the measure with the master volume at [master]. The gain stops short of the target when the true peak would pass [CEILING] (a limiter is needed for more). */
    fun plan(m: MixMeasure, target: Float, master: Float): MasterPlan {
        var gain = target - m.lufs
        var reached = true
        if (m.truePeak + gain > CEILING) { gain = CEILING - m.truePeak; reached = false }
        var nm = master * 10f.pow(gain / 20f)
        if (nm > MAX_MASTER) { nm = MAX_MASTER; gain = 20f * kotlin.math.log10(nm / master); reached = false }
        if (nm < 0.001f) { nm = 0.001f; gain = 20f * kotlin.math.log10(nm / master); reached = false }
        return MasterPlan(gain, reached, nm, m.truePeak + gain, m.lufs + gain)
    }
}
