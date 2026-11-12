package com.horigin.app.overlay

import android.app.Notification
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import com.horigin.app.ui.CaptureActivity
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
import kotlinx.coroutines.launch

/** Foreground service that keeps the island overlay alive. */
class OverlayService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var window: IslandWindow? = null
    private var detector: FullscreenDetector? = null
    private var battery: BatterySource? = null
    private var notification: Notification? = null
    private var micRequested = false
    private var sampler: ScreenSampler? = null
    private var captureActive = false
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
                )
            }.distinctUntilChanged().collectLatest { i ->
                // Sampling runs only while the island is on screen; it stops with the screen off.
                if (i.db && i.active && i.mic) NoiseSource.start(this@OverlayService) else NoiseSource.stop()
                if (!i.ram && !i.db && !i.weather) {
                    IslandManager.hide(IslandKind.INFO)
                    return@collectLatest
                }
                if (!i.active) return@collectLatest
                while (true) {
                    val ram = if (i.ram) RamSource.read(this@OverlayService) else null
                    val weather = if (i.weather) WeatherSource.current.value else null
                    if (ram == null && !i.db && weather == null) {
                        // Weather is on but nothing has been downloaded yet.
                        IslandManager.hide(IslandKind.INFO)
                        delay(1000)
                        continue
                    }
                    IslandManager.show(
                        IslandContent.Info(
                            ram?.first, ram?.second ?: 0L, i.db,
                            NoiseSource.level.value, NoiseSource.average, NoiseSource.peak, weather,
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
        scope.launch { ScreenSampler.light.collect { recomputeBackground() } }
        scope.launch {
            AppSettings.state.collect { st ->
                if ((!st.exactColor || (st.bgColor ushr 24) != 0) && sampler != null) stopCapture("switched off")
            }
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
        // Screen capture consent does not survive a restart; offer to give it again.
        scope.launch {
            delay(4000)
            postCaptureNotification()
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
        if (intent?.action == ACTION_CAPTURE) {
            val code = intent.getIntExtra(EXTRA_CODE, 0)
            @Suppress("DEPRECATION")
            val data: Intent? = intent.getParcelableExtra(EXTRA_DATA)
            if (data != null) startCaptureInternal(code, data)
            return START_STICKY
        }
        if (intent?.action == ACTION_REFRESH && micRequested && !micActive.value) {
            applyForeground(mic = true)
        }
        return START_STICKY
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
     * - another app in front (known only with Usage access): light unless the phone is in dark mode,
     *   since app top bars follow the system theme;
     * - home screen, or front app unknown: the wallpaper's brightness.
     */
    private fun recomputeBackground() {
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val front = foreground
        val home = homePackage
        val themed = if (front != null && front.pkg != home && !IslandManager.fullscreen.value) {
            ForegroundApp.lightTop(this, front)
        } else {
            null
        }
        val measured = ScreenSampler.light.value
        val (light, why) = when {
            measured != null -> measured to "measured on screen"
            IslandManager.fullscreen.value -> false to "fullscreen"
            front != null && front.pkg != home && themed != null -> themed to "app theme of ${front.pkg}"
            front != null && front.pkg != home -> !dark to "app ${front.pkg} (dark mode=$dark)"
            front != null -> wallpaperLight to "home screen wallpaper"
            else -> wallpaperLight to "wallpaper (front app unknown)"
        }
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
        sampler?.stop()
        sampler = null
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
    private fun startCaptureInternal(code: Int, data: Intent) {
        stopCapture("restart")
        captureActive = true
        applyForeground(micRequested)
        val projection = try {
            getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)
        } catch (e: Exception) {
            DebugLog.log("Sampler", "projection refused: ${e.javaClass.simpleName}")
            null
        }
        val island = window
        if (projection == null || island == null) {
            captureActive = false
            applyForeground(micRequested)
            return
        }
        val metrics = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        val s = ScreenSampler(
            projection, metrics.width(), metrics.height(), resources.displayMetrics.densityDpi,
            geometry = { island.currentGeometry() },
            onStopped = { scope.launch { onCaptureStopped() } },
        )
        if (s.start()) {
            sampler = s
            getSystemService(NotificationManager::class.java).cancel(CAPTURE_NOTIFICATION_ID)
        } else {
            captureActive = false
            applyForeground(micRequested)
        }
    }

    private fun stopCapture(why: String) {
        val s = sampler ?: return
        sampler = null
        s.stop()
        captureActive = false
        applyForeground(micRequested)
        DebugLog.log("Sampler", "stopped: $why")
    }

    /** The system ended the capture (e.g. after a restart); offer to switch it back on. */
    private fun onCaptureStopped() {
        if (sampler == null) return
        sampler = null
        captureActive = false
        applyForeground(micRequested)
        recomputeBackground()
        postCaptureNotification()
    }

    private fun postCaptureNotification() {
        val st = AppSettings.state.value
        if (!st.exactColor || (st.bgColor ushr 24) != 0 || sampler != null) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CAPTURE_CHANNEL_ID, getString(R.string.capture_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val pi = PendingIntent.getActivity(
            this, 2, Intent(this, CaptureActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        nm.notify(
            CAPTURE_NOTIFICATION_ID,
            Notification.Builder(this, CAPTURE_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_island)
                .setContentTitle(getString(R.string.capture_stopped_title))
                .setContentText(getString(R.string.capture_stopped_text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build(),
        )
    }

    private fun applyForeground(mic: Boolean) {
        val n = notification ?: buildNotification().also { notification = it }
        val base = (if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0) or
            (if (captureActive) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0)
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
        try {
            if (base != 0) startForeground(NOTIFICATION_ID, n, base) else startForeground(NOTIFICATION_ID, n)
        } catch (e: Exception) {
            DebugLog.log("Service", "foreground type refused: ${e.javaClass.simpleName}")
            captureActive = false
            val plain = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            if (plain != 0) startForeground(NOTIFICATION_ID, n, plain) else startForeground(NOTIFICATION_ID, n)
        }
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
        private const val ACTION_CAPTURE = "com.horigin.app.action.CAPTURE"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"
        private const val CAPTURE_CHANNEL_ID = "capture"
        private const val CAPTURE_NOTIFICATION_ID = 2

        /** Hands the screen capture consent to the service (call from the consent activity). */
        fun startCapture(context: Context, code: Int, data: Intent) {
            try {
                context.startForegroundService(
                    Intent(context, OverlayService::class.java).setAction(ACTION_CAPTURE)
                        .putExtra(EXTRA_CODE, code).putExtra(EXTRA_DATA, data),
                )
            } catch (e: RuntimeException) {
                DebugLog.log("Sampler", "service refused: ${e.javaClass.simpleName}")
            }
        }
        private const val CHANNEL_ID = "island_service"
        private const val NOTIFICATION_ID = 1
        private const val REMEASURE_MS = 3000L
        private const val CALL_POLL_MS = 2000L
        private const val FOREGROUND_POLL_MS = 1500L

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
