package com.horigin.app.overlay

import com.horigin.app.capsule.CapsulePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DropGeometryTest {
    // 1080 x 2400 at 3x, camera in the middle of the status bar.
    private val card = CardBox(30f, 140f, 1050f, 560f, 90f)
    private val hole = CameraHole(540f, 60f, 36f)
    private fun at(t: Float) = DropGeometry.frame(t, card, hole, 3f)

    @Test
    fun startsHiddenBehindTheCamera() {
        val f = at(0f)
        assertTrue(f.left >= hole.cx - hole.radius && f.right <= hole.cx + hole.radius)
        assertTrue(f.top >= hole.cy - hole.radius && f.bottom <= hole.cy + hole.radius)
        assertEquals(0f, f.glow, 0f)
        assertEquals(0f, f.neck, 0f)
    }

    @Test
    fun endsExactlyOnTheCard() {
        val f = at(1f)
        assertEquals(card.left, f.left, 0.01f)
        assertEquals(card.top, f.top, 0.01f)
        assertEquals(card.right, f.right, 0.01f)
        assertEquals(card.bottom, f.bottom, 0.01f)
        assertEquals(card.corner, f.corner, 0.01f)
        assertEquals(0f, f.sag, 0.01f)
        assertEquals(0f, f.neck, 0f)
        assertEquals(0f, f.glow, 0f)
        assertEquals(0f, f.milk, 0.001f)
    }

    @Test
    fun staysInsideTheWindowAndNeverJumps() {
        var prev = at(0f)
        for (i in 1..720) {
            val f = at(i / 720f)
            assertTrue(f.left >= card.left - 0.01f && f.right <= card.right + 0.01f)
            // 20 dp below the card belong to the window; glow needs about 7 of them.
            assertTrue(f.bottom + maxOf(f.sag, 0f) <= card.bottom + 13 * 3f)
            assertTrue(f.corner * 2 <= minOf(f.right - f.left, f.bottom - f.top) + 0.01f)
            assertTrue(f.right - f.left >= prev.right - prev.left - 0.01f)
            assertTrue("jump at $i", kotlin.math.abs(f.bottom - prev.bottom) < 12f && kotlin.math.abs(f.left - prev.left) < 12f)
            for (v in listOf(f.glow, f.milk)) assertTrue(v in 0f..1f)
            prev = f
        }
    }

    @Test
    fun leavingDoesNotWobble() {
        for (i in 0..100) assertEquals(0f, DropGeometry.frame(i / 100f, card, hole, 3f, entering = false).sag, 0f)
    }

    @Test
    fun onlyChosenAppsUseTheCard() {
        val apps = setOf("com.zing.zalo")
        assertTrue(CapsulePolicy.goesOnCard(true, true, false, "com.zing.zalo", apps))
        assertFalse(CapsulePolicy.goesOnCard(true, true, false, "com.other", apps))
        assertFalse(CapsulePolicy.goesOnCard(false, true, true, "com.zing.zalo", apps))
        assertFalse(CapsulePolicy.goesOnCard(true, false, false, "com.zing.zalo", apps))
        assertTrue(CapsulePolicy.goesOnCard(true, true, true, "com.horigin.app", emptySet()))
    }

    @Test
    fun ownReplyIsNotShownAgain() {
        fun own(key: String, text: String, now: Long) = CapsulePolicy.isOwnReply(key, text, now, "k", "Ok nhé", 1_000L)
        assertTrue(own("k", "Bạn: Ok nhé", 2_000L))
        assertFalse(own("k", "Mua sữa nữa", 2_000L))
        assertFalse(own("other", "Ok nhé", 2_000L))
        assertFalse(own("k", "Ok nhé", 60_000L))
    }
}
