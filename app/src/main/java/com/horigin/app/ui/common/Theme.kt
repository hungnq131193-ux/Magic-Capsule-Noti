package com.horigin.app.ui.common

import androidx.compose.foundation.background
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
        primaryContainer = Accent.copy(alpha = 0.22f),
        onPrimaryContainer = Color.White,
        secondary = Color(0xFF8CC4FF),
        secondaryContainer = Color(0xFF17324F),
        onSecondaryContainer = Color(0xFFD6EAFF),
        background = Color(0xFF000000),
        surface = Color(0xFF000000),
        onSurface = Color(0xFFF2F4F8),
        onSurfaceVariant = Color(0xFFA9B0BE),
        surfaceVariant = Color.White.copy(alpha = 0.08f),
        surfaceContainerHigh = Color(0xFF1A1C20),
        surfaceContainerHighest = Color(0xFF26292F),
        outline = Color.White.copy(alpha = 0.22f),
        outlineVariant = Color.White.copy(alpha = 0.08f),
        error = Color(0xFFFF6B6B),
    )
} else {
    lightColorScheme(
        primary = AccentLight,
        onPrimary = Color.White,
        primaryContainer = AccentLight.copy(alpha = 0.14f),
        onPrimaryContainer = Color(0xFF00265E),
        secondary = Color(0xFF3B7DD8),
        secondaryContainer = Color(0xFFDCEAFF),
        onSecondaryContainer = Color(0xFF00397F),
        background = Color(0xFFF1F3F5),
        surface = Color(0xFFF1F3F5),
        onSurface = Color(0xFF151821),
        onSurfaceVariant = Color(0xFF5D6475),
        surfaceVariant = Color.Black.copy(alpha = 0.05f),
        surfaceContainerHigh = Color(0xFFFFFFFF),
        surfaceContainerHighest = Color(0xFFE8EBEF),
        outline = Color.Black.copy(alpha = 0.18f),
        outlineVariant = Color.Black.copy(alpha = 0.07f),
        error = Color(0xFFD93A3A),
    )
}

/** Plain page, black or light grey, with one faint glow at the top where the capsule lives. */
@Composable
fun AppBackdrop(content: @Composable BoxScope.() -> Unit) {
    val glow = MaterialTheme.colorScheme.primary.copy(alpha = if (LocalDarkUi.current) 0.20f else 0.12f)
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .drawBehind {
                drawRect(Brush.radialGradient(listOf(glow, Color.Transparent), Offset(size.width / 2f, 0f), size.width * 0.9f))
            },
        content = content,
    )
}

/** Solid rounded panel. */
@Composable
fun Modifier.panel(shape: Shape = RoundedCornerShape(26.dp), tint: Color? = null): Modifier = this
    .background(if (LocalDarkUi.current) Color(0xFF15171B) else Color.White, shape)
    .then(if (tint != null) Modifier.background(tint, shape) else Modifier)
