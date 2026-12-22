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
    private fun at(t: Float) = DropGeometry.enter(t, card, hole, 3f)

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
        assertEquals(0f, f.light, 0.001f)
        assertEquals(1f, f.show, 0f)
    }

    private fun size(f: DropFrame) = (f.right - f.left) + (f.bottom - f.top)

    @Test
    fun entersWithoutAHitchAndStaysInTheWindow() {
        val frames = (0..60).map { at(it / 60f) }
        for (f in frames) {
            // 10 dp beside the card and 30 dp below it belong to the window.
            assertTrue(f.left >= card.left - 10 * 3f && f.right <= card.right + 10 * 3f)
            assertTrue(f.bottom + maxOf(f.sag, 0f) <= card.bottom + 26 * 3f)
            assertTrue(f.corner * 2 <= minOf(f.right - f.left, f.bottom - f.top) + 0.01f)
            for (v in listOf(f.glow, f.light, f.show)) assertTrue(v in 0f..1f)
        }
        val steps = frames.zipWithNext { a, b -> size(b) - size(a) }
        val fastest = steps.max()
        val peak = steps.indexOf(fastest)
        assertTrue("largest step $fastest", fastest < 0.13f * size(at(1f)))
        // Growth only speeds up until its peak. test2 stopped after the fall and then shot out.
        for (i in 9 until peak) assertTrue("hitch at frame $i: ${steps[i]} -> ${steps[i + 1]}", steps[i + 1] >= steps[i] * 0.9f)
    }

    @Test
    fun leavesFromWhateverWasOnScreen() {
        for (start in listOf(0.3f, 0.45f, 1f)) {
            val from = at(start)
            val first = DropGeometry.exit(0f, from, hole, 3f)
            assertEquals(from.left, first.left, 0.01f)
            assertEquals(from.bottom, first.bottom, 0.01f)
            assertEquals(from.light, first.light, 0.01f)
            var prev = first
            for (i in 1..40) {
                val f = DropGeometry.exit(i / 40f, from, hole, 3f)
                assertTrue("grows at $i", size(f) <= size(prev) + 0.01f)
                prev = f
            }
            assertTrue(prev.bottom <= hole.cy + hole.radius && prev.show == 0f && prev.glow == 0f)
        }
    }

    @Test
    fun onlyChosenAppsUseTheCard() {
        val apps = setOf("com.zing.zalo")
        assertTrue(CapsulePolicy.goesOnCard(true, true, false, "com.zing.zalo", apps))
        assertFalse(CapsulePolicy.goesOnCard(true, true, false, "com.other", apps))
        assertFalse(CapsulePolicy.goesOnCard(false, true, true, "com.zing.zalo", apps))
        assertFalse(CapsulePolicy.goesOnCard(true, false, false, "com.zing.zalo", apps))
        assertTrue(CapsulePolicy.goesOnCard(true, true, true, "com.horigin.app", emptySet()))
        assertTrue(CapsulePolicy.goesOnCard(true, true, false, "com.other", apps, allApps = true))
    }

    @Test
    fun codesAndDeliveriesDripOnceButKeepTheirCapsule() {
        assertTrue(CapsulePolicy.liveAlsoOnCard(alreadyLive = false, isOtp = false))
        assertFalse(CapsulePolicy.liveAlsoOnCard(alreadyLive = true, isOtp = false))
        assertTrue(CapsulePolicy.liveAlsoOnCard(alreadyLive = true, isOtp = true))
    }

    @Test
    fun incomingCallsAndMessagesFitTheCardWhileAnsweredCallsAndOwnEventsStayOnCapsule() {
        assertTrue(CapsulePolicy.fitsCard(isCall = false, isOwn = false))
        assertTrue(CapsulePolicy.fitsCard(isCall = true, isOwn = false, incomingCall = true))
        assertFalse(CapsulePolicy.fitsCard(isCall = true, isOwn = false, incomingCall = false))
        assertFalse(CapsulePolicy.fitsCard(isCall = false, isOwn = true))
    }

    @Test
    fun showsDistinctFallingDropletBeforeSpreadingQuicklyEnoughToRead() {
        // At ~110 ms into the animation, the shape is still a compact falling water droplet tethered to the camera.
        val dropT = 110f / DropGeometry.ENTER_MS
        val drop = at(dropT)
        val dropW = drop.right - drop.left
        assertTrue("droplet should stay compact ($dropW px)", dropW <= hole.radius * 3.4f)
        assertTrue("droplet must have fallen below camera center", (drop.top + drop.bottom) / 2f > hole.cy + hole.radius)
        assertTrue("liquid neck must still tether droplet to camera", drop.neck > 2f)

        // Total motion is slower than 600 ms so the drop is clearly visible, yet readable within ~450 ms.
        assertTrue(DropGeometry.ENTER_MS in 720L..840L)
        val readable = at(450f / DropGeometry.ENTER_MS)
        assertTrue(size(readable) > 0.9f * size(at(1f)))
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
