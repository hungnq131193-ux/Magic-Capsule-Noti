package com.horigin.app.overlay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DropContrastTest {

    @Test
    fun autoInkAdaptsToSystemNightModeWallpaperLuminanceAndGlassOpacity() {
        // Clear glass (0): follows dark mode, AND switches to white text over a dark wallpaper even in light mode.
        assertTrue(DropContrast.useLightInk(glassLevel = 0, inkMode = 0, nightMode = true, wallpaperDark = true))
        assertTrue(DropContrast.useLightInk(glassLevel = 0, inkMode = 0, nightMode = false, wallpaperDark = true))
        // Clear glass in dark mode over a bright wallpaper when wallpaper says light -> still white in dark apps?
        // No: when nightMode is false and wallpaper is light -> dark ink.
        assertFalse(DropContrast.useLightInk(glassLevel = 0, inkMode = 0, nightMode = false, wallpaperDark = false))
        assertFalse(DropContrast.useLightInk(glassLevel = 0, inkMode = 0, nightMode = false, wallpaperDark = null))

        // Medium glass (1): smoked dark glass + white ink in dark mode; pale light glass + dark ink in light mode.
        assertTrue(DropContrast.useLightInk(glassLevel = 1, inkMode = 0, nightMode = true, wallpaperDark = false))
        assertFalse(DropContrast.useLightInk(glassLevel = 1, inkMode = 0, nightMode = false, wallpaperDark = true))

        // Milky glass (2): 84% opaque bright frost always uses dark ink in Auto unless user explicitly picks light ink.
        assertFalse(DropContrast.useLightInk(glassLevel = 2, inkMode = 0, nightMode = true, wallpaperDark = true))
    }

    @Test
    fun manualInkModesAndQuickFlipOverrideAutoDetection() {
        // inkMode 1 = force light (white) text; inkMode 2 = force dark text.
        assertTrue(DropContrast.useLightInk(glassLevel = 2, inkMode = 1, nightMode = false, wallpaperDark = false))
        assertFalse(DropContrast.useLightInk(glassLevel = 0, inkMode = 2, nightMode = true, wallpaperDark = true))

        // Quick tap flip inverts whatever was resolved.
        assertFalse(DropContrast.useLightInk(glassLevel = 0, inkMode = 0, nightMode = true, wallpaperDark = true, flipped = true))
        assertTrue(DropContrast.useLightInk(glassLevel = 0, inkMode = 0, nightMode = false, wallpaperDark = false, flipped = true))
    }

    @Test
    fun classifiesDarkWallpaperColorsAccurately() {
        assertTrue(DropContrast.isDarkColor(0xFF10141C.toInt()))
        assertTrue(DropContrast.isDarkColor(0xFF2B3548.toInt()))
        assertFalse(DropContrast.isDarkColor(0xFFE9EEF5.toInt()))
        assertFalse(DropContrast.isDarkColor(0xFFFFD580.toInt()))
    }
}
