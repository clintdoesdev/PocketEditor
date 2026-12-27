package dev.clintdoes.pocketeditor.ui

import android.content.Context
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.tween
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.clintdoes.pocketeditor.core.AudioClip
import dev.clintdoes.pocketeditor.core.AudioKind
import dev.clintdoes.pocketeditor.core.Clip
import dev.clintdoes.pocketeditor.core.Edge
import dev.clintdoes.pocketeditor.core.Edits
import dev.clintdoes.pocketeditor.core.Filters
import dev.clintdoes.pocketeditor.core.Layer
import dev.clintdoes.pocketeditor.core.LevelMeter
import dev.clintdoes.pocketeditor.core.LookLayer
import dev.clintdoes.pocketeditor.core.MediaKind
import dev.clintdoes.pocketeditor.core.Overlay
import dev.clintdoes.pocketeditor.core.Project
import dev.clintdoes.pocketeditor.core.ShapeLayer
import dev.clintdoes.pocketeditor.core.TextLayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** The view's own state: zoom, scroll and whatever a finger is doing right now. The project itself lives in [Editor]. */
class TimelineState(private val density: Density) {
    /** Pixels per millisecond. */
    var zoom by mutableFloatStateOf(with(density) { 62.dp.toPx() } / 1000)
    var down by mutableFloatStateOf(0f)
    /** Extra time offset while an edge is being dragged, so the rest of the picture holds still under the finger. */
    var shift by mutableDoubleStateOf(0.0)
    var guide by mutableStateOf<Long?>(null)
    var carry by mutableStateOf<Carry?>(null)
    var order by mutableStateOf<Order?>(null)
    var trimming by mutableStateOf<String?>(null)
    var fling: Job? = null
}

/** A layer, sound or caption that has been picked up. */
class Carry(val id: String, val at: Long, val lane: Int, val len: Long)
/** Main clips shrink to equal squares while one is being moved between the others. */
class Order(val id: String, val from: Int, val to: Int, val x: Float, val base: Float)

private sealed interface Hit {
    data class Grip(val id: String, val edge: Edge) : Hit
    data class Item(val id: String) : Hit
    data class Join(val i: Int) : Hit
    data object AddSound : Hit
    data object Nothing : Hit
}

private class Sizes(d: Density) {
    val ruler = with(d) { 24.dp.toPx() }; val gap = with(d) { 4.dp.toPx() }
    val caption = with(d) { 24.dp.toPx() }; val layer = with(d) { 28.dp.toPx() }; val main = with(d) { 54.dp.toPx() }; val sound = with(d) { 34.dp.toPx() }
    val grip = with(d) { 16.dp.toPx() }; val dp = with(d) { 1.dp.toPx() }
}

/** Where every row sits, top to bottom: captions, layers from front to back, the main track, sounds. */
private class Rows(p: Project, private val s: Sizes, height: Float, scroll: Float) {
    val lanes = (p.layers.maxOfOrNull { it.lane } ?: -1) + 1
    val sounds = (p.audio.maxOfOrNull { it.lane } ?: -1) + 1
    private val captions = if (p.captions.isEmpty()) 0f else s.caption + s.gap
    val content = captions + lanes * (s.layer + s.gap) + s.main + s.gap + max(1, sounds) * (s.sound + s.gap)
    private val room = height - s.ruler
    val over = max(0f, content - room + s.gap)
    private val top = s.ruler + s.gap + (if (content < room) (room - content) * .42f else -scroll.coerceIn(0f, over))
    val captionY = top
    fun layerY(lane: Int) = top + captions + (lanes - 1 - lane) * (s.layer + s.gap)
    val mainY = top + captions + lanes * (s.layer + s.gap)
    fun soundY(lane: Int) = mainY + s.main + s.gap + lane * (s.sound + s.gap)
    fun laneAt(y: Float): Int = if (y > mainY) 0 else ((mainY - y) / (s.layer + s.gap)).toInt().coerceIn(0, lanes)
    fun soundLaneAt(y: Float): Int = ((y - mainY - s.main - s.gap) / (s.sound + s.gap)).toInt().coerceIn(0, sounds)
}

/** Paint kept between frames, so scrolling makes no garbage. */
private class Brushes(private val ctx: Context, d: Density) {
    private fun face(w: Int, wd: Int) = Typeface.Builder(ctx.assets, "fonts/MonaSans.ttf").setFontVariationSettings("'wght' $w, 'wdth' $wd").build()
    val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face(620, 88); textSize = with(d) { 12.dp.toPx() }; color = android.graphics.Color.BLACK }
    val ruler = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face(560, 90); textSize = with(d) { 11.dp.toPx() }; color = C.Dim.toArgb(); textAlign = Paint.Align.CENTER; fontFeatureSettings = "'tnum'" }
    val picture = Paint(Paint.FILTER_BITMAP_FLAG)
    val bars = Paint().apply { strokeWidth = with(d) { 2.dp.toPx() }; strokeCap = Paint.Cap.BUTT }
    var lines = FloatArray(2048)
    val src = Rect(); val dst = RectF()
}

fun Layer.label(lib: (String) -> String?): String = when (this) {
    is TextLayer -> text.replace('\n', ' ').ifBlank { "Text" }
    is ShapeLayer -> kind.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
    is LookLayer -> (look.fx.mapNotNull { lib(it.id) } + listOfNotNull(look.filter?.let { Filters[it]?.name ?: "LUT" }) + (if (look.adjust.let { it != dev.clintdoes.pocketeditor.core.Adjust.NONE }) listOf("Adjust") else emptyList())).joinToString(", ").ifEmpty { "Effect" }
    is Overlay -> if (clip.media.kind == MediaKind.PHOTO) "Photo" else "Video"
}

fun Layer.tint(): Color = when (this) { is TextLayer -> C.Text; is ShapeLayer -> C.Shape; is LookLayer -> C.Look; is Overlay -> C.Overlay }
fun AudioClip.tint(): Color = if (kind == AudioKind.VOICE) C.Voice else if (kind == AudioKind.EFFECT) C.Look else C.Music

@Composable fun Timeline(ed: Editor, st: TimelineState, modifier: Modifier = Modifier, addClip: () -> Unit) = BoxWithConstraints(modifier.fillMaxWidth().background(C.Bench).clipToBounds()) {
    val density = LocalDensity.current
    val ctx = LocalContext.current
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val s = remember(density) { Sizes(density) }
    val b = remember(density) { Brushes(ctx, density) }
    val width = constraints.maxWidth.toFloat()
    val height = constraints.maxHeight.toFloat()

    // Bring the selected item into view when its row is scrolled out of sight, or the main track when nothing is selected.
    LaunchedEffect(ed.sel, height, ed.project.layers.size, ed.project.audio.size) {
        if (st.carry != null || st.trimming != null) return@LaunchedEffect
        val rows = Rows(ed.project, s, height, st.down)
        val (y, h) = ed.sel?.let { spot(ed.project, it, rows, s) }?.let { it.y to it.h } ?: (rows.mainY to s.main)
        val top = s.ruler + s.gap; val low = height - s.gap
        val by = if (y + h > low) y + h - low else if (y < top) y - top else return@LaunchedEffect
        val from = st.down.coerceIn(0f, rows.over)
        animate(from, (from + by).coerceIn(0f, rows.over), animationSpec = tween(180)) { v, _ -> st.down = v }
    }

    Canvas(Modifier.fillMaxSize()
        .semantics {
            contentDescription = "Timeline"
            stateDescription = "${clock(ed.now)} of ${clock(ed.project.totalMs)}"
            customActions = listOf(
                CustomAccessibilityAction("Previous cut") { cutBefore(ed)?.let { ed.scrub(it.toDouble(), false) }; true },
                CustomAccessibilityAction("Next cut") { cutAfter(ed)?.let { ed.scrub(it.toDouble(), false) }; true },
                CustomAccessibilityAction("Select the clip here") { ed.pick(ed.project.main.getOrNull(ed.project.mainAt(ed.now))?.id); true })
        }
        .pointerInput(width, height) { Fingers(ed, st, s, haptics, scope, width, height, density).run { awaitEachGesture { touch() } } }) {
        ed.app.thumbs.version
        ed.heardTick
        paint(ed, st, s, b)
    }

    // Adding is the most common thing to do here, so it stays in reach however far the timeline is scrolled.
    Box(Modifier.align(Alignment.TopEnd).offset { IntOffset(-(10 * s.dp).roundToInt(), (Rows(ed.project, s, height, st.down).mainY + (s.main - 44 * s.dp) / 2).roundToInt()) }
        .size(44.dp).tap(label = "Add videos or photos", onTap = addClip).clip(Corner).background(C.Paper).semantics { contentDescription = "Add videos or photos" }, Alignment.Center) { Ico(Icons.Add, tint = C.Black, size = 28.dp) }
}

fun cutBefore(ed: Editor): Long? = cuts(ed).lastOrNull { it < ed.now - 60 }
fun cutAfter(ed: Editor): Long? = cuts(ed).firstOrNull { it > ed.now + 60 }
private fun cuts(ed: Editor) = ed.project.run { main.indices.map { startOf(it) } + totalMs }

// ---- painting ----

private fun DrawScope.paint(ed: Editor, st: TimelineState, s: Sizes, b: Brushes) {
    val p = ed.project
    val rows = Rows(p, s, size.height, st.down)
    val at = ed.atMs - st.shift
    val z = st.zoom
    fun x(t: Double) = (size.width / 2 + (t - at) * z).toFloat()
    fun x(t: Long) = x(t.toDouble())
    val c = drawContext.canvas.nativeCanvas
    val order = st.order

    val out = with(st) { carry }
    // Sounds.
    for (a in p.audio) if (a.id != out?.id) sound(ed, a, x(a.atMs), x(a.endMs), rows.soundY(a.lane), s, b, z, a.id == ed.sel)
    if (p.audio.isEmpty() && order == null) {
        val y = rows.soundY(0); val x0 = max(0f, x(0L)); val x1 = max(x0 + 150 * s.dp, min(size.width, x(p.totalMs)))
        drawRect(C.Raised, Offset(x0, y), Size(x1 - x0, s.sound))
        b.label.color = C.Dim.toArgb(); c.drawText("Add sound", x0 + 12 * s.dp, y + s.sound / 2 + 4 * s.dp, b.label); b.label.color = android.graphics.Color.BLACK
    }

    // The main track.
    if (order != null) reorder(ed, p, order, rows.mainY, s, b) else {
        for (i in p.main.indices) {
            val clip = p.main[i]; val start = p.startOf(i)
            val x0 = x(start + (if (i > 0) p.lapAfter(i - 1) / 2 else 0)); val x1 = x(start + clip.lenMs - p.lapAfter(i) / 2)
            if (x1 < 0 || x0 > size.width) continue
            film(ed, clip, x(start), x0 + (if (i > 0) s.dp else 0f), x1 - (if (i < p.main.lastIndex) s.dp else 0f), rows.mainY, s, b, z)
        }
    }

    // Layers, back to front, and captions on top.
    for (l in p.layers) if (l.id != out?.id) layer(ed, l, x(l.atMs), x(l.endMs), rows.layerY(l.lane), s, b, z)
    for (k in p.captions) {
        val x0 = x(k.atMs); val x1 = x(k.endMs); if (x1 < 0 || x0 > size.width) continue
        val y = rows.captionY
        drawRect(C.Caption, Offset(x0, y), Size(max(2 * s.dp, x1 - x0 - s.dp), s.caption))
        words(k.text, x0, x1, y, s.caption, s, b)
        if (k.id == ed.sel) drawRect(C.Wax, Offset(x0, y), Size(x1 - x0, s.caption), style = Stroke(2.5f * s.dp))
    }

    // Joins between clips.
    if (order == null && st.trimming == null) for (i in 0 until p.main.lastIndex) {
        val j = x(p.startOf(i + 1) + p.lapAfter(i) / 2)
        if (j < -20 * s.dp || j > size.width + 20 * s.dp || p.main[i].lenMs * z < 26 * s.dp || p.main[i + 1].lenMs * z < 26 * s.dp) continue
        // The grips of a selected clip sit right here.
        if (p.main[i].id == ed.sel || p.main[i + 1].id == ed.sel) continue
        val t = p.main[i].transition; val r = 10 * s.dp; val y = rows.mainY + s.main / 2; val on = ed.join == i
        drawRect(C.Black, Offset(j - r - 1.5f * s.dp, y - r - 1.5f * s.dp), Size(r * 2 + 3 * s.dp, r * 2 + 3 * s.dp))
        drawRect(if (t != null || on) C.Wax else C.Paper, Offset(j - r, y - r), Size(r * 2, r * 2))
        // The splice: two ends of tape cut on the slant.
        drawLine(C.Black, Offset(j - r * .55f, y + r * .55f), Offset(j + r * .55f, y - r * .55f), 2.2f * s.dp)
        if (t != null) { drawPath(Path().apply { moveTo(j - r, y - r); lineTo(j + r * .4f, y - r); lineTo(j - r, y + r * .4f); close() }, C.Black.copy(alpha = .28f)) }
    }

    // The selected item's frame and grips.
    val sel = ed.sel
    if (order == null && sel != null && out == null) spot(p, sel, rows, s)?.let { (a, e, y, h) ->
        val x0 = x(a); val x1 = x(e); val w = 2.5f * s.dp
        if (x1 > -40 * s.dp && x0 < size.width + 40 * s.dp) {
            drawRect(C.Wax, Offset(x0 - w / 2, y - w / 2), Size(x1 - x0 + w, h + w), style = Stroke(w))
            if (!locked(p, sel) && p.captions.none { it.id == sel }) for ((gx, left) in listOf(x0 - s.grip to true, x1 to false)) {
                drawRect(C.Wax, Offset(gx, y - w), Size(s.grip, h + w * 2))
                drawRect(C.Black, Offset(gx + s.grip / 2 - s.dp + (if (left) s.dp else -s.dp), y + h * .28f), Size(2 * s.dp, h * .44f))
            }
        }
        // Keyframes.
        val q = p.clip(sel)
        // Counted from where the clip really begins. Its frame starts later when it follows a transition.
        val first = p.startOf(sel).takeIf { it >= 0 }?.toDouble() ?: a
        val keys = q?.keys?.map { first + q.time.localAt(it.t.toDouble()) } ?: when (val l = p.layer(sel)) { is TextLayer -> l.keys.map { a + it.t.toDouble() }; is ShapeLayer -> l.keys.map { a + it.t.toDouble() }; else -> emptyList() }
        for (t in keys) if (t >= a - 1 && t <= e + 1) { val kx = x(t); val on = abs(t - ed.atMs) <= 60; val r = 6 * s.dp; val ky = y + h / 2
            val d = Path().apply { moveTo(kx, ky - r); lineTo(kx + r, ky); lineTo(kx, ky + r); lineTo(kx - r, ky); close() }
            drawPath(d, if (on) C.Wax else C.Paper); drawPath(d, C.Black, style = Stroke(1.5f * s.dp)) }
    }

    // Whatever is being carried floats above the rest.
    if (out != null) {
        val x0 = x(out.at); val x1 = x(out.at + out.len)
        p.layer(out.id)?.let { val y = if (out.lane >= rows.lanes) rows.layerY(rows.lanes - 1) - s.layer * .7f else rows.layerY(out.lane); layer(ed, it, x0, x1, y, s, b, z); drawRect(C.Paper, Offset(x0, y), Size(x1 - x0, s.layer), style = Stroke(2 * s.dp)) }
        p.sound(out.id)?.let { val y = rows.soundY(out.lane); sound(ed, it, x0, x1, y, s, b, z, true); drawRect(C.Paper, Offset(x0, y), Size(x1 - x0, s.sound), style = Stroke(2 * s.dp)) }
        p.captions.find { it.id == out.id }?.let { drawRect(C.Caption, Offset(x0, rows.captionY), Size(x1 - x0, s.caption)); words(it.text, x0, x1, rows.captionY, s.caption, s, b); drawRect(C.Paper, Offset(x0, rows.captionY), Size(x1 - x0, s.caption), style = Stroke(2 * s.dp)) }
    }

    ruler(p, at, z, s, b)
    st.guide?.let { g -> val gx = x(g); drawLine(C.Wax, Offset(gx, s.ruler), Offset(gx, size.height), 1.5f * s.dp, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4 * s.dp, 4 * s.dp))) }

    // The playhead.
    if (order == null) {
        val m = size.width / 2
        drawRect(C.Black.copy(alpha = .55f), Offset(m - 2 * s.dp, s.ruler * .5f), Size(4 * s.dp, size.height))
        drawRect(C.Paper, Offset(m - s.dp, s.ruler * .5f), Size(2 * s.dp, size.height))
        drawPath(Path().apply { val r = 5.5f * s.dp; val y = s.ruler * .3f; moveTo(m - r, y); lineTo(m + r, y); lineTo(m + r, y + r); lineTo(m, y + r * 2.1f); lineTo(m - r, y + r); close() }, C.Paper)
    }
}

private fun DrawScope.ruler(p: Project, at: Double, z: Float, s: Sizes, b: Brushes) {
    drawRect(C.Bench, Offset.Zero, Size(size.width, s.ruler))
    val steps = longArrayOf(100, 200, 500, 1000, 2000, 5000, 10_000, 15_000, 30_000, 60_000, 120_000, 300_000, 600_000)
    val step = steps.firstOrNull { it * z >= 58 * s.dp } ?: 1_200_000
    val from = max(0L, ((at - size.width / 2 / z) / step).toLong() * step)
    val to = min(p.totalMs + step, (at + size.width / 2 / z).toLong() + step)
    val c = drawContext.canvas.nativeCanvas
    var t = from
    while (t <= to) {
        val x = (size.width / 2 + (t - at) * z).toFloat()
        val away = (abs(x - size.width / 2) / (30 * s.dp)).coerceIn(0f, 1f)
        b.ruler.alpha = (255 * away * away).toInt()
        c.drawText(if (step < 1000) clock(t) else clock(t, false), x, s.ruler * .62f, b.ruler)
        for (k in 1..3) drawCircle(C.Line, 1.2f * s.dp, Offset(x + step * z * k / 4, s.ruler * .46f))
        t += step
    }
}

private fun DrawScope.words(t: String, x0: Float, x1: Float, y: Float, h: Float, s: Sizes, b: Brushes) {
    val from = max(x0, 0f) + 7 * s.dp; val room = x1 - from - 4 * s.dp
    if (room < 12 * s.dp) return
    val c = drawContext.canvas.nativeCanvas
    val n = b.label.breakText(t, true, room, null)
    c.drawText(if (n < t.length) t.take(max(1, n - 1)).trimEnd() + "…" else t, from, y + h / 2 + 4.2f * s.dp, b.label)
}

private fun DrawScope.film(ed: Editor, clip: Clip, start: Float, x0: Float, x1: Float, y: Float, s: Sizes, b: Brushes, z: Float) {
    val c = drawContext.canvas.nativeCanvas
    c.save(); c.clipRect(x0, y, x1, y + s.main)
    drawRect(C.Raised, Offset(x0, y), Size(x1 - x0, s.main))
    val tile = 46 * s.dp
    val tileMs = tile / z
    // Count tiles from the start of the file, so they stay put while an edge is trimmed.
    val lead = if (clip.time.steady && clip.media.kind == MediaKind.VIDEO) clip.inMs / clip.speed else 0f
    var k = ((max(0f, x0) - start) / z + lead).div(tileMs).toInt() - 1
    val step = longArrayOf(125, 250, 500, 1000, 2000, 4000, 8000, 16_000, 32_000, 64_000).last { it <= max(125f, tileMs * clip.speed) }
    while (true) {
        val local = k * tileMs - lead
        val tx = start + local * z
        if (tx > min(x1, size.width)) break
        if (tx + tile >= x0) {
            val src = clip.time.srcAt((local + tileMs * .3).coerceIn(0.0, clip.lenMs.toDouble()))
            ed.app.thumbs.get(clip.media, src.toLong(), step)?.let { bmp ->
                val r = tile / s.main; val w = bmp.width; val h = bmp.height
                if (w.toFloat() / h > r) { val cw = (h * r).toInt(); b.src.set((w - cw) / 2, 0, (w + cw) / 2, h) } else { val ch = (w / r).toInt(); b.src.set(0, (h - ch) * 2 / 5, w, (h - ch) * 2 / 5 + ch) }
                b.dst.set(tx, y, tx + tile + 1, y + s.main)
                c.drawBitmap(bmp, b.src, b.dst, b.picture)
            }
        }
        k++
    }
    // Speech is easier to cut when it can be seen.
    if (clip.media.sound && clip.sound.volume > 0) ed.app.pcm.levels(clip.media.uri)?.let { lv ->
        val h = 15 * s.dp
        drawRect(Color.Black.copy(alpha = .5f), Offset(x0, y + s.main - h), Size(x1 - x0, h))
        wave(lv, x0, x1, y + s.main - s.dp, h - 2 * s.dp, C.Paper.copy(alpha = .85f), clip.sound.volume, s, b) { px -> clip.time.srcAt(((px - start) / z).toDouble()) }
    }
    val tags = listOfNotNull(
        if (clip.curve.isNotEmpty()) "Curve" else if (clip.speed != 1f) "${(clip.speed * 100).roundToInt() / 100f}x".replace(".0x", "x") else null,
        if (clip.media.sound && clip.sound.volume == 0f) "Muted" else null, if (clip.origin != null) "Reversed" else null)
    if (tags.isNotEmpty() || ed.sel == clip.id) {
        val t = (if (ed.sel == clip.id) listOf(length(clip.lenMs)) + tags else tags).joinToString("  "); val w = b.label.measureText(t); val from = max(x0, 0f)
        if (x1 - from > w + 14 * s.dp) { drawRect(Color.Black.copy(alpha = .72f), Offset(from, y), Size(w + 12 * s.dp, 18 * s.dp)); b.label.color = android.graphics.Color.WHITE; c.drawText(t, from + 6 * s.dp, y + 13.2f * s.dp, b.label); b.label.color = android.graphics.Color.BLACK }
    }
    c.restore()
}

private fun length(ms: Long) = if (ms < 60_000) "%.1fs".format(ms / 1000f) else clock(ms)

/** Bars from the bottom up. [src] turns an x position into a place in the file. */
private inline fun DrawScope.wave(lv: ByteArray, x0: Float, x1: Float, base: Float, h: Float, color: Color, gain: Float, s: Sizes, b: Brushes, src: (Float) -> Double) {
    val step = 3 * s.dp
    var x = max(x0, 0f).let { a -> x0 + ((a - x0) / step).toInt() * step }
    val end = min(x1, size.width)
    var n = 0
    if (b.lines.size < ((end - x) / step + 2) * 4) b.lines = FloatArray((((end - x) / step + 2) * 4).toInt() + 16)
    var a = (src(x) / LevelMeter.HOP_MS).toInt()
    while (x < end) {
        val e = (src(x + step) / LevelMeter.HOP_MS).toInt().coerceAtLeast(a + 1)
        var top = 0
        for (i in a until min(e, a + 400)) if (i in lv.indices) top = max(top, lv[i].toInt() and 255)
        val v = (top / 255f * gain).coerceAtMost(1f)
        b.lines[n] = x + step / 2; b.lines[n + 1] = base; b.lines[n + 2] = x + step / 2; b.lines[n + 3] = base - max(s.dp, v * h); n += 4
        a = e; x += step
    }
    b.bars.color = color.toArgb()
    drawContext.canvas.nativeCanvas.drawLines(b.lines, 0, n, b.bars)
}

private fun DrawScope.sound(ed: Editor, a: AudioClip, x0: Float, x1: Float, y: Float, s: Sizes, b: Brushes, z: Float, sel: Boolean) {
    if (x1 < 0 || x0 > size.width) return
    val c = drawContext.canvas.nativeCanvas
    c.save(); c.clipRect(x0, y, max(x0 + 2 * s.dp, x1 - s.dp), y + s.sound)
    drawRect(a.tint().let { if (a.locked) it.copy(alpha = .5f) else it }, Offset(x0, y), Size(x1 - x0, s.sound))
    ed.app.pcm.levels(a.uri)?.let { lv -> wave(lv, x0, x1, y + s.sound, s.sound * .78f, Color.Black.copy(alpha = .42f), a.sound.volume.coerceIn(.15f, 1.4f), s, b) { px -> a.inMs + ((px - x0) / z * a.speed).toDouble() } }
    // Fades look like what they do.
    if (a.sound.fadeInMs > 0) drawPath(Path().apply { moveTo(x0, y); lineTo(x0 + a.sound.fadeInMs * z, y); lineTo(x0, y + s.sound); close() }, C.Bench.copy(alpha = .75f))
    if (a.sound.fadeOutMs > 0) drawPath(Path().apply { moveTo(x1, y); lineTo(x1 - a.sound.fadeOutMs * z, y); lineTo(x1, y + s.sound); close() }, C.Bench.copy(alpha = .75f))
    words(a.name, x0, x1, y - 6 * s.dp, s.sound, s, b)
    for (t in a.beats) if (t in a.inMs..a.outMs) { val bx = x0 + (t - a.inMs) / a.speed * z; if (bx in 0f..size.width) drawCircle(C.Black, 2.4f * s.dp, Offset(bx, y + s.sound - 4 * s.dp)) }
    ed.app.pcm.making(a.uri, a.sound)?.let { q -> drawRect(C.Black.copy(alpha = .35f), Offset(x0 + (x1 - x0) * q, y), Size((x1 - x0) * (1 - q), s.sound)) }
    c.restore()
}

private fun DrawScope.layer(ed: Editor, l: Layer, x0: Float, x1: Float, y: Float, s: Sizes, b: Brushes, z: Float) {
    if (x1 < 0 || x0 > size.width) return
    val tint = l.tint()
    drawRect(if (l.locked) tint.copy(alpha = .5f) else tint, Offset(x0, y), Size(max(2 * s.dp, x1 - x0 - s.dp), s.layer))
    var from = x0
    if (l is Overlay) {
        val c = drawContext.canvas.nativeCanvas
        ed.app.thumbs.get(l.clip.media, l.clip.inMs, 1000)?.let { bmp ->
            val e = min(bmp.width, bmp.height); b.src.set((bmp.width - e) / 2, (bmp.height - e) / 2, (bmp.width + e) / 2, (bmp.height + e) / 2)
            c.save(); c.clipRect(x0, y, max(x0, x1 - s.dp), y + s.layer); val q = 2 * s.dp; b.dst.set(x0 + q, y + q, x0 + s.layer - q, y + s.layer - q); c.drawBitmap(bmp, b.src, b.dst, b.picture); c.restore()
        }
        from += s.layer
        if (l.clip.media.sound && l.clip.sound.volume > 0) ed.app.pcm.levels(l.clip.media.uri)?.let { lv -> wave(lv, from, x1 - s.dp, y + s.layer, s.layer * .5f, Color.Black.copy(alpha = .3f), 1f, s, b) { px -> l.clip.time.srcAt(((px - x0) / z).toDouble()) } }
    }
    words((if (l.locked) "Locked: " else "") + l.label { ed.app.library.fx(it)?.name }, from, x1, y, s.layer, s, b)
}

private fun DrawScope.reorder(ed: Editor, p: Project, o: Order, y: Float, s: Sizes, b: Brushes) {
    val side = s.main
    val rest = p.main.filter { it.id != o.id }
    fun square(c: Clip, x: Float, up: Float) {
        val canvas = drawContext.canvas.nativeCanvas
        val e = 2 * s.dp
        drawRect(C.Raised, Offset(x + e, y - up), Size(side - e * 2, side))
        ed.app.thumbs.get(c.media, c.inMs + (c.outMs - c.inMs) / 4, 1000)?.let { bmp -> val m = min(bmp.width, bmp.height); b.src.set((bmp.width - m) / 2, (bmp.height - m) / 2, (bmp.width + m) / 2, (bmp.height + m) / 2); b.dst.set(x + e, y - up, x + side - e, y - up + side); canvas.drawBitmap(bmp, b.src, b.dst, b.picture) }
    }
    rest.forEachIndexed { i, c -> square(c, o.base + (if (i >= o.to) i + 1 else i) * side, 0f) }
    drawRect(C.Wax, Offset(o.base + o.to * side + 2 * s.dp, y), Size(side - 4 * s.dp, side), style = Stroke(2 * s.dp, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5 * s.dp, 4 * s.dp))))
    p.clip(o.id)?.let { square(it, o.x - side / 2, 12 * s.dp); drawRect(C.Paper, Offset(o.x - side / 2 + 2 * s.dp, y - 12 * s.dp), Size(side - 4 * s.dp, side), style = Stroke(2 * s.dp)) }
}

// ---- geometry shared by painting and touching ----

private data class Spot(val from: Double, val to: Double, val y: Float, val h: Float)
private fun locked(p: Project, id: String) = p.layer(id)?.locked ?: p.sound(id)?.locked ?: false

private fun spot(p: Project, id: String, r: Rows, s: Sizes): Spot? {
    val i = p.main.indexOfFirst { it.id == id }
    if (i >= 0) return Spot(p.startOf(i) + (if (i > 0) p.lapAfter(i - 1) / 2.0 else 0.0), p.startOf(i) + p.main[i].lenMs - p.lapAfter(i) / 2.0, r.mainY, s.main)
    p.layer(id)?.let { return Spot(it.atMs.toDouble(), it.endMs.toDouble(), r.layerY(it.lane), s.layer) }
    p.sound(id)?.let { return Spot(it.atMs.toDouble(), it.endMs.toDouble(), r.soundY(it.lane), s.sound) }
    p.captions.find { it.id == id }?.let { return Spot(it.atMs.toDouble(), it.endMs.toDouble(), r.captionY, s.caption) }
    return null
}

// ---- touching ----

private class Fingers(val ed: Editor, val st: TimelineState, val s: Sizes, val haptics: Haptics, val scope: CoroutineScope, val w: Float, val h: Float, val density: Density) {
    private val speed = VelocityTracker()
    private fun rows() = Rows(ed.project, s, h, st.down)
    private fun x(t: Double) = (w / 2 + (t - ed.atMs + st.shift) * st.zoom).toFloat()

    private fun hit(o: Offset): Hit {
        val p = ed.project; val r = rows()
        ed.sel?.let { id -> if (!locked(p, id) && p.captions.none { it.id == id }) spot(p, id, r, s)?.let { q ->
            if (o.y in q.y - 7 * s.dp..q.y + q.h + 7 * s.dp) {
                val a = x(q.from); val e = x(q.to); val near = min(8 * s.dp, (e - a) / 4)
                if (o.x in a - 30 * s.dp..a + near) return Hit.Grip(id, Edge.START)
                if (o.x in e - near..e + 30 * s.dp) return Hit.Grip(id, Edge.END)
            }
        } }
        if (o.y in r.mainY - 2 * s.dp..r.mainY + s.main + 2 * s.dp) {
            for (i in 0 until p.main.lastIndex) if (abs(x(p.startOf(i + 1) + p.lapAfter(i) / 2.0) - o.x) < 17 * s.dp && p.main[i].lenMs * st.zoom >= 26 * s.dp && p.main[i + 1].lenMs * st.zoom >= 26 * s.dp) return Hit.Join(i)
            for (i in p.main.indices.reversed()) if (o.x >= x(p.startOf(i).toDouble()) && o.x <= x(p.startOf(i) + p.main[i].lenMs.toDouble())) return Hit.Item(p.main[i].id)
        }
        fun over(id: String): Boolean = spot(p, id, r, s)!!.let { q -> val a = x(q.from); val e = x(q.to); val more = max(0f, (24 * s.dp - (e - a)) / 2); o.y in q.y - 2 * s.dp..q.y + q.h + 2 * s.dp && o.x in a - more..e + more }
        p.captions.find { over(it.id) }?.let { return Hit.Item(it.id) }
        p.layers.find { over(it.id) }?.let { return Hit.Item(it.id) }
        p.audio.find { over(it.id) }?.let { return Hit.Item(it.id) }
        if (p.audio.isEmpty() && o.y in r.soundY(0)..r.soundY(0) + s.sound && o.x >= x(0.0)) return Hit.AddSound
        return Hit.Nothing
    }

    suspend fun AwaitPointerEventScope.touch() {
        val first = awaitFirstDown()
        st.fling?.cancel(); st.fling = null
        if (ed.preview.playing) ed.preview.pause()
        val hit = hit(first.position)
        if (hit is Hit.Grip) { trim(first, hit); return }
        speed.resetTracking()
        speed.addPosition(first.uptimeMillis, first.position)
        val slop = viewConfiguration.touchSlop
        var way = ' '
        var last = first
        withTimeoutOrNull(if (hit is Hit.Item) 260 else 100_000) {
            while (way == ' ') {
                val e = awaitPointerEvent()
                if (e.changes.count { it.pressed } > 1) { way = 'z'; break }
                val c = e.changes.find { it.id == first.id } ?: e.changes.first()
                last = c
                if (!c.pressed) { way = 't'; break }
                speed.addPosition(c.uptimeMillis, c.position)
                val d = c.position - first.position
                if (d.getDistance() > slop) way = if (abs(d.y) > abs(d.x) * 1.5f && rows().over > 0) 'y' else 'x'
            }
        }
        when (way) {
            't' -> { tap(hit) }
            'z' -> pinch()
            'y' -> { var y = last.position.y; while (true) { val c = awaitPointerEvent().changes.find { it.id == first.id } ?: break; if (!c.pressed) break; st.down = (st.down - (c.position.y - y)).coerceIn(0f, rows().over); y = c.position.y; c.consume() } }
            'x' -> scroll(first, last)
            else -> { haptics.grab(); val id = (hit as Hit.Item).id; if (ed.project.main.any { it.id == id }) reorder(first, id) else carry(first, id) }
        }
    }

    private fun tap(hit: Hit) {
        when (hit) {
            is Hit.Join -> { haptics.tick(); ed.pickJoin(hit.i) }
            is Hit.Item -> {
                haptics.tick()
                if (ed.sel == hit.id) { ed.pick(null); return }
                ed.pick(hit.id)
                // Bring the item under the playhead, so what is being edited is also what is on screen.
                spot(ed.project, hit.id, rows(), s)?.let { q -> val to = if (ed.atMs < q.from) q.from + min(40.0, (q.to - q.from) / 2) else if (ed.atMs >= q.to) q.to - min(40.0, (q.to - q.from) / 2) else null; if (to != null) glide(to) }
            }
            Hit.AddSound -> { ed.pick(null); ed.panel = Panel.SOUNDS }
            else -> ed.pick(null)
        }
    }

    fun glide(to: Double) { st.fling = scope.launch { val a = Animatable(0f); val from = ed.atMs; a.animateTo(1f, tween(220)) { ed.scrub(from + (to - from) * value, value < 1f) } } }

    private suspend fun AwaitPointerEventScope.scroll(first: PointerInputChange, from: PointerInputChange) {
        var x = from.position.x
        while (true) {
            val e = awaitPointerEvent()
            if (e.changes.count { it.pressed } > 1) { pinch(); return }
            val c = e.changes.find { it.id == first.id } ?: break
            speed.addPosition(c.uptimeMillis, c.position)
            if (!c.pressed) break
            ed.scrub(ed.atMs - (c.position.x - x) / st.zoom, true)
            x = c.position.x; c.consume()
        }
        val v = speed.calculateVelocity().x
        if (abs(v) < 300 * s.dp) { ed.scrub(ed.atMs, false); return }
        st.fling = scope.launch {
            var prev = 0f
            AnimationState(0f, v).animateDecay(splineBasedDecay(this@Fingers.density)) { ed.scrub(ed.atMs - (value - prev) / st.zoom, true); prev = value; if (ed.atMs <= 0.0 || ed.atMs >= ed.project.totalMs) cancelAnimation() }
            ed.scrub(ed.atMs, false)
        }
    }

    private suspend fun AwaitPointerEventScope.pinch() {
        var gap = 0f
        while (true) {
            val c = awaitPointerEvent().changes.filter { it.pressed }
            if (c.size < 2) { if (c.isEmpty()) break; gap = 0f; continue }
            val g = max(20f, hypot(c[0].position.x - c[1].position.x, (c[0].position.y - c[1].position.y) * .4f))
            if (gap > 0) { val least = min(.02f * s.dp, w * .5f / max(1000L, ed.project.totalMs)); st.zoom = (st.zoom * g / gap).coerceIn(least, .6f * s.dp) }
            gap = g; c.forEach { it.consume() }
        }
        ed.scrub(ed.atMs, false)
    }

    /** Speed in pixels per step when a finger waits at the edge of the screen. */
    private fun creep(x: Float): Float { val e = 38 * s.dp; return if (x < e) -((e - x) / e) * 13 * s.dp else if (x > w - e) ((x - w + e) / e) * 13 * s.dp else 0f }

    /** Snap points that can be seen right now, so nothing ever sticks to something off screen. */
    private fun sticky(except: String): List<Long> {
        if (!ed.app.settings.snap) return emptyList()
        val a = ed.atMs - st.shift - w / 2 / st.zoom; val e = a + w / st.zoom
        return (Edits.snapPoints(ed.project, except).toList() + ed.now).filter { it >= a && it <= e }
    }

    private suspend fun AwaitPointerEventScope.trim(first: PointerInputChange, g: Hit.Grip) {
        val p0 = ed.project; val at0 = ed.atMs
        val i = p0.main.indexOfFirst { it.id == g.id }
        val spot = spot(p0, g.id, rows(), s) ?: return
        val edge0 = if (g.edge == Edge.START) spot.from else spot.to
        val len0 = spot.to - spot.from
        val points = if (i >= 0 && g.edge == Edge.START) (if (ed.app.settings.snap) listOf(ed.now) else emptyList()) else sticky(g.id)
        var fx = first.position.x; var auto = 0f; var began = false; var stuck: Long? = null
        haptics.tick()
        while (true) {
            val e = withTimeoutOrNull(16) { awaitPointerEvent() }
            if (e != null) { val c = e.changes.find { it.id == first.id } ?: break; if (!c.pressed) break; fx = c.position.x; c.consume() }
            if (!began) { if (abs(fx - first.position.x) < 3 * s.dp) continue; began = true; st.trimming = g.id }
            val push = creep(fx)
            if (e == null && push == 0f) continue
            auto += push
            var d = ((fx - first.position.x + auto) / st.zoom).toDouble()
            val near = points.minByOrNull { abs(edge0 + d - it) }?.takeIf { abs(edge0 + d - it) * st.zoom < 9 * s.dp }
            if (near != null) d = near - edge0
            if (near != stuck) { stuck = near; if (near != null) haptics.snap() }
            val q = Edits.trim(p0, g.id, g.edge, d.roundToLong())
            val now = spot(q, g.id, rows(), s)!!
            st.guide = near?.takeIf { i < 0 || g.edge == Edge.END }
            st.shift = -auto / st.zoom + if (i >= 0 && g.edge == Edge.START) len0 - (now.to - now.from) else 0.0
            ed.draft(q)
            // Show the exact frame at the edge being moved.
            if (i >= 0) ed.preview.seek(if (g.edge == Edge.START) now.from + 1 else now.to - 20, true)
            else if (p0.layer(g.id) is Overlay) ed.preview.seek(if (g.edge == Edge.START) now.from + 1 else now.to - 20, true)
        }
        st.guide = null; st.trimming = null
        if (began) {
            // What was in the middle of the screen stays there.
            val at = at0 - st.shift
            st.shift = 0.0
            ed.atMs = at.coerceIn(0.0, ed.project.totalMs.toDouble())
            ed.commit()
        }
    }

    private suspend fun AwaitPointerEventScope.carry(first: PointerInputChange, id: String) {
        val p0 = ed.project; val at0 = ed.atMs
        val spot = spot(p0, id, rows(), s) ?: return
        ed.pick(id)
        if (locked(p0, id)) { ed.message = "This item is locked. Unlock it to move it."; return }
        val len = (spot.to - spot.from).roundToLong(); val start = spot.from.roundToLong()
        val lane0 = p0.layer(id)?.lane ?: p0.sound(id)?.lane ?: 0
        val points = sticky(id)
        var pos = first.position; var auto = 0f; var stuck: Long? = null
        st.carry = Carry(id, start, lane0, len)
        while (true) {
            val e = withTimeoutOrNull(16) { awaitPointerEvent() }
            if (e != null) { val c = e.changes.find { it.id == first.id } ?: break; if (!c.pressed) break; pos = c.position; c.consume() }
            val push = creep(pos.x)
            if (e == null && push == 0f) continue
            auto += push
            st.shift = -auto / st.zoom.toDouble()
            var at = start + ((pos.x - first.position.x + auto) / st.zoom).toLong()
            // Either end can stick.
            val near = points.flatMap { listOf(it to at, it to at + len) }.minByOrNull { abs(it.first - it.second) }?.takeIf { abs(it.first - it.second) * st.zoom < 9 * s.dp }
            if (near != null) at += near.first - near.second
            if (near?.first != stuck) { stuck = near?.first; if (stuck != null) haptics.snap() }
            st.guide = stuck
            at = at.coerceAtLeast(0)
            val r = rows()
            val lane = if (abs(pos.y - first.position.y) < 14 * s.dp) lane0 else if (p0.layer(id) != null) r.laneAt(pos.y) else r.soundLaneAt(pos.y)
            st.carry = Carry(id, at, lane, len)
        }
        val c = st.carry!!
        val at = at0 - st.shift
        st.carry = null; st.guide = null; st.shift = 0.0
        ed.atMs = at.coerceIn(0.0, p0.totalMs.toDouble())
        if (c.at != start || c.lane != lane0) {
            ed.commit(if (p0.layer(id) != null) Edits.moveLayer(p0, id, c.at, c.lane) else if (p0.sound(id) != null) Edits.moveAudio(p0, id, c.at, c.lane)
                else p0.copy(captions = p0.captions.map { k -> if (k.id == id) k.copy(words = k.words.map { it.copy(startMs = it.startMs + c.at - start, endMs = it.endMs + c.at - start) }) else k }.sortedBy { it.atMs }))
        } else ed.preview.seek(ed.atMs)
    }

    private suspend fun AwaitPointerEventScope.reorder(first: PointerInputChange, id: String) {
        val p0 = ed.project; val from = p0.main.indexOfFirst { it.id == id }; val n = p0.main.size
        if (n < 2) { ed.pick(id); return }
        val side = s.main
        var x = first.position.x
        var base = x - (from + .5f) * side
        ed.pick(null)
        st.order = Order(id, from, from, x, base)
        while (true) {
            val e = withTimeoutOrNull(16) { awaitPointerEvent() }
            if (e != null) { val c = e.changes.find { it.id == first.id } ?: break; if (!c.pressed) break; x = c.position.x; c.consume() }
            val push = creep(x)
            if (e == null && push == 0f) continue
            base = (base - push).coerceIn(min(base, w * .6f - n * side), max(base, w * .4f))
            val to = ((x - base) / side).toInt().coerceIn(0, n - 1)
            if (to != st.order!!.to) haptics.tick()
            st.order = Order(id, from, to, x, base)
        }
        val to = st.order!!.to
        st.order = null
        val q = Edits.moveMain(p0, id, to)
        ed.atMs = (q.startOf(id) + 1).toDouble()
        ed.commit(q); ed.pick(id); ed.scrub(ed.atMs, false)
    }
}

/** A thin line for moving through the video while a panel is open. */
@Composable fun Scrubber(ed: Editor, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(24.dp).semantics { contentDescription = "Position"; stateDescription = clock(ed.now) }.pointerInput(Unit) {
        awaitEachGesture {
            val d = awaitFirstDown(); ed.preview.pause()
            fun go(x: Float, m: Boolean) = ed.scrub((x / size.width * ed.project.totalMs).toDouble(), m)
            go(d.position.x, true)
            var x = d.position.x
            while (true) { val c = awaitPointerEvent().changes.first(); if (!c.pressed) break; x = c.position.x; go(x, true); c.consume() }
            go(x, false)
        }
    }) {
        val p = ed.project; val total = p.totalMs.coerceAtLeast(1).toFloat(); val y = size.height / 2
        drawRect(C.Line, Offset(0f, y - 1.5.dp.toPx()), Size(size.width, 3.dp.toPx()))
        ed.picked?.let { q -> val (a, e) = when (q) { is Picked.OnMain -> p.startOf(q.index) to p.startOf(q.index) + q.clip.lenMs; is Picked.OnTop -> q.layer.atMs to q.layer.endMs; is Picked.Heard -> q.sound.atMs to q.sound.endMs; is Picked.Said -> q.caption.atMs to q.caption.endMs }
            drawRect(C.Dim, Offset(a / total * size.width, y - 1.5.dp.toPx()), Size((e - a) / total * size.width, 3.dp.toPx())) }
        for (i in 1 until p.main.size) drawRect(C.Black, Offset(p.startOf(i) / total * size.width - .5.dp.toPx(), y - 3.dp.toPx()), Size(1.dp.toPx(), 6.dp.toPx()))
        val x = (ed.atMs / total).toFloat() * size.width
        drawRect(C.Paper, Offset((x - 1.5.dp.toPx()).coerceIn(0f, size.width - 3.dp.toPx()), y - 9.dp.toPx()), Size(3.dp.toPx(), 18.dp.toPx()))
    }
}
