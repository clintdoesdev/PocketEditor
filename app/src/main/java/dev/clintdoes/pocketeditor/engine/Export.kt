package dev.clintdoes.pocketeditor.engine

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import dev.clintdoes.pocketeditor.core.FRAMES_PER_MS
import dev.clintdoes.pocketeditor.core.Mixer
import dev.clintdoes.pocketeditor.core.Project
import dev.clintdoes.pocketeditor.core.RATE
import dev.clintdoes.pocketeditor.core.Scene
import java.io.FileDescriptor
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** What to make. [short] is the short side in pixels, [quality] runs 0..1. */
data class ExportSpec(val short: Int = 1080, val fps: Int = 30, val quality: Float = .65f, val hevc: Boolean = false, val soundOnly: Boolean = false) {
    fun bitrate(w: Int, h: Int): Int = (w.toLong() * h * fps * (.045 + .2 * quality) * (if (hevc) .62 else 1.0) * (if (fps > 30) .78 else 1.0)).toLong().coerceIn(1_200_000, 90_000_000).toInt()
    fun bytes(p: Project): Long { val (w, h) = aspectSize(p.canvas.ratio, short); return ((if (soundOnly) 0L else bitrate(w, h).toLong()) + 192_000) * p.totalMs / 8000 }
}

class Cancelled : Exception()

/** How long an encoder may say nothing at the end before the export is called off, in milliseconds. */
private const val SILENT = 30_000L

/** Puts picture and sound samples into one MP4, holding early ones until both tracks are known. */
private class Mp4(fd: FileDescriptor?, path: String?, private val tracks: Int) {
    private val mux = if (fd != null) MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4) else MediaMuxer(path!!, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val ids = HashMap<Char, Int>()
    private val early = ArrayList<Triple<Char, ByteArray, MediaCodec.BufferInfo>>()
    private var on = false
    fun track(k: Char, f: MediaFormat) {
        ids[k] = mux.addTrack(f)
        if (ids.size == tracks) { mux.start(); on = true; early.forEach { (c, b, i) -> mux.writeSampleData(ids.getValue(c), ByteBuffer.wrap(b), i) }; early.clear() }
    }
    fun write(k: Char, b: ByteBuffer, i: MediaCodec.BufferInfo) {
        if (on) mux.writeSampleData(ids.getValue(k), b, i)
        else { val a = ByteArray(i.size); b.position(i.offset); b.get(a); early += Triple(k, a, MediaCodec.BufferInfo().apply { set(0, i.size, i.presentationTimeUs, i.flags) }) }
    }
    fun finish() { if (on) mux.stop(); mux.release() }
    fun drop() { runCatching { mux.release() } }
}

private class SoundEncoder(private val out: Mp4, bitrate: Int = 192_000) {
    private val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val info = MediaCodec.BufferInfo()
    init {
        c.configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC); setInteger(MediaFormat.KEY_BIT_RATE, bitrate); setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        c.start()
    }
    fun feed(x: FloatArray, frames: Int, at: Long) {
        while (true) {
            val i = c.dequeueInputBuffer(5000)
            if (i >= 0) {
                val b = c.getInputBuffer(i)!!.order(ByteOrder.nativeOrder()); b.clear()
                val s = b.asShortBuffer()
                for (k in 0 until frames * 2) s.put((x[k].coerceIn(-1f, 1f) * 32767).toInt().toShort())
                c.queueInputBuffer(i, 0, frames * 4, at * 1_000_000 / RATE, 0)
                drain(false); return
            }
            drain(false)
        }
    }
    private fun drain(all: Boolean) {
        var heard = SystemClock.uptimeMillis()
        while (true) {
            val o = c.dequeueOutputBuffer(info, if (all) 10_000 else 0)
            if (o >= 0) heard = SystemClock.uptimeMillis() else if (all && SystemClock.uptimeMillis() - heard > SILENT) throw IOException("The sound encoder stopped answering")
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) out.track('a', c.outputFormat)
            else if (o >= 0) {
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) out.write('a', c.getOutputBuffer(o)!!, info)
                c.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            } else if (!all) return
        }
    }
    fun finish(at: Long) {
        while (true) { val i = c.dequeueInputBuffer(5000); if (i >= 0) { c.queueInputBuffer(i, 0, 0, at * 1_000_000 / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM); break }; drain(false) }
        drain(true)
    }
    fun release() { runCatching { c.stop() }; c.release() }
}

private class PictureEncoder(val w: Int, val h: Int, fps: Int, bitrate: Int, hevc: Boolean, everyFrameWhole: Boolean, private val sink: (MediaFormat?, ByteBuffer?, MediaCodec.BufferInfo) -> Unit) {
    private val info = MediaCodec.BufferInfo()
    private val c: MediaCodec
    val surface: Surface

    init {
        val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        fun format(high: Boolean, rate: Int) = MediaFormat.createVideoFormat(mime, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, rate); setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, if (everyFrameWhole) 0 else 1)
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709); setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED); setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            if (high && !hevc) setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
        }
        val names = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { i -> i.isEncoder && i.supportedTypes.any { it.equals(mime, true) } }.sortedBy { if (it.isHardwareAccelerated) 0 else 1 }.map { it.name }
        var made: Pair<MediaCodec, Surface>? = null
        var last: Exception? = null
        search@ for (n in names) for ((high, rate) in listOf(true to bitrate, false to bitrate, false to bitrate / 2)) {
            val x = try { MediaCodec.createByCodecName(n) } catch (e: Exception) { last = e; continue@search }
            try { x.configure(format(high, rate), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); val s = x.createInputSurface(); x.start(); made = x to s; Log.i(Renderer.TAG, "encoding with $n ${w}x$h at ${rate / 1000} kbps"); break@search }
            catch (e: Exception) { last = e; x.release() }
        }
        val (x, s) = made ?: throw IOException("This phone cannot make ${w}x$h video. Try a lower resolution.", last)
        c = x; surface = s
    }

    fun drain(all: Boolean) {
        if (all) c.signalEndOfInputStream()
        var heard = SystemClock.uptimeMillis()
        while (true) {
            val o = c.dequeueOutputBuffer(info, if (all) 10_000 else 0)
            if (o >= 0) heard = SystemClock.uptimeMillis() else if (all && SystemClock.uptimeMillis() - heard > SILENT) throw IOException("The video encoder stopped answering")
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) sink(c.outputFormat, null, info)
            else if (o >= 0) {
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) sink(null, c.getOutputBuffer(o)!!.apply { position(info.offset); limit(info.offset + info.size) }, info)
                c.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            } else if (!all) return
        }
    }
    fun release() { runCatching { c.stop() }; c.release(); surface.release() }
}

/** Renders a project to a file, using the same renderer and mixer as the preview. Blocks; run it on its own thread. */
class Exporter(private val ctx: Context, private val lib: Library, private val fonts: FontBook, private val pcm: PcmStore, private val masks: MaskStore) {

    class Done(val w: Int, val h: Int, val ms: Long)

    /** [go] gets 0..1 and returns false to stop. */
    fun run(p: Project, spec: ExportSpec, fd: FileDescriptor, go: (Float) -> Boolean): Done {
        val total = p.totalMs
        require(total > 0) { "There is nothing to export yet" }
        if (!pcm.await(p) { go(it * .04f) }) throw Cancelled()
        pcm.broken(p)?.let { throw IOException(it) }
        val mixer = Mixer({ u, s -> pcm.open(u, s) }, { pcm.levels(it) }).apply { load(p) }
        val out = Mp4(fd, null, if (spec.soundOnly) 1 else 2)
        val sound = SoundEncoder(out)
        val buf = FloatArray(1024 * 2)
        var heard = 0L
        val end = total * FRAMES_PER_MS
        fun hear(until: Long) { while (heard < min(until, end)) { val n = min(1024L, end - heard).toInt(); mixer.render(heard, n, buf); sound.feed(buf, n, heard); heard += n } }

        var egl: Egl? = null; var enc: PictureEncoder? = null; var r: Renderer? = null; var src: Sources? = null
        try {
            if (spec.soundOnly) { while (heard < end) { hear(heard + RATE); if (!go(.04f + .95f * heard / end)) throw Cancelled() } }
            else {
                val (w, h) = aspectSize(p.canvas.ratio, spec.short)
                val e = Egl().also { egl = it }
                val v = PictureEncoder(w, h, spec.fps, spec.bitrate(w, h), spec.hevc, false) { f, b, i -> if (f != null) out.track('v', f) else out.write('v', b!!, i) }.also { enc = it }
                val win = checkNotNull(e.window(v.surface)) { "The video encoder did not start" }
                val q = Renderer(lib, fonts) { masks.open(it) }.also { r = it }
                val s = Sources(ctx, 4) {}.also { src = it }
                val frames = ceil(total * spec.fps / 1000.0).toInt()
                for (i in 0 until frames) {
                    val t = i * 1000.0 / spec.fps
                    val scene = Scene.at(p, t)
                    val busy = scene.clips.mapTo(HashSet()) { it.clip.id }
                    e.current(win)
                    val img = q.draw(p, scene, w, h, false) { c ->
                        val x = s.get(c.clip, busy)
                        val name = c.clip.media.name.ifEmpty { "A clip" }
                        // A missing picture must never end up in the video unnoticed.
                        var tries = 0
                        while (!x.advance((c.srcMs * 1000).toLong(), 10_000, interim = false)) { if (!go(.04f + .94f * i / frames)) throw Cancelled(); if (++tries == 6) throw IOException("$name could not be read in time. Close other apps and try again.") }
                        x.problem?.let { m -> throw IOException("$name: $m") }
                        x.frame
                    }
                    q.show(img.tex, w, h)
                    q.pool.give(img)
                    e.stamp(win, i * 1_000_000_000L / spec.fps)
                    if (!e.swap(win)) throw IOException("The video encoder stopped")
                    v.drain(false)
                    hear((t * FRAMES_PER_MS).toLong() + RATE / 4)
                    if (!go(.04f + .94f * (i + 1) / frames)) throw Cancelled()
                }
                hear(end)
                v.drain(true)
            }
            sound.finish(end)
            out.finish()
            go(1f)
            val (w, h) = aspectSize(p.canvas.ratio, spec.short)
            return Done(w, h, total)
        } catch (e: Throwable) { out.drop(); throw e }
        finally { runCatching { src?.release() }; runCatching { r?.release() }; runCatching { enc?.release() }; runCatching { sound.release() }; runCatching { egl?.release() } }
    }

    /**
     * Makes a backwards copy of part of a video. Every picture is stored whole, so the file can simply be
     * written out again from the last picture to the first.
     */
    fun reverse(uri: String, inMs: Long, outMs: Long, w0: Int, h0: Int, sound: Boolean, path: String, go: (Float) -> Boolean): Long {
        val k = min(1f, 1920f / max(w0, h0))
        val w = max(16, (w0 * k / 2).toInt() * 2); val h = max(16, (h0 * k / 2).toInt() * 2)
        val fps = 30
        val raw = java.io.File("$path.raw")
        class Shot(val at: Long, val size: Int)
        val shots = ArrayList<Shot>()
        var format: MediaFormat? = null
        var egl: Egl? = null; var enc: PictureEncoder? = null; var r: Renderer? = null; var src: VideoSource? = null
        val frames = max(1, ((outMs - inMs) * fps / 1000).toInt())
        try {
            java.io.FileOutputStream(raw).channel.use { file ->
                val e = Egl().also { egl = it }
                val v = PictureEncoder(w, h, fps, (w.toLong() * h * fps * .55).toLong().coerceAtMost(80_000_000).toInt(), false, true) { f, b, i ->
                    if (f != null) format = f else { if (i.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME == 0) throw IOException("This phone's encoder cannot reverse video"); shots += Shot(file.position(), i.size); file.write(b!!) }
                }.also { enc = it }
                val win = checkNotNull(e.window(v.surface)); e.current(win)
                val q = Renderer(lib, fonts) { null }.also { r = it }
                val s = VideoSource(ctx, uri) {}.also { src = it }
                val img = q.pool.get(w, h)
                for (i in 0 until frames) {
                    var tries = 0
                    while (!s.advance((inMs + i * 1000L / fps) * 1000, 10_000, interim = false)) if (++tries == 6) throw IOException("The clip could not be read in time. Close other apps and try again.")
                    s.problem?.let { throw IOException(it) }
                    s.frame?.let { q.plain(it, img) }
                    q.show(img.tex, w, h); e.stamp(win, i * 1_000_000_000L / fps); e.swap(win); v.drain(false)
                    if (!go(.85f * (i + 1) / frames)) throw Cancelled()
                }
                v.drain(true)
            }
            val mux = Mp4(null, path, if (sound) 2 else 1)
            mux.track('v', format!!)
            var aac: SoundEncoder? = null
            if (sound) {
                while (!pcm.ready(uri)) { if (!go(.86f)) throw Cancelled(); Thread.sleep(50) }
                val x = pcm.open(uri, dev.clintdoes.pocketeditor.core.Sound())!!
                val n = shots.size * RATE / fps.toLong()
                val a = SoundEncoder(mux).also { aac = it }
                val s = ShortArray(2048); val f = FloatArray(2048)
                var at = 0L
                val last = outMs * FRAMES_PER_MS
                while (at < n) {
                    val m = min(1024L, n - at).toInt()
                    x.read(last - at - m, m, s)
                    for (i in 0 until m) { f[i * 2] = s[(m - 1 - i) * 2] / 32768f; f[i * 2 + 1] = s[(m - 1 - i) * 2 + 1] / 32768f }
                    a.feed(f, m, at); at += m
                }
                a.finish(n)
            }
            java.io.RandomAccessFile(raw, "r").channel.use { file ->
                val info = MediaCodec.BufferInfo()
                val b = ByteBuffer.allocateDirect(shots.maxOf { it.size })
                shots.asReversed().forEachIndexed { i, shot ->
                    b.clear(); b.limit(shot.size); var got = 0
                    while (got < shot.size) got += file.read(b, shot.at + got).also { if (it < 0) throw IOException("The reversed copy is incomplete") }
                    b.flip(); info.set(0, shot.size, i * 1_000_000L / fps, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    mux.write('v', b, info)
                }
            }
            mux.finish(); aac?.release()
            go(1f)
            return shots.size * 1000L / fps
        } catch (e: Throwable) { java.io.File(path).delete(); throw e }
        finally { raw.delete(); runCatching { src?.release(); src?.gone(2000) }; runCatching { r?.release() }; runCatching { enc?.release() }; runCatching { egl?.release() } }
    }
}
