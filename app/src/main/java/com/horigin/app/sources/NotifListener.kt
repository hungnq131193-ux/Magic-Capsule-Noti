package com.horigin.app.sources

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.horigin.app.capsule.CapsuleMirror
import com.horigin.app.capsule.MediaCapsuleTracker
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.PermissionChecker
import com.horigin.app.tiles.MasterTile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Forwards notifications and active media playback from allowed apps to [CapsuleMirror].
 * Content is never stored on disk or written to logs.
 */
class NotifListener : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        AppSettings.init(applicationContext)
    }

    override fun onDestroy() {
        MediaCapsuleTracker.stop()
        if (instance === this) instance = null
        _connected.value = false
        scope.cancel()
        super.onDestroy()
    }

    override fun onListenerConnected() {
        instance = this
        _connected.value = true
        DebugLog.log("Notif", "listener connected")
        MasterTile.requestUpdate(applicationContext)
        scope.launch {
            AppSettings.awaitLoaded()
            MediaCapsuleTracker.start(this@NotifListener)
            reconcileActive()
        }
    }

    override fun onListenerDisconnected() {
        MediaCapsuleTracker.stop()
        if (instance === this) instance = null
        _connected.value = false
        DebugLog.log("Notif", "listener disconnected")
        MasterTile.requestUpdate(applicationContext)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        if (sbn.packageName == packageName) return
        if (AppSettings.isLoaded) {
            CapsuleMirror.onPosted(this, sbn, rankingMap)
        } else {
            scope.launch {
                AppSettings.awaitLoaded()
                CapsuleMirror.onPosted(this@NotifListener, sbn, currentRankingSafe())
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        CapsuleMirror.onRemoved(this, sbn)
    }

    private fun reconcileActive() {
        MediaCapsuleTracker.refresh(this)
        val list = try {
            activeNotifications
        } catch (_: RuntimeException) {
            null
        } ?: return
        CapsuleMirror.reconcileOngoing(this, list, currentRankingSafe())
    }

    private fun currentRankingSafe(): RankingMap? = try {
        currentRanking
    } catch (_: RuntimeException) {
        null
    }

    companion object {
        private const val REBIND_COOLDOWN_MS = 4_000L

        @Volatile
        private var instance: NotifListener? = null

        @Volatile
        private var lastRebindElapsedMs: Long = 0L

        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected

        /** Replays active ongoing notifications and playing media sessions if bound. */
        fun reconcileNow() {
            instance?.let { listener ->
                listener.scope.launch {
                    AppSettings.awaitLoaded()
                    listener.reconcileActive()
                }
            }
        }

        /**
         * Forces Android / MagicOS NotificationManagerService to rebind this listener when
         * Notification Access is granted in Settings but the service is not currently connected
         * (common after an in-place APK update or aggressive OEM background cleanup).
         */
        fun ensureBound(context: Context, force: Boolean = false) {
            if (!PermissionChecker.hasNotificationAccess(context)) return
            if (_connected.value && !force) return
            val now = SystemClock.elapsedRealtime()
            if (!force && lastRebindElapsedMs != 0L && (now - lastRebindElapsedMs) < REBIND_COOLDOWN_MS) {
                return
            }
            lastRebindElapsedMs = now
            val app = context.applicationContext
            val cn = ComponentName(app, NotifListener::class.java)
            try {
                val pm = app.packageManager
                pm.setComponentEnabledSetting(
                    cn,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
                pm.setComponentEnabledSetting(
                    cn,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP,
                )
            } catch (e: RuntimeException) {
                DebugLog.log("Notif", "component toggle failed: ${e.javaClass.simpleName}")
            }
            try {
                requestRebind(cn)
                DebugLog.log("Notif", "rebind requested (force=$force)")
            } catch (e: RuntimeException) {
                DebugLog.log("Notif", "requestRebind failed: ${e.javaClass.simpleName}")
            }
        }
    }
}
