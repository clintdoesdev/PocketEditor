package dev.clintdoes.pocketeditor.engine

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLUtils
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One OpenGL ES 3 context. Everything that draws lives on the thread that made it. */
class Egl {
    val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    val context: EGLContext
    private val idle: EGLSurface

    init {
        val v = IntArray(2)
        check(EGL14.eglInitialize(display, v, 0, v, 1)) { "Graphics could not start" }
        val attrs = intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE)
        val out = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        EGL14.eglChooseConfig(display, attrs, 0, out, 0, 1, n, 0)
        config = checkNotNull(out[0]) { "This phone's graphics chip is not supported" }
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "Graphics could not start" }
        idle = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        current(null)
    }

    fun window(s: Surface): EGLSurface? =
        EGL14.eglCreateWindowSurface(display, config, s, intArrayOf(EGL14.EGL_NONE), 0).takeIf { it != EGL14.EGL_NO_SURFACE }

    fun current(s: EGLSurface?) { EGL14.eglMakeCurrent(display, s ?: idle, s ?: idle, context) }
    fun swap(s: EGLSurface): Boolean = EGL14.eglSwapBuffers(display, s)
    fun stamp(s: EGLSurface, ns: Long) { EGLExt.eglPresentationTimeANDROID(display, s, ns) }
    fun drop(s: EGLSurface) { current(null); EGL14.eglDestroySurface(display, s) }
    fun size(s: EGLSurface): Pair<Int, Int> {
        val v = IntArray(2)
        EGL14.eglQuerySurface(display, s, EGL14.EGL_WIDTH, v, 0); EGL14.eglQuerySurface(display, s, EGL14.EGL_HEIGHT, v, 1)
        return v[0] to v[1]
    }

    fun release() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, idle)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
    }
}

class Tex(val id: Int, val w: Int, val h: Int, val target: Int = GLES30.GL_TEXTURE_2D) {
    fun bind(unit: Int) { GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit); GLES30.glBindTexture(target, id) }
    fun delete() = GLES30.glDeleteTextures(1, intArrayOf(id), 0)

    companion object {
        private fun make(target: Int, linear: Boolean = true): Int {
            val t = IntArray(1)
            GLES30.glGenTextures(1, t, 0)
            GLES30.glBindTexture(target, t[0])
            val f = if (linear) GLES30.GL_LINEAR else GLES30.GL_NEAREST
            GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MIN_FILTER, f)
            GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_MAG_FILTER, f)
            GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(target, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            return t[0]
        }

        fun video() = Tex(make(GLES11Ext.GL_TEXTURE_EXTERNAL_OES), 0, 0, GLES11Ext.GL_TEXTURE_EXTERNAL_OES)

        fun blank(w: Int, h: Int): Tex {
            val t = make(GLES30.GL_TEXTURE_2D)
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
            return Tex(t, w, h)
        }

        /** Uploads a picture. Mipmaps keep big photos smooth when they are shown small. */
        fun of(b: Bitmap, mip: Boolean = false): Tex {
            val t = make(GLES30.GL_TEXTURE_2D)
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, b, 0)
            if (mip) { GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D); GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR) }
            return Tex(t, b.width, b.height)
        }

        fun replace(t: Tex, b: Bitmap): Tex {
            if (t.w != b.width || t.h != b.height) { t.delete(); return of(b) }
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t.id)
            GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, b)
            return t
        }

        fun cube(rgba: ByteArray, n: Int): Tex {
            val t = make(GLES30.GL_TEXTURE_3D)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA8, n, n, n, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(rgba))
            return Tex(t, n, n, GLES30.GL_TEXTURE_3D)
        }

        fun grey(bytes: ByteBuffer, w: Int, h: Int, into: Tex?): Tex {
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
            val t = into ?: Tex(make(GLES30.GL_TEXTURE_2D), w, h).also { GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, w, h, 0, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, null) }
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t.id)
            GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, w, h, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, bytes)
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
            return t
        }
    }
}

/** A picture that can be drawn into. */
class Fbo(val w: Int, val h: Int) {
    val tex = Tex.blank(w, h)
    val id: Int = IntArray(1).also { GLES30.glGenFramebuffers(1, it, 0) }[0]
    init {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, id)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex.id, 0)
    }
    fun use() { GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, id); GLES30.glViewport(0, 0, w, h) }
    fun clear(r: Float = 0f, g: Float = 0f, b: Float = 0f, a: Float = 0f) { use(); GLES30.glClearColor(r, g, b, a); GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT) }

    /** Reads the picture back, top row first. */
    fun bitmap(): Bitmap {
        use()
        val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        val px = IntArray(w * h)
        buf.asIntBuffer().get(px)
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val p = px[(h - 1 - y) * w + x]
            out[y * w + x] = (p and 0xFF00FF00.toInt()) or (p shl 16 and 0xFF0000) or (p shr 16 and 255)
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }
    fun delete() { GLES30.glDeleteFramebuffers(1, intArrayOf(id), 0); tex.delete() }
}

/** Hands out drawing surfaces and takes them back, so nothing is allocated while playing. */
class FboPool {
    private val free = ArrayList<Fbo>()
    private val out = HashSet<Fbo>()
    fun get(w: Int, h: Int): Fbo {
        val f = free.firstOrNull { it.w == w && it.h == h }?.also { free.remove(it) } ?: Fbo(w, h)
        out += f
        return f
    }
    fun give(f: Fbo?) { if (f != null && out.remove(f)) { free += f; while (free.size > 14) free.removeAt(0).delete() } }
    fun clear() { free.forEach { it.delete() }; out.forEach { it.delete() }; free.clear(); out.clear() }
}

class Program(vs: String, fs: String, private val name: String) {
    private val id: Int
    private val at = HashMap<String, Int>()

    init {
        id = GLES30.glCreateProgram()
        val a = compile(GLES30.GL_VERTEX_SHADER, vs)
        val b = compile(GLES30.GL_FRAGMENT_SHADER, fs)
        GLES30.glAttachShader(id, a); GLES30.glAttachShader(id, b)
        GLES30.glBindAttribLocation(id, 0, "p")
        GLES30.glLinkProgram(id)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(id, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw IllegalStateException("Shader $name did not link: ${GLES30.glGetProgramInfoLog(id)}")
        GLES30.glDeleteShader(a); GLES30.glDeleteShader(b)
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) throw IllegalStateException("Shader $name did not compile: ${GLES30.glGetShaderInfoLog(s)}")
        return s
    }

    private fun loc(n: String) = at.getOrPut(n) { GLES30.glGetUniformLocation(id, n) }
    fun use(): Program { GLES30.glUseProgram(id); return this }
    fun f(n: String, v: Float): Program { GLES30.glUniform1f(loc(n), v); return this }
    fun f(n: String, a: Float, b: Float): Program { GLES30.glUniform2f(loc(n), a, b); return this }
    fun f(n: String, a: Float, b: Float, c: Float): Program { GLES30.glUniform3f(loc(n), a, b, c); return this }
    fun f(n: String, a: Float, b: Float, c: Float, d: Float): Program { GLES30.glUniform4f(loc(n), a, b, c, d); return this }
    fun i(n: String, v: Int): Program { GLES30.glUniform1i(loc(n), v); return this }
    fun m4(n: String, m: FloatArray): Program { GLES30.glUniformMatrix4fv(loc(n), 1, false, m, 0); return this }
    fun m3(n: String, m: FloatArray): Program { GLES30.glUniformMatrix3fv(loc(n), 1, false, m, 0); return this }
    fun tex(n: String, unit: Int, t: Tex): Program { t.bind(unit); GLES30.glUniform1i(loc(n), unit); return this }

    /** Sets a transition parameter from its type and default values. */
    fun param(n: String, type: String, v: List<Float>): Program {
        val l = loc(n)
        when (type) {
            "float" -> GLES30.glUniform1f(l, v[0])
            "int", "bool" -> GLES30.glUniform1i(l, v[0].toInt())
            "vec2" -> GLES30.glUniform2f(l, v[0], v[1])
            "vec3" -> GLES30.glUniform3f(l, v[0], v[1], v[2])
            "vec4" -> GLES30.glUniform4f(l, v[0], v[1], v[2], v[3])
            "ivec2" -> GLES30.glUniform2i(l, v[0].toInt(), v[1].toInt())
        }
        return this
    }
    fun delete() = GLES30.glDeleteProgram(id)
}

/** The one shape everything is drawn with. */
class Quad {
    private val buf = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }
    fun draw() {
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, buf)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }
}
