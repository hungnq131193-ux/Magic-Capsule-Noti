package com.horigin.app.overlay

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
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
import com.horigin.app.core.DebugLog
import com.horigin.app.core.SettingsData

/** What the self-drawn island shows. [line] is the current subtitle piece, [progress] is 0..1 (-1 = unknown end). */
class IslandModel(
    val key: String,
    val line: String,
    val app: String,
    val title: String,
    val text: String,
    val art: Bitmap,
    val accent: Int,
    val progress: Float?,
    val chronoBaseMs: Long?,
    val countDown: Boolean,
    val isMedia: Boolean,
    val playing: Boolean,
    val tap: PendingIntent,
)

/**
 * The Liquid Glass island. MagicOS always paints its own capsule black, so the glass look needs a
 * window of our own ("Display over other apps"). The black style never touches this class.
 * Main thread only.
 */
@SuppressLint("StaticFieldLeak") // Holds a window context of the application, never an activity.
object GlassIsland {
    private const val EXIT_MS = 220L

    private val main = Handler(Looper.getMainLooper())
    private var host: Host? = null
    private var panelOpen = false
    private val remove = Runnable {
        host?.detach()
        host = null
    }

    fun canDraw(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun usable(context: Context, s: SettingsData): Boolean = s.capsuleEnabled && s.islandGlass && canDraw(context)

    /** False when the window could not be added; the caller then uses the phone's capsule. */
    fun show(context: Context, model: IslandModel): Boolean {
        if (!canDraw(context)) return false
        main.removeCallbacks(remove)
        val h = host ?: Host(context.applicationContext).also { if (!it.attach(model)) return false }
        host = h
        h.update(model, panelOpen)
        // Android 15+ only allows this start while one of our overlay windows is on screen.
        GlassIslandService.start(context)
        // The first try can come before the new window counts as visible; without the service the
        // phone may freeze us and leave the island stuck on the screen.
        main.postDelayed({ if (host != null) GlassIslandService.start(context.applicationContext) }, 500L)
        return true
    }

    fun hide(context: Context) {
        val h = host ?: return
        h.visible.value = false
        main.removeCallbacks(remove)
        main.postDelayed(remove, EXIT_MS)
    }

    /** The player card takes the island's place while it is open. */
    fun setPanelOpen(open: Boolean) {
        panelOpen = open
        host?.refresh(open)
    }

    fun onConfigurationChanged() {
        host?.refresh(panelOpen)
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
                        GlassIslandContent(
                            model = model.value,
                            visible = visible.value,
                            gapPx = gap.value,
                            onTap = ::open,
                            onDismiss = { CapsuleMirror.onIslandDismissed(ctx.applicationContext) },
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
            // Music must not sit on top of a fullscreen video or game; messages and calls may.
            val hidden = panelOpen || (fullscreen && m.isMedia)
            root.visibility = if (hidden) View.GONE else View.VISIBLE
            if (place(m)) runCatching { wm.updateViewLayout(root, params) }
        }

        /** True when the window has to move or change size. */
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
