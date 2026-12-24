package com.walleye001.flipcal2

import android.content.Intent
import android.app.TimePickerDialog
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.Switch
import android.widget.TimePicker
import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.ColorUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import androidx.appcompat.app.AlertDialog
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import org.robolectric.shadows.ShadowDialog
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class LocalEventEditTest {
    @Test
    fun customTextTagsAreSavedAndReusableAlongsideEmojiTags() {
        val context = RuntimeEnvironment.getApplication()
        val intent = Intent(context, EventEditActivity::class.java)
            .putExtra(EventEditActivity.EXTRA_IS_NEW, true)
            .putExtra(EventEditActivity.EXTRA_DATE, "2030-01-02")
        val first = Robolectric.buildActivity(EventEditActivity::class.java, intent).setup()
        val activity = first.get()
        val spinner = activity.findViewById<Spinner>(R.id.spinnerTag)
        spinner.setSelection(spinner.count - 1)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val custom = activity.findViewById<EditText>(R.id.etCustomTag)
        assertEquals(View.VISIBLE, custom.visibility)
        activity.findViewById<EditText>(R.id.etTitle).setText("Meeting")
        activity.findViewById<Switch>(R.id.switchAllDay).isChecked = true
        custom.setText("   ")
        activity.findViewById<Button>(R.id.btnSave).performClick()
        assertEquals(0, LocalCalendarStore.get(context).events().size)
        assertEquals("Enter a tag", custom.error.toString())
        custom.setText(" Work ")
        activity.findViewById<Button>(R.id.btnSave).performClick()
        val saved = LocalCalendarStore.get(context).events().single()
        assertEquals("Work", saved.tag)
        assertEquals("Work Meeting", EmojiTags.title(saved.title, saved.tag))
        first.pause().stop().destroy()

        val second = Robolectric.buildActivity(EventEditActivity::class.java, intent).setup()
        val next = second.get()
        val choices = next.findViewById<Spinner>(R.id.spinnerTag)
        val labels = (0 until choices.count).map { choices.getItemAtPosition(it).toString() }
        assertTrue(labels.contains("💼 Work"))
        val textIndex = labels.indexOf("Work Custom")
        assertTrue(textIndex >= 0)
        choices.setSelection(textIndex)
        next.findViewById<EditText>(R.id.etTitle).setText("Call")
        next.findViewById<Switch>(R.id.switchAllDay).isChecked = true
        next.findViewById<Button>(R.id.btnSave).performClick()
        assertEquals(setOf("Work"), LocalCalendarStore.get(context).events().map { it.tag }.toSet())
        second.pause().stop().destroy()
    }

    @Test
    fun editingMultiDayDeviceEventPreservesEndDateAndSeconds() {
        val context = RuntimeEnvironment.getApplication()
        val event = LocalEvent("multi", LocalCalendarStore.DEFAULT_ID, "Multi-day", LocalDate.of(2030, 1, 1),
            23 * 60, 60, false, "", "", "", "", emptyList(), endDate = LocalDate.of(2030, 1, 3),
            startSecond = 17, endSecond = 42)
        LocalCalendarStore.get(context).save(event)
        val intent = Intent(context, EventEditActivity::class.java)
            .putExtra(EventEditActivity.EXTRA_IS_NEW, false)
            .putExtra(EventEditActivity.EXTRA_EVENT_ID, event.id)
            .putExtra(EventEditActivity.EXTRA_CALENDAR_ID, event.calendarId)
            .putExtra(EventEditActivity.EXTRA_DATE, "2030-01-02")
        val controller = Robolectric.buildActivity(EventEditActivity::class.java, intent).setup()
        val activity = controller.get()
        assertEquals("17", activity.findViewById<EditText>(R.id.etStartSecond).text.toString())
        assertEquals("42", activity.findViewById<EditText>(R.id.etEndSecond).text.toString())
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.startSecondsRow).visibility)
        activity.findViewById<Button>(R.id.btnSeconds).performClick()
        assertEquals(View.GONE, activity.findViewById<View>(R.id.startSecondsRow).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.endSecondsRow).visibility)
        activity.findViewById<EditText>(R.id.etTitle).setText("Edited")
        activity.findViewById<Button>(R.id.btnSave).performClick()
        assertEquals(event.copy(title = "Edited"), LocalCalendarStore.get(context).events().single())
        controller.pause().stop().destroy()
    }

    @Test
    fun shareUsesSavedEventRatherThanUnsavedChanges() {
        val context = RuntimeEnvironment.getApplication()
        val event = LocalEvent("share", LocalCalendarStore.DEFAULT_ID, "Saved title", LocalDate.of(2030, 1, 2),
            600, 660, false, "Saved location", "", "", "", emptyList())
        LocalCalendarStore.get(context).save(event)
        val intent = Intent(context, EventEditActivity::class.java)
            .putExtra(EventEditActivity.EXTRA_IS_NEW, false)
            .putExtra(EventEditActivity.EXTRA_EVENT_ID, event.id)
            .putExtra(EventEditActivity.EXTRA_CALENDAR_ID, event.calendarId)
            .putExtra(EventEditActivity.EXTRA_TITLE, event.title)
            .putExtra(EventEditActivity.EXTRA_DATE, event.date.toString())
        val controller = Robolectric.buildActivity(EventEditActivity::class.java, intent).setup()
        val activity = controller.get()
        activity.findViewById<EditText>(R.id.etTitle).setText("Unsaved title")
        activity.findViewById<Button>(R.id.btnShare).performClick()
        repeat(100) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            if (ShadowDialog.getLatestDialog()?.isShowing != true) Thread.sleep(10)
        }
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        dialog.listView.performItemClick(dialog.listView.getChildAt(1), 1, 1)
        val chooser = shadowOf(activity).nextStartedActivity
        val share = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        val text = share.getStringExtra(Intent.EXTRA_TEXT)!!
        assertTrue(text.contains("Saved title"))
        assertFalse(text.contains("Unsaved title"))
        assertEquals("Saved title", LocalCalendarStore.get(context).events().single().title)
        controller.pause().stop().destroy()
    }

    @Test
    fun secondsStartCollapsedAndAllDayHidesTheToggleWithoutLosingValues() {
        val context = RuntimeEnvironment.getApplication()
        val intent = Intent(context, EventEditActivity::class.java).putExtra(EventEditActivity.EXTRA_IS_NEW, true)
        val controller = Robolectric.buildActivity(EventEditActivity::class.java, intent).setup()
        val activity = controller.get()
        val toggle = activity.findViewById<Button>(R.id.btnSeconds)
        val start = activity.findViewById<EditText>(R.id.etStartSecond)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.startSecondsRow).visibility)
        toggle.performClick()
        start.setText("23")
        activity.findViewById<Switch>(R.id.switchAllDay).isChecked = true
        assertEquals(View.GONE, toggle.visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.startSecondsRow).visibility)
        activity.findViewById<Switch>(R.id.switchAllDay).isChecked = false
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.startSecondsRow).visibility)
        assertEquals("23", start.text.toString())
        controller.pause().stop().destroy()
    }

    @Test
    @Config(qualifiers = "w240dp-h320dp")
    fun timePickerUsesCurrentThemeForStartAndEnd() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        fun views(view: View): List<View> = listOf(view) +
            if (view is ViewGroup) (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()
        for (index in CalendarSettings.themeNames.indices) {
            prefs.edit().putInt(CalendarSettings.KEY_THEME, index).commit()
            val intent = Intent(context, EventEditActivity::class.java)
                .putExtra(EventEditActivity.EXTRA_IS_NEW, true)
                .putExtra(EventEditActivity.EXTRA_DATE, "2030-01-02")
            val controller = Robolectric.buildActivity(EventEditActivity::class.java, intent).setup()
            val activity = controller.get()
            for (id in listOf(R.id.btnStartTime, R.id.btnEndTime)) {
                val previousTime = activity.findViewById<Button>(id).text.toString()
                activity.findViewById<Button>(id).performClick()
                val dialog = ShadowDialog.getLatestDialog() as TimePickerDialog
                assertEquals(CalendarSettings.themeNames[index], themeColor(activity, R.attr.calendarTextPrimary),
                    themeColor(dialog.context, android.R.attr.textColorPrimary))
                assertEquals(CalendarSettings.themeNames[index], themeColor(activity, androidx.appcompat.R.attr.colorAccent),
                    themeColor(dialog.context, android.R.attr.colorAccent))
                val picker = views(dialog.window!!.decorView).filterIsInstance<TimePicker>().single()
                val fields = views(picker).filterIsInstance<EditText>()
                assertTrue("No time inputs in ${CalendarSettings.themeNames[index]}", fields.size >= 2)
                val background = themeColor(dialog.context, android.R.attr.windowBackground)
                fields.forEach { field ->
                    assertTrue("Time input contrast in ${CalendarSettings.themeNames[index]}",
                        ColorUtils.calculateContrast(field.currentTextColor, background) >= 4.5)
                }
                picker.hour = if (id == R.id.btnStartTime) 11 else 12
                picker.minute = 35
                assertEquals(View.GONE, dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).visibility)
                assertEquals(previousTime, activity.findViewById<Button>(id).text.toString())
                picker.minute = 31
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
                assertTrue(activity.findViewById<Button>(id).text.contains(":31"))
            }
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun holdingMinutesStepsByQuarterHoursWhileTapsAndOtherControlsStayNormal() {
        val context = RuntimeEnvironment.getApplication()
        val controller = Robolectric.buildActivity(EventEditActivity::class.java,
            Intent(context, EventEditActivity::class.java).putExtra(EventEditActivity.EXTRA_IS_NEW, true)).setup()
        val activity = controller.get()
        fun views(view: View): List<View> = listOf(view) +
            if (view is ViewGroup) (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()
        for (button in listOf(R.id.btnStartTime, R.id.btnEndTime)) {
            activity.findViewById<Button>(button).performClick()
            val dialog = ShadowDialog.getLatestDialog() as TimePickerDialog
            val root = dialog.window!!.decorView
            val density = activity.resources.displayMetrics.density
            root.measure(View.MeasureSpec.makeMeasureSpec((240 * density).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((320 * density).toInt(), View.MeasureSpec.AT_MOST))
            root.layout(0, 0, root.measuredWidth, root.measuredHeight)
            val children = views(dialog.window!!.decorView)
            val picker = children.filterIsInstance<TimePicker>().single()
            val minutes = children.filterIsInstance<android.widget.NumberPicker>().single { it.minValue == 0 && it.maxValue == 59 }
            val field = views(minutes).filterIsInstance<EditText>().single()
            picker.hour = 11
            picker.minute = 7
            field.requestFocus()
            assertEquals(field, dialog.currentFocus)
            val down = android.os.SystemClock.uptimeMillis()
            fun press(key: Int, start: Long, elapsed: Long, repeat: Int, action: Int = android.view.KeyEvent.ACTION_DOWN) {
                dialog.dispatchKeyEvent(android.view.KeyEvent(start, start + elapsed, action, key, repeat))
            }
            val next = android.view.KeyEvent.KEYCODE_DPAD_DOWN
            val previous = android.view.KeyEvent.KEYCODE_DPAD_UP
            fun settle(spinner: android.widget.NumberPicker = minutes) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(350))
                spinner.computeScroll()
            }
            press(next, down, 0, 0)
            settle()
            assertEquals(8, picker.minute)
            press(next, down, 1999, 4)
            assertEquals(8, picker.minute)
            press(next, down, 2000, 5)
            assertEquals(15, picker.minute)
            press(next, down, 2200, 6)
            assertEquals(15, picker.minute)
            press(next, down, 2500, 7)
            assertEquals(30, picker.minute)
            assertEquals(11, picker.hour)
            press(next, down, 2510, 0, android.view.KeyEvent.ACTION_UP)
            press(previous, down + 3000, 0, 0)
            settle()
            assertEquals(29, picker.minute)
            press(previous, down + 3000, 2000, 5)
            assertEquals(15, picker.minute)
            press(previous, down + 3000, 2010, 0, android.view.KeyEvent.ACTION_UP)

            picker.hour = 23
            picker.minute = 59
            press(next, down + 6000, 0, 0)
            settle()
            press(next, down + 6000, 2000, 5)
            assertEquals(0, picker.hour)
            assertEquals(0, picker.minute)
            press(next, down + 6000, 2010, 0, android.view.KeyEvent.ACTION_UP)
            press(previous, down + 9000, 0, 0)
            settle()
            press(previous, down + 9000, 2000, 5)
            assertEquals(23, picker.hour)
            assertEquals(45, picker.minute)
            press(previous, down + 9000, 2010, 0, android.view.KeyEvent.ACTION_UP)
            picker.hour = 10
            val hours = children.filterIsInstance<android.widget.NumberPicker>().single { it.maxValue == 12 }
            views(hours).filterIsInstance<EditText>().single().requestFocus()
            press(next, down + 12000, 0, 0)
            settle(hours)
            assertEquals(11, picker.hour)
            press(next, down + 12000, 2000, 5)
            settle(hours)
            assertEquals(12, picker.hour)
            assertEquals(45, picker.minute)
            press(next, down + 12000, 2010, 0, android.view.KeyEvent.ACTION_UP)
            dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).requestFocus()
            press(next, down + 15000, 0, 0)
            press(next, down + 15000, 2000, 5)
            assertEquals(45, picker.minute)
            dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick()
        }
        controller.pause().stop().destroy()
    }

    @Test
    fun createsAnEventWithoutGoogle() {
        val context = RuntimeEnvironment.getApplication()
        val intent = Intent(context, EventEditActivity::class.java)
            .putExtra(EventEditActivity.EXTRA_IS_NEW, true)
            .putExtra(EventEditActivity.EXTRA_DATE, "2030-01-02")
        val activity = Robolectric.buildActivity(EventEditActivity::class.java, intent).setup().get()
        assertEquals(android.view.View.GONE, activity.findViewById<Button>(R.id.btnShare).visibility)
        val calendars = activity.findViewById<Spinner>(R.id.spinnerCalendar)
        assertTrue("adapter=${calendars.adapter?.count}, toast=${ShadowToast.getTextOfLatestToast()}",
            calendars.count > 0)
        activity.findViewById<EditText>(R.id.etTitle).setText("Offline event")
        activity.findViewById<Switch>(R.id.switchAllDay).isChecked = true
        activity.findViewById<Button>(R.id.btnSave).performClick()
        val event = LocalCalendarStore.get(context).events().single()
        assertEquals("Offline event", event.title)
        assertEquals(LocalDate.of(2030, 1, 2), event.date)
        assertEquals(LocalCalendarStore.DEFAULT_ID, event.calendarId)
        assertTrue(event.allDay)
    }
}
