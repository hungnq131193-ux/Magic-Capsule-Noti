package com.horigin.app.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.horigin.app.grip.GripRules
import com.horigin.app.overlay.DropGeometry
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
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
    /** 0 follow system, 1 light, 2 dark. */
    val theme: Int = 0,
    /** Weather capsule (Open-Meteo); off by default like everything else that uses the network, except OTA. */
    val weatherEnabled: Boolean = false,
    val weatherPlace: String = "",
    val weatherLat: String = "",
    val weatherLon: String = "",
    /** The place follows the phone (approximate position). */
    val weatherAuto: Boolean = false,
    /** Text pinned on the capsule ("" = none). */
    val pinnedNote: String = "",
    /** Running timer: end time (wall clock, 0 = none) and what it is for. */
    val timerEndMs: Long = 0L,
    val timerLabel: String = "",
    /** Lunar date in the turns with the weather. */
    val lunarEnabled: Boolean = false,
    /** Charging level and battery temperature, on plugging in and in the turns. */
    val chargeEnabled: Boolean = false,
    /** Minutes the capsule stays empty after a round of the turns; 0 = never. */
    val ambientRestMin: Int = 0,
    /** Live score of the teams in [footballTeams], each as `id|abbreviation|name`. */
    val footballEnabled: Boolean = false,
    val footballTeams: Set<String> = emptySet(),
    /** Tell when the gold or fuel price has changed. */
    val goldEnabled: Boolean = false,
    val fuelEnabled: Boolean = false,
    /** Petrolimex price zone, 1 or 2. */
    val fuelZone: Int = 1,
    /** Last prices shown (VND), so only a change is told; 0 = none yet. */
    val goldSeen: Long = 0L,
    val fuelSeen: Int = 0,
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
    /** How long the drop takes to become the card, see DropGeometry. */
    val dropSpeedMs: Int = DropGeometry.ENTER_MS,
    /** Text contrast on the glass card: 0 auto (wallpaper + dark mode), 1 light ink, 2 dark ink. */
    val dropInkMode: Int = 0,
    /** Suppresses the glass drop banner while the screen is in landscape (games, full-screen video). */
    val dropHideLandscape: Boolean = false,
    /** Suppresses the glass drop banner while an app uses the camera. */
    val dropHideCamera: Boolean = false,
    /** Channels (`pkg|channel`) whose banner the user says is off; the phone may still report it as on. Up to 1.0.4: whole apps. */
    val dropBannerDone: Set<String> = emptySet(),
    /** Answer / Decline buttons beside the thumb while a call rings (grip/CallWatch.kt). */
    val gripEnabled: Boolean = false,
    /** Side of the buttons: 0 follows the hand (HONOR AI FreeGrip), else one of GripRules' sides. */
    val gripMode: Int = GripRules.AUTO,
    /** Last time GitHub answered the check in the background, and the release already told in the status bar. */
    val updateCheckedMs: Long = 0L,
    val updateTold: String = "",
    /** Middle of the buttons, percent of the screen height from the top. */
    val gripHeight: Int = 60,
    /** Side of the last known hand, for a call that comes before the phone has reported one. */
    val gripSide: Int = GripRules.RIGHT,
    /** Held in one hand: Answer above Decline instead of below it. */
    val gripAnswerTop: Boolean = false,
    /** Held in both hands: Answer on the left instead of the right. */
    val gripAnswerLeft: Boolean = false,
) {
    /** Something here lives on other apps' notifications. */
    val needsListener: Boolean get() = capsuleEnabled || gripEnabled

    /** Something here has to be on the screen the moment a notification arrives, see DropCard.standBy. */
    val needsStandBy: Boolean get() = capsuleEnabled && dropEnabled || gripEnabled
}

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(
    "settings",
    // A damaged file (battery pulled while saving) would otherwise crash every start.
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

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
    private val kTheme = intPreferencesKey("theme")
    private val kWeather = booleanPreferencesKey("weather")
    private val kWeatherPlace = stringPreferencesKey("weather_place")
    private val kWeatherLat = stringPreferencesKey("weather_lat")
    private val kWeatherLon = stringPreferencesKey("weather_lon")
    private val kWeatherAuto = booleanPreferencesKey("weather_auto")
    private val kPinnedNote = stringPreferencesKey("pinned_note")
    private val kTimerEnd = longPreferencesKey("timer_end")
    private val kTimerLabel = stringPreferencesKey("timer_label")
    private val kLunar = booleanPreferencesKey("lunar")
    private val kCharge = booleanPreferencesKey("charge")
    private val kAmbientRest = intPreferencesKey("ambient_rest")
    private val kFootball = booleanPreferencesKey("football")
    private val kFootballTeams = stringSetPreferencesKey("football_teams")
    private val kGold = booleanPreferencesKey("gold")
    private val kFuel = booleanPreferencesKey("fuel")
    private val kFuelZone = intPreferencesKey("fuel_zone")
    private val kGoldSeen = longPreferencesKey("gold_seen")
    private val kFuelSeen = intPreferencesKey("fuel_seen")
    private val kDrop = booleanPreferencesKey("drop_card")
    private val kDropApps = stringSetPreferencesKey("drop_card_apps")
    private val kDropBlockedApps = stringSetPreferencesKey("drop_card_blocked_apps")
    private val kDropAllApps = booleanPreferencesKey("drop_card_all_apps")
    private val kDropGlass = intPreferencesKey("drop_card_glass")
    private val kDropLiquid = intPreferencesKey("drop_card_liquid_style")
    private val kDropSpeed = intPreferencesKey("drop_card_speed_ms")
    private val kDropInkMode = intPreferencesKey("drop_card_ink")
    private val kDropHideLandscape = booleanPreferencesKey("drop_card_hide_landscape")
    private val kDropHideCamera = booleanPreferencesKey("drop_card_hide_camera")
    private val kDropBannerDone = stringSetPreferencesKey("drop_card_banner_done")
    private val kGrip = booleanPreferencesKey("grip")
    private val kUpdateChecked = longPreferencesKey("update_checked")
    private val kUpdateTold = stringPreferencesKey("update_told")
    private val kGripMode = intPreferencesKey("grip_mode")
    private val kGripHeight = intPreferencesKey("grip_height")
    private val kGripSide = intPreferencesKey("grip_side")
    private val kGripAnswerTop = booleanPreferencesKey("grip_answer_top")
    private val kGripAnswerLeft = booleanPreferencesKey("grip_answer_left")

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
            // Only the first read: this process is the sole writer, and a late echo of an older save would
            // undo a switch the user has just touched.
            _state.value = read(store.data.first())
            loaded.complete(Unit)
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
            try {
                store.edit { write(it, next) }
            } catch (e: IOException) {
                // Storage full: the choice holds until the app is closed, better than crashing.
                DebugLog.log("Settings") { "not saved: ${e.javaClass.simpleName}" }
            }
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
            theme = (p[kTheme] ?: d.theme).coerceIn(0, 2),
            weatherEnabled = p[kWeather] ?: d.weatherEnabled,
            weatherPlace = p[kWeatherPlace] ?: d.weatherPlace,
            weatherLat = p[kWeatherLat] ?: d.weatherLat,
            weatherLon = p[kWeatherLon] ?: d.weatherLon,
            weatherAuto = p[kWeatherAuto] ?: d.weatherAuto,
            pinnedNote = p[kPinnedNote] ?: d.pinnedNote,
            timerEndMs = p[kTimerEnd] ?: d.timerEndMs,
            timerLabel = p[kTimerLabel] ?: d.timerLabel,
            lunarEnabled = p[kLunar] ?: d.lunarEnabled,
            chargeEnabled = p[kCharge] ?: d.chargeEnabled,
            ambientRestMin = (p[kAmbientRest] ?: d.ambientRestMin).coerceIn(0, 60),
            footballEnabled = p[kFootball] ?: d.footballEnabled,
            footballTeams = p[kFootballTeams] ?: d.footballTeams,
            goldEnabled = p[kGold] ?: d.goldEnabled,
            fuelEnabled = p[kFuel] ?: d.fuelEnabled,
            fuelZone = (p[kFuelZone] ?: d.fuelZone).coerceIn(1, 2),
            goldSeen = p[kGoldSeen] ?: d.goldSeen,
            fuelSeen = p[kFuelSeen] ?: d.fuelSeen,
            dropEnabled = p[kDrop] ?: d.dropEnabled,
            dropApps = p[kDropApps] ?: d.dropApps,
            dropBlockedApps = p[kDropBlockedApps] ?: d.dropBlockedApps,
            dropAllApps = p[kDropAllApps] ?: d.dropAllApps,
            dropGlass = (p[kDropGlass] ?: d.dropGlass).coerceIn(0, 2),
            dropLiquid = (p[kDropLiquid] ?: d.dropLiquid).coerceIn(0, 2),
            dropSpeedMs = DropGeometry.enterMs(p[kDropSpeed] ?: d.dropSpeedMs),
            dropInkMode = (p[kDropInkMode] ?: d.dropInkMode).coerceIn(0, 2),
            dropHideLandscape = p[kDropHideLandscape] ?: d.dropHideLandscape,
            dropHideCamera = p[kDropHideCamera] ?: d.dropHideCamera,
            dropBannerDone = p[kDropBannerDone] ?: d.dropBannerDone,
            gripEnabled = p[kGrip] ?: d.gripEnabled,
            updateCheckedMs = p[kUpdateChecked] ?: d.updateCheckedMs,
            updateTold = p[kUpdateTold] ?: d.updateTold,
            gripMode = (p[kGripMode] ?: d.gripMode).coerceIn(GripRules.AUTO, GripRules.RIGHT),
            gripHeight = (p[kGripHeight] ?: d.gripHeight).coerceIn(GripRules.HIGHEST, GripRules.LOWEST),
            gripSide = (p[kGripSide] ?: d.gripSide).coerceIn(GripRules.LEFT, GripRules.SPLIT),
            gripAnswerTop = p[kGripAnswerTop] ?: d.gripAnswerTop,
            gripAnswerLeft = p[kGripAnswerLeft] ?: d.gripAnswerLeft,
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
        p[kTheme] = s.theme
        p[kWeather] = s.weatherEnabled
        p[kWeatherPlace] = s.weatherPlace
        p[kWeatherLat] = s.weatherLat
        p[kWeatherLon] = s.weatherLon
        p[kWeatherAuto] = s.weatherAuto
        p[kPinnedNote] = s.pinnedNote
        p[kTimerEnd] = s.timerEndMs
        p[kTimerLabel] = s.timerLabel
        p[kLunar] = s.lunarEnabled
        p[kCharge] = s.chargeEnabled
        p[kAmbientRest] = s.ambientRestMin
        p[kFootball] = s.footballEnabled
        p[kFootballTeams] = s.footballTeams
        p[kGold] = s.goldEnabled
        p[kFuel] = s.fuelEnabled
        p[kFuelZone] = s.fuelZone
        p[kGoldSeen] = s.goldSeen
        p[kFuelSeen] = s.fuelSeen
        p[kDrop] = s.dropEnabled
        p[kDropApps] = s.dropApps
        p[kDropBlockedApps] = s.dropBlockedApps
        p[kDropAllApps] = s.dropAllApps
        p[kDropGlass] = s.dropGlass
        p[kDropLiquid] = s.dropLiquid
        p[kDropSpeed] = s.dropSpeedMs
        p[kDropInkMode] = s.dropInkMode
        p[kDropHideLandscape] = s.dropHideLandscape
        p[kDropHideCamera] = s.dropHideCamera
        p[kDropBannerDone] = s.dropBannerDone
        p[kGrip] = s.gripEnabled
        p[kUpdateChecked] = s.updateCheckedMs
        p[kUpdateTold] = s.updateTold
        p[kGripMode] = s.gripMode
        p[kGripHeight] = s.gripHeight
        p[kGripSide] = s.gripSide
        p[kGripAnswerTop] = s.gripAnswerTop
        p[kGripAnswerLeft] = s.gripAnswerLeft
    }
}
