package com.horigin.app.sources

import android.app.NotificationChannel
import android.app.NotificationManager
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.IntentSender
import android.os.UserHandle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.horigin.app.capsule.CapsuleMirror
import com.horigin.app.capsule.CapsulePolicy
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Finds channels whose pop-up banner only repeats the capsule, and can turn those banners off.
 *
 * Android lets a notification listener change another app's channel only when the listener app has
 * a companion-device link, so the automatic way needs the user to link a Bluetooth device once.
 * Without the link the user turns each banner off on the system page opened from the app.
 * Channels that ever carried a call or an alarm are left alone: their banner has the buttons.
 */
object BannerGuard {
    class Banner(val key: String, val pkg: String, val app: String, val channelId: String, val channelName: String)

    private val _banners = MutableStateFlow<List<Banner>>(emptyList())

    /** Channels seen since the app started that still pop up banners. */
    val banners: StateFlow<List<Banner>> = _banners

    private fun keyOf(pkg: String, user: UserHandle, channelId: String) = "$pkg|${user.hashCode()}|$channelId"

    fun onPosted(
        listener: NotificationListenerService,
        sbn: StatusBarNotification,
        rankingMap: NotificationListenerService.RankingMap?,
    ) {
        val s = AppSettings.state.value
        if (!s.capsuleEnabled || !s.capsuleShortEnabled) return
        if (!CapsulePolicy.isAppAllowed(
                sbn.packageName, listener.packageName, s.capsuleAllApps, s.capsuleApps, s.capsuleBlockedApps,
            )
        ) {
            return
        }
        val ranking = NotificationListenerService.Ranking()
        if (rankingMap?.getRanking(sbn.key, ranking) != true) return
        val channel = ranking.channel ?: return
        val n = sbn.notification ?: return
        val key = keyOf(sbn.packageName, sbn.user, channel.id)
        val callType = n.extras.getInt("android.callType", 0)
        val fullScreen = n.fullScreenIntent != null

        if (CapsulePolicy.isUrgent(n.category, callType, fullScreen)) {
            if (key !in s.urgentChannels) AppSettings.edit { copy(urgentChannels = urgentChannels + key) }
            if (key in s.loweredChannels) setBanner(listener, sbn.packageName, sbn.user, channel, key, on = true)
            remove(key)
            return
        }
        if (sbn.isOngoing ||
            !CapsulePolicy.mayHideBanner(channel.importance, n.category, callType, fullScreen, key in s.urgentChannels)
        ) {
            remove(key)
            return
        }
        // The user turned this banner back on in Settings after we had turned it off: respect that.
        if (key in s.loweredChannels) return
        if (s.bannerAuto && isLinked(listener)) {
            // Remember first, change second: a crash in between must not lose the original state.
            AppSettings.edit(onSaved = {
                if (!setBanner(listener, sbn.packageName, sbn.user, channel, key, on = false)) {
                    AppSettings.edit { copy(loweredChannels = loweredChannels - key) }
                }
            }) { copy(loweredChannels = loweredChannels + key) }
            remove(key)
        } else if (_banners.value.none { it.key == key }) {
            val app = CapsuleMirror.resolveAppLabel(listener, sbn.packageName, n).ifEmpty { sbn.packageName }
            _banners.value += Banner(key, sbn.packageName, app, channel.id, channel.name?.toString().orEmpty())
        }
    }

    private fun remove(key: String) {
        if (_banners.value.any { it.key == key }) _banners.value = _banners.value.filter { it.key != key }
    }

    private fun setBanner(
        listener: NotificationListenerService,
        pkg: String,
        user: UserHandle,
        known: NotificationChannel?,
        key: String,
        on: Boolean,
    ): Boolean = try {
        val id = key.substringAfter('|').substringAfter('|')
        val channel = listener.getNotificationChannels(pkg, user).firstOrNull { it.id == id } ?: known
        val from = if (on) NotificationManager.IMPORTANCE_DEFAULT else NotificationManager.IMPORTANCE_HIGH
        // Only undo or change what is still in the expected state; anything else is the user's choice.
        if (channel != null && (if (on) channel.importance == from else channel.importance >= from)) {
            channel.importance = if (on) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT
            listener.updateNotificationChannel(pkg, user, channel)
        }
        if (on) AppSettings.edit { copy(loweredChannels = loweredChannels - key) }
        DebugLog.log("Banner", if (on) "restored" else "hidden")
        true
    } catch (e: RuntimeException) {
        DebugLog.log("Banner", "change failed: ${e.javaClass.simpleName}")
        false
    }

    /** Gives every banner back. Returns false when some could not be restored yet. */
    fun restoreAll(listener: NotificationListenerService?): Boolean {
        val keys = AppSettings.state.value.loweredChannels
        if (keys.isEmpty()) return true
        if (listener == null) return false
        val profiles = try {
            listener.getSystemService(android.os.UserManager::class.java).userProfiles
        } catch (_: RuntimeException) {
            emptyList()
        }
        return keys.map { key ->
            val pkg = key.substringBefore('|')
            val userId = key.substringAfter('|').substringBefore('|')
            val user = profiles.firstOrNull { it.hashCode().toString() == userId }
            user != null && setBanner(listener, pkg, user, null, key, on = true)
        }.all { it }
    }

    @Suppress("DEPRECATION")
    fun isLinked(context: Context): Boolean = try {
        context.getSystemService(CompanionDeviceManager::class.java)?.associations?.isNotEmpty() == true
    } catch (_: RuntimeException) {
        false
    }

    /** Asks the system to show its "choose a nearby device" dialog. */
    @Suppress("DEPRECATION")
    fun link(context: Context, onDialog: (IntentSender) -> Unit, onFailed: () -> Unit) {
        val manager = context.getSystemService(CompanionDeviceManager::class.java) ?: return onFailed()
        val request = AssociationRequest.Builder().addDeviceFilter(BluetoothDeviceFilter.Builder().build()).build()
        try {
            manager.associate(
                request,
                object : CompanionDeviceManager.Callback() {
                    @Deprecated("Called on all versions; newer ones route onAssociationPending here")
                    override fun onDeviceFound(sender: IntentSender) = onDialog(sender)

                    override fun onFailure(error: CharSequence?) = onFailed()
                },
                null,
            )
        } catch (e: RuntimeException) {
            DebugLog.log("Banner", "link failed: ${e.javaClass.simpleName}")
            onFailed()
        }
    }
}
