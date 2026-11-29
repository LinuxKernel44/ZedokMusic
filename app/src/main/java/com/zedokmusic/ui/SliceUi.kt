package com.zedokmusic.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zedokmusic.model.AudioFx
import com.zedokmusic.model.ClipM
import com.zedokmusic.model.DawViewModel
import com.zedokmusic.model.Pcm
import com.zedokmusic.model.TrackM
import java.io.File

/** Finds the transients (hits) of a clip and cuts the clip there; the sensitivity slider shows the cuts before anything is changed. */
@Composable
fun SliceDialog(vm: DawViewModel, t: TrackM, c: ClipM, onDismiss: () -> Unit) {
    val color = t.color
    var sens by remember { mutableFloatStateOf(0.5f) }
    val pcm by produceState<Pcm?>(null, c.path) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { AudioFx.readWav(File(c.path)) } }
    val hits by produceState(emptyList<Double>(), pcm, sens, c.offsetFrames, c.lengthFrames) {
        val p = pcm; value = if (p == null) emptyList() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            AudioFx.onsets(p, sens).map { it.toDouble() / p.rate }.filter { s -> val rel = s * 48000.0 - c.offsetFrames; rel > 64 && rel < c.lengthFrames - 64 }
        }
    }
    val peaks by produceState<ByteArray?>(null, c.path) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { vm.clipPeaks(c) } }
    AlertDialog(onDismissRequest = onDismiss, containerColor = Zk.panel, title = { Text("Slice by transients", fontSize = 17.sp) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Canvas(Modifier.fillMaxWidth().height(110.dp)) {
                drawRect(Zk.line.copy(alpha = .35f), Offset.Zero, size)
                val pk = peaks; val ff = c.fileFrames.coerceAtLeast(1L)
                if (pk != null && pk.size >= 2) {
                    val nbAll = pk.size / 2; val first = (nbAll.toLong() * c.offsetFrames / ff).toInt().coerceIn(0, nbAll - 1)
                    val nb = (nbAll.toLong() * (c.offsetFrames + c.lengthFrames) / ff).toInt().coerceIn(first + 1, nbAll) - first
                    val w = size.width.toInt().coerceAtLeast(1); val mid = size.height / 2
                    for (px in 0 until w) {
                        val b0 = first + (px.toLong() * nb / w).toInt(); val b1 = maxOf(b0 + 1, first + ((px + 1).toLong() * nb / w).toInt()).coerceAtMost(first + nb)
                        var lo = 0; var hi = 0; for (b in b0 until b1) { val l = pk[b * 2].toInt(); val h = pk[b * 2 + 1].toInt(); if (l < lo) lo = l; if (h > hi) hi = h }
                        drawLine(color.copy(alpha = .9f), Offset(px + .5f, mid - hi / 127f * mid * .92f), Offset(px + .5f, maxOf(mid - lo / 127f * mid * .92f, mid - hi / 127f * mid * .92f + 1f)), 1f)
                    }
                }
                for (s in hits) { val x = ((s * 48000.0 - c.offsetFrames) / c.lengthFrames * size.width).toFloat(); drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 2f) }
            }
            Text(if (pcm == null) "Reading the audio…" else if (hits.isEmpty()) "No transient found: raise the sensitivity." else "${hits.size} cut${if (hits.size > 1) "s" else ""} → ${hits.size + 1} clips", color = Zk.text, fontSize = 13.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Sensitivity", color = Zk.dim, fontSize = 12.sp, modifier = Modifier.width(84.dp))
                Slider(sens, { sens = it }, Modifier.weight(1f), colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color))
            }
            Text("Higher finds softer hits. Each cut is placed just before the attack, so the hit stays whole.", color = Zk.dim, fontSize = 11.sp)
        }
    }, confirmButton = { TextButton({ vm.sliceAtFileSeconds(c, hits); onDismiss() }, enabled = hits.isNotEmpty()) { Text("Slice into clips") } },
        dismissButton = { Row { TextButton({ val p = pcm; if (p != null) { vm.sendSlicesToSampler(c, hits, p.frames.toDouble() / p.rate); onDismiss() } }, enabled = hits.isNotEmpty() && pcm != null) { Text("To Sampler") }; TextButton(onDismiss) { Text("Cancel") } } })
}
