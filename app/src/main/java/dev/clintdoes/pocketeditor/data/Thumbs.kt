package dev.clintdoes.pocketeditor.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import dev.clintdoes.pocketeditor.core.Media
import dev.clintdoes.pocketeditor.core.MediaKind
import dev.clintdoes.pocketeditor.engine.PhotoSource
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Small pictures for the timeline. The ones asked for last are made first, because those are on screen now. */
class Thumbs(private val ctx: Context) {
    private val memory = object : LruCache<String, Bitmap>(28 * 1024) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount / 1024 }
    private val dir = File(ctx.cacheDir, "thumbs").apply { mkdirs() }
    /** What is being made, and until when to leave alone what could not be made. */
    private val asked = HashMap<String, Long>()
    private val known = HashMap<String, java.util.TreeSet<Long>>()
    private class Task(val key: String, val run: () -> Unit) : Runnable { override fun run() = this.run.invoke() }
    private val queue = object : LinkedBlockingDeque<Runnable>() { override fun offer(e: Runnable) = super.offerFirst(e) }
    private val work = ThreadPoolExecutor(2, 2, 4, TimeUnit.SECONDS, queue) { r -> Thread(r, "thumbs").apply { priority = Thread.MIN_PRIORITY + 1 } }.apply { allowCoreThreadTimeOut(true) }
    private val readers = ThreadLocal<Pair<String, MediaMetadataRetriever>?>()

    /** Read this while drawing to be redrawn when new pictures arrive. */
    var version by mutableIntStateOf(0); private set

    private fun folder(uri: String) = File(dir, MessageDigest.getInstance("SHA-1").digest(uri.toByteArray()).take(8).joinToString("") { "%02x".format(it) })

    /** The picture at [ms], or the closest one there is while it is being made. [step] is how coarse the caller's zoom is. */
    fun get(m: Media, ms: Long, step: Long): Bitmap? {
        val at = if (m.kind == MediaKind.PHOTO) 0 else (ms / step * step).coerceIn(0, (m.durMs - 1).coerceAtLeast(0))
        val key = "${m.uri}#$at"
        memory.get(key)?.let { return it }
        if (wanted(key)) work.execute(Task(key) {
            val b = runCatching { load(m, at) }.getOrNull()
            if (b != null) { memory.put(key, b); synchronized(known) { known.getOrPut(m.uri) { java.util.TreeSet() }.add(at) } }
            // Decoders are sometimes all taken. That passes.
            synchronized(asked) { if (b != null) asked.remove(key) else asked[key] = SystemClock.uptimeMillis() + 6000 }
            if (b != null) version++ else readers.get()?.let { runCatching { it.second.release() }; readers.remove() }
        })
        // Something close by is better than a blank while zooming.
        val near = synchronized(known) { known[m.uri]?.let { t -> listOfNotNull(t.floor(at), t.ceiling(at)).minByOrNull { kotlin.math.abs(it - at) } } }
        return near?.let { memory.get("${m.uri}#$it") }
    }

    private fun wanted(key: String) = synchronized(asked) { ((asked[key] ?: 0L) < SystemClock.uptimeMillis()).also { if (it) asked[key] = Long.MAX_VALUE } }

    private fun load(m: Media, at: Long): Bitmap? {
        val f = File(folder(m.uri), "$at.jpg")
        if (f.exists()) BitmapFactory.decodeFile(f.path)?.let { return it }
        val b = if (m.kind == MediaKind.PHOTO) PhotoSource.decode(ctx, m.uri, 240) else {
            var r = readers.get()
            if (r?.first != m.uri) { r?.second?.release(); r = m.uri to MediaMetadataRetriever().apply { setDataSource(ctx, Uri.parse(m.uri)) }; readers.set(r) }
            r!!.second.getScaledFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 168, 168)
        } ?: return null
        f.parentFile!!.mkdirs()
        runCatching { f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 74, it) } }
        return b
    }

    fun clear() { dir.deleteRecursively(); dir.mkdirs(); memory.evictAll(); synchronized(asked) { asked.clear() }; synchronized(known) { known.clear() } }
}
