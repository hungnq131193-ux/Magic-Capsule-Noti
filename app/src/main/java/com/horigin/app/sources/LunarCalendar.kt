package com.horigin.app.sources

import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

/**
 * Vietnamese lunar calendar (âm lịch), computed on the phone with no network: the rules of Hồ Ngọc
 * Đức's method, with precise new moons and solar terms (Meeus) taken at Vietnam time (UTC+7). That time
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

    /** TT − UT in seconds (Espenak–Meeus polynomials). */
    private fun deltaT(jd: Double): Double {
        val y = 2000 + (jd - 2451544.5) / 365.25
        return when {
            y < 1961 -> { val u = (y - 1820) / 100; -20 + 32 * u * u }
            y < 1986 -> { val t = y - 1975; 45.45 + 1.067 * t - t * t / 260 - t * t * t / 718 }
            y < 2005 -> {
                val t = y - 2000
                63.86 + 0.3345 * t - 0.060374 * t * t + 0.0017275 * t.pow(3) + 0.000651814 * t.pow(4) +
                    0.00002373599 * t.pow(5)
            }
            y < 2050 -> { val t = y - 2000; 62.92 + 0.32217 * t + 0.005589 * t * t }
            y < 2150 -> { val u = (y - 1820) / 100; -20 + 32 * u * u - 0.5628 * (2150 - y) }
            else -> { val u = (y - 1820) / 100; -20 + 32 * u * u }
        }
    }

    /**
     * Moment (Julian day, UT) of new moon number [kh], counted from January 1900. Meeus, Astronomical
     * Algorithms ch. 49 with all periodic and planetary terms: within a minute or so, which matters
     * when a new moon falls close to midnight in Vietnam (e.g. 22 March 2023).
     */
    private fun newMoon(kh: Int): Double {
        val k = (kh - 1237).toDouble()
        val t = k / 1236.85
        val t2 = t * t
        val t3 = t2 * t
        val t4 = t3 * t
        val dr = PI / 180
        var jde = 2451550.09766 + 29.530588861 * k + 0.00015437 * t2 - 0.000000150 * t3 + 0.00000000073 * t4
        val e = 1 - 0.002516 * t - 0.0000074 * t2
        val m = (2.5534 + 29.10535670 * k - 0.0000014 * t2 - 0.00000011 * t3) * dr
        val mp = (201.5643 + 385.81693528 * k + 0.0107582 * t2 + 0.00001238 * t3 - 0.000000058 * t4) * dr
        val f = (160.7108 + 390.67050284 * k - 0.0016118 * t2 - 0.00000227 * t3 + 0.000000011 * t4) * dr
        val om = (124.7746 - 1.56375588 * k + 0.0020672 * t2 + 0.00000215 * t3) * dr
        var c = -0.40720 * sin(mp) + 0.17241 * e * sin(m) + 0.01608 * sin(2 * mp) + 0.01039 * sin(2 * f) +
            0.00739 * e * sin(mp - m) - 0.00514 * e * sin(mp + m) + 0.00208 * e * e * sin(2 * m) -
            0.00111 * sin(mp - 2 * f) - 0.00057 * sin(mp + 2 * f) + 0.00056 * e * sin(2 * mp + m) -
            0.00042 * sin(3 * mp) + 0.00042 * e * sin(m + 2 * f) + 0.00038 * e * sin(m - 2 * f) -
            0.00024 * e * sin(2 * mp - m) - 0.00017 * sin(om) - 0.00007 * sin(mp + 2 * m) +
            0.00004 * sin(2 * mp - 2 * f) + 0.00004 * sin(3 * m) + 0.00003 * sin(mp + m - 2 * f) +
            0.00003 * sin(2 * mp + 2 * f) - 0.00003 * sin(mp + m + 2 * f) + 0.00003 * sin(mp - m + 2 * f) -
            0.00002 * sin(mp - m - 2 * f) - 0.00002 * sin(3 * mp + m) + 0.00002 * sin(4 * mp)
        val args = doubleArrayOf(
            299.77 + 0.107408 * k - 0.009173 * t2, 251.88 + 0.016321 * k, 251.83 + 26.651886 * k,
            349.42 + 36.412478 * k, 84.66 + 18.206239 * k, 141.74 + 53.303771 * k, 207.14 + 2.453732 * k,
            154.84 + 7.306860 * k, 34.52 + 27.261239 * k, 207.19 + 0.121824 * k, 291.34 + 1.844379 * k,
            161.72 + 24.198154 * k, 239.56 + 25.513099 * k, 331.55 + 3.592518 * k,
        )
        val weights = doubleArrayOf(
            0.000325, 0.000165, 0.000164, 0.000126, 0.000110, 0.000062, 0.000060,
            0.000056, 0.000047, 0.000042, 0.000040, 0.000037, 0.000035, 0.000023,
        )
        for (i in args.indices) c += weights[i] * sin(args[i] * dr)
        jde += c
        return jde - deltaT(jde) / 86400
    }

    /** Apparent longitude of the sun (radians, 0..2π) at Julian day [jdUt] (UT). */
    private fun sunLongitude(jdUt: Double): Double {
        val t = (jdUt + deltaT(jdUt) / 86400 - 2451545.0) / 36525
        val t2 = t * t
        val dr = PI / 180
        val m = 357.52910 + 35999.05030 * t - 0.0001559 * t2 - 0.00000048 * t * t2
        val l0 = 280.46645 + 36000.76983 * t + 0.0003032 * t2
        var dl = (1.914600 - 0.004817 * t - 0.000014 * t2) * sin(dr * m)
        dl += (0.019993 - 0.000101 * t) * sin(dr * 2 * m) + 0.000290 * sin(dr * 3 * m)
        val om = 125.04 - 1934.136 * t
        var l = (l0 + dl - 0.00569 - 0.00478 * sin(om * dr)) * dr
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
