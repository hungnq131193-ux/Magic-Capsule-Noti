package com.horigin.app.capsule

/**
 * Pure filtering, redaction and text-formatting rules for Magic Capsule notifications.
 * Kept free of Android framework dependencies so unit tests exercise real production rules directly.
 */
object CapsulePolicy {

    /** Categories that represent live user-facing ongoing activities rather than idle background services. */
    val LIVE_CATEGORIES: Set<String> = setOf(
        "navigation",
        "call",
        "stopwatch",
        "alarm",
        "progress",
        "location_sharing",
    )

    private val SYSTEM_NOISE_PACKAGES: Set<String> = setOf(
        "android",
        "com.android.systemui",
        "com.hihonor.systemui",
    )

    private const val CALL_STYLE_SUFFIX = "\$CallStyle"
    private const val PROGRESS_STYLE_SUFFIX = "\$ProgressStyle"
    private const val PLAYBACK_STATE_PLAYING = 3

    private val REDACTED_FALLBACKS = listOf(
        "Sensitive notification content hidden",
        "Đã ẩn nội dung thông báo nhạy cảm",
        "Nội dung thông báo nhạy cảm đã bị ẩn",
    )

    /** True when notifications/media from [pkg] are allowed onto Magic Capsule. */
    fun isAppAllowed(
        pkg: String,
        selfPkg: String,
        allApps: Boolean,
        selectedApps: Set<String>,
    ): Boolean {
        if (pkg.isBlank() || pkg == selfPkg || pkg in SYSTEM_NOISE_PACKAGES) return false
        return if (allApps) true else pkg in selectedApps
    }

    /** True when an ongoing notification represents an active event (call, timer, nav, download) worth showing. */
    fun shouldAcceptOngoing(
        hasProgress: Boolean,
        hasChronometer: Boolean,
        category: String?,
        template: String?,
        callType: Int,
    ): Boolean {
        if (hasProgress || hasChronometer) return true
        if (category != null && category in LIVE_CATEGORIES) return true
        if (callType in 1..3) return true
        if (!template.isNullOrEmpty() &&
            (template.endsWith(CALL_STYLE_SUFFIX) || template.endsWith(PROGRESS_STYLE_SUFFIX))
        ) {
            return true
        }
        return false
    }

    /** Checks per-kind user switches and notification channel importance (allows MagicOS Gentle = LOW). */
    fun shouldPost(
        ongoing: Boolean,
        shortEnabled: Boolean,
        ongoingEnabled: Boolean,
        importance: Int,
        minShortImportance: Int,
    ): Boolean = if (ongoing) {
        ongoingEnabled
    } else {
        shortEnabled && importance >= minShortImportance
    }

    /** Guarantees non-empty title and secondary line (required by Android 16+ Live Update & MagicOS Global). */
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

    /** Formats `(title, subtitle)` for an active music session capsule. */
    fun formatMediaText(
        songTitle: String,
        artist: String,
        appName: String,
        fallbackTitle: String,
    ): Pair<String, String> {
        val cleanSong = collapse(songTitle).ifEmpty { fallbackTitle }
        val cleanSub = collapse(artist).ifEmpty { collapse(appName).ifEmpty { fallbackTitle } }
        return "♪ $cleanSong" to cleanSub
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

    /** Short critical text for Android 16+ status-bar Live Update chip. */
    fun chipText(title: String, progress: Int, progressMax: Int): String = when {
        progressMax > 0 -> "${(progress.coerceIn(0, progressMax) * 100) / progressMax}%"
        else -> collapse(title).take(12)
    }

    /** Detects Android 15+ system placeholders replacing OTP / sensitive notification text. */
    fun isSensitivePlaceholder(value: String, systemRedacted: String?): Boolean {
        val v = value.trim()
        if (v.isEmpty()) return false
        if (!systemRedacted.isNullOrEmpty() && v == systemRedacted.trim()) return true
        return REDACTED_FALLBACKS.any { v.equals(it, ignoreCase = true) }
    }

    /** Stable positive ID in 0x40000000..0x7FFFFFFF per source notification key. */
    fun notificationIdFor(key: String): Int = (key.hashCode() and 0x3FFFFFFF) or 0x40000000

    private fun collapse(raw: String): String =
        raw.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
}
