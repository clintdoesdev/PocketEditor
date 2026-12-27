package dev.clintdoes.pocketeditor.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.clintdoes.pocketeditor.engine.ExportSpec
import dev.clintdoes.pocketeditor.engine.aspectSize
import dev.clintdoes.pocketeditor.work.Awake
import dev.clintdoes.pocketeditor.work.Exported
import dev.clintdoes.pocketeditor.work.Job
import dev.clintdoes.pocketeditor.work.JobState
import dev.clintdoes.pocketeditor.work.Notifier
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable fun ExportScreen(ed: Editor) {
    val job = ed.exportJob
    // Results from an earlier export are not shown again: the choices are.
    var fresh by remember { mutableStateOf(job?.state == JobState.RUNNING) }
    var pic by remember { mutableStateOf(job?.cover) }
    LaunchedEffect(Unit) { if (pic == null) ed.preview.grab(ed.project.coverMs.toDouble(), 540) { pic = it ?: ed.cover() } }
    Column(Modifier.fillMaxSize().background(C.Black).tap(enabled = false) {}.systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(50.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) { IconTap(Icons.Down, "Back to editing") { ed.exporting = false }; Txt(if (fresh && job?.state == JobState.DONE) "Done" else "Export", LocalType.current.head, Modifier.padding(start = 6.dp)) }
        val now = job.takeIf { fresh && it?.state != JobState.STOPPED }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Alignment.Center) {
            val r = ed.project.canvas.ratio; val w = if (maxWidth / maxHeight < r) maxWidth else maxHeight * r
            Box(Modifier.size(w, w / r).clip(Corner).background(C.Raised)) {
                pic?.asImageBitmap()?.let { b ->
                    val p = when (now?.state) { null -> 1f; JobState.DONE -> 1f; else -> now.progress }
                    if (p < 1f) Image(b, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f); for (i in 0..2) for (j in 0..2) set(i, j, get(i, j) * .34f) }))
                    // The finished part of the video is in colour. The splice between the two moves across as it goes.
                    Image(b, null, Modifier.fillMaxSize().drawWithContent {
                        if (p >= 1f) drawContent() else { val d = (size.width + size.height) * p; clipPath(splice(d)) { this@drawWithContent.drawContent() }; val t = 5.dp.toPx(); drawLine(C.Wax, Offset(d + size.height, -size.height), Offset(-size.height, d + size.height), t) }
                    }, contentScale = ContentScale.Crop)
                }
            }
        }
        Column(Modifier.fillMaxWidth().background(C.Bench).padding(bottom = 10.dp)) {
            when (now?.state) {
                null, JobState.STOPPED -> Choose(ed) { s -> fresh = true; ed.export(s) }
                JobState.RUNNING -> Running(ed, now)
                JobState.DONE -> Finished(ed, now)
                JobState.FAILED -> { Column(Modifier.padding(16.dp)) { Txt("The export stopped", LocalType.current.title); Spacer(Modifier.height(6.dp)); Txt(now.problem ?: "Something went wrong.", color = C.Dim); Spacer(Modifier.height(16.dp)); Slab("Back to the choices") { fresh = false } } }
            }
        }
    }
}

@Composable private fun ColumnScope.Choose(ed: Editor, go: (ExportSpec) -> Unit) {
    val set = ed.app.settings
    var s by remember { mutableStateOf(set.export) }
    val (w, h) = aspectSize(ed.project.canvas.ratio, s.short)
    var then by remember { mutableStateOf<ExportSpec?>(null) }
    // Asked once, at the moment it makes sense. Exporting goes ahead whatever the answer.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { then?.let(go); then = null }
    fun start(x: ExportSpec) { if (Build.VERSION.SDK_INT >= 33 && !ed.app.notifier.allowed && !set.askedNotify) { set.askedNotify = true; then = x; ask.launch(Manifest.permission.POST_NOTIFICATIONS) } else go(x) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Row(Modifier.padding(16.dp, 12.dp, 16.dp, 0.dp), verticalAlignment = Alignment.CenterVertically) { Txt("Resolution", LocalType.current.small, color = C.Dim) }
        Choices(listOf(720 to "720p", 1080 to "1080p", 1440 to "2K", 2160 to "4K"), s.short, Modifier.padding(top = 6.dp)) { s = s.copy(short = it) }
        Txt("Frames per second", LocalType.current.small, Modifier.padding(16.dp, 10.dp, 16.dp, 0.dp), C.Dim)
        Choices(listOf(24, 25, 30, 50, 60).map { it to "$it" }, s.fps, Modifier.padding(top = 6.dp)) { s = s.copy(fps = it) }
        Dial("Quality", s.quality, .1f..1f, Modifier.padding(top = 4.dp), neutral = .65f, show = { if (it < .35f) "Small" else if (it < .8f) "Good" else "Best" }, change = { s = s.copy(quality = it) })
        Toggle("Smaller file", s.hevc, about = "Uses HEVC, about a third smaller. A few older apps cannot open it.") { s = s.copy(hevc = it) }
        Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Slab("Export video", Modifier.weight(1f)) { start(s) }
            Slab("Sound only", fill = C.Raised, ink = C.Paper) { start(s.copy(soundOnly = true)) }
        }
        Txt("$w x $h, about ${size(s.bytes(ed.project))}", LocalType.current.small, Modifier.fillMaxWidth(), C.Dim, TextAlign.Center)
    }
}

private fun size(b: Long) = if (b < 1_000_000) "1 MB" else if (b < 1_000_000_000) "${(b / 1_000_000f).roundToInt()} MB" else "%.1f GB".format(b / 1e9)

@Composable private fun Running(ed: Editor, j: Job) {
    val v = LocalView.current
    androidx.compose.runtime.DisposableEffect(Unit) { v.keepScreenOn = true; onDispose { v.keepScreenOn = false } }
    Row(Modifier.fillMaxWidth().padding(16.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Txt("${(j.progress * 100).toInt()}%", LocalType.current.huge.copy(fontFeatureSettings = "tnum"), color = C.Wax)
            Spacer(Modifier.height(4.dp)); Txt(j.leftMs?.let { Notifier.left(it).replaceFirstChar { c -> c.uppercase() } } ?: "Getting started", LocalType.current.main)
        }
        Slab("Cancel", fill = C.Raised, ink = C.Paper) { ed.app.jobs.stop(j) }
    }
    Note(if (ed.app.notifier.allowed) "You can leave the app. A notification will tell you when the video is ready." else "You can leave the app, and find the video in your gallery when it is done.", Modifier.padding(bottom = 6.dp))
    val ctx = LocalContext.current
    var awake by remember { mutableStateOf(Awake.allowed(ctx)) }
    LifecycleResumeEffect(Unit) { awake = Awake.allowed(ctx); onPauseOrDispose {} }
    if (!awake) {
        Note("Your phone may close the app to save battery while you are away.")
        Row(Modifier.padding(16.dp, 4.dp, 16.dp, 10.dp)) { Slab("Let it finish", fill = C.Raised, ink = C.Paper, height = 44.dp) { ctx.start(Awake.ask(ctx)) } }
    }
}

@Composable private fun Finished(ed: Editor, j: Job) {
    val x = j.result as? Exported ?: return
    val ctx = LocalContext.current; val type = if (x.soundOnly) "audio/mp4" else "video/mp4"
    val haptics = LocalHaptics.current
    LaunchedEffect(j.id) { haptics.done() }
    Column(Modifier.padding(16.dp, 14.dp)) {
        Txt(if (x.soundOnly) "Saved to your music" else "Saved to your gallery", LocalType.current.title)
        Spacer(Modifier.height(4.dp))
        Txt((if (x.soundOnly) "" else "${x.w} x ${x.h}, ") + "${size(x.bytes)}. Made in ${Notifier.length(x.tookMs)}.", LocalType.current.small, color = C.Dim)
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Slab("Share", Modifier.weight(1f), icon = Icons.Share) { ctx.start(Notifier.share(x.uri, type)) }
            Slab(if (x.soundOnly) "Listen" else "Watch", icon = Icons.Play, fill = C.Raised, ink = C.Paper) { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(x.uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }.onFailure { ed.message = "No app on this phone can play it." } }
        }
        Spacer(Modifier.height(8.dp))
        Slab("Keep editing", Modifier.fillMaxWidth(), fill = C.Raised, ink = C.Paper) { ed.exporting = false }
    }
}
