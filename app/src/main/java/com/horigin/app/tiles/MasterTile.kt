package com.horigin.app.tiles

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.horigin.app.capsule.CapsuleMirror
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.PermissionChecker
import com.horigin.app.sources.NotifListener
import com.horigin.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Control Center tile that turns Magic Capsule notification forwarding on and off. */
class MasterTile : TileService() {

    override fun onStartListening() {
        DebugLog.log("Panel", "tile visible: control panel opened, or a tile refresh was requested")
        AppSettings.init(applicationContext)
        val ready = PermissionChecker.hasNotificationAccess(this) && PermissionChecker.canPostNotifications(this)
        // Opened in a fresh process, the settings are not read yet and would show their defaults.
        CoroutineScope(Dispatchers.Main.immediate).launch { render(AppSettings.awaitLoaded().capsuleEnabled && ready) }
    }

    override fun onClick() {
        AppSettings.init(applicationContext)
        val ready = PermissionChecker.hasNotificationAccess(this) && PermissionChecker.canPostNotifications(this)
        if (!ready) {
            openApp()
            return
        }
        CoroutineScope(Dispatchers.Main.immediate).launch {
            val next = !AppSettings.awaitLoaded().capsuleEnabled
            AppSettings.edit(onSaved = { if (next) NotifListener.reconcileNow() }) { copy(capsuleEnabled = next) }
            if (next) NotifListener.ensureBound(applicationContext) else CapsuleMirror.clearAll(applicationContext)
            render(next)
        }
    }

    private fun render(on: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (e: RuntimeException) {
            DebugLog.log("Tile", "open app failed: ${e.javaClass.simpleName}")
        }
    }

    companion object {
        /** Asks the system to re-query the tile so it mirrors the current state. */
        fun requestUpdate(context: Context) {
            try {
                requestListeningState(context, ComponentName(context, MasterTile::class.java))
            } catch (e: RuntimeException) {
                DebugLog.log("Tile", "requestListeningState failed: ${e.javaClass.simpleName}")
            }
        }
    }
}
