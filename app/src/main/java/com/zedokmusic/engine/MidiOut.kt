package com.zedokmusic.engine

import android.content.Context
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiInputPort
import android.media.midi.MidiManager
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.zedokmusic.model.MidiSync
import com.zedokmusic.model.NoteM

/** USB MIDI output: opens the first input port of a device (the port that receives data from us). Sending is safe from any thread. */
class MidiOut(private val ctx: Context, private val shared: () -> List<Pair<String, MidiDevice>> = { emptyList() }) {
    private val handler = Handler(Looper.getMainLooper())
    private val mm = ctx.getSystemService(Context.MIDI_SERVICE) as MidiManager?
    private var dev: MidiDevice? = null
    private var owned = true      // false when the device belongs to MIDI input (Bluetooth): it is not closed here
    @Volatile private var port: MidiInputPort? = null
    /** Devices that can receive MIDI. */
    val devices = mutableStateListOf<String>()
    var connectedName by mutableStateOf<String?>(null); private set
    var status by mutableStateOf("")
    val connected get() = port != null

    private fun nameOf(i: MidiDeviceInfo): String = i.properties.getString(MidiDeviceInfo.PROPERTY_NAME) ?: i.properties.getString(MidiDeviceInfo.PROPERTY_PRODUCT) ?: "MIDI device ${i.id}"

    fun refresh() {
        val m = mm ?: return
        devices.clear(); for (i in m.devices) if (i.inputPortCount > 0) devices.add(nameOf(i))
        for ((n, _) in shared()) if (n !in devices) devices.add(n)
    }
    fun connect(name: String) {
        val m = mm ?: return
        disconnect()
        shared().firstOrNull { it.first == name }?.let { (_, d) ->      // already open for input (Bluetooth): use its input port
            val p = d.openInputPort(0)
            if (p == null) { status = "$name has no port to send to"; return }
            dev = d; owned = false; port = p; connectedName = name; status = "Sending to $name"; return
        }
        owned = true
        val info = m.devices.firstOrNull { it.inputPortCount > 0 && nameOf(it) == name } ?: run { status = "$name is not plugged in."; return }
        m.openDevice(info, { d ->
            if (d == null) { status = "Could not open $name"; return@openDevice }
            val p = d.openInputPort(0)
            if (p == null) { d.close(); status = "$name has no port to send to"; return@openDevice }
            dev = d; port = p; connectedName = name; status = "Sending to $name"
        }, handler)
    }
    fun disconnect() { val p = port; port = null; runCatching { p?.close() }; if (owned) runCatching { dev?.close() }; dev = null; owned = true; connectedName = null }

    /** Sends [bytes] at [nanoTime] (System.nanoTime() clock; 0 = now). */
    fun send(bytes: ByteArray, nanoTime: Long = 0L) { runCatching { port?.send(bytes, 0, bytes.size, nanoTime) } }
}

/**
 * Sends the clock (24 per quarter note), Start / Continue / Stop with the song position, and the notes of one track to a [MidiOut], while the song plays.
 * A thread runs about every 3 ms and schedules what falls in the next 30 ms with timestamps, so the jitter of the thread does not reach the device.
 * The beat comes from the engine's play position, which is what the engine has rendered: with a big audio buffer the sound comes a little after the MIDI.
 */
class MidiOutDriver(
    private val out: MidiOut,
    private val isPlaying: () -> Boolean,
    private val position: () -> Long,
    private val beatOf: (Double) -> Double,
    private val framesOf: (Double) -> Double,
    private val loopEnd: () -> Double?,
    private val clockOn: () -> Boolean,
    /** The track to send: its id (to notice a change) and notes, or null for none. */
    private val notesOf: () -> Pair<Int, List<NoteM>>?,
    private val channel: () -> Int,
) {
    @Volatile private var run = false
    private var thread: Thread? = null
    private val rate = 48000.0

    fun start() {
        if (run) return
        run = true
        thread = Thread({ loop() }, "midi-out").also { it.isDaemon = true; it.start() }
    }
    fun stop() { run = false; thread?.interrupt(); thread = null }

    private fun loop() {
        var wasPlaying = false; var lastBeat = 0.0; var nextTick = 0; var cursor = 0.0; var trackId = -1; var ch = 0
        var sentClock = false
        while (run) {
            try { Thread.sleep(3) } catch (_: InterruptedException) { break }
            if (!out.connected) { wasPlaying = false; continue }
            val playing = isPlaying()
            val pos = position(); val now = System.nanoTime()
            val beat = beatOf(pos.toDouble())
            if (playing && !wasPlaying) {
                wasPlaying = true; lastBeat = beat; cursor = beat; nextTick = MidiSync.ticks(beat, beat + 100.0).first
                sentClock = clockOn()
                if (sentClock) { out.send(MidiSync.songPosition(beat)); out.send(byteArrayOf((if (beat < 0.01) MidiSync.START else MidiSync.CONTINUE).toByte())) }
            } else if (!playing && wasPlaying) {
                wasPlaying = false
                if (sentClock) out.send(byteArrayOf(MidiSync.STOP.toByte()))
                out.send(MidiSync.allNotesOff(ch))
                continue
            }
            if (!playing) continue
            if (beat < lastBeat - 0.01) {            // the loop started over, or the playhead was moved
                out.send(MidiSync.allNotesOff(ch)); cursor = beat; nextTick = MidiSync.ticks(beat, beat + 100.0).first
                if (sentClock) { out.send(MidiSync.songPosition(beat)); out.send(byteArrayOf(MidiSync.CONTINUE.toByte())) }
            }
            lastBeat = beat
            var horizon = beatOf(pos + 0.03 * rate)
            loopEnd()?.let { if (beat < it && horizon > it) horizon = it }
            fun stamp(b: Double) = now + ((framesOf(b) - pos) / rate * 1e9).toLong().coerceAtLeast(0L)
            if (sentClock) {
                val end = MidiSync.ticks(0.0, horizon).last + 1
                for (k in nextTick until end) out.send(byteArrayOf(MidiSync.CLOCK.toByte()), stamp(k / 24.0))
                nextTick = maxOf(nextTick, end)
            }
            val sel = notesOf()
            if (sel == null || sel.first != trackId) { if (trackId != -1) out.send(MidiSync.allNotesOff(ch)); trackId = sel?.first ?: -1 }
            if (sel != null) {
                ch = channel()
                for (ev in MidiSync.noteEvents(sel.second, cursor, horizon, ch)) out.send(ev.bytes, stamp(ev.beat))
            }
            cursor = horizon
        }
    }
}
