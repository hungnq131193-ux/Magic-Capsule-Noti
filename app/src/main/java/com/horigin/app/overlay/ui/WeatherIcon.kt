package com.horigin.app.overlay.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import com.horigin.app.sources.LunarCalendar
import com.horigin.app.sources.WeatherSource
import kotlin.math.abs
import kotlin.math.cos

enum class WeatherKind { SUN, MOON, PARTLY_DAY, PARTLY_NIGHT, CLOUD, RAIN, THUNDER, SNOW, FOG, WIND }

/** Picks the icon for the current conditions: precipitation first, then strong wind, then sky. */
fun weatherKind(weather: WeatherSource.Weather): WeatherKind = when (weather.code) {
    95, 96, 99 -> WeatherKind.THUNDER
    51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> WeatherKind.RAIN
    71, 73, 75, 77, 85, 86 -> WeatherKind.SNOW
    45, 48 -> WeatherKind.FOG
    else -> when {
        weather.windKmh >= WeatherSource.WINDY_KMH -> WeatherKind.WIND
        weather.code == 3 -> WeatherKind.CLOUD
        weather.code == 2 -> if (weather.isDay) WeatherKind.PARTLY_DAY else WeatherKind.PARTLY_NIGHT
        else -> if (weather.isDay) WeatherKind.SUN else WeatherKind.MOON
    }
}

private val SunColor = Color(0xFFFFC83D)
private val MoonColor = Color(0xFFFFE9A8)
private val RainColor = Color(0xFF4DA8FF)
private val BoltColor = Color(0xFFFFD54A)

/**
 * Weather glyph drawn on a Canvas. [ink] is the colour for clouds, fog and wind lines, so the icon
 * stays visible on a black capsule (white ink) and on a transparent one in light mode (dark ink).
 */
@Composable
fun WeatherIcon(kind: WeatherKind, ink: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        when (kind) {
            WeatherKind.SUN -> sun(Offset(w * 0.5f, h * 0.5f), w * 0.22f, w * 0.44f)
            WeatherKind.MOON -> moon(Offset(w * 0.5f, h * 0.5f), w * 0.34f)
            WeatherKind.PARTLY_DAY -> {
                sun(Offset(w * 0.36f, h * 0.36f), w * 0.15f, w * 0.30f)
                cloud(ink, Offset(w * 0.56f, h * 0.62f), w * 0.34f)
            }
            WeatherKind.PARTLY_NIGHT -> {
                moon(Offset(w * 0.36f, h * 0.36f), w * 0.22f)
                cloud(ink, Offset(w * 0.56f, h * 0.62f), w * 0.34f)
            }
            WeatherKind.CLOUD -> cloud(ink, Offset(w * 0.5f, h * 0.52f), w * 0.40f)
            WeatherKind.RAIN -> {
                cloud(ink, Offset(w * 0.5f, h * 0.40f), w * 0.36f)
                for (i in 0..2) {
                    val x = w * (0.32f + i * 0.18f)
                    drawLine(
                        RainColor, Offset(x + w * 0.04f, h * 0.68f), Offset(x - w * 0.04f, h * 0.90f),
                        strokeWidth = w * 0.07f, cap = StrokeCap.Round,
                    )
                }
            }
            WeatherKind.THUNDER -> {
                cloud(ink, Offset(w * 0.5f, h * 0.38f), w * 0.36f)
                drawPath(
                    Path().apply {
                        moveTo(w * 0.56f, h * 0.56f)
                        lineTo(w * 0.36f, h * 0.78f)
                        lineTo(w * 0.50f, h * 0.78f)
                        lineTo(w * 0.42f, h * 0.98f)
                        lineTo(w * 0.68f, h * 0.70f)
                        lineTo(w * 0.54f, h * 0.70f)
                        close()
                    },
                    BoltColor,
                )
            }
            WeatherKind.SNOW -> {
                cloud(ink, Offset(w * 0.5f, h * 0.40f), w * 0.36f)
                for (i in 0..2) {
                    drawCircle(ink, w * 0.05f, Offset(w * (0.32f + i * 0.18f), h * (if (i == 1) 0.88f else 0.78f)))
                }
            }
            WeatherKind.FOG -> {
                for (i in 0..2) {
                    val y = h * (0.32f + i * 0.18f)
                    val inset = w * (if (i == 1) 0.14f else 0.24f)
                    drawLine(
                        ink.copy(alpha = 0.85f), Offset(inset, y), Offset(w - inset, y),
                        strokeWidth = w * 0.08f, cap = StrokeCap.Round,
                    )
                }
            }
            WeatherKind.WIND -> {
                val stroke = Stroke(w * 0.08f, cap = StrokeCap.Round)
                // Three streaks; the upper and lower ones curl back at the end.
                fun streak(y: Float, end: Float, curl: Float) {
                    val path = Path().apply {
                        moveTo(w * 0.12f, y)
                        lineTo(w * end, y)
                        if (curl != 0f) {
                            arcTo(
                                androidx.compose.ui.geometry.Rect(
                                    w * end - w * 0.10f,
                                    if (curl < 0f) y - w * 0.20f else y,
                                    w * end + w * 0.10f,
                                    if (curl < 0f) y else y + w * 0.20f,
                                ),
                                startAngleDegrees = if (curl < 0f) 90f else 270f,
                                sweepAngleDegrees = if (curl < 0f) -220f else 220f,
                                forceMoveTo = false,
                            )
                        }
                    }
                    drawPath(path, ink, style = stroke)
                }
                streak(h * 0.36f, 0.62f, -1f)
                streak(h * 0.54f, 0.86f, 0f)
                streak(h * 0.72f, 0.54f, 1f)
            }
        }
    }
}

private fun DrawScope.sun(center: Offset, radius: Float, reach: Float) {
    drawCircle(SunColor, radius, center)
    for (i in 0 until 8) {
        rotate(i * 45f, center) {
            drawLine(
                SunColor,
                Offset(center.x, center.y - radius * 1.35f),
                Offset(center.x, center.y - reach),
                strokeWidth = radius * 0.32f,
                cap = StrokeCap.Round,
            )
        }
    }
}

private fun DrawScope.moon(center: Offset, radius: Float) {
    val full = Path().apply { addOval(androidx.compose.ui.geometry.Rect(center, radius)) }
    val bite = Path().apply {
        addOval(androidx.compose.ui.geometry.Rect(Offset(center.x + radius * 0.45f, center.y - radius * 0.30f), radius * 0.85f))
    }
    drawPath(Path.combine(PathOperation.Difference, full, bite), MoonColor)
}

private fun DrawScope.cloud(color: Color, center: Offset, half: Float) {
    // A flat base with three bumps on top.
    drawRoundRect(
        color,
        topLeft = Offset(center.x - half, center.y),
        size = Size(half * 2f, half * 0.62f),
        cornerRadius = CornerRadius(half * 0.31f),
    )
    drawCircle(color, half * 0.42f, Offset(center.x - half * 0.48f, center.y + half * 0.05f))
    drawCircle(color, half * 0.56f, Offset(center.x + half * 0.05f, center.y - half * 0.16f))
    drawCircle(color, half * 0.38f, Offset(center.x + half * 0.56f, center.y + half * 0.10f))
}

/**
 * Moon as it looks on this lunar day: dark on day 1, full around the 15th, lit on the right while
 * waxing and on the left while waning (as seen from Vietnam). [ink] is used for the unlit part.
 */
@Composable
fun MoonPhase(date: LunarCalendar.LunarDate, ink: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val r = size.minDimension / 2f
        val c = Offset(size.width / 2f, size.height / 2f)
        drawCircle(ink.copy(alpha = 0.22f), r, c)
        val p = ((date.day - 1).toFloat() / date.monthLength).coerceIn(0f, 0.999f)
        val box = androidx.compose.ui.geometry.Rect(c, r)
        val waxing = p < 0.5f
        val half = Path().apply {
            arcTo(box, if (waxing) -90f else 90f, 180f, forceMoveTo = true)
            close()
        }
        val ex = r * abs(cos(2 * Math.PI * p)).toFloat()
        val ellipse = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c.x - ex, c.y - r, c.x + ex, c.y + r)) }
        val crescent = p < 0.25f || p >= 0.75f
        val lit = Path.combine(if (crescent) PathOperation.Difference else PathOperation.Union, half, ellipse)
        drawPath(lit, MoonColor)
    }
}
