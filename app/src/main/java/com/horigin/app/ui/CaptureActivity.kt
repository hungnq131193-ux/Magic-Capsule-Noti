package com.horigin.app.ui

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.overlay.OverlayService

/** Invisible activity that asks the system for screen capture consent and hands it to the service. */
class CaptureActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            // Whole screen only: a single-app capture could not see what is behind the island.
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST)
        } catch (e: Exception) {
            DebugLog.log("Sampler", "consent screen failed: ${e.javaClass.simpleName}")
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST) {
            if (resultCode == RESULT_OK && data != null) {
                AppSettings.edit { copy(exactColor = true) }
                OverlayService.startCapture(this, resultCode, data)
            } else {
                DebugLog.log("Sampler", "consent refused")
                AppSettings.edit { copy(exactColor = false) }
            }
        }
        finish()
    }

    companion object {
        private const val REQUEST = 7
    }
}
