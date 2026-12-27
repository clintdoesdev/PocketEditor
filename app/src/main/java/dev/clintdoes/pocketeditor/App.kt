package dev.clintdoes.pocketeditor

import android.app.Application
import dev.clintdoes.pocketeditor.data.Luts
import dev.clintdoes.pocketeditor.data.ProjectStore
import dev.clintdoes.pocketeditor.data.Settings
import dev.clintdoes.pocketeditor.data.Thumbs
import dev.clintdoes.pocketeditor.data.Tools
import dev.clintdoes.pocketeditor.engine.FontBook
import dev.clintdoes.pocketeditor.engine.Library
import dev.clintdoes.pocketeditor.engine.MaskStore
import dev.clintdoes.pocketeditor.engine.PcmStore
import dev.clintdoes.pocketeditor.update.Updates
import dev.clintdoes.pocketeditor.work.Jobs
import dev.clintdoes.pocketeditor.work.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Holds the few things that live as long as the app does. */
class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings by lazy { Settings(this) }
    val library by lazy { Library(this) }
    val fonts by lazy { FontBook(this) }
    val tools by lazy { Tools(this) }
    val pcm by lazy { PcmStore(this) { tools.file(Tools.CLEAN)?.first() } }
    val masks by lazy { MaskStore(this) }
    val projects by lazy { ProjectStore(this) }
    val luts by lazy { Luts(this) }
    val thumbs by lazy { Thumbs(this) }
    val notifier by lazy { Notifier(this) }
    val jobs by lazy { Jobs(this) }
    val updates by lazy { Updates(this) }

    override fun onCreate() {
        super.onCreate()
        me = this
        // Screens watch what these hold. Compose misses changes to state that was made in the same moment a screen first
        // looked at it, so all of it exists before there is a screen.
        settings; jobs; updates; thumbs; fonts; luts
        notifier.makeChannels()
        scope.launch(Dispatchers.IO) { library; pcm.trim(3L shl 30) }
        updates.schedule()
    }

    companion object { lateinit var me: App; private set }
}
