package com.zedokmusic.model

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Radix-2 FFT with precomputed tables (in place, [n] a power of two). */
class Fft(val n: Int) {
    private val cosT = FloatArray(n / 2) { cos(2.0 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { -sin(2.0 * PI * it / n).toFloat() }
    private val rev = IntArray(n).also { r -> val bits = Integer.numberOfTrailingZeros(n); for (i in 0 until n) r[i] = Integer.reverse(i) ushr (32 - bits) }
    fun forward(re: FloatArray, im: FloatArray) {
        for (i in 0 until n) { val j = rev[i]; if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t } }
        var len = 2
        while (len <= n) {
            val half = len / 2; val step = n / len
            var i = 0
            while (i < n) {
                var k = 0
                for (j in i until i + half) {
                    val wr = cosT[k]; val wi = sinT[k]; val b = j + half
                    val xr = re[b] * wr - im[b] * wi; val xi = re[b] * wi + im[b] * wr
                    re[b] = re[j] - xr; im[b] = im[j] - xi; re[j] += xr; im[j] += xi; k += step
                }
                i += len
            }
            len = len shl 1
        }
    }
    /** Inverse (scaled by 1/n). */
    fun inverse(re: FloatArray, im: FloatArray) {
        for (i in 0 until n) im[i] = -im[i]
        forward(re, im)
        val s = 1f / n; for (i in 0 until n) { re[i] *= s; im[i] = -im[i] * s }
    }
}

/** A spectrogram: [cols] columns of [bins] levels in dB (0 dB = full-scale sine), laid out column after column. */
class Spectro(val cols: Int, val bins: Int, val rate: Int, val frames: Int, val db: FloatArray) { fun at(col: Int, bin: Int) = db[col * bins + bin] }

/** Spectral tools: spectrogram, band edits, noise reduction, de-click, high-pass. Every function returns new audio and leaves its input alone. */
object Spectral {
    private const val N = 2048
    private val hann = FloatArray(N) { (0.5 - 0.5 * cos(2.0 * PI * it / N)).toFloat() }

    /** Spectrogram of the mono mix with at most [maxCols] columns (a 1024-point window centred on each column). */
    fun spectrogram(p: Pcm, maxCols: Int = 1000, size: Int = 1024): Spectro {
        val fft = Fft(size); val cols = min(maxCols, max(1, p.frames / 256)); val bins = size / 2 + 1
        val w = FloatArray(size) { (0.5 - 0.5 * cos(2.0 * PI * it / size)).toFloat() }; val ws = w.sum()
        val out = FloatArray(cols * bins); val re = FloatArray(size); val im = FloatArray(size)
        for (c in 0 until cols) {
            val centre = ((c + 0.5) * p.frames / cols).toInt()
            for (i in 0 until size) { val k = centre - size / 2 + i; var s = 0f; if (k in 0 until p.frames) for (ch in p.data) s += ch[k]; re[i] = s / p.channels * w[i]; im[i] = 0f }
            fft.forward(re, im)
            for (b in 0 until bins) out[c * bins + b] = (20.0 * log10(2.0 * sqrt((re[b] * re[b] + im[b] * im[b]).toDouble()) / ws + 1e-7)).toFloat().coerceAtLeast(-120f)
        }
        return Spectro(cols, bins, p.rate, p.frames, out)
    }

    private fun withFft(p: Pcm, a: Int, b: Int, perFrame: (Int, FloatArray, FloatArray, FloatArray) -> Boolean): Pcm {
        val fft = Fft(N)
        return Pcm(p.rate, Array(p.channels) { c -> stftWhole(p.data[c], a, b, fft, perFrame) })
    }
    /** [stft] that also forwards the FFT before calling [perFrame] and keeps untouched frames exact by blending: the result inside [a, b] comes from the processed frames only. */
    private fun stftWhole(x: FloatArray, a: Int, b: Int, fft: Fft, perFrame: (Int, FloatArray, FloatArray, FloatArray) -> Boolean): FloatArray {
        val hop = N / 4; val n = x.size; val out = x.copyOf()
        val r0 = a.coerceIn(0, n); val r1 = b.coerceIn(r0, n); if (r1 - r0 < 8) return out
        val acc = FloatArray(r1 - r0); val wsum = FloatArray(r1 - r0)
        val re = FloatArray(N); val im = FloatArray(N); val g = FloatArray(N / 2 + 1)
        var f = r0 - N; f -= Math.floorMod(f, hop)
        while (f < r1) {
            if (f + N > r0) {
                for (i in 0 until N) { val k = f + i; re[i] = if (k in 0 until n) x[k] * hann[i] else 0f; im[i] = 0f }
                fft.forward(re, im)
                perFrame(f + N / 2, re, im, g)
                fft.inverse(re, im)
                for (i in 0 until N) { val k = f + i; if (k in r0 until r1) { val w = hann[i]; acc[k - r0] += re[i] * w; wsum[k - r0] += w * w } }
            }
            f += hop
        }
        for (i in r0 until r1) if (wsum[i - r0] > 1e-3f) out[i] = acc[i - r0] / wsum[i - r0]
        return out
    }

    /** Multiplies the part of the spectrum between [lowHz] and [highHz] by [gainDb] during [a, b) (a time and frequency selection of the spectrogram). */
    fun bandGain(p: Pcm, a: Int, b: Int, lowHz: Float, highHz: Float, gainDb: Float): Pcm {
        val g = 10f.pow(gainDb / 20f); val lo = (lowHz * N / p.rate).toInt().coerceIn(0, N / 2); val hi = (highHz * N / p.rate).toInt().coerceIn(lo, N / 2)
        return withFft(p, a, b) { centre, re, im, _ ->
            for (k in lo..hi) { re[k] *= g; im[k] *= g; if (k in 1 until N / 2) { re[N - k] *= g; im[N - k] *= g } }
            true
        }
    }

    /** The noise profile of [a, b): the average magnitude of every bin (N / 2 + 1 of them) of the frames in it. */
    fun learnNoise(p: Pcm, a: Int, b: Int): FloatArray {
        val fft = Fft(N); val prof = DoubleArray(N / 2 + 1); var cnt = 0
        val re = FloatArray(N); val im = FloatArray(N); val s = a.coerceIn(0, p.frames); val e = b.coerceIn(s, p.frames)
        var f = s
        while (f + N <= e) {
            for (i in 0 until N) { var v = 0f; for (ch in p.data) v += ch[f + i]; re[i] = v / p.channels * hann[i]; im[i] = 0f }
            fft.forward(re, im); for (k in 0..N / 2) prof[k] += (re[k] * re[k] + im[k] * im[k]).toDouble(); cnt++; f += N / 4
        }
        if (cnt == 0) return FloatArray(0)
        return FloatArray(N / 2 + 1) { sqrt(prof[it] / cnt).toFloat() }
    }

    /**
     * Spectral-subtraction noise reduction over [a, b) with a profile from [learnNoise]: bins close to the noise level are turned down by up to [reductionDb]; bins well above it are kept.
     * Gains are smoothed over time and frequency so that no "musical noise" (random bleeps) is left.
     */
    fun reduceNoise(p: Pcm, a: Int, b: Int, profile: FloatArray, reductionDb: Float): Pcm {
        if (profile.size != N / 2 + 1) return p
        val over = 1f + reductionDb / 8f; val floor = 10f.pow(-reductionDb / 20f)
        val prev = FloatArray(N / 2 + 1) { 1f }; val gain = FloatArray(N / 2 + 1)
        // each channel runs its own pass, so the smoothing state is kept per call
        val fft = Fft(N)
        return Pcm(p.rate, Array(p.channels) { c ->
            java.util.Arrays.fill(prev, 1f)
            stftWhole(p.data[c], a, b, fft) { _, re, im, _ ->
                for (k in 0..N / 2) { val m = sqrt(re[k] * re[k] + im[k] * im[k]) + 1e-12f; gain[k] = max(floor, (m - over * profile[k]) / m) }
                for (k in 0..N / 2) { val l = gain[max(0, k - 1)]; val r = gain[min(N / 2, k + 1)]; val sm = 0.25f * l + 0.5f * gain[k] + 0.25f * r; val t = max(sm, prev[k] * 0.7f); prev[k] = t; gain[k] = t }   // 3 bins and a slow release
                for (k in 0..N / 2) { re[k] *= gain[k]; im[k] *= gain[k]; if (k in 1 until N / 2) { re[N - k] *= gain[k]; im[N - k] *= gain[k] } }
                true
            }
        })
    }

    /** Repairs clicks and crackle: samples whose second difference is far above the local average are replaced by a smooth interpolation (regions of up to 48 samples). Returns the audio and the number of clicks found. */
    fun declick(p: Pcm, sensitivity: Float): Pair<Pcm, Int> {
        val k = 12f - 8f * sensitivity.coerceIn(0f, 1f)      // threshold in times the local average of |second difference|
        var count = 0
        val out = Array(p.channels) { c ->
            val x = p.data[c].copyOf(); val n = x.size
            val d = FloatArray(n); for (i in 2 until n) d[i] = abs(x[i] - 2 * x[i - 1] + x[i - 2])
            var avg = 0f; var i = 2
            val bad = BooleanArray(n)
            val win = 1024; var run = 0.0
            // running average of |d| over a centred window (a click must not raise its own threshold much: it is clipped to the average before it is added)
            val cs = DoubleArray(n + 1); for (j in 0 until n) cs[j + 1] = cs[j] + d[j]
            for (j in 2 until n) { val lo = max(0, j - win); val hi = min(n, j + win); avg = ((cs[hi] - cs[lo]) / (hi - lo)).toFloat(); if (d[j] > k * max(avg, 2e-4f) && d[j] > 0.02f) bad[j] = true }
            run = 0.0
            i = 2
            while (i < n) {
                if (!bad[i]) { i++; continue }
                var e = i; while (e + 1 < n && (bad[e + 1] || (e + 4 < n && (bad[e + 2] || bad[e + 3] || bad[e + 4])))) e++
                val s0 = max(1, i - 2); val s1 = min(n - 2, e + 1)    // the damaged samples: the second difference of x[i] involves i-2..i
                if (s1 - s0 < 48 && s0 > 2 && s1 < n - 3) {
                    val y0 = x[s0 - 1]; val y1 = x[s1 + 1]; val m0 = (x[s0 - 1] - x[s0 - 3]) / 2f; val m1 = (x[s1 + 3] - x[s1 + 1]) / 2f; val len = (s1 + 1 - (s0 - 1)).toFloat()
                    for (j in s0..s1) { val t = (j - (s0 - 1)) / len; val h00 = 2 * t * t * t - 3 * t * t + 1; val h10 = t * t * t - 2 * t * t + t; val h01 = -2 * t * t * t + 3 * t * t; val h11 = t * t * t - t * t; x[j] = h00 * y0 + h10 * len * m0 + h01 * y1 + h11 * len * m1 }
                    count++
                }
                i = e + 1
            }
            x
        }
        return Pcm(p.rate, out) to count
    }

    /** A 24 dB per octave high-pass (two 2nd-order Butterworth sections) at [hz]: removes rumble, handling noise and DC. */
    fun highpass(p: Pcm, hz: Float): Pcm {
        val w = tan(PI * hz / p.rate); val q = 0.70710678; val n = 1.0 / (1.0 + w / q + w * w)
        val b0 = n; val b1 = -2 * n; val b2 = n; val a1 = 2 * (w * w - 1) * n; val a2 = (1.0 - w / q + w * w) * n
        return Pcm(p.rate, Array(p.channels) { c ->
            val x = p.data[c].copyOf()
            repeat(2) { var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
                for (i in x.indices) { val xi = x[i].toDouble(); val y = b0 * xi + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2; x2 = x1; x1 = xi; y2 = y1; y1 = y; x[i] = y.toFloat() } }
            x
        })
    }
}
