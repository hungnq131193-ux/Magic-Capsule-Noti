package com.horigin.app.overlay

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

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
    /** How liquid and lit the shape is: 1 = drop, 0 = card at rest. */
    val light: Float,
    /** 0 = nothing of the shape is drawn yet, 1 = all of it. */
    val show: Float,
)

/** The whole motion as a function of time, free of Android classes so it can be checked on the JVM. */
object DropGeometry {
    /** Time of the way in, chosen by the user; the default is the pace of 1.0.3 (1.0.4 took 1250 ms). */
    const val ENTER_MS = 760
    const val FASTEST_MS = 400
    const val SLOWEST_MS = 1_600
    private const val SPEED_STEP_MS = 20

    fun enterMs(chosen: Int): Int =
        ((chosen.toFloat() / SPEED_STEP_MS).roundToInt() * SPEED_STEP_MS).coerceIn(FASTEST_MS, SLOWEST_MS)

    /** The way out and the text keep pace with the way in, but never so slow that the card is in the way. */
    fun paced(ms: Long, enterMs: Int): Long = (ms * enterMs / ENTER_MS).coerceIn(ms * 3 / 5, ms * 3 / 2)

    const val EXIT_MS = 480L

    /** The droplet falls out as a compact bead first, then blooms continuously before slowing down. */
    private const val FALL_AT = 0.03f
    private const val SPREAD_AT = 0.24f

    /** [t] 0 = nothing but the camera, 1 = exactly the card at rest. */
    fun enter(t: Float, card: CardBox, hole: CameraHole, density: Float): DropFrame {
        val fall = spring(t, FALL_AT, omega = 9f, zeta = 0.95f)
        val wide = spring(t, SPREAD_AT, omega = 10.6f, zeta = 0.76f)
        val tall = spring(t, SPREAD_AT + 0.025f, omega = 10.3f, zeta = 0.70f)
        val cardW = card.right - card.left
        val cardH = card.bottom - card.top

        val dropW = min(hole.radius * 2.8f, cardW * 0.13f)
        val dropH = min(30f * density, cardH)
        val w = lerp(lerp(hole.radius * 0.8f, dropW, fall), cardW, wide)
        val h = lerp(lerp(hole.radius * 0.8f, dropH, fall), cardH, tall)
        val cx = lerp(hole.cx, (card.left + card.right) / 2f, wide)
        val cy = lerp(lerp(hole.cy, card.top + min(38f * density, cardH * 0.36f), fall), (card.top + card.bottom) / 2f, tall)

        val since = (t - SPREAD_AT).coerceAtLeast(0f)
        val sag = 13f * density * sin(since / 0.28f * PI.toFloat()) * exp(-4.5f * since) * (1f - smooth(seg(t, 0.75f, 1f)))
        return DropFrame(
            left = cx - w / 2f,
            top = cy - h / 2f,
            right = cx + w / 2f,
            bottom = cy + h / 2f,
            corner = min(card.corner, min(w, h) / 2f),
            sag = sag,
            neck = if (t <= FALL_AT) 0f else hole.radius * 0.58f * (1f - seg(t, 0.27f, 0.56f)),
            glow = smooth(seg(t, 0f, 0.14f)) * (1f - smooth(seg(t, 0.44f, 0.92f))),
            light = 1f - smooth(seg(t, 0.45f, 0.92f)),
            show = seg(t, 0.025f, 0.075f),
        )
    }

    /** The way back into the camera. Starts at [from], whatever was on screen, so it can never jump. */
    fun exit(p: Float, from: DropFrame, hole: CameraHole, density: Float): DropFrame {
        val shrink = smooth(seg(p, 0f, 0.72f))
        val rise = smooth(seg(p, 0.28f, 1f))
        val fromW = from.right - from.left
        val fromH = from.bottom - from.top
        val pillW = min(fromW, 74f * density)
        val pillH = min(fromH, 26f * density)
        val end = hole.radius * 0.8f
        val w = lerp(lerp(fromW, pillW, shrink), end, rise)
        val h = lerp(lerp(fromH, pillH, shrink), end, rise)
        val cx = lerp((from.left + from.right) / 2f, hole.cx, shrink)
        val cy = lerp(lerp((from.top + from.bottom) / 2f, from.top + fromH * 0.3f, shrink), hole.cy, rise)
        return DropFrame(
            left = cx - w / 2f,
            top = cy - h / 2f,
            right = cx + w / 2f,
            bottom = cy + h / 2f,
            corner = min(from.corner, min(w, h) / 2f),
            sag = from.sag * (1f - smooth(seg(p, 0f, 0.3f))),
            neck = lerp(from.neck, hole.radius * 0.4f, smooth(seg(p, 0.45f, 0.75f))),
            glow = lerp(from.glow, 0.8f, smooth(seg(p, 0.1f, 0.5f))) * (1f - smooth(seg(p, 0.65f, 1f))),
            light = lerp(from.light, 1f, smooth(seg(p, 0f, 0.35f))),
            show = from.show * (1f - seg(p, 0.92f, 1f)),
        )
    }

    /** Damped spring from 0 to 1 that starts at [from] without a jolt; exactly 1 at t = 1. */
    private fun spring(t: Float, from: Float, omega: Float, zeta: Float): Float {
        val x = t - from
        if (x <= 0f) return 0f
        val wd = omega * sqrt(1f - zeta * zeta)
        val away = exp(-zeta * omega * x) * (cos(wd * x) + zeta * omega / wd * sin(wd * x))
        return 1f - away * (1f - smooth(seg(t, 0.8f, 1f)))
    }

    /** 0 before [from], 1 after [to], straight line between. */
    fun seg(t: Float, from: Float, to: Float): Float = ((t - from) / (to - from)).coerceIn(0f, 1f)

    fun lerp(a: Float, b: Float, p: Float): Float = a + (b - a) * p

    private fun smooth(p: Float): Float = p * p * (3f - 2f * p)

    const val AXIS_NONE = 0
    const val AXIS_X = 1
    const val AXIS_Y = 2
    private const val SWIPE_X_DP = 64f
    private const val FLING_X_DPS = 650f

    /** Picks horizontal (left/right) vs upward swipe dismiss once movement exceeds [touchSlop]. */
    fun swipeAxis(dx: Float, dy: Float, touchSlop: Float): Int {
        val ax = abs(dx)
        val ay = abs(dy)
        return when {
            ax > touchSlop && ax > ay -> AXIS_X
            dy < -touchSlop && ay >= ax -> AXIS_Y
            else -> AXIS_NONE
        }
    }

    /** True when a horizontal drag or same-direction flick should dismiss the banner off-screen. */
    fun shouldDismissHorizontal(dx: Float, vx: Float, density: Float): Boolean {
        val ax = abs(dx)
        if (ax >= SWIPE_X_DP * density) return vx == 0f || (dx * vx) >= -120f * density * ax
        return ax >= 22f * density && abs(vx) >= FLING_X_DPS * density && (dx * vx) > 0f
    }
}
