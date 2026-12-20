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
    /** Master switch: enabled by default since Magic Capsule is the sole function of the app. */
    val capsuleEnabled: Boolean = true,
    /** Forward notifications/music from all user & system apps (excluding [capsuleBlockedApps]). */
    val capsuleAllApps: Boolean = true,
    /** Specific apps allowed when [capsuleAllApps] is false. */
    val capsuleApps: Set<String> = emptySet(),
    /** Specific apps excluded when [capsuleAllApps] is true. */
    val capsuleBlockedApps: Set<String> = emptySet(),
    /** Forward short notifications (messages, alerts) with auto-hide. */
    val capsuleShortEnabled: Boolean = true,
    /** Forward ongoing live activities (calls, navigation, timers, progress) until finished. */
    val capsuleOngoingEnabled: Boolean = true,
    /** Show active music/audio playback (`MediaSession`) on Magic Capsule while playing. */
    val capsuleMusicEnabled: Boolean = true,
    /** 0 = automatic (HONOR capsule data + Live Update), 1 = HONOR data only, 2 = Live Update only. */
    val capsuleMode: Int = 0,
    /** Seconds a short message stays in the capsule (3–30); ongoing events stay until they end. */
    val capsuleSeconds: Int = 10,
    /** Show "new notification" in the capsule instead of the message text. */
    val capsuleHideText: Boolean = false,
    /** New look: app colours, avatars, progress ring and system clock. Off = plain 0.8.4 capsule. */
    val capsuleRich: Boolean = true,
    /** Messages play as short lines (name, then text) instead of one cut-off line. */
    val capsuleSubtitles: Boolean = true,
    /** HONOR extras not yet confirmed on a phone: system clock, show in full screen, tinted card. */
    val capsuleExperimental: Boolean = false,
    /** Turn off duplicate banners by itself (needs a companion-device link). */
    val bannerAuto: Boolean = false,
    /** Channels whose banner this app turned off (`pkg|user|channel`), so it can be given back. */
    val loweredChannels: Set<String> = emptySet(),
    /** Channels that carried a call or alarm; their banner is never touched. */
    val urgentChannels: Set<String> = emptySet(),
    /** 0 follow system, 1 light, 2 dark. */
    val theme: Int = 0,
)

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore("settings")

object AppSettings {
    // New v2 key so users upgrading from 0.8.0/0.8.1 (where capsule_enabled defaulted to false) start enabled.
    private val kCapsuleEnabled = booleanPreferencesKey("capsule_enabled_v2")
    private val kCapsuleAllApps = booleanPreferencesKey("capsule_all_apps")
    private val kCapsuleApps = stringSetPreferencesKey("capsule_apps")
    private val kCapsuleBlockedApps = stringSetPreferencesKey("capsule_blocked_apps")
    private val kCapsuleShort = booleanPreferencesKey("capsule_short_enabled")
    private val kCapsuleOngoing = booleanPreferencesKey("capsule_ongoing_enabled")
    private val kCapsuleMusic = booleanPreferencesKey("capsule_music_enabled")
    private val kCapsuleMode = intPreferencesKey("capsule_mode")
    private val kCapsuleSeconds = intPreferencesKey("capsule_seconds")
    private val kCapsuleHideText = booleanPreferencesKey("capsule_hide_text")
    private val kCapsuleRich = booleanPreferencesKey("capsule_rich")
    private val kCapsuleSubtitles = booleanPreferencesKey("capsule_subtitles")
    private val kCapsuleExperimental = booleanPreferencesKey("capsule_experimental")
    private val kBannerAuto = booleanPreferencesKey("banner_auto")
    private val kLoweredChannels = stringSetPreferencesKey("lowered_channels")
    private val kUrgentChannels = stringSetPreferencesKey("urgent_channels")
    private val kTheme = intPreferencesKey("theme")

    // Single-threaded so edits are applied in the order they were requested.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private lateinit var store: DataStore<Preferences>
    private val loaded = CompletableDeferred<Unit>()
    private val _state = MutableStateFlow(SettingsData())
    val state: StateFlow<SettingsData> = _state

    val isLoaded: Boolean
        get() = loaded.isCompleted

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

    /** [onSaved] runs (on a background thread) once the new values are on disk. */
    fun edit(onSaved: () -> Unit = {}, transform: SettingsData.() -> SettingsData) {
        scope.launch {
            loaded.await()
            val next = _state.value.transform()
            _state.value = next
            store.edit { write(it, next) }
            onSaved()
        }
    }

    private fun read(p: Preferences): SettingsData {
        val d = SettingsData()
        val apps = p[kCapsuleApps] ?: d.capsuleApps
        val blocked = p[kCapsuleBlockedApps] ?: d.capsuleBlockedApps
        // Preserve curated app lists when explicitly configured; default to All Apps on fresh installs.
        val defaultAllApps = apps.isEmpty()
        return SettingsData(
            capsuleEnabled = p[kCapsuleEnabled] ?: d.capsuleEnabled,
            capsuleAllApps = p[kCapsuleAllApps] ?: defaultAllApps,
            capsuleApps = apps,
            capsuleBlockedApps = blocked,
            capsuleShortEnabled = p[kCapsuleShort] ?: d.capsuleShortEnabled,
            capsuleOngoingEnabled = p[kCapsuleOngoing] ?: d.capsuleOngoingEnabled,
            capsuleMusicEnabled = p[kCapsuleMusic] ?: d.capsuleMusicEnabled,
            capsuleMode = (p[kCapsuleMode] ?: d.capsuleMode).coerceIn(0, 2),
            capsuleSeconds = (p[kCapsuleSeconds] ?: d.capsuleSeconds).coerceIn(3, 60),
            capsuleHideText = p[kCapsuleHideText] ?: d.capsuleHideText,
            capsuleRich = p[kCapsuleRich] ?: d.capsuleRich,
            capsuleSubtitles = p[kCapsuleSubtitles] ?: d.capsuleSubtitles,
            capsuleExperimental = p[kCapsuleExperimental] ?: d.capsuleExperimental,
            bannerAuto = p[kBannerAuto] ?: d.bannerAuto,
            loweredChannels = p[kLoweredChannels] ?: d.loweredChannels,
            urgentChannels = p[kUrgentChannels] ?: d.urgentChannels,
            theme = (p[kTheme] ?: d.theme).coerceIn(0, 2),
        )
    }

    private fun write(p: MutablePreferences, s: SettingsData) {
        p[kCapsuleEnabled] = s.capsuleEnabled
        p[kCapsuleAllApps] = s.capsuleAllApps
        p[kCapsuleApps] = s.capsuleApps
        p[kCapsuleBlockedApps] = s.capsuleBlockedApps
        p[kCapsuleShort] = s.capsuleShortEnabled
        p[kCapsuleOngoing] = s.capsuleOngoingEnabled
        p[kCapsuleMusic] = s.capsuleMusicEnabled
        p[kCapsuleMode] = s.capsuleMode
        p[kCapsuleSeconds] = s.capsuleSeconds
        p[kCapsuleHideText] = s.capsuleHideText
        p[kCapsuleRich] = s.capsuleRich
        p[kCapsuleSubtitles] = s.capsuleSubtitles
        p[kCapsuleExperimental] = s.capsuleExperimental
        p[kBannerAuto] = s.bannerAuto
        p[kLoweredChannels] = s.loweredChannels
        p[kUrgentChannels] = s.urgentChannels
        p[kTheme] = s.theme
    }
}
