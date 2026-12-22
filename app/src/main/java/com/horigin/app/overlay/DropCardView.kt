package com.horigin.app.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.core.widget.doAfterTextChanged
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** What one drop card shows. */
class DropModel(
    /** Which notification this is: another one drips in anew, the same one only changes its words. */
    val key: String,
    val app: String,
    val title: String,
    val text: String,
    val picture: Bitmap,
    /** App logo on the corner of [picture]; null when the picture is the logo itself. */
    val badge: Bitmap?,
    val reply: Notification.Action?,
    val markRead: Notification.Action?,
    val holdMs: Long,
    /** The phone's own banner covers the usual place for a few seconds: stand below it until then. */
    val underBanner: Boolean,
    val onOpen: () -> Unit,
    val onReplied: (String) -> Unit,
    /** The card has started to leave, whatever the reason. */
    val onGone: () -> Unit,
    val onUserDismiss: () -> Unit = {},
    val isCall: Boolean = false,
    val answer: PendingIntent? = null,
    val decline: PendingIntent? = null,
)

/**
 * Liquid-glass banner that drips out of the camera. Supports both upward swipe (back into the camera)
 * and horizontal left/right swipe dismiss.
 */
@RequiresApi(33) // Runtime shaders.
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class DropCardView(
    context: Context,
    private val hole: CameraHole,
    private val cardTop: Int,
    cardWidth: Int,
    private var glassTop: Int,
    private var glassBottom: Int,
    private var wallpaperDark: Boolean?,
    private val host: Callbacks,
) : FrameLayout(context) {

    interface Callbacks {
        /** The card needs the keyboard (or no longer does). */
        fun setTyping(on: Boolean)

        /** Start or restart the time until the card leaves by itself. */
        fun keepFor(ms: Long)
        fun leave()
        fun userDismissedUpward()
        fun swipeOutHorizontally(direction: Float)
        fun sendReply(action: Notification.Action, text: String): Boolean
        fun fire(action: Notification.Action): Boolean
        fun fireIntent(intent: PendingIntent?): Boolean
    }

    /**
     * Draws a crisp opposite-hue rounded contour directly on the TextView's Layout before painting
     * the fill, keeping white text readable over white apps and dark text readable over dark images
     * without ever calling setTextColor() (zero invalidation loop).
     */
    private class ContrastLabel(context: Context) : TextView(context) {
        var strokeColor: Int = Color.TRANSPARENT
        var strokePx: Float = 0f

        override fun onDraw(canvas: Canvas) {
            val l = layout
            if (l != null && strokePx > 0f && Color.alpha(strokeColor) > 0 &&
                compoundDrawablesRelative.all { it == null } &&
                (gravity and Gravity.VERTICAL_GRAVITY_MASK) == Gravity.TOP
            ) {
                val p = paint
                val savedColor = p.color
                val savedStyle = p.style
                val savedWidth = p.strokeWidth
                val savedJoin = p.strokeJoin
                canvas.save()
                canvas.translate(totalPaddingLeft.toFloat(), (extendedPaddingTop - scrollY).toFloat())
                p.style = Paint.Style.STROKE
                p.strokeJoin = Paint.Join.ROUND
                p.strokeWidth = strokePx
                p.color = strokeColor
                l.draw(canvas)
                canvas.restore()
                p.style = savedStyle
                p.strokeWidth = savedWidth
                p.strokeJoin = savedJoin
                p.color = savedColor
            }
            super.onDraw(canvas)
        }
    }

    private val density = resources.displayMetrics.density
    private val level = AppSettings.state.value.dropGlass.coerceIn(0, 2)
    private val liquid = level == 0
    private val liquidStyle = AppSettings.state.value.dropLiquid
    private val speed = AppSettings.state.value.dropSpeedMs
    private var flippedInk = false
    private var lightInk = resolveLightInk()
    private val corner = 30f * density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var model: DropModel? = null
    private var time = 0f

    /** What is on screen now; the way out starts from here. */
    private var frame: DropFrame? = null
    private var exitFrom: DropFrame? = null
    private var landed = false
    private var leaving = false
    private var pulse = 0f
    private var dragX = 0f
    private var dragY = 0f
    private var swipeFade = 1f

    /** How far below its usual place the card stands while the phone's banner is there. */
    private var low = 0f
    private var blur: BackdropBlur? = null

    /** Full-surface MagicOS liquid glass for level 0 ("Kính lỏng"). */
    private val lens = if (liquid) HonorGlass(this) else null
    private val layLens = Runnable {
        val f = frame
        if (f != null && lens != null && atRest()) {
            lens.put(RectF(f.left, f.top, f.right, f.bottom), f.corner, lenses())
        } else {
            waitForRest()
        }
    }
    private val liftLens = Runnable { lens?.off() }
    private val enterRunnable = Runnable { enter() }

    /** Distance the bottom edge still has to travel after the text was opened or closed. */
    private var bottomShift = 0f
    private var expanded = false
    var typing = false
        private set

    private var mainAnim: ValueAnimator? = null
    private var sizeAnim: ValueAnimator? = null
    private var pulseAnim: ValueAnimator? = null
    private var revealAnim: ValueAnimator? = null
    private var dragAnim: ValueAnimator? = null
    private var lowAnim: ValueAnimator? = null
    private val anims get() = listOf(mainAnim, sizeAnim, revealAnim, pulseAnim, dragAnim, lowAnim)

    private val glass = GlassShader(
        density,
        hole,
        if (lightInk) SMOKE_TOP else glassTop,
        if (lightInk) SMOKE_BOTTOM else glassBottom,
    )
    private val glassPaint = Paint().apply { shader = glass.shader }
    private val focus = FocusEffect(density)

    private val picture = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        clipToOval()
    }
    private val badge = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setPadding(dp(1.5f), dp(1.5f), dp(1.5f), dp(1.5f))
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
        }
        clipToOval()
    }
    private val title = contrastLabel(15.5f, bold = true)
    private val time0 = contrastLabel(12f, bold = false).apply {
        setPadding(dp(5f), dp(2f), dp(5f), dp(2f))
        setOnClickListener {
            flippedInk = !flippedInk
            applyContrast()
            model?.let { host.keepFor(it.holdMs) }
        }
    }
    private val body = contrastLabel(14f, bold = false)
    private val chevron = ImageView(context).apply {
        setImageResource(R.drawable.ic_drop_chevron)
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = context.getString(R.string.drop_expand)
        setOnClickListener { if (typing) endTyping() else setExpanded(!expanded) }
    }
    private val replyButton = button(R.string.drop_reply, R.drawable.ic_drop_reply) { startTyping() }
    private val readButton = button(R.string.drop_read, 0) {
        val m = model
        val action = m?.markRead
        if (m != null && action != null) finishWith(host.fire(action), m)
    }
    private val declineButton = callActionButton(R.string.drop_decline, 0, Color.parseColor("#E0E53935")) {
        val pi = model?.decline
        if (pi != null) host.fireIntent(pi)
        host.leave()
    }
    private val answerButton = callActionButton(R.string.drop_answer, R.drawable.ic_drop_call, Color.parseColor("#EB20B86B")) {
        val m = model
        val pi = m?.answer
        if (pi != null) {
            if (!host.fireIntent(pi)) m.onOpen()
        } else {
            m?.onOpen()
        }
        host.leave()
    }
    private val buttons = LinearLayout(context).apply {
        gravity = Gravity.CENTER
        clipChildren = false
        addView(replyButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38f)))
        addView(readButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38f)).apply { marginStart = dp(10f) })
        addView(declineButton, LinearLayout.LayoutParams(0, dp(40f), 1f).apply { marginEnd = dp(8f) })
        addView(answerButton, LinearLayout.LayoutParams(0, dp(40f), 1f))
    }
    private val input = EditText(context).apply {
        setHint(R.string.drop_reply_hint)
        textSize = 15f
        setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
        maxLines = 3
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        doAfterTextChanged { if (typing) host.keepFor(TYPING_MS) }
    }
    private val sendButton = button(R.string.drop_send, 0) { send() }
    private val inputRow = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        visibility = GONE
        addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(sendButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40f)).apply { marginStart = dp(8f) })
    }
    private val note = contrastLabel(14f, bold = true).apply {
        gravity = Gravity.CENTER
        visibility = GONE
    }

    /** The room above and below keeps Vietnamese accents whole while the text is blurred. */
    private val texts = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(TEXT_ROOM), 0, dp(TEXT_ROOM))
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(
                    time0,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                        .apply { marginStart = dp(4f) },
                )
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16f), dp(14f), dp(14f), dp(14f))
        clipChildren = false
        clipToPadding = false
        alpha = 0f
        setOnClickListener { if (!typing) model?.let { it.onOpen(); host.leave() } }
        addView(
            LinearLayout(context).apply {
                addView(
                    FrameLayout(context).apply {
                        addView(picture, LayoutParams(dp(44f), dp(44f)))
                        addView(badge, LayoutParams(dp(20f), dp(20f), Gravity.BOTTOM or Gravity.END))
                    },
                    LinearLayout.LayoutParams(dp(50f), dp(48f)),
                )
                addView(
                    texts,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(10f)
                        marginEnd = dp(8f)
                        topMargin = dp(2f - TEXT_ROOM)
                    },
                )
                addView(chevron, LinearLayout.LayoutParams(dp(34f), dp(34f)).apply { topMargin = dp(5f) })
            },
        )
        val row = { LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10f) } }
        addView(buttons, row())
        addView(inputRow, row())
        addView(note, row())
    }

    init {
        setWillNotDraw(false)
        if (Build.VERSION.SDK_INT >= 35) requestedFrameRate = REQUESTED_FRAME_RATE_CATEGORY_HIGH
        clipChildren = false
        clipToPadding = false
        addView(
            content,
            LayoutParams(cardWidth, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = cardTop
                bottomMargin = dp(ROOM_BELOW)
            },
        )
        content.addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, oldBottom ->
            if (landed && !leaving && oldBottom > 0 && bottom != oldBottom) glideFrom((oldBottom - bottom).toFloat())
        }
        applyContrast()
    }

    private fun resolveLightInk(): Boolean = DropContrast.useLightInk(
        glassLevel = level,
        inkMode = AppSettings.state.value.dropInkMode,
        nightMode = resources.configuration.isNightModeActive,
        wallpaperDark = wallpaperDark,
        flipped = flippedInk,
    )

    fun onEnvironmentChanged(newTop: Int, newBottom: Int, newWallpaperDark: Boolean?) {
        glassTop = newTop
        glassBottom = newBottom
        wallpaperDark = newWallpaperDark
        applyContrast()
    }

    fun refreshContrast() = applyContrast()

    private fun applyContrast() {
        lightInk = resolveLightInk()
        val ink = if (lightInk) Color.WHITE else 0xFF13151B.toInt()
        val inkSoft = if (lightInk) 0xFFF2F4F8.toInt() else if (liquid) 0xFF191C24.toInt() else 0xFF252934.toInt()
        val contour = if (lightInk) 0xB8090B10.toInt() else if (liquid) 0xDCFFFFFF.toInt() else 0xA8FFFFFF.toInt()
        val shadow = if (lightInk) 0x99000000.toInt() else if (liquid) 0xCCFFFFFF.toInt() else 0x80FFFFFF.toInt()
        val strokeW = if (liquid) 1.55f * density else 1.1f * density

        glass.setColors(
            if (lightInk) SMOKE_TOP else glassTop,
            if (lightInk) SMOKE_BOTTOM else glassBottom,
        )
        for ((tv, color) in listOf(title to ink, time0 to inkSoft, body to inkSoft, note to ink)) {
            tv.setTextColor(color)
            tv.strokeColor = contour
            tv.strokePx = strokeW
            tv.setShadowLayer(2.6f * density, 0f, 0.5f * density, shadow)
            tv.invalidate()
        }
        chevron.imageTintList = ColorStateList.valueOf(ink)
        input.setTextColor(ink)
        input.setHintTextColor(inkSoft and 0x00FFFFFF or (0xAA shl 24))
        for (btn in listOf(replyButton, readButton, sendButton)) {
            btn.setTextColor(ink)
            btn.setShadowLayer(2f * density, 0f, 0f, shadow)
            btn.compoundDrawableTintList = ColorStateList.valueOf(ink)
        }
        updatePillChrome()
        invalidate()
    }

    private fun updatePillChrome() {
        chevron.background = pill()
        input.background = pill()
        for (btn in listOf(replyButton, readButton, sendButton)) {
            btn.background = RippleDrawable(ColorStateList.valueOf(0x33808080), pill(), null)
        }
    }

    // ---- content ----

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Liquid glass bends what is behind it; blurred first, the bend inside the card could not be seen.
        blur = if (liquid) null else BackdropBlur.of(this, dp(BLUR_DP[level]))
        DropCard.blurred = if (liquid) null else blur != null
    }

    /** Drips the card in; another post of the same notification only swaps the words inside the open card. */
    fun show(next: DropModel) {
        val first = model == null
        val again = !first && model?.key != next.key
        model = next
        if (!first) holdHeight()
        if (again) backToStart()
        if (first || again) standLow(next.underBanner)
        expanded = false
        chevron.rotation = 0f
        bind(next)
        if (first) {
            var started = false
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                if (!started) {
                    started = true
                    viewTreeObserver.registerFrameCommitCallback { post(enterRunnable) }
                    postDelayed(enterRunnable, FIRST_FRAME_MS)
                    invalidate()
                }
            }
        } else if (again) {
            host.keepFor(next.holdMs)
            post(enterRunnable)
        } else if (landed) {
            reveal()
            glowOnce()
            host.keepFor(next.holdMs)
        }
    }

    private fun backToStart() {
        removeCallbacks(enterRunnable)
        anims.forEach { it?.cancel() }
        texts.setRenderEffect(null)
        mainAnim = null
        landed = false
        frame = null
        time = 0f
        pulse = 0f
        dragX = 0f
        dragY = 0f
        swipeFade = 1f
        dragAxis = DropGeometry.AXIS_NONE
        content.translationX = 0f
        content.alpha = 0f
        setShift(0f)
    }

    private val rise = Runnable {
        lowAnim = ValueAnimator.ofFloat(low, 0f).apply {
            duration = RISE_MS
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { place(dragX, dragY, it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (low == 0f) roomBelow(0f)
                }
            })
            start()
        }
    }

    private fun standLow(on: Boolean) {
        removeCallbacks(rise)
        lowAnim?.cancel()
        val by = if (on) BANNER_DP * density else 0f
        roomBelow(by)
        place(0f, 0f, by)
        if (on) postDelayed(rise, BANNER_MS)
    }

    private fun roomBelow(extra: Float) {
        content.layoutParams = (content.layoutParams as LayoutParams).apply { bottomMargin = dp(ROOM_BELOW) + extra.roundToInt() }
    }

    private fun place(dx: Float, dy: Float, down: Float) {
        dragX = dx
        dragY = dy
        low = down
        content.translationX = dx
        content.translationY = dy + down
        val span = width.takeIf { it > 0 }?.toFloat() ?: (360f * density)
        swipeFade = (1f - abs(dx) / (span * 0.80f)).coerceIn(0f, 1f)
        if (landed && !leaving) content.alpha = swipeFade
        invalidate()
    }

    private fun bind(m: DropModel) {
        title.text = m.title
        time0.text = "${context.getString(if (m.isCall) R.string.drop_incoming_call else R.string.drop_now)} ◐"
        body.text = m.text
        body.maxLines = 1
        body.visibility = if (m.text.isEmpty()) GONE else VISIBLE
        picture.setImageBitmap(m.picture)
        badge.setImageBitmap(m.badge)
        badge.visibility = if (m.badge == null) GONE else VISIBLE
        if (m.isCall) {
            replyButton.visibility = GONE
            readButton.visibility = GONE
            declineButton.visibility = if (m.decline != null) VISIBLE else GONE
            answerButton.setText(if (m.answer != null) R.string.drop_answer else R.string.drop_open_call)
            answerButton.visibility = VISIBLE
            (declineButton.layoutParams as LinearLayout.LayoutParams).marginEnd = if (m.decline != null) dp(8f) else 0
            buttons.visibility = VISIBLE
        } else {
            declineButton.visibility = GONE
            answerButton.visibility = GONE
            replyButton.visibility = if (m.reply == null) GONE else VISIBLE
            readButton.visibility = if (m.markRead == null) GONE else VISIBLE
            buttons.visibility = if (m.reply == null && m.markRead == null) GONE else VISIBLE
        }
        note.visibility = GONE
        content.contentDescription = "${m.app}. ${m.title}. ${m.text}"
        body.post { chevron.visibility = if (!m.isCall && hasMore()) VISIBLE else INVISIBLE }
    }

    private fun hasMore(): Boolean {
        val l = body.layout ?: return false
        return expanded || (l.lineCount > 0 && l.getEllipsisCount(l.lineCount - 1) > 0)
    }

    private fun setExpanded(on: Boolean) {
        val m = model ?: return
        if (expanded == on || !landed || leaving) return
        holdHeight()
        expanded = on
        body.maxLines = if (on) MAX_LINES else 1
        chevron.animate().rotation(if (on) 180f else 0f).setDuration(SIZE_MS).start()
        chevron.contentDescription = context.getString(if (on) R.string.drop_collapse else R.string.drop_expand)
        host.keepFor(if (on) maxOf(m.holdMs, EXPANDED_MS) else m.holdMs)
    }

    // ---- reply ----

    private fun startTyping() {
        if (typing || leaving || !landed) return
        typing = true
        setExpanded(true)
        buttons.visibility = GONE
        inputRow.visibility = VISIBLE
        chevron.visibility = VISIBLE
        chevron.animate().rotation(180f).setDuration(SIZE_MS).start()
        input.requestFocus()
        host.setTyping(true)
        host.keepFor(TYPING_MS)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus || !typing) return
        input.requestFocus()
        context.getSystemService(InputMethodManager::class.java).showSoftInput(input, 0)
    }

    fun endTyping() {
        if (!typing) return
        typing = false
        host.setTyping(false)
        holdHeight()
        inputRow.visibility = GONE
        buttons.visibility = VISIBLE
        setExpanded(false)
        chevron.visibility = if (hasMore()) VISIBLE else INVISIBLE
        model?.let { host.keepFor(it.holdMs) }
    }

    private fun send() {
        val m = model ?: return
        val action = m.reply ?: return
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        val ok = host.sendReply(action, text)
        if (ok) {
            m.onReplied(text)
            typing = false
            host.setTyping(false)
            input.text.clear()
            holdHeight()
            inputRow.visibility = GONE
        }
        finishWith(ok, m)
    }

    private fun finishWith(ok: Boolean, m: DropModel) {
        holdHeight()
        note.text = if (ok) context.getString(R.string.drop_handed_over, m.app) else context.getString(R.string.drop_failed)
        note.visibility = VISIBLE
        if (ok) {
            buttons.visibility = GONE
            host.keepFor(DONE_MS)
        }
    }

    // ---- motion ----

    private fun enter() {
        if (leaving || mainAnim != null) return
        mainAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = speed.toLong()
            interpolator = LinearInterpolator()
            addUpdateListener {
                time = it.animatedValue as Float
                content.alpha = DropGeometry.seg(time, CONTENT_AT, CONTENT_AT + 0.18f) * swipeFade
                if (time >= CONTENT_AT && !landed) land()
                invalidate()
            }
            start()
        }
    }

    private fun land() {
        landed = true
        reveal()
        model?.let { host.keepFor(it.holdMs) }
    }

    fun leave(onEnd: () -> Unit): Boolean {
        if (leaving) return false
        leaving = true
        if (typing) {
            typing = false
            host.setTyping(false)
        }
        removeCallbacks(enterRunnable)
        removeCallbacks(rise)
        anims.forEach { it?.cancel() }
        lens?.off()
        texts.setRenderEffect(null)
        pulse = 0f
        // Told to leave before its first frame: start from the camera instead of dripping in again.
        exitFrom = frame ?: DropGeometry.enter(time, box(), hole, density)
        val alpha0 = content.alpha
        val shift0 = content.translationY
        mainAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = DropGeometry.paced(DropGeometry.EXIT_MS, speed)
            interpolator = LinearInterpolator()
            addUpdateListener {
                time = it.animatedValue as Float
                content.alpha = alpha0 * (1f - DropGeometry.seg(time, 0f, CONTENT_OUT))
                content.translationY = shift0 - 10f * density * DropGeometry.seg(time, 0f, CONTENT_OUT)
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = onEnd()
            })
            start()
        }
        return true
    }

    /** Smoothly glides the card off the left or right edge when horizontally swiped away. */
    fun slideOutHorizontally(direction: Float, onEnd: () -> Unit): Boolean {
        if (leaving) return false
        leaving = true
        if (typing) {
            typing = false
            host.setTyping(false)
        }
        removeCallbacks(enterRunnable)
        removeCallbacks(rise)
        anims.forEach { it?.cancel() }
        lens?.off()
        texts.setRenderEffect(null)
        val startX = dragX
        val span = width.takeIf { it > 0 }?.toFloat() ?: (380f * density)
        val targetX = (if (direction >= 0f) 1f else -1f) * span * 0.96f
        val startFade = swipeFade
        mainAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SLIDE_OUT_MS
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener {
                val p = it.animatedValue as Float
                dragX = DropGeometry.lerp(startX, targetX, p)
                content.translationX = dragX
                swipeFade = startFade * (1f - p)
                content.alpha = swipeFade
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = onEnd()
            })
            start()
        }
        return true
    }

    fun stop() {
        leaving = true
        recycleVelocity()
        removeCallbacks(enterRunnable)
        removeCallbacks(releaseHeight)
        removeCallbacks(layLens)
        removeCallbacks(liftLens)
        lens?.off()
        removeCallbacks(rise)
        anims.forEach {
            it?.removeAllListeners()
            it?.cancel()
        }
        texts.setRenderEffect(null)
    }

    /** Text appears from left to right behind a soft edge. */
    private fun reveal() {
        revealAnim?.cancel()
        revealAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = DropGeometry.paced(REVEAL_MS, speed)
            interpolator = LinearInterpolator()
            addUpdateListener {
                val p = it.animatedValue as Float
                texts.setRenderEffect(
                    focus.at(DropGeometry.seg(p, 0f, 0.6f), DropGeometry.seg(p, 0.25f, 1f), body.top.toFloat(), texts.width),
                )
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = texts.setRenderEffect(null)
            })
            start()
        }
    }

    private fun glowOnce() {
        pulseAnim?.cancel()
        pulseAnim = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = PULSE_MS
            addUpdateListener {
                pulse = it.animatedValue as Float
                this@DropCardView.invalidate()
            }
            start()
        }
    }

    private val releaseHeight = Runnable { minimumHeight = 0 }

    private fun holdHeight() {
        minimumHeight = height
        removeCallbacks(releaseHeight)
        postDelayed(releaseHeight, SIZE_MS + 100L)
    }

    private fun glideFrom(shift: Float) {
        sizeAnim?.cancel()
        val start = bottomShift + shift
        setShift(start)
        sizeAnim = ValueAnimator.ofFloat(start, 0f).apply {
            duration = SIZE_MS
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { setShift(it.animatedValue as Float) }
            start()
        }
    }

    private fun setShift(v: Float) {
        bottomShift = v
        for (row in arrayOf(buttons, inputRow, note)) row.translationY = v
        invalidate()
    }

    private fun box() = CardBox(
        content.left + dragX,
        content.top + dragY + low,
        content.right + dragX,
        content.bottom + dragY + low + bottomShift,
        corner,
    )

    // ---- drawing ----

    override fun onDraw(canvas: Canvas) {
        val from = exitFrom
        if (content.width == 0 || (leaving && from == null && mainAnim == null)) return
        val f = if (from != null) DropGeometry.exit(time, from, hole, density) else DropGeometry.enter(time, box(), hole, density)
        frame = f
        val behind = blur?.takeIf { canvas.isHardwareAccelerated }
        // The blur cannot fade with the card, so on the way out sideways it goes first.
        if (f.show > 0.5f && swipeFade > 0.4f) behind?.draw(canvas, f)
        val baseMilk = if (level == 1 && lightInk) 0.52f else MILK[level]
        val milk = baseMilk + if (behind == null && !liquid) 0.14f else 0f
        glass.set(f, pulse, milk, fog = if (liquid) FOG else 0f, thin = if (liquid) 1f else 0f, fade = swipeFade)
        if (liquid) glass.setWaves(liquidStyle, LiquidShapes.pitch(liquidStyle, f.bottom - f.top, density))
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), glassPaint)
        if (lens != null) followLens(lens, f)
    }

    private fun atRest() =
        landed && !leaving && dragAxis == DropGeometry.AXIS_NONE && dragX == 0f && dragY == 0f &&
            anims.none { it?.isRunning == true }

    private fun followLens(lens: HonorGlass, f: DropFrame) {
        if (lens.matches(f, ::lenses)) return
        if (lens.at != null) {
            removeCallbacks(liftLens)
            post(liftLens)
        }
        removeCallbacks(layLens)
        // Always ask again: the text goes on appearing after the last frame of the card itself, and nothing
        // else redraws the card once it is still. Asking only at rest left the glass off for good (build 128-130).
        waitForRest()
    }

    private fun lenses() = LiquidShapes.of(liquidStyle, box(), buttonBoxes(), density)

    /** The buttons that can be seen, in this view's coordinates. */
    private fun buttonBoxes(): List<CardBox> = listOf(chevron, replyButton, readButton, input, sendButton)
        .filter { it.isShown && it.width > 0 && it.height > 0 }
        .map { child ->
            var x = 0f
            var y = 0f
            var v: View = child
            while (v !== this) {
                x += v.left + v.translationX
                y += v.top + v.translationY
                v = v.parent as? View ?: break
            }
            CardBox(x, y, x + child.width, y + child.height, min(child.width, child.height) / 2f)
        }

    private fun waitForRest() {
        if (!leaving) postDelayed(layLens, LENS_AFTER_MS)
    }

    // ---- touch: swipe up OR swipe left/right to dismiss ----

    private var downX = 0f
    private var downY = 0f
    private var dragAxis = DropGeometry.AXIS_NONE
    private var velocity: VelocityTracker? = null

    private fun recycleVelocity() {
        velocity?.recycle()
        velocity = null
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val outside = ev.actionMasked == MotionEvent.ACTION_OUTSIDE ||
            (ev.actionMasked == MotionEvent.ACTION_DOWN && (ev.y < content.y || ev.y > content.y + content.height))
        if (typing && outside) {
            endTyping()
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!landed || leaving) return true
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                dragAxis = DropGeometry.AXIS_NONE
                dragAnim?.cancel()
                recycleVelocity()
                velocity = VelocityTracker.obtain().also { it.addMovement(ev) }
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(ev)
                if (!typing) {
                    val axis = DropGeometry.swipeAxis(ev.rawX - downX, ev.rawY - downY, touchSlop.toFloat())
                    if (axis != DropGeometry.AXIS_NONE) {
                        dragAxis = axis
                        lens?.off()
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> recycleVelocity()
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (dragAxis == DropGeometry.AXIS_NONE || leaving) return true
        velocity?.addMovement(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (dragAxis == DropGeometry.AXIS_X) {
                    place(ev.rawX - downX, 0f, low)
                } else {
                    place(0f, min(0f, ev.rawY - downY + touchSlop) * 0.6f, low)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val axis = dragAxis
                dragAxis = DropGeometry.AXIS_NONE
                val vt = velocity
                vt?.computeCurrentVelocity(1000)
                val vx = vt?.xVelocity ?: 0f
                val vy = vt?.yVelocity ?: 0f
                recycleVelocity()

                val dx = ev.rawX - downX
                val dy = ev.rawY - downY
                val dismissX = ev.actionMasked == MotionEvent.ACTION_UP &&
                    axis == DropGeometry.AXIS_X &&
                    DropGeometry.shouldDismissHorizontal(dx, vx, density)
                val dismissY = ev.actionMasked == MotionEvent.ACTION_UP &&
                    axis == DropGeometry.AXIS_Y &&
                    (dy < -SWIPE_DP * density || (dy < -14f * density && vy < -550f * density))

                when {
                    dismissX -> host.swipeOutHorizontally(if (dx >= 0f) 1f else -1f)
                    dismissY -> host.userDismissedUpward()
                    else -> {
                        val startX = dragX
                        val startY = dragY
                        dragAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                            duration = SIZE_MS
                            interpolator = DecelerateInterpolator(1.6f)
                            addUpdateListener {
                                val p = 1f - (it.animatedValue as Float)
                                place(startX * p, startY * p, low)
                            }
                            addListener(object : AnimatorListenerAdapter() {
                                override fun onAnimationEnd(animation: Animator) {
                                    if (lens != null && atRest()) waitForRest()
                                }
                            })
                            start()
                        }
                    }
                }
            }
        }
        return true
    }

    private var orientation = resources.configuration.orientation

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.orientation != orientation) {
            orientation = newConfig.orientation
            host.leave()
        } else {
            applyContrast()
        }
    }

    // ---- small builders ----

    private fun dp(v: Float): Int = (v * density).roundToInt()

    private fun contrastLabel(sp: Float, bold: Boolean = false) = ContrastLabel(context).apply {
        textSize = sp
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private fun pill() = GradientDrawable().apply {
        cornerRadius = 40f * density
        setColor(
            when {
                lightInk && liquid -> 0x26FFFFFF
                lightInk -> 0x28FFFFFF
                liquid -> 0x42FFFFFF
                else -> 0x73FFFFFF
            },
        )
        val strokePx = if (liquid) maxOf(1, (0.35f * density).roundToInt()) else dp(1f)
        val strokeCol = when {
            liquid && lightInk -> 0x38FFFFFF
            liquid -> 0x55FFFFFF
            lightInk -> 0x4DFFFFFF
            else -> 0x8CFFFFFF.toInt()
        }
        setStroke(strokePx, strokeCol)
    }

    private fun button(text: Int, icon: Int, onClick: () -> Unit) = TextView(context).apply {
        textSize = 14.5f
        maxLines = 1
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setText(text)
        gravity = Gravity.CENTER
        setPadding(dp(18f), 0, dp(18f), 0)
        if (icon != 0) {
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            compoundDrawablePadding = dp(7f)
        }
        setOnClickListener { onClick() }
    }

    private fun callActionButton(text: Int, icon: Int, fillColor: Int, onClick: () -> Unit) = TextView(context).apply {
        textSize = 14.5f
        maxLines = 1
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(Color.WHITE)
        setText(text)
        gravity = Gravity.CENTER
        setPadding(dp(14f), 0, dp(14f), 0)
        val bg = GradientDrawable().apply {
            cornerRadius = 40f * density
            setColor(fillColor)
            setStroke(maxOf(1, (0.6f * density).roundToInt()), 0x48FFFFFF)
        }
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, null)
        if (icon != 0) {
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            compoundDrawableTintList = ColorStateList.valueOf(Color.WHITE)
            compoundDrawablePadding = dp(6f)
        }
        setOnClickListener { onClick() }
    }

    private fun View.clipToOval() {
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setOval(0, 0, view.width, view.height)
        }
    }

    private companion object {
        const val CONTENT_AT = 0.53f
        const val CONTENT_OUT = 0.17f
        const val FIRST_FRAME_MS = 100L

        const val ROOM_BELOW = 30f
        const val TEXT_ROOM = 5f
        const val REVEAL_MS = 480L
        const val SIZE_MS = 260L
        const val SLIDE_OUT_MS = 210L
        const val PULSE_MS = 600L
        const val EXPANDED_MS = 8_000L
        const val TYPING_MS = 60_000L
        const val DONE_MS = 1_400L
        const val MAX_LINES = 8
        const val SWIPE_DP = 28

        const val LENS_AFTER_MS = 90L

        /** Backdrop blur; none for Liquid Glass (index 0). */
        val BLUR_DP = floatArrayOf(0f, 14f, 26f)

        const val FOG = 0.16f
        const val SMOKE_TOP = 0xFF1A1D26.toInt()
        const val SMOKE_BOTTOM = 0xFF11131A.toInt()

        val MILK = floatArrayOf(0.03f, 0.46f, 0.84f)

        const val BANNER_DP = 116f
        const val BANNER_MS = 4_500L
        const val RISE_MS = 420L
    }
}
