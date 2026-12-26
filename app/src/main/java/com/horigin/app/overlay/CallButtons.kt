package com.horigin.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.grip.GripRules
import com.horigin.app.grip.GripSense
import kotlin.math.roundToInt
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Two round windows, Answer and Decline, beside the thumb while a call rings. They follow the hand. Main thread only. */
@SuppressLint("StaticFieldLeak") // Application context, and only while a call rings.
object CallButtons {
    /** A finger that is just sliding over the screen must not take a call. */
    private const val GUARD_MS = 500L

    /** The same when the buttons have just changed places. */
    private const val MOVE_GUARD_MS = 300L

    /** In case the other app never tells that the ringing is over. */
    private const val GIVE_UP_MS = 90_000L
    private const val LEAVE_MS = 70L
    private const val APPEAR_MS = 130L
    private const val SMALL = 0.6f

    private var now: Pair? = null

    /** Which call the buttons belong to; null = none on screen. */
    val showing: String? get() = now?.key

    /** Only the button that opens the app is up. */
    val openOnly: Boolean get() = now?.answerLabel == R.string.grip_open

    /** Side of the last hand reported since the app started. */
    var lastSide: Int? = null
        private set

    fun rememberSide(hand: Int) {
        GripRules.side(GripRules.AUTO, hand, last = GripRules.AUTO).takeIf { it != GripRules.AUTO }?.let { lastSide = it }
    }

    /** [decline] null = only the first button. False = not allowed to draw over other apps, or refused by the phone. */
    fun show(context: Context, key: String, answerLabel: Int, answer: () -> Unit, decline: (() -> Unit)?): Boolean {
        if (!Settings.canDrawOverlays(context)) return false
        val old = now
        if (old != null && old.key == key && (old.decline == null) == (decline == null)) {
            old.answer.act = answer
            old.decline?.act = decline ?: return true
            return true
        }
        hide()
        val next = Pair(context.applicationContext, key, answerLabel, answer, decline)
        now = next
        return try {
            next.attach()
            true
        } catch (e: RuntimeException) {
            DebugLog.log("Grip") { "window refused: $e" }
            hide()
            false
        }
    }

    /** Removes the buttons of [key], or whatever is up when it is null. */
    fun hide(key: String? = null) {
        val old = now ?: return
        if (key != null && old.key != key) return
        now = null
        old.detach()
    }

    private class Pair(private val app: Context, val key: String, val answerLabel: Int, onAnswer: () -> Unit, onDecline: (() -> Unit)?) {
        private val wm = app.getSystemService(WindowManager::class.java)
        private val density = app.resources.displayMetrics.density
        private val scope = MainScope()
        private var quietUntil = SystemClock.uptimeMillis() + GUARD_MS
        private val settings get() = AppSettings.state.value
        private var side = GripRules.side(settings.gripMode, GripSense.reading.value.hand, lastSide ?: settings.gripSide)
        val answer = Round(answerLabel, 0xFF1E9E5A.toInt(), 0f, onAnswer)
        val decline = onDecline?.let { Round(R.string.drop_decline, 0xFFD93A3A.toInt(), 135f, it) }

        fun attach() {
            val at = spots()
            wm.addView(answer, answer.at(at.answerX, at.answerY))
            decline?.let { wm.addView(it, it.at(at.declineX, at.declineY)) }
            if (settings.gripMode == GripRules.AUTO) GripSense.use(app, this, ask = false)
            scope.launch {
                GripSense.reading.collect {
                    val next = GripRules.side(settings.gripMode, it.hand, side)
                    if (next != side) {
                        side = next
                        move()
                    }
                }
            }
            scope.launch {
                delay(GIVE_UP_MS)
                hide(key)
            }
        }

        fun detach() {
            scope.cancel()
            GripSense.release(app, this)
            answer.gone()
            decline?.gone()
        }

        private fun move() {
            val at = spots()
            quietUntil = maxOf(quietUntil, SystemClock.uptimeMillis() + MOVE_GUARD_MS)
            answer.go(at.answerX, at.answerY)
            decline?.go(at.declineX, at.declineY)
        }

        private fun spots(): GripRules.Spots {
            val screen = wm.maximumWindowMetrics.bounds
            return GripRules.place(side, screen.width(), screen.height(), settings.gripHeight, dp(SIZE), dp(14f), dp(10f))
        }

        private fun dp(v: Float) = (v * density).roundToInt()

        inner class Round(label: Int, private val color: Int, private val turn: Float, var act: () -> Unit) : View(app) {
            private val text = app.getString(label)
            private val icon = app.getDrawable(R.drawable.ic_drop_call)
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val params = DropCard.overlayParams(dp(SIZE), dp(SIZE)).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                // It moves while it is invisible; the system would glide it over the screen late.
                if (Build.VERSION.SDK_INT >= 34) setCanPlayMoveAnimation(false)
            }

            init {
                contentDescription = text
                appear()
                setOnClickListener {
                    if (SystemClock.uptimeMillis() < quietUntil) return@setOnClickListener
                    performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    // Before the window goes: an app with one on screen may open another app's screen.
                    act()
                    hide(key)
                }
            }

            fun at(x: Int, y: Int) = params.also {
                it.x = x - it.width / 2
                it.y = y - it.height / 2
            }

            /** Shrinks here and grows there: one window move, where a slide took one per frame and stuttered. */
            fun go(x: Int, y: Int) {
                animate().alpha(0f).scaleX(SMALL).scaleY(SMALL).setDuration(LEAVE_MS).withEndAction {
                    at(x, y)
                    if (isAttachedToWindow) wm.updateViewLayout(this, params)
                    appear()
                }
            }

            private fun appear() {
                alpha = 0f
                scaleX = SMALL
                scaleY = SMALL
                animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(APPEAR_MS).withEndAction(null)
            }

            fun gone() {
                animate().cancel()
                if (parent != null) wm.removeViewImmediate(this)
            }

            /** The phone was turned: the old place may be off the screen. */
            override fun onConfigurationChanged(newConfig: Configuration) {
                super.onConfigurationChanged(newConfig)
                if (this === answer) move()
            }

            override fun onDraw(canvas: Canvas) {
                val cx = width / 2f
                val cy = height / 2f
                val r = 38f * density
                paint.style = Paint.Style.FILL
                paint.color = color
                paint.setShadowLayer(3f * density, 0f, density, 0x66000000)
                canvas.drawCircle(cx, cy, r, paint)
                paint.clearShadowLayer()
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2f * density
                paint.color = 0xE6FFFFFF.toInt()
                canvas.drawCircle(cx, cy, r - density, paint)
                val half = dp(13f)
                val iconY = cy - 8f * density
                canvas.save()
                canvas.rotate(turn, cx, iconY)
                icon?.setBounds(cx.roundToInt() - half, iconY.roundToInt() - half, cx.roundToInt() + half, iconY.roundToInt() + half)
                icon?.draw(canvas)
                canvas.restore()
                paint.style = Paint.Style.FILL
                paint.color = Color.WHITE
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = 12f * density
                paint.isFakeBoldText = true
                canvas.drawText(text, cx, cy + 21f * density, paint)
            }
        }
    }

    private const val SIZE = 84f
}
