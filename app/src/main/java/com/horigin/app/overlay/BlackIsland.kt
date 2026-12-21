package com.horigin.app.overlay

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import com.horigin.app.capsule.CapsuleMirror
import com.horigin.app.capsule.CapsuleOpenActivity
import com.horigin.app.capsule.MediaPanelActivity
import com.horigin.app.core.DebugLog
import com.horigin.app.core.SettingsData

/** Model rendered by [BlackIsland] around the front camera punch-hole. */
class IslandModel(
    val key: String,
    val pkg: String,
    val app: String,
    val title: String,
    val text: String,
    val marqueeText: String,
    val art: Bitmap,
    val accent: Int,
    val progress: Float?,
    val chronoBaseMs: Long?,
    val countDown: Boolean,
    val isMedia: Boolean,
    val playing: Boolean,
    val scrollText: Boolean,
    val expireAtElapsedMs: Long?,
    val tap: PendingIntent,
)

/**
 * Pure solid-black Magic Capsule window (`TYPE_APPLICATION_OVERLAY`, zero ForegroundService, zero
 * notification shade clutter). Gives 1-tap direct opening of [MediaPanelActivity], colored sound-wave
 * bars + album cover matching the in-app preview, and smooth horizontal marquee text for messages.
 * Falls back transparently to Android 16+ Live Updates whenever overlay permission is not granted.
 */
@SuppressLint("StaticFieldLeak") // Holds an application window context, never an Activity.
object BlackIsland {
    private const val EXIT_MS = 200L

    private val main = Handler(Looper.getMainLooper())
    private var host: Host? = null
    private var panelOpen = false
    private val remove = Runnable {
        host?.detach()
        host = null
    }

    fun canDraw(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun usable(context: Context, s: SettingsData): Boolean = s.capsuleEnabled && canDraw(context)

    /** False when overlay permission is missing or addView failed; caller then falls back to LiveUpdate. */
    fun show(context: Context, model: IslandModel): Boolean {
        if (!canDraw(context)) return false
        main.removeCallbacks(remove)
        val h = host ?: Host(context.applicationContext).also { if (!it.attach(model)) return false }
        host = h
        h.update(model, panelOpen)
        return true
    }

    fun hide() {
        val h = host ?: return
        h.visible.value = false
        main.removeCallbacks(remove)
        main.postDelayed(remove, EXIT_MS)
    }

    /** Hides the compact capsule while the expanded [MediaPanelActivity] card is open in its place. */
    fun setPanelOpen(open: Boolean) {
        panelOpen = open
        host?.refresh(open)
    }

    private class Host(app: Context) {
        private val display = app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        private val ctx = app.createDisplayContext(display)
            .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        private val wm = ctx.getSystemService(WindowManager::class.java)
        private val owner = OverlayLifecycleOwner()
        private val model = mutableStateOf<IslandModel?>(null)
        private val gap = mutableStateOf(0)
        val visible = mutableStateOf(false)
        private var fullscreen = false
        private val detector = FullscreenDetector(ctx, wm) {
            fullscreen = it
            refresh(panelOpen)
        }
        private val root = FrameLayout(ctx)
        private val params = WindowManager.LayoutParams(
            0,
            0,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            title = "MagicCapsuleNoti"
        }

        fun attach(first: IslandModel): Boolean {
            place(first)
            owner.attachTo(root)
            root.addView(
                ComposeView(ctx).apply {
                    setContent {
                        BlackIslandContent(
                            model = model.value,
                            visible = visible.value,
                            gapPx = gap.value,
                            onTap = ::open,
                            onDismiss = { CapsuleMirror.onIslandDismissed(ctx.applicationContext) },
                            onExpired = { CapsuleMirror.onOverlayExpired(ctx.applicationContext) },
                        )
                    }
                },
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
            )
            owner.create()
            return try {
                wm.addView(root, params)
                owner.resume()
                detector.attach()
                true
            } catch (e: RuntimeException) {
                DebugLog.log("Island", "addView failed: ${e.javaClass.simpleName}")
                owner.destroy()
                false
            }
        }

        fun update(next: IslandModel, panelOpen: Boolean) {
            model.value = next
            visible.value = true
            refresh(panelOpen)
        }

        fun refresh(panelOpen: Boolean) {
            val m = model.value ?: return
            val hidden = panelOpen || (fullscreen && m.isMedia)
            root.visibility = if (hidden) View.GONE else View.VISIBLE
            if (place(m)) runCatching { wm.updateViewLayout(root, params) }
        }

        private fun place(m: IslandModel): Boolean {
            val wide = !m.isMedia && m.progress == null && m.chronoBaseMs == null
            val box = IslandGeometry.measure(wm, ctx.resources.displayMetrics.density, wide)
            gap.value = box.gap
            if (params.x == box.xOffset && params.y == box.y && params.width == box.width && params.height == box.height) return false
            params.x = box.xOffset
            params.y = box.y
            params.width = box.width
            params.height = box.height
            return true
        }

        private fun open() {
            val m = model.value ?: return
            if (m.isMedia) {
                try {
                    ctx.startActivity(
                        Intent(ctx, MediaPanelActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            .putExtra(CapsuleOpenActivity.EXTRA_PACKAGE, m.pkg),
                    )
                    return
                } catch (e: RuntimeException) {
                    DebugLog.log("Island", "direct panel start failed: ${e.javaClass.simpleName}")
                }
            }
            try {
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
                m.tap.send(ctx, 0, null, null, null, null, options.toBundle())
            } catch (e: PendingIntent.CanceledException) {
                DebugLog.log("Island", "tap intent cancelled")
            }
        }

        fun detach() {
            detector.detach()
            runCatching { wm.removeViewImmediate(root) }
            owner.destroy()
        }
    }
}
