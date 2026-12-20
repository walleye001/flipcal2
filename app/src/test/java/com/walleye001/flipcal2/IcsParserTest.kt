package com.walleye001.flipcal2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class IcsParserTest {
    @Test
    fun parsesAllDayAndTimedEvents() {
        val date = LocalDate.now()
        val compact = date.format(DateTimeFormatter.ofPattern("yyyyMMdd"))
        val ics = """
BEGIN:VCALENDAR
VERSION:2.0
BEGIN:VEVENT
UID:all-day
DTSTART;VALUE=DATE:$compact
SUMMARY:Holiday
END:VEVENT
BEGIN:VEVENT
UID:timed
DTSTART:${compact}T130000Z
DTEND:${compact}T140000Z
SUMMARY:Meeting
END:VEVENT
END:VCALENDAR
""".trimIndent()
        val events = IcsParser.parse(ics, "Test", 60)
        assertTrue(events.any { it.title == "Holiday" && it.isAllDay })
        assertTrue(events.any { it.title == "Meeting" && it.isReadOnly })
    }

    @Test
    fun expandsSimpleDailyRecurrence() {
        val compact = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"))
        val ics = """
BEGIN:VCALENDAR
BEGIN:VEVENT
UID:daily
DTSTART:${compact}T090000Z
DTEND:${compact}T100000Z
RRULE:FREQ=DAILY;COUNT=3
SUMMARY:Daily
END:VEVENT
END:VCALENDAR
""".trimIndent()
        val events = IcsParser.parse(ics, "Test", 60)
        assertEquals(3, events.count { it.title == "Daily" })
    }

    @Test
    fun keepsSevenDaysOfHistoryForSingleAndRecurringEvents() {
        val today = LocalDate.now()
        val date = { days: Long -> today.plusDays(days).format(DateTimeFormatter.BASIC_ISO_DATE) }
        val ics = """
BEGIN:VCALENDAR
BEGIN:VEVENT
UID:old
DTSTART;VALUE=DATE:${date(-8)}
SUMMARY:Too old
END:VEVENT
BEGIN:VEVENT
UID:boundary
DTSTART;VALUE=DATE:${date(-7)}
SUMMARY:Boundary
END:VEVENT
BEGIN:VEVENT
UID:daily-history
DTSTART;VALUE=DATE:${date(-9)}
RRULE:FREQ=DAILY;COUNT=10
SUMMARY:Daily
END:VEVENT
END:VCALENDAR
""".trimIndent()

        val events = IcsParser.parse(ics, "Test")
        assertTrue(events.none { it.title == "Too old" })
        assertTrue(events.any { it.title == "Boundary" && it.dateKey == today.minusDays(7).toString() })
        assertEquals(8, events.count { it.title == "Daily" })
        assertTrue(events.filter { it.title == "Daily" }.all { it.dateKey >= today.minusDays(7).toString() })
    }
}
