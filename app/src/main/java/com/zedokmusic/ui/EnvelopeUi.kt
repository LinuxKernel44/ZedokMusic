package com.zedokmusic.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zedokmusic.model.ClipM
import com.zedokmusic.model.DawViewModel
import com.zedokmusic.model.EnvPt
import com.zedokmusic.model.TrackM

private const val MAX_GAIN = 2f   // top of the editor: +6 dB

/** Volume envelope of a clip: tap to add a point, drag a point to move it, long-press a point to delete it. */
@Composable
fun EnvelopeDialog(vm: DawViewModel, t: TrackM, c: ClipM, onDismiss: () -> Unit) {
    val len = c.lengthFrames.coerceAtLeast(1L)
    val color = t.color
    var dragIdx by remember { mutableIntStateOf(-1) }
    AlertDialog(onDismissRequest = onDismiss, containerColor = Zk.panel, title = { Text("Volume envelope", fontSize = 17.sp) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Canvas(Modifier.fillMaxWidth().height(180.dp).pointerInput(c) {
                fun px(p: EnvPt) = Offset(p.frame.toFloat() / len * size.width, size.height * (1f - p.gain / MAX_GAIN))
                fun near(o: Offset): Int { var best = -1; var bd = 28.dp.toPx(); c.envelope.forEachIndexed { i, p -> val d = (px(p) - o).getDistance(); if (d < bd) { bd = d; best = i } }; return best }
                fun at(o: Offset) = EnvPt((o.x / size.width * len).toLong().coerceIn(0L, len), ((1f - o.y / size.height) * MAX_GAIN).coerceIn(0f, MAX_GAIN))
                detectTapGestures(onTap = { o -> if (near(o) < 0) vm.setClipEnvelope(c, c.envelope + at(o)) },
                    onLongPress = { o -> val i = near(o); if (i >= 0) vm.setClipEnvelope(c, c.envelope.filterIndexed { k, _ -> k != i }) })
            }.pointerInput(c) {
                fun px(p: EnvPt) = Offset(p.frame.toFloat() / len * size.width, size.height * (1f - p.gain / MAX_GAIN))
                detectDragGestures(onDragStart = { o -> var best = -1; var bd = 28.dp.toPx(); c.envelope.forEachIndexed { i, p -> val d = (px(p) - o).getDistance(); if (d < bd) { bd = d; best = i } }; dragIdx = best },
                    onDragEnd = { dragIdx = -1 }, onDragCancel = { dragIdx = -1 }) { ch, _ ->
                    if (dragIdx >= 0 && dragIdx < c.envelope.size) {
                        val o = ch.position; val np = EnvPt((o.x / size.width * len).toLong().coerceIn(0L, len), ((1f - o.y / size.height) * MAX_GAIN).coerceIn(0f, MAX_GAIN))
                        val l = c.envelope.toMutableList(); l[dragIdx] = np
                        val moved = l[dragIdx]; vm.setClipEnvelope(c, l); dragIdx = c.envelope.indexOf(moved).let { if (it < 0) dragIdx else it }   // the list is kept sorted
                        ch.consume()
                    }
                }
            }) {
                drawRect(Zk.line.copy(alpha = .35f), Offset.Zero, size)
                val unity = size.height * (1f - 1f / MAX_GAIN)
                drawLine(Zk.line, Offset(0f, unity), Offset(size.width, unity), 1.5f)   // 0 dB
                val pts = c.envelope.map { Offset(it.frame.toFloat() / len * size.width, size.height * (1f - it.gain / MAX_GAIN)) }
                val path = Path()
                if (pts.isEmpty()) { path.moveTo(0f, unity); path.lineTo(size.width, unity) }
                else { path.moveTo(0f, pts.first().y); pts.forEach { path.lineTo(it.x, it.y) }; path.lineTo(size.width, pts.last().y) }
                drawPath(path, color, style = Stroke(2.5f))
                pts.forEachIndexed { i, p -> drawCircle(if (i == dragIdx) Color.White else color, 7.dp.toPx(), p); drawCircle(Zk.bg, 3.dp.toPx(), p) }
            }
            Text("Tap to add a point, drag a point to move it, long-press a point to delete it. The line is the gain over the clip: the middle line is unchanged (0 dB), the top is +6 dB, the bottom is silence.", color = Zk.dim, fontSize = 11.sp)
        }
    }, confirmButton = { TextButton(onDismiss) { Text("Done") } }, dismissButton = { TextButton({ vm.setClipEnvelope(c, emptyList()) }) { Text("Clear", color = Zk.danger) } })
}
