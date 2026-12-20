package com.walleye001.flipcal2

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ListView
import androidx.core.graphics.ColorUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class CalendarMarkerColorsTest {
    private fun event(id: String, source: CalendarSource, color: Int? = Color.BLUE) = CalendarEvent(
        title = id, startTime = "", endTime = "", isAllDay = true, calendarName = id,
        calendarColor = color, isHoliday = false, dateKey = LocalDate.now().toString(),
        calendarId = id, source = source
    )

    @Test
    fun readsGoogleColorOrFallsBackWhenAbsentOrInvalid() {
        assertEquals(Color.parseColor("#123456"), googleCalendarColor(JSONObject().put("backgroundColor", "#123456")))
        assertNull(googleCalendarColor(JSONObject()))
        assertNull(googleCalendarColor(JSONObject().put("backgroundColor", JSONObject.NULL)))
        assertNull(googleCalendarColor(JSONObject().put("backgroundColor", "invalid")))
    }

    @Test
    fun themedCalendarsKeepDistinctStableSlotsAndGoogleColorsAcrossThemes() {
        val context = RuntimeEnvironment.getApplication()
        val settings = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        context.getSharedPreferences("calendar_marker_colors", Context.MODE_PRIVATE).edit().clear().commit()
        val calendars = (0..7).map { index ->
            event("calendar-$index", if (index % 2 == 0) CalendarSource.LOCAL else CalendarSource.ICAL)
        }
        val originalGoogleColor = Color.rgb(14, 89, 211)
        val google = event("local:google-calendar", CalendarSource.GOOGLE, originalGoogleColor)
        var firstThemeColors: List<Int>? = null
        for (index in CalendarSettings.themeNames.indices) {
            settings.edit().putInt(CalendarSettings.KEY_THEME, index).commit()
            val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
            val activity = controller.get()
            val markers = CalendarMarkerColors(activity)
            val colors = calendars.map(markers::colorFor)
            assertEquals(8, colors.toSet().size)
            assertEquals(originalGoogleColor, markers.colorFor(google))
            assertEquals(colors[1], CalendarMarkerColors(activity).colorFor(calendars[1]))
            assertEquals(colors[0], markers.colorFor(calendars[0].copy(title = "Another event")))
            val renamedFeed = calendars[1].copy(calendarId = "renamed", markerCalendarId = calendars[1].calendarId)
            assertEquals(colors[1], markers.colorFor(renamedFeed))
            if (index == 0) firstThemeColors = colors else assertNotEquals(firstThemeColors, colors)

            val surface = themeColor(activity, R.attr.calendarSurface)
            val attr = TypedValue()
            assertTrue(activity.theme.resolveAttribute(R.attr.calendarListSelector, attr, true))
            val selector = androidx.core.content.ContextCompat.getDrawable(activity, attr.resourceId) as StateListDrawable
            selector.state = intArrayOf(android.R.attr.state_focused)
            val focused = (selector.current as ColorDrawable).color
            for (color in colors) {
                assertTrue("Theme $index marker needs contrast on surface",
                    ColorUtils.calculateContrast(color, surface) >= 3.0)
                assertTrue("Theme $index marker needs contrast when focused",
                    ColorUtils.calculateContrast(color, focused) >= 3.0)
            }
            val overflow = event("ninth", CalendarSource.ICAL)
            assertEquals(markers.colorFor(overflow), CalendarMarkerColors(activity).colorFor(overflow))
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun eventRowsUseThemedAndOriginalGoogleColors() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt(CalendarSettings.KEY_THEME, 5)
            .putBoolean(CalendarSettings.KEY_DEFAULT_AGENDA, false).commit()
        context.getSharedPreferences("calendar_marker_colors", Context.MODE_PRIVATE).edit().clear().commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val today = LocalDate.now()
        val store = LocalCalendarStore.get(context)
        store.save(LocalEvent("marker-test", LocalCalendarStore.DEFAULT_ID, "Local", today,
            0, 0, true, "", "", "", "", emptyList()))
        val local = localDisplayEvents(store, today, today).single()
        val compact = today.format(DateTimeFormatter.BASIC_ISO_DATE)
        val ical = IcsParser.parse("BEGIN:VCALENDAR\nBEGIN:VEVENT\nUID:marker\n" +
            "DTSTART;VALUE=DATE:$compact\nSUMMARY:Feed\nEND:VEVENT\nEND:VCALENDAR", "Feed").single()
            .copy(markerCalendarId = "feed-id")
        assertEquals(CalendarSource.LOCAL, local.source)
        assertEquals(CalendarSource.ICAL, ical.source)
        val events = mutableListOf(local, event("google", CalendarSource.GOOGLE, Color.RED), ical)
        ReflectionHelpers.setField(activity, "allEvents", events)
        ReflectionHelpers.callInstanceMethod<Void>(activity, "renderEvents")
        val list = activity.findViewById<ListView>(R.id.listView)
        val markers = CalendarMarkerColors(activity)
        events.forEachIndexed { index, event ->
            val row = list.adapter.getView(index, null, list) as LinearLayout
            val marker = row.getChildAt(0)
            assertEquals(markers.colorFor(event), (marker.background as ColorDrawable).color)
        }
        assertEquals(Color.RED, ((list.adapter.getView(1, null, list) as ViewGroup)
            .getChildAt(0).background as ColorDrawable).color)
        controller.pause().stop().destroy()
    }

    @Test
    fun googleCalendarWithoutSourceColorUsesAStableThemeColor() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt(CalendarSettings.KEY_THEME, 2).commit()
        context.getSharedPreferences("calendar_marker_colors", Context.MODE_PRIVATE).edit().clear().commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val google = event("google-without-color", CalendarSource.GOOGLE, null)
        val marker = CalendarMarkerColors(activity).colorFor(google)
        assertEquals(255, Color.alpha(marker))
        assertEquals(marker, CalendarMarkerColors(activity).colorFor(google))
        assertEquals(Color.RED, CalendarMarkerColors(activity).colorFor(google.copy(calendarColor = Color.RED)))
        assertNotEquals(marker, CalendarMarkerColors(activity).colorFor(event("local", CalendarSource.LOCAL)))
        controller.pause().stop().destroy()
    }

    @Test
    @Config(qualifiers = "night")
    fun defaultPaletteIsAvailableInNightMode() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt(CalendarSettings.KEY_THEME, 0).commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertEquals(255, Color.alpha(CalendarMarkerColors(controller.get()).colorFor(event("night", CalendarSource.ICAL))))
        controller.pause().stop().destroy()
    }
}
