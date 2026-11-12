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
import com.horigin.app.overlay.ui.BUBBLE_GAP_DP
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

    /** Re-measures the display (status bar, cutout); cheap, and a no-op when nothing changed. */
    fun refreshGeometry() {
        last?.let { update(it) }
    }

    fun detach() {
        scope.cancel()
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

        val hidden = !input.screenOn ||
            (geo.landscape && input.s.hideInLandscape) ||
            (input.fullscreen && input.s.hideInFullscreen && input.ui.primary?.kind != IslandKind.CALL)
        if (hidden && input.ui.expanded) IslandManager.setExpanded(false)
        val visibility = if (hidden) View.GONE else View.VISIBLE
        if (view.visibility != visibility) view.visibility = visibility

        // The secondary bubble sits to the right of the pill; shift the window so the pill stays on the camera.
        val bubbleShift = if (input.ui.secondary != null && !input.ui.expanded) {
            ((BUBBLE_GAP_DP * density()).roundToInt() + geo.hPx) / 2
        } else {
            0
        }
        // Every opened panel spans the whole screen width, so it is centred on the screen
        // rather than on the camera.
        val fullWidth = input.ui.expanded
        val x = if (fullWidth) 0 else geo.xPx + bubbleShift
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
                val options = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                intent.send(windowContext, 0, null, null, null, null, options.toBundle())
            } else {
                intent.send()
            }
        } catch (e: PendingIntent.CanceledException) {
            DebugLog.log("Island", "pending intent cancelled")
        } catch (e: RuntimeException) {
            DebugLog.log("Island", "pending intent failed: ${e.javaClass.simpleName}")
        }
    }
}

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
