package dev.clintdoes.pocketeditor.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class LookAndSpeechTest {
    private val dir = File(System.getProperty("models").orEmpty().ifEmpty { "none" })

    @Test fun neutralLookCostsNothing() = assertNull(Grade.bake(Look(adjust = Adjust(vignette = .5f, grain = .4f))))

    @Test fun greysStayGreyAndOrdered() {
        for (a in listOf(Adjust(contrast = .6f), Adjust(contrast = -.5f), Adjust(shadows = 1f, highlights = -1f), Adjust(exposure = .5f), Adjust(blacks = -1f, whites = 1f), Adjust(fade = 1f), Adjust(saturation = 1f, vibrance = 1f))) {
            val lut = Grade.bake(Look(adjust = a))!!; var last = -1
            for (i in 0 until Grade.SIZE) { val o = (i * Grade.SIZE * Grade.SIZE + i * Grade.SIZE + i) * 4; val c = (0..2).map { lut[o + it].toInt() and 255 }; assertTrue("$a", c.max() - c.min() <= 4); assertTrue("$a at $i", c[1] >= last - 1); last = c[1] }
        }
    }

    @Test fun mixZeroIsOriginalAndCubeMatches() {
        val n = 5; val id = Cube(n, FloatArray(n * n * n * 3) { i -> val k = i / 3; when (i % 3) { 0 -> k % n; 1 -> k / n % n; else -> k / n / n } / (n - 1f) })
        val px = IntArray(500) { 0xFF000000.toInt() or (it * 33_391) }; val q = px.copyOf(); Grade.apply(Grade.bake(Look(filter = "x"), id)!!, q)
        for (i in px.indices) for (s in listOf(0, 8, 16)) assertTrue(abs((px[i] shr s and 255) - (q[i] shr s and 255)) <= 2)
        val text = "TITLE \"t\"\nLUT_3D_SIZE 2\n" + (0 until 8).joinToString("\n") { "${it and 1} ${it shr 1 and 1} ${it shr 2}" }
        assertEquals(2, Cube.parse(text).n)
        try { Cube.parse("LUT_3D_SIZE 2\n0 0 0\n"); fail() } catch (_: IllegalArgumentException) {}
    }

    @Test fun curvesDoNotOvershoot() { val t = Grade.curveTable(floatArrayOf(0f, 0f, .2f, .6f, .25f, .62f, 1f, 1f)); for (i in 1..255) assertTrue(t[i] >= t[i - 1] - 1e-5 && t[i] <= 1.0001f) }

    @Test fun phrasesAndSrt() {
        val w = "So this is how you build an app, and it works. Really well".split(" ").mapIndexed { i, s -> Word(s, i * 300L, i * 300L + 280) }
        val c = Speech.phrases(w, 4)
        assertTrue(c.all { it.words.size <= 5 }); assertEquals(w.size, c.sumOf { it.words.size }); assertTrue(c.any { it.text.endsWith("works.") })
        val back = Srt.read(Srt.write(c)); assertEquals(c.map { it.text }, back.map { it.text }); assertEquals(c.map { it.atMs }, back.map { it.atMs })
        val e = Speech.retext(c[0], "So here is a longer line now")!!; assertEquals(7, e.words.size); assertEquals(c[0].endMs, e.endMs)
        assertEquals(c[0].words[1].startMs, Speech.retext(c[0], c[0].text.replace("this", "that"))!!.words[1].startMs)
    }

    @Test fun phrasesReadWell() {
        fun lines(t: String, max: Int = 4) = Speech.phrases(t.split(" ").mapIndexed { i, x -> Word(x, i * 300L, i * 300L + 280) }, max).map { it.text }
        assertEquals(listOf("Three days", "on the coast."), lines("Three days on the coast."))
        assertEquals(listOf("One phone", "and no laptop."), lines("One phone and no laptop."))
        assertEquals(listOf("On the second", "day we climbed", "the paper hills."), lines("On the second day we climbed the paper hills."))
        assertEquals(listOf("What a trip."), lines("What a trip."))
        assertEquals(listOf("Yes.", "Of course."), lines("Yes. Of course."))
        for (max in 1..9) for (l in lines("Then we drove home through the city at night, and nobody said a word until we saw the lights.", max)) assertTrue(l, l.split(" ").size <= max)
        // A long pause always starts a new line.
        assertEquals(2, Speech.phrases(listOf(Word("wait", 0, 300), Word("here", 1200, 1500)), 4).size)
    }

    @Test fun fillersLeaveCleanSentences() {
        val w = listOf(Word("Um,", 0, 200), Word("this", 200, 400), Word("is", 400, 500), Word("uh", 500, 700), Word("it.", 700, 900))
        assertEquals("This is it.", Speech.withoutFillers(w).joinToString(" ") { it.text })
    }

    @Test fun aLateFullStopDoesNotStretchTheWord() {
        val s = Speech.settle(listOf(Word("What", 1000, 1200), Word("trip.", 1400, 4300)), 60)
        assertTrue("${s[1]}", s[1].endMs - s[1].startMs in 300..1200); assertEquals(s[1].startMs, s[0].endMs)
    }

    @Test fun dftMatchesDefinition() {
        val n = 960; val re = FloatArray(n) { sin(it * .37f) + .3f * sin(it * 1.9f) }; val im = FloatArray(n); val a = re.copyOf(); val b = im.copyOf(); val d = Dft(n); d.run(a, b, false)
        for (k in listOf(0, 1, 57, 290, 481)) { var x = 0.0; var y = 0.0; for (i in 0 until n) { x += re[i] * kotlin.math.cos(2 * PI * k * i / n); y -= re[i] * sin(2 * PI * k * i / n) }; assertEquals(x, a[k].toDouble(), .02); assertEquals(y, b[k].toDouble(), .02) }
        d.run(a, b, true); assertArrayEquals(re, a, 1e-3f)
    }

    @Test fun updateFileIsChecked() {
        val pre = "https://github.com/clintdoesdev/PocketEditor/releases/"; val sha = "a".repeat(64)
        fun f(apk: String = pre + "x.apk", s: String = sha) = """{"versionCode":10100,"versionName":"1.1.0","apk":"$apk","sha256":"$s","size":20000000,"notes":["New"],"extra":1}"""
        val r = Release.parse(f(), pre); assertTrue(r.isFor(10000, 35)); assertTrue(!r.isFor(10100, 35)); assertTrue(!r.isFor(10000, 28))
        for (bad in listOf(f("https://evil.example/x.apk"), f(s = "123"), "{}", "<html>")) try { Release.parse(bad, pre); fail(bad) } catch (_: Exception) {}
    }

    @Test fun releaseWithoutUpdateFileStillWorks() {
        val pre = "https://github.com/clintdoesdev/PocketEditor/releases/"; val sha = "b".repeat(64)
        fun f(tag: String = "v1.2.3", name: String = "PocketEditor-1.2.3 (1).apk", url: String = pre + "download/v1.2.3/PocketEditor-1.2.3.1.apk", digest: String = "\"sha256:$sha\"") = """
            {"url":"x","tag_name":"$tag","draft":false,"body":"Better.\r\n\r\n- Faster export\r\n* New effects\r\n\r\n**Install:** open it","assets":[
            {"name":"notes.txt","size":120,"digest":null,"browser_download_url":"${pre}download/v1.2.3/notes.txt"},{"name":"$name","size":43000000,"digest":$digest,"browser_download_url":"$url","state":"uploaded"}]}"""
        val r = Release.fromGitHub(f(), pre)
        assertEquals(10203, r.versionCode); assertEquals("1.2.3", r.versionName); assertEquals(sha, r.sha256); assertEquals(43_000_000, r.size); assertEquals(listOf("Faster export", "New effects"), r.notes)
        assertEquals("", Release.fromGitHub(f(digest = "null"), pre).sha256)
        assertEquals(r, Release.kept(r.keep(), pre)); try { Release.kept(r.keep(), "https://example.com/"); fail() } catch (_: IllegalArgumentException) {}
        for (bad in listOf(f(tag = "nightly"), f(name = "app.zip"), f(url = "https://evil.example/x.apk"), """{"tag_name":"v1.0.0","assets":[]}""", "<html>")) try { Release.fromGitHub(bad, pre); fail(bad) } catch (_: Exception) {}
    }

    @Test fun filtersAreAllDifferent() {
        val luts = Filters.all.associate { it.id to Grade.bake(Look(filter = it.id))!! }
        assertEquals(Filters.all.size, luts.values.map { it.contentHashCode() }.distinct().size)
        if (dir.exists()) { File(dir, "luts").mkdirs(); luts.forEach { (k, v) -> File(dir, "luts/$k.bin").writeBytes(v) } }
    }

    private fun wav(name: String): ArrayPcm {
        val b = ByteBuffer.wrap(File(dir, name).readBytes()).order(ByteOrder.LITTLE_ENDIAN); val rate = b.getInt(24); assertEquals(16_000, rate); b.position(44)
        val x = ShortArray(b.remaining() / 2) { b.short }
        return ArrayPcm(ShortArray(x.size * 6) { i -> val f = i / 2; val j = f / 3; val n = x.getOrElse(j + 1) { 0 }; (x[j] + (n - x[j]) * (f % 3) / 3).toShort() })
    }
    private fun levels(s: Pcm): ByteArray { val l = LevelMeter(); val b = ShortArray(960); for (i in 0 until s.frames / 480) { s.read(i * 480, 480, b); l.add(b, 480) }; return l.levels }

    @Test fun hearsEnglish() {
        assumeTrue(File(dir, "parakeet.onnx").exists())
        val s = wav("en0.wav"); val ms = s.frames / 48
        Captioner(File(dir, "parakeet.onnx"), File(dir, "parakeet.txt"), SpeechKind.ENGLISH, 2).use { c ->
            val t = System.nanoTime(); val w = c.run(s, levels(s), ms); println("english: ${w.joinToString(" ") { "${it.text}@${it.startMs}-${it.endMs}" }} in ${(System.nanoTime() - t) / 1_000_000} ms for $ms ms")
            val text = w.joinToString(" ") { it.text }.lowercase(); assertTrue(text, text.contains("after early nightfall") && text.contains("yellow lamps") && text.contains("here and there"))
            assertTrue(w.zipWithNext().all { (a, b) -> a.startMs < b.startMs && a.endMs <= b.startMs })
        }
        val l = wav("en1.wav"); Captioner(File(dir, "parakeet.onnx"), File(dir, "parakeet.txt"), SpeechKind.ENGLISH, 2).use { println("long: " + it.run(l, levels(l), l.frames / 48).joinToString(" ") { x -> x.text }) }
    }

    @Test fun hearsManyLanguages() {
        assumeTrue(File(dir, "omni.onnx").exists())
        val s = wav("en0.wav"); Captioner(File(dir, "omni.onnx"), File(dir, "omni.txt"), SpeechKind.MANY_LANGUAGES, 2).use { c -> val w = c.run(s, levels(s), s.frames / 48); println("many: ${w.joinToString(" ") { it.text }}"); assertTrue(w.size > 12 && w.any { it.text == "yellow" }) }
    }

    @Test fun removesNoise() {
        assumeTrue(File(dir, "dpdf.onnx").exists())
        val clean = wav("en0.wav"); val n = clean.frames.toInt(); val x = ShortArray(n * 2); clean.read(0, n, x); val r = java.util.Random(3)
        val noisy = ShortArray(n * 2); for (i in 0 until n) { val v = (r.nextGaussian() * 900).toInt(); noisy[i * 2] = (x[i * 2] + v).toShort(); noisy[i * 2 + 1] = (x[i * 2 + 1] + v).toShort() }
        val out = ArrayList<Short>(n * 2); val t = System.nanoTime()
        Denoiser(File(dir, "dpdf.onnx")).use { d -> assertTrue(d.run(ArrayPcm(noisy), 1f) { b, k -> for (i in 0 until k * 2) out += b[i] }) }
        assertEquals(n * 2, out.size)
        fun rms(a: IntRange, f: (Int) -> Double) = sqrt(a.sumOf { f(it).let { v -> v * v } } / a.count())
        val lv = levels(clean); val quiet = lv.indices.filter { (lv[it].toInt() and 255) < 14 && it > 30 && it < lv.size - 10 }; val loud = lv.indices.filter { (lv[it].toInt() and 255) > 110 }
        fun lev(idx: List<Int>, f: (Int) -> Double) = idx.map { h -> rms(h * 960 until h * 960 + 960, f) }.average()
        val before = lev(quiet) { noisy[it].toDouble() }; val after = lev(quiet) { out[it].toDouble() }
        println("noise: pauses $before -> $after (${quiet.size}), speech ${lev(loud) { x[it].toDouble() }} -> ${lev(loud) { out[it].toDouble() }}, ${(System.nanoTime() - t) / 1_000_000} ms for ${n / 48} ms")
        assertTrue(after < before * .2); assertTrue(lev(loud) { out[it].toDouble() } > .7 * lev(loud) { x[it].toDouble() })
        // Speech must come out at the same moment it went in.
        fun corr(lag: Int): Double { var s = 0.0; for (i in 48_000 until 200_000 step 3) s += x[i * 2].toDouble() * out[(i + lag) * 2]; return s }
        val best = (-2400..2400 step 8).maxBy { corr(it) }; println("delay $best frames"); assertTrue(abs(best) <= 16)
    }
}
