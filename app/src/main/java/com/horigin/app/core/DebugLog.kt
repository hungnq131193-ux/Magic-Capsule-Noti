package com.horigin.app.core

import android.util.Log

/** Log for a cable, off unless `setprop log.tag.HOrigin DEBUG`. The text is not even put together while it is off. */
object DebugLog {
    const val TAG = "HOrigin"

    inline fun log(category: String, message: () -> String) {
        if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, "$category: ${message()}")
    }
}
