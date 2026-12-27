package dev.clintdoes.pocketeditor.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** A 3D colour table read from a .cube file. Values are r,g,b with red changing fastest. */
class Cube(val n: Int, val data: FloatArray) {
    fun sample(c: FloatArray) {
        val m = n - 1
        val r = c[0].coerceIn(0f, 1f) * m; val g = c[1].coerceIn(0f, 1f) * m; val b = c[2].coerceIn(0f, 1f) * m
        val r0 = r.toInt().coerceAtMost(m - 1); val g0 = g.toInt().coerceAtMost(m - 1); val b0 = b.toInt().coerceAtMost(m - 1)
        val fr = r - r0; val fg = g - g0; val fb = b - b0
        for (k in 0..2) {
            var v = 0f
            for (z in 0..1) for (y in 0..1) for (x in 0..1) {
                val w = (if (x == 0) 1 - fr else fr) * (if (y == 0) 1 - fg else fg) * (if (z == 0) 1 - fb else fb)
                v += w * data[((b0 + z) * n * n + (g0 + y) * n + r0 + x) * 3 + k]
            }
            c[k] = v
        }
    }

    companion object {
        fun parse(text: String): Cube {
            var n = 0
            var lo = floatArrayOf(0f, 0f, 0f); var hi = floatArrayOf(1f, 1f, 1f)
            var out = FloatArray(0); var i = 0
            for (raw in text.lineSequence()) {
                val s = raw.trim()
                if (s.isEmpty() || s[0] == '#' || s.startsWith("TITLE")) continue
                val p = s.split(Regex("\\s+"))
                when {
                    p[0] == "LUT_3D_SIZE" -> { n = p[1].toInt(); require(n in 2..129) { "Unusual LUT size $n" }; out = FloatArray(n * n * n * 3) }
                    p[0] == "LUT_1D_SIZE" -> throw IllegalArgumentException("This is a 1D LUT. Only 3D .cube files work.")
                    p[0] == "DOMAIN_MIN" -> lo = FloatArray(3) { p[it + 1].toFloat() }
                    p[0] == "DOMAIN_MAX" -> hi = FloatArray(3) { p[it + 1].toFloat() }
                    p.size >= 3 && p[0].toFloatOrNull() != null -> { require(n > 0 && i + 3 <= out.size) { "The LUT file has too many rows." }; for (k in 0..2) out[i++] = p[k].toFloat() }
                }
            }
            require(n > 0 && i == out.size) { "The LUT file is incomplete." }
            require(lo.all { abs(it) < 1e-3 } && hi.all { abs(it - 1) < 1e-3 }) { "This LUT needs a special input range." }
            return Cube(n, out)
        }
    }
}

/** The recipe behind a built-in filter. Everything is neutral at its default. */
class Recipe(
    val exposure: Float = 0f, val contrast: Float = 0f, val sat: Float = 0f, val warm: Float = 0f, val tint: Float = 0f, val fade: Float = 0f,
    val shadow: Int = 0, val shadowAmt: Float = 0f, val light: Int = 0, val lightAmt: Float = 0f,
    val r: FloatArray? = null, val g: FloatArray? = null, val b: FloatArray? = null,
    val mono: Float = 0f, val bleach: Float = 0f, val bands: Map<Int, FloatArray> = emptyMap(),
)

class FilterDef(val id: String, val name: String, val group: String, val recipe: Recipe)

object Filters {
    private fun c(vararg v: Float) = v
    private const val RED = 0; private const val ORANGE = 1; private const val YELLOW = 2; private const val GREEN = 3
    private const val AQUA = 4; private const val BLUE = 5; private const val PURPLE = 6; private const val PINK = 7

    val all = listOf(
        FilterDef("clear", "Clear", "Everyday", Recipe(exposure = .05f, contrast = .22f, sat = .1f)),
        FilterDef("daylight", "Daylight", "Everyday", Recipe(exposure = .14f, contrast = .06f, sat = .06f, warm = .08f)),
        FilterDef("golden", "Golden", "Everyday", Recipe(exposure = .04f, contrast = .1f, sat = .08f, warm = .26f, light = 0xFFC56B, lightAmt = .14f)),
        FilterDef("breeze", "Breeze", "Everyday", Recipe(exposure = .1f, sat = .04f, warm = -.16f, fade = .06f, bands = mapOf(BLUE to c(-.25f, .1f, .08f), GREEN to c(.2f, -.1f, .05f)))),
        FilterDef("vivid", "Vivid", "Everyday", Recipe(contrast = .2f, sat = .38f)),
        FilterDef("skin", "Skin", "Everyday", Recipe(exposure = .08f, contrast = .04f, warm = .05f, bands = mapOf(RED to c(.12f, -.12f, .06f), ORANGE to c(.04f, -.08f, .12f), YELLOW to c(-.1f, -.25f, .05f)))),
        FilterDef("fresh", "Fresh", "Everyday", Recipe(exposure = .12f, contrast = .08f, sat = .1f, warm = -.05f, bands = mapOf(GREEN to c(.35f, .05f, .06f), YELLOW to c(.25f, 0f, .08f)))),

        FilterDef("reel", "Reel 35", "Film", Recipe(contrast = .24f, sat = -.04f, fade = .1f, shadow = 0x0E4A52, shadowAmt = .22f, light = 0xFFD9A0, lightAmt = .16f, bands = mapOf(GREEN to c(-.2f, -.2f, 0f)))),
        FilterDef("matinee", "Matinee", "Film", Recipe(contrast = .2f, sat = .08f, shadow = 0x00606E, shadowAmt = .4f, light = 0xFF9E57, lightAmt = .28f, bands = mapOf(BLUE to c(-.4f, 0f, 0f), GREEN to c(.5f, -.25f, -.05f)))),
        FilterDef("super8", "Super 8", "Film", Recipe(exposure = .06f, contrast = .1f, sat = -.06f, warm = .22f, fade = .26f, shadow = 0x5A2A10, shadowAmt = .16f, light = 0xFFE3A3, lightAmt = .22f)),
        FilterDef("slide", "Slide", "Film", Recipe(exposure = -.04f, contrast = .4f, sat = .26f, bands = mapOf(BLUE to c(.1f, .15f, -.12f), RED to c(-.05f, .1f, -.04f)))),
        FilterDef("tungsten", "Tungsten", "Film", Recipe(contrast = .18f, sat = -.02f, warm = -.2f, shadow = 0x0B1E5C, shadowAmt = .34f, light = 0xFFC88A, lightAmt = .3f, fade = .06f)),
        FilterDef("instant", "Instant", "Film", Recipe(exposure = .1f, contrast = -.06f, sat = -.12f, fade = .2f, shadow = 0x1E5A66, shadowAmt = .26f, light = 0xFFF0C8, lightAmt = .3f)),
        FilterDef("expired", "Expired", "Film", Recipe(contrast = .08f, sat = -.08f, fade = .22f, r = c(0f, .06f, .5f, .52f, 1f, .97f), g = c(0f, .02f, .5f, .47f, 1f, .96f), b = c(0f, .14f, .5f, .5f, 1f, .84f))),
        FilterDef("bleach", "Bleach", "Film", Recipe(contrast = .16f, sat = -.42f, bleach = .6f)),

        FilterDef("dusk", "Dusk", "Mood", Recipe(contrast = .1f, shadow = 0x43217A, shadowAmt = .36f, light = 0xFFB08A, lightAmt = .3f, fade = .08f)),
        FilterDef("dust", "Dust", "Mood", Recipe(exposure = .08f, contrast = -.1f, sat = -.3f, warm = .18f, fade = .18f, light = 0xEBD3A6, lightAmt = .34f)),
        FilterDef("rain", "Rain", "Mood", Recipe(exposure = -.06f, contrast = .14f, sat = -.36f, warm = -.16f, shadow = 0x14323E, shadowAmt = .28f)),
        FilterDef("moss", "Moss", "Mood", Recipe(contrast = .12f, sat = -.12f, shadow = 0x1F4A2C, shadowAmt = .34f, light = 0xF2E7B8, lightAmt = .22f, bands = mapOf(GREEN to c(-.3f, -.1f, -.06f)))),
        FilterDef("rose", "Rose", "Mood", Recipe(exposure = .08f, sat = -.04f, tint = .16f, fade = .12f, shadow = 0x6A2847, shadowAmt = .2f, light = 0xFFD3DC, lightAmt = .3f)),
        FilterDef("ember", "Ember", "Mood", Recipe(exposure = -.05f, contrast = .34f, sat = .06f, warm = .3f, shadow = 0x3A0D06, shadowAmt = .3f, light = 0xFF9A4D, lightAmt = .3f, bands = mapOf(BLUE to c(0f, -.5f, -.1f), AQUA to c(0f, -.4f, 0f)))),
        FilterDef("frost", "Frost", "Mood", Recipe(exposure = .14f, contrast = .1f, sat = -.24f, warm = -.3f, light = 0xDDF1FF, lightAmt = .3f)),

        FilterDef("silver", "Silver", "Mono", Recipe(mono = 1f, contrast = .12f)),
        FilterDef("noir", "Noir", "Mono", Recipe(mono = 1f, contrast = .62f, exposure = -.08f)),
        FilterDef("chalk", "Chalk", "Mono", Recipe(mono = 1f, exposure = .16f, contrast = -.16f, fade = .22f)),
        FilterDef("sepia", "Sepia", "Mono", Recipe(mono = 1f, contrast = .1f, fade = .08f, shadow = 0x3B2314, shadowAmt = .5f, light = 0xF4DDB6, lightAmt = .55f)),
        FilterDef("selenium", "Selenium", "Mono", Recipe(mono = 1f, contrast = .24f, shadow = 0x241C46, shadowAmt = .5f, light = 0xE8EAF6, lightAmt = .3f)),

        FilterDef("arcade", "Arcade", "Bold", Recipe(contrast = .2f, sat = .2f, shadow = 0x1B1AA8, shadowAmt = .5f, light = 0xFF6FCF, lightAmt = .4f)),
        FilterDef("riso", "Riso", "Bold", Recipe(mono = 1f, contrast = .3f, shadow = 0x1C2FA8, shadowAmt = 1f, light = 0xFFD9B8, lightAmt = 1f)),
        FilterDef("cross", "Cross", "Bold", Recipe(contrast = .2f, sat = .2f, r = c(0f, 0f, .3f, .22f, .7f, .8f, 1f, 1f), g = c(0f, 0f, .3f, .26f, .7f, .78f, 1f, .98f), b = c(0f, .16f, .5f, .48f, 1f, .82f))),
        FilterDef("candy", "Candy", "Bold", Recipe(exposure = .12f, contrast = -.04f, sat = .16f, fade = .12f, shadow = 0x7A4BC2, shadowAmt = .26f, light = 0xFFC9E3, lightAmt = .4f, bands = mapOf(GREEN to c(.6f, 0f, .1f)))),
    )
    private val byId = all.associateBy { it.id }
    operator fun get(id: String?): FilterDef? = byId[id]
}

/** Bakes every colour control into one table, so the GPU does a single lookup however much is going on. */
object Grade {
    const val SIZE = 33

    /** RGBA bytes, red changing fastest. Null when the look leaves colour alone. */
    fun bake(look: Look, cube: Cube? = null, n: Int = SIZE): ByteArray? {
        val f = if (look.filterMix > 0f) Filters[look.filter] else null
        val user = if (look.filterMix > 0f) cube else null
        if (f == null && user == null && !look.adjust.touchesColor) return null
        val adj = Stage.of(look.adjust)
        val fil = f?.let { Stage.of(it.recipe) }
        val out = ByteArray(n * n * n * 4)
        val c = FloatArray(3)
        val k = FloatArray(3)
        var o = 0
        for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
            c[0] = r.toFloat() / (n - 1); c[1] = g.toFloat() / (n - 1); c[2] = b.toFloat() / (n - 1)
            adj?.run(c)
            if (fil != null || user != null) {
                c.copyInto(k)
                if (fil != null) fil.run(k) else user!!.sample(k)
                for (i in 0..2) c[i] += (k[i] - c[i]) * look.filterMix
            }
            for (i in 0..2) out[o++] = (c[i].coerceIn(0f, 1f) * 255).roundToInt().toByte()
            out[o++] = -1
        }
        return out
    }

    /** Applies a baked table to ARGB pixels. Used for filter thumbnails. */
    fun apply(lut: ByteArray, px: IntArray, n: Int = SIZE) {
        val m = n - 1
        for (i in px.indices) {
            val p = px[i]
            val r = (p shr 16 and 255) * m / 255f; val g = (p shr 8 and 255) * m / 255f; val b = (p and 255) * m / 255f
            val r0 = min(m - 1, r.toInt()); val g0 = min(m - 1, g.toInt()); val b0 = min(m - 1, b.toInt())
            val fr = r - r0; val fg = g - g0; val fb = b - b0
            var q = p and 0xFF000000.toInt()
            for (k in 0..2) {
                var v = 0f
                for (z in 0..1) for (y in 0..1) {
                    val at = ((b0 + z) * n * n + (g0 + y) * n + r0) * 4 + k
                    val x = (lut[at].toInt() and 255) * (1 - fr) + (lut[at + 4].toInt() and 255) * fr
                    v += x * (if (y == 0) 1 - fg else fg) * (if (z == 0) 1 - fb else fb)
                }
                q = q or (v.roundToInt().coerceIn(0, 255) shl (16 - 8 * k))
            }
            px[i] = q
        }
    }

    /** A smooth curve through x,y pairs that never overshoots. */
    fun curveTable(p: FloatArray, size: Int = 256): FloatArray {
        val n = p.size / 2
        if (n < 2) return FloatArray(size) { it / (size - 1f) }
        val x = FloatArray(n) { p[it * 2] }; val y = FloatArray(n) { p[it * 2 + 1] }
        val d = FloatArray(n - 1) { (y[it + 1] - y[it]) / max(1e-4f, x[it + 1] - x[it]) }
        val m = FloatArray(n) { i -> if (i == 0) d[0] else if (i == n - 1) d[n - 2] else if (d[i - 1] * d[i] <= 0) 0f else 2 * d[i - 1] * d[i] / (d[i - 1] + d[i]) }
        return FloatArray(size) { i ->
            val v = i / (size - 1f)
            if (v <= x[0]) y[0] else if (v >= x[n - 1]) y[n - 1] else {
                var k = 0
                while (k < n - 2 && v > x[k + 1]) k++
                val h = x[k + 1] - x[k]; val t = (v - x[k]) / h
                val t2 = t * t; val t3 = t2 * t
                (2 * t3 - 3 * t2 + 1) * y[k] + (t3 - 2 * t2 + t) * h * m[k] + (-2 * t3 + 3 * t2) * y[k + 1] + (t3 - t2) * h * m[k + 1]
            }
        }
    }

    private class Stage(
        val gain: Float, val warm: Float, val tint: Float, val shadows: Float, val highlights: Float, val blacks: Float, val whites: Float,
        val contrast: Float, val tables: List<FloatArray>?, val sat: Float, val vib: Float, val hue: Float, val bands: Array<FloatArray>?,
        val fade: Float, val mono: Float, val bleach: Float, val sTint: FloatArray?, val sAmt: Float, val lTint: FloatArray?, val lAmt: Float,
    ) {
        fun run(c: FloatArray) {
            var r = c[0]; var g = c[1]; var b = c[2]
            if (gain != 1f || warm != 0f || tint != 0f) {
                // Light and white balance belong in linear light, like the camera would do them.
                val lr = r.pow(2.2f) * gain * (1 + .34f * warm + .1f * tint)
                val lg = g.pow(2.2f) * gain * (1 - .16f * tint)
                val lb = b.pow(2.2f) * gain * (1 - .4f * warm + .1f * tint)
                r = soft(lr).pow(1 / 2.2f); g = soft(lg).pow(1 / 2.2f); b = soft(lb).pow(1 / 2.2f)
            }
            if (shadows != 0f || highlights != 0f || blacks != 0f || whites != 0f) {
                val y = luma(r, g, b)
                val d = shadows * .3f * (1 - step(0f, .62f, y)) * (y / (y + .06f)) + highlights * .28f * step(.38f, 1f, y) +
                    blacks * .2f * (1 - y).pow(4) + whites * .2f * y.pow(4)
                val k = if (y > .02f) ((y + d) / y).coerceIn(0f, 4f) else 1f
                r = .5f * (r * k + r + d); g = .5f * (g * k + g + d); b = .5f * (b * k + b + d)
            }
            if (contrast != 0f) { r = con(r); g = con(g); b = con(b) }
            tables?.let { t ->
                r = look(t[1], look(t[0], r)); g = look(t[2], look(t[0], g)); b = look(t[3], look(t[0], b))
            }
            if (mono > 0f) { val y = .34f * r + .54f * g + .12f * b; r += (y - r) * mono; g += (y - g) * mono; b += (y - b) * mono }
            if (hue != 0f || bands != null) {
                val h = FloatArray(3)
                hsl(r, g, b, h)
                h[0] += hue / 2
                bands?.let { bs ->
                    val w = h[1].coerceIn(0f, 1f).let { (it * 4).coerceAtMost(1f) }
                    val p = (h[0] - floor1(h[0])) * 360
                    var dh = 0f; var ds = 0f; var dl = 0f
                    for (i in 0..7) {
                        val a = CENTRES[i]; val near = CENTRES[(i + 7) % 8]; val far = CENTRES[(i + 1) % 8]
                        val d = turn(p - a)
                        val span = if (d < 0) turn(a - near) else turn(far - a)
                        val t = (1 - abs(d) / span).coerceIn(0f, 1f)
                        val q = t * t * (3 - 2 * t)
                        dh += q * bs[i][0]; ds += q * bs[i][1]; dl += q * bs[i][2]
                    }
                    h[0] += dh * w * 40 / 360
                    h[1] = (h[1] * (1 + ds)).coerceIn(0f, 1f)
                    h[2] = (h[2] + dl * w * .3f * (1 - abs(2 * h[2] - 1))).coerceIn(0f, 1f)
                }
                rgb(h); r = h[0]; g = h[1]; b = h[2]
            }
            if (sat != 0f || vib != 0f) {
                val y = luma(r, g, b)
                val s = max(r, max(g, b)) - min(r, min(g, b))
                val k = (1 + sat * (if (sat > 0) .95f else 1f)) * (1 + vib * (1 - s) * (1 - s))
                r = y + (r - y) * k; g = y + (g - y) * k; b = y + (b - y) * k
            }
            if (bleach > 0f) { val y = luma(r, g, b); r += (over(r, y) - r) * bleach; g += (over(g, y) - g) * bleach; b += (over(b, y) - b) * bleach }
            if (sTint != null || lTint != null) {
                val y = luma(r, g, b).coerceIn(0f, 1f)
                sTint?.let { t -> val w = sAmt * (1 - step(0f, .75f, y)); r = tone(r, t[0], y, w); g = tone(g, t[1], y, w); b = tone(b, t[2], y, w) }
                lTint?.let { t -> val w = lAmt * step(.25f, 1f, y); r += (t[0] * y.pow(.8f) - r) * w; g += (t[1] * y.pow(.8f) - g) * w; b += (t[2] * y.pow(.8f) - b) * w }
            }
            if (fade > 0f) { val k = .2f * fade; r = r * (1 - k * 1.4f) + k; g = g * (1 - k * 1.4f) + k; b = b * (1 - k * 1.4f) + k * 1.05f }
            c[0] = r; c[1] = g; c[2] = b
        }

        private fun con(x: Float): Float {
            if (contrast < 0) return .46f + (x - .46f) * (1 + contrast * .8f)
            val v = x.coerceIn(0f, 1f)
            val s = if (v < .46f) .46f * (v / .46f).pow(1 + contrast * 1.3f) else 1 - .54f * ((1 - v) / .54f).pow(1 + contrast * 1.3f)
            return s
        }

        companion object {
            private val CENTRES = floatArrayOf(0f, 32f, 60f, 125f, 180f, 225f, 275f, 325f)
            private fun floor1(x: Float) = kotlin.math.floor(x)
            private fun turn(d: Float): Float { var v = d % 360; if (v > 180) v -= 360; if (v < -180) v += 360; return v }
            fun luma(r: Float, g: Float, b: Float) = .2126f * r + .7152f * g + .0722f * b
            private fun soft(x: Float) = if (x < .8f) max(0f, x) else .8f + .2f * (1 - kotlin.math.exp(-(x - .8f) / .2f))
            private fun step(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
            private fun over(a: Float, y: Float) = if (y < .5f) 2 * a * y else 1 - 2 * (1 - a) * (1 - y)
            private fun tone(v: Float, t: Float, y: Float, w: Float) = v + ((t + (v - y) * .4f + y * .6f) - v) * w
            private fun look(t: FloatArray, v: Float): Float { val x = v.coerceIn(0f, 1f) * (t.size - 1); val i = x.toInt().coerceAtMost(t.size - 2); return t[i] + (t[i + 1] - t[i]) * (x - i) }
            private fun hsl(r: Float, g: Float, b: Float, o: FloatArray) {
                val a = max(r, max(g, b)); val z = min(r, min(g, b)); val d = a - z; val l = (a + z) / 2
                o[2] = l; o[1] = if (d < 1e-5f) 0f else d / max(1e-4f, 1 - abs(2 * l - 1))
                o[0] = if (d < 1e-5f) 0f else (if (a == r) ((g - b) / d + 6) % 6 else if (a == g) (b - r) / d + 2 else (r - g) / d + 4) / 6
            }
            private fun rgb(h: FloatArray) {
                val c = (1 - abs(2 * h[2] - 1)) * h[1]; val p = (h[0] - floor1(h[0])) * 6; val x = c * (1 - abs(p % 2 - 1)); val m = h[2] - c / 2
                val (r, g, b) = when (p.toInt()) { 0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x); 3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x) }
                h[0] = r + m; h[1] = g + m; h[2] = b + m
            }
            private fun hex(v: Int) = floatArrayOf((v shr 16 and 255) / 255f, (v shr 8 and 255) / 255f, (v and 255) / 255f)
            private val STRAIGHT = curveTable(floatArrayOf(0f, 0f, 1f, 1f))

            fun of(a: Adjust): Stage? = if (!a.touchesColor) null else Stage(
                2f.pow(a.exposure * 1.6f), a.warmth, a.tint, a.shadows, a.highlights, a.blacks, a.whites, a.contrast,
                if (a.curves.isEmpty()) null else List(4) { i -> a.curves.getOrNull(i)?.takeIf { it.size >= 4 }?.let { curveTable(it.toFloatArray()) } ?: STRAIGHT },
                a.saturation, a.vibrance, a.hue, if (a.bands.size == 24 && a.bands.any { it != 0f }) Array(8) { i -> FloatArray(3) { a.bands[i * 3 + it] } } else null,
                a.fade, 0f, 0f, null, 0f, null, 0f)

            fun of(r: Recipe) = Stage(
                2f.pow(r.exposure * 1.6f), r.warm, r.tint, 0f, 0f, 0f, 0f, r.contrast,
                if (r.r == null && r.g == null && r.b == null) null else listOf(STRAIGHT) + listOf(r.r, r.g, r.b).map { if (it == null) STRAIGHT else curveTable(it) },
                r.sat, 0f, 0f, if (r.bands.isEmpty()) null else Array(8) { r.bands[it] ?: FloatArray(3) },
                r.fade, r.mono, r.bleach, if (r.shadowAmt > 0) hex(r.shadow) else null, r.shadowAmt, if (r.lightAmt > 0) hex(r.light) else null, r.lightAmt)
        }
    }

    /** Suggests slider values from the brightness spread of a frame, for the Auto button. */
    fun auto(px: IntArray): Adjust {
        val hist = IntArray(256)
        var sr = 0L; var sg = 0L; var sb = 0L; var sat = 0f
        for (p in px) {
            val r = p shr 16 and 255; val g = p shr 8 and 255; val b = p and 255
            hist[(.2126f * r + .7152f * g + .0722f * b).toInt()]++
            sr += r; sg += g; sb += b
            sat += (max(r, max(g, b)) - min(r, min(g, b))) / 255f
        }
        fun pct(q: Float): Float { var n = 0; for (i in 0..255) { n += hist[i]; if (n >= px.size * q) return i / 255f }; return 1f }
        val lo = pct(.01f); val mid = pct(.5f); val hi = pct(.99f)
        val avg = (sr + sg + sb) / 3f / px.size
        fun r2(v: Float) = (v * 50).roundToInt() / 50f
        return Adjust(
            exposure = r2(((.44f - mid) * .55f).coerceIn(-.25f, .3f)), contrast = r2(((.82f - (hi - lo)) * .5f).coerceIn(-.05f, .28f)),
            shadows = r2(((.16f - pct(.15f)) * 1.1f).coerceIn(0f, .3f)), highlights = r2(((.9f - pct(.93f)) * .6f).coerceIn(-.3f, .15f)),
            blacks = r2((-(lo - .02f) * 1.6f).coerceIn(-.4f, 0f)), vibrance = r2(((.36f - sat / px.size) * .7f).coerceIn(0f, .3f)),
            warmth = r2(((sb - sr).toFloat() / px.size / max(20f, avg) * .22f).coerceIn(-.14f, .14f)),
        )
    }
}
