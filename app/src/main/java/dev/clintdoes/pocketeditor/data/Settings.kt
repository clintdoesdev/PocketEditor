package dev.clintdoes.pocketeditor.data

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import dev.clintdoes.pocketeditor.engine.ExportSpec
import kotlin.reflect.KProperty

/** Choices that survive a restart. Reading one from the interface keeps it up to date there. */
class Settings(ctx: Context) {
    private val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private inner class Flag(private val key: String, private val def: Boolean) {
        private var v by mutableStateOf(p.getBoolean(key, def))
        operator fun getValue(t: Any?, k: KProperty<*>) = v
        operator fun setValue(t: Any?, k: KProperty<*>, n: Boolean) { v = n; p.edit().putBoolean(key, n).apply() }
    }
    private inner class Num(private val key: String, private val def: Int) {
        private var v by mutableStateOf(p.getInt(key, def))
        operator fun getValue(t: Any?, k: KProperty<*>) = v
        operator fun setValue(t: Any?, k: KProperty<*>, n: Int) { v = n; p.edit().putInt(key, n).apply() }
    }
    private inner class Str(private val key: String, private val def: String) {
        private var v by mutableStateOf(p.getString(key, def)!!)
        operator fun getValue(t: Any?, k: KProperty<*>) = v
        operator fun setValue(t: Any?, k: KProperty<*>, n: String) { v = n; p.edit().putString(key, n).apply() }
    }

    var previewDetail by Num("previewDetail", 540)
    var haptics by Flag("haptics", true)
    var snap by Flag("snap", true)
    var safeZones by Flag("safeZones", false)
    /** Height of the timeline area in dp. */
    var lower by Num("lower", 292)
    var photoMs by Num("photoMs", 3000)
    var autoUpdate by Flag("autoUpdate", true)
    var tellUpdates by Flag("tellUpdates", true)
    var tellDone by Flag("tellDone", true)
    var askedNotify by Flag("askedNotify", false)
    var seenVersion by Num("seenVersion", 0)
    /** Project whose export is running. Still set at the next start if the phone closed the app halfway. */
    var unfinished by Str("unfinished", "")
    var captionLanguage by Str("captionLanguage", "english")
    var captionPreset by Str("captionPreset", "punch")

    private var exShort by Num("exShort", 1080); private var exFps by Num("exFps", 30); private var exQuality by Num("exQuality", 65); private var exHevc by Flag("exHevc", false)
    var export: ExportSpec
        get() = ExportSpec(exShort, exFps, exQuality / 100f, exHevc)
        set(v) { exShort = v.short; exFps = v.fps; exQuality = (v.quality * 100).toInt(); exHevc = v.hevc }
}
