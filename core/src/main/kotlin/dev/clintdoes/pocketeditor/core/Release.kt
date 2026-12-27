package dev.clintdoes.pocketeditor.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What a published release says about itself. The app reads it from GitHub to know if there is something newer. */
@Serializable data class Release(
    val versionCode: Int, val versionName: String, val apk: String, val sha256: String, val size: Long,
    val minSdk: Int = 29, val notes: List<String> = emptyList(),
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val hash = Regex("[0-9a-f]{64}")

        /** Reads the update.json that comes with a release. Throws when the file is not one of ours or points somewhere it should not. */
        fun parse(text: String, allowedPrefix: String): Release {
            val r = json.decodeFromString(serializer(), text)
            require(r.versionCode > 0 && r.size in SIZES) { "The update file looks damaged." }
            require(hash.matches(r.sha256)) { "The update has no valid checksum." }
            require(r.apk.startsWith(allowedPrefix)) { "The update points to an unknown address." }
            return r
        }

        /**
         * The same, worked out from GitHub's own description of a release, so that attaching just the app is enough.
         * The checksum stays empty when GitHub does not give one. The app's signature is checked in either case.
         */
        fun fromGitHub(text: String, allowedPrefix: String): Release {
            val page = json.decodeFromString(Page.serializer(), text)
            val (a, b, c) = requireNotNull(Regex("v?(\\d{1,3})\\.(\\d{1,2})\\.(\\d{1,2})").matchEntire(page.tag.trim())) { "The release has no version number." }.destructured
            val app = requireNotNull(page.files.filter { it.name.endsWith(".apk", true) }.maxByOrNull { it.size }) { "The release has no app attached." }
            require(app.size in SIZES) { "The attached app looks damaged." }
            require(app.url.startsWith(allowedPrefix)) { "The update points to an unknown address." }
            return Release(a.toInt() * 10000 + b.toInt() * 100 + c.toInt(), "$a.$b.$c", app.url, app.digest.orEmpty().removePrefix("sha256:").takeIf(hash::matches).orEmpty(), app.size,
                notes = page.body.orEmpty().lines().map { it.trim() }.filter { it.startsWith("- ") || it.startsWith("* ") }.map { it.drop(2).trim() })
        }

        /** What [keep] wrote. */
        fun kept(text: String, allowedPrefix: String): Release = json.decodeFromString(serializer(), text).also { require(it.size in SIZES && it.apk.startsWith(allowedPrefix)) }

        private val SIZES = 100_000L..500_000_000L
    }

    /** To remember it until the next look at GitHub. */
    fun keep(): String = json.encodeToString(serializer(), this)

    fun isFor(currentCode: Int, sdk: Int): Boolean = versionCode > currentCode && sdk >= minSdk

    @Serializable private class Page(@SerialName("tag_name") val tag: String, val body: String? = null, @SerialName("assets") val files: List<Attached> = emptyList())
    @Serializable private class Attached(val name: String, val size: Long, val digest: String? = null, @SerialName("browser_download_url") val url: String)
}
