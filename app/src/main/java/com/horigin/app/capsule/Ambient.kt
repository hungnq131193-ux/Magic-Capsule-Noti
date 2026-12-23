package com.horigin.app.capsule

import android.content.Context
import com.horigin.app.R
import com.horigin.app.sources.ChargeSource
import com.horigin.app.sources.Lunar
import com.horigin.app.sources.WeatherSource
import java.time.LocalDate

/**
 * The lines that take turns on the capsule when nothing else is on it: weather, lunar date, charging.
 * One line per [WeatherSource.REFRESH_MS]; after a full round the capsule may rest.
 */
internal object Ambient {
    class Line(val emoji: String, val title: String, val details: String, val chip: String?, val countdownTo: Long = 0L)

    enum class LunarNote { NONE, FIRST, FULL_MOON, FIRST_TOMORROW, FULL_MOON_TOMORROW }

    private val STEMS = listOf("Giáp", "Ất", "Bính", "Đinh", "Mậu", "Kỷ", "Canh", "Tân", "Nhâm", "Quý")
    private val BRANCHES = listOf("Tý", "Sửu", "Dần", "Mão", "Thìn", "Tỵ", "Ngọ", "Mùi", "Thân", "Dậu", "Tuất", "Hợi")

    /** Julian day of 1970-01-01. */
    private const val EPOCH_JD = 2_440_588L

    /** Which of [count] lines is up at tick [step], or null while the capsule rests for [rest] ticks. */
    fun turn(step: Int, count: Int, rest: Int): Int? =
        if (count <= 0) null else (step % (count + rest)).takeIf { it < count }

    fun lines(context: Context, weather: WeatherSource.Weather?, lunarOf: LocalDate?, charge: ChargeSource.Charge?): List<Line> {
        val sky = weather?.let { weatherLines(context, it) }.orEmpty()
        // Rain within two hours keeps the capsule for itself: the system counts the minutes on it.
        sky.firstOrNull { it.countdownTo > 0L }?.let { return listOf(it) }
        return listOfNotNull(charge?.let { chargeLine(context, it) }) + sky + listOfNotNull(lunarOf?.let { lunarLine(context, it) })
    }

    private fun weatherLines(context: Context, w: WeatherSource.Weather): List<Line> {
        val label = context.getString(WeatherSource.label(w.code))
        val rainAt = w.rainAtMs.takeIf { it - System.currentTimeMillis() >= 60_000L } ?: 0L
        val details = listOfNotNull(
            context.getString(R.string.weather_feels, w.feelsC),
            w.rainInHours?.let { context.getString(R.string.weather_rain_warning, maxOf(it, 1), w.rainProbability) }
                ?: context.getString(R.string.weather_humidity, w.humidity),
            w.aqi?.let { "AQI $it" },
            if (w.isDay) "UV ${w.uv}" else null,
        ).joinToString(" • ")
        fun line(emoji: String, chip: String?, head: String?, countdownTo: Long = 0L) =
            Line(emoji, listOfNotNull(head, "${w.tempC}°C $label", w.place).joinToString(" · "), details, chip, countdownTo)
        if (rainAt > 0L) return listOf(line("🌧️", null, context.getString(R.string.weather_rain_soon), rainAt))
        // Bad air and strong sun take turns with the temperature (Hà Nội AQI is often > 150).
        return listOfNotNull(
            line(WeatherSource.emoji(w), "${w.tempC}° $label", null),
            w.aqi?.takeIf { it >= WeatherSource.AQI_ALERT }?.let { line("😷", "AQI $it", context.getString(R.string.weather_aqi_bad, it)) },
            w.uv.takeIf { w.isDay && it >= WeatherSource.UV_ALERT }?.let { line("🕶️", "UV $it", context.getString(R.string.weather_uv_high, it)) },
        )
    }

    fun lunarNote(today: Lunar.LDate, tomorrow: Lunar.LDate): LunarNote = when {
        today.day == 1 -> LunarNote.FIRST
        today.day == 15 -> LunarNote.FULL_MOON
        tomorrow.day == 1 -> LunarNote.FIRST_TOMORROW
        tomorrow.day == 15 -> LunarNote.FULL_MOON_TOMORROW
        else -> LunarNote.NONE
    }

    /** Can chi of the day, e.g. "Giáp Tý". */
    fun dayName(date: LocalDate): String {
        val jd = date.toEpochDay() + EPOCH_JD
        return STEMS[Math.floorMod(jd + 9, 10L).toInt()] + " " + BRANCHES[Math.floorMod(jd + 1, 12L).toInt()]
    }

    /** Can chi of a lunar year, e.g. "Bính Ngọ" for 2026. */
    fun yearName(year: Int): String = STEMS[Math.floorMod(year + 6, 10)] + " " + BRANCHES[Math.floorMod(year + 8, 12)]

    private fun lunarLine(context: Context, date: LocalDate): Line {
        val today = Lunar.of(date)
        val next = Lunar.of(date.plusDays(1))
        val note = lunarNote(today, next)
        // The chip has room for about seven characters.
        val chip = when (note) {
            LunarNote.FULL_MOON -> context.getString(R.string.lunar_chip_full, today.month)
            LunarNote.FULL_MOON_TOMORROW -> context.getString(R.string.lunar_chip_full_tomorrow)
            LunarNote.FIRST_TOMORROW -> context.getString(R.string.lunar_chip_first_tomorrow, next.month)
            else -> context.getString(R.string.lunar_chip, today.day, today.month)
        }
        val head = when (note) {
            LunarNote.FULL_MOON -> context.getString(R.string.lunar_full, monthName(context, today))
            LunarNote.FULL_MOON_TOMORROW -> context.getString(R.string.lunar_full_tomorrow, monthName(context, next))
            LunarNote.FIRST_TOMORROW -> context.getString(R.string.lunar_first_tomorrow, monthName(context, next))
            else -> lunarDate(context, today).replaceFirstChar(Char::uppercase)
        }
        val moon = when (note) {
            LunarNote.FULL_MOON, LunarNote.FULL_MOON_TOMORROW -> "🌕"
            LunarNote.FIRST, LunarNote.FIRST_TOMORROW -> "🌑"
            LunarNote.NONE -> "🌙"
        }
        val names = context.getString(R.string.lunar_names, dayName(date), yearName(today.year))
        val details = if (note == LunarNote.NONE || note == LunarNote.FIRST) names else "${lunarDate(context, today)} • $names"
        return Line(moon, head, details, chip)
    }

    /** "mùng 5 tháng Chạp âm lịch"; also the line under the switch in the settings. */
    fun lunarDate(context: Context, d: Lunar.LDate): String =
        context.getString(if (d.day <= 10) R.string.lunar_date_early else R.string.lunar_date, d.day, monthName(context, d))

    private fun monthName(context: Context, d: Lunar.LDate): String {
        val name = when (d.month) {
            1 -> context.getString(R.string.lunar_month_first)
            12 -> context.getString(R.string.lunar_month_last)
            else -> d.month.toString()
        }
        return if (d.leap) context.getString(R.string.lunar_month_leap, name) else name
    }

    fun chargeLine(context: Context, c: ChargeSource.Charge): Line {
        val state = when {
            c.full -> R.string.charge_full
            c.charging -> R.string.charge_on
            else -> R.string.charge_held
        }
        return Line(
            emoji = if (c.temp >= ChargeSource.HOT) "🔥" else "⚡",
            title = context.getString(state, c.level),
            details = listOfNotNull(
                context.getString(R.string.charge_temp, c.degrees),
                c.minutesLeft?.takeIf { c.charging && !c.full }?.let { context.getString(R.string.charge_left, durationText(context, it)) },
            ).joinToString(" • "),
            chip = "${c.level}%",
        )
    }

    private fun durationText(context: Context, minutes: Int): String =
        if (minutes < 60) context.getString(R.string.duration_minutes, minutes)
        else context.getString(R.string.duration_hours, minutes / 60, minutes % 60)
}
