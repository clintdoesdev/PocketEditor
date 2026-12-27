package dev.clintdoes.pocketeditor.work

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/** Many phones close apps that work in the background to save battery, even in the middle of an export. An exception prevents that. */
object Awake {
    fun allowed(c: Context): Boolean = c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)

    /** Android's own question. The answer can be changed later in the list [change] opens. */
    @SuppressLint("BatteryLife") fun ask(c: Context) = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${c.packageName}"))
    fun change() = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
}
