package com.zedokmusic.ui.nplug

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zedokmusic.ui.LabelButton
import com.zedokmusic.ui.ScrollBottomPad
import com.zedokmusic.ui.Zk
import java.io.File

private val BA = Color(0xFFC792EA)
private val BA2 = Color(0xFF4DD0E1)

/** Zedok Bank: loads a sound bank (SFZ now) and plays it; the bank decides the sound, these controls shape it. */
@Composable
fun BankScreen(ps: PluginState) {
    val vm = ps.vm; val t = ps.t
    var tab by remember { mutableIntStateOf(0) }
    var choose by remember { mutableStateOf<List<File>?>(null) }
    var list by remember { mutableStateOf(false) }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) vm.importBankFolder(t, uri) { choose = it } }
    val sf2Picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.importBankFile(t, uri) }
    var presets by remember { mutableStateOf(false) }
    val tick = vm.bankInfoTick
    val path = remember(tick, vm.bankImporting) { vm.pluginState(t, "bank") }
    val info = remember(tick, vm.bankImporting) { vm.pluginState(t, "bankinfo") }
    val stats = remember(tick, vm.bankImporting) { vm.pluginTelemetry(t, 0) }
    val presetNames = remember(tick, vm.bankImporting) { vm.pluginState(t, "bankpresets").split("\n").filter { it.isNotBlank() } }
    val presetIdx = remember(tick, vm.bankImporting) { vm.pluginState(t, "bankpreset").toIntOrNull() ?: 0 }
    choose?.let { files -> AlertDialog(onDismissRequest = { choose = null }, containerColor = Zk.panel, title = { Text("Which instrument?") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) { Text("This folder has ${files.size} SFZ files. The first one is loaded; tap another to load it instead.", color = Zk.dim, fontSize = 12.sp)
            files.forEach { f -> Text(f.name, color = Zk.text, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().clickable { vm.loadBank(t, f); choose = null }.padding(vertical = 9.dp)) } }
    }, confirmButton = { TextButton({ choose = null }) { Text("Keep the first") } }) }
    if (presets) AlertDialog(onDismissRequest = { presets = false }, containerColor = Zk.panel, title = { Text("Instrument of the SoundFont") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) { presetNames.forEachIndexed { i, n -> Text(n, color = if (i == presetIdx) BA else Zk.text, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().clickable { vm.setBankPreset(t, i); presets = false }.padding(vertical = 8.dp)) } }
    }, confirmButton = { TextButton({ presets = false }) { Text("Close") } })
    if (list) { val banks = vm.projectBanks()
        AlertDialog(onDismissRequest = { list = false }, containerColor = Zk.panel, title = { Text("Banks of this project") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) { if (banks.isEmpty()) Text("No bank imported yet: use Import folder.", color = Zk.dim, fontSize = 13.sp)
                banks.forEach { f -> Text(f.parentFile?.name.orEmpty() + " / " + f.name, color = if (f.absolutePath == path) BA else Zk.text, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().clickable { vm.loadBank(t, f); list = false }.padding(vertical = 9.dp)) } }
        }, confirmButton = { TextButton({ list = false }) { Text("Close") } }) }
    Column(Modifier.fillMaxSize()) {
        TabBar(listOf("Bank", "Sound"), tab, BA) { tab = it }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 8.dp, top = 8.dp, end = 8.dp, bottom = ScrollBottomPad), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (tab) {
                0 -> {
                    Section("Sound bank", BA) {
                        Text(if (path.isBlank()) "No bank loaded" else File(path).name, color = Zk.text, fontSize = 16.sp)
                        if (stats.size >= 2 && path.isNotBlank()) Text("${stats[0].toInt()} zones · %.0f MB in memory".format(stats[1]), color = Zk.dim, fontSize = 12.sp)
                        if (vm.bankImporting.isNotEmpty()) Text(vm.bankImporting, color = BA, fontSize = 12.sp)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LabelButton("Import folder…", false, BA, w = 128.dp) { picker.launch(null) }
                            LabelButton("Import SoundFont…", false, BA, w = 160.dp) { sf2Picker.launch(arrayOf("*/*")) }
                            LabelButton("This project's banks", false, BA2, w = 170.dp) { list = true }
                        }
                        if (presetNames.size > 1) { Spacer(Modifier.height(6.dp)); LabelButton((presetNames.getOrNull(presetIdx) ?: "preset") + "  ▾", false, BA2, w = 330.dp) { presets = true } }
                        if (info.isNotBlank()) Text(info, color = Zk.dim, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                    }
                    Text("Pick the folder that holds the .sfz or .dspreset file and its WAV samples: the whole folder is copied into the project (Banks), so the project stays self-contained. SFZ, SoundFont 2 and Decent Sampler (.dspreset) are supported (key and velocity layers, loops, volume envelope, low-pass filter, round robin, groups, release triggers; for a SoundFont you pick the instrument above). What is not supported (SFZ opcodes, SoundFont modulators, the Decent Sampler interface and effects) is listed above, never skipped silently. Samples must be WAV files; a bank that needs more than 700 MB is cut at that size.", color = Zk.dim, fontSize = 10.sp)
                }
                else -> {
                    Section("Output", BA) { Knobs { PK(ps, "Volume", BA, "Volume"); PK(ps, "Pan", BA, "Pan", bipolar = true); PK(ps, "Transpose", BA, "Transpose", bipolar = true); PK(ps, "Fine", BA, "Fine", bipolar = true); PK(ps, "Velocity Sens", BA, "Velocity") } }
                    Section("Shape", BA2) { Knobs { PK(ps, "Attack Add", BA2, "Attack +"); PK(ps, "Release Scale", BA2, "Release x"); PK(ps, "Cutoff Offset", BA2, "Cutoff (oct)", bipolar = true); PK(ps, "Bend Range", BA2, "Bend range"); PK(ps, "Pitch Bend", BA2, "Bend", bipolar = true) } }
                    Text("The envelope and filter of each zone come from the bank; Attack +, Release x and Cutoff add to them (the cutoff only acts on zones that have a filter).", color = Zk.dim, fontSize = 10.sp)
                }
            }
        }
    }
}
