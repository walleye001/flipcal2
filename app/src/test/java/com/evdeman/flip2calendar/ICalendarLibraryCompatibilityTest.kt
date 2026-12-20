package com.evdeman.flip2calendar

import net.fortuna.ical4j.data.CalendarBuilder
import net.fortuna.ical4j.data.CalendarOutputter
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.StringReader
import java.io.StringWriter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ICalendarLibraryCompatibilityTest {
    @Test
    fun preservesTimezoneRecurrenceExceptionsAndUnknownProperties() {
        val input = listOf(
            "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//test//EN",
            "BEGIN:VTIMEZONE", "TZID:America/New_York",
            "BEGIN:STANDARD", "DTSTART:19701101T020000", "TZOFFSETFROM:-0400", "TZOFFSETTO:-0500",
            "RRULE:FREQ=YEARLY;BYMONTH=11;BYDAY=1SU", "END:STANDARD",
            "BEGIN:DAYLIGHT", "DTSTART:19700308T020000", "TZOFFSETFROM:-0500", "TZOFFSETTO:-0400",
            "RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=2SU", "END:DAYLIGHT", "END:VTIMEZONE",
            "BEGIN:VEVENT", "UID:test-uid", "DTSTAMP:20260101T000000Z",
            "DTSTART;TZID=America/New_York:20260301T090000",
            "DTEND;TZID=America/New_York:20260301T100000",
            "RRULE:FREQ=WEEKLY;COUNT=4", "EXDATE;TZID=America/New_York:20260308T090000",
            "SUMMARY:Coffee\\, tea\\; and cake", "X-EXAMPLE-UNKNOWN:keep-this",
            "END:VEVENT",
            "BEGIN:VEVENT", "UID:test-uid", "DTSTAMP:20260101T000000Z",
            "RECURRENCE-ID;TZID=America/New_York:20260315T090000",
            "DTSTART;TZID=America/New_York:20260315T110000",
            "DTEND;TZID=America/New_York:20260315T120000", "SUMMARY:Moved", "END:VEVENT",
            "END:VCALENDAR", ""
        ).joinToString("\r\n")
        val calendar = CalendarBuilder().build(StringReader(input))
        val output = StringWriter()
        CalendarOutputter(false).output(calendar, output)
        val result = output.toString()
        CalendarBuilder().build(StringReader(result))
        assertTrue(result.contains("BEGIN:VTIMEZONE"))
        assertTrue(result.contains("RRULE:FREQ=WEEKLY;COUNT=4"))
        assertTrue(result.contains("EXDATE;TZID=America/New_York:20260308T090000"))
        assertTrue(result.contains("RECURRENCE-ID;TZID=America/New_York:20260315T090000"))
        assertTrue(result.contains("SUMMARY:Coffee\\, tea\\; and cake"))
        assertTrue(result.contains("X-EXAMPLE-UNKNOWN:keep-this"))
    }
}
