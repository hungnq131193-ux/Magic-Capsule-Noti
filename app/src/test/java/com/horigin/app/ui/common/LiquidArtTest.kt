package com.horigin.app.ui.common

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidArtTest {
    private val w = 360
    private val h = 790

    private fun light(r: Double, g: Double, b: Double): Double {
        fun lin(c: Double) = (c / 255).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
    }

    private fun light(c: Int) = light((c shr 16 and 255).toDouble(), (c shr 8 and 255).toDouble(), (c and 255).toDouble())

    private fun contrast(a: Double, b: Double) = (max(a, b) + 0.05) / (min(a, b) + 0.05)

    /** Small text must stay readable wherever the card happens to lie. */
    @Test
    fun textOnACardIsReadableOverEveryPartOfThePicture() {
        for (dark in listOf(true, false)) {
            val px = LiquidArt.paint(w, h, dark)
            System.getenv("LIQUID_DUMP")?.let { java.io.File("$it/art-$dark.raw").outputStream().buffered().use { o -> px.forEach { c -> o.write(c shr 16); o.write(c shr 8); o.write(c) } } }
            assertTrue("opaque", px.all { it ushr 24 == 255 })
            assertTrue("something to bend", px.map { light(it) }.let { it.max() - it.min() } > 0.3)
            val soft = LiquidArt.soften(px, w, h, 5)
            val sw = (w + 4) / 5
            assertEquals(sw * ((h + 4) / 5), soft.size)
            val tint = if (dark) intArrayOf(0x03, 0x0F, 0x13) else intArrayOf(255, 255, 255)
            val a = if (dark) Glass.CARD_NIGHT else Glass.CARD_DAY
            val ink = light(if (dark) 0xFFD3E0E2.toInt() else 0xFF2C3E42.toInt())
            var worst = 99.0
            for (y in 0 until h) for (x in 0 until w) {
                val s = px[y * w + x]
                val b = soft[y / 5 * sw + x / 5]
                fun mix(sh: Int, i: Int) = (0.25 * (s shr sh and 255) + 0.75 * (b shr sh and 255)) * (1 - a) + tint[i] * a
                worst = min(worst, contrast(ink, light(mix(16, 0), mix(8, 1), mix(0, 2))))
            }
            println("contrast dark=$dark worst=$worst")
            assertTrue("dark=$dark worst contrast $worst", worst >= 4.5)
        }
    }
}
