package com.evdeman.flip2calendar

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.os.Bundle
import android.os.SystemClock
import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import java.io.File
import okhttp3.HttpUrl.Companion.toHttpUrl
import net.fortuna.ical4j.model.component.CalendarComponent
import net.fortuna.ical4j.model.component.VEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ICalendarDeviceCompatibilityTest {
    @Test
    fun supportsMultiDaySecondsAndExclusiveAllDayEndsOnAndroid() {
        val day = LocalDate.of(2030, 1, 1)
        val zone = ZoneId.systemDefault()
        val event = LocalEvent("synthetic-timing", "icloud:synthetic", "Synthetic timing", day,
            23 * 60, 60, false, "", "", "", "", emptyList(), endDate = day.plusDays(2),
            startSecond = 17, endSecond = 42)
        for (value in listOf(event, event.copy(allDay = true, startMinutes = 0, endMinutes = 0,
                startSecond = 0, endSecond = 0))) {
            val data = ICalendarCodec.create(value, value.id, zone)
            val read = ICalendarCodec.readEditable(data, value.id, value.calendarId)
            assertEquals(value, read.event)
            val display = CalendarEvent(value.title, "", "", value.allDay, "Synthetic", null, false,
                value.date.toString(), startMillis = value.startAt().atZone(zone).toInstant().toEpochMilli(),
                endMillis = value.endAt().atZone(zone).toInstant().toEpochMilli(),
                allDayEndDate = if (value.allDay) value.endDate.plusDays(1).toString() else null)
            assertEquals(value, transferOccurrence(display).copy(id = value.id, calendarId = value.calendarId))
            val google = GoogleExport.local(value, null)
            if (value.allDay) assertEquals("2030-01-04", google.getJSONObject("end").getString("date"))
            else assertEquals("2030-01-03T01:00:42", google.getJSONObject("end").getString("dateTime"))
        }
    }

    private fun syntheticState(day: LocalDate): ICloudAccountState {
        val calendar = DavCalendar("https://caldav.icloud.com/home/fixture/".toHttpUrl(), "Fixture", true)
        val records = (0 until 234).map { index ->
            val date = if (index < 23) day.plusDays((index % 7).toLong()) else day.minusDays(60)
            val basic = date.toString().replace("-", "")
            val times = if (index < 23) listOf(
                "DTSTART;TZID=America/New_York:${basic}T090000",
                "DTEND;TZID=America/New_York:${basic}T100000"
            ) else listOf("DTSTART;VALUE=DATE:$basic",
                "DTEND;VALUE=DATE:${date.plusDays(1).toString().replace("-", "")}")
            val data = (listOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//fixture//EN",
                "BEGIN:VEVENT", "UID:fixture-$index", "DTSTAMP:20260101T000000Z") + times +
                listOf("SUMMARY:Fixture $index", "LOCATION:Room", """DESCRIPTION:One\nTwo""",
                    "X-FIXTURE:Preserved", "END:VEVENT", "END:VCALENDAR", "")).joinToString("\r\n")
            ICloudEventRecord("fixture-$index", calendar.url.toString(), "fixture-$index",
                null, null, null, data, null, null, null, false, null)
        }
        return ICloudAccountState("icloud:fixture", calendar, records, 0)
    }

    @Test
    fun measuresColdLoadingOf234SyntheticItems() {
        val day = LocalDate.of(2026, 12, 19)
        val state = syntheticState(day)
        val cache = ICloudDisplayCache()
        val zone = ZoneId.of("America/New_York")
        val started = SystemClock.elapsedRealtime()
        val initial = cache.read(state, day, day, zone)
        val initialMs = SystemClock.elapsedRealtime() - started
        val nextStarted = SystemClock.elapsedRealtime()
        val next = cache.read(state, day.plusDays(1), day.plusDays(1), zone)
        val nextMs = SystemClock.elapsedRealtime() - nextStarted
        val nextMonth = day.plusMonths(1)
        val newRangeStarted = SystemClock.elapsedRealtime()
        val newRange = cache.read(state, nextMonth, nextMonth, zone)
        val newRangeMs = SystemClock.elapsedRealtime() - newRangeStarted
        assertEquals(0, newRange.events.size)
        val olderDay = day.minusDays(60)
        val olderStarted = SystemClock.elapsedRealtime()
        val older = cache.read(state, olderDay, olderDay, zone)
        val olderMs = SystemClock.elapsedRealtime() - olderStarted
        assertEquals(211, older.events.size)
        assertEquals(0, older.unsupported)
        val backStarted = SystemClock.elapsedRealtime()
        val previous = cache.read(state, day, day, zone)
        val backMs = SystemClock.elapsedRealtime() - backStarted
        assertEquals(4, initial.events.size)
        assertEquals(4, next.events.size)
        assertEquals(0, initial.unsupported)
        assertSame(initial.events.first(), previous.events.first())
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply {
            putLong("synthetic_initial_load_ms", initialMs)
            putLong("synthetic_next_day_ms", nextMs)
            putLong("synthetic_previous_window_ms", backMs)
            putLong("synthetic_new_month_ms", newRangeMs)
            putLong("synthetic_211_older_events_ms", olderMs)
        })
    }

    // Instrumentation uses the app UID; isolate fixtures in a dedicated cache directory.
    private val fixtureContext by lazy {
        object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun getApplicationContext(): Context = this
            override fun getNoBackupFilesDir(): File =
                File(cacheDir, "synthetic-icloud-cache-benchmark").also {
                    check(it.isDirectory || it.mkdirs()) { "Could not create synthetic benchmark directory" }
                }
        }
    }

    private fun persistentFixtureStore() = ICloudStore.get(
        fixtureContext,
        UUID.fromString("00000000-0000-4000-8000-000000000234"))

    private fun deleteFixtureDatabase(removeDirectory: Boolean) {
        val directory = fixtureContext.noBackupFilesDir
        val file = File(directory, "icloud-00000000-0000-4000-8000-000000000234.db")
        check(!file.exists() || SQLiteDatabase.deleteDatabase(file)) { "Could not remove synthetic benchmark database" }
        // This phone's SQLite implementation retains these files after database deletion.
        for (suffix in listOf("-temp", "-journal-tempj")) {
            val temporary = File(directory, file.name + suffix)
            check(!temporary.exists() || temporary.delete()) { "Could not remove synthetic SQLite deletion file" }
        }
        if (removeDirectory) check(directory.delete()) { "Could not remove synthetic benchmark directory" }
    }

    private fun preparePersistentSyntheticDisplay() {
        val day = LocalDate.of(2026, 12, 19)
        val fixture = syntheticState(day)
        val calendar = requireNotNull(fixture.selected)
        val store = persistentFixtureStore()
        store.close()
        deleteFixtureDatabase(removeDirectory = false)
        store.clear()
        store.selectCalendar(calendar)
        store.refresh(calendar, fixture.events.map {
            DavResource(calendar.url.newBuilder().addPathSegment("${it.id}.ics").build(),
                "\"fixture\"", requireNotNull(it.localData))
        })
        val state = fixture.copy(events = store.events(calendar.url.toString()))
        ICloudDisplayCache().read(state, day, day, ZoneId.of("America/New_York"), store)
        store.close()
    }

    @Test
    fun measuresRestoredPersistentDisplay() {
        if (InstrumentationRegistry.getArguments().getString("prepare_persistent_fixture") == "true") {
            preparePersistentSyntheticDisplay()
            return
        }
        val day = LocalDate.of(2026, 12, 19)
        val zone = ZoneId.of("America/New_York")
        val store = persistentFixtureStore()
        var started = SystemClock.elapsedRealtime()
        if (store.selectedCalendar() == null) {
            preparePersistentSyntheticDisplay()
            started = SystemClock.elapsedRealtime()
        }
        val saved = requireNotNull(store.cachedDisplay("icloud:fixture", day, day, zone))
        val restoredMs = SystemClock.elapsedRealtime() - started
        assertEquals(4, saved.events.size)
        val refreshStarted = SystemClock.elapsedRealtime()
        val calendar = requireNotNull(store.selectedCalendar())
        val state = ICloudAccountState("icloud:fixture", calendar, store.events(calendar.url.toString()), 0)
        val refreshed = ICloudDisplayCache().read(state, day, day, zone, store)
        val refreshMs = SystemClock.elapsedRealtime() - refreshStarted
        assertEquals(saved.events, refreshed.events)
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply {
            putLong("synthetic_persistent_display_ms", restoredMs)
            putLong("synthetic_unchanged_refresh_ms", refreshMs)
        })
        store.close()
        deleteFixtureDatabase(removeDirectory = true)
    }

    @Test
    fun displaysRelativeAlarmTimesOnAndroid() {
        val day = LocalDate.of(2026, 12, 19)
        val zone = ZoneId.of("UTC")
        val fixture = syntheticState(day)
        val data = ICalendarCodec.create(LocalEvent("fixture", fixture.calendarId, "Alarm",
            day, 540, 600, false, "", "", "", "", listOf(15)), "fixture", zone)
        val state = fixture.copy(events = listOf(fixture.events.first().copy(localData = data)))
        val event = ICloudDisplayCache().read(state, day, day, zone).events.single()
        assertEquals(listOf(day.atTime(8, 45).atZone(zone).toInstant().toEpochMilli()), event.reminderMillis)
        assertEquals(0, ICloudDisplayCache().read(state, day, day, zone).unsupported)
    }

    @Test
    fun readsAndEditsEscapedEventsWithTimezonesAndLists() {
        val input = listOf(
            "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//test//EN",
            "BEGIN:VEVENT", "UID:test-uid", "DTSTAMP:20260101T000000Z",
            "DTSTART;TZID=America/New_York:20260301T090000",
            "DTEND;TZID=America/New_York:20260301T100000",
            "RRULE:FREQ=WEEKLY;COUNT=4",
            """SUMMARY:Slash\\\, comma\nnext""",
            """CATEGORIES:one\, two,backslash\\n""",
            """RESOURCES:projector\, screen,table""",
            """REQUEST-STATUS:2.0;Complete\; fine;More\, info""",
            """X-UNKNOWN:Keep\\\, this\; value\nnext""",
            "X-LINK;VALUE=URI:https://example.invalid/a,b;c",
            "END:VEVENT", "END:VCALENDAR", ""
        ).joinToString("\r\n")
        val zone = ZoneId.of("America/New_York")
        val occurrences = ICloudEventReader.read(input, LocalDate.of(2026, 3, 1),
            LocalDate.of(2026, 3, 15), zone)
        assertEquals(3, occurrences.size)
        assertEquals("Slash\\, comma\nnext", occurrences.first().title)
        val updated = ICalendarCodec.updateMasterText(input, "test-uid", ICalendarTextChanges(location = "Room"))
        val event = ICalendarCodec.parse(updated).getComponents<CalendarComponent>()
            .filterIsInstance<VEvent>().single()
        assertEquals("""one\, two,backslash\\n""", event.propertyList.all.single { it.name == "CATEGORIES" }.value)
        assertEquals("Keep\\, this; value\nnext", event.propertyList.all.single { it.name == "X-UNKNOWN" }.value)
        assertTrue(updated.contains("X-LINK;VALUE=URI:https://example.invalid/a,b;c"))
    }

    @Test
    fun createsTaggedRecurringEventInLocalTimezone() {
        val event = LocalEvent("id", "icloud", "Test", LocalDate.of(2026, 3, 1), 540, 600, false,
            "", "", "test", "WEEKLY", emptyList())
        val data = ICalendarCodec.create(event, "test-uid", ZoneId.of("America/New_York"))
        assertTrue(data.contains("BEGIN:VTIMEZONE"))
        assertTrue(data.contains("CATEGORIES:test"))
        assertEquals(2, ICloudEventReader.read(data, LocalDate.of(2026, 3, 1),
            LocalDate.of(2026, 3, 8), ZoneId.of("America/New_York")).size)
    }
}
