package dev.clintdoes.pocketeditor.ui

import android.content.pm.ActivityInfo
import android.net.ConnectivityManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clintdoes.pocketeditor.core.AudioKind
import dev.clintdoes.pocketeditor.core.Look
import dev.clintdoes.pocketeditor.core.LookLayer
import dev.clintdoes.pocketeditor.core.MediaKind
import dev.clintdoes.pocketeditor.core.Overlay
import dev.clintdoes.pocketeditor.core.ShapeLayer
import dev.clintdoes.pocketeditor.core.TextLayer
import dev.clintdoes.pocketeditor.work.JobKind
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable fun EditorScreen(ed: Editor, leave: () -> Unit) = CompositionLocalProvider(LocalInk provides C.Paper) {
    val density = LocalDensity.current
    val set = ed.app.settings
    val line = remember(density) { TimelineState(density) }
    val typing = WindowInsets.ime.getBottom(density) > 0
    var naming by remember { mutableStateOf(false) }
    // How far the tools of each item were scrolled, so closing a tool leads back to where it was opened.
    val scrolled = remember { HashMap<String?, LazyListState>() }

    val media = PickVisualMediaRequest(PickVisualMedia.ImageAndVideo, isOrderedSelection = true)
    val addMain = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(60)) { ed.add(it, false) }
    val addTop = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(12)) { ed.add(it, true) }
    val swap = rememberLauncherForActivityResult(PickVisualMedia()) { if (it != null) ed.replace(it) }
    val music = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) ed.addSound(it) }
    val lift = rememberLauncherForActivityResult(PickVisualMedia()) { if (it != null) ed.addSound(it) }

    // While playing, the playhead follows the sound.
    LaunchedEffect(ed.preview.playing) { while (ed.preview.playing) withFrameNanos { ed.atMs = ed.preview.nowMs } }
    LaunchedEffect(ed.project.id) { ed.preview.onEnd = { ed.scrub(ed.project.totalMs.toDouble(), false) } }

    BackHandler {
        when { ed.exporting -> ed.exporting = false; ed.full -> ed.full = false; ed.panel == Panel.CAPTION_LIST -> ed.panel = Panel.CAPTIONS; ed.join != null -> { ed.pick(null); ed.panel = null }; ed.panel != null -> ed.panel = null; ed.sel != null -> ed.pick(null); else -> leave() }
    }
    val act = LocalActivity.current
    val wide = ed.full && ed.project.canvas.ratio > 1
    DisposableEffect(wide) { act?.requestedOrientation = if (wide) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT; onDispose { act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT } }

    Box(Modifier.fillMaxSize().background(C.Black)) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)).imePadding()) {
            if (!ed.full) Row(Modifier.fillMaxWidth().height(50.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconTap(Icons.Close, "Close project", onTap = leave)
                Txt(ed.project.name, LocalType.current.head, Modifier.weight(1f).tap(label = "Rename", onTap = { naming = true }).padding(horizontal = 6.dp, vertical = 10.dp), lines = 1)
                Slab("Export", Modifier.padding(end = 8.dp), enabled = !ed.project.isEmpty, height = 36.dp) { ed.preview.pause(); ed.exporting = true }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Monitor(ed, Modifier.fillMaxSize())
                Toast(ed, Modifier.align(Alignment.TopCenter))
                ed.job?.let { j -> if (ed.panel == null) Working(j.kind, j.progress, Modifier.align(Alignment.BottomCenter)) { ed.app.jobs.stop(j) } }
            }
            if (!ed.full && !typing) Box(Modifier.fillMaxWidth().height(16.dp).pointerInput(Unit) { detectVerticalDragGestures { c, d -> c.consume(); set.lower = (set.lower - (d / density.density)).roundToInt().coerceIn(236, 460) } }.semantics { contentDescription = "Drag to resize the timeline" }, Alignment.Center) { Box(Modifier.size(34.dp, 4.dp).clip(Corner).background(C.Line)) }
            if (!typing) Transport(ed)
            if (!ed.full) {
                val h = if (typing && ed.panel == Panel.TEXT) Modifier.wrapContentHeight() else if (typing) Modifier.height(230.dp) else Modifier.height(set.lower.dp)
                Box(Modifier.fillMaxWidth().then(h)) {
                    if (ed.panel == null) Column(Modifier.fillMaxSize()) {
                        Timeline(ed, line, Modifier.weight(1f)) { addMain.open(ed, media) }
                        ToolsBar(ed, scrolled.getOrPut(ed.sel) { LazyListState() }, { addTop.open(ed, media) }, { swap.open(ed, media) })
                    } else PanelFor(ed, { music.open(ed, arrayOf("audio/*", "application/ogg", "video/*")) }) { lift.open(ed, PickVisualMediaRequest(PickVisualMedia.VideoOnly)) }
                }
            }
        }
        AnimatedVisibility(ed.exporting, enter = slideInVertically { it / 8 } + fadeIn(), exit = fadeOut()) { ExportScreen(ed) }
    }

    if (naming) { var t by remember { mutableStateOf(ed.project.name) }; Ask("Name this project", null, "Save", dismiss = { naming = false }, content = { Field(t, { t = it }, single = true, focus = true) { ed.commit(ed.project.copy(name = t.trim().ifEmpty { ed.project.name })); naming = false } }) { ed.commit(ed.project.copy(name = t.trim().ifEmpty { ed.project.name })); naming = false } }
    if (ed.lost.isNotEmpty()) Ask("${ed.lost.size} ${if (ed.lost.size == 1) "file is" else "files are"} missing", "They were deleted or moved, or the app may no longer open them. You can take them out of the project, or keep them and put the files back.", "Take them out", "Keep", dismiss = { ed.lost = emptySet() }) { ed.dropLost() }
    ed.wantTool?.let { (t, _) ->
        val metered = LocalContext.current.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
        Ask("Download ${t.name.replaceFirstChar { it.lowercase() }}?", "${t.about}\n\nIt is ${t.size / 1_000_000} MB and only needed once. After that it works without internet, and nothing you make leaves your phone." + if (metered) "\n\nYou are on mobile data." else "", "Download", dismiss = { ed.wantTool = null }) { ed.fetchTool() }
    }
}

@Composable private fun Toast(ed: Editor, modifier: Modifier) {
    var last by remember { mutableStateOf("") }
    ed.message?.let { last = it }
    LaunchedEffect(ed.message) { if (ed.message != null) { delay(1800L + ed.message!!.length * 45); ed.message = null } }
    AnimatedVisibility(ed.message != null, modifier.padding(12.dp), enter = fadeIn() + slideInVertically { -it / 2 }, exit = fadeOut()) { Box(Modifier.clip(Corner).background(C.Paper).padding(horizontal = 14.dp, vertical = 10.dp)) { Txt(last, LocalType.current.small, color = C.Black) } }
}

@Composable private fun Working(k: JobKind, p: Float, modifier: Modifier, stop: () -> Unit) = Row(modifier.padding(10.dp).clip(Corner).background(C.Raised).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
    Txt("${k.doing}, ${(p * 100).roundToInt()}%", LocalType.current.small); IconTap(Icons.Close, "Cancel", tint = C.Dim, size = 20.dp, onTap = stop)
}

@Composable private fun Transport(ed: Editor) = Box(Modifier.fillMaxWidth().height(46.dp).background(C.Black)) {
    Row(Modifier.align(Alignment.CenterStart).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) { Now(ed); Txt(" / ${clock(ed.project.totalMs)}", LocalType.current.time, color = C.Dim) }
    Box(Modifier.align(Alignment.Center).size(56.dp, 46.dp).tap(label = if (ed.preview.playing) "Pause" else "Play", onTap = { ed.toggle() }).semantics { contentDescription = if (ed.preview.playing) "Pause" else "Play" }, Alignment.Center) { Ico(if (ed.preview.playing) Icons.Pause else Icons.Play, size = 34.dp) }
    Row(Modifier.align(Alignment.CenterEnd).padding(end = 4.dp)) {
        val can by remember { derivedStateOf { ed.sel != null && ed.canKey } }
        val on by remember { derivedStateOf { ed.sel != null && ed.onKey } }
        if (can) Small(if (on) Icons.DiamondFull else Icons.Diamond, if (on) "Remove keyframe" else "Add keyframe", true, if (on) C.Wax else C.Paper) { ed.toggleKey() }
        Small(Icons.Undo, "Undo", ed.canUndo) { ed.undo() }
        Small(Icons.Redo, "Redo", ed.canRedo) { ed.redo() }
        Small(if (ed.full) Icons.FullExit else Icons.Full, if (ed.full) "Leave full screen" else "Full screen", true) { ed.full = !ed.full }
    }
}
@Composable private fun Now(ed: Editor) = Txt(clock(ed.now), LocalType.current.time)
@Composable private fun Small(i: ImageVector, n: String, on: Boolean, tint: androidx.compose.ui.graphics.Color = C.Paper, f: () -> Unit) = Box(Modifier.size(38.dp, 46.dp).tap(on, n, onTap = f).semantics { contentDescription = n }, Alignment.Center) { Ico(i, tint = if (on) tint else tint.copy(alpha = .28f), size = 23.dp) }

@Composable private fun PanelFor(ed: Editor, music: () -> Unit, video: () -> Unit) {
    when (ed.panel) {
        Panel.SPEED -> SpeedPanel(ed); Panel.VOLUME -> VolumePanel(ed); Panel.MOTION -> MotionPanel(ed); Panel.FILTERS -> FiltersPanel(ed); Panel.ADJUST -> AdjustPanel(ed)
        Panel.EFFECTS -> EffectsPanel(ed); Panel.TRANSITION -> TransitionPanel(ed); Panel.TEXT -> TextPanel(ed); Panel.CAPTIONS -> CaptionsPanel(ed); Panel.CAPTION_LIST -> CaptionListPanel(ed)
        Panel.CROP -> CropPanel(ed); Panel.MASK -> MaskPanel(ed); Panel.CHROMA -> ChromaPanel(ed); Panel.CUTOUT -> CutoutPanel(ed); Panel.BLEND -> BlendPanel(ed); Panel.FRAME -> FramePanel(ed)
        Panel.CANVAS -> CanvasPanel(ed); Panel.SOUNDS -> SoundsPanel(ed, music, video); Panel.SHAPES -> ShapesPanel(ed); Panel.SHAPE -> ShapePanel(ed); Panel.RECORD -> RecordPanel(ed); Panel.SPEAK -> SpeakPanel(ed)
        Panel.BEATS -> BeatsPanel(ed); Panel.VOICE -> VoicePanel(ed); Panel.SILENCE -> SilencePanel(ed); null -> {}
    }
}

// ---- tools ----

private class T(val icon: ImageVector, val name: String, val on: Boolean = false, val enabled: Boolean = true, val act: () -> Unit)

@Composable private fun ToolsBar(ed: Editor, scroll: LazyListState, overlay: () -> Unit, swap: () -> Unit) {
    val q = ed.picked
    fun go(i: ImageVector, n: String, p: Panel, on: Boolean = false) = T(i, n, on) { ed.preview.pause(); ed.panel = p }
    val list: List<T> = when (q) {
        null -> listOf(T(Icons.Split, "Split", enabled = ed.project.main.isNotEmpty()) { ed.split() }, go(Icons.Sound, "Sound", Panel.SOUNDS), T(Icons.Text, "Text") { ed.addText(); ed.panel = Panel.TEXT }, go(Icons.Captions, "Captions", Panel.CAPTIONS),
            T(Icons.Overlay, "Overlay", act = overlay), go(Icons.Effects, "Effects", Panel.EFFECTS), go(Icons.Filters, "Filters", Panel.FILTERS), go(Icons.Adjust, "Adjust", Panel.ADJUST), go(Icons.Shapes, "Shapes", Panel.SHAPES),
            go(Icons.Mic, "Record", Panel.RECORD), go(Icons.Speak, "Read text", Panel.SPEAK), go(Icons.Canvas, "Canvas", Panel.CANVAS), T(Icons.Photos, "Set cover") { ed.setCover() }, T(Icons.Image, "Save frame") { ed.saveFrame() })
        is Picked.OnMain, is Picked.OnTop -> {
            val c = ed.clip; val l = (q as? Picked.OnTop)?.layer; val vid = c?.media?.kind == MediaKind.VIDEO
            buildList {
                if (l is TextLayer) add(go(Icons.Edit, "Edit", Panel.TEXT))
                if (l is ShapeLayer) add(go(Icons.Palette, "Style", Panel.SHAPE))
                add(T(Icons.Split, "Split") { ed.split() })
                add(T(Icons.Delete, "Delete") { ed.remove() })
                if (c != null) {
                    if (vid) add(go(Icons.Speed, "Speed", Panel.SPEED, c.speed != 1f || c.curve.isNotEmpty()))
                    if (c.media.sound) add(go(if (c.sound.volume == 0f) Icons.Mute else Icons.Volume, "Volume", Panel.VOLUME, c.sound.volume != 1f || c.sound.clean))
                }
                if (l !is LookLayer) add(go(Icons.Animate, "Animate", Panel.MOTION, ed.motion?.let { it.enter != null || it.exit != null || it.loop != null } == true))
                if (c != null || l is LookLayer) {
                    val k = ed.look ?: Look.NONE
                    add(go(Icons.Filters, "Filters", Panel.FILTERS, k.filter != null)); add(go(Icons.Adjust, "Adjust", Panel.ADJUST, k.adjust != dev.clintdoes.pocketeditor.core.Adjust.NONE)); add(go(Icons.Effects, "Effects", Panel.EFFECTS, k.fx.isNotEmpty()))
                }
                if (c != null) {
                    add(go(Icons.Cutout, "Cutout", Panel.CUTOUT, c.cutout != null)); add(go(Icons.Crop, "Crop", Panel.CROP, !c.crop.isNone)); add(go(Icons.Mask, "Mask", Panel.MASK, c.mask != null)); add(go(Icons.Green, "Green screen", Panel.CHROMA, c.chroma != null))
                    add(go(Icons.Opacity, if (l != null) "Blend" else "Opacity", Panel.BLEND)); add(go(Icons.Frame, "Border", Panel.FRAME, c.frame != dev.clintdoes.pocketeditor.core.Frame()))
                    add(T(Icons.Fit, "Fill") { ed.fill() })
                    if (vid && l == null && c.media.sound) add(go(Icons.Silence, "Silences", Panel.SILENCE))
                    if (vid && l == null) add(T(Icons.Freeze, "Freeze") { ed.freeze() })
                    if (vid) add(T(Icons.Reverse, "Reverse", on = c.origin != null) { ed.reverse() })
                    if (c.media.sound) { add(go(Icons.Voice, "Voice", Panel.VOICE, c.sound.voice != null)); add(T(Icons.Wave, "Lift sound") { ed.liftSound() }) }
                    add(T(Icons.Swap, "Replace", act = swap))
                    if (l == null) add(T(Icons.Overlay, "To overlay") { ed.toOverlay() }) else add(T(Icons.Movie, "To main") { ed.toMain() })
                } else if (l !is LookLayer) add(go(Icons.Opacity, "Opacity", Panel.BLEND))
                if (l is TextLayer) add(go(Icons.Speak, "Read text", Panel.SPEAK))
                add(T(Icons.Copy, "Duplicate") { ed.duplicate() })
                if (l != null) { add(T(Icons.Front, "To front") { ed.restack(true) }); add(T(Icons.Behind, "To back") { ed.restack(false) }); add(T(if (l.locked) Icons.Unlock else Icons.Lock, if (l.locked) "Unlock" else "Lock", l.locked) { ed.lockIt() }) }
            }
        }
        is Picked.Heard -> { val a = q.sound; listOfNotNull(T(Icons.Split, "Split") { ed.split() }, T(Icons.Delete, "Delete") { ed.remove() }, go(Icons.Volume, "Volume", Panel.VOLUME, a.sound.duck || a.sound.clean), if (a.kind != AudioKind.EFFECT) go(Icons.Beat, "Beats", Panel.BEATS, a.beats.isNotEmpty()) else null,
            go(Icons.Speed, "Speed", Panel.SPEED, a.speed != 1f), go(Icons.Voice, "Voice", Panel.VOICE, a.sound.voice != null), T(Icons.Copy, "Duplicate") { ed.duplicate() }, T(if (a.locked) Icons.Unlock else Icons.Lock, if (a.locked) "Unlock" else "Lock", a.locked) { ed.lockIt() }) }
        is Picked.Said -> listOf(go(Icons.Edit, "Edit words", Panel.CAPTION_LIST), go(Icons.Palette, "Style", Panel.CAPTIONS), T(Icons.Split, "Split", enabled = q.caption.words.size > 1) { ed.splitCaption(q.caption.id, q.caption.words.indexOfLast { it.startMs <= ed.now }.coerceAtLeast(1)) }, T(Icons.Delete, "Delete") { ed.remove() })
    }
    Row(Modifier.fillMaxWidth().height(66.dp).background(C.Black), verticalAlignment = Alignment.CenterVertically) {
        if (q != null) Box(Modifier.size(42.dp, 66.dp).tap(label = "Deselect", onTap = { ed.pick(null) }).background(C.Bench).semantics { contentDescription = "Deselect" }, Alignment.Center) { Ico(Icons.Down, tint = C.Wax, size = 26.dp) }
        androidx.compose.runtime.key(ed.sel) { LazyRow(Modifier.weight(1f), scroll, contentPadding = PaddingValues(horizontal = 4.dp)) { items(list) { t -> ToolButton(t.icon, t.name, on = t.on, enabled = t.enabled, onTap = t.act) } } }
    }
}

/** Opens a picker, or says why it cannot. A few phones come without a file manager. */
fun <I> androidx.activity.result.ActivityResultLauncher<I>.open(ed: Editor, input: I) = try { launch(input) } catch (e: android.content.ActivityNotFoundException) { ed.message = "This phone has no app for picking files. Install Files by Google and try again." }
