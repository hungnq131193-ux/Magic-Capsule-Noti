package com.horigin.app.tiles

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.SettingsData
import com.horigin.app.overlay.OverlayService
import com.horigin.app.sources.NoiseSource
import com.horigin.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Control Center tile bound to one boolean setting. */
abstract class SettingTile : TileService() {
    private var scope: CoroutineScope? = null

    protected abstract fun isOn(s: SettingsData): Boolean
    protected abstract fun withValue(s: SettingsData, on: Boolean): SettingsData

    /** False when switching on needs something only the app screen can do (permission, warning). */
    protected open fun canEnableHere(s: SettingsData): Boolean = true

    override fun onStartListening() {
        AppSettings.init(applicationContext)
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scope = it }
        s.launch {
            AppSettings.awaitLoaded()
            AppSettings.state.collect { render(isOn(it)) }
        }
    }

    override fun onStopListening() {
        scope?.cancel()
        scope = null
    }

    override fun onClick() {
        AppSettings.init(applicationContext)
        CoroutineScope(Dispatchers.Main.immediate).launch {
            val current = AppSettings.awaitLoaded()
            val turnOn = !isOn(current)
            if (turnOn && !canEnableHere(current)) {
                openApp()
                return@launch
            }
            AppSettings.edit { withValue(this, turnOn) }
            render(turnOn)
            // Lets a running service pick up the microphone type right after the tile is tapped.
            OverlayService.refresh(applicationContext)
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
}

class RamTile : SettingTile() {
    override fun isOn(s: SettingsData) = s.ramEnabled
    override fun withValue(s: SettingsData, on: Boolean) = s.copy(ramEnabled = on)
}

class NoiseTile : SettingTile() {
    override fun isOn(s: SettingsData) = s.dbEnabled
    override fun withValue(s: SettingsData, on: Boolean) = s.copy(dbEnabled = on)

    // The microphone permission can only be requested from the app screen.
    override fun canEnableHere(s: SettingsData) = NoiseSource.hasPermission(this)
}

class TouchLockTile : SettingTile() {
    override fun isOn(s: SettingsData) = s.touchLock
    override fun withValue(s: SettingsData, on: Boolean) = s.copy(touchLock = on)
}

class PopupBlockTile : SettingTile() {
    override fun isOn(s: SettingsData) = s.popupBlock
    override fun withValue(s: SettingsData, on: Boolean) = s.copy(popupBlock = on)

    // The warning about notifications leaving the shade must be accepted in the app first.
    override fun canEnableHere(s: SettingsData) = s.popupAck
}
