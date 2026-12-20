package com.evdeman.flip2calendar

import android.view.KeyEvent
import android.view.View
import android.content.Context
import android.content.Intent
import android.widget.Button
import android.widget.ArrayAdapter
import android.widget.GridView
import android.widget.ListView
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.time.YearMonth
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class MainShortcutsTest {
    @Test
    fun cachedAndNewICloudEventsAreSortedChronologicallyWithAllDayFirst() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val day = ReflectionHelpers.getField<LocalDate>(activity, "selectedDay")
        fun event(title: String, hour: Int, minute: Int, second: Int = 0) =
            CalendarEvent(title, "", "", false, "iCloud", null, false, day.toString(),
                source = CalendarSource.ICLOUD,
                startMillis = day.atTime(hour, minute, second).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())
        val late = event("Afternoon", 14, 0)
        val morning = event("Morning", 9, 30, 15)
        val morningLater = event("Morning later", 9, 30, 45)
        val allDay = morning.copy(title = "All day", isAllDay = true, startMillis = null)
        val added = event("New from phone", 13, 15)
        fun render(cloud: List<CalendarEvent>): List<CalendarEvent> {
            ReflectionHelpers.setField(activity, "iCloudEvents", cloud.toMutableList())
            ReflectionHelpers.callInstanceMethod<Void>(activity, "combineEvents")
            ReflectionHelpers.callInstanceMethod<Void>(activity, "renderEvents")
            val adapter = activity.findViewById<ListView>(R.id.listView).adapter
            return (0 until adapter.count).mapNotNull { (adapter.getItem(it) as? ListItem.Event)?.event }
        }
        assertEquals(listOf(allDay, morning, morningLater, late), render(listOf(late, morningLater, morning, allDay)))
        assertEquals(listOf(allDay, morning, morningLater, added, late),
            render(listOf(late, morningLater, morning, allDay, added)))
        assertEquals(listOf(allDay, morning, morningLater, added, late),
            render(listOf(added, late, allDay, morningLater, morning)))
        controller.pause().stop().destroy()
    }

    @Test
    fun refreshFeedbackWaitsForCompletionThenDisappears() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(IcsFeedRepository.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val label = activity.findViewById<TextView>(R.id.tvRefreshFeedback)
        activity.findViewById<View>(R.id.tvSelectedDate).performClick()
        assertEquals("Refreshing calendars...", label.text.toString())
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline && label.text.toString() != "Feeds refreshed") {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
        assertEquals("Feeds refreshed", label.text.toString())
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
        assertEquals(View.GONE, label.visibility)
        controller.pause().stop().destroy()
    }

    @Test
    fun multipleDiagnosticsRotateWithoutOverwritingEmptyStateAndStopOnPause() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val label = activity.findViewById<TextView>(R.id.tvLoadDiagnostics)
        ReflectionHelpers.callInstanceMethod<Void>(activity, "renderEvents")
        assertEquals(View.GONE, label.visibility)
        prefs.edit().putBoolean(CalendarSettings.KEY_SHOW_DEVICE_DIAGNOSTICS, true)
            .putBoolean(CalendarSettings.KEY_SHOW_ICAL_DIAGNOSTICS, true)
            .putBoolean(CalendarSettings.KEY_SHOW_GOOGLE_DIAGNOSTICS, true)
            .putBoolean(CalendarSettings.KEY_SHOW_ICLOUD_DIAGNOSTICS, true).commit()
        ReflectionHelpers.callInstanceMethod<Void>(activity, "renderEvents")
        assertTrue(label.text.startsWith("Device:"))
        val status = activity.findViewById<TextView>(R.id.tvStatus)
        assertEquals("No events on ${ReflectionHelpers.getField<LocalDate>(activity, "selectedDay")}",
            status.text.toString())
        assertEquals(2, label.maxLines)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(4))
        assertTrue(label.text.startsWith("iCal:"))
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(4))
        assertTrue(label.text.startsWith("Google:"))
        controller.pause()
        assertNull(ReflectionHelpers.getField<kotlinx.coroutines.Job?>(activity, "diagnosticTimer"))
        val pausedText = label.text.toString()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(8))
        assertEquals(pausedText, label.text.toString())
        controller.stop().destroy()
    }

    @Test
    fun failedFeedRefreshRetainsItsCacheAndNeverReportsSuccess() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val repository = IcsFeedRepository(context)
        val feed = IcsFeed("offline", "private calendar name", "invalid-scheme", true)
        repository.save(listOf(feed))
        repository.cache(feed.id, """BEGIN:VCALENDAR
VERSION:2.0
BEGIN:VEVENT
UID:fixture
DTSTART;VALUE=DATE:20300101
DTEND;VALUE=DATE:20300102
SUMMARY:Cached
END:VEVENT
END:VCALENDAR""".replace("\n", "\r\n"))
        val result = refreshCalendarSources(context, LocalDate.of(2030, 1, 1), LocalDate.of(2030, 1, 1))
        assertEquals("Cached", result.feeds!!.single().title)
        assertTrue(result.failures.isNotEmpty())
        assertTrue(result.summary.startsWith("Refresh incomplete"))
        assertTrue(!result.summary.contains(feed.name))
        assertTrue(googleFailureDescription(java.net.UnknownHostException("private hostname"))
            .contains("hostname lookup failed"))
        assertTrue(!googleFailureDescription(java.net.UnknownHostException("private hostname")).contains("private hostname"))
    }

    @Test
    fun gearOpensSettingsAndDateNavigatorRefreshKeepsTheSelectedDay() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<Button>(R.id.btnNextDay).performClick()
        val day = ReflectionHelpers.getField<LocalDate>(activity, "selectedDay")
        val date = activity.findViewById<View>(R.id.tvSelectedDate)
        date.requestFocus()
        val generation = ReflectionHelpers.getField<Int>(activity, "localLoadGeneration")
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
        assertTrue(ReflectionHelpers.getField<Int>(activity, "localLoadGeneration") > generation)
        assertEquals(day, ReflectionHelpers.getField<LocalDate>(activity, "selectedDay"))
        assertNull(org.robolectric.Shadows.shadowOf(activity).nextStartedActivity)
        activity.findViewById<TextView>(R.id.tvOptions).performClick()
        assertEquals(OptionsActivity::class.java.name,
            org.robolectric.Shadows.shadowOf(activity).nextStartedActivity.component!!.className)
        assertEquals(day, ReflectionHelpers.getField<LocalDate>(activity, "selectedDay"))
        controller.pause().stop().destroy()
    }

    @Test
    fun iCloudVisibilityAndDiagnosticsAreIndependentAndDiagnosticsDefaultOff() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val local = CalendarEvent("Local", "", "", true, "Local", null, false,
            LocalDate.now().toString(), source = CalendarSource.LOCAL)
        val cloud = local.copy(title = "Cloud", source = CalendarSource.ICLOUD)
        ReflectionHelpers.setField(activity, "localEvents", mutableListOf(local))
        ReflectionHelpers.setField(activity, "iCloudEvents", mutableListOf(cloud))
        ReflectionHelpers.setField(activity, "iCloudNotice", "iCloud: fixture diagnostic")
        ReflectionHelpers.callInstanceMethod<Void>(activity, "combineEvents")
        ReflectionHelpers.callInstanceMethod<Void>(activity, "renderEvents")
        assertEquals(View.GONE, activity.findViewById<TextView>(R.id.tvStatus).visibility)
        prefs.edit().putBoolean(CalendarSettings.KEY_SHOW_ICLOUD_DIAGNOSTICS, true).commit()
        ReflectionHelpers.callInstanceMethod<Void>(activity, "renderEvents")
        assertTrue(activity.findViewById<TextView>(R.id.tvLoadDiagnostics).text.contains("fixture diagnostic"))
        assertEquals(View.GONE, activity.findViewById<TextView>(R.id.tvStatus).visibility)
        prefs.edit().putBoolean(CalendarSettings.KEY_SHOW_ICLOUD_EVENTS, false)
            .putBoolean(CalendarSettings.KEY_SHOW_ICLOUD_DIAGNOSTICS, false).commit()
        ReflectionHelpers.callInstanceMethod<Void>(activity, "combineEvents")
        assertEquals(listOf(local), ReflectionHelpers.getField<List<CalendarEvent>>(activity, "allEvents"))
        prefs.edit().putBoolean(CalendarSettings.KEY_SHOW_ICLOUD_EVENTS, true).commit()
        ReflectionHelpers.callInstanceMethod<Void>(activity, "combineEvents")
        assertEquals(listOf(local, cloud), ReflectionHelpers.getField<List<CalendarEvent>>(activity, "allEvents"))
        controller.pause().stop().destroy()
    }

    @Test
    fun disablingGoogleCalendarImmediatelyHidesAlreadyLoadedEvents() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val first = CalendarEvent("First", "", "", false, "First", null, false,
            LocalDate.now().toString(), calendarId = "one", source = CalendarSource.GOOGLE)
        val second = first.copy(title = "Second", calendarId = "two")
        ReflectionHelpers.setField(activity, "googleEvents", mutableListOf(first, second))
        GoogleSettings.setCalendarEnabled(context, "one", false)
        ReflectionHelpers.callInstanceMethod<Void>(activity, "combineEvents")
        val visible = ReflectionHelpers.getField<MutableList<CalendarEvent>>(activity, "allEvents")
        assertEquals(listOf(second), visible)
        GoogleSettings.setEnabled(context, false)
        ReflectionHelpers.callInstanceMethod<Void>(activity, "combineEvents")
        assertTrue(visible.isEmpty())
        controller.pause().stop().destroy()
    }

    @Test
    fun dayAndWeekOmitEventDateHeadersWhileAgendaKeepsThem() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(CalendarSettings.KEY_DEFAULT_AGENDA, false).commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val today = LocalDate.now()
        fun event(name: String, date: LocalDate) =
            CalendarEvent(name, "", "", true, "Calendar", 0, false, date.toString())
        val events = mutableListOf(event("Today", today), event("Tomorrow", today.plusDays(1)))
        fun render(activity: MainActivity): List<Any> {
            ReflectionHelpers.setField(activity, "allEvents", events)
            ReflectionHelpers.callInstanceMethod<Void>(activity, "renderEvents")
            val adapter = activity.findViewById<ListView>(R.id.listView).adapter
            return (0 until adapter.count).map { adapter.getItem(it) }
        }
        assertEquals(listOf(ListItem.Event(events[0])), render(activity))
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.dayPanel).visibility)
        assertTrue(activity.findViewById<TextView>(R.id.tvSelectedDate).text.isNotEmpty())

        activity.findViewById<TextView>(R.id.tvWeekView).performClick()
        assertEquals(listOf(ListItem.Event(events[0])), render(activity))
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.dayPanel).visibility)
        controller.pause().stop().destroy()

        val intent = Intent(context, MainActivity::class.java).putExtra(OptionsActivity.OPEN_AGENDA, true)
        val agendaController = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
        val agendaActivity = agendaController.get()
        val agenda = render(agendaActivity)
        assertEquals(4, agenda.size)
        assertTrue(agenda[0] is ListItem.DateHeader)
        assertEquals(ListItem.Event(events[0]), agenda[1])
        assertTrue(agenda[2] is ListItem.DateHeader)
        assertEquals(ListItem.Event(events[1]), agenda[3])
        assertEquals(View.GONE, agendaActivity.findViewById<View>(R.id.dayPanel).visibility)
        agendaActivity.findViewById<TextView>(R.id.tvDayView).performClick()
        assertEquals(listOf(ListItem.Event(events[0])), render(agendaActivity))
        agendaController.pause().stop().destroy()
    }

    @Test
    fun allDayEventsComeFirstWithinEachDay() {
        fun event(name: String, date: String, allDay: Boolean) =
            CalendarEvent(name, "", "", allDay, "Calendar", 0, false, date)
        val late = event("Timed", "2030-01-02", false)
        val first = event("All day", "2030-01-02", true)
        val earlier = event("Earlier", "2030-01-01", false)
        val later = event("Later", "2030-01-02", false)
        assertEquals(listOf(earlier, first, late, later), orderCalendarEvents(listOf(late, earlier, first, later)))
    }

    @Test
    fun sourceVisibilityLeavesLocalEventsVisible() {
        fun event(name: String) = CalendarEvent(name, "", "", false, name, 0, false, "2030-01-01")
        val local = event("Local")
        val remote = event("iCal")
        val google = event("Google")
        assertEquals(listOf(local, remote, google),
            visibleCalendarEvents(listOf(local), listOf(remote), listOf(google), true, true))
        assertEquals(listOf(local, google),
            visibleCalendarEvents(listOf(local), listOf(remote), listOf(google), false, true))
        assertEquals(listOf(local),
            visibleCalendarEvents(listOf(local), listOf(remote), listOf(google), false, false))
    }

    @Test
    fun agendaCanBeDefaultAndTopDateIsHidden() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(CalendarSettings.KEY_DEFAULT_AGENDA, true).commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        assertEquals(View.GONE, activity.findViewById<View>(R.id.mainTitle).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.dayPanel).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.listView).visibility)
        controller.pause().stop().destroy()
    }

    @Test
    fun currentDayShowsTodayWithinCalendar() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_STAR))
        assertTrue(activity.findViewById<TextView>(R.id.tvSelectedDate).text.toString().contains("TODAY"))
        assertEquals(View.GONE, activity.findViewById<View>(R.id.mainTitle).visibility)
        controller.pause().stop().destroy()
    }

    @Test
    fun dayAndWeekNavigateWithoutChangingAgendaHistory() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val panel = activity.findViewById<View>(R.id.dayPanel)
        panel.requestFocus()
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
        val expected = LocalDate.now().plusDays(1).format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault()))
        assertEquals(expected, activity.findViewById<TextView>(R.id.tvSelectedDate).text.toString())
        activity.findViewById<TextView>(R.id.tvWeekView).performClick()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.weekStrip).visibility)
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_STAR))
        val today = LocalDate.now().format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault()))
        assertEquals(today, activity.findViewById<TextView>(R.id.tvSelectedDate).text.toString())
        controller.pause().stop().destroy()
    }

    @Test
    fun softRightCyclesViewsAndStarReturnsToToday() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        fun press(key: Int) {
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        }
        press(KeyEvent.KEYCODE_SOFT_RIGHT)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.weekStrip).visibility)
        press(KeyEvent.KEYCODE_SOFT_RIGHT)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.monthPanel).visibility)
        activity.findViewById<Button>(R.id.btnNextMonth).performClick()
        press(KeyEvent.KEYCODE_STAR)
        assertEquals(YearMonth.now().format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())),
            activity.findViewById<TextView>(R.id.tvMonth).text.toString())
        press(KeyEvent.KEYCODE_SOFT_RIGHT)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.monthPanel).visibility)
        controller.pause().stop().destroy()
    }

    @Test
    @Config(qualifiers = "w240dp-h320dp")
    fun monthUsesAvailableSpaceAndOpensSelectedDay() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<TextView>(R.id.tvMonthView).performClick()
        val root = activity.findViewById<View>(android.R.id.content)
        val density = activity.resources.displayMetrics.density
        val width = (240 * density).toInt()
        val height = (320 * density).toInt()
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, width, height)
        val grid = activity.findViewById<GridView>(R.id.monthGrid)
        assertTrue("Month grid height ${grid.height}px", grid.height >= (140 * density).toInt())
        assertEquals(View.GONE, activity.findViewById<View>(R.id.listView).visibility)
        val position = grid.selectedItemPosition
        grid.performItemClick(grid.getChildAt(0), position, position.toLong())
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.dayPanel).visibility)
        controller.pause().stop().destroy()
    }

    @Test
    fun movingFromEventToEmptyDayKeepsFocusInCalendar() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val list = activity.findViewById<ListView>(R.id.listView)
        list.adapter = ArrayAdapter(activity, android.R.layout.simple_list_item_1, listOf("Event"))
        list.requestFocus()
        assertTrue("Event list must have focus before changing days", list.hasFocus())
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(list.hasFocus() || activity.findViewById<View>(R.id.dayPanel).hasFocus())
        controller.pause().stop().destroy()
    }
}
