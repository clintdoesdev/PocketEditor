package dev.clintdoes.pocketeditor.ui

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clintdoes.pocketeditor.core.AudioKind
import dev.clintdoes.pocketeditor.core.Edits
import dev.clintdoes.pocketeditor.core.Sfx
import dev.clintdoes.pocketeditor.core.TextLayer
import dev.clintdoes.pocketeditor.core.newId
import dev.clintdoes.pocketeditor.engine.Blip
import dev.clintdoes.pocketeditor.engine.Recorder
import dev.clintdoes.pocketeditor.engine.Speech2File
import java.io.File
import kotlin.math.roundToInt

@Composable fun SoundsPanel(ed: Editor, pickMusic: () -> Unit, pickVideo: () -> Unit) {
    val groups = remember { Sfx.all.map { it.group }.distinct() }
    var tab by remember { mutableIntStateOf(0) }
    val haptics = LocalHaptics.current
    DisposableEffect(Unit) { onDispose { Blip.stop() } }
    PanelFrame("Sound", ed) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.SpaceEvenly) {
            ToolButton(Icons.Music, "Music", onTap = pickMusic); ToolButton(Icons.Movie, "From video", onTap = pickVideo)
            ToolButton(Icons.Mic, "Record") { ed.panel = Panel.RECORD }; ToolButton(Icons.Speak, "Read text") { ed.panel = Panel.SPEAK }
        }
        Tabs(groups, tab) { tab = it }
        LazyVerticalGrid(GridCells.Fixed(2), Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 6.dp, 16.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(Sfx.all.filter { it.group == groups[tab] }, key = { it.id }) { d ->
                Row(Modifier.height(46.dp).clip(Corner).background(C.Raised), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).height(46.dp).tap(label = "Listen to ${d.name}", onTap = { ed.preview.pause(); Blip.play(Sfx.render(d.id)) }).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) { Ico(Icons.Play, tint = C.Look, size = 20.dp); Spacer(Modifier.size(6.dp)); Txt(d.name, LocalType.current.small, lines = 1) }
                    IconTap(Icons.Add, "Add ${d.name}", tint = C.Wax, size = 22.dp) { haptics.done(); ed.addEffect(d.id); ed.message = "${d.name} added at ${clock(ed.now)}." }
                }
            }
        }
    }
}

// ---- recording ----

@Composable fun RecordPanel(ed: Editor) {
    val ctx = LocalContext.current
    val haptics = LocalHaptics.current
    var rec by remember { mutableStateOf<Recorder?>(null) }
    var file by remember { mutableStateOf<File?>(null) }
    var from by remember { mutableStateOf(0L) }
    val phones = remember { ctx.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLE_HEADSET) } }
    var hear by remember { mutableStateOf(phones) }
    val levels = remember { mutableStateListOf<Float>() }

    fun stop() {
        val r = rec ?: return; val f = file ?: return
        rec = null
        ed.preview.pause(); ed.preview.silent = false
        val ms = r.stop()
        if (ms < 300) { f.delete(); return }
        val n = ed.project.audio.count { it.kind == AudioKind.VOICE } + 1
        ed.addVoice(f, ms, "Recording $n", from)
        ed.atMs = (from + ms).toDouble().coerceAtMost(ed.project.totalMs.toDouble()); ed.scrub(ed.atMs, false)
        haptics.done()
    }
    fun start() {
        val f = File(ed.app.projects.media(ed.project.id), "${newId()}.wav"); val r = Recorder(f)
        if (!r.start()) { ed.message = "The microphone is busy or not available."; return }
        haptics.grab(); levels.clear(); file = f; from = ed.now; rec = r
        ed.preview.silent = !hear
        if (ed.now < ed.project.totalMs - 100) ed.preview.play()
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) start() else ed.message = "Pocket Editor needs the microphone to record. You can allow it in your phone's settings." }
    DisposableEffect(Unit) { onDispose { stop() } }
    LaunchedEffect(rec) { val r = rec ?: return@LaunchedEffect; while (true) { kotlinx.coroutines.delay(50); levels += r.level; if (levels.size > 400) levels.removeAt(0) } }

    PanelFrame("Record", ed, scrub = rec == null) {
        Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterHorizontally) {
            Canvas(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(46.dp)) { val w = 3.dp.toPx(); val n = (size.width / w).toInt(); levels.takeLast(n).forEachIndexed { i, v -> val h = (v * size.height).coerceAtLeast(2f); drawRect(C.Voice, Offset(size.width - (levels.size.coerceAtMost(n) - i) * w, (size.height - h) / 2), Size(w * .6f, h)) } }
            val on = rec != null
            Box(Modifier.size(76.dp).tap(label = if (on) "Stop recording" else "Record", onTap = { if (on) stop() else if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start() else ask.launch(Manifest.permission.RECORD_AUDIO) }).semantics { contentDescription = if (on) "Stop recording" else "Record" }, Alignment.Center) {
                Canvas(Modifier.size(72.dp)) { drawCircle(C.Paper, style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx())); if (on) drawRect(C.Red, Offset(size.width * .33f, size.height * .33f), size * .34f) else drawCircle(C.Red, size.width * .4f) }
            }
            Txt(if (on) clock(rec!!.ms) else "Starts at ${clock(ed.now)}", LocalType.current.time, color = if (on) C.Red else C.Dim)
        }
        if (rec == null) Toggle("Hear the video while recording", hear, about = if (phones) null else "Use headphones, or the video ends up in your recording.") { hear = it }
    }
}

// ---- reading text aloud ----

@Composable fun SpeakPanel(ed: Editor) {
    val ctx = LocalContext.current
    val tts = remember { Speech2File(ctx.applicationContext) }
    DisposableEffect(Unit) { onDispose { tts.close() } }
    var text by remember { mutableStateOf((ed.project.layer(ed.sel) as? TextLayer)?.text ?: "") }
    var voice by remember { mutableIntStateOf(0) }
    var speed by remember { mutableFloatStateOf(1f) }
    var pitch by remember { mutableFloatStateOf(1f) }
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val focus = LocalFocusManager.current
    val v = tts.voices.getOrNull(voice)?.first
    PanelFrame("Read text aloud", ed, scrub = false) {
        Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Field(text, { text = it }, Modifier.weight(1f), hint = "What should it say?")
            if (typing) IconTap(Icons.Check, "Done typing", tint = C.Wax) { focus.clearFocus() }
        }
        if (typing) return@PanelFrame
        tts.problem?.let { Note(it) }
        Scrolling {
            if (tts.voices.isNotEmpty()) { Note("Voice"); Choices(tts.voices.mapIndexed { i, x -> i to x.second }, voice) { voice = it; tts.say(text.ifBlank { "This is how I sound." }.take(80), tts.voices[it].first, speed, pitch) } }
            Dial("Speed", speed, .5f..2f, neutral = 1f, show = { "%.2fx".format(it) }, change = { speed = it })
            Dial("Pitch", pitch, .5f..1.6f, neutral = 1f, show = { "%.2f".format(it) }, change = { pitch = it })
            Row(Modifier.padding(16.dp, 8.dp), Arrangement.spacedBy(8.dp)) {
                Slab(if (tts.busy) "Making it" else "Add to video", icon = Icons.Add, enabled = text.isNotBlank() && !tts.busy && tts.voices.isNotEmpty()) {
                    val f = File(ed.app.projects.media(ed.project.id), "${newId()}.wav"); val at = ed.project.layer(ed.sel)?.atMs ?: ed.now
                    tts.write(text, v, speed, pitch, f) { ok -> val ms = if (ok) ed.app.projects.soundLength(android.net.Uri.fromFile(f)) else null; if (ms == null) ed.message = "The voice could not be made. Try another one." else { ed.panel = null; ed.addVoice(f, ms, text.take(40), at) } }
                }
                Slab("Listen", icon = Icons.Play, fill = C.Raised, ink = C.Paper, enabled = tts.voices.isNotEmpty()) { tts.say(text.ifBlank { "This is how I sound." }, v, speed, pitch) }
            }
        }
    }
}

// ---- beats ----

@Composable fun BeatsPanel(ed: Editor) {
    val a = ed.project.sound(ed.sel) ?: return
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(a.id) { if (a.beats.isEmpty()) { busy = true; ed.findBeats() } }
    LaunchedEffect(a.beats, ed.message) { if (a.beats.isNotEmpty() || ed.message != null) busy = false }
    val haptics = LocalHaptics.current
    PanelFrame("Beats", ed, reset = if (a.beats.isNotEmpty()) ({ ed.sound { it.copy(beats = emptyList()) } }) else null) {
        Scrolling {
            val n = a.beats.count { it in a.inMs..a.outMs }
            // The usual gap, averaged over all beats that are about that far apart.
            val bpm = a.beats.zipWithNext { x, y -> y - x }.sorted().let { g -> if (g.isEmpty()) null else { val m = g[g.size / 2]; (60_000 / g.filter { it in m * 85 / 100..m * 115 / 100 }.average()).roundToInt() } }
            Note(if (busy) "Listening for the beat." else if (n == 0) "No beats marked yet." else "$n beats, about $bpm a minute. Everything on the timeline now sticks to them.")
            Row(Modifier.padding(16.dp, 6.dp), Arrangement.spacedBy(8.dp)) {
                Slab("Cut clips to the beat", icon = Icons.Split, enabled = n > 1 && ed.project.main.size > 1) { ed.commit(Edits.cutToBeats(ed.project)); ed.message = "Every cut now lands on a beat."; ed.panel = null }
                Slab("Find again", fill = C.Raised, ink = C.Paper, enabled = !busy) { busy = true; ed.sound { it.copy(beats = emptyList()) }; ed.findBeats() }
            }
            Row(Modifier.fillMaxWidth().padding(16.dp, 6.dp)) {
                Box(Modifier.fillMaxWidth().height(64.dp).tap(label = "Tap along", onTap = { haptics.tick(); val t = a.inMs + ((ed.preview.nowMs - a.atMs) * a.speed).toLong(); if (!ed.preview.playing) ed.preview.play() else if (t in a.inMs..a.outMs) ed.beat(a.id, t) }).clip(Corner).background(C.Raised), Alignment.Center) { Txt(if (ed.preview.playing) "Tap on every beat" else "Or tap along yourself. Tap here to start", LocalType.current.small) }
            }
        }
    }
}
