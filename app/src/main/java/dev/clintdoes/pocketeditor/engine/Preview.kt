package dev.clintdoes.pocketeditor.engine

import android.content.Context
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.opengl.EGLSurface
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.clintdoes.pocketeditor.core.Clip
import dev.clintdoes.pocketeditor.core.Fx
import dev.clintdoes.pocketeditor.core.Mixer
import dev.clintdoes.pocketeditor.core.Project
import dev.clintdoes.pocketeditor.core.RATE
import dev.clintdoes.pocketeditor.core.Scene
import dev.clintdoes.pocketeditor.core.Transition
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Plays the mix. Its position is the clock the picture follows, so the two cannot drift apart. */
private class Speaker(private val mixer: Mixer) {
    private var track: AudioTrack? = null
    private var thread: Thread? = null
    @Volatile private var live = false
    private var base = 0L
    private val stamp = AudioTimestamp()
    private var est = 0.0
    private var estAt = 0L

    @Volatile var mute = false

    fun start(fromMs: Double) {
        stop()
        val fmt = AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val size = max(AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT), RATE / 8 * 8)
        val t = AudioTrack.Builder().setAudioFormat(fmt).setBufferSizeInBytes(size)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()).build()
        track = t
        base = (fromMs * RATE / 1000).toLong()
        est = 0.0; estAt = 0L
        live = true
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buf = FloatArray(BLOCK * 2)
            var at = base
            var playing = false
            while (live) {
                synchronized(mixer) { mixer.render(at, BLOCK, buf) }
                if (mute) buf.fill(0f)
                at += BLOCK
                if (t.write(buf, 0, buf.size, AudioTrack.WRITE_BLOCKING) < 0) break
                if (!playing && at - base >= RATE / 25) { playing = true; runCatching { t.play() } }
            }
        }, "speaker").apply { start() }
    }

    fun stop() {
        live = false
        track?.let { runCatching { it.pause(); it.flush() } }
        thread?.join(400); thread = null
        track?.release(); track = null
    }

    /** Milliseconds on the timeline that are coming out of the speaker now. */
    fun ms(): Double {
        val t = track ?: return base * 1000.0 / RATE
        val now = System.nanoTime()
        val raw = if (t.getTimestamp(stamp) && stamp.framePosition > 0) stamp.framePosition + (now - stamp.nanoTime) * RATE / 1e9 else (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL).toDouble()
        if (estAt == 0L || raw <= 0) { est = max(0.0, raw); estAt = now }
        else {
            // Phones report the position in jumps. Run smoothly and lean gently towards what they say.
            est += (now - estAt) * RATE / 1e9; estAt = now
            val off = raw - est
            if (abs(off) > RATE * .09) est = raw else est += off * .08
        }
        return (base + est) * 1000 / RATE
    }
    private companion object { const val BLOCK = 960 }
}

/** The live picture and sound in the editor. Call from the main thread; the work happens on its own graphics thread. */
class Preview(private val ctx: Context, private val lib: Library, private val fonts: FontBook, private val pcm: PcmStore, private val masks: MaskStore) {
    var playing by mutableStateOf(false); private set
    var problem by mutableStateOf<String?>(null); private set
    /** Short side of the preview in pixels. */
    @Volatile var detail = 540
    var onEnd: () -> Unit = {}

    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("preview", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val gl = Handler(thread.looper)
    private val mixer = Mixer({ u, s -> pcm.open(u, s) }, { pcm.levels(it) })
    private val speaker = Speaker(mixer)

    // Shared with the graphics thread.
    @Volatile private var project = Project()
    @Volatile private var atMs = 0.0
    @Volatile private var scrubbing = false
    @Volatile private var rough = false
    @Volatile private var running = false
    @Volatile private var closed = false
    /** Something other than the video itself has changed. */
    @Volatile private var dirty = true

    // Graphics thread only.
    private var egl: Egl? = null
    private var renderer: Renderer? = null
    private var sources: Sources? = null
    private var window: EGLSurface? = null
    private var size = 0 to 0
    private var blankSince = 0L
    private var painted = false
    private var paintedAt = 0L
    /** The pictures in the last frame that was drawn. */
    private var seen: Map<String, Frame?> = emptyMap()

    private val drawTask = Runnable { paint() }
    private val tick = object : Choreographer.FrameCallback {
        override fun doFrame(n: Long) {
            if (!running) return
            Choreographer.getInstance().postFrameCallback(this)
            val t = speaker.ms()
            val total = project.totalMs
            if (t >= total) { running = false; atMs = total.toDouble(); speaker.stop(); dirty = true; main.post { playing = false; onEnd() }; paint(); return }
            atMs = t
            paint()
        }
    }

    init {
        gl.post {
            try { egl = Egl(); renderer = Renderer(lib, fonts) { masks.open(it) }; sources = Sources(ctx, 6) { nudge() } }
            catch (e: Exception) { Log.e(Renderer.TAG, "graphics", e); main.post { problem = e.message } }
        }
    }

    // ---- control ----

    val nowMs: Double get() = atMs

    /**
     * Starts drawing to a surface, or to the same one after its size changed. Making the drawing side again is the only
     * sure way to get buffers of the new size at once. The second picture covers phones that still hand out an old one.
     */
    fun attach(s: Surface, w: Int, h: Int) = gl.post {
        window?.let { egl?.drop(it) }
        window = egl?.window(s); size = w to h; painted = false; dirty = true
        paint()
        gl.postDelayed({ dirty = true; paint() }, 60)
    }
    /** Does not return until the surface is no longer in use. */
    fun detach() { val done = CountDownLatch(1); gl.post { window?.let { egl?.drop(it) }; window = null; done.countDown() }; done.await(1, TimeUnit.SECONDS) }

    /** [quick] is for changes while a finger is on a slider. */
    fun show(p: Project, quick: Boolean = false) {
        project = p; rough = quick; dirty = true
        synchronized(mixer) { mixer.load(p) }
        if (!running) redraw()
    }

    fun seek(ms: Double, moving: Boolean = false) {
        if (playing) pause()
        atMs = ms.coerceIn(0.0, project.totalMs.toDouble()); scrubbing = moving; dirty = true
        redraw()
    }

    fun play() {
        if (playing || project.isEmpty) return
        if (atMs >= project.totalMs - 40) atMs = 0.0
        if (!focus()) return
        scrubbing = false; playing = true
        gl.post {
            // Have the first picture ready before the sound starts.
            paint(wait = 500)
            if (!playing) return@post
            running = true
            speaker.start(atMs)
            Choreographer.getInstance().postFrameCallback(tick)
        }
    }

    fun pause() {
        if (!playing) return
        playing = false; running = false
        gl.post { atMs = speaker.ms().coerceIn(0.0, project.totalMs.toDouble()); speaker.stop(); dirty = true; paint() }
        audio.abandonAudioFocusRequest(ask)
    }

    private val audio = ctx.getSystemService(AudioManager::class.java)
    private val ask = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
        .setOnAudioFocusChangeListener({ if (it < 0 && it != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) pause() }, main).build()
    private fun focus() = audio.requestAudioFocus(ask) != AudioManager.AUDIOFOCUS_REQUEST_FAILED

    private fun redraw() { gl.removeCallbacks(drawTask); gl.post(drawTask) }
    private fun nudge() { if (!running && !closed) redraw() }

    /** Frees decoders while the app is in the background or exporting. */
    fun rest() { pause(); gl.post { sources?.release(); sources = Sources(ctx, 6) { nudge() }; dirty = true } }

    fun close() {
        closed = true; playing = false; running = false
        gl.post { speaker.stop(); sources?.release(); renderer?.release(); window?.let { egl?.drop(it) }; egl?.release(); egl = null; renderer = null; thread.quitSafely() }
    }

    // ---- drawing ----

    private fun canvas(p: Project, short: Int) = aspectSize(p.canvas.ratio, short)

    private fun paint(wait: Long = 0) {
        val e = egl ?: return
        val r = renderer ?: return
        val win = window ?: return
        try {
            val p = project
            val t = atMs
            val fresh = dirty; dirty = false
            val scene = Scene.at(p, t)
            val busy = scene.clips.mapTo(HashSet()) { it.clip.id }
            e.current(win)
            var settled = true
            var blank = false
            val frames = HashMap<String, Frame?>()
            for (v in scene.clips) {
                val s = sources!!.get(v.clip, busy)
                if (!s.advance((v.srcMs * 1000).toLong(), wait, interim = scrubbing || running)) settled = false
                s.problem?.let { m -> if (problem != m) main.post { problem = m } }
                if (s.frame == null && s.problem == null) blank = true
                frames[v.clip.id] = s.frame
            }
            val clock = SystemClock.uptimeMillis()
            val again = { if (!settled && !running) { gl.removeCallbacks(drawTask); gl.postDelayed(drawTask, if (scrubbing) 12 else 40) } }
            // Nothing new to show: save the battery. While playing, that also caps very fast screens at about 60 pictures a second.
            val same = frames.size == seen.size && frames.all { (k, f) -> seen[k] === f }
            if (same && painted && !fresh && (!running || clock - paintedAt < 14)) { again(); return }
            // A clip that is not decoded yet would show as black. The picture before it is a better stand-in for a moment.
            if (!blank) blankSince = 0L else if (blankSince == 0L) blankSince = clock
            if (blank && painted && clock - blankSince < 2500) { dirty = true; if (running) ahead(p, t, busy); again(); return }
            val (w, h) = canvas(p, detail)
            val img = r.draw(p, scene, w, h, rough || running) { frames[it.clip.id] }
            r.show(img.tex, size.first, size.second)
            r.pool.give(img)
            seen = frames; painted = true; paintedAt = clock
            if (!e.swap(win)) Log.w(Renderer.TAG, "the preview surface went away")
            if (running) ahead(p, t, busy)
            again()
        } catch (x: Exception) { Log.e(Renderer.TAG, "preview", x); main.post { problem = x.message ?: "The preview hit a problem" } }
    }

    /** Opens clips that are about to appear, so cuts are seamless. */
    private fun ahead(p: Project, t: Double, busy: Set<String>) {
        val soon = t + 1400
        val next = ArrayList<Pair<Clip, Double>>()
        for (i in p.main.indices) if (p.startOf(i) > t && p.startOf(i) <= soon) next += p.main[i] to p.main[i].time.srcAt(0.0)
        for (l in p.layers) if (l is dev.clintdoes.pocketeditor.core.Overlay && l.atMs > t && l.atMs <= soon) next += l.clip to l.clip.time.srcAt(0.0)
        for ((c, at) in next.take(2)) if (c.id !in busy) sources!!.get(c, busy + c.id).advance((at * 1000).toLong(), 0, interim = false)
    }

    // ---- pictures for the rest of the app ----

    /** Draws the project at [ms] into a bitmap. Null when a clip could not be read in time, because a picture with a hole in it is worse than none. */
    fun grab(ms: Double, short: Int, done: (Bitmap?) -> Unit) = gl.post {
        val b = runCatching {
            val p = project; val (w, h) = canvas(p, short)
            val s = Scene.at(p, ms); val busy = s.clips.mapTo(HashSet()) { it.clip.id }
            egl!!.current(null)
            var whole = true
            val f = renderer!!.draw(p, s, w, h, false) { v -> sources!!.get(v.clip, busy).let { it.advance((v.srcMs * 1000).toLong(), 4000, interim = true); if (it.frame == null && it.problem == null) whole = false; it.frame } }
            (if (whole) f.bitmap() else null).also { renderer!!.pool.give(f) }
        }.getOrNull()
        main.post { done(b) }
        dirty = true; redraw()
    }

    /** One clip on its own, before any look is applied. Used for the colour picker and the Auto button. */
    fun grabClip(c: Clip, srcMs: Double, long: Int, done: (Bitmap?) -> Unit) = gl.post {
        val b = runCatching { flat(c, srcMs, long).let { f -> f.bitmap().also { renderer!!.pool.give(f) } } }.getOrNull()
        main.post { done(b) }
        dirty = true; redraw()
    }

    private fun flat(c: Clip, srcMs: Double, long: Int): Fbo {
        egl!!.current(null)
        val s = sources!!.get(c, setOf(c.id))
        s.advance((srcMs * 1000).toLong(), 4000, interim = true)
        val k = long.toFloat() / max(c.media.w, c.media.h).coerceAtLeast(1)
        val f = renderer!!.pool.get(max(8, (c.media.w * k).toInt()), max(8, (c.media.h * k).toInt()))
        f.clear(0f, 0f, 0f, 1f)
        s.frame?.let { renderer!!.plain(it, f) }
        return f
    }

    /** Works through a list one small step at a time, so the preview stays responsive in between. */
    private fun <T> steps(list: List<T>, live: () -> Boolean, each: (T) -> Unit, end: () -> Unit) {
        val it = list.iterator()
        val step = object : Runnable { override fun run() { if (closed) return; if (!it.hasNext() || !live()) { end(); dirty = true; redraw(); return }; runCatching { egl!!.current(null); each(it.next()) }.onFailure { x -> Log.w(Renderer.TAG, "thumbnail", x) }; gl.post(this) } }
        gl.post(step)
    }

    /** Shows effects on the user's own picture. Calls back as each one is ready, and stops when [live] says so. */
    fun fxThumbs(c: Clip, srcMs: Double, side: Int, ids: List<String>, live: () -> Boolean, done: (String, Bitmap) -> Unit) {
        gl.post {
            val src = runCatching { flat(c, srcMs, side) }.getOrNull() ?: return@post
            val r = renderer!!
            steps(ids.mapNotNull { lib.fx(it) }, live, { d ->
                val a = r.pool.get(src.w, src.h); r.copy(src.tex, a)
                val out = r.effect(a, Fx(d.id, max(d.amount, .75f), d.speed, d.size), 1.3, null)
                val b = out.bitmap(); r.pool.give(out)
                main.post { done(d.id, b) }
            }) { r.pool.give(src) }
        }
    }

    /** Shows transitions between two real clips, each at its most telling moment. */
    fun transitionThumbs(a: Clip, aMs: Double, b: Clip, bMs: Double, w: Int, h: Int, ids: List<String>, live: () -> Boolean, done: (String, Bitmap) -> Unit) {
        gl.post {
            val r = renderer ?: return@post
            fun crop(c: Clip, ms: Double): Fbo { val f = flat(c, ms, max(w, h) * 2); val o = r.pool.get(w, h); r.fill(f, o); r.pool.give(f); return o }
            val (fa, fb) = runCatching { crop(a, aMs) to crop(b, bMs) }.getOrNull() ?: return@post
            steps(ids.mapNotNull { lib.transition(it) }, live, { d ->
                val o = r.pool.get(w, h)
                r.transition(Transition(d.id), if (d.peek in .15f..(.85f)) d.peek else .5f, fa, fb, o)
                val x = o.bitmap(); r.pool.give(o)
                main.post { done(d.id, x) }
            }) { r.pool.give(fa); r.pool.give(fb) }
        }
    }

    /** Plays without sound, for recording over. */
    var silent: Boolean get() = speaker.mute; set(v) { speaker.mute = v }
}

/** Resizes to cover, keeping the middle. */
fun Renderer.fill(src: Fbo, dst: Fbo) = fillWith(src, dst)

private fun even(v: Float) = max(2, (v / 2).roundToInt() * 2)
/** Width and height for a frame shape, given its short side. Encoders need even numbers. */
fun aspectSize(ratio: Float, short: Int): Pair<Int, Int> = if (ratio < 1) even(short.toFloat()) to even(short / ratio) else even(short * ratio) to even(short.toFloat())
