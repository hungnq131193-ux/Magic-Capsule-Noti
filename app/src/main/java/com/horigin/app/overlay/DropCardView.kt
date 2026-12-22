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
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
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
import androidx.core.widget.doAfterTextChanged
import com.horigin.app.R
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** What one drop card shows. */
class DropModel(
    val app: String,
    val title: String,
    val text: String,
    val picture: Bitmap,
    /** App logo on the corner of [picture]; null when the picture is the logo itself. */
    val badge: Bitmap?,
    val reply: Notification.Action?,
    val markRead: Notification.Action?,
    val holdMs: Long,
    val onOpen: () -> Unit,
    val onReplied: (String) -> Unit,
    /** The card has started to leave, whatever the reason. */
    val onGone: () -> Unit,
)

/**
 * Glass card that drips out of the camera. The window is always as large as the card at rest; only the
 * drawn shape moves, so the window is not resized on every frame.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class DropCardView(
    context: Context,
    private val hole: CameraHole,
    private val cardTop: Int,
    cardWidth: Int,
    private val dark: Boolean,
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
    private val ink = if (dark) Color.WHITE else 0xFF1B1D25.toInt()
    private val inkSoft = if (dark) 0xFFCDD1DC.toInt() else 0xFF464A58.toInt()
    private val corner = 30f * density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var model: DropModel? = null
    private var time = 0f
    private var landed = false
    private var leaving = false
    private var pulse = 0f
    private var dragY = 0f

    /** Distance the bottom edge still has to travel after the text was opened or closed. */
    private var bottomShift = 0f
    private var expanded = false
    var typing = false
        private set

    private var mainAnim: ValueAnimator? = null
    private var sizeAnim: ValueAnimator? = null
    private var pulseAnim: ValueAnimator? = null
    private var revealAnim: ValueAnimator? = null

    private val shape = Path()
    private val thread = Path()
    private val shaderMatrix = Matrix()
    private val fillShader = LinearGradient(
        0f, 0f, 0f, 1f,
        if (dark) 0xFF343848.toInt() else 0xFFF1EFFA.toInt(),
        if (dark) 0xFF1B1D26.toInt() else 0xFFFFF4EC.toInt(),
        Shader.TileMode.CLAMP,
    )
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = fillShader }
    private val milkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (dark) 0xFFB8C4E0.toInt() else Color.WHITE }
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
        strokeJoin = Paint.Join.ROUND
    }
    private val glowRadius = 120f * density
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            hole.cx, hole.cy, glowRadius,
            intArrayOf(0xE6FFFFFF.toInt(), 0x66FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP,
        )
    }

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
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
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
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(10f)
                        marginEnd = dp(8f)
                        topMargin = dp(2f)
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
        clipChildren = false
        clipToPadding = false
        addView(
            content,
            LayoutParams(cardWidth, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = cardTop
                bottomMargin = dp(20f)
            },
        )
        content.addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, oldBottom ->
            if (landed && !leaving && oldBottom > 0 && bottom != oldBottom) glideFrom((oldBottom - bottom).toFloat())
        }
    }

    // ---- content ----

    /** First call drips the card in; later calls swap the message inside the open card. */
    fun show(next: DropModel) {
        val first = model == null
        model = next
        if (!first) holdHeight()
        expanded = false
        chevron.rotation = 0f
        bind(next)
        if (first) {
            var started = false
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                if (!started) {
                    started = true
                    post(::enter)
                }
            }
        } else if (landed) {
            reveal()
            glowOnce()
            host.keepFor(next.holdMs)
        }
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
        if (leaving) return
        mainAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ENTER_MS
            interpolator = LinearInterpolator()
            addUpdateListener {
                time = it.animatedValue as Float
                content.alpha = DropGeometry.seg(time, 0.80f, 1f)
                if (time >= 0.80f && !landed) land()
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
        listOf(mainAnim, sizeAnim, revealAnim, pulseAnim).forEach { it?.cancel() }
        pulse = 0f
        mainAnim = ValueAnimator.ofFloat(time, 0f).apply {
            duration = (LEAVE_MS * time).toLong().coerceAtLeast(80L)
            interpolator = LinearInterpolator()
            addUpdateListener {
                time = it.animatedValue as Float
                content.alpha = min(content.alpha, DropGeometry.seg(time, 0.72f, 1f))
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
        listOf(mainAnim, sizeAnim, revealAnim, pulseAnim).forEach {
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
                title.wipe(DropGeometry.seg(p, 0f, 0.55f), ink)
                time0.alpha = DropGeometry.seg(p, 0.4f, 0.6f)
                body.wipe(DropGeometry.seg(p, 0.35f, 1f), inkSoft)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    title.wipe(1f, ink)
                    body.wipe(1f, inkSoft)
                    time0.alpha = 1f
                }
            })
            start()
        }
    }

    private fun TextView.wipe(p: Float, color: Int) {
        if (p >= 1f) {
            paint.shader = null
        } else {
            val soft = 56f * density
            val x = p * (width + soft)
            paint.shader = LinearGradient(x - soft, 0f, x, 0f, color, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
        }
        invalidate()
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
        content.left.toFloat(), content.top.toFloat(), content.right.toFloat(), content.bottom.toFloat(), corner,
    )

    // ---- drawing ----

    override fun onDraw(canvas: Canvas) {
        if (content.width == 0) return
        val rest = box()
        val f = DropGeometry.frame(time, rest.copy(bottom = rest.bottom + bottomShift), hole, density, entering = !leaving)
        if (f.glow > 0f) {
            glowPaint.alpha = (255 * f.glow).toInt()
            canvas.drawCircle(hole.cx, hole.cy, glowRadius, glowPaint)
        }
        // Before the drop leaves the camera there is only light.
        if (time < 0.14f) return
        canvas.save()
        canvas.translate(0f, dragY)
        buildShape(f)

        shaderMatrix.setScale(1f, (f.bottom - f.top).coerceAtLeast(1f))
        shaderMatrix.postTranslate(0f, f.top)
        fillShader.setLocalMatrix(shaderMatrix)
        // Clear while it is liquid, frosted enough to read on once it is a card.
        fillPaint.alpha = (255 * DropGeometry.lerp(LIQUID_ALPHA, CARD_ALPHA, 1f - f.milk)).toInt()
        canvas.drawPath(shape, fillPaint)

        val light = maxOf(if (dark) 0.45f else 0.7f, f.milk, pulse)
        val milk = maxOf(f.milk, pulse) * if (dark) 0.18f else 0.42f
        if (milk > 0f) {
            milkPaint.alpha = (255 * milk).toInt()
            canvas.drawPath(shape, milkPaint)
        }
        // Light gathers inside the rim: the wide strokes are cut at the outline, so only their inner half shows.
        canvas.save()
        canvas.clipPath(shape)
        for (i in RIM_STEPS downTo 1) drawEdge(canvas, 2.4f * i, 0.09f * light)
        canvas.restore()
        drawEdge(canvas, 1.2f, light)
        canvas.restore()
    }

    private fun drawEdge(canvas: Canvas, widthDp: Float, alpha: Float) {
        edgePaint.strokeWidth = widthDp * density
        edgePaint.alpha = (255 * alpha).toInt()
        canvas.drawPath(shape, edgePaint)
    }

    private fun buildShape(f: DropFrame) {
        val c = f.corner
        val cx = (f.left + f.right) / 2f
        shape.rewind()
        shape.moveTo(f.left + c, f.top)
        shape.lineTo(f.right - c, f.top)
        shape.arcTo(f.right - 2 * c, f.top, f.right, f.top + 2 * c, -90f, 90f, false)
        shape.lineTo(f.right, f.bottom - c)
        shape.arcTo(f.right - 2 * c, f.bottom - 2 * c, f.right, f.bottom, 0f, 90f, false)
        shape.quadTo(cx, f.bottom + 2 * f.sag, f.left + c, f.bottom)
        shape.arcTo(f.left, f.bottom - 2 * c, f.left + 2 * c, f.bottom, 90f, 90f, false)
        shape.lineTo(f.left, f.top + c)
        shape.arcTo(f.left, f.top, f.left + 2 * c, f.top + 2 * c, 180f, 90f, false)
        shape.close()

        if (f.neck <= 0.3f || f.top <= hole.cy) return
        val top = hole.cy
        val bottom = f.top + min(4f * density, (f.bottom - f.top) / 2f)
        val mid = (top + bottom) / 2f
        val wideTop = hole.radius * 0.7f
        val wideBottom = min(f.neck * 3f, (f.right - f.left) / 2f)
        thread.rewind()
        thread.moveTo(hole.cx - wideTop, top)
        thread.quadTo(hole.cx - f.neck, top + (mid - top) * 0.5f, hole.cx - f.neck, mid)
        thread.quadTo(hole.cx - f.neck, mid + (bottom - mid) * 0.7f, hole.cx - wideBottom, bottom)
        thread.lineTo(hole.cx + wideBottom, bottom)
        thread.quadTo(hole.cx + f.neck, mid + (bottom - mid) * 0.7f, hole.cx + f.neck, mid)
        thread.quadTo(hole.cx + f.neck, top + (mid - top) * 0.5f, hole.cx + wideTop, top)
        thread.close()
        shape.op(thread, Path.Op.UNION)
    }

    // ---- touch: swipe up to send the card away ----

    private var downX = 0f
    private var downY = 0f
    private var dragging = false

    /** A touch outside the card ends writing; the app below gets the touch as well. */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val outside = ev.actionMasked == MotionEvent.ACTION_OUTSIDE ||
            (ev.actionMasked == MotionEvent.ACTION_DOWN && (ev.y < content.top || ev.y > content.bottom))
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
                val away = ev.actionMasked == MotionEvent.ACTION_UP && ev.rawY - downY < -SWIPE_DP * density
                setDrag(0f)
                if (away) host.leave()
            }
        }
        return true
    }

    private fun setDrag(v: Float) {
        dragY = v
        content.translationY = v
        invalidate()
    }

    private var orientation = resources.configuration.orientation

    /** Everything is measured for one orientation, so a rotation ends the card. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.orientation != orientation) {
            orientation = newConfig.orientation
            host.leave()
        }
    }

    /** Android 12 and older; newer versions use the back callback registered by the host. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (typing && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) endTyping()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    // ---- small builders ----

    private fun dp(v: Float): Int = (v * density).roundToInt()

    private fun label(sp: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        textSize = sp
        setTextColor(color)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private fun pill() = GradientDrawable().apply {
        cornerRadius = 40f * density
        setColor(if (dark) 0x33FFFFFF else 0x99FFFFFF.toInt())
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
        const val ENTER_MS = 720L
        const val LEAVE_MS = 520L
        const val REVEAL_MS = 1_000L
        const val SIZE_MS = 260L
        const val PULSE_MS = 600L
        const val EXPANDED_MS = 8_000L
        const val TYPING_MS = 60_000L
        const val DONE_MS = 1_400L
        const val MAX_LINES = 8
        const val SWIPE_DP = 28
        const val RIM_STEPS = 10
        const val LIQUID_ALPHA = 0.35f
        const val CARD_ALPHA = 0.90f
    }
}
