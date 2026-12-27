package dev.clintdoes.pocketeditor.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json
import java.util.UUID

/*
 * The whole document model. Everything is immutable: an edit makes a new Project, so undo is just a
 * list of old ones and the renderer can read a snapshot from another thread without locks.
 *
 * Times are milliseconds. "Source" time is inside the original file, "timeline" time is in the edit.
 * Positions are fractions of the frame: (0.5, 0.5) is the centre. Sizes are fractions of the short side.
 */

fun newId(): String = UUID.randomUUID().toString().take(8)

/** Shortest thing the timeline will hold. */
const val MIN_MS = 100L

@Serializable enum class MediaKind { VIDEO, PHOTO }

@Serializable data class Media(
    val uri: String,
    val kind: MediaKind,
    val durMs: Long,
    val w: Int,
    val h: Int,
    val sound: Boolean = false,
    val name: String = "",
) {
    val ratio: Float get() = if (h == 0) 1f else w.toFloat() / h
}

@Serializable enum class Backdrop { COLOR, BLUR }

@Serializable data class CanvasSpec(
    val w: Int = 9,
    val h: Int = 16,
    val backdrop: Backdrop = Backdrop.COLOR,
    val color: Int = 0xFF000000.toInt(),
    val blur: Float = .6f,
) {
    val ratio: Float get() = w.toFloat() / h
}

// ---- looks ----

/** Sliders run -1..1 unless noted. All are neutral at 0. */
@Serializable data class Adjust(
    val exposure: Float = 0f, val contrast: Float = 0f, val saturation: Float = 0f, val vibrance: Float = 0f,
    val warmth: Float = 0f, val tint: Float = 0f, val highlights: Float = 0f, val shadows: Float = 0f,
    val whites: Float = 0f, val blacks: Float = 0f, val fade: Float = 0f, val hue: Float = 0f,
    val sharpen: Float = 0f, val clarity: Float = 0f, val vignette: Float = 0f, val grain: Float = 0f,
    /** Eight colour bands (red, orange, yellow, green, aqua, blue, purple, pink), each hue, saturation, light. */
    val bands: List<Float> = emptyList(),
    /** Tone curves as x,y pairs for master, red, green and blue. Empty means straight. */
    val curves: List<List<Float>> = emptyList(),
) {
    val touchesColor: Boolean
        get() = copy(sharpen = 0f, clarity = 0f, vignette = 0f, grain = 0f) != NONE
    companion object { val NONE = Adjust() }
}

@Serializable data class Fx(
    val id: String,
    val amount: Float = .7f,
    val speed: Float = .5f,
    val size: Float = .5f,
    /** Pulse with the beats marked on the music. */
    val onBeat: Boolean = false,
)

@Serializable data class Look(
    val filter: String? = null,
    val filterMix: Float = 1f,
    val adjust: Adjust = Adjust.NONE,
    val fx: List<Fx> = emptyList(),
) { companion object { val NONE = Look() } }

// ---- placement and motion ----

@Serializable data class Place(
    val x: Float = .5f, val y: Float = .5f, val scale: Float = 1f, val rot: Float = 0f, val alpha: Float = 1f,
    val flipX: Boolean = false, val flipY: Boolean = false,
)

@Serializable enum class Ease { LINEAR, IN, OUT, IN_OUT, OVERSHOOT, HOLD }

/** One keyframe holds the whole pose. [t] is source time for clips and time since the start for text and shapes. */
@Serializable data class Key(
    val t: Long, val x: Float, val y: Float, val scale: Float, val rot: Float, val alpha: Float,
    val ease: Ease = Ease.IN_OUT,
)

@Serializable data class Motion(
    val enter: String? = null, val enterMs: Long = 500,
    val exit: String? = null, val exitMs: Long = 500,
    val loop: String? = null, val loopMs: Long = 1200,
)

/** Kept part of the picture, as fractions, after [quarter] turns of 90 degrees. */
@Serializable data class Crop(
    val l: Float = 0f, val t: Float = 0f, val r: Float = 1f, val b: Float = 1f,
    val quarter: Int = 0, val tilt: Float = 0f,
) {
    val isNone: Boolean get() = this == NONE
    companion object { val NONE = Crop() }
}

@Serializable enum class MaskShape { SPLIT, BAND, CIRCLE, BOX, HEART, STAR }

@Serializable data class Mask(
    val shape: MaskShape, val x: Float = .5f, val y: Float = .5f, val w: Float = .5f, val h: Float = .5f,
    val rot: Float = 0f, val feather: Float = .04f, val round: Float = 0f, val invert: Boolean = false,
)

@Serializable data class Chroma(val color: Int, val reach: Float = .35f, val soft: Float = .2f, val spill: Float = .6f)

@Serializable enum class Blend { NORMAL, MULTIPLY, SCREEN, OVERLAY, SOFT_LIGHT, ADD, DARKEN, LIGHTEN, DIFFERENCE }

@Serializable data class Frame(
    /** Corner rounding 0..1 of the short side, then border width and colour. */
    val round: Float = 0f, val border: Float = 0f, val borderColor: Int = -1, val shadow: Float = 0f,
)

@Serializable data class Transition(val id: String, val ms: Long = 500)

/** x is the position inside the clip 0..1, y the speed there (0.1 to 10). */
@Serializable data class CurvePoint(val x: Float, val y: Float)

@Serializable data class Sound(
    val volume: Float = 1f, val fadeInMs: Long = 0, val fadeOutMs: Long = 0,
    val clean: Boolean = false,
    val voice: String? = null,
    /** Music only: dip while someone is talking. */
    val duck: Boolean = false,
)

// ---- things on the timeline ----

@Serializable data class Origin(val media: Media, val inMs: Long, val outMs: Long)

@Serializable data class Clip(
    val id: String,
    val media: Media,
    val inMs: Long,
    val outMs: Long,
    val speed: Float = 1f,
    val curve: List<CurvePoint> = emptyList(),
    val keepPitch: Boolean = true,
    /** Set when [media] is a backwards copy: what it was made from, so it can be turned round again. */
    val origin: Origin? = null,
    val sound: Sound = Sound(),
    val place: Place = Place(),
    val crop: Crop = Crop.NONE,
    val keys: List<Key> = emptyList(),
    val motion: Motion = Motion(),
    val smear: Boolean = false,
    val look: Look = Look.NONE,
    val mask: Mask? = null,
    val chroma: Chroma? = null,
    /** File of person masks made by the cutout tool. */
    val cutout: String? = null,
    val blend: Blend = Blend.NORMAL,
    val frame: Frame = Frame(),
    /** Into the next clip on the main track. */
    val transition: Transition? = null,
) {
    @Transient val time: TimeMap = TimeMap.of(this)
    val lenMs: Long get() = time.lenMs
}

@Serializable sealed interface Layer {
    val id: String
    val atMs: Long
    val lane: Int
    val lenMs: Long
    val locked: Boolean
    val endMs: Long get() = atMs + lenMs
}

@Serializable @SerialName("overlay") data class Overlay(
    val clip: Clip, override val atMs: Long, override val lane: Int = 0, override val locked: Boolean = false,
) : Layer {
    override val id: String get() = clip.id
    override val lenMs: Long get() = clip.lenMs
}

@Serializable @SerialName("text") data class TextLayer(
    override val id: String, val text: String, override val atMs: Long, override val lenMs: Long,
    override val lane: Int = 0, override val locked: Boolean = false,
    val style: TextStyle = TextStyle(), val place: Place = Place(), val keys: List<Key> = emptyList(), val motion: Motion = Motion(),
) : Layer

@Serializable enum class ShapeKind {
    ARROW, CURVED_ARROW, CIRCLE, UNDERLINE, HIGHLIGHT, BOX, CROSS, TICK, BURST, BUBBLE, PROGRESS, TIMER, COUNTDOWN
}

@Serializable @SerialName("shape") data class ShapeLayer(
    override val id: String, val kind: ShapeKind, override val atMs: Long, override val lenMs: Long,
    override val lane: Int = 0, override val locked: Boolean = false,
    val color: Int = 0xFFFFCB2E.toInt(), val thick: Float = .5f, val drawOn: Boolean = true,
    val place: Place = Place(scale = .5f), val keys: List<Key> = emptyList(), val motion: Motion = Motion(),
) : Layer

/** A look applied to everything under it for a while. */
@Serializable @SerialName("look") data class LookLayer(
    override val id: String, val look: Look, override val atMs: Long, override val lenMs: Long,
    override val lane: Int = 0, override val locked: Boolean = false,
) : Layer

@Serializable enum class AudioKind { MUSIC, VOICE, EFFECT }

@Serializable data class AudioClip(
    val id: String, val uri: String, val name: String, val kind: AudioKind, val durMs: Long,
    val inMs: Long, val outMs: Long, val atMs: Long, val lane: Int = 0,
    val speed: Float = 1f, val sound: Sound = Sound(), val locked: Boolean = false,
    /** Beat positions in source time. */
    val beats: List<Long> = emptyList(),
) {
    val lenMs: Long get() = ((outMs - inMs) / speed).toLong().coerceAtLeast(1)
    val endMs: Long get() = atMs + lenMs
}

// ---- type ----

@Serializable enum class Align { LEFT, CENTER, RIGHT }

@Serializable data class TextStyle(
    val font: String = "poppins",
    /** Fraction of the frame's short side. */
    val size: Float = .085f,
    val color: Int = -1,
    /** Second colour for a top-to-bottom blend, or null for flat. */
    val color2: Int? = null,
    val stroke: Float = 0f, val strokeColor: Int = 0xFF000000.toInt(),
    val shadow: Float = 0f, val shadowColor: Int = 0xCC000000.toInt(), val shadowBlur: Float = .5f,
    val glow: Float = 0f, val glowColor: Int = 0xFFFFCB2E.toInt(),
    val box: Int? = null, val boxRound: Float = .3f, val boxPad: Float = .5f,
    val align: Align = Align.CENTER, val spacing: Float = 0f, val leading: Float = 1.05f,
    val upper: Boolean = false, val slant: Boolean = false,
)

@Serializable data class Word(val text: String, val startMs: Long, val endMs: Long, val strong: Boolean = false)

@Serializable data class Caption(val id: String, val words: List<Word>) {
    val atMs: Long get() = words.first().startMs
    val endMs: Long get() = words.last().endMs
    val text: String get() = words.joinToString(" ") { it.text }
}

@Serializable enum class WordFocus { NONE, COLOR, BOX, GROW, UNDERLINE, ONE_BY_ONE, BUILD }

@Serializable data class CaptionStyle(
    val preset: String = "punch",
    val text: TextStyle = TextStyle(size = .078f, stroke = .16f, upper = true),
    val focus: WordFocus = WordFocus.COLOR,
    val focusColor: Int = 0xFFFFCB2E.toInt(),
    /** Colour for words marked strong. */
    val strongColor: Int = 0xFFFF7A3D.toInt(),
    val y: Float = .7f,
    val maxWords: Int = 4,
    val pop: Boolean = true,
)

// ---- the document ----

@Serializable data class Project(
    val id: String = newId(),
    val name: String = "Untitled",
    val created: Long = 0,
    val edited: Long = 0,
    val canvas: CanvasSpec = CanvasSpec(),
    val main: List<Clip> = emptyList(),
    val layers: List<Layer> = emptyList(),
    val audio: List<AudioClip> = emptyList(),
    val captions: List<Caption> = emptyList(),
    val captionStyle: CaptionStyle = CaptionStyle(),
    val coverMs: Long = 0,
) {
    /** Start of every main clip, plus the length of the overlap into the next one. */
    @Transient private val spans: Pair<LongArray, LongArray> = run {
        val starts = LongArray(main.size)
        val laps = LongArray(main.size)
        var t = 0L
        main.forEachIndexed { i, c ->
            starts[i] = t
            val next = main.getOrNull(i + 1)
            val lap = if (c.transition != null && next != null) minOf(c.transition.ms, c.lenMs / 2, next.lenMs / 2) else 0
            laps[i] = lap
            t += c.lenMs - lap
        }
        starts to laps
    }

    fun startOf(i: Int): Long = spans.first[i]
    fun lapAfter(i: Int): Long = spans.second[i]
    fun startOf(id: String): Long = main.indexOfFirst { it.id == id }.let { if (it < 0) -1 else startOf(it) }

    /** The main track sets the length. Without one, the last layer or sound does. */
    val totalMs: Long
        get() = if (main.isNotEmpty()) startOf(main.lastIndex) + main.last().lenMs
        else maxOf(layers.maxOfOrNull { it.endMs } ?: 0, audio.maxOfOrNull { it.endMs } ?: 0)

    val isEmpty: Boolean get() = main.isEmpty() && layers.isEmpty() && audio.isEmpty()

    /** Index of the clip on screen at [ms]. In a transition this is the outgoing one until halfway. */
    fun mainAt(ms: Long): Int {
        if (main.isEmpty()) return -1
        for (i in main.indices) if (ms < startOf(i) + main[i].lenMs - lapAfter(i) / 2) return i
        return main.lastIndex
    }

    fun clip(id: String?): Clip? =
        if (id == null) null else main.find { it.id == id } ?: layers.firstNotNullOfOrNull { (it as? Overlay)?.clip?.takeIf { c -> c.id == id } }

    fun layer(id: String?): Layer? = layers.find { it.id == id }
    fun sound(id: String?): AudioClip? = audio.find { it.id == id }

    /** Beats of all music, in timeline time. */
    @Transient val beats: LongArray = audio.filter { it.beats.isNotEmpty() }.flatMap { a ->
        a.beats.filter { it in a.inMs..a.outMs }.map { a.atMs + ((it - a.inMs) / a.speed).toLong() }
    }.sorted().toLongArray()

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; classDiscriminator = "type" }
        fun fromJson(s: String): Project = json.decodeFromString(serializer(), s)
    }
}
