package com.walleye001.flipcal2

import android.content.Context
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@LooperMode(LooperMode.Mode.PAUSED)
class GoogleExportFlowTest : GoogleCredentialTestSupport() {
    @Test
    fun unifiedGoogleToDeviceTransferPreservesTimingAndUsesConditionalDeletion() {
        googleToDevice(delete = true, changed = false)
    }

    @Test
    fun changedGoogleOriginalCannotBeDeletedAfterCopy() {
        googleToDevice(delete = true, changed = true)
    }

    @Test
    fun keepingGoogleOriginalNeverSendsDelete() {
        googleToDevice(delete = false, changed = false)
    }

    @Test
    fun changedGoogleAccountSettingsPreventOriginalDeletion() {
        googleToDevice(delete = true, changed = false, settingsChanged = true)
    }

    private fun googleToDevice(delete: Boolean, changed: Boolean, settingsChanged: Boolean = false) {
        val context = RuntimeEnvironment.getApplication()
        val controller = Robolectric.buildActivity(SetupActivity::class.java).setup()
        val activity = controller.get()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(MainActivity.KEY_ACCESS_TOKEN, "test").commit()
        val deletes = AtomicInteger()
        val repository = GoogleCalendarRepository(context) { request ->
            when {
                request.method == "DELETE" -> {
                    assertEquals("\"v1\"", request.header("If-Match"))
                    deletes.incrementAndGet()
                    GoogleHttpResponse(if (changed) 412 else 204, "")
                }
                request.url.encodedPath.endsWith("/source-event") -> GoogleHttpResponse(200, """
                    {"id":"source-event","etag":"\"v1\"","summary":"Original","location":"Room",
                    "start":{"dateTime":"2030-01-01T23:00:17Z"},"end":{"dateTime":"2030-01-03T01:00:42Z"},
                    "reminders":{"useDefault":false,"overrides":[{"method":"popup","minutes":30}]}}
                """.trimIndent())
                request.url.encodedPath.endsWith("/calendarList") -> GoogleHttpResponse(200,
                    """{"items":[{"id":"g","summary":"Google","accessRole":"owner"}]}""")
                else -> GoogleHttpResponse(200, """{"items":[]}""")
            }
        }
        val source = CalendarEvent("Stale title", "", "", false, "Google", null, false, "2030-01-01",
            eventId = "source-event", calendarId = "g", source = CalendarSource.GOOGLE)
        EventTransferFlow(activity, repository).share(source, {}, {})
        var dialog = awaitDialog("Share event")
        val labels = (0 until dialog.listView.adapter.count).map { dialog.listView.adapter.getItem(it).toString() }
        assertEquals(listOf("Export .ics", "Share text", "Copy / convert to Device"), labels)
        dialog.listView.performItemClick(null, 2, 2)
        dialog = awaitDialog("Copy to Device?")
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        dialog = awaitDialog("Delete original?")
        val saved = LocalCalendarStore.get(context).events().single()
        assertEquals("Original", saved.title)
        assertEquals("Room", saved.location)
        assertEquals(17, saved.startSecond)
        assertEquals(42, saved.endSecond)
        assertTrue(saved.endDate > saved.date)
        assertEquals(listOf(30), saved.reminders)
        assertEquals(0, deletes.get())
        if (settingsChanged) GoogleSettings.setCalendarEnabled(context, "g", false)
        dialog.getButton(if (delete) AlertDialog.BUTTON_POSITIVE else AlertDialog.BUTTON_NEGATIVE).performClick()
        if (delete) {
            repeat(100) {
                ShadowLooper.idleMainLooper()
                if ((!settingsChanged && deletes.get() == 0) || ((changed || settingsChanged) &&
                    ShadowToast.getTextOfLatestToast()?.contains("deletion was not confirmed") != true)) Thread.sleep(10)
            }
            assertEquals(if (settingsChanged) 0 else 1, deletes.get())
            if (changed || settingsChanged) assertTrue(ShadowToast.getTextOfLatestToast().contains("deletion was not confirmed"))
        } else assertEquals(0, deletes.get())
        assertEquals(saved, LocalCalendarStore.get(context).events().single())
        controller.pause().stop().destroy()
    }

    @Test
    fun unifiedDeviceSeriesTransferPreservesExclusionsAndCanDeleteTheOriginalSeries() {
        val context = RuntimeEnvironment.getApplication()
        val controller = Robolectric.buildActivity(SetupActivity::class.java).setup()
        val activity = controller.get()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(MainActivity.KEY_ACCESS_TOKEN, "test").commit()
        val saved = LocalEvent("series", LocalCalendarStore.DEFAULT_ID, "Series", LocalDate.of(2030, 1, 1),
            600, 660, false, "", "", "Work", "WEEKLY", listOf(15),
            excludedDates = setOf(LocalDate.of(2030, 1, 8)))
        val store = LocalCalendarStore.get(context)
        store.importEvents(listOf(saved))
        var posted: JSONObject? = null
        val repository = GoogleCalendarRepository(context) { request ->
            when {
                request.url.encodedPath.endsWith("/calendarList") -> GoogleHttpResponse(200,
                    """{"items":[{"id":"g","summary":"Google","accessRole":"owner"},
                    {"id":"reader","summary":"Read only","accessRole":"reader"}]}""")
                request.method == "POST" -> {
                    val buffer = okio.Buffer()
                    request.body!!.writeTo(buffer)
                    posted = JSONObject(buffer.readUtf8())
                    GoogleHttpResponse(200, """{"id":"copied"}""")
                }
                else -> GoogleHttpResponse(200, """{"items":[]}""")
            }
        }
        repository.calendars()
        val event = CalendarEvent(saved.title, "", "", false, "Device", null, false, saved.date.toString(),
            eventId = saved.id, calendarId = saved.calendarId, isRecurring = true, source = CalendarSource.LOCAL)
        EventTransferFlow(activity, repository).share(event, {}, {})
        var dialog = awaitDialog("Share event")
        assertEquals(3, dialog.listView.adapter.count)
        assertEquals("Copy / convert to Google", dialog.listView.adapter.getItem(2))
        dialog.listView.performItemClick(null, 2, 2)
        dialog = awaitDialog("Copy recurring event")
        dialog.listView.performItemClick(null, 1, 1)
        dialog = awaitDialog("Copy to Google?")
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        dialog = awaitDialog("Delete original?")
        assertEquals(saved, store.events().single())
        assertEquals("RRULE:FREQ=WEEKLY", posted!!.getJSONArray("recurrence").getString(0))
        assertTrue(posted!!.getJSONArray("recurrence").getString(1).contains("20300108"))
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        repeat(100) {
            ShadowLooper.idleMainLooper()
            if (store.events().isNotEmpty()) Thread.sleep(10)
        }
        assertTrue(store.events().isEmpty())
        controller.pause().stop().destroy()
    }

    @Test
    fun unconfirmedGoogleCopyNeverOffersOriginalDeletion() {
        val context = RuntimeEnvironment.getApplication()
        val controller = Robolectric.buildActivity(SetupActivity::class.java).setup()
        val activity = controller.get()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(MainActivity.KEY_ACCESS_TOKEN, "test").commit()
        val saved = LocalEvent("one", LocalCalendarStore.DEFAULT_ID, "One", LocalDate.of(2030, 1, 1),
            600, 660, false, "", "", "", "", emptyList())
        LocalCalendarStore.get(context).save(saved)
        val repository = GoogleCalendarRepository(context) { request ->
            if (request.url.encodedPath.endsWith("/calendarList")) GoogleHttpResponse(200,
                """{"items":[{"id":"g","summary":"Google","accessRole":"owner"}]}""")
            else GoogleHttpResponse(200, "{}")
        }
        repository.calendars()
        val event = CalendarEvent(saved.title, "", "", false, "Device", null, false, saved.date.toString(),
            eventId = saved.id, calendarId = saved.calendarId, source = CalendarSource.LOCAL)
        EventTransferFlow(activity, repository).share(event, {}, {})
        var dialog = awaitDialog("Share event")
        dialog.listView.performItemClick(null, 2, 2)
        dialog = awaitDialog("Copy to Google?")
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        dialog = awaitDialog("Copy incomplete")
        assertTrue(dialog.findViewById<TextView>(android.R.id.message)!!.text.contains("original was kept"))
        assertEquals(saved, LocalCalendarStore.get(context).events().single())
        controller.pause().stop().destroy()
    }

    @Test
    fun successfulCopyOffersDeletionAndDeletesOnlyAfterConfirmation() {
        runCopy(failSecond = false)
    }

    @Test
    fun partialCopyNeverOffersDeletion() {
        runCopy(failSecond = true)
    }

    @Test
    fun successfulCopyCanKeepOriginals() {
        runCopy(failSecond = false, delete = false)
    }

    private fun runCopy(failSecond: Boolean, delete: Boolean = true) {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(IcsFeedRepository.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val controller = Robolectric.buildActivity(SetupActivity::class.java).setup()
        val activity = controller.get()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(MainActivity.KEY_ACCESS_TOKEN, "test").commit()
        GoogleSettings.clearCache(context)
        val store = LocalCalendarStore.get(context)
        val event = LocalEvent("one", LocalCalendarStore.DEFAULT_ID, "One", LocalDate.of(2030, 1, 1),
            600, 660, false, "", "", "", "", emptyList())
        store.importEvents(listOf(event, event.copy(id = "two", title = "Two")))
        val posts = AtomicInteger()
        val repository = GoogleCalendarRepository(context) { request ->
            when {
                request.url.encodedPath.endsWith("/calendarList") -> GoogleHttpResponse(200,
                    """{"items":[{"id":"g","summary":"Google","accessRole":"owner"}]}""")
                request.method == "POST" -> {
                    if (posts.incrementAndGet() == 2 && failSecond) GoogleHttpResponse(500, "")
                    else GoogleHttpResponse(200, """{"id":"copied"}""")
                }
                else -> GoogleHttpResponse(200, """{"items":[]}""")
            }
        }
        GoogleExportFlow(activity, repository).calendar(store.calendars().single())
        var dialog = awaitDialog("Select events")
        for (i in 0..1) dialog.listView.performItemClick(dialog.listView.getChildAt(i), i, i.toLong())
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        dialog = awaitDialog("Copy to Google")
        dialog.listView.performItemClick(dialog.listView.getChildAt(0), 0, 0)
        dialog = awaitDialog("Copy to Google?")
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        dialog = awaitDialog(if (failSecond) "Google export incomplete" else "Remove device originals?")
        assertEquals(2, posts.get())
        assertEquals(2, store.events().size)
        if (failSecond) {
            assertTrue(dialog.findViewById<TextView>(android.R.id.message)!!.text.contains("Originals were kept"))
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            assertEquals(2, store.events().size)
        } else if (delete) {
            assertTrue(dialog.findViewById<TextView>(android.R.id.message)!!.text.contains("series will be deleted in full"))
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            ShadowLooper.idleMainLooper()
            assertTrue(store.events().isEmpty())
        } else {
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            ShadowLooper.idleMainLooper()
            assertEquals(2, store.events().size)
        }
        controller.pause().stop().destroy()
    }

    private fun awaitDialog(title: String): AlertDialog {
        repeat(100) {
            ShadowLooper.idleMainLooper()
            val dialog = ShadowDialog.getLatestDialog() as? AlertDialog
            val text = dialog?.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.text
            if (dialog != null && dialog.isShowing && text == title) return dialog
            Thread.sleep(25)
        }
        throw AssertionError("Dialog not shown: $title")
    }
}
