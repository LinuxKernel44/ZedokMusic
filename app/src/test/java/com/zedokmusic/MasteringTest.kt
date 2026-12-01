package com.zedokmusic

import com.zedokmusic.model.*
import org.junit.Assert.*
import org.junit.Test

class MasteringTest {
    @Test fun quietMixIsRaisedToTarget() {
        val p = Mastering.plan(MixMeasure(-20f, -8f), -14f, 1f)
        assertEquals(6f, p.gainDb, 1e-4f); assertTrue(p.reached); assertEquals(1.995f, p.newMaster, 0.01f); assertEquals(-2f, p.peakAfter, 1e-4f); assertEquals(-14f, p.lufsAfter, 1e-4f)
    }
    @Test fun peakStopsTheGainShortOfTheTarget() {
        val p = Mastering.plan(MixMeasure(-20f, -3f), -14f, 1f)      // +6 dB would put the peak at +3 dBTP
        assertFalse(p.reached); assertEquals(2f, p.gainDb, 1e-4f); assertEquals(-1f, p.peakAfter, 1e-4f); assertEquals(-18f, p.lufsAfter, 1e-4f)
    }
    @Test fun loudMixIsLoweredAndTheMasterIsRespected() {
        val p = Mastering.plan(MixMeasure(-8f, -0.5f), -14f, 0.8f)
        assertEquals(-6f, p.gainDb, 1e-4f); assertTrue(p.reached); assertEquals(0.8f * 0.501f, p.newMaster, 0.01f)
    }
    @Test fun masterIsCappedAtTwelveDb() {
        val p = Mastering.plan(MixMeasure(-40f, -30f), -14f, 1f)      // would need +26 dB
        assertFalse(p.reached); assertEquals(Mastering.MAX_MASTER, p.newMaster, 1e-4f); assertEquals(12f, p.gainDb, 0.01f)
    }
}
