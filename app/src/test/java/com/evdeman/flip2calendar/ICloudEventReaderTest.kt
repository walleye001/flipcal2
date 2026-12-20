package com.evdeman.flip2calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertSame
import java.io.IOException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ICloudEventReaderTest {
    private val zone = ZoneId.of("America/New_York")

    private fun calendar(vararg events: String) =
        (listOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//test//EN") +
            events.toList() + "END:VCALENDAR" + "").joinToString("\r\n")

    @Test
    fun expandsDstAndAppliesExcludedAndMovedOccurrences() {
        val data = calendar(
            listOf("BEGIN:VEVENT", "UID:series", "DTSTAMP:20260101T000000Z",
                "DTSTART;TZID=America/New_York:20260301T090000",
                "DTEND;TZID=America/New_York:20260301T100000",
                "RRULE:FREQ=WEEKLY;COUNT=4", "EXDATE;TZID=America/New_York:20260315T090000",
                "SUMMARY:Original", "END:VEVENT").joinToString("\r\n"),
            listOf("BEGIN:VEVENT", "UID:series", "DTSTAMP:20260101T000000Z",
                "RECURRENCE-ID;TZID=America/New_York:20260308T090000",
                "DTSTART;TZID=America/New_York:20260309T110000",
                "DTEND;TZID=America/New_York:20260309T120000",
                "SUMMARY:Moved", "END:VEVENT").joinToString("\r\n")
        )
        val occurrences = ICloudEventReader.read(data, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31), zone)
        val starts = occurrences.associate { it.title to (it.start as ZonedDateTime).toLocalDate() }
        assertEquals(LocalDate.of(2026, 3, 9), starts["Moved"])
        assertEquals(setOf(1, 9, 22), occurrences.map { (it.start as ZonedDateTime).dayOfMonth }.toSet())
        val afterDst = occurrences.single { (it.start as ZonedDateTime).dayOfMonth == 22 }.start as ZonedDateTime
        assertEquals(9, afterDst.hour)
        assertEquals(-4 * 3600, afterDst.offset.totalSeconds)
    }

    @Test
    fun includesAllDayEventOverlappingStartOfRange() {
        val data = calendar(listOf("BEGIN:VEVENT", "UID:multi", "DTSTAMP:20260101T000000Z",
            "DTSTART;VALUE=DATE:20260601", "DTEND;VALUE=DATE:20260604",
            "SUMMARY:Trip", "END:VEVENT").joinToString("\r\n"))
        val result = ICloudEventReader.read(data, LocalDate.of(2026, 6, 3), LocalDate.of(2026, 6, 3), zone)
        assertEquals(1, result.size)
        assertEquals(LocalDate.of(2026, 6, 1), result.single().start)
        assertEquals(LocalDate.of(2026, 6, 4), result.single().end)
    }

    @Test
    fun rejectsUnsupportedDenseRecurrenceInsteadOfMisrepresentingIt() {
        val data = calendar(listOf("BEGIN:VEVENT", "UID:dense", "DTSTAMP:20260101T000000Z",
            "DTSTART:20260601T090000Z", "DTEND:20260601T100000Z",
            "RRULE:FREQ=MINUTELY", "END:VEVENT").joinToString("\r\n"))
        assertThrows(IllegalArgumentException::class.java) {
            ICloudEventReader.read(data, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 3), zone)
        }
    }

    @Test
    fun displaysMovedExceptionWhoseOriginalDateIsOutsideTheRange() {
        val data = calendar(
            listOf("BEGIN:VEVENT", "UID:series", "DTSTAMP:20260101T000000Z",
                "DTSTART;VALUE=DATE:20260601", "DTEND;VALUE=DATE:20260602",
                "RRULE:FREQ=WEEKLY;COUNT=4", "SUMMARY:Original", "END:VEVENT").joinToString("\r\n"),
            listOf("BEGIN:VEVENT", "UID:series", "DTSTAMP:20260101T000000Z",
                "RECURRENCE-ID;VALUE=DATE:20260601", "DTSTART;VALUE=DATE:20260611",
                "DTEND;VALUE=DATE:20260612", "SUMMARY:Moved", "END:VEVENT").joinToString("\r\n"),
            listOf("BEGIN:VEVENT", "UID:series", "DTSTAMP:20260101T000000Z",
                "RECURRENCE-ID;VALUE=DATE:20260615", "STATUS:CANCELLED", "END:VEVENT").joinToString("\r\n")
        )
        val result = ICloudEventReader.read(data, LocalDate.of(2026, 6, 10), LocalDate.of(2026, 6, 15), zone)
        assertEquals(listOf("Moved"), result.map { it.title })
    }

    @Test
    fun displaysInstantaneousTimedEventAtMidnight() {
        val data = calendar(listOf("BEGIN:VEVENT", "UID:instant", "DTSTAMP:20260101T000000Z",
            "DTSTART:20260601T000000", "SUMMARY:Instant", "END:VEVENT").joinToString("\r\n"))
        val result = ICloudEventReader.read(data, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 1), zone)
        assertEquals(listOf("Instant"), result.map { it.title })
    }

    @Test
    fun expandsByDayAndAdditionalDates() {
        val data = calendar(listOf("BEGIN:VEVENT", "UID:byday", "DTSTAMP:20260101T000000Z",
            "DTSTART;VALUE=DATE:20260601", "DTEND;VALUE=DATE:20260602",
            "RRULE:FREQ=WEEKLY;BYDAY=MO,WE;COUNT=4", "RDATE;VALUE=DATE:20260613",
            "SUMMARY:Schedule", "END:VEVENT").joinToString("\r\n"))
        val result = ICloudEventReader.read(data, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 15), zone)
        assertEquals(setOf(1, 3, 8, 10, 13), result.map { (it.start as LocalDate).dayOfMonth }.toSet())
    }

    @Test
    fun preservesDurationOfAdditionalPeriod() {
        val data = calendar(listOf("BEGIN:VEVENT", "UID:rdate", "DTSTAMP:20260101T000000Z",
            "DTSTART:20260601T090000Z", "DTEND:20260601T100000Z",
            "RDATE;VALUE=PERIOD:20260602T090000Z/20260602T120000Z",
            "SUMMARY:Schedule", "END:VEVENT").joinToString("\r\n"))
        val result = ICloudEventReader.read(data, LocalDate.of(2026, 6, 2), LocalDate.of(2026, 6, 2), ZoneId.of("UTC"))
        assertEquals(1, result.size)
        assertEquals(java.time.Duration.ofHours(3), java.time.Duration.between(result.single().start, result.single().end))
    }

    @Test
    fun includesAdditionalPeriodThatStartsBeforeTheDisplayRange() {
        val data = calendar(listOf("BEGIN:VEVENT", "UID:rdate", "DTSTAMP:20260101T000000Z",
            "DTSTART:20260601T090000Z", "DTEND:20260601T100000Z",
            "RDATE;VALUE=PERIOD:20260602T090000Z/20260606T120000Z",
            "SUMMARY:Schedule", "END:VEVENT").joinToString("\r\n"))
        val result = ICloudEventReader.read(data, LocalDate.of(2026, 6, 5), LocalDate.of(2026, 6, 5), ZoneId.of("UTC"))
        assertEquals(1, result.size)
        assertEquals(java.time.Duration.ofHours(99), java.time.Duration.between(result.single().start, result.single().end))
    }

    @Test
    fun recurringLocalTimeInDstGapIsNotSilentlyShifted() {
        val data = calendar(listOf("BEGIN:VEVENT", "UID:gap", "DTSTAMP:20260101T000000Z",
            "DTSTART;TZID=America/New_York:20260301T023000",
            "DTEND;TZID=America/New_York:20260301T033000",
            "RRULE:FREQ=WEEKLY;COUNT=3", "SUMMARY:Night", "END:VEVENT").joinToString("\r\n"))
        assertThrows(IOException::class.java) {
            ICloudEventReader.read(data, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31), zone)
        }
        assertThrows(IOException::class.java) {
            ICloudEventReader.read(data, LocalDate.of(2026, 3, 20), LocalDate.of(2026, 3, 31), zone)
        }
    }

    @Test
    fun nonexistentExplicitLocalTimeIsNotSilentlyShifted() {
        val starts = listOf(
            "DTSTART;TZID=America/New_York:20260308T023000",
            "DTSTART;TZID=\"America/New_York\":20260308T02\r\n 3000",
            "DTSTART:20260308T023000"
        )
        for (start in starts) {
            val data = calendar(listOf("BEGIN:VEVENT", "UID:gap-start", "DTSTAMP:20260101T000000Z",
                start, "DTEND;TZID=America/New_York:20260308T040000",
                "SUMMARY:Night", "END:VEVENT").joinToString("\r\n"))
            assertThrows(IOException::class.java) {
                ICloudEventReader.read(data, LocalDate.of(2026, 3, 8), LocalDate.of(2026, 3, 8), zone)
            }
        }
    }

    @Test
    fun nonexistentExplicitRecurrenceDateIsNotSilentlyShifted() {
        val data = calendar(listOf("BEGIN:VEVENT", "UID:gap-rdate", "DTSTAMP:20260101T000000Z",
            "DTSTART;TZID=America/New_York:20260301T023000",
            "DTEND;TZID=America/New_York:20260301T033000",
            "RDATE;TZID=America/New_York:20260308T023000",
            "SUMMARY:Night", "END:VEVENT").joinToString("\r\n"))
        assertThrows(IOException::class.java) {
            ICloudEventReader.read(data, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31), zone)
        }
    }

    @Test
    fun preparesOrdinaryEventsWithoutChangingDatesTextOrDuration() {
        val cases = listOf(
            listOf("DTSTART;TZID=\"America/New_York\":20260601T230000",
                "DTEND;TZID=America/New_York:20260602T010000"),
            listOf("DTSTART:20260601T090030Z", "DTEND:20260601T100045Z"),
            listOf("DTSTART:20260601T090000"),
            listOf("DTSTART;VALUE=DATE-TIME:20260601T090000"),
            listOf("DTSTART;VALUE=DATE:20260601", "DTEND;VALUE=DATE:20260604"),
            listOf("DTSTART;VALUE=DATE:20260601", "STATUS:CANCELLED")
        )
        val from = LocalDate.of(2026, 6, 1)
        val through = from.plusDays(4)
        for (dates in cases) {
            val data = calendar((listOf("BEGIN:VEVENT", "UID:plain", "DTSTAMP:20260101T000000Z") +
                dates + listOf("""SUMMARY:Slash\\\, comma\nnext""", """DESCRIPTION:One\;Two""",
                    "LOCATION:Room", "END:VEVENT")).joinToString("\r\n"))
            val prepared = ICloudEventReader.prepare(data, zone)
            fun normalized(occurrence: ICloudOccurrence) = occurrence.copy(
                start = if (occurrence.start is LocalDate) occurrence.start
                    else ICloudEventReader.instant(occurrence.start, zone),
                end = if (occurrence.end is LocalDate) occurrence.end
                    else ICloudEventReader.instant(occurrence.end, zone))
            assertEquals(ICloudEventReader.read(data, from, through, zone).map(::normalized),
                prepared.read(from, through, zone).map(::normalized))
            val initial = prepared.read(from, through, zone)
            prepared.read(from.plusYears(2), through.plusYears(2), zone)
            if (initial.isNotEmpty()) assertSame(initial.first(), prepared.read(from, through, zone).first())
        }
    }

    @Test
    fun preparedResourcesPreserveRecurrencesAndRejectInvalidDates() {
        val from = LocalDate.of(2026, 6, 1)
        val recurring = calendar(listOf("BEGIN:VEVENT", "UID:series", "DTSTAMP:20260101T000000Z",
            "DTSTART;VALUE=DATE:20260601", "DTEND;VALUE=DATE:20260602",
            "RRULE:FREQ=MONTHLY", "SUMMARY:Monthly", "END:VEVENT").joinToString("\r\n"))
        val prepared = ICloudEventReader.prepare(recurring, zone)
        for (month in 0L..6L) {
            val day = from.plusMonths(month)
            assertEquals(ICloudEventReader.read(recurring, day, day, zone), prepared.read(day, day, zone))
        }
        for ((start, error) in listOf("20260308T023000" to IllegalArgumentException::class.java,
                "20260230T090000" to IOException::class.java)) {
            val invalid = calendar(listOf("BEGIN:VEVENT", "UID:invalid", "DTSTAMP:20260101T000000Z",
                "DTSTART;TZID=America/New_York:$start", "END:VEVENT").joinToString("\r\n"))
            assertThrows(error) { ICloudEventReader.prepare(invalid, zone).read(from, from, zone) }
        }
    }
}
