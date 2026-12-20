package com.walleye001.flipcal2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class IcsFeedReminderTest {
    private val feed = IcsFeed("feed", "Calendar", "https://example.com")
    private val zone = ZoneId.of("UTC")

    @Test
    fun usesDefaultTimesAndRespectsFeedToggle() {
        val ics = """
BEGIN:VCALENDAR
BEGIN:VEVENT
UID:timed
DTSTART:20300102T120000Z
SUMMARY:Meeting
END:VEVENT
BEGIN:VEVENT
UID:all-day
DTSTART;VALUE=DATE:20300102
SUMMARY:Holiday
END:VEVENT
END:VCALENDAR
""".trimIndent()
        val events = IcsParser.parse(ics, feed.name, rangeStart = LocalDate.of(2030, 1, 1), rangeEnd = LocalDate.of(2030, 1, 3))
        val reminders = planFeedReminders(feed, events, 0, zone)
        assertEquals(
            setOf(Instant.parse("2030-01-02T11:50:00Z").toEpochMilli(), Instant.parse("2030-01-01T18:00:00Z").toEpochMilli()),
            reminders.map { it.time }.toSet()
        )
        assertTrue(planFeedReminders(feed.copy(alertsEnabled = false), events, 0, zone).isEmpty())
        assertTrue(planFeedReminders(feed.copy(enabled = false), events, 0, zone).isEmpty())
    }

    @Test
    fun feedAlarmOverridesDefaultAndSupportsRecurrence() {
        val ics = """
BEGIN:VCALENDAR
BEGIN:VEVENT
UID:daily
DTSTART:20300102T120000Z
RRULE:FREQ=DAILY;COUNT=2
SUMMARY:Daily
BEGIN:VALARM
ACTION:DISPLAY
TRIGGER:-PT30M
END:VALARM
END:VEVENT
END:VCALENDAR
""".trimIndent()
        val events = IcsParser.parse(ics, feed.name, rangeStart = LocalDate.of(2030, 1, 1), rangeEnd = LocalDate.of(2030, 1, 5))
        val reminders = planFeedReminders(feed, events, Instant.parse("2030-01-02T11:40:00Z").toEpochMilli(), zone)
        assertEquals(listOf(Instant.parse("2030-01-03T11:30:00Z").toEpochMilli()), reminders.map { it.time })
    }

    @Test
    fun unsupportedAlarmDoesNotSilentlyUseDefault() {
        val ics = """
BEGIN:VCALENDAR
BEGIN:VEVENT
UID:bad
DTSTART:20300102T120000Z
SUMMARY:Meeting
BEGIN:VALARM
ACTION:DISPLAY
TRIGGER:NOT-A-DURATION
END:VALARM
END:VEVENT
END:VCALENDAR
""".trimIndent()
        val events = IcsParser.parse(ics, feed.name, rangeStart = LocalDate.of(2030, 1, 1), rangeEnd = LocalDate.of(2030, 1, 3))
        assertTrue(events.single().unsupportedAlarm)
        assertTrue(planFeedReminders(feed, events, 0, zone).isEmpty())
    }

    @Test
    fun invalidRepeatAndRelatedValuesAreUnsupported() {
        for (alarm in listOf("TRIGGER:-PT10M\nREPEAT:invalid", "TRIGGER;RELATED=OTHER:-PT10M")) {
            val ics = """
BEGIN:VCALENDAR
BEGIN:VEVENT
UID:bad
DTSTART:20300102T120000Z
BEGIN:VALARM
$alarm
END:VALARM
END:VEVENT
END:VCALENDAR
""".trimIndent()
            val events = IcsParser.parse(ics, feed.name, rangeStart = LocalDate.of(2030, 1, 1), rangeEnd = LocalDate.of(2030, 1, 3))
            assertTrue(events.single().unsupportedAlarm)
            assertTrue(planFeedReminders(feed, events, 0, zone).isEmpty())
        }
    }
}
