package com.horigin.app.ui.common

import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** True when the app is drawn in its dark look. */
val LocalDarkUi = staticCompositionLocalOf { true }

/** Track of a switched-on switch and of a slider: deep enough for the white knob in both themes. */
internal val Fill = Color(0xFF0B8A84)

fun appColors(dark: Boolean): ColorScheme = if (dark) {
    val accent = Color(0xFF76EFE1)
    darkColorScheme(
        primary = accent,
        onPrimary = Color(0xFF00201E),
        primaryContainer = accent.copy(alpha = 0.18f),
        onPrimaryContainer = Color.White,
        secondary = Color(0xFFFFB08A),
        secondaryContainer = Color(0xFF123A3D),
        onSecondaryContainer = Color(0xFFD5F7F3),
        background = Color(0xFF03161B),
        surface = Color(0xFF03161B),
        onSurface = Color(0xFFF4F8F9),
        onSurfaceVariant = Color(0xFFD3E0E2),
        surfaceVariant = Color.White.copy(alpha = 0.14f),
        surfaceContainerHigh = Color(0xFF0C2126),
        surfaceContainerHighest = Color(0xFF17343A),
        outline = Color.White.copy(alpha = 0.34f),
        outlineVariant = Color.White.copy(alpha = 0.13f),
        error = Color(0xFFFF9A92),
    )
} else {
    val accent = Color(0xFF00595F)
    lightColorScheme(
        primary = accent,
        onPrimary = Color.White,
        primaryContainer = accent.copy(alpha = 0.12f),
        onPrimaryContainer = Color(0xFF00363A),
        secondary = Color(0xFF9A3B1E),
        secondaryContainer = Color(0xFFD3EFEE),
        onSecondaryContainer = Color(0xFF00363A),
        background = Color(0xFFD5EEEE),
        surface = Color(0xFFD5EEEE),
        onSurface = Color(0xFF0D1719),
        onSurfaceVariant = Color(0xFF2C3E42),
        surfaceVariant = Color(0xFF103036).copy(alpha = 0.12f),
        surfaceContainerHigh = Color(0xFFF3FBFA),
        surfaceContainerHighest = Color(0xFFDDEEED),
        outline = Color(0xFF103036).copy(alpha = 0.42f),
        outlineVariant = Color(0xFF103036).copy(alpha = 0.13f),
        error = Color(0xFFA81F1F),
    )
}

/** Tints of the glass on [AppBackdrop]. */
internal object Glass {
    private val night = Color(0xFF030F13)

    /** Behind text. */
    fun card(dark: Boolean) = GlassLook(if (dark) night.copy(alpha = CARD_NIGHT) else Color.White.copy(alpha = CARD_DAY))

    /** The clear drop of a button or of the current choice. */
    fun drop(dark: Boolean) = GlassLook(if (dark) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.60f), 38.dp, 0f)

    fun bar(dark: Boolean) = GlassLook(if (dark) night.copy(alpha = 0.42f) else Color.White.copy(alpha = 0.40f), 52.dp, 0.45f)

    /** Nothing but glass, for the stages of the previews. */
    val clear = GlassLook(Color.Transparent, 52.dp, 0f)

    const val CARD_NIGHT = 0.48f
    const val CARD_DAY = 0.44f
}

/** The liquid the glass lies on; painted once per window size, off the main thread. */
@Composable
fun AppBackdrop(content: @Composable BoxScope.() -> Unit) {
    val dark = LocalDarkUi.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    var art by remember { mutableStateOf<Backdrop?>(null) }
    LaunchedEffect(size, dark) {
        if (size.width == 0 || size.height == 0) return@LaunchedEffect
        art = Backdrop.ready(size.width, size.height, dark)
            ?: withContext(Dispatchers.Default) { Backdrop.of(size.width, size.height, dark) }
    }
    // Never the picture of the other theme under this theme's text.
    val shown = art?.takeIf { it.dark == dark }
    val paint = remember { Paint().apply { isFilterBitmap = true } }
    CompositionLocalProvider(LocalBackdrop provides shown) {
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { size = it }
                .background(MaterialTheme.colorScheme.background)
                .drawBehind {
                    if (shown == null) return@drawBehind
                    paint.shader = shown.sharp
                    drawContext.canvas.nativeCanvas.drawRect(0f, 0f, this.size.width, this.size.height, paint)
                },
            content = content,
        )
    }
}
