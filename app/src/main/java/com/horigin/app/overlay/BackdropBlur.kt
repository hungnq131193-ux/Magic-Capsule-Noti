package com.horigin.app.overlay

import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.view.View
import android.view.WindowManager
import androidx.annotation.RequiresApi
import com.horigin.app.core.DebugLog
import java.lang.reflect.Method
import kotlin.math.roundToInt
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * The system's blur of whatever is behind the window, cut to a moving rounded box
 * (`BackgroundBlurDrawable`). The public API only blurs behind a whole Dialog window, and that window
 * failed on the user's phone, so the drawable is reached by reflection. Any failure means no blur.
 */
@RequiresApi(33)
class BackdropBlur private constructor(private val drawable: Drawable, private val setCorner: Method) {
    private var corner = -1f

    fun draw(canvas: Canvas, f: DropFrame) {
        // The blur knows nothing of the bulge and the thread; the glass tint covers those alone.
        drawable.setBounds(f.left.roundToInt() + 1, f.top.roundToInt() + 1, f.right.roundToInt() - 1, f.bottom.roundToInt() - 1)
        if (f.corner != corner) {
            corner = f.corner
            setCorner.invoke(drawable, corner)
        }
        drawable.draw(canvas)
    }

    companion object {
        private val opened by lazy {
            runCatching { HiddenApiBypass.addHiddenApiExemptions("Landroid/view/", "Lcom/android/internal/graphics/drawable/", "Lcom/hihonor/") }
                .getOrDefault(false)
        }

        /** Null when the phone has blur switched off (battery saver) or does not offer it. [view] must be attached. */
        fun of(view: View, radiusPx: Int): BackdropBlur? = try {
            if (!view.context.getSystemService(WindowManager::class.java).isCrossWindowBlurEnabled) {
                null
            } else {
                opened
                val root = View::class.java.getDeclaredMethod("getViewRootImpl").apply { isAccessible = true }.invoke(view)!!
                val d = root.javaClass.getDeclaredMethod("createBackgroundBlurDrawable").apply { isAccessible = true }.invoke(root) as Drawable
                fun setter(name: String, type: Class<*>) = d.javaClass.getDeclaredMethod(name, type).apply { isAccessible = true }
                setter("setBlurRadius", Int::class.java).invoke(d, radiusPx)
                BackdropBlur(d, setter("setCornerRadius", Float::class.java))
            }
        } catch (e: Throwable) { // Errors too: the library reaches into the runtime.
            DebugLog.log("Drop") { "no blur: ${e.javaClass.simpleName}" }
            null
        }
    }
}
