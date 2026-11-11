package com.horigin.app.sources

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import com.horigin.app.core.AppSettings
import com.horigin.app.core.IslandContent
import com.horigin.app.core.IslandManager

/** Shows the charge island for a few seconds when the charger is plugged in or removed. */
class BatterySource(private val context: Context) {
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            if (!AppSettings.state.value.chargeEnabled) return
            val charging = intent.action == Intent.ACTION_POWER_CONNECTED
            IslandManager.show(IslandContent.Charge(read(c).first, charging), SHOW_MS)
        }
    }

    fun start() {
        if (registered) return
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        registered = true
    }

    fun stop() {
        if (!registered) return
        registered = false
        context.unregisterReceiver(receiver)
    }

    companion object {
        private const val SHOW_MS = 3000L

        /** Battery percent and whether a charger is connected, from the sticky battery broadcast. */
        fun read(context: Context): Pair<Int, Boolean> {
            val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val plugged = (sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
            val percent = if (level >= 0 && scale > 0) level * 100 / scale else 0
            return percent to plugged
        }
    }
}
