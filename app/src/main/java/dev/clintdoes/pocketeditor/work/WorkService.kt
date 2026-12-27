package dev.clintdoes.pocketeditor.work

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import dev.clintdoes.pocketeditor.App
import dev.clintdoes.pocketeditor.engine.Renderer

/** Exists only while [Jobs] has something running. */
class WorkService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var awake: PowerManager.WakeLock? = null
    private var said = ""
    private val app get() = application as App

    private val beat = object : Runnable {
        override fun run() {
            val j = app.jobs.running
            if (j == null) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return }
            // Say something only when it changed: Android drops updates from apps that chatter.
            val now = "${j.id} ${(j.progress * 100).toInt()} ${j.leftMs?.div(5000)}"
            if (now != said) { said = now; app.notifier.update(app.notifier.working(j)) }
            main.postDelayed(this, 700)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val n = app.jobs.running?.let { app.notifier.working(it) } ?: app.notifier.preparing()
        try {
            startForeground(Notifier.WORK_ID, n, if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: Exception) { Log.w(Renderer.TAG, "foreground", e); stopSelf(); return START_NOT_STICKY }
        if (awake == null) awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pocketeditor:work").apply { setReferenceCounted(false); acquire(4 * 3600_000L) }
        main.removeCallbacks(beat); main.post(beat)
        return START_NOT_STICKY
    }

    /** Android allows a few hours of this a day. Stop tidily instead of being stopped. */
    override fun onTimeout(startId: Int, type: Int) { app.jobs.all.forEach { app.jobs.stop(it) }; stopSelf() }

    override fun onDestroy() { main.removeCallbacks(beat); awake?.takeIf { it.isHeld }?.release(); super.onDestroy() }
}

/** Buttons on notifications. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val jobs = (c.applicationContext as App).jobs
        if (i.action == STOP) jobs.all.find { it.id == i.getIntExtra("job", 0) }?.let { jobs.stop(it) }
    }
    companion object { const val STOP = "dev.clintdoes.pocketeditor.STOP" }
}
