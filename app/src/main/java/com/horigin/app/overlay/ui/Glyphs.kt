package com.horigin.app.overlay.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path

enum class Glyph { PLAY, PAUSE, NEXT, PREVIOUS, BOLT, NOTE, LOCK, PHONE }

/** Tiny vector icons drawn on a Canvas, so the app needs no icon library. */
@Composable
fun GlyphIcon(glyph: Glyph, modifier: Modifier = Modifier, color: Color = Color.White) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        fun triangle(x0: Float, x1: Float) = Path().apply {
            moveTo(x0, h * 0.14f)
            lineTo(x1, h * 0.5f)
            lineTo(x0, h * 0.86f)
            close()
        }
        when (glyph) {
            Glyph.PLAY -> drawPath(triangle(w * 0.24f, w * 0.86f), color)
            Glyph.PAUSE -> {
                val bar = Size(w * 0.2f, h * 0.68f)
                val r = CornerRadius(w * 0.05f)
                drawRoundRect(color, Offset(w * 0.22f, h * 0.16f), bar, r)
                drawRoundRect(color, Offset(w * 0.58f, h * 0.16f), bar, r)
            }
            Glyph.NEXT -> {
                drawPath(triangle(w * 0.14f, w * 0.7f), color)
                drawRect(color, Offset(w * 0.74f, h * 0.16f), Size(w * 0.12f, h * 0.68f))
            }
            Glyph.PREVIOUS -> {
                drawPath(triangle(w * 0.86f, w * 0.3f), color)
                drawRect(color, Offset(w * 0.14f, h * 0.16f), Size(w * 0.12f, h * 0.68f))
            }
            Glyph.BOLT -> drawPath(
                Path().apply {
                    moveTo(w * 0.58f, h * 0.04f)
                    lineTo(w * 0.2f, h * 0.56f)
                    lineTo(w * 0.46f, h * 0.56f)
                    lineTo(w * 0.4f, h * 0.96f)
                    lineTo(w * 0.8f, h * 0.42f)
                    lineTo(w * 0.54f, h * 0.42f)
                    close()
                },
                color,
            )
            Glyph.NOTE -> {
                drawCircle(color, radius = w * 0.17f, center = Offset(w * 0.36f, h * 0.74f))
                drawRect(color, Offset(w * 0.46f, h * 0.14f), Size(w * 0.08f, h * 0.6f))
                drawRect(color, Offset(w * 0.46f, h * 0.14f), Size(w * 0.3f, h * 0.14f))
            }
            Glyph.PHONE -> drawArc(
                color = color,
                startAngle = 200f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(w * 0.1f, h * 0.3f),
                size = Size(w * 0.8f, h * 0.7f),
                style = androidx.compose.ui.graphics.drawscope.Stroke(
                    width = w * 0.2f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                ),
            )
            Glyph.LOCK -> {
                drawRoundRect(color, Offset(w * 0.2f, h * 0.44f), Size(w * 0.6f, h * 0.46f), CornerRadius(w * 0.08f))
                drawArc(
                    color = color,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(w * 0.3f, h * 0.12f),
                    size = Size(w * 0.4f, h * 0.6f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.09f),
                )
            }
        }
    }
}
