package com.horigin.app.capsule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapsuleLookTest {
    private val click = 1
    private val swipe = 2
    private val appCancel = 8

    @Test
    fun userRemovalIsImmediateButAppRemovalKeepsTheCapsuleReadable() {
        assertEquals(0L, CapsulePolicy.removalDelayMs(click, shownMs = 100, isShort = true))
        assertEquals(0L, CapsulePolicy.removalDelayMs(swipe, shownMs = 100, isShort = true))
        // Group dismissed (12) and timeout (19) are not updates either.
        assertEquals(0L, CapsulePolicy.removalDelayMs(12, shownMs = 100, isShort = true))
        assertEquals(0L, CapsulePolicy.removalDelayMs(19, shownMs = 100, isShort = false))
        // Readable for at least 4 s in total, and 1.2 s to wait for a cancel + repost update.
        assertEquals(3_500L, CapsulePolicy.removalDelayMs(appCancel, shownMs = 500, isShort = true))
        assertEquals(1_200L, CapsulePolicy.removalDelayMs(appCancel, shownMs = 9_000, isShort = true))
        // A finished call or download only waits for a possible repost.
        assertEquals(1_200L, CapsulePolicy.removalDelayMs(appCancel, shownMs = 500, isShort = false))
    }

    @Test
    fun chipKeepsWholeWordsAndTheGivenName() {
        assertEquals("Minh Anh", CapsuleLook.shortName("Minh Anh"))
        assertEquals("Minh Anh", CapsuleLook.shortName("Nguyễn Minh Anh"))
        assertEquals("Lan", CapsuleLook.shortName("Nhóm gia đình · Lan"))
        assertEquals("Quỳnh", CapsuleLook.shortName("Nguyễn Hoàng Phương Quỳnh"))
        assertEquals("Superca…", CapsuleLook.shortName("Supercalifragilistic"))
        assertEquals("", CapsuleLook.shortName("  "))
    }

    @Test
    fun neverSplitsAnEmojiInHalf() {
        val out = CapsuleLook.shortName("😀😀😀😀😀😀😀😀😀")
        assertFalse(Character.isHighSurrogate(out.dropLast(1).last()))
        CapsuleLook.subtitleFrames("A", "😀".repeat(40)).forEach {
            assertFalse(it, Character.isHighSurrogate(it.last()) || Character.isLowSurrogate(it.first()))
        }
    }

    @Test
    fun subtitlesShowNameThenWholeWordsThenTheRestLine() {
        val frames = CapsuleLook.subtitleFrames("Minh Anh", "Tối nay ăn gì? Em đang ở siêu thị nè")
        assertEquals("Minh Anh", frames.first())
        assertEquals("Tối nay ăn gì? Em đang ở siêu thị nè", frames.drop(1).joinToString(" "))
        assertTrue(frames.drop(1).all { it.length <= CapsuleLook.FRAME_CHARS })
    }

    @Test
    fun subtitlesAreBoundedForVeryLongMessages() {
        val frames = CapsuleLook.subtitleFrames("Lan", "rất dài ".repeat(200))
        assertEquals(1 + CapsuleLook.MAX_TEXT_FRAMES, frames.size)
        assertTrue(frames.last().endsWith("…"))
        assertTrue(CapsuleLook.subtitleDurationMs(frames) <= 16_000L)
    }

    @Test
    fun subtitlesNeedTwoDifferentLines() {
        assertEquals(listOf("Zalo"), CapsuleLook.subtitleFrames("Zalo", ""))
        assertEquals(listOf("Zalo"), CapsuleLook.subtitleFrames("Zalo", "Zalo"))
    }

    @Test
    fun accentComesFromTheLogoAndStaysReadableOnBlack() {
        val blue = 0xFF0033AA.toInt()
        val white = 0xFFFFFFFF.toInt()
        val accent = CapsuleLook.accentFrom(IntArray(100) { if (it < 30) blue else white }, fallback = 1)
        assertTrue((accent and 0xFF) > ((accent ushr 16) and 0xFF))
        assertTrue(CapsuleLook.luminance(accent) >= CapsuleLook.MIN_LUMINANCE)
        // Grey or transparent logos have no accent.
        assertEquals(1, CapsuleLook.accentFrom(IntArray(50) { 0xFF777777.toInt() }, fallback = 1))
        assertEquals(1, CapsuleLook.accentFrom(IntArray(50) { 0x000033AA }, fallback = 1))
    }

    @Test
    fun backgroundIsAlmostBlackButKeepsTheHue() {
        val bg = CapsuleLook.tintedBlack(0xFF4080FF.toInt())
        assertEquals(0xFF, bg ushr 24)
        assertTrue(CapsuleLook.luminance(bg) < 0.03)
        assertTrue((bg and 0xFF) > ((bg ushr 16) and 0xFF))
    }

    @Test
    fun liveChipFramesRunThroughFullNotificationContentOnNativeIsland() {
        val chipFrames = CapsuleLook.messageFrames("Minh Anh", "Tối nay ăn gì? Em đang ở siêu thị nè", person = true)
        assertEquals("Minh Anh", chipFrames.first())
        assertEquals("Tối nay ăn gì? Em đang ở siêu thị nè", chipFrames.drop(1).joinToString(" "))
        assertTrue(chipFrames.drop(1).all { it.length <= CapsuleLook.LIVE_CHIP_FRAME_CHARS })
    }

    @Test
    fun picksAStyleFromTheKindOfEvent() {
        fun style(category: String? = null, progress: Boolean = false, chrono: Boolean = false, call: Int = 0, short: Boolean = false) =
            CapsuleLook.styleFor(short, category, progress, chrono, call)
        assertEquals(CapsuleLook.Style.MESSAGE, style(short = true))
        assertEquals(CapsuleLook.Style.CALL, style(category = "call"))
        assertEquals(CapsuleLook.Style.CALL, style(call = 2, chrono = true))
        assertEquals(CapsuleLook.Style.NAVIGATION, style(category = "navigation"))
        assertEquals(CapsuleLook.Style.PROGRESS, style(progress = true))
        assertEquals(CapsuleLook.Style.TIMER, style(chrono = true))
        assertEquals(CapsuleLook.Style.PLAIN, style())
    }

    @Test
    fun replaysOnlyFreshUnseenMessages() {
        assertTrue(CapsulePolicy.shouldReplayShort(nowMs = 100_000, postedMs = 70_000, lastConnectedMs = 60_000))
        assertFalse(CapsulePolicy.shouldReplayShort(nowMs = 100_000, postedMs = 30_000, lastConnectedMs = 20_000))
        // Already delivered before the listener dropped.
        assertFalse(CapsulePolicy.shouldReplayShort(nowMs = 100_000, postedMs = 70_000, lastConnectedMs = 80_000))
    }

    @Test
    fun updatesOfOngoingItemsAreSpacedOneSecondApart() {
        assertEquals(0L, gapDelayMs(nowMs = 5_000, lastMs = 0, gapMs = 1_000))
        assertEquals(400L, gapDelayMs(nowMs = 1_600, lastMs = 1_000, gapMs = 1_000))
    }

    @Test
    fun opaqueBoundsStripsOuterTransparentIconMargins() {
        val w = 20
        val h = 20
        val px = IntArray(w * h)
        for (y in 4 until 16) {
            for (x in 5 until 17) {
                px[y * w + x] = 0xFF2F80ED.toInt()
            }
        }
        val bounds = CapsuleLook.opaqueBounds(px, w, h)
        org.junit.Assert.assertArrayEquals(intArrayOf(5, 4, 17, 16), bounds)
        org.junit.Assert.assertNull(CapsuleLook.opaqueBounds(IntArray(w * h), w, h))
    }

    @Test
    fun contentBoundsStripsDarkAdaptiveBackgroundAroundBrightEmblem() {
        // Simulates YouTube Music's #181818 dark squircle background around a central #FF0033 red disc.
        val w = 30
        val h = 30
        val px = IntArray(w * h) { 0xFF181818.toInt() }
        for (y in 8 until 22) {
            for (x in 8 until 22) {
                px[y * w + x] = 0xFFFF0033.toInt()
            }
        }
        val bounds = CapsuleLook.contentBounds(px, w, h)
        org.junit.Assert.assertArrayEquals(intArrayOf(8, 8, 22, 22), bounds)
    }

    @Test
    fun headlinesKeepTheirBeginningInsteadOfOnlyTheirLastWords() {
        // Build 98 showed only "báo mới" for this title.
        assertEquals(listOf("Thông", "báo mới"), CapsuleLook.messageFrames("Thông báo mới", "", person = false))
        assertEquals("Đơn hàng", CapsuleLook.messageFrames("Đơn hàng đã giao", "Mở xem", person = false).first())
        assertEquals(listOf("Messenger"), CapsuleLook.messageFrames("Messenger", "", person = false))
        assertEquals(
            listOf("💰 +500K", "VietinBank", "TK 1234", "+500.000đ"),
            CapsuleLook.messageFrames("VietinBank", "TK 1234 +500.000đ", person = false),
        )
        assertEquals("Minh Anh", CapsuleLook.messageFrames("Nguyễn Minh Anh", "Alo", person = true).first())
    }

    @Test
    fun loginCodesAndMoneyComeFirst() {
        assertEquals(listOf("🔑 OTP", "482913"), CapsuleLook.highlight("Ma OTP cua ban la 482913. Het han sau 5 phut"))
        assertEquals(listOf("🔑 OTP", "5521"), CapsuleLook.highlight("Mã xác nhận: 5521"))
        assertEquals(listOf("💰 +500K"), CapsuleLook.highlight("TK 1234 +500.000đ. SD 2.000.000đ"))
        assertEquals(listOf("-12,5Tr"), CapsuleLook.highlight("GD: -12,500,000VND"))
        assertEquals(listOf("+1,05Tr"), CapsuleLook.highlight("+1.050.000 VND"))
        assertEquals(listOf("+1.234.567"), CapsuleLook.highlight("+1.234.567đ"))
    }

    @Test
    fun ordinaryNumbersAreNotCodesOrPayments() {
        assertTrue(CapsuleLook.highlight("Mã đơn 12345678 đang giao").isEmpty())
        assertTrue(CapsuleLook.highlight("Giá chỉ 500.000đ").isEmpty())
        assertTrue(CapsuleLook.highlight("Không chia sẻ OTP cho ai").isEmpty())
        assertTrue(CapsuleLook.highlight("Hẹn 8h tối nay").isEmpty())
    }

    @Test
    fun hiddenTextStillTellsWhatArrived() {
        assertEquals("💬 3 tin", CapsuleLook.kindChip("msg", true, 3))
        assertEquals("💬 Mới", CapsuleLook.kindChip(null, true, 0))
        assertEquals("📧 Mới", CapsuleLook.kindChip("email", false, 0))
        assertEquals("🔔 Mới", CapsuleLook.kindChip(null, false, 0))
    }

    @Test
    fun codesStayOnScreenLongerThanWords() {
        assertTrue(CapsuleLook.chipFrameMs("482913") > CapsuleLook.chipFrameMs("Minh Anh"))
    }

    @Test
    fun smallSymbolsAreEnlargedButFullArtworkIsNotCut() {
        assertEquals(1.35f, CapsuleLook.symbolZoom(intArrayOf(32, 32, 160, 160), 192), 0.001f)
        assertEquals(1f, CapsuleLook.symbolZoom(intArrayOf(0, 0, 192, 192), 192), 0.001f)
        // Off centre: limited by the side that is closest to the edge.
        assertEquals(1f, CapsuleLook.symbolZoom(intArrayOf(60, 60, 190, 120), 192), 0.001f)
        assertEquals(1.45f, CapsuleLook.symbolZoom(intArrayOf(90, 90, 102, 102), 192), 0.001f)
    }
}
