package com.horigin.app.overlay

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
import com.horigin.app.core.DebugLog
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Window of the drop card (`TYPE_APPLICATION_OVERLAY`): exists only while a card is on screen, without a
 * foreground service. An invisible one-pixel window waits in between, see [standBy]. Main thread only.
 * Every failure returns false so the caller uses the phone's own capsule instead.
 */
@SuppressLint("StaticFieldLeak") // Holds a window context for the seconds a card is visible, never an Activity.
object DropCard {
    private var host: Host? = null

    private val _failure = MutableStateFlow<String?>(null)

    /** Why the last card could not be drawn; null when it was, or when none was tried. Shown in the settings. */
    val failure: StateFlow<String?> = _failure

    /** The glass needs runtime shaders; older phones keep the capsule. */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= 33

    fun canDraw(context: Context): Boolean = supported && Settings.canDrawOverlays(context)

    /** Whether the last card got the system's blur; null before the first one. */
    var blurred: Boolean? = null

    private var waiting: View? = null

    private data class WallpaperMood(val top: Int, val bottom: Int, val dark: Boolean?)

    private var wallpaperWatching = false
    private var cachedMood: WallpaperMood? = null

    private fun ensureWallpaperWatch(app: Context): WallpaperMood {
        if (!wallpaperWatching) {
            wallpaperWatching = true
            val wm = runCatching { WallpaperManager.getInstance(app) }.getOrNull()
            val initial = runCatching { wm?.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) }.getOrNull()
            cachedMood = moodFrom(initial)
            runCatching {
                wm?.addOnColorsChangedListener(
                    { colors, which ->
                        if ((which and WallpaperManager.FLAG_SYSTEM) != 0) {
                            val next = moodFrom(colors)
                            cachedMood = next
                            if (Build.VERSION.SDK_INT >= 33) {
                                host?.view?.onEnvironmentChanged(next.top, next.bottom, next.dark)
                            }
                        }
                    },
                    Handler(Looper.getMainLooper()),
                )
            }
        }
        return cachedMood ?: moodFrom(null)
    }

    private fun moodFrom(c: WallpaperColors?): WallpaperMood {
        if (c == null) return WallpaperMood(0xFFE9E2F6.toInt(), 0xFFFFE6D8.toInt(), null)
        val top = pale(c.primaryColor, 0.13f)
        val bottom = pale(c.secondaryColor ?: c.primaryColor, 0.20f)
        val supportsDarkText = Build.VERSION.SDK_INT >= 31 &&
            (c.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT) != 0
        val dark = if (supportsDarkText) false else DropContrast.isDarkColor(c.primaryColor.toArgb())
        return WallpaperMood(top, bottom, dark)
    }

    private fun pale(color: Color, most: Float): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color.toArgb(), hsv)
        return Color.HSVToColor(floatArrayOf(hsv[0], min(hsv[1] * 0.4f, most), 1f))
    }

    /** Re-applies ink contrast immediately on any open card when settings change. */
    fun refreshContrast() {
        if (Build.VERSION.SDK_INT >= 33) host?.view?.refreshContrast()
    }

    /** Live physical screen orientation via WindowManager bounds (reliable inside background services). */
    fun isLandscape(context: Context): Boolean = try {
        val disp = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val b = context.createDisplayContext(disp).getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
        b.width() > b.height()
    } catch (_: RuntimeException) {
        context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }

    /**
     * Keeps one invisible pixel on screen while the drop card or the call buttons are in use. An app with a visible overlay
     * window is not treated as a background app, so the phone has less reason to freeze it, and the glass
     * shader is compiled before the first message needs it. Draws once, takes no touches.
     */
    fun standBy(context: Context, on: Boolean) {
        val old = waiting
        if (!on || !Settings.canDrawOverlays(context)) {
            waiting = null
            if (old != null) runCatching { old.context.getSystemService(WindowManager::class.java).removeViewImmediate(old) }
            return
        }
        if (supported) ensureWallpaperWatch(context.applicationContext)
        if (old != null) return
        try {
            val app = context.applicationContext
            val view = if (Build.VERSION.SDK_INT >= 33) WarmPixel(app) else View(app)
            val params = overlayParams(1, 1).apply {
                flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                alpha = 0f
            }
            app.getSystemService(WindowManager::class.java).addView(view, params)
            waiting = view
        } catch (e: RuntimeException) {
            DebugLog.log("Drop") { "stand-by failed: ${e.javaClass.simpleName}" }
        }
    }

    @RequiresApi(33)
    private class WarmPixel(context: Context) : View(context) {
        private val paint = Paint().apply {
            shader = GlassShader(1f, CameraHole(0f, 0f, 1f), Color.WHITE, Color.WHITE).also {
                it.set(DropFrame(0f, 0f, 1f, 1f, 0f, 0f, 0f, 0f, 0f, 0f), extraLight = 0f, milk = 0f)
            }.shader
        }

        override fun onDraw(canvas: Canvas) = canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }

    fun show(context: Context, model: DropModel): Boolean {
        if (Build.VERSION.SDK_INT < 33 || !canDraw(context)) return false
        val app = context.applicationContext
        val mood = ensureWallpaperWatch(app)
        val open = host
        if (open != null && !open.leaving) {
            // Never pull the card away from under someone who is writing (unless an incoming call arrives).
            if (open.view.typing && !model.isCall) return false
            if (open.view.typing) open.view.endTyping()
            open.view.onEnvironmentChanged(mood.top, mood.bottom, mood.dark)
            open.update(model)
            return true
        }
        open?.detach()
        host = null
        // Some phones refuse one kind of window context; the plain one is the second try.
        for (windowContext in listOf(true, false)) {
            try {
                host = Host(app, windowContext, mood).also { it.attach(model) }
                _failure.value = null
                return true
            } catch (e: Exception) {
                val at = e.stackTrace.firstOrNull()
                _failure.value = "${e.javaClass.simpleName}: ${e.message.orEmpty().take(160)} (${at?.className?.substringAfterLast('.')}.${at?.methodName})"
                DebugLog.log("Drop") { "window failed, windowContext=$windowContext: ${_failure.value}" }
            }
        }
        return false
    }

    /** Someone is writing a reply on the card right now. */
    val typing: Boolean get() = Build.VERSION.SDK_INT >= 33 && host?.view?.typing == true

    fun hide(animated: Boolean = true) {
        if (Build.VERSION.SDK_INT < 33) return
        val h = host ?: return
        if (animated) h.leave() else h.drop()
    }

    @RequiresApi(33)
    private class Host(app: Context, windowContext: Boolean, mood: WallpaperMood) : DropCardView.Callbacks {
        private val main = Handler(Looper.getMainLooper())
        private val ctx: Context = app
            .createDisplayContext(app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY))
            .let { if (windowContext) it.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null) else it }
        private val wm = ctx.getSystemService(WindowManager::class.java)
        val view: DropCardView
        private var model: DropModel? = null
        private var backCallback: OnBackInvokedCallback? = null
        var leaving = false
            private set
        private val expire = Runnable { leave() }
        private val params = overlayParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)

        init {
            val density = ctx.resources.displayMetrics.density
            val metrics = wm.currentWindowMetrics
            val screenW = metrics.bounds.width()
            val screenH = metrics.bounds.height()
            val bar = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
            val cut = metrics.windowInsets.displayCutout?.boundingRects
                ?.filter { it.top <= 0 && it.width() > 0 && it.height() in 1 until screenH / 4 }
                ?.minByOrNull { abs(it.centerX() - screenW / 2) }
            val hole = if (cut != null) {
                val d = min(cut.width(), cut.height())
                CameraHole(cut.exactCenterX(), cut.bottom - d / 2f, d / 2f)
            } else {
                CameraHole(screenW / 2f, bar / 2f, 9f * density)
            }
            view = DropCardView(
                context = ctx,
                hole = hole,
                cardTop = maxOf(bar, cut?.bottom ?: 0) + (8 * density).roundToInt(),
                cardWidth = min(screenW - (24 * density).roundToInt(), (480 * density).roundToInt()),
                glassTop = mood.top,
                glassBottom = mood.bottom,
                wallpaperDark = mood.dark,
                host = this,
            )
            DebugLog.log("Drop") { "cut=${cut != null} bar=$bar w=$screenW wpDark=${mood.dark}" }
        }

        fun attach(first: DropModel) {
            model = first
            try {
                wm.addView(view, params)
                view.show(first)
            } catch (e: RuntimeException) {
                // Also when only filling the card failed: nobody else holds this window, it would stay for good.
                detach()
                throw e
            }
        }

        fun update(next: DropModel) {
            model = next
            view.show(next)
        }

        override fun leave() {
            if (leaving) return
            leaving = true
            main.removeCallbacks(expire)
            view.leave { main.post(::detach) }
            model?.onGone?.invoke()
        }

        override fun userDismissedUpward() {
            if (leaving) return
            model?.onUserDismiss?.invoke()
            leave()
        }

        override fun swipeOutHorizontally(direction: Float) {
            if (leaving) return
            leaving = true
            main.removeCallbacks(expire)
            model?.onUserDismiss?.invoke()
            view.slideOutHorizontally(direction) { main.post(::detach) }
            model?.onGone?.invoke()
        }

        /** Gone at once: the screen went off or the feature was switched off. */
        fun drop() {
            val tell = !leaving
            leaving = true
            detach()
            if (tell) model?.onGone?.invoke()
        }

        fun detach() {
            main.removeCallbacksAndMessages(null)
            view.stop()
            unregisterBack()
            if (view.parent != null || view.isAttachedToWindow) runCatching { wm.removeViewImmediate(view) }
            if (host === this) host = null
        }

        override fun keepFor(ms: Long) {
            main.removeCallbacks(expire)
            if (!leaving) main.postDelayed(expire, ms)
        }

        override fun setTyping(on: Boolean) {
            if (!on) ctx.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(view.windowToken, 0)
            val notFocusable = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            val watchOutside = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            params.flags = if (on) {
                (params.flags or watchOutside) and notFocusable.inv()
            } else {
                (params.flags or notFocusable) and watchOutside.inv()
            }
            params.softInputMode = if (on) {
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            } else {
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            }
            runCatching { wm.updateViewLayout(view, params) }
            if (on) {
                registerBack()
            } else {
                unregisterBack()
            }
        }

        private fun registerBack() {
            if (backCallback != null) return
            val cb = OnBackInvokedCallback { view.endTyping() }
            view.findOnBackInvokedDispatcher()
                ?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
            backCallback = cb
        }

        private fun unregisterBack() {
            val cb = backCallback ?: return
            backCallback = null
            view.findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(cb)
        }

        override fun sendReply(action: Notification.Action, text: String): Boolean {
            val inputs = action.remoteInputs ?: return false
            val results = Bundle()
            for (i in inputs) if (i.allowFreeFormInput) results.putCharSequence(i.resultKey, text)
            val fill = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            RemoteInput.addResultsToIntent(inputs, fill, results)
            RemoteInput.setResultsSource(fill, RemoteInput.SOURCE_FREE_FORM_INPUT)
            return send(action.actionIntent, fill)
        }

        override fun fire(action: Notification.Action): Boolean = send(action.actionIntent, null)

        override fun fireIntent(intent: PendingIntent?, key: String, answered: Boolean): Boolean {
            val ok = send(intent, null)
            // The call is taken care of here, so the buttons beside the thumb go too and stay away.
            if (ok) CallButtons.taken(ctx, listOfNotNull(key, CallButtons.showing), answered)
            CallButtons.hide()
            return ok
        }

        private fun send(intent: PendingIntent?, fill: Intent?): Boolean = sendFrom(ctx, intent, fill)
    }

    /** Fires another app's intent; false when it is gone or refused. */
    @Suppress("DEPRECATION")
    fun sendFrom(context: Context, intent: PendingIntent?, fill: Intent?): Boolean {
        if (intent == null) return false
        return try {
            val options = ActivityOptions.makeBasic()
            if (Build.VERSION.SDK_INT >= 34) {
                options.setPendingIntentBackgroundActivityStartMode(
                    if (Build.VERSION.SDK_INT >= 36) {
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
                    } else {
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    },
                )
            }
            intent.send(context, 0, fill, null, null, null, options.toBundle())
            true
        } catch (e: PendingIntent.CanceledException) {
            DebugLog.log("Drop") { "intent cancelled" }
            false
        } catch (e: RuntimeException) {
            DebugLog.log("Drop") { "intent failed: ${e.javaClass.simpleName}" }
            false
        }
    }

    internal fun overlayParams(width: Int, height: Int) = WindowManager.LayoutParams(
        width,
        height,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        fitInsetsTypes = 0
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        title = "MagicCapsuleNoti"
    }
}
