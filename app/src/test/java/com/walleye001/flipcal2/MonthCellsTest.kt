package com.walleye001.flipcal2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

class MonthCellsTest {
    @Test
    fun leapFebruaryUsesTheConfiguredFirstDayOfWeek() {
        val month = YearMonth.of(2024, 2)
        val monday = monthCells(month, DayOfWeek.MONDAY)
        val sunday = monthCells(month, DayOfWeek.SUNDAY)
        assertEquals(42, monday.size)
        assertEquals(LocalDate.of(2024, 2, 1), monday[3])
        assertEquals(LocalDate.of(2024, 2, 29), monday[31])
        assertEquals(LocalDate.of(2024, 2, 1), sunday[4])
        assertNull(monday[32])
    }

    @Test
    fun sixWeekMonthKeepsItsLastDay() {
        val cells = monthCells(YearMonth.of(2021, 5), DayOfWeek.SUNDAY)
        assertEquals(LocalDate.of(2021, 5, 1), cells[6])
        assertEquals(LocalDate.of(2021, 5, 31), cells[36])
    }
}
