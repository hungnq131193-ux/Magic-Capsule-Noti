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
import androidx.compose.ui.unit.dp

/** True when the app is drawn in its dark look. */
val LocalDarkUi = staticCompositionLocalOf { true }

val Accent = Color(0xFF4DA3FF)
private val AccentLight = Color(0xFF0A6CFF)

fun appColors(dark: Boolean): ColorScheme = if (dark) {
    darkColorScheme(
        primary = Accent,
        onPrimary = Color.White,
        primaryContainer = Accent.copy(alpha = 0.20f),
        onPrimaryContainer = Color.White,
        secondary = Color(0xFF8CC4FF),
        secondaryContainer = Color(0xFF18314D),
        onSecondaryContainer = Color(0xFFD6EAFF),
        background = Color(0xFF090B0F),
        surface = Color(0xFF090B0F),
        onSurface = Color(0xFFF3F5F9),
        onSurfaceVariant = Color(0xFF9BA4B5),
        surfaceVariant = Color.White.copy(alpha = 0.07f),
        surfaceContainerHigh = Color(0xFF171A21),
        surfaceContainerHighest = Color(0xFF222630),
        outline = Color.White.copy(alpha = 0.20f),
        outlineVariant = Color.White.copy(alpha = 0.07f),
        error = Color(0xFFFF6B6B),
    )
} else {
    lightColorScheme(
        primary = AccentLight,
        onPrimary = Color.White,
        primaryContainer = AccentLight.copy(alpha = 0.12f),
        onPrimaryContainer = Color(0xFF00265E),
        secondary = Color(0xFF3B7DD8),
        secondaryContainer = Color(0xFFDCEAFF),
        onSecondaryContainer = Color(0xFF00397F),
        background = Color(0xFFF2F4F8),
        surface = Color(0xFFF2F4F8),
        onSurface = Color(0xFF131722),
        onSurfaceVariant = Color(0xFF5A6275),
        surfaceVariant = Color.Black.copy(alpha = 0.05f),
        surfaceContainerHigh = Color(0xFFFFFFFF),
        surfaceContainerHighest = Color(0xFFE7EAF0),
        outline = Color.Black.copy(alpha = 0.16f),
        outlineVariant = Color.Black.copy(alpha = 0.06f),
        error = Color(0xFFD93A3A),
    )
}

/** Subtle ambient top aura pointing toward the status-bar capsule. */
@Composable
fun AppBackdrop(content: @Composable BoxScope.() -> Unit) {
    val glow = MaterialTheme.colorScheme.primary.copy(alpha = if (LocalDarkUi.current) 0.18f else 0.10f)
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .drawBehind {
                drawRect(
                    Brush.radialGradient(
                        listOf(glow, Color.Transparent),
                        Offset(size.width / 2f, 0f),
                        size.width * 0.88f,
                    ),
                )
            },
        content = content,
    )
}

/** Rounded surface card with a crisp 0.8dp hairline rim. */
@Composable
fun Modifier.panel(shape: Shape = RoundedCornerShape(24.dp), tint: Color? = null): Modifier {
    val dark = LocalDarkUi.current
    val fill = if (dark) Color(0xFF13161D) else Color.White
    val rim = if (dark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.05f)
    return this
        .background(fill, shape)
        .then(if (tint != null) Modifier.background(tint, shape) else Modifier)
        .border(0.8.dp, rim, shape)
}
