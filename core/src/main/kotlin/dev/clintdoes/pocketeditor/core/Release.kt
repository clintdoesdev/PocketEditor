package dev.clintdoes.pocketeditor.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What a published release says about itself. The app reads this small file from GitHub to know if there is something newer. */
@Serializable data class Release(
    val versionCode: Int, val versionName: String, val apk: String, val sha256: String, val size: Long,
    val minSdk: Int = 29, val notes: List<String> = emptyList(),
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Throws when the file is not one of ours or points somewhere it should not. */
        fun parse(text: String, allowedPrefix: String): Release {
            val r = json.decodeFromString(serializer(), text)
            require(r.versionCode > 0 && r.size in 100_000..500_000_000) { "The update file looks damaged." }
            require(Regex("[0-9a-f]{64}").matches(r.sha256)) { "The update has no valid checksum." }
            require(r.apk.startsWith(allowedPrefix)) { "The update points to an unknown address." }
            return r
        }
    }

    fun isFor(currentCode: Int, sdk: Int): Boolean = versionCode > currentCode && sdk >= minSdk
}
