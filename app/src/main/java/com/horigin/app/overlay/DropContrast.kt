package com.horigin.app.overlay

import com.horigin.app.capsule.CapsuleLook

/**
 * Pure contrast rules for the glass drop banner: picks light (white) vs dark ink automatically from
 * glass opacity, system dark mode, wallpaper luminance, or manual user choice / quick flip.
 */
object DropContrast {
    const val INK_AUTO = 0
    const val INK_LIGHT = 1
    const val INK_DARK = 2

    private const val DARK_WALLPAPER_LUMINANCE = 0.36

    fun isDarkColor(argb: Int): Boolean = CapsuleLook.luminance(argb) < DARK_WALLPAPER_LUMINANCE

    fun useLightInk(
        glassLevel: Int,
        inkMode: Int,
        nightMode: Boolean,
        wallpaperDark: Boolean?,
        flipped: Boolean = false,
    ): Boolean {
        val base = when (inkMode) {
            INK_LIGHT -> true
            INK_DARK -> false
            else -> when (glassLevel.coerceIn(0, 2)) {
                // Clear glass lets the background straight through: dark mode OR a dark wallpaper -> white ink.
                0 -> nightMode || wallpaperDark == true
                // Medium glass tints the card ~50%: smoked dark glass in dark mode, pale frost in light mode.
                1 -> nightMode
                // Milky glass is 84% opaque bright frost: dark ink stays sharpest unless forced above.
                else -> false
            }
        }
        return if (flipped) !base else base
    }
}
