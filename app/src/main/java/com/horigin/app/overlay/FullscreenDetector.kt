package com.horigin.app.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager

/**
 * Invisible 1px-wide, untouchable window that only receives window insets: when the status bar is
 * hidden, the app in front (video, game) is treated as fullscreen.
 */
class FullscreenDetector(context: Context, private val wm: WindowManager, private val onChange: (Boolean) -> Unit) {
    private val view = View(context)
    private var fullscreen = false

    fun attach() {
        val params = WindowManager.LayoutParams(
            1,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.START or Gravity.TOP }
        view.setOnApplyWindowInsetsListener { _, insets ->
            val now = !insets.isVisible(WindowInsets.Type.statusBars())
            if (now != fullscreen) {
                fullscreen = now
                onChange(now)
            }
            insets
        }
        runCatching { wm.addView(view, params) }
    }

    fun detach() {
        runCatching { wm.removeViewImmediate(view) }
    }
}
