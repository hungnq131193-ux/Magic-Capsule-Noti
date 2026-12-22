package com.horigin.app.capsule

import android.app.Notification
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.media.ThumbnailUtils
import android.util.LruCache
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcelable
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.drawable.toBitmap
import androidx.core.os.BundleCompat
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.Diag
import com.horigin.app.core.PermissionChecker
import com.horigin.app.core.SettingsData
import com.horigin.app.overlay.DropCard
import com.horigin.app.overlay.DropModel
import com.horigin.app.sources.NotifListener
import com.horigin.app.sources.WeatherSource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Minimum gap between short-message posts; keeps bursts below Android's ~5 updates/s per-app limit. */
internal const val BURST_GAP_MS = 500L

/** How long a short message must wait so posts stay at least [BURST_GAP_MS] apart (0 = post now). */
internal fun burstDelayMs(nowMs: Long, lastNotifyAtMs: Long): Long = gapDelayMs(nowMs, lastNotifyAtMs, BURST_GAP_MS)

/** Time left until [gapMs] has passed since [lastMs] (0 = now). */
internal fun gapDelayMs(nowMs: Long, lastMs: Long, gapMs: Long): Long = (gapMs - (nowMs - lastMs)).coerceIn(0L, gapMs)

/**
 * Re-posts notifications of allowed apps into a single active ongoing notification slot of Magic Capsule Noti
 * carrying HONOR Magic Capsule data and/or Android 16+ Live Update metadata.
 *
 * Using a single promoted notification slot (`CAPSULE_NOTIFICATION_ID`) guarantees Android 16/17
 * and MagicOS never strip promotion from secondary notifications, preempts active media cleanly
 * when new messages arrive, and restores ongoing live activities or media once short alerts finish.
 */
object CapsuleMirror {
    const val MODE_AUTO = 0
    const val MODE_HONOR = 1
    const val MODE_LIVE = 2

    /**
     * New id on purpose: on the user's phone the old channel had been raised to IMPORTANCE_HIGH, so
     * every capsule also popped up as a banner (0.8.5-log1: `capsule_mirror:4`).
     */
    private const val CHANNEL_ID = "capsule_quiet"
    private val OLD_CHANNELS = listOf("capsule_mirror", "capsule_media_player", "island_service")
    private const val GROUP_KEY = "horigin.capsule.primary"
    private const val CAPSULE_NOTIFICATION_ID = 0x484F5247
    private const val CARD_REQUEST = CAPSULE_NOTIFICATION_ID + 1
    private const val TEST_KEY = "horigin:capsule_test"
    private const val TEST_HOLD_MS = 15_000L
    private const val CHECK_DELAY_MS = 800L
    private const val SHORT_DEDUP_WINDOW_MS = 1_200L
    private const val GROUP_CHILD_WINDOW_MS = 1_500L
    private const val FRESH_POST_WINDOW_MS = 5_000L
    private const val BANNER_REFRESH_DELAY_MS = 4_200L
    private const val LIVE_FRAME_STEP_MS = 1_150L
    private const val HALO_IDLE_TICK_MS = 1_800L
    const val ICON_PX = 192
    private const val SUMMARY_KEY = "horigin:missed"
    private const val WEATHER_KEY = "horigin:weather"
    const val PIN_KEY = "horigin:pin"
    const val TIMER_KEY = "horigin:timer"
    private const val BRIEF_KEY = "horigin:brief"
    private const val BRIEF_HOLD_MS = 3_500L
    private const val OTP_DEFAULT_MIN = 3
    private const val OTP_MAX_MIN = 10

    /** Messages that arrive while the screen is off or locked wait this long at most. */
    private const val UNSEEN_TTL_MS = 10 * 60_000L

    /** Extra life of the system timeout, which only cleans up if this process dies. */
    private const val TIMEOUT_MARGIN_MS = 2_000L
    private const val ONGOING_GAP_MS = 1_000L
    private const val READ_ENOUGH_MS = 4_000L

    /** The countdown stays this long after the arrival time, then the capsule ends. */
    private const val ETA_GRACE_MS = 60_000L
    private const val ETA_MAX_MS = 3 * 60 * 60_000L
    private const val MAX_SOURCE_ACTIONS = 3
    private const val CALL_CARD_HOLD_MS = 45_000L
    private const val CARD_LOG_LINES = 8
    private const val BRAND_COLOR = 0xFF1F6FEB.toInt()
    private const val EXTRA_CALL_TYPE = "android.callType"
    private const val EXTRA_ANSWER_INTENT = "android.answerIntent"
    private const val EXTRA_DECLINE_INTENT = "android.declineIntent"
    private const val EXTRA_HANG_UP_INTENT = "android.hangUpIntent"

    private data class StampHash(val hash: Int, val atMs: Long)

    private class Item(
        val key: String,
        val pkg: String,
        val app: String,
        val title: String,
        val text: String,
        val appLogo: Bitmap,
        val largeIcon: Bitmap,
        val contentIntent: PendingIntent?,
        val kind: CapsulePolicy.Kind,
        val progress: Int,
        val progressMax: Int,
        val indeterminate: Boolean,
        val hasChronometer: Boolean,
        val countDown: Boolean,
        val whenMs: Long,
        val couldPopBanner: Boolean,
        val channelId: String = "",
        val style: CapsuleLook.Style = CapsuleLook.Style.MESSAGE,
        val stamp: CapsuleLook.Stamp = CapsuleLook.Stamp.NONE,
        val combo: Int = 1,
        val accent: Int = BRAND_COLOR,
        /** Picture drawn for the new look: avatar with badge, progress ring or turn arrow. */
        val art: Bitmap = appLogo,
        val monoIcon: Bitmap? = null,
        /** Lines for the right side of the chip; empty = only the shortened title. */
        val chips: List<String> = emptyList(),
        val textHidden: Boolean = false,
        val postedAtMs: Long = System.currentTimeMillis(),
        /** Arrival time of a delivery or ride: the system counts down to it (`setWhen`); 0 = none. */
        val etaAtMs: Long = 0L,
        /** When this live item ends by itself (wall clock); 0 = when its source ends it. */
        val endAtMs: Long = 0L,
        /** Fixed text for the right side of the chip (weather, pin, OTP code, status). */
        val pinnedChip: String? = null,
        /** The source's own Reply / Mark-as-read buttons, fired with its own PendingIntents. */
        val actions: List<Notification.Action> = emptyList(),
        /** When the source posted it (wall clock); 0 = not from another app. */
        val sourcePostMs: Long = 0L,
        /** Picked for the drop card but not for the capsule, so it never falls back to the capsule. */
        val cardOnly: Boolean = false,
        /** Incoming ringing call (Messenger, Zalo, Truecaller, Phone) eligible for the glass banner. */
        val incomingCall: Boolean = false,
        val callAnswer: PendingIntent? = null,
        val callDecline: PendingIntent? = null,
    ) {
        /** Dynamic left-slot artwork: smart stamp, pulsing voice ring, or brand countdown halo + shimmer. */
        fun chipIconAt(frameIndex: Int = 0, fractionLeft: Float = 1f): Bitmap {
            if (style != CapsuleLook.Style.MESSAGE) return art
            val shimmer = if (frameIndex in 0..2) frameIndex * 0.45f else -1f
            return when {
                stamp == CapsuleLook.Stamp.MONEY_IN && frameIndex == 0 ->
                    CapsuleArt.moneyStamp(appLogo, inflow = true, fraction = fractionLeft)
                stamp == CapsuleLook.Stamp.MONEY_OUT && frameIndex == 0 ->
                    CapsuleArt.moneyStamp(appLogo, inflow = false, fraction = fractionLeft)
                stamp == CapsuleLook.Stamp.VOICE ->
                    CapsuleArt.voiceWaveIcon(appLogo, accent, step = frameIndex, fraction = fractionLeft)
                stamp == CapsuleLook.Stamp.DELIVERY && progressMax > 0 ->
                    CapsuleArt.progressRing(appLogo, progress.toFloat() / progressMax, accent)
                else -> {
                    val ringColor = if (stamp == CapsuleLook.Stamp.OTP) 0xFFFFD166.toInt() else accent
                    CapsuleArt.countdownHaloIcon(appLogo, ringColor, fractionLeft, shimmer, combo)
                }
            }
        }
    }

    private data class ExtractedText(
        val title: String,
        val body: String,
        val messageCount: Int,
        /** The title is the name of a person, not a headline. */
        val isPerson: Boolean,
    )

    private val main = Handler(Looper.getMainLooper())

    /** Content fingerprint per source key so unchanged updates do not re-flash the capsule. */
    private val lastHash = HashMap<String, StampHash>()

    /** Timestamp of the latest non-summary child notification per `pkg|groupKey`. */
    private val recentGroupChildAt = HashMap<String, Long>()

    /** Cached full-bleed 192x192 app logo + dominant accent colour per `pkg|user`. */
    private val logoCache = LruCache<String, Pair<Bitmap, Int>>(32)

    /** App names per `pkg|user|language`: a download posts many times a second and each lookup asks the system. */
    private val labelCache = LruCache<String, String>(64)

    /** Tracks consecutive burst messages per `pkg|sender` within 30s for A2 Combo ×N badges. */
    private val comboTracker = CapsuleLook.ComboTracker()

    /** Active ongoing live activities (calls, timers, navigation, downloads) in arrival order. */
    private val ongoingByKey = LinkedHashMap<String, Item>()

    /** Currently flashing short notification (preempts ongoing & media until its hold timer ends). */
    private var currentShort: Item? = null

    /** Message on the drop card. It lives beside the capsule, which keeps weather, timers and codes. */
    private var cardItem: Item? = null
    private var cardShownAt = 0L

    private val _bannerOverCard = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())

    /** `pkg|channel` of messages whose own banner may have covered the card since the app started. */
    val bannerOverCard: kotlinx.coroutines.flow.StateFlow<Set<String>> = _bannerOverCard

    private val _cardLog = kotlinx.coroutines.flow.MutableStateFlow<List<String>>(emptyList())

    /** What happened to the latest messages (app name, delay or reason, never their text). Memory only. */
    val cardLog: kotlinx.coroutines.flow.StateFlow<List<String>> = _cardLog

    /** Source key, text and time of the last reply: apps post the chat again with that reply in it. */
    private var lastReply: Triple<String, String, Long>? = null

    /** Key currently rendered inside `CAPSULE_NOTIFICATION_ID`, or null when idle. */
    private var displayedKey: String? = null

    private var shortExpireRunnable: Runnable? = null

    /** Next subtitle line, or the re-post after a banner has slid away. */
    private var frameRunnable: Runnable? = null

    /** When [currentShort] first became visible (`uptimeMillis`). */
    private var shortShownAt = 0L

    /** Messages that arrived while the screen was off or locked, oldest first. */
    private val missed = LinkedHashMap<String, Item>()

    /** Removals waiting for the source app to post the same notification again. */
    private val pendingRemovals = HashMap<String, Runnable>()

    /** Ongoing events the user swiped away; they stay away until the source ends them. */
    private val dismissedOngoing = HashSet<String>()

    /** Notifications whose glass banner the user manually swiped away so ongoing ticks do not pop it back. */
    private val dismissedCardKeys = HashSet<String>()

    private var pendingOngoingRunnable: Runnable? = null

    /** Delayed post of [currentShort] while a burst of messages is being merged. */
    private var pendingShortRunnable: Runnable? = null

    /** `SystemClock.uptimeMillis()` of the last successful capsule notify. */
    private var lastNotifyAt = 0L

    private val _status = kotlinx.coroutines.flow.MutableStateFlow("")
    val status: kotlinx.coroutines.flow.StateFlow<String> = _status

    private val _postedCount = kotlinx.coroutines.flow.MutableStateFlow(0)
    val postedCount: kotlinx.coroutines.flow.StateFlow<Int> = _postedCount

    fun onPosted(
        context: Context,
        sbn: StatusBarNotification,
        rankingMap: NotificationListenerService.RankingMap?,
    ) = runOnMain {
        val s = AppSettings.state.value
        if (!s.capsuleEnabled) {
            skip("capsule switched off")
            return@runOnMain
        }
        val n = sbn.notification ?: return@runOnMain
        val extras = n.extras

        // Leave media playback notifications completely to the phone's own native media capsule & shade player.
        if (extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
            n.category == Notification.CATEGORY_TRANSPORT
        ) {
            return@runOnMain
        }

        val onCapsule = CapsulePolicy.isAppAllowed(
            pkg = sbn.packageName,
            selfPkg = context.packageName,
            allApps = s.capsuleAllApps,
            selectedApps = s.capsuleApps,
            blockedApps = s.capsuleBlockedApps,
        )
        val onDrop = CapsulePolicy.isDropAllowed(
            pkg = sbn.packageName,
            selfPkg = context.packageName,
            dropEnabled = s.dropEnabled,
            dropAllApps = s.dropAllApps,
            dropApps = s.dropApps,
            dropBlockedApps = s.dropBlockedApps,
        )
        val cardOnly = !onCapsule && onDrop
        if (!onCapsule && !cardOnly) {
            skip("app not allowed")
            return@runOnMain
        }

        val max = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val indeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        val hasProgress = max > 0 || indeterminate
        val hasChronometer = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
        val countDown = extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false)
        val template = extras.getString(Notification.EXTRA_TEMPLATE)
        val callType = extras.getInt(EXTRA_CALL_TYPE, 0)
        @Suppress("DEPRECATION")
        val hasFullScreenIntent = n.fullScreenIntent != null

        val ranking = NotificationListenerService.Ranking()
        val importance = if (rankingMap != null && rankingMap.getRanking(sbn.key, ranking)) {
            ranking.importance
        } else {
            NotificationManager.IMPORTANCE_DEFAULT
        }

        val now = System.currentTimeMillis()
        val isFreshAlert = (now - sbn.postTime) <= FRESH_POST_WINDOW_MS
        val kind = CapsulePolicy.classifyNotification(
            isOngoing = sbn.isOngoing,
            shortEnabled = s.capsuleShortEnabled,
            ongoingEnabled = s.capsuleOngoingEnabled,
            importance = importance,
            hasProgress = hasProgress,
            hasChronometer = hasChronometer,
            category = n.category,
            template = template,
            callType = callType,
            hasFullScreenIntent = hasFullScreenIntent,
            isFreshAlert = isFreshAlert,
        )
        if (kind == CapsulePolicy.Kind.REJECT) {
            // The live event was replaced by something that is no capsule ("Downloaded", silent): its last state is over.
            ongoingByKey[sbn.key]?.let { if (!outlivesItsSource(it)) finishRemoval(context, sbn.key) }
            if (!sbn.isOngoing) cardNote(context, s, resolveAppLabel(context, sbn.packageName, n, sbn.user), context.getString(R.string.drop_log_off))
            skip("kind rejected ongoing=${sbn.isOngoing} importance=$importance category=${n.category}")
            return@runOnMain
        }
        if (kind == CapsulePolicy.Kind.ONGOING && sbn.key in dismissedOngoing) {
            skip("dismissed by user")
            return@runOnMain
        }

        val extracted = extractNotificationText(context, sbn.packageName, n, extras)
        if (CapsulePolicy.isSystemOverlayNotice(sbn.packageName, extracted.title, extracted.body)) {
            skip("system overlay notice")
            return@runOnMain
        }
        @Suppress("DEPRECATION")
        val hasCustomView = n.contentView != null || n.bigContentView != null || n.headsUpContentView != null
        val hasContent = extracted.title.isNotEmpty() || extracted.body.isNotEmpty()
        if (!hasContent && !hasProgress && !hasChronometer && !hasCustomView) {
            skip("no content")
            return@runOnMain
        }

        val isGroupSummary = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val groupId = "${sbn.packageName}|${sbn.groupKey}"
        if (isGroupSummary) {
            val recentChild = (recentGroupChildAt[groupId]?.let { (now - it) < GROUP_CHILD_WINDOW_MS } == true) ||
                hasActiveNonSummaryChild(sbn)
            if (CapsulePolicy.shouldSkipGroupSummary(isGroupSummary = true, recentChildInGroup = recentChild, hasTextContent = hasContent)) {
                skip("group summary")
                return@runOnMain
            }
        } else if (hasContent) {
            if (recentGroupChildAt.size > 128) {
                recentGroupChildAt.entries.removeAll { (now - it.value) > 60_000L }
            }
            recentGroupChildAt[groupId] = now
        }

        val app = resolveAppLabel(context, sbn.packageName, n, sbn.user)
        val hide = (s.capsuleHideText && kind == CapsulePolicy.Kind.SHORT) ||
            CapsulePolicy.isSensitivePlaceholder(extracted.title, redactedText) ||
            CapsulePolicy.isSensitivePlaceholder(extracted.body, redactedText)
        val isMessage = n.category == Notification.CATEGORY_MESSAGE || extracted.isPerson
        val kindChip = CapsuleLook.kindChip(n.category, isMessage, n.number)
        val (resolvedTitle, resolvedBody) = if (hide) {
            app.ifEmpty { context.getString(R.string.capsule_hidden_title) } to context.getString(R.string.capsule_hidden_text)
        } else {
            CapsulePolicy.resolveTextFields(
                app = app,
                title = extracted.title,
                body = extracted.body,
                fallbackNewNotif = kindChip,
            )
        }

        val style = CapsuleLook.styleFor(
            isShort = kind == CapsulePolicy.Kind.SHORT && callType !in 1..3 && n.category != Notification.CATEGORY_CALL,
            category = n.category,
            hasProgress = hasProgress,
            hasChronometer = hasChronometer,
            callType = callType,
        )
        val isCall = style == CapsuleLook.Style.CALL
        val (callAnswer, callDecline) = if (isCall) extractCallActions(n, extras) else (null to null)
        val incomingCall = CapsulePolicy.isIncomingCall(
            isCall = isCall,
            callType = callType,
            hasChronometer = hasChronometer,
            hasAnswerAction = callAnswer != null,
        )
        val stamp = if (hide || kind != CapsulePolicy.Kind.SHORT || isCall) {
            CapsuleLook.Stamp.NONE
        } else {
            CapsuleLook.detectStamp(extracted.title, extracted.body)
        }
        val rawProgress = extras.getInt(Notification.EXTRA_PROGRESS, 0).coerceIn(0, maxOf(max, 0))
        val synthDeliveryPct = if (stamp == CapsuleLook.Stamp.DELIVERY && max <= 0) {
            CapsuleLook.deliveryProgress(extracted.title, extracted.body)
        } else {
            0
        }
        val etaAtMs = if (hide) 0L else arrivalAt(now, sbn.postTime, n, hasChronometer, extracted)
        // A countdown is a live event: it waits behind new messages and comes back after them.
        // An OTP code stays on the capsule until it expires (only while someone is using the phone).
        val otpEndAt = if (stamp == CapsuleLook.Stamp.OTP && kind == CapsulePolicy.Kind.SHORT &&
            s.capsuleOngoingEnabled && isScreenUsable(context)
        ) {
            val minutes = (CapsuleLook.otpValidMinutes(extracted.body) ?: OTP_DEFAULT_MIN).coerceIn(1, OTP_MAX_MIN)
            sbn.postTime + minutes * 60_000L
        } else {
            0L
        }
        val itemKind = if (!cardOnly && (etaAtMs > 0L || otpEndAt > now) && s.capsuleOngoingEnabled) CapsulePolicy.Kind.ONGOING else kind
        val progress = if (synthDeliveryPct > 0) synthDeliveryPct else rawProgress
        val effMax = if (synthDeliveryPct > 0) 100 else maxOf(max, 0)

        val hash = listOf(
            resolvedTitle,
            resolvedBody,
            extracted.messageCount,
            progress,
            effMax,
            indeterminate,
            hasChronometer,
            callType,
            incomingCall,
            if (kind == CapsulePolicy.Kind.ONGOING) n.`when` else 0L,
            etaAtMs / 60_000L,
        ).hashCode()
        // The same notification is back, so the removal it was waiting for is void.
        pendingRemovals.remove(sbn.key)?.let { main.removeCallbacks(it) }
        val prev = lastHash[sbn.key]
        if (sbn.key in dismissedOngoing) {
            val liveAgain = itemKind == CapsulePolicy.Kind.ONGOING && stamp != CapsuleLook.Stamp.OTP
            if (CapsulePolicy.staysDismissed(liveAgain, sameContent = prev?.hash == hash)) {
                skip("dismissed by user")
                return@runOnMain
            }
            dismissedOngoing.remove(sbn.key)
        }
        if (prev != null && prev.hash == hash) {
            if (kind == CapsulePolicy.Kind.ONGOING || (now - prev.atMs) < SHORT_DEDUP_WINDOW_MS) {
                // The wait for its own end was voided a few lines up.
                ongoingByKey[sbn.key]?.let { scheduleEnd(context, it) }
                skip("unchanged")
                return@runOnMain
            }
        }
        lastHash[sbn.key] = StampHash(hash, now)

        val comboKey = "${sbn.packageName}|${if (isMessage) CapsuleLook.shortName(resolvedTitle) else resolvedTitle.take(16)}"
        val combo = if (kind == CapsulePolicy.Kind.SHORT) comboTracker.record(comboKey, now) else 1
        val comboHead = if (combo >= 2) {
            listOf(CapsuleLook.comboChip(combo, resolvedTitle, person = isMessage, hidden = hide))
        } else {
            emptyList()
        }
        val baseChips = if (hide) {
            CapsuleLook.messageFrames(resolvedTitle, "", person = false) + kindChip
        } else {
            CapsuleLook.messageFrames(resolvedTitle, resolvedBody, person = isMessage)
        }
        // Pictures only for what is really shown: decoding them for every unchanged post cost battery.
        val (appLogo, accent) = resolveAppLogoAndAccent(context, sbn.packageName, n, sbn.user)
        val sourceLarge = iconToBitmap(context, n.getLargeIcon()) ?: senderPicture(context, extras)
        val largeIcon = if (hide) appLogo else sourceLarge?.let(::roundIfOpaqueSquare) ?: appLogo
        @Suppress("DEPRECATION")
        val primaryIntent = n.contentIntent ?: n.fullScreenIntent
        val item = Item(
            key = sbn.key,
            pkg = sbn.packageName,
            app = app.ifEmpty { resolvedTitle },
            title = resolvedTitle,
            text = resolvedBody,
            appLogo = appLogo,
            largeIcon = largeIcon,
            contentIntent = primaryIntent,
            kind = itemKind,
            progress = progress,
            progressMax = effMax,
            indeterminate = indeterminate,
            hasChronometer = hasChronometer,
            countDown = countDown,
            whenMs = n.`when`,
            couldPopBanner = (kind == CapsulePolicy.Kind.SHORT || incomingCall) &&
                CapsulePolicy.shouldSchedulePostBannerRefresh(importance, hasFullScreenIntent),
            channelId = n.channelId.orEmpty(),
            style = style,
            stamp = stamp,
            combo = combo,
            accent = accent,
            art = drawArt(style, appLogo, sourceLarge.takeIf { !hide }, accent, progress, effMax, indeterminate),
            monoIcon = iconToBitmap(context, n.smallIcon),
            chips = (comboHead + baseChips).filter { it.isNotEmpty() },
            textHidden = hide,
            etaAtMs = etaAtMs,
            endAtMs = if (etaAtMs > 0L) etaAtMs + ETA_GRACE_MS else otpEndAt.coerceAtLeast(0L),
            pinnedChip = if (otpEndAt > now) {
                (comboHead + baseChips).firstOrNull { c -> c.any(Char::isDigit) }
            } else {
                null
            },
            actions = if (kind == CapsulePolicy.Kind.SHORT && !isCall) sourceActions(n) else emptyList(),
            sourcePostMs = sbn.postTime,
            cardOnly = cardOnly,
            incomingCall = incomingCall,
            callAnswer = callAnswer,
            callDecline = callDecline,
        )
        presentItem(context, item, s)
    }

    /**
     * Arrival time of a delivery or ride, or 0: the source's own future `when`, else "còn N phút" in
     * its text counted from when the source posted it.
     */
    private fun arrivalAt(
        now: Long,
        postTime: Long,
        n: Notification,
        hasChronometer: Boolean,
        text: ExtractedText,
    ): Long {
        val sourceWhen = n.`when`
        if (!hasChronometer && sourceWhen - now in ETA_GRACE_MS..ETA_MAX_MS &&
            (n.category == Notification.CATEGORY_NAVIGATION || CapsuleLook.isTrip(text.title, text.body))
        ) {
            return sourceWhen
        }
        val minutes = CapsuleLook.etaMinutes(text.title, text.body) ?: return 0L
        return (postTime + minutes * 60_000L).takeIf { it > now } ?: 0L
    }

    /** Reply (with its quick replies) and Mark-as-read buttons of the source, at most three. */
    private fun sourceActions(n: Notification): List<Notification.Action> =
        n.actions.orEmpty().filter { a ->
            a.actionIntent != null && (
                !a.remoteInputs.isNullOrEmpty() ||
                    a.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY ||
                    a.semanticAction == Notification.Action.SEMANTIC_ACTION_MARK_AS_READ ||
                    CapsuleLook.isReplyOrReadLabel(a.title?.toString().orEmpty())
                )
        }.take(MAX_SOURCE_ACTIONS)

    /** Extracts Answer and Decline PendingIntents from CallStyle extras or VoIP notification actions. */
    private fun extractCallActions(n: Notification, extras: Bundle): Pair<PendingIntent?, PendingIntent?> {
        fun extraIntent(key: String): PendingIntent? = try {
            BundleCompat.getParcelable(extras, key, PendingIntent::class.java)
        } catch (_: RuntimeException) {
            null
        }
        val actions = n.actions.orEmpty().filter { it.actionIntent != null && it.remoteInputs.isNullOrEmpty() }
        val answer = extraIntent(EXTRA_ANSWER_INTENT)
            ?: actions.firstOrNull { CapsuleLook.isAnswerCallLabel(it.title?.toString().orEmpty()) }?.actionIntent
        val decline = extraIntent(EXTRA_DECLINE_INTENT)
            ?: extraIntent(EXTRA_HANG_UP_INTENT)
            ?: actions.firstOrNull {
                it.actionIntent != answer && CapsuleLook.isDeclineCallLabel(it.title?.toString().orEmpty())
            }?.actionIntent
        return answer to decline
    }

    /**
     * Restores ongoing activities. With [missedSinceMs] it also shows messages that were posted
     * after that time, while the listener was disconnected.
     */
    fun reconcileOngoing(
        context: Context,
        activeList: Array<StatusBarNotification>,
        rankingMap: NotificationListenerService.RankingMap?,
        missedSinceMs: Long? = null,
    ) = runOnMain {
        val s = AppSettings.state.value
        if (!s.capsuleEnabled) return@runOnMain
        val now = System.currentTimeMillis()
        for (sbn in activeList) {
            if (sbn.packageName == context.packageName) continue
            val n = sbn.notification ?: continue
            val isMedia = n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
                n.category == Notification.CATEGORY_TRANSPORT
            if (isMedia) continue
            if ((sbn.isOngoing && s.capsuleOngoingEnabled) ||
                (missedSinceMs != null && CapsulePolicy.shouldReplayShort(now, sbn.postTime, missedSinceMs))
            ) {
                onPosted(context, sbn, rankingMap)
            }
        }
        // Left behind by a process the system killed: nothing here would ever remove it.
        if (displayedKey == null && currentShort == null) {
            context.getSystemService(NotificationManager::class.java).cancel(CAPSULE_NOTIFICATION_ID)
        }
    }

    fun onRemoved(context: Context, sbn: StatusBarNotification, reason: Int) = runOnMain {
        if (sbn.packageName == context.packageName) {
            DebugLog.log("Gone", "own id=${sbn.id} reason=$reason showing=${displayedKey?.let(Diag::id)}")
            // REASON_CLICK / REASON_CANCEL / REASON_CANCEL_ALL: the user is done with this capsule.
            if (sbn.id == CAPSULE_NOTIFICATION_ID && reason in 1..3) dismissShown(context)
            return@runOnMain
        }
        val key = sbn.key
        val onCard = cardItem?.key == key
        val isShort = currentShort?.key == key || key in missed || onCard
        if (!isShort && key !in ongoingByKey && key !in dismissedOngoing && displayedKey != key) {
            lastHash.remove(key)
            dismissedCardKeys.remove(key)
            return@runOnMain
        }
        val shownMs = when {
            onCard -> SystemClock.uptimeMillis() - cardShownAt
            currentShort?.key == key -> SystemClock.uptimeMillis() - shortShownAt
            else -> Long.MAX_VALUE / 2
        }
        val delayMs = CapsulePolicy.removalDelayMs(reason, shownMs, isShort)
        DebugLog.log("Capsule", "${Diag.id(key)} source removed reason=$reason wait=${delayMs}ms")
        pendingRemovals.remove(key)?.let { main.removeCallbacks(it) }
        if (delayMs == 0L) {
            finishRemoval(context, key)
        } else {
            val task = Runnable {
                pendingRemovals.remove(key)
                finishRemoval(context, key)
            }
            pendingRemovals[key] = task
            main.postDelayed(task, delayMs)
        }
    }

    /** A code stays until it expires, even after the next message of the same chat has replaced its notification. */
    private fun outlivesItsSource(item: Item): Boolean =
        CapsulePolicy.outlivesItsSource(item.stamp == CapsuleLook.Stamp.OTP, item.endAtMs, System.currentTimeMillis())

    /** Ends a code or countdown on time. Call it again whenever its entry in [pendingRemovals] was voided. */
    private fun scheduleEnd(context: Context, item: Item) {
        if (item.endAtMs <= 0L) return
        val key = item.key
        pendingRemovals.remove(key)?.let { main.removeCallbacks(it) }
        val task = Runnable {
            pendingRemovals.remove(key)
            if (ongoingByKey[key] !== item) return@Runnable
            // A newer message of the same chat may be on screen right now; only the old code goes.
            val newer = currentShort?.key == key || cardItem?.let { it.key == key && it !== item } == true
            if (newer) ongoingByKey.remove(key) else finishRemoval(context, key)
        }
        pendingRemovals[key] = task
        main.postDelayed(task, (item.endAtMs - System.currentTimeMillis()).coerceAtLeast(0L))
    }

    private fun finishRemoval(context: Context, key: String) {
        lastHash.remove(key)
        missed.remove(key)
        dismissedOngoing.remove(key)
        dismissedCardKeys.remove(key)
        // A half-written reply outlives its notification.
        if (cardItem?.key == key && !DropCard.typing) DropCard.hide()
        val removedOngoing = ongoingByKey.remove(key) != null
        if (currentShort?.key == key) {
            cancelShortTimers()
            currentShort = null
            restoreNextOrClear(context)
        } else if (currentShort == null && (removedOngoing || displayedKey == key)) {
            restoreNextOrClear(context)
        }
    }

    /** The user swiped the capsule away or opened it: do not bring the same event back. */
    private fun dismissShown(context: Context) {
        if (currentShort != null) {
            cancelShortTimers()
            currentShort = null
            missed.clear()
        } else {
            val key = displayedKey ?: return
            if (ongoingByKey.remove(key) != null) dismissedOngoing.add(key)
            // Swiping a pin away unpins it for good.
            if (key == PIN_KEY) {
                dismissedOngoing.remove(key)
                AppSettings.edit { copy(pinnedNote = "") }
            }
        }
        restoreNextOrClear(context)
    }

    /** A message capsule was tapped and its app is opening. */
    fun onOpened(context: Context) = runOnMain {
        if (cardItem != null && cardItem?.key == currentShort?.key && !DropCard.typing) DropCard.hide()
        if (currentShort != null) dismissShown(context)
    }

    /** Re-renders the active capsule immediately when visual preferences change. */
    fun onLookChanged(context: Context) = runOnMain {
        val s = AppSettings.state.value
        if (!s.capsuleEnabled || !s.dropEnabled || (s.dropHideLandscape && DropCard.isLandscape(context))) {
            DropCard.hide()
        }
        if (!s.capsuleEnabled) {
            context.getSystemService(NotificationManager::class.java).cancel(CAPSULE_NOTIFICATION_ID)
            return@runOnMain
        }
        val short = currentShort
        if (short != null) {
            val elapsed = (SystemClock.uptimeMillis() - shortShownAt).coerceAtLeast(0L)
            val leftMs = ((s.capsuleSeconds.coerceIn(3, 60) * 1000L) - elapsed).coerceAtLeast(1_500L)
            notifyCapsule(context, short, s, holdMs = leftMs, countAsNewPost = false)
        } else {
            restoreNextOrClear(context)
        }
    }

    /** Screen went off: keep an unread message for later instead of letting its time run out. */
    fun onScreenOff(context: Context) = runOnMain {
        cardItem?.let { card ->
            val unread = SystemClock.uptimeMillis() - cardShownAt < READ_ENOUGH_MS
            if (unread && card.kind == CapsulePolicy.Kind.SHORT && card.key != TEST_KEY && card.key != SUMMARY_KEY) missed[card.key] = card
            DropCard.hide(animated = false)
        }
        val item = currentShort ?: return@runOnMain
        if (item.key == TEST_KEY || item.key == BRIEF_KEY) return@runOnMain
        val shownMs = SystemClock.uptimeMillis() - shortShownAt
        if (shownMs < READ_ENOUGH_MS && item.key != SUMMARY_KEY) missed[item.key] = item else lastHash.remove(item.key)
        cancelShortTimers()
        currentShort = null
        restoreNextOrClear(context)
    }

    /**
     * Weather as the lowest live event: any message, call or countdown goes in front of it.
     * Null takes it away. Unchanged weather is not re-posted.
     */
    fun showWeather(context: Context, w: WeatherSource.Weather?) = runOnMain {
        if (w == null) {
            clearStatus(context, WEATHER_KEY)
            return@runOnMain
        }
        val label = context.getString(WeatherSource.label(w.code))
        val nowMs = System.currentTimeMillis()
        val rainAt = w.rainAtMs.takeIf { it - nowMs >= 60_000L } ?: 0L
        val aqiBad = (w.aqi ?: 0) >= WeatherSource.AQI_ALERT
        val uvHigh = w.isDay && w.uv >= WeatherSource.UV_ALERT
        // Rain soon takes the chip (the system counts the minutes). Bad air and strong sun take turns with
        // the temperature, one per 30 s refresh, so the weather itself stays visible (Hà Nội AQI is often > 150).
        val temp = Triple(WeatherSource.emoji(w), "${w.tempC}° $label", null as String?)
        val alerts = listOfNotNull(
            if (aqiBad) Triple("😷", "AQI ${w.aqi}", context.getString(R.string.weather_aqi_bad, w.aqi ?: 0)) else null,
            if (uvHigh) Triple("🕶️", "UV ${w.uv}", context.getString(R.string.weather_uv_high, w.uv)) else null,
        )
        val turns = listOf(temp) + alerts
        val (emoji, chip, head) = if (rainAt > 0L) {
            Triple("🌧️", null, context.getString(R.string.weather_rain_soon))
        } else {
            turns[CapsuleLook.weatherTurn(nowMs, turns.size, WeatherSource.REFRESH_MS)]
        }
        val details = listOfNotNull(
            context.getString(R.string.weather_feels, w.feelsC),
            w.rainInHours?.let { context.getString(R.string.weather_rain_warning, maxOf(it, 1), w.rainProbability) }
                ?: context.getString(R.string.weather_humidity, w.humidity),
            w.aqi?.let { "AQI $it" },
            if (w.isDay) "UV ${w.uv}" else null,
        ).joinToString(" • ")
        val title = listOfNotNull(head, "${w.tempC}°C $label", w.place).joinToString(" · ")
        showStatus(context, WEATHER_KEY, emoji, title, details, chip, countdownTo = rainAt)
    }

    /**
     * A live item of this app itself (weather, pin, timer): waits behind messages and comes back after them.
     * [countdownTo] lets the system count down on the chip; [endAtMs] ends it by itself. Unchanged = no re-post.
     */
    fun showStatus(
        context: Context,
        key: String,
        emoji: String,
        title: String,
        text: String,
        chip: String?,
        countdownTo: Long = 0L,
        endAtMs: Long = 0L,
        timer: Boolean = false,
        /** The user asked for it just now, so an earlier swipe no longer keeps it away. */
        revive: Boolean = false,
    ) = runOnMain {
        val s = AppSettings.state.value
        if (revive) dismissedOngoing.remove(key)
        if (!s.capsuleEnabled || key in dismissedOngoing) return@runOnMain
        val prev = ongoingByKey[key]
        if (prev != null && prev.title == title && prev.text == text && prev.pinnedChip == chip &&
            prev.etaAtMs == countdownTo && prev.endAtMs == endAtMs
        ) {
            return@runOnMain
        }
        val icon = emojiBitmap(emoji)
        presentItem(
            context,
            Item(
                key = key, pkg = context.packageName, app = context.getString(R.string.app_name), title = title,
                text = text, appLogo = icon, largeIcon = icon, contentIntent = null, kind = CapsulePolicy.Kind.ONGOING,
                progress = 0, progressMax = 0, indeterminate = false, hasChronometer = false, countDown = false,
                whenMs = 0L, couldPopBanner = false,
                style = if (timer) CapsuleLook.Style.TIMER else CapsuleLook.Style.PLAIN,
                art = icon, pinnedChip = chip, etaAtMs = countdownTo, endAtMs = endAtMs,
            ),
            s,
        )
    }

    fun clearStatus(context: Context, key: String) = runOnMain {
        dismissedOngoing.remove(key)
        pendingRemovals.remove(key)?.let { main.removeCallbacks(it) }
        when {
            ongoingByKey.remove(key) != null -> if (currentShort == null) restoreNextOrClear(context)
            // A fresh process after MagicOS killed the app: the old capsule may still be up.
            displayedKey == null && currentShort == null && ongoingByKey.isEmpty() ->
                context.getSystemService(NotificationManager::class.java).cancel(CAPSULE_NOTIFICATION_ID)
        }
    }

    /** A few seconds of status on the capsule (Do Not Disturb on/off), only while the phone is in use. */
    fun showBrief(context: Context, emoji: String, text: String) = runOnMain {
        val s = AppSettings.state.value
        if (!s.capsuleEnabled || !isScreenUsable(context)) return@runOnMain
        val icon = emojiBitmap(emoji)
        presentItem(
            context,
            Item(
                key = BRIEF_KEY, pkg = context.packageName, app = context.getString(R.string.app_name), title = text,
                text = "", appLogo = icon, largeIcon = icon, contentIntent = null, kind = CapsulePolicy.Kind.SHORT,
                progress = 0, progressMax = 0, indeterminate = false, hasChronometer = false, countDown = false,
                whenMs = 0L, couldPopBanner = false, style = CapsuleLook.Style.PLAIN, art = icon, pinnedChip = text,
            ),
            s,
            forcedHoldMs = BRIEF_HOLD_MS,
        )
    }

    private fun emojiBitmap(emoji: String): Bitmap =
        Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888).also { bmp ->
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = ICON_PX * 0.78f
                textAlign = Paint.Align.CENTER
            }
            val fm = paint.fontMetrics
            Canvas(bmp).drawText(emoji, ICON_PX / 2f, ICON_PX / 2f - (fm.ascent + fm.descent) / 2f, paint)
        }

    /** Screen is on and unlocked: show what arrived meanwhile, for its full time. */
    fun onScreenUsable(context: Context) = runOnMain {
        // A swiped-away weather capsule comes back with the next unlock.
        dismissedOngoing.remove(WEATHER_KEY)
        if (missed.isEmpty()) return@runOnMain
        val oldest = System.currentTimeMillis() - UNSEEN_TTL_MS
        val items = missed.values.filter { it.postedAtMs >= oldest }
        missed.clear()
        val s = AppSettings.state.value
        if (items.isEmpty() || !s.capsuleEnabled || !s.capsuleShortEnabled) return@runOnMain
        cancelShortTimers()
        cancelPendingOngoing()
        val item = if (items.size == 1) items[0] else summaryOf(context, items)
        if (showOnCard(context, item, s, forcedHoldMs = null, fresh = false) && cardItem !== item) return@runOnMain
        if (item.cardOnly) return@runOnMain
        currentShort = item
        postShort(context, item, s, forcedHoldMs = null, replay = true)
        DebugLog.log("Capsule", "replayed ${items.size} after unlock")
    }

    private fun summaryOf(context: Context, items: List<Item>): Item {
        val last = items.last()
        return Item(
            key = SUMMARY_KEY,
            pkg = last.pkg,
            app = last.app,
            title = context.getString(R.string.capsule_missed_title, items.size),
            text = items.asReversed().map { if (it.textHidden) it.app else it.title }.distinct().take(3).joinToString(", "),
            appLogo = last.appLogo,
            largeIcon = last.largeIcon,
            contentIntent = last.contentIntent,
            kind = CapsulePolicy.Kind.SHORT,
            progress = 0,
            progressMax = 0,
            indeterminate = false,
            hasChronometer = false,
            countDown = false,
            whenMs = 0L,
            couldPopBanner = false,
            accent = last.accent,
            art = last.art,
            monoIcon = last.monoIcon,
        )
    }

    /** Removes every capsule posted by this app (used when Magic Capsule is switched off). */
    fun clearAll(context: Context) = runOnMain {
        DropCard.hide()
        cancelShortTimers()
        currentShort = null
        missed.clear()
        pendingRemovals.values.forEach { main.removeCallbacks(it) }
        pendingRemovals.clear()
        dismissedOngoing.clear()
        dismissedCardKeys.clear()
        cancelPendingOngoing()
        ongoingByKey.clear()
        displayedKey = null
        lastHash.clear()
        recentGroupChildAt.clear()
        comboTracker.clear()
        context.getSystemService(NotificationManager::class.java).cancel(CAPSULE_NOTIFICATION_ID)
    }

    /** Cancels capsules belonging to apps that are no longer allowed. */
    fun pruneApps(
        context: Context,
        allApps: Boolean,
        allowedApps: Set<String>,
        blockedApps: Set<String> = emptySet(),
    ) = runOnMain {
        val selfPkg = context.packageName
        val it = ongoingByKey.entries.iterator()
        while (it.hasNext()) {
            val (key, item) = it.next()
            // Weather, pin and timer belong to no app in the list.
            if (item.pkg != selfPkg && !CapsulePolicy.isAppAllowed(item.pkg, selfPkg, allApps, allowedApps, blockedApps)) {
                lastHash.remove(key)
                it.remove()
            }
        }
        missed.values.removeAll { !CapsulePolicy.isAppAllowed(it.pkg, selfPkg, allApps, allowedApps, blockedApps) }
        val s = AppSettings.state.value
        val card = cardItem
        if (card != null && card.key != TEST_KEY &&
            !CapsulePolicy.isAppAllowed(card.pkg, selfPkg, allApps, allowedApps, blockedApps) &&
            !CapsulePolicy.isDropAllowed(card.pkg, selfPkg, s.dropEnabled, s.dropAllApps, s.dropApps, s.dropBlockedApps)
        ) {
            DropCard.hide()
        }
        val short = currentShort
        if (short != null && short.pkg != selfPkg &&
            !CapsulePolicy.isAppAllowed(short.pkg, selfPkg, allApps, allowedApps, blockedApps)
        ) {
            cancelShortTimers()
            lastHash.remove(short.key)
            currentShort = null
        }
        if (currentShort == null) {
            restoreNextOrClear(context)
        }
    }

    /** Hides an active drop card if its source app was just removed from the drop card's app scope. */
    fun pruneDropApps(
        context: Context,
        dropEnabled: Boolean,
        dropAllApps: Boolean,
        dropApps: Set<String>,
        dropBlockedApps: Set<String> = emptySet(),
    ) = runOnMain {
        val card = cardItem ?: return@runOnMain
        if (card.key != TEST_KEY &&
            !CapsulePolicy.isDropAllowed(card.pkg, context.packageName, dropEnabled, dropAllApps, dropApps, dropBlockedApps)
        ) {
            DropCard.hide()
        }
    }

    /** Cancels active capsules of a specific kind when toggled off. */
    fun clearByKind(
        context: Context,
        ongoing: Boolean = false,
        short: Boolean = false,
    ) = runOnMain {
        if (ongoing) {
            for (key in ongoingByKey.keys) {
                lastHash.remove(key)
                dismissedCardKeys.remove(key)
            }
            ongoingByKey.clear()
        }
        if (short) {
            DropCard.hide()
            currentShort?.let { lastHash.remove(it.key) }
            cancelShortTimers()
            currentShort = null
            missed.clear()
        }
        if (short || ongoing) {
            if (currentShort == null) restoreNextOrClear(context)
        }
    }

    /** Posts a sample of [style] from Magic Capsule Noti itself, whatever app list is chosen. */
    fun sendTest(context: Context, style: CapsuleLook.Style, delayMs: Long) {
        main.postDelayed({ postTest(context.applicationContext, style) }, delayMs)
    }

    private fun postTest(context: Context, style: CapsuleLook.Style) {
        if (!PermissionChecker.canPostNotifications(context)) {
            _status.value = stamp(context.getString(R.string.capsule_diag_no_post))
            return
        }
        val logo = resolveAppLogo(context, context.packageName, null, null)
        val accent = CapsuleArt.accent(logo, BRAND_COLOR)
        val (title, text) = when (style) {
            CapsuleLook.Style.CALL -> R.string.capsule_test_call_title to R.string.capsule_test_call_text
            CapsuleLook.Style.PROGRESS -> R.string.capsule_test_progress_title to R.string.capsule_test_progress_text
            else -> R.string.capsule_test_title to
                if (AppSettings.state.value.dropEnabled) R.string.drop_test_text else R.string.capsule_test_text
        }
        val progress = if (style == CapsuleLook.Style.PROGRESS) 64 else 0
        val isCall = style == CapsuleLook.Style.CALL
        val dropOn = AppSettings.state.value.dropEnabled
        val sampleCallPi = if (isCall && dropOn) {
            PendingIntent.getBroadcast(
                context,
                CARD_REQUEST + 2,
                Intent("com.horigin.app.SAMPLE_CALL").setPackage(context.packageName),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        } else {
            null
        }
        val item = Item(
            key = TEST_KEY,
            pkg = context.packageName,
            app = context.getString(R.string.app_name),
            title = context.getString(title),
            text = context.getString(text),
            appLogo = logo,
            largeIcon = logo,
            contentIntent = null,
            kind = CapsulePolicy.Kind.SHORT,
            progress = progress,
            progressMax = if (progress > 0) 100 else 0,
            indeterminate = false,
            hasChronometer = isCall && !dropOn,
            countDown = false,
            whenMs = if (isCall) System.currentTimeMillis() else 0L,
            couldPopBanner = false,
            style = style,
            accent = accent,
            art = drawArt(style, logo, null, accent, progress, 100, false),
            actions = if (style == CapsuleLook.Style.MESSAGE && dropOn) listOf(sampleReply(context)) else emptyList(),
            incomingCall = isCall,
            callAnswer = sampleCallPi,
            callDecline = sampleCallPi,
        )
        presentItem(context, item, AppSettings.state.value, forcedHoldMs = TEST_HOLD_MS)
    }

    /** Reply button of the try-out card; its intent stays inside this app and nothing listens to it. */
    private fun sampleReply(context: Context): Notification.Action {
        val intent = PendingIntent.getBroadcast(
            context,
            CARD_REQUEST,
            Intent("com.horigin.app.SAMPLE_REPLY").setPackage(context.packageName),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Action.Builder(null as Icon?, context.getString(R.string.drop_reply), intent)
            .addRemoteInput(android.app.RemoteInput.Builder("reply").build())
            .build()
    }

    private fun presentItem(
        context: Context,
        item: Item,
        s: SettingsData,
        forcedHoldMs: Long? = null,
    ) {
        if (item.kind == CapsulePolicy.Kind.ONGOING) {
            // Once an incoming call is answered and turns into an ongoing timer, dismiss its ringing banner.
            if (item.style == CapsuleLook.Style.CALL && !item.incomingCall &&
                (cardItem?.key == item.key || (cardItem?.pkg == item.pkg && cardItem?.style == CapsuleLook.Style.CALL))
            ) {
                DropCard.hide()
            }
            if (item.cardOnly) {
                if (isScreenUsable(context)) showOnCard(context, item, s, forcedHoldMs)
                return
            }
            val live = ongoingByKey.put(item.key, item) != null
            if ((item.incomingCall || CapsulePolicy.liveAlsoOnCard(live, item.stamp == CapsuleLook.Stamp.OTP)) &&
                isScreenUsable(context)
            ) {
                showOnCard(context, item, s, forcedHoldMs)
            }
            scheduleEnd(context, item)
            if (currentShort != null) return
            // Two live events must not take turns on the capsule; the more important one stays.
            if (topOngoing()?.key != item.key) return
            val waitMs = if (displayedKey == item.key) {
                gapDelayMs(SystemClock.uptimeMillis(), lastNotifyAt, ONGOING_GAP_MS)
            } else {
                0L
            }
            cancelPendingOngoing()
            if (waitMs == 0L) {
                notifyCapsule(context, item, s, holdMs = null)
            } else {
                val task = Runnable {
                    pendingOngoingRunnable = null
                    val latest = ongoingByKey[item.key]
                    if (latest != null && currentShort == null && displayedKey == item.key) {
                        notifyCapsule(context, latest, AppSettings.state.value, holdMs = null, countAsNewPost = false)
                    }
                }
                pendingOngoingRunnable = task
                main.postDelayed(task, waitMs)
            }
            return
        }

        // This message took the place of a live event of the same source ("90%" became "Downloaded").
        val replaced = ongoingByKey[item.key]
        if (replaced != null) {
            if (outlivesItsSource(replaced)) scheduleEnd(context, replaced) else ongoingByKey.remove(item.key)
        }

        if (forcedHoldMs == null && !isScreenUsable(context)) {
            // Nobody is looking: wait for the unlock and leave the capsule to calls and music.
            missed.remove(item.key)
            missed[item.key] = item
            cardNote(context, s, item.app, context.getString(R.string.drop_log_locked))
            DebugLog.log("Capsule", "${Diag.id(item.key)} screen not in use, waiting=${missed.size}")
            if (replaced != null && currentShort == null) restoreNextOrClear(context)
            return
        }

        // Short notification: preempts any ongoing activity or media playback immediately.
        missed.clear()
        // The card comes on top of the capsule, not instead of it; the user's own reply shows on neither.
        val ownReply = showOnCard(context, item, s, forcedHoldMs) && cardItem !== item
        if (ownReply || item.cardOnly) {
            if (replaced != null && currentShort == null) restoreNextOrClear(context)
            return
        }
        cancelShortTimers()
        cancelPendingOngoing()
        currentShort = item
        shortShownAt = SystemClock.uptimeMillis()
        val waitMs = if (item.key == TEST_KEY) 0L else burstDelayMs(SystemClock.uptimeMillis(), lastNotifyAt)
        if (waitMs > 0L) {
            // A newer message cancels this task through cancelShortTimers(), so only the latest one is posted.
            val task = Runnable {
                pendingShortRunnable = null
                if (currentShort === item) postShort(context, item, AppSettings.state.value, forcedHoldMs)
            }
            pendingShortRunnable = task
            main.postDelayed(task, waitMs)
        } else {
            postShort(context, item, s, forcedHoldMs)
        }
    }

    /**
     * Puts a notification of a chosen app on the drop card. False = not one for the card, no permission, someone
     * is typing a reply, or the window failed; the capsule then shows it as before.
     */
    private fun showOnCard(context: Context, item: Item, s: SettingsData, forcedHoldMs: Long?, fresh: Boolean = true): Boolean {
        val isCall = item.style == CapsuleLook.Style.CALL
        val tryOut = item.key == TEST_KEY && (item.style == CapsuleLook.Style.MESSAGE || isCall)
        if (!tryOut && item.key in dismissedCardKeys && cardItem?.key != item.key) return false
        val fits = CapsulePolicy.fitsCard(isCall = isCall, isOwn = item.pkg == context.packageName && !tryOut, incomingCall = item.incomingCall)
        val landscape = DropCard.isLandscape(context)
        if (!CapsulePolicy.goesOnCard(
                enabled = s.dropEnabled,
                fits = fits,
                isTest = tryOut,
                pkg = item.pkg,
                apps = s.dropApps,
                allApps = s.dropAllApps,
                blockedApps = s.dropBlockedApps,
                hideInLandscape = s.dropHideLandscape,
                isLandscape = landscape,
            )
        ) {
            if (s.dropEnabled && fits && s.dropHideLandscape && landscape) {
                cardNote(context, s, item.app, context.getString(R.string.drop_log_landscape))
                if (tryOut) {
                    Toast.makeText(context.applicationContext, R.string.drop_landscape_muted_toast, Toast.LENGTH_SHORT).show()
                }
            } else if (fits) {
                cardNote(context, s, item.app, context.getString(R.string.drop_log_not_picked))
            }
            return false
        }
        val now = SystemClock.uptimeMillis()
        val own = lastReply
        if (!isCall && own != null && CapsulePolicy.isOwnReply(item.key, item.text, now, own.first, own.second, own.third)) return true
        val app = context.applicationContext
        val tap = PendingIntent.getActivity(
            app,
            CARD_REQUEST,
            openAppIntent(app, item.pkg, item.contentIntent),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val reply = item.actions.firstOrNull { a -> a.remoteInputs.orEmpty().any { it.allowFreeFormInput } }
        val markRead = item.actions.firstOrNull {
            it !== reply && it.remoteInputs.isNullOrEmpty() && it.semanticAction != Notification.Action.SEMANTIC_ACTION_REPLY
        }
        // Per channel: an app can bring its banner back by making a new channel, which the user never switched off.
        val channelKey = "${item.pkg}|${item.channelId}"
        val bannerDone = CapsulePolicy.migrateBannerDone(s.dropBannerDone, item.pkg, channelKey)
        if (item.couldPopBanner && bannerDone != s.dropBannerDone) {
            AppSettings.edit { copy(dropBannerDone = CapsulePolicy.migrateBannerDone(dropBannerDone, item.pkg, channelKey)) }
        }
        val underBanner = fresh && item.couldPopBanner && channelKey !in bannerDone
        val holdMs = forcedHoldMs ?: if (item.incomingCall) CALL_CARD_HOLD_MS else (s.capsuleSeconds.coerceIn(3, 60) * 1000L)
        val shown = DropCard.show(
            app,
            DropModel(
                key = item.key,
                underBanner = underBanner,
                app = item.app,
                title = item.title,
                text = item.text,
                picture = item.largeIcon,
                badge = item.appLogo.takeIf { it !== item.largeIcon },
                reply = reply,
                markRead = markRead,
                holdMs = holdMs,
                onReplied = { lastReply = Triple(item.key, it, SystemClock.uptimeMillis()) },
                onOpen = {
                    if (!DropCard.sendFrom(app, item.contentIntent, null)) DropCard.sendFrom(app, tap, null)
                    if (currentShort?.key == item.key) dismissShown(app)
                },
                onGone = {
                    if (cardItem === item) {
                        cardItem = null
                        if (item.kind == CapsulePolicy.Kind.SHORT) lastHash.remove(item.key)
                    }
                },
                onUserDismiss = {
                    // Only live events tick on under one key; in a chat the same key brings the next message, or a new code.
                    if (item.key != TEST_KEY && item.kind == CapsulePolicy.Kind.ONGOING && item.stamp != CapsuleLook.Stamp.OTP) {
                        dismissedCardKeys.add(item.key)
                    }
                },
                isCall = item.incomingCall,
                answer = item.callAnswer,
                decline = item.callDecline,
            ),
        )
        if (shown) {
            cardItem = item
            cardShownAt = SystemClock.uptimeMillis()
            if (item.key != TEST_KEY) _postedCount.value += 1
            if (item.couldPopBanner) _bannerOverCard.value += channelKey
            if (fresh && item.sourcePostMs > 0L) {
                val late = (System.currentTimeMillis() - item.sourcePostMs).coerceAtLeast(0L)
                cardNote(context, s, item.app, context.getString(if (underBanner) R.string.drop_log_low else R.string.drop_log_shown, late))
            }
            DebugLog.log("Drop", "${Diag.id(item.key)} shown mayBanner=${item.couldPopBanner}")
        } else if (item.key == TEST_KEY) {
            // The try-out must not look as if nothing had changed.
            Toast.makeText(app, app.getString(R.string.drop_error, DropCard.failure.value.orEmpty()), Toast.LENGTH_LONG).show()
        } else {
            cardNote(context, s, item.app, context.getString(if (DropCard.typing) R.string.drop_log_typing else R.string.drop_log_failed))
        }
        return shown
    }

    private fun cardNote(context: Context, s: SettingsData, app: String, what: String) {
        if (!s.dropEnabled) return
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val name = app.ifEmpty { context.getString(R.string.capsule_hidden_title) }
        _cardLog.value = (listOf("$time  $name: $what") + _cardLog.value).take(CARD_LOG_LINES)
    }

    private fun postShort(
        context: Context,
        item: Item,
        s: SettingsData,
        forcedHoldMs: Long?,
        replay: Boolean = false,
    ) {
        val frames = if (item.style != CapsuleLook.Style.MESSAGE) {
            emptyList()
        } else {
            val all = item.chips.ifEmpty { CapsuleLook.messageFrames(item.title, item.text, person = item.key == TEST_KEY) }
            if (s.capsuleSubtitles) all else all.take(1)
        }
        val animated = frames.size > 1
        val bannerPadMs = if (item.couldPopBanner && forcedHoldMs == null && !replay) BANNER_REFRESH_DELAY_MS else 0L
        val chosenMs = forcedHoldMs ?: (s.capsuleSeconds.coerceIn(3, 60) * 1000L)
        val readMs = if (animated) {
            frames.indices.sumOf { idx -> CapsuleLook.chipFrameMs(frames[idx], idx, frames.size) } + LIVE_FRAME_STEP_MS
        } else {
            0L
        }
        val totalMs = bannerPadMs + maxOf(chosenMs, readMs)
        val endAt = SystemClock.uptimeMillis() + totalMs
        shortShownAt = SystemClock.uptimeMillis()

        val firstLine = frames.firstOrNull()
        if (!notifyCapsule(context, item, s, totalMs, line = firstLine, frameIndex = 0, haloFraction = 1f)) {
            currentShort = null
            restoreNextOrClear(context)
            return
        }
        scheduleShortExpiry(context, item.key, endAt - SystemClock.uptimeMillis())
        when {
            animated -> scheduleFrame(
                context = context,
                item = item,
                frames = frames,
                index = 1,
                endAt = endAt,
                totalMs = totalMs,
                delayMs = CapsuleLook.chipFrameMs(frames[0], 0, frames.size),
            )
            (s.capsuleRich && !isPowerSaving(context)) || bannerPadMs > 0L -> scheduleFrame(
                context = context,
                item = item,
                frames = frames,
                index = 1,
                endAt = endAt,
                totalMs = totalMs,
                delayMs = if (bannerPadMs in 1 until HALO_IDLE_TICK_MS) bannerPadMs else HALO_IDLE_TICK_MS,
            )
        }
    }

    /** Steps through B2 ribbon / A4 waveform frames and updates the A3 countdown halo cleanly. */
    private fun scheduleFrame(
        context: Context,
        item: Item,
        frames: List<String>,
        index: Int,
        endAt: Long,
        totalMs: Long,
        delayMs: Long,
    ) {
        val task = Runnable {
            frameRunnable = null
            val leftMs = endAt - SystemClock.uptimeMillis()
            if (currentShort !== item || leftMs < CapsuleLook.RIBBON_FRAME_MS) return@Runnable
            val s = AppSettings.state.value
            val frac = CapsuleLook.haloFraction(leftMs, totalMs)
            if (frames.size <= 1) {
                notifyCapsule(context, item, s, leftMs, countAsNewPost = false, line = frames.firstOrNull(), frameIndex = index, haloFraction = frac)
                if (s.capsuleRich && !isPowerSaving(context) && leftMs >= HALO_IDLE_TICK_MS + CapsuleLook.RIBBON_FRAME_MS) {
                    scheduleFrame(context, item, frames, index + 1, endAt, totalMs, HALO_IDLE_TICK_MS)
                }
                return@Runnable
            }
            val safeIdx = index.coerceIn(0, frames.lastIndex)
            val line = frames[safeIdx]
            notifyCapsule(context, item, s, leftMs, countAsNewPost = false, line = line, frameIndex = safeIdx, haloFraction = frac)
            val stepMs = CapsuleLook.chipFrameMs(line, safeIdx, frames.size)
            when {
                safeIdx + 1 < frames.size ->
                    scheduleFrame(context, item, frames, safeIdx + 1, endAt, totalMs, stepMs)
                // Battery saver: the words run through once and then stand still.
                isPowerSaving(context) -> Unit
                item.stamp == CapsuleLook.Stamp.VOICE && leftMs >= 2 * CapsuleLook.RIBBON_FRAME_MS -> {
                    val waveStart = frames.indexOfFirst { it.startsWith("ılılı ") }.coerceAtLeast(0)
                    scheduleFrame(context, item, frames, waveStart, endAt, totalMs, stepMs)
                }
                leftMs >= 2 * LIVE_FRAME_STEP_MS ->
                    scheduleFrame(context, item, frames, 0, endAt, totalMs, stepMs)
                s.capsuleRich && leftMs >= HALO_IDLE_TICK_MS ->
                    scheduleFrame(context, item, frames.takeLast(1), safeIdx + 1, endAt, totalMs, HALO_IDLE_TICK_MS)
            }
        }
        frameRunnable = task
        main.postDelayed(task, delayMs)
    }

    private fun scheduleShortExpiry(context: Context, key: String, delayMs: Long) {
        shortExpireRunnable?.let { main.removeCallbacks(it) }
        val expireTask = Runnable {
            shortExpireRunnable = null
            if (currentShort?.key == key) {
                lastHash.remove(key)
                currentShort = null
                restoreNextOrClear(context)
            }
        }
        shortExpireRunnable = expireTask
        main.postDelayed(expireTask, delayMs)
    }

    private fun cancelShortTimers() {
        shortExpireRunnable?.let { main.removeCallbacks(it) }
        shortExpireRunnable = null
        frameRunnable?.let { main.removeCallbacks(it) }
        frameRunnable = null
        pendingShortRunnable?.let { main.removeCallbacks(it) }
        pendingShortRunnable = null
    }

    private fun cancelPendingOngoing() {
        pendingOngoingRunnable?.let { main.removeCallbacks(it) }
        pendingOngoingRunnable = null
    }

    /** Calls first, then directions, timers and downloads; the newest wins within one kind. */
    private fun topOngoing(s: SettingsData = AppSettings.state.value): Item? =
        if (!s.capsuleOngoingEnabled) {
            null
        } else {
            ongoingByKey.values.reversed().maxByOrNull {
                when (it.style) {
                    CapsuleLook.Style.CALL -> 4
                    CapsuleLook.Style.NAVIGATION -> 3
                    CapsuleLook.Style.TIMER -> 2
                    else -> if (it.key == WEATHER_KEY) 0 else 1
                }
            }
        }

    private fun isScreenUsable(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isInteractive &&
            !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun isPowerSaving(context: Context): Boolean = context.getSystemService(PowerManager::class.java).isPowerSaveMode

    private fun skip(why: String) = DebugLog.log("Skip", why)

    private fun restoreNextOrClear(context: Context) {
        cancelPendingOngoing()
        val s = AppSettings.state.value
        val nextOngoing = if (s.capsuleEnabled) topOngoing(s) else null
        if (nextOngoing != null) {
            notifyCapsule(
                context = context,
                item = nextOngoing,
                s = s,
                holdMs = null,
                countAsNewPost = false,
            )
        } else {
            if (displayedKey != null) DebugLog.log("Capsule", "${Diag.id(displayedKey.orEmpty())} cleared")
            displayedKey = null
            context.getSystemService(NotificationManager::class.java).cancel(CAPSULE_NOTIFICATION_ID)
        }
    }

    private fun notifyCapsule(
        context: Context,
        item: Item,
        s: SettingsData,
        holdMs: Long?,
        countAsNewPost: Boolean = true,
        line: String? = null,
        frameIndex: Int = 0,
        haloFraction: Float = 1f,
    ): Boolean {
        if (!PermissionChecker.canPostNotifications(context)) {
            _status.value = stamp(context.getString(R.string.capsule_diag_no_post))
            return false
        }
        val nm = context.getSystemService(NotificationManager::class.java)
        ensureChannel(context, nm)
        val nowMs = System.currentTimeMillis()
        val eta = item.etaAtMs.takeIf { it > nowMs }
        val useChrono = eta == null && item.hasChronometer && item.whenMs > 0L
        val effectiveWhen = eta ?: if (useChrono) item.whenMs else nowMs
        val mode = s.capsuleMode
        val dynamicChipIcon = if (s.capsuleRich) item.chipIconAt(frameIndex, haloFraction) else item.appLogo
        val hasProgressBar = item.progressMax > 0 || item.indeterminate
        val isDelivery = item.stamp == CapsuleLook.Stamp.DELIVERY

        fun buildCandidate(useCustomSmallIcon: Boolean, useProgressStyle: Boolean): Notification {
            val builder = Notification.Builder(context, CHANNEL_ID)
                .setContentTitle(item.title)
                .setContentText(item.text)
                .setSubText(item.app)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setLocalOnly(true)
                .setShowWhen(eta != null || useChrono)
                .setWhen(effectiveWhen)
                .setCategory(Notification.CATEGORY_STATUS)
                // Only the capsule, never our own banner: a child of a group whose summary does the
                // alerting is kept out of heads-up whatever importance the phone gives the channel.
                .setGroup(GROUP_KEY)
                .setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
                .setContentIntent(tapIntent(context, item))
            // Compact row in the shade (user, 1.0.1): no large picture, no long text.
            if (s.capsuleRich) builder.setColor(item.accent)
            // On MagicOS / Android 17 Live Updates, smallIcon IS the left-side picture of the native capsule:
            // smart context stamp, pulsing voice ring, countdown halo logo, or live-event progress ring.
            val mono = item.monoIcon.takeIf { !HonorCapsule.available() && !s.capsuleRich }
            if (mono != null) {
                builder.setSmallIcon(Icon.createWithBitmap(mono))
            } else if (useCustomSmallIcon) {
                builder.setSmallIcon(Icon.createWithBitmap(dynamicChipIcon))
            } else {
                builder.setSmallIcon(R.drawable.ic_stat_island)
            }
            if (useChrono) {
                builder.setUsesChronometer(true)
                builder.setChronometerCountDown(item.countDown)
            }
            if (hasProgressBar) {
                val tracker = if (useProgressStyle && isDelivery && !item.indeterminate) {
                    CapsuleArt.progressTrackerBitmap(item.accent)
                } else {
                    null
                }
                val styled = useProgressStyle && s.capsuleRich && LiveUpdate.applyProgressStyle(
                    builder = builder,
                    progress = item.progress,
                    max = item.progressMax,
                    indeterminate = item.indeterminate,
                    accent = item.accent,
                    isDelivery = isDelivery,
                    trackerBitmap = tracker,
                )
                if (!styled) {
                    builder.setProgress(item.progressMax, item.progress, item.indeterminate)
                }
            }
            item.actions.forEach(builder::addAction)
            if (holdMs != null) {
                builder.setTimeoutAfter(holdMs + TIMEOUT_MARGIN_MS)
            } else if (item.endAtMs > nowMs) {
                // Cleans up even if MagicOS has frozen this app by the time the item ends.
                builder.setTimeoutAfter(item.endAtMs - nowMs)
            }
            // No short text: with a future `when` the system writes "4 phút" itself and counts down.
            val chip = if (eta != null) {
                null
            } else if (item.pinnedChip != null) {
                item.pinnedChip
            } else if (!line.isNullOrBlank()) {
                line
            } else {
                CapsulePolicy.chipText(
                    title = item.title,
                    progress = item.progress,
                    progressMax = item.progressMax,
                )
            }
            if (mode != MODE_HONOR) LiveUpdate.request(builder, chip)
            return builder.build()
        }

        var notification = buildCandidate(useCustomSmallIcon = true, useProgressStyle = hasProgressBar)
        if (mode != MODE_HONOR && LiveUpdate.supported() &&
            LiveUpdate.hasPromotableCharacteristics(notification) == false
        ) {
            if (hasProgressBar) {
                notification = buildCandidate(useCustomSmallIcon = true, useProgressStyle = false)
            }
            if (LiveUpdate.hasPromotableCharacteristics(notification) == false) {
                notification = buildCandidate(useCustomSmallIcon = false, useProgressStyle = false)
            }
        }

        val mainLine = line ?: CapsulePolicy.capsuleLine(
            app = item.app,
            title = item.title,
            text = item.text,
            progress = item.progress,
            progressMax = item.progressMax,
        )
        val rich = if (s.capsuleRich) {
            HonorCapsule.Rich(
                experimental = s.capsuleExperimental,
                background = CapsuleLook.tintedBlack(item.accent),
                clock = if (s.capsuleExperimental && useChrono) HonorCapsule.Clock(item.whenMs, item.countDown) else null,
            )
        } else {
            null
        }
        val honor = if (mode != MODE_LIVE) {
            HonorCapsule.attach(
                notification,
                appName = item.app.ifEmpty { item.title },
                mainText = if (rich?.clock != null) item.title else mainLine,
                subText = item.app,
                icon = dynamicChipIcon,
                color = if (s.capsuleRich) item.accent else BRAND_COLOR,
                holdMs = holdMs,
                rich = rich,
            )
        } else {
            null
        }

        try {
            // Always update in place: cancel + notify on the same ID can make SystemUI lose the new post.
            nm.notify(CAPSULE_NOTIFICATION_ID, notification)
        } catch (e: RuntimeException) {
            DebugLog.log("Capsule", "notify failed: ${e.javaClass.simpleName}")
            _status.value = stamp(context.getString(R.string.capsule_diag_notify_failed, e.javaClass.simpleName))
            return false
        }
        displayedKey = item.key
        lastNotifyAt = SystemClock.uptimeMillis()
        if (countAsNewPost && item.key != TEST_KEY) _postedCount.value += 1
        DebugLog.log("Capsule", "${Diag.id(item.key)} posted kind=${item.kind} style=${item.style} mode=$mode honor=${honorTag(honor)} " +
            "sinceRecv=${System.currentTimeMillis() - item.postedAtMs}ms first=$countAsNewPost subtitle=${line != null} " +
            "hold=$holdMs mayBanner=${item.couldPopBanner} ${Diag.screen(context)}")
        if (countAsNewPost) main.postDelayed({ _status.value = describe(context, nm, CAPSULE_NOTIFICATION_ID, mode, honor) }, CHECK_DELAY_MS)
        return true
    }

    private fun drawArt(
        style: CapsuleLook.Style,
        logo: Bitmap,
        picture: Bitmap?,
        accent: Int,
        progress: Int,
        max: Int,
        indeterminate: Boolean,
    ): Bitmap = when (style) {
        CapsuleLook.Style.PROGRESS ->
            CapsuleArt.progressRing(logo, if (indeterminate || max <= 0) -1f else progress.toFloat() / max, accent)
        CapsuleLook.Style.NAVIGATION -> picture ?: logo
        CapsuleLook.Style.MESSAGE, CapsuleLook.Style.CALL ->
            if (picture != null) CapsuleArt.avatarWithBadge(picture, logo) else logo
        else -> logo
    }

    /** Picture of the latest sender in a MessagingStyle conversation or of the caller. */
    private fun senderPicture(context: Context, extras: Bundle): Bitmap? = try {
        val latest = parcelableArray(extras, Notification.EXTRA_MESSAGES)?.lastOrNull() as? Bundle
        val person = latest?.let { BundleCompat.getParcelable(it, "sender_person", Person::class.java) }
            ?: BundleCompat.getParcelable(extras, "android.callPerson", Person::class.java)
        iconToBitmap(context, person?.icon)
    } catch (_: RuntimeException) {
        null
    }

    private fun hasActiveNonSummaryChild(summarySbn: StatusBarNotification): Boolean {
        val groupKey = summarySbn.groupKey ?: return false
        val list = NotifListener.activeNotificationsSnapshot() ?: return false
        return list.any { other ->
            other.key != summarySbn.key &&
                other.packageName == summarySbn.packageName &&
                other.groupKey == groupKey &&
                (other.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0
        }
    }

    /**
     * Extracts `(title, body, messageCount)` across MessagingStyle (`EXTRA_MESSAGES`,
     * `EXTRA_HISTORIC_MESSAGES`, media attachments), BigTextStyle, InboxStyle, publicVersion,
     * `tickerText`, and custom `RemoteViews` (`headsUpContentView`, `bigContentView`, `contentView`).
     */
    private fun extractNotificationText(
        context: Context,
        pkg: String,
        n: Notification,
        extras: Bundle,
    ): ExtractedText {
        var msgSender = ""
        var msgBody = ""
        val messages = parcelableArray(extras, Notification.EXTRA_MESSAGES)
            ?: parcelableArray(extras, Notification.EXTRA_HISTORIC_MESSAGES)
        val latest = messages?.lastOrNull() as? Bundle
        if (latest != null) {
            msgBody = text(latest, "text")
            if (msgBody.isEmpty()) {
                val mime = latest.getString("type").orEmpty().lowercase()
                msgBody = when {
                    mime.startsWith("image/") -> context.getString(R.string.capsule_attachment_image)
                    mime.startsWith("audio/") -> context.getString(R.string.capsule_attachment_audio)
                    mime.startsWith("video/") -> context.getString(R.string.capsule_attachment_video)
                    else -> ""
                }
            }
            msgSender = text(latest, "sender")
            if (msgSender.isEmpty()) {
                val person = try {
                    BundleCompat.getParcelable(latest, "sender_person", Person::class.java)
                } catch (_: RuntimeException) {
                    null
                }
                msgSender = person?.name?.toString().orEmpty().trim()
            }
        }

        val convTitle = text(extras, Notification.EXTRA_CONVERSATION_TITLE)
        var rawTitle = when {
            convTitle.isNotEmpty() && msgSender.isNotEmpty() && convTitle != msgSender -> "$convTitle · $msgSender"
            msgSender.isNotEmpty() -> msgSender
            else -> text(extras, Notification.EXTRA_TITLE).ifEmpty { text(extras, Notification.EXTRA_TITLE_BIG) }
        }

        val inboxLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        val inboxLast = inboxLines?.lastOrNull()?.toString().orEmpty().trim()
        var rawBody = msgBody
            .ifEmpty { text(extras, Notification.EXTRA_BIG_TEXT) }
            .ifEmpty { inboxLast }
            .ifEmpty { text(extras, Notification.EXTRA_TEXT) }
            .ifEmpty { text(extras, Notification.EXTRA_SUB_TEXT) }
            .ifEmpty { text(extras, Notification.EXTRA_SUMMARY_TEXT) }
            .ifEmpty { text(extras, Notification.EXTRA_INFO_TEXT) }
            .ifEmpty { n.tickerText?.toString().orEmpty().trim() }

        if (rawTitle.isEmpty() && rawBody.isEmpty()) {
            val pub = n.publicVersion?.extras
            if (pub != null) {
                rawTitle = text(pub, Notification.EXTRA_TITLE)
                rawBody = text(pub, Notification.EXTRA_TEXT).ifEmpty { text(pub, Notification.EXTRA_SUB_TEXT) }
            }
        }

        if (rawTitle.isEmpty() && rawBody.isEmpty()) {
            val remoteLines = extractRemoteViewsText(context, pkg, n)
            if (remoteLines.isNotEmpty()) {
                rawTitle = remoteLines.first()
                rawBody = remoteLines.drop(1).joinToString(" · ")
            }
        }

        val count = maxOf(messages?.size ?: 0, inboxLines?.size ?: 0)
        return ExtractedText(rawTitle, rawBody, count, isPerson = msgSender.isNotEmpty())
    }

    @Suppress("DEPRECATION")
    private fun extractRemoteViewsText(context: Context, pkg: String, n: Notification): List<String> {
        val views: List<RemoteViews> = listOfNotNull(n.headsUpContentView, n.bigContentView, n.contentView)
        if (views.isEmpty()) return emptyList()
        val pkgCtx = try {
            context.createPackageContext(pkg, 0)
        } catch (_: Exception) {
            context
        }
        val parent = FrameLayout(context)
        for (rv in views) {
            val collected = ArrayList<String>()
            try {
                val root = rv.apply(pkgCtx, parent)
                collectTextViews(root, collected)
            } catch (_: Throwable) {
                // Ignore custom view inflation errors across OEM resource tables.
            }
            if (collected.isNotEmpty()) return collected.distinct()
        }
        return emptyList()
    }

    private fun collectTextViews(view: View?, out: MutableList<String>) {
        if (view == null || view.visibility == View.GONE || out.size >= 4) return
        if (view is TextView) {
            val t = view.text?.toString().orEmpty().trim()
            if (t.isNotEmpty()) out.add(t)
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectTextViews(view.getChildAt(i), out)
                if (out.size >= 4) return
            }
        }
    }

    private fun parcelableArray(extras: Bundle, key: String): Array<Parcelable>? = try {
        BundleCompat.getParcelableArray(extras, key, Parcelable::class.java)
    } catch (_: RuntimeException) {
        null
    }

    private fun describe(
        context: Context,
        nm: NotificationManager,
        id: Int,
        mode: Int,
        honor: HonorCapsule.Result?,
    ): String {
        val parts = ArrayList<String>()
        parts += when (honor) {
            null -> context.getString(R.string.capsule_diag_honor_off)
            HonorCapsule.Result.Attached -> context.getString(R.string.capsule_diag_honor_ok)
            HonorCapsule.Result.NotAvailable -> context.getString(R.string.capsule_diag_honor_missing)
            is HonorCapsule.Result.Failed -> context.getString(R.string.capsule_diag_honor_failed, honor.reason)
        }
        if (mode != MODE_HONOR) {
            val active = try {
                nm.activeNotifications.firstOrNull { it.id == id }
            } catch (_: RuntimeException) {
                null
            }
            val promoted = active?.let { LiveUpdate.isPromoted(it.notification) }
            parts += when {
                !LiveUpdate.supported() -> context.getString(R.string.capsule_diag_live_old)
                LiveUpdate.canPost(context) == false -> context.getString(R.string.capsule_diag_live_blocked)
                promoted == true -> context.getString(R.string.capsule_diag_live_ok)
                promoted == false -> context.getString(R.string.capsule_diag_live_no)
                active == null -> context.getString(R.string.capsule_diag_gone)
                else -> context.getString(R.string.capsule_diag_live_unknown)
            }
        }
        return stamp(parts.joinToString("\n"))
    }

    private fun ensureChannel(context: Context, nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.capsule_channel),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
        OLD_CHANNELS.forEach(nm::deleteNotificationChannel)
    }

    /** Opens the notification's source app directly when the capsule is tapped. */
    private fun tapIntent(context: Context, item: Item): PendingIntent = PendingIntent.getActivity(
        context,
        CAPSULE_NOTIFICATION_ID,
        openAppIntent(context, item.pkg, item.contentIntent),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun openAppIntent(context: Context, pkg: String, contentIntent: PendingIntent?): Intent =
        Intent(context, CapsuleOpenActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(CapsuleOpenActivity.EXTRA_PACKAGE, pkg)
            .putExtra(CapsuleOpenActivity.EXTRA_INTENT, contentIntent)

    private fun text(extras: Bundle, key: String): String =
        extras.getCharSequence(key)?.toString().orEmpty().trim()

    private fun honorTag(r: HonorCapsule.Result?): String = when (r) {
        null -> "off"
        HonorCapsule.Result.Attached -> "attached"
        HonorCapsule.Result.NotAvailable -> "missing"
        is HonorCapsule.Result.Failed -> "failed:${r.reason}"
    }

    private fun stamp(text: String): String =
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()) + "\n" + text

    private fun resolveVerifiedAppInfo(
        context: Context,
        pkg: String,
        n: Notification?,
        user: UserHandle?,
    ): ApplicationInfo? {
        val pm = context.packageManager
        try {
            return pm.getApplicationInfo(pkg, 0)
        } catch (_: Exception) {
        }
        if (user != null) {
            try {
                val la = context.getSystemService(LauncherApps::class.java)
                val info = la?.getApplicationInfo(pkg, 0, user)
                if (info != null && CapsulePolicy.isMatchingAppInfo(pkg, info.packageName)) return info
            } catch (_: Exception) {
            }
        }
        return NotifListener.extractAppInfo(n, pkg) ?: NotifListener.cachedAppInfo(pkg)?.takeIf {
            CapsulePolicy.isMatchingAppInfo(pkg, it.packageName)
        }
    }

    fun resolveAppLabel(
        context: Context,
        pkg: String,
        n: Notification? = null,
        user: UserHandle? = null,
    ): String {
        val cacheKey = "$pkg|${user?.hashCode() ?: 0}|${context.resources.configuration.locales[0]}"
        labelCache.get(cacheKey)?.let { return it }
        val pm = context.packageManager
        val info = resolveVerifiedAppInfo(context, pkg, n, user)
        if (info != null) {
            try {
                val label = info.loadLabel(pm).toString().trim()
                if (label.isNotEmpty()) {
                    labelCache.put(cacheKey, label)
                    return label
                }
            } catch (_: Exception) {
            }
        }
        return ""
    }

    /**
     * Resolves the source app's full-color launcher logo as a crisp, full-bleed 192x192 ARGB_8888
     * Bitmap (transparent outer padding stripped so the logo fills the island slot cleanly).
     */
    fun resolveAppLogo(
        context: Context,
        pkg: String,
        n: Notification? = null,
        user: UserHandle? = null,
    ): Bitmap = resolveAppLogoAndAccent(context, pkg, n, user).first

    fun resolveAppLogoAndAccent(
        context: Context,
        pkg: String,
        n: Notification? = null,
        user: UserHandle? = null,
    ): Pair<Bitmap, Int> {
        val cacheKey = "$pkg|${user?.hashCode() ?: 0}"
        logoCache.get(cacheKey)?.let { cached ->
            if (!cached.first.isRecycled) return cached
        }
        val pm = context.packageManager
        val verified = resolveVerifiedAppInfo(context, pkg, n, user)
        var cacheable = true
        val bmp = drawableToLogoBitmap(pm, safePkgIcon(pm, pkg), user)
            ?: drawableToLogoBitmap(pm, verified?.let { safeLoadIcon(pm, it) }, user)
            ?: run {
                cacheable = false
                iconToBitmap(context, n?.getLargeIcon())?.let(::trimAndRoundLogo)
                    ?: iconToBitmap(context, n?.smallIcon)?.let(::trimContentMargin)
                    ?: drawableToLogoBitmap(pm, safePkgIcon(pm, context.packageName), null)
                    ?: Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
            }
        val pair = bmp to CapsuleArt.accent(bmp, BRAND_COLOR)
        if (cacheable) logoCache.put(cacheKey, pair)
        return pair
    }

    private fun safeLoadIcon(pm: android.content.pm.PackageManager, info: android.content.pm.ApplicationInfo): Drawable? =
        try {
            info.loadIcon(pm)
        } catch (_: Exception) {
            null
        }

    private fun safePkgIcon(pm: android.content.pm.PackageManager, pkg: String): Drawable? = try {
        pm.getApplicationIcon(pkg)
    } catch (_: Exception) {
        null
    }

    private fun drawableToLogoBitmap(
        pm: android.content.pm.PackageManager,
        raw: Drawable?,
        user: UserHandle?,
    ): Bitmap? {
        if (raw == null) return null
        return try {
            // Only a cloned / work app needs the system badge. Every real notification carries a user,
            // so testing for null here kept the enlarged path from ever running.
            val otherUser = user?.takeIf { it != Process.myUserHandle() }
            if (raw is AdaptiveIconDrawable && otherUser == null) return enlargedAdaptiveLogo(raw)
            val badged = if (otherUser != null) {
                try {
                    pm.getUserBadgedIcon(raw, otherUser)
                } catch (_: Exception) {
                    raw
                }
            } else {
                raw
            }
            val bmp = badged.toBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
            trimAndRoundLogo(bmp)
        } catch (_: Exception) {
            null
        }
    }

    private fun trimAndRoundLogo(src: Bitmap): Bitmap = roundIfOpaqueSquare(trimContentMargin(src))

    /** Strips transparent AND near-black outer frames so the visible emblem fills [ICON_PX] edge-to-edge. */
    private fun trimContentMargin(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        if (w < 16 || h < 16) return src
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val bounds = CapsuleLook.contentBounds(px, w, h, minAlpha = 24) ?: return src
        val bw = bounds[2] - bounds[0]
        val bh = bounds[3] - bounds[1]
        val span = maxOf(bw, bh)
        if (span <= 0 || span >= (minOf(w, h) * 96) / 100) return src
        // Cap zoom at 1.68x so thin marks are enlarged cleanly without pixelation.
        val targetSpan = maxOf(span.toFloat(), minOf(w, h) / 1.68f)
        val cx = (bounds[0] + bounds[2]) * 0.5f
        val cy = (bounds[1] + bounds[3]) * 0.5f
        val half = targetSpan * 0.5f
        val srcRect = RectF(cx - half, cy - half, cx + half, cy + half)
        val pad = 1.5f
        val dstRect = RectF(pad, pad, ICON_PX - pad, ICON_PX - pad)
        val out = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val matrix = android.graphics.Matrix().apply {
            setRectToRect(srcRect, dstRect, android.graphics.Matrix.ScaleToFit.CENTER)
        }
        canvas.drawBitmap(src, matrix, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /** Fills the whole square slot with the logo's background and zooms its symbol to 90% of it. */
    private fun enlargedAdaptiveLogo(raw: AdaptiveIconDrawable): Bitmap {
        // Adaptive layers are 108dp for a 72dp window: 25% hangs over on every side.
        val bleed = ICON_PX / 4
        fun layer(d: Drawable?): Bitmap = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888).also { bmp ->
            d?.setBounds(-bleed, -bleed, ICON_PX + bleed, ICON_PX + bleed)
            d?.draw(Canvas(bmp))
        }
        val out = layer(raw.background)
        val symbol = layer(raw.foreground)
        val px = IntArray(ICON_PX * ICON_PX)
        symbol.getPixels(px, 0, ICON_PX, 0, 0, ICON_PX, ICON_PX)
        val zoom = CapsuleLook.opaqueBounds(px, ICON_PX, ICON_PX, minAlpha = 96)
            ?.let { CapsuleLook.symbolZoom(it, ICON_PX) } ?: 1f
        // Redrawn from the drawable, not scaled as a bitmap, so vector symbols stay sharp.
        val canvas = Canvas(out)
        canvas.scale(zoom, zoom, ICON_PX / 2f, ICON_PX / 2f)
        raw.foreground?.draw(canvas)
        return roundIfOpaqueSquare(trimContentMargin(out))
    }

    private fun iconToBitmap(context: Context, icon: Icon?): Bitmap? = try {
        icon?.loadDrawable(context)?.toBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
    } catch (_: Exception) {
        null
    }

    /** Rounds sharp opaque corners (22% squircle) while leaving shaped adaptive icons untouched. */
    private fun roundIfOpaqueSquare(src: Bitmap): Bitmap {
        if (src.width < 8 || src.height < 8) return src
        val cornerAlpha = (src.getPixel(1, 1) ushr 24) and 0xFF
        if (cornerAlpha < 200) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        val r = src.width * 0.22f
        canvas.drawRoundRect(RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()), r, r, paint)
        return out
    }

    fun scaleBitmapSafe(src: Bitmap?, targetPx: Int = ICON_PX): Bitmap? {
        if (src == null || src.isRecycled || src.width <= 0 || src.height <= 0) return null
        return try {
            val argb = if (src.config == Bitmap.Config.ARGB_8888) src else src.copy(Bitmap.Config.ARGB_8888, false)
            // Cuts the middle out, so a wide video picture is not squeezed.
            if (argb == null) null else ThumbnailUtils.extractThumbnail(argb, targetPx, targetPx)
        } catch (_: Exception) {
            null
        }
    }

    private inline fun runOnMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            main.post { block() }
        }
    }

    private val redactedText: String? by lazy {
        try {
            val res = android.content.res.Resources.getSystem()
            val id = res.getIdentifier("redacted_notification_message", "string", "android")
            if (id != 0) res.getString(id) else null
        } catch (_: Exception) {
            null
        }
    }
}
