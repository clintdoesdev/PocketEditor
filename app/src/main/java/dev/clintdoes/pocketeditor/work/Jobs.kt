package dev.clintdoes.pocketeditor.work

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.clintdoes.pocketeditor.App
import dev.clintdoes.pocketeditor.engine.Cancelled
import dev.clintdoes.pocketeditor.engine.Renderer

enum class JobKind(val doing: String, val done: String, val failed: String) {
    EXPORT("Exporting", "Video ready", "Export failed"),
    CAPTIONS("Writing captions", "Captions ready", "Captions failed"),
    CUTOUT("Removing the background", "Background removed", "Could not remove the background"),
    REVERSE("Reversing", "Clip reversed", "Could not reverse the clip"),
    TOOL("Downloading", "Download finished", "Download failed"),
    UPDATE("Downloading update", "Update ready", "Update failed"),
}

enum class JobState { RUNNING, DONE, FAILED, STOPPED }

class Exported(val uri: Uri, val w: Int, val h: Int, val bytes: Long, val lengthMs: Long, val tookMs: Long, val soundOnly: Boolean)

class Job(val id: Int, val kind: JobKind, val name: String, val project: String?, val cover: Bitmap?) {
    var progress by mutableFloatStateOf(0f)
    var state by mutableStateOf(JobState.RUNNING)
    var problem by mutableStateOf<String?>(null)
    var result: Any? = null
    /** Estimated milliseconds to go, once there is enough to go on. */
    var leftMs by mutableStateOf<Long?>(null)
    @Volatile var stop = false
    val began = SystemClock.elapsedRealtime()
}

/** Long work that must survive switching apps. While anything runs, a foreground service keeps the phone from killing it. */
class Jobs(private val app: App) {
    private val main = Handler(Looper.getMainLooper())
    private var next = 100
    val all = mutableStateListOf<Job>()
    val running: Job? get() = all.lastOrNull { it.state == JobState.RUNNING && it.kind == JobKind.EXPORT } ?: all.lastOrNull { it.state == JobState.RUNNING }

    fun start(kind: JobKind, name: String, project: String? = null, cover: Bitmap? = null, done: (Job) -> Unit = {}, work: (go: (Float) -> Boolean) -> Any?): Job {
        val j = Job(next++, kind, name, project, cover)
        all.removeAll { it.state != JobState.RUNNING && it.kind == kind }
        all += j
        if (kind == JobKind.EXPORT) app.settings.unfinished = project.orEmpty()
        runCatching { app.startForegroundService(Intent(app, WorkService::class.java)) }.onFailure { Log.w(Renderer.TAG, "service", it) }
        Thread({
            var told = 0L
            fun go(p: Float): Boolean {
                val now = SystemClock.elapsedRealtime()
                if (now - told > 120 || p >= 1f) {
                    told = now
                    main.post {
                        j.progress = p.coerceIn(0f, 1f)
                        val spent = now - j.began
                        if (p > .05f && spent > 2500) { val est = (spent * (1 - p) / p).toLong(); j.leftMs = j.leftMs?.let { (it * 3 + est) / 4 } ?: est }
                    }
                }
                return !j.stop
            }
            val end = try { j.result = work(::go); JobState.DONE } catch (e: Cancelled) { JobState.STOPPED } catch (e: Throwable) {
                Log.e(Renderer.TAG, "$kind", e)
                j.problem = when { e is OutOfMemoryError -> "The phone ran out of memory. Close other apps and try again."; e.message.orEmpty().contains("ENOSPC") -> "There is not enough free space."; else -> e.message ?: "Something went wrong" }
                JobState.FAILED
            }
            main.post {
                j.progress = if (end == JobState.DONE) 1f else j.progress
                j.state = end
                if (kind == JobKind.EXPORT) app.settings.unfinished = ""
                done(j)
                app.notifier.finished(j)
            }
        }, "job-${kind.name.lowercase()}").start()
        return j
    }

    fun stop(j: Job) { j.stop = true }
    fun clear(j: Job) { if (j.state != JobState.RUNNING) all.remove(j) }
}
