package com.horigin.app.capsule

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import com.horigin.app.capsule.CapsuleMirror.ICON_PX

/** Draws the small round pictures shown inside the capsule. */
object CapsuleArt {
    private const val SAMPLE_PX = 24

    fun accent(logo: Bitmap, fallback: Int): Int {
        val small = CapsuleMirror.scaleBitmapSafe(logo, SAMPLE_PX) ?: return fallback
        val px = IntArray(SAMPLE_PX * SAMPLE_PX)
        small.getPixels(px, 0, SAMPLE_PX, 0, 0, SAMPLE_PX, SAMPLE_PX)
        return CapsuleLook.accentFrom(px, fallback)
    }

    /** Sender picture cut to a circle with the app logo in the corner. */
    fun avatarWithBadge(avatar: Bitmap, logo: Bitmap): Bitmap {
        val size = ICON_PX.toFloat()
        val out = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        drawRound(canvas, avatar, RectF(0f, 0f, size, size))
        val badge = size * 0.44f
        val rect = RectF(size - badge, size - badge, size, size)
        val clear = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
        canvas.drawCircle(rect.centerX(), rect.centerY(), badge / 2f + size * 0.035f, clear)
        drawRound(canvas, logo, rect)
        return out
    }

    /** App logo inside a ring that fills up with the progress; [fraction] < 0 means unknown. */
    fun progressRing(logo: Bitmap, fraction: Float, accent: Int): Bitmap {
        val size = ICON_PX.toFloat()
        val stroke = size * 0.11f
        val out = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val oval = RectF(stroke / 2, stroke / 2, size - stroke / 2, size - stroke / 2)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
            color = (accent and 0x00FFFFFF) or (0x47 shl 24)
        }
        canvas.drawOval(oval, paint)
        paint.color = accent
        val sweep = if (fraction < 0f) 100f else 360f * fraction.coerceIn(0f, 1f)
        if (sweep > 0f) canvas.drawArc(oval, -90f, sweep, false, paint)
        val inset = size * 0.23f
        drawRound(canvas, logo, RectF(inset, inset, size - inset, size - inset))
        return out
    }

    /** Always cut to a circle, so square and adaptive logos look the same. */
    private fun drawRound(canvas: Canvas, src: Bitmap, dst: RectF) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val matrix = Matrix().apply {
            setRectToRect(RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()), dst, Matrix.ScaleToFit.FILL)
        }
        paint.shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(matrix) }
        canvas.drawOval(dst, paint)
    }
}
