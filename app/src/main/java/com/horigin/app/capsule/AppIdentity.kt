package com.horigin.app.capsule

import android.app.Notification
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.media.ThumbnailUtils
import android.os.Process
import android.os.UserHandle
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import com.horigin.app.sources.NotifListener

/** Name, logo and accent colour of other apps, cached. */
object AppIdentity {
    const val ICON_PX = 192

    /** Cached full-bleed 192x192 app logo + dominant accent colour per `pkg|user`. */
    private val logoCache = LruCache<String, Pair<Bitmap, Int>>(32)

    /** App names per `pkg|user|language`: a download posts many times a second and each lookup asks the system. */
    private val labelCache = LruCache<String, String>(64)

    private fun resolveVerifiedAppInfo(
        context: Context,
        pkg: String,
        n: Notification?,
        user: UserHandle?,
    ): ApplicationInfo? {
        val pm = context.packageManager
        try {
            return pm.getApplicationInfo(pkg, 0)
        } catch (_: Exception) {
        }
        if (user != null) {
            try {
                val la = context.getSystemService(LauncherApps::class.java)
                val info = la?.getApplicationInfo(pkg, 0, user)
                if (info != null && CapsulePolicy.isMatchingAppInfo(pkg, info.packageName)) return info
            } catch (_: Exception) {
            }
        }
        return NotifListener.extractAppInfo(n, pkg) ?: NotifListener.cachedAppInfo(pkg)?.takeIf {
            CapsulePolicy.isMatchingAppInfo(pkg, it.packageName)
        }
    }

    fun resolveAppLabel(
        context: Context,
        pkg: String,
        n: Notification? = null,
        user: UserHandle? = null,
    ): String {
        val cacheKey = "$pkg|${user?.hashCode() ?: 0}|${context.resources.configuration.locales[0]}"
        labelCache.get(cacheKey)?.let { return it }
        val pm = context.packageManager
        val info = resolveVerifiedAppInfo(context, pkg, n, user)
        if (info != null) {
            try {
                val label = info.loadLabel(pm).toString().trim()
                if (label.isNotEmpty()) {
                    labelCache.put(cacheKey, label)
                    return label
                }
            } catch (_: Exception) {
            }
        }
        return ""
    }

    /**
     * Resolves the source app's full-color launcher logo as a crisp, full-bleed 192x192 ARGB_8888
     * Bitmap (transparent outer padding stripped so the logo fills the island slot cleanly).
     */
    fun resolveAppLogo(
        context: Context,
        pkg: String,
        n: Notification? = null,
        user: UserHandle? = null,
    ): Bitmap = resolveAppLogoAndAccent(context, pkg, n, user).first

    fun resolveAppLogoAndAccent(
        context: Context,
        pkg: String,
        n: Notification? = null,
        user: UserHandle? = null,
    ): Pair<Bitmap, Int> {
        val cacheKey = "$pkg|${user?.hashCode() ?: 0}"
        logoCache.get(cacheKey)?.let { cached ->
            if (!cached.first.isRecycled) return cached
        }
        val pm = context.packageManager
        val verified = resolveVerifiedAppInfo(context, pkg, n, user)
        var cacheable = true
        val bmp = drawableToLogoBitmap(pm, safePkgIcon(pm, pkg), user)
            ?: drawableToLogoBitmap(pm, verified?.let { safeLoadIcon(pm, it) }, user)
            ?: run {
                cacheable = false
                iconToBitmap(context, n?.getLargeIcon())?.let(::trimAndRoundLogo)
                    ?: iconToBitmap(context, n?.smallIcon)?.let(::trimContentMargin)
                    ?: drawableToLogoBitmap(pm, safePkgIcon(pm, context.packageName), null)
                    ?: Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
            }
        val pair = bmp to CapsuleArt.accent(bmp, BRAND_COLOR)
        if (cacheable) logoCache.put(cacheKey, pair)
        return pair
    }

    private fun safeLoadIcon(pm: PackageManager, info: ApplicationInfo): Drawable? =
        try {
            info.loadIcon(pm)
        } catch (_: Exception) {
            null
        }

    private fun safePkgIcon(pm: PackageManager, pkg: String): Drawable? = try {
        pm.getApplicationIcon(pkg)
    } catch (_: Exception) {
        null
    }

    private fun drawableToLogoBitmap(
        pm: PackageManager,
        raw: Drawable?,
        user: UserHandle?,
    ): Bitmap? {
        if (raw == null) return null
        return try {
            // Only a cloned / work app needs the system badge. Every real notification carries a user,
            // so testing for null here kept the enlarged path from ever running.
            val otherUser = user?.takeIf { it != Process.myUserHandle() }
            if (raw is AdaptiveIconDrawable && otherUser == null) return enlargedAdaptiveLogo(raw)
            val badged = if (otherUser != null) {
                try {
                    pm.getUserBadgedIcon(raw, otherUser)
                } catch (_: Exception) {
                    raw
                }
            } else {
                raw
            }
            val bmp = badged.toBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
            trimAndRoundLogo(bmp)
        } catch (_: Exception) {
            null
        }
    }

    private fun trimAndRoundLogo(src: Bitmap): Bitmap = roundIfOpaqueSquare(trimContentMargin(src))

    /** Strips transparent AND near-black outer frames so the visible emblem fills [ICON_PX] edge-to-edge. */
    private fun trimContentMargin(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        if (w < 16 || h < 16) return src
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val bounds = CapsuleLook.contentBounds(px, w, h, minAlpha = 24) ?: return src
        val bw = bounds[2] - bounds[0]
        val bh = bounds[3] - bounds[1]
        val span = maxOf(bw, bh)
        if (span <= 0 || span >= (minOf(w, h) * 96) / 100) return src
        // Cap zoom at 1.68x so thin marks are enlarged cleanly without pixelation.
        val targetSpan = maxOf(span.toFloat(), minOf(w, h) / 1.68f)
        val cx = (bounds[0] + bounds[2]) * 0.5f
        val cy = (bounds[1] + bounds[3]) * 0.5f
        val half = targetSpan * 0.5f
        val srcRect = RectF(cx - half, cy - half, cx + half, cy + half)
        val pad = 1.5f
        val dstRect = RectF(pad, pad, ICON_PX - pad, ICON_PX - pad)
        val out = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val matrix = Matrix().apply {
            setRectToRect(srcRect, dstRect, Matrix.ScaleToFit.CENTER)
        }
        canvas.drawBitmap(src, matrix, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /** Fills the whole square slot with the logo's background and zooms its symbol to 90% of it. */
    private fun enlargedAdaptiveLogo(raw: AdaptiveIconDrawable): Bitmap {
        // Adaptive layers are 108dp for a 72dp window: 25% hangs over on every side.
        val bleed = ICON_PX / 4
        fun layer(d: Drawable?): Bitmap = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888).also { bmp ->
            d?.setBounds(-bleed, -bleed, ICON_PX + bleed, ICON_PX + bleed)
            d?.draw(Canvas(bmp))
        }
        val out = layer(raw.background)
        val symbol = layer(raw.foreground)
        val px = IntArray(ICON_PX * ICON_PX)
        symbol.getPixels(px, 0, ICON_PX, 0, 0, ICON_PX, ICON_PX)
        val zoom = CapsuleLook.opaqueBounds(px, ICON_PX, ICON_PX, minAlpha = 96)
            ?.let { CapsuleLook.symbolZoom(it, ICON_PX) } ?: 1f
        // Redrawn from the drawable, not scaled as a bitmap, so vector symbols stay sharp.
        val canvas = Canvas(out)
        canvas.scale(zoom, zoom, ICON_PX / 2f, ICON_PX / 2f)
        raw.foreground?.draw(canvas)
        return roundIfOpaqueSquare(trimContentMargin(out))
    }

    fun iconToBitmap(context: Context, icon: Icon?): Bitmap? = try {
        icon?.loadDrawable(context)?.toBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
    } catch (_: Exception) {
        null
    }

    /** Rounds sharp opaque corners (22% squircle) while leaving shaped adaptive icons untouched. */
    fun roundIfOpaqueSquare(src: Bitmap): Bitmap {
        if (src.width < 8 || src.height < 8) return src
        val cornerAlpha = (src.getPixel(1, 1) ushr 24) and 0xFF
        if (cornerAlpha < 200) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        val r = src.width * 0.22f
        canvas.drawRoundRect(RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()), r, r, paint)
        return out
    }

    fun scaleBitmapSafe(src: Bitmap?, targetPx: Int = ICON_PX): Bitmap? {
        if (src == null || src.isRecycled || src.width <= 0 || src.height <= 0) return null
        return try {
            val argb = if (src.config == Bitmap.Config.ARGB_8888) src else src.copy(Bitmap.Config.ARGB_8888, false)
            // Cuts the middle out, so a wide video picture is not squeezed.
            if (argb == null) null else ThumbnailUtils.extractThumbnail(argb, targetPx, targetPx)
        } catch (_: Exception) {
            null
        }
    }
}
