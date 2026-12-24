package com.walleye001.flipcal2

import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import net.fortuna.ical4j.model.Period
import net.fortuna.ical4j.model.component.CalendarComponent
import net.fortuna.ical4j.model.component.VEvent

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ICalendarCodecTest {
    private fun localEvent(date: LocalDate = LocalDate.of(2026, 3, 1)) = LocalEvent(
        "id", "icloud", "Coffee, tea", date, 9 * 60, 10 * 60, false,
        "Room 1", "Line 1\nLine 2", "", "WEEKLY", listOf(15)
    )
    private val data = listOf(
        "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//test//EN",
        "BEGIN:VEVENT", "UID:test-uid", "DTSTAMP:20260101T000000Z",
        "DTSTART;VALUE=DATE:20260101", "DTEND;VALUE=DATE:20260102",
        "RRULE:FREQ=YEARLY;COUNT=4", "SUMMARY:Old", "X-EXAMPLE-UNKNOWN:keep-this",
        "BEGIN:VALARM", "ACTION:DISPLAY", "TRIGGER:-PT15M", "DESCRIPTION:Reminder", "END:VALARM",
        "END:VEVENT",
        "BEGIN:VEVENT", "UID:test-uid", "DTSTAMP:20260101T000000Z",
        "RECURRENCE-ID;VALUE=DATE:20270101", "DTSTART;VALUE=DATE:20270102",
        "DTEND;VALUE=DATE:20270103", "SUMMARY:Exception", "END:VEVENT",
        "END:VCALENDAR", ""
    ).joinToString("\r\n")

    @Test
    fun updatesLegacyTextTagSummaryWithoutDuplicatingItsPrefix() {
        val event = localEvent().copy(allDay = true, recurrence = "", tag = "Work")
        val created = ICalendarCodec.create(event, "tagged", ZoneId.of("UTC"))
        val legacy = created.replace("SUMMARY:Work ", "SUMMARY:💼 ")
        val original = ICalendarCodec.readEditable(legacy, "event-id", "icloud-id")
        assertEquals(event.title, original.event.title)
        val updated = ICalendarCodec.update(legacy, original, original.event.copy(title = "Revised"))
        val reread = ICalendarCodec.readEditable(updated, "event-id", "icloud-id")
        assertEquals("Revised", reread.event.title)
        assertEquals("Work Revised", EmojiTags.title(reread.event.title, reread.event.tag))
    }

    @Test
    fun editsMasterTextWithoutDiscardingUnrelatedData() {
        val result = ICalendarCodec.updateMasterText(data, "test-uid",
            ICalendarTextChanges(summary = "Coffee, tea; cake", location = "Room 1", description = "Line 1\nLine 2"))
        assertTrue(result.contains("SUMMARY:Coffee\\, tea\\; cake"))
        assertTrue(result.contains("LOCATION:Room 1"))
        assertTrue(result.contains("DESCRIPTION:Line 1\\nLine 2"))
        assertTrue(result.contains("X-EXAMPLE-UNKNOWN:keep-this"))
        assertTrue(result.contains("RRULE:FREQ=YEARLY;COUNT=4"))
        assertTrue(result.contains("DTSTART;VALUE=DATE:20260101"))
        assertTrue(result.contains("RECURRENCE-ID;VALUE=DATE:20270101"))
        assertTrue(result.contains("SUMMARY:Exception"))
        assertTrue(result.contains("BEGIN:VALARM"))
    }

    @Test
    fun preservesEscapedTextAndNonTextExtensionsWhenEditing() {
        val input = listOf(
            "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//test//EN",
            "BEGIN:VEVENT", "UID:test-uid", "DTSTAMP:20260101T000000Z",
            "DTSTART;VALUE=DATE:20260101", "DTEND;VALUE=DATE:20260102",
            """SUMMARY:Slash\\\, comma\; semicolon\nnext\Nline""",
            """DESCRIPTION:Literal \\n and newline\n and slash-newline\\\nend""",
            """X-UNKNOWN:Keep\\\, this\; value\nnext""",
            "X-LINK;VALUE=URI:https://example.invalid/a,b;c",
            """CATEGORIES:one\, two,backslash\\n""",
            """RESOURCES:projector\, screen,table""",
            """REQUEST-STATUS:2.0;Complete\; fine;More\, info""",
            "END:VEVENT", "END:VCALENDAR", ""
        ).joinToString("\r\n")
        val parsed = ICalendarCodec.parse(input).getComponents<CalendarComponent>()
            .filterIsInstance<VEvent>().single()
        fun value(name: String) = parsed.propertyList.all.single { it.name == name }.value
        assertEquals("Slash\\, comma; semicolon\nnext\nline", value("SUMMARY"))
        assertEquals("Literal \\n and newline\n and slash-newline\\\nend", value("DESCRIPTION"))
        assertEquals("Keep\\, this; value\nnext", value("X-UNKNOWN"))
        assertEquals("https://example.invalid/a,b;c", value("X-LINK"))
        assertEquals("""one\, two,backslash\\n""", value("CATEGORIES"))
        assertEquals("""projector\, screen,table""", value("RESOURCES"))
        assertEquals("""2.0;Complete\; fine;More\, info""", value("REQUEST-STATUS"))

        val edited = ICalendarCodec.updateMasterText(input, "test-uid", ICalendarTextChanges(location = "Room"))
        val reread = ICalendarCodec.parse(edited).getComponents<CalendarComponent>()
            .filterIsInstance<VEvent>().single()
        for (name in listOf("SUMMARY", "DESCRIPTION", "X-UNKNOWN", "X-LINK",
            "CATEGORIES", "RESOURCES", "REQUEST-STATUS")) {
            assertEquals(value(name), reread.propertyList.all.single { it.name == name }.value)
        }
        assertTrue(edited.contains("X-LINK;VALUE=URI:https://example.invalid/a,b;c"))
    }

    @Test
    fun refusesMissingAmbiguousAndMalformedEvents() {
        assertThrows(IllegalArgumentException::class.java) {
            ICalendarCodec.updateMasterText(data, "other-uid", ICalendarTextChanges(summary = "New"))
        }
        val duplicate = data.replace("SUMMARY:Old", "SUMMARY:Old\r\nSUMMARY:Duplicate")
        assertThrows(IllegalArgumentException::class.java) {
            ICalendarCodec.updateMasterText(duplicate, "test-uid", ICalendarTextChanges(summary = "New"))
        }
        val error = assertThrows(IOException::class.java) {
            ICalendarCodec.updateMasterText("not calendar secret text", "test-uid", ICalendarTextChanges())
        }
        assertTrue(!error.message.orEmpty().contains("secret"))
    }

    @Test
    fun createsRecurringEventWithTimezoneAndAlarm() {
        val result = ICalendarCodec.create(localEvent(), "test-uid", ZoneId.of("America/New_York"))
        assertTrue(result.contains("UID:test-uid"))
        assertTrue(result.contains("BEGIN:VTIMEZONE"))
        assertTrue(result.contains("DTSTART;TZID=America/New_York:20260301T090000"))
        assertTrue(result.contains("DTEND;TZID=America/New_York:20260301T100000"))
        assertTrue(result.contains("RRULE:FREQ=WEEKLY"))
        assertTrue(result.contains("SUMMARY:Coffee\\, tea"))
        assertTrue(result.contains("TRIGGER:-PT15M"))
        val parsed = net.fortuna.ical4j.data.CalendarBuilder().build(java.io.StringReader(result))
        val event = parsed.getComponents<CalendarComponent>().filterIsInstance<VEvent>().single()
        val zone = ZoneId.of("America/New_York")
        val range = Period(ZonedDateTime.of(2026, 3, 1, 0, 0, 0, 0, zone),
            ZonedDateTime.of(2026, 3, 16, 0, 0, 0, 0, zone))
        val starts = event.calculateRecurrenceSet<ZonedDateTime>(range).map { it.start }.sorted()
        assertTrue(starts.any { it.dayOfMonth == 1 && it.hour == 9 && it.offset.totalSeconds == -5 * 3600 })
        assertTrue(starts.any { it.dayOfMonth == 8 && it.hour == 9 && it.offset.totalSeconds == -4 * 3600 })
    }

    @Test
    fun createsAllDayDatesAndRejectsAmbiguousLocalTimes() {
        val allDay = ICalendarCodec.create(localEvent().copy(allDay = true, recurrence = "", reminders = emptyList()),
            "all-day", ZoneId.of("America/New_York"))
        assertTrue(allDay.contains("DTSTART;VALUE=DATE:20260301"))
        assertTrue(allDay.contains("DTEND;VALUE=DATE:20260302"))
        val missingTime = localEvent(LocalDate.of(2026, 3, 8)).copy(startMinutes = 150, endMinutes = 210)
        assertThrows(IllegalArgumentException::class.java) {
            ICalendarCodec.create(missingTime, "spring-gap", ZoneId.of("America/New_York"))
        }
        val ambiguousTime = localEvent(LocalDate.of(2026, 11, 1)).copy(startMinutes = 90, endMinutes = 150)
        assertThrows(IllegalArgumentException::class.java) {
            ICalendarCodec.create(ambiguousTime, "fall-overlap", ZoneId.of("America/New_York"))
        }
    }

    @Test
    fun updatesTimeWithoutDiscardingUnrelatedProperties() {
        val allDay = ICalendarCodec.create(localEvent().copy(allDay = true, recurrence = "", reminders = emptyList()),
            "all-day", ZoneId.of("America/New_York"))
            .replace("END:VEVENT", "X-EXAMPLE-UNKNOWN:keep-this\r\nEND:VEVENT")
        val original = ICalendarCodec.readEditable(allDay, "event-id", "icloud-id")
        val changed = original.event.copy(allDay = false, startMinutes = 9 * 60, endMinutes = 10 * 60)
        val result = ICalendarCodec.update(allDay, original, changed, ZoneId.of("America/New_York"))
        assertTrue(result, result.contains("DTSTART:20260301T140000Z"))
        assertTrue(result, result.contains("DTEND:20260301T150000Z"))
        assertTrue(result.contains("X-EXAMPLE-UNKNOWN:keep-this"))
    }

    @Test
    fun rejectsUnsafeRecurringTimeChangesAndMeetingEdits() {
        val recurring = ICalendarCodec.create(localEvent().copy(allDay = true, reminders = emptyList()),
            "recurring", ZoneId.of("UTC"))
        val original = ICalendarCodec.readEditable(recurring, "event-id", "icloud-id")
        assertThrows(IllegalArgumentException::class.java) {
            ICalendarCodec.update(recurring, original, original.event.copy(date = original.event.date.plusDays(1)))
        }
        val meeting = recurring.replace("END:VEVENT", "ORGANIZER:mailto:test@example.invalid\r\nEND:VEVENT")
        assertThrows(IllegalArgumentException::class.java) {
            ICalendarCodec.updateMasterText(meeting, "recurring", ICalendarTextChanges(summary = "Changed"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ICalendarCodec.readEditable(meeting, "event-id", "icloud-id")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ICalendarCodec.readEditable(data, "event-id", "icloud-id")
        }
    }

    @Test
    fun updatesTaggedTitleWithoutLosingItsMetadata() {
        val tagged = ICalendarCodec.create(localEvent().copy(allDay = true, recurrence = "", tag = "🏠"),
            "tagged", ZoneId.of("UTC"))
        val original = ICalendarCodec.readEditable(tagged, "event-id", "icloud-id")
        val updated = ICalendarCodec.update(tagged, original, original.event.copy(title = "Home event"))
        val reread = ICalendarCodec.readEditable(updated, "event-id", "icloud-id")
        assertTrue(reread.event.title == "Home event")
        assertTrue(reread.event.tag == "🏠")
    }

    @Test
    fun supportsSecondsAndOvernightTimingWhileExplainingUnsupportedRecurrence() {
        fun event(vararg properties: String) = (listOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//test//EN",
            "BEGIN:VEVENT", "UID:fixture", "DTSTAMP:20260101T000000Z") + properties +
            listOf("SUMMARY:Fixture", "END:VEVENT", "END:VCALENDAR", "")).joinToString("\r\n")
        val seconds = event("DTSTART:20260101T090030Z", "DTEND:20260101T100030Z")
        val overnight = event("DTSTART:20260101T230000", "DTEND:20260102T010000")
        val recurrence = event("DTSTART;VALUE=DATE:20260101", "DTEND;VALUE=DATE:20260102",
            "RRULE:FREQ=WEEKLY;BYDAY=TH")
        assertEquals(30, ICalendarCodec.readEditable(seconds, "id", "calendar").event.startSecond)
        val overnightEvent = ICalendarCodec.readEditable(overnight, "id", "calendar").event
        assertEquals(overnightEvent.date.plusDays(1), overnightEvent.endDate)
        val error = assertThrows(IOException::class.java) { ICalendarCodec.readEditable(recurrence, "id", "calendar") }
        assertTrue(error.message.orEmpty(), error.message.orEmpty().contains("recurrence rule"))
    }

    @Test
    fun multiDayTimingRoundTripsAndUpdatesWithoutLosingOtherProperties() {
        val event = localEvent().copy(recurrence = "", endDate = LocalDate.of(2026, 3, 3),
            startSecond = 17, endSecond = 42)
        val data = ICalendarCodec.create(event, "multi-day", ZoneId.systemDefault())
            .replace("END:VEVENT", "X-KEEP:original\r\nEND:VEVENT")
        val original = ICalendarCodec.readEditable(data, event.id, event.calendarId)
        assertEquals(event, original.event)
        val changed = original.event.copy(endDate = event.endDate.plusDays(1), endSecond = 55)
        val updated = ICalendarCodec.update(data, original, changed)
        assertTrue(updated.contains("X-KEEP:original"))
        assertTrue(updated.contains("BEGIN:VALARM"))
        assertEquals(changed, ICalendarCodec.readEditable(updated, event.id, event.calendarId).event)
        val google = GoogleExport.local(changed, null)
        assertEquals("2026-03-01T09:00:17", google.getJSONObject("start").getString("dateTime"))
        assertEquals("2026-03-04T10:00:55", google.getJSONObject("end").getString("dateTime"))
        val allDay = event.copy(allDay = true, startMinutes = 0, endMinutes = 0, startSecond = 0, endSecond = 0)
        val allDayData = ICalendarCodec.create(allDay, "all-day", ZoneId.systemDefault())
        assertEquals(allDay, ICalendarCodec.readEditable(allDayData, allDay.id, allDay.calendarId).event)
        assertEquals("2026-03-04", GoogleExport.local(allDay, null).getJSONObject("end").getString("date"))
        val exported = IcsParser.importEvents(IcsExport.local("Calendar", listOf(event)), event.calendarId).single()
        assertEquals(event.copy(id = exported.id), exported)
    }
}
