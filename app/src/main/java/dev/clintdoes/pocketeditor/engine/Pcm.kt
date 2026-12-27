package dev.clintdoes.pocketeditor.engine

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Log
import dev.clintdoes.pocketeditor.core.Denoiser
import dev.clintdoes.pocketeditor.core.FRAMES_PER_MS
import dev.clintdoes.pocketeditor.core.LevelMeter
import dev.clintdoes.pocketeditor.core.Overlay
import dev.clintdoes.pocketeditor.core.Pcm
import dev.clintdoes.pocketeditor.core.Project
import dev.clintdoes.pocketeditor.core.RATE
import dev.clintdoes.pocketeditor.core.Sfx
import dev.clintdoes.pocketeditor.core.Sound
import dev.clintdoes.pocketeditor.core.VoiceFx
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** A sound file already turned into 48 kHz stereo. Can be read while it is still being written. */
class FilePcm(file: File) : Pcm {
    private val f = RandomAccessFile(file, "r").channel
    @Volatile var done = 0L
    override val frames: Long get() = done
    private val local = ThreadLocal.withInitial { ByteBuffer.allocateDirect(16_384).order(ByteOrder.LITTLE_ENDIAN) }
    override fun read(from: Long, n: Int, out: ShortArray, at: Int) {
        out.fill(0, at, at + n * 2)
        var pos = max(0L, from)
        val end = min(done, from + n)
        while (pos < end) {
            val b = local.get()!!
            val m = min((end - pos).toInt(), b.capacity() / 4)
            b.clear(); b.limit(m * 4)
            var got = 0
            while (got < m * 4) { val r = f.read(b, pos * 4 + got); if (r < 0) break; got += r }
            b.flip()
            b.asShortBuffer().get(out, at + ((pos - from) * 2).toInt(), got / 2)
            if (got < m * 4) return
            pos += m
        }
    }
    fun close() = runCatching { f.close() }
}

/** Decodes the sound of every file once and keeps the result on disk. Also makes the cleaned and voice-effect versions. */
class PcmStore(private val ctx: Context, private val cleaner: () -> File?) {
    private val dir = File(ctx.cacheDir, "sound").apply { mkdirs() }
    private class Entry(val key: String) { @Volatile var pcm: FilePcm? = null; @Volatile var levels: ByteArray? = null; @Volatile var ready = false; @Volatile var failed: String? = null; @Volatile var progress = 0f; @Volatile var stop = false }
    private val entries = ConcurrentHashMap<String, Entry>()
    private val work = ThreadPoolExecutor(2, 2, 5, TimeUnit.SECONDS, LinkedBlockingDeque()) { r -> Thread(r, "sound").apply { priority = Thread.NORM_PRIORITY - 1 } }
    /** Goes up whenever something finished, so waveforms redraw and the mixer looks again. */
    val changed = MutableStateFlow(0)

    private fun hash(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).take(10).joinToString("") { "%02x".format(it) }

    /** The best version available right now, starting work on the wanted one if needed. */
    fun open(uri: String, sound: Sound): Pcm? {
        val base = base(uri)
        if (!sound.clean && sound.voice == null) return base.pcm
        val e = made(uri, sound)
        return if (e.ready) e.pcm else if (sound.clean && sound.voice != null) made(uri, sound.copy(voice = null)).let { if (it.ready) it.pcm else base.pcm } else base.pcm
    }

    fun levels(uri: String): ByteArray? = base(uri).levels
    fun ready(uri: String) = base(uri).ready
    /** 0..1 while the cleaned or changed version is being made, null when there is nothing to wait for. */
    fun making(uri: String, sound: Sound): Float? = if (!sound.clean && sound.voice == null) null else made(uri, sound).let { if (it.ready || it.failed != null) null else it.progress }
    fun problem(uri: String, sound: Sound): String? = base(uri).failed ?: if (sound.clean || sound.voice != null) made(uri, sound).failed else null
    /** Calls off a cleaned version nobody wants any more. */
    fun stop(uri: String, sound: Sound) { entries[keyOf(uri, sound)]?.takeIf { !it.ready }?.stop = true }
    fun retry(uri: String, sound: Sound) { val k = keyOf(uri, sound); entries[k]?.failed?.let { entries.remove(k) } }

    private fun keyOf(uri: String, s: Sound) = hash(uri) + (if (s.clean) "-clean" else "") + (s.voice?.let { "-$it" } ?: "")

    private fun base(uri: String): Entry = entries.computeIfAbsent(hash(uri)) { k -> Entry(k).also { e -> if (!cached(e)) work.execute { make(e) { sink -> decode(uri, sink) { e.progress = it } } } } }

    private fun made(uri: String, s: Sound): Entry {
        val from = if (s.clean && s.voice != null) made(uri, s.copy(voice = null)) else base(uri)
        return entries.computeIfAbsent(keyOf(uri, s)) { k ->
            Entry(k).also { e ->
                if (!cached(e)) work.execute {
                    make(e) { sink ->
                        while (!from.ready) { from.failed?.let { throw IllegalStateException(it) }; if (e.stop) throw Cancelled(); Thread.sleep(40) }
                        val src = from.pcm!!
                        if (s.voice != null) { var n = 0L; VoiceFx.run(s.voice!!, src) { b, m -> sink(b, m); n += m; e.progress = n.toFloat() / src.frames } }
                        else { val model = cleaner() ?: throw IllegalStateException("The noise tool is not downloaded yet"); Denoiser(model).use { d -> if (!d.run(src, progress = { p -> e.progress = p; !e.stop }, sink = sink)) throw Cancelled() } }
                    }
                }
            }
        // Wanted again before it had stopped.
        }.also { it.stop = false }
    }

    private fun cached(e: Entry): Boolean {
        val f = File(dir, "${e.key}.pcm"); val l = File(dir, "${e.key}.lvl")
        if (!f.exists() || !l.exists()) return false
        f.setLastModified(System.currentTimeMillis())
        e.pcm = FilePcm(f).also { it.done = f.length() / 4 }; e.levels = l.readBytes(); e.ready = true
        return true
    }

    private fun make(e: Entry, job: ((ShortArray, Int) -> Unit) -> Unit) {
        val f = File(dir, "${e.key}.part")
        var tries = 0
        while (true) {
            try {
                val meter = LevelMeter()
                var frames = 0L
                var told = 0L
                var buf = ByteBuffer.allocate(0)
                e.pcm?.done = 0
                // Cleaning apps empty this folder whenever they like, also while the app is open.
                dir.mkdirs()
                FileOutputStream(f).use { out ->
                    val pcm = FilePcm(f)
                    e.pcm = pcm
                    job { b, n ->
                        if (buf.capacity() < n * 4) buf = ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN)
                        buf.clear(); buf.asShortBuffer().put(b, 0, n * 2)
                        out.write(buf.array(), 0, n * 4)
                        meter.add(b, n)
                        frames += n; pcm.done = frames
                        if (frames - told > RATE * 6) { told = frames; e.levels = meter.levels; changed.value++ }
                    }
                }
                e.levels = meter.levels
                // The open reader keeps working after the rename, and also when there is nothing left to rename.
                runCatching { dir.mkdirs(); File(dir, "${e.key}.lvl").writeBytes(meter.levels); f.renameTo(File(dir, "${e.key}.pcm")) }.onFailure { Log.w(Renderer.TAG, "sound not kept", it) }
                e.ready = true
                break
            } catch (x: Cancelled) { f.delete(); entries.remove(e.key, e); return }
            catch (x: Exception) {
                Log.w(Renderer.TAG, "sound ${e.key}", x)
                f.delete()
                // Android takes decoders away when too many are open. They usually come back within moments.
                if (x is IllegalStateException && x.message?.contains("noise tool") != true && ++tries < 6) { Thread.sleep(400L * tries); continue }
                e.failed = if (x.message.orEmpty().contains("ENOSPC")) "there is not enough free space" else x.message ?: "This sound cannot be read"
                break
            }
        }
        e.progress = 1f
        changed.value++
    }

    private fun decode(uri: String, sink: (ShortArray, Int) -> Unit, progress: (Float) -> Unit) {
        if (uri.startsWith("sfx:")) { val x = Sfx.render(uri.removePrefix("sfx:")); sink(x, x.size / 2); return }
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.open(ctx, uri)
            val t = ex.track("audio/")
            if (t < 0) { sink(ShortArray(0), 0); return }
            ex.selectTrack(t)
            val fmt = ex.getTrackFormat(t)
            val total = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            val c = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(fmt, null, null, 0); c.start()
            var rate = fmt.int(MediaFormat.KEY_SAMPLE_RATE, RATE); var ch = fmt.int(MediaFormat.KEY_CHANNEL_COUNT, 2); var enc = AudioFormat.ENCODING_PCM_16BIT
            var conv = Converter(rate, sink)
            val info = MediaCodec.BufferInfo()
            var fed = false
            var first = true
            var x = FloatArray(0)
            var heard = SystemClock.uptimeMillis()
            while (true) {
                if (!fed) {
                    val i = c.dequeueInputBuffer(4000)
                    if (i >= 0) { val n = ex.readSampleData(c.getInputBuffer(i)!!, 0); if (n < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true } else { c.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance() } }
                }
                val o = c.dequeueOutputBuffer(info, 4000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = c.outputFormat
                    val r = f.int(MediaFormat.KEY_SAMPLE_RATE, rate); ch = f.int(MediaFormat.KEY_CHANNEL_COUNT, ch); enc = f.int(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    if (r != rate) { rate = r; conv = Converter(rate, sink) }
                }
                if (o < 0) { if (SystemClock.uptimeMillis() - heard > 12_000) throw IllegalStateException("The sound decoder stopped answering"); continue }
                heard = SystemClock.uptimeMillis()
                if (info.size > 0) {
                    val b = c.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()); b.position(info.offset); b.limit(info.offset + info.size)
                    // Sound that starts late must stay late.
                    if (first) { first = false; if (info.presentationTimeUs > 1000) conv.silence((info.presentationTimeUs * rate / 1_000_000).toInt()) }
                    val n: Int
                    if (enc == AudioFormat.ENCODING_PCM_FLOAT) { val s = b.asFloatBuffer(); n = s.remaining(); if (x.size < n) x = FloatArray(n); s.get(x, 0, n) }
                    else { val s = b.asShortBuffer(); n = s.remaining(); if (x.size < n) x = FloatArray(n); for (i in 0 until n) x[i] = s.get(i) / 32768f }
                    conv.add(x, n / ch, ch)
                    if (total > 0) progress(info.presentationTimeUs.toFloat() / total)
                }
                c.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            conv.finish()
        } finally { runCatching { codec?.stop() }; codec?.release(); ex.release() }
    }

    /** Any rate and channel count to 48 kHz stereo, with a proper filter so nothing sounds dull or gritty. */
    private class Converter(private val rate: Int, private val sink: (ShortArray, Int) -> Unit) {
        private val step = rate.toDouble() / RATE
        private val cut = min(1.0, 1 / step) * .96
        private val half = if (step > 1) (TAPS / 2 * step).toInt() + 1 else TAPS / 2
        private val table = if (rate == RATE) null else Array(PHASES + 1) { p -> FloatArray(half * 2) { i ->
            val d = (i - half + 1) - p.toDouble() / PHASES
            val s = if (d == 0.0) cut else sin(PI * d * cut) / (PI * d)
            (s * (.5 + .5 * cos(PI * (d / half).coerceIn(-1.0, 1.0)))).toFloat()
        } }
        private var held = FloatArray(half * 2 * 2 + 8192 * 2)
        private var have = half - 1   // starts with silence so the first sample is centred
        private var pos = (half - 1).toDouble()
        private val out = ShortArray(4096 * 2)
        private var n = 0

        fun silence(frames: Int) { val z = FloatArray(2048); var k = frames; while (k > 0) { val m = min(k, 1024); add(z, m, 2); k -= m } }

        fun add(x: FloatArray, frames: Int, ch: Int) {
            if (held.size < (have + frames) * 2) held = held.copyOf((have + frames) * 2 + 8192)
            for (i in 0 until frames) {
                val a = i * ch
                val l: Float; val r: Float
                if (ch == 1) { l = x[a]; r = l } else if (ch == 2) { l = x[a]; r = x[a + 1] }
                else { val c = x[a + 2] * .7f; val bl = if (ch >= 6) x[a + 4] * .7f else 0f; val br = if (ch >= 6) x[a + 5] * .7f else 0f; l = (x[a] + c + bl) * .7f; r = (x[a + 1] + c + br) * .7f }
                held[(have + i) * 2] = l; held[(have + i) * 2 + 1] = r
            }
            have += frames
            drain()
        }

        private fun drain() {
            val t = table
            while (pos + half < have) {
                val i = pos.toInt()
                var l = 0f; var r = 0f
                if (t == null) { l = held[i * 2]; r = held[i * 2 + 1] } else {
                    val w = t[((pos - i) * PHASES).toInt()]
                    val b = (i - half + 1) * 2
                    for (k in w.indices) { l += w[k] * held[b + k * 2]; r += w[k] * held[b + k * 2 + 1] }
                }
                out[n * 2] = (l.coerceIn(-1f, 1f) * 32767).toInt().toShort(); out[n * 2 + 1] = (r.coerceIn(-1f, 1f) * 32767).toInt().toShort()
                if (++n == 4096) { sink(out, n); n = 0 }
                pos += step
            }
            val drop = pos.toInt() - half + 1
            if (drop > 0) { held.copyInto(held, 0, drop * 2, have * 2); have -= drop; pos -= drop }
        }

        fun finish() { add(FloatArray(half * 2), half, 2); if (n > 0) sink(out, n); n = 0 }
        private companion object { const val TAPS = 24; const val PHASES = 256 }
    }

    private fun needs(p: Project): List<Pair<String, Sound>> = p.main.filter { it.media.sound && it.sound.volume > 0 }.map { it.media.uri to it.sound } +
        p.layers.mapNotNull { (it as? Overlay)?.clip }.filter { it.media.sound && it.sound.volume > 0 }.map { it.media.uri to it.sound } + p.audio.filter { it.sound.volume > 0 }.map { it.uri to it.sound }

    /** Why a sound the project needs cannot be used, or null when all is well. */
    fun broken(p: Project): String? = needs(p).firstNotNullOfOrNull { (u, s) ->
        problem(u, s)?.let { why -> val name = (p.main + p.layers.mapNotNull { (it as? Overlay)?.clip }).find { it.media.uri == u }?.media?.name ?: p.audio.find { it.uri == u }?.name; "The sound of ${name?.ifEmpty { null } ?: "a clip"} could not be read ($why). Mute or remove it, then export again." }
    }

    /** Waits until every sound in the project is ready in the version it needs. */
    fun await(p: Project, go: (Float) -> Boolean): Boolean {
        val list = needs(p).map { (u, s) -> if (s.clean || s.voice != null) made(u, s) else base(u) }.distinct()
        while (true) {
            val left = list.filter { !it.ready && it.failed == null }
            if (left.isEmpty()) return true
            if (!go(list.sumOf { if (it in left) it.progress.toDouble() else 1.0 }.toFloat() / list.size)) return false
            Thread.sleep(60)
        }
    }

    /** Deletes the oldest files until the folder is under [bytes]. */
    fun trim(bytes: Long) {
        val busy = entries.keys
        var size = 0L
        dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.forEach { size += it.length(); if (size > bytes && it.nameWithoutExtension !in busy) it.delete() }
    }
    /** Empties the folder. Anything still open is made again the next time it is needed. */
    fun clear() { entries.values.removeAll { it.ready || it.failed != null }; val busy = entries.keys; dir.listFiles().orEmpty().forEach { if (it.nameWithoutExtension !in busy) it.delete() }; changed.value++ }
    fun size(): Long = dir.listFiles().orEmpty().sumOf { it.length() }
    companion object { val ms = { frames: Long -> frames / FRAMES_PER_MS } }
}
