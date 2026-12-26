package com.horigin.app.grip

import com.horigin.app.capsule.CapsuleLook
import com.horigin.app.grip.GripRules.Ring
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GripRulesTest {
    private fun ring(isCall: Boolean, callType: Int, fullScreen: Boolean, vararg labels: String) = GripRules.ring(
        isCall, callType, labels.any(CapsuleLook::isAnswerCallLabel), labels.any(CapsuleLook::isDeclineCallLabel),
        labels.any(CapsuleLook::isHangUpLabel), fullScreen,
    )

    @Test
    fun buttonsFollowTheHandUnlessTheSideIsFixed() {
        assertEquals(GripRules.LEFT, GripRules.side(GripRules.AUTO, GripRules.HAND_LEFT, GripRules.RIGHT))
        assertEquals(GripRules.RIGHT, GripRules.side(GripRules.AUTO, GripRules.HAND_RIGHT, GripRules.LEFT))
        assertEquals(GripRules.SPLIT, GripRules.side(GripRules.AUTO, GripRules.HANDS_BOTH, GripRules.LEFT))
        for (hand in listOf(GripRules.NOT_HELD, GripRules.UNKNOWN, 99)) {
            assertEquals("stays", GripRules.LEFT, GripRules.side(GripRules.AUTO, hand, GripRules.LEFT))
        }
        assertEquals("fixed", GripRules.RIGHT, GripRules.side(GripRules.RIGHT, GripRules.HAND_LEFT, GripRules.LEFT))
    }

    @Test
    fun buttonsStayOnScreenAndApart() {
        for ((w, h) in listOf(1080 to 2376, 2376 to 1080)) {
            for (side in GripRules.LEFT..GripRules.SPLIT) for (percent in GripRules.HIGHEST..GripRules.LOWEST step 5) {
                val s = GripRules.place(side, w, h, percent, size = 252, gap = 42, edge = 30)
                for ((x, y) in listOf(s.answerX to s.answerY, s.declineX to s.declineY)) {
                    assertTrue("$w $side $percent", x - 126 >= 0 && x + 126 <= w && y - 126 >= 0 && y + 126 <= h)
                }
                assertTrue(abs(s.answerX - s.declineX) >= 252 || abs(s.answerY - s.declineY) >= 252)
            }
        }
    }

    @Test
    fun knowsARingingCall() {
        assertEquals("CallStyle", Ring.BUTTONS, ring(true, 1, true))
        assertEquals("Vietnamese", Ring.BUTTONS, ring(true, 0, true, "Từ chối", "Trả lời"))
        assertEquals("no category", Ring.BUTTONS, ring(false, 0, true, "DECLINE", "ANSWER"))
        assertEquals("Chinese", Ring.BUTTONS, ring(true, 0, false, "拒绝", "接听"))
        assertEquals("no buttons", Ring.OPEN_ONLY, ring(true, 0, true))
    }

    @Test
    fun leavesEverythingElseAlone() {
        assertEquals("on", Ring.NONE, ring(true, 2, false, "Hang up"))
        assertEquals("screened", Ring.NONE, ring(true, 3, true))
        assertEquals("on, no CallStyle", Ring.NONE, ring(true, 0, true, "Kết thúc cuộc gọi"))
        assertEquals("message", Ring.NONE, ring(false, 0, false, "Trả lời", "Bỏ qua"))
        assertEquals("file or invitation", Ring.NONE, ring(false, 0, false, "Accept", "Decline"))
        assertEquals("alarm", Ring.NONE, ring(false, 0, true, "Bỏ qua"))
    }
}
