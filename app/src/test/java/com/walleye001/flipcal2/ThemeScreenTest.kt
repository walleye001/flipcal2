package com.walleye001.flipcal2

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.GridView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w240dp-h320dp")
class ThemeScreenTest {
    private fun assertContrast(label: String, foreground: Int, background: Int, minimum: Double = 4.5) {
        val ratio = ColorUtils.calculateContrast(foreground, background)
        assertTrue("$label contrast $ratio is below $minimum", ratio >= minimum)
    }

    @Test
    fun previousSynthwaveChoiceBecomesMiamiAndEmberIsRed() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(CalendarSettings.KEY_THEME, 7).commit()
        val miamiController = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val miami = miamiController.get()
        miami.findViewById<Button>(R.id.btnViewSettings).performClick()
        miami.findViewById<Button>(R.id.btnViewPreferences).performClick()
        assertEquals("Miami", miami.findViewById<Spinner>(R.id.spinnerTheme).selectedItem.toString())
        val miamiAccent = themeColor(miami, androidx.appcompat.R.attr.colorAccent)
        val miamiToolbar = themeColor(miami, R.attr.calendarToolbarSurface)
        assertTrue(Color.red(miamiAccent) > Color.green(miamiAccent) &&
            Color.blue(miamiAccent) > Color.green(miamiAccent))
        assertTrue(Color.blue(miamiToolbar) > Color.red(miamiToolbar))
        miamiController.pause().stop().destroy()

        prefs.edit().putInt(CalendarSettings.KEY_THEME, 12).commit()
        val emberController = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val emberToolbar = themeColor(emberController.get(), R.attr.calendarToolbarSurface)
        assertTrue(Color.red(emberToolbar) > Color.green(emberToolbar) * 2)
        assertTrue(Color.red(emberToolbar) > Color.blue(emberToolbar) * 2)
        emberController.pause().stop().destroy()
    }

    @Test
    fun newThemesHaveReadableTextFocusAndDistinctPalettes() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        var plumSurface = 0
        var plumAccent = 0
        for (index in listOf(3, 7, 8, 9, 10, 11, 12)) {
            prefs.edit().putInt(CalendarSettings.KEY_THEME, index).commit()
            val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
            val activity = controller.get()
            val surface = themeColor(activity, R.attr.calendarSurface)
            val toolbar = themeColor(activity, R.attr.calendarToolbarSurface)
            val primary = themeColor(activity, R.attr.calendarTextPrimary)
            val muted = themeColor(activity, R.attr.calendarTextMuted)
            val accent = themeColor(activity, androidx.appcompat.R.attr.colorAccent)
            assertContrast("Theme $index primary", primary, surface)
            assertContrast("Theme $index toolbar", primary, toolbar)
            assertContrast("Theme $index accent", accent, toolbar, 3.0)
            assertContrast("Theme $index outline", themeColor(activity, R.attr.calendarFocusOutline), toolbar, 3.0)
            if (index != 3) {
                val selection = themeColor(activity, R.attr.calendarSelection)
                assertContrast("Theme $index selected text", primary, selection)
                assertContrast("Theme $index selected time", muted, selection)
                assertContrast("Theme $index time", muted, surface)
            }
            val button = activity.findViewById<Button>(R.id.btnViewSettings)
            assertEquals(primary, button.currentTextColor)
            assertEquals(toolbar, (button.background as ColorDrawable).color)
            activity.findViewById<Button>(R.id.btnViewSettings).performClick()
            activity.findViewById<Button>(R.id.btnViewPreferences).performClick()
            val spinner = activity.findViewById<Spinner>(R.id.spinnerTheme)
            val choice = spinner.adapter.getView(0, null, spinner) as TextView
            assertEquals(primary, choice.currentTextColor)
            assertEquals(toolbar, (choice.background as ColorDrawable).color)
            if (index == 3) {
                plumSurface = surface
                plumAccent = accent
            }
            if (index == 7) {
                assertNotEquals(plumSurface, surface)
                assertNotEquals(plumAccent, accent)
            }
            if (index == 11) {
                assertEquals(Color.parseColor("#154734"), toolbar)
                assertEquals(Color.parseColor("#FFB81C"), accent)
            }
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "w240dp-h320dp-night")
    fun lightThemesRemainReadableInNightSystemMode() {
        verifyLightScreens()
    }

    @Test
    fun lightThemesApplyAcrossScreensAndDialogs() {
        verifyLightScreens()
    }

    private fun verifyLightScreens() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        for (index in 8..10) {
            prefs.edit().putInt(CalendarSettings.KEY_THEME, index)
                .putBoolean(CalendarSettings.KEY_DEFAULT_AGENDA, false).commit()
            val mainController = Robolectric.buildActivity(MainActivity::class.java).setup()
            val main = mainController.get()
            val surface = themeColor(main, R.attr.calendarSurface)
            val primary = themeColor(main, R.attr.calendarTextPrimary)
            val muted = themeColor(main, R.attr.calendarTextMuted)
            val toolbar = themeColor(main, R.attr.calendarToolbarSurface)
            assertEquals(primary, main.findViewById<TextView>(R.id.tvSelectedDate).currentTextColor)
            assertEquals(primary, main.findViewById<TextView>(R.id.tvDayView).currentTextColor)
            val event = CalendarEvent("Event", "10:00", "11:00", false, "Calendar",
                Color.BLUE, false, LocalDate.now().toString())
            ReflectionHelpers.setField(main, "allEvents", mutableListOf(event))
            ReflectionHelpers.callInstanceMethod<Void>(main, "renderEvents")
            val list = main.findViewById<ListView>(R.id.listView)
            val row = list.adapter.getView(0, null, list) as LinearLayout
            val texts = row.getChildAt(1) as LinearLayout
            assertEquals(primary, (texts.getChildAt(0) as TextView).currentTextColor)
            assertEquals(muted, (texts.getChildAt(1) as TextView).currentTextColor)
            assertContrast("Event text", primary, surface)
            main.findViewById<TextView>(R.id.tvMonthView).performClick()
            val grid = main.findViewById<GridView>(R.id.monthGrid)
            val day = (0 until grid.adapter.count).asSequence()
                .map { grid.adapter.getView(it, null, grid) as TextView }
                .first { it.text.isNotEmpty() }
            assertContrast("Month day", day.currentTextColor, surface)
            main.findViewById<TextView>(R.id.tvWeekView).performClick()
            val week = main.findViewById<LinearLayout>(R.id.weekStrip)
            assertContrast("Week day", (week.getChildAt(0) as TextView).currentTextColor, surface)
            val content = main.findViewById<ViewGroup>(android.R.id.content)
            val container = content.getChildAt(0) as ViewGroup
            val softBar = container.getChildAt(container.childCount - 1) as ViewGroup
            assertContrast("Soft key", (softBar.getChildAt(0) as TextView).currentTextColor, toolbar, 3.0)
            mainController.pause().stop().destroy()

            val optionsController = Robolectric.buildActivity(OptionsActivity::class.java).setup()
            val options = optionsController.get()
            val dialog = AlertDialog.Builder(options).setTitle("Details").setMessage("Message")
                .setPositiveButton("OK", null).create()
            dialog.show()
            val dialogSurface = themeColor(dialog.context, com.google.android.material.R.attr.colorSurface)
            assertContrast("Dialog message", dialog.findViewById<TextView>(android.R.id.message)!!.currentTextColor,
                dialogSurface)
            dialog.dismiss()
            optionsController.pause().stop().destroy()

            val editController = Robolectric.buildActivity(EventEditActivity::class.java,
                Intent(context, EventEditActivity::class.java).putExtra(EventEditActivity.EXTRA_IS_NEW, true)).setup()
            val edit = editController.get()
            assertEquals(primary, edit.findViewById<EditText>(R.id.etTitle).currentTextColor)
            assertEquals(muted, edit.findViewById<EditText>(R.id.etLocation).currentHintTextColor)
            assertEquals(primary, edit.findViewById<Button>(R.id.btnSave).currentTextColor)
            editController.pause().stop().destroy()

            val feedsController = Robolectric.buildActivity(IcsFeedManagerActivity::class.java).setup()
            assertEquals(primary, feedsController.get().findViewById<TextView>(R.id.tvFeedsTitle).currentTextColor)
            feedsController.pause().stop().destroy()

            val setupController = Robolectric.buildActivity(SetupActivity::class.java,
                Intent(context, SetupActivity::class.java).putExtra(SetupActivity.EXTRA_GOOGLE_SETUP, true)).setup()
            assertEquals(primary, setupController.get().findViewById<EditText>(R.id.etClientId).currentTextColor)
            setupController.pause().stop().destroy()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun lightDropdownFocusOutlineIsVisibleWithoutCoveringText() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        for (index in 8..10) {
            prefs.edit().putInt(CalendarSettings.KEY_THEME, index).commit()
            val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
            val activity = controller.get()
            val attr = TypedValue()
            assertTrue(activity.theme.resolveAttribute(R.attr.calendarDropdownSelector, attr, true))
            val selector = ContextCompat.getDrawable(activity, attr.resourceId) as StateListDrawable
            selector.state = intArrayOf(android.R.attr.state_focused)
            selector.setBounds(0, 0, 48, 48)
            val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
            selector.draw(Canvas(bitmap))
            assertEquals(Color.TRANSPARENT, bitmap.getPixel(24, 24))
            assertEquals(themeColor(activity, R.attr.calendarFocusOutline), bitmap.getPixel(24, 0))
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun lightFeedRowsRemainReadableWhenEnabledOrDisabled() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        context.getSharedPreferences(IcsFeedRepository.PREFS_NAME, Context.MODE_PRIVATE).edit().putString(
            IcsFeedRepository.FEEDS_KEY,
            """[{"id":"one","name":"Enabled","url":"https://example.test","enabled":true},{"id":"two","name":"Disabled","url":"https://example.test","enabled":false}]"""
        ).commit()
        for (index in 8..10) {
            prefs.edit().putInt(CalendarSettings.KEY_THEME, index).commit()
            val controller = Robolectric.buildActivity(IcsFeedManagerActivity::class.java).setup()
            val activity = controller.get()
            val list = activity.findViewById<ListView>(R.id.lvFeeds)
            fun title(position: Int): String {
                val row = list.adapter.getView(position, null, list) as LinearLayout
                return ((row.getChildAt(1) as LinearLayout).getChildAt(0) as TextView).text.toString()
            }
            val header = (0 until list.adapter.count).first { title(it).contains("iCal feeds") }
            list.performItemClick(list.adapter.getView(header, null, list), header, header.toLong())
            val surface = themeColor(activity, R.attr.calendarSurface)
            val selected = themeColor(activity, R.attr.calendarSelection)
            for (name in listOf("Enabled", "Disabled")) {
                val position = (0 until list.adapter.count).first { title(it) == name }
                val row = list.adapter.getView(position, null, list) as LinearLayout
                val checkbox = (row.getChildAt(0) as android.widget.FrameLayout).getChildAt(0) as TextView
                val texts = row.getChildAt(1) as LinearLayout
                for (text in listOf(checkbox, texts.getChildAt(0) as TextView, texts.getChildAt(1) as TextView)) {
                    assertContrast("Feed row", text.currentTextColor, surface)
                    assertContrast("Selected feed row", text.currentTextColor, selected)
                }
            }
            controller.pause().stop().destroy()
        }
    }
}
