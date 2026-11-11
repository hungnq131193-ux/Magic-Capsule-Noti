package com.horigin.app.overlay

import android.view.WindowInsets
import android.view.WindowManager
import com.horigin.app.core.SettingsData
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Pixel geometry of the resting pill, derived from the camera cutout plus the user's adjustments. */
data class Geometry(
    /** Horizontal offset of the pill centre from the screen centre. */
    val xPx: Int = 0,
    val yPx: Int = 0,
    val wPx: Int = 0,
    val hPx: Int = 0,
    val cornerPx: Int = 0,
    /** Width to keep free in the middle of the pill for the camera; 0 when the pill is not over it. */
    val gapPx: Int = 0,
    val statusBarPx: Int = 0,
    val screenWPx: Int = 0,
    val landscape: Boolean = false,
    /** Device geometry summary for the debug log (no user data). */
    val debug: String = "",
)

object IslandGeometry {
    fun compute(wm: WindowManager, density: Float, s: SettingsData): Geometry {
        fun dp(v: Int) = (v * density).roundToInt()

        val metrics = wm.currentWindowMetrics
        val bounds = metrics.bounds
        val insets = metrics.windowInsets
        val statusBar = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
        val screenCx = bounds.width() / 2
        val cutout = insets.displayCutout?.boundingRects
            ?.filter { it.top <= 0 && it.width() > 0 && it.height() in 1 until bounds.height() / 4 }
            ?.minByOrNull { abs(it.centerX() - screenCx) }

        // The bounding rect starts at the screen edge; the hole itself is roughly a circle at its bottom.
        val hole = cutout?.let { min(it.width(), it.height()) } ?: 0
        val holeCy = cutout?.let { it.bottom - hole / 2 } ?: 0

        val h = when {
            s.heightDp > 0 -> dp(s.heightDp)
            cutout != null -> (hole + dp(8)).coerceIn(dp(22), dp(44))
            else -> dp(28)
        }
        val w = when {
            s.widthDp > 0 -> dp(s.widthDp)
            cutout != null -> max(cutout.width() + dp(56), dp(96))
            else -> dp(96)
        }
        val cx = cutout?.centerX() ?: screenCx
        val baseY = when {
            s.belowStatusBar -> statusBar + dp(4)
            cutout != null -> holeCy - h / 2
            else -> dp(6)
        }
        val y = max(0, baseY + dp(s.offsetYDp))
        val x = cx - screenCx + dp(s.offsetXDp)
        val corner = if (s.cornerDp >= 0) min(dp(s.cornerDp), h / 2) else h / 2

        val overCamera = cutout != null &&
            y < cutout.bottom && y + h > cutout.bottom - hole &&
            abs(dp(s.offsetXDp)) < w / 2
        // The system status bar sits above overlay windows and can take touches inside its area. A
        // pill that starts inside it is stretched to end a little below it, so its lower part is
        // always tappable; the content stays vertically centred.
        val reach = statusBar + dp(12)
        val fullH = if (s.extendPill && y < statusBar && y + h < reach) reach - y else h
        val fullCorner = if (s.cornerDp >= 0) min(dp(s.cornerDp), fullH / 2) else fullH / 2
        return Geometry(
            xPx = x,
            yPx = y,
            wPx = w,
            hPx = fullH,
            cornerPx = fullCorner,
            gapPx = if (overCamera) hole + dp(8) else 0,
            statusBarPx = statusBar,
            screenWPx = bounds.width(),
            landscape = bounds.width() > bounds.height(),
            debug = "screen=${bounds.width()}x${bounds.height()} statusBar=$statusBar " +
                "cutout=${cutout?.toShortString() ?: "none"} pill=$y..${y + fullH} (base ${y + h}) w=$w x=$x",
        )
    }
}
