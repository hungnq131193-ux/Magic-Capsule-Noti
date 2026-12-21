package com.horigin.app.overlay

import android.view.WindowInsets
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** Where the self-drawn island sits: centred on the camera, inside the status bar. All in pixels. */
data class IslandBox(val xOffset: Int, val y: Int, val width: Int, val height: Int, val gap: Int)

object IslandGeometry {
    /** The clock is left of the island and the signal icons are right of it, so it may not be wider. */
    private const val WIDE = 0.60f
    private const val COMPACT = 0.50f

    fun measure(wm: WindowManager, density: Float, wide: Boolean): IslandBox {
        val metrics = wm.currentWindowMetrics
        val screenW = metrics.bounds.width()
        val screenH = metrics.bounds.height()
        val cutout = metrics.windowInsets.displayCutout?.boundingRects
            ?.filter { it.top <= 0 && it.width() > 0 && it.height() in 1 until screenH / 4 }
            ?.minByOrNull { abs(it.centerX() - screenW / 2) }
        val bar = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
        return place(
            screenW = screenW,
            barH = bar,
            density = density,
            wide = wide,
            // The cutout box starts at the screen edge; the lens itself is a circle at its bottom.
            hole = cutout?.let { min(it.width(), it.height()) } ?: 0,
            holeCx = cutout?.centerX() ?: (screenW / 2),
            holeBottom = cutout?.bottom ?: 0,
        )
    }

    fun place(
        screenW: Int,
        barH: Int,
        density: Float,
        wide: Boolean,
        hole: Int,
        holeCx: Int,
        holeBottom: Int,
    ): IslandBox {
        fun dp(v: Int) = (v * density).roundToInt()
        val height = if (hole > 0) (hole + dp(10)).coerceIn(dp(32), dp(40)) else dp(32)
        val centreY = if (hole > 0) holeBottom - hole / 2 else maxOf(barH / 2, dp(18))
        // A camera near a corner is left alone: the island is then centred on the screen.
        val central = hole > 0 && abs(holeCx - screenW / 2) < screenW / 10
        return IslandBox(
            xOffset = if (central) holeCx - screenW / 2 else 0,
            y = (centreY - height / 2).coerceAtLeast(0),
            width = min((screenW * (if (wide) WIDE else COMPACT)).roundToInt(), dp(if (wide) 300 else 250)),
            height = height,
            gap = if (central) hole + dp(8) else dp(8),
        )
    }
}
