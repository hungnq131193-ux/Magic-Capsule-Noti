package com.horigin.app.capsule

import android.app.Notification
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcelable
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserHandle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.core.graphics.drawable.toBitmap
import androidx.core.os.BundleCompat
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.Diag
import com.horigin.app.core.PermissionChecker
import com.horigin.app.core.SettingsData
import com.horigin.app.sources.NotifListener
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
 * Re-posts notifications of allowed apps into a single active ongoing notification slot of H Origin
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

    private const val CHANNEL_ID = "capsule_mirror"
    private const val GROUP_KEY = "horigin.capsule.primary"
    private const val CAPSULE_NOTIFICATION_ID = 0x484F5247
    private const val TEST_KEY = "horigin:capsule_test"
    private const val TEST_HOLD_MS = 15_000L
    private const val CHECK_DELAY_MS = 800L
    private const val SHORT_DEDUP_WINDOW_MS = 1_200L
    private const val GROUP_CHILD_WINDOW_MS = 1_500L
    private const val FRESH_POST_WINDOW_MS = 5_000L
    private const val BANNER_REFRESH_DELAY_MS = 4_200L
    const val ICON_PX = 96
    private const val SUMMARY_KEY = "horigin:missed"
    private const val MEDIA_KEY = "horigin:media"

    /** Messages that arrive while the screen is off or locked wait this long at most. */
    private const val UNSEEN_TTL_MS = 10 * 60_000L

    /** Extra life of the system timeout, which only cleans up if this process dies. */
    private const val TIMEOUT_MARGIN_MS = 2_000L
    private const val ONGOING_GAP_MS = 1_000L
    private const val READ_ENOUGH_MS = 4_000L
    private const val MAX_ACTIONS = 2
    private const val EXTRA_ANSWER_INTENT = "android.answerIntent"
    private const val EXTRA_DECLINE_INTENT = "android.declineIntent"
    private const val EXTRA_HANG_UP_INTENT = "android.hangUpIntent"
    private const val BRAND_COLOR = 0xFF1F6FEB.toInt()
    private const val EXTRA_CALL_TYPE = "android.callType"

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
        val style: CapsuleLook.Style = CapsuleLook.Style.MESSAGE,
        val accent: Int = BRAND_COLOR,
        /** Picture drawn for the new look: avatar with badge, progress ring or turn arrow. */
        val art: Bitmap = appLogo,
        val monoIcon: Bitmap? = null,
        val actions: List<Notification.Action> = emptyList(),
        val textHidden: Boolean = false,
        val postedAtMs: Long = System.currentTimeMillis(),
    )

    private data class ExtractedText(
        val title: String,
        val body: String,
        val messageCount: Int,
    )

    private val main = Handler(Looper.getMainLooper())

    /** Content fingerprint per source key so unchanged updates do not re-flash the capsule. */
    private val lastHash = HashMap<String, StampHash>()

    /** Timestamp of the latest non-summary child notification per `pkg|groupKey`. */
    private val recentGroupChildAt = HashMap<String, Long>()

    /** Active ongoing live activities (calls, timers, navigation, downloads) in arrival order. */
    private val ongoingByKey = LinkedHashMap<String, Item>()

    /** Currently flashing short notification (preempts ongoing & media until its hold timer ends). */
    private var currentShort: Item? = null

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

        // Media playback notifications route to MediaCapsuleTracker so they use a real MediaSession player.
        if (extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
            n.category == Notification.CATEGORY_TRANSPORT
        ) {
            MediaCapsuleTracker.onMediaNotification(context, sbn)
            return@runOnMain
        }

        if (!CapsulePolicy.isAppAllowed(
                pkg = sbn.packageName,
                selfPkg = context.packageName,
                allApps = s.capsuleAllApps,
                selectedApps = s.capsuleApps,
                blockedApps = s.capsuleBlockedApps,
            )
        ) {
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
            skip("kind rejected ongoing=${sbn.isOngoing} importance=$importance category=${n.category}")
            return@runOnMain
        }
        if (kind == CapsulePolicy.Kind.ONGOING && sbn.key in dismissedOngoing) {
            skip("dismissed by user")
            return@runOnMain
        }

        val extracted = extractNotificationText(context, sbn.packageName, n, extras)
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
            recentGroupChildAt[groupId] = now
        }

        val app = resolveAppLabel(context, sbn.packageName, n)
        val hide = (s.capsuleHideText && kind == CapsulePolicy.Kind.SHORT) ||
            CapsulePolicy.isSensitivePlaceholder(extracted.title, redactedText) ||
            CapsulePolicy.isSensitivePlaceholder(extracted.body, redactedText)
        val (resolvedTitle, resolvedBody) = if (hide) {
            context.getString(R.string.capsule_hidden_title) to context.getString(R.string.capsule_hidden_text)
        } else {
            CapsulePolicy.resolveTextFields(
                app = app,
                title = extracted.title,
                body = extracted.body,
                fallbackNewNotif = context.getString(R.string.capsule_hidden_title),
            )
        }

        val appLogo = resolveAppLogo(context, sbn.packageName, n, sbn.user)
        val sourceLarge = iconToBitmap(context, n.getLargeIcon()) ?: senderPicture(context, extras)
        val largeIcon = if (hide) appLogo else sourceLarge?.let(::roundIfOpaqueSquare) ?: appLogo
        val style = CapsuleLook.styleFor(
            isShort = kind == CapsulePolicy.Kind.SHORT,
            category = n.category,
            hasProgress = hasProgress,
            hasChronometer = hasChronometer,
            callType = callType,
        )
        val accent = CapsuleArt.accent(appLogo, BRAND_COLOR)
        val progress = extras.getInt(Notification.EXTRA_PROGRESS, 0).coerceIn(0, maxOf(max, 0))
        val item = Item(
            key = sbn.key,
            pkg = sbn.packageName,
            app = app.ifEmpty { resolvedTitle },
            title = resolvedTitle,
            text = resolvedBody,
            appLogo = appLogo,
            largeIcon = largeIcon,
            contentIntent = n.contentIntent,
            kind = kind,
            progress = progress,
            progressMax = maxOf(max, 0),
            indeterminate = indeterminate,
            hasChronometer = hasChronometer,
            countDown = countDown,
            whenMs = n.`when`,
            couldPopBanner = kind == CapsulePolicy.Kind.SHORT &&
                CapsulePolicy.shouldSchedulePostBannerRefresh(importance, hasFullScreenIntent),
            style = style,
            accent = accent,
            art = drawArt(style, appLogo, sourceLarge.takeIf { !hide }, accent, progress, max, indeterminate),
            monoIcon = iconToBitmap(context, n.smallIcon),
            actions = if (hide) emptyList() else passThroughActions(context, n, style),
            textHidden = hide,
        )

        val hash = listOf(
            item.title,
            item.text,
            extracted.messageCount,
            item.progress,
            item.progressMax,
            item.indeterminate,
            item.hasChronometer,
            // A call that goes from ringing to active may change nothing but its buttons.
            callType,
            item.actions.map { it.title.toString() },
            if (kind == CapsulePolicy.Kind.ONGOING) item.whenMs else 0L,
        ).hashCode()
        // The same notification is back, so the removal it was waiting for is void.
        pendingRemovals.remove(sbn.key)?.let { main.removeCallbacks(it) }
        val prev = lastHash[sbn.key]
        if (prev != null && prev.hash == hash) {
            if (kind == CapsulePolicy.Kind.ONGOING || (now - prev.atMs) < SHORT_DEDUP_WINDOW_MS) {
                skip("unchanged")
                return@runOnMain
            }
        }
        lastHash[sbn.key] = StampHash(hash, now)
        presentItem(context, item, s)
    }

    /**
     * Music from an app whose own media card MagicOS keeps off the capsule (0.8.5-log1 on HONOR:
     * vn.io.nhacquan). It is the least important live item, so messages, calls and timers go first.
     */
    fun showMedia(
        context: Context,
        pkg: String,
        app: String,
        title: String,
        text: String,
        logo: Bitmap,
        cover: Bitmap?,
        contentIntent: PendingIntent?,
        actions: List<Notification.Action>,
    ) = runOnMain {
        val s = AppSettings.state.value
        if (!s.capsuleEnabled || MEDIA_KEY in dismissedOngoing) return@runOnMain
        val accent = CapsuleArt.accent(logo, BRAND_COLOR)
        val item = Item(
            key = MEDIA_KEY,
            pkg = pkg,
            app = app,
            title = title,
            text = text,
            appLogo = logo,
            largeIcon = cover ?: logo,
            contentIntent = contentIntent,
            kind = CapsulePolicy.Kind.ONGOING,
            progress = 0,
            progressMax = 0,
            indeterminate = false,
            hasChronometer = false,
            countDown = false,
            whenMs = 0L,
            couldPopBanner = false,
            style = CapsuleLook.Style.PLAIN,
            accent = accent,
            art = cover?.let { CapsuleArt.avatarWithBadge(it, logo) } ?: logo,
            actions = actions,
        )
        presentItem(context, item, s)
    }

    /** Playback stopped: the music capsule goes, and a swipe-away no longer blocks the next song. */
    fun hideMedia(context: Context) = runOnMain {
        if (MEDIA_KEY in ongoingByKey || MEDIA_KEY in dismissedOngoing || displayedKey == MEDIA_KEY) {
            finishRemoval(context, MEDIA_KEY)
        }
    }

    /** True while a short alert or ongoing live activity currently owns the Magic Capsule slot. */
    fun hasActiveForegroundCapsule(): Boolean = currentShort != null || ongoingByKey.isNotEmpty()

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
            if ((sbn.isOngoing && s.capsuleOngoingEnabled) || (isMedia && s.capsuleMusicEnabled) ||
                (missedSinceMs != null && CapsulePolicy.shouldReplayShort(now, sbn.postTime, missedSinceMs))
            ) {
                onPosted(context, sbn, rankingMap)
            }
        }
    }

    fun onRemoved(context: Context, sbn: StatusBarNotification, reason: Int) = runOnMain {
        if (sbn.packageName == context.packageName) {
            DebugLog.log("Gone", "own id=${sbn.id} reason=$reason showing=${displayedKey?.let(Diag::id)}")
            // REASON_CLICK / REASON_CANCEL / REASON_CANCEL_ALL: the user is done with this capsule.
            if (sbn.id == CAPSULE_NOTIFICATION_ID && reason in 1..3) dismissShown(context)
            return@runOnMain
        }
        val n = sbn.notification
        if (n != null && (n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
                n.category == Notification.CATEGORY_TRANSPORT)
        ) {
            MediaCapsuleTracker.refresh(context)
        }
        val key = sbn.key
        val isShort = currentShort?.key == key || key in missed
        if (!isShort && key !in ongoingByKey && key !in dismissedOngoing && displayedKey != key) {
            lastHash.remove(key)
            return@runOnMain
        }
        val shownMs = if (currentShort?.key == key) SystemClock.uptimeMillis() - shortShownAt else Long.MAX_VALUE / 2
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

    private fun finishRemoval(context: Context, key: String) {
        lastHash.remove(key)
        missed.remove(key)
        dismissedOngoing.remove(key)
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
        }
        restoreNextOrClear(context)
    }

    /** A message capsule was tapped and its app is opening. */
    fun onOpened(context: Context) = runOnMain {
        if (currentShort != null) dismissShown(context)
    }

    /** Screen went off: keep an unread message for later instead of letting its time run out. */
    fun onScreenOff(context: Context) = runOnMain {
        val item = currentShort ?: return@runOnMain
        if (item.key == TEST_KEY) return@runOnMain
        val shownMs = SystemClock.uptimeMillis() - shortShownAt
        if (shownMs < READ_ENOUGH_MS && item.key != SUMMARY_KEY) missed[item.key] = item else lastHash.remove(item.key)
        cancelShortTimers()
        currentShort = null
        restoreNextOrClear(context)
    }

    /** Screen is on and unlocked: show what arrived meanwhile, for its full time. */
    fun onScreenUsable(context: Context) = runOnMain {
        if (missed.isEmpty()) return@runOnMain
        val oldest = System.currentTimeMillis() - UNSEEN_TTL_MS
        val items = missed.values.filter { it.postedAtMs >= oldest }
        missed.clear()
        val s = AppSettings.state.value
        if (items.isEmpty() || !s.capsuleEnabled || !s.capsuleShortEnabled) return@runOnMain
        cancelShortTimers()
        cancelPendingOngoing()
        val item = if (items.size == 1) items[0] else summaryOf(context, items)
        currentShort = item
        MediaCapsuleTracker.setPreempted(context, true)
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
        cancelShortTimers()
        currentShort = null
        missed.clear()
        pendingRemovals.values.forEach { main.removeCallbacks(it) }
        pendingRemovals.clear()
        dismissedOngoing.clear()
        cancelPendingOngoing()
        ongoingByKey.clear()
        displayedKey = null
        lastHash.clear()
        recentGroupChildAt.clear()
        context.getSystemService(NotificationManager::class.java).cancel(CAPSULE_NOTIFICATION_ID)
        MediaCapsuleTracker.clearProxy(context)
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
            if (!CapsulePolicy.isAppAllowed(item.pkg, selfPkg, allApps, allowedApps, blockedApps)) {
                lastHash.remove(key)
                it.remove()
            }
        }
        missed.values.removeAll { !CapsulePolicy.isAppAllowed(it.pkg, selfPkg, allApps, allowedApps, blockedApps) }
        val short = currentShort
        if (short != null && short.key != TEST_KEY &&
            !CapsulePolicy.isAppAllowed(short.pkg, selfPkg, allApps, allowedApps, blockedApps)
        ) {
            cancelShortTimers()
            lastHash.remove(short.key)
            currentShort = null
        }
        if (currentShort == null) {
            restoreNextOrClear(context)
        }
        MediaCapsuleTracker.refresh(context)
    }

    /** Cancels active capsules of a specific kind when toggled off. */
    fun clearByKind(
        context: Context,
        ongoing: Boolean = false,
        short: Boolean = false,
        media: Boolean = false,
    ) = runOnMain {
        if (ongoing) {
            for (key in ongoingByKey.keys) lastHash.remove(key)
            ongoingByKey.clear()
        }
        if (short) {
            currentShort?.let { lastHash.remove(it.key) }
            cancelShortTimers()
            currentShort = null
            missed.clear()
        }
        if (media) {
            MediaCapsuleTracker.clearProxy(context)
        }
        if (short || ongoing) {
            if (currentShort == null) restoreNextOrClear(context)
        }
    }

    /** Posts a sample of [style] from H Origin itself, whatever app list is chosen. */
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
            else -> R.string.capsule_test_title to R.string.capsule_test_text
        }
        val progress = if (style == CapsuleLook.Style.PROGRESS) 64 else 0
        val isCall = style == CapsuleLook.Style.CALL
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
            hasChronometer = isCall,
            countDown = false,
            whenMs = if (isCall) System.currentTimeMillis() else 0L,
            couldPopBanner = false,
            style = style,
            accent = accent,
            art = drawArt(style, logo, null, accent, progress, 100, false),
        )
        presentItem(context, item, AppSettings.state.value, forcedHoldMs = TEST_HOLD_MS)
    }

    private fun presentItem(
        context: Context,
        item: Item,
        s: SettingsData,
        forcedHoldMs: Long? = null,
    ) {
        if (item.kind == CapsulePolicy.Kind.ONGOING) {
            ongoingByKey[item.key] = item
            if (currentShort != null) return
            // Two live events must not take turns on the capsule; the more important one stays.
            if (topOngoing()?.key != item.key) return
            MediaCapsuleTracker.setPreempted(context, true)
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

        if (forcedHoldMs == null && !isScreenUsable(context)) {
            // Nobody is looking: wait for the unlock and leave the capsule to calls and music.
            missed.remove(item.key)
            missed[item.key] = item
            DebugLog.log("Capsule", "${Diag.id(item.key)} screen not in use, waiting=${missed.size}")
            return
        }

        // Short notification: preempts any ongoing activity or media playback immediately.
        missed.clear()
        cancelShortTimers()
        cancelPendingOngoing()
        currentShort = item
        shortShownAt = SystemClock.uptimeMillis()
        MediaCapsuleTracker.setPreempted(context, true)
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

    private fun postShort(
        context: Context,
        item: Item,
        s: SettingsData,
        forcedHoldMs: Long?,
        replay: Boolean = false,
    ) {
        val frames = if (s.capsuleRich && s.capsuleSubtitles && !item.textHidden &&
            item.style == CapsuleLook.Style.MESSAGE
        ) {
            CapsuleLook.subtitleFrames(item.title, item.text)
        } else {
            emptyList()
        }
        val animated = frames.size > 1
        val bannerMs = if (item.couldPopBanner && forcedHoldMs == null && !replay) BANNER_REFRESH_DELAY_MS else 0L
        val chosenMs = forcedHoldMs ?: (s.capsuleSeconds.coerceIn(3, 60) * 1000L)
        val readMs = if (animated) CapsuleLook.subtitleDurationMs(frames) + CapsuleLook.TEXT_FRAME_MS else 0L
        val endAt = SystemClock.uptimeMillis() + bannerMs + maxOf(chosenMs, readMs)
        shortShownAt = SystemClock.uptimeMillis()

        val firstLine = if (animated && bannerMs == 0L) frames[0] else null
        if (!notifyCapsule(context, item, s, endAt - SystemClock.uptimeMillis(), line = firstLine)) {
            currentShort = null
            restoreNextOrClear(context)
            return
        }
        scheduleShortExpiry(context, item.key, endAt - SystemClock.uptimeMillis())
        when {
            // A banner covers the capsule for about 4 s, so the subtitles start after it.
            bannerMs > 0L -> scheduleFrame(context, item, frames, 0, endAt, bannerMs)
            animated -> scheduleFrame(context, item, frames, 1, endAt, CapsuleLook.frameDurationMs(0))
        }
    }

    /** Shows subtitle [index] after [delayMs]; past the last one it returns to the full line. */
    private fun scheduleFrame(
        context: Context,
        item: Item,
        frames: List<String>,
        index: Int,
        endAt: Long,
        delayMs: Long,
    ) {
        val task = Runnable {
            frameRunnable = null
            val leftMs = endAt - SystemClock.uptimeMillis()
            if (currentShort !== item || leftMs < BURST_GAP_MS) return@Runnable
            val line = if (frames.size > 1) frames.getOrNull(index) else null
            notifyCapsule(context, item, AppSettings.state.value, leftMs, countAsNewPost = false, line = line)
            if (line != null) scheduleFrame(context, item, frames, index + 1, endAt, CapsuleLook.frameDurationMs(index))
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
    private fun topOngoing(): Item? = ongoingByKey.values.reversed().maxByOrNull {
        when (it.style) {
            CapsuleLook.Style.CALL -> 4
            CapsuleLook.Style.NAVIGATION -> 3
            CapsuleLook.Style.TIMER -> 2
            else -> if (it.key == MEDIA_KEY) 0 else 1
        }
    }

    private fun isScreenUsable(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isInteractive &&
            !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun skip(why: String) = DebugLog.log("Skip", why)

    private fun restoreNextOrClear(context: Context) {
        cancelPendingOngoing()
        val s = AppSettings.state.value
        val nextOngoing = if (s.capsuleEnabled && s.capsuleOngoingEnabled) {
            topOngoing()
        } else {
            null
        }
        if (nextOngoing != null) {
            MediaCapsuleTracker.setPreempted(context, true)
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
            MediaCapsuleTracker.setPreempted(context, false)
        }
    }

    private fun notifyCapsule(
        context: Context,
        item: Item,
        s: SettingsData,
        holdMs: Long?,
        countAsNewPost: Boolean = true,
        line: String? = null,
    ): Boolean {
        if (!PermissionChecker.canPostNotifications(context)) {
            _status.value = stamp(context.getString(R.string.capsule_diag_no_post))
            return false
        }
        val nm = context.getSystemService(NotificationManager::class.java)
        ensureChannel(context, nm)
        val useChrono = item.hasChronometer && item.whenMs > 0L
        val effectiveWhen = if (useChrono) item.whenMs else System.currentTimeMillis()
        val mode = s.capsuleMode

        fun buildWithSmallIcon(useAppLogoSmallIcon: Boolean): Notification {
            val builder = Notification.Builder(context, CHANNEL_ID)
                .setContentTitle(item.title)
                .setContentText(item.text)
                .setSubText(item.app)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setLocalOnly(true)
                .setShowWhen(true)
                .setWhen(effectiveWhen)
                .setCategory(Notification.CATEGORY_STATUS)
                .setGroup(GROUP_KEY)
                .setLargeIcon(Icon.createWithBitmap(if (s.capsuleRich) item.art else item.largeIcon))
                .setContentIntent(openAppPendingIntent(context, item.pkg, item.contentIntent, CAPSULE_NOTIFICATION_ID))
            if (s.capsuleRich) {
                builder.setColor(item.accent)
                item.actions.forEach { builder.addAction(it) }
            }
            // Stock Android tints the small icon, which turns a colour logo into a black square.
            val mono = item.monoIcon.takeIf { !HonorCapsule.available() }
            if (mono != null) {
                builder.setSmallIcon(Icon.createWithBitmap(mono))
            } else if (useAppLogoSmallIcon) {
                builder.setSmallIcon(Icon.createWithBitmap(item.appLogo))
            } else {
                builder.setSmallIcon(R.drawable.ic_stat_island)
            }
            if (useChrono) {
                builder.setUsesChronometer(true)
                builder.setChronometerCountDown(item.countDown)
            }
            if (item.text.length > 40) builder.setStyle(Notification.BigTextStyle().bigText(item.text))
            if (item.progressMax > 0 || item.indeterminate) {
                builder.setProgress(item.progressMax, item.progress, item.indeterminate)
            }
            if (holdMs != null) builder.setTimeoutAfter(holdMs + TIMEOUT_MARGIN_MS)
            val chip = CapsulePolicy.chipText(
                title = item.title,
                progress = item.progress,
                progressMax = item.progressMax,
            )
            if (mode != MODE_HONOR) LiveUpdate.request(builder, chip)
            return builder.build()
        }

        var notification = buildWithSmallIcon(useAppLogoSmallIcon = true)
        if (mode != MODE_HONOR && LiveUpdate.supported() &&
            LiveUpdate.hasPromotableCharacteristics(notification) == false
        ) {
            notification = buildWithSmallIcon(useAppLogoSmallIcon = false)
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
                // The system draws the running clock next to the name, so the status text is not needed.
                mainText = if (rich?.clock != null) item.title else mainLine,
                subText = item.app,
                icon = if (s.capsuleRich) item.art else item.appLogo,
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

    /**
     * Buttons of the source notification for the opened card. Text replies are left out: the
     * answer has to go through the source app's own notification.
     */
    private fun passThroughActions(
        context: Context,
        n: Notification,
        style: CapsuleLook.Style,
    ): List<Notification.Action> {
        val own = n.actions.orEmpty().filter {
            it.actionIntent != null && it.remoteInputs.isNullOrEmpty() && !it.title.isNullOrBlank()
        }.map { action(it.title, it.actionIntent) }
        if (own.isNotEmpty() || style != CapsuleLook.Style.CALL) return own.take(MAX_ACTIONS)
        return listOf(
            EXTRA_DECLINE_INTENT to R.string.capsule_call_decline,
            EXTRA_HANG_UP_INTENT to R.string.capsule_call_hang_up,
            EXTRA_ANSWER_INTENT to R.string.capsule_call_answer,
        ).mapNotNull { (key, label) ->
            val intent = try {
                BundleCompat.getParcelable(n.extras, key, PendingIntent::class.java)
            } catch (_: RuntimeException) {
                null
            }
            intent?.let { action(context.getString(label), it) }
        }.take(MAX_ACTIONS)
    }

    private fun action(title: CharSequence, intent: PendingIntent): Notification.Action =
        Notification.Action.Builder(null as Icon?, title, intent).build()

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
        return ExtractedText(rawTitle, rawBody, count)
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
    }

    fun openAppPendingIntent(
        context: Context,
        pkg: String,
        contentIntent: PendingIntent?,
        requestCode: Int,
    ): PendingIntent {
        val extras = Bundle().apply {
            putString(CapsuleOpenActivity.EXTRA_PACKAGE, pkg)
            if (contentIntent != null) putParcelable(CapsuleOpenActivity.EXTRA_INTENT, contentIntent)
        }
        val intent = Intent(context, CapsuleOpenActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtras(extras)
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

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

    fun resolveAppLabel(context: Context, pkg: String, n: Notification? = null): String {
        val pm = context.packageManager
        val embedded = NotifListener.extractAppInfo(n) ?: NotifListener.cachedAppInfo(pkg)
        if (embedded != null) {
            try {
                val label = embedded.loadLabel(pm).toString().trim()
                if (label.isNotEmpty()) return label
            } catch (_: Exception) {
            }
        }
        return try {
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().trim()
        } catch (_: Exception) {
            ""
        }
    }

    /**
     * Resolves the source app's full-color launcher logo as a 96x96 ARGB_8888 Bitmap, using the
     * Notification's embedded `ApplicationInfo` first so even non-launcher and App Twin packages
     * render their real logo without `QUERY_ALL_PACKAGES`.
     */
    fun resolveAppLogo(
        context: Context,
        pkg: String,
        n: Notification? = null,
        user: UserHandle? = null,
    ): Bitmap {
        val pm = context.packageManager
        val embedded = NotifListener.extractAppInfo(n) ?: NotifListener.cachedAppInfo(pkg)
        val candidates = listOf<() -> Bitmap?>(
            { drawableToLogoBitmap(pm, embedded?.let { safeLoadIcon(pm, it) }, user) },
            { drawableToLogoBitmap(pm, safePkgIcon(pm, pkg), user) },
            { iconToBitmap(context, n?.getLargeIcon())?.let(::roundIfOpaqueSquare) },
            { iconToBitmap(context, n?.smallIcon) },
        )
        for (attempt in candidates) {
            val bmp = attempt()
            if (bmp != null) return bmp
        }
        return drawableToLogoBitmap(pm, safePkgIcon(pm, context.packageName), null)
            ?: Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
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
            val badged = if (user != null) {
                try {
                    pm.getUserBadgedIcon(raw, user)
                } catch (_: Exception) {
                    raw
                }
            } else {
                raw
            }
            val bmp = badged.toBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
            roundIfOpaqueSquare(bmp)
        } catch (_: Exception) {
            null
        }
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
            if (argb == null) null else Bitmap.createScaledBitmap(argb, targetPx, targetPx, true)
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
