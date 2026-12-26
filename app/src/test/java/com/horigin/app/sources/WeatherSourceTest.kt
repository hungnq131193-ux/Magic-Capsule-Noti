package com.horigin.app.sources

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherSourceTest {
    @Test
    fun downloadsEveryTenMinutesAndRetriesAfterOne() {
        val t = 1_000_000_000L
        assertTrue("never asked", WeatherSource.isDue(t, 0L, 0L))
        assertFalse("fresh", WeatherSource.isDue(t, t - 30_000L, t - 30_000L))
        assertFalse("nine minutes old", WeatherSource.isDue(t, t - 540_000L, t - 540_000L))
        assertTrue("ten minutes old", WeatherSource.isDue(t, t - 600_000L, t - 600_000L))
        assertFalse("just failed", WeatherSource.isDue(t, t - 700_000L, t - 30_000L))
        assertTrue("retry", WeatherSource.isDue(t, t - 700_000L, t - 60_000L))
        assertTrue("clock was set back", WeatherSource.isDue(t, t + 9_000_000L, t + 9_000_000L))
    }
}
