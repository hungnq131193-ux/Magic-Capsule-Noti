package com.horigin.app.sources

import android.content.Intent
import android.os.BatteryManager
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the phone's own battery broadcast says while a charger is plugged in. */
internal object ChargeSource {
    data class Charge(
        val level: Int,
        /** False = plugged in, but the phone holds charging back (heat, battery care). */
        val charging: Boolean,
        val full: Boolean,
        /** Tenths of a degree; it is the battery, not the whole phone. */
        val temp: Int,
        /** Null when the phone gives no estimate. */
        val minutesLeft: Int?,
    ) {
        val degrees: Int get() = (temp / 10f).roundToInt()
    }

    enum class Event { PLUGGED, FULL, HOT }

    const val HOT = 450
    private const val COOL = 420

    private val _current = MutableStateFlow<Charge?>(null)

    /** Null when no charger is plugged in or the feature is off. */
    val current: StateFlow<Charge?> = _current

    private var hot = false
    private var primed = false

    fun clear() {
        _current.value = null
        hot = false
        primed = false
    }

    fun read(i: Intent, chargeTimeMs: Long): Charge? {
        if (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == 0) return null
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        if (level < 0 || scale <= 0) return null
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val percent = level * 100 / scale
        return Charge(
            level = percent,
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING,
            full = status == BatteryManager.BATTERY_STATUS_FULL || percent >= 100,
            temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0),
            minutesLeft = chargeTimeMs.takeIf { it > 0 }?.let { ((it + 59_999) / 60_000).toInt() },
        )
    }

    /** Takes the newest state and returns what is worth telling. The first one after switching on only sets the start. */
    fun update(next: Charge?): Event? {
        val prev = _current.value
        _current.value = next
        val first = !primed
        primed = true
        if (next == null) {
            hot = false
            return null
        }
        val heated = !hot && next.temp >= HOT
        if (heated) hot = true else if (next.temp < COOL) hot = false
        return when {
            heated -> Event.HOT
            first -> null
            prev == null -> Event.PLUGGED
            next.full && !prev.full -> Event.FULL
            else -> null
        }
    }
}
