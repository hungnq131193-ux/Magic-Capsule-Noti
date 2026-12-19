package com.horigin.app.capsule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapsulePolicyTest {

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
        assertFalse(
            CapsulePolicy.shouldAcceptOngoing(
                hasProgress = false,
                hasChronometer = false,
                category = null,
                template = null,
                callType = 0,
            ),
        )
    }

    @Test
    fun respectsShortAndOngoingTogglesAndGentleImportance() {
        // Ongoing live activities post even on silent/MIN channels.
        assertTrue(
            CapsulePolicy.shouldPost(
                ongoing = true,
                shortEnabled = false,
                ongoingEnabled = true,
                importance = 1,
                minShortImportance = 2,
            ),
        )
        assertFalse(
            CapsulePolicy.shouldPost(
                ongoing = true,
                shortEnabled = true,
                ongoingEnabled = false,
                importance = 4,
                minShortImportance = 2,
            ),
        )
        // MagicOS "Gentle notifications" use IMPORTANCE_LOW (2) — must be allowed!
        assertTrue(
            CapsulePolicy.shouldPost(
                ongoing = false,
                shortEnabled = true,
                ongoingEnabled = false,
                importance = 2,
                minShortImportance = 2,
            ),
        )
        // IMPORTANCE_MIN (1) and IMPORTANCE_NONE (0) are rejected for short notifications.
        assertFalse(
            CapsulePolicy.shouldPost(
                ongoing = false,
                shortEnabled = true,
                ongoingEnabled = true,
                importance = 1,
                minShortImportance = 2,
            ),
        )
    }

    @Test
    fun filtersAllowedAppsInAllAppsAndSelectedModes() {
        val picked = setOf("com.zing.zalo")
        assertFalse(CapsulePolicy.isAppAllowed("com.horigin.app", "com.horigin.app", allApps = true, picked))
        assertFalse(CapsulePolicy.isAppAllowed("android", "com.horigin.app", allApps = true, picked))
        assertFalse(CapsulePolicy.isAppAllowed("com.android.systemui", "com.horigin.app", allApps = true, picked))
        assertTrue(CapsulePolicy.isAppAllowed("com.android.providers.downloads", "com.horigin.app", allApps = true, picked))
        assertTrue(CapsulePolicy.isAppAllowed("com.zing.zalo", "com.horigin.app", allApps = false, picked))
        assertFalse(CapsulePolicy.isAppAllowed("com.facebook.orca", "com.horigin.app", allApps = false, picked))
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
    fun classifiesAndFormatsMediaPlaybackForCapsule() {
        // PlaybackState.STATE_PLAYING = 3, STATE_PAUSED = 2, STATE_STOPPED = 1
        assertTrue(CapsulePolicy.isMediaPlaying(3))
        assertFalse(CapsulePolicy.isMediaPlaying(2))
        assertFalse(CapsulePolicy.isMediaPlaying(1))

        val (title, sub) = CapsulePolicy.formatMediaText(
            songTitle = "Nơi Này Có Anh",
            artist = "Sơn Tùng M-TP",
            appName = "Zing MP3",
            fallbackTitle = "Đang phát nhạc",
        )
        assertEquals("♪ Nơi Này Có Anh", title)
        assertEquals("Sơn Tùng M-TP", sub)

        val (fallbackT, fallbackS) = CapsulePolicy.formatMediaText(
            songTitle = "",
            artist = "",
            appName = "Spotify",
            fallbackTitle = "Đang phát nhạc",
        )
        assertEquals("♪ Đang phát nhạc", fallbackT)
        assertEquals("Spotify", fallbackS)
    }

    @Test
    fun formatsCapsuleLineAndChipTextCleanly() {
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
            "Hẹn gặp lúc 8h tối nay",
            CapsulePolicy.capsuleLine(
                app = "Zalo",
                title = "Zalo",
                text = "Hẹn gặp lúc 8h\ntối nay",
                progress = 0,
                progressMax = 0,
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
        assertEquals("Nguyễn Văn A", CapsulePolicy.chipText(title = "Nguyễn Văn An Bình", progress = 0, progressMax = 0))
    }

    @Test
    fun detectsSensitiveRedactionPlaceholders() {
        assertTrue(CapsulePolicy.isSensitivePlaceholder("Đã ẩn nội dung thông báo nhạy cảm", null))
        assertTrue(CapsulePolicy.isSensitivePlaceholder("Sensitive notification content hidden", null))
        assertTrue(CapsulePolicy.isSensitivePlaceholder("Custom OEM placeholder", "Custom OEM placeholder"))
        assertFalse(CapsulePolicy.isSensitivePlaceholder("Mã đơn hàng của bạn đang giao", null))
    }

    @Test
    fun generatesStableHighRangeNotificationIds() {
        val id = CapsulePolicy.notificationIdFor("0|com.zing.zalo|1001|null|10234")
        assertTrue(id >= 0x40000000)
        assertEquals(id, CapsulePolicy.notificationIdFor("0|com.zing.zalo|1001|null|10234"))
    }
}
