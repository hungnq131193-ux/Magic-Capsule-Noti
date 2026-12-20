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
    )

    private const val CALL_STYLE_SUFFIX = "\$CallStyle"
    private const val PROGRESS_STYLE_SUFFIX = "\$ProgressStyle"
    private const val PLAYBACK_STATE_PLAYING = 3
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

    /** True when [pkg] is an installable user/system app rather than H Origin itself or SystemUI. */
    fun isCandidatePackage(pkg: String, selfPkg: String): Boolean =
        pkg.isNotBlank() && pkg != selfPkg && pkg !in SYSTEM_NOISE_PACKAGES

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

    /**
     * True when the source media app already posts a standard Android `MediaStyle` notification
     * (with `MediaSession.Token` and no custom `RemoteViews`), which MagicOS natively renders as
     * the real Magic Capsule media player without needing a proxy session.
     */
    fun isStandardMediaNotification(
        hasMediaSessionToken: Boolean,
        template: String?,
        hasCustomViews: Boolean,
    ): Boolean = hasMediaSessionToken && !hasCustomViews && !template.isNullOrEmpty() && template.contains("Media")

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

    /** True when MediaSession playback state is actively playing (`PlaybackState.STATE_PLAYING == 3`). */
    fun isMediaPlaying(playbackState: Int): Boolean = playbackState == PLAYBACK_STATE_PLAYING

    /** Formats `(title, subtitle)` for an active music session. */
    fun formatMediaText(
        songTitle: String,
        artist: String,
        appName: String,
        fallbackTitle: String,
    ): Pair<String, String> {
        val cleanSong = collapse(songTitle).ifEmpty { fallbackTitle }
        val cleanSub = collapse(artist).ifEmpty { collapse(appName).ifEmpty { fallbackTitle } }
        return cleanSong to cleanSub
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

    /** True for a message that arrived while the listener was disconnected and is still recent. */
    fun shouldReplayShort(nowMs: Long, postedMs: Long, lastConnectedMs: Long): Boolean =
        nowMs - postedMs in 0..REPLAY_WINDOW_MS && postedMs > lastConnectedMs

    /** True when a channel's banner only repeats the capsule. Calls and alarms keep theirs. */
    fun mayHideBanner(
        importance: Int,
        category: String?,
        callType: Int,
        hasFullScreenIntent: Boolean,
        sawCallOrAlarm: Boolean,
    ): Boolean = importance >= IMPORTANCE_HIGH &&
        !sawCallOrAlarm && !isUrgent(category, callType, hasFullScreenIntent)

    fun isUrgent(category: String?, callType: Int, hasFullScreenIntent: Boolean): Boolean =
        category == "call" || category == "alarm" || callType in 1..3 || hasFullScreenIntent

    /** Detects Android 15+ system placeholders replacing OTP / sensitive notification text. */
    fun isSensitivePlaceholder(value: String, systemRedacted: String?): Boolean {
        val v = value.trim()
        if (v.isEmpty()) return false
        if (!systemRedacted.isNullOrEmpty() && v == systemRedacted.trim()) return true
        return REDACTED_FALLBACKS.any { v.equals(it, ignoreCase = true) }
    }

    private fun collapse(raw: String): String =
        raw.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
}
