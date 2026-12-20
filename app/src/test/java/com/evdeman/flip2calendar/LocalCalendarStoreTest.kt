package com.evdeman.flip2calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class LocalCalendarStoreTest {
    @Test
    fun persistsMultiDaySecondsAndDisplaysOnlyOverlappingDaysWithoutDuplicatingReminders() {
        val store = LocalCalendarStore.get(RuntimeEnvironment.getApplication())
        val date = LocalDate.of(2030, 1, 1)
        val event = LocalEvent("overnight", LocalCalendarStore.DEFAULT_ID, "Overnight", date,
            23 * 60, 60, false, "", "", "", "", listOf(10), endDate = date.plusDays(2),
            startSecond = 17, endSecond = 42)
        store.save(event)
        store.close()
        assertEquals(event, store.events().single())
        val displayed = localDisplayEvents(store, date.plusDays(1), date.plusDays(3))
        assertEquals(listOf("2030-01-02", "2030-01-03"), displayed.map { it.dateKey })
        assertTrue(displayed.all { it.occurrenceDateKey == "2030-01-01" })
        val zone = java.time.ZoneId.of("UTC")
        val alarms = planLocalReminders(store.events(), mapOf(event.calendarId to "Device"),
            date.atStartOfDay(zone).toInstant().toEpochMilli(), zone)
        assertEquals(1, alarms.size)
        assertEquals(event.startAt().atZone(zone).minusMinutes(10).toInstant().toEpochMilli(), alarms.single().time)
        val midnight = event.copy(endDate = date.plusDays(1), endMinutes = 0, endSecond = 0)
        store.save(midnight)
        assertEquals(listOf("2030-01-01"), localDisplayEvents(store, date, date.plusDays(2)).map { it.dateKey })
    }

    @Test
    fun upgradesOldLocalDatabaseWithoutLosingCalendarsEventsOrExclusions() {
        val context = RuntimeEnvironment.getApplication()
        val path = context.getDatabasePath("local-calendars.db")
        path.parentFile!!.mkdirs()
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            db.execSQL("CREATE TABLE calendars(id TEXT PRIMARY KEY, name TEXT NOT NULL)")
            db.execSQL("""CREATE TABLE events(id TEXT PRIMARY KEY, calendar_id TEXT NOT NULL,
                title TEXT NOT NULL,event_date TEXT NOT NULL,start_minutes INTEGER NOT NULL,end_minutes INTEGER NOT NULL,
                all_day INTEGER NOT NULL,location TEXT NOT NULL,description TEXT NOT NULL,tag TEXT NOT NULL,
                recurrence TEXT NOT NULL,reminders TEXT NOT NULL)""")
            db.execSQL("CREATE TABLE exclusions(event_id TEXT NOT NULL,event_date TEXT NOT NULL,PRIMARY KEY(event_id,event_date))")
            db.execSQL("INSERT INTO calendars VALUES('local:default','Device')")
            db.execSQL("INSERT INTO events VALUES('old','local:default','Old','2030-01-01',600,660,0,'','','','WEEKLY','10')")
            db.execSQL("INSERT INTO exclusions VALUES('old','2030-01-08')")
            db.version = 1
        }
        val store = LocalCalendarStore.get(context)
        val event = store.events().single()
        assertEquals("Old", event.title)
        assertEquals(event.date, event.endDate)
        assertEquals(0, event.startSecond)
        assertEquals(setOf(LocalDate.of(2030, 1, 8)), event.excludedDates)
        assertEquals("Device", store.calendars().single().name)
        store.save(event.copy(endDate = event.date.plusDays(1), endSecond = 12))
        assertEquals(12, store.events().single().endSecond)
    }

    @Test
    fun mixedExportDeletionIsAtomicAndRespectsOccurrenceScope() {
        val store = LocalCalendarStore.get(RuntimeEnvironment.getApplication())
        val day = LocalDate.of(2030, 1, 1)
        val series = LocalEvent("series", LocalCalendarStore.DEFAULT_ID, "Weekly", day,
            600, 660, false, "", "", "", "WEEKLY", emptyList())
        val single = series.copy(id = "single", title = "Single", recurrence = "")
        store.importEvents(listOf(series, single))
        val occurrence = day.plusWeeks(1)
        val selections = listOf(ExportedLocalEvent(single, null), ExportedLocalEvent(series, occurrence))
        store.save(series.copy(title = "Changed"))
        assertThrows(IllegalStateException::class.java) { store.deleteExportedSelections(selections) }
        assertEquals(setOf("single", "series"), store.events().map { it.id }.toSet())
        assertTrue(store.events().first { it.id == "series" }.excludedDates.isEmpty())
        store.save(series)
        store.deleteExportedSelections(selections)
        val remaining = store.events().single()
        assertEquals("series", remaining.id)
        assertEquals(setOf(occurrence), remaining.excludedDates)
    }

    @Test
    fun invalidOccurrenceRollsBackOtherDeletions() {
        val store = LocalCalendarStore.get(RuntimeEnvironment.getApplication())
        val event = LocalEvent("event", LocalCalendarStore.DEFAULT_ID, "Event", LocalDate.of(2030, 1, 1),
            600, 660, false, "", "", "", "", emptyList())
        val series = event.copy(id = "series", recurrence = "WEEKLY")
        store.importEvents(listOf(event, series))
        assertThrows(IllegalStateException::class.java) {
            store.deleteExportedSelections(listOf(
                ExportedLocalEvent(event, null), ExportedLocalEvent(series, series.date.plusDays(1))))
        }
        assertEquals(setOf("event", "series"), store.events().map { it.id }.toSet())
    }

    @Test
    fun importPreservesExclusionsAndRollsBackOnFailure() {
        val store = LocalCalendarStore.get(RuntimeEnvironment.getApplication())
        val event = LocalEvent("imported", LocalCalendarStore.DEFAULT_ID, "Test", LocalDate.of(2030, 1, 1),
            600, 660, false, "", "", "", "WEEKLY", emptyList(), setOf(LocalDate.of(2030, 1, 8)))
        store.importEvents(listOf(event))
        assertEquals(event.excludedDates, store.events().single().excludedDates)
        try {
            store.importEvents(listOf(event.copy(id = "new"), event.copy(id = "bad", calendarId = "missing")))
            throw AssertionError("Expected foreign key failure")
        } catch (_: android.database.sqlite.SQLiteConstraintException) {
            assertEquals(listOf("imported"), store.events().map { it.id })
        }
    }

    @Test
    fun persistsCalendarsAndRecurringEditsAndDeletes() {
        val store = LocalCalendarStore.get(RuntimeEnvironment.getApplication())
        assertEquals("Device", store.calendars().single().name)
        store.createCalendar("Work")
        val calendar = store.calendars().last()
        val original = LocalEvent("event", calendar.id, "Meeting", LocalDate.of(2030, 1, 1), 600, 660,
            false, "", "", "Work", "WEEKLY", listOf(10, 30))
        store.save(original)
        val occurrence = LocalDate.of(2030, 1, 8)
        store.save(original.copy(title = "Moved", date = occurrence.plusDays(1), endDate = occurrence.plusDays(1)), occurrence)
        store.close()

        val events = store.events()
        val series = events.first { it.id == original.id }
        assertEquals(setOf(occurrence), series.excludedDates)
        assertEquals(listOf(10, 30), series.reminders)
        assertEquals("", events.first { it.title == "Moved" }.recurrence)
        try {
            store.deleteExported(listOf(series.copy(title = "Outdated")))
            throw AssertionError("Changed events must not be deleted")
        } catch (_: IllegalStateException) {
            assertEquals(2, store.events().size)
        }
        store.deleteExported(listOf(series), LocalDate.of(2030, 1, 15))
        assertTrue(store.events().first { it.id == original.id }.excludedDates.contains(LocalDate.of(2030, 1, 15)))
        val updatedSeries = store.events().first { it.id == original.id }
        store.save(updatedSeries.copy(date = updatedSeries.date.plusDays(1), endDate = updatedSeries.endDate.plusDays(1)), shiftExclusions = 1)
        assertEquals(setOf(occurrence.plusDays(1), LocalDate.of(2030, 1, 16)),
            store.events().first { it.id == original.id }.excludedDates)
        store.delete(original.id)
        assertFalse(store.events().any { it.id == original.id })
        store.deleteCalendar(calendar.id)
        assertTrue(store.events().isEmpty())
        assertEquals(1, store.calendars().size)
    }
}
