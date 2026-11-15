package com.horigin.app.overlay.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.horigin.app.core.IslandContent
import kotlin.math.max
import kotlin.random.Random

/**
 * Fine grain that makes drawn glass look frosted rather than flat. Made once (96×96, tiled).
 * A fixed seed keeps the pattern still, so it never shimmers between frames.
 */
private val Grain: ImageBitmap by lazy {
    val n = 96
    val rnd = Random(7)
    val px = IntArray(n * n) {
        val v = rnd.nextInt(256)
        (rnd.nextInt(40, 140) shl 24) or (v shl 16) or (v shl 8) or v
    }
    Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/**
 * Frosted glass for opened panels and the call card. Overlay windows cannot blur what is behind
 * a rounded shape, so the glass is drawn in layers:
 * - a deep smoky body, lighter at the top;
 * - a soft wash of [ambient] (the colour of the caller picture, album art or app icon) from the
 *   top-left, like a colourful screen seen through the glass;
 * - a milky sheen in the top third and a frosted grain;
 * - a hairline rim, bright along the top edge and fading down the sides.
 */
fun Modifier.frostedGlass(shape: Shape, ambient: Color?): Modifier = drawWithCache {
    val w = size.width
    val h = size.height
    val outline = shape.createOutline(size, layoutDirection, this)
    val body = Brush.verticalGradient(
        0f to Color(0xFF3B3F4A).copy(alpha = 0.86f),
        0.55f to Color(0xFF262930).copy(alpha = 0.90f),
        1f to Color(0xFF1A1C21).copy(alpha = 0.93f),
    )
    val wash = ambient?.let {
        Brush.radialGradient(
            0f to it.copy(alpha = 0.46f),
            0.55f to it.copy(alpha = 0.16f),
            1f to Color.Transparent,
            center = Offset(w * 0.12f, 0f),
            radius = max(w, h) * 0.85f,
        )
    }
    val wash2 = ambient?.let {
        Brush.radialGradient(
            0f to it.copy(alpha = 0.20f),
            1f to Color.Transparent,
            center = Offset(w * 0.95f, h),
            radius = max(w, h) * 0.6f,
        )
    }
    val sheen = Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.16f),
        0.32f to Color.White.copy(alpha = 0.04f),
        0.6f to Color.Transparent,
        endY = h,
    )
    val grain = ShaderBrush(ImageShader(Grain, TileMode.Repeated, TileMode.Repeated))
    val rim = Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.55f),
        0.18f to Color.White.copy(alpha = 0.20f),
        0.7f to Color.White.copy(alpha = 0.07f),
        1f to Color.White.copy(alpha = 0.16f),
    )
    val rimWidth = 2.dp.toPx() // half of it is clipped away: a 1dp hairline
    onDrawWithContent {
        drawRect(body)
        wash?.let { drawRect(it) }
        wash2?.let { drawRect(it) }
        drawRect(sheen)
        drawRect(grain, alpha = 0.06f)
        drawContent()
        drawOutline(outline, rim, style = Stroke(rimWidth))
    }
}

/** Main colour of the opened content, for the glass wash; null when there is nothing colourful. */
@Composable
fun ambientOf(content: IslandContent?): Color? {
    val bitmap = when (content) {
        is IslandContent.Media -> content.art
        is IslandContent.Call -> content.avatar ?: content.icon
        is IslandContent.Notif -> content.icon
        is IslandContent.Progress -> content.icon
        else -> null
    }
    val fromBitmap = remember(bitmap) { bitmap?.let { vividAverage(it) } }
    return fromBitmap ?: when (content) {
        is IslandContent.Charge -> Color(0xFF34C759)
        is IslandContent.Info -> when {
            content.weather != null -> Color(0xFF4DA8FF)
            content.ramUsedBytes != null -> Color(0xFF7B5CFF)
            content.lunar != null -> Color(0xFFFFC83D)
            else -> null
        }
        null -> Color(0xFF34C759)
        else -> Color(0xFF6E8BFF)
    }
}

/** Average colour of [bitmap], made vivid enough to tint glass; null for grey or unreadable images. */
private fun vividAverage(bitmap: Bitmap): Color? = try {
    val src = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
    val one = Bitmap.createScaledBitmap(src, 4, 4, true)
    var r = 0
    var g = 0
    var b = 0
    var n = 0
    for (y in 0 until 4) for (x in 0 until 4) {
        val p = one.getPixel(x, y)
        if ((p ushr 24) < 64) continue
        r += (p shr 16) and 0xFF
        g += (p shr 8) and 0xFF
        b += p and 0xFF
        n++
    }
    if (n == 0) {
        null
    } else {
        val hsv = FloatArray(3)
        android.graphics.Color.RGBToHSV(r / n, g / n, b / n, hsv)
        if (hsv[1] < 0.15f) {
            null
        } else {
            hsv[1] = hsv[1].coerceAtLeast(0.55f)
            hsv[2] = 0.95f
            Color(android.graphics.Color.HSVToColor(hsv))
        }
    }
} catch (e: RuntimeException) {
    null
}
