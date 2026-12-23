package com.horigin.app.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.Gravity
import android.widget.TextView

/**
 * Draws a crisp opposite-hue rounded contour directly on the TextView's Layout before painting
 * the fill, keeping white text readable over white apps and dark text readable over dark images
 * without ever calling setTextColor() (zero invalidation loop).
 */
@SuppressLint("AppCompatCustomView") // No AppCompat in this app.
internal class ContrastLabel(context: Context) : TextView(context) {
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
