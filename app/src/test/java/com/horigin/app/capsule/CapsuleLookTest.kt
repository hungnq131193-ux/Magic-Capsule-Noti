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
        CapsuleLook.messageFrames("A", "😀".repeat(40), person = false).forEach {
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
    fun liveChipFramesSlideSmoothlyAcrossFullNotificationContent() {
        val chipFrames = CapsuleLook.messageFrames("Minh Anh", "Tối nay ăn gì? Em đang ở siêu thị nè", person = true)
        assertEquals("✦ Minh Anh", chipFrames.first())
        // Ribbon carries lookahead words into the native right-edge fade and finishes on the tail words.
        assertTrue(chipFrames.any { it.startsWith("Tối nay") })
        assertTrue(chipFrames.last().endsWith("thị nè"))
        assertTrue(chipFrames.size in 4..CapsuleLook.MAX_RIBBON_FRAMES)
        assertTrue(chipFrames.all { it.length <= CapsuleLook.RIBBON_WINDOW_CHARS })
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
    fun headlinesKeepTheirBeginningAndSlideIntoTheBody() {
        // Build 98 showed only "báo mới" for this title; ribbon starts right from the beginning.
        assertEquals("Thông báo", CapsuleLook.messageFrames("Thông báo mới", "", person = false).first().take(9))
        assertTrue(CapsuleLook.messageFrames("Đơn hàng đã giao", "Mở xem", person = false).first().startsWith("📦 Đã giao"))
        assertEquals(listOf("Messenger"), CapsuleLook.messageFrames("Messenger", "", person = false))
        val bank = CapsuleLook.messageFrames("VietinBank", "TK 1234 +500.000đ", person = false)
        assertEquals("ılı +500K", bank.first())
        assertTrue(bank[1].startsWith("VietinBank"))
        assertEquals("✦ Minh Anh", CapsuleLook.messageFrames("Nguyễn Minh Anh", "Alo", person = true).first())
    }

    @Test
    fun loginCodesAreGroupedWithMiddleDotAndMoneyShowsScaleBars() {
        assertEquals("482·913", CapsuleLook.formatOtp("482913"))
        assertEquals("55·21", CapsuleLook.formatOtp("5521"))
        assertEquals("1234·5678", CapsuleLook.formatOtp("12345678"))
        assertEquals(listOf("🔑 OTP", "482·913"), CapsuleLook.highlight("Ma OTP cua ban la 482913. Het han sau 5 phut"))
        assertEquals(listOf("🔑 OTP", "55·21"), CapsuleLook.highlight("Mã xác nhận: 5521"))
        assertEquals(listOf("ıı +50K"), CapsuleLook.highlight("TK 1234 +50.000đ"))
        assertEquals(listOf("ılı +500K"), CapsuleLook.highlight("TK 1234 +500.000đ. SD 2.000.000đ"))
        assertEquals(listOf("ılıl +5Tr"), CapsuleLook.highlight("TK 1234 +5.000.000đ"))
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
    fun codesStayOnScreenLongerThanWordsAndRibbonGlidesAtSafeFps() {
        assertTrue(CapsuleLook.chipFrameMs("482·913", index = 1, total = 5) >= 2_300L)
        assertTrue(CapsuleLook.chipFrameMs("ılı +500K", index = 0, total = 4) >= 2_300L)
        assertEquals(CapsuleLook.RIBBON_FRAME_MS, CapsuleLook.chipFrameMs("Tối nay ăn", index = 2, total = 6))
        // Never exceed Android 17's 5 updates/sec notification rate limit (200 ms minimum).
        assertTrue(CapsuleLook.RIBBON_FRAME_MS >= 280L)
    }

    @Test
    fun detectsSmartStampsVoiceWaveformsComboBurstsAndCountdownHalo() {
        // A2: Money in/out & delivery stamps
        assertEquals(CapsuleLook.Stamp.MONEY_IN, CapsuleLook.detectStamp("VietinBank", "SD +500.000đ"))
        assertEquals(CapsuleLook.Stamp.MONEY_OUT, CapsuleLook.detectStamp("VCB", "GD -250.000 VND"))
        assertEquals(CapsuleLook.Stamp.OTP, CapsuleLook.detectStamp("Google", "Mã xác nhận: 482913"))
        assertEquals(CapsuleLook.Stamp.DELIVERY, CapsuleLook.detectStamp("Shopee", "Tài xế đang giao tới bạn, còn 4 phút"))
        assertEquals(68, CapsuleLook.deliveryProgress("Shopee", "Tài xế đang giao tới bạn, còn 4 phút"))
        assertEquals(100, CapsuleLook.deliveryProgress("Shopee", "Đơn hàng đã giao thành công"))

        // A2: Burst combo counter within 30s window
        val tracker = CapsuleLook.ComboTracker(windowMs = 30_000L)
        assertEquals(1, tracker.record("com.zing.zalo|Minh Anh", nowMs = 1_000L))
        assertEquals(2, tracker.record("com.zing.zalo|Minh Anh", nowMs = 8_000L))
        assertEquals(3, tracker.record("com.zing.zalo|Minh Anh", nowMs = 20_000L))
        assertEquals(1, tracker.record("com.zing.zalo|Minh Anh", nowMs = 60_000L))
        assertEquals("🔥 ×3 Minh", CapsuleLook.comboChip(count = 3, title = "Nguyễn Minh Anh", person = true, hidden = false))
        assertEquals("⚡ ×5 Minh", CapsuleLook.comboChip(count = 5, title = "Nguyễn Minh Anh", person = true, hidden = false))
        assertEquals("🔥 ×3 tin", CapsuleLook.comboChip(count = 3, title = "Zalo", person = false, hidden = true))

        // A4: Live voice waveform frames
        assertEquals(CapsuleLook.Stamp.VOICE, CapsuleLook.detectStamp("Minh Anh", "🎤 Thoại"))
        assertEquals(CapsuleLook.Stamp.VOICE, CapsuleLook.detectStamp("Minh Anh", "Tin nhắn thoại (0:12)"))
        val wave = CapsuleLook.messageFrames("Minh Anh", "Tin nhắn thoại (0:12)", person = true)
        assertEquals("✦ Minh Anh", wave.first())
        assertTrue(wave.drop(1).any { it.contains("ılılı") && it.contains("0:12") })
        assertTrue(wave.drop(1).any { it.contains("lılıl") && it.contains("0:12") })

        // A3: Countdown halo winds smoothly from full circle down to minimum visible arc
        assertEquals(1.0f, CapsuleLook.haloFraction(leftMs = 10_000L, totalMs = 10_000L), 0.001f)
        assertEquals(0.5f, CapsuleLook.haloFraction(leftMs = 5_000L, totalMs = 10_000L), 0.001f)
        assertEquals(0.08f, CapsuleLook.haloFraction(leftMs = 0L, totalMs = 10_000L), 0.001f)
    }

    @Test
    fun smallSymbolsAreEnlargedButFullArtworkIsNotCut() {
        assertEquals(1.35f, CapsuleLook.symbolZoom(intArrayOf(32, 32, 160, 160), 192), 0.001f)
        assertEquals(1f, CapsuleLook.symbolZoom(intArrayOf(0, 0, 192, 192), 192), 0.001f)
        // Off centre: limited by the side that is closest to the edge.
        assertEquals(1f, CapsuleLook.symbolZoom(intArrayOf(60, 60, 190, 120), 192), 0.001f)
        assertEquals(1.45f, CapsuleLook.symbolZoom(intArrayOf(90, 90, 102, 102), 192), 0.001f)
    }

    @Test
    fun arrivalMinutesComeOnlyFromDeliveryOrRideText() {
        assertEquals(4, CapsuleLook.etaMinutes("GrabFood", "Tài xế còn 4 phút nữa là tới"))
        assertEquals(5, CapsuleLook.etaMinutes("Be", "Tài xế sẽ đến trong 5 phút"))
        assertEquals(7, CapsuleLook.etaMinutes("Shopee", "Đơn hàng sẽ giao 7 phút nữa"))
        assertEquals(null, CapsuleLook.etaMinutes("Lan", "5 phút nữa em gọi lại"))
        assertEquals(null, CapsuleLook.etaMinutes("Lan", "Anh xem 5 phút nữa nhé"))
        assertEquals(null, CapsuleLook.etaMinutes("Shopee", "Đơn hàng đã giao thành công"))
        assertTrue(CapsuleLook.isTrip("Grab", "Tài xế đang đến điểm đón"))
        assertFalse(CapsuleLook.isTrip("Lịch", "Họp nhóm lúc 15:00"))
    }

    @Test
    fun onlyReplyAndReadButtonsAreCopied() {
        assertTrue(CapsuleLook.isReplyOrReadLabel("Trả lời"))
        assertTrue(CapsuleLook.isReplyOrReadLabel("Đánh dấu là đã đọc"))
        assertTrue(CapsuleLook.isReplyOrReadLabel("Mark as read"))
        assertFalse(CapsuleLook.isReplyOrReadLabel("Tắt tiếng"))
        assertFalse(CapsuleLook.isReplyOrReadLabel("Xóa"))
    }

    @Test
    fun detectsIncomingCallAnswerAndDeclineButtonLabels() {
        assertTrue(CapsuleLook.isAnswerCallLabel("Trả lời"))
        assertTrue(CapsuleLook.isAnswerCallLabel("Nghe"))
        assertTrue(CapsuleLook.isAnswerCallLabel("Chấp nhận"))
        assertTrue(CapsuleLook.isAnswerCallLabel("Answer"))
        assertTrue(CapsuleLook.isAnswerCallLabel("Accept"))
        assertFalse(CapsuleLook.isAnswerCallLabel("Từ chối"))
        assertFalse(CapsuleLook.isAnswerCallLabel("Nhắn tin"))

        assertTrue(CapsuleLook.isDeclineCallLabel("Từ chối"))
        assertTrue(CapsuleLook.isDeclineCallLabel("Kết thúc"))
        assertTrue(CapsuleLook.isDeclineCallLabel("Cúp máy"))
        assertTrue(CapsuleLook.isDeclineCallLabel("Decline"))
        assertTrue(CapsuleLook.isDeclineCallLabel("Reject"))
        assertTrue(CapsuleLook.isDeclineCallLabel("Hang up"))
        assertFalse(CapsuleLook.isDeclineCallLabel("Trả lời"))
    }

    @Test
    fun otpValidityAndRainSlot() {
        assertEquals(5, CapsuleLook.otpValidMinutes("Ma OTP 482913, có hiệu lực trong 5 phút"))
        assertEquals(3, CapsuleLook.otpValidMinutes("Mã xác thực 1234 sẽ hết hạn sau 3 phút."))
        assertEquals(10, CapsuleLook.otpValidMinutes("Your code is 5521. Valid for 10 minutes."))
        assertEquals(null, CapsuleLook.otpValidMinutes("Mã OTP của bạn là 482913"))
        assertEquals(2, com.horigin.app.sources.WeatherSource.firstRainSlot(listOf(0.0, 0.1, 0.4, 1.0)))
        assertEquals(null, com.horigin.app.sources.WeatherSource.firstRainSlot(listOf(0.5, 0.0)))
        assertEquals(null, com.horigin.app.sources.WeatherSource.firstRainSlot(listOf(0.0, 0.0)))
    }

    @Test
    fun weatherAlertsTakeTurnsWithTheTemperature() {
        val step = 30_000L
        assertEquals(0, CapsuleLook.weatherTurn(5 * step, 1, step))
        assertEquals(listOf(0, 1, 0, 1), (0 until 4).map { CapsuleLook.weatherTurn(it * step, 2, step) })
        assertEquals(listOf(0, 1, 2, 0), (0 until 4).map { CapsuleLook.weatherTurn(it * step, 3, step) })
    }
}
