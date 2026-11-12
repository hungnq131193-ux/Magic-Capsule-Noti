package com.horigin.app.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import com.horigin.app.core.DebugLog
import com.horigin.app.core.IslandManager

/**
 * Invisible 1px-wide, untouchable overlay whose only job is to receive window insets: when the
 * status bar stops being visible, the foreground app is treated as fullscreen.
 */
class FullscreenDetector(windowContext: Context) {
    private val wm = windowContext.getSystemService(WindowManager::class.java)
    private val view = View(windowContext)
    private var attached = false

    fun attach() {
        if (attached) return
        val params = WindowManager.LayoutParams(
            1,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.START or Gravity.TOP
            title = "HOriginInsets"
        }
        view.setOnApplyWindowInsetsListener { _, insets ->
            apply(insets)
            insets
        }
        try {
            wm.addView(view, params)
            attached = true
        } catch (e: RuntimeException) {
            DebugLog.log("Fullscreen", "attach failed: ${e.javaClass.simpleName}")
        }
    }

    /**
     * Re-reads the current insets. Insets callbacks can be missed (e.g. when the service starts on
     * the lock screen right after boot), so the service also calls this on unlock and periodically.
     */
    fun recheck() {
        if (!attached) return
        view.rootWindowInsets?.let { apply(it) }
        view.requestApplyInsets()
    }

    private fun apply(insets: WindowInsets) {
        val fullscreen = !insets.isVisible(WindowInsets.Type.statusBars())
        if (IslandManager.fullscreen.value != fullscreen) {
            IslandManager.fullscreen.value = fullscreen
            DebugLog.log("Fullscreen", "fullscreen=$fullscreen")
        }
    }

    fun detach() {
        if (!attached) return
        attached = false
        try {
            wm.removeView(view)
        } catch (e: RuntimeException) {
            DebugLog.log("Fullscreen", "detach failed: ${e.javaClass.simpleName}")
        }
        IslandManager.fullscreen.value = false
    }
}
