package dev.clintdoes.pocketeditor.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clintdoes.pocketeditor.core.Adjust
import dev.clintdoes.pocketeditor.core.Clip
import dev.clintdoes.pocketeditor.core.Cube
import dev.clintdoes.pocketeditor.core.Filters
import dev.clintdoes.pocketeditor.core.Fx
import dev.clintdoes.pocketeditor.core.Grade
import dev.clintdoes.pocketeditor.core.Look
import dev.clintdoes.pocketeditor.core.Transition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** The clip whose picture the thumbnails are made from: the selected one, or whatever is on screen. */
private fun model(ed: Editor): Pair<Clip, Double>? {
    val p = ed.project
    val c = ed.clip ?: p.main.getOrNull(p.mainAt(ed.now)) ?: return null
    val start = p.startOf(c.id).takeIf { it >= 0 } ?: p.layer(c.id)?.atMs ?: 0
    return c to c.time.srcAt((ed.atMs - start).coerceIn(0.0, c.lenMs - 1.0))
}

/** Opens the look tools for the whole video when nothing is selected: a layer is made with the first choice. */
private fun Editor.change(live: Boolean = false, f: (Look) -> Look) { if (look != null) look(live, f) else addLook(f(Look.NONE)) }

// ---- filters ----

@Composable fun FiltersPanel(ed: Editor) {
    val look = ed.look ?: Look.NONE
    val still = remember { mutableStateOf<Bitmap?>(null) }
    val made = remember { mutableStateMapOf<String, ImageBitmap>() }
    val luts = ed.app.luts.all
    val groups = remember(luts) { Filters.all.groupBy { it.group }.keys.toList() + "Yours" }
    var tab by remember { mutableIntStateOf(groups.indexOf(Filters[look.filter]?.group ?: if (look.filter != null) "Yours" else null).coerceAtLeast(0)) }
    var gone by remember { mutableStateOf<File?>(null) }
    LaunchedEffect(Unit) { model(ed)?.let { (c, ms) -> still.value = suspendCancellableCoroutine { k -> ed.preview.grabClip(c, ms, 150) { k.resume(it) } } } }
    val group = groups[tab]
    LaunchedEffect(still.value, group, luts) {
        val b = still.value ?: return@LaunchedEffect
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        val ids = if (group == "Yours") luts.map { "lut:${it.path}" } else Filters.all.filter { it.group == group }.map { it.id }
        for (id in ids) if (id !in made) withContext(Dispatchers.Default) {
            val cube: Cube? = if (id.startsWith("lut:")) ed.app.luts.cube(id) else null
            Grade.bake(Look(id), cube, 17)?.let { lut -> val q = px.copyOf(); Grade.apply(lut, q, 17); Bitmap.createBitmap(q, b.width, b.height, Bitmap.Config.ARGB_8888).asImageBitmap() }
        }?.let { made[id] = it }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) read(ed, u) { name, bytes ->
        val id = ed.app.luts.add(name, bytes.decodeToString())
        if (id == null) ed.message = "That is not a .cube LUT file." else { tab = groups.lastIndex; ed.change { it.copy(filter = id, filterMix = 1f) } }
    } }
    gone?.let { f -> Ask("Delete ${f.nameWithoutExtension}?", "Projects that use this LUT will lose its colours.", "Delete", danger = true, dismiss = { gone = null }) { ed.app.luts.delete(f); gone = null } }

    PanelFrame("Filters", ed, reset = if (look.filter != null) ({ ed.look { it.copy(filter = null, filterMix = 1f) } }) else null, all = every(ed) { c -> c.copy(look = c.look.copy(filter = look.filter, filterMix = look.filterMix)) }) {
        Tabs(groups, tab) { tab = it }
        LazyRow(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Tile("None", look.filter == null, still.value?.asImageBitmap(), content = { if (still.value == null) Ico(Icons.Close, tint = C.Dim) }) { if (look.filter != null) ed.look { it.copy(filter = null) } } }
            if (group == "Yours") {
                item { Tile("Add a LUT", false, null, content = { Ico(Icons.Add) }) { open.open(ed, arrayOf("*/*")) } }
                items(luts, key = { it.path }) { f -> val id = "lut:${f.path}"; Box { Tile(f.nameWithoutExtension, look.filter == id, made[id]) { if (look.filter == id) gone = f else ed.change { it.copy(filter = id, filterMix = 1f) } } } }
            } else items(Filters.all.filter { it.group == group }, key = { it.id }) { f -> Tile(f.name, look.filter == f.id, made[f.id]) { ed.change { it.copy(filter = f.id, filterMix = if (it.filter == null) 1f else it.filterMix) } } }
        }
        if (look.filter != null) Dial("Strength", look.filterMix, 0f..1f, change = { v -> ed.look(true) { it.copy(filterMix = v) } }) { ed.commit() }
        else if (group == "Yours") Note("LUTs are .cube files, used by film and photo editors to share a colour look.")
    }
}

private fun every(ed: Editor, f: (Clip) -> Clip): (() -> Unit)? = if (ed.picked is Picked.OnMain && ed.project.main.size > 1) ({ ed.commit(ed.project.copy(main = ed.project.main.map(f))) }) else null

/** Reads a small picked file away from the main thread. */
fun read(ed: Editor, u: Uri, then: (String, ByteArray) -> Unit) {
    ed.app.scope.launch(Dispatchers.IO) {
        val b = runCatching { ed.app.contentResolver.openInputStream(u)!!.use { s ->
            val out = java.io.ByteArrayOutputStream(); val part = ByteArray(64 * 1024)
            while (out.size() < 24_000_000) { val n = s.read(part); if (n < 0) break; out.write(part, 0, n) }
            out.toByteArray()
        } }.getOrNull()
        val n = ed.app.projects.nameOf(u)
        withContext(Dispatchers.Main) { if (b == null) ed.message = "That file could not be opened." else then(n, b) }
    }
}

// ---- adjust ----

private class Knob(val name: String, val get: (Adjust) -> Float, val set: Adjust.(Float) -> Adjust, val low: Float = -1f)
private val LIGHT = listOf(
    Knob("Exposure", { it.exposure }, { copy(exposure = it) }), Knob("Contrast", { it.contrast }, { copy(contrast = it) }),
    Knob("Highlights", { it.highlights }, { copy(highlights = it) }), Knob("Shadows", { it.shadows }, { copy(shadows = it) }),
    Knob("Whites", { it.whites }, { copy(whites = it) }), Knob("Blacks", { it.blacks }, { copy(blacks = it) }), Knob("Fade", { it.fade }, { copy(fade = it) }, 0f))
private val COLOUR = listOf(
    Knob("Warmth", { it.warmth }, { copy(warmth = it) }), Knob("Tint", { it.tint }, { copy(tint = it) }),
    Knob("Saturation", { it.saturation }, { copy(saturation = it) }), Knob("Vibrance", { it.vibrance }, { copy(vibrance = it) }), Knob("Hue", { it.hue }, { copy(hue = it) }))
private val DETAIL = listOf(
    Knob("Sharpen", { it.sharpen }, { copy(sharpen = it) }, 0f), Knob("Clarity", { it.clarity }, { copy(clarity = it) }),
    Knob("Vignette", { it.vignette }, { copy(vignette = it) }), Knob("Grain", { it.grain }, { copy(grain = it) }, 0f))
private val BANDS = listOf("Red" to 0xFFFF4D4D, "Orange" to 0xFFFF9A3D, "Yellow" to 0xFFFFE14A, "Green" to 0xFF4FD15A, "Aqua" to 0xFF45DCD0, "Blue" to 0xFF4B8BFF, "Purple" to 0xFFA56BFF, "Pink" to 0xFFFF6BC4)

@Composable fun AdjustPanel(ed: Editor) {
    val a = (ed.look ?: Look.NONE).adjust
    var tab by remember { mutableIntStateOf(0) }
    var band by remember { mutableIntStateOf(1) }
    fun set(live: Boolean, f: (Adjust) -> Adjust) = ed.change(live && ed.look != null) { it.copy(adjust = f(it.adjust)) }
    PanelFrame("Adjust", ed, reset = if (a != Adjust.NONE) ({ ed.look { it.copy(adjust = Adjust.NONE) } }) else null, all = every(ed) { c -> c.copy(look = c.look.copy(adjust = a)) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tabs(listOf("Light", "Colour", "Detail", "Curves", "Bands"), tab, Modifier.weight(1f)) { tab = it }
            if (ed.clip != null) Row(Modifier.height(40.dp).tap(onTap = { ed.autoAdjust() }).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) { Ico(Icons.Auto, tint = C.Wax, size = 20.dp); Spacer(Modifier.width(5.dp)); Txt("Auto", LocalType.current.small, color = C.Wax) }
        }
        // Looked up here and not inside the list, which can be asked once more after the tab has changed.
        val knobs = listOf(LIGHT, COLOUR, DETAIL).getOrNull(tab)
        when (tab) {
            0, 1, 2 -> LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
                items(knobs.orEmpty(), key = { it.name }) { k -> Dial(k.name, k.get(a), k.low..1f, neutral = 0f, show = { v -> "${(v * 100).roundToInt()}" }, change = { v -> set(true) { k.set(it, v) } }) { ed.commit() } }
            }
            3 -> ToneCurves(a, { set(true) { q -> q.copy(curves = it) } }) { ed.commit() }
            else -> Column {
                Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp), Arrangement.SpaceBetween) {
                    BANDS.forEachIndexed { i, (n, c) -> val used = (0..2).any { a.bands.getOrElse(i * 3 + it) { 0f } != 0f }
                        Box(Modifier.size(34.dp).tap(label = n, onTap = { band = i }).clip(Corner).background(Color(c)).border(if (band == i) 3.dp else 0.dp, if (band == i) C.Paper else Color.Transparent, Corner).semantics { contentDescription = n }, Alignment.Center) { if (used) Box(Modifier.size(8.dp).background(C.Black)) } }
                }
                listOf("Hue", "Saturation", "Brightness").forEachIndexed { k, n ->
                    Dial(n, a.bands.getOrElse(band * 3 + k) { 0f }, -1f..1f, neutral = 0f, show = { v -> "${(v * 100).roundToInt()}" }, change = { v -> set(true) { q -> q.copy(bands = MutableList(24) { q.bands.getOrElse(it) { 0f } }.also { it[band * 3 + k] = v }.let { l -> if (l.all { it == 0f }) emptyList() else l }) } }) { ed.commit() }
                }
                Note("Changes only the ${BANDS[band].first.lowercase()} parts of the picture.")
            }
        }
    }
}

@Composable private fun ToneCurves(a: Adjust, change: (List<List<Float>>) -> Unit, done: () -> Unit) {
    var ch by remember { mutableIntStateOf(0) }
    val tint = listOf(C.Paper, Color(0xFFFF5A5A), Color(0xFF5CDB5C), Color(0xFF5C9BFF))
    val straight = listOf(0f, 0f, 1f, 1f)
    val now by rememberUpdatedState(a.curves.getOrNull(ch)?.takeIf { it.size >= 4 } ?: straight)
    val cb by rememberUpdatedState<(List<Float>) -> Unit>({ p -> val l = MutableList(4) { a.curves.getOrElse(it) { emptyList() } }; l[ch] = if (p == straight) emptyList() else p; change(if (l.all { it.isEmpty() }) emptyList() else l) })
    val haptics = LocalHaptics.current
    Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp), Arrangement.spacedBy(14.dp)) {
        Canvas(Modifier.weight(1f).height(150.dp).clip(Corner).background(C.Raised).pointerInput(ch) {
            awaitEachGesture {
                val d = awaitFirstDown(); d.consume()
                val w = size.width.toFloat(); val h = size.height.toFloat()
                fun find(o: Offset): Int { val p = now; return (0 until p.size / 2).minByOrNull { hypot(p[it * 2] * w - o.x, (1 - p[it * 2 + 1]) * h - o.y) }!!.takeIf { hypot(p[it * 2] * w - o.x, (1 - p[it * 2 + 1]) * h - o.y) < 26.dp.toPx() } ?: -1 }
                var i = find(d.position)
                if (i < 0 && now.size < 16) {
                    val x = (d.position.x / w).coerceIn(.02f, .98f); val n = (0 until now.size / 2).count { now[it * 2] < x }
                    cb(now.toMutableList().apply { add(n * 2, x); add(n * 2 + 1, (1 - d.position.y / h).coerceIn(0f, 1f)) }); i = n; haptics.tick()
                }
                if (i < 0) return@awaitEachGesture
                var off = false
                while (true) {
                    val c = awaitPointerEvent().changes.first(); if (!c.pressed) break
                    c.consume()
                    val p = now; val end = i == 0 || i == p.size / 2 - 1
                    off = !end && (c.position.y < -30.dp.toPx() || c.position.y > h + 30.dp.toPx())
                    val x = if (end) p[i * 2] else (c.position.x / w).coerceIn(p[i * 2 - 2] + .02f, p[i * 2 + 2] - .02f)
                    cb(p.toMutableList().apply { set(i * 2, x); set(i * 2 + 1, (1 - c.position.y / h).coerceIn(0f, 1f)) })
                }
                // Pulling a point right out of the box removes it.
                if (off) { cb(now.toMutableList().apply { removeAt(i * 2 + 1); removeAt(i * 2) }); haptics.snap() }
                done()
            }
        }) {
            for (i in 1..3) { drawLine(C.Line, Offset(size.width * i / 4, 0f), Offset(size.width * i / 4, size.height), 1.dp.toPx()); drawLine(C.Line, Offset(0f, size.height * i / 4), Offset(size.width, size.height * i / 4), 1.dp.toPx()) }
            for (k in (0..3).filter { it != ch } + ch) {
                val p = if (k == ch) now else a.curves.getOrNull(k)?.takeIf { it.size >= 4 } ?: continue
                val t = Grade.curveTable(p.toFloatArray(), 64); val path = Path()
                t.forEachIndexed { i, v -> val x = i / 63f * size.width; val y = (1 - v) * size.height; if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
                drawPath(path, tint[k].copy(alpha = if (k == ch) 1f else .35f), style = Stroke(2.dp.toPx()))
            }
            for (i in 0 until now.size / 2) { val o = Offset((now[i * 2] * size.width).coerceIn(7.dp.toPx(), size.width - 7.dp.toPx()), ((1 - now[i * 2 + 1]) * size.height).coerceIn(7.dp.toPx(), size.height - 7.dp.toPx())); drawCircle(C.Black, 7.5.dp.toPx(), o); drawCircle(tint[ch], 6.dp.toPx(), o) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { listOf("All", "Red", "Green", "Blue").forEachIndexed { i, n -> Choice(n, ch == i, Modifier.width(70.dp), height = 33.dp) { ch = i } } }
    }
}

// ---- effects ----

@Composable fun EffectsPanel(ed: Editor) {
    val lib = ed.app.library
    val fx = ed.look?.fx ?: emptyList()
    val groups = remember { lib.fx.map { it.group }.distinct() }
    var tab by remember { mutableIntStateOf(groups.indexOf(fx.firstOrNull()?.let { lib.fx(it.id)?.group }).coerceAtLeast(0)) }
    var tune by remember { mutableStateOf<String?>(null) }
    val made = remember { mutableStateMapOf<String, ImageBitmap>() }
    val from = remember { model(ed) }
    DisposableEffect(tab) {
        val live = AtomicBoolean(true)
        from?.let { (c, ms) -> ed.preview.fxThumbs(c, ms, 170, lib.fx.filter { it.group == groups[tab] && it.id !in made }.map { it.id }, { live.get() }) { id, b -> made[id] = b.asImageBitmap() } }
        onDispose { live.set(false) }
    }
    val cur = fx.find { it.id == tune }
    fun edit(live: Boolean, f: (Fx) -> Fx) = ed.look(live) { l -> l.copy(fx = l.fx.map { if (it.id == tune) f(it) else it }) }
    if (cur != null) {
        val d = lib.fx(cur.id)
        PanelFrame(d?.name ?: "Effect", ed, reset = { d?.let { edit(false) { Fx(d.id, d.amount, d.speed, d.size) } } }, close = { tune = null }) {
            Scrolling {
                Dial("Amount", cur.amount, 0f..1f, change = { v -> edit(true) { it.copy(amount = v) } }) { ed.commit() }
                Dial("Speed", cur.speed, 0f..1f, change = { v -> edit(true) { it.copy(speed = v) } }) { ed.commit() }
                Dial("Size", cur.size, 0f..1f, change = { v -> edit(true) { it.copy(size = v) } }) { ed.commit() }
                Toggle("Pulse with the beat", cur.onBeat, about = if (ed.project.beats.isEmpty()) "Find the beats of your music first. Select it and tap Beats." else null, enabled = ed.project.beats.isNotEmpty() || cur.onBeat) { v -> edit(false) { it.copy(onBeat = v) } }
                Row(Modifier.padding(16.dp, 8.dp)) { Slab("Remove", icon = Icons.Delete, fill = C.Raised, ink = C.Paper, height = 44.dp) { val id = tune; tune = null; ed.look { l -> l.copy(fx = l.fx.filter { it.id != id }) } } }
            }
        }
        return
    }
    PanelFrame("Effects", ed, reset = if (fx.isNotEmpty()) ({ ed.look { it.copy(fx = emptyList()) } }) else null, all = if (fx.isNotEmpty()) every(ed) { c -> c.copy(look = c.look.copy(fx = fx)) } else null) {
        if (fx.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 3.dp), Arrangement.spacedBy(6.dp)) {
            for (x in fx) Row(Modifier.height(34.dp).tap(onTap = { tune = x.id }).clip(Corner).background(C.Look).padding(horizontal = 11.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) { Txt(lib.fx(x.id)?.name ?: x.id, LocalType.current.small, color = C.Black); Ico(Icons.Adjust, tint = C.Black, size = 17.dp) }
        }
        Tabs(groups, tab) { tab = it }
        LazyVerticalGrid(GridCells.Fixed(4), Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(lib.fx.filter { it.group == groups[tab] }, key = { it.id }) { d ->
                val on = fx.any { it.id == d.id }
                Tile(d.name, on, made[d.id], Modifier.fillMaxWidth(), width = 78.dp, height = 78.dp) {
                    if (on) tune = d.id else { ed.change { it.copy(fx = it.fx + Fx(d.id, d.amount, d.speed, d.size)) }; if (fx.size == 4) ed.message = "Many effects at once can slow down the preview. The export is not affected." }
                }
            }
        }
    }
}

// ---- transitions ----

@Composable fun TransitionPanel(ed: Editor) {
    val i = ed.join ?: return
    val p = ed.project
    val a = p.main.getOrNull(i) ?: return; val b = p.main.getOrNull(i + 1) ?: return
    val lib = ed.app.library
    val now = a.transition
    val groups = remember { lib.transitions.map { it.group }.distinct() }
    var tab by remember(i) { mutableIntStateOf(groups.indexOf(now?.let { lib.transition(it.id)?.group }).coerceAtLeast(0)) }
    val made = remember(i) { mutableStateMapOf<String, ImageBitmap>() }
    DisposableEffect(tab, i) {
        val live = AtomicBoolean(true)
        ed.preview.transitionThumbs(a, a.time.srcAt(a.lenMs - 200.0), b, b.time.srcAt(200.0), 120, 120, lib.transitions.filter { it.group == groups[tab] && it.id !in made }.map { it.id }, { live.get() }) { id, x -> made[id] = x.asImageBitmap() }
        onDispose { live.set(false) }
    }
    fun show() { val q = ed.project; val lap = q.lapAfter(i); val s = q.startOf(i + 1); ed.play((s - 450.0).coerceAtLeast(0.0), (s + lap + 450.0).coerceAtMost(q.totalMs - 1.0)) }
    val room = minOf(a.lenMs, b.lenMs) / 2
    PanelFrame("Transition", ed, all = if (now != null && p.main.size > 2) ({ ed.transition(i, now, true) }) else null, scrub = false, close = { ed.pick(null); ed.panel = null }) {
        Tabs(groups, tab) { tab = it }
        LazyVerticalGrid(GridCells.Fixed(5), Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 10.dp), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            item { Tile("None", now == null, null, Modifier.fillMaxWidth(), 62.dp, 62.dp, { Ico(Icons.Close, tint = C.Dim) }) { ed.transition(i, null) } }
            items(lib.transitions.filter { it.group == groups[tab] }, key = { it.id }) { d -> Tile(d.name, now?.id == d.id, made[d.id], Modifier.fillMaxWidth(), 62.dp, 62.dp) { ed.transition(i, Transition(d.id, (now?.ms ?: 600).coerceAtMost(room.coerceAtLeast(100)))); show() } }
        }
        if (now != null) Dial("Length", now.ms.toFloat(), 100f..maxOf(200L, minOf(3000L, room)).toFloat(), show = { seconds(it.toLong()) }, change = { v -> ed.draft(p.copy(main = p.main.mapIndexed { k, c -> if (k == i) c.copy(transition = now.copy(ms = v.toLong() / 50 * 50)) else c })) }) { val t = ed.project.main[i].transition; ed.transition(i, t); show() }
    }
}
