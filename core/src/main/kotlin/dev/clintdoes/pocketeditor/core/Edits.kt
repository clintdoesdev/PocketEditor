package dev.clintdoes.pocketeditor.core

import kotlin.math.abs
import kotlin.math.roundToLong

enum class Edge { START, END }

/** Every change the editor can make, as plain functions from one project to the next. */
object Edits {

    // ---- main track ----

    /** Where new clips go: at the nearest cut to the playhead. */
    fun insertIndex(p: Project, ms: Long): Int {
        val i = p.mainAt(ms)
        if (i < 0) return 0
        return if (ms - p.startOf(i) < p.main[i].lenMs / 2 && ms > 0 || ms == 0L && i == 0 && p.main.isEmpty()) i else i + 1
    }

    fun insert(p: Project, clips: List<Clip>, index: Int): Project =
        relink(p, p.copy(main = p.main.take(index) + clips + p.main.drop(index)))

    fun moveMain(p: Project, id: String, to: Int): Project {
        val i = p.main.indexOfFirst { it.id == id }
        if (i < 0) return p
        val j = to.coerceIn(0, p.main.lastIndex)
        if (i == j) return p
        return relink(p, p.copy(main = p.main.toMutableList().apply { add(j, removeAt(i)) }))
    }

    /**
     * Keeps text, overlays and sounds with the picture they were placed on when the main track changes.
     * Each one goes with the clip it covers most of. Layers over the whole video keep covering all of it.
     */
    fun relink(old: Project, new: Project): Project {
        if (old.main.isEmpty() || old.main == new.main) return new
        fun shift(at: Long, i: Int): Long {
            val c = old.main[i]
            val src = c.time.srcAt((at - old.startOf(i)).toDouble())
            val same = new.main.withIndex().filter { (_, n) -> n.id == c.id || n.media.uri == c.media.uri }
            val j = (same.find { (_, n) -> n.id == c.id && src >= n.inMs - 1 && src <= n.outMs + 1 }
                ?: same.find { (_, n) -> src >= n.inMs - 1 && src <= n.outMs + 1 }
                ?: same.find { (_, n) -> n.id == c.id })?.index
            // The clip is gone: stay at the cut where it used to be.
            if (j == null) return minOf(new.main.indices.firstOrNull { new.main[it].id == old.main.getOrNull(i + 1)?.id }?.let { new.startOf(it) } ?: new.totalMs, maxOf(0, new.totalMs - MIN_MS)).coerceAtLeast(0)
            return new.startOf(j) + new.main[j].time.localAt(src).roundToLong()
        }
        fun along(at: Long, end: Long): Long {
            if (at >= old.totalMs) return (at + new.totalMs - old.totalMs).coerceAtLeast(0)
            val i = old.main.indices.reversed().maxBy { minOf(end, old.startOf(it) + old.main[it].lenMs) - maxOf(at, old.startOf(it)) }
            val from = maxOf(at, old.startOf(i))
            return (at + shift(from, i) - from).coerceAtLeast(0)
        }
        fun whole(at: Long, end: Long) = at <= 60 && end >= old.totalMs - 60
        // With a single clip there is no telling a title on that clip from a title over everything, except for these two.
        fun always(l: Layer) = l is ShapeLayer && l.kind == ShapeKind.PROGRESS || l is LookLayer && l.look.fx.isEmpty()
        return new.copy(
            layers = spread(new.layers.map { l -> if (l.locked) l else if (whole(l.atMs, l.endMs) && (old.main.size > 1 || always(l))) l.shiftTo(0).lengthTo(new.totalMs) else l.shiftTo(along(l.atMs, l.endMs)) }),
            audio = new.audio.map { a -> if (a.locked || a.kind == AudioKind.MUSIC || old.main.size > 1 && whole(a.atMs, a.endMs)) a else a.copy(atMs = along(a.atMs, a.endMs)) },
            captions = follow(old, new),
        )
    }

    /** Moves every caption with the words it was written from. Words that were cut out of the footage go with it. */
    private fun follow(old: Project, new: Project): List<Caption> {
        if (new.captions.isEmpty()) return new.captions
        fun word(w: Word): Word? {
            val i = old.main.indices.lastOrNull { old.startOf(it) <= w.startMs } ?: return null
            val c = old.main[i]
            val from = c.time.srcAt((w.startMs - old.startOf(i)).toDouble())
            val to = c.time.srcAt((w.endMs - old.startOf(i)).toDouble())
            fun holds(n: Clip) = from >= n.inMs - 1 && from < n.outMs
            val j = new.main.indices.firstOrNull { new.main[it].id == c.id && holds(new.main[it]) } ?: new.main.indices.firstOrNull { new.main[it].media.uri == c.media.uri && holds(new.main[it]) } ?: return null
            val n = new.main[j]
            val a = new.startOf(j) + n.time.localAt(from).roundToLong()
            return w.copy(startMs = a, endMs = maxOf(a + 60, new.startOf(j) + n.time.localAt(to).roundToLong()))
        }
        return new.captions.flatMap { cap ->
            // Words that end up far apart, or in another order, become separate captions.
            val runs = ArrayList<ArrayList<Word>>()
            for (w in cap.words.mapNotNull(::word)) { val last = runs.lastOrNull()?.last(); if (last == null || w.startMs < last.startMs || w.startMs - last.endMs > 1500) runs += arrayListOf(w) else runs.last() += w }
            runs.mapIndexed { k, r -> Caption(if (k == 0) cap.id else newId(), r) }
        }.sortedBy { it.atMs }
    }

    // ---- layers ----

    fun Layer.shiftTo(at: Long, lane: Int = this.lane): Layer = when (this) {
        is Overlay -> copy(atMs = at, lane = lane)
        is TextLayer -> copy(atMs = at, lane = lane)
        is ShapeLayer -> copy(atMs = at, lane = lane)
        is LookLayer -> copy(atMs = at, lane = lane)
    }

    fun Layer.lengthTo(len: Long): Layer = when (this) {
        is Overlay -> this
        is TextLayer -> copy(lenMs = len)
        is ShapeLayer -> copy(lenMs = len)
        is LookLayer -> copy(lenMs = len)
    }

    fun Layer.lock(on: Boolean): Layer = when (this) {
        is Overlay -> copy(locked = on)
        is TextLayer -> copy(locked = on)
        is ShapeLayer -> copy(locked = on)
        is LookLayer -> copy(locked = on)
    }

    private fun Layer.withNewId(): Layer = when (this) {
        is Overlay -> copy(clip = clip.copy(id = newId()))
        is TextLayer -> copy(id = newId())
        is ShapeLayer -> copy(id = newId())
        is LookLayer -> copy(id = newId())
    }

    /** The lowest lane in front of everything already showing in this stretch of time. */
    fun topLane(p: Project, at: Long, len: Long, except: String? = null): Int =
        (p.layers.filter { it.id != except && it.atMs < at + len && it.endMs > at }.maxOfOrNull { it.lane } ?: -1) + 1

    /** Moves anything that now overlaps up a lane, keeping the order from back to front. */
    fun spread(layers: List<Layer>): List<Layer> {
        val done = ArrayList<Layer>()
        for (l in layers.sortedWith(compareBy({ it.lane }, { it.atMs }))) {
            var lane = l.lane
            while (done.any { it.lane == lane && it.atMs < l.endMs && it.endMs > l.atMs }) lane++
            done += if (lane == l.lane) l else l.shiftTo(l.atMs, lane)
        }
        // Drop empty lanes.
        val used = done.map { it.lane }.distinct().sorted()
        return done.map { l -> val k = used.indexOf(l.lane); if (k == l.lane) l else l.shiftTo(l.atMs, k) }
    }

    fun spreadAudio(list: List<AudioClip>): List<AudioClip> {
        val done = ArrayList<AudioClip>()
        for (a in list.sortedWith(compareBy({ it.lane }, { it.atMs }))) {
            var lane = a.lane
            while (done.any { it.lane == lane && it.atMs < a.endMs && it.endMs > a.atMs }) lane++
            done += a.copy(lane = lane)
        }
        val used = done.map { it.lane }.distinct().sorted()
        return done.map { it.copy(lane = used.indexOf(it.lane)) }
    }

    fun add(p: Project, l: Layer): Project = p.copy(layers = spread(p.layers + l.shiftTo(l.atMs, topLane(p, l.atMs, l.lenMs))))
    fun add(p: Project, a: AudioClip): Project = p.copy(audio = spreadAudio(p.audio + a))

    fun moveLayer(p: Project, id: String, at: Long, lane: Int): Project {
        val l = p.layer(id) ?: return p
        val rest = p.layers.filter { it.id != id }
        val target = lane.coerceAtLeast(0)
        // Dropping onto something puts the moved item just above it.
        val hit = rest.any { it.lane == target && it.atMs < at + l.lenMs && it.endMs > at }
        val pushed = if (hit) rest.map { if (it.lane > target) it.shiftTo(it.atMs, it.lane + 1) else it } else rest
        return p.copy(layers = spread(pushed + l.shiftTo(at.coerceAtLeast(0), if (hit) target + 1 else target)))
    }

    fun moveAudio(p: Project, id: String, at: Long, lane: Int): Project =
        p.copy(audio = spreadAudio(p.audio.map { if (it.id == id) it.copy(atMs = at.coerceAtLeast(0), lane = lane.coerceAtLeast(0)) else it }))

    // ---- shared ----

    fun editClip(p: Project, id: String, f: (Clip) -> Clip): Project {
        val i = p.main.indexOfFirst { it.id == id }
        if (i >= 0) {
            val n = f(p.main[i])
            val q = p.copy(main = p.main.toMutableList().apply { set(i, n) })
            return if (n.lenMs != p.main[i].lenMs) relink(p, q) else q
        }
        return p.copy(layers = p.layers.map { if (it is Overlay && it.clip.id == id) it.copy(clip = f(it.clip)) else it })
    }

    inline fun <reified T : Layer> editLayer(p: Project, id: String, f: (T) -> T): Project =
        p.copy(layers = p.layers.map { if (it.id == id && it is T) f(it) else it })

    fun editAudio(p: Project, id: String, f: (AudioClip) -> AudioClip): Project =
        p.copy(audio = p.audio.map { if (it.id == id) f(it) else it })

    fun remove(p: Project, id: String): Project = when {
        p.main.any { it.id == id } -> relink(p, p.copy(main = p.main.filter { it.id != id }))
        p.layers.any { it.id == id } -> p.copy(layers = spread(p.layers.filter { it.id != id }))
        p.audio.any { it.id == id } -> p.copy(audio = spreadAudio(p.audio.filter { it.id != id }))
        else -> p.copy(captions = p.captions.filter { it.id != id })
    }

    /** Returns the project and the id of the copy. */
    fun duplicate(p: Project, id: String): Pair<Project, String> {
        val i = p.main.indexOfFirst { it.id == id }
        if (i >= 0) {
            val c = p.main[i].copy(id = newId(), transition = null)
            return insert(p, listOf(c), i + 1) to c.id
        }
        p.layer(id)?.let { l -> val c = l.withNewId().shiftTo(l.endMs); return add(p, c) to c.id }
        p.sound(id)?.let { a -> val c = a.copy(id = newId(), atMs = a.endMs); return add(p, c) to c.id }
        return p to id
    }

    // ---- cutting ----

    fun splitClip(c: Clip, localMs: Long): Pair<Clip, Clip>? {
        if (localMs < MIN_MS || c.lenMs - localMs < MIN_MS) return null
        val src = c.time.srcAt(localMs.toDouble()).roundToLong().coerceIn(c.inMs + 1, c.outMs - 1)
        val u = (src - c.inMs).toFloat() / (c.outMs - c.inMs)
        fun part(from: Float, to: Float): List<CurvePoint> {
            if (c.curve.size < 2) return emptyList()
            val inner = c.curve.filter { it.x > from + 1e-3f && it.x < to - 1e-3f }.map { CurvePoint((it.x - from) / (to - from), it.y) }
            return listOf(CurvePoint(0f, TimeMap.speedOn(c.curve, from).toFloat())) + inner + CurvePoint(1f, TimeMap.speedOn(c.curve, to).toFloat())
        }
        val a = c.copy(outMs = src, curve = part(0f, u), transition = null, motion = c.motion.copy(exit = null), sound = c.sound.copy(fadeOutMs = 0))
        val b = c.copy(id = newId(), inMs = src, curve = part(u, 1f), motion = c.motion.copy(enter = null), sound = c.sound.copy(fadeInMs = 0))
        return a to b
    }

    /** Splits the item [id] at a timeline position. Null when there is nothing to cut there. */
    fun split(p: Project, id: String, ms: Long): Project? {
        val i = p.main.indexOfFirst { it.id == id }
        if (i >= 0) {
            val (a, b) = splitClip(p.main[i], ms - p.startOf(i)) ?: return null
            return relink(p, p.copy(main = p.main.take(i) + a + b + p.main.drop(i + 1)))
        }
        p.layer(id)?.let { l ->
            val cut = ms - l.atMs
            if (cut < MIN_MS || l.lenMs - cut < MIN_MS) return null
            val pair: Pair<Layer, Layer> = when (l) {
                is Overlay -> { val (a, b) = splitClip(l.clip, cut) ?: return null; l.copy(clip = a) to l.copy(clip = b, atMs = ms) }
                is TextLayer -> l.copy(lenMs = cut, motion = l.motion.copy(exit = null)) to l.copy(id = newId(), atMs = ms, lenMs = l.lenMs - cut, motion = l.motion.copy(enter = null), keys = l.keys.map { it.copy(t = it.t - cut) })
                is ShapeLayer -> l.copy(lenMs = cut, motion = l.motion.copy(exit = null)) to l.copy(id = newId(), atMs = ms, lenMs = l.lenMs - cut, drawOn = false, motion = l.motion.copy(enter = null), keys = l.keys.map { it.copy(t = it.t - cut) })
                is LookLayer -> l.copy(lenMs = cut) to l.copy(id = newId(), atMs = ms, lenMs = l.lenMs - cut)
            }
            return p.copy(layers = spread(p.layers.filter { it.id != id } + pair.first + pair.second))
        }
        p.sound(id)?.let { a ->
            val cut = ms - a.atMs
            if (cut < MIN_MS || a.lenMs - cut < MIN_MS) return null
            val src = a.inMs + (cut * a.speed).roundToLong()
            return p.copy(audio = spreadAudio(p.audio.filter { it.id != id } +
                a.copy(outMs = src, sound = a.sound.copy(fadeOutMs = 0)) +
                a.copy(id = newId(), inMs = src, atMs = ms, sound = a.sound.copy(fadeInMs = 0))))
        }
        return null
    }

    fun trimClip(c: Clip, edge: Edge, deltaMs: Long): Clip {
        val src = (deltaMs * c.speed).roundToLong()
        val min = (MIN_MS * c.speed).roundToLong().coerceAtLeast(1)
        // A photo has no end, so it can always be made longer.
        val far = if (c.media.kind == MediaKind.PHOTO) Long.MAX_VALUE / 4 else c.media.durMs
        return if (c.media.kind == MediaKind.PHOTO) c.copy(outMs = (c.outMs + if (edge == Edge.START) -src else src).coerceIn(c.inMs + min, far))
        else if (edge == Edge.START) c.copy(inMs = (c.inMs + src).coerceIn(0, c.outMs - min))
        else c.copy(outMs = (c.outMs + src).coerceIn(c.inMs + min, far))
    }

    /** Moves one edge of any item by [deltaMs] of timeline time, stopping at the end of the footage. */
    fun trim(p: Project, id: String, edge: Edge, deltaMs: Long): Project {
        if (p.main.any { it.id == id }) return editClip(p, id) { trimClip(it, edge, deltaMs) }
        p.layer(id)?.let { l ->
            if (l is Overlay) {
                val c = trimClip(l.clip, edge, deltaMs)
                return p.copy(layers = p.layers.map { if (it.id == id) l.copy(clip = c, atMs = if (edge == Edge.START) (l.endMs - c.lenMs).coerceAtLeast(0) else l.atMs) else it })
            }
            val at = if (edge == Edge.START) (l.atMs + deltaMs).coerceIn(0, l.endMs - MIN_MS) else l.atMs
            val end = if (edge == Edge.END) (l.endMs + deltaMs).coerceAtLeast(l.atMs + MIN_MS) else l.endMs
            return p.copy(layers = p.layers.map { if (it.id == id) l.shiftTo(at).lengthTo(end - at) else it })
        }
        return editAudio(p, id) { a ->
            val src = (deltaMs * a.speed).roundToLong()
            val min = (MIN_MS * a.speed).roundToLong().coerceAtLeast(1)
            if (edge == Edge.START) {
                val lowest = maxOf(0L, a.inMs - (a.atMs * a.speed).roundToLong())
                val n = (a.inMs + src).coerceIn(lowest, a.outMs - min)
                a.copy(inMs = n, atMs = a.atMs + ((n - a.inMs) / a.speed).roundToLong())
            } else a.copy(outMs = (a.outMs + src).coerceIn(a.inMs + min, a.durMs))
        }
    }

    // ---- bigger moves ----

    fun toOverlay(p: Project, id: String): Project {
        val i = p.main.indexOfFirst { it.id == id }
        if (i < 0 || p.main.size < 2) return p
        val at = p.startOf(i)
        val c = p.main[i].copy(transition = null, place = p.main[i].place.copy(scale = .5f))
        val q = relink(p, p.copy(main = p.main.filter { it.id != id }))
        // The clip plays on where it was, so what is said in it stays too.
        val said = p.captions.filter { it.atMs >= at && it.atMs < at + p.main[i].lenMs }
        return add(q.copy(captions = (q.captions + said).sortedBy { it.atMs }), Overlay(c, at.coerceAtMost((q.totalMs - MIN_MS).coerceAtLeast(0))))
    }

    fun toMain(p: Project, id: String): Project {
        val o = p.layer(id) as? Overlay ?: return p
        val q = p.copy(layers = spread(p.layers.filter { it.id != id }))
        return insert(q, listOf(o.clip.copy(place = Place())), insertIndex(q, o.atMs))
    }

    /** Puts a still in the middle of a clip. */
    fun freeze(p: Project, id: String, ms: Long, still: Media, lenMs: Long = 2000): Project {
        val i = p.main.indexOfFirst { it.id == id }
        if (i < 0) return p
        val c = p.main[i]
        val photo = c.copy(id = newId(), media = still, inMs = 0, outMs = lenMs, speed = 1f, curve = emptyList(), keys = emptyList(),
            motion = Motion(), transition = null, sound = Sound(), origin = null, cutout = null)
        val cut = splitClip(c, ms - p.startOf(i))
        val parts = if (cut != null) listOf(cut.first, photo, cut.second) else if (ms - p.startOf(i) < c.lenMs / 2) listOf(photo, c) else listOf(c, photo)
        return relink(p, p.copy(main = p.main.take(i) + parts + p.main.drop(i + 1)))
    }

    /** Lifts a clip's sound onto its own track. */
    fun liftSound(p: Project, id: String): Project {
        val c = p.clip(id) ?: return p
        if (!c.media.sound || c.curve.isNotEmpty()) return p
        val at = p.startOf(id).takeIf { it >= 0 } ?: p.layer(id)?.atMs ?: return p
        val a = AudioClip(newId(), c.media.uri, c.media.name.ifEmpty { "Clip sound" }, AudioKind.VOICE, c.media.durMs, c.inMs, c.outMs, at, speed = c.speed, sound = c.sound)
        return add(editClip(p, id) { it.copy(sound = it.sound.copy(volume = 0f)) }, a)
    }

    /** Keeps only the given stretches of source time. Used to remove silences. */
    fun keepOnly(p: Project, id: String, keep: List<LongRange>): Project {
        val i = p.main.indexOfFirst { it.id == id }
        if (i < 0) return p
        val c = p.main[i]
        val parts = keep.mapNotNull { r ->
            val a = maxOf(r.first, c.inMs)
            val b = minOf(r.last, c.outMs)
            if (b - a < MIN_MS) null else c.copy(inMs = a, outMs = b, transition = null, curve = emptyList())
        }
        if (parts.isEmpty()) return p
        val named = parts.mapIndexed { k, x ->
            x.copy(id = if (k == 0) c.id else newId(), transition = if (k == parts.lastIndex) c.transition else null,
                motion = x.motion.copy(enter = c.motion.enter.takeIf { k == 0 }, exit = c.motion.exit.takeIf { k == parts.lastIndex }))
        }
        return relink(p, p.copy(main = p.main.take(i) + named + p.main.drop(i + 1)))
    }

    /** Shortens or lengthens clips so every cut lands on a beat. */
    fun cutToBeats(p: Project): Project {
        val beats = p.beats
        if (beats.size < 2 || p.main.isEmpty()) return p
        var t = 0L
        val out = p.main.map { c0 ->
            val c = c0.copy(transition = null)
            val room = if (c.media.kind == MediaKind.PHOTO) Long.MAX_VALUE / 4 else ((c.media.durMs - c.inMs) / c.speed).toLong()
            val end = beats.filter { it - t >= 250 && it - t <= room }.minByOrNull { abs(it - (t + c.lenMs)) }
            val n = if (end == null || c.curve.isNotEmpty()) c else c.copy(outMs = (c.inMs + (end - t) * c.speed).roundToLong().coerceIn(c.inMs + 1, if (c.media.kind == MediaKind.PHOTO) Long.MAX_VALUE / 4 else c.media.durMs))
            t += n.lenMs
            n
        }
        return relink(p, p.copy(main = out))
    }

    /** Turns a clip round, or back again. [made] is the backwards file for the first case. */
    fun reverse(p: Project, id: String, made: Media?): Project = editClip(p, id) { c ->
        val o = c.origin
        if (o != null) c.copy(media = o.media, inMs = (o.outMs - c.outMs).coerceAtLeast(0), outMs = o.outMs - c.inMs, origin = null, cutout = null, keys = emptyList())
        else if (made != null) c.copy(media = made, inMs = 0, outMs = made.durMs, origin = Origin(c.media, c.inMs, c.outMs), cutout = null, keys = emptyList())
        else c
    }

    /** Timeline positions other things should stick to. */
    fun snapPoints(p: Project, except: String?): LongArray {
        val s = sortedSetOf(0L, p.totalMs)
        p.main.forEachIndexed { i, c -> if (c.id != except) { s += p.startOf(i); s += p.startOf(i) + c.lenMs } }
        p.layers.forEach { if (it.id != except) { s += it.atMs; s += it.endMs } }
        p.audio.forEach { if (it.id != except) { s += it.atMs; s += it.endMs } }
        p.beats.forEach { s += it }
        return s.toLongArray()
    }
}
