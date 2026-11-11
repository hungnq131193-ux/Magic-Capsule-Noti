package com.horigin.app.sources

import android.app.Notification
import android.app.NotificationManager
import android.graphics.Bitmap
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.graphics.drawable.toBitmap
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.IslandContent
import com.horigin.app.core.IslandManager
import com.horigin.app.overlay.OverlayService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Feeds the notification island. Notification content stays in RAM (IslandManager) only: nothing
 * here writes it to disk, and DebugLog calls never include titles, texts or package names.
 */
class NotifListener : NotificationListenerService() {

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
        if (!OverlayService.running.value) return
        val settings = AppSettings.state.value
        if (!settings.notifEnabled) return
        if (sbn.packageName == packageName || sbn.isOngoing) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        when (n.category) {
            Notification.CATEGORY_CALL,
            Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_SERVICE,
            -> return
        }
        val extras = n.extras
        if (extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0) return
        if (extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return

        // Only notifications that would alert the user; silent ones stay in the shade.
        val ranking = Ranking()
        if (rankingMap != null && rankingMap.getRanking(sbn.key, ranking) &&
            ranking.importance < NotificationManager.IMPORTANCE_DEFAULT
        ) {
            return
        }

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim()
        if (title.isEmpty() && text.isEmpty()) return

        IslandManager.show(
            IslandContent.Notif(
                key = sbn.key,
                icon = appIcon(sbn.packageName),
                title = title.ifEmpty { text },
                text = if (title.isEmpty()) "" else text,
                contentIntent = n.contentIntent,
            ),
            settings.notifSeconds.coerceIn(1, 30) * 1000L,
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        IslandManager.hideNotif(sbn.key)
    }

    private fun appIcon(pkg: String): Bitmap? = try {
        packageManager.getApplicationIcon(pkg).toBitmap(ICON_PX, ICON_PX)
    } catch (e: Exception) {
        null
    }

    companion object {
        private const val ICON_PX = 96
        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected
    }
}
