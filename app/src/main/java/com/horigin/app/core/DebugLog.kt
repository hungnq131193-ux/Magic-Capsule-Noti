package com.horigin.app.core

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Small in-memory log for the "copy debug log" button. Callers must never pass notification
 * content (titles, texts, sender names) here; only component states and error class names.
 */
object DebugLog {
    private const val MAX = 200
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun log(tag: String, message: String) {
        if (lines.size >= MAX) lines.removeFirst()
        lines.addLast("${fmt.format(Date())} $tag: $message")
        android.util.Log.d("HOrigin", "$tag: $message")
    }

    @Synchronized
    fun dump(): String = lines.joinToString("\n")
}
