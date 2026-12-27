package com.horigin.app.overlay

import com.horigin.app.capsule.CapsuleLook
import kotlin.math.roundToInt
import org.junit.Assert.assertTrue
import org.junit.Test

class CallButtonsTest {
    /** The liquid lets a little of the background through, so white and black behind it are the extremes. */
    @Test
    fun whiteSignIsReadableOnAnyBackground() {
        for ((top, bottom) in listOf(CallButtons.ANSWER to CallButtons.ANSWER_LOW, CallButtons.DECLINE to CallButtons.DECLINE_LOW)) {
            for (behind in listOf(0xFFFFFFFF.toInt(), 0xFF000000.toInt())) {
                val middle = mix(mix(top, bottom, 0.5f), behind, 1f - BeadShader.DENSE)
                val contrast = 1.05 / (CapsuleLook.luminance(middle) + 0.05)
                assertTrue("%08X on %08X: %.2f".format(top, behind, contrast), contrast >= 3.0)
            }
        }
    }

    private fun mix(from: Int, to: Int, t: Float) = listOf(24, 16, 8, 0).fold(0) { color, at ->
        val a = from ushr at and 0xFF
        val b = to ushr at and 0xFF
        color or ((a + (b - a) * t).roundToInt() shl at)
    }
}
