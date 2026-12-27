package dev.clintdoes.pocketeditor.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import dev.clintdoes.pocketeditor.core.Align
import dev.clintdoes.pocketeditor.core.Caption
import dev.clintdoes.pocketeditor.core.CaptionStyle
import dev.clintdoes.pocketeditor.core.Delta
import dev.clintdoes.pocketeditor.core.Part
import dev.clintdoes.pocketeditor.core.ShapeKind
import dev.clintdoes.pocketeditor.core.TextStyle
import dev.clintdoes.pocketeditor.core.WordFocus
import java.io.File
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class FontDef(val id: String, val name: String, val group: String, val file: String, val axes: String? = null)

/** Fonts that come with the app, plus any the user has added. */
class FontBook(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "fonts")
    private val cache = HashMap<String, Typeface>()
    var mine by mutableStateOf(scan()); private set

    private fun scan() = dir.listFiles().orEmpty().sortedBy { it.name }.map { FontDef("file:${it.name}", it.nameWithoutExtension.replace('-', ' ').replace('_', ' '), "Yours", it.path) }

    fun face(id: String): Typeface = synchronized(cache) {
        cache.getOrPut(id) {
            val d = (all + mine).find { it.id == id } ?: all.first()
            runCatching {
                val b = if (d.file.startsWith("/")) Typeface.Builder(File(d.file)) else Typeface.Builder(ctx.assets, "fonts/${d.file}")
                d.axes?.let { b.setFontVariationSettings(it) }
                b.setFallback("sans-serif-black").build()
            }.getOrNull() ?: Typeface.DEFAULT_BOLD
        }
    }

    /** Copies a font file in. Returns its id, or null when it is not a font. */
    fun add(name: String, bytes: ByteArray): String? {
        dir.mkdirs()
        val f = File(dir, name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        f.writeBytes(bytes)
        if (runCatching { Typeface.Builder(f).build() }.getOrNull() == null) { f.delete(); return null }
        mine = scan()
        return "file:${f.name}"
    }

    companion object {
        val all = listOf(
            FontDef("poppins", "Poppins", "Clean", "Poppins-ExtraBold.ttf"), FontDef("poppins600", "Poppins Semi", "Clean", "Poppins-SemiBold.ttf"),
            FontDef("montserrat", "Montserrat", "Clean", "Montserrat.ttf", "'wght' 900"), FontDef("mona", "Mona Wide", "Clean", "MonaSans.ttf", "'wght' 850, 'wdth' 125"),
            FontDef("archivo", "Archivo Black", "Clean", "ArchivoBlack-Regular.ttf"), FontDef("unbounded", "Unbounded", "Clean", "Unbounded.ttf", "'wght' 800"),
            FontDef("syne", "Syne", "Clean", "Syne.ttf", "'wght' 800"),
            FontDef("anton", "Anton", "Tall", "Anton-Regular.ttf"), FontDef("bebas", "Bebas Neue", "Tall", "BebasNeue-Regular.ttf"),
            FontDef("bigshoulders", "Big Shoulders", "Tall", "BigShouldersDisplay.ttf", "'wght' 900"), FontDef("monanarrow", "Mona Narrow", "Tall", "MonaSans.ttf", "'wght' 800, 'wdth' 75"),
            FontDef("luckiest", "Luckiest Guy", "Fun", "LuckiestGuy-Regular.ttf"), FontDef("bangers", "Bangers", "Fun", "Bangers-Regular.ttf"), FontDef("titan", "Titan One", "Fun", "TitanOne-Regular.ttf"),
            FontDef("bowlby", "Bowlby One", "Fun", "BowlbyOne-Regular.ttf"), FontDef("bungee", "Bungee", "Fun", "Bungee-Regular.ttf"), FontDef("rubikmono", "Rubik Mono", "Fun", "RubikMonoOne-Regular.ttf"),
            FontDef("danfo", "Danfo", "Fun", "Danfo.ttf"), FontDef("shrikhand", "Shrikhand", "Fun", "Shrikhand-Regular.ttf"), FontDef("creepster", "Creepster", "Fun", "Creepster-Regular.ttf"),
            FontDef("marker", "Marker", "Hand", "PermanentMarker-Regular.ttf"), FontDef("caveat", "Caveat Brush", "Hand", "CaveatBrush-Regular.ttf"), FontDef("rocksalt", "Rock Salt", "Hand", "RockSalt-Regular.ttf"),
            FontDef("reenie", "Reenie Beanie", "Hand", "ReenieBeanie.ttf"), FontDef("pacifico", "Pacifico", "Hand", "Pacifico-Regular.ttf"), FontDef("lobster", "Lobster", "Hand", "Lobster-Regular.ttf"),
            FontDef("dmserif", "DM Serif", "Serif", "DMSerifDisplay-Regular.ttf"), FontDef("gloock", "Gloock", "Serif", "Gloock-Regular.ttf"), FontDef("instrument", "Instrument", "Serif", "InstrumentSerif-Italic.ttf"),
            FontDef("youngserif", "Young Serif", "Serif", "YoungSerif-Regular.ttf"), FontDef("blackletter", "Blackletter", "Serif", "UnifrakturCook-Bold.ttf"),
            FontDef("typewriter", "Typewriter", "Retro", "SpecialElite-Regular.ttf"), FontDef("spacemono", "Space Mono", "Retro", "SpaceMono-Bold.ttf"), FontDef("vt323", "Terminal", "Retro", "VT323-Regular.ttf"),
            FontDef("pixel", "Pixel", "Retro", "PressStart2P-Regular.ttf"), FontDef("monoton", "Monoton", "Retro", "Monoton-Regular.ttf"),
        )
    }
}

/** A drawn piece of type or a shape. [w] and [h] are its size in frame pixels before the layer's own scale. */
class Stamp(val bitmap: Bitmap, val w: Float, val h: Float)

/** Lays out and paints text onto bitmaps. Positions come out the same at every size, so preview and export match. */
class TypeSetter(private val fonts: FontBook) {
    private class Bit(val text: String, val x: Float, val w: Float)
    private class Line(val text: String, val x: Float, val w: Float, val words: List<Bit>, val firstWord: Int, val firstLetter: Int)
    private class Sheet(val lines: List<Line>, val w: Float, val h: Float, val lineH: Float, val asc: Float, val paint: Paint, val words: Int, val letters: Int)

    private fun paint(s: TextStyle, short: Float) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = fonts.face(s.font)
        textSize = s.size * short
        letterSpacing = s.spacing
        if (s.slant) textSkewX = -.22f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    private fun sheet(raw: String, s: TextStyle, short: Float, maxW: Float): Sheet {
        val p = paint(s, short)
        val text = if (s.upper) raw.uppercase() else raw
        val rows = ArrayList<String>()
        for (para in text.split('\n')) {
            var cur = ""
            for (word in para.split(' ')) {
                val next = if (cur.isEmpty()) word else "$cur $word"
                if (cur.isNotEmpty() && p.measureText(next) > maxW) { rows += cur; cur = word } else cur = next
            }
            rows += cur
        }
        val fm = p.fontMetrics
        val lineH = (fm.descent - fm.ascent) * s.leading
        val widths = rows.map { p.measureText(it) }
        val w = max(1f, widths.max())
        var wi = 0; var li = 0
        val lines = rows.mapIndexed { i, r ->
            val x = when (s.align) { Align.LEFT -> 0f; Align.CENTER -> (w - widths[i]) / 2; Align.RIGHT -> w - widths[i] }
            val bits = ArrayList<Bit>()
            var at = 0
            for (word in r.split(' ')) {
                if (word.isNotEmpty()) bits += Bit(word, p.measureText(r, 0, at), p.measureText(word))
                at += word.length + 1
            }
            Line(r, x, widths[i], bits, wi, li).also { wi += bits.size; li += bits.sumOf { b -> graphemes(b.text).size } }
        }
        return Sheet(lines, w, lineH * rows.size, lineH, -fm.ascent + (lineH - (fm.descent - fm.ascent)) / 2, p, wi, li)
    }

    /** Letters as people see them, so accents and emoji stay whole. */
    private fun graphemes(s: String): List<String> {
        val it = java.text.BreakIterator.getCharacterInstance()
        it.setText(s)
        val out = ArrayList<String>()
        var a = it.first(); var b = it.next()
        while (b != java.text.BreakIterator.DONE) { out += s.substring(a, b); a = b; b = it.next() }
        return out
    }

    fun measure(text: String, s: TextStyle, short: Float, maxW: Float): Pair<Float, Float> {
        val l = sheet(text.ifEmpty { " " }, s, short, maxW)
        val pad = boxPad(s, short)
        return (l.w + pad * 2) to (l.h + pad)
    }

    private fun boxPad(s: TextStyle, short: Float) = if (s.box != null) s.size * short * s.boxPad else 0f

    /**
     * [k] is how many bitmap pixels to use per frame pixel. [units] moves letters, words or lines.
     * [now] is the word being spoken, for captions.
     */
    fun text(raw: String, s: TextStyle, short: Float, maxW: Float, k: Float, units: ((Part, Int, Int) -> Delta)? = null, reuse: Bitmap? = null,
             cap: CaptionStyle? = null, words: Caption? = null, now: Int = -1): Stamp {
        val sh = sheet(raw.ifEmpty { " " }, s, short, maxW)
        val em = s.size * short
        val pad = max(em * .22f, boxPad(s, short) + em * .1f) + em * (s.stroke * .5f + s.glow * .9f + s.shadow * (.25f + s.shadowBlur * .3f)) + (if (units != null) em * 1.6f else 0f) + (if (cap?.focus == WordFocus.GROW || cap?.focus == WordFocus.BOX) em * .3f else 0f)
        val w = sh.w + pad * 2
        val h = sh.h + pad * 2
        val q = min(k, 2048f / max(w, h))
        val bw = max(1, ceil(w * q).toInt()); val bh = max(1, ceil(h * q).toInt())
        val bmp = reuse?.takeIf { it.width == bw && it.height == bh }?.also { it.eraseColor(0) } ?: Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(q, q)
        c.translate(pad, pad)
        s.box?.let { box(c, sh, s, em, it) }

        val p = sh.paint
        val stroke = s.stroke * em * .5f
        val spoken = words != null && cap != null
        // Everything goes behind the letters first, so one letter's outline never covers its neighbour.
        val passes = buildList {
            if (s.glow > 0) { add(0); add(0) }
            if (s.shadow > 0) add(1)
            if (stroke > 0) add(2)
            add(3)
        }
        if (spoken && cap!!.focus == WordFocus.BOX && now >= 0) wordBox(c, sh, now, em, cap.focusColor)
        for (pass in passes) {
            var wi = 0; var li = 0
            sh.lines.forEachIndexed { n, line ->
                val y = sh.asc + n * sh.lineH
                val byLetter = units != null && moving(units, Part.LETTER)
                val byWord = spoken || (units != null && moving(units, Part.WORD))
                fun put(t: String, x: Float, width: Float, d: Delta, color: Int) {
                    if (d.alpha <= .004f || t.isBlank()) return
                    prime(p, pass, s, em, stroke, color, y, sh.asc, sh.lineH, d.alpha)
                    if (d === Delta.NONE) { c.drawText(t, x, y, p); return }
                    c.save()
                    val cx = x + width / 2; val cy = y - em * .33f
                    c.translate(cx + d.dx * em, cy + d.dy * em)
                    c.rotate(d.rot)
                    c.scale(d.scale * d.sx, d.scale * d.sy)
                    c.drawText(t, -width / 2, em * .33f, p)
                    c.restore()
                }
                val row = units?.invoke(Part.LINE, n, sh.lines.size) ?: Delta.NONE
                if (byLetter || byWord) for (b in line.words) {
                    val dw = row + (units?.invoke(Part.WORD, wi, sh.words) ?: Delta.NONE)
                    if (byLetter) {
                        var x = line.x + b.x
                        for (g in graphemes(b.text)) { val gw = p.measureText(g); put(g, x, gw, dw + units!!(Part.LETTER, li, sh.letters), s.color); x += gw; li++ }
                    } else {
                        var d = dw
                        var color = s.color
                        if (spoken) {
                            val strong = words!!.words.getOrNull(wi)?.strong == true
                            if (strong) color = cap!!.strongColor
                            val on = wi == now
                            when (cap!!.focus) {
                                WordFocus.COLOR, WordFocus.UNDERLINE -> if (on) color = cap.focusColor
                                WordFocus.GROW -> if (on) { color = cap.focusColor; d += Delta(scale = 1.16f) }
                                WordFocus.BOX -> if (on) color = if (light(cap.focusColor)) Color.BLACK else Color.WHITE
                                WordFocus.ONE_BY_ONE -> if (!on) d += Delta(alpha = 0f)
                                WordFocus.BUILD -> if (wi > now) d += Delta(alpha = 0f)
                                WordFocus.NONE -> {}
                            }
                        }
                        put(b.text, line.x + b.x, b.w, d, color)
                        if (spoken && cap!!.focus == WordFocus.UNDERLINE && wi == now && pass == 3) c.drawRoundRect(line.x + b.x, y + em * .12f, line.x + b.x + b.w, y + em * .22f, em * .05f, em * .05f, p)
                    }
                    wi++
                } else put(line.text, line.x, line.w, row, s.color)
            }
        }
        return Stamp(bmp, w, h)
    }

    private fun moving(u: (Part, Int, Int) -> Delta, part: Part) = u(part, 0, 2) != Delta.NONE || u(part, 1, 2) != Delta.NONE

    private fun prime(p: Paint, pass: Int, s: TextStyle, em: Float, stroke: Float, color: Int, y: Float, asc: Float, lineH: Float, alpha: Float) {
        p.shader = null
        p.clearShadowLayer()
        p.style = Paint.Style.FILL
        fun fade(c: Int) = Color.argb((Color.alpha(c) * alpha).toInt(), Color.red(c), Color.green(c), Color.blue(c))
        when (pass) {
            0 -> { p.color = fade(s.glowColor); p.setShadowLayer(max(1f, em * s.glow * .55f), 0f, 0f, fade(s.glowColor)) }
            1 -> { p.color = fade(s.shadowColor); if (stroke > 0) { p.style = Paint.Style.STROKE; p.strokeWidth = stroke * 2 }; val d = em * s.shadow * .16f; p.setShadowLayer(max(.5f, em * s.shadowBlur * .28f * s.shadow), d, d, fade(s.shadowColor)) }
            2 -> { p.style = Paint.Style.STROKE; p.strokeWidth = stroke * 2; p.color = fade(s.strokeColor) }
            else -> {
                p.color = fade(color)
                val two = s.color2
                if (two != null && color == s.color) p.shader = LinearGradient(0f, y - asc * .8f, 0f, y + lineH * .1f, fade(color), fade(two), Shader.TileMode.CLAMP)
            }
        }
    }

    private fun box(c: Canvas, sh: Sheet, s: TextStyle, em: Float, color: Int) {
        val px = em * s.boxPad; val py = em * s.boxPad * .32f; val r = em * s.boxRound
        val all = Path()
        sh.lines.forEachIndexed { i, l ->
            if (l.text.isBlank()) return@forEachIndexed
            val one = Path().apply { addRoundRect(RectF(l.x - px, i * sh.lineH - py, l.x + l.w + px, (i + 1) * sh.lineH + py), r, r, Path.Direction.CW) }
            all.op(one, Path.Op.UNION)
        }
        c.drawPath(all, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
    }

    private fun wordBox(c: Canvas, sh: Sheet, now: Int, em: Float, color: Int) {
        var wi = 0
        sh.lines.forEachIndexed { i, l -> for (b in l.words) { if (wi == now) { val x = l.x + b.x
            c.drawRoundRect(x - em * .16f, i * sh.lineH + sh.lineH * .04f, x + b.w + em * .16f, (i + 1) * sh.lineH - sh.lineH * .02f, em * .16f, em * .16f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }) }; wi++ } }
    }

    companion object { fun light(c: Int) = Color.luminance(c) > .32f }

    // ---- shapes ----

    /** [grown] 0..1 is how much of the stroke has been drawn, [through] 0..1 the position in the whole video, [left] milliseconds until the layer ends. */
    fun shape(kind: ShapeKind, color: Int, thick: Float, short: Float, k: Float, grown: Float, through: Float, atMs: Long, left: Long): Stamp {
        val (w, h) = shapeSize(kind, short)
        val q = min(k, 1600f / max(w, h))
        val bmp = Bitmap.createBitmap(max(1, ceil(w * q).toInt()), max(1, ceil(h * q).toInt()), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(q, q)
        val s = min(w, h)
        val line = s * (.03f + .09f * thick)
        val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.STROKE; strokeWidth = line; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        fun stroke(p: Path, g: Float = grown) {
            if (g >= 1f) { c.drawPath(p, pen); return }
            val m = PathMeasure(p, false); var len = 0f
            do len += m.length while (m.nextContour())
            m.setPath(p, false); var rest = len * g
            do { val part = Path(); if (rest > 0) { m.getSegment(0f, min(rest, m.length), part, true); c.drawPath(part, pen) }; rest -= m.length } while (m.nextContour())
        }
        val a = line; val z = w - line
        when (kind) {
            ShapeKind.ARROW -> { stroke(Path().apply { moveTo(a, h / 2); lineTo(z, h / 2) }, (grown * 1.5f).coerceAtMost(1f)); if (grown > .6f) stroke(Path().apply { moveTo(z - h * .34f, h * .14f); lineTo(z, h / 2); lineTo(z - h * .34f, h * .86f) }, ((grown - .6f) / .4f).coerceAtMost(1f)) }
            ShapeKind.CURVED_ARROW -> { stroke(Path().apply { moveTo(a, h * .2f); cubicTo(w * .1f, h * .95f, w * .6f, h * 1.02f, w * .9f, h * .42f) }, (grown * 1.5f).coerceAtMost(1f)); if (grown > .6f) stroke(Path().apply { moveTo(w * .66f, h * .4f); lineTo(w * .91f, h * .4f); lineTo(w * .95f, h * .7f) }, ((grown - .6f) / .4f).coerceAtMost(1f)) }
            ShapeKind.CIRCLE -> stroke(Path().apply { for (i in 0..96) { val t = i / 96f * 2.12f * PI.toFloat() - 1.9f; val r = 1 - .035f * sin(t * 1.7f) - i * .0006f; val x = w / 2 + cos(t) * (w / 2 - line) * r; val y = h / 2 + sin(t) * (h / 2 - line) * r; if (i == 0) moveTo(x, y) else lineTo(x, y) } })
            ShapeKind.UNDERLINE -> stroke(Path().apply { moveTo(a, h * .45f); cubicTo(w * .3f, h * .2f, w * .7f, h * .2f, z, h * .35f); cubicTo(w * .7f, h * .45f, w * .4f, h * .55f, w * .25f, h * .8f) })
            ShapeKind.HIGHLIGHT -> { fill.alpha = 150; c.save(); c.clipRect(0f, 0f, w * grown, h); c.drawPath(Path().apply { moveTo(w * .02f, h * .16f); lineTo(w * .985f, h * .06f); lineTo(w, h * .86f); lineTo(0f, h * .96f); close() }, fill); c.restore() }
            ShapeKind.BOX -> stroke(Path().apply { addRoundRect(RectF(a, a, z, h - line), line, line, Path.Direction.CW) })
            ShapeKind.CROSS -> stroke(Path().apply { moveTo(w * .12f, h * .12f); lineTo(w * .88f, h * .88f); moveTo(w * .88f, h * .12f); lineTo(w * .12f, h * .88f) })
            ShapeKind.TICK -> stroke(Path().apply { moveTo(w * .1f, h * .55f); lineTo(w * .38f, h * .84f); lineTo(w * .9f, h * .16f) })
            ShapeKind.BURST -> { val g = min(1f, grown * 1.15f); c.save(); c.scale(g, g, w / 2, h / 2); c.drawPath(Path().apply { for (i in 0 until 28) { val r = (if (i % 2 == 0) .5f else .385f) * s; val t = i * PI.toFloat() / 14; val x = w / 2 + sin(t) * r; val y = h / 2 - cos(t) * r; if (i == 0) moveTo(x, y) else lineTo(x, y) }; close() }, fill); c.restore() }
            ShapeKind.BUBBLE -> { val g = min(1f, grown * 1.15f); c.save(); c.scale(g, g, w * .28f, h); val p = Path().apply { addRoundRect(RectF(0f, 0f, w, h * .8f), h * .24f, h * .24f, Path.Direction.CW) }; p.op(Path().apply { moveTo(w * .2f, h * .7f); lineTo(w * .16f, h); lineTo(w * .42f, h * .78f); close() }, Path.Op.UNION); c.drawPath(p, fill); c.restore() }
            ShapeKind.PROGRESS -> { val r = h / 2; fill.alpha = 70; c.drawRoundRect(0f, 0f, w, h, r, r, fill); fill.alpha = 255; c.drawRoundRect(0f, 0f, max(h, w * through), h, r, r, fill) }
            ShapeKind.TIMER, ShapeKind.COUNTDOWN -> {
                val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fonts.face("mona"); this.color = color; textAlign = Paint.Align.CENTER; textSize = h * .7f; fontFeatureSettings = "'tnum'"; setShadowLayer(h * .06f, 0f, h * .03f, 0x99000000.toInt()) }
                if (kind == ShapeKind.TIMER) c.drawText("%d:%02d.%d".format(atMs / 60000, atMs / 1000 % 60, atMs / 100 % 10), w / 2, h * .74f, t)
                else { val sec = left / 1000f; val f = sec - sec.toInt(); val r = RectF(line, line, w - line, h - line); pen.alpha = 80; c.drawOval(r, pen); pen.alpha = 255; c.drawArc(r, -90f, 360 * f, false, pen); t.textSize = h * .56f; c.drawText(ceil(sec).toInt().toString(), w / 2, h * .7f, t) }
            }
        }
        return Stamp(bmp, w, h)
    }

    fun shapeSize(kind: ShapeKind, short: Float): Pair<Float, Float> = when (kind) {
        ShapeKind.ARROW -> .8f to .3f
        ShapeKind.UNDERLINE -> .8f to .2f
        ShapeKind.HIGHLIGHT -> .8f to .18f
        ShapeKind.CIRCLE, ShapeKind.BOX -> .8f to .5f
        ShapeKind.BUBBLE -> .8f to .5f
        ShapeKind.PROGRESS -> 1.7f to .028f
        ShapeKind.TIMER -> .9f to .24f
        else -> .6f to .6f
    }.let { (a, b) -> a * short to b * short }
}
