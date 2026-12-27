package dev.clintdoes.pocketeditor.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.clintdoes.pocketeditor.App
import dev.clintdoes.pocketeditor.BuildConfig
import dev.clintdoes.pocketeditor.MainActivity
import dev.clintdoes.pocketeditor.core.Release
import dev.clintdoes.pocketeditor.data.Fetch
import dev.clintdoes.pocketeditor.engine.Cancelled
import dev.clintdoes.pocketeditor.engine.Renderer
import dev.clintdoes.pocketeditor.ui.start
import dev.clintdoes.pocketeditor.work.JobKind
import dev.clintdoes.pocketeditor.work.JobState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object Current : UpdateState
    data class Found(val r: Release) : UpdateState
    data class Loading(val r: Release) : UpdateState
    data class Ready(val r: Release) : UpdateState
    data class Installing(val r: Release) : UpdateState
    data class Failed(val why: String, val r: Release?) : UpdateState
}

/**
 * Keeps the app up to date from its own GitHub releases. A new version is only offered to Android's installer
 * after its checksum matches the release and it carries the same signature as the app already on the phone.
 */
class Updates(private val app: App) {
    var state by mutableStateOf<UpdateState>(UpdateState.Idle)
    private val main = Handler(Looper.getMainLooper())
    private val dir = File(app.cacheDir, "update")
    private val prefs = app.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private fun apk(r: Release) = File(dir, "PocketEditor-${r.versionCode}.apk")
    private fun set(s: UpdateState) { main.post { state = s } }

    /** Looks twice a day in the background, and whenever the app opens after a while. */
    fun schedule() {
        val w = PeriodicWorkRequestBuilder<UpdateWorker>(12, TimeUnit.HOURS, 4, TimeUnit.HOURS).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).setInitialDelay(3, TimeUnit.HOURS).build()
        runCatching { WorkManager.getInstance(app).enqueueUniquePeriodicWork("updates", ExistingPeriodicWorkPolicy.UPDATE, w) }.onFailure { Log.w(Renderer.TAG, "schedule", it) }
    }

    /** The newest release if it is newer than this app. */
    private fun fetch(): Release? {
        fun newer(r: Release) = r.takeIf { it.isFor(BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT) }
        val r = try { newer(Release.parse(Fetch.text(BuildConfig.FEED), BuildConfig.DOWNLOADS))?.also { if (!Fetch.exists(it.apk)) throw Fetch.Answer(404) } }
        catch (e: Exception) {
            // Without a connection there is no point in asking again.
            if (e is IOException && e !is Fetch.Answer) throw e
            // The release came without its small file, or the app in it has another name. GitHub can describe it too.
            try { newer(Release.fromGitHub(Fetch.text(BuildConfig.LATEST), BuildConfig.DOWNLOADS)) } catch (x: Fetch.Answer) { if (x.code == 404) null else throw x }
        }
        prefs.edit().putLong("checked", System.currentTimeMillis()).putString("found", r?.keep()).apply()
        return r
    }

    /** What the last check found, as long as it is still newer than this app. */
    private fun kept(): Release? = prefs.getString("found", null)?.let { runCatching { Release.kept(it, BuildConfig.DOWNLOADS) }.getOrNull() }?.takeIf { it.isFor(BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT) }
    private fun offer(r: Release) = if (apk(r).length() == r.size) UpdateState.Ready(r) else UpdateState.Found(r)

    /** When the app opens. An update found earlier is on offer straight away, and a failed check says nothing. */
    fun checkIfDue() {
        if (state is UpdateState.Idle) kept()?.let { state = offer(it) }
        if (System.currentTimeMillis() - prefs.getLong("checked", 0) > 4 * 3600_000L) check(byHand = false)
    }

    fun check(byHand: Boolean = true) {
        if (state is UpdateState.Checking || state is UpdateState.Loading || state is UpdateState.Installing) return
        val before = state
        if (byHand || before is UpdateState.Idle) state = UpdateState.Checking
        val during = state
        Thread {
            val end = try { val r = fetch(); if (r == null) { dir.deleteRecursively(); UpdateState.Current } else offer(r) }
            catch (e: Exception) { Log.i(Renderer.TAG, "update check: ${e.message}"); if (byHand) UpdateState.Failed("Could not check for updates. Look at your connection and try again.", null) else before }
            // The update may have been started in the meantime.
            main.post { if (state == during) state = end }
        }.start()
    }

    /** From the background: fetch quietly on Wi-Fi, then say it is ready. On mobile data just say it exists. */
    suspend fun quietly() = withContext(Dispatchers.IO) {
        if (state is UpdateState.Loading || state is UpdateState.Installing) return@withContext
        val r = runCatching { fetch() }.getOrNull() ?: return@withContext
        var ready = apk(r).length() == r.size
        val metered = app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
        if (!ready && app.settings.autoUpdate && !metered) ready = runCatching { Fetch.file(r.apk, apk(r), r.sha256, r.size) { true }; verify(r); true }.getOrDefault(false)
        main.post { if (state !is UpdateState.Loading && state !is UpdateState.Installing) state = if (ready) UpdateState.Ready(r) else UpdateState.Found(r) }
        if (prefs.getInt("told", 0) != r.versionCode || ready && !prefs.getBoolean("toldReady${r.versionCode}", false)) {
            app.notifier.updateFound(r, ready)
            prefs.edit().putInt("told", r.versionCode).putBoolean("toldReady${r.versionCode}", ready).apply()
        }
    }

    /** One tap: download if needed, check, install. */
    fun go() {
        val r = when (val s = state) { is UpdateState.Found -> s.r; is UpdateState.Ready -> s.r; is UpdateState.Failed -> s.r; is UpdateState.Idle -> kept(); else -> null } ?: return check()
        if (apk(r).length() == r.size) { install(r); return }
        state = UpdateState.Loading(r)
        app.jobs.start(JobKind.UPDATE, "", done = { j ->
            state = when (j.state) { JobState.DONE -> UpdateState.Ready(r); JobState.STOPPED -> UpdateState.Found(r); else -> UpdateState.Failed(j.problem ?: "The update could not be downloaded", r) }
            if (j.state == JobState.DONE) { if (MainActivity.visible) install(r) else app.notifier.updateFound(r, true) }
        }) { go -> Fetch.file(r.apk, apk(r), r.sha256, r.size, go); verify(r) }
    }

    /** Refuses anything that is not this app, signed by the same key, and newer. */
    private fun verify(r: Release) {
        val f = apk(r)
        val pm = app.packageManager
        val new = pm.getPackageArchiveInfo(f.path, PackageManager.GET_SIGNING_CERTIFICATES)
        val now = pm.getPackageInfo(app.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        fun certs(p: android.content.pm.PackageInfo?) = p?.signingInfo?.apkContentsSigners.orEmpty().map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b -> "%02x".format(b) } }.toSet()
        val fine = new != null && new.packageName == app.packageName && new.longVersionCode > BuildConfig.VERSION_CODE && certs(new).isNotEmpty() && certs(new) == certs(now)
        if (!fine) { f.delete(); throw IllegalStateException("The update is not signed by the maker of this app, so it was thrown away.") }
    }

    val mayInstall: Boolean get() = app.packageManager.canRequestPackageInstalls()
    fun askPermission() = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private var asked = false
    /** Carries on by itself when the user comes back from allowing installs. */
    fun resume() { if (asked && mayInstall) { asked = false; go() } }

    private fun install(r: Release) {
        if (!mayInstall) { state = UpdateState.Ready(r); asked = true; if (!app.start(askPermission())) state = UpdateState.Failed("Allow Pocket Editor to install apps in your phone's settings, then try again.", r); return }
        if (app.jobs.running != null) { state = UpdateState.Failed("Something is still being made. Install the update when it has finished.", r); return }
        state = UpdateState.Installing(r)
        Thread {
            try {
                verify(r)
                val f = apk(r)
                val pi = app.packageManager.packageInstaller
                pi.mySessions.forEach { runCatching { pi.abandonSession(it.sessionId) } }
                val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(app.packageName); setSize(f.length())
                    // After the first update through the app, later ones need no confirmation at all.
                    if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val id = pi.createSession(p)
                prefs.edit().putString("notes", r.notes.joinToString("\n")).putString("notesFor", r.versionName).apply()
                pi.openSession(id).use { s ->
                    s.openWrite("app", 0, f.length()).use { o -> f.inputStream().use { it.copyTo(o) }; s.fsync(o) }
                    val i = Intent(app, InstallReceiver::class.java).setAction(InstallReceiver.STATUS)
                    s.commit(PendingIntent.getBroadcast(app, id, i, PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0).intentSender)
                }
            } catch (e: Exception) { Log.e(Renderer.TAG, "install", e); set(UpdateState.Failed(e.message ?: "The update could not be installed", r)) }
        }.start()
    }

    fun installResult(status: Int, message: String?) {
        val r = (state as? UpdateState.Installing)?.r
        state = when (status) {
            PackageInstaller.STATUS_SUCCESS -> UpdateState.Current
            PackageInstaller.STATUS_FAILURE_ABORTED -> if (r != null) UpdateState.Ready(r) else UpdateState.Idle
            PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateState.Failed("There is not enough free space for the update.", r)
            else -> UpdateState.Failed(message ?: "The update could not be installed", r)
        }
    }

    fun notes(): Pair<String, List<String>> = (prefs.getString("notesFor", null) ?: BuildConfig.VERSION_NAME) to prefs.getString("notes", "")!!.lines().filter { it.isNotBlank() }
    fun tidy() { dir.deleteRecursively() }
}

class UpdateWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result { try { (applicationContext as App).updates.quietly() } catch (e: Cancelled) { return Result.retry() }; return Result.success() }
}

/** Android reports here how the installation is going. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != STATUS) return
        val app = c.applicationContext as App
        val s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (s == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION") val ask = (if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else i.getParcelableExtra(Intent.EXTRA_INTENT)) ?: return
            ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (MainActivity.visible) runCatching { c.startActivity(ask) }.onFailure { app.notifier.confirmInstall(ask) } else app.notifier.confirmInstall(ask)
        } else app.updates.installResult(s, i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
    }
    companion object { const val STATUS = "dev.clintdoes.pocketeditor.INSTALL" }
}

/** Runs once in the new version, right after it replaced the old one. */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = c.applicationContext as App
        val (v, notes) = app.updates.notes()
        app.updates.tidy()
        // Installing the same version again is not news.
        if (app.settings.seenVersion in 1 until BuildConfig.VERSION_CODE) app.notifier.updated(BuildConfig.VERSION_NAME, if (v == BuildConfig.VERSION_NAME) notes else emptyList())
    }
}
