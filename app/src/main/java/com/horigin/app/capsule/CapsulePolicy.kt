package com.horigin.app.capsule

/**
 * Pure filtering, redaction and text-formatting rules for Magic Capsule notifications.
 * Kept free of Android framework dependencies so unit tests exercise real production rules directly.
 */
object CapsulePolicy {

    enum class Kind {
        REJECT,
        SHORT,
        ONGOING,
    }

    /** Categories that represent live user-facing ongoing activities rather than idle background services. */
    val LIVE_CATEGORIES: Set<String> = setOf(
        "navigation",
        "call",
        "stopwatch",
        "alarm",
        "progress",
        "location_sharing",
    )

    /** Categories that indicate a user-facing alert even if the posting app set FLAG_ONGOING_EVENT. */
    private val ALERT_ONGOING_CATEGORIES: Set<String> = setOf(
        "msg",
        "email",
        "event",
        "reminder",
        "social",
        "recommendation",
        "promo",
        "err",
    )

    private val SYSTEM_NOISE_PACKAGES: Set<String> = setOf(
        "android",
        "com.android.systemui",
        "com.hihonor.systemui",
        "com.huawei.systemui",
        "com.hihonor.systemserver",
        "com.huawei.systemserver",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
    )

    private val SYSTEM_MANAGER_PACKAGES: Set<String> = setOf(
        "com.hihonor.systemmanager",
        "com.huawei.systemmanager",
        "com.android.settings",
    )

    private val OVERLAY_NOTICE_REGEX =
        Regex("(?iu)(đang hiển thị trên (các )?ứng dụng khác|hiển thị trên ứng dụng khác|displaying over other apps)")

    private const val CALL_STYLE_SUFFIX = "\$CallStyle"
    private const val PROGRESS_STYLE_SUFFIX = "\$ProgressStyle"
    private const val IMPORTANCE_NONE = 0
    private const val IMPORTANCE_MIN = 1
    private const val IMPORTANCE_HIGH = 4
    private const val IMPORTANCE_UNSPECIFIED = -1000
    private const val REPOST_GRACE_MS = 1_200L
    private const val MIN_VISIBLE_MS = 4_000L
    private const val REPLAY_WINDOW_MS = 60_000L

    /** NotificationListenerService REASON_APP_CANCEL, REASON_APP_CANCEL_ALL. */
    private val APP_REMOVAL_REASONS = 8..9

    private val REDACTED_FALLBACKS = listOf(
        "Sensitive notification content hidden",
        "Đã ẩn nội dung thông báo nhạy cảm",
        "Nội dung thông báo nhạy cảm đã bị ẩn",
    )

    /** True when [pkg] is an installable user/system app rather than Magic Capsule Noti itself or SystemUI. */
    fun isCandidatePackage(pkg: String, selfPkg: String): Boolean =
        pkg.isNotBlank() && pkg != selfPkg && pkg !in SYSTEM_NOISE_PACKAGES

    /**
     * Guards against `Notification.Builder.recoverBuilder(systemServerContext)` overwriting
     * `android.appInfo` with `ApplicationInfo("android")` ("Hệ thống Android") on Android 15+/MagicOS.
     */
    fun isMatchingAppInfo(expectedPkg: String, embeddedPkg: String?): Boolean =
        !embeddedPkg.isNullOrBlank() && embeddedPkg == expectedPkg && isCandidatePackage(embeddedPkg, "")

    /** Filters out OEM system-manager "displaying over other apps" background reminders. */
    fun isSystemOverlayNotice(pkg: String, title: String, body: String): Boolean {
        if (pkg !in SYSTEM_MANAGER_PACKAGES && pkg !in SYSTEM_NOISE_PACKAGES) return false
        return OVERLAY_NOTICE_REGEX.containsMatchIn("$title $body")
    }

    /** True when notifications/media from [pkg] are allowed onto Magic Capsule. */
    fun isAppAllowed(
        pkg: String,
        selfPkg: String,
        allApps: Boolean,
        selectedApps: Set<String>,
        blockedApps: Set<String> = emptySet(),
    ): Boolean {
        if (!isCandidatePackage(pkg, selfPkg)) return false
        return if (allApps) pkg !in blockedApps else pkg in selectedApps
    }

    /** True when notifications from [pkg] are allowed onto the glass drop banner, independent of capsule exclusions. */
    fun isDropAllowed(
        pkg: String,
        selfPkg: String,
        dropEnabled: Boolean,
        dropAllApps: Boolean,
        dropApps: Set<String>,
        dropBlockedApps: Set<String> = emptySet(),
    ): Boolean {
        if (!dropEnabled || !isCandidatePackage(pkg, selfPkg)) return false
        return if (dropAllApps) pkg !in dropBlockedApps else pkg in dropApps
    }

    /**
     * True when a call notification is an incoming/ringing alert rather than an already-answered
     * in-progress call timer. Incoming calls get the glass banner; ongoing calls stay on the capsule.
     */
    fun isIncomingCall(
        isCall: Boolean,
        callType: Int,
        hasChronometer: Boolean,
        hasAnswerAction: Boolean,
        hasHangUpAction: Boolean = false,
    ): Boolean {
        if (!isCall) return false
        if (callType == 2) return false
        if (callType == 1 || callType == 3 || hasAnswerAction) return true
        // Ringing out, or on without a clock: the only button ends the call.
        return !hasChronometer && !hasHangUpAction
    }

    /** True when an ongoing notification represents an active event (call, timer, nav, download) worth pinning. */
    fun shouldAcceptOngoing(
        hasProgress: Boolean,
        hasChronometer: Boolean,
        category: String?,
        template: String?,
        callType: Int,
        hasFullScreenIntent: Boolean = false,
    ): Boolean {
        if (hasProgress || hasChronometer) return true
        if (category != null && category in LIVE_CATEGORIES) return true
        if (callType in 1..3) return true
        if (hasFullScreenIntent && (category == "call" || category == "alarm")) return true
        if (!template.isNullOrEmpty() &&
            (template.endsWith(CALL_STYLE_SUFFIX) || template.endsWith(PROGRESS_STYLE_SUFFIX))
        ) {
            return true
        }
        return false
    }

    /**
     * Classifies an incoming notification into [Kind.ONGOING], [Kind.SHORT], or [Kind.REJECT].
     *
     * - Clearable notifications on any non-blocked channel (including `IMPORTANCE_MIN` shade-only /
     *   MagicOS Gentle notifications and `IMPORTANCE_HIGH` banner notifications) become [Kind.SHORT].
     * - Ongoing notifications that match live activities become [Kind.ONGOING]; other ongoing notifications
     *   that actively alert via banner / high importance / fullScreenIntent become [Kind.SHORT] so delivery,
     *   reminder or VoIP alerts are never dropped while idle background services remain filtered out.
     */
    fun classifyNotification(
        isOngoing: Boolean,
        shortEnabled: Boolean,
        ongoingEnabled: Boolean,
        importance: Int,
        hasProgress: Boolean,
        hasChronometer: Boolean,
        category: String?,
        template: String?,
        callType: Int,
        hasFullScreenIntent: Boolean = false,
        isFreshAlert: Boolean = false,
    ): Kind {
        if (importance == IMPORTANCE_NONE) return Kind.REJECT
        if (isOngoing) {
            if (shouldAcceptOngoing(hasProgress, hasChronometer, category, template, callType, hasFullScreenIntent)) {
                return if (ongoingEnabled) Kind.ONGOING else Kind.REJECT
            }
            val isAlertingBannerOngoing = hasFullScreenIntent ||
                importance >= IMPORTANCE_HIGH ||
                (isFreshAlert && category != null && category in ALERT_ONGOING_CATEGORIES)
            return if (isAlertingBannerOngoing && shortEnabled) Kind.SHORT else Kind.REJECT
        }
        val allowedShort = importance == IMPORTANCE_UNSPECIFIED || importance >= IMPORTANCE_MIN
        return if (shortEnabled && allowedShort) Kind.SHORT else Kind.REJECT
    }

    /**
     * Skips a `FLAG_GROUP_SUMMARY` notification ONLY when a real child notification in the same
     * group was just posted or when the summary carries no text. Apps that post summary-only alerts
     * are preserved.
     */
    fun shouldSkipGroupSummary(
        isGroupSummary: Boolean,
        recentChildInGroup: Boolean,
        hasTextContent: Boolean,
    ): Boolean {
        if (!isGroupSummary) return false
        if (!hasTextContent) return true
        return recentChildInGroup
    }

    /**
     * True when the source notification can trigger a MagicOS Heads-Up Banner ("Biểu ngữ") that
     * visually covers or suppresses the status-bar capsule for ~4 seconds, requiring a post-banner refresh.
     */
    fun shouldSchedulePostBannerRefresh(importance: Int, hasFullScreenIntent: Boolean): Boolean =
        hasFullScreenIntent || importance >= IMPORTANCE_HIGH

    /** Guarantees non-empty title and secondary line (required by Android 16+ Live Update & MagicOS). */
    fun resolveTextFields(
        app: String,
        title: String,
        body: String,
        fallbackNewNotif: String,
    ): Pair<String, String> {
        val cleanApp = collapse(app)
        val cleanTitle = collapse(title)
        val cleanBody = collapse(body)
        val finalTitle = cleanTitle.ifEmpty { cleanApp.ifEmpty { fallbackNewNotif } }
        val finalBody = cleanBody.ifEmpty {
            if (cleanApp.isNotEmpty() && cleanApp != finalTitle) cleanApp else fallbackNewNotif
        }
        return finalTitle to finalBody
    }

    /** `3:07`, or `1:02:09` from one hour on. */
    fun clockText(ms: Long): String {
        val s = ms.coerceAtLeast(0L) / 1000
        val tail = "%02d:%02d".format(java.util.Locale.ROOT, s / 60 % 60, s % 60)
        return if (s >= 3600) "${s / 3600}:$tail" else tail.removePrefix("0")
    }

    /** Single compact line for HONOR Magic Capsule (`Title: text` or `Title 45%`). */
    fun capsuleLine(
        app: String,
        title: String,
        text: String,
        progress: Int,
        progressMax: Int,
    ): String {
        val cleanTitle = collapse(title)
        val cleanText = collapse(text)
        val line = when {
            progressMax > 0 -> {
                val pct = (progress.coerceIn(0, progressMax) * 100) / progressMax
                if (cleanTitle.isEmpty()) "$pct%" else "$cleanTitle $pct%"
            }
            cleanText.isEmpty() -> cleanTitle
            cleanTitle.isEmpty() || cleanTitle == collapse(app) -> cleanText
            else -> "$cleanTitle: $cleanText"
        }
        return line.take(80)
    }

    /** Short critical text for the Android 16+ status-bar chip (at most 96dp wide). */
    fun chipText(title: String, progress: Int, progressMax: Int): String = when {
        progressMax > 0 -> "${(progress.coerceIn(0, progressMax) * 100) / progressMax}%"
        else -> CapsuleLook.shortName(title)
    }

    /**
     * How long the capsule outlives its source notification. An app that cancels its own
     * notification often posts it again straight away, and a message should stay long enough to be
     * read. Every other reason (tap, swipe, group dismissed, app removed) ends it now.
     */
    fun removalDelayMs(reason: Int, shownMs: Long, isShort: Boolean): Long = when {
        reason !in APP_REMOVAL_REASONS -> 0L
        isShort -> maxOf(REPOST_GRACE_MS, MIN_VISIBLE_MS - shownMs)
        else -> REPOST_GRACE_MS
    }

    /** A code keeps its place until it expires; a download, ride or call is over once its notification says something else. */
    fun outlivesItsSource(isOtp: Boolean, endAtMs: Long, nowMs: Long): Boolean = isOtp && endAtMs > nowMs

    /** After a swipe a live event stays away while it ticks on; a new message under the same key is shown. */
    fun staysDismissed(liveAgain: Boolean, sameContent: Boolean): Boolean = liveAgain || sameContent

    /** [done] after a notification of [channelKey] (`pkg|channel`): an app marked by 1.0.4 becomes that one channel. */
    fun migrateBannerDone(done: Set<String>, pkg: String, channelKey: String): Set<String> =
        if (pkg in done) done - pkg + channelKey else done

    /**
     * Telegram and its forks name their channels `0channel_<what>_<random number>`. While such an app is open it wants
     * its in-app channel at "high": a lower one is deleted and made anew under another number, banner on again.
     */
    private val RENEWED_CHANNEL = Regex("""^\d+channel_.+_-?\d+$""")

    fun renewsChannels(channelId: String): Boolean = RENEWED_CHANNEL.matches(channelId)

    /** Channel used only while the app itself is open; its banner follows the app's own in-app switch. */
    fun isInAppChannel(channelId: String): Boolean = renewsChannels(channelId) && "_ia_" in channelId

    /** [channelKey] without the random number, so a remade channel is known as the same one. */
    private fun channelFamily(channelKey: String): String =
        if (renewsChannels(channelKey.substringAfter('|'))) channelKey.substringBeforeLast('_') else channelKey

    private fun withoutOlder(keys: Set<String>, channelKey: String): Set<String> {
        val family = channelFamily(channelKey)
        return keys.filterTo(LinkedHashSet()) { it == channelKey || channelFamily(it) != family }
    }

    /** [done] after a banner of [channelKey]; channels it has replaced are gone for good and must not pile up. */
    fun updateBannerDone(done: Set<String>, pkg: String, channelKey: String): Set<String> =
        withoutOlder(migrateBannerDone(done, pkg, channelKey), channelKey)

    /** Channels whose banner covers the card, after a message on [channelKey] that [popsBanner] or no longer does. */
    fun updateOverlaps(now: Set<String>, channelKey: String, popsBanner: Boolean): Set<String> =
        withoutOlder(now, channelKey).let { if (popsBanner) it + channelKey else it - channelKey }

    /** The chat came back only because it now contains the reply the user just sent from the card. */
    fun isOwnReply(key: String, text: String, nowMs: Long, replyKey: String, reply: String, repliedMs: Long): Boolean =
        key == replyKey && nowMs - repliedMs in 0..OWN_REPLY_MS && reply.isNotEmpty() && text.trim().endsWith(reply)

    private const val OWN_REPLY_MS = 10_000L

    /** Incoming calls and normal alerts fit the card; answered ongoing calls and this app's own pins/timers stay on the capsule. */
    fun fitsCard(isCall: Boolean, isOwn: Boolean, incomingCall: Boolean = false): Boolean =
        !isOwn && (!isCall || incomingCall)

    /** Drop card: only the apps the user picked (or all minus blocked), plus the try-out button, unless landscape-muted. */
    fun goesOnCard(
        enabled: Boolean,
        fits: Boolean,
        isTest: Boolean,
        pkg: String,
        apps: Set<String>,
        allApps: Boolean = false,
        blockedApps: Set<String> = emptySet(),
        hideInLandscape: Boolean = false,
        isLandscape: Boolean = false,
        cameraBusy: Boolean = false,
    ): Boolean = enabled && fits && !(hideInLandscape && isLandscape) && !cameraBusy &&
        (isTest || (if (allApps) pkg !in blockedApps else pkg in apps))

    /** A live event (code, delivery, download, directions) stays on the capsule: the card shows its start, and again only a new code. */
    fun liveAlsoOnCard(alreadyLive: Boolean, isOtp: Boolean): Boolean = !alreadyLive || isOtp

    /** True for a message that arrived while the listener was disconnected and is still recent. */
    fun shouldReplayShort(nowMs: Long, postedMs: Long, lastConnectedMs: Long): Boolean =
        nowMs - postedMs in 0..REPLAY_WINDOW_MS && postedMs > lastConnectedMs

    /** Who keeps the text of a notification off the capsule. */
    enum class Hidden { NO, BY_USER, BY_SYSTEM }

    fun hiddenBy(userHides: Boolean, title: String, body: String, systemRedacted: String?): Hidden = when {
        userHides -> Hidden.BY_USER
        isSensitivePlaceholder(title, systemRedacted) || isSensitivePlaceholder(body, systemRedacted) -> Hidden.BY_SYSTEM
        else -> Hidden.NO
    }

    /** Detects Android 15+ system placeholders replacing OTP / sensitive notification text. */
    fun isSensitivePlaceholder(value: String, systemRedacted: String?): Boolean {
        val v = value.trim()
        if (v.isEmpty()) return false
        if (!systemRedacted.isNullOrEmpty() && v == systemRedacted.trim()) return true
        return REDACTED_FALLBACKS.any { v.equals(it, ignoreCase = true) }
    }

    private fun collapse(raw: String): String =
        raw.replace('\n', ' ').replace(SPACES, " ").trim()

    private val SPACES = Regex("\\s+")
}
