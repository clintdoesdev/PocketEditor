package dev.clintdoes.pocketeditor.work

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.text.format.Formatter
import dev.clintdoes.pocketeditor.App
import dev.clintdoes.pocketeditor.MainActivity
import dev.clintdoes.pocketeditor.R
import dev.clintdoes.pocketeditor.core.Release

/** Everything the app says outside its own window. Three channels, so each kind can be turned off by itself. */
class Notifier(private val app: App) {
    private val nm = app.getSystemService(NotificationManager::class.java)

    val allowed: Boolean get() = nm.areNotificationsEnabled() && (Build.VERSION.SDK_INT < 33 || app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    fun makeChannels() {
        nm.createNotificationChannels(listOf(
            NotificationChannel(WORK, "Progress", NotificationManager.IMPORTANCE_LOW).apply { description = "How far an export or other long job has got"; setShowBadge(false) },
            NotificationChannel(DONE, "Finished", NotificationManager.IMPORTANCE_HIGH).apply { description = "A video is ready, or something needs your attention" },
            NotificationChannel(UPDATES, "App updates", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "New versions of Pocket Editor" },
        ))
    }

    private fun open(code: Int, f: Intent.() -> Unit = {}): PendingIntent = PendingIntent.getActivity(app, code,
        Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP).apply(f), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun action(title: String, p: PendingIntent) = Notification.Action.Builder(null as Icon?, title, p).build()
    private fun base(channel: String) = Notification.Builder(app, channel).setSmallIcon(R.drawable.ic_status).setColor(app.getColor(R.color.wax)).setShowWhen(true)

    /** The one that stays up while something runs. */
    fun working(j: Job): Notification {
        val pct = (j.progress * 100).toInt()
        val left = j.leftMs?.let { ", ${left(it)}" } ?: ""
        val stop = PendingIntent.getBroadcast(app, j.id, Intent(app, ActionReceiver::class.java).setAction(ActionReceiver.STOP).putExtra("job", j.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = base(WORK).setContentTitle("${j.kind.doing} ${j.name}".trim()).setContentText("$pct%$left")
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setCategory(Notification.CATEGORY_PROGRESS)
            .setContentIntent(open(1) { j.project?.let { putExtra(MainActivity.PROJECT, it) } })
            .addAction(action("Cancel", stop))
        j.cover?.let { b.setLargeIcon(it) }
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (Build.VERSION.SDK_INT >= 36) {
            // Newer phones can show this as a live chip in the status bar.
            b.setStyle(Notification.ProgressStyle().setProgressSegments(listOf(Notification.ProgressStyle.Segment(100).setColor(app.getColor(R.color.wax)))).setProgress(pct))
            b.setShortCriticalText("$pct%")
            b.extras.putBoolean("android.requestPromotedOngoing", true)
        } else b.setProgress(100, pct, j.progress <= 0f)
        return b.build()
    }

    fun preparing(): Notification = base(WORK).setContentTitle("Getting ready").setProgress(0, 0, true).setOngoing(true).setShowWhen(false).build()
    fun update(n: Notification) { if (allowed) nm.notify(WORK_ID, n) }

    fun finished(j: Job) {
        if (!allowed || j.state == JobState.STOPPED) return
        val here = MainActivity.visible
        if (j.state == JobState.FAILED) {
            if (here) return
            nm.notify(j.id, base(DONE).setContentTitle(j.kind.failed).setContentText(j.problem).setStyle(Notification.BigTextStyle().bigText(j.problem)).setAutoCancel(true)
                .setContentIntent(open(j.id) { j.project?.let { putExtra(MainActivity.PROJECT, it) } })
                .apply { if (j.kind == JobKind.EXPORT) addAction(action("Try again", open(j.id + 5000) { putExtra(MainActivity.PROJECT, j.project); putExtra(MainActivity.EXPORT, true) })) }.build())
            return
        }
        if (here || !app.settings.tellDone) return
        val x = j.result as? Exported
        if (x == null) {
            if (j.kind == JobKind.CAPTIONS || j.kind == JobKind.CUTOUT || j.kind == JobKind.REVERSE)
                nm.notify(j.id, base(DONE).setContentTitle(j.kind.done).setContentText(j.name).setAutoCancel(true).setContentIntent(open(j.id) { j.project?.let { putExtra(MainActivity.PROJECT, it) } }).build())
            return
        }
        val type = if (x.soundOnly) "audio/mp4" else "video/mp4"
        val watch = PendingIntent.getActivity(app, j.id, Intent(Intent.ACTION_VIEW).setDataAndType(x.uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val share = PendingIntent.getActivity(app, j.id + 1000, share(x.uri, type), PendingIntent.FLAG_IMMUTABLE)
        val b = base(DONE).setContentTitle("${j.name} is ready").setAutoCancel(true)
            .setContentText("${length(x.lengthMs)}, ${Formatter.formatShortFileSize(app, x.bytes)}. Saved to your gallery.")
            .setContentIntent(watch).addAction(action("Share", share)).addAction(action("Keep editing", open(j.id + 2000) { putExtra(MainActivity.PROJECT, j.project) }))
        j.cover?.let { b.setLargeIcon(it); b.setStyle(Notification.BigPictureStyle().bigPicture(it).bigLargeIcon(null as Icon?)) }
        nm.notify(j.id, b.build())
    }

    fun updateFound(r: Release, ready: Boolean) {
        if (!allowed || !app.settings.tellUpdates) return
        val go = open(3) { putExtra(MainActivity.UPDATE, true) }
        nm.notify(UPDATE_ID, base(UPDATES).setContentTitle(if (ready) "Pocket Editor ${r.versionName} is ready to install" else "Pocket Editor ${r.versionName} is out")
            .setContentText(r.notes.firstOrNull() ?: "Tap to update").setStyle(Notification.BigTextStyle().bigText(r.notes.joinToString("\n").ifEmpty { "Tap to update" }))
            .setAutoCancel(true).setOnlyAlertOnce(true).setContentIntent(go).addAction(action(if (ready) "Install" else "Update", go)).build())
    }

    fun confirmInstall(i: Intent) {
        if (!allowed) return
        nm.notify(UPDATE_ID, base(UPDATES).setContentTitle("Finish updating Pocket Editor").setContentText("Tap to confirm").setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(app, 4, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
    }

    fun updated(version: String, notes: List<String>) {
        nm.cancel(UPDATE_ID)
        if (!allowed || !app.settings.tellUpdates) return
        nm.notify(UPDATE_ID, base(UPDATES).setContentTitle("Updated to $version").setContentText(notes.firstOrNull() ?: "Tap to open").setStyle(Notification.BigTextStyle().bigText(notes.joinToString("\n").ifEmpty { "Tap to open" }))
            .setAutoCancel(true).setContentIntent(open(5)).build())
    }

    fun clearUpdate() = nm.cancel(UPDATE_ID)
    fun clear(j: Job) = nm.cancel(j.id)

    companion object {
        const val WORK = "work"; const val DONE = "done"; const val UPDATES = "updates"
        const val WORK_ID = 1; const val UPDATE_ID = 2

        fun left(ms: Long): String { val s = (ms / 1000).coerceAtLeast(1); return if (s < 60) "about $s s left" else if (s < 3600) "about ${(s + 30) / 60} min left" else "over an hour left" }
        fun length(ms: Long): String = if (ms < 60_000) "${(ms + 500) / 1000} seconds" else "%d:%02d minutes".format(ms / 60000, ms / 1000 % 60)
        fun share(u: Uri, type: String): Intent = Intent.createChooser(Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newRawUri(null, u) }, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
