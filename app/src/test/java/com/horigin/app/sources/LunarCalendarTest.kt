package com.horigin.app.sources

import org.junit.Assert.assertEquals
import org.junit.Test

class LunarCalendarTest {
    private fun lunar(d: Int, m: Int, y: Int) = LunarCalendar.fromSolar(d, m, y).let {
        "${it.day}/${it.month}/${it.year}" + if (it.leap) "N" else ""
    }

    @Test
    fun tetDates() {
        assertEquals("1/1/2024", lunar(10, 2, 2024))
        assertEquals("1/1/2025", lunar(29, 1, 2025))
        assertEquals("1/1/2026", lunar(17, 2, 2026))
        assertEquals("1/1/2020", lunar(25, 1, 2020))
    }

    @Test
    fun vietnamTimeZoneDiffersFromChina() {
        // Tết 2007 was 17 Feb in Vietnam (18 Feb in China); Tết 1985 was 21 Jan in Vietnam.
        assertEquals("1/1/2007", lunar(17, 2, 2007))
        assertEquals("1/1/1985", lunar(21, 1, 1985))
    }

    @Test
    fun leapMonths() {
        assertEquals("1/2/2023N", lunar(22, 3, 2023))
        assertEquals("1/6/2025N", lunar(25, 7, 2025))
    }

    @Test
    fun canChi() {
        assertEquals("Bính Ngọ", LunarCalendar.yearName(2026))
        assertEquals("Ất Tỵ", LunarCalendar.yearName(2025))
        // 1 Jan 2000 was a Mậu Ngọ day.
        assertEquals("Mậu Ngọ", LunarCalendar.dayName(LunarCalendar.jdFromDate(1, 1, 2000)))
        // Month Giêng of Bính Ngọ is Canh Dần.
        assertEquals("Canh Dần", LunarCalendar.monthName(1, 2026))
    }

    @Test
    fun festivals() {
        assertEquals("Tết Trung Thu", LunarCalendar.festival(LunarCalendar.fromSolar(6, 10, 2025)))
    }
}
