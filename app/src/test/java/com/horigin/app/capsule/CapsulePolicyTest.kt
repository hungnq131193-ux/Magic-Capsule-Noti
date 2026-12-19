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
    fun respectsShortAndOngoingTogglesAndImportance() {
        // Ongoing live activities often post on silent/LOW channels so progress ticks don't chime.
        assertTrue(
            CapsulePolicy.shouldPost(
                ongoing = true,
                shortEnabled = false,
                ongoingEnabled = true,
                importance = 2,
                minDefaultImportance = 3,
            ),
        )
        assertFalse(
            CapsulePolicy.shouldPost(
                ongoing = true,
                shortEnabled = true,
                ongoingEnabled = false,
                importance = 4,
                minDefaultImportance = 3,
            ),
        )
        // Short notifications require shortEnabled and >= DEFAULT importance.
        assertTrue(
            CapsulePolicy.shouldPost(
                ongoing = false,
                shortEnabled = true,
                ongoingEnabled = false,
                importance = 3,
                minDefaultImportance = 3,
            ),
        )
        assertFalse(
            CapsulePolicy.shouldPost(
                ongoing = false,
                shortEnabled = true,
                ongoingEnabled = true,
                importance = 2,
                minDefaultImportance = 3,
            ),
        )
        assertFalse(
            CapsulePolicy.shouldPost(
                ongoing = false,
                shortEnabled = false,
                ongoingEnabled = true,
                importance = 4,
                minDefaultImportance = 3,
            ),
        )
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
