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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.zedokmusic.model.AudioEdit
import com.zedokmusic.model.AudioPreview
import com.zedokmusic.model.ClipM
import com.zedokmusic.model.DawViewModel
import com.zedokmusic.model.Pcm
import com.zedokmusic.model.Spectral
import com.zedokmusic.model.Spectro
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import com.zedokmusic.model.TrackM
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private val clipboard = object { var pcm: Pcm? = null }   // survives from one clip to another

/** Full-screen audio editor: waveform, selection, cut / copy / paste / delete, silence, reverse, fades, gain, normalize, DC offset; "Apply" puts the result in the clip (one undo step). */
@Composable
fun AudioEditor(vm: DawViewModel, t: TrackM, c: ClipM, onClose: () -> Unit) {
    val color = t.color
    val loaded by produceState<Pcm?>(null, c) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { vm.clipAudio(c) } }
    var pcm by remember { mutableStateOf<Pcm?>(null) }
    LaunchedEffect(loaded) { if (pcm == null) pcm = loaded }
    val undo = remember { mutableStateListOf<Pcm>() }; val redo = remember { mutableStateListOf<Pcm>() }
    var selA by remember { mutableIntStateOf(0) }; var selB by remember { mutableIntStateOf(0) }       // a == b: a cursor, nothing selected
    var viewStart by remember { mutableFloatStateOf(0f) }; var viewLen by remember { mutableFloatStateOf(0f) }
    var fadeShape by remember { mutableIntStateOf(0) }
    val preview = remember { AudioPreview() }
    var showSpec by remember { mutableStateOf(false) }
    var fLo by remember { mutableFloatStateOf(0f) }; var fHi by remember { mutableFloatStateOf(0f) }      // frequency selection of the spectrogram (Hz), 0 / 0 = none
    var noiseProf by remember { mutableStateOf<FloatArray?>(null) }
    var reduceDb by remember { mutableFloatStateOf(15f) }; var hpHz by remember { mutableFloatStateOf(80f) }
    var working by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var canvasW by remember { mutableIntStateOf(0) }; var canvasH by remember { mutableIntStateOf(0) }
    var playFrame by remember { mutableIntStateOf(-1) }
    DisposableEffect(Unit) { onDispose { preview.stop() } }
    LaunchedEffect(Unit) { while (true) { playFrame = if (preview.playing) preview.startFrame + preview.position else -1; delay(40) } }
    val p = pcm
    if (p != null && viewLen <= 0f) viewLen = p.frames.toFloat().coerceAtLeast(64f)
    val total = p?.frames ?: 0
    fun lo() = min(selA, selB)
    fun hi() = max(selA, selB)
    fun hasSel() = hi() - lo() >= 2
    fun clampView() { if (total <= 0) return; viewLen = viewLen.coerceIn(min(64f, total.toFloat()), total.toFloat()); viewStart = viewStart.coerceIn(0f, max(0f, total - viewLen)) }
    /** Runs [f] on the audio: the old audio goes on the undo stack. */
    fun edit(f: (Pcm) -> Pcm) { val cur = pcm ?: return; val n = f(cur); if (n === cur) return; undo.add(cur); if (undo.size > 12) undo.removeAt(0); redo.clear(); pcm = n; clampView() }
    fun a0() = if (hasSel()) lo() else 0
    fun b0() = if (hasSel()) hi() else total
    /** Like [edit] for the slow spectral tools: computed off the main thread. */
    fun editAsync(label: String, f: (Pcm) -> Pcm?) {
        val cur = pcm ?: return; if (working.isNotEmpty()) return
        working = label
        scope.launch { val n = withContext(Dispatchers.Default) { runCatching { f(cur) }.getOrNull() }; working = ""; if (n != null && n !== cur) { undo.add(cur); if (undo.size > 12) undo.removeAt(0); redo.clear(); pcm = n } }
    }
    val spectro by produceState<Spectro?>(null, pcm, showSpec) { value = if (showSpec && pcm != null) withContext(Dispatchers.Default) { Spectral.spectrogram(pcm!!, 1200) } else null }
    val nyq = (p?.rate ?: 48000) / 2f
    fun hzAt(y: Float, h: Float) = 30f * Math.pow((nyq / 30f).toDouble(), (1f - y / h).toDouble().coerceIn(0.0, 1.0)).toFloat()
    fun yAt(hz: Float, h: Float) = h * (1f - (Math.log((hz.coerceAtLeast(30f) / 30f).toDouble()) / Math.log((nyq / 30f).toDouble())).toFloat())
    fun secs(f: Int) = if (p == null) "0.000" else "%.3f".format(f / p.rate.toFloat())

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = Zk.bg) {
            Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(java.io.File(c.src).nameWithoutExtension, color = Zk.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.weight(1f))
                    Text(if (p == null) "" else if (hasSel()) "sel ${secs(lo())} → ${secs(hi())} s  (${secs(hi() - lo())} s)" else "cursor ${secs(selA)} s · ${secs(total)} s total", color = Zk.dim, fontSize = 12.sp)
                    EChip("Undo", false, undo.isNotEmpty()) { val cur = pcm; if (cur != null && undo.isNotEmpty()) { redo.add(cur); pcm = undo.removeAt(undo.size - 1); clampView() } }
                    EChip("Redo", false, redo.isNotEmpty()) { val cur = pcm; if (cur != null && redo.isNotEmpty()) { undo.add(cur); pcm = redo.removeAt(redo.size - 1); clampView() } }
                    EChip("Cancel", false) { onClose() }
                    EChip("Apply", true, undo.isNotEmpty()) { val cur = pcm; if (cur != null) vm.replaceClipAudio(t, c, cur); onClose() }
                }
                Canvas(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(8.dp)).background(Zk.panel).onSizeChanged { canvasW = it.width; canvasH = it.height }.pointerInput(p != null) {
                    fun frameAt(x: Float) = (viewStart + x / size.width * viewLen).toInt().coerceIn(0, total)
                    detectTapGestures(onTap = { o -> selA = frameAt(o.x); selB = selA }, onDoubleTap = { selA = 0; selB = total })
                }.pointerInput(p != null) {
                    fun frameAt(x: Float) = (viewStart + x / size.width * viewLen).toInt().coerceIn(0, total)
                    detectDragGestures(onDragStart = { o -> selA = frameAt(o.x); selB = selA; if (showSpec) { fLo = hzAt(o.y, size.height.toFloat()); fHi = fLo } }) { ch, _ -> ch.consume(); selB = frameAt(ch.position.x); if (showSpec) fHi = hzAt(ch.position.y, size.height.toFloat()) }
                }) {
                    val d = pcm ?: return@Canvas
                    val sg = spectro
                    if (showSpec && sg != null) {
                        val cw = max(1, size.width.toInt() / 3); val ch = max(1, size.height.toInt() / 3)
                        val px = IntArray(cw * ch)
                        for (yy in 0 until ch) { val hz = hzAt(yy.toFloat() * 3f, size.height); val bin = (hz * 1024f / d.rate).toInt().coerceIn(0, sg.bins - 1)
                            for (xx in 0 until cw) { val fr = viewStart + (xx + .5f) / cw * viewLen; val col = (fr / d.frames * sg.cols).toInt().coerceIn(0, sg.cols - 1); px[yy * cw + xx] = heat(sg.at(col, bin)) } }
                        drawImage(android.graphics.Bitmap.createBitmap(px, cw, ch, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap(), dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()))
                        if (hasSel()) { val x0 = (lo() - viewStart) / viewLen * size.width; val x1 = (hi() - viewStart) / viewLen * size.width
                            if (abs(fHi - fLo) > 1f) { val y0 = yAt(max(fLo, fHi), size.height); val y1 = yAt(min(fLo, fHi), size.height); drawRect(Color.White.copy(alpha = .22f), Offset(x0, y0), Size(x1 - x0, y1 - y0)); drawRect(Color.White, Offset(x0, y0), Size(x1 - x0, y1 - y0), style = androidx.compose.ui.graphics.drawscope.Stroke(2f)) }
                            else { drawLine(Color.White, Offset(x0, 0f), Offset(x0, size.height), 2f); drawLine(Color.White, Offset(x1, 0f), Offset(x1, size.height), 2f) } }
                        for (f in floatArrayOf(100f, 1000f, 10000f)) if (f < nyq) { val y = yAt(f, size.height); drawLine(Color.White.copy(alpha = .25f), Offset(0f, y), Offset(size.width, y), 1f) }
                        if (playFrame >= 0) { val x = (playFrame - viewStart) / viewLen * size.width; drawLine(Color(0xFFFFD54F), Offset(x, 0f), Offset(x, size.height), 2.5f) }
                        return@Canvas
                    }
                    val w = size.width.toInt().coerceAtLeast(1); val mid = size.height / 2; val amp = size.height / 2 * 0.95f
                    if (hasSel()) { val x0 = (lo() - viewStart) / viewLen * size.width; val x1 = (hi() - viewStart) / viewLen * size.width; drawRect(color.copy(alpha = .28f), Offset(x0, 0f), Size(x1 - x0, size.height)) }
                    drawLine(Zk.line, Offset(0f, mid), Offset(size.width, mid), 1f)
                    for (px in 0 until w) {
                        val f0 = (viewStart + px * viewLen / w).toInt().coerceIn(0, d.frames); val f1 = (viewStart + (px + 1) * viewLen / w).toInt().coerceIn(f0, d.frames)
                        if (f0 >= d.frames) break
                        var lo = 0f; var hi = 0f; val step = max(1, (f1 - f0) / 48)
                        var i = f0; while (i < max(f1, f0 + 1) && i < d.frames) { for (ch in d.data) { val v = ch[i]; if (v < lo) lo = v; if (v > hi) hi = v }; i += step }
                        drawLine(color, Offset(px + .5f, mid - hi.coerceAtMost(1f) * amp), Offset(px + .5f, max(mid - lo.coerceAtLeast(-1f) * amp, mid - hi * amp + 1f)), 1f)
                    }
                    if (!hasSel()) { val x = (selA - viewStart) / viewLen * size.width; drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 2f) }
                    if (playFrame >= 0) { val x = (playFrame - viewStart) / viewLen * size.width; drawLine(Color(0xFFFFD54F), Offset(x, 0f), Offset(x, size.height), 2.5f) }
                }
                if (p == null) Text("Reading the audio…", color = Zk.dim, fontSize = 12.sp)
                else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    EChip("−", false) { val mid = viewStart + viewLen / 2; viewLen *= 2f; viewStart = mid - viewLen / 2; clampView() }
                    EChip("+", false) { val mid = viewStart + viewLen / 2; viewLen /= 2f; viewStart = mid - viewLen / 2; clampView() }
                    EChip("Fit", false) { viewLen = total.toFloat(); viewStart = 0f; clampView() }
                    EChip("Zoom sel", false, hasSel()) { viewStart = lo().toFloat(); viewLen = (hi() - lo()).toFloat(); clampView() }
                    Slider(if (total - viewLen > 1f) viewStart / (total - viewLen) else 0f, { viewStart = it * max(0f, total - viewLen) }, Modifier.weight(1f), enabled = total - viewLen > 1f,
                        colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color))
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    EChip(if (playFrame >= 0) "Stop" else "Play", playFrame >= 0, p != null) { if (playFrame >= 0) preview.stop() else p?.let { preview.play(it, if (hasSel()) lo() else selA, if (hasSel()) hi() else total) } }
                    EChip(if (showSpec) "Waveform" else "Spectrum", showSpec, p != null) { showSpec = !showSpec; if (!showSpec) { fLo = 0f; fHi = 0f } }
                    EChip("All", false, p != null) { selA = 0; selB = total; fLo = 0f; fHi = 0f }
                    EChip("Snap", false, hasSel()) { p?.let { selA = AudioEdit.nearestZeroCrossing(it, lo()); selB = AudioEdit.nearestZeroCrossing(it, hi()) } }
                    Divider2()
                    EChip("Cut", false, hasSel()) { val a = lo(); val b = hi(); clipboard.pcm = p?.let { AudioEdit.slice(it, a, b) }; edit { AudioEdit.delete(it, a, b) }; selA = a; selB = a }
                    EChip("Copy", false, hasSel()) { clipboard.pcm = p?.let { AudioEdit.slice(it, lo(), hi()) } }
                    EChip("Paste", false, clipboard.pcm != null && p != null) { val cb = clipboard.pcm; val at = if (hasSel()) lo() else selA; if (cb != null) { edit { AudioEdit.insert(it, at, cb) }; selA = at; selB = at + cb.frames } }
                    EChip("Delete", false, hasSel()) { val a = lo(); val b = hi(); edit { AudioEdit.delete(it, a, b) }; selA = a; selB = a }
                    EChip("Crop", false, hasSel()) { val a = lo(); val b = hi(); edit { AudioEdit.crop(it, a, b) }; selA = 0; selB = 0; viewStart = 0f; viewLen = (b - a).toFloat(); clampView() }
                    Divider2()
                    EChip("Silence", false, hasSel()) { val a = lo(); val b = hi(); edit { AudioEdit.silence(it, a, b) } }
                    EChip("Reverse", false, p != null) { val a = a0(); val b = b0(); edit { AudioEdit.reverse(it, a, b) } }
                    EChip("Normalize", false, p != null) { val a = a0(); val b = b0(); edit { AudioEdit.normalize(it, a, b, -1f) } }
                    EChip("−3 dB", false, p != null) { val a = a0(); val b = b0(); edit { AudioEdit.gain(it, a, b, -3f) } }
                    EChip("+3 dB", false, p != null) { val a = a0(); val b = b0(); edit { AudioEdit.gain(it, a, b, 3f) } }
                    EChip("DC offset", false, p != null) { val a = a0(); val b = b0(); edit { AudioEdit.removeDc(it, a, b) } }
                    Divider2()
                    for ((i, n) in listOf("Linear", "Exp", "S", "Power").withIndex()) EChip(n, fadeShape == i) { fadeShape = i }
                    Divider2()
                    EChip("Band −12 dB", false, showSpec && abs(fHi - fLo) > 1f) { val a = a0(); val b = b0(); val l = min(fLo, fHi); val h = max(fLo, fHi); editAsync("Filtering…") { Spectral.bandGain(it, a, b, l, h, -12f) } }
                    EChip("Band off", false, showSpec && abs(fHi - fLo) > 1f) { val a = a0(); val b = b0(); val l = min(fLo, fHi); val h = max(fLo, fHi); editAsync("Filtering…") { Spectral.bandGain(it, a, b, l, h, -80f) } }
                    EChip("Learn noise", noiseProf != null, hasSel()) { val a = lo(); val b = hi(); val cur = pcm; if (cur != null) { val pr = Spectral.learnNoise(cur, a, b); noiseProf = if (pr.isEmpty()) null else pr; if (pr.isEmpty()) vm.message = "Select at least 0.05 s of noise only (no sound) to learn it." } }
                    EChip("Denoise", false, noiseProf != null) { val a = a0(); val b = b0(); val pr = noiseProf; if (pr != null) editAsync("Reducing noise…") { Spectral.reduceNoise(it, a, b, pr, reduceDb) } }
                    EChip("De-click", false, p != null) { val a = a0(); val b = b0(); editAsync("Repairing clicks…") { src -> val seg = AudioEdit.slice(src, a, b); val (fixed, n) = Spectral.declick(seg, 0.5f); if (n == 0) null else AudioEdit.insert(AudioEdit.delete(src, a, b), a, fixed) } }
                    EChip("High-pass", false, p != null) { val a = a0(); val b = b0(); val hz = hpHz; editAsync("Filtering…") { src -> val seg = AudioEdit.slice(src, a, b); AudioEdit.insert(AudioEdit.delete(src, a, b), a, Spectral.highpass(seg, hz)) } }
                    Divider2()
                    EChip("Fade in", false, p != null) { val a = a0(); val b = b0(); edit { AudioEdit.fade(it, a, b, true, fadeShape) } }
                    EChip("Fade out", false, p != null) { val a = a0(); val b = b0(); edit { AudioEdit.fade(it, a, b, false, fadeShape) } }
                }
                if (p != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Noise reduction", color = Zk.dim, fontSize = 11.sp); Slider(reduceDb, { reduceDb = it }, Modifier.weight(1f), valueRange = 6f..30f, colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color)); Text("${reduceDb.roundToInt()} dB", color = Zk.text, fontSize = 11.sp, modifier = Modifier.width(44.dp))
                    Text("High-pass", color = Zk.dim, fontSize = 11.sp); Slider(hpHz, { hpHz = it }, Modifier.weight(1f), valueRange = 20f..300f, colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color)); Text("${hpHz.roundToInt()} Hz", color = Zk.text, fontSize = 11.sp, modifier = Modifier.width(52.dp))
                    Text(if (working.isNotEmpty()) working else if (noiseProf != null) "noise profile ready" else "", color = color, fontSize = 11.sp)
                }
                Text("Drag on the waveform to select, tap to place the cursor, double-tap to select all. Spectrum shows the sound by frequency (low at the bottom): drag a rectangle to pick a band and a time range, then Band −12 dB / Band off. To reduce noise: select a stretch with noise only, Learn noise, then Denoise (the whole sound, or the selection). With nothing selected, Reverse, Normalize, gain, DC offset and fades act on the whole sound. Cut / Copy / Paste work between clips. Apply replaces what the clip plays (undo restores it); pitch and speed settings are folded in and the clip's volume envelope is cleared.",
                    color = Zk.dim, fontSize = 10.sp)
            }
        }
    }
}

@Composable private fun Divider2() = Box(Modifier.width(1.dp).height(24.dp).background(Zk.line))

@Composable private fun EChip(text: String, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) Zk.accent else Zk.panel2).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(text, color = if (on) Color.Black else if (enabled) Zk.text else Zk.dim.copy(alpha = .5f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Colour of a spectrogram cell: black to blue to magenta to yellow over -100..0 dB. */
private fun heat(db: Float): Int {
    val t = ((db + 100f) / 100f).coerceIn(0f, 1f)
    val r: Float; val g: Float; val b: Float
    when { t < .35f -> { val u = t / .35f; r = 0f; g = 0f; b = u * .7f } t < .7f -> { val u = (t - .35f) / .35f; r = u; g = 0f; b = .7f * (1 - u) + .6f * u } else -> { val u = (t - .7f) / .3f; r = 1f; g = u; b = .6f * (1 - u) } }
    return (0xFF shl 24) or ((r * 255).toInt() shl 16) or ((g * 255).toInt() shl 8) or (b * 255).toInt()
}
