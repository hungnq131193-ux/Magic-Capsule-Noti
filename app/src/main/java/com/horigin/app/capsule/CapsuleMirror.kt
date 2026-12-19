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
 * "Real capsule": re-posts notifications of the apps the user picked as an ongoing notification of
 * H Origin that carries HONOR's Magic Capsule data and/or asks Android 16+ to promote it to a Live
 * Update. The system (HONOR SystemUI) then draws its own capsule; nothing is drawn by this app and
 * no Accessibility service is used.
 *
 * Called from NotifListener on the main thread. Content goes into the posted notification only;
 * nothing is written to disk and DebugLog never gets titles, texts or package names.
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

    /** Ongoing notifications worth a capsule even without a progress bar. */
    private val LIVE_CATEGORIES = setOf(
        Notification.CATEGORY_NAVIGATION,
        Notification.CATEGORY_CALL,
        Notification.CATEGORY_STOPWATCH,
        Notification.CATEGORY_ALARM,
        Notification.CATEGORY_PROGRESS,
        "location_sharing",
    )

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
        val postTime: Long,
    )

    private val main = Handler(Looper.getMainLooper())

    /** Content fingerprint per source key, so an unchanged repost does not flash the capsule again. */
    private val lastHash = HashMap<String, Int>()

    /** Ids of notifications this feature has posted, so switching it off removes only those. */
    private val posted = HashSet<Int>()

    private val _status = kotlinx.coroutines.flow.MutableStateFlow("")

    /** Result of the last post, for the settings screen (component states only, never content). */
    val status: kotlinx.coroutines.flow.StateFlow<String> = _status

    fun onPosted(context: Context, sbn: StatusBarNotification, rankingMap: NotificationListenerService.RankingMap?) {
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
        if (sbn.isOngoing) {
            // Ongoing notifications are mostly "app is running" services; keep only live activities.
            if (!hasProgress && n.category !in LIVE_CATEGORIES) return
        } else {
            val ranking = NotificationListenerService.Ranking()
            if (rankingMap != null && rankingMap.getRanking(sbn.key, ranking) &&
                ranking.importance < NotificationManager.IMPORTANCE_DEFAULT
            ) return
        }

        val title = text(extras, Notification.EXTRA_TITLE)
        val body = text(extras, Notification.EXTRA_BIG_TEXT).ifEmpty { text(extras, Notification.EXTRA_TEXT) }
        if (title.isEmpty() && body.isEmpty()) return

        val app = appLabel(context, sbn.packageName)
        val hide = (s.capsuleHideText && !sbn.isOngoing) || isRedacted(title) || isRedacted(body)
        val item = Item(
            key = sbn.key,
            pkg = sbn.packageName,
            app = app,
            title = if (hide) context.getString(R.string.notif_hidden_title) else title.ifEmpty { app },
            text = if (hide) context.getString(R.string.capsule_hidden_text) else body,
            icon = appIcon(context, sbn.packageName),
            contentIntent = n.contentIntent,
            ongoing = sbn.isOngoing,
            category = n.category,
            progress = extras.getInt(Notification.EXTRA_PROGRESS, 0).coerceIn(0, maxOf(max, 0)),
            progressMax = maxOf(max, 0),
            indeterminate = indeterminate,
            postTime = sbn.postTime,
        )
        val hash = listOf(item.title, item.text, item.progress, item.progressMax, item.indeterminate).hashCode()
        if (lastHash[sbn.key] == hash) return
        lastHash[sbn.key] = hash
        post(context, item, s)
    }

    fun onRemoved(context: Context, sbn: StatusBarNotification) {
        if (sbn.packageName == context.packageName) return
        if (lastHash.remove(sbn.key) == null) return
        val id = idFor(sbn.key)
        posted.remove(id)
        context.getSystemService(NotificationManager::class.java).cancel(id)
    }

    /** Removes every capsule this feature posted (used when the feature is switched off). */
    fun clearAll(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        for (id in posted) nm.cancel(id)
        posted.clear()
        lastHash.clear()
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
            postTime = System.currentTimeMillis(),
        )
        post(context, item, AppSettings.state.value, TEST_HOLD_MS)
    }

    private fun post(context: Context, item: Item, s: SettingsData, forcedHoldMs: Long? = null) {
        val nm = context.getSystemService(NotificationManager::class.java)
        ensureChannel(context, nm)
        val id = idFor(item.key)
        val holdMs = forcedHoldMs ?: if (item.ongoing) null else s.capsuleSeconds.coerceIn(3, 60) * 1000L

        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_island)
            .setContentTitle(item.title)
            .setContentText(item.text)
            // MagicOS Global wants a non-empty secondary line; the app name is a safe one.
            .setSubText(item.app)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setLocalOnly(true)
            .setShowWhen(true)
            .setWhen(item.postTime)
            .setCategory(item.category?.takeIf { it in LIVE_CATEGORIES } ?: Notification.CATEGORY_STATUS)
            // A group of its own keeps Android from bundling several capsules into one summary.
            .setGroup(GROUP_PREFIX + id)
            .setContentIntent(openIntent(context, item, id))
        if (item.text.length > 40) builder.setStyle(Notification.BigTextStyle().bigText(item.text))
        item.icon?.let { builder.setLargeIcon(Icon.createWithBitmap(it)) }
        if (item.progressMax > 0 || item.indeterminate) {
            builder.setProgress(item.progressMax, item.progress, item.indeterminate)
        }
        if (holdMs != null) builder.setTimeoutAfter(holdMs)

        val mode = s.capsuleMode
        if (mode != MODE_HONOR) LiveUpdate.request(builder, chipText(item))
        val notification = builder.build()
        val honor = if (mode != MODE_LIVE) {
            HonorCapsule.attach(
                notification,
                appName = item.app.ifEmpty { item.title },
                mainText = capsuleLine(item),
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
        posted.add(id)
        if (holdMs != null) {
            // After the capsule times out, the same message may show again if the app re-posts it.
            main.postDelayed({ lastHash.remove(item.key) }, holdMs)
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

    /** One line for the capsule: "Title: text" when both exist. */
    private fun capsuleLine(item: Item): String {
        val line = when {
            item.progressMax > 0 -> "${item.title} ${item.progress * 100 / item.progressMax}%"
            item.text.isEmpty() -> item.title
            item.title.isEmpty() || item.title == item.app -> item.text
            else -> "${item.title}: ${item.text}"
        }
        return line.replace('\n', ' ').trim().take(80)
    }

    /** Short text for the Android status chip (about 7 characters show in full). */
    private fun chipText(item: Item): String = when {
        item.progressMax > 0 -> "${item.progress * 100 / item.progressMax}%"
        else -> item.title.replace('\n', ' ').trim().take(12)
    }

    /** Stable id per source notification, kept away from the service notification (id 1). */
    private fun idFor(key: String): Int = (key.hashCode() and 0x3FFFFFFF) or 0x40000000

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

    private fun isRedacted(value: String): Boolean {
        if (value.isEmpty()) return false
        val system = redactedText
        return system != null && value == system
    }
}
