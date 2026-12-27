package dev.clintdoes.pocketeditor.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToLong

/** Maps a position in a clip on the timeline to a position in its file, for steady speeds and speed curves. */
class TimeMap private constructor(private val inMs: Double, private val outMs: Double, private val speed: Double, curve: List<CurvePoint>) {
    /** Timeline milliseconds passed when the source has reached step i of [STEPS]. Null at a steady speed. */
    private val table: DoubleArray? = if (curve.size < 2) null else DoubleArray(STEPS + 1).also { t ->
        val span = outMs - inMs
        for (i in 0 until STEPS) t[i + 1] = t[i] + span / STEPS / speedOn(curve, (i + .5f) / STEPS)
    }

    val lenMs: Long = max(1L, (table?.last() ?: ((outMs - inMs) / speed)).roundToLong())

    fun srcAt(localMs: Double): Double {
        val t = localMs.coerceIn(0.0, lenMs.toDouble())
        val tab = table ?: return (inMs + t * speed).coerceAtMost(outMs)
        var lo = 0
        var hi = STEPS
        while (hi - lo > 1) { val m = (lo + hi) / 2; if (tab[m] <= t) lo = m else hi = m }
        val f = ((t - tab[lo]) / (tab[hi] - tab[lo])).coerceIn(0.0, 1.0)
        return inMs + (outMs - inMs) * (lo + f) / STEPS
    }

    fun localAt(srcMs: Double): Double {
        val u = ((srcMs - inMs) / (outMs - inMs)).coerceIn(0.0, 1.0)
        val tab = table ?: return u * (outMs - inMs) / speed
        val p = u * STEPS
        val i = p.toInt().coerceAtMost(STEPS - 1)
        return tab[i] + (tab[i + 1] - tab[i]) * (p - i)
    }

    /** Speed at a moment, for the audio stretcher. */
    fun rateAt(localMs: Double): Double = if (table == null) speed else (srcAt(localMs + 5) - srcAt(localMs - 5)) / 10.0

    val steady: Boolean get() = table == null

    companion object {
        private const val STEPS = 256
        fun of(c: Clip) = TimeMap(c.inMs.toDouble(), c.outMs.toDouble(), c.speed.toDouble().coerceIn(.05, 20.0), c.curve)
        fun steady(inMs: Long, outMs: Long, speed: Float) = TimeMap(inMs.toDouble(), outMs.toDouble(), speed.toDouble(), emptyList())

        /** Smooth between points, on a log scale so 0.5x and 2x feel like equal distances. */
        fun speedOn(curve: List<CurvePoint>, x: Float): Double {
            if (curve.isEmpty()) return 1.0
            val i = curve.indexOfLast { it.x <= x }
            if (i < 0) return curve.first().y.toDouble()
            if (i == curve.lastIndex) return curve.last().y.toDouble()
            val a = curve[i]
            val b = curve[i + 1]
            val f = ((x - a.x) / max(1e-4f, b.x - a.x)).toDouble()
            val s = f * f * (3 - 2 * f)
            return exp(ln(a.y.toDouble()) * (1 - s) + ln(b.y.toDouble()) * s).coerceIn(.1, 10.0)
        }
    }
}

object SpeedCurves {
    class Preset(val id: String, val name: String, val points: List<CurvePoint>)
    private fun p(vararg v: Float) = (v.indices step 2).map { CurvePoint(v[it], v[it + 1]) }
    val all = listOf(
        Preset("ramp", "Ramp", p(0f, 3f, .3f, 3f, .45f, .5f, .7f, .5f, .85f, 3f, 1f, 3f)),
        Preset("hero", "Hero", p(0f, 2.5f, .35f, 2.5f, .48f, .4f, .62f, .4f, .75f, 2.5f, 1f, 1f)),
        Preset("bullet", "Bullet", p(0f, 5f, .38f, 5f, .44f, .3f, .56f, .3f, .62f, 5f, 1f, 5f)),
        Preset("montage", "Montage", p(0f, .8f, .2f, .8f, .3f, 4f, .4f, .8f, .6f, .8f, .7f, 4f, .8f, .8f, 1f, .8f)),
        Preset("flashin", "Fast in", p(0f, 6f, .3f, 5f, .5f, 1f, 1f, 1f)),
        Preset("flashout", "Fast out", p(0f, 1f, .5f, 1f, .7f, 5f, 1f, 6f)),
        Preset("breathe", "Breathe", p(0f, 1f, .25f, 1.8f, .5f, .6f, .75f, 1.8f, 1f, 1f)),
    )
}

data class Pose(
    val x: Float, val y: Float, val scale: Float, val rot: Float, val alpha: Float,
    /** Extra blur 0..1, and a sideways squash used by flips. */
    val blur: Float = 0f, val squashX: Float = 1f, val squashY: Float = 1f,
)

fun Ease.at(f: Float): Float = when (this) {
    Ease.LINEAR -> f
    Ease.IN -> f * f * f
    Ease.OUT -> 1 - (1 - f) * (1 - f) * (1 - f)
    Ease.IN_OUT -> if (f < .5f) 4 * f * f * f else 1 - (-2 * f + 2).let { it * it * it } / 2
    Ease.OVERSHOOT -> { val c = 1.70158f; val g = f - 1; 1 + (c + 1) * g * g * g + c * g * g }
    Ease.HOLD -> if (f >= 1f) 1f else 0f
}

object Keys {
    /** How close the playhead must be to count as standing on a keyframe. */
    const val NEAR_MS = 60L

    fun poseAt(base: Place, keys: List<Key>, t: Double): Pose {
        if (keys.isEmpty()) return Pose(base.x, base.y, base.scale, base.rot, base.alpha)
        val i = keys.indexOfLast { it.t <= t }
        val a = keys[i.coerceAtLeast(0)]
        val b = keys.getOrNull(i + 1)
        if (i < 0 || b == null) return Pose(a.x, a.y, a.scale, a.rot, a.alpha)
        val f = a.ease.at(((t - a.t) / max(1.0, (b.t - a.t).toDouble())).toFloat().coerceIn(0f, 1f))
        fun m(p: Float, q: Float) = p + (q - p) * f
        return Pose(m(a.x, b.x), m(a.y, b.y), m(a.scale, b.scale), m(a.rot, b.rot), m(a.alpha, b.alpha).coerceIn(0f, 1f))
    }

    fun near(keys: List<Key>, t: Long): Key? = keys.minByOrNull { abs(it.t - t) }?.takeIf { abs(it.t - t) <= NEAR_MS }

    /** Adds a keyframe, or replaces the one already there. */
    fun put(keys: List<Key>, t: Long, p: Place, ease: Ease? = null): List<Key> {
        val old = near(keys, t)
        val k = Key(old?.t ?: t, p.x, p.y, p.scale, p.rot, p.alpha, ease ?: old?.ease ?: Ease.IN_OUT)
        return (keys.filter { it !== old } + k).sortedBy { it.t }
    }

    fun toggle(keys: List<Key>, t: Long, p: Place): List<Key> = near(keys, t)?.let { keys - it } ?: put(keys, t, p)
}
