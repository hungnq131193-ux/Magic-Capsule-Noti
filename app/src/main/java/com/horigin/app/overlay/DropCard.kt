package com.horigin.app.overlay

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.Dialog
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
import com.horigin.app.core.DebugLog
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Window of the drop card (`TYPE_APPLICATION_OVERLAY`): exists only while a card is on screen, without a
 * foreground service. Main thread only. Every failure returns false so the caller uses the
 * phone's own capsule instead.
 */
@SuppressLint("StaticFieldLeak") // Holds a window context for the seconds a card is visible, never an Activity.
object DropCard {
    private var host: Host? = null

    fun canDraw(context: Context): Boolean = Settings.canDrawOverlays(context)

    /** [theme]: 0 follow system, 1 light, 2 dark. */
    fun show(context: Context, model: DropModel, theme: Int): Boolean {
        if (!canDraw(context)) return false
        val open = host
        if (open != null && !open.leaving) {
            // Never pull the card away from under someone who is writing.
            if (open.view.typing) return false
            open.update(model)
            return true
        }
        open?.detach()
        host = null
        return try {
            host = Host(context.applicationContext, theme).also { it.attach(model) }
            true
        } catch (e: RuntimeException) {
            DebugLog.log("Drop", "window failed: ${e.javaClass.simpleName}")
            false
        }
    }

    /** Someone is writing a reply on the card right now. */
    val typing: Boolean get() = host?.view?.typing == true

    fun hide(animated: Boolean = true) {
        val h = host ?: return
        if (animated) h.leave() else h.drop()
    }

    private class Host(app: Context, theme: Int) : DropCardView.Callbacks {
        private val main = Handler(Looper.getMainLooper())
        private val ctx: Context = app
            .createDisplayContext(app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY))
            .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        private val wm = ctx.getSystemService(WindowManager::class.java)
        private val glass = if (Build.VERSION.SDK_INT >= 31 && wm.isCrossWindowBlurEnabled) Glass(ctx) else null
        val view: DropCardView
        private var model: DropModel? = null
        private var backCallback: Any? = null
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
            val night = when (theme) {
                1 -> false
                2 -> true
                else -> ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            }
            view = DropCardView(
                context = ctx,
                hole = hole,
                cardTop = maxOf(bar, cut?.bottom ?: 0) + (8 * density).roundToInt(),
                cardWidth = min(screenW - (20 * density).roundToInt(), (480 * density).roundToInt()),
                dark = night,
                blurred = glass != null,
                host = this,
            )
            DebugLog.log("Drop", "blur=${glass != null} cut=${cut != null} bar=$bar w=$screenW")
        }

        fun attach(first: DropModel) {
            model = first
            try {
                // Added first, so it lies under the card.
                glass?.attach()
                wm.addView(view, params)
            } catch (e: RuntimeException) {
                detach()
                throw e
            }
            view.show(first)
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
            glass?.detach()
            if (view.parent != null || view.isAttachedToWindow) runCatching { wm.removeViewImmediate(view) }
            if (host === this) host = null
        }

        override fun keepFor(ms: Long) {
            main.removeCallbacks(expire)
            if (!leaving) main.postDelayed(expire, ms)
        }

        override fun glassAt(box: CardBox?) {
            glass?.place(box)
        }

        override fun setTyping(on: Boolean) {
            if (!on) view.windowInsetsController?.hide(WindowInsets.Type.ime())
            val notFocusable = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            params.flags = if (on) params.flags and notFocusable.inv() else params.flags or notFocusable
            params.softInputMode = if (on) {
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            } else {
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            }
            runCatching { wm.updateViewLayout(view, params) }
            if (on) {
                // Kept by the system until the window has focus, then the keyboard opens.
                view.windowInsetsController?.show(WindowInsets.Type.ime())
                if (Build.VERSION.SDK_INT >= 33) registerBack()
            } else {
                unregisterBack()
            }
        }

        @RequiresApi(33)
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
            if (Build.VERSION.SDK_INT >= 33) {
                view.findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(cb as OnBackInvokedCallback)
            }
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

        private fun send(intent: PendingIntent?, fill: Intent?): Boolean = sendFrom(ctx, intent, fill)
    }

    /** Fires another app's intent; false when it is gone or refused. */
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
            DebugLog.log("Drop", "intent cancelled")
            false
        } catch (e: RuntimeException) {
            DebugLog.log("Drop", "intent failed: ${e.javaClass.simpleName}")
            false
        }
    }

    /**
     * Blurred glass under the card. Only a `Window` can blur just its own area, hence a Dialog. It is
     * placed when the card stands still, never moved on every frame.
     */
    private class Glass(context: Context) {
        private val density = context.resources.displayMetrics.density
        private val dialog = Dialog(context, android.R.style.Theme_Translucent_NoTitleBar)
        private var shown = false

        fun attach() {
            val w = dialog.window ?: return
            w.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            w.setBackgroundDrawable(
                GradientDrawable().apply {
                    cornerRadius = 30f * density
                    setColor(0x01FFFFFF)
                },
            )
            w.setWindowAnimations(0)
            w.attributes = overlayParams(1, 1).apply {
                flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                gravity = Gravity.TOP or Gravity.LEFT
                alpha = 0f
            }
            if (Build.VERSION.SDK_INT >= 31) w.setBackgroundBlurRadius((22 * density).roundToInt())
            dialog.show()
            shown = true
        }

        fun place(box: CardBox?) {
            val w = dialog.window ?: return
            if (!shown) return
            val p = w.attributes
            if (box == null) {
                if (p.alpha == 0f) return
                p.alpha = 0f
            } else {
                p.alpha = 1f
                p.x = box.left.roundToInt()
                p.y = box.top.roundToInt()
                p.width = (box.right - box.left).roundToInt()
                p.height = (box.bottom - box.top).roundToInt()
            }
            runCatching { w.attributes = p }
        }

        fun detach() {
            if (shown) runCatching { dialog.dismiss() }
            shown = false
        }
    }

    private fun overlayParams(width: Int, height: Int) = WindowManager.LayoutParams(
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
