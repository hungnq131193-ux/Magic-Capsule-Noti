package com.horigin.app.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.SettingsData
import com.horigin.app.ui.MainActivity

/**
 * Keeps the process running while the glass island is in use. MagicOS freezes a background app after
 * about 3 s, which would leave an island stuck on the screen because its hide timer never runs.
 */
class GlassIslandService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification())
            }
            running = true
            // Switched off between the start request and now: stopping earlier would crash the app.
            if (!GlassIsland.usable(this, AppSettings.state.value)) stopSelf()
        } catch (e: RuntimeException) {
            DebugLog.log("Island", "foreground refused: ${e.javaClass.simpleName}")
            stopSelf()
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        GlassIsland.onConfigurationChanged()
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.island_service_channel), NotificationManager.IMPORTANCE_MIN)
                .apply { setShowBadge(false) },
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_island)
            .setContentTitle(getString(R.string.island_service_title))
            .setContentText(getString(R.string.island_service_text))
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE),
            )
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "glass_island"
        private const val NOTIFICATION_ID = 7302

        @Volatile
        private var running = false

        fun start(context: Context) {
            if (running) return
            try {
                context.startForegroundService(Intent(context, GlassIslandService::class.java))
            } catch (e: RuntimeException) {
                // Not allowed from the background yet; the next island asks again.
                DebugLog.log("Island", "service start refused: ${e.javaClass.simpleName}")
            }
        }

        /** Runs the service exactly while the glass style is on and allowed. */
        fun sync(context: Context, s: SettingsData = AppSettings.state.value) {
            if (GlassIsland.usable(context, s)) {
                start(context)
            } else {
                GlassIsland.hide(context)
                if (running) context.stopService(Intent(context, GlassIslandService::class.java))
            }
        }
    }
}
