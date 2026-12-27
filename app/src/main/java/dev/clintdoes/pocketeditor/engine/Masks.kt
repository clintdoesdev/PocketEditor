package dev.clintdoes.pocketeditor.engine

import android.content.Context
import android.util.Log
import dev.clintdoes.pocketeditor.core.PersonFinder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.zip.Deflater
import java.util.zip.Inflater

/** Where the person is in each moment of a clip: small grey pictures, squeezed into one file. */
class MaskFile(file: File) {
    private val f = RandomAccessFile(file, "r")
    private val start: Long
    private val step: Int
    private val at: IntArray
    private val plain = ByteArray(SIZE * SIZE)
    private val buf = ByteBuffer.allocateDirect(SIZE * SIZE)
    init {
        require(f.readInt() == MAGIC) { "not a mask file" }
        start = f.readLong(); step = f.readInt()
        val n = f.readInt()
        f.seek(f.length() - (n + 1) * 4L)
        at = IntArray(n + 1) { f.readInt() }
    }
    fun indexAt(srcMs: Double): Int = ((srcMs - start) / step + .5).toInt().coerceIn(0, at.size - 2)
    fun read(i: Int): ByteBuffer? = synchronized(this) {
        val z = ByteArray(at[i + 1] - at[i])
        f.seek(at[i].toLong()); f.readFully(z)
        val x = Inflater(); x.setInput(z)
        val ok = runCatching { x.inflate(plain) == plain.size }.getOrDefault(false); x.end()
        if (!ok) return null
        buf.clear(); buf.put(plain); buf.flip(); buf
    }
    companion object { const val SIZE = PersonFinder.SIZE; const val MAGIC = 0x504D534B }
}

class MaskStore(private val ctx: Context) {
    private val open = HashMap<String, MaskFile?>()
    fun open(path: String): MaskFile? = synchronized(open) { open.getOrPut(path) { runCatching { MaskFile(File(path)) }.getOrNull() } }

    /** Finds the person in every moment between [inMs] and [outMs] and saves the result to [to]. */
    fun make(lib: Library, fonts: FontBook, uri: String, photo: Boolean, inMs: Long, outMs: Long, to: File, go: (Float) -> Boolean) {
        val step = 40
        val n = if (photo) 1 else (((outMs - inMs) / step) + 1).toInt()
        val model = ctx.assets.open("models/person.onnx").use { it.readBytes() }
        val tmp = File(to.path + ".part")
        var egl: Egl? = null; var r: Renderer? = null; var s: Source? = null
        try {
            PersonFinder(model, 4).use { net ->
                egl = Egl(); val q = Renderer(lib, fonts) { null }.also { r = it }
                val src = (if (photo) PhotoSource(ctx, uri) {} else VideoSource(ctx, uri) {}).also { s = it }
                val img = q.pool.get(MaskFile.SIZE, MaskFile.SIZE)
                val index = IntArray(n + 1)
                var prev: ByteArray? = null
                DataOutputStream(tmp.outputStream().buffered()).use { out ->
                    out.writeInt(MaskFile.MAGIC); out.writeLong(inMs); out.writeInt(step); out.writeInt(n)
                    var at = 20
                    val z = Deflater(Deflater.BEST_SPEED); val chunk = ByteArray(16_384)
                    for (i in 0 until n) {
                        src.advance((inMs + i * step) * 1000L, 20_000, interim = false)
                        src.problem?.let { throw java.io.IOException(it) }
                        src.frame?.let { q.plain(it, img) }
                        val bmp = img.bitmap(); val px = IntArray(MaskFile.SIZE * MaskFile.SIZE); bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                        val m = net.mask(px)
                        // Lean a little on the last mask so edges do not shimmer.
                        prev?.let { p -> for (k in m.indices) { val a = m[k].toInt() and 255; val b = p[k].toInt() and 255; m[k] = ((a * 3 + b) / 4).toByte() } }
                        prev = m
                        index[i] = at
                        z.reset(); z.setInput(m); z.finish()
                        val bytes = ByteArrayOutputStream(); while (!z.finished()) { val k = z.deflate(chunk); bytes.write(chunk, 0, k) }
                        out.write(bytes.toByteArray()); at += bytes.size()
                        if (!go((i + 1f) / n)) throw Cancelled()
                    }
                    z.end(); index[n] = at
                    index.forEach { out.writeInt(it) }
                }
            }
            tmp.renameTo(to)
            synchronized(open) { open.remove(to.path) }
        } catch (e: Throwable) { tmp.delete(); if (e !is Cancelled) Log.w(Renderer.TAG, "cutout", e); throw e }
        finally { runCatching { s?.release(); s?.gone(2000) }; runCatching { r?.release() }; runCatching { egl?.release() } }
    }
}
