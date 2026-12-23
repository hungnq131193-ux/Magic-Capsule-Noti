package com.horigin.app.capsule

import com.horigin.app.capsule.Ambient.LunarNote
import com.horigin.app.sources.Lunar
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class AmbientTest {
    @Test
    fun linesTakeTurnsAndThenTheCapsuleRests() {
        assertEquals(listOf(0, 0, 0), (0 until 3).map { Ambient.turn(it, 1, 0) })
        assertEquals(listOf(0, 1, 2, 0), (0 until 4).map { Ambient.turn(it, 3, 0) })
        assertEquals(listOf(0, 1, null, null, null, 0, 1), (0 until 7).map { Ambient.turn(it, 2, 3) })
        assertEquals(null, Ambient.turn(0, 0, 0))
        assertEquals(null, Ambient.turn(7, 0, 4))
    }

    /** Known holidays, on purpose also in and after the leap months of 2023, 2025 and 2028. */
    @Test
    fun lunarDatesOfKnownDays() {
        fun of(y: Int, m: Int, d: Int) = Lunar.of(LocalDate.of(y, m, d)).let { listOf(it.day, it.month, it.year, if (it.leap) 1 else 0) }
        assertEquals(listOf(1, 1, 2023, 0), of(2023, 1, 22))
        assertEquals(listOf(1, 2, 2023, 1), of(2023, 3, 22))
        assertEquals(listOf(15, 8, 2023, 0), of(2023, 9, 29))
        assertEquals(listOf(1, 1, 2025, 0), of(2025, 1, 29))
        assertEquals(listOf(1, 6, 2025, 1), of(2025, 7, 25))
        assertEquals(listOf(15, 8, 2025, 0), of(2025, 10, 6))
        assertEquals(listOf(1, 1, 2026, 0), of(2026, 2, 17))
        assertEquals(listOf(15, 8, 2026, 0), of(2026, 9, 25))
        assertEquals(listOf(15, 11, 2026, 0), of(2026, 12, 23))
        assertEquals(listOf(1, 1, 2027, 0), of(2027, 2, 6))
        assertEquals(listOf(1, 1, 2028, 0), of(2028, 1, 26))
    }

    /** Every day follows the one before it, for 30 years. */
    @Test
    fun lunarDaysRunWithoutGaps() {
        var date = LocalDate.of(2020, 1, 1)
        var prev = Lunar.of(date)
        while (date.year < 2050) {
            date = date.plusDays(1)
            val d = Lunar.of(date)
            if (d.day == 1) assertEquals("month before $date", true, prev.day == 29 || prev.day == 30)
            else assertEquals("$date", listOf(prev.day + 1, prev.month, prev.year), listOf(d.day, d.month, d.year))
            prev = d
        }
    }

    @Test
    fun remindsTheDayBeforeFullMoonAndNewMonth() {
        fun note(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).let { Ambient.lunarNote(Lunar.of(it), Lunar.of(it.plusDays(1))) }
        assertEquals(LunarNote.FULL_MOON_TOMORROW, note(2026, 12, 22))
        assertEquals(LunarNote.FULL_MOON, note(2026, 12, 23))
        assertEquals(LunarNote.NONE, note(2026, 12, 24))
        assertEquals(LunarNote.FIRST_TOMORROW, note(2027, 2, 5))
        assertEquals(LunarNote.FIRST, note(2027, 2, 6))
    }

    @Test
    fun canChiNames() {
        assertEquals("Mậu Ngọ", Ambient.dayName(LocalDate.of(2000, 1, 1)))
        assertEquals("Bính Ngọ", Ambient.yearName(2026))
        assertEquals("Giáp Tý", Ambient.yearName(1984))
    }
}
