package com.horigin.app.sources

import android.app.NotificationManager
import android.os.UserManager
import android.service.notification.NotificationListenerService
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog

/**
 * Banners belong to the phone since 0.8.7. This only gives back the ones that 0.8.5 and 0.8.6 had
 * turned off at the user's request; it can go once nobody updates from those versions.
 */
object BannerGuard {
    fun restoreAll(listener: NotificationListenerService) {
        val keys = AppSettings.state.value.loweredChannels
        if (keys.isEmpty()) return
        val profiles = try {
            listener.getSystemService(UserManager::class.java).userProfiles
        } catch (_: RuntimeException) {
            emptyList()
        }
        for (key in keys) {
            val (pkg, userId, channelId) = key.split('|', limit = 3).takeIf { it.size == 3 } ?: continue
            val user = profiles.firstOrNull { it.hashCode().toString() == userId } ?: continue
            try {
                val channel = listener.getNotificationChannels(pkg, user).firstOrNull { it.id == channelId }
                // Anything but the level we had set is the user's own choice.
                if (channel?.importance == NotificationManager.IMPORTANCE_DEFAULT) {
                    channel.importance = NotificationManager.IMPORTANCE_HIGH
                    listener.updateNotificationChannel(pkg, user, channel)
                }
                AppSettings.edit { copy(loweredChannels = loweredChannels - key) }
                DebugLog.log("Banner", "restored")
            } catch (e: RuntimeException) {
                DebugLog.log("Banner", "restore failed: ${e.javaClass.simpleName}")
            }
        }
    }
}
