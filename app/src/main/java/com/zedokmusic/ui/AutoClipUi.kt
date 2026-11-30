package com.zedokmusic.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.zedokmusic.model.*
import kotlin.math.floor
import kotlin.math.roundToInt

/** Height of one row of the playlist's automation lane (one row per automation clip). */
val AutoRowH = 36.dp

/** The left part of the automation lane: the name of each clip, the track and parameter it drives. Nothing at all when there is no automation clip. */
@Composable
fun AutoClipHeader(vm: DawViewModel) {
    if (vm.autoClips.isEmpty()) return
    Column(Modifier.width(196.dp).background(Zk.panel).border(0.5.dp, Zk.line)) {
        vm.autoClips.toList().forEach { c ->
            val sel = vm.selectedAutoClip === c
            Row(Modifier.fillMaxWidth().height(AutoRowH).clickable { vm.selectedAutoClip = c }.background(if (sel) Zk.panel2 else Color.Transparent).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(c.track.color)); Spacer(Modifier.width(6.dp))
                Column { Text(c.name, color = if (sel) Zk.accent else Zk.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1); Text(c.track.name + " · " + c.paramName, color = Zk.dim, fontSize = 9.sp, maxLines = 1) }
            }
        }
    }
}

/**
 * The automation lane of the playlist: one row per automation clip. Tap an empty place of a clip's row to put that clip there (on the beat); tap a placement to edit the curve;
 * drag it to move it; long press for more (duplicate, repeat, make unique, delete). Every placement of a clip plays the same curve.
 */
@Composable
fun AutoClipTimeline(vm: DawViewModel, totalBeats: Float, ppb: Float) {
    val clips = vm.autoClips.toList(); if (clips.isEmpty()) return
    val density = LocalDensity.current
    var editing by remember { mutableStateOf<AutoClipM?>(null) }
    Box(Modifier.fillMaxWidth().height(AutoRowH * clips.size).background(Zk.bg)) {
        Canvas(Modifier.matchParentSize().pointerInput(ppb, clips.size) {
            detectTapGestures { off ->
                val row = (off.y / with(density) { AutoRowH.toPx() }).toInt().coerceIn(0, clips.size - 1)
                vm.placeAutoClip(clips[row], floor(off.x / (ppb * density.density)))
            }
        }) {
            val pw = ppb * density.density; val rh = AutoRowH.toPx(); var b = 0
            while (b <= totalBeats) { val gx = gridLineX(b * pw); drawLine(if (b % 4 == 0) Zk.line else Zk.line.copy(alpha = .3f), Offset(gx, 0f), Offset(gx, size.height), 1f); b++ }
            for (r in 0..clips.size) drawLine(Zk.line, Offset(0f, r * rh), Offset(size.width, r * rh), 1f)
        }
        for (p in vm.autoPlaces.toList()) AutoPlaceBlock(vm, p, clips.indexOf(p.clip), ppb) { editing = p.clip }
    }
    editing?.let { AutoClipEditor(vm, it) { editing = null } }
}

@Composable
private fun AutoPlaceBlock(vm: DawViewModel, p: AutoPlaceM, row: Int, ppb: Float, onEdit: () -> Unit) {
    if (row < 0) return
    val density = LocalDensity.current
    var dx by remember(p) { mutableFloatStateOf(0f) }
    var menu by remember { mutableStateOf(false) }
    val pw = ppb * density.density; val col = p.clip.track.color
    val selected = vm.selectedAutoClip === p.clip
    val len = p.len()
    Box(Modifier.offset { IntOffset((p.start * pw + dx).roundToInt(), with(density) { (AutoRowH * row).roundToPx() }) }
        .width(with(density) { (len * pw).coerceAtLeast(10.dp.toPx()).toDp() }).height(AutoRowH).padding(1.dp)
        .clip(RoundedCornerShape(6.dp)).background(col.copy(alpha = if (selected) .5f else .32f)).border(if (selected) 2.dp else 1.dp, if (selected) Color.White else col, RoundedCornerShape(6.dp))
        .pointerInput(p, ppb) { detectTapGestures(onTap = { vm.selectedAutoClip = p.clip; onEdit() }, onLongPress = { vm.selectedAutoClip = p.clip; menu = true }) }
        .pointerInput(p, ppb) {
            detectDragGestures(onDragStart = { vm.selectedAutoClip = p.clip }, onDrag = { ch, d -> ch.consume(); dx += d.x }, onDragEnd = {
                val start = Math.round((p.start * pw + dx) / pw).toFloat(); dx = 0f; vm.moveAutoPlace(p, start)
            }, onDragCancel = { dx = 0f })
        }) {
        Canvas(Modifier.matchParentSize().padding(vertical = 3.dp)) {   // the curve, repeated over the placement
            val cl = p.clip.length.coerceAtLeast(0.01f); val pts = p.clip.points.toList(); if (pts.isEmpty()) return@Canvas
            fun X(b: Float) = b / len * size.width
            fun Y(v: Float) = (1f - v) * size.height
            val path = Path(); var tile = 0f; var started = false
            while (tile < len - 1e-4f) {
                for ((i, q) in pts.withIndex()) {
                    val x = tile + q.beat; if (x > len) break
                    if (!started) { path.moveTo(X(x), Y(q.value)); started = true }
                    else { val pr = pts[i - 1]
                        if (pr.shape == 1) { path.lineTo(X(x), Y(pr.value)); path.lineTo(X(x), Y(q.value)) }
                        else if (pr.shape == 0 && pr.tension == 0f) path.lineTo(X(x), Y(q.value))
                        else for (k in 1..16) { val u = k / 16f; path.lineTo(X(tile + pr.beat + (q.beat - pr.beat) * u), Y(pr.value + (q.value - pr.value) * AutoCurve.at(pr.shape, pr.tension, u))) } }
                }
                tile += cl
            }
            drawPath(path, Color.White.copy(alpha = .9f), style = Stroke(2f))
        }
        Text(p.clip.name, color = Color.White, fontSize = 10.sp, maxLines = 1, modifier = Modifier.align(Alignment.TopStart).padding(start = 5.dp, top = 1.dp))
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(text = { Text("Edit curve") }, onClick = { menu = false; onEdit() })
            DropdownMenuItem(text = { Text("Duplicate (right after)") }, onClick = { menu = false; vm.duplicateAutoPlace(p) })
            if (vm.autoPlaces.count { it.clip === p.clip } > 1) DropdownMenuItem(text = { Text("Make unique (own copy)") }, onClick = { menu = false; vm.makeAutoPlaceUnique(p) })
            if (p.length != null) DropdownMenuItem(text = { Text("Back to the clip's length") }, onClick = { menu = false; vm.resizeAutoPlace(p, null) })
            for ((label, beats) in listOf("1 bar" to 4f, "2 bars" to 8f, "4 bars" to 16f, "8 bars" to 32f)) DropdownMenuItem(text = { Text("Play for $label (repeats or cuts)") }, onClick = { menu = false; vm.resizeAutoPlace(p, beats) })
            HorizontalDivider()
            DropdownMenuItem(text = { Text("Delete this placement", color = Zk.danger) }, onClick = { menu = false; vm.deleteAutoPlace(p) })
            DropdownMenuItem(text = { Text("Delete the clip and all its placements", color = Zk.danger) }, onClick = { menu = false; vm.deleteAutoClip(p.clip) })
        }
    }
}

/** Full-screen editor of an automation clip: its length and its curve (tap to add a point, drag to move, double-tap to delete). All placements follow what you draw. */
@Composable
fun AutoClipEditor(vm: DawViewModel, c: AutoClipM, onClose: () -> Unit) {
    var sel by remember(c) { mutableIntStateOf(-1) }
    var rename by remember { mutableStateOf(false) }
    var snapOn by remember { mutableStateOf(true) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = Zk.bg) {
            Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Column(Modifier.weight(1f)) { Text(c.name, color = c.track.color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1); Text(c.track.name + " · " + c.paramName + " · ${vm.autoPlaces.count { it.clip === c }} placement(s)", color = Zk.dim, fontSize = 11.sp, maxLines = 1) }
                    LabelButton("Rename", false, w = 80.dp) { rename = true }
                    LabelButton("Done", true, w = 70.dp) { onClose() }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Length", color = Zk.dim, fontSize = 11.sp)
                    for ((label, beats) in listOf("1 beat" to 1f, "2" to 2f, "1 bar" to 4f, "2 bars" to 8f, "4 bars" to 16f, "8 bars" to 32f)) LabelButton(label, c.length == beats, w = 68.dp) { vm.setAutoClipLength(c, beats) }
                    Spacer(Modifier.weight(1f))
                }
                CurveBar(c.points.getOrNull(sel), snapOn, { snapOn = it }) { np -> val pts = c.points.toMutableList(); pts[sel] = np; vm.setAutoClipPoints(c, pts) }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (c.points.isEmpty()) Text("Tap to add the first point.", color = Zk.dim, fontSize = 12.sp, modifier = Modifier.align(Alignment.Center))
                    PointsEditor(c, c.points, c.length, c.track.color, sel, { sel = it }, null, if (snapOn) com.zedokmusic.settings.AppSettings.snapBeats else 0f) { vm.setAutoClipPoints(c, it) }
                }
                Text("This curve is placed in the playlist's automation lane. Every placement plays the same curve; to give one placement its own, long-press it and choose Make unique. Points are in beats from the start of a placement; the last point's value holds until the next placement starts.", color = Zk.dim, fontSize = 10.sp)
            }
        }
    }
    if (rename) { var text by remember(c) { mutableStateOf(c.name) }
        AlertDialog(onDismissRequest = { rename = false }, containerColor = Zk.panel, title = { Text("Rename clip") }, text = { OutlinedTextField(text, { text = it }, singleLine = true) },
            confirmButton = { TextButton({ vm.renameAutoClip(c, text); rename = false }) { Text("OK") } }, dismissButton = { TextButton({ rename = false }) { Text("Cancel") } }) }
}
