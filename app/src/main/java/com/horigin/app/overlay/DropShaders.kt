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

    fun set(f: DropFrame, extraLight: Float) {
        shader.setFloatUniform("uBox", f.left, f.top, f.right, f.bottom)
        shader.setFloatUniform("uCorner", f.corner)
        shader.setFloatUniform("uSag", f.sag)
        shader.setFloatUniform("uNeck", f.neck)
        shader.setFloatUniform("uGlow", f.glow)
        shader.setFloatUniform("uLight", f.light)
        shader.setFloatUniform("uRim", maxOf(f.light, extraLight))
        shader.setFloatUniform("uShow", f.show)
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

    // Glass: clear while liquid, milky enough to read on once it is a card. Light gathers in the rim.
    float rim = exp(min(d, 0.0) / (uDp * mix(4.5, 8.0, uRim))) * mix(mix(1.0, 0.7, v), 1.0, uRim);
    float body = mix(0.97, 0.82, uLight);
    float ga = mix(body, 1.0, rim);
    float3 gc = mix(mix(float3(uTop.rgb), float3(uBottom.rgb), v), float3(1.0), rim);

    // Around it: a white halo, and at rest a faint shadow that separates it from white apps.
    float halo = exp(-max(d, 0.0) / (uDp * mix(2.5, 8.0, uRim))) * mix(0.35, 0.8, uRim) * uShow;
    float shade = exp(-max(d, 0.0) / (uDp * 7.0)) * 0.16 * (1.0 - uLight) * uShow;
    float white = 1.0 - (1.0 - halo) * (1.0 - glow);

    float4 outer = float4(float3(white), white + (1.0 - white) * shade);
    float4 inner = float4(gc * ga + (1.0 - ga) * glow, ga + (1.0 - ga) * glow);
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
