package com.zedokmusic.model

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/** Plays a range of a [Pcm] once, for the audio editor (separate from the song engine). */
class AudioPreview {
    private var track: AudioTrack? = null
    private var total = 0; private var base = 0
    val playing get() = track?.let { it.playState == AudioTrack.PLAYSTATE_PLAYING && it.playbackHeadPosition < total } ?: false
    /** Frames played since [play] (clamped to the range). */
    val position get() = track?.let { minOf(it.playbackHeadPosition, total) } ?: 0
    val startFrame get() = base

    fun play(p: Pcm, a: Int, b: Int) {
        stop()
        val s = a.coerceIn(0, p.frames); val e = b.coerceIn(s, p.frames); val n = e - s; if (n < 16) return
        val ch = if (p.channels >= 2) 2 else 1
        val inter = FloatArray(n * ch); for (c in 0 until ch) { val d = p.data[minOf(c, p.channels - 1)]; for (i in 0 until n) inter[i * ch + c] = d[s + i] }
        val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(p.rate).setChannelMask(if (ch == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO).build()
        val t = try {
            AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(fmt).setBufferSizeInBytes(inter.size * 4).setTransferMode(AudioTrack.MODE_STATIC).build()
        } catch (_: Throwable) { return }
        t.write(inter, 0, inter.size, AudioTrack.WRITE_BLOCKING)
        total = n; base = s; track = t; t.play()
    }
    fun stop() { track?.let { runCatching { it.stop() }; runCatching { it.release() } }; track = null; total = 0 }
}
