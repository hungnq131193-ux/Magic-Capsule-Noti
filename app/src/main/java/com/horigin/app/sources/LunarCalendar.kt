package com.horigin.app.sources

import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin

/**
 * Vietnamese lunar calendar (âm lịch), computed on the phone with no network: the astronomical
 * method of Hồ Ngọc Đức, with new moons and solar terms taken at Vietnam time (UTC+7). That time
 * zone is what makes it differ from the Chinese calendar in some years (e.g. Tết 1985, 2007).
 */
object LunarCalendar {
    data class LunarDate(
        val day: Int,
        val month: Int,
        val year: Int,
        val leap: Boolean,
        /** Julian day number of the solar date, for the day's can chi. */
        val jd: Int,
        /** Length of this lunar month (29 or 30), for the moon phase. */
        val monthLength: Int,
    )

    private const val TZ = 7.0

    private val CAN = arrayOf("Giáp", "Ất", "Bính", "Đinh", "Mậu", "Kỷ", "Canh", "Tân", "Nhâm", "Quý")
    private val CHI = arrayOf("Tý", "Sửu", "Dần", "Mão", "Thìn", "Tỵ", "Ngọ", "Mùi", "Thân", "Dậu", "Tuất", "Hợi")

    fun jdFromDate(dd: Int, mm: Int, yy: Int): Int {
        val a = (14 - mm) / 12
        val y = yy + 4800 - a
        val m = mm + 12 * a - 3
        var jd = dd + (153 * m + 2) / 5 + 365 * y + y / 4 - y / 100 + y / 400 - 32045
        if (jd < 2299161) jd = dd + (153 * m + 2) / 5 + 365 * y + y / 4 - 32083
        return jd
    }

    private fun newMoon(k: Int): Double {
        val t = k / 1236.85
        val t2 = t * t
        val t3 = t2 * t
        val dr = PI / 180
        var jd1 = 2415020.75933 + 29.53058868 * k + 0.0001178 * t2 - 0.000000155 * t3
        jd1 += 0.00033 * sin((166.56 + 132.87 * t - 0.009173 * t2) * dr)
        val m = 359.2242 + 29.10535608 * k - 0.0000333 * t2 - 0.00000347 * t3
        val mpr = 306.0253 + 385.81691806 * k + 0.0107306 * t2 + 0.00001236 * t3
        val f = 21.2964 + 390.67050646 * k - 0.0016528 * t2 - 0.00000239 * t3
        var c1 = (0.1734 - 0.000393 * t) * sin(m * dr) + 0.0021 * sin(2 * dr * m)
        c1 -= 0.4068 * sin(mpr * dr) + 0.0161 * sin(dr * 2 * mpr)
        c1 -= 0.0004 * sin(dr * 3 * mpr)
        c1 += 0.0104 * sin(dr * 2 * f) - 0.0051 * sin(dr * (m + mpr))
        c1 -= 0.0074 * sin(dr * (m - mpr)) + 0.0004 * sin(dr * (2 * f + m))
        c1 -= 0.0004 * sin(dr * (2 * f - m)) - 0.0006 * sin(dr * (2 * f + mpr))
        c1 += 0.0010 * sin(dr * (2 * f - mpr)) + 0.0005 * sin(dr * (2 * mpr + m))
        val deltaT = if (t < -11) {
            0.001 + 0.000839 * t + 0.0002261 * t2 - 0.00000845 * t3 - 0.000000081 * t * t3
        } else {
            -0.000278 + 0.000265 * t + 0.000262 * t2
        }
        return jd1 + c1 - deltaT
    }

    private fun sunLongitude(jdn: Double): Double {
        val t = (jdn - 2451545.0) / 36525
        val t2 = t * t
        val dr = PI / 180
        val m = 357.52910 + 35999.05030 * t - 0.0001559 * t2 - 0.00000048 * t * t2
        val l0 = 280.46645 + 36000.76983 * t + 0.0003032 * t2
        var dl = (1.914600 - 0.004817 * t - 0.000014 * t2) * sin(dr * m)
        dl += (0.019993 - 0.000101 * t) * sin(dr * 2 * m) + 0.000290 * sin(dr * 3 * m)
        var l = (l0 + dl) * dr
        l -= PI * 2 * floor(l / (PI * 2))
        return l
    }

    private fun newMoonDay(k: Int): Int = floor(newMoon(k) + 0.5 + TZ / 24).toInt()

    private fun sunSector(dayNumber: Int): Int = floor(sunLongitude(dayNumber - 0.5 - TZ / 24) / PI * 6).toInt()

    /** Start of the lunar month 11 (the one holding the winter solstice) of solar year [yy]. */
    private fun lunarMonth11(yy: Int): Int {
        val off = jdFromDate(31, 12, yy) - 2415021
        val k = floor(off / 29.530588853).toInt()
        var nm = newMoonDay(k)
        if (sunSector(nm) >= 9) nm = newMoonDay(k - 1)
        return nm
    }

    private fun leapMonthOffset(a11: Int): Int {
        val k = floor((a11 - 2415021.076998695) / 29.530588853 + 0.5).toInt()
        var last: Int
        var i = 1
        var arc = sunSector(newMoonDay(k + i))
        do {
            last = arc
            i++
            arc = sunSector(newMoonDay(k + i))
        } while (arc != last && i < 14)
        return i - 1
    }

    fun fromSolar(dd: Int, mm: Int, yy: Int): LunarDate {
        val dayNumber = jdFromDate(dd, mm, yy)
        val k = floor((dayNumber - 2415021.076998695) / 29.530588853).toInt()
        var monthStart = newMoonDay(k + 1)
        if (monthStart > dayNumber) monthStart = newMoonDay(k)
        var a11 = lunarMonth11(yy)
        var b11 = a11
        var lunarYear: Int
        if (a11 >= monthStart) {
            lunarYear = yy
            a11 = lunarMonth11(yy - 1)
        } else {
            lunarYear = yy + 1
            b11 = lunarMonth11(yy + 1)
        }
        val lunarDay = dayNumber - monthStart + 1
        val diff = floor((monthStart - a11) / 29.0).toInt()
        var leap = false
        var lunarMonth = diff + 11
        if (b11 - a11 > 365) {
            val leapDiff = leapMonthOffset(a11)
            if (diff >= leapDiff) {
                lunarMonth = diff + 10
                if (diff == leapDiff) leap = true
            }
        }
        if (lunarMonth > 12) lunarMonth -= 12
        if (lunarMonth >= 11 && diff < 4) lunarYear -= 1
        // The next month starts at the next new moon after this one.
        val kStart = floor((monthStart - 2415021.076998695) / 29.530588853 + 0.5).toInt()
        val next = (kStart..kStart + 2).map { newMoonDay(it) }.first { it > monthStart }
        return LunarDate(lunarDay, lunarMonth, lunarYear, leap, dayNumber, next - monthStart)
    }

    fun yearName(year: Int): String = CAN[(year + 6) % 10] + " " + CHI[(year + 8) % 12]

    fun dayName(jd: Int): String = CAN[(jd + 9) % 10] + " " + CHI[(jd + 1) % 12]

    /** Can chi of a lunar month (a leap month takes the name of the month it repeats). */
    fun monthName(month: Int, year: Int): String = CAN[(year * 12 + month + 3) % 10] + " " + CHI[(month + 1) % 12]

    /** Traditional Vietnamese days on the lunar calendar, or null. */
    fun festival(d: LunarDate): String? {
        if (d.leap) return null
        return when (d.month to d.day) {
            1 to 1, 1 to 2, 1 to 3 -> "Tết Nguyên Đán"
            1 to 15 -> "Tết Nguyên Tiêu (Rằm tháng Giêng)"
            3 to 3 -> "Tết Hàn Thực"
            3 to 10 -> "Giỗ Tổ Hùng Vương"
            4 to 15 -> "Lễ Phật Đản"
            5 to 5 -> "Tết Đoan Ngọ"
            7 to 15 -> "Lễ Vu Lan"
            8 to 15 -> "Tết Trung Thu"
            9 to 9 -> "Tết Trùng Cửu"
            10 to 10 -> "Tết Thường Tân"
            12 to 23 -> "Ông Công Ông Táo"
            else -> if (d.month == 12 && d.day == d.monthLength) "Giao thừa" else null
        }
    }

    /** "Giêng", "Hai", ... "Chạp" as Vietnamese say the lunar months. */
    fun monthWord(month: Int): String = when (month) {
        1 -> "Giêng"
        11 -> "Một"
        12 -> "Chạp"
        else -> month.toString()
    }
}
