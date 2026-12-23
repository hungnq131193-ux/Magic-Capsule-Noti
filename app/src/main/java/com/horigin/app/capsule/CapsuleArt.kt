package com.horigin.app.capsule

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.horigin.app.capsule.AppIdentity.ICON_PX

/** Draws high-DPI (192x192) sharp icons, countdown halos, context stamps and badges inside the capsule. */
object CapsuleArt {
    private const val SAMPLE_PX = 24
    private const val TRACKER_PX = 64

    fun accent(logo: Bitmap, fallback: Int): Int {
        val small = AppIdentity.scaleBitmapSafe(logo, SAMPLE_PX) ?: return fallback
        val px = IntArray(SAMPLE_PX * SAMPLE_PX)
        small.getPixels(px, 0, SAMPLE_PX, 0, 0, SAMPLE_PX, SAMPLE_PX)
        return CapsuleLook.accentFrom(px, fallback)
    }

    /** Sender / album picture cut to a full-bleed circle with a crisp app logo badge in the corner. */
    fun avatarWithBadge(avatar: Bitmap, logo: Bitmap): Bitmap {
        val size = ICON_PX.toFloat()
        val out = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        drawRound(canvas, avatar, RectF(0f, 0f, size, size))
        drawCornerLogoBadge(canvas, logo, size, badgeFraction = 0.48f)
        return out
    }

    /** Enlarged app logo (70% area) inside a crisp progress ring; [fraction] < 0 means indeterminate. */
    fun progressRing(logo: Bitmap, fraction: Float, accent: Int): Bitmap {
        val size = ICON_PX.toFloat()
        val stroke = size * 0.095f
        val out = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        drawHaloArc(canvas, size, stroke, accent, fraction)
        val inset = size * 0.15f
        drawRound(canvas, logo, RectF(inset, inset, size - inset, size - inset))
        return out
    }

    /**
     * A3 + A2: Enlarged app logo wrapped in a brand-colored (or burst-heated) countdown halo that
     * winds down as remaining display time decreases, with optional arrival shimmer and `×N` badge.
     */
    fun countdownHaloIcon(
        logo: Bitmap,
        accent: Int,
        fraction: Float,
        shimmerPhase: Float = -1f,
        combo: Int = 1,
    ): Bitmap {
        val size = ICON_PX.toFloat()
        val stroke = size * 0.084f
        val ringColor = when {
            combo >= 5 -> 0xFFFF5252.toInt()
            combo >= 2 -> 0xFFFF9F43.toInt()
            else -> accent
        }
        val out = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        drawHaloArc(canvas, size, stroke, ringColor, fraction.coerceIn(0.08f, 1f))

        val inset = size * 0.135f
        val dst = RectF(inset, inset, size - inset, size - inset)
        drawRound(canvas, logo, dst)

        if (shimmerPhase in 0f..1f) {
            val save = canvas.save()
            val clipPath = Path().apply { addOval(dst, Path.Direction.CW) }
            canvas.clipPath(clipPath)
            val center = -size * 0.35f + shimmerPhase * (size * 1.7f)
            val band = size * 0.32f
            val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    center - band,
                    center - band,
                    center + band,
                    center + band,
                    intArrayOf(0x00FFFFFF, 0x48FFFFFF, 0x00FFFFFF),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(dst, sheenPaint)
            canvas.restoreToCount(save)
        }

        if (combo >= 2) {
            drawComboPill(canvas, size, combo, ringColor)
        }
        return out
    }

    /**
     * A2 Money In/Out Smart Stamp: emerald `↗` (inflow) or coral `↘` (outflow) vector emblem with
     * countdown halo and a corner badge of the bank/wallet app logo.
     */
    fun moneyStamp(logo: Bitmap, inflow: Boolean, fraction: Float): Bitmap {
        val size = ICON_PX.toFloat()
        val stroke = size * 0.084f
        val ringColor = if (inflow) 0xFF2EE89E.toInt() else 0xFFFF5E6C.toInt()
        val bgTop = if (inflow) 0xFF104F3B.toInt() else 0xFF521622.toInt()
        val bgBot = if (inflow) 0xFF07281E.toInt() else 0xFF2A0A11.toInt()

        val out = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        drawHaloArc(canvas, size, stroke, ringColor, fraction.coerceIn(0.08f, 1f))

        val inset = size * 0.135f
        val disc = RectF(inset, inset, size - inset, size - inset)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, inset, 0f, size - inset, bgTop, bgBot, Shader.TileMode.CLAMP)
        }
        canvas.drawOval(disc, bgPaint)

        val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = size * 0.092f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = if (inflow) 0xFF5EFFC3.toInt() else 0xFFFF7A85.toInt()
        }
        val x0 = size * 0.34f
        val x1 = size * 0.65f
        val yTop = size * 0.34f
        val yBot = size * 0.65f
        val arm = size * 0.19f
        if (inflow) {
            canvas.drawLine(x0, yBot, x1, yTop, arrowPaint)
            canvas.drawLine(x1 - arm, yTop, x1, yTop, arrowPaint)
            canvas.drawLine(x1, yTop + arm, x1, yTop, arrowPaint)
        } else {
            canvas.drawLine(x0, yTop, x1, yBot, arrowPaint)
            canvas.drawLine(x1 - arm, yBot, x1, yBot, arrowPaint)
            canvas.drawLine(x1, yBot - arm, x1, yBot, arrowPaint)
        }

        drawCornerLogoBadge(canvas, logo, size, badgeFraction = 0.42f)
        return out
    }

    /** A4 Voice Message Icon: breathing dual-ring acoustic aura pulsed in sync with waveform ticks. */
    fun voiceWaveIcon(logo: Bitmap, accent: Int, step: Int, fraction: Float): Bitmap {
        val size = ICON_PX.toFloat()
        val pulse = if (step % 2 == 0) 0.096f else 0.072f
        val out = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        drawHaloArc(canvas, size, size * pulse, accent, fraction.coerceIn(0.12f, 1f))
        val innerRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = size * 0.032f
            color = (accent and 0x00FFFFFF) or ((if (step % 2 == 0) 0xAA else 0x55) shl 24)
        }
        val rPad = size * 0.125f
        canvas.drawOval(RectF(rPad, rPad, size - rPad, size - rPad), innerRing)
        val inset = size * 0.17f
        drawRound(canvas, logo, RectF(inset, inset, size - inset, size - inset))
        return out
    }

    /** Crisp 64x64 forward capsule tracker marker for Android 16/17 Notification.ProgressStyle. */
    fun progressTrackerBitmap(accent: Int): Bitmap {
        val s = TRACKER_PX.toFloat()
        val out = Bitmap.createBitmap(TRACKER_PX, TRACKER_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
        canvas.drawCircle(s * 0.5f, s * 0.5f, s * 0.44f, fill)
        val chevron = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = s * 0.11f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = 0xFFFFFFFF.toInt()
        }
        val path = Path().apply {
            moveTo(s * 0.40f, s * 0.30f)
            lineTo(s * 0.62f, s * 0.50f)
            lineTo(s * 0.40f, s * 0.70f)
        }
        canvas.drawPath(path, chevron)
        return out
    }

    private fun drawHaloArc(canvas: Canvas, size: Float, stroke: Float, color: Int, fraction: Float) {
        val oval = RectF(stroke / 2f, stroke / 2f, size - stroke / 2f, size - stroke / 2f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
            this.color = (color and 0x00FFFFFF) or (0x3D shl 24)
        }
        canvas.drawOval(oval, paint)
        paint.color = color
        val sweep = if (fraction < 0f) 105f else 360f * fraction.coerceIn(0f, 1f)
        if (sweep > 0f) canvas.drawArc(oval, -90f, sweep, false, paint)
    }

    private fun drawCornerLogoBadge(canvas: Canvas, logo: Bitmap, size: Float, badgeFraction: Float) {
        val badge = size * badgeFraction
        val rect = RectF(size - badge, size - badge, size, size)
        val clear = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
        canvas.drawCircle(rect.centerX(), rect.centerY(), badge / 2f + size * 0.036f, clear)
        drawRound(canvas, logo, rect)
    }

    private fun drawComboPill(canvas: Canvas, size: Float, combo: Int, pillColor: Int) {
        val label = "×${combo.coerceAtMost(9)}"
        val w = size * 0.54f
        val h = size * 0.36f
        val rect = RectF(size - w, size - h, size, size)
        val border = size * 0.035f
        val clear = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
        canvas.drawRoundRect(
            RectF(rect.left - border, rect.top - border, rect.right + border, rect.bottom + border),
            h * 0.55f,
            h * 0.55f,
            clear,
        )
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pillColor }
        canvas.drawRoundRect(rect, h * 0.5f, h * 0.5f, bg)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF0A0C10.toInt()
            textAlign = Paint.Align.CENTER
            textSize = h * 0.72f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            isFakeBoldText = true
        }
        val fm = textPaint.fontMetrics
        val baseline = rect.centerY() - (fm.ascent + fm.descent) * 0.5f
        canvas.drawText(label, rect.centerX(), baseline, textPaint)
    }

    /** Center-cropped circular shader so rectangular covers and adaptive logos stay razor-sharp. */
    private fun drawRound(canvas: Canvas, src: Bitmap, dst: RectF) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val sw = src.width.toFloat().coerceAtLeast(1f)
        val sh = src.height.toFloat().coerceAtLeast(1f)
        val scale = maxOf(dst.width() / sw, dst.height() / sh)
        val dx = dst.left + (dst.width() - sw * scale) * 0.5f
        val dy = dst.top + (dst.height() - sh * scale) * 0.5f
        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate(dx, dy)
        }
        paint.shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(matrix) }
        canvas.drawOval(dst, paint)
    }

    /** Left picture of the capsule: progress ring, turn arrow, sender with app badge, or just the logo. */
    fun forStyle(
        style: CapsuleLook.Style,
        logo: Bitmap,
        picture: Bitmap?,
        accent: Int,
        progress: Int,
        max: Int,
        indeterminate: Boolean,
    ): Bitmap = when (style) {
        CapsuleLook.Style.PROGRESS ->
            progressRing(logo, if (indeterminate || max <= 0) -1f else progress.toFloat() / max, accent)
        CapsuleLook.Style.NAVIGATION -> picture ?: logo
        CapsuleLook.Style.MESSAGE, CapsuleLook.Style.CALL ->
            if (picture != null) avatarWithBadge(picture, logo) else logo
        else -> logo
    }

    fun emoji(emoji: String): Bitmap =
        Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888).also { bmp ->
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = ICON_PX * 0.78f
                textAlign = Paint.Align.CENTER
            }
            val fm = paint.fontMetrics
            Canvas(bmp).drawText(emoji, ICON_PX / 2f, ICON_PX / 2f - (fm.ascent + fm.descent) / 2f, paint)
        }
}
