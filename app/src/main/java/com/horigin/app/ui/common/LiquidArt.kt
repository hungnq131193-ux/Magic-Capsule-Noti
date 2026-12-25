package com.horigin.app.ui.common

import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The picture behind the glass: layers of poured liquid with a lit lip, and beads of water that bend what is under
 * them. A lens only shows when there are sharp lines behind it. Pure maths, no Android.
 */
internal object LiquidArt {
    private const val LAYERS = 3.4 / 3.0
    private const val TAU = 2 * Math.PI

    /** From the hollow of a layer to its lip, for the cool and the warm liquid. */
    private val NIGHT = arrayOf(
        intArrayOf(0x01080D, 0x03303A, 0x077E86, 0x45E0CF),
        intArrayOf(0x0D0408, 0x4A1220, 0xB8383A, 0xFFA36B),
    )
    private val DAY = arrayOf(
        intArrayOf(0x74C4CB, 0xA5DEDF, 0xD6F2F0, 0xFBFFFF),
        intArrayOf(0xF2A08E, 0xF8C3B0, 0xFDE4D8, 0xFFFBF8),
    )

    /** Centre and radius of each bead, in widths of the picture. */
    private val BEADS = arrayOf(
        doubleArrayOf(.80, .115, .085), doubleArrayOf(.93, .22, .035), doubleArrayOf(.10, .47, .055),
        doubleArrayOf(.88, .93, .095), doubleArrayOf(.06, 1.60, .09), doubleArrayOf(.25, 1.76, .04),
        doubleArrayOf(.70, 1.42, .05), doubleArrayOf(.96, 1.86, .06), doubleArrayOf(.42, 2.08, .05),
    )

    /** Opaque ARGB pixels, row by row. */
    fun paint(w: Int, h: Int, dark: Boolean): IntArray {
        val out = IntArray(w * h)
        IntStream.range(0, h).parallel().forEach { y ->
            val c = DoubleArray(3)
            val inside = DoubleArray(3)
            for (x in 0 until w) {
                val u = x / w.toDouble()
                val v = y / w.toDouble()
                liquid(u, v, dark, 0.0, c)
                for (b in BEADS) bead(u, v, b, w, dark, c, inside)
                out[y * w + x] = pack(c)
            }
        }
        return out
    }

    /** Colour of the poured liquid at a point; [glint] adds light on top. */
    private fun liquid(u: Double, v: Double, dark: Boolean, glint: Double, out: DoubleArray) {
        var a = u * 1.9 + 0.2
        var b = v * 1.9 + 0.6
        for (i in 1..3) {
            val na = a + 0.55 / i * sin(i * 1.25 * b + 1.3 * i + 0.4)
            b += 0.55 / i * cos(i * 1.15 * a + 0.8 * i + 1.9)
            a = na
        }
        val height = (0.55 * a + 0.75 * b + 0.35 * sin(a * 1.7 - b * 0.6)) * LAYERS
        val f = height - floor(height)
        // The body of a layer climbs softly to a rounded lip and falls off sharply behind it.
        val climb = if (f < 0.955) (f / 0.955).pow(2.3) else (1 - f) / 0.045
        val broad = wave(a * 0.9 + b * 0.8 + 0.5)
        val lip = bell((f - 0.90) / 0.035) * (0.35 + 0.65 * broad)
        val gloss = bell((f - 0.52) / 0.10) * smooth((wave(a * 2.1 + 0.8) - 0.55) / 0.45)
        val heat = smooth((wave(a * 0.8 - b * 0.85 + 2.2) - 0.5) / 0.5) * 0.9
        val tone = 0.10 + climb * (0.36 + 0.48 * broad)
        val light = ((lip * 0.55 + gloss * 0.22) * (if (dark) 0.62 else 0.95) + glint).coerceIn(0.0, 1.0)
        val ramps = if (dark) NIGHT else DAY
        for (i in 0..2) {
            val cool = ramp(ramps[0], tone, i)
            val base = cool + (ramp(ramps[1], tone, i) - cool) * heat
            out[i] = base + (255 - base) * light
        }
    }

    private fun bead(u: Double, v: Double, bead: DoubleArray, w: Int, dark: Boolean, c: DoubleArray, inside: DoubleArray) {
        val (cx, cy, r) = bead
        val dx = u - cx
        val dy = v - cy
        if (abs(dx) > r * 1.8 || abs(dy) > r * 1.8) return
        val angle = atan2(dy, dx)
        // Water never sits in a perfect circle.
        val rr = r * (1 + 0.07 * sin(2 * angle + cx * 9) + 0.04 * sin(3 * angle + cy * 7))
        val d = hypot(dx, dy) / rr
        val shadow = (if (dark) 0.45 else 0.25) * (1 - smooth((hypot(dx - 0.18 * r, dy - 0.25 * r) / r - 0.75) / 0.55))
        for (i in 0..2) c[i] *= 1 - shadow
        val cover = ((1 - d) * rr * w + 0.5).coerceIn(0.0, 1.0)
        if (cover == 0.0) return
        val z = sqrt(max(1 - d * d, 0.0))
        // A bead shows the picture upside down near its rim.
        val turn = 1.5 * (1 - z) - 0.55
        val lx = dx / rr + 0.38
        val ly = dy / rr + 0.46
        val spot = exp(-((lx * 0.8 + ly * 0.6).pow(2) / 0.012 + (ly * 0.8 - lx * 0.6).pow(2) / 0.045))
        val side = (dx + dy) / rr * 0.7
        val rim = bell((d - 0.93) / 0.05) * (side + 0.25).coerceIn(0.05, 1.0)
        liquid(cx - dx * turn, cy - dy * turn, dark, spot * 0.95 + rim * 0.6, inside)
        val dim = 1 - (if (dark) 0.35 else 0.2) * smooth((d - 0.55) / 0.45) * (0.3 - side).coerceIn(0.0, 1.0)
        for (i in 0..2) c[i] += (inside[i] * dim - c[i]) * cover
    }

    /** The same picture out of focus, [by] times smaller; drawn enlarged it hides detail behind text. */
    fun soften(px: IntArray, w: Int, h: Int, by: Int): IntArray {
        val sw = (w + by - 1) / by
        val sh = (h + by - 1) / by
        val out = IntArray(sw * sh)
        for (y in 0 until sh) for (x in 0 until sw) {
            var r = 0
            var g = 0
            var b = 0
            var n = 0
            for (j in max(0, (y - 1) * by) until min(h, (y + 2) * by)) for (i in max(0, (x - 1) * by) until min(w, (x + 2) * by)) {
                val c = px[j * w + i]
                r += c shr 16 and 255
                g += c shr 8 and 255
                b += c and 255
                n++
            }
            out[y * sw + x] = (0xFF shl 24) or (r / n shl 16) or (g / n shl 8) or (b / n)
        }
        return out
    }

    private fun wave(x: Double) = 0.5 + 0.5 * sin(x % TAU)

    private fun bell(x: Double) = exp(-x * x)

    private fun smooth(t: Double): Double {
        val x = t.coerceIn(0.0, 1.0)
        return x * x * (3 - 2 * x)
    }

    private fun ramp(stops: IntArray, t: Double, channel: Int): Double {
        val x = t.coerceIn(0.0, 0.9999) * (stops.size - 1)
        val i = x.toInt()
        val shift = 16 - 8 * channel
        val from = stops[i] shr shift and 255
        return from + ((stops[i + 1] shr shift and 255) - from) * (x - i)
    }

    private fun pack(c: DoubleArray): Int =
        c.fold(0xFF) { acc, v -> (acc shl 8) or v.roundToInt().coerceIn(0, 255) }
}
