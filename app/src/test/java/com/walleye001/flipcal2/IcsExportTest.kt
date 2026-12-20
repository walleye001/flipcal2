package com.walleye001.flipcal2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.util.TimeZone

class IcsExportTest {
    private val event = LocalEvent("id", "local:default", "Meeting, work; test", LocalDate.of(2030, 1, 1),
        600, 660, false, "Office, 1", "Line one\nLine two", "💼", "WEEKLY", listOf(10),
        setOf(LocalDate.of(2030, 1, 8)))

    @Test
    fun exportsRecurrenceExclusionsRemindersAndEscapedText() {
        val ics = IcsExport.local("Device", listOf(event), Instant.parse("2029-01-01T00:00:00Z"))
        assertTrue(ics.contains("DTSTART:20300101T100000\r\n"))
        assertTrue(ics.contains("RRULE:FREQ=WEEKLY\r\n"))
        assertTrue(ics.contains("EXDATE:20300108T100000\r\n"))
        assertTrue(ics.contains("SUMMARY:💼 Meeting\\, work\\; test\r\n"))
        assertTrue(ics.contains("DESCRIPTION:Line one\\nLine two\r\n"))
        assertTrue(ics.contains("TRIGGER:-PT10M\r\n"))
        val parsed = IcsParser.parse(ics, "Device", rangeStart = LocalDate.of(2030, 1, 1),
            rangeEnd = LocalDate.of(2030, 1, 15))
        assertEquals(listOf("2030-01-01", "2030-01-15"), parsed.map { it.dateKey })
    }

    @Test
    fun occurrenceIsIndependentAndUtf8LinesAreFoldedWithoutSplittingEmoji() {
        val item = IcsExport.occurrence(event.copy(title = "🏠".repeat(50)), LocalDate.of(2030, 1, 8))
        val ics = IcsExport.local("Device", listOf(item))
        assertFalse(ics.contains("RRULE:"))
        assertFalse(ics.contains("EXDATE"))
        assertTrue(ics.split("\r\n").all { it.toByteArray(Charsets.UTF_8).size <= 75 })
        assertTrue(ics.contains("\r\n "))
    }

    @Test
    fun allDayEndIsExclusive() {
        val ics = IcsExport.local("Device", listOf(event.copy(allDay = true, recurrence = "", excludedDates = emptySet())))
        assertTrue(ics.contains("DTSTART;VALUE=DATE:20300101\r\n"))
        assertTrue(ics.contains("DTEND;VALUE=DATE:20300102\r\n"))
    }

    @Test
    fun externalTimedEventsKeepTheirActualInstants() {
        val start = Instant.parse("2030-01-02T18:00:00Z").toEpochMilli()
        val event = CalendarEvent("Remote", "1:00 PM", "2:00 PM", false, "Feed", 0, false,
            "2030-01-02", eventId = "remote", calendarId = "feed", startMillis = start,
            endMillis = start + 3_600_000, tag = "🏠")
        val ics = IcsExport.external(event)
        assertTrue(ics.contains("DTSTART:20300102T180000Z\r\n"))
        assertTrue(ics.contains("DTEND:20300102T190000Z\r\n"))
        assertTrue(ics.contains("SUMMARY:🏠 Remote\r\n"))
    }

    @Test
    fun untaggedTitlesAreUnchanged() {
        val ics = IcsExport.local("Device", listOf(event.copy(tag = "")))
        assertTrue(ics.contains("SUMMARY:Meeting\\, work\\; test\r\n"))
        assertFalse(ics.contains("X-FLIPCAL2-TITLE:"))
    }

    @Test
    fun recurringAllDayExportKeepsExclusiveEndAcrossDst() {
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            val ics = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:day\r\nSUMMARY:Day\r\n" +
                "DTSTART;VALUE=DATE:20301027\r\nDTEND;VALUE=DATE:20301028\r\n" +
                "RRULE:FREQ=WEEKLY\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
            val date = LocalDate.of(2030, 11, 3)
            val event = IcsParser.parse(ics, "Feed", rangeStart = date, rangeEnd = date).single()
            assertTrue(IcsExport.external(event).contains("DTEND;VALUE=DATE:20301104\r\n"))
        } finally {
            TimeZone.setDefault(original)
        }
    }
}
