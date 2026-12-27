package dev.clintdoes.pocketeditor.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.clintdoes.pocketeditor.data.Card
import dev.clintdoes.pocketeditor.update.UpdateState
import dev.clintdoes.pocketeditor.work.Awake
import dev.clintdoes.pocketeditor.work.JobKind
import dev.clintdoes.pocketeditor.work.JobState
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything where x + y is less than [d]: one side of a splice cut at 45 degrees. */
fun splice(d: Float) = Path().apply { moveTo(0f, 0f); lineTo(d, 0f); lineTo(0f, d); close() }

/** Where the splice on the home screen meets the right edge. */
@Composable fun spliceDrop(): Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 132.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.4f)

@Composable fun HomeScreen(ed: Editor) = BoxWithConstraints(Modifier.fillMaxSize().background(C.Black)) {
    val app = ed.app
    val cards by app.projects.cards.collectAsState()
    val w = maxWidth
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val k = LocalDensity.current.fontScale.coerceIn(1f, 1.4f)
    val drop = spliceDrop()
    var start by remember { mutableStateOf<Panel?>(null) }
    var menu by remember { mutableStateOf<Card?>(null) }
    var naming by remember { mutableStateOf<Card?>(null) }
    var gone by remember { mutableStateOf<Card?>(null) }
    val many = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(60)) { if (it.isNotEmpty()) ed.create(it, false) }
    val one = rememberLauncherForActivityResult(PickVisualMedia()) { if (it != null) ed.create(listOf(it), false, start) }
    fun quick(p: Panel) { start = p; one.open(ed, PickVisualMediaRequest(PickVisualMedia.VideoOnly)) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Box(Modifier.fillMaxWidth()) {
            Canvas(Modifier.fillMaxWidth().height(drop + w)) { drawPath(splice((drop + w).toPx()), C.Wax) }

            // On the yellow.
            CompositionLocalProvider(LocalInk provides C.Black) {
                val at = top + 144.dp * k; val h = 58.dp * k
                Txt("Pocket\nEditor", LocalType.current.huge, Modifier.padding(start = 18.dp, top = top + 34.dp))
                IconTap(Icons.Settings, "Settings", Modifier.align(Alignment.TopEnd).padding(top = top + 6.dp, end = 6.dp)) { ed.page = Page.SETTINGS }
                // The button is a length of tape, cut on the same slant.
                val wide = w - 18.dp - 18.dp - (at - drop)
                Box(Modifier.padding(start = 18.dp, top = at).size(wide, h).tap(onTap = { many.open(ed, PickVisualMediaRequest(PickVisualMedia.ImageAndVideo, isOrderedSelection = true)) }).clip(TapeEnd).background(C.Black).padding(start = 16.dp), Alignment.CenterStart) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Ico(Icons.Add, tint = C.Wax, size = 30.dp); Spacer(Modifier.width(10.dp)); Txt(if (ed.importing) "Opening files" else "New video", LocalType.current.title, color = C.Paper) }
                }
                Column(Modifier.padding(start = 18.dp, top = at + h + 12.dp)) { Quick(Icons.Cutout, "Remove a background") { quick(Panel.CUTOUT) }; Quick(Icons.Silence, "Cut silences") { quick(Panel.SILENCE) }; Quick(Icons.Captions, "Captions") { quick(Panel.CAPTIONS) } }
            }

            // On the black, two columns that follow the slant.
            CompositionLocalProvider(LocalInk provides C.Paper) {
                val col = (w - 48.dp) / 2
                val left = ArrayList<Card>(); val right = ArrayList<Card>()
                var lh = (w / 2).value; var rh = 0f
                for (c in cards) { val t = col.value / c.ratio.coerceIn(.6f, 1.9f) + 58; if (rh <= lh) { right += c; rh += t } else { left += c; lh += t } }
                Column(Modifier.padding(start = 16.dp, top = drop + w - 16.dp + 12.dp).width(col), Arrangement.spacedBy(14.dp)) { for (c in left) Tile(ed, c) { menu = c } }
                Column(Modifier.align(Alignment.TopEnd).padding(end = 16.dp, top = drop + w / 2 + 6.dp).width(col), Arrangement.spacedBy(14.dp)) {
                    NewVersion(ed)
                    for (c in right) Tile(ed, c) { menu = c }
                    if (cards.isEmpty()) { Spacer(Modifier.height(36.dp)); Txt("Videos you start are kept here, ready to change any time.", LocalType.current.small, color = C.Dim) }
                }
            }
        }
        Spacer(Modifier.height(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp))
    }

    CompositionLocalProvider(LocalInk provides C.Paper) {
        ed.message?.let { m -> Ask("That did not work", m, "OK", null, dismiss = { ed.message = null }) { ed.message = null } }
        menu?.let { c -> Dialog({ menu = null }) { Column(Modifier.fillMaxWidth().clip(Corner).background(C.Bench).padding(vertical = 10.dp)) {
            Txt(c.name, LocalType.current.head, Modifier.padding(20.dp, 10.dp), lines = 1)
            Line(Icons.Edit, "Rename") { naming = c; menu = null }
            Line(Icons.Copy, "Duplicate") { app.scope.launchIo { app.projects.duplicate(c.id) }; menu = null }
            Line(Icons.Delete, "Delete") { gone = c; menu = null }
        } } }
        naming?.let { c -> var t by remember { mutableStateOf(c.name) }; val save = { val n = t.trim(); if (n.isNotEmpty()) app.scope.launchIo { app.projects.rename(c.id, n) }; naming = null }; Ask("Name this project", null, "Save", dismiss = { naming = null }, content = { Field(t, { t = it }, single = true, focus = true, done = { save() }) }) { save() } }
        gone?.let { c -> Ask("Delete ${c.name}?", "This removes the project and its recordings. The original videos and anything you exported stay on your phone.", "Delete", danger = true, dismiss = { gone = null }) { app.scope.launchIo { app.projects.delete(c.id) }; gone = null } }
        WhatsNew(ed)
        CutShort(ed, cards)
    }
}

private fun CoroutineScope.launchIo(f: () -> Unit) { launch(Dispatchers.IO) { f() } }

private val TapeEnd = GenericShape { s, _ -> moveTo(0f, 0f); lineTo(s.width, 0f); lineTo(s.width - s.height, s.height); lineTo(0f, s.height); close() }

@Composable private fun Quick(i: ImageVector, t: String, f: () -> Unit) = Row(Modifier.height(41.dp).tap(onTap = f).padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) { Ico(i, size = 23.dp); Spacer(Modifier.width(9.dp)); Txt(t, LocalType.current.button) }
@Composable private fun Line(i: ImageVector, t: String, f: () -> Unit) = Row(Modifier.fillMaxWidth().height(50.dp).tap(onTap = f).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) { Ico(i, size = 23.dp); Spacer(Modifier.width(14.dp)); Txt(t) }

@Composable private fun Tile(ed: Editor, c: Card, more: () -> Unit) = Column {
    val saved by ed.app.projects.covers.collectAsState()
    val pic by produceState<ImageBitmap?>(null, c.id, c.edited, saved) { value = withContext(Dispatchers.IO) { runCatching {
        val f = ed.app.projects.cover(c.id).path; val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f, o)
        BitmapFactory.decodeFile(f, BitmapFactory.Options().apply { inSampleSize = (minOf(o.outWidth, o.outHeight) / 360).coerceAtLeast(1) })?.asImageBitmap()
    }.getOrNull() } }
    val job = ed.app.jobs.all.lastOrNull { it.kind == JobKind.EXPORT && it.project == c.id && it.state == JobState.RUNNING }
    Box(Modifier.fillMaxWidth().aspectRatio(c.ratio.coerceIn(.6f, 1.9f)).tap(label = "Open ${c.name}", hold = more, onTap = { ed.load(c.id) }).clip(Corner).background(C.Raised).semantics { contentDescription = c.name }) {
        pic?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Box(Modifier.align(Alignment.BottomStart).background(C.Black).padding(7.dp, 3.dp)) { Txt(if (job != null) "Exporting ${(job.progress * 100).roundToInt()}%" else clock(c.totalMs, false), LocalType.current.time, color = if (job != null) C.Wax else C.Paper) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(top = 6.dp)) { Txt(c.name, LocalType.current.small, lines = 1); Txt(ago(c.edited), LocalType.current.tool, color = C.Dim, lines = 1) }
        IconTap(Icons.More, "More for ${c.name}", Modifier.width(30.dp), tint = C.Dim, size = 21.dp, onTap = more)
    }
}

fun ago(t: Long): String {
    val m = (System.currentTimeMillis() - t) / 60_000
    return when { m < 2 -> "Just now"; m < 60 -> "$m min ago"; m < 1440 -> if (m < 120) "1 hour ago" else "${m / 60} hours ago"; m < 2880 -> "Yesterday"; m < 10_080 -> "${m / 1440} days ago"; else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(t)) }
}

/** Sits with the projects when there is something newer to install. */
@Composable private fun ColumnScope.NewVersion(ed: Editor) {
    val u = ed.app.updates
    val s = u.state
    val r = when (s) { is UpdateState.Found -> s.r; is UpdateState.Ready -> s.r; is UpdateState.Loading -> s.r; is UpdateState.Installing -> s.r; is UpdateState.Failed -> s.r; else -> null } ?: return
    val job = ed.app.jobs.all.lastOrNull { it.kind == JobKind.UPDATE && it.state == JobState.RUNNING }
    Column(Modifier.fillMaxWidth().clip(Corner).background(C.Bench).padding(14.dp)) {
        Txt("Version ${r.versionName}", LocalType.current.head)
        Spacer(Modifier.height(4.dp))
        Txt(when (s) { is UpdateState.Failed -> s.why; is UpdateState.Installing -> "Installing. The app closes for a moment."; is UpdateState.Loading -> "Downloading, ${((job?.progress ?: 0f) * 100).roundToInt()}%"; else -> r.notes.firstOrNull() ?: "A new version is out." }, LocalType.current.small, color = C.Dim, lines = 5)
        if (s !is UpdateState.Loading && s !is UpdateState.Installing) { Spacer(Modifier.height(12.dp)); Slab(if (s is UpdateState.Ready) "Install" else if (s is UpdateState.Failed) "Try again" else "Update", height = 42.dp) { u.go() } }
    }
}

/** Shown once after an update. */
@Composable private fun WhatsNew(ed: Editor) {
    val set = ed.app.settings; val now = dev.clintdoes.pocketeditor.BuildConfig.VERSION_CODE
    if (set.seenVersion == now) return
    val (v, notes) = remember { ed.app.updates.notes() }
    if (set.seenVersion == 0 || notes.isEmpty() || v != dev.clintdoes.pocketeditor.BuildConfig.VERSION_NAME) { androidx.compose.runtime.SideEffect { set.seenVersion = now }; return }
    Ask("New in $v", null, "Good", null, dismiss = { set.seenVersion = now }, content = { for (n in notes) { Txt(n); Spacer(Modifier.height(8.dp)) } }) { set.seenVersion = now }
}

/** The phone closed the app in the middle of an export. Say so and offer to do it again. */
@Composable private fun CutShort(ed: Editor, cards: List<Card>) {
    val set = ed.app.settings
    if (set.unfinished.isEmpty() || ed.page != Page.HOME || ed.app.jobs.all.any { it.kind == JobKind.EXPORT && it.state == JobState.RUNNING }) return
    val c = cards.find { it.id == set.unfinished } ?: return
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var awake by remember { mutableStateOf(Awake.allowed(ctx)) }
    LifecycleResumeEffect(Unit) { awake = Awake.allowed(ctx); onPauseOrDispose {} }
    Ask("An export was cut short", "The phone closed Pocket Editor while it was making ${c.name}. The project itself is safe.", "Export again", "Not now", dismiss = { set.unfinished = "" }, content = if (awake) null else ({
        Txt("To stop this from happening, let the app keep working in the background.", LocalType.current.small, color = C.Dim)
        Spacer(Modifier.height(10.dp))
        Slab("Allow it", fill = C.Raised, ink = C.Paper, height = 44.dp) { ctx.start(Awake.ask(ctx)) }
    })) { set.unfinished = ""; ed.load(c.id) { ed.exporting = true } }
}
