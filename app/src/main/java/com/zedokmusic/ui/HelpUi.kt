package com.zedokmusic.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private class HelpTopic(val title: String, val lines: List<String>)

private val TOPICS = listOf(
    HelpTopic("First steps", listOf(
        "1. Add → Instrument track…: pick one of the Zedok instruments (Hybrid, Grain, Sampler, Piano, Drums, Bank) or a Windows plugin.",
        "2. Tap the pattern of the track to open the piano roll and write notes. The keyboard button plays the instrument with your finger.",
        "3. Press play. The tabs at the bottom are Tracks (arrangement), Rack (step sequencer), Piano, Mixer, Plugin (the instrument's own screen) and Auto (automation).",
        "4. File → Save. The project is also saved automatically, and File → Project info & backups lets you restore an older copy.",
        "New projects start at 130 BPM in C minor. Tap the BPM to change the tempo (there is a Tap button too).")),
    HelpTopic("Tracks, patterns and the playlist", listOf(
        "The notes of your instrument tracks live in patterns. The pattern lane at the top of the Tracks view places patterns on the timeline.",
        "The MARKERS · TEMPO lane takes markers, tempo changes and time signatures: tap an empty place to add one.",
        "The ⋮ menu of a track has Rename, Freeze track (renders it to audio to save CPU; Unfreeze brings it back) and more.",
        "Undo and redo cover the whole project: File → Undo / Redo, or the ↶ ↷ buttons.")),
    HelpTopic("Piano roll", listOf(
        "Tap to add a note, drag to move it, drag its right end to change its length. A long press in empty space then a drag draws a selection rectangle, like the Select button.",
        "With notes selected, a bar offers Clone, Copy, Cut, Delete, transpose, velocity, Quantize, length, Select all and Invert. Paste appears at the playhead.",
        "The scale button sets the project's root and scale; notes in the scale are lighter. It can also snap the notes you play on a MIDI keyboard.",
        "Tools: ghost notes, chord stamping, slide notes. Vel shows the lane under the roll (velocity, pan, cutoff, resonance, fine pitch, release per note).")),
    HelpTopic("Rack (step sequencer)", listOf(
        "A grid of sixteenth-note steps for the current pattern. Tap a step to turn it on; drums and any instrument track can be edited here, and it stays in sync with the piano roll.")),
    HelpTopic("Mixer, buses and effects", listOf(
        "Each strip has a volume fader (double tap = 0 dB), pan, a stereo wheel (widen or narrow), mute, solo and an FX button for its effect chain.",
        "+ Bus adds a bus: route tracks to it, give it its own effects, and use sends to feed it. Delay compensation keeps everything in time.",
        "Effects can be Zedok EQ + Comp, Zedok Space, Zedok Color, or a Windows plugin.")),
    HelpTopic("Audio clips and the audio editor", listOf(
        "Add → Audio track, then import a sound or record. Long press a clip for its menu: Edit clip (gain, pitch, speed, stretch mode, fades), Split, Slice by transients, Volume envelope, Edit audio (full editor with spectrogram and noise clean-up), Pitch correction, Remove.",
        "Pitch and speed make a processed copy in the project's Samples/.processed folder; Reset returns to the original file.")),
    HelpTopic("Automation", listOf(
        "Auto tab: one lane per parameter. Tap to add or select a point, drag to move, double tap to delete. Each segment can be a line, a step, smooth or a curve.",
        "→ Clip turns a drawn lane into an automation clip. + LFO, + Peak, + Envelope, + Formula and + Link move a parameter automatically from a shape, a track's level, notes, an expression or another parameter.",
        "With REC armed, moving a knob while the song plays records its movement.")),
    HelpTopic("Windows plugins (VST3, VST2, CLAP)", listOf(
        "Add → Install plugin (.exe)… copies a plugin's Windows installer into your ZedokMusic folder and runs it under Wine; use it with touch (Keys opens the keyboard). Or copy plugin files into <your folder>/Plugins/VST3, VST2 or CLAP.",
        "Plugins that keep data next to the file (for example a .data folder) need that folder next to the .vst3.",
        "Plugin → Editor opens the plugin's own window. Settings → Plugins sets whether each plugin is an instrument, an effect or both. Settings → Windows opens a full Wine desktop for licences and setup.",
        "Each Windows plugin runs under CPU emulation and uses a lot of CPU. Plugins that need a GPU feature Wine lacks, an online licence service or a Windows driver may not work.")),
    HelpTopic("MIDI", listOf(
        "The MIDI button lists USB and Bluetooth devices. Played notes go to the selected track and can be recorded.",
        "Knobs and faders (MIDI learn): tap Learn next to a target, then move a knob. Targets: master volume, selected track volume and pan, any parameter of the selected instrument.",
        "Follow the clock: the tempo and start / stop / position come from the connected device. MIDI out: clock, transport and the notes of the selected track go to a USB or Bluetooth device. Do not use both on the same device.",
        "Not yet tested with real hardware.")),
    HelpTopic("Export and moving to other software", listOf(
        "File → Export audio: WAV (16/24-bit or float), FLAC, MP3 or AAC (.m4a), the whole project or the loop region, as a full mix or one file per track. Results are in Exports; File → Exported files plays, shares or deletes them.",
        "Level at export: as it is, peak to −1 dBFS, or a loudness target (−14 LUFS for streaming and others).",
        "File → Export MIDI / Import MIDI. File → Export for FL Studio writes a folder with a WAV per track, the MIDI and an .flp file; the .flp opens in FL Studio 2026.2 (tested on small projects) but its channels are empty Samplers, and a project that starts in a time signature other than 4/4 shows 4/4 bars in FL Studio; the WAV files and the MIDI are the most complete way to move a project.",
        "File → Export project (zip) / Import project (zip) moves a whole project, with its samples and presets, to another phone.")),
    HelpTopic("Loudness and mastering", listOf(
        "Mixer → Master → LUFS opens the loudness meter (momentary, short-term, integrated, range, true peak) and a spectrum.",
        "Mastering → Measure the whole mix renders it once, then −14 / −9 / −23 LUFS set the master volume for that target. It stops at a −1 dBTP ceiling: if the peaks stop it short, add a limiter on the master (preset Streaming Ready).")),
    HelpTopic("Files, formats and limits", listOf(
        "Your ZedokMusic folder holds the Windows C: drive, Plugins, Installers, Projects, Samples, Presets and Exports. Back it up by copying it.",
        "Import: WAV, FLAC, MP3, AAC / M4A, Ogg; SFZ, SoundFont (.sf2) and Decent Sampler banks in Zedok Bank; MIDI files; .flp projects (notes, tempo and names only).",
        "Export: WAV, FLAC, MP3, AAC, MIDI, project zip, FL Studio folder.",
        "Requirements: arm64 Android 9 or newer; a recent flagship is recommended. The app cannot be installed from Google Play (it targets Android 9 on purpose, to run Windows plugins): updates come from GitHub in Settings → Updates.")),
    HelpTopic("If something goes wrong", listOf(
        "Crackling: Settings → Audio, raise the latency (buffer); freeze heavy tracks; use fewer Windows plugins at once.",
        "A Windows plugin shows a grey dot or does not load: check Settings → Plugins for its location and type, and that its data folder is next to it.",
        "Lost work: File → Project info & backups restores earlier copies. Nothing in the app deletes your projects except you.",
        "Bug reports and questions: the project page on GitHub (Settings → About)."))
)

@Composable fun HelpDialog(onDismiss: () -> Unit) {
    var open by remember { mutableStateOf(-1) }
    AlertDialog(onDismissRequest = onDismiss, containerColor = Zk.panel,
        title = { Text("Help") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(TOPICS.size) { i ->
                    val t = TOPICS[i]; val isOpen = open == i
                    Column(Modifier.fillMaxWidth().clickable { open = if (isOpen) -1 else i }.padding(vertical = 10.dp)) {
                        Text((if (isOpen) "▾  " else "▸  ") + t.title, color = if (isOpen) Zk.accent else Zk.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        if (isOpen) { Spacer(Modifier.height(6.dp)); t.lines.forEach { Text(it, color = Zk.dim, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp)) } }
                    }
                    HorizontalDivider(color = Zk.line)
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Close") } })
}

@Composable fun DemoDialog(onPick: (com.zedokmusic.model.Demos.Demo) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, containerColor = Zk.panel, title = { Text("Open a demo") },
        text = {
            Column {
                Text("Each demo opens as a new project of its own, so your work is never touched. Change anything you like.", color = Zk.dim, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                com.zedokmusic.model.Demos.all.forEach { d ->
                    Column(Modifier.fillMaxWidth().clickable { onPick(d) }.padding(vertical = 10.dp)) {
                        Text(d.title, color = Zk.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(d.blurb, color = Zk.dim, fontSize = 13.sp)
                    }
                    HorizontalDivider(color = Zk.line)
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Close") } })
}
