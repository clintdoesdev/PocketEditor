package dev.clintdoes.pocketeditor.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import dev.clintdoes.pocketeditor.core.Media
import dev.clintdoes.pocketeditor.core.MediaKind
import dev.clintdoes.pocketeditor.core.Overlay
import dev.clintdoes.pocketeditor.core.Project
import dev.clintdoes.pocketeditor.core.newId
import dev.clintdoes.pocketeditor.engine.Renderer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** A project as the home screen needs it, without opening the whole thing. */
@Serializable data class Card(val id: String, val name: String, val edited: Long, val totalMs: Long, val ratio: Float, val clips: Int)

/** Projects live in the app's private folder, one directory each. The original videos stay where they are. */
class ProjectStore(private val ctx: Context) {
    private val root = File(ctx.filesDir, "projects").apply { mkdirs() }
    val cards = MutableStateFlow(scan())
    /** Goes up when a cover picture is saved. */
    val covers = MutableStateFlow(0)

    private fun dir(id: String) = File(root, id)
    fun cover(id: String) = File(dir(id), "cover.jpg")
    /** For files the app makes for a project: stills, reversed copies, recordings. */
    fun media(id: String) = File(dir(id), "media").apply { mkdirs() }

    private fun scan(): List<Card> = root.listFiles().orEmpty().mapNotNull { d ->
        runCatching { Json.decodeFromString(Card.serializer(), File(d, "card.json").readText()) }.getOrNull()
    }.sortedByDescending { it.edited }

    /** Written to a new file first, so a crash or a flat battery can never leave half a project behind. */
    @Synchronized fun save(p: Project) {
        val d = dir(p.id).apply { mkdirs() }
        fun put(name: String, text: String) { val t = File(d, "$name.new"); t.writeText(text); val f = File(d, name); if (f.exists() && name == "project.json") f.copyTo(File(d, "project.bak"), true); t.renameTo(f) }
        put("project.json", p.toJson())
        put("card.json", Json.encodeToString(Card.serializer(), Card(p.id, p.name, p.edited, p.totalMs, p.canvas.ratio, p.main.size)))
        cards.value = scan()
    }

    fun load(id: String): Project? {
        val d = dir(id)
        for (n in listOf("project.json", "project.bak")) runCatching { return Project.fromJson(File(d, n).readText()) }.onFailure { Log.w(Renderer.TAG, "project $n", it) }
        return null
    }

    fun saveCover(id: String, b: Bitmap) { runCatching { dir(id).mkdirs(); cover(id).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 84, it) }; covers.value++ } }
    fun delete(id: String) { dir(id).deleteRecursively(); cards.value = scan() }
    fun rename(id: String, name: String) { load(id)?.let { save(it.copy(name = name)) } }

    fun duplicate(id: String): String? {
        val p = load(id) ?: return null
        val n = newId()
        dir(id).copyRecursively(dir(n), true)
        // Point at the copied files, so deleting one project never breaks the other.
        val moved = Project.fromJson(p.toJson().replace(dir(id).path, dir(n).path))
        save(moved.copy(id = n, name = "${p.name} copy", edited = System.currentTimeMillis()))
        return n
    }

    /** Files that have been moved, deleted, or that the app may no longer open. */
    fun missing(p: Project): Set<String> {
        val all = p.main.map { it.media.uri } + p.layers.mapNotNull { (it as? Overlay)?.clip?.media?.uri } + p.audio.map { it.uri }
        return all.distinct().filter { !it.startsWith("sfx:") && !readable(it) }.toSet()
    }

    private fun readable(u: String) = runCatching { ctx.contentResolver.openAssetFileDescriptor(Uri.parse(u), "r")!!.close() }.isSuccess

    // ---- bringing files in ----

    /** Keeps access to a picked file after the app restarts. */
    fun keep(u: Uri) { runCatching { ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }

    fun nameOf(u: Uri): String = runCatching {
        ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: u.lastPathSegment.orEmpty()

    /** Reads what a file is. Null when it is neither a photo nor a video the phone can open. */
    fun probe(u: Uri): Media? {
        val type = ctx.contentResolver.getType(u).orEmpty()
        val name = nameOf(u)
        if (type.startsWith("image/") || name.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png", "webp", "heic", "gif", "bmp")) return runCatching {
            var w = 0; var h = 0
            android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(ctx.contentResolver, u)) { d, i, _ -> w = i.size.width; h = i.size.height; d.setTargetSampleSize(maxOf(1, maxOf(w, h) / 64)) }.recycle()
            Media(u.toString(), MediaKind.PHOTO, 0, w, h, false, name)
        }.getOrNull()
        return runCatching {
            MediaMetadataRetriever().use { r ->
                r.setDataSource(ctx, u)
                fun n(k: Int) = r.extractMetadata(k)?.toLongOrNull() ?: 0
                val ms = n(MediaMetadataRetriever.METADATA_KEY_DURATION)
                var w = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt(); var h = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
                if (n(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0L) { val x = w; w = h; h = x }
                require(ms > 0 && w > 0 && h > 0)
                Media(u.toString(), MediaKind.VIDEO, ms, w, h, r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes", name)
            }
        }.getOrNull()
    }

    fun soundLength(u: Uri): Long? = runCatching {
        MediaMetadataRetriever().use { r -> r.setDataSource(ctx, u); require(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() }
    }.getOrNull()

    /** Shared files are only lent to us for a moment, so they are copied. */
    fun copyIn(id: String, u: Uri): Uri? = runCatching {
        val f = File(media(id), "${newId()}-${nameOf(u).replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(60)}")
        ctx.contentResolver.openInputStream(u)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
        Uri.fromFile(f)
    }.getOrNull()
}
