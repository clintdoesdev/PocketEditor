package dev.clintdoes.pocketeditor.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as Sys
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.clintdoes.pocketeditor.BuildConfig
import dev.clintdoes.pocketeditor.data.Tools
import dev.clintdoes.pocketeditor.update.UpdateState
import dev.clintdoes.pocketeditor.work.Awake
import dev.clintdoes.pocketeditor.work.JobKind
import dev.clintdoes.pocketeditor.work.JobState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable fun SettingsScreen(ed: Editor) = CompositionLocalProvider(LocalInk provides C.Paper) {
    val app = ed.app; val set = app.settings; val ctx = LocalContext.current
    BackHandler { ed.page = Page.HOME }
    var allowed by remember { mutableStateOf(app.notifier.allowed) }
    var awake by remember { mutableStateOf(Awake.allowed(ctx)) }
    LifecycleResumeEffect(Unit) { allowed = app.notifier.allowed; awake = Awake.allowed(ctx); onPauseOrDispose {} }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> allowed = app.notifier.allowed; if (!ok) ctx.start(Intent(Sys.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Sys.EXTRA_APP_PACKAGE, ctx.packageName)) }
    var licences by remember { mutableStateOf(false) }
    var cache by remember { mutableLongStateOf(-1) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(tick) { cache = withContext(Dispatchers.IO) { ctx.cacheDir.walkBottomUp().filter { it.isFile }.sumOf { it.length() } } }

    Column(Modifier.fillMaxSize().background(C.Black).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) { IconTap(Icons.Back, "Back") { ed.page = Page.HOME }; Txt("Settings", LocalType.current.title, Modifier.padding(start = 6.dp)) }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 30.dp)) {
            Head("Updates")
            Updating(ed)
            Toggle("Get updates on Wi-Fi by itself", set.autoUpdate, about = "Downloads quietly, then asks before installing.") { set.autoUpdate = it }

            Head("Notifications")
            if (!allowed) { Note("Notifications are off, so the app cannot tell you when a video is ready."); Row(Modifier.padding(16.dp, 6.dp)) { Slab("Turn on", icon = Icons.Bell, height = 44.dp) { if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else ctx.start(Intent(Sys.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Sys.EXTRA_APP_PACKAGE, ctx.packageName)) } } }
            Toggle("When a video is ready", set.tellDone, enabled = allowed) { set.tellDone = it }
            Toggle("When there is a new version", set.tellUpdates, enabled = allowed) { set.tellUpdates = it }

            Head("Exporting")
            Toggle("Finish exports in the background", awake, about = "Asks the phone not to close Pocket Editor while it is making a video.") { ctx.start(if (awake) Awake.change() else Awake.ask(ctx)) }

            Head("Editing")
            Note("Preview sharpness. The export is always full quality.")
            Choices(listOf(360 to "Fast", 540 to "Normal", 720 to "Sharp", 1080 to "Full"), set.previewDetail) { set.previewDetail = it; ed.preview.detail = it }
            Dial("Photos last", set.photoMs.toFloat(), 500f..10_000f, Modifier.padding(top = 6.dp), neutral = 3000f, show = { seconds(it.toLong()) }, change = { set.photoMs = it.toInt() / 100 * 100 })
            Toggle("Stick to cuts and beats", set.snap) { set.snap = it }
            Toggle("Vibrate on snaps and taps", set.haptics) { set.haptics = it }

            Head("Offline tools")
            for (t in Tools.all) {
                val job = app.jobs.all.lastOrNull { it.kind == JobKind.TOOL && it.name == t.name && it.state == JobState.RUNNING }
                tick
                Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Txt(t.name); Txt(if (job != null) "Downloading, ${(job.progress * 100).roundToInt()}%" else "${t.about} ${t.size / 1_000_000} MB.", LocalType.current.small, color = C.Dim) }
                    if (job != null) Slab("Stop", fill = C.Raised, ink = C.Paper, height = 40.dp) { app.jobs.stop(job) }
                    else if (app.tools.has(t)) Slab("Remove", fill = C.Raised, ink = C.Paper, height = 40.dp) { app.tools.delete(t); tick++ }
                    else Slab("Get", height = 40.dp) { app.jobs.start(JobKind.TOOL, t.name, done = { tick++ }) { go -> app.tools.download(t, go) } }
                }
            }

            Head("Storage")
            Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Txt("Working files"); Txt(if (cache < 0) "Counting" else "${Formatter.formatShortFileSize(ctx, cache)}. Waveforms and thumbnails, made again when needed.", LocalType.current.small, color = C.Dim) }
                Slab("Clear", fill = C.Raised, ink = C.Paper, height = 40.dp, enabled = cache > 0) { app.thumbs.clear(); app.pcm.clear(); tick++ }
            }

            Head("About")
            Note("Pocket Editor ${BuildConfig.VERSION_NAME}, made by Clinton. Everything happens on this phone. There are no accounts, ads or tracking.")
            Row(Modifier.padding(16.dp, 6.dp), Arrangement.spacedBy(8.dp)) { Slab("Source code", icon = Icons.Link, fill = C.Raised, ink = C.Paper, height = 44.dp) { ctx.start(Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.REPO))) }; Slab("Credits", fill = C.Raised, ink = C.Paper, height = 44.dp) { licences = !licences } }
            if (licences) Note(remember { ctx.assets.open("credits.txt").bufferedReader().use { it.readText() } })
        }
    }
}

@Composable private fun Head(t: String) { Spacer(Modifier.height(22.dp)); Txt(t, LocalType.current.head, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), C.Wax) }

@Composable private fun Updating(ed: Editor) {
    val u = ed.app.updates; val s = u.state
    val job = ed.app.jobs.all.lastOrNull { it.kind == JobKind.UPDATE && it.state == JobState.RUNNING }
    val (title, about) = when (s) {
        UpdateState.Idle -> "Version ${BuildConfig.VERSION_NAME}" to null
        UpdateState.Checking -> "Version ${BuildConfig.VERSION_NAME}" to "Looking for a newer one"
        UpdateState.Current -> "Version ${BuildConfig.VERSION_NAME}" to "This is the newest version."
        is UpdateState.Found -> "Version ${s.r.versionName} is out" to s.r.notes.joinToString("\n").ifEmpty { null }
        is UpdateState.Ready -> "Version ${s.r.versionName} is ready" to s.r.notes.joinToString("\n").ifEmpty { null }
        is UpdateState.Loading -> "Downloading ${s.r.versionName}" to null
        is UpdateState.Installing -> "Installing ${s.r.versionName}" to "The app closes for a moment. Your projects stay."
        is UpdateState.Failed -> "Version ${BuildConfig.VERSION_NAME}" to s.why
    }
    Column(Modifier.padding(16.dp, 4.dp)) { Txt(title); if (about != null) Txt(about, LocalType.current.small, Modifier.padding(top = 2.dp), C.Dim) }
    if (s is UpdateState.Loading) { Meter(job?.progress ?: 0f, "${((job?.progress ?: 0f) * 100).roundToInt()}%"); return }
    if (s is UpdateState.Installing || s is UpdateState.Checking) return
    Row(Modifier.padding(16.dp, 6.dp), Arrangement.spacedBy(8.dp)) {
        when (s) {
            is UpdateState.Found -> Slab("Update now", icon = Icons.Update, height = 44.dp) { u.go() }
            is UpdateState.Ready -> Slab("Install", icon = Icons.Update, height = 44.dp) { u.go() }
            is UpdateState.Failed -> Slab("Try again", height = 44.dp) { u.go() }
            else -> Slab("Check now", fill = C.Raised, ink = C.Paper, height = 44.dp) { u.check() }
        }
    }
    if ((s is UpdateState.Found || s is UpdateState.Ready) && !u.mayInstall) Note("The first time, Android asks you to allow Pocket Editor to install apps. Turn it on and come back, and the update carries on by itself.")
}
