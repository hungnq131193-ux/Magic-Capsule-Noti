package com.horigin.app.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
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
    /** Forward notifications from all user & system apps (excluding [capsuleBlockedApps]). */
    val capsuleAllApps: Boolean = true,
    /** Specific apps allowed when [capsuleAllApps] is false. */
    val capsuleApps: Set<String> = emptySet(),
    /** Specific apps excluded when [capsuleAllApps] is true. */
    val capsuleBlockedApps: Set<String> = emptySet(),
    /** Forward short notifications (messages, alerts) with auto-hide. */
    val capsuleShortEnabled: Boolean = true,
    /** Forward ongoing live activities (calls, navigation, timers, progress) until finished. */
    val capsuleOngoingEnabled: Boolean = true,
    /** 0 = automatic (HONOR capsule data + Live Update), 1 = HONOR data only, 2 = Live Update only. */
    val capsuleMode: Int = 0,
    /** Seconds a short message stays in the capsule (3–30); ongoing events stay until they end. */
    val capsuleSeconds: Int = 10,
    /** Show "new notification" in the capsule instead of the message text. */
    val capsuleHideText: Boolean = false,
    /** New look: app colours, avatars, progress ring and system clock. Off = plain 0.8.4 capsule. */
    val capsuleRich: Boolean = true,
    /** Messages run through their words on the capsule instead of showing only the sender name. */
    val capsuleSubtitles: Boolean = true,
    /** HONOR extras not yet confirmed on a phone: system clock, tinted card. */
    val capsuleExperimental: Boolean = false,
    /** Channels whose banner 0.8.5/0.8.6 turned off (`pkg|user|channel`); given back on connect. */
    val loweredChannels: Set<String> = emptySet(),
    /** 0 follow system, 1 light, 2 dark. */
    val theme: Int = 0,
    /** Weather capsule (Open-Meteo); off by default, the only feature besides OTA that uses the network. */
    val weatherEnabled: Boolean = false,
    val weatherPlace: String = "",
    val weatherLat: String = "",
    val weatherLon: String = "",
    /** Text pinned on the capsule ("" = none). */
    val pinnedNote: String = "",
    /** Running timer: end time (wall clock, 0 = none) and what it is for. */
    val timerEndMs: Long = 0L,
    val timerLabel: String = "",
    /** Messages of [dropApps] drip out of the camera as a glass card (needs "display over other apps"). */
    val dropEnabled: Boolean = false,
    val dropApps: Set<String> = emptySet(),
    /** Specific apps excluded from the drop card when [dropAllApps] is true. */
    val dropBlockedApps: Set<String> = emptySet(),
    /** Every app uses the card, also ones installed later; [dropApps] is then ignored. */
    val dropAllApps: Boolean = false,
    /** Glass of the card: 0 liquid glass (full-body), 1 medium frost, 2 milky. */
    val dropGlass: Int = 1,
    /** Lenses of the liquid glass (dropGlass 0), see LiquidShapes: 0 dome, 1 waves, 2 rim only. */
    val dropLiquid: Int = 0,
    /** Text contrast on the glass card: 0 auto (wallpaper + dark mode), 1 light ink, 2 dark ink. */
    val dropInkMode: Int = 0,
    /** Suppresses the glass drop banner while the screen is in landscape (games, full-screen video). */
    val dropHideLandscape: Boolean = false,
    /** Apps whose banner the user says is off; the phone may still report it as on. */
    val dropBannerDone: Set<String> = emptySet(),
)

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore("settings")

object AppSettings {
    private val kCapsuleEnabled = booleanPreferencesKey("capsule_enabled_v2")
    private val kCapsuleAllApps = booleanPreferencesKey("capsule_all_apps")
    private val kCapsuleApps = stringSetPreferencesKey("capsule_apps")
    private val kCapsuleBlockedApps = stringSetPreferencesKey("capsule_blocked_apps")
    private val kCapsuleShort = booleanPreferencesKey("capsule_short_enabled")
    private val kCapsuleOngoing = booleanPreferencesKey("capsule_ongoing_enabled")
    private val kCapsuleMode = intPreferencesKey("capsule_mode")
    private val kCapsuleSeconds = intPreferencesKey("capsule_seconds")
    private val kCapsuleHideText = booleanPreferencesKey("capsule_hide_text")
    private val kCapsuleRich = booleanPreferencesKey("capsule_rich")
    private val kCapsuleSubtitles = booleanPreferencesKey("capsule_subtitles")
    private val kCapsuleExperimental = booleanPreferencesKey("capsule_experimental")
    private val kLoweredChannels = stringSetPreferencesKey("lowered_channels")
    private val kTheme = intPreferencesKey("theme")
    private val kWeather = booleanPreferencesKey("weather")
    private val kWeatherPlace = stringPreferencesKey("weather_place")
    private val kWeatherLat = stringPreferencesKey("weather_lat")
    private val kWeatherLon = stringPreferencesKey("weather_lon")
    private val kPinnedNote = stringPreferencesKey("pinned_note")
    private val kTimerEnd = longPreferencesKey("timer_end")
    private val kTimerLabel = stringPreferencesKey("timer_label")
    private val kDrop = booleanPreferencesKey("drop_card")
    private val kDropApps = stringSetPreferencesKey("drop_card_apps")
    private val kDropBlockedApps = stringSetPreferencesKey("drop_card_blocked_apps")
    private val kDropAllApps = booleanPreferencesKey("drop_card_all_apps")
    private val kDropGlass = intPreferencesKey("drop_card_glass")
    private val kDropLiquid = intPreferencesKey("drop_card_liquid_style")
    private val kDropInkMode = intPreferencesKey("drop_card_ink")
    private val kDropHideLandscape = booleanPreferencesKey("drop_card_hide_landscape")
    private val kDropBannerDone = stringSetPreferencesKey("drop_card_banner_done")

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
        val defaultAllApps = apps.isEmpty()
        val rawMode = (p[kCapsuleMode] ?: d.capsuleMode).coerceIn(0, 2)
        val safeMode = if (rawMode == 1) 0 else rawMode
        return SettingsData(
            capsuleEnabled = p[kCapsuleEnabled] ?: d.capsuleEnabled,
            capsuleAllApps = p[kCapsuleAllApps] ?: defaultAllApps,
            capsuleApps = apps,
            capsuleBlockedApps = blocked,
            capsuleShortEnabled = p[kCapsuleShort] ?: d.capsuleShortEnabled,
            capsuleOngoingEnabled = p[kCapsuleOngoing] ?: d.capsuleOngoingEnabled,
            capsuleMode = safeMode,
            capsuleSeconds = (p[kCapsuleSeconds] ?: d.capsuleSeconds).coerceIn(3, 60),
            capsuleHideText = p[kCapsuleHideText] ?: d.capsuleHideText,
            capsuleRich = p[kCapsuleRich] ?: d.capsuleRich,
            capsuleSubtitles = p[kCapsuleSubtitles] ?: d.capsuleSubtitles,
            capsuleExperimental = p[kCapsuleExperimental] ?: d.capsuleExperimental,
            loweredChannels = p[kLoweredChannels] ?: d.loweredChannels,
            theme = (p[kTheme] ?: d.theme).coerceIn(0, 2),
            weatherEnabled = p[kWeather] ?: d.weatherEnabled,
            weatherPlace = p[kWeatherPlace] ?: d.weatherPlace,
            weatherLat = p[kWeatherLat] ?: d.weatherLat,
            weatherLon = p[kWeatherLon] ?: d.weatherLon,
            pinnedNote = p[kPinnedNote] ?: d.pinnedNote,
            timerEndMs = p[kTimerEnd] ?: d.timerEndMs,
            timerLabel = p[kTimerLabel] ?: d.timerLabel,
            dropEnabled = p[kDrop] ?: d.dropEnabled,
            dropApps = p[kDropApps] ?: d.dropApps,
            dropBlockedApps = p[kDropBlockedApps] ?: d.dropBlockedApps,
            dropAllApps = p[kDropAllApps] ?: d.dropAllApps,
            dropGlass = (p[kDropGlass] ?: d.dropGlass).coerceIn(0, 2),
            dropLiquid = (p[kDropLiquid] ?: d.dropLiquid).coerceIn(0, 2),
            dropInkMode = (p[kDropInkMode] ?: d.dropInkMode).coerceIn(0, 2),
            dropHideLandscape = p[kDropHideLandscape] ?: d.dropHideLandscape,
            dropBannerDone = p[kDropBannerDone] ?: d.dropBannerDone,
        )
    }

    private fun write(p: MutablePreferences, s: SettingsData) {
        p[kCapsuleEnabled] = s.capsuleEnabled
        p[kCapsuleAllApps] = s.capsuleAllApps
        p[kCapsuleApps] = s.capsuleApps
        p[kCapsuleBlockedApps] = s.capsuleBlockedApps
        p[kCapsuleShort] = s.capsuleShortEnabled
        p[kCapsuleOngoing] = s.capsuleOngoingEnabled
        p[kCapsuleMode] = s.capsuleMode
        p[kCapsuleSeconds] = s.capsuleSeconds
        p[kCapsuleHideText] = s.capsuleHideText
        p[kCapsuleRich] = s.capsuleRich
        p[kCapsuleSubtitles] = s.capsuleSubtitles
        p[kCapsuleExperimental] = s.capsuleExperimental
        p[kLoweredChannels] = s.loweredChannels
        p[kTheme] = s.theme
        p[kWeather] = s.weatherEnabled
        p[kWeatherPlace] = s.weatherPlace
        p[kWeatherLat] = s.weatherLat
        p[kWeatherLon] = s.weatherLon
        p[kPinnedNote] = s.pinnedNote
        p[kTimerEnd] = s.timerEndMs
        p[kTimerLabel] = s.timerLabel
        p[kDrop] = s.dropEnabled
        p[kDropApps] = s.dropApps
        p[kDropBlockedApps] = s.dropBlockedApps
        p[kDropAllApps] = s.dropAllApps
        p[kDropGlass] = s.dropGlass
        p[kDropLiquid] = s.dropLiquid
        p[kDropInkMode] = s.dropInkMode
        p[kDropHideLandscape] = s.dropHideLandscape
        p[kDropBannerDone] = s.dropBannerDone
    }
}
