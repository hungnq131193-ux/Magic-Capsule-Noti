package com.horigin.app.capsule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapsulePolicyTest {

    @Test
    fun spacesBurstPostsWithoutStarvingTheLatestMessage() {
        assertEquals(0L, burstDelayMs(nowMs = 10_000, lastNotifyAtMs = 0))
        assertEquals(0L, burstDelayMs(nowMs = 10_500, lastNotifyAtMs = 10_000))
        assertEquals(500L, burstDelayMs(nowMs = 10_000, lastNotifyAtMs = 10_000))
        // Later arrivals in one burst keep the same deadline instead of pushing it back.
        assertEquals(10_500L, 10_100 + burstDelayMs(nowMs = 10_100, lastNotifyAtMs = 10_000))
        assertEquals(10_500L, 10_400 + burstDelayMs(nowMs = 10_400, lastNotifyAtMs = 10_000))
    }

    @Test
    fun acceptsOngoingWithProgressChronometerCallOrProgressStyle() {
        assertTrue(
            CapsulePolicy.shouldAcceptOngoing(
                hasProgress = true,
                hasChronometer = false,
                category = null,
                template = null,
                callType = 0,
            ),
        )
        assertTrue(
            CapsulePolicy.shouldAcceptOngoing(
                hasProgress = false,
                hasChronometer = true,
                category = "service",
                template = null,
                callType = 0,
            ),
        )
        assertTrue(
            CapsulePolicy.shouldAcceptOngoing(
                hasProgress = false,
                hasChronometer = false,
                category = "navigation",
                template = null,
                callType = 0,
            ),
        )
        assertTrue(
            CapsulePolicy.shouldAcceptOngoing(
                hasProgress = false,
                hasChronometer = false,
                category = null,
                template = "android.app.Notification\$CallStyle",
                callType = 0,
            ),
        )
        assertTrue(
            CapsulePolicy.shouldAcceptOngoing(
                hasProgress = false,
                hasChronometer = false,
                category = null,
                template = "android.app.Notification\$ProgressStyle",
                callType = 0,
            ),
        )
        assertTrue(
            CapsulePolicy.shouldAcceptOngoing(
                hasProgress = false,
                hasChronometer = false,
                category = null,
                template = null,
                callType = 1,
            ),
        )
        assertTrue(
            CapsulePolicy.shouldAcceptOngoing(
                hasProgress = false,
                hasChronometer = false,
                category = "call",
                template = null,
                callType = 0,
                hasFullScreenIntent = true,
            ),
        )
    }

    @Test
    fun rejectsIdleBackgroundOngoingServiceNotification() {
        assertFalse(
            CapsulePolicy.shouldAcceptOngoing(
                hasProgress = false,
                hasChronometer = false,
                category = "service",
                template = null,
                callType = 0,
            ),
        )
        assertEquals(
            CapsulePolicy.Kind.REJECT,
            CapsulePolicy.classifyNotification(
                isOngoing = true,
                shortEnabled = true,
                ongoingEnabled = true,
                importance = 2,
                hasProgress = false,
                hasChronometer = false,
                category = "service",
                template = null,
                callType = 0,
            ),
        )
    }

    @Test
    fun classifiesBannerGentleShadeOnlyAndAlertingOngoingNotifications() {
        // Clearable shade-only / MagicOS Gentle IMPORTANCE_MIN (1) must NOT be dropped.
        assertEquals(
            CapsulePolicy.Kind.SHORT,
            CapsulePolicy.classifyNotification(
                isOngoing = false,
                shortEnabled = true,
                ongoingEnabled = false,
                importance = 1,
                hasProgress = false,
                hasChronometer = false,
                category = null,
                template = null,
                callType = 0,
            ),
        )
        // Ongoing banner alert (IMPORTANCE_HIGH = 4, e.g. delivery or non-CallStyle VoIP) shows as SHORT.
        assertEquals(
            CapsulePolicy.Kind.SHORT,
            CapsulePolicy.classifyNotification(
                isOngoing = true,
                shortEnabled = true,
                ongoingEnabled = true,
                importance = 4,
                hasProgress = false,
                hasChronometer = false,
                category = "status",
                template = null,
                callType = 0,
            ),
        )
        // Fresh ongoing message category also shows as SHORT instead of being silently dropped.
        assertEquals(
            CapsulePolicy.Kind.SHORT,
            CapsulePolicy.classifyNotification(
                isOngoing = true,
                shortEnabled = true,
                ongoingEnabled = true,
                importance = 3,
                hasProgress = false,
                hasChronometer = false,
                category = "msg",
                template = null,
                callType = 0,
                isFreshAlert = true,
            ),
        )
        // IMPORTANCE_NONE (0) is rejected.
        assertEquals(
            CapsulePolicy.Kind.REJECT,
            CapsulePolicy.classifyNotification(
                isOngoing = false,
                shortEnabled = true,
                ongoingEnabled = true,
                importance = 0,
                hasProgress = false,
                hasChronometer = false,
                category = "msg",
                template = null,
                callType = 0,
            ),
        )
    }

    @Test
    fun preservesSummaryOnlyAlertsAndSkipsDuplicateGroupSummaries() {
        // App posts ONLY a group summary with real message text -> must NOT skip.
        assertFalse(
            CapsulePolicy.shouldSkipGroupSummary(
                isGroupSummary = true,
                recentChildInGroup = false,
                hasTextContent = true,
            ),
        )
        // Child notification in same group already fired -> skip duplicate summary.
        assertTrue(
            CapsulePolicy.shouldSkipGroupSummary(
                isGroupSummary = true,
                recentChildInGroup = true,
                hasTextContent = true,
            ),
        )
        // Empty summary -> skip.
        assertTrue(
            CapsulePolicy.shouldSkipGroupSummary(
                isGroupSummary = true,
                recentChildInGroup = false,
                hasTextContent = false,
            ),
        )
    }

    @Test
    fun schedulesPostBannerRefreshForHighImportanceAndFullScreenBanners() {
        assertTrue(CapsulePolicy.shouldSchedulePostBannerRefresh(importance = 4, hasFullScreenIntent = false))
        assertTrue(CapsulePolicy.shouldSchedulePostBannerRefresh(importance = 3, hasFullScreenIntent = true))
        assertFalse(CapsulePolicy.shouldSchedulePostBannerRefresh(importance = 3, hasFullScreenIntent = false))
        assertFalse(CapsulePolicy.shouldSchedulePostBannerRefresh(importance = 2, hasFullScreenIntent = false))
    }

    @Test
    fun filtersAllowedAppsInAllAppsExcludedAndPerAppModes() {
        val picked = setOf("com.zing.zalo")
        val blocked = setOf("com.shopee.vn")
        assertFalse(CapsulePolicy.isAppAllowed("com.horigin.app", "com.horigin.app", allApps = true, picked, blocked))
        assertFalse(CapsulePolicy.isAppAllowed("android", "com.horigin.app", allApps = true, picked, blocked))
        assertFalse(CapsulePolicy.isAppAllowed("com.android.systemui", "com.horigin.app", allApps = true, picked, blocked))
        assertTrue(CapsulePolicy.isAppAllowed("com.android.providers.downloads", "com.horigin.app", allApps = true, picked, blocked))
        assertFalse(CapsulePolicy.isAppAllowed("com.shopee.vn", "com.horigin.app", allApps = true, picked, blocked))
        assertTrue(CapsulePolicy.isAppAllowed("com.zing.zalo", "com.horigin.app", allApps = false, picked, blocked))
        assertFalse(CapsulePolicy.isAppAllowed("com.facebook.orca", "com.horigin.app", allApps = false, picked, blocked))
    }

    @Test
    fun formatsMediaMetadata() {
        assertTrue(CapsulePolicy.isMediaPlaying(3))
        assertFalse(CapsulePolicy.isMediaPlaying(2))

        val (title, sub) = CapsulePolicy.formatMediaText(
            songTitle = "Nơi Này Có Anh",
            artist = "Sơn Tùng M-TP",
            appName = "Zing MP3",
            fallbackTitle = "Đang phát nhạc",
        )
        assertEquals("Nơi Này Có Anh", title)
        assertEquals("Sơn Tùng M-TP", sub)

        val (fallbackT, fallbackS) = CapsulePolicy.formatMediaText(
            songTitle = "",
            artist = "",
            appName = "Spotify",
            fallbackTitle = "Đang phát nhạc",
        )
        assertEquals("Đang phát nhạc", fallbackT)
        assertEquals("Spotify", fallbackS)
    }

    @Test
    fun keepsMediaDuringShortGapsButNotAfterStop() {
        for (gap in listOf(4, 5, 6, 8, 9, 10, 11)) assertTrue(CapsulePolicy.isMediaBetween(gap))
        // none, stopped, paused, playing, error
        for (other in listOf(0, 1, 2, 3, 7)) assertFalse(CapsulePolicy.isMediaBetween(other))
    }

    @Test
    fun movesPlayerPositionOnlyWhilePlayingAndInsideTheSong() {
        fun at(now: Long, playing: Boolean, speed: Float = 1f, length: Long = 200_000) =
            CapsulePolicy.mediaPositionMs(60_000, reportedAtMs = 1_000, nowMs = now, speed = speed, playing = playing, durationMs = length)
        assertEquals(70_000L, at(11_000, playing = true))
        assertEquals(80_000L, at(11_000, playing = true, speed = 2f))
        assertEquals(60_000L, at(11_000, playing = false))
        assertEquals(200_000L, at(999_000, playing = true))
        assertEquals(60_000L, at(0, playing = true))
        assertEquals(1_058_000L, at(999_000, playing = true, length = 0))
    }

    @Test
    fun writesPlayerTimes() {
        assertEquals("0:00", CapsulePolicy.clockText(-5))
        assertEquals("3:07", CapsulePolicy.clockText(187_900))
        assertEquals("12:30", CapsulePolicy.clockText(750_000))
        assertEquals("1:02:09", CapsulePolicy.clockText(3_729_000))
    }

    @Test
    fun guaranteesNonEmptyTitleAndSecondaryLineForMagicOs() {
        assertEquals(
            "Zalo" to "Thông báo mới",
            CapsulePolicy.resolveTextFields(
                app = "Zalo",
                title = "Zalo",
                body = "",
                fallbackNewNotif = "Thông báo mới",
            ),
        )
        assertEquals(
            "Zalo" to "Bạn có tin nhắn",
            CapsulePolicy.resolveTextFields(
                app = "Zalo",
                title = "",
                body = "Bạn có tin nhắn",
                fallbackNewNotif = "Thông báo mới",
            ),
        )
        assertEquals(
            "Minh" to "Alo bạn ơi",
            CapsulePolicy.resolveTextFields(
                app = "Zalo",
                title = "Minh",
                body = "Alo bạn ơi",
                fallbackNewNotif = "Thông báo mới",
            ),
        )
    }

    @Test
    fun formatsCapsuleLineAndWholeWordChipText() {
        assertEquals(
            "Đang tải tệp 45%",
            CapsulePolicy.capsuleLine(
                app = "Trình duyệt",
                title = "Đang tải tệp",
                text = "còn 10 giây",
                progress = 45,
                progressMax = 100,
            ),
        )
        assertEquals(
            "Minh: Hẹn gặp lúc 8h tối nay",
            CapsulePolicy.capsuleLine(
                app = "Zalo",
                title = "Minh",
                text = "Hẹn gặp lúc 8h\ntối nay",
                progress = 0,
                progressMax = 0,
            ),
        )
        assertEquals("45%", CapsulePolicy.chipText(title = "Đang tải tệp", progress = 45, progressMax = 100))
        assertEquals("An Bình", CapsulePolicy.chipText(title = "Nguyễn Văn An Bình", progress = 0, progressMax = 0))
    }

    @Test
    fun detectsSensitiveRedactionPlaceholders() {
        assertTrue(CapsulePolicy.isSensitivePlaceholder("Đã ẩn nội dung thông báo nhạy cảm", null))
        assertTrue(CapsulePolicy.isSensitivePlaceholder("Sensitive notification content hidden", null))
        assertTrue(CapsulePolicy.isSensitivePlaceholder("Custom OEM placeholder", "Custom OEM placeholder"))
        assertFalse(CapsulePolicy.isSensitivePlaceholder("Mã đơn hàng của bạn đang giao", null))
    }
}
