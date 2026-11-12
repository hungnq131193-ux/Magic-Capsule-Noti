package com.horigin.app.sources

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import java.io.File

/** Static and live facts about the phone for the home screen. Nothing here needs a permission. */
object DeviceInfo {
    data class Battery(
        val percent: Int,
        val charging: Boolean,
        val temperatureC: Float?,
        val voltageV: Float?,
        val health: Int,
        /** Absolute battery power in watts, when the device reports the current; else null. */
        val powerW: Float?,
    )

    val model: String get() = "${Build.MANUFACTURER} ${Build.MODEL}"
    val device: String get() = Build.DEVICE
    val android: String get() = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
    val abi: String get() = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
    val cores: Int get() = Runtime.getRuntime().availableProcessors()

    /** Vendor ROM version when a known property exists, otherwise the build display id. */
    val rom: String by lazy {
        val keys = listOf(
            "ro.vivo.os.build.display.id",
            "ro.vivo.os.version",
            "ro.mi.os.version.name",
            "ro.miui.ui.version.name",
            "ro.build.version.oplusrom",
            "ro.build.version.opporom",
        )
        keys.firstNotNullOfOrNull { systemProperty(it) } ?: Build.DISPLAY
    }

    val cpu: String by lazy {
        val soc = if (Build.VERSION.SDK_INT >= 31) {
            listOf(Build.SOC_MANUFACTURER, Build.SOC_MODEL)
                .filter { it.isNotBlank() && it != Build.UNKNOWN }
                .joinToString(" ")
        } else {
            ""
        }
        soc.ifBlank { cpuInfoHardware() ?: Build.HARDWARE }
    }

    /** Used and total bytes of internal storage. */
    fun storage(): Pair<Long, Long> = try {
        val stat = StatFs(Environment.getDataDirectory().path)
        (stat.totalBytes - stat.availableBytes) to stat.totalBytes
    } catch (e: RuntimeException) {
        0L to 0L
    }

    fun battery(context: Context): Battery {
        val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val temp = i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val volt = i?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        return Battery(
            percent = if (level >= 0 && scale > 0) level * 100 / scale else 0,
            charging = (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0,
            temperatureC = if (temp != Int.MIN_VALUE) temp / 10f else null,
            voltageV = if (volt > 0) volt / 1000f else null,
            health = i?.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN)
                ?: BatteryManager.BATTERY_HEALTH_UNKNOWN,
            powerW = powerWatts(context, volt),
        )
    }

    /** |current| x voltage. Vendors report the current in uA (standard) or mA; the sign is not reliable. */
    private fun powerWatts(context: Context, milliVolts: Int): Float? {
        if (milliVolts <= 0) return null
        val raw = try {
            context.getSystemService(BatteryManager::class.java)
                .getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        } catch (e: RuntimeException) {
            return null
        }
        if (raw == 0 || raw == Int.MIN_VALUE) return null
        val magnitude = kotlin.math.abs(raw.toLong())
        val microAmps = if (magnitude < 20_000) magnitude * 1000 else magnitude
        val watts = microAmps / 1_000_000f * (milliVolts / 1000f)
        return watts.takeIf { it in 0.01f..200f }
    }

    @SuppressLint("PrivateApi") // Best effort only; any failure falls back to Build.DISPLAY.
    private fun systemProperty(key: String): String? = try {
        val cls = Class.forName("android.os.SystemProperties")
        val value = cls.getMethod("get", String::class.java).invoke(null, key) as? String
        value?.trim()?.takeIf { it.isNotEmpty() }
    } catch (e: Exception) {
        null
    }

    private fun cpuInfoHardware(): String? = try {
        File("/proc/cpuinfo").useLines { lines ->
            lines.firstOrNull { it.startsWith("Hardware") || it.startsWith("model name") }
                ?.substringAfter(':')?.trim()?.takeIf { it.isNotEmpty() }
        }
    } catch (e: Exception) {
        null
    }
}
