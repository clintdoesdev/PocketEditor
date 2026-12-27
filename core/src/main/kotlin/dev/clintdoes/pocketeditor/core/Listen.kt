package dev.clintdoes.pocketeditor.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Finds the beats in music: listens for energy jumps, works out the tempo, then lays down the steadiest matching pulse. */
object Beats {
    private const val DOWN = 4          // 12 kHz is plenty for drums
    private const val N = 512
    private const val HOP = 120         // 10 ms

    class Result(val beats: List<Long>, val bpm: Float)

    fun find(src: Pcm, progress: (Float) -> Unit = {}): Result {
        val frames = src.frames.coerceAtMost(RATE * 60L * 12)
        val hops = ((frames / DOWN - N) / HOP).toInt()
        if (hops < 200) return Result(emptyList(), 0f)
        val fft = Fft(N)
        val win = FloatArray(N) { (.5 - .5 * kotlin.math.cos(2 * Math.PI * it / N)).toFloat() }
        val bands = 24
        val edge = IntArray(bands + 1) { (1.0 * exp(ln(N / 2.0) * it / bands)).roundToInt().coerceIn(1, N / 2) }
        var prev = FloatArray(bands)
        val flux = FloatArray(hops)
        val block = 200
        var h = 0
        while (h < hops) {
            val m = min(block, hops - h)
            val x = src.mono(h.toLong() * HOP * DOWN, m * HOP + N, DOWN)
            for (k in 0 until m) {
                val re = FloatArray(N) { x[k * HOP + it] * win[it] }
                val im = FloatArray(N)
                fft.run(re, im)
                val cur = FloatArray(bands) { b ->
                    var e = 0f
                    for (i in edge[b] until max(edge[b] + 1, edge[b + 1])) e += re[i] * re[i] + im[i] * im[i]
                    ln(1 + 1000 * e)
                }
                var f = 0f
                for (b in 0 until bands) f += max(0f, cur[b] - prev[b]) * (if (b < 8) 1.6f else 1f)
                flux[h + k] = f
                prev = cur
            }
            h += m
            progress(.9f * h / hops)
        }
        flux[0] = 0f
        // Remove the slow trend so quiet passages count too.
        val env = FloatArray(hops)
        for (i in 0 until hops) {
            val a = max(0, i - 40); val b = min(hops, i + 40)
            var s = 0f
            for (k in a until b) s += flux[k]
            env[i] = max(0f, flux[i] - s / (b - a))
        }
        val sd = sqrt(env.fold(0f) { a, v -> a + v * v } / hops) + 1e-6f
        for (i in env.indices) env[i] /= sd
        // Tempo by self-similarity, gently preferring around 120 a minute.
        var bestLag = 50; var best = -1f
        for (lag in 33..100) {
            var s = 0f
            for (i in lag until hops) s += env[i] * env[i - lag]
            for (i in 2 * lag until hops) s += .5f * env[i] * env[i - 2 * lag]
            val w = exp(-.5f * (ln(lag / 50f) / ln(2f) / .9f).let { it * it })
            if (s * w > best) { best = s * w; bestLag = lag }
        }
        // Dynamic programming: every beat is worth its own energy plus the best earlier beat about one period back.
        val score = env.copyOf()
        val from = IntArray(hops) { -1 }
        for (i in 0 until hops) {
            var top = 0f; var at = -1
            for (j in max(0, i - 2 * bestLag)..(i - bestLag / 2)) {
                val d = ln((i - j).toFloat() / bestLag)
                val v = score[j] - 680f * d * d
                if (at < 0 || v > top) { top = v; at = j }
            }
            if (at >= 0 && top > 0) { score[i] = env[i] + top; from[i] = at }
        }
        var i = (max(0, hops - bestLag) until hops).maxByOrNull { score[it] } ?: return Result(emptyList(), 0f)
        val beats = ArrayList<Long>()
        while (i >= 0) { beats += (i * HOP + N / 2) * 1000L / (RATE / DOWN); i = from[i] }
        beats.reverse()
        progress(1f)
        return Result(beats, 6000f / bestLag)
    }
}

object Silence {
    /** Stretches worth keeping, in milliseconds, given the loudness every 10 ms. */
    fun keep(levels: ByteArray, inMs: Long, outMs: Long, minGapMs: Long = 450, padMs: Long = 110): List<LongRange> {
        val a = (inMs / LevelMeter.HOP_MS).toInt().coerceIn(0, levels.size)
        val b = (outMs / LevelMeter.HOP_MS).toInt().coerceIn(a, levels.size)
        if (b - a < 20) return listOf(inMs..outMs)
        val v = IntArray(b - a) { levels[a + it].toInt() and 255 }
        val sorted = v.sortedArray()
        val floor = sorted[(sorted.size * .1).toInt()]
        val loud = sorted[(sorted.size * .92).toInt()]
        if (loud < 24) return listOf(inMs..outMs)
        val gate = max(floor * 1.35f + 4, floor + (loud - floor) * .22f)
        val out = ArrayList<LongRange>()
        var start = -1L
        var lastLoud = -1L
        for (i in v.indices) {
            val t = inMs + i * LevelMeter.HOP_MS.toLong()
            if (v[i] < gate) continue
            if (start < 0) start = t
            else if (t - lastLoud > minGapMs) { out += start..lastLoud + LevelMeter.HOP_MS; start = t }
            lastLoud = t
        }
        if (start >= 0) out += start..lastLoud + LevelMeter.HOP_MS
        // A cough of 40 ms is not a sentence.
        val real = out.filter { it.last - it.first >= 80 }
        if (real.isEmpty()) return listOf(inMs..outMs)
        val padded = ArrayList<LongRange>()
        for (r in real) {
            val s = max(inMs, r.first - padMs); val e = min(outMs, r.last + padMs)
            val p = padded.lastOrNull()
            if (p != null && s <= p.last) padded[padded.lastIndex] = p.first..e else padded += s..e
        }
        return padded
    }
}

/** Effects for a voice. They work block by block so an hour-long file needs no more memory than a short one. */
object VoiceFx {
    class Def(val id: String, val name: String)
    val all = listOf(
        Def("studio", "Studio"), Def("deep", "Deep"), Def("giant", "Giant"), Def("helium", "Helium"), Def("robot", "Robot"),
        Def("phone", "Phone"), Def("radio", "Radio"), Def("megaphone", "Megaphone"), Def("hall", "Hall"), Def("echo", "Echo"), Def("water", "Underwater"),
    )

    private fun pitch(id: String) = when (id) { "deep" -> .82; "giant" -> .66; "helium" -> 1.48; else -> 1.0 }

    /** Streams [src] through the effect. [sink] gets interleaved stereo blocks. */
    fun run(id: String, src: Pcm, sink: (ShortArray, Int) -> Unit) {
        val total = src.frames
        val n = 4096
        val block = FloatArray(n * 2)
        val shorts = ShortArray(n * 2)
        val p = pitch(id)
        // Shift pitch by stretching first, then playing the result back faster or slower.
        val stretch = if (p == 1.0) null else Stretch(src, TimeMap.steady(0, total / FRAMES_PER_MS, (1 / p).toFloat()))
        val wide = FloatArray(((n * p).toInt() + 4) * 2)
        val chain = chain(id)
        var at = 0L
        while (at < total) {
            val m = min(n.toLong(), total - at).toInt()
            if (stretch == null) { src.read(at, m, shorts); for (i in 0 until m * 2) block[i] = shorts[i] / 32768f }
            else {
                val a = at * p
                val base = a.toLong()
                val count = (m * p).toInt() + 3
                stretch.read(base, count, wide)
                for (i in 0 until m) {
                    val x = a + i * p - base
                    val j = x.toInt(); val f = (x - j).toFloat()
                    block[i * 2] = wide[j * 2] + (wide[j * 2 + 2] - wide[j * 2]) * f
                    block[i * 2 + 1] = wide[j * 2 + 1] + (wide[j * 2 + 3] - wide[j * 2 + 1]) * f
                }
            }
            chain(block, m)
            for (i in 0 until m * 2) shorts[i] = (block[i].coerceIn(-1f, 1f) * 32767).toInt().toShort()
            sink(shorts, m)
            at += m
        }
    }

    private class Biquad(private val b0: Float, private val b1: Float, private val b2: Float, private val a1: Float, private val a2: Float) {
        private val z = FloatArray(4)
        fun go(x: Float, c: Int): Float { val y = b0 * x + z[c]; z[c] = b1 * x - a1 * y + z[c + 2]; z[c + 2] = b2 * x - a2 * y; return y }
    }
    private fun filter(kind: Char, hz: Double, q: Double, db: Double = 0.0): Biquad {
        val w = 2 * Math.PI * hz / RATE; val cs = kotlin.math.cos(w); val al = kotlin.math.sin(w) / (2 * q); val g = Math.pow(10.0, db / 40)
        val (b0, b1, b2) = when (kind) { 'l' -> Triple((1 - cs) / 2, 1 - cs, (1 - cs) / 2); 'h' -> Triple((1 + cs) / 2, -(1 + cs), (1 + cs) / 2); else -> Triple(1 + al * g, -2 * cs, 1 - al * g) }
        val a0 = if (kind == 'p') 1 + al / g else 1 + al; val a2 = if (kind == 'p') 1 - al / g else 1 - al
        return Biquad((b0 / a0).toFloat(), (b1 / a0).toFloat(), (b2 / a0).toFloat(), (-2 * cs / a0).toFloat(), (a2 / a0).toFloat())
    }

    private fun chain(id: String): (FloatArray, Int) -> Unit {
        fun each(f: (Float, Int, Long) -> Float): (FloatArray, Int) -> Unit { var t = 0L; return { x, n -> for (i in 0 until n) { x[i * 2] = f(x[i * 2], 0, t); x[i * 2 + 1] = f(x[i * 2 + 1], 1, t); t++ } } }
        fun drive(x: Float, k: Float) = kotlin.math.tanh(x * k) / kotlin.math.tanh(k)
        return when (id) {
            "studio" -> {
                val hp = filter('h', 85.0, .7); val mud = filter('p', 280.0, 1.1, -3.0); val air = filter('p', 4200.0, .8, 4.0); val env = FloatArray(2)
                each { x, c, _ ->
                    val y = air.go(mud.go(hp.go(x, c), c), c); val a = abs(y)
                    env[c] += (a - env[c]) * if (a > env[c]) .02f else .0006f
                    val g = if (env[c] > .09f) Math.pow((.09f / env[c]).toDouble(), .62).toFloat() else 1f
                    y * g * 1.9f
                }
            }
            "robot" -> { val d = Array(2) { FloatArray(480) }; each { x, c, t -> val i = (t % 480).toInt(); val m = x * (.35f + .65f * kotlin.math.sin(2 * Math.PI * 52 * t / RATE).toFloat()); val y = m + d[c][i] * .55f; d[c][i] = y; y * .8f } }
            "phone" -> { val h = filter('h', 420.0, .8); val h2 = filter('h', 420.0, .8); val l = filter('l', 3100.0, .8); val l2 = filter('l', 3100.0, .8); each { x, c, _ -> drive(l2.go(l.go(h2.go(h.go(x, c), c), c), c) * 1.6f, 2.2f) } }
            "radio" -> { val h = filter('h', 260.0, .7); val l = filter('l', 4600.0, .7); val p = filter('p', 1700.0, 1.0, 6.0); val r = java.util.Random(4); each { x, c, _ -> drive(p.go(l.go(h.go(x, c), c), c), 1.7f) * .9f + (r.nextFloat() - .5f) * .006f } }
            "megaphone" -> { val h = filter('h', 550.0, 1.0); val l = filter('l', 3600.0, 1.0); val p = filter('p', 1900.0, 2.0, 11.0); each { x, c, _ -> drive(p.go(l.go(h.go(x, c), c), c), 5f) * .75f } }
            "water" -> { val l = filter('l', 520.0, 1.4); val l2 = filter('l', 700.0, .8); each { x, c, t -> l2.go(l.go(x, c), c) * (1.4f + .35f * kotlin.math.sin(2 * Math.PI * 1.7 * t / RATE).toFloat()) } }
            "echo" -> { val d = Array(2) { FloatArray(RATE * 300 / 1000) }; each { x, c, t -> val i = (t % d[c].size).toInt(); val y = x + d[1 - c][i] * .42f; d[c][i] = y; y * .9f } }
            "hall" -> {
                val combs = intArrayOf(1687, 1601, 2053, 2251).map { n -> Array(2) { FloatArray(n + it * 23) } }; val low = Array(4) { FloatArray(2) }
                val alls = intArrayOf(347, 113).map { n -> Array(2) { FloatArray(n + it * 11) } }
                each { x, c, t ->
                    var w = 0f
                    combs.forEachIndexed { k, d -> val i = (t % d[c].size).toInt(); val o = d[c][i]; low[k][c] += (o - low[k][c]) * .55f; d[c][i] = x * .35f + low[k][c] * .83f; w += o }
                    for (d in alls) { val i = (t % d[c].size).toInt(); val o = d[c][i]; d[c][i] = w + o * .5f; w = o - w * .5f }
                    x * .8f + w * .42f
                }
            }
            "deep", "giant" -> { val p = filter('p', 140.0, .8, 3.0); each { x, c, _ -> p.go(x, c) * .95f } }
            else -> { _, _ -> }
        }
    }
}
