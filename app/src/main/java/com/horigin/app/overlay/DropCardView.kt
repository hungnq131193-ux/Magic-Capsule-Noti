package com.horigin.app.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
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
)

/**
 * Glass card that drips out of the camera. The window is always as large as the card at rest; only the
 * drawn shape moves, so the window is not resized on every frame.
 */
@RequiresApi(33) // Runtime shaders.
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class DropCardView(
    context: Context,
    private val hole: CameraHole,
    private val cardTop: Int,
    cardWidth: Int,
    glassTop: Int,
    glassBottom: Int,
    private val host: Callbacks,
) : FrameLayout(context) {

    interface Callbacks {
        /** The card needs the keyboard (or no longer does). */
        fun setTyping(on: Boolean)

        /** Start or restart the time until the card leaves by itself. */
        fun keepFor(ms: Long)
        fun leave()
        fun sendReply(action: Notification.Action, text: String): Boolean
        fun fire(action: Notification.Action): Boolean
    }

    private val density = resources.displayMetrics.density
    private val level = AppSettings.state.value.dropGlass.coerceIn(0, 2)
    private val clear = level == 0

    /** Clear glass has no colour of its own to write on, so its letters follow the phone's dark mode. */
    private val lightInk = clear && resources.configuration.isNightModeActive
    private val ink = if (lightInk) Color.WHITE else 0xFF16171D.toInt()
    private val inkSoft = if (lightInk) 0xFFF1F2F6.toInt() else if (clear) ink else 0xFF23262F.toInt()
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
    private var dragY = 0f

    /** How far below its usual place the card stands while the phone's banner is there. */
    private var low = 0f
    private var blur: BackdropBlur? = null

    /** Only for the clear choice: the other two cover it with milk anyway. */
    private val lens = if (clear) HonorGlass(this) else null
    private val layLens = Runnable {
        val f = frame
        if (f != null && lens != null && atRest()) lens.put(RectF(f.left, f.top, f.right, f.bottom), f.corner) else waitForRest()
    }
    private val liftLens = Runnable { lens?.off() }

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

    private val glass = GlassShader(density, hole, if (lightInk) SMOKE else glassTop, if (lightInk) SMOKE else glassBottom)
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
    private val title = label(15.5f, ink, bold = true)
    private val time0 = label(12f, inkSoft).apply { setText(R.string.drop_now) }
    private val body = label(14f, inkSoft)
    private val chevron = ImageView(context).apply {
        setImageResource(R.drawable.ic_drop_chevron)
        imageTintList = ColorStateList.valueOf(ink)
        scaleType = ImageView.ScaleType.CENTER
        background = pill()
        contentDescription = context.getString(R.string.drop_expand)
        setOnClickListener { if (typing) endTyping() else setExpanded(!expanded) }
    }
    private val replyButton = button(R.string.drop_reply, R.drawable.ic_drop_reply) { startTyping() }
    private val readButton = button(R.string.drop_read, 0) {
        val m = model
        val action = m?.markRead
        if (m != null && action != null) finishWith(host.fire(action), m)
    }
    private val buttons = LinearLayout(context).apply {
        gravity = Gravity.CENTER
        clipChildren = false
        addView(replyButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38f)))
        addView(readButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38f)).apply { marginStart = dp(10f) })
    }
    private val input = EditText(context).apply {
        setTextColor(ink)
        setHintTextColor(inkSoft)
        setHint(R.string.drop_reply_hint)
        textSize = 15f
        background = pill()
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
    private val note = label(14f, ink, bold = true).apply {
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
                // Wrapping row + weight: the time follows a short title and is never pushed out by a long one.
                addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(
                    time0,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                        .apply { marginStart = dp(6f) },
                )
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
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
        // Phones with a variable refresh rate otherwise give an overlay 60 Hz or less.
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
    }

    // ---- content ----

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        blur = BackdropBlur.of(this, dp(BLUR_DP[level]))
        DropCard.blurred = blur != null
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
                    // The first frame builds the window and the shader and may be late; time starts after it.
                    viewTreeObserver.registerFrameCommitCallback { post(::enter) }
                    postDelayed(::enter, FIRST_FRAME_MS)
                    invalidate()
                }
            }
        } else if (again) {
            host.keepFor(next.holdMs)
            post(::enter)
        } else if (landed) {
            reveal()
            glowOnce()
            host.keepFor(next.holdMs)
        }
    }

    private fun backToStart() {
        anims.forEach { it?.cancel() }
        mainAnim = null
        landed = false
        frame = null
        time = 0f
        pulse = 0f
        dragY = 0f
        dragging = false
        content.alpha = 0f
        setShift(0f)
    }

    private val rise = Runnable {
        lowAnim = ValueAnimator.ofFloat(low, 0f).apply {
            duration = RISE_MS
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { place(dragY, it.animatedValue as Float) }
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
        val by = if (on) BANNER_DP * density else 0f
        roomBelow(by)
        place(0f, by)
        if (on) postDelayed(rise, BANNER_MS)
    }

    private fun roomBelow(extra: Float) {
        content.layoutParams = (content.layoutParams as LayoutParams).apply { bottomMargin = dp(ROOM_BELOW) + extra.roundToInt() }
    }

    private fun place(drag: Float, down: Float) {
        dragY = drag
        low = down
        content.translationY = drag + down
        invalidate()
    }

    private fun bind(m: DropModel) {
        title.text = m.title
        body.text = m.text
        body.maxLines = 1
        body.visibility = if (m.text.isEmpty()) GONE else VISIBLE
        picture.setImageBitmap(m.picture)
        badge.setImageBitmap(m.badge)
        badge.visibility = if (m.badge == null) GONE else VISIBLE
        replyButton.visibility = if (m.reply == null) GONE else VISIBLE
        readButton.visibility = if (m.markRead == null) GONE else VISIBLE
        buttons.visibility = if (m.reply == null && m.markRead == null) GONE else VISIBLE
        note.visibility = GONE
        content.contentDescription = "${m.app}. ${m.title}. ${m.text}"
        body.post { chevron.visibility = if (hasMore()) VISIBLE else INVISIBLE }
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

    /** The keyboard is only served once the window really has focus. */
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
        // A failed send keeps the text so it is not lost.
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
            duration = DropGeometry.ENTER_MS
            interpolator = LinearInterpolator()
            addUpdateListener {
                time = it.animatedValue as Float
                content.alpha = DropGeometry.seg(time, CONTENT_AT, CONTENT_AT + 0.18f)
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

    /** Returns false when it is already leaving. */
    fun leave(onEnd: () -> Unit): Boolean {
        if (leaving) return false
        leaving = true
        if (typing) {
            typing = false
            host.setTyping(false)
        }
        removeCallbacks(rise)
        anims.forEach { it?.cancel() }
        pulse = 0f
        exitFrom = frame
        val alpha0 = content.alpha
        val shift0 = content.translationY
        mainAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = DropGeometry.EXIT_MS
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

    fun stop() {
        leaving = true
        removeCallbacks(layLens)
        removeCallbacks(liftLens)
        lens?.off()
        removeCallbacks(rise)
        anims.forEach {
            it?.removeAllListeners()
            it?.cancel()
        }
    }

    /** Text appears from left to right behind a soft edge. */
    private fun reveal() {
        revealAnim?.cancel()
        revealAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = REVEAL_MS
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

    /** Keeps the window as tall as it is until the drawn edge has finished moving. */
    private fun holdHeight() {
        minimumHeight = height
        removeCallbacks(releaseHeight)
        postDelayed(releaseHeight, SIZE_MS + 100L)
    }

    /** The layout already has its new height; let the drawn bottom edge and the buttons follow. */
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
        content.left.toFloat(), content.top + dragY + low, content.right.toFloat(), content.bottom + dragY + low + bottomShift, corner,
    )

    // ---- drawing ----

    override fun onDraw(canvas: Canvas) {
        val from = exitFrom
        if (content.width == 0 || (leaving && from == null)) return
        val f = if (from != null) DropGeometry.exit(time, from, hole, density) else DropGeometry.enter(time, box(), hole, density)
        frame = f
        val behind = blur?.takeIf { canvas.isHardwareAccelerated }
        if (f.show > 0.5f) behind?.draw(canvas, f)
        // Without the blur, sharp shapes behind the text need more milk; clear glass stays clear all the same.
        val milk = MILK[level] + if (behind == null && !clear) 0.14f else 0f
        glass.set(f, extraLight = pulse, milk = milk, fog = if (clear) FOG else 0f)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), glassPaint)
        if (lens != null) followLens(lens, f)
    }

    private fun atRest() = landed && !leaving && !dragging && anims.none { it?.isRunning == true }

    /** The phone's glass cannot move with the card: it is lifted for a motion and laid again after it. */
    private fun followLens(lens: HonorGlass, f: DropFrame) {
        val at = lens.at
        if (at != null && at.left == f.left && at.top == f.top && at.right == f.right && at.bottom == f.bottom) return
        if (at != null) {
            removeCallbacks(liftLens)
            post(liftLens)
        }
        removeCallbacks(layLens)
        waitForRest()
    }

    private fun waitForRest() {
        if (!leaving) postDelayed(layLens, LENS_AFTER_MS)
    }

    // ---- touch: swipe up to send the card away ----

    private var downX = 0f
    private var downY = 0f
    private var dragging = false

    /** A touch outside the card ends writing; the app below gets the touch as well. */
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
                dragging = false
                dragAnim?.cancel()
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = ev.rawY - downY
                if (!typing && dy < -touchSlop && abs(dy) > abs(ev.rawX - downX)) {
                    dragging = true
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!dragging || leaving) return true
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> setDrag(min(0f, ev.rawY - downY + touchSlop) * 0.6f)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                if (ev.actionMasked == MotionEvent.ACTION_UP && ev.rawY - downY < -SWIPE_DP * density) {
                    host.leave()
                } else {
                    dragAnim = ValueAnimator.ofFloat(dragY, 0f).apply {
                        duration = SIZE_MS
                        interpolator = DecelerateInterpolator(1.6f)
                        addUpdateListener { setDrag(it.animatedValue as Float) }
                        start()
                    }
                }
            }
        }
        return true
    }

    private fun setDrag(v: Float) = place(v, low)

    private var orientation = resources.configuration.orientation

    /** Everything is measured for one orientation, so a rotation ends the card. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.orientation != orientation) {
            orientation = newConfig.orientation
            host.leave()
        }
    }

    // ---- small builders ----

    private fun dp(v: Float): Int = (v * density).roundToInt()

    private fun label(sp: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        textSize = sp
        setTextColor(color)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        // Keeps the letters readable whatever the glass lets through.
        val halo = if (lightInk) 0xB0000000 else if (clear) 0xF0FFFFFF else 0xA0FFFFFF
        setShadowLayer(5f * density, 0f, 0f, halo.toInt())
    }

    private fun pill() = GradientDrawable().apply {
        cornerRadius = 40f * density
        setColor(if (lightInk) 0x2EFFFFFF else if (clear) 0x4DFFFFFF else 0x73FFFFFF)
        setStroke(dp(1f), if (lightInk) 0x59FFFFFF else 0x8CFFFFFF.toInt())
    }

    private fun button(text: Int, icon: Int, onClick: () -> Unit) = label(14.5f, ink, bold = true).apply {
        setText(text)
        gravity = Gravity.CENTER
        setPadding(dp(18f), 0, dp(18f), 0)
        background = RippleDrawable(ColorStateList.valueOf(0x33808080), pill(), null)
        if (icon != 0) {
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            compoundDrawableTintList = ColorStateList.valueOf(ink)
            compoundDrawablePadding = dp(7f)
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
        /** Fraction of the way in at which the content starts to appear. */
        const val CONTENT_AT = 0.42f
        /** Content is gone before the shrinking edge reaches the picture. */
        const val CONTENT_OUT = 0.17f
        const val FIRST_FRAME_MS = 100L

        /** dp under the card that belong to the window: overshoot, bulge and halo. */
        const val ROOM_BELOW = 30f
        const val TEXT_ROOM = 5f
        const val REVEAL_MS = 500L
        const val SIZE_MS = 260L
        const val PULSE_MS = 600L
        const val EXPANDED_MS = 8_000L
        const val TYPING_MS = 60_000L
        const val DONE_MS = 1_400L
        const val MAX_LINES = 8
        const val SWIPE_DP = 28

        /** The card must have stood still this long before the phone's glass is laid; its text has appeared by then. */
        const val LENS_AFTER_MS = 90L

        /** Blur for the choices clear, medium and milky. */
        val BLUR_DP = floatArrayOf(4f, 14f, 26f)

        /** Clear glass: a thin veil behind the text, dark under light letters. */
        const val FOG = 0.26f
        const val SMOKE = 0xFF14151C.toInt()

        /** Tint of the resting glass for the choices clear, medium and milky. */
        val MILK = floatArrayOf(0.04f, 0.46f, 0.84f)

        /** Room and time the phone's own banner takes. */
        const val BANNER_DP = 116f
        const val BANNER_MS = 4_500L
        const val RISE_MS = 420L
    }
}
