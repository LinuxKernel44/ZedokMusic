package com.zedokmusic.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zedokmusic.model.PluginInfo
import java.io.File

@Composable
fun PluginPickerDialog(plugins: List<PluginInfo>, folder: String, onRescan: () -> Unit, onPick: (PluginInfo) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, containerColor = Zk.panel,
        title = { Text("Add instrument") },
        text = {
            Column {
                if (plugins.isEmpty()) Text("No plugins found.\n\nCopy your Windows plugins (.vst3, .clap, or 64-bit VST2 .dll) into:\n$folder\n\nthen tap Rescan.\n\nOr use Add → Install plugin (.exe) to run the plugin's Windows installer.", color = Zk.dim, fontSize = 13.sp)
                else LazyColumn(Modifier.heightIn(max = dialogListMax(320.dp))) {
                    val own = plugins.filter { it.path.startsWith(com.zedokmusic.engine.PluginHost.NATIVE_PREFIX) }
                    if (own.isNotEmpty()) item { Text("ZEDOK", color = Zk.accent, fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, modifier = Modifier.padding(top = 4.dp)) }
                    items(own) { p -> Column(Modifier.fillMaxWidth().clickable { onPick(p) }.padding(vertical = 10.dp)) { Text(p.name, color = Zk.text); Text(p.blurb, color = Zk.dim, fontSize = 11.sp) }; HorizontalDivider(color = Zk.line) }
                    val vst = plugins.filter { !it.path.startsWith(com.zedokmusic.engine.PluginHost.NATIVE_PREFIX) }
                    if (vst.isNotEmpty()) item { Text("WINDOWS PLUGINS", color = Zk.dim, fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, modifier = Modifier.padding(top = 12.dp)) }
                    items(vst) { p -> Text(p.name, color = Zk.text, modifier = Modifier.fillMaxWidth().clickable { onPick(p) }.padding(vertical = 12.dp)); HorizontalDivider(color = Zk.line) }
                }
            }
        },
        confirmButton = { TextButton(onRescan) { Text("Rescan") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

/** Samples of this project first, then the shared library; [onImport] copies new files into the project's own Samples folder. */
@Composable
fun SamplePickerDialog(project: List<File>, shared: List<File>, projectFolder: String, onImport: () -> Unit, onPick: (File) -> Unit, onDismiss: () -> Unit, onBrowse: (() -> Unit)? = null) {
    AlertDialog(onDismissRequest = onDismiss, containerColor = Zk.panel,
        title = { Text("Add sample") },
        text = {
            Column {
                if (project.isEmpty() && shared.isEmpty()) Text("No WAV files yet.\n\nTap Import to copy a sample into this project's own Samples folder:\n$projectFolder", color = Zk.dim, fontSize = 13.sp)
                else LazyColumn(Modifier.heightIn(max = dialogListMax(320.dp))) {
                    if (project.isNotEmpty()) item { Text("THIS PROJECT", color = Zk.accent, fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, modifier = Modifier.padding(top = 4.dp)) }
                    items(project) { f -> Text(f.name, color = Zk.text, modifier = Modifier.fillMaxWidth().clickable { onPick(f) }.padding(vertical = 12.dp)); HorizontalDivider(color = Zk.line) }
                    if (shared.isNotEmpty()) item { Text("SHARED LIBRARY (ALL PROJECTS)", color = Zk.dim, fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, modifier = Modifier.padding(top = 12.dp)) }
                    items(shared) { f -> Text(f.name, color = Zk.text, modifier = Modifier.fillMaxWidth().clickable { onPick(f) }.padding(vertical = 12.dp)); HorizontalDivider(color = Zk.line) }
                }
            }
        },
        confirmButton = { Row { if (onBrowse != null) TextButton(onBrowse) { Text("Kit browser…") }; TextButton(onImport) { Text("Import…") } } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

@Composable
fun TempoDialog(bpm: Float, onChange: (Float) -> Unit, onDismiss: () -> Unit) {
    var v by remember { mutableFloatStateOf(bpm) }
    var tapped by remember { mutableStateOf(false) }
    val tap = remember { com.zedokmusic.model.TapTempo() }
    AlertDialog(onDismissRequest = onDismiss, containerColor = Zk.panel, title = { Text("Tempo") },
        text = {
            Column {
                Text(if (tapped) "%.1f BPM".format(v) else "%.0f BPM".format(v), fontSize = 28.sp, color = Zk.accent)
                Slider(v, { v = it }, valueRange = 30f..300f, modifier = Modifier.doubleTapReset { v = 120f })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ v = (v - 1).coerceAtLeast(30f) }) { Text("−1") }; OutlinedButton({ v = (v + 1).coerceAtMost(300f) }) { Text("+1") }
                    // tap along with a song: the average of the last taps (a pause of two seconds starts over)
                    OutlinedButton({ tap.tap(android.os.SystemClock.elapsedRealtime())?.let { v = Math.round(it * 10f) / 10f; tapped = true } }) { Text("Tap") }
                }
                Text("Tap at least twice, in time.", color = Zk.dim, fontSize = 11.sp)
            }
        },
        confirmButton = { TextButton({ onChange(if (tapped) Math.round(v * 10f) / 10f else Math.round(v).toFloat()); onDismiss() }) { Text("OK") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

@Composable
fun MidiDialog(vm: com.zedokmusic.model.DawViewModel, onScan: () -> Unit, onDismiss: () -> Unit) {
    val midi = vm.midi
    var showParams by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss, containerColor = Zk.panel, title = { Text("MIDI input") },
        text = {
            Column(Modifier.heightIn(max = dialogListMax(380.dp)).verticalScroll(rememberScrollState())) {
                if (midi.devices.isEmpty()) Text("No USB MIDI device detected. Plug in a keyboard (USB-OTG) or scan for a Bluetooth one.", color = Zk.dim, fontSize = 13.sp)
                midi.devices.forEach { d ->
                    Row(Modifier.fillMaxWidth().clickable { d.info?.let { midi.connect(it) } }.padding(vertical = 10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(d.name, color = Zk.text, modifier = Modifier.weight(1f)); Text(if (d.connected) "connected" else "tap to connect", color = if (d.connected) Zk.accent else Zk.dim, fontSize = 12.sp)
                    }
                    HorizontalDivider(color = Zk.line)
                }
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onScan) { Text(if (midi.scanning) "Scanning…" else "Scan Bluetooth MIDI") }
                midi.bleFound.forEach { d ->
                    Row(Modifier.fillMaxWidth().clickable { midi.connectBle(d) }.padding(vertical = 10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(d.name, color = Zk.text, modifier = Modifier.weight(1f)); Text(if (d.connected) "connected" else "tap to connect", color = if (d.connected) Zk.accent else Zk.dim, fontSize = 12.sp)
                    }
                }
                if (midi.status.isNotBlank()) { Spacer(Modifier.height(8.dp)); Text(midi.status, color = Zk.dim, fontSize = 12.sp) }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth().clickable { com.zedokmusic.settings.AppSettings.syncIn.set(!com.zedokmusic.settings.AppSettings.syncIn.on) }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(com.zedokmusic.settings.AppSettings.syncIn.on, { com.zedokmusic.settings.AppSettings.syncIn.set(it) }); Text("Follow the clock of the connected device (tempo, start / stop, position)", fontSize = 13.sp)
                }
                if (com.zedokmusic.settings.AppSettings.syncIn.on) Text(if (vm.syncBpm > 0f) "Clock heard: ${"%.1f".format(vm.syncBpm)} BPM" else "No clock heard yet. Press play on the other device.", color = Zk.dim, fontSize = 12.sp)
                Spacer(Modifier.height(14.dp))
                Text("MIDI out", color = Zk.text, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                Text("Sends the song's clock and start / stop, and notes, to a USB or Bluetooth synth, drum machine or other device.", color = Zk.dim, fontSize = 12.sp)
                val out = vm.midiOut
                LaunchedEffect(midi.status) { out.refresh() }
                if (out.devices.isEmpty()) Text("No device that can receive MIDI. Plug in a USB one, or connect a Bluetooth one in the list above first: it then shows up here.", color = Zk.dim, fontSize = 12.sp)
                out.devices.forEach { n ->
                    Row(Modifier.fillMaxWidth().clickable { vm.chooseMidiOut(if (out.connectedName == n) null else n) }.padding(vertical = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(n, color = Zk.text, modifier = Modifier.weight(1f)); Text(if (out.connectedName == n) "sending (tap to stop)" else "tap to send here", color = if (out.connectedName == n) Zk.accent else Zk.dim, fontSize = 12.sp)
                    }
                }
                Row(Modifier.fillMaxWidth().clickable { com.zedokmusic.settings.AppSettings.outClock.set(!com.zedokmusic.settings.AppSettings.outClock.on) }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(com.zedokmusic.settings.AppSettings.outClock.on, { com.zedokmusic.settings.AppSettings.outClock.set(it) }); Text("Clock and start / stop", fontSize = 13.sp)
                }
                Row(Modifier.fillMaxWidth().clickable { com.zedokmusic.settings.AppSettings.outNotes.set(!com.zedokmusic.settings.AppSettings.outNotes.on) }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(com.zedokmusic.settings.AppSettings.outNotes.on, { com.zedokmusic.settings.AppSettings.outNotes.set(it) }); Text("Notes of the selected instrument track", fontSize = 13.sp)
                }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Channel ${com.zedokmusic.settings.AppSettings.outChannel.value}", fontSize = 13.sp, modifier = Modifier.weight(1f))
                    TextButton({ com.zedokmusic.settings.AppSettings.outChannel.set((com.zedokmusic.settings.AppSettings.outChannel.value + 14) % 16 + 1) }) { Text("−") }
                    TextButton({ com.zedokmusic.settings.AppSettings.outChannel.set(com.zedokmusic.settings.AppSettings.outChannel.value % 16 + 1) }) { Text("+") }
                }
                if (out.status.isNotBlank()) Text(out.status, color = Zk.dim, fontSize = 12.sp)
                Spacer(Modifier.height(14.dp))
                Text("Knobs and faders (MIDI learn)", color = Zk.text, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                Text("Tap Learn, then move a knob on your keyboard. Track targets follow the selected track.", color = Zk.dim, fontSize = 12.sp)
                @Composable fun learnRow(label: String, target: String) {
                    val link = vm.midiMap.of(target); val waiting = vm.learning == target
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(label, color = Zk.text, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1)
                        Text(if (waiting) "move a knob…" else link?.let { "CC ${it.cc}" + if (it.channel >= 0) " ch ${it.channel + 1}" else "" } ?: "", color = if (waiting) Zk.accent else Zk.dim, fontSize = 12.sp)
                        TextButton({ vm.startLearn(target) }) { Text(if (waiting) "Cancel" else "Learn") }
                        if (link != null && !waiting) TextButton({ vm.forgetLink(target) }) { Text("Clear") }
                    }
                }
                learnRow("Master volume", com.zedokmusic.model.MidiTarget.MASTER)
                learnRow("Selected track volume", com.zedokmusic.model.MidiTarget.GAIN)
                learnRow("Selected track pan", com.zedokmusic.model.MidiTarget.PAN)
                val inst = vm.selected?.takeIf { it.kind == com.zedokmusic.model.TrackKind.Instrument }
                if (inst != null) {
                    OutlinedButton({ showParams = !showParams }) { Text(if (showParams) "Hide plugin parameters" else "Plugin parameters of ${inst.name}") }
                    if (showParams) vm.loadParams(inst).forEach { learnRow(it.name, com.zedokmusic.model.MidiTarget.param(it.index)) }
                }
                // links to plugin parameters that are not shown above (another track, or the list is closed)
                vm.midiMap.links.filter { com.zedokmusic.model.MidiTarget.paramIndex(it.target) != null && !showParams }.forEach { l ->
                    Text("Parameter ${com.zedokmusic.model.MidiTarget.paramIndex(l.target)}: CC ${l.cc}", color = Zk.dim, fontSize = 12.sp)
                }
                if (vm.lastCc.isNotBlank()) Text("Last heard: ${vm.lastCc}", color = Zk.dim, fontSize = 12.sp)
                if (vm.midiMap.links.isNotEmpty()) TextButton({ vm.clearLinks() }) { Text("Clear all links") }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Close") } })
}

@Composable
fun ExportDialog(loopBars: Int, onExport: (range: Int, format: Int, name: String, stems: Boolean, level: Int, dither: Int) -> Unit, onDismiss: () -> Unit) {
    var level by remember { mutableIntStateOf(0) }
    var dither by remember { mutableIntStateOf(0) }
    var range by remember { mutableIntStateOf(0) }
    var format by remember { mutableIntStateOf(com.zedokmusic.settings.AppSettings.exportFormat.value) }
    var name by remember { mutableStateOf("Mix") }
    var stems by remember { mutableStateOf(false) }
    @Composable fun option(label: String, selected: Boolean, onClick: () -> Unit) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 2.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            RadioButton(selected, onClick); Text(label, fontSize = 14.sp)
        }
    }
    AlertDialog(onDismissRequest = onDismiss, containerColor = Zk.panel, title = { Text("Export audio") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("File name") }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Text("Range", color = Zk.dim, fontSize = 12.sp)
            option("Whole project", range == 0) { range = 0 }
            option("Loop region ($loopBars bars)", range == 1) { range = 1 }
            Spacer(Modifier.height(4.dp))
            Text("Format", color = Zk.dim, fontSize = 12.sp)
            option("WAV 16-bit", format == 0) { format = 0 }
            option("WAV 24-bit", format == 1) { format = 1 }
            option("WAV 32-bit float", format == 2) { format = 2 }
            option("FLAC 16-bit (lossless)", format == 4) { format = 4 }
            option("FLAC 24-bit (lossless)", format == 5) { format = 5 }
            option("MP3 320 kbps", format == 6) { format = 6 }
            option("MP3 192 kbps", format == 7) { format = 7 }
            option("AAC .m4a (256 kbps)", format == 3) { format = 3 }
            Spacer(Modifier.height(4.dp))
            Text("Content", color = Zk.dim, fontSize = 12.sp)
            option("Full mix", !stems) { stems = false }
            option("Each track separately (stems)", stems) { stems = true }
            if (!stems) {
                Spacer(Modifier.height(4.dp))
                Text("Level (full mix)", color = Zk.dim, fontSize = 12.sp)
                option("As it is", level == 0) { level = 0 }
                option("Peak to -1 dBFS", level == 1) { level = 1 }
                option("Loudness -14 LUFS (streaming)", level == 2) { level = 2 }
                option("Loudness -16 LUFS", level == 3) { level = 3 }
                option("Loudness -23 LUFS (EBU R128 broadcast)", level == 4) { level = 4 }
                if (level >= 2) Text("The true peak is kept under -1 dBTP: if the target would pass it, the gain stops there and the message says so.", color = Zk.dim, fontSize = 11.sp)
            }
            if (format == 0 || format == 4) {
                Spacer(Modifier.height(4.dp))
                Text("Dither (16-bit)", color = Zk.dim, fontSize = 12.sp)
                option("Off (plain rounding)", dither == 0) { dither = 0 }
                option("TPDF (flat noise, the usual choice)", dither == 1) { dither = 1 }
                option("Noise-shaped (noise moved to the highest frequencies)", dither == 2) { dither = 2 }
            }
            Text("Saved in this project's Exports folder.", color = Zk.dim, fontSize = 11.sp)
        }
    }, confirmButton = { TextButton({ com.zedokmusic.settings.AppSettings.exportFormat.set(format); onExport(range, format, name, stems, if (stems) 0 else level, if (format == 0 || format == 4) dither else 0); onDismiss() }) { Text("Export") } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

@Composable
fun ExportingDialog() {
    AlertDialog(onDismissRequest = {}, containerColor = Zk.panel, title = { Text("Exporting…") }, text = {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(Modifier.size(28.dp)); Text("Rendering the mix with your plugins. This can take a while.", fontSize = 13.sp)
        }
    }, confirmButton = {})
}

/** Browser for the Exports folder: play, share with other apps, delete. */
@Composable
fun ExportsDialog(vm: com.zedokmusic.model.DawViewModel, onDismiss: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var files by remember { mutableStateOf(vm.exportedFiles()) }
    var playing by remember { mutableStateOf<File?>(null) }
    var confirm by remember { mutableStateOf<File?>(null) }
    val player = remember { android.media.MediaPlayer() }
    DisposableEffect(Unit) { onDispose { runCatching { player.stop() }; player.release() } }
    fun toggle(f: File) {
        if (playing == f) { runCatching { player.stop() }; playing = null; return }
        runCatching { player.reset(); player.setDataSource(f.absolutePath); player.prepare(); player.setOnCompletionListener { playing = null }; player.start(); playing = f }
            .onFailure { playing = null; vm.message = "Cannot play ${f.name}." }
    }
    fun share(f: File) {
        val mime = when (f.extension.lowercase()) { "wav" -> "audio/wav"; "flac" -> "audio/flac"; "mp3" -> "audio/mpeg"; else -> "audio/mp4" }
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType(mime).putExtra(android.content.Intent.EXTRA_STREAM, uri)
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { ctx.startActivity(android.content.Intent.createChooser(send, "Share ${f.name}")) }.onFailure { vm.message = "No app can receive this file." }
    }
    AlertDialog(onDismissRequest = onDismiss, containerColor = Zk.panel, title = { Text("Exported files") }, text = {
        if (files.isEmpty()) Text("Nothing exported yet. Use File → Export audio….", color = Zk.dim, fontSize = 13.sp)
        else LazyColumn(Modifier.heightIn(max = dialogListMax(420.dp))) {
            items(files, key = { it.absolutePath }) { f ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(f.name, color = Zk.text, fontSize = 14.sp, maxLines = 1)
                    Text("%.1f MB · %s".format(f.length() / 1048576.0, java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(f.lastModified())) + if (vm.isSharedExport(f)) " · shared folder (older)" else "", color = Zk.dim, fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton({ toggle(f) }) { Text(if (playing == f) "Stop" else "Play") }
                        TextButton({ share(f) }) { Text("Share") }
                        TextButton({ confirm = f }) { Text("Delete", color = Zk.danger) }
                    }
                }
                HorizontalDivider(color = Zk.line)
            }
        }
    }, confirmButton = { TextButton(onDismiss) { Text("Close") } })
    confirm?.let { f ->
        AlertDialog(onDismissRequest = { confirm = null }, containerColor = Zk.panel, title = { Text("Delete ${f.name}?") },
            confirmButton = { TextButton({ if (playing == f) { runCatching { player.stop() }; playing = null }; f.delete(); files = vm.exportedFiles(); confirm = null }) { Text("Delete", color = Zk.danger) } },
            dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } })
    }
}

@Composable
fun MidiExportDialog(defaultName: String, onExport: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(defaultName) }
    AlertDialog(onDismissRequest = onDismiss, containerColor = Zk.panel, title = { Text("Export MIDI") }, text = {
        Column {
            OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("File name") }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Text("Writes a Standard MIDI File of the whole arrangement: one named track per instrument track (the drums on channel 10), the tempo changes, the time signatures and the markers. Audio tracks and effects are not included. Saved in this project's Exports folder; any MIDI player or DAW opens it.", color = Zk.dim, fontSize = 12.sp)
        }
    }, confirmButton = { TextButton({ onExport(name); onDismiss() }) { Text("Export") } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

@Composable
fun MidiImportDialog(vm: com.zedokmusic.model.DawViewModel, song: com.zedokmusic.model.Smf.Song) {
    var useTempo by remember { mutableStateOf(true) }
    var quant by remember { mutableFloatStateOf(0f) }
    val notes = song.tracks.sumOf { it.notes.size }
    AlertDialog(onDismissRequest = { vm.cancelMidiImport() }, containerColor = Zk.panel, title = { Text("Import MIDI") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(vm.midiPendingName, fontSize = 15.sp)
            Text("${song.tracks.size} track${if (song.tracks.size != 1) "s" else ""} with notes, $notes notes, ${"%.1f".format(song.lengthTicks.toDouble() / song.ppq / 4.0)} bars" + (song.tempos.firstOrNull()?.let { ", ${"%.0f".format(it.bpm)} BPM" } ?: ""), color = Zk.dim, fontSize = 12.sp)
            song.tracks.take(8).forEach { t -> Text("• ${t.name}${if (t.channel == 9) " (drums)" else ""}: ${t.notes.size} notes", color = Zk.dim, fontSize = 12.sp) }
            if (song.tracks.size > 8) Text("• and ${song.tracks.size - 8} more", color = Zk.dim, fontSize = 12.sp)
            if (song.warnings.isNotEmpty()) Text("Careful: " + song.warnings.joinToString("; "), color = Zk.warn, fontSize = 11.sp)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().clickable { useTempo = !useTempo }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Checkbox(useTempo, { useTempo = it }); Text("Use the file's tempo, time signatures and markers", fontSize = 13.sp) }
            Spacer(Modifier.height(4.dp))
            Text("Quantize", color = Zk.dim, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for ((l, v) in listOf("None" to 0f, "1/16" to 0.25f, "1/8" to 0.5f, "1/4" to 1f)) LabelButton(l, quant == v, w = 64.dp) { quant = v } }
            Spacer(Modifier.height(6.dp))
            Text("Each MIDI track becomes an instrument track (channel 10 becomes Zedok Drums, the others Zedok Hybrid) and all the notes go into a new pattern placed at the start of the playlist. This clears the undo history.", color = Zk.dim, fontSize = 11.sp)
        }
    }, confirmButton = { TextButton({ vm.applyMidiImport(useTempo, quant) }) { Text("Import") } }, dismissButton = { TextButton({ vm.cancelMidiImport() }) { Text("Cancel") } })
}

@Composable
fun FlExportDialog(defaultName: String, onExport: (name: String, pcFolder: String, withAudio: Boolean) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(defaultName) }
    var pc by remember { mutableStateOf("") }
    var audio by remember { mutableStateOf(true) }
    AlertDialog(onDismissRequest = onDismiss, containerColor = Zk.panel, title = { Text("Export for FL Studio") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Folder and project name") }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Text("Creates a folder in this project's Exports with: an FL Studio project (.flp) holding the tempo, the patterns with their notes, the playlist, the markers and the audio tracks as clips (each instrument track is an empty Sampler channel: you load your own instrument); the arrangement as a .mid file; a README.txt; and, if ticked below, one 24-bit WAV per track, all from bar 1 and the same length.", color = Zk.dim, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth().clickable { audio = !audio }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Checkbox(audio, { audio = it }); Text("Render the audio of every track (needed for audio tracks)", fontSize = 13.sp) }
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(pc, { pc = it }, singleLine = true, label = { Text("Folder on your PC (optional)") }, placeholder = { Text("C:\\Music\\My Song") }, modifier = Modifier.fillMaxWidth())
            Text("Where you will put this folder on the PC. The audio clips of the project then point there; left empty, they point to the file names and FL Studio finds them next to the project.", color = Zk.dim, fontSize = 11.sp)
            Text("Plugins, presets, the mixer, automation and tempo changes are not carried over.", color = Zk.dim, fontSize = 11.sp)
        }
    }, confirmButton = { TextButton({ onExport(name, pc, audio); onDismiss() }) { Text("Export") } }, dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}

@Composable
fun FlpImportDialog(vm: com.zedokmusic.model.DawViewModel, p: com.zedokmusic.model.Flp.Project) {
    var useTempo by remember { mutableStateOf(true) }
    val arr = p.arrangement; val withNotes = p.patterns.flatMap { it.notes.map { n -> n.channel } }.toSet().size
    val notes = p.patterns.sumOf { it.notes.size }; val blocks = arr?.items?.count { it.pattern != null } ?: 0; val clips = arr?.items?.count { it.channel != null } ?: 0
    AlertDialog(onDismissRequest = { vm.cancelFlpImport() }, containerColor = Zk.panel, title = { Text("Import FL Studio project") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(p.title.ifBlank { vm.flpPendingName }, fontSize = 15.sp)
            Text("FL Studio ${p.version.ifBlank { "?" }}, ${"%.2f".format(p.bpm)} BPM, ${p.num}/${p.den}", color = Zk.dim, fontSize = 12.sp)
            Text("$withNotes channel${if (withNotes != 1) "s" else ""} with notes, ${p.patterns.count { it.notes.isNotEmpty() }} pattern${if (p.patterns.count { it.notes.isNotEmpty() } != 1) "s" else ""} with $notes notes, $blocks playlist block${if (blocks != 1) "s" else ""}", color = Zk.dim, fontSize = 12.sp)
            if (clips > 0) Text("$clips audio or automation clip${if (clips != 1) "s" else ""} in the playlist will not be imported.", color = Zk.warn, fontSize = 12.sp)
            if (p.warnings.isNotEmpty()) Text("Careful: " + p.warnings.joinToString("; "), color = Zk.warn, fontSize = 11.sp)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().clickable { useTempo = !useTempo }, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Checkbox(useTempo, { useTempo = it }); Text("Use the project's tempo, time signatures and markers", fontSize = 13.sp) }
            Spacer(Modifier.height(6.dp))
            Text("Every channel that has notes becomes a Zedok Hybrid instrument track with the channel's name (plugins and presets of FL Studio cannot be carried over: choose your own sound), with its patterns and the playlist's pattern blocks. Mixer, automation and audio clips are not imported. This clears the undo history.", color = Zk.dim, fontSize = 11.sp)
        }
    }, confirmButton = { TextButton({ vm.applyFlpImport(useTempo) }) { Text("Import") } }, dismissButton = { TextButton({ vm.cancelFlpImport() }) { Text("Cancel") } })
}
