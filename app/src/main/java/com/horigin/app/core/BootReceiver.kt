package com.horigin.app.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.horigin.app.overlay.OverlayService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Restarts the island after a reboot (if the user allows it) and after the app is updated. */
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
                val wanted = s.masterEnabled && (s.autoStart || action == Intent.ACTION_MY_PACKAGE_REPLACED)
                if (wanted) {
                    val started = OverlayService.start(app)
                    DebugLog.log("Boot", "restart after $action: $started")
                }
            } finally {
                pending.finish()
            }
        }
    }
}
