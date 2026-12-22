package com.horigin.app.overlay

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import androidx.annotation.RequiresApi

/** Draws light, drop, thread and card in one pass on the GPU: no path is rebuilt on any frame. */
@RequiresApi(33)
class GlassShader(density: Float, hole: CameraHole, top: Int, bottom: Int) {
    val shader = RuntimeShader(GLASS).apply {
        setFloatUniform("uDp", density)
        setFloatUniform("uHole", hole.cx, hole.cy)
        setColorUniform("uTop", top)
        setColorUniform("uBottom", bottom)
    }

    fun setColors(top: Int, bottom: Int) {
        shader.setColorUniform("uTop", top)
        shader.setColorUniform("uBottom", bottom)
    }

    /** Light on the lenses inside the liquid card, so that they show over a plain background too. */
    fun setWaves(style: Int, pitch: Float) {
        shader.setFloatUniform("uWave", if (style == LiquidShapes.DOME) 1f else 0f, if (style == LiquidShapes.WAVES) 1f else 0f)
        shader.setFloatUniform("uPitch", maxOf(pitch, 1f))
    }

    /**
     * [milk]: how much of the background the resting card covers, 0 = clear, 1 = opaque. [fog]: added to it
     * in the middle only, behind the text, so that the edge stays clear. [thin]: 1 = razor-thin rim for clear glass.
     * [fade]: 0 = gone, for a card pushed off sideways.
     */
    fun set(f: DropFrame, extraLight: Float, milk: Float, fog: Float = 0f, thin: Float = 0f, fade: Float = 1f) {
        shader.setFloatUniform("uFog", fog)
        shader.setFloatUniform("uMilk", milk)
        shader.setFloatUniform("uThin", thin)
        shader.setFloatUniform("uBox", f.left, f.top, f.right, f.bottom)
        shader.setFloatUniform("uCorner", f.corner)
        shader.setFloatUniform("uSag", f.sag)
        shader.setFloatUniform("uNeck", f.neck)
        shader.setFloatUniform("uGlow", f.glow)
        shader.setFloatUniform("uLight", f.light)
        shader.setFloatUniform("uRim", maxOf(f.light, extraLight))
        shader.setFloatUniform("uShow", f.show * fade)
    }
}

/** Letters come into focus from left to right; one effect for the whole text block, title row and body. */
@RequiresApi(33)
class FocusEffect(private val density: Float) {
    private val shader = RuntimeShader(FOCUS)

    /** Progress 0..1 of the lines above and below [split] (pixels from the top of the block). */
    fun at(title: Float, body: Float, split: Float, width: Int): RenderEffect {
        val soft = 64f * density
        shader.setFloatUniform("uEdge", title * (width + soft), body * (width + soft))
        shader.setFloatUniform("uSplit", split)
        shader.setFloatUniform("uSoft", soft)
        shader.setFloatUniform("uBlur", 6f * density)
        return RenderEffect.createRuntimeShaderEffect(shader, "content")
    }
}

private const val GLASS = """
uniform float uDp;
uniform float2 uHole;
uniform float4 uBox;
uniform float uCorner;
uniform float uSag;
uniform float uNeck;
uniform float uGlow;
uniform float uLight;
uniform float uRim;
uniform float uShow;
uniform float uMilk;
uniform float uFog;
uniform float uThin;
uniform float2 uWave;
uniform float uPitch;
layout(color) uniform half4 uTop;
layout(color) uniform half4 uBottom;

// Distance to the outline in pixels, negative inside.
float outline(float2 p) {
    float2 h = max((uBox.zw - uBox.xy) * 0.5, float2(0.5));
    float2 q = p - (uBox.xy + uBox.zw) * 0.5;
    float k = clamp(q.x / h.x, -1.0, 1.0);
    q.y -= uSag * (1.0 - k * k) * smoothstep(0.0, 1.0, q.y / h.y);
    float2 a = abs(q) - h + uCorner;
    float d = length(max(a, float2(0.0))) + min(max(a.x, a.y), 0.0) - uCorner;
    if (uNeck > 0.05) {
        float v = clamp((p.y - uHole.y) / max(uBox.y - uHole.y, 1.0), 0.0, 1.0);
        float s = 2.0 * v - 1.0;
        float w = uNeck * (0.6 + 1.6 * s * s * s * s);
        float n = max(abs(p.x - uHole.x) - w, max(uHole.y - p.y, p.y - uBox.y - uCorner));
        float m = 9.0 * uDp * clamp(uNeck / uDp, 0.0, 1.0) + 0.01;
        float b = clamp(0.5 + 0.5 * (n - d) / m, 0.0, 1.0);
        d = mix(n, d, b) - m * b * (1.0 - b);
    }
    return d;
}

half4 main(float2 p) {
    float2 g = (p - uHole) / (uDp * float2(190.0, 105.0));
    float glow = 0.85 * uGlow * exp(-3.0 * dot(g, g));

    float d = outline(p);
    float inside = clamp(0.5 - d, 0.0, 1.0);
    float v = clamp((p.y - uBox.y) / max(uBox.w - uBox.y, 1.0), 0.0, 1.0);

    // Glass: a thin tint over the blurred background, clearer still while it is liquid.
    float ga = mix(uMilk, uMilk * 0.55, uLight) + uFog * (1.0 - uLight) * smoothstep(0.0, 18.0 * uDp, -d);
    float3 gc = mix(float3(uTop.rgb), float3(uBottom.rgb), v);
    // In Clear mode (uThin = 1), settle to a crisp hairline ~0.6dp edge without a wide milky inner band.
    float restThin = uThin * (1.0 - uRim);
    float bandW = mix(5.0, 1.3, restThin);
    float bandAmp = mix(min(0.30, 0.14 + 0.35 * uMilk), 0.025, restThin);
    float band = exp(min(d, 0.0) / (uDp * mix(bandW, 8.0, uRim))) * mix(bandAmp, 0.92, uRim);
    float sheen = mix(min(0.16, 0.03 + 0.3 * uMilk), 0.018, restThin) * (1.0 - smoothstep(0.0, 0.5, v));
    float3 line = float3(0.0);
    if (abs(d) < 5.0 * uDp) {
        float2 n = float2(outline(p + float2(1.0, 0.0)) - d, outline(p + float2(0.0, 1.0)) - d);
        float facing = abs(dot(n / max(length(n), 0.001), float2(-0.6, -0.8)));
        float3 off = mix(float3(0.75, 1.1, 1.45), float3(0.14, 0.22, 0.30), restThin);
        float rad = mix(0.75, 0.24, restThin);
        float3 at = (float3(d) + uDp * off) / (uDp * rad);
        line = exp(-at * at) * mix(mix(0.25, 0.12, restThin), mix(0.95, 0.42, restThin), facing * facing);
    }
    // Each lens catches light on its upper side and is a little darker below.
    float across = uWave.x * -d + uWave.y * (p.y - uBox.y);
    float swell = cos(6.28318 * (across / uPitch - 0.22));
    float calm = (uWave.x + uWave.y) * restThin * (1.0 - uLight) * smoothstep(2.0 * uDp, 7.0 * uDp, -d);
    sheen = sheen + calm * 0.07 * max(swell, 0.0) * max(swell, 0.0);
    ga = ga + calm * 0.05 * max(-swell, 0.0);
    float3 lit = float3(1.0) - (1.0 - band) * (1.0 - sheen) * (float3(1.0) - line);
    float la = max(lit.r, max(lit.g, lit.b));

    // Around it: a white halo (hairline in Clear mode), and at rest a faint shadow separating from bright apps.
    float halo = exp(-max(d, 0.0) / (uDp * mix(mix(1.2, 0.5, restThin), 8.0, uRim))) * mix(mix(0.22, 0.05, restThin), 0.8, uRim) * uShow;
    float shade = exp(-max(d, 0.0) / (uDp * 6.0)) * mix(0.16, 0.10, restThin) * (1.0 - uLight) * uShow;
    float white = 1.0 - (1.0 - halo) * (1.0 - glow);

    float4 outer = float4(float3(white), white + (1.0 - white) * shade);
    float4 inner = float4(gc * ga * (float3(1.0) - lit) + lit, 1.0 - (1.0 - ga) * (1.0 - la));
    inner += (1.0 - inner.a) * glow * uLight;
    return half4(mix(outer, inner, inside * uShow));
}
"""

private const val FOCUS = """
uniform shader content;
uniform float2 uEdge;
uniform float uSplit;
uniform float uSoft;
uniform float uBlur;

half4 main(float2 p) {
    float k = clamp((p.x - (p.y < uSplit ? uEdge.x : uEdge.y) + uSoft) / uSoft, 0.0, 1.0);
    if (k <= 0.0) return content.eval(p);
    if (k >= 1.0) return half4(0.0);
    half4 sum = half4(0.0);
    for (int i = 0; i < 10; i++) {
        float a = float(i) * 2.39996;
        float r = sqrt((float(i) + 0.5) / 10.0) * k * uBlur;
        sum += content.eval(p + r * float2(cos(a), sin(a)));
    }
    return sum / 10.0 * half(1.0 - k * k);
}
"""
