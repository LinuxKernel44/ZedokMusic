package com.zedokmusic

import com.zedokmusic.model.AudioFx
import com.zedokmusic.model.Pcm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class AudioFxTest {
    private fun sine(freq: Double, sec: Double = 1.0, rate: Int = 48000) = Pcm(rate, arrayOf(FloatArray((rate * sec).toInt()) { (0.5 * sin(2 * PI * freq * it / rate)).toFloat() }))
    /** Frequency estimated from the zero crossings of the middle half of the signal. */
    private fun freq(p: Pcm): Double {
        val d = p.data[0]; val a = d.size / 4; val b = d.size * 3 / 4; var z = 0
        for (i in a + 1 until b) if (d[i - 1] <= 0f && d[i] > 0f) z++
        return z / ((b - a).toDouble() / p.rate)
    }

    @Test fun resampleChangesLengthAndPitchTogether() {
        val o = AudioFx.process(sine(440.0), 0f, 12f, 1f, AudioFx.MODE_RESAMPLE)
        assertEquals(24000.0, o.frames.toDouble(), 50.0)
        assertEquals(880.0, freq(o), 15.0)
    }
    @Test fun stretchKeepsPitchWhenSpeedChanges() {
        val o = AudioFx.process(sine(440.0), 0f, 0f, 2f, AudioFx.MODE_STRETCH)
        assertEquals(24000.0, o.frames.toDouble(), 600.0)
        assertEquals(440.0, freq(o), 15.0)
    }
    @Test fun stretchKeepsLengthWhenPitchChanges() {
        val o = AudioFx.process(sine(440.0), 0f, 12f, 1f, AudioFx.MODE_STRETCH)
        assertEquals(48000.0, o.frames.toDouble(), 800.0)
        assertEquals(880.0, freq(o), 25.0)
    }
    @Test fun gainScalesTheSignal() {
        val o = AudioFx.process(sine(440.0), -6.0206f, 0f, 1f, AudioFx.MODE_RESAMPLE)
        assertTrue(abs(o.data[0].maxOrNull()!! - 0.25f) < 0.01f)
    }
    @Test fun wavRoundTrip() {
        val f = File.createTempFile("zedoktest", ".wav"); val p = sine(220.0, 0.2)
        AudioFx.writeWav(f, p); val r = AudioFx.readWav(f)!!
        assertEquals(p.frames, r.frames); assertEquals(48000, r.rate); assertTrue(abs(p.data[0][1000] - r.data[0][1000]) < 1e-6f); f.delete()
    }
    @Test fun headerDurationMatchesDecodedLength() {
        val f = File.createTempFile("zedoktest", ".wav"); val p = sine(220.0, 0.5)
        AudioFx.writeWav(f, p)
        assertEquals(p.frames.toFloat() / p.rate, AudioFx.wavSeconds(f), 1e-4f); f.delete()
    }
    @Test fun stretchKeepsTheEndOfTheSound() {
        val o = AudioFx.process(sine(440.0, 1.0), 0f, 0f, 2f, AudioFx.MODE_STRETCH)
        val tail = o.data[0].takeLast(o.frames / 10).maxOf { abs(it) }
        assertTrue("tail is silent ($tail)", tail > 0.1f)
    }
    private fun clicks(times: List<Double>, amp: Double = 0.8, rate: Int = 48000, secs: Double = 3.0): Pcm {
        val x = FloatArray((rate * secs).toInt()); val rnd = java.util.Random(1)
        for (t in times) { val s = (t * rate).toInt(); for (i in 0 until 6000) if (s + i < x.size) x[s + i] += (amp * Math.exp(-i / 900.0) * (rnd.nextDouble() * 2 - 1)).toFloat() }
        return Pcm(rate, arrayOf(x))
    }
    @Test fun onsetsFindEachHitWithinAFewMilliseconds() {
        val times = listOf(0.30, 0.80, 1.25, 1.50, 2.20)
        val o = AudioFx.onsets(clicks(times), 0.5f)
        assertEquals(times.size, o.size)
        for (i in times.indices) assertTrue("hit $i at ${o[i] / 48000.0} s", Math.abs(o[i] / 48000.0 - times[i]) < 0.006 && o[i] / 48000.0 <= times[i] + 0.0005)
    }
    @Test fun onsetsIgnoreSilenceAndAConstantTone() {
        assertEquals(0, AudioFx.onsets(Pcm(48000, arrayOf(FloatArray(96000))), 1f).size)
        assertEquals(0, AudioFx.onsets(sine(440.0, 2.0), 1f).size)
    }
    @Test fun higherSensitivityFindsSofterHits() {
        val p = clicks(listOf(0.5, 1.0, 1.5), 0.8); val soft = clicks(listOf(0.75, 1.25), 0.06); val rnd = java.util.Random(2)   // soft hits (+7 dB) over a constant noise bed
        for (i in p.data[0].indices) p.data[0][i] += soft.data[0][i] + (0.03 * (rnd.nextDouble() * 2 - 1)).toFloat()
        val low = AudioFx.onsets(p, 0.0f).size; val high = AudioFx.onsets(p, 1.0f).size
        assertTrue("low $low high $high", low == 3 && high == 5)
    }
    @Test fun pitchDetection() {
        for (f in doubleArrayOf(110.0, 261.63, 440.0, 880.0)) {
            val hz = AudioFx.detectPitchHz(sine(f, 1.0))
            assertTrue("$f detected as $hz", abs(hz - f) < f * 0.01)
        }
        // an F with a loud second harmonic is still an F
        val p = sine(174.61, 1.0); val q = sine(349.22, 1.0); for (i in p.data[0].indices) p.data[0][i] += 0.6f * q.data[0][i]
        val hz = AudioFx.detectPitchHz(p); assertTrue("F with harmonic detected as $hz", abs(hz - 174.61) < 3.0)
    }
}
