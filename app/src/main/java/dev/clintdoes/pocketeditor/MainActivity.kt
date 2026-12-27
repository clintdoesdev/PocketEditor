package dev.clintdoes.pocketeditor

import android.content.Intent
import android.graphics.Color as AColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.core.view.WindowCompat
import dev.clintdoes.pocketeditor.ui.C
import dev.clintdoes.pocketeditor.ui.Editor
import dev.clintdoes.pocketeditor.ui.EditorScreen
import dev.clintdoes.pocketeditor.ui.HomeScreen
import dev.clintdoes.pocketeditor.ui.Kit
import dev.clintdoes.pocketeditor.ui.Page
import dev.clintdoes.pocketeditor.ui.SettingsScreen
import dev.clintdoes.pocketeditor.ui.splice
import dev.clintdoes.pocketeditor.ui.spliceDrop

class MainActivity : ComponentActivity() {
    private val ed: Editor by viewModels()
    private val app get() = application as App

    override fun onCreate(saved: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(AColor.TRANSPARENT), SystemBarStyle.dark(AColor.TRANSPARENT))
        super.onCreate(saved)
        setContent { Kit({ app.settings.haptics }) { Root() } }
        if (saved == null) take(intent)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); take(i) }

    private fun take(i: Intent) {
        i.getStringExtra(PROJECT)?.let { id -> val export = i.getBooleanExtra(EXPORT, false); if (ed.open && ed.project.id != id) ed.leave(); ed.load(id) { if (export) ed.exporting = true } }
        if (i.getBooleanExtra(UPDATE, false)) { if (ed.open) ed.leave(); ed.page = Page.SETTINGS; app.updates.go() }
        if (i.action == Intent.ACTION_SEND || i.action == Intent.ACTION_SEND_MULTIPLE) {
            @Suppress("DEPRECATION") val list: List<Uri> = if (i.action == Intent.ACTION_SEND) listOfNotNull(if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableExtra(Intent.EXTRA_STREAM))
                else (if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableArrayListExtra(Intent.EXTRA_STREAM)).orEmpty()
            // Only files another app lent us. A path could point back into this app's own storage.
            val safe = list.filter { it.scheme == "content" }
            if (safe.isNotEmpty()) { if (ed.open) ed.leave(); ed.create(safe, copy = true) }
            i.action = null
        }
    }

    override fun onStart() { super.onStart(); visible = true; app.updates.resume(); app.updates.checkIfDue() }
    override fun onStop() { super.onStop(); visible = false; ed.preview.rest() }

    @Composable private fun Root() = BoxWithConstraints(Modifier.fillMaxSize()) {
        val d = LocalDensity.current
        var shown by remember { mutableStateOf(ed.page) }
        // Pages change with one splice sweeping across, the same cut the home screen is built on.
        val cut = remember { Animatable(0f) }
        var paint by remember { mutableStateOf<Page?>(null) }
        val all = with(d) { (maxWidth + maxHeight).toPx() }; val home = with(d) { (maxWidth + spliceDrop()).toPx() }
        LaunchedEffect(ed.page) {
            val slow = tween<Float>(300, easing = FastOutSlowInEasing)
            // The page changed back halfway, as when a notification opens another project. Pull the cut back.
            if (shown == ed.page) { if (paint != null) { cut.animateTo(if (paint == Page.HOME) 0f else home, slow); paint = null } }
            else if (ed.page == Page.EDITOR) { paint = Page.EDITOR; cut.snapTo(if (shown == Page.HOME) home else 0f); cut.animateTo(0f, slow); shown = Page.EDITOR; paint = null }
            else if (ed.page == Page.HOME && shown == Page.EDITOR) { paint = Page.HOME; cut.snapTo(0f); cut.animateTo(all, slow); shown = Page.HOME; cut.animateTo(home, slow); paint = null }
            else shown = ed.page
        }
        LaunchedEffect(shown) { WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = shown == Page.HOME }
        when (shown) { Page.HOME -> HomeScreen(ed); Page.SETTINGS -> SettingsScreen(ed); Page.EDITOR -> EditorScreen(ed) { ed.leave() } }
        paint?.let { p -> Canvas(Modifier.fillMaxSize()) { val s = splice(cut.value); if (p == Page.HOME) drawPath(s, C.Wax) else clipPath(s, ClipOp.Difference) { drawRect(C.Black) } } }
    }

    companion object {
        /** True while the app is on screen, so notifications know when to stay quiet. */
        @Volatile var visible = false; private set
        const val PROJECT = "project"; const val EXPORT = "export"; const val UPDATE = "update"
    }
}
