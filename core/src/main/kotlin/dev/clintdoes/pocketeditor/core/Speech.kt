package dev.clintdoes.pocketeditor.core

import kotlin.math.ceil
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** The picture of sound the English caption model reads: 80 mel bands every 10 ms, levelled per band. Input is 16 kHz mono. */
class MelFrontEnd {
    private val fft = Fft(N)
    private val win = FloatArray(WIN) { (.5 - .5 * cos(2 * PI * it / (WIN - 1))).toFloat() }
    private val mel = filters()

    fun features(x: FloatArray): Pair<FloatArray, Int> {
        val frames = x.size / HOP + 1
        val out = FloatArray(BANDS * frames)
        val re = FloatArray(N); val im = FloatArray(N)
        val pad = (N - WIN) / 2
        for (t in 0 until frames) {
            re.fill(0f); im.fill(0f)
            val start = t * HOP - N / 2 + pad
            for (i in 0 until WIN) {
                val k = start + i
                if (k in x.indices) re[pad + i] = (x[k] - if (k > 0) .97f * x[k - 1] else 0f) * win[i]
            }
            fft.run(re, im)
            for (b in 0 until BANDS) {
                var e = 0f
                val f = mel[b]
                for (j in f.w.indices) { val k = f.from + j; e += f.w[j] * (re[k] * re[k] + im[k] * im[k]) }
                out[b * frames + t] = ln(e + 5.9604645e-8f)
            }
        }
        for (b in 0 until BANDS) {
            var m = 0.0
            for (t in 0 until frames) m += out[b * frames + t]
            m /= frames
            var v = 0.0
            for (t in 0 until frames) v += (out[b * frames + t] - m).pow(2)
            val sd = sqrt(v / max(1, frames - 1)) + 1e-5
            for (t in 0 until frames) out[b * frames + t] = ((out[b * frames + t] - m) / sd).toFloat()
        }
        return out to frames
    }

    private class Band(val from: Int, val w: FloatArray)
    private fun filters(): List<Band> {
        fun toMel(f: Double) = if (f < 1000) f * 3 / 200 else 15 + ln(f / 1000) / ln(6.4) * 27
        fun toHz(m: Double) = if (m < 15) m * 200 / 3 else 1000 * 6.4.pow((m - 15) / 27)
        val top = toMel(8000.0)
        val hz = DoubleArray(BANDS + 2) { toHz(top * it / (BANDS + 1)) }
        return List(BANDS) { b ->
            val lo = hz[b]; val mid = hz[b + 1]; val hi = hz[b + 2]
            val w = DoubleArray(N / 2 + 1) { k -> val f = k * 16000.0 / N; max(0.0, min((f - lo) / (mid - lo), (hi - f) / (hi - mid))) * 2 / (hi - lo) }
            val a = w.indexOfFirst { it > 0 }.coerceAtLeast(0)
            val z = w.indexOfLast { it > 0 }.coerceAtLeast(a)
            Band(a, FloatArray(z - a + 1) { w[a + it].toFloat() })
        }
    }

    companion object { const val BANDS = 80; private const val N = 512; private const val WIN = 400; private const val HOP = 160 }
}

object Speech {
    /** Turns per-frame scores into timed words. [scores] is frames x tokens. Tokens beginning with the word mark start a new word. */
    fun decode(scores: FloatArray, frames: Int, tokens: List<String>, blank: Int, frameMs: Double, offsetMs: Long): List<Word> {
        val v = tokens.size
        val out = ArrayList<Word>()
        val word = StringBuilder()
        var start = 0
        var last = 0
        var prev = -1
        fun flush() {
            if (word.isNotEmpty()) out += Word(word.toString(), offsetMs + (start * frameMs).roundToLong(), offsetMs + ((last + 1) * frameMs).roundToLong())
            word.clear()
        }
        for (t in 0 until frames) {
            var best = 0
            for (k in 1 until v) if (scores[t * v + k] > scores[t * v + best]) best = k
            if (best != blank && best != prev) {
                val s = tokens[best]
                if (!s.startsWith("<")) {
                    val opens = s.startsWith("▁") || s.isBlank()
                    if (opens) flush()
                    val body = s.trimStart('▁', ' ')
                    if (word.isEmpty()) start = t
                    word.append(body)
                    last = t
                }
            }
            prev = best
        }
        flush()
        return out
    }

    /**
     * Cuts a long recording at its quietest moments so the model never has to swallow more than [maxMs] at once.
     * Stretches with nobody talking are skipped.
     */
    fun chunks(levels: ByteArray, totalMs: Long, maxMs: Long = 22_000): List<LongRange> {
        val out = ArrayList<LongRange>()
        for (r in Silence.keep(levels, 0, totalMs, minGapMs = 1200, padMs = 250)) {
            var a = r.first
            while (r.last - a > maxMs) {
                val lo = ((a + maxMs * 6 / 10) / LevelMeter.HOP_MS).toInt()
                val hi = min(levels.size, ((a + maxMs) / LevelMeter.HOP_MS).toInt())
                var cut = hi; var quiet = Int.MAX_VALUE
                for (i in lo until hi - 8) { var s = 0; for (k in 0 until 8) s += levels[i + k].toInt() and 255; if (s < quiet) { quiet = s; cut = i + 4 } }
                val at = cut * LevelMeter.HOP_MS.toLong()
                out += a..at
                a = at
            }
            if (r.last - a > 200) out += a..r.last
        }
        return out
    }

    /** Models mark a sound slightly after it begins. This pulls starts forward and gives each word a natural end. */
    fun settle(words: List<Word>, leadMs: Long): List<Word> {
        val s = words.map { it.copy(startMs = max(0L, it.startMs - leadMs)) }.sortedBy { it.startMs }
        return s.mapIndexed { i, w ->
            val next = s.getOrNull(i + 1)?.startMs ?: Long.MAX_VALUE
            // A full stop is often heard long after the word, once it has gone quiet. No word takes that long to say.
            val natural = min(w.endMs + 180, w.startMs + 700 + 90L * w.text.length)
            w.copy(endMs = min(next, if (next - natural < 260) next else natural).coerceAtLeast(w.startMs + 60))
        }
    }

    /** Words that sound unfinished at the end of a line. */
    private val LEANING = ("a an the and or but nor of to in on at for with by from into onto over under about through than like as if so because " +
        "my your his her our their its this that these those no not very i we you he she they it's i'm is are was were be been am will would can could should has have had do does did").split(' ').toSet()

    /**
     * Groups words into short phrases. A pause or the end of a sentence always breaks. In between, the split is the one
     * that reads best: lines of even length that do not end on a word like "the".
     */
    fun phrases(words: List<Word>, maxWords: Int, maxChars: Int = 26): List<Caption> {
        val out = ArrayList<Caption>()
        var from = 0
        for (i in words.indices) {
            val next = words.getOrNull(i + 1)
            if (next == null || next.startMs - words[i].endMs > 320 || words[i].text.last() in ".?!…:;") { out += split(words.subList(from, i + 1), maxWords, maxChars); from = i + 1 }
        }
        return out
    }

    private fun split(run: List<Word>, maxWords: Int, maxChars: Int): List<Caption> {
        val n = run.size
        val target = n / ceil(n / maxWords.toDouble())
        val best = DoubleArray(n + 1) { if (it == 0) 0.0 else Double.MAX_VALUE }
        val cut = IntArray(n + 1)
        for (b in 1..n) {
            var chars = -1
            for (a in b - 1 downTo max(0, b - maxWords)) {
                chars += run[a].text.length + 1
                if (chars > maxChars && b - a > 1) break
                var cost = (b - a - target) * (b - a - target)
                if (b - a == 1 && n > 1) cost += 3
                if (b < n) { val last = run[b - 1].text; if (last.endsWith(',')) cost -= 2.5 else if (last.lowercase() in LEANING) cost += 2.5 }
                if (best[a] + cost < best[b]) { best[b] = best[a] + cost; cut[b] = a }
            }
        }
        val out = ArrayList<Caption>()
        var b = n
        while (b > 0) { out.add(0, Caption(newId(), run.subList(cut[b], b).toList())); b = cut[b] }
        return out
    }

    fun regroup(captions: List<Caption>, maxWords: Int): List<Caption> = phrases(captions.flatMap { it.words }, maxWords)

    /** New text for a phrase, keeping the timing of words that did not change. */
    fun retext(c: Caption, text: String): Caption? {
        val parts = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        if (parts.size == c.words.size) return c.copy(words = c.words.mapIndexed { i, w -> w.copy(text = parts[i]) })
        val total = parts.sumOf { it.length + 1 }.toDouble()
        var t = c.atMs.toDouble()
        val span = (c.endMs - c.atMs).toDouble()
        return c.copy(words = parts.map { s ->
            val a = t; t += span * (s.length + 1) / total
            Word(s, a.roundToLong(), t.roundToLong(), c.words.any { it.strong && it.text.equals(s, true) })
        })
    }

    private val FILLERS = setOf("um", "uh", "umm", "uhm", "erm", "hmm", "mm", "mhm", "uh-huh")
    fun isFiller(w: Word) = w.text.lowercase().trim('.', ',', '?', '!') in FILLERS

    /** Takes out um and uh. If one of them opened a sentence, the next word takes over its capital. */
    fun withoutFillers(words: List<Word>): List<Word> {
        val out = ArrayList<Word>()
        var capital = false
        for (w in words) {
            if (isFiller(w)) { capital = capital || w.text.first().isUpperCase(); continue }
            out += if (capital) w.copy(text = w.text.replaceFirstChar { it.uppercase() }) else w
            capital = false
        }
        return out
    }
}

object Srt {
    private fun stamp(ms: Long) = "%02d:%02d:%02d,%03d".format(ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000)
    fun write(c: List<Caption>): String = c.mapIndexed { i, x -> "${i + 1}\n${stamp(x.atMs)} --> ${stamp(x.endMs)}\n${x.text}\n" }.joinToString("\n")
    fun read(s: String): List<Caption> {
        val time = Regex("""(\d+):(\d+):(\d+)[,.](\d+)\s*-->\s*(\d+):(\d+):(\d+)[,.](\d+)""")
        return s.replace("\r", "").removePrefix("\uFEFF").split(Regex("\n\\s*\n")).mapNotNull { block ->
            val lines = block.trim().lines()
            val i = lines.indexOfFirst { time.containsMatchIn(it) }
            if (i < 0) return@mapNotNull null
            val g = time.find(lines[i])!!.groupValues.drop(1).map { it.toLong() }
            val a = g[0] * 3600000 + g[1] * 60000 + g[2] * 1000 + g[3]
            val b = g[4] * 3600000 + g[5] * 60000 + g[6] * 1000 + g[7]
            val text = lines.drop(i + 1).joinToString(" ").replace(Regex("<[^>]+>"), "").trim()
            if (text.isEmpty() || b <= a) null else Speech.retext(Caption(newId(), listOf(Word("x", a, b))), "$text ").let { c ->
                if (c != null && c.words.size == 1) c.copy(words = listOf(Word(text, a, b))) else c
            }
        }
    }
}
