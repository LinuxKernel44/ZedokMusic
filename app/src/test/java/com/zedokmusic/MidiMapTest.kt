package com.zedokmusic

import com.zedokmusic.model.*
import org.junit.Assert.*
import org.junit.Test

class MidiMapTest {
    @Test fun learnReplacesOldLinks() {
        val m = MidiMap(); m.learn(0, 7, MidiTarget.MASTER); m.learn(0, 10, MidiTarget.PAN)
        m.learn(0, 7, MidiTarget.GAIN)                 // the same knob moves to another target
        assertEquals(listOf(MidiTarget.GAIN), m.targets(0, 7)); assertNull(m.of(MidiTarget.MASTER))
        m.learn(0, 11, MidiTarget.PAN)                 // the same target gets another knob
        assertTrue(m.targets(0, 10).isEmpty()); assertEquals(11, m.of(MidiTarget.PAN)!!.cc)
    }
    @Test fun anyChannelMatchesEverything() {
        val m = MidiMap(); m.learn(-1, 74, MidiTarget.param(3))
        assertEquals(listOf("param:3"), m.targets(5, 74)); assertTrue(m.targets(5, 75).isEmpty())
        val n = MidiMap(); n.learn(2, 74, MidiTarget.MASTER); assertTrue(n.targets(3, 74).isEmpty())
    }
    @Test fun valuesFollowTheTarget() {
        assertEquals(0f, MidiTarget.value(MidiTarget.GAIN, 0), 1e-6f)
        assertEquals(faderToGain(1f), MidiTarget.value(MidiTarget.MASTER, 127), 1e-6f)
        assertEquals(0f, MidiTarget.value(MidiTarget.PAN, 64), 0f)
        assertEquals(-1f, MidiTarget.value(MidiTarget.PAN, 0), 1e-6f); assertEquals(1f, MidiTarget.value(MidiTarget.PAN, 127), 1e-6f)
        assertEquals(0.5f, MidiTarget.value("param:2", 127) / 2f, 1e-6f)
    }
    @Test fun encodeDecodeKeepsLinksAndDropsGarbage() {
        val m = MidiMap(); m.learn(1, 7, MidiTarget.MASTER); m.learn(-1, 74, MidiTarget.param(12))
        val d = MidiMap.decode(m.encode()); assertEquals(m.links, d.links)
        assertTrue(MidiMap.decode("x|1,2|99,1,gain|0,200,gain|0,5,bogus|0,5,param:-1|").links.isEmpty())
        assertTrue(MidiMap.decode("").links.isEmpty())
    }
    @Test fun invalidLearnIsIgnored() {
        val m = MidiMap(); m.learn(0, 128, MidiTarget.GAIN); m.learn(0, 5, "nope"); assertTrue(m.links.isEmpty())
    }
}
