package com.walleye001.flipcal2

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class CalendarPositionTest {
    private fun event(date: String) = ListItem.Event(CalendarEvent(
        title = date, startTime = "", endTime = "", isAllDay = true,
        calendarName = "Test", calendarColor = 0, isHoliday = false, dateKey = date
    ))

    @Test
    fun startsAtTodayOrNextEventInsteadOfHistory() {
        val items = listOf(event("2026-12-16"), event("2026-12-17"), event("2026-12-18"))
        assertEquals(1, initialEventPosition(items, "2026-12-17"))
        assertEquals(2, initialEventPosition(items, "2026-12-18"))
        assertEquals(2, initialEventPosition(
            listOf(event("2026-12-16"), ListItem.DateHeader("Tomorrow"), event("2026-12-18")),
            "2026-12-17"
        ))
    }

    @Test
    fun usesLastHistoricalEventWhenNoUpcomingEventsExist() {
        val items = listOf(ListItem.DateHeader("Past"), event("2026-12-15"), event("2026-12-16"))
        assertEquals(2, initialEventPosition(items, "2026-12-17"))
        assertEquals(-1, initialEventPosition(emptyList(), "2026-12-17"))
    }

    @Test
    fun historyStartsAtLocalMidnightAcrossDaylightSavingChanges() {
        val now = ZonedDateTime.of(2026, 3, 10, 12, 0, 0, 0, ZoneId.of("America/New_York"))
        assertEquals(Instant.parse("2026-03-03T05:00:00Z"), historyWindowStart(now))
    }
}
