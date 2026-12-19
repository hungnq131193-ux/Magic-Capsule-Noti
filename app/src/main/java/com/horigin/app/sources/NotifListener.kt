package com.horigin.app.sources

import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.horigin.app.capsule.CapsuleMirror
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.PermissionChecker
import com.horigin.app.tiles.MasterTile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Forwards notifications from user-selected apps to [CapsuleMirror] so the system Magic Capsule
 * or Android Live Update chip displays them. Content is never stored on disk or written to logs.
 */
class NotifListener : NotificationListenerService() {

    override fun onCreate() {
        super.onCreate()
        AppSettings.init(applicationContext)
    }

    override fun onListenerConnected() {
        instance = this
        _connected.value = true
        DebugLog.log("Notif", "listener connected")
        MasterTile.requestUpdate(applicationContext)
        reconcileActiveOngoing()
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        _connected.value = false
        DebugLog.log("Notif", "listener disconnected")
        MasterTile.requestUpdate(applicationContext)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        if (sbn.packageName != packageName) {
            CapsuleMirror.onPosted(this, sbn, rankingMap)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        CapsuleMirror.onRemoved(this, sbn)
    }

    private fun reconcileActiveOngoing() {
        val list = try {
            activeNotifications
        } catch (e: RuntimeException) {
            null
        } ?: return
        val ranking = try {
            currentRanking
        } catch (e: RuntimeException) {
            null
        }
        CapsuleMirror.reconcileOngoing(this, list, ranking)
    }

    companion object {
        @Volatile
        private var instance: NotifListener? = null

        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected

        /** Replays currently active ongoing notifications for selected apps if the listener is bound. */
        fun reconcileNow() {
            instance?.reconcileActiveOngoing()
        }

        /** Requests the system to rebind this listener if permission is granted but not yet connected. */
        fun ensureBound(context: Context) {
            if (_connected.value || !PermissionChecker.hasNotificationAccess(context)) return
            try {
                requestRebind(ComponentName(context, NotifListener::class.java))
            } catch (e: RuntimeException) {
                DebugLog.log("Notif", "requestRebind failed: ${e.javaClass.simpleName}")
            }
        }
    }
}
