package com.horigin.app.core

import android.app.ActivityManager
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Debug log kept in a private file, so it survives the process being killed. Callers must never
 * pass notification content (titles, texts, sender names); app package names, component states and
 * error class names are fine.
 */
object DebugLog {
    private const val MAX_BYTES = 1_000_000L
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val io = Executors.newSingleThreadExecutor()

    @Volatile
    private var dir: File? = null

    private fun current(d: File) = File(d, "current.txt")
    private fun previous(d: File) = File(d, "previous.txt")

    fun init(context: Context) {
        dir = File(context.filesDir, "log").apply { mkdirs() }
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            // Class names and code positions only: an exception message could quote a notification.
            val chain = generateSequence(e) { it.cause }.take(4)
            log("Crash", chain.joinToString(" <- ") { it.javaClass.name + it.stackTrace.take(8).joinToString("") { f -> " @$f" } })
            flush()
            system?.uncaughtException(thread, e)
        }
        log("App", "process start ${buildInfo(context)}")
        logLastExits(context)
    }

    fun log(tag: String, message: String) {
        android.util.Log.d("HOrigin", "$tag: $message")
        val at = System.currentTimeMillis()
        io.execute {
            val d = dir ?: return@execute
            try {
                val file = current(d)
                if (file.length() > MAX_BYTES) file.renameTo(previous(d))
                file.appendText("${fmt.format(Date(at))} $tag: $message\n")
            } catch (_: java.io.IOException) {
                // A full disk must not break the capsule.
            }
        }
    }

    /** Waits until everything logged so far is in the file. */
    private fun flush() {
        try {
            io.submit {}.get(2, java.util.concurrent.TimeUnit.SECONDS)
        } catch (_: Exception) {
            // Share what is there.
        }
    }

    fun dump(): String {
        flush()
        val d = dir ?: return ""
        return listOf(previous(d), current(d)).filter { it.exists() }.joinToString("") { it.readText() }
    }

    /** Opens the share sheet with the whole log as one text file. */
    fun share(context: Context) {
        val d = dir ?: return
        val file = File(d, "H-Origin-log.txt")
        file.writeText(buildInfo(context) + "\n" + dump())
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.log", file)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri("", uri)
        context.startActivity(Intent.createChooser(send, null))
    }

    private fun buildInfo(context: Context): String {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return "H Origin ${info.versionName} (${info.longVersionCode}) | ${Build.MANUFACTURER} ${Build.MODEL} | " +
            "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) | ${Build.DISPLAY}"
    }

    /** Tells whether the phone has been killing this app, and why. */
    private fun logLastExits(context: Context) {
        try {
            context.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(context.packageName, 0, 5)
                .forEach {
                    log("App", "earlier exit at ${SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(it.timestamp))} " +
                        "reason=${it.reason} importance=${it.importance} ${it.description.orEmpty().take(120)}")
                }
        } catch (_: RuntimeException) {
            // Optional information.
        }
    }
}
