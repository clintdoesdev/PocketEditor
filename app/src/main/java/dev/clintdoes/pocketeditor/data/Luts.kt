package dev.clintdoes.pocketeditor.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.clintdoes.pocketeditor.core.Cube
import java.io.File

/** Colour tables the user has brought in. A filter id of "lut:" and the path points at one. */
class Luts(ctx: Context) {
    private val dir = File(ctx.filesDir, "luts").apply { mkdirs() }
    var all by mutableStateOf(scan()); private set
    private fun scan() = dir.listFiles().orEmpty().filter { it.extension == "cube" }.sortedBy { it.name.lowercase() }

    /** Returns the filter id, or null when the text is not a usable .cube file. */
    fun add(name: String, text: String): String? {
        if (runCatching { Cube.parse(text) }.isFailure) return null
        val f = File(dir, name.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().ifEmpty { "LUT" } + ".cube")
        f.writeText(text); all = scan()
        return "lut:${f.path}"
    }
    fun delete(f: File) { f.delete(); all = scan() }
    fun cube(id: String): Cube? = runCatching { Cube.parse(File(id.removePrefix("lut:")).readText()) }.getOrNull()
}
