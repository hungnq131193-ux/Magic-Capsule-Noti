package com.horigin.app.sources

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.graphics.Bitmap
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.graphics.drawable.toBitmap
import androidx.core.os.BundleCompat
import com.horigin.app.R
import com.horigin.app.capsule.CapsuleMirror
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.IslandContent
import com.horigin.app.core.IslandKind
import com.horigin.app.core.IslandManager
import com.horigin.app.core.SettingsData
import com.horigin.app.overlay.OverlayService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Feeds the notification, call and transfer-progress islands. Notification content stays in RAM
 * (IslandManager) only: nothing here writes it to disk, and DebugLog calls never include titles,
 * texts or package names.
 */
class NotifListener : NotificationListenerService() {
    /** Keys this app cancelled itself (popup blocking), so their removal must not hide the island. */
    private val selfCancelled = HashSet<String>()

    /** Progress notifications already announced as finished, to avoid repeating "done". */
    private val completed = HashSet<String>()

    override fun onListenerConnected() {
        _connected.value = true
        DebugLog.log("Notif", "listener connected")
        if (OverlayService.running.value) MediaSource.start(applicationContext)
    }

    override fun onListenerDisconnected() {
        _connected.value = false
        DebugLog.log("Notif", "listener disconnected")
        MediaSource.stop()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        // The real capsule works on its own, even while the overlay island is switched off.
        if (sbn.packageName != packageName) CapsuleMirror.onPosted(this, sbn, rankingMap)
        if (!OverlayService.running.value) return
        if (sbn.packageName == packageName) return
        val n = sbn.notification ?: return
        val s = AppSettings.state.value
        val extras = n.extras

        // "Apps not shown on the island" applies to every kind of island this listener feeds.
        if (sbn.packageName in s.notifBlockedApps) {
            DebugLog.log("Notif", "skip: app is in the hidden list (${s.notifBlockedApps.size} apps)")
            return
        }

        if (isCall(n)) {
            if (s.callEnabled) {
                val call = callContent(sbn, n)
                val before = IslandManager.current(IslandKind.CALL) as? IslandContent.Call
                IslandManager.show(call)
                // A new incoming call opens its card straight away (caller, Decline, Answer); once it
                // is answered the card closes (and the island steps aside if "hide in calls" is on).
                if (call.incoming && (before == null || before.key != call.key || !before.incoming)) {
                    IslandManager.setExpanded(true)
                } else if (!call.incoming && before?.incoming == true) {
                    IslandManager.setExpanded(false)
                }
                DebugLog.log("Call", "notification incoming=${call.incoming} answer=${call.answer != null} " +
                    "decline=${call.decline != null} hangUp=${call.hangUp != null}")
            }
            return
        }
        if (extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return

        val max = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        if (max > 0) {
            val indeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
            if (!indeterminate && s.progressEnabled) {
                onProgress(sbn, extras.getInt(Notification.EXTRA_PROGRESS, 0) * 100L / max)
            }
            return
        }

        // Diagnostics below record only which rule applied, never the app or the content.
        val watched = s.popupBlock && sbn.packageName in s.popupApps
        if (sbn.isOngoing) {
            if (watched) DebugLog.log("Popup", "skip: ongoing")
            return
        }
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) {
            if (watched) DebugLog.log("Popup", "skip: group summary")
            return
        }
        when (n.category) {
            Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_SERVICE,
            -> {
                if (watched) DebugLog.log("Popup", "skip: category")
                return
            }
        }
        // Only notifications that would alert the user; silent ones stay in the shade.
        val ranking = Ranking()
        if (rankingMap != null && rankingMap.getRanking(sbn.key, ranking) &&
            ranking.importance < NotificationManager.IMPORTANCE_DEFAULT
        ) {
            if (watched) DebugLog.log("Popup", "skip: silent (importance ${ranking.importance})")
            return
        }

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim()
        if (title.isEmpty() && text.isEmpty()) {
            if (watched) DebugLog.log("Popup", "skip: no title/text")
            return
        }

        // Android 15+ replaces the content of notifications it considers sensitive (one-time codes
        // and similar) with a placeholder before handing them to apps like this one. Showing that
        // placeholder as if it were the message is misleading, so say what happened instead.
        val hidden = isRedacted(title) || isRedacted(text)
        if (hidden) DebugLog.log("Notif", "content hidden by the system (sensitive notification)")

        val block = shouldBlockPopup(s, sbn)
        if (watched && !block) {
            DebugLog.log("Popup", "skip: ack=${s.popupAck} clearable=${sbn.isClearable}")
        }
        if (s.popupBlock && !watched) DebugLog.log("Popup", "notification from an app that is not selected (selected apps: ${s.popupApps.size})")
        if (!block && !s.notifEnabled) return

        val content = IslandContent.Notif(
            key = sbn.key,
            icon = appIcon(sbn.packageName),
            title = if (hidden) getString(R.string.notif_hidden_title) else title.ifEmpty { text },
            text = if (hidden) getString(R.string.notif_hidden_text) else if (title.isEmpty()) "" else text,
            contentIntent = n.contentIntent,
            app = appLabel(sbn.packageName),
        )
        IslandManager.show(content, s.notifSeconds.coerceIn(1, 30) * 1000L)

        if (block) {
            // Removing the notification is the only way a normal app can suppress another app's
            // heads-up popup. The content stays reachable from the island's recent list (RAM only).
            selfCancelled.add(sbn.key)
            IslandManager.addRecent(content)
            try {
                cancelNotification(sbn.key)
                DebugLog.log("Popup", "shown on island and removed from shade")
            } catch (e: RuntimeException) {
                selfCancelled.remove(sbn.key)
                DebugLog.log("Notif", "cancel failed: ${e.javaClass.simpleName}")
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        val key = sbn.key
        if (selfCancelled.remove(key)) return
        CapsuleMirror.onRemoved(this, sbn)
        IslandManager.hideNotif(key)
        IslandManager.hideIfKey(IslandKind.CALL, key)
        completed.remove(key)
        val progress = IslandManager.current(IslandKind.PROGRESS) as? IslandContent.Progress
        if (progress != null && progress.key == key && !progress.done) {
            IslandManager.show(progress.copy(percent = 100, done = true), DONE_MS)
        }
    }

    /** Popup blocking never touches calls, ongoing or system notifications (filtered before / here). */
    private fun shouldBlockPopup(s: SettingsData, sbn: StatusBarNotification): Boolean =
        s.popupBlock && s.popupAck &&
            sbn.packageName in s.popupApps &&
            sbn.isClearable &&
            sbn.packageName !in SYSTEM_PACKAGES

    private fun onProgress(sbn: StatusBarNotification, percentLong: Long) {
        val percent = percentLong.coerceIn(0, 100).toInt()
        val title = sbn.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val content = IslandContent.Progress(sbn.key, appIcon(sbn.packageName), title, percent, done = percent >= 100)
        if (content.done) {
            if (completed.add(sbn.key)) IslandManager.show(content, DONE_MS)
        } else {
            completed.remove(sbn.key)
            IslandManager.show(content)
        }
    }

    private fun isCall(n: Notification): Boolean =
        n.category == Notification.CATEGORY_CALL ||
            n.extras.getString(Notification.EXTRA_TEMPLATE) == CALL_STYLE_TEMPLATE ||
            n.extras.getInt(EXTRA_CALL_TYPE, 0) in 1..3

    private fun callContent(sbn: StatusBarNotification, n: Notification): IslandContent.Call {
        val extras = n.extras
        fun intent(key: String): PendingIntent? = try {
            BundleCompat.getParcelable(extras, key, PendingIntent::class.java)
        } catch (e: RuntimeException) {
            null
        }
        // CallStyle intents first: they work whatever language the buttons are labelled in.
        var answer = intent(EXTRA_ANSWER_INTENT)
        var decline = intent(EXTRA_DECLINE_INTENT)
        var hangUp = intent(EXTRA_HANG_UP_INTENT)
        // Apps that do not use CallStyle: recognise their call buttons by label (buttons only,
        // never the message text). Reply-style buttons with text input are skipped.
        val unknown = ArrayList<IslandContent.CallAction>()
        for (a in n.actions.orEmpty()) {
            val pi = a.actionIntent ?: continue
            if (a.remoteInputs != null) continue
            val label = a.title?.toString().orEmpty()
            when (callActionKind(label)) {
                ACTION_ANSWER -> if (answer == null) answer = pi
                ACTION_DECLINE -> if (decline == null) decline = pi
                ACTION_END -> if (hangUp == null) hangUp = pi
                else -> if (label.isNotBlank()) unknown.add(IslandContent.CallAction(label, pi))
            }
        }
        val chronometer = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) &&
            !extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false)
        // android.callType: 1 incoming, 2 ongoing, 3 screening. Without it: an Answer button and no
        // Hang-up button means it is still ringing.
        val callType = extras.getInt(EXTRA_CALL_TYPE, 0)
        val incoming = callType == 1 || (callType == 0 && answer != null && hangUp == null && !chronometer)
        val person = try {
            BundleCompat.getParcelable(extras, EXTRA_CALL_PERSON, android.app.Person::class.java)
        } catch (e: RuntimeException) {
            null
        }
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val name = person?.name?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: title
        val avatar = (person?.icon ?: n.getLargeIcon())?.let { iconBitmap(it) }
        return IslandContent.Call(
            key = sbn.key,
            icon = appIcon(sbn.packageName),
            name = name.take(120),
            subtitle = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim(),
            sinceMs = if (chronometer && n.`when` > 0 && !incoming) n.`when` else null,
            answer = answer,
            decline = decline,
            hangUp = hangUp,
            otherActions = if (answer == null && decline == null && hangUp == null) unknown.take(3) else emptyList(),
            incoming = incoming,
            avatar = avatar,
            app = appLabel(sbn.packageName),
            contentIntent = n.contentIntent,
        )
    }

    private fun callActionKind(label: String): Int {
        val t = label.trim().lowercase()
        return when {
            listOf("decline", "reject", "từ chối").any { t.contains(it) } -> ACTION_DECLINE
            listOf("hang up", "end call", "kết thúc", "cúp máy", "ngắt").any { t.contains(it) } -> ACTION_END
            listOf("answer", "accept", "trả lời", "chấp nhận", "nghe", "nhận").any { t.contains(it) } -> ACTION_ANSWER
            else -> 0
        }
    }

    private fun iconBitmap(icon: android.graphics.drawable.Icon): Bitmap? = try {
        icon.loadDrawable(this)?.toBitmap(ICON_PX, ICON_PX)
    } catch (e: Exception) {
        null
    }

    /** The placeholder text the system puts in place of sensitive notification content. */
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
        return (system != null && value == system) || REDACTED_FALLBACKS.any { value.equals(it, ignoreCase = true) }
    }

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        ""
    }

    private fun appIcon(pkg: String): Bitmap? = try {
        packageManager.getApplicationIcon(pkg).toBitmap(ICON_PX, ICON_PX)
    } catch (e: Exception) {
        null
    }

    companion object {
        private const val ICON_PX = 96
        private const val DONE_MS = 2000L
        private const val CALL_STYLE_TEMPLATE = "android.app.Notification\$CallStyle"

        // Literal keys of Notification.EXTRA_*_INTENT (API 31) so API 30 needs no special casing.
        private const val EXTRA_ANSWER_INTENT = "android.answerIntent"
        private const val EXTRA_DECLINE_INTENT = "android.declineIntent"
        private const val EXTRA_HANG_UP_INTENT = "android.hangUpIntent"
        private const val EXTRA_CALL_TYPE = "android.callType"
        private const val EXTRA_CALL_PERSON = "android.callPerson"
        private const val ACTION_ANSWER = 1
        private const val ACTION_DECLINE = 2
        private const val ACTION_END = 3

        // Used when the system string cannot be read: the English and Vietnamese placeholders.
        private val REDACTED_FALLBACKS = listOf(
            "Sensitive notification content hidden",
            "Đã ẩn nội dung thông báo nhạy cảm",
            "Nội dung thông báo nhạy cảm đã bị ẩn",
        )

        private val SYSTEM_PACKAGES = setOf("android", "com.android.systemui", "com.android.settings")

        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected
    }
}
