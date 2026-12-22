package com.horigin.app.capsule

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.os.Build
import android.os.Bundle
import androidx.core.content.IntentCompat
import com.horigin.app.core.DebugLog

/**
 * Invisible step between a tap on the capsule and the source app. A notification of Magic Capsule Noti cannot
 * reliably fire another app's PendingIntent from the background on Android 14+, so the tap opens this
 * activity first; while it is in front it may start the source app's own intent.
 */
class CapsuleOpenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CapsuleMirror.onOpened(this)
        val source = IntentCompat.getParcelableExtra(intent, EXTRA_INTENT, PendingIntent::class.java)
        val pkg = intent.getStringExtra(EXTRA_PACKAGE)
        if (source == null || !send(source)) openApp(pkg)
        finish()
    }

    @Suppress("DEPRECATION")
    private fun send(source: PendingIntent): Boolean = try {
        if (Build.VERSION.SDK_INT >= 34) {
            val mode = if (Build.VERSION.SDK_INT >= 36) {
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
            } else {
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            }
            val options = ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(mode)
            source.send(this, 0, null, null, null, null, options.toBundle())
        } else {
            source.send()
        }
        DebugLog.log("Capsule", "tap: source intent sent")
        true
    } catch (e: PendingIntent.CanceledException) {
        DebugLog.log("Capsule", "tap: source intent cancelled")
        false
    } catch (e: RuntimeException) {
        DebugLog.log("Capsule", "tap: source intent failed ${e.javaClass.simpleName}")
        false
    }

    private fun openApp(pkg: String?) {
        if (pkg.isNullOrEmpty()) return
        try {
            val launch = packageManager.getLaunchIntentForPackage(pkg) ?: return
            startActivity(launch)
            DebugLog.log("Capsule", "tap: app launched")
        } catch (e: RuntimeException) {
            DebugLog.log("Capsule", "tap: launch failed ${e.javaClass.simpleName}")
        }
    }

    companion object {
        const val EXTRA_INTENT = "com.horigin.app.capsule.SOURCE_INTENT"
        const val EXTRA_PACKAGE = "com.horigin.app.capsule.SOURCE_PACKAGE"
    }
}
