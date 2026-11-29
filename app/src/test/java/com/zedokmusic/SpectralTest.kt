package com.zedokmusic

import com.zedokmusic.model.Fft
import com.zedokmusic.model.Pcm
import com.zedokmusic.model.Spectral
import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class SpectralTest {
    private val R = 48000
    private fun sine(hz: Double, secs: Double, amp: Double = 0.3) = FloatArray((R * secs).toInt()) { (amp * sin(2 * PI * hz * it / R)).toFloat() }
    private fun mix(vararg x: FloatArray) = FloatArray(x[0].size) { i -> var s = 0f; for (a in x) s += a[i]; s }
    private fun noise(n: Int, amp: Double, seed: Long = 1): FloatArray { val r = Random(seed); return FloatArray(n) { (amp * (r.nextDouble() * 2 - 1)).toFloat() } }
    private fun rms(x: FloatArray, a: Int = 0, b: Int = x.size): Double { var s = 0.0; for (i in a until b) s += x[i].toDouble() * x[i]; return sqrt(s / (b - a)) }
    private fun db(x: Double) = 20 * log10(x + 1e-12)
    private fun pcm(x: FloatArray) = Pcm(R, arrayOf(x))
    /** level of a tone in a signal (rms of the part correlated with that frequency) */
    private fun toneLevel(x: FloatArray, hz: Double, a: Int = 0, b: Int = x.size): Double { var c = 0.0; var s = 0.0; for (i in a until b) { c += x[i] * Math.cos(2 * PI * hz * i / R); s += x[i] * sin(2 * PI * hz * i / R) }; return 2 * sqrt(c * c + s * s) / (b - a) }

    @Test fun fftOfASineHasOnePeak() {
        val f = Fft(1024); val re = FloatArray(1024) { sin(2 * PI * 64 * it / 1024).toFloat() }; val im = FloatArray(1024)
        f.forward(re, im); var best = 0; for (k in 1 until 512) if (re[k] * re[k] + im[k] * im[k] > re[best] * re[best] + im[best] * im[best]) best = k
        assertEquals(64, best)
        f.inverse(re, im); for (i in 0 until 1024) assertEquals(sin(2 * PI * 64 * i / 1024).toFloat(), re[i], 1e-3f)
    }
    @Test fun spectrogramPutsTheToneInTheRightBin() {
        val s = Spectral.spectrogram(pcm(sine(3000.0, 1.0, 0.5)), 50)
        var best = 0; for (b in 1 until s.bins) if (s.at(20, b) > s.at(20, best)) best = b
        assertEquals(3000.0, best * R / 1024.0, 60.0); assertEquals(-6.0, s.at(20, best).toDouble(), 2.0)   // 0.5 amplitude = -6 dB
    }
    @Test fun bandGainRemovesOnlyTheBand() {
        val x = mix(sine(500.0, 1.0), sine(3000.0, 1.0)); val o = Spectral.bandGain(pcm(x), 0, x.size, 2000f, 4000f, -60f).data[0]
        assertTrue(db(toneLevel(o, 3000.0, 8000, 40000) / toneLevel(x, 3000.0, 8000, 40000)) < -40)
        assertEquals(0.0, db(toneLevel(o, 500.0, 8000, 40000) / toneLevel(x, 500.0, 8000, 40000)), 0.5)
    }
    @Test fun bandGainOnlyActsInTheTimeRange() {
        val x = sine(3000.0, 1.0); val o = Spectral.bandGain(pcm(x), 16000, 32000, 2000f, 4000f, -60f).data[0]
        assertTrue(db(rms(o, 20000, 28000) / rms(x, 20000, 28000)) < -40)
        assertEquals(0.0, db(rms(o, 2000, 12000) / rms(x, 2000, 12000)), 0.3); assertEquals(0.0, db(rms(o, 38000, 46000) / rms(x, 38000, 46000)), 0.3)
    }
    @Test fun noiseReductionKeepsTheToneAndLowersTheNoise() {
        val n = noise(R * 3, 0.05); val t = sine(1000.0, 3.0, 0.3)
        val x = FloatArray(n.size) { n[it] + if (it >= R) t[it] else 0f }     // the first second is noise only
        val prof = Spectral.learnNoise(pcm(x), 0, R); val o = Spectral.reduceNoise(pcm(x), 0, x.size, prof, 18f).data[0]
        assertEquals(0.0, db(toneLevel(o, 1000.0, R + 8000, 3 * R - 8000) / toneLevel(x, 1000.0, R + 8000, 3 * R - 8000)), 1.5)
        val before = rms(x, 6000, R - 6000); val after = rms(o, 6000, R - 6000); assertTrue("noise only: ${db(after / before)} dB", db(after / before) < -12)
    }
    @Test fun noiseReductionWithAWrongProfileSizeDoesNothing() { val p = pcm(noise(10000, 0.1)); assertSame(p, Spectral.reduceNoise(p, 0, 10000, FloatArray(5), 12f)) }
    @Test fun declickRepairsSpikesAndLeavesCleanAudioAlone() {
        val clean = sine(440.0, 1.0, 0.3); val x = clean.copyOf()
        for (p in intArrayOf(5000, 12000, 20000, 31000, 40000)) { x[p] += 0.8f; x[p + 1] -= 0.6f; x[p + 2] += 0.5f }
        val (o, n) = Spectral.declick(pcm(x), 0.5f)
        assertEquals(5, n); var worst = 0f; for (i in 100 until x.size - 100) worst = maxOf(worst, abs(o.data[0][i] - clean[i])); assertTrue("worst $worst", worst < 0.03f)
        val (o2, n2) = Spectral.declick(pcm(clean), 0.5f); assertEquals(0, n2); for (i in clean.indices) assertEquals(clean[i], o2.data[0][i], 0f)
    }
    @Test fun highpassCutsRumbleAndKeepsTheRest() {
        val x = mix(sine(20.0, 1.0, 0.3), sine(1000.0, 1.0, 0.3)); val o = Spectral.highpass(pcm(x), 80f).data[0]
        assertTrue(db(toneLevel(o, 20.0, 20000, 40000) / 0.3) < -30)
        assertEquals(0.0, db(toneLevel(o, 1000.0, 20000, 40000) / 0.3), 0.3)
    }
}
