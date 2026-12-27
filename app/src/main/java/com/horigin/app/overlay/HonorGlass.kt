package com.horigin.app.overlay

import android.annotation.SuppressLint
import android.graphics.RectF
import android.os.SystemClock
import android.view.SurfaceControl
import android.view.View
import com.horigin.app.core.DebugLog
import java.lang.reflect.Array as Arrays
import java.lang.reflect.InvocationTargetException

/**
 * MagicOS's own liquid glass (it bends what is behind the window), reached by reflection. It takes both
 * halves: a material on the view that takes its backdrop from the layer below, and the glass switch of the
 * window's surface. One half alone returns without an error and draws nothing.
 *
 * Setting it takes milliseconds, so it is only for a card at rest, never for every frame.
 */
@SuppressLint("PrivateApi")
class HonorGlass(private val view: View) {
    /** Where the glass is now, in the view; null when it is off. */
    var at: RectF? = null
        private set
    private var laid: List<Pair<CardBox, Lens>> = emptyList()
    private var surface: SurfaceControl? = null
    private var windowMaterial: Any? = null

    /** [lenses]: see [LiquidShapes]. */
    fun put(box: RectF, corner: Float, lenses: List<Pair<CardBox, Lens>>) {
        if (state == FAILED || !view.isHardwareAccelerated) return
        val start = SystemClock.uptimeMillis()
        try {
            val api = Api
            val sc = api.getSurface.invoke(null, view) as? SurfaceControl
            check(sc != null && sc.isValid) { "no surface" }
            val origin = IntArray(2).also(view::getLocationInWindow)
            val inWindow = RectF(box).apply { offset(origin[0].toFloat(), origin[1].toFloat()) }
            // Marked first, so that a failure half way is undone by off().
            at = RectF(box)
            laid = lenses
            surface = sc
            windowMaterial = api.material(inWindow, corner, null)
            api.setWindow.invoke(null, sc, true, windowMaterial)
            val list = Arrays.newInstance(api.materialBase, lenses.size)
            lenses.forEachIndexed { i, (r, lens) ->
                Arrays.set(list, i, api.material(RectF(r.left, r.top, r.right, r.bottom), r.corner, lens))
            }
            api.setMaterials.invoke(null, view, list, api.options())
            view.invalidate()
            val took = SystemClock.uptimeMillis() - start
            state = OK
            if (took > TOO_SLOW_MS) {
                // A cold shader compile is slow once and already paid for: keep the glass. Slow again and again: give up.
                DebugLog.log("Drop") { "phone glass slow: $took ms" }
                if (++slow >= MAX_SLOW) fail("slow $took ms")
            } else {
                slow = 0
            }
        } catch (e: Exception) {
            val cause = (e as? InvocationTargetException)?.cause ?: e
            if (cause is IllegalStateException) {
                // Transient "no surface" while window is detaching: do not brick future cards.
                off()
            } else {
                fail("${cause.javaClass.simpleName}: ${cause.message.orEmpty().take(80)}")
            }
        } catch (e: LinkageError) {
            fail(e.javaClass.simpleName)
        }
    }

    fun matches(f: DropFrame, lenses: () -> List<Pair<CardBox, Lens>>): Boolean {
        val a = at ?: return false
        return a.left == f.left && a.top == f.top && a.right == f.right && a.bottom == f.bottom && laid == lenses()
    }

    fun off() {
        if (at == null) return
        at = null
        runCatching { Api.setMaterials.invoke(null, view, Arrays.newInstance(Api.materialBase, 0), null) }
        runCatching { surface?.takeIf { it.isValid }?.let { Api.setWindow.invoke(null, it, false, windowMaterial) } }
        surface = null
        windowMaterial = null
        view.invalidate()
    }

    private fun fail(why: String) {
        DebugLog.log("Drop") { "phone glass: $why" }
        off()
        state = FAILED
        failure = why
    }

    /** Same calls, and nearly the same values, as a keyboard whose glass is known to show on the user's phone. */
    private object Api {
        private const val P = "com.hihonor.android.graphics.material."
        private val float = Float::class.javaPrimitiveType!!
        private val int = Int::class.javaPrimitiveType!!
        private val bool = Boolean::class.javaPrimitiveType!!
        val materialBase: Class<*> = Class.forName(P + "HnMaterial")
        private val liquid = Class.forName(P + "HnLiquidGlassMaterial")
        private val opt = Class.forName(P + "HnMaterialOpt")
        private val glassEx = Class.forName(P + "atomiceffect.GlassParamEx")
        private val blurEx = Class.forName(P + "atomiceffect.BlurParamEx")
        private val shapeEx = Class.forName(P + "atomiceffect.ShapeParamEx")
        private val shapeKind = Class.forName(P + "atomiceffect.ShapeParamEx\$Shape")
        private val window = Class.forName("com.hihonor.android.graphics.HnLiquidGlassWindowManger")
        val getSurface = window.getMethod("getSurfaceControl", View::class.java)
        val setWindow = window.getMethod("setWindowLiquidGlassEnable", SurfaceControl::class.java, bool, liquid)
        val setMaterials = Class.forName(P + "HnMaterialManager")
            .getMethod("setHnMaterials", View::class.java, Arrays.newInstance(materialBase, 0).javaClass, opt)

        fun material(box: RectF, corner: Float, lens: Lens?): Any {
            val blur = blurEx.getConstructor(float, float, float, int).newInstance(0f, 1f, 2f, 2)
            val glass = glassEx.getConstructor(int, float, float).newInstance(0xFFFFFF, 0f, lens?.refraction ?: 1f)
            fun set(name: String, v: Float?) = glassEx.getMethod(name, float).invoke(glass, v ?: 0f)
            set("setDepth", lens?.depth)
            set("setThickness", lens?.thickness)
            set("setDispersion", lens?.dispersion)
            val shape = shapeEx.getConstructor(shapeKind, float, RectF::class.java)
                .newInstance(shapeKind.getField("RRect").get(null), corner, box)
            shapeEx.getMethod("setAlpha", float).invoke(shape, 1f)
            return liquid.getConstructor().newInstance().also {
                liquid.getMethod("setBlurParamEx", blurEx).invoke(it, blur)
                liquid.getMethod("setGlassParamEx", glassEx).invoke(it, glass)
                liquid.getMethod("setShapeParamEx", shapeEx).invoke(it, shape)
            }
        }

        fun options(): Any = opt.getConstructor().newInstance().also {
            opt.getMethod("setClearBackground", bool).invoke(it, false)
            opt.getMethod("setLayer", bool).invoke(it, true)
            opt.getMethod("setLayerBackdrop", bool).invoke(it, true)
        }
    }

    companion object {
        const val UNTRIED = 0
        const val OK = 1
        const val FAILED = 2
        private const val TOO_SLOW_MS = 150L
        private const val MAX_SLOW = 3
        private var slow = 0

        /** Accepted by the phone is all this can know; whether the glass shows only the eye can tell. */
        var state = UNTRIED
            private set
        var failure = ""
            private set
    }
}
