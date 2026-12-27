package dev.clintdoes.pocketeditor.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

const val RATE = 48_000
const val FRAMES_PER_MS = 48

/** Sound as interleaved stereo at 48 kHz. Every source is converted to this once, which makes seeking and mixing trivial. */
interface Pcm {
    /** Frames that can be read now. Grows while a file is still being decoded. */
    val frames: Long
    /** Copies [n] frames from [from] into [out]. Anything outside the sound is silence. */
    fun read(from: Long, n: Int, out: ShortArray, at: Int = 0)
}

class ArrayPcm(private val data: ShortArray) : Pcm {
    override val frames: Long get() = (data.size / 2).toLong()
    override fun read(from: Long, n: Int, out: ShortArray, at: Int) {
        val skip = max(0L, -from).coerceAtMost(n.toLong()).toInt()
        val have = (min(frames, from + n) - max(0L, from)).coerceIn(0, (n - skip).toLong()).toInt()
        out.fill(0, at, at + n * 2)
        if (have > 0) data.copyInto(out, at + skip * 2, (max(0L, from) * 2).toInt(), ((max(0L, from) + have) * 2).toInt())
    }
}

/** Loudness every 10 ms, 0..255 on a square-root scale. Drives waveforms, ducking and silence removal. */
class LevelMeter {
    private var out = ByteArray(4096)
    private var size = 0
    private var sum = 0.0
    private var peak = 0
    private var count = 0
    val levels: ByteArray get() = out.copyOf(size)
    fun add(pcm: ShortArray, frames: Int) {
        for (i in 0 until frames) {
            val v = (pcm[i * 2] + pcm[i * 2 + 1]) / 2
            sum += v.toDouble() * v
            peak = max(peak, abs(v))
            if (++count == HOP) {
                if (size == out.size) out = out.copyOf(size * 2)
                val rms = sqrt(sum / HOP) / 32768
                out[size++] = (sqrt(min(1.0, .6 * rms * 1.8 + .4 * peak / 32768)) * 255).roundToInt().toByte()
                sum = 0.0; peak = 0; count = 0
            }
        }
    }
    companion object { const val HOP = 480; const val HOP_MS = 10 }
}

/**
 * Mixes a project into one stereo stream. The phone's speaker and the exported file both come from here.
 * [pcm] finds the decoded sound for a file with its clean-up and voice effect already applied.
 */
class Mixer(private val pcm: (uri: String, sound: Sound) -> Pcm?, private val levels: (uri: String) -> ByteArray?) {

    private class Voice(val at: Long, val len: Long, val uri: String, val sound: Sound, val map: TimeMap, val inMs: Double,
                        val lapIn: Long, val lapOut: Long, val talk: Boolean, val keepPitch: Boolean) {
        val plain = map.steady && abs(map.rateAt(1.0) - 1) < 1e-6
        var stretch: Stretch? = null
        fun gain(i: Long): Float {
            var g = sound.volume
            val inF = sound.fadeInMs * FRAMES_PER_MS
            val outF = sound.fadeOutMs * FRAMES_PER_MS
            if (i < inF) g *= ease(i.toFloat() / inF)
            if (i > len - outF) g *= ease((len - i).toFloat() / outF)
            if (i < lapIn) g *= ease(i.toFloat() / lapIn)
            if (i > len - lapOut) g *= ease((len - i).toFloat() / lapOut)
            return g
        }
        private fun ease(f: Float) = sin(f.coerceIn(0f, 1f) * PI.toFloat() / 2)
    }

    private var voices = emptyList<Voice>()
    /** Music level every 20 ms, dipped under speech. */
    private var duck = FloatArray(0)
    private var total = 0L
    private var limit = 1f
    private var tmp = ShortArray(0)
    private var tmpF = FloatArray(0)

    fun load(p: Project) {
        val old = voices.associateBy { Triple(it.uri, it.at, it.map.lenMs) }
        val list = ArrayList<Voice>()
        fun clip(c: Clip, at: Long, lapIn: Long, lapOut: Long) {
            if (!c.media.sound || c.sound.volume <= 0f) return
            list += Voice(at * FRAMES_PER_MS, c.lenMs * FRAMES_PER_MS, c.media.uri, c.sound, c.time, c.inMs.toDouble(),
                lapIn * FRAMES_PER_MS, lapOut * FRAMES_PER_MS, true, c.keepPitch)
        }
        p.main.forEachIndexed { i, c -> clip(c, p.startOf(i), if (i > 0) p.lapAfter(i - 1) else 0, p.lapAfter(i)) }
        p.layers.forEach { if (it is Overlay) clip(it.clip, it.atMs, 0, 0) }
        p.audio.forEach { a ->
            if (a.sound.volume > 0f) list += Voice(a.atMs * FRAMES_PER_MS, a.lenMs * FRAMES_PER_MS, a.uri, a.sound,
                TimeMap.steady(a.inMs, a.outMs, a.speed), a.inMs.toDouble(), 0, 0, a.kind == AudioKind.VOICE, true)
        }
        list.forEach { v -> old[Triple(v.uri, v.at, v.map.lenMs)]?.let { v.stretch = it.stretch } }
        total = p.totalMs * FRAMES_PER_MS
        duck = if (list.any { it.sound.duck }) duckCurve(list, p.totalMs) else FloatArray(0)
        voices = list
    }

    private fun duckCurve(list: List<Voice>, totalMs: Long): FloatArray {
        val n = (totalMs / DUCK_MS + 1).toInt()
        val talk = FloatArray(n)
        for (v in list) {
            if (!v.talk || v.sound.duck) continue
            val lv = levels(v.uri) ?: continue
            for (k in 0 until n) {
                val local = k * DUCK_MS.toLong() - v.at / FRAMES_PER_MS
                if (local < 0 || local >= v.len / FRAMES_PER_MS) continue
                val i = (v.map.srcAt(local.toDouble()) / LevelMeter.HOP_MS).toInt()
                if (i in lv.indices && (lv[i].toInt() and 255) * min(1f, v.sound.volume) > TALK_LEVEL) talk[k] = 1f
            }
        }
        // Hold through short pauses, then smooth, looking slightly ahead so the music is already down on the first word.
        val held = FloatArray(n)
        var last = -10_000
        for (k in 0 until n) { if (talk[k] > 0) last = k; if (k - last <= 350 / DUCK_MS) held[k] = 1f }
        val sums = FloatArray(n + 1)
        for (k in 0 until n) sums[k + 1] = sums[k] + held[k]
        val w = 160 / DUCK_MS
        return FloatArray(n) { k ->
            val a = max(0, k - w / 2)
            val b = min(n, k + w + 1)
            1 - .74f * (sums[b] - sums[a]) / (b - a)
        }
    }

    /** Fills [out] with [n] stereo frames starting at frame [start] of the timeline. */
    fun render(start: Long, n: Int, out: FloatArray) {
        out.fill(0f, 0, n * 2)
        if (tmp.size < n * 2) { tmp = ShortArray(n * 2); tmpF = FloatArray(n * 2) }
        for (v in voices) {
            val from = max(start, v.at)
            val to = min(min(start + n, v.at + v.len), total)
            if (to <= from) continue
            val src = pcm(v.uri, v.sound) ?: continue
            val count = (to - from).toInt()
            val local = from - v.at
            val o = (from - start).toInt() * 2
            if (v.plain) {
                src.read((v.inMs * FRAMES_PER_MS).toLong() + local, count, tmp)
                for (i in 0 until count * 2) tmpF[i] = tmp[i] / 32768f
            } else {
                val s = v.stretch?.takeIf { it.src === src } ?: Stretch(src, v.map).also { v.stretch = it }
                if (v.keepPitch) s.read(local, count, tmpF) else s.resample(local, count, tmpF)
            }
            var i = 0
            while (i < count) {
                val m = min(BLOCK, count - i)
                val d0 = if (v.sound.duck) duckAt(from + i) else 1f
                val d1 = if (v.sound.duck) duckAt(from + i + m) else 1f
                val g0 = v.gain(local + i) * d0
                val g1 = v.gain(local + i + m) * d1
                for (k in 0 until m) {
                    val g = g0 + (g1 - g0) * k / m
                    out[o + (i + k) * 2] += tmpF[(i + k) * 2] * g
                    out[o + (i + k) * 2 + 1] += tmpF[(i + k) * 2 + 1] * g
                }
                i += m
            }
        }
        // Catch peaks instead of clipping them.
        for (i in 0 until n) {
            val peak = max(abs(out[i * 2]), abs(out[i * 2 + 1]))
            if (peak * limit > CEILING) limit = CEILING / peak else limit += (1 - limit) * .00025f
            out[i * 2] *= limit
            out[i * 2 + 1] *= limit
        }
    }

    private fun duckAt(frame: Long): Float {
        if (duck.isEmpty()) return 1f
        val x = frame.toFloat() / (DUCK_MS * FRAMES_PER_MS)
        val i = x.toInt().coerceIn(0, duck.lastIndex)
        val b = duck[(i + 1).coerceAtMost(duck.lastIndex)]
        return duck[i] + (b - duck[i]) * (x - i).coerceIn(0f, 1f)
    }

    companion object {
        private const val BLOCK = 64
        private const val DUCK_MS = 20
        private const val TALK_LEVEL = 62
        private const val CEILING = .97f
    }
}

/**
 * Changes speed without changing pitch. It cuts the sound into overlapping pieces and, for each one, looks around
 * the ideal position for the spot that lines up best with what was just played.
 */
class Stretch(val src: Pcm, private val map: TimeMap) {
    private val win = FloatArray(W) { (.5 - .5 * cos(2 * PI * (it + .5) / W)).toFloat() }
    private val piece = ShortArray((W + 2 * S) * 2)
    private val follow = ShortArray(H * 2)
    private val tail = FloatArray(H * 2)
    private val ready = FloatArray(H * 2)
    private var next = Long.MIN_VALUE
    private var lastStart = 0L
    private var pos = Long.MIN_VALUE

    private fun ideal(k: Long): Long = (map.srcAt((k * H + H).toDouble() / FRAMES_PER_MS) * FRAMES_PER_MS).toLong() - H

    private fun grain(k: Long, fresh: Boolean) {
        val want = ideal(k)
        src.read(want - S, W + 2 * S, piece)
        var off = 0
        if (!fresh) {
            src.read(lastStart + H, H, follow)
            var best = -Float.MAX_VALUE
            for (d in -S..S step 8) { val c = match(d, 8); if (c > best) { best = c; off = d } }
            val centre = off
            best = -Float.MAX_VALUE
            for (d in max(-S, centre - 7)..min(S, centre + 7)) { val c = match(d, 3); if (c > best) { best = c; off = d } }
        }
        val base = (S + off) * 2
        for (i in 0 until H * 2) {
            ready[i] = tail[i] + piece[base + i] / 32768f * win[i / 2]
            tail[i] = piece[base + H * 2 + i] / 32768f * win[H + i / 2]
        }
        lastStart = want + off
    }

    private fun match(d: Int, step: Int): Float {
        var c = 0f
        var e = 1f
        val base = (S + d) * 2
        var i = 0
        while (i < H) {
            val a = piece[base + i * 2].toFloat()
            c += a * follow[i * 2]
            e += a * a
            i += step
        }
        return c / sqrt(e)
    }

    fun read(from: Long, n: Int, out: FloatArray) {
        if (from != pos) { next = from / H; tail.fill(0f); if (next > 0) grain(next - 1, true) else grain(-1, true); grain(next, false); pos = from }
        var done = 0
        while (done < n) {
            val k = pos / H
            if (k != next) { next = k; grain(k, false) }
            val i = (pos % H).toInt()
            val m = min(H - i, n - done)
            ready.copyInto(out, done * 2, i * 2, (i + m) * 2)
            done += m
            pos += m
        }
    }

    /** The tape-deck way: pitch follows speed. */
    fun resample(from: Long, n: Int, out: FloatArray) {
        val a = map.srcAt(from.toDouble() / FRAMES_PER_MS) * FRAMES_PER_MS
        val b = map.srcAt((from + n).toDouble() / FRAMES_PER_MS) * FRAMES_PER_MS
        val base = a.toLong() - 1
        val count = (b - a).toInt() + 5
        val buf = ShortArray(count * 2)
        src.read(base, count, buf)
        for (i in 0 until n) {
            val x = a + (b - a) * i / n - base
            val j = x.toInt().coerceIn(1, count - 3)
            val f = (x - j).toFloat()
            for (c in 0..1) {
                val p0 = buf[(j - 1) * 2 + c]; val p1 = buf[j * 2 + c]; val p2 = buf[(j + 1) * 2 + c]; val p3 = buf[(j + 2) * 2 + c]
                out[i * 2 + c] = (p1 + .5f * f * (p2 - p0 + f * (2f * p0 - 5f * p1 + 4f * p2 - p3 + f * (3f * (p1 - p2) + p3 - p0)))) / 32768f
            }
        }
    }

    private companion object { const val W = 2048; const val H = W / 2; const val S = 480 }
}

/** In-place FFT, power-of-two sizes. */
class Fft(val n: Int) {
    private val cosT = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { sin(2 * PI * it / n).toFloat() }
    fun run(re: FloatArray, im: FloatArray, inverse: Boolean = false) {
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val a = re[i]; re[i] = re[j]; re[j] = a; val b = im[i]; im[i] = im[j]; im[j] = b }
        }
        var len = 2
        while (len <= n) {
            val step = n / len
            for (i in 0 until n step len) for (k in 0 until len / 2) {
                val w = k * step
                val s = if (inverse) sinT[w] else -sinT[w]
                val a = i + k
                val b = a + len / 2
                val r = re[b] * cosT[w] - im[b] * s
                val m = re[b] * s + im[b] * cosT[w]
                re[b] = re[a] - r; im[b] = im[a] - m; re[a] += r; im[a] += m
            }
            len = len shl 1
        }
        if (inverse) for (i in 0 until n) { re[i] /= n; im[i] /= n }
    }
}

/** Reads stretches of a sound as mono at a lower rate, with a simple low-pass. [down] must divide 48000 evenly. */
fun Pcm.mono(from: Long, n: Int, down: Int): FloatArray {
    val taps = down * 6 + 1
    val h = FloatArray(taps) { i ->
        val x = (i - taps / 2).toDouble()
        val s = if (x == 0.0) 1.0 else sin(PI * x / down * .92) / (PI * x / down * .92)
        (s * (.54 + .46 * cos(2 * PI * x / taps))).toFloat()
    }
    val sum = h.sum()
    for (i in h.indices) h[i] /= sum
    val need = n * down + taps
    val buf = ShortArray(need * 2)
    read(from - taps / 2, need, buf)
    val m = FloatArray(need) { (buf[it * 2] + buf[it * 2 + 1]) / 65536f }
    return FloatArray(n) { i -> var a = 0f; val b = i * down; for (k in 0 until taps) a += h[k] * m[b + k]; a }
}
