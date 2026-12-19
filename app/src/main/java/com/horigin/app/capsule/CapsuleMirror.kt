package com.horigin.app.capsule

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcelable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.graphics.drawable.toBitmap
import androidx.core.os.BundleCompat
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.PermissionChecker
import com.horigin.app.core.SettingsData
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Re-posts notifications and active media playback of allowed apps as an ongoing notification of
 * H Origin carrying HONOR Magic Capsule data and/or Android 16+ Live Update metadata.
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
    private const val MEDIA_KEY_PREFIX = "horigin:media:"
    private const val TEST_HOLD_MS = 15_000L
    private const val CHECK_DELAY_MS = 800L
    private const val SHORT_DEDUP_WINDOW_MS = 1_500L
    private const val ICON_PX = 96
    private const val BRAND_COLOR = 0xFF1F6FEB.toInt()
    private const val EXTRA_CALL_TYPE = "android.callType"

    private const val KIND_SHORT = 0
    private const val KIND_ONGOING = 1
    private const val KIND_MEDIA = 2

    private data class PostedEntry(val id: Int, val pkg: String, val kind: Int)
    private data class StampHash(val hash: Int, val atMs: Long)

    private class Item(
        val key: String,
        val pkg: String,
        val app: String,
        val title: String,
        val text: String,
        val icon: Bitmap,
        val contentIntent: PendingIntent?,
        val ongoing: Boolean,
        val kind: Int,
        val progress: Int,
        val progressMax: Int,
        val indeterminate: Boolean,
        val hasChronometer: Boolean,
        val countDown: Boolean,
        val whenMs: Long,
    )

    private val main = Handler(Looper.getMainLooper())

    /** Content fingerprint per source key so unchanged updates do not re-flash the capsule. */
    private val lastHash = HashMap<String, StampHash>()

    /** Currently posted capsule notifications keyed by source key. */
    private val activeByKey = HashMap<String, PostedEntry>()

    private val _status = kotlinx.coroutines.flow.MutableStateFlow("")
    val status: kotlinx.coroutines.flow.StateFlow<String> = _status

    private val _postedCount = kotlinx.coroutines.flow.MutableStateFlow(0)
    val postedCount: kotlinx.coroutines.flow.StateFlow<Int> = _postedCount

    fun onPosted(
        context: Context,
        sbn: StatusBarNotification,
        rankingMap: NotificationListenerService.RankingMap?,
    ) {
        val s = AppSettings.state.value
        if (!s.capsuleEnabled) return
        val n = sbn.notification ?: return
        val extras = n.extras

        // Media playback notifications route to MediaCapsuleTracker regardless of ongoing/category flags.
        if (extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
            n.category == Notification.CATEGORY_TRANSPORT
        ) {
            MediaCapsuleTracker.onMediaNotification(context, sbn)
            return
        }

        if (!CapsulePolicy.isAppAllowed(sbn.packageName, context.packageName, s.capsuleAllApps, s.capsuleApps)) {
            return
        }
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
                minShortImportance = NotificationManager.IMPORTANCE_LOW,
            )
        ) {
            return
        }

        val app = appLabel(context, sbn.packageName)
        val (rawTitle, rawBody) = extractNotificationText(n, extras)
        @Suppress("DEPRECATION")
        val hasCustomView = n.contentView != null || n.bigContentView != null
        if (rawTitle.isEmpty() && rawBody.isEmpty() && !hasProgress && !hasChronometer && !hasCustomView) {
            return
        }

        val hide = (s.capsuleHideText && !sbn.isOngoing) ||
            CapsulePolicy.isSensitivePlaceholder(rawTitle, redactedText) ||
            CapsulePolicy.isSensitivePlaceholder(rawBody, redactedText)
        val (resolvedTitle, resolvedBody) = if (hide) {
            context.getString(R.string.capsule_hidden_title) to context.getString(R.string.capsule_hidden_text)
        } else {
            CapsulePolicy.resolveTextFields(
                app = app,
                title = rawTitle,
                body = rawBody,
                fallbackNewNotif = context.getString(R.string.capsule_hidden_title),
            )
        }

        val item = Item(
            key = sbn.key,
            pkg = sbn.packageName,
            app = app.ifEmpty { resolvedTitle },
            title = resolvedTitle,
            text = resolvedBody,
            icon = resolveIcon(context, sbn.packageName, n, preferLargeIcon = false),
            contentIntent = n.contentIntent,
            ongoing = sbn.isOngoing,
            kind = if (sbn.isOngoing) KIND_ONGOING else KIND_SHORT,
            progress = extras.getInt(Notification.EXTRA_PROGRESS, 0).coerceIn(0, maxOf(max, 0)),
            progressMax = maxOf(max, 0),
            indeterminate = indeterminate,
            hasChronometer = hasChronometer,
            countDown = countDown,
            whenMs = n.`when`,
        )

        val now = System.currentTimeMillis()
        val hash = listOf(
            item.title,
            item.text,
            item.progress,
            item.progressMax,
            item.indeterminate,
            item.hasChronometer,
            if (item.ongoing) item.whenMs else 0L,
        ).hashCode()
        val prev = lastHash[sbn.key]
        if (prev != null && prev.hash == hash) {
            if (item.ongoing || (now - prev.atMs) < SHORT_DEDUP_WINDOW_MS) return
        }
        lastHash[sbn.key] = StampHash(hash, now)
        post(context, item, s)
    }

    /** Posts or updates an ongoing Magic Capsule for an actively playing media session. */
    fun postMedia(
        context: Context,
        pkg: String,
        songTitle: String,
        artist: String,
        artwork: Bitmap?,
        sessionIntent: PendingIntent?,
        fallbackNotif: Notification? = null,
    ) {
        val s = AppSettings.state.value
        if (!s.capsuleEnabled || !s.capsuleMusicEnabled) return
        if (!CapsulePolicy.isAppAllowed(pkg, context.packageName, s.capsuleAllApps, s.capsuleApps)) return

        val app = appLabel(context, pkg)
        val (title, subtitle) = CapsulePolicy.formatMediaText(
            songTitle = songTitle,
            artist = artist,
            appName = app,
            fallbackTitle = context.getString(R.string.capsule_music_playing),
        )
        val key = MEDIA_KEY_PREFIX + pkg
        val hash = listOf(title, subtitle, artwork != null).hashCode()
        if (lastHash[key]?.hash == hash && key in activeByKey) return
        lastHash[key] = StampHash(hash, System.currentTimeMillis())

        val icon = scaleBitmapSafe(artwork) ?: resolveIcon(context, pkg, fallbackNotif, preferLargeIcon = true)
        val item = Item(
            key = key,
            pkg = pkg,
            app = app.ifEmpty { subtitle },
            title = title,
            text = subtitle,
            icon = icon,
            contentIntent = sessionIntent,
            ongoing = true,
            kind = KIND_MEDIA,
            progress = 0,
            progressMax = 0,
            indeterminate = false,
            hasChronometer = false,
            countDown = false,
            whenMs = 0L,
        )
        post(context, item, s)
    }

    fun hasActiveMedia(pkg: String): Boolean = (MEDIA_KEY_PREFIX + pkg) in activeByKey

    fun cancelMedia(context: Context, pkg: String) {
        val key = MEDIA_KEY_PREFIX + pkg
        lastHash.remove(key)
        val entry = activeByKey.remove(key) ?: return
        context.getSystemService(NotificationManager::class.java).cancel(entry.id)
    }

    /** Restores active ongoing activities (timers, calls, downloads, navigation) on listener connect. */
    fun reconcileOngoing(
        context: Context,
        activeList: Array<StatusBarNotification>,
        rankingMap: NotificationListenerService.RankingMap?,
    ) {
        val s = AppSettings.state.value
        if (!s.capsuleEnabled) return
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

    fun onRemoved(context: Context, sbn: StatusBarNotification) {
        if (sbn.packageName == context.packageName) return
        val n = sbn.notification
        if (n != null && (n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
                n.category == Notification.CATEGORY_TRANSPORT)
        ) {
            MediaCapsuleTracker.refresh(context)
        }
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

    /** Cancels capsules belonging to apps that are no longer allowed. */
    fun pruneApps(context: Context, allApps: Boolean, allowedApps: Set<String>) {
        if (allApps) return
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

    /** Cancels active capsules of a specific kind when toggled off. */
    fun clearByKind(context: Context, ongoing: Boolean = false, short: Boolean = false, media: Boolean = false) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val it = activeByKey.entries.iterator()
        while (it.hasNext()) {
            val (key, entry) = it.next()
            val match = (short && entry.kind == KIND_SHORT) ||
                (ongoing && entry.kind == KIND_ONGOING) ||
                (media && entry.kind == KIND_MEDIA)
            if (match && key != TEST_KEY) {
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
            icon = resolveIcon(context, context.packageName, null, preferLargeIcon = false),
            contentIntent = null,
            ongoing = false,
            kind = KIND_SHORT,
            progress = 0,
            progressMax = 0,
            indeterminate = false,
            hasChronometer = false,
            countDown = false,
            whenMs = 0L,
        )
        post(context, item, AppSettings.state.value, TEST_HOLD_MS)
    }

    private fun post(context: Context, item: Item, s: SettingsData, forcedHoldMs: Long? = null) {
        if (!PermissionChecker.canPostNotifications(context)) {
            _status.value = stamp(context.getString(R.string.capsule_diag_no_post))
            return
        }
        val nm = context.getSystemService(NotificationManager::class.java)
        ensureChannel(context, nm)
        val id = CapsulePolicy.notificationIdFor(item.key)
        val holdMs = forcedHoldMs ?: if (item.ongoing) null else s.capsuleSeconds.coerceIn(3, 60) * 1000L
        val useChrono = item.ongoing && item.hasChronometer && item.whenMs > 0L
        val effectiveWhen = if (useChrono) item.whenMs else System.currentTimeMillis()

        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_island)
            .setContentTitle(item.title)
            .setContentText(item.text)
            .setSubText(item.app)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setLocalOnly(true)
            .setShowWhen(true)
            .setWhen(effectiveWhen)
            .setCategory(Notification.CATEGORY_STATUS)
            .setGroup(GROUP_PREFIX + id)
            .setLargeIcon(Icon.createWithBitmap(item.icon))
            .setContentIntent(openIntent(context, item, id))
        if (useChrono) {
            builder.setUsesChronometer(true)
            builder.setChronometerCountDown(item.countDown)
        }
        if (item.text.length > 40) builder.setStyle(Notification.BigTextStyle().bigText(item.text))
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
        activeByKey[item.key] = PostedEntry(id = id, pkg = item.pkg, kind = item.kind)
        if (item.key != TEST_KEY) _postedCount.value += 1
        if (holdMs != null) {
            main.postDelayed({
                lastHash.remove(item.key)
                activeByKey.remove(item.key)
            }, holdMs)
        }
        DebugLog.log("Capsule", "posted kind=${item.kind} mode=$mode honor=${honorTag(honor)}")
        main.postDelayed({ _status.value = describe(context, nm, id, mode, honor) }, CHECK_DELAY_MS)
    }

    /**
     * Extracts `(title, body)` across MessagingStyle (`EXTRA_MESSAGES`), BigTextStyle, InboxStyle
     * (`EXTRA_TEXT_LINES`), standard notifications and `tickerText`.
     */
    private fun extractNotificationText(n: Notification, extras: Bundle): Pair<String, String> {
        var msgSender = ""
        var msgBody = ""
        val messages = try {
            BundleCompat.getParcelableArray(extras, Notification.EXTRA_MESSAGES, Parcelable::class.java)
        } catch (_: RuntimeException) {
            null
        }
        val latest = messages?.lastOrNull() as? Bundle
        if (latest != null) {
            msgBody = text(latest, "text")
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
        val rawTitle = when {
            convTitle.isNotEmpty() && msgSender.isNotEmpty() && convTitle != msgSender -> "$convTitle · $msgSender"
            msgSender.isNotEmpty() -> msgSender
            else -> text(extras, Notification.EXTRA_TITLE).ifEmpty { text(extras, Notification.EXTRA_TITLE_BIG) }
        }

        val inboxLast = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.lastOrNull()?.toString().orEmpty().trim()
        val rawBody = msgBody
            .ifEmpty { text(extras, Notification.EXTRA_BIG_TEXT) }
            .ifEmpty { inboxLast }
            .ifEmpty { text(extras, Notification.EXTRA_TEXT) }
            .ifEmpty { text(extras, Notification.EXTRA_SUB_TEXT) }
            .ifEmpty { text(extras, Notification.EXTRA_SUMMARY_TEXT) }
            .ifEmpty { n.tickerText?.toString().orEmpty().trim() }

        return rawTitle to rawBody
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
    } catch (_: Exception) {
        ""
    }

    /** Guarantees a non-null 96x96 ARGB_8888 Bitmap so HONOR `image_text` capsules always have an icon. */
    private fun resolveIcon(
        context: Context,
        pkg: String,
        n: Notification?,
        preferLargeIcon: Boolean,
    ): Bitmap {
        val candidates = if (preferLargeIcon) {
            listOf(
                { iconToBitmap(context, n?.getLargeIcon()) },
                { pkgIconBitmap(context, pkg) },
                { iconToBitmap(context, n?.smallIcon) },
            )
        } else {
            listOf(
                { pkgIconBitmap(context, pkg) },
                { iconToBitmap(context, n?.getLargeIcon()) },
                { iconToBitmap(context, n?.smallIcon) },
            )
        }
        for (attempt in candidates) {
            val bmp = attempt()
            if (bmp != null) return bmp
        }
        return pkgIconBitmap(context, context.packageName)
            ?: Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
    }

    private fun pkgIconBitmap(context: Context, pkg: String): Bitmap? = try {
        context.packageManager.getApplicationIcon(pkg).toBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
    } catch (_: Exception) {
        null
    }

    private fun iconToBitmap(context: Context, icon: Icon?): Bitmap? = try {
        icon?.loadDrawable(context)?.toBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
    } catch (_: Exception) {
        null
    }

    private fun scaleBitmapSafe(src: Bitmap?): Bitmap? {
        if (src == null || src.isRecycled || src.width <= 0 || src.height <= 0) return null
        return try {
            val argb = if (src.config == Bitmap.Config.ARGB_8888) src else src.copy(Bitmap.Config.ARGB_8888, false)
            if (argb == null) null else Bitmap.createScaledBitmap(argb, ICON_PX, ICON_PX, true)
        } catch (_: Exception) {
            null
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
