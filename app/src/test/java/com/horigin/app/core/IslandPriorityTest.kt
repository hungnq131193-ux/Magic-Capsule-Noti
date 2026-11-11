package com.horigin.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IslandPriorityTest {
    private val media = IslandContent.Media("t", "a", null, true, 0, 0, 1f, 0, false)
    private val charge = IslandContent.Charge(80, true)
    private val notif = IslandContent.Notif("k", null, "title", "text", null)

    @Test
    fun kindOrderMatchesPlanPriority() {
        assertEquals(
            listOf(IslandKind.CALL, IslandKind.PROGRESS, IslandKind.MEDIA, IslandKind.CHARGE, IslandKind.NOTIF, IslandKind.INFO),
            IslandKind.entries.toList(),
        )
    }

    @Test
    fun highestPriorityBecomesPrimaryAndNextBecomesSecondary() {
        val state = resolveIsland(listOf(notif, charge, media), expanded = false, dual = true)
        assertEquals(media, state.primary)
        assertEquals(charge, state.secondary)
    }

    @Test
    fun dualIslandOffHidesSecondary() {
        val state = resolveIsland(listOf(notif, media), expanded = true, dual = false)
        assertEquals(media, state.primary)
        assertNull(state.secondary)
        assertEquals(true, state.expanded)
    }

    @Test
    fun emptyQueueIsIdle() {
        val state = resolveIsland(emptyList(), expanded = false, dual = true)
        assertNull(state.primary)
        assertNull(state.secondary)
    }
}
