package dev.clintdoes.pocketeditor.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clintdoes.pocketeditor.core.Adjust
import dev.clintdoes.pocketeditor.core.Backdrop
import dev.clintdoes.pocketeditor.core.Blend
import dev.clintdoes.pocketeditor.core.CanvasSpec
import dev.clintdoes.pocketeditor.core.Crop
import dev.clintdoes.pocketeditor.core.CurvePoint
import dev.clintdoes.pocketeditor.core.Delta
import dev.clintdoes.pocketeditor.core.Frame
import dev.clintdoes.pocketeditor.core.LoopTime
import dev.clintdoes.pocketeditor.core.Mask
import dev.clintdoes.pocketeditor.core.MaskShape
import dev.clintdoes.pocketeditor.core.MediaKind
import dev.clintdoes.pocketeditor.core.Motion
import dev.clintdoes.pocketeditor.core.MotionDef
import dev.clintdoes.pocketeditor.core.Motions
import dev.clintdoes.pocketeditor.core.Part
import dev.clintdoes.pocketeditor.core.Sound
import dev.clintdoes.pocketeditor.core.SpeedCurves
import dev.clintdoes.pocketeditor.core.TextLayer
import dev.clintdoes.pocketeditor.core.TimeMap
import dev.clintdoes.pocketeditor.work.JobKind
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** The frame every tool sits in. It takes the timeline's place, so the picture above is never covered. */
@Composable fun PanelFrame(title: String, ed: Editor, reset: (() -> Unit)? = null, all: (() -> Unit)? = null, scrub: Boolean = true, small: Boolean = false, close: () -> Unit = { ed.panel = null }, content: @Composable ColumnScope.() -> Unit) {
    val k = remember { Animatable(1f) }
    LaunchedEffect(Unit) { k.animateTo(0f, tween(180)) }
    Column((if (small) Modifier.fillMaxWidth() else Modifier.fillMaxSize()).background(C.Bench)) {
        if (!small) Row(Modifier.fillMaxWidth().height(48.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(title, LocalType.current.head, Modifier.weight(1f), lines = 1)
            if (all != null) Box(Modifier.height(44.dp).tap(onTap = { all(); ed.message = "Used on every clip." }).padding(horizontal = 10.dp), Alignment.Center) { Txt("Use on all", LocalType.current.small, color = C.Dim) }
            if (reset != null) IconTap(Icons.Reset, "Reset", tint = C.Dim, size = 22.dp, onTap = reset)
            Box(Modifier.size(52.dp, 44.dp).tap(label = "Done", onTap = close).semantics { contentDescription = "Done" }, Alignment.Center) { Box(Modifier.size(40.dp, 32.dp).clip(Corner).background(C.Wax), Alignment.Center) { Ico(Icons.Check, tint = C.Black, size = 24.dp) } }
        }
        if (scrub && !small) Scrubber(ed, Modifier.padding(horizontal = 16.dp))
        Column((if (small) Modifier else Modifier.weight(1f)).fillMaxWidth().clipToBounds().graphicsLayer { translationY = k.value * 26.dp.toPx(); alpha = 1 - k.value * .7f }, content = content)
    }
}

@Composable fun ColumnScope.Scrolling(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 12.dp), content = content)
@Composable fun Note(text: String, modifier: Modifier = Modifier) = Txt(text, LocalType.current.small, modifier.padding(horizontal = 16.dp, vertical = 6.dp), C.Dim)

fun seconds(ms: Long): String = "%.1f s".format(ms / 1000f)

// ---- speed ----

@Composable fun SpeedPanel(ed: Editor) {
    val a = ed.project.sound(ed.sel)
    if (a != null) {
        PanelFrame("Speed", ed, reset = { ed.sound { it.copy(speed = 1f) } }) { Scrolling { Steady(a.speed, { v, live -> ed.sound(live) { it.copy(speed = v) } }) { ed.commit() }; Note("${seconds(a.outMs - a.inMs)} plays in ${seconds(a.lenMs)}. The pitch stays the same.") } }
        return
    }
    val c = ed.clip ?: return
    var curved by remember { mutableStateOf(c.curve.isNotEmpty()) }
    PanelFrame("Speed", ed, reset = { ed.clip { it.copy(speed = 1f, curve = emptyList()) } }) {
        Tabs(listOf("Steady", "Curve"), if (curved) 1 else 0) { i -> curved = i == 1; if (i == 0 && c.curve.isNotEmpty()) ed.clip { it.copy(curve = emptyList()) } }
        Scrolling {
            if (!curved) Steady(c.speed, { v, live -> ed.clip(live) { it.copy(speed = v, curve = emptyList()) } }) { ed.commit() }
            else {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
                    for (p in SpeedCurves.all) Column(Modifier.width(66.dp).tap(onTap = { ed.clip { it.copy(curve = p.points, speed = 1f) } }), horizontalAlignment = Alignment.CenterHorizontally) {
                        Canvas(Modifier.size(66.dp, 42.dp).clip(Corner).background(C.Raised).border(if (c.curve == p.points) 2.dp else 0.dp, if (c.curve == p.points) C.Wax else Color.Transparent, Corner).padding(6.dp)) { curve(p.points, C.Paper, 2.dp.toPx()) }
                        Spacer(Modifier.height(4.dp)); Txt(p.name, LocalType.current.tool, color = if (c.curve == p.points) C.Wax else C.Paper, lines = 1)
                    }
                }
                CurveEditor(c.curve.ifEmpty { listOf(CurvePoint(0f, 1f), CurvePoint(.5f, 1f), CurvePoint(1f, 1f)) }, { ed.clip(true) { k -> k.copy(curve = it, speed = 1f) } }) { ed.commit() }
                Note("Tap to add a point. Double tap a point to remove it.")
            }
            Toggle("Keep the pitch of voices", c.keepPitch) { v -> ed.clip { it.copy(keepPitch = v) } }
            Note("${seconds(c.outMs - c.inMs)} of video plays in ${seconds(c.lenMs)}.")
        }
    }
}

@Composable private fun Steady(v: Float, set: (Float, Boolean) -> Unit, done: () -> Unit) {
    Spacer(Modifier.height(8.dp))
    Choices(listOf(.25f, .5f, .75f, 1f, 1.25f, 1.5f, 2f, 3f, 5f, 10f).map { it to "${it}x".replace(".0x", "x") }, v) { set(it, false) }
    Spacer(Modifier.height(4.dp))
    Dial("Speed", log10(v), -1f..1f, neutral = 0f, show = { "%.2fx".format(10f.pow(it)) }, change = { set((10f.pow(it) * 100).roundToInt() / 100f, true) }, done = done)
}

private fun DrawScope.curve(p: List<CurvePoint>, color: Color, width: Float) {
    val path = Path()
    for (i in 0..60) { val x = i / 60f; val y = .5f - log10(TimeMap.speedOn(p, x)).toFloat() / 2; if (i == 0) path.moveTo(0f, y * size.height) else path.lineTo(x * size.width, y * size.height) }
    drawPath(path, color, style = Stroke(width))
}

@Composable private fun CurveEditor(points: List<CurvePoint>, change: (List<CurvePoint>) -> Unit, done: () -> Unit) {
    val now by rememberUpdatedState(points)
    val haptics = LocalHaptics.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).height(118.dp)) {
        Column(Modifier.width(30.dp).height(118.dp), Arrangement.SpaceBetween) { for (t in listOf("10x", "1x", "0.1x")) Txt(t, LocalType.current.tool, color = C.Dim) }
        Canvas(Modifier.weight(1f).height(118.dp).clip(Corner).background(C.Raised)
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { o -> val i = near(now, o, size.width.toFloat(), size.height.toFloat(), 26.dp.toPx()); if (i in 1 until now.lastIndex) { change(now - now[i]); done(); haptics.snap() } }) }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val d = awaitFirstDown(requireUnconsumed = false); val w = size.width.toFloat(); val h = size.height.toFloat()
                    var i = near(now, d.position, w, h, 26.dp.toPx()); var moved = false
                    while (true) {
                        val c = awaitPointerEvent().changes.first()
                        if (!c.pressed) break
                        if (!moved && (c.position - d.position).getDistance() < viewConfiguration.touchSlop) continue
                        moved = true; c.consume()
                        if (i < 0) continue
                        val x = if (i == 0) 0f else if (i == now.lastIndex) 1f else (c.position.x / w).coerceIn(now[i - 1].x + .03f, now[i + 1].x - .03f)
                        val y = 10f.pow((1 - 2 * c.position.y / h).coerceIn(-1f, 1f))
                        change(now.toMutableList().apply { set(i, CurvePoint(x, if (abs(log10(y)) < .05f) 1f else (y * 100).roundToInt() / 100f)) })
                    }
                    if (moved) done() else if (i < 0) { val x = (d.position.x / w).coerceIn(.03f, .97f); if (now.none { abs(it.x - x) < .03f }) { change((now + CurvePoint(x, TimeMap.speedOn(now, x).toFloat())).sortedBy { it.x }); done(); haptics.tick() } }
                }
            }) {
            drawLine(C.Line, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.dp.toPx())
            curve(points, C.Wax, 2.5.dp.toPx())
            for (q in points) { val o = Offset(q.x * size.width, (.5f - log10(q.y) / 2) * size.height).let { Offset(it.x.coerceIn(8.dp.toPx(), size.width - 8.dp.toPx()), it.y.coerceIn(8.dp.toPx(), size.height - 8.dp.toPx())) }; drawCircle(C.Black, 8.5.dp.toPx(), o); drawCircle(C.Paper, 7.dp.toPx(), o) }
        }
    }
}

private fun near(p: List<CurvePoint>, o: Offset, w: Float, h: Float, reach: Float): Int = p.indices.minByOrNull { hypot(p[it].x * w - o.x, (.5f - log10(p[it].y) / 2) * h - o.y) }?.takeIf { hypot(p[it].x * w - o.x, (.5f - log10(p[it].y) / 2) * h - o.y) < reach } ?: -1

// ---- volume ----

@Composable fun VolumePanel(ed: Editor) {
    val s = ed.heard ?: return
    val len = ed.clip?.lenMs ?: ed.project.sound(ed.sel)?.lenMs ?: 1
    val top = min(6000L, len / 2).toFloat().coerceAtLeast(100f)
    val main = ed.picked is Picked.OnMain
    PanelFrame("Volume", ed, reset = { ed.heard { it.copy(volume = 1f, fadeInMs = 0, fadeOutMs = 0) } }, all = if (main && ed.project.main.size > 1) ({ ed.commit(ed.project.copy(main = ed.project.main.map { it.copy(sound = it.sound.copy(volume = s.volume)) })) }) else null) {
        Scrolling {
            Dial("Volume", s.volume, 0f..2f, neutral = 1f, show = { "${(it * 100).roundToInt()}%" }, change = { v -> ed.heard(true) { it.copy(volume = v) } }) { ed.commit() }
            Dial("Fade in", s.fadeInMs.toFloat(), 0f..top, show = { seconds(it.toLong()) }, change = { v -> ed.heard(true) { it.copy(fadeInMs = v.toLong()) } }) { ed.commit() }
            Dial("Fade out", s.fadeOutMs.toFloat(), 0f..top, show = { seconds(it.toLong()) }, change = { v -> ed.heard(true) { it.copy(fadeOutMs = v.toLong()) } }) { ed.commit() }
            Clean(ed, s)
            if (ed.project.sound(ed.sel) != null) Toggle("Dip under speech", s.duck, about = "Gets quieter by itself while someone is talking.") { v -> ed.heard { it.copy(duck = v) } }
        }
    }
}

/** Progress of a cleaned or changed version of the selected sound. */
@Composable private fun making(ed: Editor, s: Sound): State<Float?> = produceState<Float?>(null, ed.heardUri, s) { while (true) { value = ed.heardUri?.let { ed.app.pcm.making(it, s) }; delay(200) } }

@Composable fun Clean(ed: Editor, s: Sound) {
    val p by making(ed, s)
    val bad = ed.heardUri?.let { ed.heardTick; if (s.clean) ed.app.pcm.problem(it, s) else null }
    Toggle("Remove noise", s.clean, about = bad ?: p?.takeIf { s.clean }?.let { "Listening for noise, ${(it * 100).roundToInt()}%" } ?: "Takes out hiss, hum and street noise, and keeps the voice.") { ed.clean(it) }
}

@Composable fun VoicePanel(ed: Editor) {
    val s = ed.heard ?: return
    val p by making(ed, s)
    PanelFrame("Voice effect", ed) {
        LazyVerticalGrid(GridCells.Fixed(4), Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(listOf<Pair<String?, String>>(null to "None") + dev.clintdoes.pocketeditor.core.VoiceFx.all.map { it.id to it.name }) { (id, name) ->
                Box(Modifier.height(46.dp).tap(onTap = { ed.heard { it.copy(voice = id) } }).clip(Corner).background(if (s.voice == id) C.Paper else C.Raised), Alignment.Center) { Txt(name, LocalType.current.small, color = if (s.voice == id) C.Black else C.Paper, lines = 1) }
            }
        }
        p?.let { Note("Making it, ${(it * 100).roundToInt()}%. You can carry on.") }
    }
}

// ---- animation ----

@Composable fun MotionPanel(ed: Editor) {
    val m = ed.motion ?: return
    val text = ed.project.layer(ed.sel) is TextLayer
    var tab by remember { mutableIntStateOf(if (m.enter == null && m.exit == null && m.loop != null) 2 else 0) }
    val list = if (tab == 2) (if (text) Motions.textLoops else emptyList()) + Motions.loops else (if (text) Motions.textEnters else emptyList()) + Motions.enters
    val now = when (tab) { 0 -> m.enter; 1 -> m.exit; else -> m.loop }
    val t = rememberInfiniteTransition(label = "demo").animateFloat(0f, 1f, infiniteRepeatable(tween(1900, easing = LinearEasing)), label = "demo")
    PanelFrame("Animation", ed, reset = { ed.motion { Motion() } }) {
        Row(verticalAlignment = Alignment.CenterVertically) { Tabs(listOf("In", "Out", "Loop"), tab, Modifier.weight(1f)) { tab = it } }
        if (now != null) Dial("Length", when (tab) { 0 -> m.enterMs; 1 -> m.exitMs; else -> m.loopMs }.toFloat(), 100f..(if (tab == 2) 4000f else 2500f), show = { seconds(it.toLong()) }, change = { v -> val ms = v.toLong() / 50 * 50; ed.motion(true) { when (tab) { 0 -> it.copy(enterMs = ms); 1 -> it.copy(exitMs = ms); else -> it.copy(loopMs = ms) } } }) { ed.commit(); ed.demo(tab) }
        LazyVerticalGrid(GridCells.Fixed(5), Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 6.dp, 16.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(listOf<MotionDef?>(null) + list, key = { it?.id ?: "none" }) { d ->
                val on = now == d?.id
                Column(Modifier.tap(onTap = { ed.motion { when (tab) { 0 -> it.copy(enter = d?.id); 1 -> it.copy(exit = d?.id); else -> it.copy(loop = d?.id) } }; ed.demo(tab) }), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(48.dp).clip(Corner).background(C.Raised).border(if (on) 2.dp else 0.dp, if (on) C.Wax else Color.Transparent, Corner).clipToBounds(), Alignment.Center) { if (d == null) Ico(Icons.Close, tint = C.Dim, size = 20.dp) else Demo(d, tab == 1, t) }
                    Spacer(Modifier.height(4.dp)); Txt(d?.name ?: "None", LocalType.current.tool, color = if (on) C.Wax else C.Paper, lines = 1)
                }
            }
        }
        if (ed.clip != null) Toggle("Motion blur", ed.clip!!.smear, about = "Fast movement looks filmed instead of slid.") { v -> ed.clip { it.copy(smear = v) } }
    }
}

/** Runs the real animation on a small block, or on three letters when it works letter by letter. */
@Composable private fun Demo(d: MotionDef, out: Boolean, t: State<Float>) {
    val one: (Int) -> Delta = { i ->
        val f = d.enter; val l = d.loop; val x = t.value
        if (f != null) { val a = ((x * 1.9f - i * .16f) / .8f).coerceIn(0f, 1f); val z = ((x - .78f) / .1f).coerceIn(0f, 1f); if (out) f(1 - ((x * 1.9f - .5f - i * .16f) / .8f).coerceIn(0f, 1f), i) else f(a, i).let { it.copy(alpha = it.alpha * (1 - z)) } }
        else l!!(LoopTime(x * 1.9f, x * 2, x, i))
    }
    fun Modifier.moved(i: Int, em: Float) = graphicsLayer { val q = one(i); translationX = q.dx * em * density; translationY = q.dy * em * density; rotationZ = q.rot; scaleX = (q.scale * q.sx).coerceIn(0f, 4f); scaleY = (q.scale * q.sy).coerceIn(0f, 4f); alpha = (q.alpha * (1 - q.blur * .6f)).coerceIn(0f, 1f) }
    if (d.unit == Part.BLOCK) Box(Modifier.size(24.dp, 18.dp).moved(0, 48f).background(C.Paper))
    else Row { "Abc".forEachIndexed { i, c -> Txt(c.toString(), LocalType.current.head, Modifier.moved(i, 16f)) } }
}

// ---- crop ----

@Composable fun CropPanel(ed: Editor) {
    val c = ed.clip ?: return
    DisposableEffect(Unit) { ed.cropLock = null; ed.crop(Editor.CropView.WHOLE); onDispose { ed.crop(null) } }
    val odd = c.crop.quarter % 2 != 0
    val whole = if (odd) 1 / c.media.ratio else c.media.ratio
    fun shape(r: Float?) {
        ed.cropLock = r
        ed.crop(Editor.CropView.WHOLE)
        if (r == null) return
        val w = min(1f, r / whole); val h = min(1f, whole / r)
        val mx = ((c.crop.l + c.crop.r) / 2).coerceIn(w / 2, 1 - w / 2); val my = ((c.crop.t + c.crop.b) / 2).coerceIn(h / 2, 1 - h / 2)
        ed.clip { it.copy(crop = it.crop.copy(l = mx - w / 2, r = mx + w / 2, t = my - h / 2, b = my + h / 2)) }
    }
    PanelFrame("Crop", ed, reset = { ed.cropLock = null; ed.crop(Editor.CropView.WHOLE); ed.clip { it.copy(crop = Crop.NONE, place = it.place.copy(flipX = false, flipY = false)) } }, scrub = false) {
        Scrolling {
            Spacer(Modifier.height(4.dp))
            Choices(listOf<Pair<Float?, String>>(null to "Free", whole to "Whole", 9f / 16 to "9:16", 1f to "1:1", 4f / 5 to "4:5", 3f / 4 to "3:4", 4f / 3 to "4:3", 16f / 9 to "16:9", 21f / 9 to "21:9"), ed.cropLock) { shape(it) }
            Dial("Straighten", c.crop.tilt, -45f..45f, Modifier.padding(top = 6.dp), neutral = 0f, show = { "%.1f°".format(it) }, change = { v -> ed.crop(Editor.CropView.RESULT); ed.clip(true) { it.copy(crop = it.crop.copy(tilt = (v * 10).roundToInt() / 10f)) } }) { ed.commit() }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.SpaceEvenly) {
                ToolButton(Icons.Rotate, "Turn") { ed.crop(Editor.CropView.WHOLE); ed.cropLock = null; ed.clip { it.copy(crop = it.crop.run { copy(quarter = (quarter + 1) % 4, l = 1 - b, r = 1 - t, t = l, b = r) }) }; ed.crop(null); ed.crop(Editor.CropView.WHOLE) }
                ToolButton(Icons.Flip, "Mirror", on = c.place.flipX) { ed.clip { it.copy(place = it.place.copy(flipX = !it.place.flipX)) } }
                ToolButton(Icons.Swap, "Upside down", on = c.place.flipY) { ed.clip { it.copy(place = it.place.copy(flipY = !it.place.flipY)) } }
                ToolButton(Icons.Crop, "Frame", on = ed.cropView == Editor.CropView.WHOLE) { ed.crop(Editor.CropView.WHOLE) }
            }
        }
    }
}

// ---- mask, green screen, cutout ----

@Composable fun MaskPanel(ed: Editor) {
    val m = ed.clip?.mask
    PanelFrame("Mask", ed, reset = if (m != null) ({ ed.clip { it.copy(mask = null) } }) else null) {
        Scrolling {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
                for ((shape, name) in listOf<Pair<MaskShape?, String>>(null to "None", MaskShape.SPLIT to "Split", MaskShape.BAND to "Band", MaskShape.CIRCLE to "Circle", MaskShape.BOX to "Box", MaskShape.HEART to "Heart", MaskShape.STAR to "Star")) {
                    val on = m?.shape == shape
                    Column(Modifier.width(58.dp).tap(onTap = { ed.clip { c -> c.copy(mask = shape?.let { s -> c.mask?.copy(shape = s) ?: Mask(s, w = .7f, h = (.7f * (c.media.ratio)).coerceIn(.2f, .8f)) }) } }), horizontalAlignment = Alignment.CenterHorizontally) {
                        Canvas(Modifier.size(58.dp, 48.dp).clip(Corner).background(C.Raised).border(if (on) 2.dp else 0.dp, if (on) C.Wax else Color.Transparent, Corner)) { maskIcon(shape) }
                        Spacer(Modifier.height(4.dp)); Txt(name, LocalType.current.tool, color = if (on) C.Wax else C.Paper)
                    }
                }
            }
            if (m == null) Note("Shows only part of this clip. Good for split screens and for things that appear behind an edge.") else {
                Dial("Soft edge", m.feather, 0f..1f, change = { v -> ed.clip(true) { it.copy(mask = it.mask?.copy(feather = v)) } }) { ed.commit() }
                if (m.shape != MaskShape.SPLIT && m.shape != MaskShape.BAND) Dial("Width", m.w, .05f..1.6f, change = { v -> ed.clip(true) { it.copy(mask = it.mask?.copy(w = v)) } }) { ed.commit() }
                if (m.shape != MaskShape.SPLIT) Dial("Height", m.h, .05f..1.6f, change = { v -> ed.clip(true) { it.copy(mask = it.mask?.copy(h = v)) } }) { ed.commit() }
                if (m.shape == MaskShape.BOX) Dial("Rounding", m.round, 0f..1f, change = { v -> ed.clip(true) { it.copy(mask = it.mask?.copy(round = v)) } }) { ed.commit() }
                Toggle("Hide the inside instead", m.invert) { v -> ed.clip { it.copy(mask = it.mask?.copy(invert = v)) } }
                Note("Drag the mask on the video. Pinch to resize or turn it.")
            }
        }
    }
}

private fun DrawScope.maskIcon(s: MaskShape?) {
    val w = size.width; val h = size.height; val c = C.Paper
    when (s) {
        null -> { val r = 7.dp.toPx(); drawLine(C.Dim, center - Offset(r, r), center + Offset(r, r), 2.dp.toPx()); drawLine(C.Dim, center + Offset(-r, r), center + Offset(r, -r), 2.dp.toPx()) }
        MaskShape.SPLIT -> drawRect(c, Offset.Zero, Size(w, h / 2))
        MaskShape.BAND -> drawRect(c, Offset(0f, h * .3f), Size(w, h * .4f))
        MaskShape.CIRCLE -> drawCircle(c, h * .32f)
        MaskShape.BOX -> drawRect(c, Offset(w * .22f, h * .22f), Size(w * .56f, h * .56f))
        MaskShape.HEART -> drawPath(Path().apply { val x = w / 2; val y = h * .78f; val k = h * .3f; moveTo(x, y); cubicTo(x - k * 2, y - k * 1.2f, x - k, y - k * 2.5f, x, y - k * 1.5f); cubicTo(x + k, y - k * 2.5f, x + k * 2, y - k * 1.2f, x, y); close() }, c)
        MaskShape.STAR -> drawPath(Path().apply { for (i in 0 until 10) { val r = h * (if (i % 2 == 0) .36f else .15f); val a = i * Math.PI / 5; val x = w / 2 + (kotlin.math.sin(a) * r).toFloat(); val y = h * .53f - (kotlin.math.cos(a) * r).toFloat(); if (i == 0) moveTo(x, y) else lineTo(x, y) }; close() }, c)
    }
}

@Composable fun ChromaPanel(ed: Editor) {
    val k = ed.clip?.chroma
    LaunchedEffect(Unit) { if (ed.clip?.chroma == null) ed.pickColor() }
    DisposableEffect(Unit) { onDispose { if (ed.palette != null) ed.picked(null) } }
    PanelFrame("Green screen", ed, reset = if (k != null) ({ ed.clip { it.copy(chroma = null) } }) else null) {
        Scrolling {
            Row(Modifier.padding(16.dp, 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Slab(if (ed.palette != null) "Drag on the video" else if (k == null) "Pick the colour" else "Pick again", icon = Icons.Pick, fill = if (ed.palette != null) C.Raised else C.Wax, ink = if (ed.palette != null) C.Paper else C.Black, height = 44.dp) { if (ed.palette == null) ed.pickColor() else ed.picked(null) }
                if (k != null) Box(Modifier.size(44.dp).clip(Corner).background(Color(k.color)))
            }
            if (k == null) Note("Touch the video and drag to the colour you want gone. It works with any plain colour, not only green.") else {
                Dial("Strength", k.reach, 0f..1f, change = { v -> ed.clip(true) { it.copy(chroma = it.chroma?.copy(reach = v)) } }) { ed.commit() }
                Dial("Soft edge", k.soft, 0f..1f, change = { v -> ed.clip(true) { it.copy(chroma = it.chroma?.copy(soft = v)) } }) { ed.commit() }
                Dial("Clean edges", k.spill, 0f..1f, change = { v -> ed.clip(true) { it.copy(chroma = it.chroma?.copy(spill = v)) } }) { ed.commit() }
                if (ed.picked is Picked.OnMain) Note("To put something behind this clip, move it to an overlay and add the background to the main track.")
            }
        }
    }
}

@Composable fun CutoutPanel(ed: Editor) {
    val c = ed.clip ?: return
    val job = ed.job?.takeIf { it.kind == JobKind.CUTOUT }
    PanelFrame("Cutout", ed) {
        Scrolling {
            if (job != null) { Meter(job.progress, "Finding the person, ${(job.progress * 100).roundToInt()}%") ; Row(Modifier.padding(16.dp, 4.dp)) { Slab("Cancel", fill = C.Raised, ink = C.Paper, height = 40.dp) { ed.app.jobs.stop(job) } } }
            else Toggle("Remove the background", c.cutout != null, about = "Keeps the person and takes away everything else. Done on your phone, nothing is uploaded.") { ed.cutout() }
            if (c.cutout != null) {
                if (ed.picked is Picked.OnMain) { Note("What should be behind you?"); Backdrops(ed) } else Note("Whatever is on the main track now shows behind this clip.")
                if (ed.picked is Picked.OnMain && ed.project.main.size > 1) Row(Modifier.padding(16.dp, 8.dp)) { Slab("Move to an overlay", icon = Icons.Overlay, fill = C.Raised, ink = C.Paper, height = 44.dp) { ed.toOverlay() } }
            }
        }
    }
}

@Composable fun Meter(p: Float, text: String) = Column(Modifier.padding(16.dp, 10.dp)) {
    Txt(text, LocalType.current.small); Spacer(Modifier.height(8.dp))
    Canvas(Modifier.fillMaxWidth().height(10.dp).clip(Corner)) { drawRect(C.Raised); val k = size.height; val x = (size.width + k) * p; drawPath(Path().apply { moveTo(0f, 0f); lineTo(x, 0f); lineTo(x - k, size.height); lineTo(0f, size.height); close() }, C.Wax) }
}

// ---- blend, frame, canvas ----

@Composable fun BlendPanel(ed: Editor) {
    val a = ed.place?.alpha ?: return
    val c = ed.clip
    PanelFrame(if (ed.picked is Picked.OnTop && c != null) "Blend" else "Opacity", ed, reset = { ed.place?.let { ed.place(false, it.copy(alpha = 1f)) }; if (c != null) ed.clip { it.copy(blend = Blend.NORMAL) } }) {
        Scrolling {
            Dial("Opacity", a, 0f..1f, neutral = 1f, change = { v -> ed.place?.let { ed.place(true, it.copy(alpha = v)) } }) { ed.commit() }
            if (ed.picked is Picked.OnTop && c != null) { Spacer(Modifier.height(4.dp)); Choices(Blend.entries.map { it to it.name.lowercase().replace('_', ' ').replaceFirstChar { x -> x.uppercase() } }, c.blend) { b -> ed.clip { it.copy(blend = b) } }; Note("Screen and Add hide black, for light leaks and sparks. Multiply hides white.") }
        }
    }
}

@Composable fun FramePanel(ed: Editor) {
    val f = ed.clip?.frame ?: return
    PanelFrame("Border and shadow", ed, reset = { ed.clip { it.copy(frame = Frame()) } }) {
        Scrolling {
            Dial("Rounding", f.round, 0f..1f, change = { v -> ed.clip(true) { it.copy(frame = it.frame.copy(round = v)) } }) { ed.commit() }
            Dial("Border", f.border, 0f..1f, change = { v -> ed.clip(true) { it.copy(frame = it.frame.copy(border = v)) } }) { ed.commit() }
            if (f.border > 0) Colors(f.borderColor) { v, live -> ed.clip(live) { it.copy(frame = it.frame.copy(borderColor = v)) } }
            Dial("Shadow", f.shadow, 0f..1f, change = { v -> ed.clip(true) { it.copy(frame = it.frame.copy(shadow = v)) } }) { ed.commit() }
        }
    }
}

@Composable fun CanvasPanel(ed: Editor) {
    val v = ed.project.canvas
    PanelFrame("Canvas", ed) {
        Scrolling {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.spacedBy(10.dp), Alignment.Bottom) {
                for ((r, n, about) in listOf(Triple(9 to 16, "9:16", "Reels, TikTok"), Triple(4 to 5, "4:5", "Feed"), Triple(3 to 4, "3:4", "Feed"), Triple(1 to 1, "1:1", "Square"), Triple(4 to 3, "4:3", "Classic"), Triple(16 to 9, "16:9", "YouTube"), Triple(21 to 9, "21:9", "Cinema"))) {
                    val on = v.w * r.second == v.h * r.first
                    Column(Modifier.width(66.dp).tap(onTap = { ed.commit(ed.project.copy(canvas = v.copy(w = r.first, h = r.second))) }), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(66.dp, 56.dp), Alignment.BottomCenter) { val k = r.first.toFloat() / r.second; Box(Modifier.size(if (k > 1) 54.dp else 54.dp * k, if (k > 1) 54.dp / k else 54.dp).border(2.dp, if (on) C.Wax else C.Dim).background(if (on) C.Wax.copy(alpha = .25f) else Color.Transparent)) }
                        Spacer(Modifier.height(6.dp)); Txt(n, LocalType.current.small, color = if (on) C.Wax else C.Paper); Txt(about, LocalType.current.tool, color = C.Dim, lines = 1)
                    }
                }
            }
            Note("Behind the video")
            Backdrops(ed)
            if (v.ratio < .7f) Toggle("Show app safe zones", ed.app.settings.safeZones, about = "Darkens the parts that TikTok, Reels and Shorts cover with their own buttons.") { ed.app.settings.safeZones = it }
        }
    }
}

@Composable private fun Backdrops(ed: Editor) {
    val v = ed.project.canvas
    fun set(live: Boolean, n: CanvasSpec) { val p = ed.project.copy(canvas = n); if (live) ed.draft(p) else ed.commit(p) }
    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(6.dp)) { Choice("Colour", v.backdrop == Backdrop.COLOR) { set(false, v.copy(backdrop = Backdrop.COLOR)) }; Choice("Blurred video", v.backdrop == Backdrop.BLUR) { set(false, v.copy(backdrop = Backdrop.BLUR)) } }
    if (v.backdrop == Backdrop.BLUR) Dial("Blur", v.blur, 0f..1f, change = { set(true, v.copy(blur = it)) }) { ed.commit() } else Colors(v.color) { c, live -> set(live, v.copy(color = c)) }
}

// ---- cut silences ----

@Composable fun SilencePanel(ed: Editor) {
    val c = (ed.picked as? Picked.OnMain)?.clip ?: return
    var gap by remember { mutableFloatStateOf(450f) }
    ed.heardTick
    val lv = ed.app.pcm.levels(c.media.uri)?.takeIf { ed.app.pcm.ready(c.media.uri) }
    val keep = remember(c, gap.toInt() / 25, lv != null) { ed.silences(c, gap.toLong() / 25 * 25) }
    val cut = keep?.let { c.outMs - c.inMs - it.sumOf { r -> r.last - r.first } } ?: 0
    PanelFrame("Cut silences", ed, scrub = false) {
        Scrolling {
            if (!c.media.sound) Note("This clip has no sound.") else if (lv == null || keep == null) Note("Listening to the clip.") else {
                Canvas(Modifier.fillMaxWidth().padding(16.dp, 8.dp).height(64.dp).clip(Corner).background(C.Raised)) {
                    val n = (size.width / 3.dp.toPx()).toInt(); val span = (c.outMs - c.inMs).toFloat()
                    for (i in 0 until n) {
                        val t0 = c.inMs + span * i / n; val t1 = c.inMs + span * (i + 1) / n
                        var top = 0; for (k in (t0 / 10).toInt()..(t1 / 10).toInt()) if (k in lv.indices) top = maxOf(top, lv[k].toInt() and 255)
                        val on = keep.any { t0 >= it.first - 5 && t0 <= it.last }; val h = (top / 255f * size.height * .9f).coerceAtLeast(2f); val x = size.width * (i + .5f) / n
                        if (!on) drawRect(C.Red.copy(alpha = .3f), Offset(size.width * i / n, 0f), Size(size.width / n + 1, size.height))
                        drawLine(if (on) C.Paper else C.Red, Offset(x, (size.height - h) / 2), Offset(x, (size.height + h) / 2), 2.dp.toPx())
                    }
                }
                Dial("Pause over", gap, 150f..1500f, show = { "%.2f s".format(it / 1000) }, change = { gap = it })
                Note(if (cut < 100) "No pauses that long. Lower the number to find shorter ones." else "${keep.size - 1 + (if (keep.first().first > c.inMs + 50) 1 else 0) + (if (keep.last().last < c.outMs - 50) 1 else 0)} pauses, ${seconds(cut)} shorter. The parts in red go.")
                Row(Modifier.padding(16.dp, 6.dp)) { Slab("Cut them", icon = Icons.Split, enabled = cut >= 100) { ed.cutSilences(gap.toLong() / 25 * 25) } }
            }
        }
    }
}

// ---- colour choice, used everywhere ----

private val SWATCHES = longArrayOf(0xFFFFFFFF, 0xFF000000, 0xFFFFCB2E, 0xFFFF7A3D, 0xFFFF4D4D, 0xFFFF5C9E, 0xFFB46BFF, 0xFF6B6BFF, 0xFF3D9BFF, 0xFF39D0FF, 0xFF2EE6B0, 0xFF5CDB4A, 0xFFB8E834, 0xFFF6E7C8, 0xFFB98A5A, 0xFF7D7D7D).map { it.toInt() }

@Composable fun Colors(now: Int?, modifier: Modifier = Modifier, none: String? = null, clear: () -> Unit = {}, pick: (Int, Boolean) -> Unit) {
    var mix by remember { mutableStateOf(false) }
    Column(modifier) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 5.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
            if (none != null) Choice(none, now == null, height = 34.dp) { mix = false; clear() }
            Box(Modifier.size(34.dp).tap(label = "Mix a colour", onTap = { mix = !mix }).clip(Corner).background(if (mix) C.Paper else C.Raised).semantics { contentDescription = "Mix a colour" }, Alignment.Center) { Ico(Icons.Palette, tint = if (mix) C.Black else C.Paper, size = 21.dp) }
            for (c in SWATCHES) Box(Modifier.size(34.dp).tap(label = "Use this colour", onTap = { pick(c, false) }).clip(Corner).background(Color(c)).border(if (now == c) 3.dp else 1.dp, if (now == c) C.Wax else C.Line, Corner))
        }
        if (mix) {
            val hsv = remember(mix) { FloatArray(3).also { android.graphics.Color.colorToHSV(now ?: -1, it) } }
            var tick by remember { mutableIntStateOf(0) }
            fun put(i: Int, v: Float, live: Boolean) { hsv[i] = v; tick++; pick(android.graphics.Color.HSVToColor(hsv), live) }
            tick
            Spectrum(hsv[0] / 360, (0..12).map { Color.hsv(it * 30f % 360, 1f, 1f) }, { put(0, it * 359.9f, true) }) { put(0, hsv[0], false) }
            Spectrum(hsv[1], listOf(Color.hsv(hsv[0].coerceIn(0f, 359.9f), 0f, hsv[2].coerceAtLeast(.3f)), Color.hsv(hsv[0].coerceIn(0f, 359.9f), 1f, hsv[2].coerceAtLeast(.3f))), { put(1, it, true) }) { put(1, hsv[1], false) }
            Spectrum(hsv[2], listOf(Color.Black, Color.hsv(hsv[0].coerceIn(0f, 359.9f), hsv[1], 1f)), { put(2, it, true) }) { put(2, hsv[2], false) }
        }
    }
}

@Composable private fun Spectrum(v: Float, colors: List<Color>, change: (Float) -> Unit, done: () -> Unit) {
    val cb by rememberUpdatedState(change); val end by rememberUpdatedState(done)
    Canvas(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).height(28.dp).pointerInput(Unit) {
        awaitEachGesture { val d = awaitFirstDown(); d.consume(); cb((d.position.x / size.width).coerceIn(0f, 1f)); while (true) { val c = awaitPointerEvent().changes.first(); if (!c.pressed) break; c.consume(); cb((c.position.x / size.width).coerceIn(0f, 1f)) }; end() }
    }) {
        drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(colors), Offset(0f, 5.dp.toPx()), Size(size.width, size.height - 10.dp.toPx()))
        val x = (v * size.width).coerceIn(4.dp.toPx(), size.width - 4.dp.toPx())
        drawRect(C.Black, Offset(x - 5.dp.toPx(), 0f), Size(10.dp.toPx(), size.height)); drawRect(C.Paper, Offset(x - 3.dp.toPx(), 2.dp.toPx()), Size(6.dp.toPx(), size.height - 4.dp.toPx()))
    }
}
