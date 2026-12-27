package com.horigin.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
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
import com.horigin.app.grip.TakenCalls
import kotlin.math.roundToInt
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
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

    /** Between two calls, or when one is put on hold, the audio mode is normal for a moment. */
    private const val QUIET_MS = 3_000L
    private const val LEAVE_MS = 70L
    private const val APPEAR_MS = 130L
    private const val SMALL = 0.6f

    /** The coloured liquid above and below, and the light that gathers at its bottom. */
    const val ANSWER = 0xFF19B061.toInt()
    const val ANSWER_LOW = 0xFF037C47.toInt()
    private const val ANSWER_GLOW = 0xFF6FF7AE.toInt()
    const val DECLINE = 0xFFF5443D.toInt()
    const val DECLINE_LOW = 0xFFB81220.toInt()
    private const val DECLINE_GLOW = 0xFFFF8C73.toInt()

    private var now: Pair? = null

    private val calls = TakenCalls()
    private val main = Handler(Looper.getMainLooper())
    private var audio: AudioManager? = null

    /** Drops the marks of calls that have ended. While someone talks it waits for the next change of the audio mode. */
    private val sweep: Runnable = Runnable {
        if (GripRules.talking(audio?.mode ?: AudioManager.MODE_NORMAL)) return@Runnable
        calls.quiet(SystemClock.uptimeMillis())
        if (!calls.isEmpty) sweepLater()
    }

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

    /** The call [keys] was answered or declined here; see [TakenCalls]. */
    fun taken(context: Context, keys: Collection<String>, answered: Boolean) {
        calls.add(keys, answered, SystemClock.uptimeMillis())
        if (audio == null) {
            val app = context.applicationContext
            val manager = app.getSystemService(AudioManager::class.java)
            audio = manager
            if (Build.VERSION.SDK_INT >= 31) {
                manager.addOnModeChangedListener(app.mainExecutor) {
                    if (GripRules.talking(it)) calls.talking()
                    if (!calls.isEmpty) sweepLater()
                }
            }
        }
        sweepLater()
    }

    private fun sweepLater() {
        main.removeCallbacks(sweep)
        main.postDelayed(sweep, QUIET_MS)
    }

    /** [other] is one more name of the call [key]. */
    fun sameCall(key: String, other: String) = calls.same(key, other)

    /** For a while after the press, and as long as someone is talking. */
    fun isTaken(context: Context, key: String): Boolean =
        !calls.isEmpty && calls.has(key, SystemClock.uptimeMillis(), GripRules.talking(context.getSystemService(AudioManager::class.java).mode))

    /** The call [key] rings no more. */
    fun over(key: String) {
        calls.over(key)
        hide(key)
    }

    /** The call [key] has ended. */
    fun forget(key: String) = calls.forget(key)

    /** [decline] null = only the first button. False = not allowed to draw over other apps, or refused by the phone. */
    fun show(
        context: Context, key: String, answerLabel: Int, answer: () -> Unit, decline: (() -> Unit)?, giveUpMs: Long = GIVE_UP_MS,
    ): Boolean {
        if (!Settings.canDrawOverlays(context)) return false
        val old = now
        if (old != null && old.key == key && old.answerLabel == answerLabel && (old.decline == null) == (decline == null)) {
            old.answer.act = answer
            if (decline != null) old.decline?.act = decline
            return true
        }
        hide()
        return try {
            val next = Pair(context.applicationContext, key, answerLabel, answer, decline, giveUpMs)
            now = next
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

    private class Pair(
        private val app: Context,
        val key: String,
        val answerLabel: Int,
        onAnswer: () -> Unit,
        onDecline: (() -> Unit)?,
        private val giveUpMs: Long,
    ) {
        private val wm = app.getSystemService(WindowManager::class.java)
        private val density = app.resources.displayMetrics.density
        private val scope = MainScope()
        private var quietUntil = SystemClock.uptimeMillis() + GUARD_MS
        private val settings get() = AppSettings.state.value
        private var side = GripRules.side(settings.gripMode, GripSense.reading.value.hand, lastSide ?: settings.gripSide)
        val answer = if (answerLabel == R.string.grip_open) {
            Round(answerLabel, glyph(R.drawable.ic_bead_open, 26f, 0f), ANSWER, ANSWER_LOW, ANSWER_GLOW, onAnswer)
        } else {
            // One handset for both: lifted to answer, lying down to decline.
            Round(answerLabel, glyph(R.drawable.ic_bead_call, 34f, -135f), ANSWER, ANSWER_LOW, ANSWER_GLOW, onAnswer)
        }
        val decline = onDecline?.let {
            Round(R.string.drop_decline, glyph(R.drawable.ic_bead_call, 34f, 0f), DECLINE, DECLINE_LOW, DECLINE_GLOW, it)
        }
        private var at = spots()

        fun attach() {
            wm.addView(answer, answer.at(at.answerX, at.answerY))
            decline?.let { wm.addView(it, it.at(at.declineX, at.declineY)) }
            if (settings.gripMode == GripRules.AUTO) GripSense.use(app, this, ask = false)
            scope.launch {
                // Also while the user tries out the settings of the place.
                combine(GripSense.reading, AppSettings.state) { reading, s -> GripRules.side(s.gripMode, reading.hand, side) }.collect {
                    side = it
                    if (spots() != at) move()
                }
            }
            scope.launch {
                delay(giveUpMs)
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
            at = spots()
            quietUntil = maxOf(quietUntil, SystemClock.uptimeMillis() + MOVE_GUARD_MS)
            answer.go(at.answerX, at.answerY)
            decline?.go(at.declineX, at.declineY)
        }

        private fun spots(): GripRules.Spots {
            val screen = wm.maximumWindowMetrics.bounds
            val s = settings
            return GripRules.place(
                side, screen.width(), screen.height(), s.gripHeight, dp(SIZE), dp(10f), dp(4f), s.gripAnswerTop, s.gripAnswerLeft,
            )
        }

        private fun dp(v: Float) = (v * density).roundToInt()

        /** The white sign in the middle of a button, as a picture of the whole window. */
        private fun glyph(icon: Int, sizeDp: Float, turn: Float): Bitmap {
            val size = dp(SIZE)
            val half = dp(sizeDp / 2)
            val picture = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(picture)
            canvas.translate(size / 2f, size / 2f)
            canvas.rotate(turn)
            app.getDrawable(icon)?.apply { setBounds(-half, -half, half, half) }?.draw(canvas)
            return picture
        }

        inner class Round(label: Int, private val glyph: Bitmap, top: Int, bottom: Int, glow: Int, var act: () -> Unit) : View(app) {
            private val box = CardBox(MARGIN * density, MARGIN * density, (MARGIN + BEAD) * density, (MARGIN + BEAD) * density, BEAD / 2 * density)
            private val frame = DropFrame(box.left, box.top, box.right, box.bottom, box.corner, 0f, 0f, 0f, 0f, 1f)
            private val bead = if (Build.VERSION.SDK_INT >= 33) {
                try {
                    BeadShader(density, box, glyph, top, bottom, glow)
                } catch (e: RuntimeException) {
                    // A plain button is better than none while it rings.
                    DebugLog.log("Grip") { "no glass: $e" }
                    null
                }
            } else {
                null
            }
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = if (Build.VERSION.SDK_INT >= 33 && bead != null) bead.shader else LinearGradient(0f, box.top, 0f, box.bottom, top, bottom, Shader.TileMode.CLAMP)
            }

            /** The phone's own liquid glass, or its blur where that is missing. Only at rest: both take milliseconds to set. */
            private val lens = HonorGlass(this)
            private var blur: BackdropBlur? = null
            private val params = DropCard.overlayParams(dp(SIZE), dp(SIZE)).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                // It moves while it is invisible; the system would glide it over the screen late.
                if (Build.VERSION.SDK_INT >= 34) setCanPlayMoveAnimation(false)
            }

            init {
                contentDescription = app.getString(label)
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
                clearGlass()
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
                animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(APPEAR_MS).withEndAction(::layGlass)
            }

            private fun layGlass() {
                if (Build.VERSION.SDK_INT < 33 || !isAttachedToWindow) return
                lens.put(RectF(box.left, box.top, box.right, box.bottom), box.corner, LiquidShapes.of(LiquidShapes.DOME, box, emptyList(), density))
                if (lens.at == null) blur = BackdropBlur.of(this, dp(BLUR))
                invalidate()
            }

            private fun clearGlass() {
                lens.off()
                blur = null
                invalidate()
            }

            fun gone() {
                animate().cancel()
                clearGlass()
                if (parent != null) wm.removeViewImmediate(this)
            }

            /** The phone was turned: the old place may be off the screen. */
            override fun onConfigurationChanged(newConfig: Configuration) {
                super.onConfigurationChanged(newConfig)
                if (this === answer) move()
            }

            override fun setPressed(pressed: Boolean) {
                super.setPressed(pressed)
                if (Build.VERSION.SDK_INT >= 33) bead?.press(if (pressed) 1f else 0f)
                invalidate()
            }

            override fun onDraw(canvas: Canvas) {
                if (Build.VERSION.SDK_INT >= 33 && bead != null) {
                    if (canvas.isHardwareAccelerated) blur?.draw(canvas, frame)
                    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
                } else {
                    canvas.drawCircle(width / 2f, height / 2f, box.corner, paint)
                    canvas.drawBitmap(glyph, 0f, 0f, null)
                }
            }
        }
    }

    /** Room for the shadow and the coloured light around the bead. */
    private const val MARGIN = 8f
    private const val BEAD = 60f
    private const val SIZE = BEAD + 2 * MARGIN

    /** Little: the clear edge shows what is behind it. */
    private const val BLUR = 4f
}
