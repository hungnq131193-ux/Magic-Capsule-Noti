package com.horigin.app.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.IBinder
import android.view.Display
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.IslandKind
import com.horigin.app.core.IslandManager
import com.horigin.app.core.PermissionChecker
import com.horigin.app.sources.BatterySource
import com.horigin.app.sources.MediaSource
import com.horigin.app.sources.NotifListener
import com.horigin.app.tiles.MasterTile
import com.horigin.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Foreground service that keeps the island overlay alive. */
class OverlayService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var window: IslandWindow? = null
    private var detector: FullscreenDetector? = null
    private var battery: BatterySource? = null
    private var detectorOn = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> IslandManager.screenOn.value = false
                Intent.ACTION_SCREEN_ON -> IslandManager.screenOn.value = true
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AppSettings.init(applicationContext)
        startInForeground()
        if (!PermissionChecker.canOverlay(this)) {
            DebugLog.log("Service", "no overlay permission, stopping")
            stopSelf()
            return
        }
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val windowContext = createDisplayContext(display)
            .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        IslandManager.screenOn.value = display.state != Display.STATE_OFF
        val island = IslandWindow(windowContext)
        if (!island.attach()) {
            stopSelf()
            return
        }
        window = island
        detector = FullscreenDetector(windowContext)
        battery = BatterySource(this).also { it.start() }
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        if (NotifListener.connected.value) MediaSource.start(applicationContext)

        scope.launch {
            AppSettings.state.collect { s ->
                IslandManager.dualEnabled.value = s.dualIsland
                if (s.hideInFullscreen != detectorOn) {
                    detectorOn = s.hideInFullscreen
                    if (detectorOn) detector?.attach() else detector?.detach()
                }
                if (!s.musicEnabled) IslandManager.hide(IslandKind.MEDIA) else MediaSource.refresh()
                if (!s.chargeEnabled) IslandManager.hide(IslandKind.CHARGE)
                if (!s.notifEnabled) IslandManager.hide(IslandKind.NOTIF)
            }
        }
        _running.value = true
        MasterTile.requestUpdate(this)
        DebugLog.log("Service", "started, sdk=${Build.VERSION.SDK_INT}")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            AppSettings.edit { copy(masterEnabled = false) }
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        window?.onConfigurationChanged()
    }

    override fun onDestroy() {
        scope.cancel()
        if (window != null) {
            try {
                unregisterReceiver(screenReceiver)
            } catch (e: IllegalArgumentException) {
                DebugLog.log("Service", "screen receiver was not registered")
            }
        }
        battery?.stop()
        MediaSource.stop()
        detector?.detach()
        window?.detach()
        window = null
        IslandManager.clear()
        _running.value = false
        MasterTile.requestUpdate(this)
        DebugLog.log("Service", "stopped")
        super.onDestroy()
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.fgs_channel), NotificationManager.IMPORTANCE_MIN)
                .apply { setShowBadge(false) },
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, OverlayService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_island)
            .setContentTitle(getString(R.string.fgs_title))
            .setContentText(getString(R.string.fgs_text))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.fgs_stop), stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val ACTION_STOP = "com.horigin.app.action.STOP"
        private const val CHANNEL_ID = "island_service"
        private const val NOTIFICATION_ID = 1

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running

        /** Returns false when the overlay permission is missing or the system refuses the start. */
        fun start(context: Context): Boolean {
            if (!PermissionChecker.canOverlay(context)) return false
            return try {
                context.startForegroundService(Intent(context, OverlayService::class.java))
                true
            } catch (e: RuntimeException) {
                DebugLog.log("Service", "start refused: ${e.javaClass.simpleName}")
                false
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayService::class.java))
        }
    }
}
