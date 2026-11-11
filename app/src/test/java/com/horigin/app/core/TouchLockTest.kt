package com.horigin.app.core

import com.horigin.app.overlay.ui.isTouchLocked
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchLockTest {
    private val media = IslandContent.Media("t", "a", null, true, 0, 0, 1f, 0, false)
    private val call = IslandContent.Call("k", null, "n", "", null, null, null, null, emptyList())
    private val progress = IslandContent.Progress("k", null, "t", 40, false)
    private val infoRam = IslandContent.Info(1L, 2L, showDb = false, db = null)
    private val infoDb = IslandContent.Info(null, 0L, showDb = true, db = 50)

    @Test
    fun nothingIsLockedWhileMasterSwitchIsOff() {
        val s = SettingsData(touchLock = false)
        assertFalse(isTouchLocked(media, s))
        assertFalse(isTouchLocked(call, s))
    }

    @Test
    fun perTypeSwitchesApplyWhenMasterIsOn() {
        val s = SettingsData(touchLock = true, lockMusic = false, lockRam = false)
        assertFalse(isTouchLocked(media, s))
        assertTrue(isTouchLocked(call, s))
        assertTrue(isTouchLocked(progress, s))
        assertFalse(isTouchLocked(infoRam, s))
        assertTrue(isTouchLocked(infoDb, s))
    }

    @Test
    fun idlePillIsNeverLocked() {
        assertFalse(isTouchLocked(null, SettingsData(touchLock = true)))
    }

    @Test
    fun callOutranksProgressAndMusic() {
        val state = resolveIsland(listOf(media, progress, call, infoRam), expanded = false, dual = true)
        assertEquals(call, state.primary)
        assertEquals(progress, state.secondary)
    }

    @Test
    fun riskyFeaturesDefaultOff() {
        val d = SettingsData()
        assertFalse(d.popupBlock)
        assertFalse(d.popupAck)
        assertFalse(d.dbEnabled)
        assertFalse(d.touchLock)
    }
}
