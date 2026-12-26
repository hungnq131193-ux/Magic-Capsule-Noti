package com.horigin.app.ui.common

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.horigin.app.core.DebugLog

/** [LiquidArt] ready to be drawn, sharp and out of focus; one bitmap pixel covers [SCALE] screen pixels. */
internal class Backdrop private constructor(val w: Int, val h: Int, val dark: Boolean) {
    val sharp: BitmapShader
    val soft: BitmapShader

    init {
        val px = LiquidArt.paint(w, h, dark)
        sharp = shader(px, w, h, SCALE)
        soft = shader(LiquidArt.soften(px, w, h, SOFT), (w + SOFT - 1) / SOFT, (h + SOFT - 1) / SOFT, SCALE * SOFT)
    }

    companion object {
        private const val SCALE = 3
        private const val SOFT = 5

        @Volatile
        private var last: Backdrop? = null

        /** The one already painted for this window, or null. */
        fun ready(width: Int, height: Int, dark: Boolean): Backdrop? = last?.takeIf { it.w == cells(width) && it.h == cells(height) && it.dark == dark }

        /** Takes some tens of milliseconds: not for the main thread. */
        fun of(width: Int, height: Int, dark: Boolean): Backdrop =
            ready(width, height, dark) ?: Backdrop(cells(width), cells(height), dark).also { last = it }

        private fun cells(px: Int) = ((px + SCALE - 1) / SCALE).coerceAtLeast(1)

        private fun shader(px: IntArray, w: Int, h: Int, scale: Int) =
            BitmapShader(Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888), Shader.TileMode.MIRROR, Shader.TileMode.MIRROR).apply {
                if (Build.VERSION.SDK_INT >= 33) filterMode = BitmapShader.FILTER_MODE_LINEAR
                setLocalMatrix(Matrix().apply { setScale(scale.toFloat(), scale.toFloat()) })
            }
    }
}

/** Null until the picture is painted; glass is then only tinted. */
internal val LocalBackdrop = compositionLocalOf<Backdrop?> { null }

/** How a pane looks. Small controls are all lens: nothing out of focus, so the bend is seen best. */
internal data class GlassLook(val tint: Color, val bend: Dp = 46.dp, val haze: Float = 0.75f)

/**
 * One pane of clear glass: shows the part of the backdrop that lies behind it, bent at the edge like a lens and
 * slightly enlarged inside, under a thin tint.
 */
internal class GlassPane {
    /** Where the owner stands in the window; a change only redraws, it does not recompose. */
    var at by mutableStateOf(Offset.Zero)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lens: Any? = if (Build.VERSION.SDK_INT >= 33) newLens() else null

    /** [corner] above half the height gives a capsule. */
    fun draw(scope: DrawScope, art: Backdrop?, dark: Boolean, look: GlassLook, corner: Dp, topLeft: Offset = Offset.Zero, size: Size = scope.size) = with(scope) {
        if (size.minDimension <= 0f) return@with
        val canvas = drawContext.canvas.nativeCanvas
        val radius = minOf(corner.toPx(), size.minDimension / 2)
        val save = canvas.save()
        canvas.translate(topLeft.x, topLeft.y)
        if (Build.VERSION.SDK_INT >= 33 && lens != null && art != null && canvas.isHardwareAccelerated) {
            setLens(lens as RuntimeShader, art, dark, look, at + topLeft, size, radius)
            canvas.drawRect(0f, 0f, size.width, size.height, paint)
        } else {
            drawPlain(canvas, dark, look, size, radius)
        }
        canvas.restoreToCount(save)
    }

    @RequiresApi(33)
    private fun DrawScope.setLens(s: RuntimeShader, art: Backdrop, dark: Boolean, look: GlassLook, from: Offset, size: Size, radius: Float) {
        s.setInputShader("art", art.sharp)
        s.setInputShader("soft", art.soft)
        s.setFloatUniform("uAt", from.x, from.y)
        s.setFloatUniform("uSize", size.width, size.height)
        s.setFloatUniform("uCorner", radius)
        s.setFloatUniform("uDp", density)
        s.setFloatUniform("uBend", look.bend.toPx())
        s.setFloatUniform("uEdge", minOf(26.dp.toPx(), size.minDimension / 2))
        s.setFloatUniform("uRim", if (dark) 0.8f else 1f)
        s.setFloatUniform("uHaze", look.haze)
        s.setFloatUniform("uZoom", 0.10f)
        s.setFloatUniform("uTint", look.tint.red, look.tint.green, look.tint.blue, look.tint.alpha)
        paint.shader = s
    }

    /** Before Android 13 there are no such shaders: a tint and a lit edge over the backdrop itself. */
    private fun DrawScope.drawPlain(canvas: android.graphics.Canvas, dark: Boolean, look: GlassLook, size: Size, radius: Float) {
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = look.tint.toArgb()
        canvas.drawRoundRect(0f, 0f, size.width, size.height, radius, radius, paint)
        val lit = if (dark) 0x73FFFFFF else 0xE6FFFFFF.toInt()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density
        paint.color = android.graphics.Color.WHITE
        paint.shader = LinearGradient(0f, 0f, size.width, size.height, intArrayOf(lit, 0x1FFFFFFF, 0x1FFFFFFF, lit), null, Shader.TileMode.CLAMP)
        val half = density / 2
        canvas.drawRoundRect(half, half, size.width - half, size.height - half, radius, radius, paint)
        paint.style = Paint.Style.FILL
    }

    @RequiresApi(33)
    private fun newLens(): RuntimeShader? = try {
        RuntimeShader(LENS)
    } catch (e: RuntimeException) {
        DebugLog.log("Glass") { "shader failed: ${e.javaClass.simpleName}" }
        null
    }
}

/** Makes [pane] know where it is, in a layer of its own so that scrolling redraws the glass but not the text on it. */
internal fun Modifier.glassHost(pane: GlassPane): Modifier =
    graphicsLayer().onGloballyPositioned { pane.at = it.positionInWindow() }

@Composable
internal fun Modifier.glass(look: GlassLook, corner: Dp): Modifier {
    val pane = remember { GlassPane() }
    val art = LocalBackdrop.current
    val dark = LocalDarkUi.current
    return glassHost(pane).drawBehind { pane.draw(this, art, dark, look, corner) }
}

private const val LENS = """
uniform shader art;
uniform shader soft;
uniform float2 uAt;
uniform float2 uSize;
uniform float uCorner;
uniform float uDp;
uniform float uBend;
uniform float uEdge;
uniform float uRim;
uniform float uHaze;
uniform float uZoom;
uniform float4 uTint;
float edge(float2 p) {
  float2 h = uSize * 0.5;
  float2 a = abs(p - h) - h + uCorner;
  return length(max(a, float2(0.0))) + min(max(a.x, a.y), 0.0) - uCorner;
}
half4 main(float2 p) {
  float d = edge(p);
  float cover = clamp(0.5 - d, 0.0, 1.0);
  if (cover <= 0.0) return half4(0.0);
  float t = clamp(1.0 + d / uEdge, 0.0, 1.0);
  // The body of the pane is a weak magnifier, so lines behind it break at the edge.
  float2 q = p - (p - uSize * 0.5) * uZoom + uAt;
  float3 c;
  float shine = 0.0;
  if (t > 0.0) {
    float2 n = float2(edge(p + float2(1.0, 0.0)) - d, edge(p + float2(0.0, 1.0)) - d);
    n /= max(length(n), 0.001);
    // A lens turns the picture round near its rim, a little differently for each colour.
    float k = (1.0 - sqrt(max(1.0 - t * t, 0.0))) * uBend;
    c = float3(art.eval(q - n * k * 1.16).r, art.eval(q - n * k).g, art.eval(q - n * k * 0.84).b);
    c = mix(c, float3(soft.eval(q - n * k).rgb), uHaze * (1.0 - smoothstep(0.0, 0.45, t)));
    float facing = dot(n, float2(-0.6, -0.8));
    float line = (d + 0.7 * uDp) / (0.55 * uDp);
    shine = exp(-line * line) * mix(0.25, 1.0, facing * facing) + 0.22 * t * t * t * t * abs(facing);
  } else {
    c = mix(float3(art.eval(q).rgb), float3(soft.eval(q).rgb), uHaze);
  }
  c = mix(c, uTint.rgb, uTint.a * (1.0 - 0.75 * t * t));
  c = mix(c, float3(1.0), clamp(shine * uRim, 0.0, 1.0));
  return half4(half3(c * cover), half(cover));
}
"""
