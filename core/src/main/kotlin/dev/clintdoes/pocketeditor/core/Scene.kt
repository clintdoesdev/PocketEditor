package dev.clintdoes.pocketeditor.core

import kotlin.math.exp

/** A clip at one moment: where in its file, and how it sits in the frame. */
class ClipView(val clip: Clip, val localMs: Double, val srcMs: Double, val pose: Pose)

sealed interface LayerView { val pose: Pose }
class OverlayView(val view: ClipView) : LayerView { override val pose get() = view.pose }
class TextView(val layer: TextLayer, val localMs: Double, override val pose: Pose) : LayerView
class ShapeView(val layer: ShapeLayer, val localMs: Double, override val pose: Pose) : LayerView
class LookView(val layer: LookLayer, val localMs: Double) : LayerView { override val pose = Pose(.5f, .5f, 1f, 0f, 1f) }

/** Everything needed to draw one frame. Preview and export both build this, so they cannot disagree. */
class Scene(
    val tMs: Double, val totalMs: Long,
    val a: ClipView?, val b: ClipView?, val transition: Transition?, val mix: Float,
    val layers: List<LayerView>, val caption: Caption?,
    /** 1 on a beat, fading to 0. */
    val beat: Float,
) {
    /** Every video or photo in the frame. */
    val clips: List<ClipView> get() = listOfNotNull(a, b) + layers.mapNotNull { (it as? OverlayView)?.view }

    companion object {
        fun at(p: Project, tMs: Double): Scene {
            val t = tMs.coerceIn(0.0, p.totalMs.toDouble())
            var a: ClipView? = null
            var b: ClipView? = null
            var tr: Transition? = null
            var mix = 0f
            for (i in p.main.indices) {
                val c = p.main[i]
                val s = p.startOf(i)
                val end = s + c.lenMs
                val last = i == p.main.lastIndex
                if (t >= end && !last) continue
                a = view(c, t - s)
                val lap = p.lapAfter(i)
                if (lap > 0 && t >= end - lap) {
                    b = view(p.main[i + 1], t - (end - lap))
                    tr = c.transition
                    mix = ((t - (end - lap)) / lap).toFloat().coerceIn(0f, 1f)
                }
                break
            }
            val layers = p.layers.filter { t >= it.atMs && t < it.endMs }.sortedBy { it.lane }.map { l ->
                val local = t - l.atMs
                when (l) {
                    is Overlay -> OverlayView(view(l.clip, local))
                    is TextLayer -> TextView(l, local, Keys.poseAt(l.place, l.keys, local) + Motions.block(l.motion, local, l.lenMs))
                    is ShapeLayer -> ShapeView(l, local, Keys.poseAt(l.place, l.keys, local) + Motions.block(l.motion, local, l.lenMs))
                    is LookLayer -> LookView(l, local)
                }
            }
            val cap = p.captions.lastOrNull { t >= it.atMs }?.takeIf { t < it.endMs + HOLD_MS }
            return Scene(t, p.totalMs, a, b, tr, mix, layers, cap, beatAt(p.beats, t))
        }

        /** Captions stay up a touch after the last word so they do not flicker between phrases. */
        const val HOLD_MS = 120L

        fun view(c: Clip, localMs: Double): ClipView {
            val src = c.time.srcAt(localMs)
            return ClipView(c, localMs, src, Keys.poseAt(c.place, c.keys, src) + Motions.block(c.motion, localMs, c.lenMs))
        }

        fun beatAt(beats: LongArray, t: Double): Float {
            if (beats.isEmpty()) return 0f
            var lo = -1
            var hi = beats.size
            while (hi - lo > 1) { val m = (lo + hi) / 2; if (beats[m] <= t) lo = m else hi = m }
            return if (lo < 0) 0f else exp(-(t - beats[lo]) / 130.0).toFloat()
        }
    }
}
