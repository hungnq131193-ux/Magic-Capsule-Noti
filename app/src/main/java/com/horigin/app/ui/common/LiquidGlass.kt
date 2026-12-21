package com.horigin.app.ui.common

import android.content.Context
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.SystemClock
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Optical Liquid Glass engine adapted from Lịch âm Widget (Kyant0/AndroidLiquidGlass):
 * - Rounded-rectangle SDF + smooth 1.5x radius gradient (no corner Mach bands)
 * - Rec.709 color vibrancy (1.45x) + Gaussian blur + spherical meniscus refraction `1 - sqrt(1 - x^2)`
 * - 7-band energy-conserving chromatic dispersion at rounded corners
 * - Additive (`BlendMode.PLUS`) directional SDF specular rim driven live by accelerometer tilt
 */
object LiquidGlass {
    const val KYANT_LENS_AGSL =
        "uniform shader content;\n" +
            "uniform float2 size;\n" +
            "uniform float2 offset;\n" +
            "uniform float2 bufSize;\n" +
            "uniform float4 cornerRadii;\n" +
            "uniform float refractionHeight;\n" +
            "uniform float refractionAmount;\n" +
            "uniform float depthEffect;\n" +
            "uniform float chromaticAberration;\n" +
            "float radiusAt(float2 c, float4 radii) {\n" +
            "    if (c.x >= 0.0) { return c.y <= 0.0 ? radii.y : radii.z; }\n" +
            "    else { return c.y <= 0.0 ? radii.x : radii.w; }\n" +
            "}\n" +
            "float sdRoundedRect(float2 coord, float2 halfSize, float radius) {\n" +
            "    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));\n" +
            "    float outside = length(max(cornerCoord, 0.0)) - radius;\n" +
            "    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);\n" +
            "    return outside + inside;\n" +
            "}\n" +
            "float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {\n" +
            "    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));\n" +
            "    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {\n" +
            "        float2 o = max(cornerCoord, 0.0);\n" +
            "        float l = length(o);\n" +
            "        if (l > 0.0001) return sign(coord) * (o / l);\n" +
            "    }\n" +
            "    float gradX = step(cornerCoord.y, cornerCoord.x);\n" +
            "    return sign(coord) * float2(gradX, 1.0 - gradX);\n" +
            "}\n" +
            "float circleMap(float x) {\n" +
            "    float u = clamp(x, 0.0, 1.0);\n" +
            "    return 1.0 - sqrt(max(0.0, 1.0 - u * u));\n" +
            "}\n" +
            "half4 evalSafe(float2 uv) {\n" +
            "    float2 c = clamp(uv, float2(0.5), max(float2(1.5), bufSize - float2(0.5)));\n" +
            "    return content.eval(c);\n" +
            "}\n" +
            "half4 main(float2 coord) {\n" +
            "    float2 halfSize = size * 0.5;\n" +
            "    float2 centeredCoord = (coord + offset) - halfSize;\n" +
            "    float radius = min(radiusAt(centeredCoord, cornerRadii), min(halfSize.x, halfSize.y));\n" +
            "    float sd = sdRoundedRect(centeredCoord, halfSize, radius);\n" +
            "    if (-sd >= refractionHeight) return evalSafe(coord);\n" +
            "    sd = min(sd, 0.0);\n" +
            "    float d = circleMap(1.0 - (-sd / refractionHeight)) * refractionAmount;\n" +
            "    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));\n" +
            "    float cl = length(centeredCoord);\n" +
            "    float2 radial = cl > 0.001 ? (centeredCoord / cl) : float2(0.0);\n" +
            "    float2 gRaw = gradSdRoundedRect(centeredCoord, halfSize, gradRadius) + depthEffect * radial;\n" +
            "    float gl = length(gRaw);\n" +
            "    float2 grad = gl > 0.0001 ? (gRaw / gl) : float2(0.0, -1.0);\n" +
            "    float2 refractedCoord = coord + d * grad;\n" +
            "    if (chromaticAberration <= 0.001) return evalSafe(refractedCoord);\n" +
            "    float disp = chromaticAberration * ((centeredCoord.x * centeredCoord.y) / max(1.0, halfSize.x * halfSize.y));\n" +
            "    float2 dc = d * grad * disp;\n" +
            "    half4 color = half4(0.0);\n" +
            "    half4 red = evalSafe(refractedCoord + dc);\n" +
            "    color.r += red.r / 3.5; color.a += red.a / 7.0;\n" +
            "    half4 orange = evalSafe(refractedCoord + dc * (2.0 / 3.0));\n" +
            "    color.r += orange.r / 3.5; color.g += orange.g / 7.0; color.a += orange.a / 7.0;\n" +
            "    half4 yellow = evalSafe(refractedCoord + dc * (1.0 / 3.0));\n" +
            "    color.r += yellow.r / 3.5; color.g += yellow.g / 3.5; color.a += yellow.a / 7.0;\n" +
            "    half4 green = evalSafe(refractedCoord);\n" +
            "    color.g += green.g / 3.5; color.a += green.a / 7.0;\n" +
            "    half4 cyan = evalSafe(refractedCoord - dc * (1.0 / 3.0));\n" +
            "    color.g += cyan.g / 3.5; color.b += cyan.b / 3.0; color.a += cyan.a / 7.0;\n" +
            "    half4 blue = evalSafe(refractedCoord - dc * (2.0 / 3.0));\n" +
            "    color.b += blue.b / 3.0; color.a += blue.a / 7.0;\n" +
            "    half4 purple = evalSafe(refractedCoord - dc);\n" +
            "    color.r += purple.r / 7.0; color.b += purple.b / 3.0; color.a += purple.a / 7.0;\n" +
            "    return color;\n" +
            "}\n"

    const val KYANT_HIGHLIGHT_AGSL =
        "uniform float2 size;\n" +
            "uniform float4 cornerRadii;\n" +
            "uniform float4 color;\n" +
            "uniform float angle;\n" +
            "uniform float falloff;\n" +
            "float radiusAt(float2 c, float4 radii) {\n" +
            "    if (c.x >= 0.0) { return c.y <= 0.0 ? radii.y : radii.z; }\n" +
            "    else { return c.y <= 0.0 ? radii.x : radii.w; }\n" +
            "}\n" +
            "float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {\n" +
            "    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));\n" +
            "    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {\n" +
            "        float2 o = max(cornerCoord, 0.0);\n" +
            "        float l = length(o);\n" +
            "        if (l > 0.0001) return sign(coord) * (o / l);\n" +
            "    }\n" +
            "    float gradX = step(cornerCoord.y, cornerCoord.x);\n" +
            "    return sign(coord) * float2(gradX, 1.0 - gradX);\n" +
            "}\n" +
            "half4 main(float2 coord) {\n" +
            "    float2 halfSize = size * 0.5;\n" +
            "    float2 centeredCoord = coord - halfSize;\n" +
            "    float radius = min(radiusAt(centeredCoord, cornerRadii), min(halfSize.x, halfSize.y));\n" +
            "    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));\n" +
            "    float2 grad = gradSdRoundedRect(centeredCoord, halfSize, gradRadius);\n" +
            "    float2 normal = float2(cos(angle), sin(angle));\n" +
            "    float d = clamp(abs(dot(grad, normal)), 0.0, 1.0);\n" +
            "    return half4(color * pow(d, falloff));\n" +
            "}\n"

    fun vibrancyFilter(saturation: Float = 1.45f): ColorMatrixColorFilter {
        val inv = 1f - saturation
        val r = 0.213f * inv
        val g = 0.715f * inv
        val b = 0.072f * inv
        return ColorMatrixColorFilter(
            floatArrayOf(
                r + saturation, g, b, 0f, 0f,
                r, g + saturation, b, 0f, 0f,
                r, g, b + saturation, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
    }

    /** Enables Android 12+ SurfaceFlinger live cross-window blur behind the floating player window. */
    fun applyWindowBlur(window: Window, enabled: Boolean, density: Float) {
        if (Build.VERSION.SDK_INT < 31) return
        runCatching {
            val lp = window.attributes
            if (enabled) {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                lp.blurBehindRadius = (22f * density).roundToInt().coerceAtLeast(1)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                lp.blurBehindRadius = 0
            }
            window.attributes = lp
        }
    }
}

/**
 * Tracks gravity angle while visible (`ON_RESUME` only -> 0% background battery drain) so the
 * Liquid Glass specular bevel glides smoothly as the phone tilts.
 */
@Composable
fun rememberGlassTiltAngle(enabled: Boolean): Float {
    var angleDeg by remember { mutableFloatStateOf(45f) }
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(enabled, lifecycle) {
        if (!enabled) return@DisposableEffect onDispose {}
        val sm = context.getSystemService(SensorManager::class.java)
        val acc = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (sm == null || acc == null) return@DisposableEffect onDispose {}

        var registered = false
        var smooth = 45f
        var initialized = false
        var lastEmitMs = 0L

        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val raw = (atan2(e.values[1].toDouble(), e.values[0].toDouble()) * (180.0 / PI)).toFloat()
                smooth = if (initialized) smooth + 0.18f * (raw - smooth) else raw
                initialized = true
                val now = SystemClock.uptimeMillis()
                if (abs(smooth - angleDeg) > 2.2f && now - lastEmitMs > 48L) {
                    lastEmitMs = now
                    angleDeg = smooth
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        fun setActive(on: Boolean) {
            if (on && !registered) {
                runCatching { sm.registerListener(listener, acc, SensorManager.SENSOR_DELAY_UI) }
                registered = true
            } else if (!on && registered) {
                runCatching { sm.unregisterListener(listener) }
                registered = false
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> setActive(true)
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY -> setActive(false)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) setActive(true)

        onDispose {
            lifecycle.removeObserver(observer)
            setActive(false)
        }
    }
    return angleDeg
}

/**
 * Applies either the classic opaque Black island surface (`glass = false`) or Lịch âm Widget's
 * optical Liquid Glass surface (`glass = true`) with refracted caustic blooms and additive SDF bevel rim.
 */
fun Modifier.islandSurface(
    glass: Boolean,
    cornerRadius: Dp,
    accent: Color,
    strong: Boolean = true,
): Modifier = composed {
    val tiltDeg = rememberGlassTiltAngle(enabled = glass)
    val shape = RoundedCornerShape(cornerRadius)
    this
        .clip(shape)
        .drawWithCache {
            val w = size.width
            val h = size.height
            val r = min(cornerRadius.toPx(), min(w, h) * 0.5f)
            val density = this.density
            val box = RectF(0f, 0f, w, h)
            val clipPath = Path().apply { addRoundRect(box, r, r, Path.Direction.CW) }
            val accentArgb = accent.toArgb()

            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                blendMode = android.graphics.BlendMode.PLUS
            }
            val shaderMatrix = Matrix()

            val lensNode: RenderNode?
            val hlShader: RuntimeShader?
            if (glass && Build.VERSION.SDK_INT >= 33 && w > 8f && h > 8f) {
                var node: RenderNode? = null
                var hl: RuntimeShader? = null
                runCatching {
                    val iw = w.roundToInt().coerceAtLeast(16)
                    val ih = h.roundToInt().coerceAtLeast(16)
                    val blurPx = (if (strong) 14f else 9f) * density
                    val pad = blurPx.roundToInt().coerceAtLeast(4)
                    val rw = iw + pad * 2
                    val rh = ih + pad * 2
                    val refrH = min(22f * density, min(w, h) * 0.34f)
                    val lens = RuntimeShader(LiquidGlass.KYANT_LENS_AGSL).apply {
                        setFloatUniform("size", w, h)
                        setFloatUniform("offset", -pad.toFloat(), -pad.toFloat())
                        setFloatUniform("bufSize", rw.toFloat(), rh.toFloat())
                        setFloatUniform("cornerRadii", r, r, r, r)
                        setFloatUniform("refractionHeight", refrH)
                        setFloatUniform("refractionAmount", -refrH * 1.72f)
                        setFloatUniform("depthEffect", 0.34f)
                        setFloatUniform("chromaticAberration", 0.62f)
                    }
                    val vib = RenderEffect.createColorFilterEffect(LiquidGlass.vibrancyFilter(1.45f))
                    val pre = RenderEffect.createChainEffect(
                        RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP),
                        vib,
                    )
                    val effect = RenderEffect.createChainEffect(
                        RenderEffect.createRuntimeShaderEffect(lens, "content"),
                        pre,
                    )
                    val rn = RenderNode("HOriginLiquidGlass").apply {
                        setPosition(0, 0, rw, rh)
                        setRenderEffect(effect)
                    }
                    // Record vibrant caustic light blooms inside the padded refraction buffer.
                    val rec = rn.beginRecording(rw, rh)
                    try {
                        val p = Paint(Paint.ANTI_ALIAS_FLAG)
                        p.color = if (strong) 0x52101622 else 0x3D101622
                        rec.drawRect(0f, 0f, rw.toFloat(), rh.toFloat(), p)
                        p.shader = android.graphics.RadialGradient(
                            pad + w * 0.20f,
                            pad + h * 0.24f,
                            maxOf(w, h) * 0.72f,
                            intArrayOf(withAlpha(accentArgb, if (strong) 0x7A else 0x5C), 0x00000000),
                            null,
                            Shader.TileMode.CLAMP,
                        )
                        rec.drawRect(0f, 0f, rw.toFloat(), rh.toFloat(), p)
                        p.shader = android.graphics.RadialGradient(
                            pad + w * 0.84f,
                            pad + h * 0.82f,
                            maxOf(w, h) * 0.62f,
                            intArrayOf(0x4D7AC8FF, 0x00000000),
                            null,
                            Shader.TileMode.CLAMP,
                        )
                        rec.drawRect(0f, 0f, rw.toFloat(), rh.toFloat(), p)
                    } finally {
                        rn.endRecording()
                    }
                    node = rn
                    hl = RuntimeShader(LiquidGlass.KYANT_HIGHLIGHT_AGSL)
                }
                lensNode = node
                hlShader = hl
            } else {
                lensNode = null
                hlShader = null
            }

            if (glass) {
                fillPaint.color = if (strong) 0x420A101C else 0x300A101C
                sheenPaint.shader = LinearGradient(
                    0f, 0f, w * 0.22f, h,
                    intArrayOf(
                        if (strong) 0x34FFFFFF else 0x28FFFFFF,
                        0x0AFFFFFF,
                        if (strong) 0x1AFFFFFF else 0x12FFFFFF,
                    ),
                    floatArrayOf(0f, 0.52f, 1f),
                    Shader.TileMode.CLAMP,
                )
            } else {
                fillPaint.color = android.graphics.Color.BLACK
                sheenPaint.shader = LinearGradient(
                    0f, 0f, 0f, h,
                    withAlpha(accentArgb, if (strong) 0x42 else 0x22),
                    withAlpha(accentArgb, if (strong) 0x10 else 0x05),
                    Shader.TileMode.CLAMP,
                )
            }

            onDrawBehind {
                drawIntoCanvas { composeCanvas ->
                    val cv = composeCanvas.nativeCanvas
                    val save = cv.save()
                    cv.clipPath(clipPath)
                    if (!glass) {
                        cv.drawRoundRect(box, r, r, fillPaint)
                        cv.drawRoundRect(box, r, r, sheenPaint)
                    } else {
                        if (Build.VERSION.SDK_INT >= 33 && lensNode != null && cv.isHardwareAccelerated) {
                            val pad = ((if (strong) 14f else 9f) * density).roundToInt().coerceAtLeast(4)
                            cv.save()
                            cv.translate(-pad.toFloat(), -pad.toFloat())
                            cv.drawRenderNode(lensNode)
                            cv.restore()
                        } else {
                            // API 30-32 translucent frosted glass fallback.
                            val fb = Paint(Paint.ANTI_ALIAS_FLAG)
                            fb.shader = LinearGradient(
                                0f, 0f, w, h,
                                withAlpha(accentArgb, 0x52),
                                0x66121824,
                                Shader.TileMode.CLAMP,
                            )
                            cv.drawRoundRect(box, r, r, fb)
                        }
                        cv.drawRoundRect(box, r, r, fillPaint)
                        cv.drawRoundRect(box, r, r, sheenPaint)

                        // Kyant0 directional SDF specular bevel rim driven by phone tilt angle.
                        val strokePx = (if (strong) 0.96f else 0.80f) * density
                        val alpha = if (strong) 0.64f else 0.50f
                        val rad = (tiltDeg * (PI / 180.0)).toFloat()
                        rimPaint.strokeWidth = strokePx * 2f
                        if (Build.VERSION.SDK_INT >= 33 && hlShader != null && cv.isHardwareAccelerated) {
                            hlShader.setFloatUniform("size", w, h)
                            hlShader.setFloatUniform("cornerRadii", r, r, r, r)
                            hlShader.setFloatUniform("color", alpha, alpha, alpha, alpha)
                            hlShader.setFloatUniform("angle", rad)
                            hlShader.setFloatUniform("falloff", 1.42f)
                            shaderMatrix.reset()
                            hlShader.setLocalMatrix(shaderMatrix)
                            rimPaint.shader = hlShader
                        } else {
                            val dx = cos(rad) * w * 0.5f
                            val dy = sin(rad) * h * 0.5f
                            val peak = ((alpha * 255f).roundToInt().coerceIn(0, 255) shl 24) or 0xFFFFFF
                            val mid = (((alpha * 0.20f) * 255f).roundToInt().coerceIn(0, 255) shl 24) or 0xFFFFFF
                            val low = (((alpha * 0.06f) * 255f).roundToInt().coerceIn(0, 255) shl 24) or 0xFFFFFF
                            rimPaint.shader = LinearGradient(
                                w * 0.5f - dx, h * 0.5f - dy,
                                w * 0.5f + dx, h * 0.5f + dy,
                                intArrayOf(peak, mid, low, mid, peak),
                                floatArrayOf(0f, 0.30f, 0.50f, 0.70f, 1f),
                                Shader.TileMode.CLAMP,
                            )
                        }
                        cv.drawRoundRect(box, r, r, rimPaint)
                        rimPaint.shader = null
                    }
                    cv.restoreToCount(save)
                }
            }
        }
}

private fun withAlpha(argb: Int, alpha: Int): Int = (argb and 0x00FFFFFF) or ((alpha and 0xFF) shl 24)
