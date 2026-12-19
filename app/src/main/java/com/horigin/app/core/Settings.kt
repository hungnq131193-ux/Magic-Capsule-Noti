package com.horigin.app.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Magic Capsule & app theme configuration persisted in DataStore. */
data class SettingsData(
    /** Master switch: re-post picked apps' notifications for HONOR Magic Capsule / Android Live Update. */
    val capsuleEnabled: Boolean = false,
    val capsuleApps: Set<String> = emptySet(),
    /** Forward short alerting notifications (messages, alerts) with auto-hide. */
    val capsuleShortEnabled: Boolean = true,
    /** Forward ongoing live activities (calls, navigation, timers, progress) until finished. */
    val capsuleOngoingEnabled: Boolean = true,
    /** 0 = automatic (HONOR capsule data + Live Update), 1 = HONOR data only, 2 = Live Update only. */
    val capsuleMode: Int = 0,
    /** Seconds a short message stays in the capsule (3–30); ongoing events stay until they end. */
    val capsuleSeconds: Int = 8,
    /** Show "new notification" in the capsule instead of the message text. */
    val capsuleHideText: Boolean = false,
    /** 0 follow system, 1 light, 2 dark. */
    val theme: Int = 0,
)

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore("settings")

object AppSettings {
    private val kCapsuleEnabled = booleanPreferencesKey("capsule_enabled")
    private val kCapsuleApps = stringSetPreferencesKey("capsule_apps")
    private val kCapsuleShort = booleanPreferencesKey("capsule_short_enabled")
    private val kCapsuleOngoing = booleanPreferencesKey("capsule_ongoing_enabled")
    private val kCapsuleMode = intPreferencesKey("capsule_mode")
    private val kCapsuleSeconds = intPreferencesKey("capsule_seconds")
    private val kCapsuleHideText = booleanPreferencesKey("capsule_hide_text")
    private val kTheme = intPreferencesKey("theme")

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
            capsuleEnabled = p[kCapsuleEnabled] ?: d.capsuleEnabled,
            capsuleApps = p[kCapsuleApps] ?: d.capsuleApps,
            capsuleShortEnabled = p[kCapsuleShort] ?: d.capsuleShortEnabled,
            capsuleOngoingEnabled = p[kCapsuleOngoing] ?: d.capsuleOngoingEnabled,
            capsuleMode = (p[kCapsuleMode] ?: d.capsuleMode).coerceIn(0, 2),
            capsuleSeconds = (p[kCapsuleSeconds] ?: d.capsuleSeconds).coerceIn(3, 60),
            capsuleHideText = p[kCapsuleHideText] ?: d.capsuleHideText,
            theme = (p[kTheme] ?: d.theme).coerceIn(0, 2),
        )
    }

    private fun write(p: MutablePreferences, s: SettingsData) {
        p[kCapsuleEnabled] = s.capsuleEnabled
        p[kCapsuleApps] = s.capsuleApps
        p[kCapsuleShort] = s.capsuleShortEnabled
        p[kCapsuleOngoing] = s.capsuleOngoingEnabled
        p[kCapsuleMode] = s.capsuleMode
        p[kCapsuleSeconds] = s.capsuleSeconds
        p[kCapsuleHideText] = s.capsuleHideText
        p[kTheme] = s.theme
    }
}
