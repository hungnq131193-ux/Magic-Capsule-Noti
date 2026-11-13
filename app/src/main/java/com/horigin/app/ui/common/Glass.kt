package com.horigin.app.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** True when the app is drawn in its dark look. */
val LocalDarkUi = staticCompositionLocalOf { true }

val Accent = Color(0xFF6E8BFF)
private val AccentLight = Color(0xFF3D5BDB)

fun appColors(dark: Boolean): ColorScheme = if (dark) {
    darkColorScheme(
        primary = Accent,
        onPrimary = Color.White,
        primaryContainer = Accent.copy(alpha = 0.22f),
        onPrimaryContainer = Color.White,
        secondary = Color(0xFF9FB0FF),
        background = Color(0xFF0A0C11),
        surface = Color(0xFF0A0C11),
        onSurface = Color(0xFFF2F4F8),
        onSurfaceVariant = Color(0xFFA9B0BE),
        surfaceVariant = Color.White.copy(alpha = 0.08f),
        surfaceContainerHigh = Color(0xFF1B1E26),
        surfaceContainerHighest = Color(0xFF252935),
        outline = Color.White.copy(alpha = 0.22f),
        outlineVariant = Color.White.copy(alpha = 0.08f),
        error = Color(0xFFFF6B6B),
    )
} else {
    lightColorScheme(
        primary = AccentLight,
        onPrimary = Color.White,
        primaryContainer = AccentLight.copy(alpha = 0.14f),
        onPrimaryContainer = Color(0xFF101B4A),
        secondary = Color(0xFF5468C9),
        background = Color(0xFFEEF1F8),
        surface = Color(0xFFEEF1F8),
        onSurface = Color(0xFF151821),
        onSurfaceVariant = Color(0xFF5D6475),
        surfaceVariant = Color.Black.copy(alpha = 0.05f),
        surfaceContainerHigh = Color(0xFFF7F8FC),
        surfaceContainerHighest = Color(0xFFE6E9F2),
        outline = Color.Black.copy(alpha = 0.18f),
        outlineVariant = Color.Black.copy(alpha = 0.07f),
        error = Color(0xFFD93A3A),
    )
}

/**
 * Soft coloured light behind everything; the translucent glass cards on top of it read as frosted
 * glass because what shows through them is already blurred colour.
 */
@Composable
fun AppBackdrop(content: @Composable BoxScope.() -> Unit) {
    val dark = LocalDarkUi.current
    val base = MaterialTheme.colorScheme.background
    val k = if (dark) 1f else 0.55f
    Box(
        Modifier
            .fillMaxSize()
            .background(base)
            .drawBehind {
                fun blob(c: Color, x: Float, y: Float, r: Float, a: Float) {
                    val center = Offset(size.width * x, size.height * y)
                    val radius = size.minDimension * r
                    drawCircle(
                        Brush.radialGradient(listOf(c.copy(alpha = a * k), Color.Transparent), center, radius),
                        radius,
                        center,
                    )
                }
                blob(Color(0xFF4C6BFF), 0.10f, 0.08f, 0.95f, 0.38f)
                blob(Color(0xFFB14CFF), 0.95f, 0.30f, 0.85f, 0.26f)
                blob(Color(0xFF19C2B0), 0.20f, 0.78f, 0.90f, 0.22f)
                blob(Color(0xFFFF7A59), 0.92f, 0.95f, 0.70f, 0.16f)
            },
        content = content,
    )
}

/** Frosted glass panel: milky translucent fill, a light top edge and a thin bright rim. */
@Composable
fun Modifier.glass(shape: Shape = RoundedCornerShape(24.dp), tint: Color? = null, strong: Boolean = false): Modifier {
    val dark = LocalDarkUi.current
    val fill = when {
        dark && strong -> Color(0xFF1A1D26).copy(alpha = 0.82f)
        dark -> Color.White.copy(alpha = 0.075f)
        strong -> Color.White.copy(alpha = 0.86f)
        else -> Color.White.copy(alpha = 0.62f)
    }
    val sheen = Brush.verticalGradient(
        listOf(Color.White.copy(alpha = if (dark) 0.07f else 0.35f), Color.Transparent),
    )
    val rim = Brush.linearGradient(
        listOf(
            Color.White.copy(alpha = if (dark) 0.28f else 0.95f),
            Color.White.copy(alpha = if (dark) 0.05f else 0.40f),
            Color.White.copy(alpha = if (dark) 0.16f else 0.80f),
        ),
    )
    return this
        .background(fill, shape)
        .then(if (tint != null) Modifier.background(tint, shape) else Modifier)
        .background(sheen, shape)
        .border(1.dp, rim, shape)
}

fun cardShape(radius: Dp = 24.dp) = RoundedCornerShape(radius)
