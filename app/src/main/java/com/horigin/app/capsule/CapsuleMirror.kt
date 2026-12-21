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
import com.horigin.app.overlay.BlackIsland
import com.horigin.app.overlay.IslandModel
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
    private const val TEST_KEY = "horigin:capsule_test"
    private const val TEST_HOLD_MS = 15_000L
    private const val CHECK_DELAY_MS = 800L
    private const val SHORT_DEDUP_WINDOW_MS = 1_200L
    private const val GROUP_CHILD_WINDOW_MS = 1_500L
    private const val FRESH_POST_WINDOW_MS = 5_000L
    private const val BANNER_REFRESH_DELAY_MS = 4_200L
    const val ICON_PX = 192
    private const val SUMMARY_KEY = "horigin:missed"
    private const val MEDIA_KEY = "horigin:media"

    /** Messages that arrive while the screen is off or locked wait this long at most. */
    private const val UNSEEN_TTL_MS = 10 * 60_000L

    /** Extra life of the system timeout, which only cleans up if this process dies. */
    private const val TIMEOUT_MARGIN_MS = 2_000L
    private const val ONGOING_GAP_MS = 1_000L
    private const val READ_ENOUGH_MS = 4_000L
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
        val playing: Boolean = false,
        val textHidden: Boolean = false,
        val postedAtMs: Long = System.currentTimeMillis(),
        /** Ongoing items only: the system removes the capsule after this time (paused media). */
        val holdMs: Long? = null,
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

    /** Cached full-bleed 192x192 app logo + dominant accent colour per `pkg|user`. */
    private val logoCache = LruCache<String, Pair<Bitmap, Int>>(32)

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

    /** Short 3-step sound-wave equalizer pulse on the media chip when a track starts or changes. */
    private var mediaWaveRunnable: Runnable? = null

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
            if (recentGroupChildAt.size > 128) {
                recentGroupChildAt.entries.removeAll { (now - it.value) > 60_000L }
            }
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

        val (appLogo, accent) = resolveAppLogoAndAccent(context, sbn.packageName, n, sbn.user)
        val sourceLarge = iconToBitmap(context, n.getLargeIcon()) ?: senderPicture(context, extras)
        val largeIcon = if (hide) appLogo else sourceLarge?.let(::roundIfOpaqueSquare) ?: appLogo
        val style = CapsuleLook.styleFor(
            isShort = kind == CapsulePolicy.Kind.SHORT,
            category = n.category,
            hasProgress = hasProgress,
            hasChronometer = hasChronometer,
            callType = callType,
        )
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
            callType,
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
     * The song or video that is playing. It is the least important live item, so messages, calls
     * and timers go first. A paused one stays for [holdMs], so it can be resumed from the capsule.
     */
    fun showMedia(context: Context, media: MediaCapsuleTracker.NowPlaying, actions: List<Notification.Action>, holdMs: Long?) = runOnMain {
        val s = AppSettings.state.value
        if (!s.capsuleEnabled || MEDIA_KEY in dismissedOngoing) return@runOnMain
        val coverArt = scaleBitmapSafe(media.cover, ICON_PX)
        val item = Item(
            key = MEDIA_KEY,
            pkg = media.pkg,
            app = media.app,
            title = media.title,
            text = media.artist,
            appLogo = media.logo,
            largeIcon = coverArt ?: media.logo,
            contentIntent = null,
            kind = CapsulePolicy.Kind.ONGOING,
            progress = 0,
            progressMax = 0,
            indeterminate = false,
            hasChronometer = false,
            countDown = false,
            whenMs = 0L,
            couldPopBanner = false,
            style = CapsuleLook.Style.PLAIN,
            accent = media.accent,
            art = media.cover?.let { CapsuleArt.avatarWithBadge(it, media.logo) } ?: media.logo,
            actions = actions,
            playing = media.playing,
            holdMs = holdMs,
        )
        presentItem(context, item, s)
    }

    /** The user pressed play again: a capsule swiped away while paused may come back. */
    fun allowMedia() = runOnMain { dismissedOngoing.remove(MEDIA_KEY) }

    /** Playback stopped: the music capsule goes, and a swipe-away no longer blocks the next song. */
    fun hideMedia(context: Context) = runOnMain {
        if (MEDIA_KEY in ongoingByKey || MEDIA_KEY in dismissedOngoing || displayedKey == MEDIA_KEY) {
            finishRemoval(context, MEDIA_KEY)
        }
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
            if ((sbn.isOngoing && s.capsuleOngoingEnabled) || (isMedia && s.capsuleMusicEnabled) ||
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

    /** User swiped the black island capsule away. */
    fun onIslandDismissed(context: Context) = runOnMain {
        dismissShown(context)
    }

    /** Watchdog callback when the black island's elapsedRealtime hold duration ends. */
    fun onOverlayExpired(context: Context) = runOnMain {
        if (currentShort != null) {
            lastHash.remove(currentShort?.key)
            cancelShortTimers()
            currentShort = null
            restoreNextOrClear(context)
        }
    }

    /** Re-renders the active capsule immediately when visual preferences or permissions change. */
    fun onLookChanged(context: Context) = runOnMain {
        val s = AppSettings.state.value
        if (!s.capsuleEnabled) {
            BlackIsland.hide()
            context.getSystemService(NotificationManager::class.java).cancel(CAPSULE_NOTIFICATION_ID)
            return@runOnMain
        }
        MediaCapsuleTracker.refresh(context)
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
        cancelMediaWave()
        BlackIsland.hide()
        context.getSystemService(NotificationManager::class.java).cancel(CAPSULE_NOTIFICATION_ID)
        MediaCapsuleTracker.forget()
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
    ) = runOnMain {
        if (ongoing) {
            for (key in ongoingByKey.keys) lastHash.remove(key)
            ongoingByKey.keys.removeAll { it != MEDIA_KEY }
        }
        if (short) {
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
            val waitMs = if (displayedKey == item.key) {
                gapDelayMs(SystemClock.uptimeMillis(), lastNotifyAt, ONGOING_GAP_MS)
            } else {
                0L
            }
            cancelPendingOngoing()
            if (waitMs == 0L) {
                notifyCapsule(context, item, s, holdMs = item.holdMs)
            } else {
                val task = Runnable {
                    pendingOngoingRunnable = null
                    val latest = ongoingByKey[item.key]
                    if (latest != null && currentShort == null && displayedKey == item.key) {
                        notifyCapsule(context, latest, AppSettings.state.value, holdMs = latest.holdMs, countAsNewPost = false)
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
        val useOverlay = BlackIsland.usable(context, s)
        val frames = if (!useOverlay && s.capsuleSubtitles && !item.textHidden &&
            item.style == CapsuleLook.Style.MESSAGE
        ) {
            CapsuleLook.liveChipFrames(item.title, item.text)
        } else {
            emptyList()
        }
        val animated = frames.size > 1
        val bannerMs = if (!useOverlay && item.couldPopBanner && forcedHoldMs == null && !replay) BANNER_REFRESH_DELAY_MS else 0L
        val chosenMs = forcedHoldMs ?: (s.capsuleSeconds.coerceIn(3, 60) * 1000L)
        val readMs = if (animated) frames.size * 1_350L else 0L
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
            bannerMs > 0L -> scheduleFrame(context, item, frames, 0, endAt, bannerMs)
            animated -> scheduleFrame(context, item, frames, 1, endAt, 1_350L)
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
            if (line != null) scheduleFrame(context, item, frames, index + 1, endAt, 1_350L)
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
        cancelMediaWave()
    }

    private fun cancelMediaWave() {
        mediaWaveRunnable?.let { main.removeCallbacks(it) }
        mediaWaveRunnable = null
    }

    /** Calls first, then directions, timers and downloads; the newest wins within one kind. */
    private fun topOngoing(s: SettingsData = AppSettings.state.value): Item? = ongoingByKey.values.reversed().filter {
        if (it.key == MEDIA_KEY) s.capsuleMusicEnabled else s.capsuleOngoingEnabled
    }.maxByOrNull {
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
        val nextOngoing = if (s.capsuleEnabled) topOngoing(s) else null
        if (nextOngoing != null) {
            notifyCapsule(
                context = context,
                item = nextOngoing,
                s = s,
                holdMs = nextOngoing.holdMs,
                countAsNewPost = false,
            )
        } else {
            if (displayedKey != null) DebugLog.log("Capsule", "${Diag.id(displayedKey.orEmpty())} cleared")
            displayedKey = null
            cancelMediaWave()
            BlackIsland.hide()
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
        waveFrame: Int = 0,
    ): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java)
        val useChrono = item.hasChronometer && item.whenMs > 0L
        val isMedia = item.key == MEDIA_KEY
        val useRichArt = isMedia || s.capsuleRich

        // Primary path: native-black 1-tap Magic Capsule window (matches demo 1:1, opens player directly on
        // 1 tap, scrolls message content horizontally, and posts 0 duplicate notifications in the shade).
        if (BlackIsland.usable(context, s)) {
            val prog = when {
                item.indeterminate -> -1f
                item.progressMax > 0 -> (item.progress.toFloat() / item.progressMax).coerceIn(0f, 1f)
                else -> null
            }
            val model = IslandModel(
                key = item.key,
                pkg = item.pkg,
                app = item.app,
                title = item.title,
                text = item.text,
                marqueeText = CapsuleLook.marqueeMessage(item.app, item.title, item.text),
                art = if (useRichArt) item.art else item.appLogo,
                accent = item.accent,
                progress = prog,
                chronoBaseMs = if (useChrono) item.whenMs else null,
                countDown = item.countDown,
                isMedia = isMedia,
                playing = item.playing,
                scrollText = s.capsuleSubtitles,
                expireAtElapsedMs = holdMs?.let { SystemClock.elapsedRealtime() + it },
                tap = tapIntent(context, item),
            )
            if (BlackIsland.show(context, model)) {
                cancelMediaWave()
                nm.cancel(CAPSULE_NOTIFICATION_ID)
                displayedKey = item.key
                lastNotifyAt = SystemClock.uptimeMillis()
                if (countAsNewPost && item.key != TEST_KEY) _postedCount.value += 1
                if (countAsNewPost) _status.value = stamp(context.getString(R.string.capsule_diag_overlay_ok))
                DebugLog.log("Capsule", "${Diag.id(item.key)} posted overlay kind=${item.kind} style=${item.style} hold=$holdMs")
                return true
            }
        }
        BlackIsland.hide()

        if (!PermissionChecker.canPostNotifications(context)) {
            _status.value = stamp(context.getString(R.string.capsule_diag_no_post))
            return false
        }
        ensureChannel(context, nm)
        val effectiveWhen = if (useChrono) item.whenMs else System.currentTimeMillis()
        val mode = s.capsuleMode
        val minimalMediaShade = isMedia

        fun buildCandidate(useCustomSmallIcon: Boolean, includeLargeIcon: Boolean): Notification {
            val builder = Notification.Builder(context, CHANNEL_ID)
                .setContentTitle(item.title)
                .setContentText(item.text)
                .setSubText(item.app)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setLocalOnly(true)
                .setShowWhen(!minimalMediaShade)
                .setWhen(effectiveWhen)
                .setCategory(Notification.CATEGORY_STATUS)
                // Only the capsule, never our own banner: a child of a group whose summary does the
                // alerting is kept out of heads-up whatever importance the phone gives the channel.
                .setGroup(GROUP_KEY)
                .setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
                .setContentIntent(tapIntent(context, item))
            if (includeLargeIcon) {
                builder.setLargeIcon(Icon.createWithBitmap(if (useRichArt) item.art else item.largeIcon))
            }
            if (s.capsuleRich) builder.setColor(item.accent)
            item.actions.forEach { builder.addAction(it) }
            // On MagicOS / Android 17 Live Updates, smallIcon IS the left-side picture of the native capsule:
            // pass item.art (album art + app badge / sender avatar + app badge / progress ring) so it renders directly!
            val mono = item.monoIcon.takeIf { !isMedia && !HonorCapsule.available() && !s.capsuleRich }
            if (mono != null) {
                builder.setSmallIcon(Icon.createWithBitmap(mono))
            } else if (useCustomSmallIcon) {
                builder.setSmallIcon(Icon.createWithBitmap(if (useRichArt) item.art else item.appLogo))
            } else {
                builder.setSmallIcon(R.drawable.ic_stat_island)
            }
            if (useChrono) {
                builder.setUsesChronometer(true)
                builder.setChronometerCountDown(item.countDown)
            }
            if (item.progressMax > 0 || item.indeterminate) {
                builder.setProgress(item.progressMax, item.progress, item.indeterminate)
            }
            if (holdMs != null) builder.setTimeoutAfter(holdMs + TIMEOUT_MARGIN_MS)
            val chip = when {
                isMedia -> CapsuleLook.mediaChip(item.title, item.playing, waveFrame)
                !line.isNullOrBlank() -> line
                else -> CapsulePolicy.chipText(
                    title = item.title,
                    progress = item.progress,
                    progressMax = item.progressMax,
                )
            }
            if (mode != MODE_HONOR) LiveUpdate.request(builder, chip)
            return builder.build()
        }

        var notification = buildCandidate(useCustomSmallIcon = true, includeLargeIcon = !minimalMediaShade)
        if (mode != MODE_HONOR && LiveUpdate.supported() &&
            LiveUpdate.hasPromotableCharacteristics(notification) == false
        ) {
            notification = buildCandidate(useCustomSmallIcon = true, includeLargeIcon = true)
            if (LiveUpdate.hasPromotableCharacteristics(notification) == false) {
                notification = buildCandidate(useCustomSmallIcon = false, includeLargeIcon = true)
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
                // The system draws the running clock next to the name, so the status text is not needed.
                mainText = if (rich?.clock != null) item.title else mainLine,
                subText = item.app,
                icon = if (useRichArt) item.art else item.appLogo,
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
        if (isMedia && item.playing && countAsNewPost && waveFrame == 0) {
            scheduleMediaWave(context.applicationContext, item, step = 1)
        } else if (isMedia && !item.playing) {
            cancelMediaWave()
        }
        return true
    }

    private fun scheduleMediaWave(appContext: Context, item: Item, step: Int) {
        cancelMediaWave()
        if (step >= CapsuleLook.WAVE_FRAMES.size) return
        val task = Runnable {
            mediaWaveRunnable = null
            val latest = ongoingByKey[MEDIA_KEY] ?: return@Runnable
            if (currentShort != null || displayedKey != MEDIA_KEY || !latest.playing || latest.title != item.title) return@Runnable
            notifyCapsule(appContext, latest, AppSettings.state.value, holdMs = latest.holdMs, countAsNewPost = false, waveFrame = step)
            if (step + 1 < CapsuleLook.WAVE_FRAMES.size) {
                scheduleMediaWave(appContext, latest, step + 1)
            }
        }
        mediaWaveRunnable = task
        main.postDelayed(task, 1_100L)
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
        OLD_CHANNELS.forEach(nm::deleteNotificationChannel)
    }

    /** Media opens the player card; everything else goes straight to its app. */
    private fun tapIntent(context: Context, item: Item): PendingIntent = PendingIntent.getActivity(
        context,
        CAPSULE_NOTIFICATION_ID,
        if (item.key == MEDIA_KEY) {
            Intent(context, MediaPanelActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(CapsuleOpenActivity.EXTRA_PACKAGE, item.pkg)
        } else {
            openAppIntent(context, item.pkg, item.contentIntent)
        },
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
        val embedded = NotifListener.extractAppInfo(n) ?: NotifListener.cachedAppInfo(pkg)
        var cacheable = true
        val bmp = drawableToLogoBitmap(pm, embedded?.let { safeLoadIcon(pm, it) }, user)
            ?: drawableToLogoBitmap(pm, safePkgIcon(pm, pkg), user)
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
            if (raw is AdaptiveIconDrawable && user == null) {
                val rawBmp = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(rawBmp)
                val bgBleed = (ICON_PX * 0.18f).toInt()
                raw.background?.let {
                    it.setBounds(-bgBleed, -bgBleed, ICON_PX + bgBleed, ICON_PX + bgBleed)
                    it.draw(canvas)
                }
                // Zoom foreground slightly (-24% bleed) so the central app symbol reads larger in small chips.
                val fgBleed = (ICON_PX * 0.24f).toInt()
                raw.foreground?.let {
                    it.setBounds(-fgBleed, -fgBleed, ICON_PX + fgBleed, ICON_PX + fgBleed)
                    it.draw(canvas)
                }
                // Strip any dark/transparent outer frame (e.g. YT Music's dark background) and cut to a full-bleed circle.
                return cutFullBleedCircle(trimContentMargin(rawBmp))
            }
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
            if (user != null) trimAndRoundLogo(bmp) else cutFullBleedCircle(trimContentMargin(bmp))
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

    private fun cutFullBleedCircle(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val dst = RectF(1f, 1f, ICON_PX - 1f, ICON_PX - 1f)
        val matrix = android.graphics.Matrix().apply {
            setRectToRect(RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()), dst, android.graphics.Matrix.ScaleToFit.FILL)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(matrix) }
        }
        canvas.drawOval(dst, paint)
        return out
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
