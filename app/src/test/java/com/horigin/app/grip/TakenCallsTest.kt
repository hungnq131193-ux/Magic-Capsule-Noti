package com.horigin.app.grip

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TakenCallsTest {
    private val calls = TakenCalls()

    @Test
    fun anAnsweredCallStaysTakenWhileItIsOn() {
        calls.add(listOf("zalo"), answered = true, now = 0)
        calls.over("zalo")
        calls.talking()
        assertTrue(calls.has("zalo", 3_600_000, talking = true))
    }

    @Test
    fun theNextCallOfTheSamePersonRingsAgain() {
        calls.add(listOf("zalo"), answered = true, now = 0)
        calls.talking()
        calls.quiet(now = 8_000)
        assertFalse("called back at once", calls.has("zalo", 9_000, talking = false))
        assertFalse("during another call", calls.has("zalo", 3_600_000, talking = true))
    }

    @Test
    fun aCallThatIsStillConnectingIsKept() {
        calls.add(listOf("zalo"), answered = true, now = 0)
        calls.quiet(now = 5_000)
        assertTrue(calls.has("zalo", 6_000, talking = false))
        calls.quiet(now = TakenCalls.ANSWERED_MS)
        assertTrue(calls.isEmpty)
    }

    @Test
    fun aDeclinedCallMayRingAgainUnderAllItsNames() {
        calls.add(listOf("phone"), answered = false, now = 0)
        calls.same("phone", "dialer")
        calls.over("phone")
        assertFalse(calls.has("dialer", 1_000, talking = false))
    }

    @Test
    fun theEndOfOneCallLeavesTheOther() {
        calls.add(listOf("zalo"), answered = true, now = 0)
        calls.add(listOf("phone", "dialer"), answered = true, now = 1_000)
        calls.forget("phone")
        assertFalse(calls.has("dialer", 2_000, talking = true))
        assertTrue(calls.has("zalo", 2_000, talking = true))
    }
}
