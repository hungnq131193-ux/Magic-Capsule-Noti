package com.horigin.app.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationSourceTest {
    @Test
    fun distanceOverTheGround() {
        assertEquals("Hà Nội – TP.HCM", 1138.0, LocationSource.km(21.0285, 105.8542, 10.8231, 106.6297), 15.0)
        assertTrue("same district", LocationSource.km(21.03, 105.85, 21.04, 105.86) < 3.0)
        assertEquals(0.0, LocationSource.km(21.03, 105.85, 21.03, 105.85), 1e-9)
    }

    @Test
    fun asksEveryHalfHourAndSoonerAfterAFailure() {
        val min = 60_000L
        val now = 500 * min
        assertTrue("never", LocationSource.isDue(now, 0L, 0L, retry = false))
        assertFalse("found lately", LocationSource.isDue(now, now - 10 * min, now - 10 * min, retry = true))
        assertTrue("half an hour", LocationSource.isDue(now, now - 30 * min, now - 30 * min, retry = false))
        assertFalse("just failed", LocationSource.isDue(now, 0L, now - min, retry = false))
        assertTrue("app was opened", LocationSource.isDue(now, 0L, now - min, retry = true))
    }
}
