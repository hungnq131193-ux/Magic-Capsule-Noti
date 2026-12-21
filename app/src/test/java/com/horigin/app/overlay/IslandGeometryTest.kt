package com.horigin.app.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandGeometryTest {
    /** Exact pixel layout of HONOR BRT-AN00 screenshots: 1080 px wide, clock ends at 119, signal starts at 883. */
    private fun honor(wide: Boolean) = IslandGeometry.place(1080, 130, 3f, wide, hole = 72, holeCx = 540, holeBottom = 101)

    @Test
    fun staysBetweenClockAndSignalIcons() {
        val b = honor(wide = true)
        val left = 540 + b.xOffset - b.width / 2
        assertTrue(left > 130)
        assertTrue(left + b.width < 880)
    }

    @Test
    fun isCentredOnTheCameraAndCoversIt() {
        val b = honor(wide = false)
        assertEquals(65, b.y + b.height / 2)
        assertTrue(b.height >= 72 && b.gap >= 72)
    }

    @Test
    fun worksWithoutACameraAndWithACornerCamera() {
        val none = IslandGeometry.place(1080, 72, 3f, true, 0, 540, 0)
        assertEquals(0, none.xOffset)
        assertTrue(none.y >= 0 && none.gap < 72)
        assertEquals(0, IslandGeometry.place(1080, 100, 3f, true, 72, 100, 101).xOffset)
    }
}
