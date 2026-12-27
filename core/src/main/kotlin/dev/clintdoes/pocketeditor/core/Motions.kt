package dev.clintdoes.pocketeditor.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/** A change on top of a pose. For whole items dx and dy are fractions of the frame; for letters they are ems. */
data class Delta(
    val dx: Float = 0f, val dy: Float = 0f, val scale: Float = 1f, val rot: Float = 0f, val alpha: Float = 1f,
    val blur: Float = 0f, val sx: Float = 1f, val sy: Float = 1f,
) {
    operator fun plus(o: Delta) = Delta(dx + o.dx, dy + o.dy, scale * o.scale, rot + o.rot, alpha * o.alpha, blur + o.blur, sx * o.sx, sy * o.sy)
    companion object { val NONE = Delta() }
}

enum class Part { BLOCK, LINE, WORD, LETTER }

/** [enter] gets 0..1 and must land on [Delta.NONE] at 1. Exits play the same thing backwards. */
class MotionDef(val id: String, val name: String, val unit: Part = Part.BLOCK, val enter: ((Float, Int) -> Delta)? = null, val loop: ((LoopTime) -> Delta)? = null)

/** [t] seconds since the start, [phase] turns through the loop, [u] 0..1 through the item, [i] letter number. */
class LoopTime(val t: Float, val phase: Float, val u: Float, val i: Int)

object Motions {
    private fun out(q: Float) = 1 - (1 - q).pow(3)
    private fun expo(q: Float) = if (q >= 1f) 1f else 1 - 2f.pow(-10 * q)
    private fun back(q: Float): Float { val g = q - 1; return 1 + 2.7f * g * g * g + 1.7f * g * g }
    private fun spring(q: Float) = if (q >= 1f) 1f else 1 - exp(-6f * q) * cos(q * 11f)
    private fun bounce(q: Float): Float = when {
        q < .3636f -> 7.5625f * q * q
        q < .7273f -> 7.5625f * (q - .5455f).let { it * it } + .75f
        q < .9091f -> 7.5625f * (q - .8182f).let { it * it } + .9375f
        else -> 7.5625f * (q - .9545f).let { it * it } + .984375f
    }.let { if (q >= 1f) 1f else it }
    private fun soon(q: Float, k: Float = 2.5f) = (q * k).coerceAtMost(1f)
    private fun wave(p: Float) = sin(p * 2 * PI.toFloat())
    private fun e(id: String, name: String, unit: Part = Part.BLOCK, f: (Float, Int) -> Delta) = MotionDef(id, name, unit, enter = f)
    private fun l(id: String, name: String, unit: Part = Part.BLOCK, f: (LoopTime) -> Delta) = MotionDef(id, name, unit, loop = f)

    /** For clips, overlays, shapes and text as a whole. */
    val enters = listOf(
        e("fade", "Fade") { q, _ -> Delta(alpha = q) },
        e("rise", "Rise") { q, _ -> Delta(dy = .1f * (1 - out(q)), alpha = soon(q)) },
        e("sink", "Sink") { q, _ -> Delta(dy = -.1f * (1 - out(q)), alpha = soon(q)) },
        e("pop", "Pop") { q, _ -> Delta(scale = back(q).coerceAtLeast(0f), alpha = soon(q, 4f)) },
        e("grow", "Grow") { q, _ -> Delta(scale = .55f + .45f * out(q), alpha = soon(q)) },
        e("settle", "Settle") { q, _ -> Delta(scale = 1.5f - .5f * out(q), alpha = soon(q)) },
        e("slam", "Slam") { q, _ -> Delta(scale = 1 + 2.6f * (1 - expo(q)), alpha = soon(q, 4f), blur = .5f * (1 - expo(q))) },
        e("left", "From left") { q, _ -> Delta(dx = -1.1f * (1 - out(q))) },
        e("right", "From right") { q, _ -> Delta(dx = 1.1f * (1 - out(q))) },
        e("top", "From top") { q, _ -> Delta(dy = -1.1f * (1 - out(q))) },
        e("bottom", "From bottom") { q, _ -> Delta(dy = 1.1f * (1 - out(q))) },
        e("whip", "Whip") { q, _ -> Delta(dx = 1.3f * (1 - expo(q)), blur = 1 - expo(q)) },
        e("drop", "Drop") { q, _ -> Delta(dy = -.9f * (1 - bounce(q))) },
        e("spring", "Spring") { q, _ -> Delta(scale = spring(q).coerceAtLeast(0f), alpha = soon(q, 5f)) },
        e("spin", "Spin") { q, _ -> Delta(rot = -200 * (1 - out(q)), scale = .3f + .7f * out(q), alpha = soon(q)) },
        e("swing", "Swing") { q, _ -> Delta(rot = if (q >= 1f) 0f else 38 * exp(-4.5f * q) * cos(q * 15f), alpha = soon(q, 5f)) },
        e("flip", "Flip") { q, _ -> Delta(sx = sin(out(q) * PI.toFloat() / 2), alpha = soon(q, 4f)) },
        e("unfold", "Unfold") { q, _ -> Delta(sy = back(q).coerceAtLeast(.01f), alpha = soon(q, 5f)) },
        e("focus", "Focus") { q, _ -> Delta(blur = 1 - out(q), alpha = soon(q), scale = 1 + .06f * (1 - out(q))) },
        e("flicker", "Flicker") { q, _ -> Delta(alpha = if (q >= 1f) 1f else if ((q * 9).toInt() % 2 == 0) .15f + q * .5f else 1f) },
    )

    val loops = listOf(
        l("push", "Slow push") { Delta(scale = 1 + .16f * it.u) },
        l("pull", "Slow pull") { Delta(scale = 1.16f - .16f * it.u) },
        l("driftl", "Drift left") { Delta(dx = .05f - .1f * it.u, scale = 1.12f) },
        l("driftr", "Drift right") { Delta(dx = -.05f + .1f * it.u, scale = 1.12f) },
        l("pulse", "Pulse") { Delta(scale = 1 + .045f * (1 + wave(it.phase)) / 2) },
        l("heart", "Heartbeat") { val p = it.phase - it.phase.toInt(); Delta(scale = 1 + .1f * (exp(-abs(p - .12f) * 26) + .7f * exp(-abs(p - .34f) * 26))) },
        l("float", "Float") { Delta(dy = .012f * wave(it.phase), rot = 1.2f * wave(it.phase * .5f + .2f)) },
        l("sway", "Sway") { Delta(rot = 4f * wave(it.phase)) },
        l("wobble", "Wobble") { Delta(sx = 1 + .05f * wave(it.phase * 2), sy = 1 - .05f * wave(it.phase * 2)) },
        l("shake", "Shake") { Delta(dx = .006f * wave(it.t * 11.3f), dy = .006f * wave(it.t * 13.7f + .3f), scale = 1.02f) },
        l("spinning", "Spin") { Delta(rot = 360 * it.phase) },
        l("blink", "Blink") { Delta(alpha = if (it.phase - it.phase.toInt() < .55f) 1f else 0f) },
    )

    /** These move letters, words or lines one after another. */
    val textEnters = listOf(
        e("type", "Typewriter", Part.LETTER) { q, _ -> Delta(alpha = if (q > .01f) 1f else 0f) },
        e("letterpop", "Letter pop", Part.LETTER) { q, _ -> Delta(scale = back(q).coerceAtLeast(0f), alpha = soon(q, 4f)) },
        e("letterrise", "Letter rise", Part.LETTER) { q, _ -> Delta(dy = .9f * (1 - out(q)), alpha = soon(q)) },
        e("letterdrop", "Letter drop", Part.LETTER) { q, _ -> Delta(dy = -1.4f * (1 - bounce(q)), alpha = soon(q, 5f)) },
        e("letterspin", "Letter spin", Part.LETTER) { q, _ -> Delta(rot = 90 * (1 - out(q)), scale = out(q).coerceAtLeast(.01f), alpha = soon(q)) },
        e("scatter", "Scatter", Part.LETTER) { q, i -> val r = 1 - out(q); Delta(dx = r * 3 * sin(i * 12.9f), dy = r * 3 * cos(i * 78.2f), rot = r * 160 * sin(i * 4.1f), alpha = soon(q)) },
        e("wordpop", "Word pop", Part.WORD) { q, _ -> Delta(scale = back(q).coerceAtLeast(0f), alpha = soon(q, 4f)) },
        e("wordrise", "Word rise", Part.WORD) { q, _ -> Delta(dy = .6f * (1 - out(q)), alpha = soon(q)) },
        e("wordfade", "Word fade", Part.WORD) { q, _ -> Delta(alpha = q) },
        e("wordslam", "Word slam", Part.WORD) { q, _ -> Delta(scale = 1 + 1.6f * (1 - expo(q)), alpha = soon(q, 4f)) },
        e("lineslide", "Line slide", Part.LINE) { q, i -> Delta(dx = (if (i % 2 == 0) -5f else 5f) * (1 - out(q)), alpha = soon(q)) },
        e("linerise", "Line rise", Part.LINE) { q, _ -> Delta(dy = 1f * (1 - out(q)), alpha = soon(q)) },
    )

    val textLoops = listOf(
        l("wave", "Wave", Part.LETTER) { Delta(dy = .13f * wave(it.phase - it.i * .07f)) },
        l("jelly", "Jelly", Part.LETTER) { Delta(sx = 1 + .12f * wave(it.phase * 2 + it.i * .13f), sy = 1 - .12f * wave(it.phase * 2 + it.i * .13f)) },
        l("dance", "Dance", Part.LETTER) { Delta(rot = 9 * wave(it.phase + it.i * .37f), dy = .06f * wave(it.phase * 2 + it.i * .21f)) },
        l("jitter", "Jitter", Part.LETTER) { val k = (it.t * 9).toInt(); Delta(dx = .035f * sin(k * 3.1f + it.i * 7), dy = .035f * cos(k * 5.3f + it.i * 3), rot = 4 * sin(k * 2.3f + it.i)) },
    )

    private val byId = (enters + loops + textEnters + textLoops).associateBy { it.id }
    operator fun get(id: String?): MotionDef? = byId[id]

    /** Everything that moves the item as a whole at [localMs] of [lenMs]. */
    fun block(m: Motion, localMs: Double, lenMs: Long): Delta {
        var d = Delta.NONE
        get(m.enter)?.takeIf { it.unit == Part.BLOCK }?.enter?.let { f ->
            val ms = m.enterMs.coerceAtMost(lenMs)
            if (localMs < ms) d += f((localMs / ms).toFloat().coerceIn(0f, 1f), 0)
        }
        get(m.exit)?.takeIf { it.unit == Part.BLOCK }?.enter?.let { f ->
            val ms = m.exitMs.coerceAtMost(lenMs)
            if (localMs > lenMs - ms) d += f(((lenMs - localMs) / ms).toFloat().coerceIn(0f, 1f), 0)
        }
        get(m.loop)?.takeIf { it.unit == Part.BLOCK }?.loop?.let { f -> d += f(time(m, localMs, lenMs, 0)) }
        return d
    }

    /** Extra movement for unit [i] of [n] (letters, words or lines). Null when nothing moves by unit. */
    fun units(m: Motion, localMs: Double, lenMs: Long): ((Part, Int, Int) -> Delta)? {
        val a = get(m.enter)?.takeIf { it.unit != Part.BLOCK && localMs < m.enterMs.coerceAtMost(lenMs) }
        val b = get(m.exit)?.takeIf { it.unit != Part.BLOCK && localMs > lenMs - m.exitMs.coerceAtMost(lenMs) }
        val c = get(m.loop)?.takeIf { it.unit != Part.BLOCK }
        if (a == null && b == null && c == null) return null
        // Units overlap: each takes about a third of the time, starts are spread over the rest.
        fun stagger(p: Float, i: Int, n: Int): Float { val s = if (n > 1) .66f * i / (n - 1) else 0f; return ((p - s) / .34f).coerceIn(0f, 1f) }
        return { unit, i, n ->
            var d = Delta.NONE
            if (a?.unit == unit) d += a.enter!!(stagger((localMs / m.enterMs.coerceAtMost(lenMs)).toFloat(), i, n), i)
            if (b?.unit == unit) d += b.enter!!(stagger(((lenMs - localMs) / m.exitMs.coerceAtMost(lenMs)).toFloat(), n - 1 - i, n), i)
            if (c?.unit == unit) d += c.loop!!(time(m, localMs, lenMs, i))
            d
        }
    }

    private fun time(m: Motion, localMs: Double, lenMs: Long, i: Int) =
        LoopTime((localMs / 1000).toFloat(), (localMs / m.loopMs.coerceAtLeast(100)).toFloat(), (localMs / lenMs).toFloat().coerceIn(0f, 1f), i)
}

operator fun Pose.plus(d: Delta) = Pose(x + d.dx, y + d.dy, scale * d.scale, rot + d.rot, (alpha * d.alpha).coerceIn(0f, 1f), blur + d.blur, squashX * d.sx, squashY * d.sy)
