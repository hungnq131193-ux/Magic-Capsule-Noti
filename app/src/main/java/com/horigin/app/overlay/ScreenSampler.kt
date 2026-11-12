package com.horigin.app.overlay

import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import com.horigin.app.core.DebugLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Reads how bright the screen really is next to the island, from a tiny (1/8 size) copy of the
 * screen given by the user's "screen capture" consent. Only the status bar band beside the island
 * is looked at, reduced to one light/dark answer; frames are never stored, saved or sent.
 */
class ScreenSampler(
    private val projection: MediaProjection,
    private val screenW: Int,
    private val screenH: Int,
    private val densityDpi: Int,
    private val geometry: () -> Geometry,
    private val onStopped: () -> Unit,
) {
    private val thread = HandlerThread("HOriginSampler").apply { start() }
    private val handler = Handler(thread.looper)
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var stopped = false

    private val callback = object : MediaProjection.Callback() {
        override fun onStop() {
            DebugLog.log("Sampler", "screen capture stopped by the system")
            handler.post { release() }
            onStopped()
        }
    }

    fun start(): Boolean = try {
        projection.registerCallback(callback, handler)
        val w = (screenW / SCALE).coerceAtLeast(16)
        val h = (screenH / SCALE).coerceAtLeast(16)
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        reader = r
        display = projection.createVirtualDisplay(
            "HOriginSampler", w, h, (densityDpi / SCALE).coerceAtLeast(1),
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, handler,
        )
        handler.post(tick)
        DebugLog.log("Sampler", "started ${w}x$h")
        true
    } catch (e: Exception) {
        DebugLog.log("Sampler", "start failed: ${e.javaClass.simpleName}")
        release()
        false
    }

    fun stop() {
        handler.post {
            release()
            try {
                projection.unregisterCallback(callback)
                projection.stop()
            } catch (e: Exception) {
                // Already stopped.
            }
        }
        thread.quitSafely()
    }

    private val tick = object : Runnable {
        override fun run() {
            if (stopped) return
            sample()
            handler.postDelayed(this, INTERVAL_MS)
        }
    }

    private fun release() {
        stopped = true
        handler.removeCallbacksAndMessages(null)
        try {
            display?.release()
        } catch (e: Exception) {
            // Ignore.
        }
        display = null
        try {
            reader?.close()
        } catch (e: Exception) {
            // Ignore.
        }
        reader = null
        _light.value = null
    }

    private fun sample() {
        val r = reader ?: return
        val image = try {
            r.acquireLatestImage()
        } catch (e: Exception) {
            null
        } ?: return
        try {
            val geo = geometry()
            if (geo.landscape || !com.horigin.app.core.IslandManager.screenOn.value || geo.screenWPx <= 0) return
            val plane = image.planes[0]
            val buf = plane.buffer
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride
            val w = image.width
            val h = image.height
            // Band of the status bar, left and right of the island (the island and its side bubble
            // are drawn by this app and must not be counted).
            val bandTop = 0
            val bandBottom = (geo.statusBarPx / SCALE).coerceIn(2, h)
            val centre = (geo.screenWPx / 2 + geo.xPx) / SCALE
            val keepOut = (geo.wPx / 2 + geo.hPx * 2) / SCALE + 4
            val lums = ArrayList<Float>(256)
            var y = bandTop
            while (y < bandBottom) {
                var x = 0
                while (x < w) {
                    if (x < centre - keepOut || x > centre + keepOut) {
                        val i = y * rowStride + x * pixelStride
                        if (i + 2 < buf.limit()) {
                            val rr = buf.get(i).toInt() and 0xFF
                            val gg = buf.get(i + 1).toInt() and 0xFF
                            val bb = buf.get(i + 2).toInt() and 0xFF
                            lums.add((0.2126f * rr + 0.7152f * gg + 0.0722f * bb) / 255f)
                        }
                    }
                    x += 2
                }
                y += 1
            }
            if (lums.isNotEmpty()) {
                lums.sort()
                // Median: the status bar's own clock and icons are thin and do not move it.
                val median = lums[lums.size / 2]
                val prev = _light.value
                // Hysteresis so mid-grey backgrounds do not flicker.
                val light = when {
                    median > 0.62f -> true
                    median < 0.42f -> false
                    else -> prev ?: (median > 0.5f)
                }
                if (prev != light) _light.value = light
            }
        } catch (e: Exception) {
            DebugLog.log("Sampler", "sample failed: ${e.javaClass.simpleName}")
        } finally {
            image.close()
        }
    }

    companion object {
        private const val SCALE = 8
        private const val INTERVAL_MS = 400L

        private val _light = MutableStateFlow<Boolean?>(null)

        /** Measured brightness next to the island; null while not measuring. */
        val light: StateFlow<Boolean?> = _light
    }
}
