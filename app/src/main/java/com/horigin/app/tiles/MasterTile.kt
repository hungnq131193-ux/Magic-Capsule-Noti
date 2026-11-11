package com.horigin.app.tiles

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.PermissionChecker
import com.horigin.app.overlay.OverlayService
import com.horigin.app.ui.MainActivity

/** Control Center tile that turns the whole island service on and off. */
class MasterTile : TileService() {

    override fun onStartListening() {
        render(OverlayService.running.value)
    }

    override fun onClick() {
        AppSettings.init(applicationContext)
        if (OverlayService.running.value) {
            AppSettings.edit { copy(masterEnabled = false) }
            OverlayService.stop(this)
            render(false)
            return
        }
        if (!PermissionChecker.canOverlay(this)) {
            openApp()
            return
        }
        AppSettings.edit { copy(masterEnabled = true) }
        render(OverlayService.start(this))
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
        /** Asks the system to re-query the tile so it mirrors the service state. */
        fun requestUpdate(context: Context) {
            try {
                requestListeningState(context, ComponentName(context, MasterTile::class.java))
            } catch (e: RuntimeException) {
                DebugLog.log("Tile", "requestListeningState failed: ${e.javaClass.simpleName}")
            }
        }
    }
}
