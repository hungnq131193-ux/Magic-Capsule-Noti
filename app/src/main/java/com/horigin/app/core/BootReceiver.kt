package com.horigin.app.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.horigin.app.sources.NotifListener
import com.horigin.app.tiles.MasterTile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Nudges the system to rebind NotificationListenerService after a reboot or in-place APK update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        val app = context.applicationContext
        AppSettings.init(app)
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val s = AppSettings.awaitLoaded()
                if (s.capsuleEnabled) {
                    com.horigin.app.capsule.IslandExtras.restore(app)
                    if (PermissionChecker.hasNotificationAccess(app)) {
                        NotifListener.ensureBound(app)
                        DebugLog.log("Boot", "rebind requested after $action")
                    }
                }
                MasterTile.requestUpdate(app)
            } finally {
                pending.finish()
            }
        }
    }
}
