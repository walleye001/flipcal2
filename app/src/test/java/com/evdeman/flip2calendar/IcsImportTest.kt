package com.evdeman.flip2calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class IcsImportTest {
    private val source = LocalEvent("original", "local:default", "Meeting, work", LocalDate.of(2030, 1, 1),
        600, 660, false, "Office", "Line one\nLine two", "🏠", "WEEKLY", listOf(10),
        setOf(LocalDate.of(2030, 1, 8)))

    @Test
    fun exportedEventRoundTripsWithoutDroppingFields() {
        val file = IcsExport.local("Device", listOf(source))
        assertTrue(file.contains("SUMMARY:🏠 Meeting\\, work\r\n"))
        val imported = IcsParser.importEvents(file, "local:target").single()
        assertEquals(source.copy(id = imported.id, calendarId = "local:target"), imported)
        assertEquals("🏠 Meeting, work", EmojiTags.title(imported.title, imported.tag))
    }

    @Test
    fun unsupportedRecurrenceIsRejectedAndMultiDayEventsPreserveEndDates() {
        val file = IcsExport.local("Device", listOf(source))
        assertThrows(IllegalArgumentException::class.java) {
            IcsParser.importEvents(file.replace("FREQ=WEEKLY", "FREQ=WEEKLY;COUNT=4"), "local:default")
        }

        val day = IcsExport.local("Device", listOf(source.copy(allDay = true, recurrence = "", excludedDates = emptySet())))
        val imported = IcsParser.importEvents(day.replace("DTEND;VALUE=DATE:20300102",
            "DTEND;VALUE=DATE:20300103"), "local:default").single()
        assertEquals(LocalDate.of(2030, 1, 2), imported.endDate)
    }

    @Test
    fun mismatchedOriginalTitleDoesNotOverrideSummary() {
        val file = IcsExport.local("Device", listOf(source))
            .replace("X-FLIPCAL2-TITLE:Meeting\\, work", "X-FLIPCAL2-TITLE:Different")
        val imported = IcsParser.importEvents(file, "local:target").single()
        assertEquals("🏠 Meeting, work", imported.title)
    }

    @Test
    fun safeFilenamesReflectEventName() {
        assertEquals("Home meeting.ics", calendarExportFilename("Home meeting"))
        assertEquals("Work Plans.ics", calendarExportFilename("Work/Plans"))
        assertEquals("calendar.ics", calendarExportFilename("..."))
        assertTrue(calendarExportFilename("X".repeat(200)).length <= 84)
    }
}
