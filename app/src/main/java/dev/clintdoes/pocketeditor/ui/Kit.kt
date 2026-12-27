package dev.clintdoes.pocketeditor.ui

import android.content.Context
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The look: true neutral greys around the picture, because colour is judged next to them, and colour only where it
 * means something. Yellow is the wax pencil editors marked film with: the playhead, the selection, the one main action.
 * Every kind of layer has its own leader-tape colour, so a full timeline can be read at a glance.
 */
object C {
    val Black = Color(0xFF000000)
    val Bench = Color(0xFF1C1C1C)
    val Raised = Color(0xFF2B2B2B)
    val Line = Color(0xFF404040)
    val Dim = Color(0xFFABABAB)
    val Paper = Color(0xFFFFFFFF)
    val Wax = Color(0xFFFFCB2E)
    val Red = Color(0xFFFF5A4D)
    val Overlay = Color(0xFF86ACFF)
    val Text = Color(0xFFC7ABFF)
    val Caption = Color(0xFFEDE3CC)
    val Shape = Color(0xFFFF9E7A)
    val Look = Color(0xFFFF94B8)
    val Music = Color(0xFF62CB9E)
    val Voice = Color(0xFF62CBD9)
}

/** One type family, Mona Sans, used from narrow to wide. */
class Type(private val ctx: Context) {
    private fun face(w: Int, width: Float) = FontFamily(Font("fonts/MonaSans.ttf", ctx.assets, FontWeight(w), FontStyle.Normal, FontVariation.Settings(FontVariation.weight(w), FontVariation.width(width))))
    private val body = face(460, 100f)
    val huge = TextStyle(fontFamily = face(880, 125f), fontSize = 46.sp, lineHeight = 44.sp, letterSpacing = (-.025).em)
    val title = TextStyle(fontFamily = face(800, 118f), fontSize = 24.sp, lineHeight = 28.sp, letterSpacing = (-.01).em)
    val head = TextStyle(fontFamily = face(700, 108f), fontSize = 16.sp, lineHeight = 21.sp)
    val main = TextStyle(fontFamily = body, fontSize = 15.sp, lineHeight = 21.sp)
    val small = TextStyle(fontFamily = body, fontSize = 13.sp, lineHeight = 18.sp)
    /** Under tool icons, where width is precious. */
    val tool = TextStyle(fontFamily = face(560, 86f), fontSize = 12.sp, lineHeight = 15.sp)
    val time = TextStyle(fontFamily = face(620, 96f), fontSize = 13.sp, lineHeight = 16.sp, fontFeatureSettings = "tnum")
    val button = TextStyle(fontFamily = face(760, 108f), fontSize = 15.sp, lineHeight = 20.sp)
}

val LocalType = staticCompositionLocalOf<Type> { error("no type") }
val LocalInk = compositionLocalOf { C.Paper }

/** Small physical answers from the phone. */
class Haptics(private val view: View, private val on: () -> Boolean) {
    fun tick() { if (on()) view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK) }
    fun snap() { if (on()) view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_START else HapticFeedbackConstants.KEYBOARD_TAP) }
    fun grab() { if (on()) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
    fun done() { if (on()) view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY) }
}
val LocalHaptics = staticCompositionLocalOf<Haptics> { error("no haptics") }

@Composable fun Kit(haptics: () -> Boolean, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val view = LocalView.current
    CompositionLocalProvider(LocalType provides remember { Type(ctx) }, LocalHaptics provides remember { Haptics(view, haptics) }, content = content)
}

val Corner = RoundedCornerShape(4.dp)
/** A rectangle whose left end is cut like tape at a splice. */
val SpliceShape = GenericShape { s, _ -> val k = s.height * .5f; moveTo(k, 0f); lineTo(s.width, 0f); lineTo(s.width, s.height); lineTo(0f, s.height); close() }

@Composable fun Txt(text: String, style: TextStyle = LocalType.current.main, modifier: Modifier = Modifier, color: Color = LocalInk.current, align: TextAlign? = null, lines: Int = Int.MAX_VALUE) =
    BasicText(text, modifier, style.copy(color = color, textAlign = align ?: TextAlign.Unspecified), overflow = TextOverflow.Ellipsis, maxLines = lines)

@Composable fun Ico(icon: ImageVector, modifier: Modifier = Modifier, tint: Color = LocalInk.current, size: Dp = 24.dp) =
    Image(icon, null, modifier.size(size), colorFilter = ColorFilter.tint(tint))

/** Touchable without the stock ripple: it gives slightly under the finger. */
@OptIn(ExperimentalFoundationApi::class)
@Composable fun Modifier.tap(enabled: Boolean = true, label: String? = null, hold: (() -> Unit)? = null, onTap: () -> Unit): Modifier {
    val src = remember { MutableInteractionSource() }
    val down by src.collectIsPressedAsState()
    val k by animateFloatAsState(if (down) .93f else 1f, tween(if (down) 60 else 160), label = "press")
    return this.scale(k).combinedClickable(src, null, enabled, label, Role.Button, onLongClick = hold, onClick = onTap)
}

@Composable fun IconTap(icon: ImageVector, name: String, modifier: Modifier = Modifier, enabled: Boolean = true, tint: Color = LocalInk.current, size: Dp = 24.dp, onTap: () -> Unit) =
    Box(modifier.size(44.dp).tap(enabled, name, onTap = onTap).semantics { contentDescription = name }, Alignment.Center) { Ico(icon, tint = if (enabled) tint else tint.copy(alpha = .28f), size = size) }

/** Every tool is an icon and a word. */
@Composable fun ToolButton(icon: ImageVector, name: String, modifier: Modifier = Modifier, on: Boolean = false, enabled: Boolean = true, tint: Color = C.Paper, onTap: () -> Unit) =
    Column(modifier.widthIn(min = 62.dp).height(58.dp).alpha(if (enabled) 1f else .32f).tap(enabled, onTap = onTap).padding(horizontal = 6.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Ico(icon, tint = if (on) C.Wax else tint, size = 25.dp)
        Spacer(Modifier.height(4.dp))
        Txt(name, LocalType.current.tool, color = if (on) C.Wax else tint, lines = 1, align = TextAlign.Center)
    }

@Composable fun Slab(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, fill: Color = C.Wax, ink: Color = C.Black, enabled: Boolean = true, height: Dp = 48.dp, onTap: () -> Unit) =
    Row(modifier.height(height).alpha(if (enabled) 1f else .4f).tap(enabled, onTap = onTap).clip(Corner).background(fill).padding(horizontal = 18.dp), Arrangement.Center, Alignment.CenterVertically) {
        if (icon != null) { Ico(icon, tint = ink, size = 22.dp); Spacer(Modifier.width(8.dp)) }
        Txt(text, LocalType.current.button, color = ink, lines = 1)
    }

/** A choice among a few words. */
@Composable fun Choice(text: String, on: Boolean, modifier: Modifier = Modifier, height: Dp = 36.dp, onTap: () -> Unit) =
    Box(modifier.height(height).tap(onTap = onTap).clip(Corner).background(if (on) C.Paper else C.Raised).padding(horizontal = 13.dp).semantics { selected = on }, Alignment.Center) {
        Txt(text, LocalType.current.small, color = if (on) C.Black else C.Paper, lines = 1)
    }

@Composable fun <T> Choices(list: List<Pair<T, String>>, now: T, modifier: Modifier = Modifier, pick: (T) -> Unit) =
    LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
        itemsIndexed(list) { _, (v, n) -> Choice(n, v == now) { pick(v) } }
    }

/** Section names over a list of pictures. */
@Composable fun Tabs(names: List<String>, now: Int, modifier: Modifier = Modifier, pick: (Int) -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(now) { state.animateScrollToItem((now - 1).coerceAtLeast(0)) }
    LazyRow(modifier.height(40.dp), state, contentPadding = PaddingValues(horizontal = 8.dp)) {
        itemsIndexed(names) { i, n ->
            Column(Modifier.height(40.dp).tap(onTap = { pick(i) }).padding(horizontal = 10.dp).semantics { selected = i == now }, Arrangement.Center, Alignment.CenterHorizontally) {
                Txt(n, LocalType.current.small, color = if (i == now) C.Paper else C.Dim, lines = 1)
                Spacer(Modifier.height(4.dp))
                Box(Modifier.size(18.dp, 2.dp).background(if (i == now) C.Wax else Color.Transparent))
            }
        }
    }
}

/**
 * A slider that shows where neutral is and lets go of nothing: [change] runs while moving, [done] once at the end.
 * Double tap goes back to neutral.
 */
@Composable fun Dial(name: String?, value: Float, range: ClosedFloatingPointRange<Float>, modifier: Modifier = Modifier, neutral: Float? = null, show: (Float) -> String = { "${(it * 100).roundToInt()}" }, change: (Float) -> Unit, done: () -> Unit = {}) {
    val haptics = LocalHaptics.current
    val cb by rememberUpdatedState(change)
    val end by rememberUpdatedState(done)
    val now by rememberUpdatedState(value)
    val home = neutral ?: range.start
    val span = range.endInclusive - range.start
    Row(modifier.fillMaxWidth().height(44.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        if (name != null) Txt(name, LocalType.current.small, Modifier.width(84.dp), C.Dim, lines = 1)
        Canvas(Modifier.weight(1f).height(44.dp)
            .semantics { contentDescription = name ?: "Amount"; progressBarRangeInfo = ProgressBarRangeInfo(value, range); setProgress { cb(it.coerceIn(range)); end(); true } }
            .pointerInput(range, home) { detectTapGestures(onDoubleTap = { cb(home); end(); haptics.snap() }) }
            .pointerInput(range, home) {
                awaitEachGesture {
                    val d = awaitFirstDown(requireUnconsumed = false)
                    var x0 = 0f
                    val s = awaitHorizontalTouchSlopOrCancellation(d.id) { c, over -> c.consume(); x0 = over } ?: return@awaitEachGesture
                    var v = now; var free = v + x0 / size.width * span
                    fun put(n: Float) {
                        // A small pull towards neutral makes it easy to find again.
                        val near = neutral != null && abs(n - home) < span * .018f
                        val q = (if (near) home else n).coerceIn(range)
                        if (q != v) { if (q == home || q == range.start || q == range.endInclusive) haptics.tick(); v = q; cb(q) }
                    }
                    put(free)
                    horizontalDrag(s.id) { c -> free += (c.position.x - c.previousPosition.x) / size.width * span; free = free.coerceIn(range); c.consume(); put(free) }
                    end()
                }
            }) {
            val y = size.height / 2
            val pad = 3.dp.toPx()
            fun x(v: Float) = pad + (v - range.start) / span * (size.width - pad * 2)
            drawLine(C.Line, Offset(pad, y), Offset(size.width - pad, y), 2.dp.toPx())
            if (neutral != null && neutral > range.start) drawLine(C.Dim, Offset(x(home), y - 5.dp.toPx()), Offset(x(home), y + 5.dp.toPx()), 1.5.dp.toPx())
            drawLine(C.Wax, Offset(x(home), y), Offset(x(value.coerceIn(range)), y), 3.dp.toPx())
            drawRoundRect(C.Paper, Offset(x(value.coerceIn(range)) - 3.dp.toPx(), y - 11.dp.toPx()), Size(6.dp.toPx(), 22.dp.toPx()), CornerRadius(2.dp.toPx()))
        }
        Txt(show(value), LocalType.current.time, Modifier.width(52.dp), align = TextAlign.End, lines = 1)
    }
}

@Composable fun Toggle(name: String, on: Boolean, modifier: Modifier = Modifier, about: String? = null, enabled: Boolean = true, set: (Boolean) -> Unit) =
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp).alpha(if (enabled) 1f else .4f).tap(enabled) { set(!on) }.padding(horizontal = 16.dp, vertical = 6.dp).semantics { role = Role.Switch; toggleableState = ToggleableState(on) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Txt(name); if (about != null) Txt(about, LocalType.current.small, color = C.Dim) }
        Spacer(Modifier.width(12.dp))
        val k by animateFloatAsState(if (on) 1f else 0f, tween(140), label = "toggle")
        Canvas(Modifier.size(42.dp, 24.dp)) {
            drawRoundRect(if (on) C.Wax else C.Line, cornerRadius = CornerRadius(4.dp.toPx()))
            drawRoundRect(if (on) C.Black else C.Paper, Offset(4.dp.toPx() + k * 18.dp.toPx(), 4.dp.toPx()), Size(16.dp.toPx(), 16.dp.toPx()), CornerRadius(2.dp.toPx()))
        }
    }

/** A picture with a name, as used for filters, effects and transitions. */
@Composable fun Tile(name: String, on: Boolean, image: ImageBitmap?, modifier: Modifier = Modifier, width: Dp = 68.dp, height: Dp = 84.dp, content: @Composable BoxScope.() -> Unit = {}, onTap: () -> Unit) =
    Column(modifier.width(width).tap(onTap = onTap).semantics { selected = on }) {
        Box(Modifier.size(width, height).clip(Corner).background(C.Raised).border(if (on) 2.5.dp else 0.dp, if (on) C.Wax else Color.Transparent, Corner), Alignment.Center) {
            if (image != null) Image(image, null, Modifier.fillMaxSize().padding(if (on) 2.5.dp else 0.dp), contentScale = ContentScale.Crop)
            content()
        }
        Spacer(Modifier.height(5.dp))
        Txt(name, LocalType.current.tool, Modifier.fillMaxWidth(), if (on) C.Wax else C.Paper, TextAlign.Center, 1)
    }

@Composable fun Field(value: String, change: (String) -> Unit, modifier: Modifier = Modifier, hint: String = "", single: Boolean = false, focus: Boolean = false, done: () -> Unit = {}) {
    val ask = remember { FocusRequester() }
    if (focus) LaunchedEffect(Unit) { ask.requestFocus() }
    // The cursor starts after the text that is already there, ready to correct the last word.
    var typed by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val now = if (typed.text == value) typed else TextFieldValue(value, TextRange(value.length))
    BasicTextField(now, { typed = it; if (it.text != value) change(it.text) }, modifier.focusRequester(ask).fillMaxWidth().clip(Corner).background(C.Raised).padding(horizontal = 14.dp, vertical = 12.dp), textStyle = LocalType.current.main.copy(color = C.Paper), cursorBrush = SolidColor(C.Wax),
        singleLine = single, maxLines = 4, keyboardOptions = KeyboardOptions(imeAction = if (single) ImeAction.Done else ImeAction.Default), keyboardActions = KeyboardActions(onDone = { done() }),
        decorationBox = { inner -> Box { if (value.isEmpty()) Txt(hint, color = C.Dim); inner() } })
}

/** A question that needs an answer before going on. */
@Composable fun Ask(title: String, body: String?, yes: String, no: String? = "Cancel", danger: Boolean = false, dismiss: () -> Unit, content: (@Composable ColumnScope.() -> Unit)? = null, act: () -> Unit) = Dialog(dismiss) {
    CompositionLocalProvider(LocalInk provides C.Paper) {
        Column(Modifier.fillMaxWidth().clip(Corner).background(C.Bench).padding(20.dp)) {
            Txt(title, LocalType.current.title)
            if (body != null) { Spacer(Modifier.height(8.dp)); Txt(body, color = C.Dim) }
            if (content != null) { Spacer(Modifier.height(14.dp)); content() }
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.End)) {
                if (no != null) Slab(no, fill = C.Raised, ink = C.Paper, height = 44.dp, onTap = dismiss)
                Slab(yes, fill = if (danger) C.Red else C.Wax, height = 44.dp, onTap = act)
            }
        }
    }
}

@Composable fun Rule(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(1.dp).background(C.Line, RectangleShape))
@Composable fun RowScope.Gap() = Spacer(Modifier.weight(1f))

fun clock(ms: Long, tenths: Boolean = true): String { val m = ms / 60000; val s = ms / 1000 % 60; return if (tenths) "%d:%02d.%d".format(m, s, ms / 100 % 10) else "%d:%02d".format(m, s) }

/** Opens something outside the app. False when nothing on the phone can. */
fun Context.start(i: android.content.Intent): Boolean = runCatching { startActivity(i) }.isSuccess
