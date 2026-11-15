package com.horigin.app.overlay

import android.app.Notification
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.IBinder
import android.view.Display
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.IslandKind
import com.horigin.app.core.IslandManager
import com.horigin.app.core.PermissionChecker
import com.horigin.app.sources.BatterySource
import com.horigin.app.sources.ForegroundApp
import com.horigin.app.sources.LunarCalendar
import com.horigin.app.core.IslandContent
import com.horigin.app.sources.MediaSource
import com.horigin.app.sources.NoiseSource
import com.horigin.app.sources.RamSource
import com.horigin.app.sources.WeatherSource
import com.horigin.app.sources.NotifListener
import com.horigin.app.tiles.MasterTile
import com.horigin.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Foreground service that keeps the island overlay alive. */
class OverlayService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var window: IslandWindow? = null
    private var detector: FullscreenDetector? = null
    private var battery: BatterySource? = null
    private var notification: Notification? = null
    private var micRequested = false
    private var modeListener: Any? = null
    private var wallpaperLight = false
    private var foreground: ForegroundApp.Front? = null
    private var backgroundReason = ""
    private val homePackage: String? by lazy { ForegroundApp.homePackage(this) }
    private val wallpaperListener = WallpaperManager.OnColorsChangedListener { _, _ -> updateBackground() }

    private data class InfoInputs(
        val ram: Boolean,
        val db: Boolean,
        val active: Boolean,
        val mic: Boolean,
        val weather: Boolean,
        val lunar: Boolean,
        val lunarSwapMs: Long,
    )

    private data class WeatherInputs(val on: Boolean, val place: String, val lat: String, val lon: String)

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> IslandManager.screenOn.value = false
                Intent.ACTION_SCREEN_ON -> {
                    IslandManager.screenOn.value = true
                    // A swiped-away info capsule (RAM, noise, weather) returns with the next screen-on.
                    IslandManager.restore(IslandKind.INFO)
                }
                Intent.ACTION_USER_PRESENT -> remeasure()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AppSettings.init(applicationContext)
        applyForeground(mic = false)
        if (!PermissionChecker.canOverlay(this)) {
            DebugLog.log("Service", "no overlay permission, stopping")
            stopSelf()
            return
        }
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val windowContext = createDisplayContext(display)
            .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        IslandManager.screenOn.value = display.state != Display.STATE_OFF
        val island = IslandWindow(windowContext)
        if (!island.attach()) {
            stopSelf()
            return
        }
        window = island
        // Always on, so the log shows the fullscreen state; the setting only decides about hiding.
        detector = FullscreenDetector(windowContext).also { it.attach() }
        battery = BatterySource(this).also { it.start() }
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        if (NotifListener.connected.value) MediaSource.start(applicationContext)

        scope.launch {
            AppSettings.state.collect { s ->
                IslandManager.dualEnabled.value = s.dualIsland
                if (!s.musicEnabled) IslandManager.hide(IslandKind.MEDIA) else MediaSource.refresh()
                if (!s.chargeEnabled) IslandManager.hide(IslandKind.CHARGE)
                if (!s.notifEnabled) IslandManager.hide(IslandKind.NOTIF)
                if (!s.callEnabled) IslandManager.hide(IslandKind.CALL)
                if (!s.progressEnabled) IslandManager.hide(IslandKind.PROGRESS)
                // The microphone foreground type is only added while the noise meter is switched on.
                val wantMic = s.dbEnabled && NoiseSource.hasPermission(this@OverlayService)
                if (wantMic != micRequested) {
                    micRequested = wantMic
                    applyForeground(wantMic)
                }
            }
        }
        scope.launch {
            combine(
                AppSettings.state,
                IslandManager.screenOn,
                IslandManager.fullscreen,
                micActive,
            ) { s, on, fs, mic ->
                InfoInputs(
                    s.ramEnabled, s.dbEnabled, on && !(fs && s.hideInFullscreen), mic,
                    s.weatherEnabled && s.weatherLat.isNotEmpty(),
                    s.lunarEnabled,
                    s.lunarSwapSeconds * 1000L,
                )
            }.distinctUntilChanged().collectLatest { i ->
                // Sampling runs only while the island is on screen; it stops with the screen off.
                if (i.db && i.active && i.mic) NoiseSource.start(this@OverlayService) else NoiseSource.stop()
                if (!i.ram && !i.db && !i.weather && !i.lunar) {
                    IslandManager.hide(IslandKind.INFO)
                    return@collectLatest
                }
                if (!i.active) return@collectLatest
                while (true) {
                    val ram = if (i.ram) RamSource.read(this@OverlayService) else null
                    val weather = if (i.weather) WeatherSource.current.value else null
                    val lunar = if (i.lunar) lunarToday() else null
                    if (ram == null && !i.db && weather == null && lunar == null) {
                        // Weather is on but nothing has been downloaded yet.
                        IslandManager.hide(IslandKind.INFO)
                        delay(1000)
                        continue
                    }
                    IslandManager.show(
                        IslandContent.Info(
                            ram?.first, ram?.second ?: 0L, i.db,
                            NoiseSource.level.value, NoiseSource.average, NoiseSource.peak, weather, lunar,
                            lunarTurn = lunar != null &&
                                ((ram == null && !i.db && weather == null) || (System.currentTimeMillis() / i.lunarSwapMs) % 2 == 1L),
                        ),
                    )
                    delay(1000)
                }
            }
        }
        // Weather: downloaded only while the switch is on and the screen is lit, at most every 30 min.
        scope.launch {
            combine(AppSettings.state, IslandManager.screenOn) { s, on ->
                WeatherInputs(s.weatherEnabled && on, s.weatherPlace, s.weatherLat, s.weatherLon)
            }.distinctUntilChanged().collectLatest { w ->
                if (!AppSettings.state.value.weatherEnabled) WeatherSource.clear()
                if (!w.on || w.lat.isEmpty() || w.lon.isEmpty()) return@collectLatest
                while (true) {
                    WeatherSource.refresh(w.place, w.lat, w.lon)
                    delay(if (WeatherSource.current.value == null) 60_000L else WeatherSource.REFRESH_MS)
                }
            }
        }
        // Display metrics and insets read on the lock screen (service started at boot) can be empty
        // or stale and no callback is guaranteed afterwards, so re-measure while the screen is on.
        scope.launch {
            IslandManager.screenOn.collectLatest { on ->
                while (on) {
                    delay(REMEASURE_MS)
                    remeasure()
                }
            }
        }
        // Text colour of a transparent capsule follows the brightness of the wallpaper behind it.
        updateBackground()
        try {
            WallpaperManager.getInstance(this).addOnColorsChangedListener(wallpaperListener, Handler(Looper.getMainLooper()))
        } catch (e: RuntimeException) {
            DebugLog.log("Background", "wallpaper listener failed: ${e.javaClass.simpleName}")
        }
        // The text colour of a transparent capsule also depends on the front app and on fullscreen.
        scope.launch { IslandManager.fullscreen.collect { recomputeBackground() } }
        scope.launch {
            AppSettings.state.map { it.textOverrides }.distinctUntilChanged().collect { recomputeBackground() }
        }
        scope.launch {
            combine(AppSettings.state, IslandManager.screenOn) { st, on -> on && (st.bgColor ushr 24) == 0 }
                .distinctUntilChanged()
                .collectLatest { watch ->
                    if (!watch) {
                        foreground = null
                        ForegroundApp.clear()
                        recomputeBackground()
                        return@collectLatest
                    }
                    while (true) {
                        val front = ForegroundApp.current(this@OverlayService)
                        if (front != foreground) {
                            foreground = front
                            recomputeBackground()
                        }
                        delay(FOREGROUND_POLL_MS)
                    }
                }
        }
        // Calls: the audio mode is IN_CALL for phone calls and IN_COMMUNICATION for app calls
        // (Zalo, Messenger, WhatsApp...). No permission is needed to read it.
        if (Build.VERSION.SDK_INT >= 31) {
            val listener = AudioManager.OnModeChangedListener { updateCall() }
            modeListener = listener
            getSystemService(AudioManager::class.java).addOnModeChangedListener(mainExecutor, listener)
            updateCall()
        } else {
            scope.launch {
                IslandManager.screenOn.collectLatest { on ->
                    while (on) {
                        updateCall()
                        delay(CALL_POLL_MS)
                    }
                }
            }
        }
        _running.value = true
        MasterTile.requestUpdate(this)
        DebugLog.log("Service", "started, sdk=${Build.VERSION.SDK_INT}")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            AppSettings.edit { copy(masterEnabled = false) }
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_REFRESH && micRequested && !micActive.value) {
            applyForeground(mic = true)
        }
        return START_STICKY
    }

    private var lunarFor = ""
    private var lunarCached: LunarCalendar.LunarDate? = null

    /** Today's lunar date, recomputed only when the (local) solar date changes. */
    private fun lunarToday(): LunarCalendar.LunarDate {
        val c = java.util.Calendar.getInstance()
        val d = c.get(java.util.Calendar.DAY_OF_MONTH)
        val m = c.get(java.util.Calendar.MONTH) + 1
        val y = c.get(java.util.Calendar.YEAR)
        val key = "$d/$m/$y"
        lunarCached?.let { if (key == lunarFor) return it }
        return LunarCalendar.fromSolar(d, m, y).also {
            lunarCached = it
            lunarFor = key
        }
    }

    private fun updateCall() {
        val mode = getSystemService(AudioManager::class.java).mode
        val call = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
        if (IslandManager.inCall.value != call) {
            IslandManager.inCall.value = call
            DebugLog.log("Call", "in call=$call (audio mode $mode)")
        }
    }

    /**
     * Light or dark background behind the island. The wallpaper's own hint is used (the same one
     * the launcher uses for its icons and clock); without it, the system light/dark mode.
     * An app cannot read the pixels of other apps without screen recording, so over apps this
     * follows the wallpaper too; a soft halo around the text keeps it readable either way.
     */
    private fun updateBackground() {
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val colors: WallpaperColors? = try {
            WallpaperManager.getInstance(this).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
        } catch (e: Exception) {
            null
        }
        val light = when {
            colors == null -> !dark
            Build.VERSION.SDK_INT >= 31 ->
                (colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT) != 0 ||
                    colors.primaryColor.luminance() > 0.6f
            else -> colors.primaryColor.luminance() > 0.5f
        }
        wallpaperLight = light
        recomputeBackground()
    }

    /**
     * What is behind the island:
     * - fullscreen (videos, games): treated as dark;
     * - a colour the user picked for this screen by double-tapping the capsule;
     * - another app in front (known only with Usage access): its theme, else the system dark mode;
     * - home screen, or front app unknown: the wallpaper's brightness.
     */
    private fun recomputeBackground() {
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val front = foreground
        val home = homePackage
        val full = IslandManager.fullscreen.value
        val key = when {
            full || front == null -> null
            front.pkg == home -> "home|$dark"
            else -> "${front.pkg}|$dark"
        }
        val picked = key?.let { k ->
            AppSettings.state.value.textOverrides.firstOrNull { it.startsWith("$k|") }?.endsWith("|L")
        }
        val themed = if (picked == null && front != null && front.pkg != home && !full) {
            ForegroundApp.lightTop(this, front)
        } else {
            null
        }
        val (light, why) = when {
            full -> false to "fullscreen"
            picked != null -> picked to "user choice for $key"
            front != null && front.pkg != home && themed != null -> themed to "app theme of ${front.pkg}/${front.cls}"
            front != null && front.pkg != home -> !dark to "app ${front.pkg} (dark mode=$dark)"
            front != null -> wallpaperLight to "home screen wallpaper"
            else -> wallpaperLight to "wallpaper (front app unknown)"
        }
        IslandManager.backgroundKey.value = key
        if (IslandManager.lightBackground.value != light || why != backgroundReason) {
            IslandManager.lightBackground.value = light
            backgroundReason = why
            DebugLog.log("Background", "light=$light from $why")
        }
    }

    private fun remeasure() {
        detector?.recheck()
        window?.refreshGeometry()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        window?.onConfigurationChanged()
        ForegroundApp.clearThemeCache()
        updateBackground()
    }

    override fun onDestroy() {
        scope.cancel()
        if (window != null) {
            try {
                unregisterReceiver(screenReceiver)
            } catch (e: IllegalArgumentException) {
                DebugLog.log("Service", "screen receiver was not registered")
            }
        }
        battery?.stop()
        try {
            WallpaperManager.getInstance(this).removeOnColorsChangedListener(wallpaperListener)
        } catch (e: RuntimeException) {
            DebugLog.log("Background", "wallpaper listener removal failed: ${e.javaClass.simpleName}")
        }
        if (Build.VERSION.SDK_INT >= 31) {
            (modeListener as? AudioManager.OnModeChangedListener)?.let {
                getSystemService(AudioManager::class.java).removeOnModeChangedListener(it)
            }
        }
        modeListener = null
        IslandManager.inCall.value = false
        NoiseSource.stop()
        _micActive.value = false
        MediaSource.stop()
        detector?.detach()
        window?.detach()
        window = null
        IslandManager.clear()
        _running.value = false
        MasterTile.requestUpdate(this)
        DebugLog.log("Service", "stopped")
        super.onDestroy()
    }

    /**
     * (Re)enters the foreground. The microphone type can only be added while the app is in a state
     * that allows it (app or tile in front); when the system refuses, the service keeps running
     * without the noise meter and tries again the next time the app is opened.
     */
    private fun applyForeground(mic: Boolean) {
        val n = notification ?: buildNotification().also { notification = it }
        val base = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        if (mic) {
            try {
                startForeground(NOTIFICATION_ID, n, base or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                _micActive.value = true
                DebugLog.log("Service", "microphone type active")
                return
            } catch (e: Exception) {
                DebugLog.log("Service", "microphone type refused: ${e.javaClass.simpleName}")
            }
        }
        _micActive.value = false
        if (base != 0) startForeground(NOTIFICATION_ID, n, base) else startForeground(NOTIFICATION_ID, n)
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.fgs_channel), NotificationManager.IMPORTANCE_MIN)
                .apply { setShowBadge(false) },
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, OverlayService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_island)
            .setContentTitle(getString(R.string.fgs_title))
            .setContentText(getString(R.string.fgs_text))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.fgs_stop), stop).build())
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.horigin.app.action.STOP"
        const val ACTION_REFRESH = "com.horigin.app.action.REFRESH"
        private const val CHANNEL_ID = "island_service"
        private const val NOTIFICATION_ID = 1
        private const val REMEASURE_MS = 3000L
        private const val CALL_POLL_MS = 2000L
        private const val FOREGROUND_POLL_MS = 800L

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running

        private val _micActive = MutableStateFlow(false)

        /** True while the service holds the microphone foreground type (noise meter can record). */
        val micActive: StateFlow<Boolean> = _micActive

        /** Asks a running service to retry the microphone type; call while the app is in front. */
        fun refresh(context: Context) {
            if (!_running.value) return
            try {
                context.startService(Intent(context, OverlayService::class.java).setAction(ACTION_REFRESH))
            } catch (e: RuntimeException) {
                DebugLog.log("Service", "refresh refused: ${e.javaClass.simpleName}")
            }
        }

        /** Returns false when the overlay permission is missing or the system refuses the start. */
        fun start(context: Context): Boolean {
            if (!PermissionChecker.canOverlay(context)) return false
            return try {
                context.startForegroundService(Intent(context, OverlayService::class.java))
                true
            } catch (e: RuntimeException) {
                DebugLog.log("Service", "start refused: ${e.javaClass.simpleName}")
                false
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayService::class.java))
        }
    }
}
