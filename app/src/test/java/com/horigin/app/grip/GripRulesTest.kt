package com.horigin.app.grip

import android.media.AudioManager
import com.horigin.app.capsule.CapsuleLook
import com.horigin.app.grip.GripRules.Ring
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
            for (side in GripRules.LEFT..GripRules.SPLIT) for (percent in GripRules.HIGHEST..GripRules.LOWEST step 5) for (swap in listOf(false, true)) {
                val s = GripRules.place(side, w, h, percent, size = 266, gap = 35, edge = 14, answerTop = swap, answerLeft = swap)
                for ((x, y) in listOf(s.answerX to s.answerY, s.declineX to s.declineY)) {
                    assertTrue("$w $side $percent", x - 133 >= 0 && x + 133 <= w && y - 133 >= 0 && y + 133 <= h)
                }
                assertTrue(abs(s.answerX - s.declineX) >= 266 || abs(s.answerY - s.declineY) >= 266)
            }
        }
    }

    @Test
    fun answerStandsWhereTheUserWantsIt() {
        fun at(side: Int, top: Boolean, left: Boolean) =
            GripRules.place(side, 1080, 2376, 60, size = 266, gap = 35, edge = 14, answerTop = top, answerLeft = left)
        for (side in listOf(GripRules.LEFT, GripRules.RIGHT)) for (left in listOf(false, true)) {
            assertTrue("above", at(side, true, left).run { answerY < declineY && answerX == declineX })
            assertTrue("below", at(side, false, left).run { answerY > declineY && answerX == declineX })
        }
        for (top in listOf(false, true)) {
            assertTrue("left", at(GripRules.SPLIT, top, true).run { answerX < declineX && answerY == declineY })
            assertTrue("right", at(GripRules.SPLIT, top, false).run { answerX > declineX && answerY == declineY })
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
    fun ringsOnVibrateAndSilentToo() {
        val normal = AudioManager.MODE_NORMAL
        assertTrue("heard", GripRules.ringing(AudioManager.MODE_RINGTONE, AudioManager.RINGER_MODE_NORMAL, phoneCall = false, talked = false))
        for (ringer in listOf(AudioManager.RINGER_MODE_VIBRATE, AudioManager.RINGER_MODE_SILENT)) {
            assertTrue("quiet", GripRules.ringing(normal, ringer, phoneCall = true, talked = false))
            assertFalse("no call", GripRules.ringing(normal, ringer, phoneCall = false, talked = false))
            assertFalse("just ended", GripRules.ringing(normal, ringer, phoneCall = true, talked = true))
            assertFalse("on or dialing", GripRules.ringing(AudioManager.MODE_IN_CALL, ringer, phoneCall = true, talked = false))
        }
        assertFalse(GripRules.ringing(normal, AudioManager.RINGER_MODE_NORMAL, phoneCall = true, talked = false))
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
