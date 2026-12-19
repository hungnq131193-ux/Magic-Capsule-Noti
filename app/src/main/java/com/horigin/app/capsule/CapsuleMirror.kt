package com.horigin.app.capsule

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.graphics.drawable.toBitmap
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.PermissionChecker
import com.horigin.app.core.SettingsData
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Re-posts notifications of user-selected apps as an ongoing notification of H Origin carrying
 * HONOR Magic Capsule data and/or Android 16+ Live Update metadata. The system draws its own
 * native capsule; no screen overlay and no Accessibility service are used.
 *
 * Called on the main thread. Content exists only in the posted notification; nothing is saved to
 * disk and DebugLog records only component state.
 */
object CapsuleMirror {
    const val MODE_AUTO = 0
    const val MODE_HONOR = 1
    const val MODE_LIVE = 2

    private const val CHANNEL_ID = "capsule_mirror"
    private const val GROUP_PREFIX = "horigin.capsule."
    private const val TEST_KEY = "horigin:capsule_test"
    private const val TEST_HOLD_MS = 15_000L
    private const val CHECK_DELAY_MS = 800L
    private const val ICON_PX = 96
    private const val BRAND_COLOR = 0xFF1F6FEB.toInt()
    private const val EXTRA_CALL_TYPE = "android.callType"

    private data class PostedEntry(val id: Int, val pkg: String, val ongoing: Boolean)

    private class Item(
        val key: String,
        val pkg: String,
        val app: String,
        val title: String,
        val text: String,
        val icon: Bitmap?,
        val contentIntent: PendingIntent?,
        val ongoing: Boolean,
        val category: String?,
        val progress: Int,
        val progressMax: Int,
        val indeterminate: Boolean,
        val hasChronometer: Boolean,
        val countDown: Boolean,
        val whenMs: Long,
        val postTime: Long,
    )

    private val main = Handler(Looper.getMainLooper())

    /** Content fingerprint per source key, so an unchanged repost does not flash the capsule again. */
    private val lastHash = HashMap<String, Int>()

    /** Currently posted capsule notifications keyed by source notification key. */
    private val activeByKey = HashMap<String, PostedEntry>()

    private val _status = kotlinx.coroutines.flow.MutableStateFlow("")

    /** Result of the last post, for the settings screen (component states only, never content). */
    val status: kotlinx.coroutines.flow.StateFlow<String> = _status

    fun onPosted(
        context: Context,
        sbn: StatusBarNotification,
        rankingMap: NotificationListenerService.RankingMap?,
    ) {
        val s = AppSettings.state.value
        if (!s.capsuleEnabled) return
        if (sbn.packageName == context.packageName || sbn.packageName !in s.capsuleApps) return
        val n = sbn.notification ?: return
        val extras = n.extras
        if (extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val max = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val indeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        val hasProgress = max > 0 || indeterminate
        val hasChronometer = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
        val countDown = extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false)
        val template = extras.getString(Notification.EXTRA_TEMPLATE)
        val callType = extras.getInt(EXTRA_CALL_TYPE, 0)

        if (sbn.isOngoing &&
            !CapsulePolicy.shouldAcceptOngoing(hasProgress, hasChronometer, n.category, template, callType)
        ) {
            return
        }

        val ranking = NotificationListenerService.Ranking()
        val importance = if (rankingMap != null && rankingMap.getRanking(sbn.key, ranking)) {
            ranking.importance
        } else {
            NotificationManager.IMPORTANCE_DEFAULT
        }
        if (!CapsulePolicy.shouldPost(
                ongoing = sbn.isOngoing,
                shortEnabled = s.capsuleShortEnabled,
                ongoingEnabled = s.capsuleOngoingEnabled,
                importance = importance,
                minDefaultImportance = NotificationManager.IMPORTANCE_DEFAULT,
            )
        ) {
            return
        }

        val title = text(extras, Notification.EXTRA_TITLE)
        val body = text(extras, Notification.EXTRA_BIG_TEXT).ifEmpty { text(extras, Notification.EXTRA_TEXT) }
        if (title.isEmpty() && body.isEmpty() && !hasProgress && !hasChronometer) return

        val app = appLabel(context, sbn.packageName)
        val hide = (s.capsuleHideText && !sbn.isOngoing) ||
            CapsulePolicy.isSensitivePlaceholder(title, redactedText) ||
            CapsulePolicy.isSensitivePlaceholder(body, redactedText)
        val item = Item(
            key = sbn.key,
            pkg = sbn.packageName,
            app = app,
            title = if (hide) context.getString(R.string.capsule_hidden_title) else title.ifEmpty { app },
            text = if (hide) context.getString(R.string.capsule_hidden_text) else body,
            icon = appIcon(context, sbn.packageName),
            contentIntent = n.contentIntent,
            ongoing = sbn.isOngoing,
            category = n.category,
            progress = extras.getInt(Notification.EXTRA_PROGRESS, 0).coerceIn(0, maxOf(max, 0)),
            progressMax = maxOf(max, 0),
            indeterminate = indeterminate,
            hasChronometer = hasChronometer,
            countDown = countDown,
            whenMs = n.`when`,
            postTime = sbn.postTime,
        )
        val hash = listOf(
            item.title,
            item.text,
            item.progress,
            item.progressMax,
            item.indeterminate,
            item.hasChronometer,
            item.whenMs,
        ).hashCode()
        if (lastHash[sbn.key] == hash) return
        lastHash[sbn.key] = hash
        post(context, item, s)
    }

    /** Restores active ongoing activities (timers, calls, downloads, navigation) on listener connect. */
    fun reconcileOngoing(
        context: Context,
        activeList: Array<StatusBarNotification>,
        rankingMap: NotificationListenerService.RankingMap?,
    ) {
        val s = AppSettings.state.value
        if (!s.capsuleEnabled || !s.capsuleOngoingEnabled) return
        for (sbn in activeList) {
            if (sbn.isOngoing && sbn.packageName != context.packageName) {
                onPosted(context, sbn, rankingMap)
            }
        }
    }

    fun onRemoved(context: Context, sbn: StatusBarNotification) {
        if (sbn.packageName == context.packageName) return
        val removedHash = lastHash.remove(sbn.key)
        val removedEntry = activeByKey.remove(sbn.key)
        if (removedHash == null && removedEntry == null) return
        val id = removedEntry?.id ?: CapsulePolicy.notificationIdFor(sbn.key)
        context.getSystemService(NotificationManager::class.java).cancel(id)
    }

    /** Removes every capsule posted by this app (used when Magic Capsule is switched off). */
    fun clearAll(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        for (entry in activeByKey.values) nm.cancel(entry.id)
        nm.cancel(CapsulePolicy.notificationIdFor(TEST_KEY))
        activeByKey.clear()
        lastHash.clear()
    }

    /** Cancels capsules belonging to apps that were removed from [allowedApps]. */
    fun pruneApps(context: Context, allowedApps: Set<String>) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val it = activeByKey.entries.iterator()
        while (it.hasNext()) {
            val (key, entry) = it.next()
            if (entry.pkg !in allowedApps && key != TEST_KEY) {
                nm.cancel(entry.id)
                lastHash.remove(key)
                it.remove()
            }
        }
    }

    /** Cancels active capsules of a specific kind (`ongoing == true` or `false`) when toggled off. */
    fun clearByKind(context: Context, ongoing: Boolean) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val it = activeByKey.entries.iterator()
        while (it.hasNext()) {
            val (key, entry) = it.next()
            if (entry.ongoing == ongoing && key != TEST_KEY) {
                nm.cancel(entry.id)
                lastHash.remove(key)
                it.remove()
            }
        }
    }

    /** Posts a sample capsule from H Origin itself, whatever app list is chosen. */
    fun sendTest(context: Context) {
        if (!PermissionChecker.canPostNotifications(context)) {
            _status.value = stamp(context.getString(R.string.capsule_diag_no_post))
            return
        }
        val item = Item(
            key = TEST_KEY,
            pkg = context.packageName,
            app = context.getString(R.string.app_name),
            title = context.getString(R.string.capsule_test_title),
            text = context.getString(R.string.capsule_test_text),
            icon = appIcon(context, context.packageName),
            contentIntent = null,
            ongoing = false,
            category = null,
            progress = 0,
            progressMax = 0,
            indeterminate = false,
            hasChronometer = false,
            countDown = false,
            whenMs = 0L,
            postTime = System.currentTimeMillis(),
        )
        post(context, item, AppSettings.state.value, TEST_HOLD_MS)
    }

    private fun post(context: Context, item: Item, s: SettingsData, forcedHoldMs: Long? = null) {
        val nm = context.getSystemService(NotificationManager::class.java)
        ensureChannel(context, nm)
        val id = CapsulePolicy.notificationIdFor(item.key)
        val holdMs = forcedHoldMs ?: if (item.ongoing) null else s.capsuleSeconds.coerceIn(3, 60) * 1000L
        val effectiveWhen = if (item.whenMs > 0L) item.whenMs else item.postTime

        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_island)
            .setContentTitle(item.title)
            .setContentText(item.text)
            // MagicOS Global expects a non-empty secondary line; the app name is a safe one.
            .setSubText(item.app)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setLocalOnly(true)
            .setShowWhen(true)
            .setWhen(effectiveWhen)
            .setCategory(item.category?.takeIf { it in CapsulePolicy.LIVE_CATEGORIES } ?: Notification.CATEGORY_STATUS)
            // A group of its own keeps Android from bundling several capsules into one summary.
            .setGroup(GROUP_PREFIX + id)
            .setContentIntent(openIntent(context, item, id))
        if (item.ongoing && item.hasChronometer && item.whenMs > 0L) {
            builder.setUsesChronometer(true)
            builder.setChronometerCountDown(item.countDown)
        }
        if (item.text.length > 40) builder.setStyle(Notification.BigTextStyle().bigText(item.text))
        item.icon?.let { builder.setLargeIcon(Icon.createWithBitmap(it)) }
        if (item.progressMax > 0 || item.indeterminate) {
            builder.setProgress(item.progressMax, item.progress, item.indeterminate)
        }
        if (holdMs != null) builder.setTimeoutAfter(holdMs)

        val mainLine = CapsulePolicy.capsuleLine(
            app = item.app,
            title = item.title,
            text = item.text,
            progress = item.progress,
            progressMax = item.progressMax,
        )
        val chip = CapsulePolicy.chipText(
            title = item.title,
            progress = item.progress,
            progressMax = item.progressMax,
        )

        val mode = s.capsuleMode
        if (mode != MODE_HONOR) LiveUpdate.request(builder, chip)
        val notification = builder.build()
        val honor = if (mode != MODE_LIVE) {
            HonorCapsule.attach(
                notification,
                appName = item.app.ifEmpty { item.title },
                mainText = mainLine,
                subText = item.app,
                icon = item.icon,
                color = BRAND_COLOR,
                holdMs = holdMs,
            )
        } else {
            null
        }

        try {
            nm.notify(id, notification)
        } catch (e: RuntimeException) {
            DebugLog.log("Capsule", "notify failed: ${e.javaClass.simpleName}")
            _status.value = stamp(context.getString(R.string.capsule_diag_notify_failed, e.javaClass.simpleName))
            return
        }
        activeByKey[item.key] = PostedEntry(id = id, pkg = item.pkg, ongoing = item.ongoing)
        if (holdMs != null) {
            // After the capsule times out, the same message may show again if the app re-posts it.
            main.postDelayed({
                lastHash.remove(item.key)
                activeByKey.remove(item.key)
            }, holdMs)
        }
        DebugLog.log("Capsule", "posted mode=$mode honor=${honorTag(honor)} ongoing=${item.ongoing}")
        main.postDelayed({ _status.value = describe(context, nm, id, mode, honor) }, CHECK_DELAY_MS)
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
            } catch (e: RuntimeException) {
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
        DebugLog.log("Capsule", "check: ${parts.size} parts, live=${mode != MODE_HONOR}")
        return stamp(parts.joinToString("\n"))
    }

    private fun ensureChannel(context: Context, nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        // Silent: the source app already rang. Not MIN, which would rule out a Live Update.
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

    /** Taps go through a small activity of ours, which then opens the source app's own intent. */
    private fun openIntent(context: Context, item: Item, id: Int): PendingIntent {
        val extras = Bundle().apply {
            putString(CapsuleOpenActivity.EXTRA_PACKAGE, item.pkg)
            if (item.contentIntent != null) putParcelable(CapsuleOpenActivity.EXTRA_INTENT, item.contentIntent)
        }
        val intent = Intent(context, CapsuleOpenActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtras(extras)
        return PendingIntent.getActivity(
            context,
            id,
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

    private fun appLabel(context: Context, pkg: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        ""
    }

    private fun appIcon(context: Context, pkg: String): Bitmap? = try {
        context.packageManager.getApplicationIcon(pkg).toBitmap(ICON_PX, ICON_PX)
    } catch (e: Exception) {
        null
    }

    /** The placeholder Android 15+ puts in place of sensitive content (one-time codes and similar). */
    private val redactedText: String? by lazy {
        try {
            val res = android.content.res.Resources.getSystem()
            val id = res.getIdentifier("redacted_notification_message", "string", "android")
            if (id != 0) res.getString(id) else null
        } catch (e: Exception) {
            null
        }
    }
}
