package com.horigin.app.overlay

import android.content.Context
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.horigin.app.core.DebugLog

/**
 * Knows whether some app is using a camera. The system tells this to any app without a permission: only that a
 * camera is taken, not by whom, and never a picture. Main thread only.
 */
object CameraWatch {
    /** Face unlock takes the camera for a moment; only longer use counts. */
    private const val SETTLE_MS = 2_500L

    private val takenAt = HashMap<String, Long>()
    private var manager: CameraManager? = null

    private val callback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraUnavailable(cameraId: String) {
            takenAt.putIfAbsent(cameraId, SystemClock.elapsedRealtime())
        }

        override fun onCameraAvailable(cameraId: String) {
            takenAt.remove(cameraId)
        }
    }

    fun watch(context: Context, on: Boolean) {
        if (on == (manager != null)) return
        try {
            if (on) {
                val m = context.applicationContext.getSystemService(CameraManager::class.java) ?: return
                m.registerAvailabilityCallback(callback, Handler(Looper.getMainLooper()))
                manager = m
            } else {
                manager?.unregisterAvailabilityCallback(callback)
                manager = null
                takenAt.clear()
            }
        } catch (e: RuntimeException) {
            DebugLog.log("Camera") { "watch failed: ${e.javaClass.simpleName}" }
        }
    }

    val busy: Boolean get() = isBusy(takenAt.values, SystemClock.elapsedRealtime())

    fun isBusy(taken: Collection<Long>, now: Long): Boolean = taken.any { now - it >= SETTLE_MS }
}
