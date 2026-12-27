package dev.clintdoes.pocketeditor.ui

import android.app.Application
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.clintdoes.pocketeditor.App
import dev.clintdoes.pocketeditor.core.*
import dev.clintdoes.pocketeditor.core.Edits.lock
import dev.clintdoes.pocketeditor.core.Edits.shiftTo
import dev.clintdoes.pocketeditor.data.Tools
import dev.clintdoes.pocketeditor.engine.Cancelled
import dev.clintdoes.pocketeditor.engine.ExportSpec
import dev.clintdoes.pocketeditor.engine.Exporter
import dev.clintdoes.pocketeditor.engine.Fit
import dev.clintdoes.pocketeditor.engine.Preview
import dev.clintdoes.pocketeditor.work.Exported
import dev.clintdoes.pocketeditor.work.Job
import dev.clintdoes.pocketeditor.work.JobKind
import dev.clintdoes.pocketeditor.work.JobState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

enum class Page { HOME, SETTINGS, EDITOR }
enum class Panel { SPEED, VOLUME, MOTION, FILTERS, ADJUST, EFFECTS, TRANSITION, TEXT, CAPTIONS, CAPTION_LIST, CROP, MASK, CHROMA, CUTOUT, BLEND, FRAME, CANVAS, SOUNDS, SHAPES, SHAPE, RECORD, SPEAK, BEATS, VOICE, SILENCE }

/** What is selected, already looked up. */
sealed interface Picked {
    data class OnMain(val clip: Clip, val index: Int) : Picked
    data class OnTop(val layer: Layer) : Picked
    data class Heard(val sound: AudioClip) : Picked
    data class Said(val caption: Caption) : Picked
}

/** Everything the editor screen can do. Each change goes through [commit], which is what makes undo and autosave work everywhere. */
class Editor(application: Application) : AndroidViewModel(application) {
    val app = application as App
    val preview = Preview(app, app.library, app.fonts, app.pcm, app.masks)

    var page by mutableStateOf(Page.HOME)
    var open by mutableStateOf(false); private set
    var project by mutableStateOf(Project()); private set
    var atMs by mutableDoubleStateOf(0.0)
    var sel by mutableStateOf<String?>(null); private set
    /** Index of the clip whose join with the next one is being edited. */
    var join by mutableStateOf<Int?>(null); private set
    var panel by mutableStateOf<Panel?>(null)
    var message by mutableStateOf<String?>(null)
    var importing by mutableStateOf(false); private set
    var lost by mutableStateOf<Set<String>>(emptySet())
    var wantTool by mutableStateOf<Pair<Tools.Tool, () -> Unit>?>(null)
    var exporting by mutableStateOf(false)
    var full by mutableStateOf(false)
    /** Goes up when waveforms change. */
    var heardTick by mutableIntStateOf(0); private set
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set

    private val undo = ArrayDeque<Project>()
    private val redo = ArrayDeque<Project>()
    private var base = Project()

    val picked: Picked? by derivedStateOf {
        val p = project; val id = sel ?: return@derivedStateOf null
        p.main.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { Picked.OnMain(p.main[it], it) }
            ?: p.layer(id)?.let { Picked.OnTop(it) } ?: p.sound(id)?.let { Picked.Heard(it) } ?: p.captions.find { it.id == id }?.let { Picked.Said(it) }
    }
    val clip: Clip? get() = project.clip(sel)
    val now: Long get() = atMs.roundToLong()

    init {
        viewModelScope.launch { app.pcm.changed.collect { heardTick++; if (open && !preview.playing) present(project) } }
        preview.detail = app.settings.previewDetail
        if (app.settings.unfinished.isNotEmpty() && app.jobs.running == null) app.scope.launch(Dispatchers.IO) { sweep() }
    }

    // ---- opening and saving ----

    fun load(id: String, then: () -> Unit = {}) {
        if (open && project.id == id) { page = Page.EDITOR; then(); return }
        viewModelScope.launch {
            val (p, gone) = withContext(Dispatchers.IO) { val p = app.projects.load(id); p to (p?.let { app.projects.missing(it) } ?: emptySet()) }
            if (p == null) { message = "This project could not be opened."; return@launch }
            begin(p); lost = gone; page = Page.EDITOR; then()
        }
    }

    private fun begin(p: Project) {
        undo.clear(); redo.clear(); canUndo = false; canRedo = false
        base = p; project = p; atMs = 0.0; sel = null; join = null; panel = null; open = true; exporting = false
        preview.detail = app.settings.previewDetail
        preview.show(p); preview.seek(0.0)
        warm(p)
    }

    /** Starts turning sound into waveforms right away. */
    private fun warm(p: Project) { p.main.forEach { if (it.media.sound) app.pcm.open(it.media.uri, it.sound) }; p.layers.forEach { (it as? Overlay)?.clip?.let { c -> if (c.media.sound) app.pcm.open(c.media.uri, c.sound) } }; p.audio.forEach { app.pcm.open(it.uri, it.sound) } }

    fun leave() {
        if (!open) return
        preview.pause()
        val p = project
        val at = p.coverMs.coerceIn(0, p.totalMs)
        if (p.isEmpty) app.projects.delete(p.id) else { app.scope.launch(Dispatchers.IO) { app.projects.save(p) }; preview.grab(at.toDouble(), 360) { b -> if (b != null) app.scope.launch(Dispatchers.IO) { app.projects.saveCover(p.id, b) } } }
        crop(null); open = false; panel = null; sel = null; full = false; message = null; page = Page.HOME
        preview.rest()
    }

    fun dropLost() {
        val g = lost; lost = emptySet()
        commit(project.copy(main = project.main.filter { it.media.uri !in g }, layers = Edits.spread(project.layers.filter { (it as? Overlay)?.clip?.media?.uri !in g }), audio = project.audio.filter { it.uri !in g }))
    }

    private var saver: kotlinx.coroutines.Job? = null
    private fun save() { saver?.cancel(); val p = project; saver = viewModelScope.launch { delay(350); withContext(Dispatchers.IO) { app.projects.save(p) } } }

    // ---- what the monitor shows ----

    /** While cropping, the monitor shows the clip alone: whole and upright, or as it will come out while straightening. */
    var cropView by mutableStateOf<CropView?>(null); private set
    enum class CropView { WHOLE, RESULT }
    /** Width over height the crop is held to, or null for any shape. */
    var cropLock by mutableStateOf<Float?>(null)

    val shown: Project by derivedStateOf { cropView?.let { stage(project, it) } ?: project }

    private fun stage(p: Project, v: CropView): Project? {
        val c = p.clip(sel) ?: return null
        val odd = c.crop.quarter % 2 != 0
        val w = if (odd) c.media.h else c.media.w; val h = if (odd) c.media.w else c.media.h
        val k = if (v == CropView.WHOLE) c.crop.copy(l = 0f, t = 0f, r = 1f, b = 1f, tilt = 0f) else c.crop
        val r = Fit.ratio(c.copy(crop = k))
        return Project(id = p.id, canvas = if (v == CropView.WHOLE) CanvasSpec(w, h) else CanvasSpec((r * 1000).toInt().coerceAtLeast(1), 1000),
            main = listOf(c.copy(crop = k, place = Place(flipX = c.place.flipX, flipY = c.place.flipY), keys = emptyList(), motion = Motion(), mask = null, frame = Frame(), blend = Blend.NORMAL, transition = null, cutout = null, chroma = null)))
    }

    private fun present(p: Project, quick: Boolean = false) = preview.show(cropView?.let { stage(p, it) } ?: p, quick)

    fun crop(v: CropView?) {
        if (cropView == v) return
        cropView = v
        preview.show(shown)
        val i = project.main.indexOfFirst { it.id == sel }
        preview.seek(if (v == null) atMs else (atMs - if (i >= 0) project.startOf(i) else project.layer(sel)?.atMs ?: 0).coerceIn(0.0, ((clip?.lenMs ?: 1) - 1).toDouble()))
    }

    /** The frame a colour is being picked from, with its keying and grading taken off. */
    var palette by mutableStateOf<Bitmap?>(null); private set
    fun pickColor() {
        val id = sel ?: return
        preview.show(Edits.editClip(project, id) { it.copy(chroma = null, look = Look.NONE, cutout = null) })
        preview.grab(atMs, 360) { b -> palette = b; if (b == null) preview.show(project) }
    }
    fun picked(color: Int?) { palette = null; if (color != null) clip { it.copy(chroma = it.chroma?.copy(color = color) ?: Chroma(color)) } else preview.show(project) }

    // ---- changes ----

    /** Shows a change while a finger is still moving. */
    fun draft(p: Project) { project = p; present(p, true) }

    /** Records a change as one step that can be undone. */
    fun commit(p: Project = project) {
        if (p == base) { project = p; present(p); return }
        undo.addLast(base); if (undo.size > 200) undo.removeFirst(); redo.clear()
        settle(p.copy(edited = System.currentTimeMillis()))
    }

    private fun settle(p: Project) {
        base = p; project = p
        canUndo = undo.isNotEmpty(); canRedo = redo.isNotEmpty()
        if (sel != null && picked == null) { sel = null; if (panel !in setOf(Panel.CAPTIONS, Panel.CAPTION_LIST, Panel.CANVAS, Panel.SOUNDS, Panel.SHAPES, Panel.FILTERS, Panel.ADJUST, Panel.EFFECTS, Panel.RECORD, Panel.SPEAK)) panel = null }
        join?.let { if (it >= p.main.lastIndex) { join = null; if (panel == Panel.TRANSITION) panel = null } }
        if (atMs > p.totalMs) atMs = p.totalMs.toDouble()
        present(p); if (cropView == null) preview.seek(atMs)
        save()
    }

    fun undo() { undo.removeLastOrNull()?.let { redo.addLast(base); settle(it) } }
    fun redo() { redo.removeLastOrNull()?.let { undo.addLast(base); settle(it) } }

    fun pick(id: String?) { if (sel != id) { crop(null); sel = id; if (panel != Panel.CAPTION_LIST) panel = null }; join = null }
    fun pickJoin(i: Int) { sel = null; join = i; panel = Panel.TRANSITION; preview.pause() }

    // ---- playhead ----

    fun toggle() { if (preview.playing) preview.pause() else preview.play() }
    fun scrub(ms: Double, moving: Boolean) { atMs = ms.coerceIn(0.0, project.totalMs.toDouble()); preview.seek(atMs, moving) }

    private var showing: kotlinx.coroutines.Job? = null
    /** Plays from one moment to another and comes back, to show what a choice does. */
    fun play(from: Double, to: Double) {
        showing?.cancel()
        val home = atMs
        showing = viewModelScope.launch {
            preview.seek(from); preview.play()
            // Give up quietly if something else takes over.
            var last = -1.0
            while (true) { delay(30); val t = preview.nowMs; if (!preview.playing) { if (t < to - 60 && last >= 0) return@launch; if (last >= 0) break } else last = t; if (t >= to) break }
            preview.pause(); delay(120); scrub(home, false)
        }
    }

    /** Shows the entrance, exit or loop of the selected item. */
    fun demo(part: Int) {
        val m = motion ?: return
        val (a, len) = (picked as? Picked.OnMain)?.let { project.startOf(it.index) to it.clip.lenMs } ?: project.layer(sel)?.let { it.atMs to it.lenMs } ?: return
        when (part) { 0 -> play(a.toDouble(), min(a + len, a + m.enterMs + 350).toDouble()); 1 -> play(max(a, a + len - m.exitMs - 350).toDouble(), (a + len - 10).toDouble()); else -> play(max(a.toDouble(), min(atMs, a + len - 1500.0)), min((a + len).toDouble(), max(a.toDouble(), min(atMs, a + len - 1500.0)) + 1800)) }
    }

    // ---- adding ----

    fun create(uris: List<Uri>, copy: Boolean, then: Panel? = null, done: () -> Unit = {}) {
        val id = newId()
        viewModelScope.launch {
            importing = true
            val media = withContext(Dispatchers.IO) { uris.mapNotNull { u -> (if (copy) app.projects.copyIn(id, u) else { app.projects.keep(u); u })?.let { app.projects.probe(it) } } }
            importing = false
            if (media.isEmpty()) { app.scope.launch(Dispatchers.IO) { app.projects.delete(id) }; message = if (uris.size == 1) "That file could not be opened as a video or photo." else "None of those files could be opened."; return@launch }
            if (media.size < uris.size) message = "${uris.size - media.size} of ${uris.size} files could not be opened."
            val r = media.first().ratio
            val canvas = when { r > 1.2f -> CanvasSpec(16, 9); r > .9f -> CanvasSpec(1, 1); r > .7f -> CanvasSpec(4, 5); else -> CanvasSpec(9, 16) }
            val t = System.currentTimeMillis()
            val n = app.projects.cards.value.size + 1
            begin(Project(id, "Project $n", t, t, canvas, media.map(::newClip), captionStyle = CaptionLooks.style(app.settings.captionPreset)))
            save(); page = Page.EDITOR; done()
            if (then != null) { sel = project.main.first().id.takeIf { then != Panel.CAPTIONS }; panel = then }
        }
    }

    private fun newClip(m: Media) = Clip(newId(), m, 0, if (m.kind == MediaKind.PHOTO) app.settings.photoMs.toLong() else m.durMs)

    fun add(uris: List<Uri>, overlay: Boolean) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            importing = true
            val media = withContext(Dispatchers.IO) { uris.mapNotNull { app.projects.keep(it); app.projects.probe(it) } }
            importing = false
            if (media.size < uris.size) message = "${uris.size - media.size} of ${uris.size} files could not be opened."
            if (media.isEmpty()) return@launch
            if (overlay && project.main.isNotEmpty()) {
                var p = project; var last: String? = null
                for (m in media) { val c = newClip(m).let { it.copy(place = it.place.copy(scale = .55f)) }; p = Edits.add(p, Overlay(c, now.coerceAtMost((p.totalMs - 500).coerceAtLeast(0)))); last = c.id }
                commit(p); sel = last
            } else {
                val clips = media.map(::newClip); val i = Edits.insertIndex(project, now)
                commit(Edits.insert(project, clips, i)); scrub(project.startOf(i).toDouble(), false)
            }
            warm(project)
        }
    }

    fun replace(u: Uri) {
        val c = clip ?: return
        viewModelScope.launch {
            val m = withContext(Dispatchers.IO) { app.projects.keep(u); app.projects.probe(u) } ?: run { message = "That file could not be opened."; return@launch }
            val len = c.outMs - c.inMs
            clip { it.copy(media = m, inMs = 0, outMs = if (m.kind == MediaKind.PHOTO) c.lenMs else min(len, m.durMs), origin = null, cutout = null, crop = Crop.NONE, curve = if (m.kind == MediaKind.PHOTO) emptyList() else it.curve, speed = if (m.kind == MediaKind.PHOTO) 1f else it.speed) }
            warm(project)
        }
    }

    private fun span(want: Long): Pair<Long, Long> { val total = project.totalMs; val at = now.coerceAtMost((total - 300).coerceAtLeast(0)); return at to (if (total > 0) min(want, max(300, total - at)) else want) }

    fun addText(text: String = "Your text", style: TextStyle = TextLooks.all.first().style, y: Float = .5f): String {
        val (at, len) = span(3000)
        val l = TextLayer(newId(), text, at, len, style = style, place = Place(y = y), motion = Motion(enter = "pop", enterMs = 350))
        commit(Edits.add(project, l)); sel = l.id; join = null
        if (now < at + 350) scrub(at + 360.0, false)
        return l.id
    }

    fun addShape(k: ShapeKind) {
        val (at, len) = if (k == ShapeKind.PROGRESS) 0L to project.totalMs else span(if (k == ShapeKind.COUNTDOWN) 3000 else 2500)
        val place = when (k) { ShapeKind.PROGRESS -> Place(y = .985f, scale = .6f); ShapeKind.TIMER -> Place(y = .12f, scale = .5f); else -> Place(scale = .6f) }
        val l = ShapeLayer(newId(), k, at, len, place = place, color = if (k == ShapeKind.TIMER) -1 else 0xFFFFCB2E.toInt())
        commit(Edits.add(project, l)); sel = l.id
        if (k != ShapeKind.PROGRESS && now < at + 600) scrub(at + 620.0, false)
    }

    /** A look over everything under it. Effects start at the playhead, colour covers the whole video. */
    fun addLook(look: Look) { val (at, len) = if (look.fx.isEmpty()) 0L to project.totalMs.coerceAtLeast(1000) else span(3000); val l = LookLayer(newId(), look, at, len); commit(Edits.add(project, l)); sel = l.id }

    fun addSound(u: Uri) = viewModelScope.launch {
        val (ms, name) = withContext(Dispatchers.IO) { app.projects.keep(u); app.projects.soundLength(u) to app.projects.nameOf(u).substringBeforeLast('.').let { n -> if (n.all(Char::isDigit)) "Sound from video" else n } }
        if (ms == null) { message = "No sound was found in that file."; return@launch }
        val a = AudioClip(newId(), u.toString(), name, AudioKind.MUSIC, ms, 0, ms, if (project.audio.none { it.kind == AudioKind.MUSIC }) 0 else now, sound = Sound(volume = .5f, fadeOutMs = 800, duck = project.main.any { it.media.sound }))
        commit(Edits.add(project, a)); sel = a.id; panel = null; app.pcm.open(a.uri, a.sound)
    }

    fun addEffect(id: String) {
        val d = Sfx.all.first { it.id == id }
        val a = AudioClip(newId(), "sfx:$id", d.name, AudioKind.EFFECT, d.ms.toLong(), 0, d.ms.toLong(), now, sound = Sound(volume = .8f))
        commit(Edits.add(project, a)); sel = a.id; app.pcm.open(a.uri, a.sound)
    }

    fun addVoice(f: File, ms: Long, name: String, at: Long) {
        val a = AudioClip(newId(), Uri.fromFile(f).toString(), name, AudioKind.VOICE, ms, 0, ms, at)
        commit(Edits.add(project, a)); sel = a.id; app.pcm.open(a.uri, a.sound)
    }

    // ---- editing the selection ----

    fun clip(live: Boolean = false, f: (Clip) -> Clip) { val id = sel ?: return; val p = Edits.editClip(project, id, f); if (live) draft(p) else commit(p) }
    fun text(live: Boolean = false, f: (TextLayer) -> TextLayer) { val id = sel ?: return; val p = Edits.editLayer<TextLayer>(project, id, f); if (live) draft(p) else commit(p) }
    fun shape(live: Boolean = false, f: (ShapeLayer) -> ShapeLayer) { val id = sel ?: return; val p = Edits.editLayer<ShapeLayer>(project, id, f); if (live) draft(p) else commit(p) }
    fun sound(live: Boolean = false, f: (AudioClip) -> AudioClip) { val id = sel ?: return; val p = Edits.editAudio(project, id, f); if (live) draft(p) else commit(p) }

    /** The look being edited: the selected clip's, or the selected look layer's. */
    val look: Look? get() = clip?.look ?: (project.layer(sel) as? LookLayer)?.look
    fun look(live: Boolean = false, f: (Look) -> Look) {
        val id = sel ?: return
        val p = if (project.clip(id) != null) Edits.editClip(project, id) { it.copy(look = f(it.look)) } else Edits.editLayer<LookLayer>(project, id) { it.copy(look = f(it.look)) }
        if (live) draft(p) else commit(p)
    }

    /** Sound settings of whatever is selected. */
    val heard: Sound? get() = clip?.sound ?: project.sound(sel)?.sound
    val heardUri: String? get() = clip?.media?.uri ?: project.sound(sel)?.uri
    fun heard(live: Boolean = false, f: (Sound) -> Sound) { if (clip != null) clip(live) { it.copy(sound = f(it.sound)) } else sound(live) { it.copy(sound = f(it.sound)) } }

    val motion: Motion? get() = clip?.motion ?: when (val l = project.layer(sel)) { is TextLayer -> l.motion; is ShapeLayer -> l.motion; else -> null }
    fun motion(live: Boolean = false, f: (Motion) -> Motion) = when (project.layer(sel)) {
        is TextLayer -> text(live) { it.copy(motion = f(it.motion)) }
        is ShapeLayer -> shape(live) { it.copy(motion = f(it.motion)) }
        else -> clip(live) { it.copy(motion = f(it.motion)) }
    }

    // ---- position and keyframes ----

    /** Where the selected item keeps its keyframe times, at the playhead. Null when it is not on screen now. */
    private fun keyTime(): Long? {
        val id = sel ?: return null
        val i = project.main.indexOfFirst { it.id == id }
        if (i >= 0) { val c = project.main[i]; val local = atMs - project.startOf(i); return if (local < -1 || local > c.lenMs + 1) null else c.time.srcAt(local).roundToLong() }
        val l = project.layer(id) ?: return null
        val local = atMs - l.atMs
        if (local < -1 || local > l.lenMs + 1) return null
        return if (l is Overlay) l.clip.time.srcAt(local).roundToLong() else local.roundToLong()
    }

    private fun placed(): Pair<Place, List<Key>>? = clip?.let { it.place to it.keys } ?: when (val l = project.layer(sel)) { is TextLayer -> l.place to l.keys; is ShapeLayer -> l.place to l.keys; else -> null }

    /** The selected item's place at the playhead, before animation. */
    val place: Place? get() { val (p, k) = placed() ?: return null; val t = keyTime() ?: return p; val q = Keys.poseAt(p, k, t.toDouble()); return p.copy(x = q.x, y = q.y, scale = q.scale, rot = q.rot, alpha = q.alpha) }

    /** Moves the selected item. If it has keyframes, the change lands on one at the playhead. */
    fun place(live: Boolean, n: Place) {
        val t = keyTime()
        fun put(p: Place, k: List<Key>): Pair<Place, List<Key>> = if (k.isEmpty() || t == null) n to k else p.copy(flipX = n.flipX, flipY = n.flipY) to Keys.put(k, t, n)
        when (project.layer(sel)) {
            is TextLayer -> text(live) { l -> val (a, b) = put(l.place, l.keys); l.copy(place = a, keys = b) }
            is ShapeLayer -> shape(live) { l -> val (a, b) = put(l.place, l.keys); l.copy(place = a, keys = b) }
            else -> clip(live) { c -> val (a, b) = put(c.place, c.keys); c.copy(place = a, keys = b) }
        }
    }

    val canKey: Boolean get() = placed() != null && keyTime() != null
    val onKey: Boolean get() { val (_, k) = placed() ?: return false; return Keys.near(k, keyTime() ?: return false) != null }
    fun toggleKey() {
        val t = keyTime() ?: return; val p = place ?: return
        when (project.layer(sel)) { is TextLayer -> text { it.copy(keys = Keys.toggle(it.keys, t, p)) }; is ShapeLayer -> shape { it.copy(keys = Keys.toggle(it.keys, t, p)) }; else -> clip { it.copy(keys = Keys.toggle(it.keys, t, p)) } }
    }

    fun fill() { val c = clip ?: return; val k = Fit.cover(c, project.canvas.ratio); val p = place ?: return; place(false, if (p.scale in (k * .99f)..(k * 1.01f) && p.x == .5f && p.y == .5f) p.copy(x = .5f, y = .5f, scale = 1f, rot = 0f) else p.copy(x = .5f, y = .5f, scale = k, rot = 0f)) }

    // ---- quick actions ----

    fun split() {
        val id = sel ?: project.main.getOrNull(project.mainAt(now))?.id ?: return
        val q = Edits.split(project, id, now)
        if (q == null) message = "Move the playhead a little further into the item to split it." else { val i = q.main.indexOfFirst { it.id == id }; commit(q); if (sel != null) sel = if (i >= 0) q.main[i + 1].id else sel }
    }

    fun remove() { join?.let { i -> commit(project.copy(main = project.main.mapIndexed { k, c -> if (k == i) c.copy(transition = null) else c })); return }; val id = sel ?: return; panel = null; val next = (picked as? Picked.OnMain)?.index; commit(Edits.remove(project, id)); sel = null; if (next != null && project.main.isEmpty()) atMs = 0.0 }
    fun duplicate() { val id = sel ?: return; val (p, n) = Edits.duplicate(project, id); commit(p); sel = n }
    fun lockIt() { val id = sel ?: return; project.layer(id)?.let { l -> commit(project.copy(layers = project.layers.map { if (it.id == id) it.lock(!l.locked) else it })) } ?: sound { it.copy(locked = !it.locked) } }
    fun restack(up: Boolean) { val l = project.layer(sel) ?: return; val top = project.layers.maxOf { it.lane }; val lane = if (up) top + 1 else 0; val rest = project.layers.filter { it.id != l.id }.map { if (up) it else it.shiftTo(it.atMs, it.lane + 1) }; commit(project.copy(layers = Edits.spread(rest + l.shiftTo(l.atMs, lane)))) }
    fun toOverlay() { val id = sel ?: return; if (project.main.size < 2) { message = "The main track needs at least one clip. Add another first."; return }; commit(Edits.toOverlay(project, id)); sel = id }
    fun toMain() { val id = sel ?: return; commit(Edits.toMain(project, id)); sel = id }
    fun liftSound() { val id = sel ?: return; val q = Edits.liftSound(project, id); if (q == project) message = "This clip has no sound to lift, or uses a speed curve." else { commit(q); sel = q.audio.last().id } }

    fun transition(i: Int, t: Transition?, everywhere: Boolean = false) = commit(relap(project.main.mapIndexed { k, c -> if (k == i || everywhere && k < project.main.lastIndex) c.copy(transition = t) else c }))
    private fun relap(main: List<Clip>) = Edits.relink(project, project.copy(main = main))

    fun freeze() {
        val c = (picked as? Picked.OnMain)?.clip ?: return
        if (c.media.kind != MediaKind.VIDEO) return
        val src = c.time.srcAt(atMs - project.startOf(c.id)); val at = now
        viewModelScope.launch {
            val f = File(app.projects.media(project.id), "${newId()}.jpg")
            val m = withContext(Dispatchers.IO) { runCatching {
                MediaMetadataRetriever().use { r -> r.setDataSource(app, Uri.parse(c.media.uri)); r.getFrameAtTime((src * 1000).toLong(), MediaMetadataRetriever.OPTION_CLOSEST)!!.let { b -> f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }; Media(Uri.fromFile(f).toString(), MediaKind.PHOTO, 0, b.width, b.height, false, "Still") } }
            }.getOrNull() }
            if (m == null) message = "This moment could not be frozen." else commit(Edits.freeze(project, c.id, at, m))
        }
    }

    // ---- smart tools ----

    private fun with(t: Tools.Tool, then: () -> Unit) { if (app.tools.has(t)) then() else wantTool = t to then }
    fun fetchTool() { val (t, then) = wantTool ?: return; wantTool = null; app.jobs.start(JobKind.TOOL, t.name, project.id, done = { if (it.state == JobState.DONE) then() else if (it.state == JobState.FAILED) message = it.problem }) { go -> app.tools.download(t, go) } }

    val job: Job? get() = app.jobs.all.lastOrNull { it.state == JobState.RUNNING && it.kind != JobKind.EXPORT && it.kind != JobKind.UPDATE }

    fun clean(on: Boolean) { if (!on) { val u = heardUri; heard { it.copy(clean = false) }; if (u != null) app.pcm.stop(u, Sound(clean = true)) } else with(Tools.CLEAN) { heardUri?.let { u -> app.pcm.retry(u, Sound(clean = true)) }; heard { it.copy(clean = true) } } }

    fun reverse() {
        val c = clip ?: return
        if (c.media.kind == MediaKind.PHOTO) { message = "A photo has no direction to reverse."; return }
        if (c.origin != null) { commit(Edits.reverse(project, c.id, null)); return }
        val id = project.id; val f = File(app.projects.media(id), "${newId()}-reversed.mp4")
        preview.rest()
        app.jobs.start(JobKind.REVERSE, "", id, done = { j ->
            if (j.state == JobState.DONE && project.id == id && project.clip(c.id) != null) { val ms = j.result as Long; commit(Edits.reverse(project, c.id, c.media.copy(uri = Uri.fromFile(f).toString(), durMs = ms))); warm(project) } else if (j.state == JobState.FAILED) message = j.problem
        }) { go -> Exporter(app, app.library, app.fonts, app.pcm, app.masks).reverse(c.media.uri, c.inMs, c.outMs, c.media.w, c.media.h, c.media.sound, f.path, go) }
    }

    fun cutout() {
        val c = clip ?: return
        if (c.cutout != null) { clip { it.copy(cutout = null) }; return }
        val id = project.id; val f = File(app.projects.media(id), "${newId()}.mask")
        app.jobs.start(JobKind.CUTOUT, "", id, done = { j -> if (j.state == JobState.DONE && project.id == id) commit(Edits.editClip(project, c.id) { it.copy(cutout = f.path) }) else if (j.state == JobState.FAILED) message = j.problem }) { go ->
            // A little past both ends, so trimming outwards later still has a mask.
            app.masks.make(app.library, app.fonts, c.media.uri, c.media.kind == MediaKind.PHOTO, max(0, c.inMs - 1000), if (c.media.kind == MediaKind.PHOTO) 1 else min(c.media.durMs, c.outMs + 1000), f, go)
        }
    }

    fun findBeats() {
        val a = project.sound(sel) ?: return
        viewModelScope.launch {
            val r = withContext(Dispatchers.Default) { val s = app.pcm.open(a.uri, Sound()); while (!app.pcm.ready(a.uri) && app.pcm.problem(a.uri, Sound()) == null) delay(60); s?.let { Beats.find(app.pcm.open(a.uri, Sound())!!) } }
            if (r == null || r.beats.size < 4) message = "No steady beat was found in this sound." else commit(Edits.editAudio(project, a.id) { it.copy(beats = r.beats) })
        }
    }

    /** Marks a beat by hand without interrupting playback. */
    fun beat(id: String, t: Long) { val p = Edits.editAudio(project, id) { it.copy(beats = (it.beats.filter { b -> kotlin.math.abs(b - t) > 90 } + t).sorted()) }; undo.addLast(base); redo.clear(); base = p; project = p; canUndo = true; canRedo = false; preview.show(p); save() }

    fun silences(c: Clip, gap: Long): List<LongRange>? = app.pcm.levels(c.media.uri)?.let { Silence.keep(it, c.inMs, c.outMs, gap) }
    fun cutSilences(gap: Long) { val c = (picked as? Picked.OnMain)?.clip ?: return; val k = silences(c, gap) ?: return; commit(Edits.keepOnly(project, c.id, k)); panel = null }

    fun autoAdjust() {
        val c = clip ?: return; val i = project.main.indexOfFirst { it.id == c.id }
        val src = c.time.srcAt((atMs - if (i >= 0) project.startOf(i) else project.layer(c.id)?.atMs ?: 0).coerceIn(0.0, c.lenMs.toDouble()))
        preview.grabClip(c, src, 160) { b -> if (b != null) { val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height); val a = Grade.auto(px); look { it.copy(adjust = it.adjust.copy(exposure = a.exposure, contrast = a.contrast, shadows = a.shadows, highlights = a.highlights, blacks = a.blacks, vibrance = a.vibrance, warmth = a.warmth)) } } }
    }

    // ---- captions ----

    fun makeCaptions(world: Boolean, fillers: Boolean) = with(if (world) Tools.WORLD else Tools.ENGLISH) {
        val p = project.copy(audio = project.audio.filter { it.kind == AudioKind.VOICE }, layers = project.layers.filterIsInstance<Overlay>())
        if (p.main.none { it.media.sound } && p.audio.isEmpty() && p.layers.none { (it as Overlay).clip.media.sound }) { message = "There is no speech in this project yet."; return@with }
        val id = project.id; val t = if (world) Tools.WORLD else Tools.ENGLISH; val words = project.captionStyle.maxWords
        app.jobs.start(JobKind.CAPTIONS, "", id, done = { j ->
            @Suppress("UNCHECKED_CAST") val w = j.result as? List<Word>
            if (j.state == JobState.DONE && project.id == id) { if (w.isNullOrEmpty()) message = "No speech was found." else { commit(project.copy(captions = Speech.phrases(w, words))); panel = Panel.CAPTIONS } } else if (j.state == JobState.FAILED) message = j.problem
        }) { go ->
            if (!app.pcm.await(p) { go(it * .1f) }) throw Cancelled()
            val mixer = Mixer({ u, s -> app.pcm.open(u, s) }, { null }).apply { load(p) }
            val total = p.totalMs
            val track = object : Pcm {
                override val frames = total * FRAMES_PER_MS
                override fun read(from: Long, n: Int, out: ShortArray, at: Int) { var i = 0; val b = FloatArray(4800 * 2); while (i < n) { val m = min(4800, n - i); if (from + i + m <= 0) b.fill(0f) else mixer.render(from + i, m, b); for (k in 0 until m * 2) out[at + i * 2 + k] = (b[k].coerceIn(-1f, 1f) * 32767).toInt().toShort(); i += m } }
            }
            val meter = LevelMeter(); val b = ShortArray(4800 * 2); var f = 0L
            while (f < track.frames) { val m = min(4800L, track.frames - f).toInt(); track.read(f, m, b); meter.add(b, m); f += m }
            val (model, tokens) = app.tools.file(t)!!
            val found = Captioner(model, tokens, if (world) SpeechKind.MANY_LANGUAGES else SpeechKind.ENGLISH, 4).use { it.run(track, meter.levels, total) { q -> go(.12f + .88f * q) } }
            if (!go(1f)) throw Cancelled()
            if (fillers) found else Speech.withoutFillers(found)
        }
    }

    fun captionStyle(live: Boolean = false, f: (CaptionStyle) -> CaptionStyle) {
        val s = f(project.captionStyle)
        val p = project.copy(captionStyle = s, captions = if (s.maxWords != project.captionStyle.maxWords) Speech.regroup(project.captions, s.maxWords) else project.captions)
        if (live) draft(p) else { app.settings.captionPreset = s.preset; commit(p) }
    }
    fun retext(id: String, text: String) = commit(project.copy(captions = project.captions.mapNotNull { if (it.id == id) Speech.retext(it, text) else it }))
    fun strong(id: String, word: Int) = commit(project.copy(captions = project.captions.map { c -> if (c.id == id) c.copy(words = c.words.mapIndexed { i, w -> if (i == word) w.copy(strong = !w.strong) else w }) else c }))
    fun splitCaption(id: String, word: Int) = commit(project.copy(captions = project.captions.flatMap { c -> if (c.id == id && word in 1 until c.words.size) listOf(c.copy(words = c.words.take(word)), Caption(newId(), c.words.drop(word))) else listOf(c) }))
    fun joinCaption(id: String) { val i = project.captions.indexOfFirst { it.id == id }; val n = project.captions.getOrNull(i + 1) ?: return; commit(project.copy(captions = project.captions.take(i) + project.captions[i].let { it.copy(words = it.words + n.words) } + project.captions.drop(i + 2))) }

    fun importSrt(u: Uri) = viewModelScope.launch {
        val c = withContext(Dispatchers.IO) { runCatching { Srt.read(app.contentResolver.openInputStream(u)!!.use { it.readBytes().decodeToString() }) }.getOrDefault(emptyList()) }
        if (c.isEmpty()) message = "No captions were found in that file." else commit(project.copy(captions = c))
    }

    // ---- finishing ----

    fun saveFrame() = preview.grab(atMs, 1080) { b ->
        if (b == null) { message = "This frame could not be saved."; return@grab }
        app.scope.launch(Dispatchers.IO) {
            val ok = runCatching { put(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "${fileName(project.name)}.jpg", "image/jpeg", Environment.DIRECTORY_PICTURES) { u -> app.contentResolver.openOutputStream(u)!!.use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) } } }.isSuccess
            withContext(Dispatchers.Main) { message = if (ok) "Saved to Pictures, Pocket Editor." else "This frame could not be saved." }
        }
    }

    /** The picture kept for the home screen. */
    fun cover(): Bitmap? = runCatching { BitmapFactory.decodeFile(app.projects.cover(project.id).path) }.getOrNull()
    fun setCover() { commit(project.copy(coverMs = now)); message = "This frame is now the cover." }

    private fun fileName(n: String) = n.replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().ifEmpty { "Video" }

    private fun put(where: Uri, name: String, type: String, folder: String, write: (Uri) -> Unit): Uri {
        val r = app.contentResolver
        val u = r.insert(where, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, type); put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Pocket Editor"); put(MediaStore.MediaColumns.IS_PENDING, 1) }) ?: throw IOException("Your gallery did not accept the file.")
        try { write(u); r.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) } catch (e: Throwable) { runCatching { r.delete(u, null, null) }; throw e }
        return u
    }

    /** Deletes half-made videos that an interrupted export left in the gallery's folder. Android would keep them for a week. */
    private fun sweep() {
        if (Build.VERSION.SDK_INT < 30) return
        for (where in listOf(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)) runCatching {
            val only = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_ONLY); putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.OWNER_PACKAGE_NAME} = ?"); putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(app.packageName)) }
            app.contentResolver.query(where, arrayOf(MediaStore.MediaColumns._ID), only, null)?.use { c -> while (c.moveToNext()) app.contentResolver.delete(ContentUris.withAppendedId(where, c.getLong(0)), null, null) }
        }
    }

    val exportJob: Job? get() = app.jobs.all.lastOrNull { it.kind == JobKind.EXPORT && it.project == project.id }

    fun export(spec: ExportSpec) {
        val p = project
        if (!spec.soundOnly) app.settings.export = spec
        val need = spec.bytes(p) + 60_000_000
        if (app.filesDir.usableSpace < need) { message = "This export needs about ${need / 1_000_000} MB, and the phone has ${app.filesDir.usableSpace / 1_000_000} MB free."; return }
        preview.grab(p.coverMs.toDouble().coerceAtMost(p.totalMs.toDouble()), 480) { pic ->
            val cover = pic ?: cover()
            preview.rest()
            app.jobs.start(JobKind.EXPORT, p.name, p.id, cover) { go ->
                val t0 = System.currentTimeMillis()
                val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HHmmss", java.util.Locale.US).format(java.util.Date())
                var done: Exporter.Done? = null
                val type = if (spec.soundOnly) "audio/mp4" else "video/mp4"
                val u = put(if (spec.soundOnly) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "${fileName(p.name)} $stamp.${if (spec.soundOnly) "m4a" else "mp4"}", type, if (spec.soundOnly) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES) { out ->
                    app.contentResolver.openFileDescriptor(out, "rw")!!.use { fd -> done = Exporter(app, app.library, app.fonts, app.pcm, app.masks).run(p, spec, fd.fileDescriptor, go) }
                }
                val size = runCatching { app.contentResolver.openFileDescriptor(u, "r")!!.use { it.statSize } }.getOrDefault(0)
                Exported(u, done!!.w, done!!.h, size, done!!.ms, System.currentTimeMillis() - t0, spec.soundOnly)
            }
        }
    }

    override fun onCleared() { preview.close() }
}
