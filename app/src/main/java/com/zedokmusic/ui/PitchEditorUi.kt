package com.zedokmusic.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.zedokmusic.engine.NativeEngine
import com.zedokmusic.model.AudioPreview
import com.zedokmusic.model.ClipM
import com.zedokmusic.model.DawViewModel
import com.zedokmusic.model.Pcm
import com.zedokmusic.model.PitchModel
import com.zedokmusic.model.PitchNote
import com.zedokmusic.model.Theory
import com.zedokmusic.model.TrackM
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Pitch of a clip as notes: tracked (YIN), edited (drag a note, correct to the project scale, flatten vibrato) and re-synthesised with PSOLA, which keeps the formants. */
@Composable
fun PitchEditor(vm: DawViewModel, t: TrackM, c: ClipM, onClose: () -> Unit) {
    val color = t.color; val scope = rememberCoroutineScope()
    var pcm by remember { mutableStateOf<Pcm?>(null) }
    var track by remember { mutableStateOf<FloatArray?>(null) }    // [hop, f0...]
    var failed by remember { mutableStateOf(false) }
    val notes = remember { mutableStateListOf<PitchNote>() }
    var selected by remember { mutableIntStateOf(-1) }
    var speed by remember { mutableFloatStateOf(60f) }; var flatten by remember { mutableFloatStateOf(0f) }; var strength by remember { mutableFloatStateOf(1f) }
    var busy by remember { mutableStateOf("") }
    var viewStart by remember { mutableFloatStateOf(0f) }; var viewLen by remember { mutableFloatStateOf(0f) }
    var playFrame by remember { mutableIntStateOf(-1) }
    val preview = remember { AudioPreview() }
    DisposableEffect(Unit) { onDispose { preview.stop() } }
    LaunchedEffect(Unit) { while (true) { playFrame = if (preview.playing) preview.startFrame + preview.position else -1; delay(40) } }
    LaunchedEffect(c) {
        busy = "Analysing the pitch…"
        withContext(Dispatchers.Default) {
            val p = vm.clipAudio(c)
            if (p == null) { failed = true } else {
                val mono = FloatArray(p.frames) { i -> var s = 0f; for (ch in p.data) s += ch[i]; s / p.channels }
                val tr = NativeEngine.pitchTrack(mono, p.rate)
                if (tr == null || tr.size < 10) failed = true else {
                    val f0 = tr.copyOfRange(1, tr.size)
                    val found = PitchModel.segment(f0)
                    withContext(Dispatchers.Main) { pcm = p; track = tr; notes.clear(); notes.addAll(found); viewLen = f0.size.toFloat() }
                }
            }
        }
        busy = ""
    }
    val tr = track; val f0 = remember(tr) { tr?.copyOfRange(1, tr.size) ?: FloatArray(0) }; val hop = tr?.get(0)?.toInt() ?: 240; val rate = pcm?.rate ?: 48000
    val nf = f0.size
    fun clampView() { if (nf <= 0) return; viewLen = viewLen.coerceIn(min(40f, nf.toFloat()), nf.toFloat()); viewStart = viewStart.coerceIn(0f, max(0f, nf - viewLen)) }
    val scaleRoot = vm.scaleRoot; val scaleType = vm.scaleType
    /** Renders the corrected audio. */
    suspend fun render(): Pcm? = withContext(Dispatchers.Default) {
        val p = pcm ?: return@withContext null; val trk = track ?: return@withContext null
        val ratio = PitchModel.ratioCurve(f0, notes, hop, p.rate, speed, flatten)
        val inter = FloatArray(p.frames * p.channels); for (ch in 0 until p.channels) { val d = p.data[ch]; for (i in 0 until p.frames) inter[i * p.channels + ch] = d[i] }
        val out = NativeEngine.psola(inter, p.channels, p.rate, trk, ratio) ?: return@withContext null
        Pcm(p.rate, Array(p.channels) { ch -> FloatArray(p.frames) { i -> out[i * p.channels + ch] } })
    }
    val anyChange = notes.any { it.shifted } || flatten > 0.001f
    val label = Theory.label(scaleRoot, scaleType)

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = Zk.bg) {
            Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Pitch · " + java.io.File(c.src).nameWithoutExtension, color = Zk.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.weight(1f))
                    Text(if (busy.isNotEmpty()) busy else if (failed) "Could not analyse this audio." else "${notes.size} notes", color = Zk.dim, fontSize = 12.sp)
                    PChip(if (playFrame >= 0) "Stop" else "Preview", playFrame >= 0, pcm != null && busy.isEmpty()) {
                        if (playFrame >= 0) preview.stop() else scope.launch { busy = "Rendering…"; val o = render(); busy = ""; if (o != null) preview.play(o, 0, o.frames) }
                    }
                    PChip("Cancel", false) { onClose() }
                    PChip("Apply", true, pcm != null && busy.isEmpty() && anyChange) {
                        scope.launch { busy = "Rendering…"; val o = render(); busy = ""; if (o != null) { vm.replaceClipAudio(t, c, o); onClose() } else vm.message = "Could not render the corrected audio." }
                    }
                }
                Canvas(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(8.dp)).background(Zk.panel).pointerInput(nf, notes.size) {
                    detectTapGestures(onTap = { o ->
                        val pt = (viewStart + o.x / size.width * viewLen).toInt(); selected = notes.indexOfFirst { pt >= it.first && pt <= it.last }
                    })
                }.pointerInput(nf, notes.size) {
                    var span = 14f
                    detectDragGestures(onDragEnd = { if (selected in notes.indices) notes[selected].target = notes[selected].target.roundToInt().toFloat() }, onDragStart = { o ->
                        var a = 1000f; var b = -1000f; for (n in notes) { a = min(a, min(n.midi, n.target)); b = max(b, max(n.midi, n.target)) }
                        if (a > b) { a = 55f; b = 70f }; a -= 3f; b += 3f; span = max(14f, b - a)
                        val pt = (viewStart + o.x / size.width * viewLen).toInt(); selected = notes.indexOfFirst { pt >= it.first && pt <= it.last }
                    }) { ch, d ->
                        val i = selected; if (i in notes.indices) { ch.consume(); val dy = -d.y / size.height * span; notes[i].target = notes[i].target + dy }
                    }
                }) {
                    if (nf == 0) return@Canvas
                    var a = 1000f; var b = -1000f; for (n in notes) { a = min(a, min(n.midi, n.target)); b = max(b, max(n.midi, n.target)) }; if (a > b) { a = 55f; b = 70f }; a -= 3f; b += 3f; if (b - a < 14f) { val m = (a + b) / 2; a = m - 7f; b = m + 7f }
                    val span = b - a
                    fun yOf(m: Float) = size.height * (1f - (m - a) / span)
                    fun xOf(p: Float) = (p - viewStart) / viewLen * size.width
                    for (m in a.toInt()..b.toInt() + 1) {   // semitone lanes: scale notes brighter, C lines marked
                        val inS = Theory.inScale(m, scaleRoot, scaleType)
                        drawRect(if (inS) Zk.line.copy(alpha = .30f) else Color.Transparent, Offset(0f, yOf(m + 0.5f)), Size(size.width, yOf(m - 0.5f) - yOf(m + 0.5f)))
                        if (m % 12 == 0) drawLine(Zk.line, Offset(0f, yOf(m - 0.5f)), Offset(size.width, yOf(m - 0.5f)), 1.5f)
                    }
                    // the tracked pitch, thin
                    val path = Path(); var pen = false
                    for (p in max(0, viewStart.toInt() - 1)..min(nf - 1, (viewStart + viewLen).toInt() + 1)) { if (f0[p] <= 0f) { pen = false; continue }; val x = xOf(p.toFloat()); val y = yOf(PitchModel.midiOf(f0[p])); if (!pen) { path.moveTo(x, y); pen = true } else path.lineTo(x, y) }
                    drawPath(path, Zk.dim, style = Stroke(1.5f))
                    for ((i, n) in notes.withIndex()) {
                        val x0 = xOf(n.first.toFloat()); val x1 = xOf(n.last.toFloat() + 1f); val h = max(6f, size.height / span * 0.8f)
                        if (n.shifted) drawRoundRect(Zk.dim.copy(alpha = .35f), Offset(x0, yOf(n.midi) - h / 2), Size(x1 - x0, h), CornerRadius(5f))
                        drawRoundRect(if (i == selected) Color.White else color, Offset(x0, yOf(n.target) - h / 2), Size(x1 - x0, h), CornerRadius(5f), alpha = if (n.shifted || i == selected) 0.95f else 0.65f)
                    }
                    if (playFrame >= 0) { val x = xOf(playFrame.toFloat() / hop); drawLine(Color(0xFFFFD54F), Offset(x, 0f), Offset(x, size.height), 2.5f) }
                }
                if (pcm != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PChip("−", false) { val mid = viewStart + viewLen / 2; viewLen *= 1.6f; viewStart = mid - viewLen / 2; clampView() }
                        PChip("+", false) { val mid = viewStart + viewLen / 2; viewLen /= 1.6f; viewStart = mid - viewLen / 2; clampView() }
                        PChip("Fit", false) { viewLen = nf.toFloat(); viewStart = 0f; clampView() }
                        Slider(if (nf - viewLen > 1f) viewStart / (nf - viewLen) else 0f, { viewStart = it * max(0f, nf - viewLen) }, Modifier.weight(1f), enabled = nf - viewLen > 1f, colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color))
                        Text(if (selected in notes.indices) { val n = notes[selected]; "note ${Theory.name(n.midi.roundToInt())} → %+.2f st".format(n.target - n.midi) } else "tap a note", color = Zk.dim, fontSize = 12.sp)
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        PChip("−1", false, selected in notes.indices) { notes[selected].target = notes[selected].target - 1f }
                        PChip("+1", false, selected in notes.indices) { notes[selected].target = notes[selected].target + 1f }
                        PChip("Round", false, selected in notes.indices) { notes[selected].target = notes[selected].target.roundToInt().toFloat() }
                        PChip("Original", false, selected in notes.indices) { notes[selected].target = notes[selected].midi }
                        PChip("To scale", false, selected in notes.indices) { notes[selected].target = PitchModel.nearestInScale(notes[selected].midi, scaleRoot, scaleType) }
                        PChip("Correct all to $label", false, notes.isNotEmpty() && scaleType > 0) { PitchModel.correctToScale(notes, scaleRoot, scaleType, strength) }
                        PChip("Reset all", false, notes.isNotEmpty()) { notes.forEach { it.target = it.midi }; flatten = 0f }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Strength", color = Zk.dim, fontSize = 11.sp, modifier = Modifier.width(66.dp)); Slider(strength, { strength = it }, Modifier.weight(1f), colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color)); Text("${(strength * 100).roundToInt()}%", color = Zk.text, fontSize = 11.sp, modifier = Modifier.width(40.dp))
                        Text("Retune", color = Zk.dim, fontSize = 11.sp, modifier = Modifier.width(52.dp)); Slider(speed, { speed = it }, Modifier.weight(1f), valueRange = 0f..400f, colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color)); Text("${speed.roundToInt()} ms", color = Zk.text, fontSize = 11.sp, modifier = Modifier.width(52.dp))
                        Text("Flatten", color = Zk.dim, fontSize = 11.sp, modifier = Modifier.width(50.dp)); Slider(flatten, { flatten = it }, Modifier.weight(1f), colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color)); Text("${(flatten * 100).roundToInt()}%", color = Zk.text, fontSize = 11.sp, modifier = Modifier.width(40.dp))
                    }
                }
                Text("Grey line: the tracked pitch. Bars: the notes found; drag a bar up or down to change its pitch (ghost bar = where it was). Strength sets how far Correct all moves notes toward the project scale; Retune is how fast the pitch glides to its target (0 = instant, robotic); Flatten removes vibrato and drift. Works on one voice or one instrument at a time; the formants (the character of the voice) are kept. Apply replaces what the clip plays (undo restores it).",
                    color = Zk.dim, fontSize = 10.sp)
            }
        }
    }
}

@Composable private fun PChip(text: String, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) Zk.accent else Zk.panel2).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(text, color = if (on) Color.Black else if (enabled) Zk.text else Zk.dim.copy(alpha = .5f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
