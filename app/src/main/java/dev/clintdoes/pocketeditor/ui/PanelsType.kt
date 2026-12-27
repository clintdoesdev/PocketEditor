package dev.clintdoes.pocketeditor.ui

import android.graphics.Bitmap
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.clintdoes.pocketeditor.App
import dev.clintdoes.pocketeditor.core.Align
import dev.clintdoes.pocketeditor.core.Caption
import dev.clintdoes.pocketeditor.core.CaptionStyle
import dev.clintdoes.pocketeditor.core.ShapeKind
import dev.clintdoes.pocketeditor.core.ShapeLayer
import dev.clintdoes.pocketeditor.core.Srt
import dev.clintdoes.pocketeditor.core.TextLayer
import dev.clintdoes.pocketeditor.core.TextStyle
import dev.clintdoes.pocketeditor.core.Word
import dev.clintdoes.pocketeditor.core.WordFocus
import dev.clintdoes.pocketeditor.data.Tools
import dev.clintdoes.pocketeditor.engine.FontBook
import dev.clintdoes.pocketeditor.engine.FontDef
import dev.clintdoes.pocketeditor.engine.TypeSetter
import dev.clintdoes.pocketeditor.work.JobKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Small pictures of type, drawn by the same code that draws it on the video. */
private object Specimens {
    private val made = LruCache<Any, ImageBitmap>(160)
    @Composable fun of(key: Any, make: (TypeSetter) -> Bitmap): ImageBitmap? =
        produceState(made.get(key), key) { if (value == null) value = withContext(Dispatchers.Default) { runCatching { make(TypeSetter(App.me.fonts)).asImageBitmap() }.getOrNull() }?.also { made.put(key, it) } }.value
}

@Composable private fun Specimen(key: Any, modifier: Modifier = Modifier, make: (TypeSetter) -> Bitmap) { Specimens.of(key, make)?.let { Image(it, null, modifier, contentScale = ContentScale.Fit) } }

// ---- text ----

@Composable fun TextPanel(ed: Editor) {
    val l = ed.project.layer(ed.sel) as? TextLayer ?: return
    var tab by remember { mutableIntStateOf(0) }
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val focus = LocalFocusManager.current
    val ask = remember { FocusRequester() }
    val fresh = remember { l.text == "Your text" }
    // Typing is live but becomes a single undo step.
    var box by remember(l.id) { mutableStateOf(if (fresh) "" else l.text) }
    LaunchedEffect(l.text) { if (l.text != box && !(box.isEmpty() && l.text == "Your text")) box = l.text }
    LaunchedEffect(Unit) { if (fresh) { kotlinx.coroutines.delay(60); runCatching { ask.requestFocus() } } }
    LaunchedEffect(typing) { if (!typing) ed.commit() }
    fun st(live: Boolean = false, f: (TextStyle) -> TextStyle) = ed.text(live) { it.copy(style = f(it.style)) }
    PanelFrame("Text", ed, scrub = false, small = typing) {
        // The field keeps its place in the layout while the keyboard comes and goes, so it never loses the cursor.
        Row(Modifier.fillMaxWidth().padding(horizontal = if (typing) 10.dp else 16.dp, vertical = if (typing) 10.dp else 0.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Field(box, { v -> box = v; ed.text(true) { it.copy(text = v.ifEmpty { "Your text" }) } }, Modifier.weight(1f).focusRequester(ask).onFocusChanged { if (!it.isFocused) ed.commit() }, hint = "Type your text")
            if (typing) Box(Modifier.size(46.dp).tap(label = "Done typing", onTap = { focus.clearFocus() }).clip(Corner).background(C.Wax), Alignment.Center) { Ico(Icons.Check, tint = C.Black) }
        }
        if (typing) return@PanelFrame
        Tabs(listOf("Looks", "Font", "Colour", "Outline", "Glow", "Box", "Layout"), tab, Modifier.padding(top = 4.dp)) { tab = it }
        when (tab) {
            0 -> LazyVerticalGrid(GridCells.Fixed(4), Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 6.dp, 16.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                items(TextLooks.all, key = { it.id }) { k -> val on = l.style.copy(align = k.style.align) == k.style
                    Box(Modifier.height(54.dp).tap(label = k.name, onTap = { ed.text { it.copy(style = k.style.copy(align = it.style.align)) } }).clip(Corner).background(Color(0xFF5B5B5B)).border(if (on) 2.dp else 0.dp, if (on) C.Wax else Color.Transparent, Corner).padding(5.dp), Alignment.Center) { Specimen("look:${k.id}") { t -> t.text(k.name, k.style.copy(size = .3f), 200f, 2000f, 1.2f).bitmap } }
                }
            }
            1 -> Fonts(ed, l.style.font) { f -> st { it.copy(font = f) } }
            2 -> Scrolling {
                Colors(l.style.color) { c, live -> st(live) { it.copy(color = c) } }
                Note("Blend into a second colour")
                Colors(l.style.color2, none = "Flat", clear = { st { it.copy(color2 = null) } }) { c, live -> st(live) { it.copy(color2 = c) } }
            }
            3 -> Outline(l.style, ::st) { ed.commit() }
            4 -> Glow(l.style, ::st) { ed.commit() }
            5 -> Boxed(l.style, ::st) { ed.commit() }
            else -> Scrolling {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(6.dp)) {
                    for ((a, i, n) in listOf(Triple(Align.LEFT, Icons.AlignLeft, "Left"), Triple(Align.CENTER, Icons.AlignCenter, "Centre"), Triple(Align.RIGHT, Icons.AlignRight, "Right"))) Box(Modifier.size(46.dp, 36.dp).tap(label = n, onTap = { st { it.copy(align = a) } }).clip(Corner).background(if (l.style.align == a) C.Paper else C.Raised), Alignment.Center) { Ico(i, tint = if (l.style.align == a) C.Black else C.Paper, size = 21.dp) }
                    Choice("Capitals", l.style.upper) { st { it.copy(upper = !it.upper) } }
                    Choice("Slant", l.style.slant) { st { it.copy(slant = !it.slant) } }
                }
                Dial("Size", l.style.size, .02f..(.4f), show = { "${(it * 1000).roundToInt()}" }, change = { v -> st(true) { it.copy(size = v) } }) { ed.commit() }
                Dial("Letters", l.style.spacing, -.1f..(.6f), neutral = 0f, change = { v -> st(true) { it.copy(spacing = v) } }) { ed.commit() }
                Dial("Lines", l.style.leading, .6f..2f, neutral = 1.05f, change = { v -> st(true) { it.copy(leading = v) } }) { ed.commit() }
            }
        }
    }
}

@Composable private fun ColumnScope.Outline(s: TextStyle, st: (Boolean, (TextStyle) -> TextStyle) -> Unit, done: () -> Unit) = Scrolling {
    Dial("Outline", s.stroke, 0f..(.5f), show = { "${(it * 200).roundToInt()}" }, change = { v -> st(true) { it.copy(stroke = v) } }, done = done)
    if (s.stroke > 0) Colors(s.strokeColor) { c, live -> st(live) { it.copy(strokeColor = c) } }
    Dial("Shadow", s.shadow, 0f..1f, change = { v -> st(true) { it.copy(shadow = v) } }, done = done)
    if (s.shadow > 0) { Dial("Softness", s.shadowBlur, 0f..1f, change = { v -> st(true) { it.copy(shadowBlur = v) } }, done = done); Colors(s.shadowColor) { c, live -> st(live) { it.copy(shadowColor = c) } } }
}
@Composable private fun ColumnScope.Glow(s: TextStyle, st: (Boolean, (TextStyle) -> TextStyle) -> Unit, done: () -> Unit) = Scrolling {
    Dial("Glow", s.glow, 0f..1f, change = { v -> st(true) { it.copy(glow = v) } }, done = done)
    Colors(s.glowColor) { c, live -> st(live) { it.copy(glowColor = c, glow = if (it.glow == 0f) .6f else it.glow) } }
}
@Composable private fun ColumnScope.Boxed(s: TextStyle, st: (Boolean, (TextStyle) -> TextStyle) -> Unit, done: () -> Unit) = Scrolling {
    Colors(s.box, none = "None", clear = { st(false) { it.copy(box = null) } }) { c, live -> st(live) { it.copy(box = c) } }
    if (s.box != null) {
        Dial("Opacity", (s.box!! ushr 24) / 255f, .05f..1f, change = { v -> st(true) { it.copy(box = (it.box!! and 0xFFFFFF) or ((v * 255).toInt() shl 24)) } }, done = done)
        Dial("Rounding", s.boxRound, 0f..(.8f), change = { v -> st(true) { it.copy(boxRound = v) } }, done = done)
        Dial("Padding", s.boxPad, .05f..1.2f, change = { v -> st(true) { it.copy(boxPad = v) } }, done = done)
    }
}

@Composable private fun ColumnScope.Fonts(ed: Editor, now: String, pick: (String) -> Unit) {
    val book = ed.app.fonts
    val groups = remember(book.mine) { FontBook.all.map { it.group }.distinct() + "Yours" }
    var g by remember { mutableIntStateOf(groups.indexOf((FontBook.all + book.mine).find { it.id == now }?.group).coerceAtLeast(0)) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) read(ed, u) { n, b -> val id = book.add(n, b); if (id == null) ed.message = "That is not a font file. Use a .ttf or .otf file." else pick(id) } }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 3.dp), Arrangement.spacedBy(6.dp)) { groups.forEachIndexed { i, n -> Choice(n, g == i, height = 32.dp) { g = i } } }
    LazyVerticalGrid(GridCells.Fixed(3), Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 6.dp, 16.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        if (g == groups.lastIndex) item { Row(Modifier.height(44.dp).tap(onTap = { open.open(ed, arrayOf("*/*")) }).clip(Corner).background(C.Raised), Arrangement.Center, Alignment.CenterVertically) { Ico(Icons.Add, size = 20.dp); Spacer(Modifier.width(4.dp)); Txt("Add a font", LocalType.current.small) } }
        items((if (g == groups.lastIndex) book.mine else FontBook.all.filter { it.group == groups[g] }), key = { it.id }) { f: FontDef ->
            val on = f.id == now; val face = remember(f.id) { FontFamily(book.face(f.id)) }
            Box(Modifier.height(44.dp).tap(onTap = { pick(f.id) }).clip(Corner).background(if (on) C.Paper else C.Raised).padding(horizontal = 6.dp), Alignment.Center) {
                androidx.compose.foundation.text.BasicText(f.name, style = LocalType.current.main.copy(fontFamily = face, color = if (on) C.Black else C.Paper), maxLines = 1, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(9.sp, 15.sp, .5.sp))
            }
        }
    }
}

// ---- shapes ----

@Composable fun ShapesPanel(ed: Editor) = PanelFrame("Shapes", ed) {
    LazyVerticalGrid(GridCells.Fixed(4), Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 6.dp, 16.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(ShapeKind.entries) { k ->
            Column(Modifier.tap(onTap = { ed.addShape(k); ed.panel = null }), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height(58.dp).clip(Corner).background(C.Raised).padding(10.dp), Alignment.Center) { Specimen("shape:$k") { t -> t.shape(k, if (k == ShapeKind.TIMER) -1 else 0xFFFFCB2E.toInt(), .5f, 220f, 1f, 1f, .6f, 12_300, 2400).bitmap.let { b -> if (k == ShapeKind.PROGRESS) Bitmap.createScaledBitmap(b, 220, 14, true) else b } } }
                Spacer(Modifier.height(4.dp)); Txt(k.title, LocalType.current.tool, lines = 1)
            }
        }
    }
}

private val ShapeKind.title get() = when (this) { ShapeKind.CURVED_ARROW -> "Curved arrow"; ShapeKind.PROGRESS -> "Progress bar"; ShapeKind.BUBBLE -> "Speech"; ShapeKind.HIGHLIGHT -> "Highlighter"; else -> name.lowercase().replaceFirstChar { it.uppercase() } }

@Composable fun ShapePanel(ed: Editor) {
    val l = ed.project.layer(ed.sel) as? ShapeLayer ?: return
    PanelFrame(l.kind.title, ed) {
        Scrolling {
            Colors(l.color) { c, live -> ed.shape(live) { it.copy(color = c) } }
            if (l.kind !in setOf(ShapeKind.HIGHLIGHT, ShapeKind.BURST, ShapeKind.BUBBLE, ShapeKind.PROGRESS, ShapeKind.TIMER)) Dial("Thickness", l.thick, 0f..1f, change = { v -> ed.shape(true) { it.copy(thick = v) } }) { ed.commit() }
            ed.place?.let { p -> Dial("Size", p.scale, .1f..3f, change = { v -> ed.place?.let { ed.place(true, it.copy(scale = v)) } }) { ed.commit() } }
            if (l.kind !in setOf(ShapeKind.PROGRESS, ShapeKind.TIMER, ShapeKind.COUNTDOWN)) Toggle("Draw it on", l.drawOn, about = "Appears as if drawn by hand.") { v -> ed.shape { it.copy(drawOn = v) }; ed.play(l.atMs.toDouble(), min(l.endMs, l.atMs + 1200).toDouble()) }
        }
    }
}

// ---- captions ----

private val SAMPLE = Caption("sample", listOf(Word("make", 0, 300), Word("it", 300, 500), Word("pop", 500, 900)))

@Composable fun CaptionsPanel(ed: Editor) {
    val p = ed.project
    val job = ed.job?.takeIf { it.kind == JobKind.CAPTIONS }
    val down = ed.job?.takeIf { it.kind == JobKind.TOOL }
    val srt = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) ed.importSrt(u) }
    val out = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { u -> if (u != null) runCatching { ed.app.contentResolver.openOutputStream(u)!!.use { it.write(Srt.write(p.captions).toByteArray()) } }.onSuccess { ed.message = "Captions saved." }.onFailure { ed.message = "The captions could not be saved there." } }
    if (job != null || down != null) { PanelFrame("Captions", ed) { val j = (job ?: down)!!
        Meter(j.progress, (if (job != null) "Listening and writing" else "Downloading ${j.name.lowercase()}, only needed once") + ", ${(j.progress * 100).roundToInt()}%")
        Note(if (job != null) "This happens on your phone. You can switch apps, a notification will tell you when it is done." else "After this it works without internet.")
        Row(Modifier.padding(16.dp, 6.dp)) { Slab("Cancel", fill = C.Raised, ink = C.Paper, height = 42.dp) { ed.app.jobs.stop(j) } } }; return }
    if (p.captions.isEmpty()) {
        val s = ed.app.settings
        var um by remember { mutableStateOf(false) }
        PanelFrame("Captions", ed) {
            Scrolling {
                Note("What language is spoken?")
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(6.dp)) { Choice("English", s.captionLanguage == "english") { s.captionLanguage = "english" }; Choice("Another language", s.captionLanguage != "english") { s.captionLanguage = "world" } }
                val world = s.captionLanguage != "english"
                Note(if (world) "Knows over 1,600 languages, with Yoruba, Igbo, Hausa and Pidgin among them. It writes without punctuation." else "Writes punctuation and capitals too.")
                Toggle("Keep um and uh", um) { um = it }
                Row(Modifier.padding(16.dp, 8.dp), Arrangement.spacedBy(8.dp)) { Slab("Write captions", icon = Icons.Captions) { ed.makeCaptions(world, um) }; Slab("Open .srt", fill = C.Raised, ink = C.Paper) { srt.open(ed, arrayOf("*/*")) } }
                val t = if (world) Tools.WORLD else Tools.ENGLISH
                if (!ed.app.tools.has(t)) Note("The first time needs a download of ${t.size / 1_000_000} MB.")
            }
        }
        return
    }
    var tab by remember { mutableIntStateOf(0) }
    val c = p.captionStyle
    PanelFrame("Captions", ed) {
        Tabs(listOf("Looks", "Font", "Colour", "Outline", "Layout", "More"), tab) { tab = it }
        fun st(live: Boolean = false, f: (TextStyle) -> TextStyle) = ed.captionStyle(live) { it.copy(text = f(it.text)) }
        when (tab) {
            0 -> LazyVerticalGrid(GridCells.Fixed(3), Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 6.dp, 16.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Column(Modifier.height(60.dp).tap(onTap = { ed.panel = Panel.CAPTION_LIST }).clip(Corner).background(C.Paper), Arrangement.Center, Alignment.CenterHorizontally) { Ico(Icons.Edit, tint = C.Black, size = 22.dp); Txt("Edit words", LocalType.current.small, color = C.Black) } }
                items(CaptionLooks.all) { (name, s) -> val on = s.preset == c.preset
                    Box(Modifier.height(60.dp).tap(label = name, onTap = { ed.captionStyle { k -> s.copy(y = k.y.takeIf { k.preset != "bigword" } ?: s.y) } }).clip(Corner).background(Color(0xFF5B5B5B)).border(if (on) 2.dp else 0.dp, if (on) C.Wax else Color.Transparent, Corner).padding(6.dp), Alignment.Center) {
                        Specimen("cap:${s.preset}") { t -> val one = s.focus == WordFocus.ONE_BY_ONE; val w = if (one) SAMPLE.copy(words = SAMPLE.words.takeLast(1)) else SAMPLE; t.text(w.text, s.text.copy(size = .2f), 260f, 2000f, 1f, cap = s, words = w, now = if (one) 0 else 1).bitmap }
                    }
                }
            }
            1 -> Fonts(ed, c.text.font) { f -> st { it.copy(font = f) } }
            2 -> Scrolling {
                Note("Words"); Colors(c.text.color) { v, live -> st(live) { it.copy(color = v) } }
                if (c.focus != WordFocus.NONE && c.focus != WordFocus.ONE_BY_ONE) { Note("Word being spoken"); Colors(c.focusColor) { v, live -> ed.captionStyle(live) { it.copy(focusColor = v) } } }
                Note("Words you mark as important"); Colors(c.strongColor) { v, live -> ed.captionStyle(live) { it.copy(strongColor = v) } }
                Note("Box"); Colors(c.text.box, none = "None", clear = { st { it.copy(box = null) } }) { v, live -> st(live) { it.copy(box = v) } }
            }
            3 -> Outline(c.text, ::st) { ed.commit() }
            4 -> Scrolling {
                Spacer(Modifier.height(4.dp))
                Choices(listOf(WordFocus.COLOR to "Colour", WordFocus.BOX to "Box", WordFocus.GROW to "Grow", WordFocus.UNDERLINE to "Underline", WordFocus.ONE_BY_ONE to "One word", WordFocus.BUILD to "Build up", WordFocus.NONE to "Off"), c.focus) { f -> ed.captionStyle { it.copy(focus = f) } }
                Dial("Size", c.text.size, .03f..(.25f), show = { "${(it * 1000).roundToInt()}" }, change = { v -> st(true) { it.copy(size = v) } }) { ed.commit() }
                Dial("Height", 1 - c.y, .05f..(.95f), change = { v -> ed.captionStyle(true) { it.copy(y = 1 - v) } }) { ed.commit() }
                Dial("Words", c.maxWords.toFloat(), 1f..9f, show = { "${it.roundToInt()}" }, change = { v -> ed.captionStyle(true) { it.copy(maxWords = v.roundToInt()) } }) { ed.commit() }
                Toggle("Pop in", c.pop) { v -> ed.captionStyle { it.copy(pop = v) } }
                Toggle("Capitals", c.text.upper) { v -> st { it.copy(upper = v) } }
            }
            else -> Scrolling {
                Row(Modifier.padding(16.dp, 8.dp), Arrangement.spacedBy(8.dp)) { Slab("Save .srt", icon = Icons.Save, fill = C.Raised, ink = C.Paper, height = 44.dp) { out.open(ed, "${p.name}.srt") }; Slab("Write again", icon = Icons.Reset, fill = C.Raised, ink = C.Paper, height = 44.dp) { ed.makeCaptions(ed.app.settings.captionLanguage != "english", false) } }
                Row(Modifier.padding(horizontal = 16.dp)) { Slab("Remove all captions", icon = Icons.Delete, fill = C.Raised, ink = C.Paper, height = 44.dp) { ed.commit(p.copy(captions = emptyList())) } }
            }
        }
    }
}

/** Every caption as a line that can be corrected. Follows the video, and the video follows it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable fun CaptionListPanel(ed: Editor) {
    val list = ed.project.captions
    val state = rememberLazyListState(list.indexOfFirst { it.id == ed.sel }.takeIf { it >= 0 } ?: list.indexOfLast { it.atMs <= ed.now }.coerceAtLeast(0))
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var editing by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(typing) { if (!typing) editing = null }
    LaunchedEffect(ed.sel) { val i = list.indexOfFirst { it.id == ed.sel }; if (i >= 0 && state.layoutInfo.visibleItemsInfo.none { it.index == i && it.offset >= 0 }) state.animateScrollToItem(i) }
    PanelFrame("Edit words", ed, scrub = !typing, close = { ed.panel = Panel.CAPTIONS }) {
        LazyColumn(Modifier.weight(1f), state) {
            itemsIndexed(list, key = { _, c -> c.id }) { i, c ->
                val on = c.id == ed.sel
                Column(Modifier.fillMaxWidth().background(if (on) C.Raised else Color.Transparent).tap(onTap = { ed.pick(c.id); ed.scrub(c.atMs + minOf(200, (c.endMs - c.atMs) / 2).toDouble(), false) }).padding(16.dp, 9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Txt(clock(c.atMs), LocalType.current.time, Modifier.width(58.dp), C.Dim)
                        if (editing == c.id) {
                            var t by remember { mutableStateOf(c.text) }
                            val ask = remember { FocusRequester() }
                            LaunchedEffect(Unit) { ask.requestFocus() }
                            Field(t, { t = it }, Modifier.weight(1f).focusRequester(ask).onFocusChanged { f -> if (!f.isFocused && t != c.text && editing == null) ed.retext(c.id, t) }, single = true, hint = "Leave empty to delete") { ed.retext(c.id, t); editing = null }
                        } else FlowRow(Modifier.weight(1f), Arrangement.spacedBy(5.dp), Arrangement.spacedBy(4.dp)) {
                            c.words.forEachIndexed { w, x -> Box(Modifier.heightIn(min = 26.dp).then(if (on) Modifier.tap(onTap = { ed.strong(c.id, w) }) else Modifier), Alignment.Center) { Txt(x.text, color = if (x.strong) Color(ed.project.captionStyle.strongColor) else C.Paper) } }
                        }
                    }
                    if (on && editing == null) {
                        Row(Modifier.padding(start = 50.dp, top = 6.dp), Arrangement.spacedBy(6.dp)) {
                            Choice("Edit", true, height = 32.dp) { ed.preview.pause(); editing = c.id }
                            if (c.words.size > 1) Choice("Split", false, height = 32.dp) { val n = c.words.indexOfLast { it.startMs <= ed.now }.takeIf { it in 1 until c.words.size } ?: (c.words.size / 2); ed.splitCaption(c.id, n) }
                            if (i < list.lastIndex) Choice("Join next", false, height = 32.dp) { ed.joinCaption(c.id) }
                            Choice("Delete", false, height = 32.dp) { ed.remove() }
                        }
                        Txt("Tap a word to make it stand out.", LocalType.current.small, Modifier.padding(start = 58.dp, top = 6.dp), C.Dim)
                    }
                }
            }
        }
    }
}
