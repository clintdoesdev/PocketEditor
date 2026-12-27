package dev.clintdoes.pocketeditor.core

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/** Sound effects made from scratch, so there is nothing to license and nothing to download. */
object Sfx {
    class Def(val id: String, val name: String, val group: String, val ms: Int, val make: (N) -> Float)

    /** What a recipe can use for one sample: [t] seconds, [u] 0..1 through the sound, [c] channel, plus noise and filters that remember. */
    class N(val len: Float, seed: Long) {
        var t = 0f; var u = 0f; var c = 0
        private val rnd = Random(seed)
        private val s = Array(2) { FloatArray(24) }
        private val ph = Array(2) { DoubleArray(12) }
        fun noise() = rnd.nextFloat() * 2 - 1
        /** Band-pass around [hz]. [k] picks a separate memory. */
        fun band(x: Float, hz: Float, q: Float, k: Int = 0): Float {
            val f = (2 * sin(PI * hz.coerceIn(20f, 11000f) / RATE)).toFloat(); val z = s[c]
            z[k * 2] += f * z[k * 2 + 1]; val hi = x - z[k * 2] - z[k * 2 + 1] / q; z[k * 2 + 1] += f * hi
            return z[k * 2 + 1]
        }
        fun low(x: Float, hz: Float, k: Int = 0): Float { val a = 1 - exp(-2 * PI * hz / RATE).toFloat(); s[c][12 + k] += (x - s[c][12 + k]) * a; return s[c][12 + k] }
        /** A sine whose pitch may change freely. */
        fun osc(hz: Float, k: Int = 0): Float { ph[c][k] = (ph[c][k] + hz / RATE) % 1.0; return sin(2 * PI * ph[c][k]).toFloat() }
        fun decay(rate: Float) = exp(-t * rate)
        fun bump(at: Float, w: Float) = exp(-((u - at) / w).pow(2))
        fun pan(p: Float) = if (c == 0) 1 - p else p
    }

    private fun d(id: String, name: String, group: String, ms: Int, f: (N) -> Float) = Def(id, name, group, ms, f)

    val all = listOf(
        d("whoosh", "Whoosh", "Movement", 520) { n -> n.band(n.noise(), 300 + 2600 * n.bump(.5f, .28f), 1.6f) * n.bump(.5f, .22f) * 1.3f * (.5f + n.pan(n.u)) },
        d("swish", "Swish", "Movement", 260) { n -> n.band(n.noise(), 1400 + 5200 * n.u, 1.8f) * n.bump(.42f, .24f) * 1.2f * (.5f + n.pan(n.u)) },
        d("deepwhoosh", "Deep whoosh", "Movement", 900) { n -> (n.band(n.noise(), 90 + 700 * n.bump(.55f, .3f), 1.4f) * 1.9f + n.osc(48 + 30 * n.bump(.55f, .3f)) * .3f) * n.bump(.55f, .24f) },
        d("riser", "Riser", "Movement", 1900) { n -> val a = n.u.pow(2.2f); (n.band(n.noise(), 250 + 6500 * n.u * n.u, 2.2f) * .9f + n.osc(140 * 2f.pow(n.u * 2.6f)) * .25f + n.osc(141.5f * 2f.pow(n.u * 2.6f), 1) * .25f) * a * if (n.u > .985f) (1 - n.u) / .015f else 1f },
        d("fall", "Fall", "Movement", 1100) { n -> n.osc(1100 * 2f.pow(-n.u * 3.2f)) * .5f * (1 - n.u) * (1 + .2f * sin(n.t * 50)) },

        d("impact", "Impact", "Hits", 1500) { n -> tanh((n.osc(38 + 95 * n.decay(16f)) * n.decay(3.4f) * 1.5f + n.low(n.noise(), 1800f) * n.decay(26f) * 1.6f) * 1.3f) * .95f },
        d("thud", "Thud", "Hits", 420) { n -> tanh(n.osc(52 + 120 * n.decay(38f)) * n.decay(11f) * 1.6f + n.low(n.noise(), 700f) * n.decay(60f)) * .9f },
        d("punch", "Punch", "Hits", 260) { n -> tanh((n.osc(70 + 210 * n.decay(48f)) * n.decay(17f) + n.band(n.noise(), 1500f, .8f) * n.decay(70f) * 1.8f) * 1.7f) * .9f },
        d("slam", "Slam", "Hits", 900) { n -> tanh((n.osc(44 + 150 * n.decay(24f)) * n.decay(5f) * 1.2f + n.low(n.noise(), 5000f) * n.decay(13f)) * 1.6f) * .9f },
        d("clap", "Clap", "Hits", 320) { n -> val e = listOf(0f, .011f, .023f).maxOf { if (n.t >= it) exp(-(n.t - it) * (if (it > .02f) 21f else 160f)) else 0f }; n.band(n.noise(), 1350f, 1.1f) * e * 2.1f },

        d("pop", "Pop", "Interface", 110) { n -> n.osc(420 + 900 * n.u) * n.decay(34f) * .8f },
        d("bubble", "Bubble", "Interface", 190) { n -> n.osc(300 + 900 * n.u * n.u) * sin(PI.toFloat() * n.u) * .7f },
        d("click", "Click", "Interface", 60) { n -> n.band(n.noise(), 3200f, 3f) * n.decay(190f) * 2.2f + n.osc(1900f) * n.decay(240f) * .4f },
        d("tick", "Tick", "Interface", 50) { n -> n.osc(2600f) * n.decay(170f) * .55f },
        d("ding", "Ding", "Interface", 1400) { n -> (n.osc(1318.5f) * n.decay(4f) + n.osc(2637f, 1) * .45f * n.decay(6.5f) + n.osc(3960f, 2) * .2f * n.decay(11f)) * .42f },
        d("success", "Success", "Interface", 900) { n ->
            fun v(hz: Float, at: Float, k: Int): Float { return if (n.t < at) 0f else (n.osc(hz, k) + .3f * n.osc(hz * 2, k + 4)) * exp(-(n.t - at) * 6.5f) }
            (v(659.3f, 0f, 0) + v(830.6f, .09f, 1) + v(987.8f, .18f, 2)) * .32f },
        d("wrong", "Wrong", "Interface", 520) { n -> val g = if (n.t < .2f || n.t > .25f) 1f else 0f; tanh((n.osc(155f) + n.osc(163f, 1)) * 1.7f) * .42f * g * (1 - n.u.pow(6)) },
        d("coin", "Coin", "Interface", 620) { n -> val hz = if (n.t < .075f) 987.8f else 1318.5f; (n.osc(hz) + .35f * n.osc(hz * 3, 1)) * (if (n.t < .075f) 1f else exp(-(n.t - .075f) * 6.5f)) * .36f },
        d("message", "Message", "Interface", 380) { n ->
            fun v(hz: Float, at: Float, k: Int): Float { return if (n.t < at) 0f else n.osc(hz, k) * exp(-(n.t - at) * 15f) }
            (v(784f, 0f, 0) + v(1174.7f, .1f, 1)) * .5f },

        d("shutter", "Camera", "Things", 230) { n -> val e = exp(-abs(n.t - .008f) * 260) + .85f * exp(-abs(n.t - .098f) * 210); n.band(n.noise(), 2500f, 1f) * e * 2f },
        d("type", "Key press", "Things", 90) { n -> (n.band(n.noise(), 2100f, 1.4f) * n.decay(120f) + n.band(n.noise(), 480f, 1.2f, 1) * n.decay(65f) * .8f) * 1.9f },
        d("paper", "Paper", "Things", 480) { n -> val g = max(0f, sin(n.t * 61) * sin(n.t * 23 + 1) + .35f); n.band(n.noise(), 3400 + 1500 * sin(n.t * 19), 1f) * g * n.bump(.45f, .3f) * 1.3f },
        d("heart", "Heartbeat", "Things", 1000) { n ->
            fun b(at: Float): Float { return if (n.t < at) 0f else exp(-(n.t - at) * 17f) }
            (n.osc(52f) * (b(0f) + .75f * b(.26f))) * 1.1f },
        d("crackle", "Vinyl", "Things", 3000) { n -> n.low(n.noise(), 900f) * .035f + (if (abs(n.noise()) > .9994f) n.noise() * .8f else 0f).let { n.band(it, 2600f, 1.6f, 1) * 2.6f } },
        d("tape", "Tape stop", "Things", 850) { n -> val hz = 260 * (1 - n.u).pow(1.7f); (n.osc(hz) + .5f * n.osc(hz * 1.5f, 1) + .3f * n.osc(hz * 2.01f, 2)) * .4f * (1 - n.u.pow(5)) },

        d("glitch", "Glitch", "Digital", 420) { n -> val k = (n.t * 34).toInt(); val r = abs(sin(k * 78.233f) * 43758.547f) % 1; if (r < .28f) 0f else (if (r < .62f) (if (n.osc(180 + 2400 * r) > 0) .5f else -.5f) else n.noise() * .5f) * (1 - n.u * .5f) },
        d("static", "Static", "Digital", 700) { n -> n.band(n.noise(), 2600f, .7f) * (.5f + .5f * sin(n.t * 88) * sin(n.t * 31)) * .9f * n.bump(.5f, .42f) },
        d("beep", "Bleep", "Digital", 500) { n -> n.osc(1000f) * .42f * minOf(1f, n.u * 60, (1 - n.u) * 60) },
        d("laser", "Laser", "Digital", 330) { n -> n.osc(2600 * exp(-n.t * 9f) + 160) * n.decay(6f) * .5f },
        d("power", "Power down", "Digital", 1300) { n -> tanh((n.osc(320 * 2f.pow(-n.u * 3.4f)) + n.osc(323 * 2f.pow(-n.u * 3.4f), 1)) * .9f) * .5f * (1 - n.u.pow(3)) },
    )

    fun render(id: String): ShortArray {
        val def = all.first { it.id == id }
        val frames = def.ms * FRAMES_PER_MS
        val n = N(def.ms / 1000f, id.hashCode().toLong())
        val out = FloatArray(frames * 2)
        for (i in 0 until frames) { n.t = i.toFloat() / RATE; n.u = i.toFloat() / frames; for (c in 0..1) { n.c = c; out[i * 2 + c] = def.make(n) } }
        // Level everything the same and remove clicks at both ends.
        val peak = out.maxOf { abs(it) }.coerceAtLeast(1e-4f)
        val k = (if (id == "crackle") .3f else .82f) / peak
        return ShortArray(frames * 2) { i -> val f = i / 2; (out[i] * k * minOf(1f, f / 48f, (frames - f) / 240f) * 32767).toInt().toShort() }
    }
}
