package dev.clintdoes.pocketeditor.engine

import android.graphics.Color
import android.opengl.GLES30
import android.util.Log
import android.util.LruCache
import dev.clintdoes.pocketeditor.core.Adjust
import dev.clintdoes.pocketeditor.core.Backdrop
import dev.clintdoes.pocketeditor.core.Blend
import dev.clintdoes.pocketeditor.core.Caption
import dev.clintdoes.pocketeditor.core.Clip
import dev.clintdoes.pocketeditor.core.ClipView
import dev.clintdoes.pocketeditor.core.Cube
import dev.clintdoes.pocketeditor.core.Fx
import dev.clintdoes.pocketeditor.core.Grade
import dev.clintdoes.pocketeditor.core.Look
import dev.clintdoes.pocketeditor.core.LookView
import dev.clintdoes.pocketeditor.core.Media
import dev.clintdoes.pocketeditor.core.Motions
import dev.clintdoes.pocketeditor.core.OverlayView
import dev.clintdoes.pocketeditor.core.Pose
import dev.clintdoes.pocketeditor.core.Project
import dev.clintdoes.pocketeditor.core.Scene
import dev.clintdoes.pocketeditor.core.ShapeKind
import dev.clintdoes.pocketeditor.core.ShapeView
import dev.clintdoes.pocketeditor.core.TextView
import dev.clintdoes.pocketeditor.core.Transition
import dev.clintdoes.pocketeditor.core.WordFocus
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** A decoded picture ready to draw. [st] is the video texture matrix, or null for a bitmap. [turn] is the camera's rotation. */
class Frame(val tex: Tex, val st: FloatArray?, val turn: Int, val hdr: Int = 0)

/** x' = a x + c y + tx, y' = b x + d y + ty */
class Affine(val a: Float, val b: Float, val c: Float, val d: Float, val tx: Float, val ty: Float) {
    /** This first, then [n]. */
    fun then(n: Affine) = Affine(n.a * a + n.c * b, n.b * a + n.d * b, n.a * c + n.c * d, n.b * c + n.d * d, n.a * tx + n.c * ty + n.tx, n.b * tx + n.d * ty + n.ty)
    fun m4() = floatArrayOf(a, b, 0f, 0f, c, d, 0f, 0f, 0f, 0f, 1f, 0f, tx, ty, 0f, 1f)
    companion object {
        val ID = Affine(1f, 0f, 0f, 1f, 0f, 0f)
        val FLIP_Y = Affine(1f, 0f, 0f, -1f, 0f, 1f)
        val FLIP_X = Affine(-1f, 0f, 0f, 1f, 1f, 0f)
        /** From a picture turned clockwise by [q] quarters back to the picture before turning. */
        fun unturn(q: Int): Affine = when (((q % 4) + 4) % 4) { 1 -> Affine(0f, -1f, 1f, 0f, 0f, 1f); 2 -> Affine(-1f, 0f, 0f, -1f, 1f, 1f); 3 -> Affine(0f, 1f, -1f, 0f, 1f, 0f); else -> ID }
    }
}

object Fit {
    /** Shape of a clip after turning and cropping. */
    fun ratio(c: Clip): Float {
        val odd = c.crop.quarter % 2 != 0
        val w = if (odd) c.media.h else c.media.w
        val h = if (odd) c.media.w else c.media.h
        return (w * (c.crop.r - c.crop.l)) / (h * (c.crop.b - c.crop.t)).coerceAtLeast(1e-3f)
    }
    /** Size at scale 1: as large as possible inside the frame. */
    fun size(c: Clip, w: Float, h: Float): Pair<Float, Float> { val r = ratio(c); return if (r > w / h) w to w / r else h * r to h }
    /** Scale that covers the whole frame. */
    fun cover(c: Clip, canvasRatio: Float): Float { val r = ratio(c); return max(r / canvasRatio, canvasRatio / r) }
}

/** Draws scenes. Used by the preview and the exporter with different sizes; lives on one graphics thread. */
class Renderer(private val lib: Library, fonts: FontBook, private val masks: (String) -> MaskFile?) {
    private val quad = Quad()
    val pool = FboPool()
    private val type = TypeSetter(fonts)
    private val programs = HashMap<String, Program>()
    private val broken = HashSet<String>()

    private class Lut(val key: Any, val tex: Tex)
    private val luts = ArrayDeque<Lut>()
    private val cubes = HashMap<String, Cube?>()
    private class Live(var tex: Tex, var stamp: Stamp)
    private val stills = object : LruCache<Any, Live>(40) { override fun entryRemoved(e: Boolean, k: Any, o: Live, n: Live?) { if (o !== n) o.tex.delete() } }
    private val moving = HashMap<String, Live>()
    private class MaskTex(var tex: Tex?, var frame: Int)
    private val maskTex = HashMap<String, MaskTex>()

    private fun head(oes: Boolean) = "#version 300 es\n" + (if (oes) "#extension GL_OES_EGL_image_external_essl3 : require\n" else "") +
        "precision highp float;\nprecision highp int;\nprecision highp sampler3D;\n#define SAMPLE texture\n" + (if (oes) "uniform samplerExternalOES uTex;\n" else "uniform sampler2D uTex;\n")

    private fun program(key: String, make: () -> Program): Program = programs.getOrPut(key, make)
    private fun layerProgram(oes: Boolean, blend: Boolean) = program("layer$oes$blend") { Program(VS_LAYER, head(oes) + (if (blend) "#define BLEND\n" else "") + lib.layerSource, "layer") }
    private fun simple(name: String, body: String) = program(name) { Program(VS, head(false) + "in vec2 uv;\nout vec4 o;\n$body", name) }

    // ---- the frame ----

    /** Returns a picture from [pool]; the caller gives it back. */
    fun draw(p: Project, s: Scene, w: Int, h: Int, quick: Boolean, frames: (ClipView) -> Frame?): Fbo {
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        var canvas = pool.get(w, h)
        val a = s.a
        val b = s.b
        if (a == null) backdrop(p, canvas, null, null)
        else if (b == null) main(p, s, a, canvas, quick, frames)
        else {
            val fa = pool.get(w, h); val fb = pool.get(w, h)
            main(p, s, a, fa, quick, frames); main(p, s, b, fb, quick, frames)
            transition(s.transition!!, s.mix, fa, fb, canvas)
            pool.give(fa); pool.give(fb)
        }
        for (l in s.layers) canvas = when (l) {
            is OverlayView -> clip(l.view, s, canvas, quick, frames)
            is TextView -> { text(l, canvas); canvas }
            is ShapeView -> { shape(l, s, canvas); canvas }
            is LookView -> look(canvas, l.layer.look, s, quick)
        }
        s.caption?.let { caption(p, it, s.tMs, canvas) }
        moving.keys.retainAll { id -> s.layers.any { (it as? TextView)?.layer?.id == id || (it as? ShapeView)?.layer?.id == id } || id == "caption" || run { moving[id]!!.tex.delete(); false } }
        return canvas
    }

    private fun main(p: Project, s: Scene, v: ClipView, dst: Fbo, quick: Boolean, frames: (ClipView) -> Frame?) {
        backdrop(p, dst, v, frames)
        clip(v, s, dst, quick, frames, base = true)
    }

    private fun backdrop(p: Project, dst: Fbo, v: ClipView?, frames: ((ClipView) -> Frame?)?) {
        val c = p.canvas.color
        dst.clear(Color.red(c) / 255f, Color.green(c) / 255f, Color.blue(c) / 255f, 1f)
        if (p.canvas.backdrop != Backdrop.BLUR || v == null) return
        val ratio = dst.w.toFloat() / dst.h
        if (abs(Fit.ratio(v.clip) / ratio - 1) < .01f && v.pose.scale >= 1f) return
        val f = frames!!(v) ?: return
        val small = pool.get(max(16, dst.w / 4) and -2, max(16, dst.h / 4) and -2)
        small.clear(0f, 0f, 0f, 1f)
        val (fw, fh) = Fit.size(v.clip, small.w.toFloat(), small.h.toFloat())
        val k = Fit.cover(v.clip, ratio) * 1.08f
        blendOff()
        layer(small, f, texMatrix(v.clip, f), fw * k, fh * k, Pose(.5f, .5f, 1f, 0f, 1f), v.clip, null, 1f)
        val soft = soften(small.tex, small.w, small.h, .35f + p.canvas.blur)
        dst.use(); blendOff()
        simple("dim", "uniform float k;void main(){vec3 c=texture(uTex,uv).rgb;o=vec4(c*k,1.);}").use().tex("uTex", 0, soft.tex).f("k", .82f)
        quad.draw()
        pool.give(small); pool.give(soft)
    }

    /** Draws a clip over [dst] and returns the picture that now holds the result. */
    private fun clip(v: ClipView, s: Scene, dst: Fbo, quick: Boolean, frames: (ClipView) -> Frame?, base: Boolean = false): Fbo {
        val f = frames(v) ?: return dst
        val c = v.clip
        val pose = v.pose
        if (pose.alpha <= .002f || pose.scale <= .001f) return dst
        val (fw, fh) = Fit.size(c, dst.w.toFloat(), dst.h.toFloat())
        val lut = lut(c.look, quick)
        val heavy = c.look.fx.isNotEmpty() || pose.blur > .02f
        var from = f
        var m = texMatrix(c, f)
        var held: Fbo? = null
        if (heavy) {
            // Effects need the finished picture as a flat image first.
            val k = min(1.5f, max(.4f, pose.scale)).let { it * min(1f, 2160f / max(fw * it, fh * it)) }
            var flat = pool.get(even(fw * k), even(fh * k))
            flat.clear()
            blendOff()
            layer(flat, f, m, flat.w.toFloat(), flat.h.toFloat(), Pose(.5f, .5f, 1f, 0f, 1f), c, lut, 1f, s, shaped = false)
            for (x in c.look.fx) flat = effect(flat, x, v.localMs / 1000, s)
            if (pose.blur > .02f) { val b = soften(flat.tex, flat.w, flat.h, pose.blur * .8f); pool.give(flat); flat = b }
            held = flat
            from = Frame(flat.tex, null, 0)
            m = Affine.ID.m4()
        }
        val w = fw * pose.scale; val h = fh * pose.scale
        if (c.frame.shadow > 0f) shadow(dst, w, h, pose, c)
        var out = dst
        if (c.smear && moves(c)) {
            // Average several moments of the movement, like a camera shutter would.
            val sum = pool.get(dst.w, dst.h); sum.clear()
            GLES30.glEnable(GLES30.GL_BLEND); GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
            for (i in 0 until SMEAR) {
                val q = Scene.view(c, (v.localMs + (i - SMEAR / 2) * 26.0 / SMEAR).coerceIn(0.0, c.lenMs.toDouble())).pose
                layer(sum, from, m, fw * q.scale, fh * q.scale, q.copy(alpha = q.alpha / SMEAR), c, if (heavy) null else lut, 1f, s, graded = !heavy)
            }
            blendOver(); dst.use(); simple("copy", COPY).use().tex("uTex", 0, sum.tex); quad.draw()
            pool.give(sum)
        } else if (c.blend != Blend.NORMAL && !base) {
            out = pool.get(dst.w, dst.h)
            copy(dst.tex, out)
            blendOver()
            layer(out, from, m, w, h, pose, c, if (heavy) null else lut, 1f, s, graded = !heavy, under = dst.tex)
            pool.give(dst)
        } else { blendOver(); layer(dst, from, m, w, h, pose, c, if (heavy) null else lut, 1f, s, graded = !heavy) }
        pool.give(held)
        return out
    }

    private fun moves(c: Clip) = c.keys.size > 1 || c.motion.enter != null || c.motion.exit != null || c.motion.loop != null
    private fun even(v: Float) = max(8, (v / 2).roundToInt() * 2)

    /** From a point on the layer (y up) to the point in the texture. */
    private fun texMatrix(c: Clip, f: Frame): FloatArray {
        val upright = toUpright(c)
        val raw = upright.then(Affine.unturn(f.turn / 90))
        if (f.st == null) return raw.m4()
        val gl = raw.then(Affine.FLIP_Y)
        val out = FloatArray(16)
        android.opengl.Matrix.multiplyMM(out, 0, f.st, 0, gl.m4(), 0)
        return out
    }

    private fun toUpright(c: Clip): Affine {
        val k = c.crop
        var m = Affine.FLIP_Y
        if (c.place.flipX) m = m.then(Affine.FLIP_X)
        if (c.place.flipY) m = m.then(Affine.FLIP_Y)
        if (k.tilt != 0f) {
            val r = Fit.ratio(c); val t = k.tilt * PI.toFloat() / 180
            val z = 1 / (cos(abs(t)) + sin(abs(t)) * max(r, 1 / r))
            val cs = cos(-t) * z; val sn = sin(-t) * z
            m = m.then(Affine(1f, 0f, 0f, 1f, -.5f, -.5f)).then(Affine(cs, sn * r, -sn / r, cs, .5f, .5f))
        }
        return m.then(Affine(k.r - k.l, 0f, 0f, k.b - k.t, k.l, k.t)).then(Affine.unturn(k.quarter))
    }

    private fun place(dst: Fbo, w: Float, h: Float, p: Pose): FloatArray {
        val t = -p.rot * PI.toFloat() / 180
        val hx = w / 2 * p.squashX; val hy = h / 2 * p.squashY
        val sx = 2f / dst.w; val sy = 2f / dst.h
        return floatArrayOf(cos(t) * hx * sx, sin(t) * hx * sy, 0f, -sin(t) * hy * sx, cos(t) * hy * sy, 0f, p.x * 2 - 1, 1 - p.y * 2, 1f)
    }

    private fun layer(dst: Fbo, f: Frame, m: FloatArray, w: Float, h: Float, pose: Pose, c: Clip?, lut: Tex?, alpha: Float, s: Scene? = null,
                      shaped: Boolean = true, graded: Boolean = true, under: Tex? = null) {
        dst.use()
        val p = layerProgram(f.st != null, under != null).use()
        val adj = if (graded && c != null) c.look.adjust else Adjust.NONE
        val key = if (graded) c?.chroma else null
        val mask = if (shaped) c?.mask else null
        p.m3("uPos", place(dst, w, h, pose)).tex("uTex", 0, f.tex).m4("uTexM", m).i("uHdr", if (graded) f.hdr else 0)
            .f("uSize", w, h).f("uTexel", 1f / w.coerceIn(200f, 1600f), 1f / h.coerceIn(200f, 1600f))
            .f("uSharp", adj.sharpen).f("uClarity", adj.clarity).f("uVig", adj.vignette).f("uGrain", max(0f, adj.grain)).f("uTime", ((s?.tMs ?: 0.0) / 1000 % 1000).toFloat())
            .f("uAlpha", pose.alpha * alpha).i("uLutOn", if (lut != null) 1 else 0)
        // A sampler must always point at the right kind of texture, even when it is unused.
        p.tex("uLut", 1, lut ?: neutral)
        if (key != null) p.f("uKey", Color.red(key.color) / 255f, Color.green(key.color) / 255f, Color.blue(key.color) / 255f, 1f).f("uKeyP", key.reach, key.soft, key.spill) else p.f("uKey", 0f, 0f, 0f, 0f)
        val cut = if (graded && c?.cutout != null && s != null) maskFor(c, s) else null
        p.i("uCutOn", if (cut != null) 1 else 0).tex("uCut", 2, cut ?: white)
        if (cut != null) p.m4("uCutM", toUpright(c!!).m4())
        p.i("uMask", if (mask == null) 0 else mask.shape.ordinal + 1)
        if (mask != null) p.f("uMaskA", mask.x, mask.y, mask.w, mask.h).f("uMaskB", mask.rot * PI.toFloat() / 180, mask.feather, mask.round, if (mask.invert) 1f else 0f)
        val fr = if (shaped) c?.frame else null
        p.f("uFrame", fr?.round ?: 0f, fr?.border ?: 0f, 0f)
        if (fr != null) p.f("uBorder", Color.red(fr.borderColor) / 255f, Color.green(fr.borderColor) / 255f, Color.blue(fr.borderColor) / 255f, 1f)
        if (under != null) p.i("uBlend", c!!.blend.ordinal).tex("uDst", 3, under).f("uCanvas", dst.w.toFloat(), dst.h.toFloat())
        quad.draw()
    }

    private val neutral by lazy { Tex.cube(ByteArray(32) { i -> val k = i / 4; when (i % 4) { 0 -> if (k and 1 != 0) -1 else 0; 1 -> if (k and 2 != 0) -1 else 0; 2 -> if (k and 4 != 0) -1 else 0; else -> -1 } }, 2) }
    private val white by lazy { Tex.grey(ByteBuffer.allocateDirect(1).apply { put(-1); position(0) }, 1, 1, null) }

    private fun shadow(dst: Fbo, w: Float, h: Float, pose: Pose, c: Clip) {
        val s = min(w, h); val soft = s * .14f; val pad = 1 + 2 * soft / s
        dst.use(); blendOver()
        program("shadow") { Program(VS_LAYER, head(false) + "in vec2 uv;out vec4 o;uniform vec2 sz;uniform float r,f,k;float box(vec2 p,vec2 b,float r){vec2 q=abs(p)-b+r;return length(max(q,0.))+min(max(q.x,q.y),0.)-r;}\nvoid main(){vec2 p=(uv-.5)*(sz+2.*f);float d=box(p,sz*.5-f*.3,r+f*.3);float a=smoothstep(f*.9,-f*.6,d);o=vec4(0.,0.,0.,a*k);}", "shadow") }.use()
            .m3("uPos", place(dst, w + 2 * soft, h + 2 * soft, pose.copy(y = pose.y + s * .03f / dst.h))).f("sz", w, h).f("r", c.frame.round * .5f * s).f("f", soft).f("k", c.frame.shadow * pose.alpha * .85f)
        quad.draw()
        if (pad < 0) return
    }

    // ---- colour ----

    private fun lut(l: Look, quick: Boolean): Tex? {
        val file = l.filter?.takeIf { it.startsWith("lut:") }?.substring(4)
        val a = l.adjust.copy(sharpen = 0f, clarity = 0f, vignette = 0f, grain = 0f)
        if (l.filter == null && a == Adjust.NONE) return null
        val n = if (quick) 17 else Grade.SIZE
        val key = listOf(l.filter, l.filterMix, a, n)
        luts.find { it.key == key }?.let { luts.remove(it); luts.addFirst(it); return it.tex }
        val cube = file?.let { cubes.getOrPut(it) { runCatching { Cube.parse(File(it).readText()) }.getOrNull() } }
        val bytes = Grade.bake(Look(l.filter, l.filterMix, a), cube, n) ?: return null
        val t = Tex.cube(bytes, n)
        luts.addFirst(Lut(key, t))
        while (luts.size > 10) luts.removeLast().tex.delete()
        return t
    }

    /** Applies a look to the whole picture so far. */
    private fun look(src: Fbo, l: Look, s: Scene, quick: Boolean): Fbo {
        var cur = src
        val a = l.adjust
        val lut = lut(l, quick)
        if (lut != null || a.sharpen != 0f || a.clarity != 0f || a.vignette != 0f || a.grain != 0f) {
            val out = pool.get(src.w, src.h)
            blendOff()
            layer(out, Frame(cur.tex, null, 0), Affine.ID.m4(), src.w.toFloat(), src.h.toFloat(), FULL, CARRIER.copy(look = l), lut, 1f, s)
            pool.give(cur); cur = out
        }
        for (x in l.fx) cur = effect(cur, x, s.tMs / 1000, s)
        return cur
    }

    /** Runs one effect. Takes over [src] and returns the new picture. */
    fun effect(src: Fbo, x: Fx, time: Double, s: Scene?): Fbo {
        val d = lib.fx(x.id) ?: return src
        val amount = x.amount * if (x.onBeat) (s?.beat ?: 1f) else 1f
        if (amount <= .003f || x.id in broken) return src
        val p = try { program("fx:${x.id}") { Program(VS, lib.fxHead + d.source + "\nvoid main(){o=fx(uv);}", x.id) } } catch (e: IllegalStateException) { Log.e(TAG, "effect ${x.id}", e); broken += x.id; return src }
        val soft = if (d.soft) soften(src.tex, src.w, src.h, .22f + .5f * x.size) else null
        val out = pool.get(src.w, src.h)
        out.use(); blendOff()
        p.use().tex("uTex", 0, src.tex).tex("uSoft", 1, soft?.tex ?: src.tex).f("uRes", src.w.toFloat(), src.h.toFloat())
            .f("uTime", (time % 600).toFloat()).f("uAmt", amount.coerceIn(0f, 1f)).f("uSpeed", x.speed).f("uSize", x.size).f("uBeat", s?.beat ?: 0f)
        quad.draw()
        pool.give(soft); pool.give(src)
        return out
    }

    fun transition(t: Transition, mix: Float, a: Fbo, b: Fbo, dst: Fbo) {
        val d = (if ("tr:${t.id}" in broken) null else lib.transition(t.id)) ?: lib.transition("Fade")!!
        val p = try { program("tr:${d.shader}") { Program(VS, TR_HEAD + lib.transitionSource.getValue(d.shader) + "\nvoid main(){o=transition(uv);}", d.shader) } }
        catch (e: IllegalStateException) { Log.e(TAG, "transition ${d.id}", e); broken += "tr:${d.id}"; if (d.id != "Fade") transition(Transition("Fade"), mix, a, b, dst); return }
        dst.use(); blendOff()
        p.use().tex("uA", 0, a.tex).tex("uB", 1, b.tex).f("progress", mix).f("ratio", dst.w.toFloat() / dst.h)
        for ((n, type, v) in d.params) p.param(n, type, v)
        quad.draw()
    }

    /** A blurred copy. [amount] 0..1 looks the same at every resolution. */
    fun soften(t: Tex, w: Int, h: Int, amount: Float): Fbo {
        val radius = max(1.2f, amount * .05f * max(w, h))
        val steps = floor(ln(radius / 1.6f) / ln(2f)).toInt().coerceIn(1, 6)
        val spread = (radius / (1.6f * 2f.pow(steps))).coerceIn(.6f, 2f)
        val down = simple("down", "uniform vec2 h;void main(){vec4 s=texture(uTex,uv)*4.;s+=texture(uTex,uv-h);s+=texture(uTex,uv+h);s+=texture(uTex,uv+vec2(h.x,-h.y));s+=texture(uTex,uv+vec2(-h.x,h.y));o=s/8.;}")
        val up = simple("up", "uniform vec2 h;void main(){vec4 s=texture(uTex,uv+vec2(-h.x*2.,0.));s+=texture(uTex,uv+vec2(-h.x,h.y))*2.;s+=texture(uTex,uv+vec2(0.,h.y*2.));s+=texture(uTex,uv+h)*2.;s+=texture(uTex,uv+vec2(h.x*2.,0.));s+=texture(uTex,uv+vec2(h.x,-h.y))*2.;s+=texture(uTex,uv+vec2(0.,-h.y*2.));s+=texture(uTex,uv-h)*2.;o=s/12.;}")
        blendOff()
        val chain = ArrayList<Fbo>()
        var cur = t; var cw = w; var ch = h
        for (i in 0 until steps) {
            val n = pool.get(max(4, cw / 2), max(4, ch / 2))
            n.use(); down.use().tex("uTex", 0, cur).f("h", .5f * spread / n.w, .5f * spread / n.h); quad.draw()
            chain += n; cur = n.tex; cw = n.w; ch = n.h
        }
        for (i in steps - 2 downTo 0) {
            val n = pool.get(chain[i].w, chain[i].h)
            n.use(); up.use().tex("uTex", 0, cur).f("h", .5f * spread / cw, .5f * spread / ch); quad.draw()
            pool.give(chain[i]); chain[i] = n
            cur = n.tex; cw = n.w; ch = n.h
        }
        // Half size is plenty for something blurred.
        for (i in 1 until chain.size) pool.give(chain[i])
        return chain[0]
    }

    // ---- type ----

    private fun text(v: TextView, dst: Fbo) {
        val l = v.layer
        val short = min(dst.w, dst.h).toFloat()
        val units = Motions.units(l.motion, v.localMs, l.lenMs)
        val sharp = sharpness(max(l.place.scale, l.keys.maxOfOrNull { it.scale } ?: 0f))
        val live = if (units != null) live(l.id) { old -> type.text(l.text, l.style, short, dst.w * WRAP, sharp, units, old) }
        else still(listOf(l.text, l.style, short, sharp)) { type.text(l.text, l.style, short, dst.w * WRAP, sharp) }
        stamp(dst, live, v.pose)
    }

    private fun shape(v: ShapeView, s: Scene, dst: Fbo) {
        val l = v.layer
        val short = min(dst.w, dst.h).toFloat()
        val grown = if (l.drawOn) { val q = (v.localMs / min(600.0, l.lenMs * .5)).toFloat().coerceIn(0f, 1f); 1 - (1 - q).pow(3) } else 1f
        val sharp = sharpness(max(l.place.scale, l.keys.maxOfOrNull { it.scale } ?: 0f))
        val changing = grown < 1f || l.kind in setOf(ShapeKind.PROGRESS, ShapeKind.TIMER, ShapeKind.COUNTDOWN)
        val make = { type.shape(l.kind, l.color, l.thick, short, sharp, grown, (s.tMs / s.totalMs.coerceAtLeast(1)).toFloat(), v.localMs.toLong(), (l.lenMs - v.localMs).toLong()) }
        stamp(dst, if (changing) live(l.id) { make() } else still(listOf(l.kind, l.color, l.thick, short, sharp)) { make() }, v.pose)
    }

    private fun caption(p: Project, c: Caption, t: Double, dst: Fbo) {
        val st = p.captionStyle
        val short = min(dst.w, dst.h).toFloat()
        val now = c.words.indexOfLast { it.startMs <= t }
        val one = st.focus == WordFocus.ONE_BY_ONE && now >= 0
        val shown = if (one) c.copy(words = listOf(c.words[now])) else c
        val at = if (one) 0 else now
        val age = (t - if (one) c.words[now].startMs else c.atMs).toFloat()
        val q = (age / 150f).coerceIn(0f, 1f)
        val pop = if (st.pop) .78f + .22f * (1 + 2.7f * (q - 1).pow(3) + 1.7f * (q - 1).pow(2)) else 1f
        val key = listOf(shown, st, short, if (st.focus == WordFocus.NONE) 0 else at)
        val live = still(key) { type.text(shown.text, st.text, short, dst.w * WRAP, 1f, cap = st, words = shown, now = at) }
        stamp(dst, live, Pose(.5f, st.y, pop, 0f, if (st.pop) (q * 3).coerceAtMost(1f) else 1f))
    }

    private fun sharpness(scale: Float): Float = 1.35f.pow((ln(scale.coerceIn(.3f, 4f)) / ln(1.35f)).roundToInt())

    private fun still(key: Any, make: () -> Stamp): Live = stills.get(key) ?: make().let { s -> Live(Tex.of(s.bitmap), s).also { stills.put(key, it) } }
    private fun live(id: String, make: (android.graphics.Bitmap?) -> Stamp): Live {
        val old = moving[id]
        val s = make(old?.stamp?.bitmap)
        if (old == null) return Live(Tex.of(s.bitmap), s).also { moving[id] = it }
        old.tex = Tex.replace(old.tex, s.bitmap); old.stamp = s
        return old
    }

    private fun stamp(dst: Fbo, l: Live, pose: Pose) {
        if (pose.alpha <= .002f) return
        var f = Frame(l.tex, null, 0)
        var m = Affine.FLIP_Y.m4()
        var held: Fbo? = null
        if (pose.blur > .02f) { held = soften(l.tex, l.tex.w, l.tex.h, pose.blur * .5f); f = Frame(held.tex, null, 0) }
        blendOver()
        layer(dst, f, m, l.stamp.w * pose.scale, l.stamp.h * pose.scale, pose, null, null, 1f)
        pool.give(held)
    }

    // ---- helpers ----

    private fun maskFor(c: Clip, s: Scene): Tex? {
        val file = masks(c.cutout!!) ?: return null
        val v = s.clips.find { it.clip.id == c.id } ?: return null
        val i = file.indexAt(v.srcMs)
        val m = maskTex.getOrPut(c.cutout!!) { MaskTex(null, -1) }
        if (m.frame != i) { m.tex = Tex.grey(file.read(i) ?: return m.tex, MaskFile.SIZE, MaskFile.SIZE, m.tex); m.frame = i }
        return m.tex
    }

    fun copy(t: Tex, dst: Fbo) { dst.use(); blendOff(); simple("copy", COPY).use().tex("uTex", 0, t); quad.draw() }

    /** Resizes to cover [dst], keeping the middle. */
    fun fillWith(src: Fbo, dst: Fbo) {
        val r = src.w.toFloat() / src.h * dst.h / dst.w
        dst.use(); blendOff()
        simple("fill", "uniform vec2 k;void main(){o=texture(uTex,(uv-.5)*k+.5);}").use().tex("uTex", 0, src.tex).f("k", if (r > 1) 1 / r else 1f, if (r > 1) 1f else r)
        quad.draw()
    }

    /** Draws onto whatever surface is current. */
    fun show(t: Tex, w: Int, h: Int) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0); GLES30.glViewport(0, 0, w, h); blendOff()
        simple("show", "void main(){o=vec4(texture(uTex,uv).rgb,1.);}").use().tex("uTex", 0, t); quad.draw()
    }

    /** A plain, upright copy of a source frame, for thumbnails and the person finder. */
    fun plain(f: Frame, dst: Fbo) {
        blendOff()
        val raw = Affine.FLIP_Y.then(Affine.unturn(f.turn / 90))
        val m = if (f.st == null) raw.m4() else FloatArray(16).also { android.opengl.Matrix.multiplyMM(it, 0, f.st, 0, raw.then(Affine.FLIP_Y).m4(), 0) }
        layer(dst, f, m, dst.w.toFloat(), dst.h.toFloat(), FULL, CARRIER, null, 1f)
    }

    private fun blendOff() = GLES30.glDisable(GLES30.GL_BLEND)
    private fun blendOver() { GLES30.glEnable(GLES30.GL_BLEND); GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA) }

    fun release() {
        programs.values.forEach { it.delete() }; programs.clear()
        luts.forEach { it.tex.delete() }; luts.clear()
        stills.evictAll(); moving.values.forEach { it.tex.delete() }; moving.clear()
        maskTex.values.forEach { it.tex?.delete() }; maskTex.clear()
        pool.clear()
    }

    companion object {
        const val TAG = "PocketEditor"
        /** Text wraps at this share of the frame's width. */
        const val WRAP = .88f
        private const val SMEAR = 8
        private val FULL = Pose(.5f, .5f, 1f, 0f, 1f)
        private val CARRIER = Clip("", Media("", dev.clintdoes.pocketeditor.core.MediaKind.PHOTO, 1, 1, 1), 0, 1)
        private const val VS = "#version 300 es\nin vec2 p;out vec2 uv;void main(){uv=p*.5+.5;gl_Position=vec4(p,0.,1.);}"
        private const val VS_LAYER = "#version 300 es\nin vec2 p;out vec2 uv;uniform mat3 uPos;void main(){uv=p*.5+.5;gl_Position=vec4((uPos*vec3(p,1.)).xy,0.,1.);}"
        private const val COPY = "void main(){o=texture(uTex,uv);}"
        private const val TR_HEAD = "#version 300 es\nprecision highp float;\nprecision highp int;\nin vec2 uv;\nout vec4 o;\nuniform sampler2D uA,uB;\nuniform float progress,ratio;\nvec4 getFromColor(vec2 p){return texture(uA,p);}\nvec4 getToColor(vec2 p){return texture(uB,p);}\n"
    }
}
