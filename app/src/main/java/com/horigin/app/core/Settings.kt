package com.horigin.app.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Every switch and appearance parameter. 0 / -1 in the size fields means "auto from the camera cutout". */
data class SettingsData(
    val masterEnabled: Boolean = false,
    val autoStart: Boolean = true,
    val musicEnabled: Boolean = true,
    val chargeEnabled: Boolean = true,
    val notifEnabled: Boolean = true,
    val dualIsland: Boolean = true,
    val notifSeconds: Int = 4,
    val hideInFullscreen: Boolean = true,
    val hideInLandscape: Boolean = true,
    val belowStatusBar: Boolean = false,
    val offsetXDp: Int = 0,
    val offsetYDp: Int = 0,
    val widthDp: Int = 0,
    val heightDp: Int = 0,
    val cornerDp: Int = -1,
)

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore("settings")

object AppSettings {
    private val kMaster = booleanPreferencesKey("master")
    private val kAutoStart = booleanPreferencesKey("auto_start")
    private val kMusic = booleanPreferencesKey("music")
    private val kCharge = booleanPreferencesKey("charge")
    private val kNotif = booleanPreferencesKey("notif")
    private val kDual = booleanPreferencesKey("dual")
    private val kNotifSeconds = intPreferencesKey("notif_seconds")
    private val kHideFullscreen = booleanPreferencesKey("hide_fullscreen")
    private val kHideLandscape = booleanPreferencesKey("hide_landscape")
    private val kBelowStatusBar = booleanPreferencesKey("below_status_bar")
    private val kOffsetX = intPreferencesKey("offset_x")
    private val kOffsetY = intPreferencesKey("offset_y")
    private val kWidth = intPreferencesKey("width")
    private val kHeight = intPreferencesKey("height")
    private val kCorner = intPreferencesKey("corner")

    // Single-threaded so edits are applied in the order they were requested.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private lateinit var store: DataStore<Preferences>
    private val loaded = CompletableDeferred<Unit>()
    private val _state = MutableStateFlow(SettingsData())
    val state: StateFlow<SettingsData> = _state

    fun init(context: Context) {
        if (::store.isInitialized) return
        store = context.applicationContext.settingsStore
        scope.launch {
            store.data.collect {
                _state.value = read(it)
                loaded.complete(Unit)
            }
        }
    }

    /** Suspends until the values on disk have been read at least once. */
    suspend fun awaitLoaded(): SettingsData {
        loaded.await()
        return _state.value
    }

    fun edit(transform: SettingsData.() -> SettingsData) {
        scope.launch {
            loaded.await()
            val next = _state.value.transform()
            _state.value = next
            store.edit { write(it, next) }
        }
    }

    private fun read(p: Preferences): SettingsData {
        val d = SettingsData()
        return SettingsData(
            masterEnabled = p[kMaster] ?: d.masterEnabled,
            autoStart = p[kAutoStart] ?: d.autoStart,
            musicEnabled = p[kMusic] ?: d.musicEnabled,
            chargeEnabled = p[kCharge] ?: d.chargeEnabled,
            notifEnabled = p[kNotif] ?: d.notifEnabled,
            dualIsland = p[kDual] ?: d.dualIsland,
            notifSeconds = p[kNotifSeconds] ?: d.notifSeconds,
            hideInFullscreen = p[kHideFullscreen] ?: d.hideInFullscreen,
            hideInLandscape = p[kHideLandscape] ?: d.hideInLandscape,
            belowStatusBar = p[kBelowStatusBar] ?: d.belowStatusBar,
            offsetXDp = p[kOffsetX] ?: d.offsetXDp,
            offsetYDp = p[kOffsetY] ?: d.offsetYDp,
            widthDp = p[kWidth] ?: d.widthDp,
            heightDp = p[kHeight] ?: d.heightDp,
            cornerDp = p[kCorner] ?: d.cornerDp,
        )
    }

    private fun write(p: MutablePreferences, s: SettingsData) {
        p[kMaster] = s.masterEnabled
        p[kAutoStart] = s.autoStart
        p[kMusic] = s.musicEnabled
        p[kCharge] = s.chargeEnabled
        p[kNotif] = s.notifEnabled
        p[kDual] = s.dualIsland
        p[kNotifSeconds] = s.notifSeconds
        p[kHideFullscreen] = s.hideInFullscreen
        p[kHideLandscape] = s.hideInLandscape
        p[kBelowStatusBar] = s.belowStatusBar
        p[kOffsetX] = s.offsetXDp
        p[kOffsetY] = s.offsetYDp
        p[kWidth] = s.widthDp
        p[kHeight] = s.heightDp
        p[kCorner] = s.cornerDp
    }
}
