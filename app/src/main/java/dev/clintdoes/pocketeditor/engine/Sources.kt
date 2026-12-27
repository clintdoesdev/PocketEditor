package dev.clintdoes.pocketeditor.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import dev.clintdoes.pocketeditor.core.Clip
import dev.clintdoes.pocketeditor.core.MediaKind
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

/** Opens content, file and asset addresses the same way. */
fun MediaExtractor.open(ctx: Context, uri: String) {
    if (uri.startsWith("asset:")) ctx.assets.openFd(uri.removePrefix("asset:")).use { setDataSource(it.fileDescriptor, it.startOffset, it.length) }
    else setDataSource(ctx, Uri.parse(uri), null)
}

fun MediaExtractor.track(kind: String): Int = (0 until trackCount).filter { getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith(kind) }
    // Dolby Vision files usually carry a plain track as well. Prefer it.
    .minByOrNull { if (getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "video/dolby-vision") 1 else 0 } ?: -1

fun MediaFormat.int(k: String, or: Int = 0): Int = if (containsKey(k)) runCatching { getInteger(k) }.getOrElse { runCatching { getFloat(k).toInt() }.getOrDefault(or) } else or

/** Something that can show a picture for a moment in a file. All calls come from the graphics thread. */
interface Source {
    val uri: String
    /**
     * Moves to [us]. True when the exact picture is showing. [interim] lets it show pictures on the way there,
     * [waitMs] is how long it may block.
     */
    fun advance(us: Long, waitMs: Long, interim: Boolean): Boolean
    val frame: Frame?
    val problem: String?
    /** Asks it to stop. [gone] says whether it has, and frees what the graphics thread owns. */
    fun release()
    fun gone(waitMs: Long): Boolean = true
}

/**
 * Decodes one video on its own thread and stays a few pictures ahead.
 * Finished pictures wait inside the decoder until the graphics thread asks for one, so nothing is copied.
 */
class VideoSource(private val ctx: Context, override val uri: String, private val wake: () -> Unit) : Source {
    private class Out(val index: Int, val pts: Long)

    private val tex = Tex.video()
    private val st = SurfaceTexture(tex.id)
    private val surface = Surface(st)
    private val arrived = Semaphore(0)
    private val lock = Object()
    private val ready = ArrayDeque<Out>()
    private var codec: MediaCodec? = null
    private var seekTo = -1L
    private var want = 0L
    /** Where the last jump was heading. */
    private var aim = NONE
    private var shown = NONE
    private var newest = NONE
    /** The first picture that was let go of unseen since the last one that was shown. */
    private var skipped = NONE
    private var ended = false
    private var running = true
    private var started = 0L
    override var problem: String? = null; private set
    override var frame: Frame? = null; private set
    private val matrix = FloatArray(16)
    private var turn = 0
    private var hdr = 0
    private val thread = Thread(::loop, "decode").apply { priority = Thread.NORM_PRIORITY + 1 }

    init {
        st.setOnFrameAvailableListener({ arrived.release() }, courier)
        thread.start()
    }

    // ---- graphics thread ----

    override fun advance(us: Long, waitMs: Long, interim: Boolean): Boolean {
        val end = SystemClock.uptimeMillis() + waitMs
        synchronized(lock) {
            want = us
            if (interim && seekTo < 0 && shown == NONE && ready.isNotEmpty()) show(ready.first())
            val here = if (newest != NONE) newest else aim
            // Going forward and then back a little can ask for a picture that was already let go of.
            val missed = skipped != NONE && skipped <= us + EARLY && ready.isNotEmpty() && ready.first().pts > us + EARLY
            val jump = aim == NONE || missed || us < (if (shown != NONE) shown else aim) - EARLY || us > here + JUMP
            // Let a jump that is under way deliver something before starting the next, or fast scrubbing would never show a picture.
            val underWay = aim != NONE && shown == NONE && SystemClock.uptimeMillis() - started < 250
            if (seekTo >= 0) { seekTo = us; aim = us }
            else if (jump && !underWay) { started = SystemClock.uptimeMillis(); seekTo = us; aim = us }
            lock.notifyAll()
            while (true) {
                if (problem != null) return true
                if (seekTo < 0) {
                    tidy()
                    val f = ready.firstOrNull()
                    if (f == null) { if (ended && shown != NONE) return true }
                    else if (f.pts > us + EARLY && shown != NONE) return true
                    else {
                        // The next picture is known to be later, so this one is right.
                        val sure = ready.size > 1 || ended
                        if (sure || interim || waitMs == 0L && SystemClock.uptimeMillis() - started > 160) { show(f); if (sure || f.pts > us) return true }
                    }
                }
                val left = end - SystemClock.uptimeMillis()
                if (left <= 0) return false
                lock.wait(min(left, 15))
            }
        }
    }

    /** Lets go of pictures that are already too old to show. */
    private fun tidy() { while (ready.size > 1 && ready[1].pts <= want + EARLY) { val old = ready.removeFirst(); if (skipped == NONE) skipped = old.pts; runCatching { codec?.releaseOutputBuffer(old.index, false) } } }

    private fun show(f: Out) {
        ready.removeFirst()
        arrived.drainPermits()
        // The decoder can be taken away between two calls. The decoder thread notices and opens another.
        if (runCatching { codec!!.releaseOutputBuffer(f.index, true) }.isFailure) return
        if (!arrived.tryAcquire(2500, TimeUnit.MILLISECONDS)) Log.w(Renderer.TAG, "a picture never arrived from the decoder")
        st.updateTexImage()
        st.getTransformMatrix(matrix)
        shown = f.pts; skipped = NONE
        frame = Frame(tex, matrix, turn, hdr)
        lock.notifyAll()
    }

    override fun release() { synchronized(lock) { running = false; lock.notifyAll() } }
    override fun gone(waitMs: Long): Boolean {
        if (waitMs > 0) thread.join(waitMs)
        if (thread.isAlive) return false
        st.release(); surface.release(); tex.delete()
        return true
    }

    // ---- decoder thread ----

    private fun loop() {
        var tries = 0
        while (true) {
            val ex = MediaExtractor()
            val probe = MediaExtractor()
            var opened = SystemClock.uptimeMillis()
            try {
                ex.open(ctx, uri); probe.open(ctx, uri)
                val t = ex.track("video/")
                if (t < 0) throw IOException("no picture in this file")
                ex.selectTrack(t); probe.selectTrack(t)
                val fmt = ex.getTrackFormat(t)
                turn = fmt.int(MediaFormat.KEY_ROTATION)
                hdr = when (fmt.int(MediaFormat.KEY_COLOR_TRANSFER)) { MediaFormat.COLOR_TRANSFER_HLG -> 1; MediaFormat.COLOR_TRANSFER_ST2084 -> 2; else -> 0 }
                val header = (0..2).mapNotNull { fmt.getByteBuffer("csd-$it") }
                val c = start(fmt, other = tries >= 3)
                synchronized(lock) { codec = c }
                opened = SystemClock.uptimeMillis()
                run(c, ex, probe, header)
                return
            } catch (e: Exception) {
                Log.w(Renderer.TAG, "decoder for $uri", e)
                // Phones have only a few decoders and may hand one to another app. Take a breath and carry on from the same place.
                if (SystemClock.uptimeMillis() - opened > 20_000) tries = 0
                if (e is IllegalStateException && ++tries < 5 && synchronized(lock) { running }) {
                    synchronized(lock) { ready.clear(); aim = want; seekTo = want; shown = NONE; newest = NONE; skipped = NONE; ended = false }
                } else {
                    synchronized(lock) { problem = e.message ?: "This video cannot be read"; ready.clear(); lock.notifyAll() }
                    wake()
                    return
                }
            } finally {
                synchronized(lock) { ready.clear(); runCatching { codec?.stop() }; runCatching { codec?.release() }; codec = null }
                ex.release(); probe.release()
            }
            Thread.sleep(150L * tries)
        }
    }

    /** [other] puts the phone's first choice last, for when it has failed too often. */
    private fun start(fmt: MediaFormat, other: Boolean): MediaCodec {
        fmt.setInteger(MediaFormat.KEY_ROTATION, 0)
        fmt.setInteger(MediaFormat.KEY_PRIORITY, 0)
        if (Build.VERSION.SDK_INT >= 31) {
            fmt.setInteger(MediaFormat.KEY_ALLOW_FRAME_DROP, 0)
            if (hdr != 0) fmt.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        }
        var mime = fmt.getString(MediaFormat.KEY_MIME)!!
        if (mime == "video/dolby-vision") { mime = "video/hevc"; fmt.setString(MediaFormat.KEY_MIME, mime) }
        val first = runCatching { MediaCodec.createDecoderByType(mime) }.getOrNull()
        val names = (listOfNotNull(first?.name) + MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { i -> !i.isEncoder && i.supportedTypes.any { it.equals(mime, true) } }.map { it.name }.filter { it != first?.name }).let { if (other) it.drop(1) + it.take(1) else it }
        first?.release()
        var last: Exception? = null
        // The fast decoder may only be free in a moment, once another clip has let go of it. If it keeps refusing, a slower one is better than nothing.
        for ((i, n) in names.withIndex()) for (attempt in 0 until if (i == 0) 6 else 1) {
            if (attempt > 0) Thread.sleep(110)
            val c = try { MediaCodec.createByCodecName(n) } catch (e: Exception) { last = e; continue }
            try { c.configure(fmt, surface, null, 0); c.start(); if (i > 0) Log.i(Renderer.TAG, "using $n"); return c } catch (e: Exception) { last = e; c.release(); if (e is IllegalArgumentException) break }
        }
        throw IOException("This phone cannot decode ${mime.removePrefix("video/")} video", last)
    }

    private fun run(c: MediaCodec, ex: MediaExtractor, probe: MediaExtractor, header: List<ByteBuffer>) {
        val info = MediaCodec.BufferInfo()
        var fedAll = false
        var fed = NONE
        /** Buffers handed over since the last flush. */
        var given = 0
        /** Whether the decoder has said anything since it was opened. */
        var proven = false
        /** The next piece of the file's header to hand over again. */
        var head = header.size
        var heard = SystemClock.uptimeMillis()
        while (true) {
            var target = -1L
            synchronized(lock) {
                if (!running) return
                if (seekTo >= 0) {
                    target = seekTo
                    probe.seekTo(target, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    val sync = probe.sampleTime
                    // Already past the nearest starting point: decoding on is quicker than starting again.
                    val onward = !ended && fed != NONE && newest != NONE && target > newest && sync in 0..fed
                    if (!onward) {
                        ready.clear()
                        // A decoder that is flushed before its first answer can forget the header it was opened with, and
                        // then never answers at all. So flush only when there is something to flush, and repeat the header if needed.
                        if (given > 0) { c.flush(); given = 0; if (!proven) head = 0 }
                        heard = SystemClock.uptimeMillis()
                        ex.seekTo(target, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                        fedAll = false; ended = false; shown = NONE; newest = NONE; skipped = NONE; fed = NONE
                    }
                    seekTo = -1
                    lock.notifyAll()
                }
            }
            // Enough pictures are waiting, or the file is finished. Sleep until one is taken or the playhead jumps.
            synchronized(lock) { while (running && seekTo < 0 && (ready.size >= AHEAD || ended)) { lock.wait(); heard = SystemClock.uptimeMillis() } }
            if (synchronized(lock) { !running || seekTo >= 0 }) continue
            var busy = false
            if (!fedAll) {
                val i = c.dequeueInputBuffer(0)
                if (i >= 0 && head < header.size) {
                    val part = header[head++].duplicate().apply { rewind() }; val n = part.remaining()
                    c.getInputBuffer(i)!!.apply { clear(); put(part) }
                    c.queueInputBuffer(i, 0, n, 0, MediaCodec.BUFFER_FLAG_CODEC_CONFIG); given++; busy = true
                } else if (i >= 0) {
                    given++
                    val n = ex.readSampleData(c.getInputBuffer(i)!!, 0)
                    if (n < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fedAll = true }
                    else { c.queueInputBuffer(i, 0, n, ex.sampleTime, 0); fed = max(fed, ex.sampleTime); ex.advance() }
                    busy = true
                }
            }
            val o = c.dequeueOutputBuffer(info, if (busy) 0 else 6000)
            val now = SystemClock.uptimeMillis()
            if (o >= 0 || o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { proven = true; heard = now }
            // Something went in and nothing comes out. Open it again rather than wait forever.
            else if (now - heard > STALLED && given > 0) throw IllegalStateException("The video decoder stopped answering")
            // The decoder may have agreed to deliver normal range itself.
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && c.outputFormat.int(MediaFormat.KEY_COLOR_TRANSFER, -1) == MediaFormat.COLOR_TRANSFER_SDR_VIDEO) hdr = 0
            if (o >= 0) {
                val last = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                synchronized(lock) {
                    if (info.size > 0 || !last) { ready += Out(o, info.presentationTimeUs); newest = info.presentationTimeUs; tidy() } else c.releaseOutputBuffer(o, false)
                    if (last) ended = true
                    lock.notifyAll()
                }
                wake()
            }
        }
    }

    private companion object {
        const val NONE = Long.MIN_VALUE
        const val AHEAD = 3
        /** A picture may be shown this much before its time, so cuts never flash the frame before them. */
        const val EARLY = 9_000L
        const val JUMP = 350_000L
        /** Milliseconds without an answer before a decoder is given up on. */
        const val STALLED = 12_000L
        /** Delivers "a picture has arrived" while the graphics thread is waiting for it. */
        val courier = Handler(HandlerThread("courier").apply { start() }.looper)
    }
}

class PhotoSource(ctx: Context, override val uri: String, wake: () -> Unit) : Source {
    @Volatile private var bitmap: Bitmap? = null
    @Volatile override var problem: String? = null; private set
    override var frame: Frame? = null; private set
    init {
        loader.execute {
            try { bitmap = decode(ctx, uri, 2160) } catch (e: Exception) { problem = e.message ?: "This photo cannot be read" }
            wake()
        }
    }
    override fun advance(us: Long, waitMs: Long, interim: Boolean): Boolean {
        if (frame != null || problem != null) return true
        val end = SystemClock.uptimeMillis() + waitMs
        while (bitmap == null && problem == null) { if (SystemClock.uptimeMillis() >= end) return false; Thread.sleep(4) }
        bitmap?.let { frame = Frame(Tex.of(it, mip = true), null, 0); it.recycle(); bitmap = null }
        return true
    }
    override fun release() { frame?.tex?.delete(); frame = null }

    companion object {
        private val loader = Executors.newFixedThreadPool(2)
        fun decode(ctx: Context, uri: String, max: Int): Bitmap =
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, Uri.parse(uri))) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val s = max.toFloat() / maxOf(info.size.width, info.size.height)
                if (s < 1) d.setTargetSize((info.size.width * s).toInt().coerceAtLeast(1), (info.size.height * s).toInt().coerceAtLeast(1))
            }.let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }
    }
}

/** Keeps a small set of open files: the ones on screen, the ones about to be, and a few recent ones to jump back to. */
class Sources(private val ctx: Context, private val limit: Int, private val wake: () -> Unit) {
    private class Item(val source: Source, var owner: String, var used: Long, val cost: Long)
    private val items = ArrayList<Item>()
    private val leaving = ArrayList<Source>()
    private var clock = 0L

    fun get(c: Clip, busy: Set<String>): Source {
        clock++
        if (leaving.isNotEmpty()) leaving.removeAll { it.gone(0) }
        items.find { it.owner == c.id && it.source.uri == c.media.uri }?.let { it.used = clock; return it.source }
        // After a cut, the other half can take over a decoder nobody is using.
        items.filter { it.source.uri == c.media.uri && it.owner !in busy }.maxByOrNull { it.used }?.let { it.owner = c.id; it.used = clock; return it.source }
        // Big videos take more of the decoder, so fewer of them stay open.
        val cost = if (c.media.kind == MediaKind.PHOTO) 0L else c.media.w.toLong() * c.media.h
        while (items.size >= limit || cost > 0 && items.sumOf { it.cost } + cost > BUDGET) { val old = items.filter { it.owner !in busy && (items.size >= limit || it.cost > 0) }.minByOrNull { it.used } ?: break; old.source.release(); leaving += old.source; items -= old }
        val s = if (c.media.kind == MediaKind.PHOTO) PhotoSource(ctx, c.media.uri, wake) else VideoSource(ctx, c.media.uri, wake)
        items += Item(s, c.id, clock, cost)
        return s
    }

    fun release() { items.forEach { it.source.release(); leaving += it.source }; items.clear(); leaving.forEach { it.gone(1500) }; leaving.clear() }

    /** Pixels of video open at once: about five Full HD files. */
    private companion object { const val BUDGET = 1920L * 1080 * 5 }
}
