package com.zedokmusic.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zedokmusic.model.*

/** Draws parameter automation: tap to add a point, drag to move it, double-tap to delete it. Arm REC and move a knob to record. */
@Composable
fun AutomationView(vm: DawViewModel) {
    val t = vm.panelPlugin()
    if (t == null || t.pluginState != 2) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Add an instrument track and wait for its green dot.", color = Zk.dim, fontSize = 13.sp) }
        return
    }
    val lane = vm.laneSelected?.takeIf { it in t.lanes } ?: t.lanes.firstOrNull()
    var picking by remember { mutableStateOf(false) }
    var pickLfo by remember { mutableStateOf(false) }
    var editClip by remember { mutableStateOf<AutoClipM?>(null) }
    var snapOn by remember { mutableStateOf(true) }
    var envChoose by remember { mutableStateOf(false) }             // + Envelope, step 1: which track's notes trigger it
    var envSource by remember { mutableStateOf<TrackM?>(null) }     // step 2: which parameter
    var formulaPick by remember { mutableStateOf(false) }          // + Formula, step 1: which parameter
    var formulaParam by remember { mutableStateOf<Int?>(null) }     // step 2: write the expression
    var pickPeak by remember { mutableStateOf<TrackM?>(null) }   // a source chosen: the next parameter becomes a peak controller
    var choosingSource by remember { mutableStateOf(false) }
    var linkSrcChoice by remember { mutableStateOf(false) }         // + Link, step 1: which track has the source parameter
    var linkSrcTrack by remember { mutableStateOf<TrackM?>(null) }  // step 2: which parameter of it
    var linkSrcParam by remember { mutableStateOf<Int?>(null) }     // step 3: which parameter of this track follows it
    val short = LocalShort.current
    var sel by remember(lane) { mutableIntStateOf(-1) }  // selected point (its outgoing segment gets the shape buttons)
    Column(Modifier.fillMaxSize().background(Zk.bg)) {
        PluginChooser(vm, t)
        Row(Modifier.fillMaxWidth().background(Zk.panel).padding(horizontal = 10.dp, vertical = if (short) 3.dp else 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(lane?.paramName ?: "No automation yet", color = t.color, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!short || vm.recording) Text(if (vm.recording) "Recording: move a knob" else "${t.lanes.size} lane(s) · REC + move a knob to record", color = if (vm.recording) Zk.danger else Zk.dim, fontSize = 11.sp)
            }
            LabelButton("+ Param", false, w = 78.dp) { pickLfo = false; pickPeak = null; picking = true }
            LabelButton("+ LFO", false, w = 64.dp) { pickLfo = true; pickPeak = null; picking = true }
            LabelButton("+ Peak", false, w = 70.dp) { choosingSource = true }
            LabelButton("+ Link", false, w = 70.dp) { linkSrcChoice = true }
            LabelButton("+ Formula", false, w = 88.dp) { formulaPick = true }
            LabelButton("+ Envelope", false, w = 96.dp) { envChoose = true }
            if (lane != null && lane.fromClips) LabelButton("Edit clip", false, w = 80.dp) { vm.autoClips.firstOrNull { it.track === t && it.paramName == lane.paramName }?.let { vm.selectedAutoClip = it; editClip = it } }
            else if (lane != null && lane.lfo == null && lane.peak == null && lane.link == null && lane.formula == null && lane.envelope == null && lane.points.size > 1) LabelButton("→ Clip", false, w = 70.dp) { vm.makeClipFromLane(t, lane)?.let { vm.message = "${it.name} is now an automation clip in the playlist (Tracks view); place it again by tapping its row." } }
            if (lane != null && !lane.fromClips) LabelButton("Delete", false, w = 64.dp) { vm.removeLane(t, lane) }
        }
        if (lane != null && lane.lfo == null && lane.peak == null && lane.link == null && lane.formula == null && lane.envelope == null && !lane.fromClips) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = if (short) 2.dp else 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val cur = lane.points.getOrNull(sel)
            CurveBar(cur, snapOn, { snapOn = it }) { np -> val pts = lane.points.toMutableList(); pts[sel] = np; vm.setLanePoints(t, lane, pts) }
        }
        if (t.lanes.size > 1) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = if (short) 2.dp else 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            t.lanes.take(6).forEach { l -> LabelButton(l.paramName.take(9), l === lane, w = 80.dp) { vm.laneSelected = l } }
        }
        if (lane == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Tap \"+ Param\" to automate a parameter.", color = Zk.dim, fontSize = 13.sp) }
        else if (lane.fromClips) Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) { Text("This lane is driven by automation clips of the playlist (Tracks view, automation lane). Tap Edit clip to change the curve: every placement follows it.", color = Zk.dim, fontSize = 13.sp) }
        else if (lane.lfo != null) LfoEditor(vm, t, lane)
        else if (lane.peak != null) PeakEditor(vm, t, lane)
        else if (lane.link != null) LinkEditor(vm, t, lane)
        else if (lane.envelope != null) EnvelopeEditor(vm, t, lane)
        else if (lane.formula != null) FormulaEditor(vm, t, lane.paramName, lane.formula!!) { vm.setLaneFormula(t, lane, it) }
        else LaneEditor(vm, t, lane, sel, if (snapOn) com.zedokmusic.settings.AppSettings.snapBeats else 0f) { sel = it }
    }
    editClip?.let { AutoClipEditor(vm, it) { editClip = null } }
    if (envChoose) AlertDialog(onDismissRequest = { envChoose = false }, containerColor = Zk.panel, title = { Text("Follow the notes of…") }, text = {
        Column { vm.tracks.filter { it !== t }.forEach { s -> Text(s.name, color = s.color, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clickable { envSource = s; envChoose = false }.padding(vertical = 10.dp)) }
            Text("Every note of that track (every clip, for an audio track) triggers the envelope: it rises while the note is down and falls when it ends.", color = Zk.dim, fontSize = 12.sp) }
    }, confirmButton = { TextButton({ envChoose = false }) { Text("Cancel") } })
    envSource?.let { src -> ParamPicker(vm, t, "Parameter moved by ${src.name}", onPick = { idx -> vm.addEnvelopeLane(t, idx, src)?.let { vm.laneSelected = it }; envSource = null }, onDismiss = { envSource = null }) }
    if (formulaPick) ParamPicker(vm, t, "Parameter driven by a formula", onPick = { idx -> formulaParam = idx; formulaPick = false }, onDismiss = { formulaPick = false })
    formulaParam?.let { idx ->
        val nm = vm.loadParams(t).firstOrNull { it.index == idx }?.name ?: "parameter"
        var text by remember(idx) { mutableStateOf("0.5 + 0.4 * sin(2 * pi * t / 4)") }
        AlertDialog(onDismissRequest = { formulaParam = null }, containerColor = Zk.panel, title = { Text("Formula for $nm") }, text = {
            Box(Modifier.heightIn(max = 380.dp)) { FormulaEditor(vm, t, nm, text, compact = true) { text = it } }
        }, confirmButton = { TextButton({ vm.addFormulaLane(t, idx, text)?.let { vm.laneSelected = it; formulaParam = null } }) { Text("Create") } }, dismissButton = { TextButton({ formulaParam = null }) { Text("Cancel") } })
    }
    if (linkSrcChoice) AlertDialog(onDismissRequest = { linkSrcChoice = false }, containerColor = Zk.panel, title = { Text("Link to a parameter of…") }, text = {
        Column { vm.tracks.filter { it.pluginState == 2 }.forEach { s -> Text(s.name + if (s === t) " (this one)" else "", color = s.color, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clickable { linkSrcTrack = s; linkSrcChoice = false }.padding(vertical = 10.dp)) }
            Text("Pick the track that has the knob that will drive this one. The link follows it while you turn it and while it is automated.", color = Zk.dim, fontSize = 12.sp) }
    }, confirmButton = { TextButton({ linkSrcChoice = false }) { Text("Cancel") } })
    linkSrcTrack?.let { st -> if (linkSrcParam == null) ParamPicker(vm, st, "Source parameter (${st.name})", onPick = { idx -> linkSrcParam = idx }, onDismiss = { linkSrcTrack = null })
        else ParamPicker(vm, t, "Parameter that follows it", onPick = { idx -> vm.addLinkLane(t, idx, st, linkSrcParam!!)?.let { vm.laneSelected = it }; linkSrcTrack = null; linkSrcParam = null }, onDismiss = { linkSrcTrack = null; linkSrcParam = null }) }
    if (choosingSource) AlertDialog(onDismissRequest = { choosingSource = false }, containerColor = Zk.panel, title = { Text("Follow the level of…") }, text = {
        Column { vm.tracks.filter { it !== t }.forEach { s -> Text(s.name, color = s.color, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clickable { pickPeak = s; choosingSource = false; pickLfo = false; picking = true }.padding(vertical = 10.dp)) }
            if (vm.tracks.size < 2) Text("Add another track first: a peak controller follows the level of a different track (for example a kick, to duck a bass).", color = Zk.dim, fontSize = 12.sp) }
    }, confirmButton = { TextButton({ choosingSource = false }) { Text("Cancel") } })
    if (picking) ParamPicker(vm, t, onPick = { idx -> (pickPeak?.let { src -> vm.addPeakLane(t, idx, src) } ?: if (pickLfo) vm.addLfoLane(t, idx) else vm.addLane(t, idx))?.let { vm.laneSelected = it }; picking = false; pickPeak = null }, onDismiss = { picking = false })
}

@Composable
private fun LaneEditor(vm: DawViewModel, t: TrackM, lane: AutoLane, sel: Int, snap: Float, onSelect: (Int) -> Unit) {
    val beats = maxOf(vm.loopBars * 4f, (lane.points.lastOrNull()?.beat ?: 0f) + 1f, 4f)
    PointsEditor(lane, lane.points, beats, t.color, sel, onSelect, vm.playhead, snap) { vm.setLanePoints(t, lane, it) }
}

@Composable
internal fun PointsEditor(key: Any, points: List<AutoPoint>, beats: Float, color: androidx.compose.ui.graphics.Color, sel: Int, onSelect: (Int) -> Unit, playhead: Float?, snap: Float = 0f, setPoints: (List<AutoPoint>) -> Unit) {
    fun sb(b: Float) = if (snap > 0f) (Math.round(b / snap) * snap) else b
    var drag by remember(key) { mutableIntStateOf(-1) }
    Canvas(Modifier.fillMaxSize().padding(10.dp)
        .pointerInput(key, beats) {
            val hit = 28.dp.toPx()
            fun toX(b: Float) = b / beats * size.width
            fun toY(v: Float) = (1f - v) * size.height
            fun nearest(o: Offset): Int = points.indices.minByOrNull { (Offset(toX(points[it].beat), toY(points[it].value)) - o).getDistance() }
                ?.takeIf { (Offset(toX(points[it].beat), toY(points[it].value)) - o).getDistance() < hit } ?: -1
            detectTapGestures(
                onTap = { o ->
                    val i = nearest(o)
                    if (i >= 0) onSelect(i)
                    else { val np = AutoPoint(sb((o.x / size.width * beats).coerceIn(0f, beats)).coerceIn(0f, beats), (1f - o.y / size.height).coerceIn(0f, 1f))
                        setPoints(points + np); onSelect(points.indexOf(np)) }
                },
                onDoubleTap = { o -> val i = nearest(o); if (i >= 0 && points.size > 1) { setPoints(points.filterIndexed { k, _ -> k != i }); onSelect(-1) } },
            )
        }
        .pointerInput(key, beats) {
            val hit = 28.dp.toPx()
            detectDragGestures(
                onDragStart = { o ->
                    drag = points.indices.minByOrNull { (Offset(points[it].beat / beats * size.width, (1f - points[it].value) * size.height) - o).getDistance() }
                        ?.takeIf { (Offset(points[it].beat / beats * size.width, (1f - points[it].value) * size.height) - o).getDistance() < hit } ?: -1
                },
                onDrag = { change, _ ->
                    if (drag >= 0 && drag < points.size) {
                        val nb = sb((change.position.x / size.width * beats).coerceIn(0f, beats)).coerceIn(0f, beats); val nv = (1f - change.position.y / size.height).coerceIn(0f, 1f)
                        val pts = points.toMutableList(); val moved = points[drag].copy(beat = nb, value = nv); pts[drag] = moved
                        setPoints(pts); drag = points.indexOf(moved); onSelect(drag)  // sorting may reorder
                        change.consume()
                    }
                },
                onDragEnd = { drag = -1 }, onDragCancel = { drag = -1 },
            )
        }
    ) {
        if (snap > 0f && snap < 1f) { var q = snap; while (q < beats) { val x = q / beats * size.width; drawLine(Zk.panel2.copy(alpha = .5f), Offset(x, 0f), Offset(x, size.height), 1f); q += snap } }
        for (b in 0..beats.toInt()) { val x = b / beats * size.width; drawLine(if (b % 4 == 0) Zk.line else Zk.panel2, Offset(x, 0f), Offset(x, size.height), strokeWidth = if (b % 4 == 0) 2f else 1f) }
        for (q in 0..4) { val y = q / 4f * size.height; drawLine(Zk.panel2, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f) }
        val pts = points
        if (pts.isNotEmpty()) {
            val path = Path()
            fun X(b: Float) = b / beats * size.width
            fun Y(v: Float) = (1f - v) * size.height
            path.moveTo(0f, Y(pts.first().value)); path.lineTo(X(pts.first().beat), Y(pts.first().value))
            for (i in 0 until pts.size - 1) {
                val a0 = pts[i]; val b0 = pts[i + 1]
                if (a0.shape == 1) { path.lineTo(X(b0.beat), Y(a0.value)); path.lineTo(X(b0.beat), Y(b0.value)) }
                else if (a0.shape == 0 && a0.tension == 0f) path.lineTo(X(b0.beat), Y(b0.value))
                else for (k in 1..32) { val u = k / 32f; val e = AutoCurve.at(a0.shape, a0.tension, u); path.lineTo(X(a0.beat + (b0.beat - a0.beat) * u), Y(a0.value + (b0.value - a0.value) * e)) }
            }
            path.lineTo(size.width, Y(pts.last().value))
            drawPath(path, color, style = Stroke(width = 4f))
            pts.forEachIndexed { i, p -> drawCircle(if (i == drag || i == sel) Zk.warn else color, if (i == sel) 14f else 11f, Offset(X(p.beat), Y(p.value))) }
        }
        if (playhead != null) { val px = playhead.coerceIn(0f, beats) / beats * size.width; drawPlayhead(px, Zk.accent, head = true) }
    }
}

@Composable
private fun ParamPicker(vm: DawViewModel, t: TrackM, title: String = "Automate a parameter", onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val params = remember(t.id) { vm.loadParams(t) }
    val shown = remember(params, query) { params.filter { query.isBlank() || it.name.contains(query, true) }.take(200) }
    AlertDialog(onDismissRequest = onDismiss, confirmButton = { TextButton(onDismiss) { Text("Cancel") } }, title = { Text(title) }, text = {
        Column {
            OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text("Search") }, modifier = Modifier.fillMaxWidth())
            LazyColumn(Modifier.heightIn(max = dialogListMax(360.dp))) {
                items(shown, key = { it.index }) { p ->
                    Text(p.name, Modifier.fillMaxWidth().padding(vertical = 10.dp).androidClickable { onPick(p.index) }, color = Zk.text, fontSize = 14.sp)
                }
            }
        }
    })
}

private fun Modifier.androidClickable(onClick: () -> Unit) = this.then(Modifier.pointerInput(Unit) { detectTapGestures { onClick() } })

/** Editor of an LFO lane: shape, rate in note lengths, depth, centre and phase, with a picture of two cycles. */
@Composable
private fun LfoEditor(vm: DawViewModel, t: TrackM, lane: AutoLane) {
    val sp = lane.lfo ?: return
    val short = LocalShort.current
    val shapes = listOf("Sine", "Triangle", "Saw ↑", "Saw ↓", "Square", "Random")
    val rates = listOf("1/16" to 0.25f, "1/8" to 0.5f, "1/4" to 1f, "1/2" to 2f, "1 bar" to 4f, "2 bars" to 8f, "4 bars" to 16f, "8 bars" to 32f)   // cycles are measured in beats: 1 / (beats per cycle)
    Column(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(if (short) 3.dp else 6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { shapes.forEachIndexed { i, n -> LabelButton(n, sp.shape == i, w = 70.dp) { vm.setLaneLfo(t, lane, sp.copy(shape = i)) } } }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Rate", color = Zk.dim, fontSize = 11.sp, modifier = Modifier.width(34.dp))
            rates.forEach { (n, beats) -> LabelButton(n, Math.abs(1f / sp.cycles - beats) < 0.001f, w = 58.dp) { vm.setLaneLfo(t, lane, sp.copy(cycles = 1f / beats)) } }
        }
        Row(verticalAlignment = Alignment.CenterVertically) { Text("Depth", color = Zk.dim, fontSize = 11.sp, modifier = Modifier.width(50.dp)); Slider(sp.depth, { vm.setLaneLfo(t, lane, sp.copy(depth = it)) }, Modifier.weight(1f)); Text("${(sp.depth * 100).toInt()}%", color = Zk.text, fontSize = 11.sp, modifier = Modifier.width(40.dp))
            Text("Centre", color = Zk.dim, fontSize = 11.sp, modifier = Modifier.width(50.dp)); Slider(sp.center, { vm.setLaneLfo(t, lane, sp.copy(center = it)) }, Modifier.weight(1f)); Text("${(sp.center * 100).toInt()}%", color = Zk.text, fontSize = 11.sp, modifier = Modifier.width(40.dp))
            Text("Phase", color = Zk.dim, fontSize = 11.sp, modifier = Modifier.width(44.dp)); Slider(sp.phase, { vm.setLaneLfo(t, lane, sp.copy(phase = it)) }, Modifier.weight(1f)); Text("${(sp.phase * 360).toInt()}°", color = Zk.text, fontSize = 11.sp, modifier = Modifier.width(40.dp)) }
        Canvas(Modifier.fillMaxWidth().weight(1f).background(Zk.panel)) {
            val w = size.width; val h = size.height; val path = Path(); val n = 240
            for (i in 0..n) { val c = 2.0 * i / n + sp.phase; val v = (sp.center + sp.depth * lfoWaveK(sp.shape, c)).coerceIn(0f, 1f); val x = w * i / n; val y = h * (1f - v); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
            drawLine(Zk.line, Offset(0f, h / 2), Offset(w, h / 2), 1f)
            drawPath(path, t.color, style = Stroke(3f))
        }
        Text("A tempo-synced LFO moves ${lane.paramName} by itself while the song plays: ${rates.firstOrNull { Math.abs(1f / sp.cycles - it.second) < 0.001f }?.first ?: "%.2f beats".format(1f / sp.cycles)} per cycle, following tempo changes. Delete removes it.", color = Zk.dim, fontSize = 10.sp)
    }
}

/** Same waves as native/dsp/lfo.h (only for drawing). */
private fun lfoWaveK(shape: Int, cycles: Double): Float {
    val ph = cycles - Math.floor(cycles)
    return when (shape) {
        1 -> (if (ph < 0.25) 4 * ph else if (ph < 0.75) 2 - 4 * ph else 4 * ph - 4).toFloat()
        2 -> (2 * ph - 1).toFloat()
        3 -> (1 - 2 * ph).toFloat()
        4 -> if (ph < 0.5) 1f else -1f
        5 -> { var h = Math.floor(cycles).toLong() * -7046029254386353131L; h = h xor (h ushr 29); h *= -4658895280553007687L; h = h xor (h ushr 32); ((h and 0xFFFFFF).toDouble() / 8388607.5 - 1.0).toFloat() }
        else -> Math.sin(2 * Math.PI * ph).toFloat()
    }
}

/** Editor of a peak controller lane: the track it follows, how fast, how sensitive, and the range it moves the parameter over. */
@Composable
private fun PeakEditor(vm: DawViewModel, t: TrackM, lane: AutoLane) {
    val sp = lane.peak ?: return
    val src = vm.tracks.firstOrNull { it.id == sp.source }
    val short = LocalShort.current
    Column(Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(if (short) 3.dp else 8.dp)) {
        Text("Follows: ${src?.name ?: "(track removed)"}", color = src?.color ?: Zk.danger, fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { vm.tracks.filter { it !== t }.take(6).forEach { s -> LabelButton(s.name.take(10), s.id == sp.source, w = 92.dp) { vm.setLanePeak(t, lane, sp.copy(source = s.id)) } } }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            LabelButton("Loud = low", sp.invert, w = 100.dp) { vm.setLanePeak(t, lane, sp.copy(invert = true)) }
            LabelButton("Loud = high", !sp.invert, w = 104.dp) { vm.setLanePeak(t, lane, sp.copy(invert = false)) }
        }
        @Composable fun row(label: String, v: Float, range: ClosedFloatingPointRange<Float>, text: String, set: (Float) -> Unit) {
            Row(verticalAlignment = Alignment.CenterVertically) { Text(label, color = Zk.dim, fontSize = 11.sp, modifier = Modifier.width(78.dp)); Slider(v, set, Modifier.weight(1f), valueRange = range); Text(text, color = Zk.text, fontSize = 11.sp, modifier = Modifier.width(60.dp)) }
        }
        row("Attack", sp.attackMs, 0f..200f, "${sp.attackMs.toInt()} ms") { vm.setLanePeak(t, lane, sp.copy(attackMs = it)) }
        row("Release", sp.releaseMs, 5f..1500f, "${sp.releaseMs.toInt()} ms") { vm.setLanePeak(t, lane, sp.copy(releaseMs = it)) }
        row("Sensitivity", sp.boostDb, 0f..30f, "+${sp.boostDb.toInt()} dB") { vm.setLanePeak(t, lane, sp.copy(boostDb = it)) }
        row("Lowest", sp.lo, 0f..1f, "${(sp.lo * 100).toInt()}%") { vm.setLanePeak(t, lane, sp.copy(lo = it)) }
        row("Highest", sp.hi, 0f..1f, "${(sp.hi * 100).toInt()}%") { vm.setLanePeak(t, lane, sp.copy(hi = it)) }
        Text("${lane.paramName} follows the level of ${src?.name ?: "the track"} (before its fader, so a muted track still works): ${if (sp.invert) "the louder it is, the lower the parameter goes, down to ${(sp.lo * 100).toInt()}%" else "the louder it is, the higher the parameter goes, up to ${(sp.hi * 100).toInt()}%"}. Sensitivity makes a quiet track move it all the way; Release is how long it takes to come back. Like a sidechain, using a parameter (a volume or a cutoff). Delete removes it.", color = Zk.dim, fontSize = 10.sp)
    }
}

/** Editor of a link lane: which parameter it follows, the part of the source it listens to, the part of this parameter it moves, inversion and curve, with a picture of the transfer. */
@Composable
private fun LinkEditor(vm: DawViewModel, t: TrackM, lane: AutoLane) {
    val sp = lane.link ?: return
    val src = vm.tracks.firstOrNull { it.id == sp.srcTrack }
    val short = LocalShort.current
    Column(Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(if (short) 3.dp else 8.dp)) {
        Text("Follows: ${src?.name ?: "(track removed)"} · ${sp.srcName}", color = src?.color ?: Zk.danger, fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LabelButton("Normal", !sp.invert, w = 90.dp) { vm.setLaneLink(t, lane, sp.copy(invert = false)) }
            LabelButton("Inverted", sp.invert, w = 90.dp) { vm.setLaneLink(t, lane, sp.copy(invert = true)) }
        }
        @Composable fun row(label: String, v: Float, range: ClosedFloatingPointRange<Float>, text: String, set: (Float) -> Unit) {
            Row(verticalAlignment = Alignment.CenterVertically) { Text(label, color = Zk.dim, fontSize = 11.sp, modifier = Modifier.width(86.dp)); Slider(v, set, Modifier.weight(1f), valueRange = range); Text(text, color = Zk.text, fontSize = 11.sp, modifier = Modifier.width(54.dp)) }
        }
        row("Source from", sp.inLo, 0f..1f, "${(sp.inLo * 100).toInt()}%") { vm.setLaneLink(t, lane, sp.copy(inLo = it.coerceAtMost(sp.inHi - 0.01f))) }
        row("Source to", sp.inHi, 0f..1f, "${(sp.inHi * 100).toInt()}%") { vm.setLaneLink(t, lane, sp.copy(inHi = it.coerceAtLeast(sp.inLo + 0.01f))) }
        row("Moves from", sp.outLo, 0f..1f, "${(sp.outLo * 100).toInt()}%") { vm.setLaneLink(t, lane, sp.copy(outLo = it)) }
        row("Moves to", sp.outHi, 0f..1f, "${(sp.outHi * 100).toInt()}%") { vm.setLaneLink(t, lane, sp.copy(outHi = it)) }
        row("Curve", Math.log(sp.gamma.toDouble()).toFloat() / Math.log(4.0).toFloat(), -1f..1f, if (Math.abs(sp.gamma - 1f) < 0.02f) "straight" else "%.2f".format(sp.gamma)) { vm.setLaneLink(t, lane, sp.copy(gamma = Math.pow(4.0, it.toDouble()).toFloat())) }
        Canvas(Modifier.fillMaxWidth().height(if (short) 70.dp else 120.dp).background(Zk.panel)) {
            val w = size.width; val h = size.height; val path = Path(); val n = 100
            for (i in 0..n) { val x = i / n.toFloat(); var u = ((x - sp.inLo) / (sp.inHi - sp.inLo).coerceAtLeast(0.01f)).coerceIn(0f, 1f); if (sp.invert) u = 1f - u; u = Math.pow(u.toDouble(), sp.gamma.toDouble()).toFloat()
                val y = (sp.outLo + (sp.outHi - sp.outLo) * u).coerceIn(0f, 1f); val px = w * x; val py = h * (1f - y); if (i == 0) path.moveTo(px, py) else path.lineTo(px, py) }
            drawLine(Zk.line, Offset(0f, h), Offset(w, 0f), 1f)
            drawPath(path, t.color, style = Stroke(3f))
        }
        Text("${lane.paramName} is a function of ${sp.srcName} (${src?.name ?: "the track"}): the source is read between ${(sp.inLo * 100).toInt()}% and ${(sp.inHi * 100).toInt()}%${if (sp.invert) ", inverted" else ""}, bent by the curve, and moves ${lane.paramName} between ${(sp.outLo * 100).toInt()}% and ${(sp.outHi * 100).toInt()}%. The picture is the source (across) against this parameter (up). Delete removes the link.", color = Zk.dim, fontSize = 10.sp)
    }
}

/** The curve of the segment after the selected point: its shape (7 of them) and its tension. [cur] null = nothing selected. */
@Composable
internal fun CurveBar(cur: AutoPoint?, snapOn: Boolean, onSnap: (Boolean) -> Unit, set: (AutoPoint) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScrollSafe(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (cur == null) "Tap a point:" else "Curve after it:", color = Zk.dim, fontSize = 11.sp)
            AutoCurve.NAMES.forEachIndexed { i, n -> LabelButton(n, cur?.shape == i, w = 62.dp) { if (cur != null) set(cur.copy(shape = i)) } }
            LabelButton("Snap", snapOn, w = 58.dp) { onSnap(!snapOn) }
        }
        if (cur != null && cur.shape != 1) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Tension", color = Zk.dim, fontSize = 11.sp, modifier = Modifier.width(54.dp))
            Slider(cur.tension, { set(cur.copy(tension = if (Math.abs(it) < 0.06f) 0f else it)) }, Modifier.weight(1f), valueRange = -1f..1f)
            Text(if (cur.tension == 0f) "none" else "%+.2f".format(cur.tension), color = Zk.text, fontSize = 11.sp, modifier = Modifier.width(48.dp))
        }
    }
}
private fun Modifier.horizontalScrollSafe(): Modifier = this

private val FORMULA_EXAMPLES = listOf(
    "Sine, 1 bar" to "0.5 + 0.4 * sin(2 * pi * t / 4)", "Triangle, 2 bars" to "0.5 + 0.45 * tri(t / 8)", "Ramp up over 4 bars" to "ease(t / 16)", "Saw, 1 beat" to "0.5 + 0.45 * saw(t)",
    "Random steps, 1/4" to "0.5 + 0.45 * rand(t)", "Smooth random, 1 bar" to "0.5 + 0.4 * noise(t / 4)", "Pulse, 1/8" to "0.5 + 0.4 * pulse(t * 2, 0.25)", "Fade in then out" to "ease(t / 8) * ease((32 - t) / 8)")

/** Editor of a formula: the expression (t = beats, bar, beat, pi; sin cos abs min max clamp mix ease tri saw sqr pulse rand noise ...), a check of what you wrote and a picture of the next 16 beats. */
@Composable
internal fun FormulaEditor(vm: DawViewModel, t: TrackM, paramName: String, expr: String, compact: Boolean = false, set: (String) -> Unit) {
    var text by remember(expr) { mutableStateOf(expr) }
    val err = remember(text) { vm.checkFormula(text) }
    val beats = remember { DoubleArray(160) { it * 0.1 } }
    val curve = remember(text, err) { if (err.isEmpty()) vm.evalFormula(text, beats) else null }
    Column(Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = if (compact) 0.dp else 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(text, { text = it.take(400); if (vm.checkFormula(text).isEmpty()) set(text) }, singleLine = false, minLines = 1, maxLines = 3, label = { Text("value of $paramName = f(t)") }, isError = err.isNotEmpty(), modifier = Modifier.fillMaxWidth())
        Text(if (err.isEmpty()) "OK: the result is kept between 0 and 1." else "Error: $err", color = if (err.isEmpty()) Zk.dim else Zk.danger, fontSize = 11.sp)
        Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            FORMULA_EXAMPLES.forEach { (n, e) -> LabelButton(n, text == e, w = 140.dp) { text = e; set(e) } }
        }
        Canvas(Modifier.fillMaxWidth().height(if (compact) 80.dp else 140.dp).background(Zk.panel)) {
            for (b in 0..16 step 4) { val x = b / 16f * size.width; drawLine(Zk.line, Offset(x, 0f), Offset(x, size.height), 1f) }
            drawLine(Zk.line, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1f)
            val c = curve ?: return@Canvas; val path = Path()
            for (i in c.indices) { val x = i / (c.size - 1f) * size.width; val y = (1f - c[i]) * size.height; if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
            drawPath(path, t.color, style = Stroke(3f))
        }
        if (!compact) Text("t is the position in beats (4 beats = 1 bar), bar = t / 4, beat = the part of t after the comma, pi. Operators + - * / % ^ and parentheses. One value: sin cos tan abs sqrt exp log floor ceil frac round sign ease (0..1 smoothstep). Waves (the argument is a number of cycles, the result -1..1): tri saw sqr rand (a new random value every cycle) noise (smooth random). Two or three values: min max pow mod pulse(phase, width) step(edge, x) clamp(x, lo, hi) mix(a, b, k). The picture shows the first 16 beats. It follows tempo changes.", color = Zk.dim, fontSize = 10.sp)
    }
}

/** Editor of an envelope controller: which track's notes trigger it, the five stages and the range the parameter moves over, with a picture of one note (1 beat long... 1 second held). */
@Composable
private fun EnvelopeEditor(vm: DawViewModel, t: TrackM, lane: AutoLane) {
    val sp = lane.envelope ?: return
    val src = vm.tracks.firstOrNull { it.id == sp.source }
    val short = LocalShort.current
    Column(Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(if (short) 3.dp else 6.dp)) {
        Text("Triggered by the notes of: ${src?.name ?: "(track removed)"}", color = src?.color ?: Zk.danger, fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { vm.tracks.filter { it !== t }.take(6).forEach { s -> LabelButton(s.name.take(10), s.id == sp.source, w = 92.dp) { vm.setLaneEnvelope(t, lane, sp.copy(source = s.id)) } } }
        @Composable fun row(label: String, v: Float, range: ClosedFloatingPointRange<Float>, text: String, set: (Float) -> Unit) {
            Row(verticalAlignment = Alignment.CenterVertically) { Text(label, color = Zk.dim, fontSize = 11.sp, modifier = Modifier.width(70.dp)); Slider(v, set, Modifier.weight(1f), valueRange = range); Text(text, color = Zk.text, fontSize = 11.sp, modifier = Modifier.width(60.dp)) }
        }
        row("Attack", sp.attackMs, 0f..2000f, "${sp.attackMs.toInt()} ms") { vm.setLaneEnvelope(t, lane, sp.copy(attackMs = it)) }
        row("Hold", sp.holdMs, 0f..2000f, "${sp.holdMs.toInt()} ms") { vm.setLaneEnvelope(t, lane, sp.copy(holdMs = it)) }
        row("Decay", sp.decayMs, 0f..4000f, "${sp.decayMs.toInt()} ms") { vm.setLaneEnvelope(t, lane, sp.copy(decayMs = it)) }
        row("Sustain", sp.sustain, 0f..1f, "${(sp.sustain * 100).toInt()}%") { vm.setLaneEnvelope(t, lane, sp.copy(sustain = it)) }
        row("Release", sp.releaseMs, 0f..4000f, "${sp.releaseMs.toInt()} ms") { vm.setLaneEnvelope(t, lane, sp.copy(releaseMs = it)) }
        row("Rest value", sp.lo, 0f..1f, "${(sp.lo * 100).toInt()}%") { vm.setLaneEnvelope(t, lane, sp.copy(lo = it)) }
        row("Peak value", sp.hi, 0f..1f, "${(sp.hi * 100).toInt()}%") { vm.setLaneEnvelope(t, lane, sp.copy(hi = it)) }
        Canvas(Modifier.fillMaxWidth().height(if (short) 70.dp else 120.dp).background(Zk.panel)) {
            val w = size.width; val h = size.height; val hold = 1000f; val tot = sp.attackMs + sp.holdMs + sp.decayMs + hold + sp.releaseMs + 200f
            fun lvl(ms: Float): Float { var x = ms; if (x < sp.attackMs) return if (sp.attackMs > 0f) x / sp.attackMs else 1f; x -= sp.attackMs; if (x < sp.holdMs) return 1f; x -= sp.holdMs; return if (x < sp.decayMs && sp.decayMs > 0f) 1f + (sp.sustain - 1f) * x / sp.decayMs else sp.sustain }
            val gateEnd = sp.attackMs + sp.holdMs + sp.decayMs + hold; val path = Path(); val n = 200
            for (i in 0..n) { val ms = tot * i / n; val e = if (ms < gateEnd) lvl(ms) else lvl(gateEnd) * (1f - ((ms - gateEnd) / sp.releaseMs.coerceAtLeast(1f))).coerceAtLeast(0f)
                val v = (sp.lo + (sp.hi - sp.lo) * e).coerceIn(0f, 1f); val x = w * i / n; val y = h * (1f - v); if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
            drawLine(Zk.line, Offset(w * gateEnd / tot, 0f), Offset(w * gateEnd / tot, h), 1f)
            drawPath(path, t.color, style = Stroke(3f))
        }
        Text("${lane.paramName} follows the notes of ${src?.name ?: "the track"}: it rests at ${(sp.lo * 100).toInt()}%, each note raises it to ${(sp.hi * 100).toInt()}% (attack, hold, decay down to the sustain level), and when the note ends it falls back over the release. The picture shows a note held for 1 s; the line marks where it ends. Put the rest value above the peak to invert it. It follows the notes written in the playlist, not keys played live. Delete removes it.", color = Zk.dim, fontSize = 10.sp)
    }
}
