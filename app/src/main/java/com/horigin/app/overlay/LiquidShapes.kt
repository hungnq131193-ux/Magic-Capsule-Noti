package com.horigin.app.overlay

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * One lens of the phone's glass. [refraction] is an index of refraction: 1 bends nothing. The others run from
 * 0 to 1; [thickness] widens the bent rim.
 */
data class Lens(val refraction: Float, val depth: Float, val thickness: Float, val dispersion: Float)

/**
 * Where the lenses of the liquid card lie. The phone's glass bends only near the edge of a shape, however strong
 * it is (seen on the user's phone with build 131), so the inside is covered with shapes that are nearly all edge.
 */
object LiquidShapes {
    const val DOME = 0
    const val WAVES = 1
    const val RIM = 2

    /** Thinner than 1.0.3 (thickness 0.35), whose rim the user found too thick. */
    private val rim = Lens(1.3f, 0.5f, 0.2f, 0.08f)
    private val wave = Lens(1.5f, 0.8f, 0.6f, 0.1f)
    private const val STEP_DP = 11f
    private const val WAVE_DP = 17f
    private const val MOST = 9

    /** Distance from one ring to the next, or the height of one wave, in pixels. */
    fun pitch(style: Int, height: Float, density: Float): Float = when (style) {
        DOME -> max(STEP_DP * density, height / 2f / MOST)
        WAVES -> height / (height / (WAVE_DP * density)).roundToInt().coerceIn(1, MOST)
        else -> 0f
    }

    fun of(style: Int, card: CardBox, buttons: List<CardBox>, density: Float): List<Pair<CardBox, Lens>> {
        val height = card.bottom - card.top
        val step = pitch(style, height, density)
        return when (style) {
            // Rings one inside the other, weaker towards the middle, like a lens cut in steps.
            DOME -> buildList {
                add(card to rim)
                val rings = ((height / 2f - 4f * density) / step).toInt()
                for (i in 1..rings) {
                    val by = i * step
                    val box = CardBox(card.left + by, card.top + by, card.right - by, card.bottom - by, 0f)
                    val p = (i - 1f) / max(1, rings)
                    add(box.copy(corner = min(max(card.corner - by, 10f * density), (box.bottom - box.top) / 2f)) to
                        Lens(1.55f - 0.25f * p, 0.8f, 0.6f, 0.1f))
                }
                buttons.forEach { add(it to wave) }
            }
            // Side by side, none over another: the arrangement keyboards use, known to show on the user's phone.
            WAVES -> List((height / step).roundToInt()) { i ->
                val top = card.top + i * step
                val middle = min((i + 0.5f) * step, height - (i + 0.5f) * step)
                val up = max(0f, card.corner - middle)
                val by = card.corner - sqrt(card.corner * card.corner - up * up)
                CardBox(card.left + by, top, card.right - by, top + step, step / 2f) to wave
            }
            else -> listOf(card to rim) + buttons.map { it to rim }
        }
    }
}
