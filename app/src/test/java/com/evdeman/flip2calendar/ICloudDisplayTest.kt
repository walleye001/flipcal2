package com.evdeman.flip2calendar

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ICloudDisplayTest {
    private val url = "https://caldav.icloud.com/home/family/".toHttpUrl()
    private val selected = DavCalendar(url, "Family", true)
    private val day = LocalDate.of(2026, 6, 2)

    private fun record(id: String, data: String, error: String? = null) =
        ICloudEventRecord(id, url.toString(), "", null, null, null, data, null, null, null, false, error)

    private fun state(vararg events: ICloudEventRecord) =
        ICloudAccountState("icloud:account", selected, events.toList(), 0)

    private fun calendar(event: String) = listOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//test//EN",
        event, "END:VCALENDAR", "").joinToString("\r\n")

    @Test
    fun showsMultiDayEventsAsWritableWithTheirOriginalStartDate() {
        val data = calendar(listOf("BEGIN:VEVENT", "UID:trip", "DTSTAMP:20260101T000000Z",
            "DTSTART;VALUE=DATE:20260601", "DTEND;VALUE=DATE:20260604",
            "SUMMARY:Trip", "END:VEVENT").joinToString("\r\n"))
        val result = iCloudDisplayEvents(state(record("trip", data)), day, day, ZoneId.of("UTC"))
        assertEquals(1, result.events.size)
        assertEquals("Trip", result.events.single().title)
        assertEquals("2026-06-02", result.events.single().dateKey)
        assertFalse(result.events.single().isReadOnly)
        assertEquals("2026-06-01", result.events.single().occurrenceDateKey)
        assertEquals(0, result.viewOnly)
        assertEquals(0, result.unsupported)
    }

    @Test
    fun showsSupportedEventAsWritableAndCountsUnreadableResources() {
        val event = LocalEvent("id", "icloud:account", "Lunch", day, 0, 0, true,
            "", "", "", "", emptyList())
        val valid = ICalendarCodec.create(event, "lunch", ZoneId.of("UTC"))
        val result = iCloudDisplayEvents(state(record("valid", valid), record("invalid", "not a calendar")),
            day, day, ZoneId.of("UTC"))
        assertEquals(1, result.events.size)
        assertEquals("Lunch", result.events.single().title)
        assertFalse(result.events.single().isReadOnly)
        assertEquals(1, result.unsupported)
        assertEquals(0, result.viewOnly)
    }

    @Test
    fun cachedWindowFiltersDaysAndRefreshesAfterSnapshotChanges() {
        val cache = ICloudDisplayCache()
        val event = LocalEvent("id", "icloud:account", "Today", day, 0, 0, true,
            "", "", "", "", emptyList())
        val today = record("today", ICalendarCodec.create(event, "today", ZoneId.of("UTC")))
        val tomorrow = record("tomorrow", ICalendarCodec.create(event.copy(title = "Tomorrow",
            date = day.plusDays(1), endDate = day.plusDays(1)), "tomorrow", ZoneId.of("UTC")))
        val snapshot = state(today, tomorrow)
        val first = cache.read(snapshot, day, day, ZoneId.of("UTC"))
        assertEquals(listOf("Today"), first.events.map { it.title })
        assertEquals(listOf("Tomorrow"), cache.read(snapshot, day.plusDays(1), day.plusDays(1),
            ZoneId.of("UTC")).events.map { it.title })
        assertSame(first.events.single(), cache.read(snapshot, day, day, ZoneId.of("UTC")).events.single())
        val changed = state(today.copy(localData = today.localData!!.replace("SUMMARY:Today", "SUMMARY:Updated")),
            tomorrow)
        assertEquals(listOf("Updated"), cache.read(changed, day, day, ZoneId.of("UTC")).events.map { it.title })
    }

    @Test
    fun returningToARecentWindowDoesNotReparseIt() {
        val event = LocalEvent("id", "icloud:account", "Monthly", day, 0, 0, true,
            "", "", "", "MONTHLY", emptyList())
        val snapshot = state(record("monthly", ICalendarCodec.create(event, "monthly", ZoneId.of("UTC"))))
        val cache = ICloudDisplayCache()
        val first = cache.read(snapshot, day, day, ZoneId.of("UTC"))
        for (month in 1L..3L) {
            assertEquals(1, cache.read(snapshot, day.plusMonths(month), day.plusMonths(month),
                ZoneId.of("UTC")).events.size)
        }
        assertSame(first.events.single(), cache.read(snapshot, day, day, ZoneId.of("UTC")).events.single())
        cache.read(snapshot, day.plusMonths(4), day.plusMonths(4), ZoneId.of("UTC"))
        assertSame(first.events.single(), cache.read(snapshot, day, day, ZoneId.of("UTC")).events.single())
    }

    @Test
    fun cachedViewOnlyNoticeCountsOnlyItemsOnTheRequestedDay() {
        val data = calendar(listOf("BEGIN:VEVENT", "UID:trip", "DTSTAMP:20260101T000000Z",
            "DTSTART;VALUE=DATE:20260601", "DTEND;VALUE=DATE:20260604",
            "SUMMARY:Trip", "ORGANIZER:mailto:synthetic@example.invalid", "END:VEVENT").joinToString("\r\n"))
        val snapshot = state(record("trip", data))
        val cache = ICloudDisplayCache()
        assertEquals(1, cache.read(snapshot, day, day, ZoneId.of("UTC")).viewOnly)
        assertEquals(0, cache.read(snapshot, day.plusDays(5), day.plusDays(5), ZoneId.of("UTC")).viewOnly)
    }

    @Test
    fun prefetchDoesNotHideAnEventBecauseOfADaylightSavingGapOutsideTheRequestedDay() {
        val data = calendar(listOf("BEGIN:VEVENT", "UID:early", "DTSTAMP:20260101T000000Z",
            "DTSTART;TZID=America/New_York:20260301T023000",
            "DTEND;TZID=America/New_York:20260301T033000", "RRULE:FREQ=DAILY",
            "SUMMARY:Early", "END:VEVENT").joinToString("\r\n"))
        val date = LocalDate.of(2026, 3, 1)
        val result = ICloudDisplayCache().read(state(record("early", data)), date, date,
            ZoneId.of("America/New_York"))
        assertEquals(0, result.unsupported)
        assertEquals(listOf("Early"), result.events.map { it.title })
    }

    @Test
    fun respectsPermissionAndConflictWithoutHidingLocalData() {
        val event = LocalEvent("id", "icloud:account", "Lunch", day, 0, 0, true,
            "", "", "", "", emptyList())
        val data = ICalendarCodec.create(event, "lunch", ZoneId.of("UTC"))
        val conflict = state(record("valid", data, "CONFLICT"))
        assertTrue(iCloudDisplayEvents(conflict, day, day, ZoneId.of("UTC")).events.single().isReadOnly)
        assertTrue(iCloudDisplayEvents(conflict.copy(selected = selected.copy(writable = false)),
            day, day, ZoneId.of("UTC")).events.single().isReadOnly)
    }

    @Test
    fun preparedEventsRemainAvailableBeyondFourWindowsAndRefreshPermissionsAndTimezone() {
        val data = calendar(listOf("BEGIN:VEVENT", "UID:future", "DTSTAMP:20260101T000000Z",
            "DTSTART:20261202T010000Z", "DTEND:20261202T020000Z", "SUMMARY:Future",
            "END:VEVENT").joinToString("\r\n"))
        val snapshot = state(record("future", data))
        val cache = ICloudDisplayCache()
        for (month in 0L..6L) cache.read(snapshot, day.plusMonths(month), day.plusMonths(month), ZoneId.of("UTC"))
        val future = day.plusMonths(6)
        assertEquals(listOf("Future"), cache.read(snapshot, future, future, ZoneId.of("UTC")).events.map { it.title })
        val readOnly = snapshot.copy(selected = selected.copy(writable = false))
        assertTrue(cache.read(readOnly, future, future, ZoneId.of("UTC")).events.single().isReadOnly)
        assertEquals(0, cache.read(snapshot, future, future, ZoneId.of("America/New_York")).events.size)
        assertEquals(listOf("Future"), cache.read(snapshot, future.minusDays(1), future.minusDays(1),
            ZoneId.of("America/New_York")).events.map { it.title })
    }

    @Test
    fun persistentDisplaySurvivesReopeningAndKeepsOldEventsUntilChangedResourcesAreRefreshed() {
        val store = ICloudStore.get(RuntimeEnvironment.getApplication(), UUID.randomUUID())
        store.selectCalendar(selected)
        fun data(title: String, uid: String) = ICalendarCodec.create(LocalEvent(uid, "icloud:account",
            title, day, 0, 0, true, "", "", "", "", emptyList()), uid, ZoneId.of("UTC"))
        val first = DavResource(url.newBuilder().addPathSegment("first.ics").build(), "\"1\"", data("First", "first"))
        val second = DavResource(url.newBuilder().addPathSegment("second.ics").build(), "\"1\"", data("Second", "second"))
        store.refresh(selected, listOf(first, second))
        fun snapshot() = ICloudAccountState("icloud:account", selected, store.events(url.toString()), 0)
        val initial = ICloudDisplayCache().read(snapshot(), day, day, ZoneId.of("UTC"), store)
        store.close()
        assertEquals(initial.events, store.cachedDisplay("icloud:account", day, day, ZoneId.of("UTC"))!!.events)

        store.refresh(selected, listOf(first, second.copy(etag = "\"2\"", calendarData = data("Changed", "second"))))
        assertEquals(setOf("First", "Second"), store.cachedDisplay("icloud:account", day, day,
            ZoneId.of("UTC"))!!.events.map { it.title }.toSet())
        assertEquals(null, store.cachedDisplay("icloud:account", day, day, ZoneId.of("UTC"), requireCurrent = true))
        val refreshed = ICloudDisplayCache().read(snapshot(), day, day, ZoneId.of("UTC"), store)
        assertEquals(setOf("First", "Changed"), refreshed.events.map { it.title }.toSet())
        assertEquals(refreshed.events, store.cachedDisplay("icloud:account", day, day, ZoneId.of("UTC"))!!.events)
        assertEquals(refreshed.events, store.cachedDisplay("icloud:account", day, day,
            ZoneId.of("UTC"), requireCurrent = true)!!.events)
        store.refresh(selected, listOf(first))
        assertEquals(listOf("First"), store.cachedDisplay("icloud:account", day, day,
            ZoneId.of("UTC"))!!.events.map { it.title })
        assertEquals(null, store.cachedDisplay("icloud:account", day, day, ZoneId.of("America/New_York")))
        store.clear()
        assertEquals(null, store.cachedDisplay("icloud:account", day, day, ZoneId.of("UTC")))
    }

    @Test
    fun persistentDisplayRestoresReminderDetailsAndCurrentPermissionsWithoutReparsing() {
        val store = ICloudStore.get(RuntimeEnvironment.getApplication(), UUID.randomUUID())
        store.selectCalendar(selected)
        val data = calendar(listOf("BEGIN:VEVENT", "UID:alarm", "DTSTAMP:20260101T000000Z",
            "DTSTART:20260602T090000Z", "DTEND:20260602T100000Z", "SUMMARY:Alarm",
            "BEGIN:VALARM", "ACTION:DISPLAY", "DESCRIPTION:Reminder", "TRIGGER:-PT15M",
            "END:VALARM", "END:VEVENT").joinToString("\r\n"))
        store.refresh(selected, listOf(DavResource(url.newBuilder().addPathSegment("alarm.ics").build(), "\"1\"", data)))
        val snapshot = ICloudAccountState("icloud:account", selected, store.events(url.toString()), 0)
        val display = ICloudDisplayCache().read(snapshot, day, day, ZoneId.of("UTC"), store)
        val alarm = display.events.single()
        assertEquals(listOf(alarm.startMillis!! - 15 * 60_000L), alarm.reminderMillis)
        store.selectCalendar(selected.copy(writable = false))
        assertTrue(store.cachedDisplay("icloud:account", day, day, ZoneId.of("UTC"))!!.events.single().isReadOnly)
        store.selectCalendar(selected)
        val restored = store.cachedDisplay("icloud:account", day, day, ZoneId.of("UTC"))!!.events.single()
        assertEquals(alarm, restored)
    }

    @Test
    fun upgradingExistingDatabaseAddsDisplayCacheWithoutLosingQueuedChanges() {
        val store = ICloudStore.get(RuntimeEnvironment.getApplication(), UUID.randomUUID())
        store.selectCalendar(selected)
        val data = ICalendarCodec.create(LocalEvent("id", "icloud:account", "Pending", day,
            0, 0, true, "", "", "", "", emptyList()), "pending", ZoneId.of("UTC"))
        store.queueCreate(selected, "pending", data)
        store.writableDatabase.apply {
            execSQL("DROP TABLE display_events")
            execSQL("DROP TABLE display_cache")
            execSQL("DROP TABLE display_ranges")
            version = 1
        }
        store.close()
        assertEquals(1, store.pendingCount())
        assertEquals(selected, store.selectedCalendar())
        val snapshot = ICloudAccountState("icloud:account", selected, store.events(url.toString()), 1)
        ICloudDisplayCache().read(snapshot, day, day, ZoneId.of("UTC"), store)
        assertEquals(listOf("Pending"), store.cachedDisplay("icloud:account", day, day,
            ZoneId.of("UTC"))!!.events.map { it.title })
    }
}
