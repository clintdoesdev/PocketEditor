package dev.clintdoes.pocketeditor.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class EditsTest {
    private fun video(name: String, ms: Long, w: Int = 1080, h: Int = 1920) = Media(name, MediaKind.VIDEO, ms, w, h, true, name)
    private val a = Clip("a", video("a.mp4", 10_000), 0, 4_000)
    private val b = Clip("b", video("b.mp4", 8_000), 1_000, 6_000)
    private val c = Clip("c", video("c.mp4", 5_000), 0, 5_000)
    private val p = Project(id = "p", main = listOf(a, b, c))
    private fun text(id: String, at: Long, len: Long, lane: Int = 0) = TextLayer(id, id, at, len, lane)

    @Test fun positions() {
        assertEquals(listOf(0L, 4_000L, 9_000L), p.main.indices.map { p.startOf(it) })
        assertEquals(14_000, p.totalMs)
        assertEquals(listOf(0, 0, 1, 2), listOf(0L, 3_999L, 4_000L, 13_999L).map { p.mainAt(it) })
    }

    @Test fun transitionsOverlapClips() {
        val q = p.copy(main = listOf(a.copy(transition = Transition("Fade", 1_000)), b, c))
        assertEquals(3_000, q.startOf(1)); assertEquals(13_000, q.totalMs)
        val s = Scene.at(q, 3_500.0)
        assertEquals("a", s.a!!.clip.id); assertEquals("b", s.b!!.clip.id); assertEquals(.5f, s.mix, .001f)
        assertEquals(3_500.0, s.a.srcMs, .01); assertEquals(1_500.0, s.b.srcMs, .01)
        assertNull(Scene.at(q, 2_900.0).b); assertEquals("b", Scene.at(q, 4_000.0).a!!.clip.id)
        // A transition can never be longer than half of either clip.
        val short = p.copy(main = listOf(a.copy(transition = Transition("Fade", 9_000)), b.copy(outMs = 1_600)))
        assertEquals(300, short.lapAfter(0))
    }

    @Test fun captionsFollowWhatWasSaid() {
        fun say(id: String, vararg w: Pair<String, Long>) = Caption(id, w.map { (t, at) -> Word(t, at, at + 300) })
        // "one two" is said in a, "three four" in b, "five" in c.
        val q = p.copy(captions = listOf(say("x", "one" to 1_000L, "two" to 1_400L), say("y", "three" to 5_000L, "four" to 5_400L), say("z", "five" to 10_000L)))
        fun times(r: Project) = r.captions.flatMap { it.words }.associate { it.text to it.startMs }
        // A transition pulls everything after it earlier.
        val t = Edits.relink(q, q.copy(main = listOf(a.copy(transition = Transition("Fade", 1_000)), b, c)))
        assertEquals(mapOf("one" to 1_000L, "two" to 1_400L, "three" to 4_000L, "four" to 4_400L, "five" to 9_000L), times(t))
        // Cutting the first 1.2 seconds of a takes "one" with it and moves the rest.
        assertEquals(mapOf("two" to 200L, "three" to 3_800L, "four" to 4_200L, "five" to 8_800L), times(Edits.trim(q, "a", Edge.START, 1_200)))
        // Playing b at double speed halves the distance between its words.
        val fast = times(Edits.editClip(q, "b") { it.copy(speed = 2f) }); assertEquals(4_500L, fast["three"]); assertEquals(4_700L, fast["four"]); assertEquals(7_500L, fast["five"])
        // Moving c to the front brings its caption along, still in order.
        val m = Edits.moveMain(q, "c", 0); assertEquals(1_000L, times(m)["five"]); assertEquals(m.captions.map { it.atMs }.sorted(), m.captions.map { it.atMs })
        // A deleted clip takes its captions, an overlay keeps them where they were.
        assertEquals(setOf("one", "two", "five"), times(Edits.remove(q, "b")).keys)
        assertEquals(5_000L, times(Edits.toOverlay(q, "b"))["three"])
        // Splitting changes nothing.
        assertEquals(times(q), times(Edits.split(q, "b", 5_200)!!))
    }

    @Test fun splitKeepsEveryFrame() {
        val q = Edits.split(p, "b", 5_500)!!
        assertEquals(4, q.main.size); assertEquals(p.totalMs, q.totalMs)
        assertEquals(1_000L to 2_500L, q.main[1].let { it.inMs to it.outMs }); assertEquals(2_500L to 6_000L, q.main[2].let { it.inMs to it.outMs })
        for (t in 0..13_900 step 137) assertEquals(Scene.at(p, t.toDouble()).a!!.srcMs, Scene.at(q, t.toDouble()).a!!.srcMs, 1.0)
        assertNull(Edits.split(p, "b", 4_020))
    }

    @Test fun splitSpeedCurveKeepsEveryFrame() {
        val k = a.copy(outMs = 10_000, curve = SpeedCurves.all.first { it.id == "bullet" }.points)
        val one = Project(main = listOf(k))
        val cut = k.lenMs * 2 / 5
        val two = Edits.split(one, "a", cut)!!
        assertTrue(abs(one.totalMs - two.totalMs) < 25)
        for (i in 1..19) { val t = one.totalMs * i / 20.0; assertEquals(Scene.at(one, t).a!!.srcMs, Scene.at(two, t).a!!.srcMs, 60.0) }
    }

    @Test fun speedMapsBothWays() {
        for (curve in SpeedCurves.all.map { it.points } + listOf(emptyList())) {
            val m = a.copy(speed = 2f, curve = curve).time
            for (i in 0..20) { val t = m.lenMs * i / 20.0; assertEquals(t, m.localAt(m.srcAt(t)), 3.0) }
            assertEquals(4_000.0, m.srcAt(m.lenMs.toDouble()), 8.0)
        }
        assertEquals(2_000, a.copy(speed = 2f).lenMs)
    }

    @Test fun trimStopsAtFootage() {
        assertEquals(10_000, Edits.trim(p, "a", Edge.END, 99_999).main[0].outMs)
        assertEquals(MIN_MS, Edits.trim(p, "a", Edge.END, -99_999).main[0].lenMs)
        assertEquals(0, Edits.trim(p, "b", Edge.START, -99_999).main[1].inMs)
        val photo = Clip("x", Media("x", MediaKind.PHOTO, 0, 100, 100), 0, 3_000)
        assertEquals(9_000, Edits.trimClip(photo, Edge.END, 6_000).lenMs); assertEquals(5_000, Edits.trimClip(photo, Edge.START, -2_000).lenMs)
    }

    @Test fun layersFollowTheirPicture() {
        val q = p.copy(layers = listOf(text("on a", 1_000, 500), text("on b", 5_000, 500), text("on c", 10_000, 500)))
        val at = { x: Project -> x.layers.associate { it.id to it.atMs } }
        assertEquals(mapOf("on a" to 1_000L, "on b" to 5_000L, "on c" to 10_000L), at(q))
        assertEquals(mapOf("on b" to 4_000L, "on c" to 9_000L), at(Edits.trim(q, "a", Edge.START, 1_000)).filterKeys { it != "on a" })
        assertEquals(mapOf("on b" to 1_000L, "on c" to 6_000L), at(Edits.remove(q, "a")).filterKeys { it != "on a" })
        assertEquals(mapOf("on a" to 11_000L, "on b" to 1_000L, "on c" to 6_000L), at(Edits.moveMain(q, "a", 2)).let { mapOf("on a" to it["on a"], "on b" to it["on b"], "on c" to it["on c"]) })
        assertEquals(2_500L, at(Edits.editClip(q, "b") { it.copy(speed = 2f) })["on b"]!! - 2_000L)
        assertEquals(q.layers.map { it.atMs }, Edits.split(q, "b", 5_500)!!.layers.map { it.atMs })
    }

    @Test fun wholeVideoLayersStayWhole() {
        val q = p.copy(layers = listOf(ShapeLayer("bar", ShapeKind.PROGRESS, 0, 14_000, 1), text("mark", 0, 14_000, 2), text("on a", 1_000, 500)))
        for (r in listOf(Edits.moveMain(q, "a", 2), Edits.remove(q, "b"), Edits.trim(q, "a", Edge.START, 1_000), Edits.insert(q, listOf(a.copy(id = "new")), 1)))
            for (id in listOf("bar", "mark")) assertEquals(0L to r.totalMs, r.layer(id)!!.let { it.atMs to it.lenMs })
        // On a single clip only things that are always about the whole video grow with it.
        val one = Project(main = listOf(a), layers = listOf(ShapeLayer("bar", ShapeKind.PROGRESS, 0, 4_000, 1), text("title", 0, 4_000)))
        val two = Edits.insert(one, listOf(b), 1)
        assertEquals(9_000, two.layer("bar")!!.lenMs); assertEquals(4_000, two.layer("title")!!.lenMs)
        // Across a cut, a title goes with the clip it covers most of.
        assertEquals(0, Edits.moveMain(p.copy(layers = listOf(text("t", 3_800, 2_000))), "a", 1).layer("t")!!.atMs)
    }

    @Test fun lanesNeverCollide() {
        var q = p
        for (i in 0 until 12) q = Edits.add(q, text("t$i", (i * 700L) % 3_000, 1_500))
        fun clash(x: Project) = x.layers.any { m -> x.layers.any { n -> m !== n && m.lane == n.lane && m.atMs < n.endMs && n.atMs < m.endMs } }
        assertTrue(!clash(q)); assertEquals(q.layers.map { it.lane }.distinct().sorted(), (0..q.layers.maxOf { it.lane }).toList())
        assertTrue(!clash(Edits.moveLayer(q, "t3", 200, 0))); assertTrue(!clash(Edits.duplicate(q, "t5").first))
        val v = Edits.add(p.copy(layers = listOf(text("x", 0, 1_000, 0))), text("y", 500, 1_000)); assertEquals(1, v.layer("y")!!.lane)
    }

    @Test fun reverseAndBack() {
        val made = Media("rev.mp4", MediaKind.VIDEO, 5_000, 1080, 1920, true)
        var q = Edits.reverse(p, "b", made)
        assertEquals(made, q.main[1].media); assertEquals(5_000, q.main[1].lenMs)
        q = Edits.trim(q, "b", Edge.START, 1_000)   // drops the last second of the original
        q = Edits.reverse(q, "b", null)
        assertEquals(1_000L to 5_000L, q.main[1].let { it.inMs to it.outMs }); assertEquals("b.mp4", q.main[1].media.uri)
    }

    @Test fun silencesBecomeCuts() {
        val q = Edits.keepOnly(p, "b", listOf(1_000L..2_000L, 3_000L..4_500L))
        assertEquals(listOf(4_000L, 1_000L, 1_500L, 5_000L), q.main.map { it.lenMs }); assertEquals(4, q.main.map { it.id }.distinct().size)
    }

    @Test fun cutsLandOnBeats() {
        val music = AudioClip("m", "m", "m", AudioKind.MUSIC, 60_000, 0, 60_000, 0, beats = (0..100).map { it * 480L })
        val q = Edits.cutToBeats(p.copy(audio = listOf(music)))
        for (i in 1..q.main.lastIndex) assertTrue(q.beats.any { abs(it - q.startOf(i)) <= 1 })
    }

    @Test fun overlayRoundTrip() {
        val q = Edits.toOverlay(p, "b"); assertEquals(2, q.main.size); assertEquals(4_000, q.layer("b")!!.atMs)
        assertEquals(listOf("a", "b", "c"), Edits.toMain(q, "b").main.map { it.id })
    }

    @Test fun keyframes() {
        var keys = Keys.put(emptyList(), 1_000, Place(x = 0f), Ease.LINEAR); keys = Keys.put(keys, 2_000, Place(x = 1f, scale = 3f))
        assertEquals(.5f, Keys.poseAt(Place(), keys, 1_500.0).x, .001f); assertEquals(2f, Keys.poseAt(Place(), keys, 1_500.0).scale, .001f)
        assertEquals(0f, Keys.poseAt(Place(), keys, 0.0).x, 0f); assertEquals(1f, Keys.poseAt(Place(), keys, 9_000.0).x, 0f)
        assertEquals(1, Keys.toggle(keys, 1_030, Place()).size); assertEquals(3, Keys.toggle(keys, 1_500, Place()).size)
    }

    @Test fun motionsEndStill() {
        for (m in Motions.enters + Motions.textEnters) {
            val d = m.enter!!(1f, 3)
            assertTrue(m.id, abs(d.dx) < .002 && abs(d.dy) < .002 && abs(d.scale - 1) < .003 && abs(d.rot) < .5 && d.alpha == 1f && d.blur < .003 && abs(d.sx - 1) < .002 && abs(d.sy - 1) < .002)
        }
    }

    @Test fun savesAndLoads() {
        val q = p.copy(
            layers = listOf(text("t", 0, 900).copy(style = TextStyle(color2 = 5, box = 3)), Overlay(c.copy(id = "o", mask = Mask(MaskShape.HEART), chroma = Chroma(1)), 100, 1),
                ShapeLayer("s", ShapeKind.ARROW, 0, 800, 2), LookLayer("l", Look("noir", .5f, Adjust(bands = List(24) { .1f }), listOf(Fx("glitch", onBeat = true))), 0, 700, 3)),
            audio = listOf(AudioClip("m", "u", "n", AudioKind.MUSIC, 9_000, 0, 9_000, 0, beats = listOf(1, 2))),
            captions = listOf(Caption("k", listOf(Word("Hi", 0, 200, true)))))
        assertEquals(q, Project.fromJson(q.toJson())); assertEquals(p, Project.fromJson(p.toJson()))
        assertEquals("x", Project.fromJson("""{"id":"x","somethingNew":1}""").id)
    }

    @Test fun insertsAtNearestCut() {
        assertEquals(0, Edits.insertIndex(Project(), 0)); assertEquals(1, Edits.insertIndex(p, 3_900)); assertEquals(1, Edits.insertIndex(p, 4_100)); assertEquals(3, Edits.insertIndex(p, 14_000))
    }
}
