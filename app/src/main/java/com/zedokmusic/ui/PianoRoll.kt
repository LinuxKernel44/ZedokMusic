package com.zedokmusic.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import kotlin.math.hypot
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.clip
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zedokmusic.model.*
import com.zedokmusic.model.Theory
import kotlinx.coroutines.delay
import kotlin.math.floor
import kotlin.math.roundToInt

private const val TOP = 96
private const val BOTTOM = 12   // C0: the lowest row (MIDI 12; the keyboard names pitch / 12 - 1), so C0 and C1 are fully there
private val RowPx = 18.dp
private val KeysW = 54.dp
/** The snap step of the piano roll: fixed, or (Auto) the finest step the current zoom can show. Reads the zoom each time, so finer steps appear when zooming in and notes already placed on a finer step keep their exact position. */
private val SNAP get() = com.zedokmusic.settings.AppSettings.snapFor(DawViewModel.current?.ppb ?: 44f)
private val NoteNames = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
private fun beatsLabel(b: Float) = "%.3f".format(b).trimEnd('0').trimEnd('.')
private fun isBlack(p: Int) = (p % 12) in intArrayOf(1, 3, 6, 8, 10)

/**
 * Piano roll for an instrument track.
 * Draw mode: tap an empty cell = add a note; tap a note = select it (tap it twice quickly = delete); long press in empty space, then drag = rectangle selection.
 * Select mode (the Select button): drag in empty space = rectangle; tap a note = add it to / remove it from the selection; tap empty space = deselect.
 * Dragging a selected note moves the whole selection; dragging its right end stretches all selected notes; a note that is not selected is selected alone first.
 * With a selection: a floating bar (Clone, Copy, Cut, Delete) over it and a second row under the header (transpose, velocity, quantize, length, all, invert).
 * With nothing selected and something copied: a Paste button at the playhead.
 */
@Composable
fun PianoRollView(vm: DawViewModel, track: TrackM, pxPerBeat: Float) {
    val hs = rememberScrollState(vm.rollX); val vs = rememberScrollState(if (vm.rollY >= 0) vm.rollY else rememberStartScroll())
    LaunchedEffect(Unit) { snapshotFlow { hs.value to vs.value }.collect { (x, y) -> vm.rollScrolled(x, y) } }
    var seenView by remember { mutableIntStateOf(vm.viewRevision) }
    LaunchedEffect(vm.viewRevision) { if (vm.viewRevision != seenView) { seenView = vm.viewRevision; hs.scrollTo(vm.rollX); if (vm.rollY >= 0) vs.scrollTo(vm.rollY) } }
    var viewportPx by remember { mutableIntStateOf(0) }
    val rollHead = vm.patternPlayhead()   // where the playhead is inside this pattern (-1 while no placement of it plays)
    FollowPlayhead(vm, hs, pxPerBeat, viewportPx, rollHead)
    val density = LocalDensity.current
    val ppb = pxPerBeat
    val RowPx = 18.dp * vm.rollRowScale   // vertical zoom (shadows the base row height above)
    val rows = TOP - BOTTOM + 1
    val beats = maxOf(32f, track.lengthBeats(vm.bpm) + 8f)
    val totalW = (beats * ppb).dp
    val tm = rememberTextMeasurer()
    var defaultLen by remember { mutableFloatStateOf(com.zedokmusic.settings.AppSettings.noteLengthBeats) }
    var preview by remember { mutableStateOf<Int?>(null) }
    // selection and drag state
    val selection = remember(track.id) { mutableStateListOf<NoteM>() }
    var selectMode by remember(track.id) { mutableStateOf(false) }
    val scaleRoot = vm.scaleRoot; val scaleType = vm.scaleType
    var scaleDialog by remember { mutableStateOf(false) }
    var tool by remember { mutableStateOf<NoteTool?>(null) }
    var toolsMenu by remember { mutableStateOf(false) }
    var paintMode by remember(track.id) { mutableStateOf(false) }
    var chordDialog by remember { mutableStateOf(false) }
    var stampChord by remember(track.id) { mutableStateOf<NoteTools.ChordType?>(null) }
    var stampInv by remember(track.id) { mutableIntStateOf(0) }
    val paintPrev = remember { mutableStateListOf<NoteM>() }   // notes being painted (added when the finger lifts)
    val selNotes = selection.filter { track.notes.contains(it) }
    val selSet = selNotes.toHashSet()
    var dragPrev by remember { mutableStateOf<Map<NoteM, NoteM>?>(null) }   // notes being dragged -> where they would land
    var rectSel by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }   // the selection rectangle (pixels of the grid)
    // Rectangle selection with scrolling: the rectangle is anchored in the grid, the finger is tracked relative to the visible area, so the grid can scroll under a held finger.
    var rectAnchor by remember { mutableStateOf<Offset?>(null) }
    var rectFinger by remember { mutableStateOf<Offset?>(null) }
    var viewH by remember { mutableIntStateOf(0) }
    fun updateRect() {
        val a = rectAnchor ?: return; val fgr = rectFinger ?: return
        val p = Offset(fgr.x + hs.value, fgr.y + vs.value)
        val rc = androidx.compose.ui.geometry.Rect(minOf(a.x, p.x), minOf(a.y, p.y), maxOf(a.x, p.x), maxOf(a.y, p.y))
        rectSel = rc
        val pwR = with(density) { ppb.dp.toPx() }; val rowR = with(density) { RowPx.toPx() }
        val hits = track.notes.filter { n ->
            val nx0 = n.start * pwR; val nx1 = (n.start + n.length) * pwR; val ny0 = (TOP - n.pitch) * rowR
            nx1 >= rc.left && nx0 <= rc.right && ny0 + rowR >= rc.top && ny0 <= rc.bottom
        }
        selection.clear(); selection.addAll(hits)
    }
    LaunchedEffect(rectAnchor != null) {
        while (rectAnchor != null) {
            delay(16)
            val fgr = rectFinger ?: continue
            val edge = with(density) { 44.dp.toPx() }; val step = with(density) { 14.dp.toPx() }
            val dx = if (fgr.x > viewportPx - edge) step else if (fgr.x < edge) -step else 0f
            val dy = if (fgr.y > viewH - edge) step else if (fgr.y < edge) -step else 0f
            if (dx != 0f) hs.scrollBy(dx); if (dy != 0f) vs.scrollBy(dy)
            if (dx != 0f || dy != 0f) updateRect()
        }
    }
    // The floating bar is only a shortcut: it shows for 2.5 s after a rectangle / Select tap / Clone / Paste and goes away at the next touch of the grid, so it never sits on the cells you want to write in. The same actions are in the row at the bottom.
    var barRequest by remember { mutableIntStateOf(0) }
    var barVisible by remember { mutableStateOf(false) }
    LaunchedEffect(barRequest) { if (barRequest > 0) { barVisible = true; delay(2500); barVisible = false } }

    // The note-off must always follow the note-on, even when another tap restarts this effect or the view is left during the 280 ms.
    // While the song plays, editing notes is silent (the preview would be heard on top of the playback).
    LaunchedEffect(preview) { preview?.let { p -> if (vm.playing) { preview = null; return@let }; vm.liveNote(track, true, p); try { delay(280) } finally { vm.liveNote(track, false, p) }; preview = null } }

    fun mapSel(f: (NoteM) -> NoteM) {
        val sel = selNotes; if (sel.isEmpty()) return
        val ch = sel.associateWith(f); vm.replaceNotes(track, ch); selection.clear(); selection.addAll(sel.map { ch[it]!! })
    }

    /** Sets one property of notes (velocity, pan, cutoff, resonance, fine pitch, release) in one undo step; the selection follows the replaced notes. */
    fun applyNoteProp(prop: Int, vals: Map<NoteM, Int>) {
        val ch = vals.mapValues { (n, v) -> n.withProp(prop, v) }.filter { (n, m) -> n.prop(prop) != m.prop(prop) }
        if (ch.isEmpty()) return
        val before = selNotes; vm.replaceNotes(track, ch, "Edit " + NoteProps[prop].name.lowercase()); selection.clear(); selection.addAll(before.map { ch[it] ?: it })
    }

    tool?.let { tl ->
        val src = if (selNotes.isNotEmpty()) selNotes else track.notes.toList()
        NoteToolDialog(vm, tl, src, SNAP, { rm, add, name -> vm.editNotes(track, rm, add, name); selection.clear(); selection.addAll(add) }) { tool = null }
    }
    if (chordDialog) androidx.compose.material3.AlertDialog(onDismissRequest = { chordDialog = false }, containerColor = Zk.panel, title = { Text("Chord stamp") }, text = {
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            Text("Pick a chord, then tap in the grid: the tapped row is the root. Switch it off with the chord button of the header.", color = Zk.dim, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (c in NoteTools.CHORDS) Text(c.label, color = if (c === stampChord) Color(0xFF00201B) else Zk.text, fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                    modifier = Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).background(if (c === stampChord) Zk.accent else Zk.panel2).clickable { stampChord = c }.padding(horizontal = 10.dp, vertical = 7.dp))
            }
            Spacer(Modifier.height(10.dp)); Text("Inversion", color = Zk.dim, fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (i in 0..3) LabelButton("$i", stampInv == i, w = 40.dp, h = 32.dp) { stampInv = i } }
        }
    }, confirmButton = { androidx.compose.material3.TextButton({ chordDialog = false }) { Text("Done") } })
    if (scaleDialog) androidx.compose.material3.AlertDialog(onDismissRequest = { scaleDialog = false }, containerColor = Zk.panel, title = { Text("Project scale") }, text = {
        // The whole content scrolls as one piece: on a landscape phone the dialog is short, and a list with its own height used to be squeezed to one cut-off line.
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            Text("Rows in the scale are lighter, the others darker, the root is tinted. Saved with the project.", color = Zk.dim, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Snap live notes to the scale", color = Zk.text, fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                    Text(if (scaleType <= 0) "Choose a scale first (it is set to none)." else "Notes played on the MIDI keyboard or the on-screen keyboard sound the nearest note of the scale (a tie goes down). Notes placed in the piano roll, the rack or the drum pads are never moved, so you can still leave the scale.", color = Zk.dim, fontSize = 11.sp)
                }
                androidx.compose.material3.Switch(vm.scaleSnap, { vm.changeScaleSnap(it) }, enabled = scaleType > 0)
            }
            Spacer(Modifier.height(8.dp))
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                for (r in 0 until 12) LabelButton(Theory.NAMES[r], r == scaleRoot, Zk.accent, w = 40.dp, h = 32.dp) { vm.setScale(r, scaleType) }
            }
            Spacer(Modifier.height(8.dp))
            Theory.SCALES.forEachIndexed { i, sc ->
                Text(sc.label, color = if (i == scaleType) Zk.accent else Zk.text, fontSize = 14.sp, fontWeight = if (i == scaleType) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal,
                    modifier = Modifier.fillMaxWidth().clickable { vm.setScale(scaleRoot, i) }.padding(vertical = 9.dp))
            }
        }
    }, confirmButton = { androidx.compose.material3.TextButton({ scaleDialog = false }) { Text("Close") } })

    Column(Modifier.fillMaxSize().background(Zk.bg)) {
        Row(Modifier.fillMaxWidth().height(40.dp).background(Zk.panel), verticalAlignment = Alignment.CenterVertically) {
            Text(track.name, color = track.color, fontSize = 13.sp, modifier = Modifier.width(KeysW).padding(start = 4.dp), maxLines = 1)
            // The buttons get their own row (they used to sit on top of the ruler and hid the part of it under them, so the play cursor could not be grabbed there); it scrolls sideways when the phone is narrow.
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                val canUndo = vm.undoLabel != null; val canRedo = vm.redoLabel != null
                LabelButton("↶", false, w = 32.dp, h = 32.dp, enabled = canUndo) { vm.undo() }
                LabelButton("↷", false, w = 32.dp, h = 32.dp, enabled = canRedo) { vm.redo() }
                LabelButton(Theory.label(scaleRoot, scaleType), scaleType > 0, Zk.accent, w = 84.dp, h = 32.dp) { scaleDialog = true }
                Box {
                    LabelButton("Tools", paintMode || vm.ghostNotes, Zk.accent, w = 56.dp, h = 32.dp) { toolsMenu = true }
                    androidx.compose.material3.DropdownMenu(toolsMenu, { toolsMenu = false }) {
                        androidx.compose.material3.DropdownMenuItem(text = { Text((if (vm.ghostNotes) "✓ " else "") + "Ghost notes (other tracks)") }, onClick = { toolsMenu = false; vm.ghostNotes = !vm.ghostNotes })
                        androidx.compose.material3.DropdownMenuItem(text = { Text((if (paintMode) "✓ " else "") + "Paint notes (drag in the grid)") }, onClick = { toolsMenu = false; paintMode = !paintMode })
                        androidx.compose.material3.DropdownMenuItem(text = { Text("Chord stamp…") }, onClick = { toolsMenu = false; chordDialog = true })
                        androidx.compose.material3.HorizontalDivider()
                        for (t in NoteTool.values()) androidx.compose.material3.DropdownMenuItem(text = { Text(t.label) }, onClick = { toolsMenu = false; tool = t })
                    }
                }
                stampChord?.let { c -> LabelButton("♪ " + c.suffix.ifEmpty { "maj" } + " ✕", true, Zk.accent, w = 64.dp, h = 32.dp) { stampChord = null } }
                LabelButton("Vel", vm.velocityPane, Zk.accent, w = 44.dp, h = 32.dp) { vm.velocityPane = !vm.velocityPane }
                LabelButton("Select", selectMode, w = 56.dp, h = 32.dp) { selectMode = !selectMode }
                if (selNotes.isEmpty()) {
                    Text("Len", color = Zk.dim, fontSize = 11.sp)
                    for ((label, v) in listOf("¼" to 0.25f, "½" to 0.5f, "1" to 1f, "2" to 2f)) LabelButton(label, defaultLen == v) { defaultLen = v }
                }
            }
        }
        // The ruler (the seek bar) has the whole width to itself, on its own row under the buttons: it spans the same width as the grid below, so the two scroll over exactly the same range and never drift apart.
        Row(Modifier.fillMaxWidth().height(30.dp).background(Zk.panel)) {
            Spacer(Modifier.width(KeysW))
            Box(Modifier.weight(1f).fillMaxHeight().onSizeChanged { viewportPx = it.width }.horizontalScroll(hs)) {
                Canvas(Modifier.width(totalW).fillMaxHeight().scrubRuler(ppb) { vm.seekPatternBeat(it) }) {
                    val pw = ppb * density.density; var b = 0
                    while (b <= beats) {
                        val x = gridLineX(b * pw); val bar = b % 4 == 0
                        drawLine(if (bar) Zk.dim else Zk.line, Offset(x, if (bar) 10.dp.toPx() else 20.dp.toPx()), Offset(x, size.height), 1f)
                        if (bar) drawText(tm.measure("${b / 4 + 1}", TextStyle(color = Zk.dim, fontSize = 10.sp)), topLeft = Offset(x + 4.dp.toPx(), 2.dp.toPx())); b++
                    }
                    if (rollHead >= 0f) drawPlayhead(rollHead * pw, Zk.accent, head = true)
                }
            }
        }
        val showBar = selNotes.isNotEmpty() || vm.noteClip.isNotEmpty()
        var barWas by remember { mutableStateOf(showBar) }
        val barPx = with(density) { 40.dp.toPx() }
        LaunchedEffect(showBar) { if (showBar != barWas) { barWas = showBar; vs.scrollBy(if (showBar) barPx else -barPx) } }
        if (showBar) {
                // The actions of the selection (and Paste) sit under the scale bar, only while there is something to act on. The grid is scrolled by the bar's height when it comes or goes, so the cells stay under the finger.
                Row(Modifier.fillMaxWidth().height(40.dp).background(Zk.panel2).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (selNotes.isEmpty()) {
                        LabelButton("Paste ${vm.noteClip.size}", false, w = 78.dp, h = 30.dp) { val at = (maxOf(0f, rollHead) / SNAP).roundToInt() * SNAP; val pasted = vm.pasteNotes(track, at); selection.clear(); selection.addAll(pasted) }
                        Text("at the playhead", color = Zk.dim, fontSize = 11.sp)
                        LabelButton("All", false, w = 38.dp, h = 30.dp) { selection.clear(); selection.addAll(track.notes) }
                    } else {
                    Text("${selNotes.size} note${if (selNotes.size > 1) "s" else ""}" + (if (selNotes.size > 1) NoteTools.chordName(selNotes.map { it.pitch })?.let { " · $it" } ?: "" else ""), color = track.color, fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, modifier = Modifier.widthIn(min = 52.dp))
                    LabelButton("Clone", false, w = 54.dp, h = 30.dp) { val copies = vm.cloneNotes(track, selNotes); selection.clear(); selection.addAll(copies) }
                    LabelButton("Copy", false, w = 48.dp, h = 30.dp) { vm.copyNotes(selNotes); vm.message = "${selNotes.size} note${if (selNotes.size > 1) "s" else ""} copied." }
                    LabelButton("Cut", false, w = 42.dp, h = 30.dp) { vm.cutNotes(track, selNotes); selection.clear() }
                    LabelButton("Del", false, Zk.danger, w = 42.dp, h = 30.dp) { vm.removeNotes(track, selNotes); selection.clear() }
                    val allSlide = selNotes.all { it.slide }
                    LabelButton("Slide", allSlide, Zk.accent, w = 50.dp, h = 30.dp) { mapSel { it.copy(slide = !allSlide) } }
                    Spacer(Modifier.width(4.dp))
                    fun transpose(d: Int) { if (selNotes.all { it.pitch + d in BOTTOM..TOP }) { mapSel { it.copy(pitch = it.pitch + d) }; preview = (selNotes.firstOrNull()?.pitch ?: 60) + d } }
                    for ((l, d) in listOf("−12" to -12, "−1" to -1, "+1" to 1, "+12" to 12)) LabelButton(l, false, w = 40.dp, h = 30.dp, enabled = selNotes.all { it.pitch + d in BOTTOM..TOP }) { transpose(d) }   // greyed when a selected note would leave the keyboard range
                    Spacer(Modifier.width(4.dp))
                    val avgVel = selNotes.map { it.velocity }.average().toInt()
                    var velDrag by remember(selNotes.size, avgVel) { mutableFloatStateOf(avgVel.toFloat()) }
                    Text("Vel ${velDrag.toInt()}", color = Zk.dim, fontSize = 11.sp, modifier = Modifier.widthIn(min = 44.dp))
                    androidx.compose.material3.Slider(velDrag, { velDrag = it }, Modifier.width(110.dp), valueRange = 1f..127f, onValueChangeFinished = { val v = velDrag.toInt().coerceIn(1, 127); mapSel { it.copy(velocity = v) } },
                        colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = track.color, activeTrackColor = track.color))
                    Spacer(Modifier.width(4.dp))
                    LabelButton("Quant", false, w = 52.dp, h = 30.dp) { mapSel { it.copy(start = ((it.start / SNAP).roundToInt() * SNAP).coerceAtLeast(0f)) } }
                    LabelButton("−", false, w = 32.dp, h = 30.dp, enabled = selNotes.any { it.length > SNAP + 1e-4f }) { mapSel { it.copy(length = (it.length - SNAP).coerceAtLeast(SNAP)) } }
                    Text(if (selNotes.size == 1) beatsLabel(selNotes[0].length) else "len", color = Zk.text, fontSize = 12.sp, maxLines = 1, softWrap = false, modifier = Modifier.widthIn(min = 34.dp))
                    LabelButton("+", false, w = 32.dp, h = 30.dp) { mapSel { it.copy(length = it.length + SNAP) } }
                    Spacer(Modifier.width(4.dp))
                    LabelButton("All", false, w = 38.dp, h = 30.dp) { selection.clear(); selection.addAll(track.notes) }
                    LabelButton("Inv", false, w = 38.dp, h = 30.dp) { val keep = track.notes.filter { it !in selSet }; selection.clear(); selection.addAll(keep) }
                    LabelButton("✕", false, w = 32.dp, h = 30.dp) { selection.clear() }
                    }
                }
        }
        // The bottom padding is part of the scrolled content: the lowest notes can be scrolled up away from the screen edge, where the system's gesture bar is.
        // Pinch: apart / together horizontally = time zoom, vertically = taller / shorter note rows. The point under the fingers stays under them.
        var anchor by remember { mutableStateOf<Triple<Float, Float, Pair<Float, Float>>?>(null) }   // beat, row index, (finger x, finger y)
        LaunchedEffect(ppb, vm.rollRowScale) {
            anchor?.let { (beat, row, c) ->
                hs.scrollTo((beat * ppb * density.density - c.first).toInt().coerceAtLeast(0))
                vs.scrollTo((row * with(density) { RowPx.toPx() } - c.second).toInt().coerceAtLeast(0)); anchor = null
            }
        }
        val ppbNow = rememberUpdatedState(ppb); val keysPx = with(density) { KeysW.toPx() }
        Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { viewH = it.height }) {
        Row(Modifier.fillMaxSize().pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                var prevX = 0f; var prevY = 0f; var pinching = false
                var cur = ppbNow.value; var curRow = vm.rollRowScale; var beat0 = 0f; var row0 = 0f
                do {
                    val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    val pts = ev.changes.filter { it.pressed }
                    if (pts.size >= 2) {
                        val a = pts[0].position; val b = pts[1].position
                        val sx = kotlin.math.abs(a.x - b.x); val sy = kotlin.math.abs(a.y - b.y); val cx = (a.x + b.x) / 2f - keysPx; val cy = (a.y + b.y) / 2f
                        if (!pinching) { beat0 = (hs.value + cx) / (cur * density.density); row0 = (vs.value + cy) / (18.dp.toPx() * curRow) }
                        if (pinching) {
                            if (sy > sx * 1.5f && prevY > 40f && sy > 40f) { val nr = (curRow * sy / prevY).coerceIn(0.6f, 2.6f); if (nr != curRow) { curRow = nr; anchor = Triple(beat0, row0, cx to cy); vm.rollRowScale = nr } }
                            else if (prevX > 40f && sx > 40f) { val nw = (cur * sx / prevX).coerceIn(DawViewModel.ZOOM_MIN, DawViewModel.ZOOM_MAX); if (nw != cur) { cur = nw; anchor = Triple(beat0, row0, cx to cy); vm.ppb = nw } }
                            ev.changes.forEach { it.consume() }
                        }
                        prevX = sx; prevY = sy; pinching = true
                    } else pinching = false
                } while (ev.changes.any { it.pressed })
            }
        }.verticalScroll(vs).padding(bottom = ScrollBottomPad)) {
            // keyboard column
            Column(Modifier.width(KeysW)) {
                val lit = vm.activePitches(track)
                for (p in TOP downTo BOTTOM) {
                    Box(Modifier.fillMaxWidth().height(RowPx).background(if (p in lit) (if (isBlack(p)) track.color else track.color.copy(alpha = .75f)) else if (isBlack(p)) Color(0xFF15171C) else Color(0xFFD9DCE2)).border(0.5.dp, Zk.line)
                        .pointerInput(p) { detectTapGestures(onPress = { vm.liveNote(track, true, p); tryAwaitRelease(); vm.liveNote(track, false, p) }) },
                        contentAlignment = Alignment.CenterEnd) {
                        Text(Theory.name(p), fontSize = 9.sp, color = if (p in lit) Color.Black else if (isBlack(p)) Color(0xFFC9CDD6) else Color(0xFF333843), maxLines = 1, softWrap = false, modifier = Modifier.padding(end = 4.dp))
                    }
                }
            }
            Box(Modifier.weight(1f).horizontalScroll(hs)) {
                Box(Modifier.width(totalW).height(RowPx * rows)) {
                    Canvas(Modifier.matchParentSize()
                        .pointerInput(ppb, track, vm.rollRowScale) {
                            val pw = ppb * density.density; val rowPx = RowPx.toPx()
                            val slop = viewConfiguration.touchSlop
                            val handleR = 28.dp.toPx(); val tol = 8.dp.toPx()
                            val lpTime = viewConfiguration.longPressTimeoutMillis
                            var lastTapAt = 0L; var lastTapNote: NoteM? = null; var lastEmptyTapAt = 0L
                            fun hitRect(r: androidx.compose.ui.geometry.Rect) = track.notes.filter { n ->
                                val nx0 = n.start * pw; val nx1 = (n.start + n.length) * pw; val ny0 = (TOP - n.pitch) * rowPx
                                nx1 >= r.left && nx0 <= r.right && ny0 + rowPx >= r.top && ny0 <= r.bottom
                            }
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                barVisible = false
                                val x0 = down.position.x; val y0 = down.position.y
                                val pitch0 = (TOP - floor(y0 / rowPx).toInt()).coerceIn(BOTTOM, TOP)
                                var mode = 0  // 0 empty, 1 move, 2 resize the end, 3 resize the start (one note)
                                var target: NoteM? = null
                                val selNow = selection.filter { track.notes.contains(it) }
                                var cur: NoteM? = null
                                run {  // the handles of the selected notes win: easy to grab, even on tiny notes; the nearest one is taken
                                    var best = handleR
                                    for (nn in selNow) {
                                        val cy = (TOP - nn.pitch) * rowPx + rowPx / 2
                                        val de = hypot(x0 - (nn.start + nn.length) * pw, y0 - cy); val ds = hypot(x0 - nn.start * pw, y0 - cy)
                                        if (de < best) { best = de; mode = 2; target = nn; cur = nn }
                                        if (ds < best) { best = ds; mode = 3; target = nn; cur = nn }
                                    }
                                }
                                if (target == null) {
                                    val hit = track.notes.lastOrNull { it.pitch == pitch0 && x0 >= it.start * pw - tol && x0 <= (it.start + it.length) * pw + tol }
                                    if (hit != null) {
                                        target = hit
                                        val zone = minOf(hit.length * pw * 0.4f, 22.dp.toPx())
                                        mode = if (x0 > (hit.start + hit.length) * pw - zone) 2 else 1
                                    }
                                }
                                val handleGrab = cur != null && target === cur && mode != 1
                                // tap, drag, or long press (in empty space)
                                val t0 = System.currentTimeMillis(); var rect = false; var paint = false; var lastPos = down.position
                                while (true) {
                                    val waitLong = mode == 0 && !selectMode
                                    val ev = if (waitLong) withTimeoutOrNull(maxOf(1L, lpTime - (System.currentTimeMillis() - t0))) { awaitPointerEvent(PointerEventPass.Final) }
                                             else awaitPointerEvent(PointerEventPass.Main)
                                    if (ev == null) { if ((lastPos - down.position).getDistance() > slop) return@awaitEachGesture; rect = true; break }
                                    val c = ev.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                                    if (waitLong && c.isConsumed) return@awaitEachGesture  // the timeline is being scrolled
                                    lastPos = c.position
                                    if (!c.pressed) {
                                        val now = System.currentTimeMillis()
                                        if (target == null) {
                                            if (selectMode) selection.clear()
                                            else if (selNow.size > 1) {   // with several notes selected: one tap elsewhere does nothing, a second one deselects them all
                                                if (now - lastEmptyTapAt < 450) { selection.clear(); lastEmptyTapAt = 0L } else lastEmptyTapAt = now
                                            } else { val st = floor(x0 / pw / SNAP) * SNAP
                                                val sc = stampChord
                                                if (sc != null) { val ps = NoteTools.stamp(pitch0, sc, stampInv).filter { it in BOTTOM..TOP }; val made = ps.map { NoteM(it, st, defaultLen, 100) }; vm.editNotes(track, emptyList(), made, "Chord"); selection.clear(); selection.addAll(made); preview = pitch0 }
                                                else { vm.addNote(track, pitch0, st, defaultLen); selection.clear(); track.notes.lastOrNull()?.let { selection.add(it) }; preview = pitch0 } }
                                        } else if (!handleGrab && lastTapNote === target && now - lastTapAt < 320) {
                                            vm.removeNote(track, target); selection.remove(target); lastTapNote = null
                                        } else {
                                            if (selectMode) { if (!selection.remove(target)) selection.add(target); barRequest++ }   // selecting never plays the note
                                            else { selection.clear(); selection.add(target) }
                                            lastTapNote = target; lastTapAt = now
                                        }
                                        return@awaitEachGesture
                                    }
                                    if ((c.position - down.position).getDistance() > slop) {
                                        if (mode != 0) { c.consume(); break }
                                        if (selectMode) { c.consume(); rect = true; break }
                                        if (paintMode && target == null) { c.consume(); paint = true; break }
                                    }
                                }
                                if (paint) {   // painting: a run of notes, one every note length, following the finger's row; added together when the finger lifts
                                    paintPrev.clear()
                                    var nextStart = floor(x0 / pw / SNAP) * SNAP
                                    fun paintTo(x: Float, y: Float) {
                                        val pit = (TOP - floor(y / rowPx).toInt()).coerceIn(BOTTOM, TOP)
                                        val at = x / pw
                                        while (nextStart <= at && paintPrev.size < 256) { paintPrev.add(NoteM(pit, nextStart, defaultLen, 100)); nextStart += defaultLen }
                                    }
                                    paintTo(x0, y0); paintTo(lastPos.x, lastPos.y)
                                    while (true) {
                                        val ev = awaitPointerEvent(); val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!c.pressed) break
                                        c.consume(); paintTo(c.position.x, c.position.y)
                                    }
                                    val made = paintPrev.toList(); paintPrev.clear()
                                    if (made.isNotEmpty()) { vm.editNotes(track, emptyList(), made, "Paint notes"); selection.clear(); selection.addAll(made) }
                                    return@awaitEachGesture
                                }
                                if (rect) {   // rectangle selection: every note it touches (replaces the selection); near an edge the grid scrolls
                                    rectAnchor = Offset(x0, y0); rectFinger = Offset(x0 - hs.value, y0 - vs.value); updateRect()
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!c.pressed) break
                                        c.consume()
                                        rectFinger = Offset(c.position.x - hs.value, c.position.y - vs.value); updateRect()
                                    }
                                    rectAnchor = null; rectFinger = null; rectSel = null
                                    if (selection.isNotEmpty()) barRequest++
                                    return@awaitEachGesture
                                }
                                val o = target ?: return@awaitEachGesture
                                val group: List<NoteM> = if (o in selNow) selNow else listOf(o)
                                if (o !in selNow) { selection.clear(); selection.add(o) }
                                val grab = x0 / pw - o.start; val endFixed = o.start + o.length
                                val minStart = group.minOf { it.start }; val minPitch = group.minOf { it.pitch }; val maxPitch = group.maxOf { it.pitch }
                                dragPrev = group.associateWith { it }
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!c.pressed) break
                                    c.consume()
                                    val beat = c.position.x / pw
                                    dragPrev = when (mode) {
                                        2 -> {
                                            val newEnd = ((beat / SNAP).roundToInt() * SNAP).coerceAtLeast(o.start + SNAP); val dLen = newEnd - (o.start + o.length)
                                            group.associateWith { it.copy(length = (it.length + dLen).coerceAtLeast(SNAP)) }
                                        }
                                        3 -> {   // the start handle: every selected note moves its start by the same amount (none goes below 0 or under the smallest length)
                                            val want = ((beat / SNAP).roundToInt() * SNAP) - o.start
                                            val dS = want.coerceIn(-minStart, group.minOf { it.length } - SNAP)
                                            group.associateWith { it.copy(start = it.start + dS, length = it.length - dS) }
                                        }
                                        else -> {
                                            val newStart = (((beat - grab) / SNAP).roundToInt() * SNAP)
                                            val dStart = (newStart - o.start).coerceAtLeast(-minStart)
                                            val pitchNow = (TOP - floor(c.position.y / rowPx).toInt())
                                            val dPitch = (pitchNow - o.pitch).coerceIn(BOTTOM - minPitch, TOP - maxPitch)
                                            group.associateWith { it.copy(pitch = it.pitch + dPitch, start = it.start + dStart) }
                                        }
                                    }
                                }
                                val result = dragPrev; dragPrev = null
                                if (result != null) {
                                    val changed = result.filter { (a, b) -> a.pitch != b.pitch || a.start != b.start || a.length != b.length }
                                    if (changed.isNotEmpty()) {
                                        vm.replaceNotes(track, changed)
                                        selection.clear(); selection.addAll(group.map { result[it] ?: it })
                                        val np = result[o]?.pitch; if (np != null && np != o.pitch) preview = np
                                    }
                                }
                            }
                        }) {
                        val rowPx = RowPx.toPx(); val pw = ppb * density.density
                        for (p in TOP downTo BOTTOM) {
                            val y = (TOP - p) * rowPx
                            val rowCol = if (scaleType > 0) (if (Theory.isRoot(p, scaleRoot)) Color(0xFF26342F) else if (Theory.inScale(p, scaleRoot, scaleType)) Color(0xFF20252C) else Color(0xFF0E1013))
                                         else if (isBlack(p)) Color(0xFF121418) else Color(0xFF181B20)
                            drawRect(rowCol, Offset(0f, y), Size(size.width, rowPx))
                            drawLine(if (p % 12 == 0) Zk.dim.copy(alpha = .5f) else Zk.line.copy(alpha = .5f), Offset(0f, y), Offset(size.width, y), 1f)
                        }
                        // Grid lines follow the snap setting (as fine as is still readable), so the lines you see are the positions notes snap to.
                        var step = SNAP; while (step * pw < 9.dp.toPx() && step < 1f) step *= 2f
                        if (step >= 1f) step = 1f
                        var k = 0
                        while (k * step <= beats) {
                            val b = k * step; val gx = gridLineX(b * pw)
                            // the coarser the position (bar, beat, 1/8, 1/16...), the stronger the line: finer lines fade in as you zoom
                            val col = if (b % 4f == 0f) Zk.dim.copy(alpha = .5f) else if (b % 1f == 0f) Zk.line else if (b % 0.5f == 0f) Zk.line.copy(alpha = .4f) else if (b % 0.25f == 0f) Zk.line.copy(alpha = .3f) else if (b % 0.125f == 0f) Zk.line.copy(alpha = .22f) else Zk.line.copy(alpha = .15f)
                            drawLine(col, Offset(gx, 0f), Offset(gx, size.height), 1f); k++
                        }
                        if (vm.ghostNotes) for (gt in vm.tracks) if (gt !== track && gt.kind == TrackKind.Instrument)
                            for (gn in gt.notes) drawRoundRect(gt.color.copy(alpha = .3f), Offset(gridPx(gn.start * pw), (TOP - gn.pitch) * rowPx + 2), Size(maxOf(3f, gridPx(gn.length * pw) - 1), rowPx - 4), CornerRadius(3f))
                        for (pn in paintPrev) drawRoundRect(track.color.copy(alpha = .55f), Offset(gridPx(pn.start * pw), (TOP - pn.pitch) * rowPx + 1), Size(maxOf(4f, gridPx(pn.length * pw) - 1), rowPx - 2), CornerRadius(4f))
                        val prev = dragPrev
                        for (n in track.notes) {
                            val shown = prev?.get(n) ?: n
                            val y = (TOP - shown.pitch) * rowPx
                            val nx = gridPx(shown.start * pw); val w = maxOf(4f, gridPx((shown.start + shown.length) * pw) - nx - 1)
                            drawRoundRect(track.color, Offset(nx, y + 1), Size(w, rowPx - 2), CornerRadius(4f))
                            if (n.slide) { val tri = androidx.compose.ui.graphics.Path().apply { moveTo(nx, y + 1); lineTo(nx + 10.dp.toPx(), y + rowPx / 2); lineTo(nx, y + rowPx - 1); close() }; drawPath(tri, Color(0xFF0B0D10)) }   // slide note: a dark arrow at its start
                            if (rowPx >= 14.dp.toPx() && w >= 26.dp.toPx()) drawText(tm.measure(Theory.name(shown.pitch), TextStyle(color = Color(0xFF0B0D10), fontSize = 10.sp)), topLeft = Offset(nx + 4.dp.toPx(), y + (rowPx - 12.dp.toPx()) / 2))
                            if (n in selSet) {
                                drawRoundRect(Color.White, Offset(nx, y + 1), Size(w, rowPx - 2), CornerRadius(4f), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                                // every selected note shows its two resize handles; using one of them resizes all the selected notes together
                                val cy = y + rowPx / 2
                                for (hx in floatArrayOf(nx, nx + w)) { drawCircle(Color.White, 8.dp.toPx(), Offset(hx, cy)); drawCircle(track.color, 4.dp.toPx(), Offset(hx, cy)) }
                                if (prev != null && selSet.size == 1) drawText(tm.measure(beatsLabel(shown.length), TextStyle(color = Color.White, fontSize = 12.sp)), topLeft = Offset(nx, maxOf(0f, y - 16.dp.toPx())))
                            }
                        }
                        rectSel?.let { r -> drawRect(Zk.accent.copy(alpha = .14f), r.topLeft, r.size); drawRect(Zk.accent, r.topLeft, r.size, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx())) }
                    }
                    val x = with(density) { (maxOf(0f, rollHead) * ppb).dp.roundToPx() }
                    if (rollHead >= 0f) Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(x, 0) }.width(2.dp).fillMaxHeight().background(Zk.accent))
                    // ---- floating bars: over the selection (Clone, Copy, Cut, Delete) / Paste at the playhead when nothing is selected
                    val barH = 36.dp
                    if (barVisible && selNotes.isNotEmpty() && dragPrev == null && rectSel == null) {
                        val rowPxF = with(density) { RowPx.toPx() }; val pwF = with(density) { ppb.dp.toPx() }
                        val minS = selNotes.minOf { it.start }; val maxE = selNotes.maxOf { it.start + it.length }; val topP = selNotes.maxOf { it.pitch }; val botP = selNotes.minOf { it.pitch }
                        var barW by remember { mutableIntStateOf(with(density) { 200.dp.roundToPx() }) }
                        FloatingBar(Modifier.offset {
                            val cx = ((minS + maxE) / 2f * pwF - barW / 2f).coerceIn(hs.value + 6.dp.toPx(), maxOf(hs.value + 6.dp.toPx(), hs.value + viewportPx - barW - 6.dp.toPx()))
                            var y = (TOP - topP) * rowPxF - barH.toPx() - 8.dp.toPx()
                            if (y < vs.value + 4.dp.toPx()) y = (TOP - botP + 1) * rowPxF + 8.dp.toPx()   // no room above: below the selection
                            androidx.compose.ui.unit.IntOffset(cx.roundToInt(), y.roundToInt())
                        }.onSizeChanged { barW = it.width }) {
                            BarButton("Clone") { val copies = vm.cloneNotes(track, selNotes); selection.clear(); selection.addAll(copies); barRequest++ }
                            BarButton("Copy") { vm.copyNotes(selNotes); vm.message = "${selNotes.size} note${if (selNotes.size > 1) "s" else ""} copied."; barVisible = false }
                            BarButton("Cut") { vm.cutNotes(track, selNotes); selection.clear(); barVisible = false }
                            BarButton("Del", Zk.danger) { vm.removeNotes(track, selNotes); selection.clear(); barVisible = false }
                        }
                    }
                }
            }
        }
        }
        if (vm.velocityPane) VelocityPane(track, ppb, totalW, hs, selSet, rollHead, vm.noteLane, { vm.noteLane = it }) { prop, changes -> applyNoteProp(prop, changes) }
        }
    }
}

/** A small floating row of actions drawn over the notes. */
@Composable
private fun FloatingBar(modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.height(36.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp)).background(Zk.panel).border(1.dp, Zk.accent, androidx.compose.foundation.shape.RoundedCornerShape(10.dp)).padding(horizontal = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp), content = content)
}
@Composable
private fun BarButton(text: String, color: Color = Zk.text, onClick: () -> Unit) {
    Text(text, color = color, fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1, softWrap = false,
        modifier = Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(7.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp))
}

@Composable private fun rememberStartScroll(): Int = with(LocalDensity.current) { (RowPx.toPx() * (TOP - 84)).toInt() }  // start around C6 -> C4 area

/** Empty room kept below scrolling content so that the last rows are not under the thumb / the system navigation gesture. */
val ScrollBottomPad = 120.dp

/** The note properties the lane under the piano roll can edit. Everything but velocity is -127..127 with 0 = unchanged. */
internal class NotePropDef(val name: String, val lo: Int, val hi: Int, val unit: (Int) -> String)
internal val NoteProps = listOf(
    NotePropDef("Velocity", 1, 127) { "$it" },
    NotePropDef("Pan", -127, 127) { if (it == 0) "C" else if (it < 0) "L ${-it * 100 / 127}" else "R ${it * 100 / 127}" },
    NotePropDef("Cutoff", -127, 127) { "%+d".format(it * 100 / 127) + "%" },
    NotePropDef("Resonance", -127, 127) { "%+d".format(it * 100 / 127) + "%" },
    NotePropDef("Fine pitch", -127, 127) { "%+d c".format((it * 100f / 127f).roundToInt()) },
    NotePropDef("Release", -127, 127) { "x%.2f".format(Math.pow(2.0, it / 127.0 * 2.0)) },
)
internal fun NoteM.prop(i: Int) = when (i) { 0 -> velocity; 1 -> pan; 2 -> cutoff; 3 -> res; 4 -> fine; else -> release }
internal fun NoteM.withProp(i: Int, v: Int): NoteM { val d = NoteProps[i]; val x = v.coerceIn(d.lo, d.hi); return when (i) { 0 -> copy(velocity = x); 1 -> copy(pan = x); 2 -> copy(cutoff = x); 3 -> copy(res = x); 4 -> copy(fine = x); else -> copy(release = x) } }

/**
 * The lane under the piano roll: one stem per note at the note's start showing one property of the notes (velocity, or the per-note pan, cutoff,
 * resonance, fine pitch, release: pick it with the name at the left). Drag a stem to set that note's value; drag sideways to paint the notes you pass;
 * when the touched note is part of a selection of several notes, every selected note moves by the same amount. The change is applied when the finger
 * lifts (one undo step). Scrolls with the grid above. Pan, cutoff, resonance and fine pitch rest at the middle line (0 = unchanged).
 */
@Composable
private fun VelocityPane(track: TrackM, ppb: Float, totalW: androidx.compose.ui.unit.Dp, hs: androidx.compose.foundation.ScrollState, selected: Set<NoteM>, playhead: Float,
                         prop: Int, onProp: (Int) -> Unit, onCommit: (Int, Map<NoteM, Int>) -> Unit) {
    val density = LocalDensity.current
    var shown by remember { mutableStateOf<Map<NoteM, Int>>(emptyMap()) }   // values while a finger is down
    var touched by remember { mutableStateOf<NoteM?>(null) }
    var menu by remember { mutableStateOf(false) }
    val def = NoteProps[prop]; val bipolar = def.lo < 0
    val padTop = 14.dp; val padBottom = 6.dp
    val latestNotes = rememberUpdatedState(track.notes.toList()); val latestSel = rememberUpdatedState(selected)
    Row(Modifier.fillMaxWidth().height(84.dp).background(Zk.panel)) {
        Column(Modifier.width(KeysW).fillMaxHeight().background(Zk.panel2).padding(4.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Box {
                Text(def.name + " ▾", color = Zk.accent, fontSize = 10.sp, maxLines = 1, softWrap = false, modifier = Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp)).clickable { menu = true }.padding(vertical = 3.dp))
                androidx.compose.material3.DropdownMenu(menu, { menu = false }) {
                    NoteProps.forEachIndexed { i, d -> androidx.compose.material3.DropdownMenuItem(text = { Text(d.name, color = if (i == prop) Zk.accent else Zk.text) }, onClick = { menu = false; onProp(i) }) }
                }
            }
            val t = touched
            Text(if (t != null) def.unit(shown[t] ?: t.prop(prop)) else "", color = Zk.text, fontSize = 13.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1, softWrap = false)
        }
        Box(Modifier.weight(1f).fillMaxHeight().horizontalScroll(hs)) {
            Canvas(Modifier.width(totalW).fillMaxHeight().pointerInput(ppb, track, prop) {
                val pw = ppb * density.density
                val top = padTop.toPx(); val bottom = padBottom.toPx()
                val hitR = 16.dp.toPx()
                val span = (def.hi - def.lo).toFloat()
                fun valAt(y: Float): Int {
                    val f = ((size.height - bottom - y) / (size.height - top - bottom)).coerceIn(0f, 1f)
                    val v = (def.lo + f * span).roundToInt()
                    return if (bipolar && kotlin.math.abs(v) <= 3) 0 else v   // a snap to "unchanged" near the middle line
                }
                fun yOf(v: Int) = size.height - bottom - (v - def.lo) / span * (size.height - top - bottom)
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val notes = latestNotes.value
                    // the stem under the finger; when several stand at the same place (a chord) the one whose head is nearest to the finger
                    fun pick(x: Float, y: Float): NoteM? = notes.filter { kotlin.math.abs(it.start * pw - x) <= hitR }
                        .minByOrNull { kotlin.math.abs(it.start * pw - x) * 0.4f + kotlin.math.abs(yOf(it.prop(prop)) - y) }
                    val first = pick(down.position.x, down.position.y) ?: return@awaitEachGesture
                    down.consume()
                    val group = if (first in latestSel.value && latestSel.value.size > 1) latestSel.value.toList() else listOf(first)
                    val vals = HashMap<NoteM, Int>()
                    fun move(x: Float, y: Float) {
                        val v = valAt(y)
                        if (group.size > 1) { val d = v - first.prop(prop); for (n in group) vals[n] = (n.prop(prop) + d).coerceIn(def.lo, def.hi) }
                        else { val n = pick(x, y)?.takeIf { it === first || group.size == 1 } ?: first; vals[n] = v; touched = n }
                        shown = HashMap(vals)
                    }
                    touched = first; move(down.position.x, down.position.y)
                    while (true) {
                        val ev = awaitPointerEvent(); val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        c.consume()
                        if (!c.pressed) break
                        move(c.position.x, c.position.y)
                    }
                    val result = HashMap(vals); shown = emptyMap(); touched = null
                    onCommit(prop, result)
                }
            }) {
                val pw = ppb * density.density; val top = padTop.toPx(); val bottom = padBottom.toPx(); val span = (def.hi - def.lo).toFloat()
                fun yOf(v: Int) = size.height - bottom - (v - def.lo) / span * (size.height - top - bottom)
                var b = 0
                while (b <= totalW.toPx() / pw) { drawLine(if (b % 4 == 0) Zk.dim.copy(alpha = .5f) else Zk.line.copy(alpha = .5f), Offset(gridLineX(b * pw), 0f), Offset(gridLineX(b * pw), size.height), 1f); b++ }
                val ref = if (bipolar) listOf(def.lo, 0, def.hi) else listOf(1, 64, 127)
                for (r in ref) { val yy = yOf(r); drawLine(if (bipolar && r == 0) Zk.dim.copy(alpha = .8f) else Zk.line.copy(alpha = .6f), Offset(0f, yy), Offset(size.width, yy), if (bipolar && r == 0) 2f else 1f) }
                val baseY = if (bipolar) yOf(0) else size.height - bottom
                for (n in track.notes) {
                    val v = shown[n] ?: n.prop(prop); val x = n.start * pw; val y = yOf(v)
                    val sel = n in selected; val active = n === touched || (shown.isNotEmpty() && n in shown)
                    drawLine(track.color.copy(alpha = if (sel || active) 1f else .75f), Offset(x, baseY), Offset(x, y), 3.dp.toPx())
                    drawCircle(if (sel) Color.White else track.color, 6.dp.toPx(), Offset(x, y))
                    if (sel) drawCircle(track.color, 3.dp.toPx(), Offset(x, y))
                }
                if (playhead >= 0f) drawLine(Zk.accent, Offset(playhead * pw, 0f), Offset(playhead * pw, size.height), 2f)
            }
        }
    }
}
