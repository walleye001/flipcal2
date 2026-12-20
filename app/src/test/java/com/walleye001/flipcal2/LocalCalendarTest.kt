package com.walleye001.flipcal2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class LocalCalendarTest {
    private val event = LocalEvent(
        "event", "local:default", "Meeting", LocalDate.of(2024, 1, 31), 720, 780, false,
        "", "", "", "MONTHLY", listOf(10)
    )

    @Test
    fun monthlyRecurrenceSkipsMonthsWithoutThatDayAndHonorsExclusions() {
        val result = localOccurrences(event.copy(excludedDates = setOf(LocalDate.of(2024, 3, 31))),
            LocalDate.of(2024, 2, 1), LocalDate.of(2024, 5, 31))
        assertEquals(listOf(LocalDate.of(2024, 5, 31)), result)
    }

    @Test
    fun yearlyLeapDayDoesNotDrift() {
        val leap = event.copy(date = LocalDate.of(2024, 2, 29), recurrence = "YEARLY")
        assertEquals(listOf(LocalDate.of(2028, 2, 29)),
            localOccurrences(leap, LocalDate.of(2025, 1, 1), LocalDate.of(2028, 12, 31)))
    }

    @Test
    fun localRemindersRespectMinutesAndExcludedOccurrences() {
        val weekly = event.copy(date = LocalDate.of(2030, 1, 1), recurrence = "WEEKLY",
            excludedDates = setOf(LocalDate.of(2030, 1, 8)))
        val now = Instant.parse("2030-01-01T11:55:00Z").toEpochMilli()
        val result = planLocalReminders(listOf(weekly), mapOf("local:default" to "Device"), now, ZoneId.of("UTC"))
        assertTrue(result.none { it.time == Instant.parse("2030-01-08T11:50:00Z").toEpochMilli() })
        assertEquals(Instant.parse("2030-01-15T11:50:00Z").toEpochMilli(), result.first().time)
    }
}
