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
    fun formatsClockTimes() {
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
    fun tellsWhoHidesTheText() {
        val placeholder = "Đã ẩn nội dung thông báo nhạy cảm"
        fun by(user: Boolean, body: String) = CapsulePolicy.hiddenBy(user, "Zalo", body, placeholder)
        assertEquals(CapsulePolicy.Hidden.NO, by(false, "Tối nay ăn gì?"))
        assertEquals(CapsulePolicy.Hidden.BY_SYSTEM, by(false, placeholder))
        assertEquals(CapsulePolicy.Hidden.BY_USER, by(true, "Tối nay ăn gì?"))
        assertEquals(CapsulePolicy.Hidden.BY_USER, by(true, placeholder))
    }

    @Test
    fun detectsSensitiveRedactionPlaceholders() {
        assertTrue(CapsulePolicy.isSensitivePlaceholder("Đã ẩn nội dung thông báo nhạy cảm", null))
        assertTrue(CapsulePolicy.isSensitivePlaceholder("Sensitive notification content hidden", null))
        assertTrue(CapsulePolicy.isSensitivePlaceholder("Custom OEM placeholder", "Custom OEM placeholder"))
        assertFalse(CapsulePolicy.isSensitivePlaceholder("Mã đơn hàng của bạn đang giao", null))
    }

    @Test
    fun identifiesIncomingCallsWhileExcludingAnsweredCallTimers() {
        // CallStyle incoming (1) and screening (3) -> incoming banner
        assertTrue(CapsulePolicy.isIncomingCall(isCall = true, callType = 1, hasChronometer = false, hasAnswerAction = true))
        assertTrue(CapsulePolicy.isIncomingCall(isCall = true, callType = 3, hasChronometer = false, hasAnswerAction = false))
        // CallStyle ongoing (2) -> already answered, stays on capsule only
        assertFalse(CapsulePolicy.isIncomingCall(isCall = true, callType = 2, hasChronometer = true, hasAnswerAction = false))
        assertFalse(CapsulePolicy.isIncomingCall(isCall = true, callType = 2, hasChronometer = false, hasAnswerAction = true))
        // VoIP / Messenger / Zalo / Truecaller without CallStyle: ringing has Answer button or no chronometer
        assertTrue(CapsulePolicy.isIncomingCall(isCall = true, callType = 0, hasChronometer = false, hasAnswerAction = true))
        assertTrue(CapsulePolicy.isIncomingCall(isCall = true, callType = 0, hasChronometer = false, hasAnswerAction = false))
        // VoIP answered: chronometer ticking and no Answer button -> no longer incoming
        assertFalse(CapsulePolicy.isIncomingCall(isCall = true, callType = 0, hasChronometer = true, hasAnswerAction = false))
        // Ringing out, or answered without a clock: only a button that ends the call
        assertFalse(CapsulePolicy.isIncomingCall(isCall = true, callType = 0, hasChronometer = false, hasAnswerAction = false, hasHangUpAction = true))
        // Non-call notification
        assertFalse(CapsulePolicy.isIncomingCall(isCall = false, callType = 0, hasChronometer = false, hasAnswerAction = false))
    }

    @Test
    fun allowsDropCardIndependentlyOfCapsuleAppExclusions() {
        val pickedDrop = setOf("com.zing.zalo")
        // All-apps drop mode includes apps even if excluded from the small capsule
        assertTrue(CapsulePolicy.isDropAllowed("com.facebook.orca", "com.horigin.app", dropEnabled = true, dropAllApps = true, dropApps = pickedDrop))
        // Per-app drop mode includes explicitly picked apps
        assertTrue(CapsulePolicy.isDropAllowed("com.zing.zalo", "com.horigin.app", dropEnabled = true, dropAllApps = false, dropApps = pickedDrop))
        assertFalse(CapsulePolicy.isDropAllowed("com.facebook.orca", "com.horigin.app", dropEnabled = true, dropAllApps = false, dropApps = pickedDrop))
        // Never self or system noise or when drop is disabled
        assertFalse(CapsulePolicy.isDropAllowed("com.horigin.app", "com.horigin.app", dropEnabled = true, dropAllApps = true, dropApps = pickedDrop))
        assertFalse(CapsulePolicy.isDropAllowed("com.android.systemui", "com.horigin.app", dropEnabled = true, dropAllApps = true, dropApps = pickedDrop))
        assertFalse(CapsulePolicy.isDropAllowed("com.zing.zalo", "com.horigin.app", dropEnabled = false, dropAllApps = true, dropApps = pickedDrop))
    }

    @Test
    fun suppressesDropBannerInLandscapeWhenOptionIsEnabled() {
        val apps = setOf("com.zing.zalo")
        assertFalse(
            CapsulePolicy.goesOnCard(
                enabled = true,
                fits = true,
                isTest = false,
                pkg = "com.zing.zalo",
                apps = apps,
                hideInLandscape = true,
                isLandscape = true,
            ),
        )
        assertTrue(
            CapsulePolicy.goesOnCard(
                enabled = true,
                fits = true,
                isTest = false,
                pkg = "com.zing.zalo",
                apps = apps,
                hideInLandscape = true,
                isLandscape = false,
            ),
        )
        assertTrue(
            CapsulePolicy.goesOnCard(
                enabled = true,
                fits = true,
                isTest = false,
                pkg = "com.zing.zalo",
                apps = apps,
                hideInLandscape = false,
                isLandscape = true,
            ),
        )
    }

    @Test
    fun rejectsSystemServerAppInfoOverwritesAndFiltersSystemOverlayNoise() {
        // system_server rebuilds notifications via recoverBuilder(systemContext), setting android.appInfo = "android"
        assertFalse(CapsulePolicy.isMatchingAppInfo(expectedPkg = "com.zing.zalo", embeddedPkg = "android"))
        assertFalse(CapsulePolicy.isMatchingAppInfo(expectedPkg = "com.shopee.vn", embeddedPkg = "com.hihonor.systemserver"))
        assertFalse(CapsulePolicy.isMatchingAppInfo(expectedPkg = "com.zing.zalo", embeddedPkg = null))
        assertTrue(CapsulePolicy.isMatchingAppInfo(expectedPkg = "com.zing.zalo", embeddedPkg = "com.zing.zalo"))

        // HONOR / Android system daemons that surface as "Hệ thống Android" must not be treated as user apps
        assertFalse(CapsulePolicy.isCandidatePackage("com.hihonor.systemserver", "com.horigin.app"))
        assertFalse(CapsulePolicy.isCandidatePackage("com.android.permissioncontroller", "com.horigin.app"))
        assertFalse(CapsulePolicy.isCandidatePackage("com.google.android.permissioncontroller", "com.horigin.app"))

        // System Manager overlay reminder about Magic Capsule Noti must be filtered out
        assertTrue(
            CapsulePolicy.isSystemOverlayNotice(
                pkg = "com.hihonor.systemmanager",
                title = "Magic Capsule Noti đang hiển thị trên các ứng dụng khác",
                body = "Chạm để mở cài đặt",
            ),
        )
        assertFalse(
            CapsulePolicy.isSystemOverlayNotice(
                pkg = "com.zing.zalo",
                title = "Minh Anh",
                body = "Đang hiển thị ảnh mới",
            ),
        )
    }

    @Test
    fun codeOutlivesTheNextMessageButFinishedEventsDoNot() {
        assertTrue(CapsulePolicy.outlivesItsSource(isOtp = true, endAtMs = 2_000L, nowMs = 1_000L))
        assertFalse(CapsulePolicy.outlivesItsSource(isOtp = true, endAtMs = 1_000L, nowMs = 1_000L))
        assertFalse(CapsulePolicy.outlivesItsSource(isOtp = false, endAtMs = 2_000L, nowMs = 1_000L))
        assertTrue(CapsulePolicy.staysDismissed(liveAgain = true, sameContent = false))
        assertTrue(CapsulePolicy.staysDismissed(liveAgain = false, sameContent = true))
        assertFalse(CapsulePolicy.staysDismissed(liveAgain = false, sameContent = false))
    }

    @Test
    fun newChannelOfAnAppIsNotTakenAsSwitchedOff() {
        val done = CapsulePolicy.migrateBannerDone(setOf("com.zing.zalo", "com.x"), "com.zing.zalo", "com.zing.zalo|chat")
        assertEquals(setOf("com.x", "com.zing.zalo|chat"), done)
        assertEquals(done, CapsulePolicy.migrateBannerDone(done, "com.zing.zalo", "com.zing.zalo|chat_v2"))
        assertFalse("com.zing.zalo|chat_v2" in done)
    }

    @Test
    fun telegramInAppChannelIsKnownByItsName() {
        assertTrue(CapsulePolicy.isInAppChannel("0channel_private_ia_d41d8_-7721034455667788990"))
        assertFalse(CapsulePolicy.isInAppChannel("0channel_private_d41d8_7721034455667788990"))
        assertTrue(CapsulePolicy.renewsChannels("1channel_123456789_-42"))
        assertFalse(CapsulePolicy.renewsChannels("zalo_chat_2"))
        assertFalse(CapsulePolicy.isInAppChannel("news_ia_3"))
    }

    @Test
    fun remadeChannelReplacesTheOldOneAndIsListedAgain() {
        val old = "org.telegram.messenger|0channel_private_ia_d41d8_-111"
        val new = "org.telegram.messenger|0channel_private_ia_d41d8_222"
        val outside = "org.telegram.messenger|0channel_private_d41d8_333"
        val done = CapsulePolicy.updateBannerDone(setOf(old, outside, "com.x|a_1"), "org.telegram.messenger", new)
        assertEquals(setOf(outside, "com.x|a_1"), done)
        assertEquals(setOf(new, outside), CapsulePolicy.updateOverlaps(setOf(old, outside), new, popsBanner = true))
        // Switched off inside Telegram: the next channel no longer pops, so the row goes away by itself.
        assertEquals(setOf(outside), CapsulePolicy.updateOverlaps(setOf(old, outside), new, popsBanner = false))
        // Channels of other apps that merely end in a number stay apart.
        assertEquals(setOf("com.x|a_1", "com.x|a_2"), CapsulePolicy.updateOverlaps(setOf("com.x|a_1"), "com.x|a_2", true))
    }
}
