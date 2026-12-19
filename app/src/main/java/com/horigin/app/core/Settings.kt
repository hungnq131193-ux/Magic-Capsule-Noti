package com.horigin.app.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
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
    val hideInLandscape: Boolean = false,
    /** Hide the whole island while a phone or app call is going on. */
    val hideInCall: Boolean = true,
    val belowStatusBar: Boolean = false,
    /**
     * Stretch the pill a little below the status bar, so part of the pill itself lies where the
     * system delivers touches to overlays.
     */
    val extendPill: Boolean = false,
    val offsetXDp: Int = 0,
    val offsetYDp: Int = 0,
    val widthDp: Int = 0,
    val heightDp: Int = 0,
    val cornerDp: Int = -1,
    /** Text size in the closed capsule, percent. */
    val textScale: Int = 100,
    // M2 features
    val callEnabled: Boolean = true,
    val progressEnabled: Boolean = true,
    val ramEnabled: Boolean = false,
    /** Vietnamese lunar date on the island. */
    val lunarEnabled: Boolean = false,
    /** Seconds between the lunar date and the other info taking turns in the capsule (10–120). */
    val lunarSwapSeconds: Int = 15,
    /** Opened island and call card: 0 = frosted glass, 1 = solid black (iPhone / OriginOS style). */
    val panelStyle: Int = 0,
    val dbEnabled: Boolean = false,
    val dbCalibration: Int = 0,
    /** Master "block interaction" switch; the per-type switches below apply only while it is on. */
    val touchLock: Boolean = false,
    val lockMusic: Boolean = true,
    val lockCall: Boolean = true,
    val lockProgress: Boolean = true,
    val lockNotif: Boolean = true,
    val lockCharge: Boolean = true,
    val lockRam: Boolean = true,
    val lockDb: Boolean = true,
    val popupBlock: Boolean = false,
    /** True once the user has read and accepted the popup-block warning. */
    val popupAck: Boolean = false,
    val popupApps: Set<String> = emptySet(),
    /**
     * Text colour the user picked by double-tapping the capsule, per screen: "pkg|night|L" (dark text)
     * or "pkg|night|D" (white text). Overrides the automatic guess for that app.
     */
    val textOverrides: Set<String> = emptySet(),
    val notifBlockedApps: Set<String> = emptySet(),
    /** Real capsule: re-post picked apps' notifications for HONOR Magic Capsule / Android Live Update. */
    val capsuleEnabled: Boolean = false,
    val capsuleApps: Set<String> = emptySet(),
    /** 0 = automatic (HONOR capsule data + Live Update), 1 = HONOR data only, 2 = Live Update only. */
    val capsuleMode: Int = 0,
    /** Seconds a short message stays in the capsule (3–60); ongoing events stay until they end. */
    val capsuleSeconds: Int = 8,
    /** Show "new notification" in the capsule instead of the message text. */
    val capsuleHideText: Boolean = false,
    // Appearance
    val bgColor: Int = 0xFF000000.toInt(),
    /** 0 = no border. */
    val borderColor: Int = 0,
    val opacity: Int = 100,
    /** 0 slow, 1 medium, 2 fast. */
    val animSpeed: Int = 1,
    /** 0 follow system, 1 light, 2 dark. */
    val theme: Int = 0,
    /** Weather island. Off by default; this is the only feature that uses the network. */
    val weatherEnabled: Boolean = false,
    val weatherPlace: String = "",
    val weatherLat: String = "",
    val weatherLon: String = "",
    /** Glass look for the notification pill and every opened panel. */
    val glass: Boolean = true,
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
    private val kHideLandscape = booleanPreferencesKey("hide_landscape_v2")
    private val kHideInCall = booleanPreferencesKey("hide_in_call")
    private val kBelowStatusBar = booleanPreferencesKey("below_status_bar")
    private val kOffsetX = intPreferencesKey("offset_x")
    private val kOffsetY = intPreferencesKey("offset_y")
    private val kWidth = intPreferencesKey("width")
    private val kHeight = intPreferencesKey("height")
    private val kCorner = intPreferencesKey("corner")
    private val kTextScale = intPreferencesKey("text_scale")
    private val kLunar = booleanPreferencesKey("lunar_enabled")
    private val kLunarSwap = intPreferencesKey("lunar_swap_seconds")
    private val kPanelStyle = intPreferencesKey("panel_style")
    private val kWeather = booleanPreferencesKey("weather")
    private val kWeatherPlace = stringPreferencesKey("weather_place")
    private val kWeatherLat = stringPreferencesKey("weather_lat")
    private val kWeatherLon = stringPreferencesKey("weather_lon")
    private val kGlass = booleanPreferencesKey("glass_v3")
    private val kExtendPill = booleanPreferencesKey("extend_pill_v2")
    private val k2CallEnabled = booleanPreferencesKey("call")
    private val k2ProgressEnabled = booleanPreferencesKey("progress")
    private val k2RamEnabled = booleanPreferencesKey("ram")
    private val k2DbEnabled = booleanPreferencesKey("db")
    private val k2TouchLock = booleanPreferencesKey("touch_lock")
    private val k2LockMusic = booleanPreferencesKey("lock_music")
    private val k2LockCall = booleanPreferencesKey("lock_call")
    private val k2LockProgress = booleanPreferencesKey("lock_progress")
    private val k2LockNotif = booleanPreferencesKey("lock_notif")
    private val k2LockCharge = booleanPreferencesKey("lock_charge")
    private val k2LockRam = booleanPreferencesKey("lock_ram")
    private val k2LockDb = booleanPreferencesKey("lock_db")
    private val k2PopupBlock = booleanPreferencesKey("popup_block")
    private val k2PopupAck = booleanPreferencesKey("popup_ack")
    private val k2DbCalibration = intPreferencesKey("db_calibration")
    private val k2BgColor = intPreferencesKey("bg_color")
    private val k2BorderColor = intPreferencesKey("border_color")
    private val k2Opacity = intPreferencesKey("opacity")
    private val k2AnimSpeed = intPreferencesKey("anim_speed")
    private val k2Theme = intPreferencesKey("theme")
    private val k2PopupApps = stringSetPreferencesKey("popup_apps")
    private val k2TextOverrides = stringSetPreferencesKey("text_overrides")
    private val k2NotifBlockedApps = stringSetPreferencesKey("notif_blocked_apps")
    private val k3CapsuleEnabled = booleanPreferencesKey("capsule_enabled")
    private val k3CapsuleApps = stringSetPreferencesKey("capsule_apps")
    private val k3CapsuleMode = intPreferencesKey("capsule_mode")
    private val k3CapsuleSeconds = intPreferencesKey("capsule_seconds")
    private val k3CapsuleHideText = booleanPreferencesKey("capsule_hide_text")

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
            hideInCall = p[kHideInCall] ?: d.hideInCall,
            belowStatusBar = p[kBelowStatusBar] ?: d.belowStatusBar,
            offsetXDp = p[kOffsetX] ?: d.offsetXDp,
            offsetYDp = p[kOffsetY] ?: d.offsetYDp,
            widthDp = p[kWidth] ?: d.widthDp,
            heightDp = p[kHeight] ?: d.heightDp,
            cornerDp = p[kCorner] ?: d.cornerDp,
            textScale = (p[kTextScale] ?: d.textScale).coerceIn(30, 130),
            lunarEnabled = p[kLunar] ?: d.lunarEnabled,
            lunarSwapSeconds = (p[kLunarSwap] ?: d.lunarSwapSeconds).coerceIn(10, 120),
            panelStyle = p[kPanelStyle] ?: d.panelStyle,
            extendPill = p[kExtendPill] ?: d.extendPill,
            glass = p[kGlass] ?: d.glass,
            weatherEnabled = p[kWeather] ?: d.weatherEnabled,
            weatherPlace = p[kWeatherPlace] ?: d.weatherPlace,
            weatherLat = p[kWeatherLat] ?: d.weatherLat,
            weatherLon = p[kWeatherLon] ?: d.weatherLon,
            callEnabled = p[k2CallEnabled] ?: d.callEnabled,
            progressEnabled = p[k2ProgressEnabled] ?: d.progressEnabled,
            ramEnabled = p[k2RamEnabled] ?: d.ramEnabled,
            dbEnabled = p[k2DbEnabled] ?: d.dbEnabled,
            touchLock = p[k2TouchLock] ?: d.touchLock,
            lockMusic = p[k2LockMusic] ?: d.lockMusic,
            lockCall = p[k2LockCall] ?: d.lockCall,
            lockProgress = p[k2LockProgress] ?: d.lockProgress,
            lockNotif = p[k2LockNotif] ?: d.lockNotif,
            lockCharge = p[k2LockCharge] ?: d.lockCharge,
            lockRam = p[k2LockRam] ?: d.lockRam,
            lockDb = p[k2LockDb] ?: d.lockDb,
            popupBlock = p[k2PopupBlock] ?: d.popupBlock,
            popupAck = p[k2PopupAck] ?: d.popupAck,
            dbCalibration = p[k2DbCalibration] ?: d.dbCalibration,
            bgColor = p[k2BgColor] ?: d.bgColor,
            borderColor = p[k2BorderColor] ?: d.borderColor,
            opacity = p[k2Opacity] ?: d.opacity,
            animSpeed = p[k2AnimSpeed] ?: d.animSpeed,
            theme = p[k2Theme] ?: d.theme,
            popupApps = p[k2PopupApps] ?: d.popupApps,
            textOverrides = p[k2TextOverrides] ?: d.textOverrides,
            notifBlockedApps = p[k2NotifBlockedApps] ?: d.notifBlockedApps,
            capsuleEnabled = p[k3CapsuleEnabled] ?: d.capsuleEnabled,
            capsuleApps = p[k3CapsuleApps] ?: d.capsuleApps,
            capsuleMode = (p[k3CapsuleMode] ?: d.capsuleMode).coerceIn(0, 2),
            capsuleSeconds = (p[k3CapsuleSeconds] ?: d.capsuleSeconds).coerceIn(3, 60),
            capsuleHideText = p[k3CapsuleHideText] ?: d.capsuleHideText,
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
        p[kHideInCall] = s.hideInCall
        p[kBelowStatusBar] = s.belowStatusBar
        p[kOffsetX] = s.offsetXDp
        p[kOffsetY] = s.offsetYDp
        p[kWidth] = s.widthDp
        p[kHeight] = s.heightDp
        p[kCorner] = s.cornerDp
        p[kTextScale] = s.textScale
        p[kLunar] = s.lunarEnabled
        p[kLunarSwap] = s.lunarSwapSeconds
        p[kPanelStyle] = s.panelStyle
        p[kExtendPill] = s.extendPill
        p[kGlass] = s.glass
        p[kWeather] = s.weatherEnabled
        p[kWeatherPlace] = s.weatherPlace
        p[kWeatherLat] = s.weatherLat
        p[kWeatherLon] = s.weatherLon
        p[k2CallEnabled] = s.callEnabled
        p[k2ProgressEnabled] = s.progressEnabled
        p[k2RamEnabled] = s.ramEnabled
        p[k2DbEnabled] = s.dbEnabled
        p[k2TouchLock] = s.touchLock
        p[k2LockMusic] = s.lockMusic
        p[k2LockCall] = s.lockCall
        p[k2LockProgress] = s.lockProgress
        p[k2LockNotif] = s.lockNotif
        p[k2LockCharge] = s.lockCharge
        p[k2LockRam] = s.lockRam
        p[k2LockDb] = s.lockDb
        p[k2PopupBlock] = s.popupBlock
        p[k2PopupAck] = s.popupAck
        p[k2DbCalibration] = s.dbCalibration
        p[k2BgColor] = s.bgColor
        p[k2BorderColor] = s.borderColor
        p[k2Opacity] = s.opacity
        p[k2AnimSpeed] = s.animSpeed
        p[k2Theme] = s.theme
        p[k2PopupApps] = s.popupApps
        p[k2TextOverrides] = s.textOverrides
        p[k2NotifBlockedApps] = s.notifBlockedApps
        p[k3CapsuleEnabled] = s.capsuleEnabled
        p[k3CapsuleApps] = s.capsuleApps
        p[k3CapsuleMode] = s.capsuleMode
        p[k3CapsuleSeconds] = s.capsuleSeconds
        p[k3CapsuleHideText] = s.capsuleHideText
    }
}
