package dev.clintdoes.pocketeditor.data

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Downloads that can be interrupted and carried on, and that are checked before they are used. */
object Fetch {
    /** The server was reached, but did not have what was asked for. */
    class Answer(val code: Int) : IOException("The server answered $code")

    /** Asks for a page without fetching it. */
    fun exists(url: String): Boolean = open(url, 0).run { try { requestMethod = "HEAD"; instanceFollowRedirects = false; responseCode in 200..399 } finally { disconnect() } }

    fun text(url: String, limit: Int = 200_000): String = open(url, 0).run {
        try { if (responseCode != 200) throw Answer(responseCode); inputStream.use { s -> val b = ByteArray(limit); var n = 0; while (n < limit) { val r = s.read(b, n, limit - n); if (r < 0) break; n += r }; String(b, 0, n) } } finally { disconnect() }
    }

    /** [go] gets 0..1 and returns false to stop. The part already downloaded stays for next time. An empty [sha256] is not checked. */
    fun file(url: String, to: File, sha256: String, size: Long, go: (Float) -> Boolean) {
        if (to.exists() && to.length() == size) return
        to.parentFile!!.mkdirs()
        val part = File(to.path + ".part")
        if (part.length() > size) part.delete()
        var tries = 0
        while (part.length() < size) {
            val had = part.length()
            try {
                val c = open(url, had)
                try {
                    val more = c.responseCode == 206
                    if (c.responseCode != 200 && !more) throw Answer(c.responseCode)
                    RandomAccessFile(part, "rw").use { f ->
                        if (more) f.seek(had) else f.setLength(0)
                        val b = ByteArray(64 * 1024)
                        c.inputStream.use { s -> while (true) { val n = s.read(b); if (n < 0) break; f.write(b, 0, n); if (f.filePointer > size) throw IOException("The download is larger than expected"); if (!go(f.filePointer.toFloat() / size)) throw dev.clintdoes.pocketeditor.engine.Cancelled() } }
                    }
                } finally { c.disconnect() }
            } catch (e: IOException) { if (part.length() > had) tries = 0; if (++tries > 4) throw e; Thread.sleep(1500L * tries) }
        }
        if (sha256.isNotEmpty() && hash(part) != sha256) { part.delete(); throw IOException("The download was damaged. Please try again.") }
        to.delete()
        if (!part.renameTo(to)) throw IOException("Not enough room to save the download")
    }

    private fun open(url: String, from: Long) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000; readTimeout = 30_000; setRequestProperty("User-Agent", "PocketEditor"); if (from > 0) setRequestProperty("Range", "bytes=$from-")
    }

    fun hash(f: File): String { val d = MessageDigest.getInstance("SHA-256"); val b = ByteArray(1 shl 16); f.inputStream().use { while (true) { val n = it.read(b); if (n < 0) break; d.update(b, 0, n) } }; return d.digest().joinToString("") { "%02x".format(it) } }
}

/** The optional open models. They are fetched once, the first time they are needed, and then work offline. */
class Tools(ctx: Context) {
    class Part(val name: String, val url: String, val size: Long, val sha256: String)
    class Tool(val id: String, val name: String, val about: String, val parts: List<Part>) { val size = parts.sumOf { it.size } }

    private val root = File(ctx.filesDir, "tools")
    private fun dir(t: Tool) = File(root, t.id)
    fun file(t: Tool): List<File>? = t.parts.map { File(dir(t), it.name) }.takeIf { l -> l.indices.all { l[it].length() == t.parts[it].size } }
    fun has(t: Tool) = file(t) != null
    fun delete(t: Tool) { dir(t).deleteRecursively() }

    fun download(t: Tool, go: (Float) -> Boolean) {
        var done = 0L
        for (p in t.parts) { Fetch.file(p.url, File(dir(t), p.name), p.sha256, p.size) { go((done + it * p.size) / t.size) }; done += p.size }
    }

    companion object {
        val ENGLISH = Tool("captions-en", "English captions", "Best accuracy, with punctuation. By NVIDIA, CC BY 4.0.", listOf(
            Part("model.onnx", "https://huggingface.co/OpenVoiceOS-Model-Exports/nvidia-parakeet-tdt_ctc-110m-onnx/resolve/40cd0e28e787fc8a2635abf5258e0f886b5304a9/model.int8.onnx", 131651549, "e383a76f912fd687eeef4b7c2b4ffffe3f02dc4913d6bb8d5304e5d950806a84"),
            Part("tokens.txt", "https://huggingface.co/OpenVoiceOS-Model-Exports/nvidia-parakeet-tdt_ctc-110m-onnx/resolve/40cd0e28e787fc8a2635abf5258e0f886b5304a9/vocab.txt", 9953, "450e56bd2f036fe5b6aa821865838cc5aa9d8b0106134ce9a9ba0664abe6cd10")))
        val WORLD = Tool("captions-world", "1,600 languages", "Yoruba, Igbo, Hausa, French, Spanish and many more. By Meta, Apache 2.0.", listOf(
            Part("model.onnx", "https://huggingface.co/csukuangfj/sherpa-onnx-omnilingual-asr-1600-languages-300M-ctc-int8-2025-11-12/resolve/6abf1ece20cd2308bdb7d13cd78ec1c44fa4c094/model.int8.onnx", 365352120, "e7c4e54ee4c4c47829cc6667d5d00ed8ea7bef1dcfeef0fce766f77752a2726c"),
            Part("tokens.txt", "https://huggingface.co/csukuangfj/sherpa-onnx-omnilingual-asr-1600-languages-300M-ctc-int8-2025-11-12/resolve/6abf1ece20cd2308bdb7d13cd78ec1c44fa4c094/tokens.txt", 86423, "a7a044c52cb29cbe8b0dc1953e92cefd4ca16b0ed968177b6beab21f9a7d0b31")))
        val CLEAN = Tool("clean", "Noise removal", "Takes out hiss, hum and street noise. By Ceva, Apache 2.0.", listOf(
            Part("model.onnx", "https://huggingface.co/Ceva-IP/DPDFNet/resolve/dd6818d00f50c836fed43a6243ebe49116de5964/onnx/dpdfnet2_48khz_hr.onnx", 10493337, "7f0575a5cec0ba4ffd8f8bd657e06d007e4ccdd955d76faab922b9d3291dc14b")))
        val all = listOf(ENGLISH, WORLD, CLEAN)
    }
}
