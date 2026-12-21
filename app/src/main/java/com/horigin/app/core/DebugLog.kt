package com.horigin.app.core

import android.content.Context
import android.util.Log
import java.io.File

/**
 * Lightweight zero-disk diagnostic logger. Earlier test builds wrote to `filesDir/log`; `init`
 * cleans up any leftover log files once so no disk I/O runs during notification handling.
 */
object DebugLog {
    private const val LOG_TAG = "HOrigin"

    fun init(context: Context) {
        runCatching {
            File(context.filesDir, "log").takeIf { it.exists() }?.deleteRecursively()
        }
    }

    fun log(category: String, message: String) {
        if (Log.isLoggable(LOG_TAG, Log.DEBUG)) {
            Log.d(LOG_TAG, "$category: $message")
        }
    }
}
