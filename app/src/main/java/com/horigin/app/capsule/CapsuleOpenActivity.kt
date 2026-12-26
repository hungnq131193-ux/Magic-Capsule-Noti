package com.horigin.app.capsule

import android.app.Activity
import android.app.PendingIntent
import android.os.Bundle
import androidx.core.content.IntentCompat
import com.horigin.app.core.DebugLog
import com.horigin.app.overlay.DropCard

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
        if (!DropCard.sendFrom(this, source, null)) openApp(pkg)
        finish()
    }

    private fun openApp(pkg: String?) {
        if (pkg.isNullOrEmpty()) return
        try {
            val launch = packageManager.getLaunchIntentForPackage(pkg) ?: return
            startActivity(launch)
            DebugLog.log("Capsule") { "tap: app launched" }
        } catch (e: RuntimeException) {
            DebugLog.log("Capsule") { "tap: launch failed ${e.javaClass.simpleName}" }
        }
    }

    companion object {
        const val EXTRA_INTENT = "com.horigin.app.capsule.SOURCE_INTENT"
        const val EXTRA_PACKAGE = "com.horigin.app.capsule.SOURCE_PACKAGE"
    }
}
