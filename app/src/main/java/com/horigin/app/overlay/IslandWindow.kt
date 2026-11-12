package com.horigin.app.overlay

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.IslandContent
import com.horigin.app.core.IslandKind
import com.horigin.app.core.IslandManager
import com.horigin.app.core.IslandUiState
import com.horigin.app.core.SettingsData
import com.horigin.app.sources.MediaSource
import com.horigin.app.overlay.ui.IslandActions
import com.horigin.app.overlay.ui.IslandRoot
import com.horigin.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Owns the pill-sized overlay window. The window is never larger than its content. */
class IslandWindow(private val windowContext: Context) : IslandActions {
    private val wm = windowContext.getSystemService(WindowManager::class.java)
    private val owner = OverlayLifecycleOwner()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val geometry = mutableStateOf(Geometry())
    private var root: View? = null
    private var last: Inputs? = null
    private var loggedGeometry = ""
    private var loggedHidden = ""
    private var blurJob: kotlinx.coroutines.Job? = null

    private data class Inputs(val s: SettingsData, val ui: IslandUiState, val fullscreen: Boolean, val screenOn: Boolean)

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        title = "HOriginIsland"
    }

    fun attach(): Boolean {
        if (root != null) return true
        val layout = OutsideTouchLayout(windowContext) {
            if (IslandManager.uiState.value.expanded) DebugLog.log("Island", "outside touch, collapsing")
            IslandManager.setExpanded(false)
        }
        val compose = ComposeView(windowContext).apply {
            setContent { IslandRoot(geometry.value, this@IslandWindow) }
        }
        owner.attachTo(layout)
        layout.addView(
            compose,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT),
        )
        owner.create()
        val geo = IslandGeometry.compute(wm, density(), AppSettings.state.value)
        geometry.value = geo
        params.x = geo.xPx
        params.y = geo.yPx
        try {
            wm.addView(layout, params)
        } catch (e: RuntimeException) {
            DebugLog.log("Island", "addView failed: ${e.javaClass.simpleName}")
            return false
        }
        owner.resume()
        root = layout
        scope.launch {
            combine(
                AppSettings.state,
                IslandManager.uiState,
                IslandManager.fullscreen,
                IslandManager.screenOn,
            ) { s, ui, fs, on -> Inputs(s, ui, fs, on) }.collect { update(it) }
        }
        return true
    }

    /** Called on rotation / display changes. Metrics can lag the callback, so re-check shortly after. */
    fun onConfigurationChanged() {
        last?.let { update(it) }
        scope.launch {
            delay(350)
            last?.let { update(it) }
        }
    }

    /**
     * Real frosted glass: asks the system to blur what is behind the window. The blur covers the
     * whole window rectangle, so it is only used for the opened panel, once it has finished
     * growing and the window is exactly the size of the panel. Devices that do not offer
     * cross-window blur keep the painted glass.
     */
    private fun updateBlur(view: View, wanted: Boolean) {
        if (Build.VERSION.SDK_INT < 31) return
        val on = params.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND != 0
        if (!wanted) {
            blurJob?.cancel()
            blurJob = null
            if (on) setBlur(view, false)
            return
        }
        if (on || blurJob != null) return
        if (!wm.isCrossWindowBlurEnabled) {
            if (loggedBlur != "unsupported") {
                loggedBlur = "unsupported"
                DebugLog.log("Glass", "system blur not available, using painted glass")
            }
            return
        }
        blurJob = scope.launch {
            delay(BLUR_AFTER_MS)
            blurJob = null
            if (root === view && IslandManager.uiState.value.expanded) setBlur(view, true)
        }
    }

    private var loggedBlur = ""

    private fun setBlur(view: View, enable: Boolean) {
        if (Build.VERSION.SDK_INT < 31) return
        if (enable) {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            params.blurBehindRadius = (BLUR_RADIUS_DP * density()).roundToInt()
        } else {
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
            params.blurBehindRadius = 0
        }
        try {
            wm.updateViewLayout(view, params)
            IslandManager.realBlur.value = enable
            if (loggedBlur != "on=$enable") {
                loggedBlur = "on=$enable"
                DebugLog.log("Glass", "system blur $enable")
            }
        } catch (e: RuntimeException) {
            IslandManager.realBlur.value = false
            DebugLog.log("Glass", "blur change failed: ${e.javaClass.simpleName}")
        }
    }

    /** Re-measures the display (status bar, cutout); cheap, and a no-op when nothing changed. */
    fun refreshGeometry() {
        last?.let { update(it) }
    }

    fun detach() {
        scope.cancel()
        IslandManager.realBlur.value = false
        val view = root ?: return
        root = null
        try {
            wm.removeView(view)
        } catch (e: RuntimeException) {
            DebugLog.log("Island", "removeView failed: ${e.javaClass.simpleName}")
        }
        owner.destroy()
    }

    private fun density() = windowContext.resources.displayMetrics.density

    private fun update(input: Inputs) {
        last = input
        val view = root ?: return
        val geo = IslandGeometry.compute(wm, density(), input.s)
        geometry.value = geo
        if (geo.debug != loggedGeometry) {
            loggedGeometry = geo.debug
            DebugLog.log("Geo", geo.debug)
        }

        val reason = when {
            !input.screenOn -> "screen off"
            geo.landscape && input.s.hideInLandscape -> "landscape (setting on)"
            input.fullscreen && input.s.hideInFullscreen && input.ui.primary?.kind != IslandKind.CALL ->
                "fullscreen (setting on)"
            else -> ""
        }
        val hidden = reason.isNotEmpty()
        val state = if (hidden) "hidden: $reason" else "shown (landscape=${geo.landscape} fullscreen=${input.fullscreen})"
        if (state != loggedHidden) {
            loggedHidden = state
            DebugLog.log("Island", state)
        }
        if (hidden && input.ui.expanded) IslandManager.setExpanded(false)
        val visibility = if (hidden) View.GONE else View.VISIBLE
        if (view.visibility != visibility) view.visibility = visibility

        // The window stays centred on the camera in every state (the layout inside is symmetric), so
        // it never has to move sideways while its size changes; moving and resizing in separate
        // steps made the pill jump for a frame. Only a camera far from the centre needs the opened
        // panel to be re-centred on the screen.
        val farOffCentre = kotlin.math.abs(geo.xPx) > (CENTRED_LIMIT_DP * density()).roundToInt()
        val x = if (input.ui.expanded && farOffCentre) 0 else geo.xPx
        updateBlur(view, wanted = input.s.glass && input.ui.expanded && !hidden)
        if (params.x != x || params.y != geo.yPx) {
            params.x = x
            params.y = geo.yPx
            try {
                wm.updateViewLayout(view, params)
            } catch (e: RuntimeException) {
                DebugLog.log("Island", "updateViewLayout failed: ${e.javaClass.simpleName}")
            }
        }
    }

    override fun onLongPress() {
        IslandManager.setExpanded(false)
        try {
            windowContext.startActivity(
                Intent(windowContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (e: RuntimeException) {
            DebugLog.log("Island", "open app failed: ${e.javaClass.simpleName}")
        }
    }

    override fun onNotifTap(notif: IslandContent.Notif) {
        IslandManager.setExpanded(false)
        IslandManager.hide(IslandKind.NOTIF)
        send(notif.contentIntent)
    }

    override fun send(intent: PendingIntent?) {
        if (intent == null) return
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                // From Android 16 the plain "allowed" mode only works while the sender is visible;
                // this service has no activity on screen, so it must ask for "allow always".
                val mode = if (Build.VERSION.SDK_INT >= 36) {
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
                } else {
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                }
                val options = ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(mode)
                intent.send(windowContext, 0, null, null, null, null, options.toBundle())
            } else {
                intent.send()
            }
            DebugLog.log("Island", "pending intent sent")
        } catch (e: PendingIntent.CanceledException) {
            DebugLog.log("Island", "pending intent cancelled")
        } catch (e: RuntimeException) {
            DebugLog.log("Island", "pending intent failed: ${e.javaClass.simpleName}")
        }
    }

    /** Brings the app that is playing to the front (its own launcher entry, else its player intent). */
    override fun openMediaApp() {
        IslandManager.setExpanded(false)
        val pkg = MediaSource.packageName
        val launch = pkg?.let { windowContext.packageManager.getLaunchIntentForPackage(it) }
        if (launch != null) {
            try {
                windowContext.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                DebugLog.log("Island", "media app launched")
                return
            } catch (e: RuntimeException) {
                DebugLog.log("Island", "media app launch failed: ${e.javaClass.simpleName}")
            }
        }
        send(MediaSource.sessionActivity)
    }
}

private const val BLUR_AFTER_MS = 420L
private const val BLUR_RADIUS_DP = 22

/** Up to this horizontal camera offset the opened panel stays centred on the camera. */
const val CENTRED_LIMIT_DP = 24

/** Collapses the island when the user touches anywhere outside the window. */
@SuppressLint("ViewConstructor")
private class OutsideTouchLayout(context: Context, private val onOutside: () -> Unit) : FrameLayout(context) {
    /**
     * For WRAP_CONTENT windows the system first offers only a dialog-sized width (about 320dp) and
     * keeps it unless the content says that is too small. Compose never says so, which capped the
     * island at 320dp. Measure against the real screen width and report "too small" when needed.
     */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val offered = MeasureSpec.getSize(widthMeasureSpec)
        val screen = resources.displayMetrics.widthPixels
        if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.AT_MOST && offered < screen) {
            super.onMeasure(MeasureSpec.makeMeasureSpec(screen, MeasureSpec.AT_MOST), heightMeasureSpec)
            if (measuredWidth > offered) {
                setMeasuredDimension(offered or MEASURED_STATE_TOO_SMALL, measuredHeight)
            }
        } else {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
        // Safety net: the island never needs most of the screen. If a measure pass ever comes back
        // that large (seen once, before the content was composed), claim no space at all instead
        // of covering the screen with an invisible window that would swallow touches.
        val screenHeight = resources.displayMetrics.heightPixels
        if (measuredHeight > screenHeight * 7 / 10) {
            DebugLog.log("Island", "oversized measure ${measuredWidth}x$measuredHeight ignored")
            setMeasuredDimension(0, 0)
            post { requestLayout() }
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            onOutside()
            return true
        }
        return super.dispatchTouchEvent(ev)
    }
}
