package dev.clintdoes.pocketeditor.ui

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.clintdoes.pocketeditor.core.Caption
import dev.clintdoes.pocketeditor.core.Clip
import dev.clintdoes.pocketeditor.core.Crop
import dev.clintdoes.pocketeditor.core.Mask
import dev.clintdoes.pocketeditor.core.MaskShape
import dev.clintdoes.pocketeditor.core.OverlayView
import dev.clintdoes.pocketeditor.core.Place
import dev.clintdoes.pocketeditor.core.Pose
import dev.clintdoes.pocketeditor.core.Scene
import dev.clintdoes.pocketeditor.core.ShapeView
import dev.clintdoes.pocketeditor.core.TextView
import dev.clintdoes.pocketeditor.core.WordFocus
import dev.clintdoes.pocketeditor.engine.Fit
import dev.clintdoes.pocketeditor.engine.Renderer
import dev.clintdoes.pocketeditor.engine.TypeSetter
import dev.clintdoes.pocketeditor.engine.aspectSize
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Where something sits on the monitor, in pixels. */
private class Placed(val id: String, val cx: Float, val cy: Float, val w: Float, val h: Float, val rot: Float, val air: Float = 0f) {
    fun local(p: Offset): Offset { val a = -rot * PI.toFloat() / 180; val x = p.x - cx; val y = p.y - cy; return Offset(x * cos(a) - y * sin(a), x * sin(a) + y * cos(a)) }
    fun world(p: Offset): Offset { val a = rot * PI.toFloat() / 180; return Offset(cx + p.x * cos(a) - p.y * sin(a), cy + p.x * sin(a) + p.y * cos(a)) }
    fun has(p: Offset, pad: Float): Boolean { val q = local(p); return abs(q.x) <= w / 2 + pad && abs(q.y) <= h / 2 + pad }
}

/** Finds the things in the picture, front to back. */
private class Finder(private val ed: Editor) {
    private val type = TypeSetter(ed.app.fonts)
    private var key: Any? = null
    private var size = 0f to 0f

    private fun measure(text: String, s: dev.clintdoes.pocketeditor.core.TextStyle, short: Float, w: Float): Pair<Float, Float> {
        val k = listOf(text, s, short, w); if (k != key) { size = type.measure(text, s, short, w); key = k }; return size
    }

    fun all(f: Rect): List<Placed> {
        val p = ed.project; val sc = Scene.at(p, ed.atMs); val short = min(f.width, f.height)
        fun at(id: String, w: Float, h: Float, q: Pose, air: Float = 0f) = Placed(id, f.left + q.x * f.width, f.top + q.y * f.height, w * q.scale, h * q.scale, q.rot, air)
        fun clip(c: Clip, q: Pose) = Fit.size(c, f.width, f.height).let { (w, h) -> at(c.id, w, h, q) }
        val out = ArrayList<Placed>()
        sc.caption?.let { out += words(it, f, short) }
        for (v in sc.layers.asReversed()) when (v) {
            is OverlayView -> out += clip(v.view.clip, v.pose)
            is TextView -> out += type.measure(v.layer.text, v.layer.style, short, f.width * Renderer.WRAP).let { (w, h) -> at(v.layer.id, w, h, v.pose, 1f) }
            is ShapeView -> out += type.shapeSize(v.layer.kind, short).let { (w, h) -> at(v.layer.id, w, h, v.pose, .6f) }
            else -> {}
        }
        sc.b?.let { out += clip(it.clip, it.pose) }
        sc.a?.let { out += clip(it.clip, it.pose) }
        return out
    }

    private fun words(c: Caption, f: Rect, short: Float): Placed {
        val s = ed.project.captionStyle
        val t = if (s.focus == WordFocus.ONE_BY_ONE) c.words.maxBy { it.text.length }.text else c.text
        val (w, h) = measure(t, s.text, short, f.width * Renderer.WRAP)
        return Placed(c.id, f.center.x, f.top + s.y * f.height, w, h, 0f, 1f)
    }
}

/** The picture, with handles for moving things about. */
@Composable fun Monitor(ed: Editor, modifier: Modifier = Modifier) = BoxWithConstraints(modifier.background(C.Black).clipToBounds(), Alignment.Center) {
    val density = LocalDensity.current
    val haptics = LocalHaptics.current
    val ratio = ed.shown.canvas.ratio
    val aw = constraints.maxWidth.toFloat(); val ah = constraints.maxHeight.toFloat()
    val room = with(density) { if (ed.cropView != null) 14.dp.toPx() else if (ed.full) 0f else 4.dp.toPx() }
    val w = min(aw - room * 2, (ah - room * 2) * ratio).coerceAtLeast(2f); val h = w / ratio
    val frame = Rect(Offset((aw - w) / 2, (ah - h) / 2), Size(w, h))
    val now by rememberUpdatedState(frame)
    val finder = remember { Finder(ed) }
    var guides by remember { mutableStateOf<Pair<Boolean, Boolean>>(false to false) }
    var touch by remember { mutableStateOf<Offset?>(null) }
    val detail = ed.app.settings.previewDetail

    Box(Modifier.size(with(density) { w.toDp() }, with(density) { h.toDp() })) {
        AndroidView({ c ->
            SurfaceView(c).apply {
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(s: SurfaceHolder) {}
                    override fun surfaceChanged(s: SurfaceHolder, f: Int, w: Int, h: Int) { ed.preview.attach(s.surface, w, h) }
                    override fun surfaceDestroyed(s: SurfaceHolder) = ed.preview.detach()
                })
            }
        }, Modifier.fillMaxSize()) { v ->
            // The surface keeps the preview's own size and the display scales it, so resizing the view costs nothing.
            val (sw, sh) = aspectSize(ratio, detail)
            v.holder.setFixedSize(sw, sh)
            if (ed.preview.detail != detail) { ed.preview.detail = detail; ed.preview.seek(ed.preview.nowMs) }
        }
    }

    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Video" }.pointerInput(Unit) {
        val hands = Hands(ed, finder, haptics, 1.dp.toPx(), { now }, { x, y -> guides = x to y }) { touch = it }
        awaitEachGesture { hands.run { gesture() } }
    }) {
        val f = frame
        // A hairline just outside the picture, or a dark video would have no visible edge.
        if (!ed.full) drawRect(C.Line, f.topLeft - Offset(1f, 1f), Size(f.width + 2f, f.height + 2f), style = Stroke(1f))
        if (ed.cropView == Editor.CropView.WHOLE) { ed.clip?.let { crop(f, it.crop) }; return@Canvas }
        if (ed.cropView == Editor.CropView.RESULT) { for (i in 1..5) { val c = C.Paper.copy(alpha = .4f); drawLine(c, Offset(f.left + f.width * i / 6, f.top), Offset(f.left + f.width * i / 6, f.bottom), 1.dp.toPx()); drawLine(c, Offset(f.left, f.top + f.height * i / 6), Offset(f.right, f.top + f.height * i / 6), 1.dp.toPx()) }; return@Canvas }
        ed.palette?.let { b -> loupe(f, b, touch ?: f.center); return@Canvas }
        if (ed.app.settings.safeZones && !ed.full && ed.project.canvas.ratio < .7f) safe(f)
        if (guides.first) drawLine(C.Wax, Offset(f.center.x, f.top), Offset(f.center.x, f.bottom), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
        if (guides.second) drawLine(C.Wax, Offset(f.left, f.center.y), Offset(f.right, f.center.y), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
        if (ed.preview.playing || ed.sel == null) return@Canvas
        val q = finder.all(f).find { it.id == ed.sel } ?: return@Canvas
        val m = ed.clip?.mask
        if (ed.panel == Panel.MASK && m != null) { mask(q, m); return@Canvas }
        rotate(q.rot, Offset(q.cx, q.cy)) {
            val e = q.air * 7.dp.toPx(); val a = Offset(q.cx - q.w / 2 - e, q.cy - q.h / 2 - e); val z = Size(q.w + e * 2, q.h + e * 2)
            drawRect(C.Black.copy(alpha = .6f), a, z, style = Stroke(3.5.dp.toPx()))
            drawRect(C.Wax, a, z, style = Stroke(1.8.dp.toPx()))
        }
        if (ed.project.layer(q.id)?.locked != true && ed.project.captions.none { it.id == q.id }) grip(corner(q, f, size, 7.dp.toPx()))
    }
    if (ed.importing) Box(Modifier.clip(Corner).background(C.Black).padding(horizontal = 16.dp, vertical = 10.dp)) { Txt("Opening files", LocalType.current.small, color = C.Paper) }
    ed.preview.problem?.let { Box(Modifier.align(Alignment.BottomCenter).padding(10.dp).clip(Corner).background(C.Red).padding(horizontal = 14.dp, vertical = 8.dp)) { Txt(it, LocalType.current.small, color = C.Black) } }
}

/** The turn-and-resize handle stays on the picture even when the item is larger than the frame. */
private fun corner(q: Placed, f: Rect, all: Size, air: Float): Offset {
    val c = Offset(q.w / 2 + q.air * air, q.h / 2 + q.air * air); val m = air * 1.9f
    fun fits(p: Offset) = p.x in max(m, f.left - m)..min(all.width - m, f.right + m) && p.y in max(m, f.top - m)..min(all.height - m, f.bottom + m)
    var k = 1f
    while (k > .2f && !fits(q.world(c * k))) k -= .02f
    return q.world(c * k)
}

private fun DrawScope.grip(o: Offset) {
    val r = 11.dp.toPx()
    drawCircle(C.Black, r + 1.5.dp.toPx(), o); drawCircle(C.Wax, r, o)
    val a = 5.dp.toPx(); val t = 2.dp.toPx()
    drawLine(C.Black, o + Offset(-a, -a), o + Offset(a, a), t)
    drawLine(C.Black, o + Offset(a, a), o + Offset(a * .1f, a), t); drawLine(C.Black, o + Offset(a, a), o + Offset(a, a * .1f), t)
    drawLine(C.Black, o + Offset(-a, -a), o + Offset(-a * .1f, -a), t); drawLine(C.Black, o + Offset(-a, -a), o + Offset(-a, -a * .1f), t)
}

/** Parts of a vertical video that the social apps put their own buttons and captions over. */
private fun DrawScope.safe(f: Rect) {
    val c = Color.Black.copy(alpha = .34f)
    val top = f.height * .07f; val low = f.height * .2f; val side = f.width * .14f
    drawRect(c, f.topLeft, Size(f.width, top)); drawRect(c, Offset(f.left, f.bottom - low), Size(f.width, low))
    drawRect(c, Offset(f.right - side, f.top + f.height * .42f), Size(side, f.height * .38f))
}

private fun DrawScope.crop(f: Rect, k: Crop) {
    val r = Rect(f.left + k.l * f.width, f.top + k.t * f.height, f.left + k.r * f.width, f.top + k.b * f.height)
    val dim = Color.Black.copy(alpha = .62f)
    drawRect(dim, f.topLeft, Size(f.width, r.top - f.top)); drawRect(dim, Offset(f.left, r.bottom), Size(f.width, f.bottom - r.bottom))
    drawRect(dim, Offset(f.left, r.top), Size(r.left - f.left, r.height)); drawRect(dim, Offset(r.right, r.top), Size(f.right - r.right, r.height))
    for (i in 1..2) { val c = C.Paper.copy(alpha = .45f); drawLine(c, Offset(r.left + r.width * i / 3, r.top), Offset(r.left + r.width * i / 3, r.bottom), 1.dp.toPx()); drawLine(c, Offset(r.left, r.top + r.height * i / 3), Offset(r.right, r.top + r.height * i / 3), 1.dp.toPx()) }
    drawRect(C.Paper, r.topLeft, r.size, style = Stroke(1.5.dp.toPx()))
    val l = min(22.dp.toPx(), min(r.width, r.height) / 3); val t = 4.dp.toPx()
    for ((x, sx) in listOf(r.left to 1f, r.right to -1f)) for ((y, sy) in listOf(r.top to 1f, r.bottom to -1f)) { drawLine(C.Wax, Offset(x - sx * t / 2, y), Offset(x + sx * l, y), t); drawLine(C.Wax, Offset(x, y - sy * t / 2), Offset(x, y + sy * l), t) }
}

private fun DrawScope.mask(q: Placed, m: Mask) = rotate(q.rot, Offset(q.cx, q.cy)) {
    val cx = q.cx + (m.x - .5f) * q.w; val cy = q.cy + (m.y - .5f) * q.h; val w = m.w * q.w; val h = m.h * q.h
    val st = Stroke(1.8.dp.toPx()); val wide = max(q.w, q.h) * 1.5f
    rotate(-m.rot, Offset(cx, cy)) {
        for ((c, s) in listOf(C.Black.copy(alpha = .6f) to Stroke(3.5.dp.toPx()), C.Wax to st)) when (m.shape) {
            MaskShape.SPLIT -> drawLine(c, Offset(cx - wide, cy), Offset(cx + wide, cy), s.width)
            MaskShape.BAND -> { drawLine(c, Offset(cx - wide, cy - h / 2), Offset(cx + wide, cy - h / 2), s.width); drawLine(c, Offset(cx - wide, cy + h / 2), Offset(cx + wide, cy + h / 2), s.width) }
            MaskShape.CIRCLE -> drawOval(c, Offset(cx - w / 2, cy - h / 2), Size(w, h), style = s)
            else -> drawRect(c, Offset(cx - w / 2, cy - h / 2), Size(w, h), style = s)
        }
        drawCircle(C.Black, 6.dp.toPx(), Offset(cx, cy)); drawCircle(C.Wax, 4.5.dp.toPx(), Offset(cx, cy))
    }
}

private fun DrawScope.loupe(f: Rect, b: android.graphics.Bitmap, o: Offset) {
    val c = Color(color(f, b, o)); val r = 34.dp.toPx(); val y = if (o.y - r * 1.7f < 0) o.y + r * 1.6f else o.y - r * 1.6f
    drawCircle(C.Paper, 8.dp.toPx(), o, style = Stroke(2.dp.toPx())); drawCircle(C.Black, 9.5.dp.toPx(), o, style = Stroke(1.dp.toPx()))
    val m = Offset(o.x.coerceIn(r, size.width - r), y)
    drawCircle(C.Black, r + 4.dp.toPx(), m); drawCircle(C.Paper, r + 2.5.dp.toPx(), m); drawCircle(c, r, m)
}

private fun color(f: Rect, b: android.graphics.Bitmap, o: Offset): Int {
    val x = ((o.x - f.left) / f.width * b.width).toInt(); val y = ((o.y - f.top) / f.height * b.height).toInt()
    var r = 0; var g = 0; var bl = 0; var n = 0
    // Average a few pixels, because green screens are never one even colour.
    for (dy in -2..2) for (dx in -2..2) { val p = b.getPixel((x + dx).coerceIn(0, b.width - 1), (y + dy).coerceIn(0, b.height - 1)); r += p shr 16 and 255; g += p shr 8 and 255; bl += p and 255; n++ }
    return android.graphics.Color.rgb(r / n, g / n, bl / n)
}

private class Hands(val ed: Editor, val finder: Finder, val haptics: Haptics, val dp: Float, val frame: () -> Rect, val guide: (Boolean, Boolean) -> Unit, val touch: (Offset?) -> Unit) {

    suspend fun AwaitPointerEventScope.gesture() {
        val d = awaitFirstDown()
        val f = frame()
        if (ed.palette != null) { pick(d, f); return }
        if (ed.cropView == Editor.CropView.WHOLE) { crop(d, f); return }
        if (ed.cropView != null) return
        val was = ed.preview.playing
        val things = finder.all(f)
        val mine = things.find { it.id == ed.sel }
        if (ed.panel == Panel.MASK && ed.clip?.mask != null && mine != null) { mask(d, mine); return }
        // The corner handle turns and resizes around the middle.
        if (!was && mine != null && free(mine.id) && (d.position - corner(mine, f, Size(size.width.toFloat(), size.height.toFloat()), 7 * dp)).getDistance() < 26 * dp) { spin(d, mine); return }
        val slop = viewConfiguration.touchSlop
        while (true) {
            val e = awaitPointerEvent()
            val down = e.changes.filter { it.pressed }
            if (down.isEmpty()) { tap(d.position, things, was); return }
            val c = e.changes.find { it.id == d.id } ?: down.first()
            if (down.size > 1 || (c.position - d.position).getDistance() > slop) break
        }
        if (was) ed.preview.pause()
        // Drag what is selected, or pick up what is under the finger. The main video moves only once it is selected.
        val target = mine ?: things.firstOrNull { q -> q.has(d.position, 8 * dp) }?.takeIf { q -> ed.project.main.none { it.id == q.id } } ?: return
        if (!free(target.id)) { if (ed.sel == target.id) ed.message = "This item is locked. Unlock it to move it."; return }
        if (ed.sel != target.id) ed.pick(target.id)
        if (ed.project.captions.any { it.id == target.id }) moveCaptions(d, f) else move(d, target, f)
    }

    private fun free(id: String) = ed.project.layer(id)?.locked != true

    private fun tap(p: Offset, things: List<Placed>, was: Boolean) {
        if (ed.full) { ed.toggle(); return }
        if (was) { ed.preview.pause(); return }
        val under = things.filter { it.has(p, 10 * dp) }
        // Tapping again reaches what lies underneath.
        val next = if (under.any { it.id == ed.sel }) under.getOrNull(under.indexOfFirst { it.id == ed.sel } + 1).takeIf { ed.panel == null } else under.firstOrNull()
        val cur = ed.picked
        if (under.firstOrNull()?.id == ed.sel && cur is Picked.OnTop && cur.layer is dev.clintdoes.pocketeditor.core.TextLayer) { ed.panel = Panel.TEXT; return }
        if (under.firstOrNull()?.id == ed.sel && cur is Picked.Said) { ed.panel = Panel.CAPTION_LIST; return }
        haptics.tick()
        ed.pick(next?.id)
    }

    /** One finger moves; two also resize and turn. */
    private suspend fun AwaitPointerEventScope.move(first: PointerInputChange, q: Placed, f: Rect) {
        val p0 = ed.place ?: return
        var x = p0.x; var y = p0.y; var s = p0.scale; var r = p0.rot
        var old: List<PointerInputChange> = emptyList(); var stuckX = false; var stuckY = false; var square = false
        while (true) {
            val e = awaitPointerEvent()
            val c = e.changes.filter { it.pressed }
            if (c.isEmpty()) break
            val a = c.first(); val b = c.getOrNull(1)
            if (old.size == c.size && old.first().id == a.id) {
                val pa = old.first()
                if (b == null) { x += (a.position.x - pa.position.x) / f.width; y += (a.position.y - pa.position.y) / f.height } else {
                    val pb = old[1]
                    val m1 = (a.position + b.position) / 2f; val m0 = (pa.position + pb.position) / 2f
                    x += (m1.x - m0.x) / f.width; y += (m1.y - m0.y) / f.height
                    val v1 = b.position - a.position; val v0 = pb.position - pa.position
                    s = (s * v1.getDistance() / max(8f, v0.getDistance())).coerceIn(.04f, 20f)
                    r += turn((atan2(v1.y, v1.x) - atan2(v0.y, v0.x)) * 180 / PI.toFloat())
                }
            }
            old = c; c.forEach { it.consume() }
            val sx = abs(x - .5f) * f.width < 7 * dp; val sy = abs(y - .5f) * f.height < 7 * dp
            val even = Math.round(r / 90) * 90f; val sr = abs(r - even) < 3
            if (sx && !stuckX || sy && !stuckY || sr && !square && b != null) haptics.snap()
            stuckX = sx; stuckY = sy; square = sr
            guide(sx, sy)
            ed.place(true, p0.copy(x = if (sx) .5f else x, y = if (sy) .5f else y, scale = s, rot = if (sr) even else r))
        }
        guide(false, false)
        ed.commit()
    }

    private suspend fun AwaitPointerEventScope.spin(first: PointerInputChange, q: Placed) {
        val p0 = ed.place ?: return
        val c = Offset(q.cx, q.cy); val v0 = first.position - c; var square = true
        while (true) {
            val k = awaitPointerEvent().changes.find { it.id == first.id } ?: break
            if (!k.pressed) break
            val v = k.position - c
            val r = p0.rot + turn((atan2(v.y, v.x) - atan2(v0.y, v0.x)) * 180 / PI.toFloat())
            val even = Math.round(r / 90) * 90f; val sr = abs(r - even) < 3
            if (sr && !square) haptics.snap(); square = sr
            ed.place(true, p0.copy(scale = (p0.scale * v.getDistance() / max(8f, v0.getDistance())).coerceIn(.04f, 20f), rot = if (sr) even else r))
            k.consume()
        }
        ed.commit()
    }

    private suspend fun AwaitPointerEventScope.moveCaptions(first: PointerInputChange, f: Rect) {
        val y0 = ed.project.captionStyle.y
        while (true) { val k = awaitPointerEvent().changes.find { it.id == first.id } ?: break; if (!k.pressed) break; ed.captionStyle(true) { it.copy(y = (y0 + (k.position.y - first.position.y) / f.height).coerceIn(.05f, .95f)) }; k.consume() }
        ed.commit()
    }

    private suspend fun AwaitPointerEventScope.mask(first: PointerInputChange, q: Placed) {
        var m = ed.clip!!.mask!!; var old: List<PointerInputChange> = emptyList()
        while (true) {
            val c = awaitPointerEvent().changes.filter { it.pressed }
            if (c.isEmpty()) break
            if (old.size == c.size && old.first().id == c.first().id) {
                fun mid(l: List<PointerInputChange>) = if (l.size > 1) (l[0].position + l[1].position) / 2f else l[0].position
                val d = q.local(mid(c)) - q.local(mid(old))
                m = m.copy(x = (m.x + d.x / q.w).coerceIn(-.2f, 1.2f), y = (m.y + d.y / q.h).coerceIn(-.2f, 1.2f))
                if (c.size > 1) {
                    val v1 = c[1].position - c[0].position; val v0 = old[1].position - old[0].position; val k = v1.getDistance() / max(8f, v0.getDistance())
                    m = m.copy(w = (m.w * k).coerceIn(.02f, 3f), h = (m.h * k).coerceIn(.02f, 3f), rot = m.rot - turn((atan2(v1.y, v1.x) - atan2(v0.y, v0.x)) * 180 / PI.toFloat()))
                }
            }
            old = c; c.forEach { it.consume() }
            ed.clip(true) { it.copy(mask = m) }
        }
        ed.commit()
    }

    private suspend fun AwaitPointerEventScope.pick(first: PointerInputChange, f: Rect) {
        var o = first.position
        touch(o)
        while (true) { val k = awaitPointerEvent().changes.find { it.id == first.id } ?: break; if (!k.pressed) break; o = k.position; touch(o); k.consume() }
        val b = ed.palette ?: return
        ed.picked(color(f, b, Offset(o.x.coerceIn(f.left, f.right - 1), o.y.coerceIn(f.top, f.bottom - 1))))
        touch(null); haptics.done()
    }

    private suspend fun AwaitPointerEventScope.crop(first: PointerInputChange, f: Rect) {
        val k0 = ed.clip?.crop ?: return
        val lock = ed.cropLock
        val x = (first.position.x - f.left) / f.width; val y = (first.position.y - f.top) / f.height
        val nx = 26 * dp / f.width; val ny = 26 * dp / f.height
        val l = abs(x - k0.l) < nx && abs(x - k0.l) <= abs(x - k0.r); val r = !l && abs(x - k0.r) < nx
        val t = abs(y - k0.t) < ny && abs(y - k0.t) <= abs(y - k0.b); val b = !t && abs(y - k0.b) < ny
        val least = .06f
        while (true) {
            val c = awaitPointerEvent().changes.find { it.id == first.id } ?: break
            if (!c.pressed) break
            val dx = (c.position.x - first.position.x) / f.width; val dy = (c.position.y - first.position.y) / f.height
            var k = k0
            if (!l && !r && !t && !b) { val mx = dx.coerceIn(-k0.l, 1 - k0.r); val my = dy.coerceIn(-k0.t, 1 - k0.b); k = k0.copy(l = k0.l + mx, r = k0.r + mx, t = k0.t + my, b = k0.b + my) }
            else {
                k = k0.copy(l = if (l) (k0.l + dx).coerceIn(0f, k0.r - least) else k0.l, r = if (r) (k0.r + dx).coerceIn(k0.l + least, 1f) else k0.r,
                    t = if (t) (k0.t + dy).coerceIn(0f, k0.b - least) else k0.t, b = if (b) (k0.b + dy).coerceIn(k0.t + least, 1f) else k0.b)
                if (lock != null) k = shaped(k, lock * f.height / f.width, l, t, l || r)
            }
            ed.clip(true) { it.copy(crop = k) }
            c.consume()
        }
        ed.commit()
    }

    /** Keeps a chosen shape while one side is dragged. [ar] is width over height in fractions of the picture. */
    private fun shaped(k: Crop, ar: Float, left: Boolean, top: Boolean, byWidth: Boolean): Crop {
        var w = k.r - k.l; var h = k.b - k.t
        if (byWidth) h = w / ar else w = h * ar
        val roomW = if (left) k.r else 1 - k.l; val roomH = if (top) k.b else 1 - k.t
        val s = min(1f, min(roomW / w, roomH / h)); w *= s; h *= s
        val l = if (left) k.r - w else k.l; val t = if (top) k.b - h else k.t
        return k.copy(l = l, r = l + w, t = t, b = t + h)
    }

    private fun turn(d: Float): Float { var a = d; while (a > 180) a -= 360; while (a < -180) a += 360; return a }
}
