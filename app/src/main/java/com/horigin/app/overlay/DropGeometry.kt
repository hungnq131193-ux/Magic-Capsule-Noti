package com.horigin.app.overlay

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/** Resting place of the card, in window pixels. */
data class CardBox(val left: Float, val top: Float, val right: Float, val bottom: Float, val corner: Float)

/** Front camera the drop comes out of. */
data class CameraHole(val cx: Float, val cy: Float, val radius: Float)

/** One moment of the drop: a rounded shape, the thread that still ties it to the camera, and its light. */
data class DropFrame(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val corner: Float,
    /** How far the bottom edge bulges down in the middle. */
    val sag: Float,
    /** Half width of the thread at its thinnest point; 0 = it has snapped. */
    val neck: Float,
    /** Light around the camera, 0..1. */
    val glow: Float,
    /** How liquid and lit the drop still is, 0..1. */
    val milk: Float,
)

/** The whole motion as a function of time, free of Android classes so it can be checked on the JVM. */
object DropGeometry {
    private const val FALL_FROM = 0.16f
    private const val FALL_TO = 0.42f
    private const val SPREAD_TO = 0.80f

    /** [t] 0 = nothing but the camera, 1 = card at rest. Leaving plays it backwards, without the wobble. */
    fun frame(t: Float, card: CardBox, hole: CameraHole, density: Float, entering: Boolean = true): DropFrame {
        val fall = easeOut(seg(t, FALL_FROM, FALL_TO))
        val spreadLinear = seg(t, FALL_TO, SPREAD_TO)
        val spread = easeInOut(spreadLinear)
        val cardW = card.right - card.left
        val cardH = card.bottom - card.top

        val pillH = min(30f * density, cardH)
        val dropW = lerp(hole.radius * 0.8f, cardW * 0.30f, fall)
        val dropH = lerp(hole.radius * 0.8f, pillH, fall)
        val dropCy = lerp(hole.cy, card.top + pillH / 2f, fall)

        val cx = lerp(hole.cx, (card.left + card.right) / 2f, spread)
        val w = lerp(dropW, cardW, spread)
        val h = lerp(dropH, cardH, spread)
        val cy = lerp(dropCy, (card.top + card.bottom) / 2f, spread)

        // The landing wobbles a little and settles; exactly 0 at rest.
        val settle = seg(t, FALL_TO, 1f)
        val sag = if (!entering) 0f else 7f * density * sin(settle * 2.5f * PI.toFloat()) * exp(-2.2f * settle) * (1f - settle)
        val neck = if (t <= FALL_FROM) 0f else hole.radius * 0.42f * (1f - seg(t, FALL_FROM + 0.06f, 0.50f))
        return DropFrame(
            left = cx - w / 2f,
            top = cy - h / 2f,
            right = cx + w / 2f,
            bottom = cy + h / 2f,
            corner = min(card.corner, min(w, h) / 2f),
            sag = sag,
            neck = neck,
            glow = seg(t, 0f, 0.22f) * (1f - seg(t, 0.55f, 0.95f)),
            milk = (1f - easeInOut(seg(t, 0.72f, 1f))),
        )
    }

    /** 0 before [from], 1 after [to], straight line between. */
    fun seg(t: Float, from: Float, to: Float): Float = ((t - from) / (to - from)).coerceIn(0f, 1f)

    fun lerp(a: Float, b: Float, p: Float): Float = a + (b - a) * p

    private fun easeOut(p: Float): Float = 1f - (1f - p) * (1f - p)

    private fun easeInOut(p: Float): Float = p * p * (3f - 2f * p)
}
