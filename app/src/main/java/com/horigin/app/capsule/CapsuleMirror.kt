package com.horigin.app.capsule

import android.app.Notification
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
import com.horigin.app.core.PermissionChecker
import com.horigin.app.core.SettingsData
import com.horigin.app.sources.NotifListener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Minimum gap between short-message posts; keeps bursts below Android's ~5 updates/s per-app limit. */
internal const val BURST_GAP_MS = 500L

/** How long a short message must wait so posts stay at least [BURST_GAP_MS] apart (0 = post now). */
internal fun burstDelayMs(nowMs: Long, lastNotifyAtMs: Long): Long =
    (BURST_GAP_MS - (nowMs - lastNotifyAtMs)).coerceIn(0L, BURST_GAP_MS)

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
    private var bannerRefreshRunnable: Runnable? = null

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
        if (!s.capsuleEnabled) return@runOnMain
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
        if (kind == CapsulePolicy.Kind.REJECT) return@runOnMain

        val extracted = extractNotificationText(context, sbn.packageName, n, extras)
        @Suppress("DEPRECATION")
        val hasCustomView = n.contentView != null || n.bigContentView != null || n.headsUpContentView != null
        val hasContent = extracted.title.isNotEmpty() || extracted.body.isNotEmpty()
        if (!hasContent && !hasProgress && !hasChronometer && !hasCustomView) {
            return@runOnMain
        }

        val isGroupSummary = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val groupId = "${sbn.packageName}|${sbn.groupKey}"
        if (isGroupSummary) {
            val recentChild = (recentGroupChildAt[groupId]?.let { (now - it) < GROUP_CHILD_WINDOW_MS } == true) ||
                hasActiveNonSummaryChild(sbn)
            if (CapsulePolicy.shouldSkipGroupSummary(isGroupSummary = true, recentChildInGroup = recentChild, hasTextContent = hasContent)) {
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
        val largeIcon = resolveLargeBitmap(context, appLogo, n)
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
            progress = extras.getInt(Notification.EXTRA_PROGRESS, 0).coerceIn(0, maxOf(max, 0)),
            progressMax = maxOf(max, 0),
            indeterminate = indeterminate,
            hasChronometer = hasChronometer,
            countDown = countDown,
            whenMs = n.`when`,
            couldPopBanner = kind == CapsulePolicy.Kind.SHORT &&
                CapsulePolicy.shouldSchedulePostBannerRefresh(importance, hasFullScreenIntent),
        )

        val hash = listOf(
            item.title,
            item.text,
            extracted.messageCount,
            item.progress,
            item.progressMax,
            item.indeterminate,
            item.hasChronometer,
            if (kind == CapsulePolicy.Kind.ONGOING) item.whenMs else 0L,
        ).hashCode()
        val prev = lastHash[sbn.key]
        if (prev != null && prev.hash == hash) {
            if (kind == CapsulePolicy.Kind.ONGOING || (now - prev.atMs) < SHORT_DEDUP_WINDOW_MS) {
                return@runOnMain
            }
        }
        lastHash[sbn.key] = StampHash(hash, now)
        presentItem(context, item, s)
    }

    /** True while a short alert or ongoing live activity currently owns the Magic Capsule slot. */
    fun hasActiveForegroundCapsule(): Boolean = currentShort != null || ongoingByKey.isNotEmpty()

    /** Restores active ongoing activities (timers, calls, downloads, navigation) on listener connect. */
    fun reconcileOngoing(
        context: Context,
        activeList: Array<StatusBarNotification>,
        rankingMap: NotificationListenerService.RankingMap?,
    ) = runOnMain {
        val s = AppSettings.state.value
        if (!s.capsuleEnabled) return@runOnMain
        for (sbn in activeList) {
            if (sbn.packageName == context.packageName) continue
            val n = sbn.notification ?: continue
            val isMedia = n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
                n.category == Notification.CATEGORY_TRANSPORT
            if ((sbn.isOngoing && s.capsuleOngoingEnabled) || (isMedia && s.capsuleMusicEnabled)) {
                onPosted(context, sbn, rankingMap)
            }
        }
    }

    fun onRemoved(context: Context, sbn: StatusBarNotification) = runOnMain {
        if (sbn.packageName == context.packageName) return@runOnMain
        val n = sbn.notification
        if (n != null && (n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
                n.category == Notification.CATEGORY_TRANSPORT)
        ) {
            MediaCapsuleTracker.refresh(context)
        }
        lastHash.remove(sbn.key)
        val removedOngoing = ongoingByKey.remove(sbn.key) != null
        if (currentShort?.key == sbn.key) {
            cancelShortTimers()
            currentShort = null
            restoreNextOrClear(context)
        } else if (currentShort == null && (removedOngoing || displayedKey == sbn.key)) {
            restoreNextOrClear(context)
        }
    }

    /** Removes every capsule posted by this app (used when Magic Capsule is switched off). */
    fun clearAll(context: Context) = runOnMain {
        cancelShortTimers()
        currentShort = null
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
        }
        if (media) {
            MediaCapsuleTracker.clearProxy(context)
        }
        if (short || ongoing) {
            if (currentShort == null) restoreNextOrClear(context)
        }
    }

    /** Posts a sample capsule from H Origin itself, whatever app list is chosen. */
    fun sendTest(context: Context) = runOnMain {
        if (!PermissionChecker.canPostNotifications(context)) {
            _status.value = stamp(context.getString(R.string.capsule_diag_no_post))
            return@runOnMain
        }
        val logo = resolveAppLogo(context, context.packageName, null, null)
        val item = Item(
            key = TEST_KEY,
            pkg = context.packageName,
            app = context.getString(R.string.app_name),
            title = context.getString(R.string.capsule_test_title),
            text = context.getString(R.string.capsule_test_text),
            appLogo = logo,
            largeIcon = logo,
            contentIntent = null,
            kind = CapsulePolicy.Kind.SHORT,
            progress = 0,
            progressMax = 0,
            indeterminate = false,
            hasChronometer = false,
            countDown = false,
            whenMs = 0L,
            couldPopBanner = false,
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
            MediaCapsuleTracker.setPreempted(context, true)
            notifyCapsule(
                context = context,
                item = item,
                s = s,
                holdMs = null,
            )
            return
        }

        // Short notification: preempts any ongoing activity or media playback immediately.
        cancelShortTimers()
        currentShort = item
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

    private fun postShort(context: Context, item: Item, s: SettingsData, forcedHoldMs: Long?) {
        val baseHoldMs = forcedHoldMs ?: (s.capsuleSeconds.coerceIn(3, 60) * 1000L)
        val initialTimeoutMs = if (item.couldPopBanner && forcedHoldMs == null) {
            baseHoldMs + BANNER_REFRESH_DELAY_MS
        } else {
            baseHoldMs
        }
        val posted = notifyCapsule(
            context = context,
            item = item,
            s = s,
            holdMs = initialTimeoutMs,
        )
        if (!posted) {
            currentShort = null
            restoreNextOrClear(context)
            return
        }

        if (item.couldPopBanner && forcedHoldMs == null) {
            val refreshTask = Runnable {
                bannerRefreshRunnable = null
                val latestSettings = AppSettings.state.value
                if (currentShort?.key == item.key && latestSettings.capsuleEnabled && latestSettings.capsuleShortEnabled) {
                    // Re-assert right after MagicOS's ~4s Heads-Up Banner slides away so banner apps always appear.
                    val holdAfterBanner = latestSettings.capsuleSeconds.coerceIn(3, 60) * 1000L
                    notifyCapsule(
                        context = context,
                        item = item,
                        s = latestSettings,
                        holdMs = holdAfterBanner,
                        countAsNewPost = false,
                    )
                    scheduleShortExpiry(context, item.key, holdAfterBanner)
                }
            }
            bannerRefreshRunnable = refreshTask
            main.postDelayed(refreshTask, BANNER_REFRESH_DELAY_MS)
        } else {
            scheduleShortExpiry(context, item.key, baseHoldMs)
        }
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
        bannerRefreshRunnable?.let { main.removeCallbacks(it) }
        bannerRefreshRunnable = null
        pendingShortRunnable?.let { main.removeCallbacks(it) }
        pendingShortRunnable = null
    }

    private fun restoreNextOrClear(context: Context) {
        val s = AppSettings.state.value
        val nextOngoing = if (s.capsuleEnabled && s.capsuleOngoingEnabled) {
            ongoingByKey.values.lastOrNull()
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
    ): Boolean {
        if (!PermissionChecker.canPostNotifications(context)) {
            _status.value = stamp(context.getString(R.string.capsule_diag_no_post))
            return false
        }
        val nm = context.getSystemService(NotificationManager::class.java)
        ensureChannel(context, nm)
        val isOngoingKind = item.kind == CapsulePolicy.Kind.ONGOING
        val useChrono = isOngoingKind && item.hasChronometer && item.whenMs > 0L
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
                .setLargeIcon(Icon.createWithBitmap(item.largeIcon))
                .setContentIntent(openAppPendingIntent(context, item.pkg, item.contentIntent, CAPSULE_NOTIFICATION_ID))
            if (useAppLogoSmallIcon) {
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
            if (holdMs != null) builder.setTimeoutAfter(holdMs)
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

        val mainLine = CapsulePolicy.capsuleLine(
            app = item.app,
            title = item.title,
            text = item.text,
            progress = item.progress,
            progressMax = item.progressMax,
        )
        val honor = if (mode != MODE_LIVE) {
            HonorCapsule.attach(
                notification,
                appName = item.app.ifEmpty { item.title },
                mainText = mainLine,
                subText = item.app,
                icon = item.appLogo,
                color = BRAND_COLOR,
                holdMs = holdMs,
                degreeLevel = 1,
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
        DebugLog.log("Capsule", "posted kind=${item.kind} mode=$mode honor=${honorTag(honor)}")
        main.postDelayed({ _status.value = describe(context, nm, CAPSULE_NOTIFICATION_ID, mode, honor) }, CHECK_DELAY_MS)
        return true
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

    private fun resolveLargeBitmap(context: Context, appLogo: Bitmap, n: Notification?): Bitmap =
        iconToBitmap(context, n?.getLargeIcon())?.let(::roundIfOpaqueSquare) ?: appLogo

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
