package dev.clintdoes.pocketeditor.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

class AudioTest {
    private fun tone(hz: Double, ms: Int, amp: Double = .4) = ArrayPcm(ShortArray(ms * FRAMES_PER_MS * 2) { (sin(2 * PI * hz * (it / 2) / RATE) * amp * 32767).toInt().toShort() })
    private fun clip(uri: String, ms: Long, f: (Clip) -> Clip = { it }) = f(Clip(uri, Media(uri, MediaKind.VIDEO, ms, 9, 16, true), 0, ms))
    private fun hz(x: FloatArray): Double { var n = 0; for (i in 1 until x.size / 2) if (x[i * 2 - 2] < 0 && x[i * 2] >= 0) n++; return n * RATE.toDouble() / (x.size / 2) }
    private fun rms(x: FloatArray, a: Int = 0, b: Int = x.size) = sqrt((a until b).sumOf { x[it].toDouble() * x[it] } / (b - a))
    private fun mix(p: Project, src: Map<String, Pcm>, chunk: Int = 1000, from: Long = 0): FloatArray {
        val m = Mixer({ u, _ -> src[u] }, { u -> LevelMeter().also { l -> val s = src.getValue(u); val b = ShortArray(960); for (i in 0 until s.frames / 480) { s.read(i * 480, 480, b); l.add(b, 480) } }.levels })
        m.load(p)
        val n = (p.totalMs * FRAMES_PER_MS - from).toInt(); val out = FloatArray(n * 2); val buf = FloatArray(chunk * 2)
        var i = 0
        while (i < n) { val k = minOf(chunk, n - i); m.render(from + i, k, buf); buf.copyInto(out, i * 2, 0, k * 2); i += k }
        return out
    }

    @Test fun plainSoundIsUntouched() {
        val s = tone(440.0, 500); val out = mix(Project(main = listOf(clip("a", 500))), mapOf("a" to s))
        val raw = ShortArray(out.size); s.read(0, out.size / 2, raw)
        for (i in out.indices step 97) assertEquals(raw[i] / 32768f, out[i], 1e-4f)
    }

    @Test fun speedKeepsPitch() {
        for (speed in listOf(.5f, .75f, 1.5f, 2f, 3f)) {
            val out = mix(Project(main = listOf(clip("a", 4_000) { it.copy(speed = speed) })), mapOf("a" to tone(440.0, 4_000)))
            assertEquals("$speed", 440.0, hz(out), 6.0); assertEquals("$speed", .4 / sqrt(2.0), rms(out, 20_000, out.size - 20_000), .03)
        }
        val tape = mix(Project(main = listOf(clip("a", 4_000) { it.copy(speed = 2f, keepPitch = false) })), mapOf("a" to tone(440.0, 4_000)))
        assertEquals(880.0, hz(tape), 6.0)
    }

    @Test fun speedCurveKeepsPitch() {
        val out = mix(Project(main = listOf(clip("a", 6_000) { it.copy(curve = SpeedCurves.all.first { c -> c.id == "hero" }.points) })), mapOf("a" to tone(330.0, 6_000)))
        assertEquals(330.0, hz(out), 6.0)
    }

    @Test fun chunkSizeDoesNotMatter() {
        val p = Project(main = listOf(clip("a", 2_000) { it.copy(speed = 1.4f, sound = Sound(volume = .8f, fadeInMs = 200, fadeOutMs = 300)) }))
        val s = mapOf("a" to tone(300.0, 2_000)); val x = mix(p, s, 1000); val y = mix(p, s, 1920)
        for (i in x.indices step 53) assertEquals(x[i], y[i], 2e-3f)
    }

    @Test fun fadesAndCrossfades() {
        val out = mix(Project(main = listOf(clip("a", 1_000) { it.copy(sound = Sound(fadeInMs = 500)) })), mapOf("a" to tone(440.0, 1_000)))
        assertTrue(rms(out, 0, 4_800) < .1 * rms(out, 60_000, 90_000) * 2)
        val p = Project(main = listOf(clip("a", 1_000) { it.copy(transition = Transition("Fade", 400)) }, clip("b", 1_000)))
        val x = mix(p, mapOf("a" to tone(440.0, 1_000), "b" to tone(441.0, 1_000, 0.0)))
        assertTrue(rms(x, 95_000, 96_000) < .02)
    }

    @Test fun loudMixesNeverClip() {
        val p = Project(main = listOf(clip("a", 1_000)), audio = listOf(AudioClip("m", "b", "", AudioKind.MUSIC, 1_000, 0, 1_000, 0, sound = Sound(volume = 2f))))
        assertTrue(mix(p, mapOf("a" to tone(440.0, 1_000, .9), "b" to tone(200.0, 1_000, .9))).all { abs(it) <= .971f })
    }

    @Test fun musicDipsUnderSpeech() {
        val voice = ArrayPcm(ShortArray(6_000 * 48 * 2) { val ms = it / 96; if (ms in 2_000..3_999) (sin(it * .02) * 12_000).toInt().toShort() else 0 })
        val p = Project(main = listOf(clip("v", 6_000)), audio = listOf(AudioClip("m", "m", "", AudioKind.MUSIC, 6_000, 0, 6_000, 0, sound = Sound(duck = true))))
        val quiet = mix(p.copy(main = listOf(clip("v", 6_000))), mapOf("v" to ArrayPcm(ShortArray(6_000 * 96)), "m" to tone(440.0, 6_000)))
        val out = mix(p, mapOf("v" to voice, "m" to tone(440.0, 6_000)))
        val at = { ms: Int -> ms * 96 }
        assertEquals(rms(quiet, at(500), at(1_000)), rms(out, at(500), at(1_000)), .01)
        assertEquals(rms(quiet, at(5_000), at(5_500)), rms(out, at(5_000), at(5_500)), .02)
        // Take the voice away again to see the music alone.
        val music = FloatArray(at(1_000)) { val i = at(2_500) + it; val v = ShortArray(2); voice.read((i / 2).toLong(), 1, v); out[i] - v[i % 2] / 32768f }
        assertTrue("dipped to ${rms(music)}", rms(music) < .32 * rms(quiet, at(500), at(1_000)))
    }

    @Test fun findsBeats() {
        for (bpm in listOf(96, 120, 140)) {
            val gap = 60_000.0 / bpm
            val s = ArrayPcm(ShortArray(16_000 * 96) { i -> val t = (i / 2) / 48.0; val d = (t - 230) % gap; if (t < 230) 0 else ((exp(-d / 45) * sin(2 * PI * 70 * d / 1000) + .05 * sin(t * 1.7)) * 20_000).toInt().toShort() })
            val r = Beats.find(s)
            assertEquals("$bpm", bpm.toFloat(), r.bpm, 3f)
            val off = r.beats.drop(2).dropLast(2).map { b -> val d = (b - 230 + gap / 2) % gap - gap / 2; abs(d) }
            assertTrue("$bpm worst ${off.max()}", off.max() < 35 && r.beats.size > 14_000 / gap)
        }
    }

    @Test fun findsSilence() {
        val lv = ByteArray(1_000) { val ms = it * 10; if (ms in 1_000..2_999 || ms in 3_200..4_000 || ms in 6_000..8_000) 140.toByte() else (12 + it % 3).toByte() }
        assertEquals(listOf(890L..4_120L, 5_890L..8_120L), Silence.keep(lv, 0, 10_000))
        assertEquals(listOf(0L..10_000L), Silence.keep(ByteArray(1_000) { 5 }, 0, 10_000))
    }

    @Test fun voiceEffectsRunAndStayInRange() {
        val s = tone(220.0, 1_500)
        for (d in VoiceFx.all) {
            val out = ArrayList<Short>(); VoiceFx.run(d.id, s) { b, n -> for (i in 0 until n * 2) out += b[i] }
            assertEquals(d.id, 1_500 * 96, out.size); val f = FloatArray(out.size) { out[it] / 32768f }; assertTrue("${d.id} ${rms(f)}", rms(f, 48_000, 96_000) in .02..(.8))
            if (d.id == "helium") assertEquals(220 * 1.48, hz(f), 12.0)
            if (d.id == "deep") assertEquals(220 * .82, hz(f), 9.0)
        }
    }

    @Test fun soundEffectsAreClean() {
        for (d in Sfx.all) {
            val x = Sfx.render(d.id); val peak = x.maxOf { abs(it.toInt()) }
            assertEquals(d.id, d.ms * 96, x.size); assertTrue("${d.id} $peak", peak in 6_000..27_500); assertTrue(d.id, abs(x[0].toInt()) < 900 && abs(x.last().toInt()) < 900)
        }
        System.getProperty("models").takeIf { it.isNotEmpty() }?.let { dir -> java.io.File(dir, "sfx").mkdirs(); for (d in Sfx.all) { val x = Sfx.render(d.id); java.io.File(dir, "sfx/${d.id}.raw").writeBytes(ByteArray(x.size * 2) { i -> (x[i / 2].toInt() shr (8 * (i % 2))).toByte() }) } }
    }
}
