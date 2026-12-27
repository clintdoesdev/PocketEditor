package dev.clintdoes.pocketeditor.core

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The three neural networks. They run on the phone's processor with ONNX Runtime; nothing is uploaded.
 * The same code runs in the unit tests on a desktop, against the same model files.
 */

private fun session(path: String, threads: Int): OrtSession =
    OrtSession.SessionOptions().use { o -> o.setIntraOpNumThreads(threads); OrtEnvironment.getEnvironment().createSession(path, o) }

private fun direct(n: Int): FloatBuffer = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

enum class SpeechKind { ENGLISH, MANY_LANGUAGES }

/** Speech to timed words. */
class Captioner(model: File, tokenFile: File, private val kind: SpeechKind, threads: Int = 4) : Closeable {
    private val s = session(model.path, threads)
    private val tokens: List<String> = tokenFile.readLines().filter { it.isNotEmpty() }.map { l ->
        val t = l.substring(0, l.lastIndexOf(' '))
        if (t.length >= 3 && t.startsWith("'") && t.endsWith("'")) t.substring(1, t.length - 1) else t
    }
    private val mel by lazy { MelFrontEnd() }

    /** [src] is the whole track. [progress] returns false to stop early. */
    fun run(src: Pcm, levels: ByteArray, totalMs: Long, progress: (Float) -> Boolean = { true }): List<Word> {
        val parts = Speech.chunks(levels, totalMs)
        val all = parts.sumOf { it.last - it.first }.coerceAtLeast(1)
        var done = 0L
        val words = ArrayList<Word>()
        for (r in parts) {
            if (!progress(done.toFloat() / all)) return words
            val x = src.mono(r.first * FRAMES_PER_MS, ((r.last - r.first) * 16).toInt(), 3)
            words += if (kind == SpeechKind.ENGLISH) english(x, r.first) else many(x, r.first)
            done += r.last - r.first
        }
        progress(1f)
        return Speech.settle(words, if (kind == SpeechKind.ENGLISH) 60 else 40)
    }

    private fun english(x: FloatArray, at: Long): List<Word> {
        val (f, frames) = mel.features(x)
        val env = OrtEnvironment.getEnvironment()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(f), longArrayOf(1, MelFrontEnd.BANDS.toLong(), frames.toLong())).use { a ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(frames.toLong())), longArrayOf(1)).use { n ->
                return out(mapOf("audio_signal" to a, "length" to n), 80.0, at, tokens.lastIndex)
            }
        }
    }

    private fun many(x: FloatArray, at: Long): List<Word> {
        var m = 0.0; for (v in x) m += v; m /= x.size
        var q = 0.0; for (v in x) q += (v - m) * (v - m)
        val k = 1 / sqrt(q / x.size + 1e-5)
        val y = FloatArray(x.size) { ((x[it] - m) * k).toFloat() }
        OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(y), longArrayOf(1, y.size.toLong())).use { t ->
            return out(mapOf("x" to t), 20.0, at, 0)
        }
    }

    private fun out(input: Map<String, OnnxTensor>, frameMs: Double, at: Long, blank: Int): List<Word> = s.run(input).use { r ->
        val t = r.get(0) as OnnxTensor
        val shape = t.info.shape
        val a = FloatArray((shape[1] * shape[2]).toInt()).also { t.floatBuffer.get(it) }
        Speech.decode(a, shape[1].toInt(), tokens, blank, frameMs, at)
    }

    override fun close() = s.close()
}

/** Takes background noise out of a voice at full bandwidth. Works through the sound 10 ms at a time. */
class Denoiser(model: File, threads: Int = 2) : Closeable {
    private val s = session(model.path, threads)
    private val names = s.inputNames.toList()
    private val first: FloatArray = run {
        val m = s.metadata.customMetadata
        fun list(k: String) = m.getValue(k).split(',').map { it.toFloat() }.toFloatArray()
        val a = list("erb_norm_init"); val b = list("spec_norm_init")
        FloatArray(m.getValue("state_size").toInt()).also { a.copyInto(it); b.copyInto(it, a.size) }
    }
    private val win = FloatArray(W) { val q = sin(PI / 2 * (it + .5) / H); sin(PI / 2 * q * q).toFloat() }
    private val dft = Dft(W)

    /** [strength] 0..1 is how much of the original is replaced. [sink] receives interleaved stereo. */
    fun run(src: Pcm, strength: Float = .92f, progress: (Float) -> Boolean = { true }, sink: (ShortArray, Int) -> Unit): Boolean {
        val env = OrtEnvironment.getEnvironment()
        val spec = direct(BINS * 2)
        val state = direct(first.size).also { it.put(first); it.rewind() }
        val total = src.frames
        val hops = (total + H - 1) / H
        val raw = ShortArray(W * 2)
        val re = FloatArray(W); val im = FloatArray(W)
        val lap = FloatArray(W)
        val out = ShortArray(H * 2)
        val dry = ShortArray(H * 2)
        val buf = FloatArray(BINS * 2)
        OnnxTensor.createTensor(env, state, longArrayOf(first.size.toLong())).use { st ->
            OnnxTensor.createTensor(env, spec, longArrayOf(1, 1, BINS.toLong(), 2)).use { sp ->
                val feed = mapOf(names[0] to sp, names[1] to st)
                // Frame k covers samples centred on k*H. The network answers four hops late, so run on past the end.
                for (k in 0L..hops + DELAY) {
                    if (k % 200 == 0L && !progress((k.toFloat() / (hops + DELAY)).coerceAtMost(1f))) return false
                    src.read((k - 1) * H, W, raw)
                    for (i in 0 until W) { re[i] = (raw[i * 2] + raw[i * 2 + 1]) / 65536f * win[i]; im[i] = 0f }
                    dft.run(re, im, false)
                    for (i in 0 until BINS) { buf[i * 2] = re[i]; buf[i * 2 + 1] = im[i] }
                    spec.rewind(); spec.put(buf); spec.rewind()
                    s.run(feed).use { r ->
                        (r.get(0) as OnnxTensor).floatBuffer.get(buf)
                        state.rewind(); state.put((r.get(1) as OnnxTensor).floatBuffer); state.rewind()
                    }
                    for (i in 0 until BINS) { re[i] = buf[i * 2]; im[i] = buf[i * 2 + 1] }
                    for (i in 1 until H) { re[W - i] = re[i]; im[W - i] = -im[i] }
                    dft.run(re, im, true)
                    // The overlap from the previous frame plus the first half of this one is finished sound.
                    val at = k - 1 - DELAY
                    if (at in 0 until hops) {
                        val n = min(H.toLong(), total - at * H).toInt()
                        src.read(at * H, n, dry)
                        for (i in 0 until n) {
                            val wet = (lap[i] + re[i] * win[i]) * 32767
                            for (c in 0..1) out[i * 2 + c] = (dry[i * 2 + c] * (1 - strength) + wet * strength).toInt().coerceIn(-32768, 32767).toShort()
                        }
                        sink(out, n)
                    }
                    for (i in 0 until H) lap[i] = re[H + i] * win[H + i]
                }
            }
        }
        progress(1f)
        return true
    }

    override fun close() = s.close()
    private companion object { const val W = 960; const val H = 480; const val BINS = 481; const val DELAY = 4 }
}

/** Finds the person in a picture. */
class PersonFinder(model: ByteArray, threads: Int = 2) : Closeable {
    private val s = OrtSession.SessionOptions().use { o -> o.setIntraOpNumThreads(threads); OrtEnvironment.getEnvironment().createSession(model, o) }
    private val input = direct(3 * SIZE * SIZE)
    private val plane = FloatArray(3 * SIZE * SIZE)

    /** [px] is SIZE x SIZE ARGB, top row first. Returns 0..255 per pixel in the same order. */
    fun mask(px: IntArray): ByteArray {
        val n = SIZE * SIZE
        for (i in 0 until n) { val p = px[i]; plane[i] = (p shr 16 and 255) / 255f; plane[n + i] = (p shr 8 and 255) / 255f; plane[2 * n + i] = (p and 255) / 255f }
        input.rewind(); input.put(plane); input.rewind()
        OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), input, longArrayOf(1, 3, SIZE.toLong(), SIZE.toLong())).use { t ->
            s.run(mapOf(s.inputNames.first() to t)).use { r ->
                val f = (r.get(0) as OnnxTensor).floatBuffer
                return ByteArray(n) { (f.get(it).coerceIn(0f, 1f) * 255 + .5f).toInt().toByte() }
            }
        }
    }

    override fun close() = s.close()
    companion object { const val SIZE = 256 }
}

/** A Fourier transform for any length, by turning it into a power-of-two one (Bluestein's trick). */
class Dft(private val n: Int) {
    private val m = Integer.highestOneBit(2 * n) * 2
    private val fft = Fft(m)
    private val cr = FloatArray(n) { cos(PI * (it.toLong() * it % (2L * n)) / n).toFloat() }
    private val ci = FloatArray(n) { -sin(PI * (it.toLong() * it % (2L * n)) / n).toFloat() }
    private val br = FloatArray(m); private val bi = FloatArray(m)
    private val ar = FloatArray(m); private val ai = FloatArray(m)
    init {
        for (i in 0 until n) { br[i] = cr[i]; bi[i] = -ci[i]; if (i > 0) { br[m - i] = cr[i]; bi[m - i] = -ci[i] } }
        fft.run(br, bi)
    }
    fun run(re: FloatArray, im: FloatArray, inverse: Boolean) {
        if (inverse) for (i in 0 until n) im[i] = -im[i]
        ar.fill(0f); ai.fill(0f)
        for (i in 0 until n) { ar[i] = re[i] * cr[i] - im[i] * ci[i]; ai[i] = re[i] * ci[i] + im[i] * cr[i] }
        fft.run(ar, ai)
        for (i in 0 until m) { val r = ar[i] * br[i] - ai[i] * bi[i]; ai[i] = ar[i] * bi[i] + ai[i] * br[i]; ar[i] = r }
        fft.run(ar, ai, true)
        val k = if (inverse) 1f / n else 1f
        for (i in 0 until n) {
            re[i] = (ar[i] * cr[i] - ai[i] * ci[i]) * k
            im[i] = (ar[i] * ci[i] + ai[i] * cr[i]) * k * if (inverse) -1 else 1
        }
    }
}
