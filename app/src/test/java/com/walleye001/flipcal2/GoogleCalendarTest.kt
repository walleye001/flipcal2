package com.walleye001.flipcal2

import android.app.job.JobScheduler
import android.content.Context
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class GoogleCalendarTest : GoogleCredentialTestSupport() {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun createsGoogleCalendarsAndReportsPermissionFailuresWithoutCachingSuccess() {
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit().clear()
            .putString(MainActivity.KEY_ACCESS_TOKEN, "synthetic").commit()
        GoogleSettings.clearCache(context)
        val repository = GoogleCalendarRepository(context) { request ->
            assertEquals("POST", request.method)
            assertEquals("/calendar/v3/calendars", request.url.encodedPath)
            val buffer = okio.Buffer()
            request.body!!.writeTo(buffer)
            assertEquals("Family", JSONObject(buffer.readUtf8()).getString("summary"))
            GoogleHttpResponse(200, """{"id":"created","summary":"Family","timeZone":"UTC"}""")
        }
        assertEquals("created", repository.createCalendar("Family").id)
        assertEquals("created", repository.cachedCalendars().single().id)
        assertFalse(repository.cachedCalendars().single().isReadOnly)
        val denied = GoogleCalendarRepository(context) { GoogleHttpResponse(403, "") }
        assertThrows(IOException::class.java) { denied.createCalendar("Denied") }
        assertEquals(listOf("created"), repository.cachedCalendars().map { it.id })
    }

    @Test
    fun multiDayGoogleEventsDisplayAcrossDaysAndKeepOriginalTimingForEditing() {
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit().clear()
            .putString(MainActivity.KEY_ACCESS_TOKEN, "synthetic").commit()
        GoogleSettings.clearCache(context)
        val repository = GoogleCalendarRepository(context) { request ->
            GoogleHttpResponse(200, if (request.url.encodedPath.endsWith("/calendarList"))
                """{"items":[{"id":"calendar","summary":"Calendar","accessRole":"owner"}]}"""
            else """{"items":[{"id":"all-day","start":{"date":"2030-01-01"},"end":{"date":"2030-01-04"}}]}""")
        }
        val from = LocalDate.of(2030, 1, 2)
        val through = from.plusDays(2)
        val events = repository.refresh(from, through, true).events
        assertEquals(listOf("2030-01-02", "2030-01-03"), events.map { it.dateKey })
        assertTrue(events.all { it.occurrenceDateKey == "2030-01-01" && it.allDayEndDate == "2030-01-04" })
        assertEquals(events, repository.cached(from, through))
    }

    @Test
    fun syncRefreshesTokensCachesEventsAndRespectsCalendarToggles() {
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putString(MainActivity.KEY_ACCESS_TOKEN, "expired")
            .putString(MainActivity.KEY_REFRESH_TOKEN, "refresh").commit()
        GoogleSettings.clearCache(context)
        GoogleSettings.setCalendarEnabled(context, "disabled", false)
        val paths = mutableListOf<String>()
        val repository = GoogleCalendarRepository(context) { request ->
            paths.add(request.url.encodedPath)
            when {
                request.url.host == "oauth2.googleapis.com" -> GoogleHttpResponse(200, """{"access_token":"new"}""")
                request.header("Authorization") == "Bearer expired" -> GoogleHttpResponse(401, "")
                request.url.encodedPath.endsWith("/calendarList") -> GoogleHttpResponse(200,
                    """{"items":[{"id":"enabled","summary":"Enabled","accessRole":"owner"},{"id":"disabled","summary":"Disabled","accessRole":"reader"}]}""")
                request.url.encodedPath.contains("/enabled/events") -> GoogleHttpResponse(200,
                    """{"items":[{"id":"event","summary":"Test","start":{"dateTime":"2030-01-03T10:00:00Z"},"end":{"dateTime":"2030-01-03T11:00:00Z"}}]}""")
                else -> throw AssertionError("Unexpected request")
            }
        }
        val start = LocalDate.parse("2030-01-01")
        val end = LocalDate.parse("2030-01-10")
        val result = repository.refresh(start, end, true)
        val events = result.events
        assertTrue(result.failures.isEmpty())
        assertEquals(1, events.size)
        assertEquals("event", events.single().eventId)
        assertEquals("new", GoogleCredentialStore.get(context, MainActivity.KEY_ACCESS_TOKEN))
        assertFalse(paths.any { it.contains("/disabled/events") })
        assertEquals(events, repository.cached(start, end))
        GoogleSettings.setCalendarEnabled(context, "enabled", false)
        assertTrue(repository.cached(start, end)!!.isEmpty())
        assertNull(repository.cached(start.minusDays(1), end))
        val failed = GoogleCalendarRepository(context) { throw IOException("offline") }
        assertThrows(IOException::class.java) { failed.refresh(start, end, true) }
        GoogleSettings.setCalendarEnabled(context, "enabled", true)
        assertEquals(events, repository.cached(start, end))
        GoogleSettings.setEnabled(context, false)
        assertTrue(repository.cached(start, end)!!.isEmpty())
    }

    @Test
    fun googleAloneSchedulesBackgroundSyncAndCanBeDisabled() {
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putString(MainActivity.KEY_ACCESS_TOKEN, "test")
            .putInt(CalendarSettings.KEY_SYNC_MINUTES, 15).commit()
        context.getSharedPreferences(IcsFeedRepository.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val scheduler = context.getSystemService(JobScheduler::class.java)
        IcsFeedRefreshService.updateSchedule(context)
        assertTrue(scheduler.allPendingJobs.any {
            it.service.className == IcsFeedRefreshService::class.java.name && it.intervalMillis == 15 * 60_000L
        })
        GoogleSettings.setEnabled(context, false)
        IcsFeedRefreshService.updateSchedule(context)
        assertFalse(scheduler.allPendingJobs.any { it.service.className == IcsFeedRefreshService::class.java.name })
    }

    @Test
    fun failedCalendarKeepsItsCacheWhileOthersRefresh() {
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putString(MainActivity.KEY_ACCESS_TOKEN, "test").commit()
        GoogleSettings.clearCache(context)
        var failSecond = false
        val repository = GoogleCalendarRepository(context) { request ->
            when {
                request.url.encodedPath.endsWith("/calendarList") -> GoogleHttpResponse(200,
                    """{"items":[{"id":"one","summary":"One","accessRole":"owner"},{"id":"two","summary":"Two","accessRole":"reader"}]}""")
                request.url.encodedPath.contains("/two/events") && failSecond -> GoogleHttpResponse(403, "")
                else -> {
                    val title = if (request.url.encodedPath.contains("/one/events") && failSecond) "Updated" else "Original"
                    GoogleHttpResponse(200, """{"items":[{"id":"event","summary":"$title","start":{"date":"2030-01-03"},"end":{"date":"2030-01-04"}}]}""")
                }
            }
        }
        val start = LocalDate.parse("2030-01-01")
        val end = LocalDate.parse("2030-01-10")
        repository.refresh(start, end, true)
        failSecond = true
        val result = repository.refresh(start, end, true)
        assertEquals(1, result.failures.size)
        assertEquals("Updated", result.events.single { it.calendarId == "one" }.title)
        assertEquals("Original", result.events.single { it.calendarId == "two" }.title)
        assertEquals(result.events, repository.cached(start, end))
    }

    @Test
    fun settingsChangeDuringRefreshCannotWriteOldAccountCache() {
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putString(MainActivity.KEY_ACCESS_TOKEN, "test").commit()
        GoogleSettings.clearCache(context)
        val repository = GoogleCalendarRepository(context) { request ->
            if (request.url.encodedPath.endsWith("/calendarList")) {
                GoogleHttpResponse(200, """{"items":[{"id":"one","summary":"One","accessRole":"owner"}]}""")
            } else {
                GoogleSettings.forget(context)
                GoogleHttpResponse(200, """{"items":[]}""")
            }
        }
        val start = LocalDate.parse("2030-01-01")
        val end = LocalDate.parse("2030-01-10")
        assertThrows(IOException::class.java) { repository.refresh(start, end, true) }
        assertNull(repository.cached(start, end))
        assertFalse(GoogleSettings.connected(context))
    }

    @Test
    fun remindersAreScopedByCalendarAndDisabledCalendarsAreCleared() {
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putString(MainActivity.KEY_ACCESS_TOKEN, "test").commit()
        val repository = GoogleCalendarRepository(context) { request ->
            if (request.url.encodedPath.endsWith("/calendarList")) {
                GoogleHttpResponse(200, """{"items":[{"id":"one","summary":"One","defaultReminders":[{"method":"popup","minutes":10}]},{"id":"two","summary":"Two","defaultReminders":[{"method":"popup","minutes":10}]}]}""")
            } else {
                val start = java.time.Instant.now().plusSeconds(3600).toString()
                GoogleHttpResponse(200, """{"items":[{"id":"event","summary":"Reminder","start":{"dateTime":"$start"},"reminders":{"useDefault":true}}]}""")
            }
        }
        GoogleReminders.cancelAll(context)
        GoogleReminders.reschedule(context, repository)
        val alarms = context.getSharedPreferences("google_reminder_alarms", Context.MODE_PRIVATE)
        assertTrue(alarms.contains("calendar:" + reminderKey("one")))
        assertTrue(alarms.contains("calendar:" + reminderKey("two")))
        GoogleSettings.setCalendarEnabled(context, "one", false)
        GoogleReminders.cancelCalendar(context, "one")
        assertFalse(alarms.contains("calendar:" + reminderKey("one")))
        assertTrue(alarms.contains("calendar:" + reminderKey("two")))
        GoogleReminders.reschedule(context, repository)
        assertFalse(alarms.contains("calendar:" + reminderKey("one")))
        assertTrue(alarms.contains("calendar:" + reminderKey("two")))
        GoogleReminders.cancelAll(context)
    }

    @Test
    fun localExportPreservesSeriesExclusionsAndOccurrenceScope() {
        val event = LocalEvent("id", "local:default", "Meeting", LocalDate.parse("2030-01-01"),
            600, 660, false, "Office", "Notes", "📅", "WEEKLY", listOf(10),
            setOf(LocalDate.parse("2030-01-08")))
        val series = GoogleExport.local(event, null)
        assertEquals("2030-01-01T10:00:00", series.getJSONObject("start").getString("dateTime"))
        assertEquals("RRULE:FREQ=WEEKLY", series.getJSONArray("recurrence").getString(0))
        assertTrue(series.getJSONArray("recurrence").getString(1).contains("20300108T100000"))
        assertEquals(10, series.getJSONObject("reminders").getJSONArray("overrides")
            .getJSONObject(0).getInt("minutes"))
        val occurrence = GoogleExport.local(event, LocalDate.parse("2030-01-15"))
        assertEquals("2030-01-15T10:00:00", occurrence.getJSONObject("start").getString("dateTime"))
        assertFalse(occurrence.has("recurrence"))
        assertThrows(IllegalArgumentException::class.java) {
            GoogleExport.local(event, LocalDate.parse("2030-01-08"))
        }
    }

    @Test
    fun externalAllDayEventKeepsExclusiveEndDate() {
        val event = CalendarEvent("Trip", "All day", "All day", true, "Feed", null, false,
            "2030-01-01", allDayEndDate = "2030-01-03", source = CalendarSource.ICAL)
        val payload = GoogleExport.external(event)
        assertEquals("2030-01-01", payload.getJSONObject("start").getString("date"))
        assertEquals("2030-01-03", payload.getJSONObject("end").getString("date"))
        assertNotNull(JSONObject(payload.toString()))
    }
}
