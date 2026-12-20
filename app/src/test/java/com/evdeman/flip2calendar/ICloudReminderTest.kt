package com.evdeman.flip2calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ICloudReminderTest {
    private val zone = ZoneId.of("UTC")
    private fun ms(value: String) = Instant.parse(value).toEpochMilli()
    private fun data(alarm: String, extra: String = "") = """
BEGIN:VCALENDAR
VERSION:2.0
PRODID:-//Test//EN
BEGIN:VEVENT
UID:test
DTSTAMP:20290101T000000Z
DTSTART:20300102T120000Z
DTEND:20300102T130000Z
RRULE:FREQ=DAILY;COUNT=3
SUMMARY:Meeting
$alarm
END:VEVENT
$extra
END:VCALENDAR
""".trimIndent().lines().filter { it.isNotBlank() }.joinToString("\n")

    private fun alarms(source: String): List<List<Long>?> {
        val parsed = ICalendarCodec.parse(source)
        val occurrences = ICloudEventReader.readParsed(source, parsed, LocalDate.of(2030, 1, 1),
            LocalDate.of(2030, 1, 6), zone)
        return occurrences.sortedBy { ICloudEventReader.instant(it.start, zone) }
            .map { iCloudReminderTimes(parsed, it, zone) }
    }

    @Test fun relativeEndAndRepeatedAlarmsFollowExpandedOccurrences() {
        val result = alarms(data("""
BEGIN:VALARM
ACTION:DISPLAY
TRIGGER;RELATED=END:-PT10M
REPEAT:1
DURATION:PT5M
DESCRIPTION:Notice
END:VALARM
""".trimIndent()))
        assertEquals(listOf(ms("2030-01-02T12:50:00Z"), ms("2030-01-02T12:55:00Z")), result[0])
        assertEquals(listOf(ms("2030-01-03T12:50:00Z"), ms("2030-01-03T12:55:00Z")), result[1])
    }

    @Test fun absoluteAudioAndUnsupportedAlarms() {
        val source = data("""
BEGIN:VALARM
ACTION:AUDIO
TRIGGER;VALUE=DATE-TIME:20300101T100000Z
END:VALARM
BEGIN:VALARM
ACTION:EMAIL
TRIGGER:-PT15M
END:VALARM
""".trimIndent())
        assertEquals(listOf(ms("2030-01-01T10:00:00Z")), alarms(source).first())
        assertNull(alarms(data("")).first())
        assertTrue(alarms(data("""
BEGIN:VALARM
ACTION:DISPLAY
TRIGGER:-PT10M
REPEAT:2
DESCRIPTION:Notice
END:VALARM
""".trimIndent())).first()!!.isEmpty())
    }

    @Test fun overrideAlarmDoesNotLeakIntoOtherInstances() {
        val source = data("""
BEGIN:VALARM
ACTION:DISPLAY
TRIGGER:-PT10M
DESCRIPTION:Notice
END:VALARM
""".trimIndent(), """
BEGIN:VEVENT
UID:test
DTSTAMP:20290101T000000Z
RECURRENCE-ID:20300103T120000Z
DTSTART:20300103T150000Z
DTEND:20300103T160000Z
BEGIN:VALARM
ACTION:DISPLAY
TRIGGER:-PT30M
DESCRIPTION:Notice
END:VALARM
END:VEVENT
""".trimIndent())
        val result = alarms(source)
        assertEquals(listOf(ms("2030-01-02T11:50:00Z")), result[0])
        assertEquals(listOf(ms("2030-01-03T14:30:00Z")), result[1])
        assertEquals(listOf(ms("2030-01-04T11:50:00Z")), result[2])
    }

    @Test fun plannerUsesDefaultsAndDeduplicatesMultidayRowsByOccurrence() {
        val start = ms("2030-01-02T00:00:00Z")
        val event = CalendarEvent("Holiday", "All day", "All day", true, "Family", null,
            false, "2030-01-02", eventId = "event", calendarId = "calendar", startMillis = start)
        val second = event.copy(dateKey = "2030-01-03")
        val next = event.copy(startMillis = ms("2030-01-09T00:00:00Z"))
        val reminders = planICloudReminders(listOf(event, second, next), 0, zone)
        assertEquals(2, reminders.size)
        assertEquals(ms("2030-01-01T18:00:00Z"), reminders.first().time)
        assertTrue(planICloudReminders(listOf(event.copy(reminderMillis = emptyList())), 0, zone).isEmpty())
    }

    @Test fun firstImportDoesNotNotifyAndEditsOrRecurringRowsAreNotNewUids() {
        assertTrue(newICloudUids(null, setOf("first", "second")).isEmpty())
        assertTrue(newICloudUids(setOf("first"), setOf("first")).isEmpty())
        assertEquals(setOf("second"), newICloudUids(setOf("first"), setOf("first", "second")))
        assertTrue(newICloudUids(setOf("first", "second"), setOf("second")).isEmpty())
    }
}
