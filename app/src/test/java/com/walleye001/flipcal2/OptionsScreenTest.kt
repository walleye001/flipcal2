package com.walleye001.flipcal2

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.view.View
import android.view.KeyEvent
import android.widget.Button
import android.widget.TextView
import android.widget.Switch
import android.widget.Spinner
import android.widget.ScrollView
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.json.JSONObject
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w240dp-h320dp")
class OptionsScreenTest {
    @Test
    fun everyDefaultViewStartsWithTheExpectedVisiblePanels() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        for (view in CalendarView.values()) {
            prefs.edit().clear().putInt(CalendarSettings.KEY_DEFAULT_VIEW, view.ordinal).commit()
            val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
            val activity = controller.get()
            assertEquals(if (view == CalendarView.MONTH) View.VISIBLE else View.GONE,
                activity.findViewById<View>(R.id.monthPanel).visibility)
            assertEquals(if (view == CalendarView.WEEK) View.VISIBLE else View.GONE,
                activity.findViewById<View>(R.id.weekStrip).visibility)
            assertEquals(if (view == CalendarView.DAY || view == CalendarView.WEEK) View.VISIBLE else View.GONE,
                activity.findViewById<View>(R.id.dayPanel).visibility)
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun legacyAgendaDefaultIsPreservedUntilAViewIsChosenInPreferences() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putBoolean(CalendarSettings.KEY_DEFAULT_AGENDA, true).commit()
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<Button>(R.id.btnViewSettings).performClick()
        activity.findViewById<Button>(R.id.btnViewPreferences).performClick()
        assertEquals(CalendarView.AGENDA.ordinal, activity.findViewById<Spinner>(R.id.spinnerDefaultView).selectedItemPosition)
        activity.findViewById<Spinner>(R.id.spinnerDefaultView).setSelection(CalendarView.WEEK.ordinal)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(CalendarView.WEEK, CalendarSettings.defaultView(context))
        assertEquals(false, prefs.contains(CalendarSettings.KEY_DEFAULT_AGENDA))
        controller.pause().stop().destroy()
    }

    @Test
    fun compactAboutFitsSmallScreenAndOffersDetailedHelp() {
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<Button>(R.id.btnAbout).performClick()
        val root = activity.findViewById<View>(android.R.id.content)
        val density = activity.resources.displayMetrics.density
        root.measure(View.MeasureSpec.makeMeasureSpec((240 * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((320 * density).toInt(), View.MeasureSpec.EXACTLY))
        root.layout(0, 0, (240 * density).toInt(), (320 * density).toInt())
        assertTrue(activity.findViewById<View>(R.id.settingsAbout).height <= (240 * density).toInt())
        activity.findViewById<Button>(R.id.btnCalendarHelp).performClick()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as AlertDialog
        assertEquals(4, dialog.listView.adapter.count)
        controller.pause().stop().destroy()
    }

    @Test
    fun eachSourceHasDefaultOffDiagnosticsUnderViewAndDevicePageSurvivesRecreation() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<Button>(R.id.btnViewSettings).performClick()
        for ((button, toggle, key) in listOf(
            Triple(R.id.btnGoogleView, R.id.switchGoogleDiagnostics, CalendarSettings.KEY_SHOW_GOOGLE_DIAGNOSTICS),
            Triple(R.id.btnIcalView, R.id.switchIcalDiagnostics, CalendarSettings.KEY_SHOW_ICAL_DIAGNOSTICS),
            Triple(R.id.btnICloudView, R.id.switchICloudDiagnostics, CalendarSettings.KEY_SHOW_ICLOUD_DIAGNOSTICS),
            Triple(R.id.btnDeviceView, R.id.switchDeviceDiagnostics, CalendarSettings.KEY_SHOW_DEVICE_DIAGNOSTICS)
        )) {
            activity.findViewById<Button>(button).performClick()
            val setting = activity.findViewById<Switch>(toggle)
            assertEquals(false, setting.isChecked)
            setting.isChecked = true
            assertTrue(prefs.getBoolean(key, false))
            activity.onBackPressedDispatcher.onBackPressed()
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.settingsView).visibility)
        }
        activity.findViewById<Button>(R.id.btnDeviceView).performClick()
        controller.recreate()
        assertEquals(View.VISIBLE, controller.get().findViewById<View>(R.id.settingsDeviceView).visibility)
        assertTrue(controller.get().findViewById<Switch>(R.id.switchDeviceDiagnostics).isChecked)
        controller.pause().stop().destroy()
    }

    @Test
    fun categoryLabelsFitWithoutEllipsizingOnSmallScreen() {
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val activity = controller.get()
        val root = activity.findViewById<View>(android.R.id.content)
        val density = activity.resources.displayMetrics.density
        val width = (240 * density).toInt()
        val height = (320 * density).toInt()
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, width, height)
        for (id in listOf(R.id.btnViewSettings, R.id.btnFeedSettings, R.id.btnAccounts, R.id.btnUpdateSettings, R.id.btnAbout)) {
            val row = activity.findViewById<Button>(id)
            val text = row.layout
            assertTrue("${row.text} is too short", row.height - row.compoundPaddingTop - row.compoundPaddingBottom >= text.height)
            for (line in 0 until text.lineCount) assertEquals(0, text.getEllipsisCount(line))
        }
        controller.pause().stop().destroy()
    }

    @Test
    fun backFromCategoryReturnsToSettingsHome() {
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<Button>(R.id.btnFeedSettings).performClick()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.settingsFeeds).visibility)
        activity.onBackPressedDispatcher.onBackPressed()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.settingsHome).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.settingsFeeds).visibility)
        controller.pause().stop().destroy()
    }

    @Test
    fun historyIsCappedAndUpdateControlFitsAndSupportsLongPress() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt(CalendarSettings.KEY_HISTORY_DAYS, 365).commit()
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val activity = controller.get()
        val count = activity.findViewById<TextView>(R.id.tvHistoryCount)
        assertEquals("30", count.text.toString())
        activity.findViewById<Button>(R.id.btnHistoryUp).performClick()
        assertEquals("30", count.text.toString())
        activity.findViewById<Button>(R.id.btnHistoryDown).performClick()
        assertEquals("29", count.text.toString())
        activity.findViewById<Button>(R.id.btnUpdateSettings).performClick()
        val root = activity.findViewById<View>(android.R.id.content)
        val width = (240 * activity.resources.displayMetrics.density).toInt()
        val height = (320 * activity.resources.displayMetrics.density).toInt()
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, width, height)
        val updates = activity.findViewById<Button>(R.id.btnCheckUpdates)
        assertTrue(updates.isLongClickable)
        assertTrue(updates.width > width / 2)
        assertEquals(1, updates.layout.lineCount)
        assertEquals(0, updates.layout.getEllipsisCount(0))
        controller.pause().stop().destroy()
    }

    @Test
    fun settingsApplyImmediatelyAndAgendaIsUnderView() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<Button>(R.id.btnViewSettings).performClick()
        activity.findViewById<Button>(R.id.btnViewPreferences).performClick()
        activity.findViewById<Spinner>(R.id.spinnerDefaultView).setSelection(CalendarView.AGENDA.ordinal)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        activity.findViewById<Button>(R.id.btnAgendaSettings).performClick()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.btnAgenda).visibility)
        activity.findViewById<Button>(R.id.btnHistoryDown).performClick()
        activity.onBackPressedDispatcher.onBackPressed()
        activity.onBackPressedDispatcher.onBackPressed()
        activity.findViewById<Button>(R.id.btnGoogleView).performClick()
        activity.findViewById<Switch>(R.id.switchHolidays).isChecked = true
        activity.findViewById<Switch>(R.id.switchGoogleEvents).isChecked = false
        activity.onBackPressedDispatcher.onBackPressed()
        activity.findViewById<Button>(R.id.btnIcalView).performClick()
        activity.findViewById<Switch>(R.id.switchIcalEvents).isChecked = false
        assertEquals(CalendarView.AGENDA.ordinal, prefs.getInt(CalendarSettings.KEY_DEFAULT_VIEW, -1))
        assertTrue(prefs.getBoolean(OptionsActivity.KEY_SHOW_HOLIDAYS, false))
        assertEquals(6, prefs.getInt(CalendarSettings.KEY_HISTORY_DAYS, -1))
        assertEquals(false, prefs.getBoolean(CalendarSettings.KEY_SHOW_GOOGLE_EVENTS, true))
        assertEquals(false, prefs.getBoolean(CalendarSettings.KEY_SHOW_ICAL_EVENTS, true))
        controller.pause().stop().destroy()
    }

    @Test
    fun importExportAndNotificationPagesReturnToTheirParents() {
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<Button>(R.id.btnFeedSettings).performClick()
        activity.findViewById<Button>(R.id.btnImportExportSettings).performClick()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.settingsImportExport).visibility)
        activity.findViewById<Button>(R.id.btnWriteIcal).performClick()
        activity.onBackPressedDispatcher.onBackPressed()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.settingsImportExport).visibility)
        activity.onBackPressedDispatcher.onBackPressed()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.settingsFeeds).visibility)
        activity.findViewById<Button>(R.id.btnNotificationSettings).performClick()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.settingsNotifications).visibility)
        activity.onBackPressedDispatcher.onBackPressed()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.settingsFeeds).visibility)
        controller.pause().stop().destroy()
    }

    @Test
    fun newMenuRowsFitSmallScreen() {
        IcsFeedRepository(RuntimeEnvironment.getApplication()).save(
            listOf(IcsFeed("feed", "Calendar", "https://example.com")))
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val activity = controller.get()
        val root = activity.findViewById<View>(android.R.id.content)
        val density = activity.resources.displayMetrics.density
        fun checkRows(vararg ids: Int) {
            root.measure(View.MeasureSpec.makeMeasureSpec((240 * density).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((320 * density).toInt(), View.MeasureSpec.EXACTLY))
            root.layout(0, 0, (240 * density).toInt(), (320 * density).toInt())
            ids.forEach { id ->
                val row = activity.findViewById<Button>(id)
                assertTrue("${row.text} is too short",
                    row.height - row.compoundPaddingTop - row.compoundPaddingBottom >= row.layout.height)
                for (line in 0 until row.layout.lineCount) assertEquals(0, row.layout.getEllipsisCount(line))
            }
        }
        activity.findViewById<Button>(R.id.btnViewSettings).performClick()
        checkRows(R.id.btnViewPreferences, R.id.btnGoogleView, R.id.btnIcalView, R.id.btnICloudView)
        activity.onBackPressedDispatcher.onBackPressed()
        activity.findViewById<Button>(R.id.btnFeedSettings).performClick()
        checkRows(R.id.btnNotificationSettings)
        activity.findViewById<Button>(R.id.btnNotificationSettings).performClick()
        checkRows(R.id.btnFeedAlerts, R.id.btnSystemNotifications)
        activity.onBackPressedDispatcher.onBackPressed()
        activity.findViewById<Button>(R.id.btnImportExportSettings).performClick()
        checkRows(R.id.btnImportFile, R.id.btnReceiveLocalSend, R.id.btnWriteIcal)
        controller.pause().stop().destroy()
    }

    @Test
    fun feedAlertsAppearOnlyWhenFeedsExistAndUpdateAfterReturning() {
        val context = RuntimeEnvironment.getApplication()
        val repository = IcsFeedRepository(context)
        repository.save(emptyList())
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<Button>(R.id.btnFeedSettings).performClick()
        activity.findViewById<Button>(R.id.btnNotificationSettings).performClick()
        val feedAlerts = activity.findViewById<Button>(R.id.btnFeedAlerts)
        assertEquals(View.GONE, feedAlerts.visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.switchICloudAlerts).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.btnSystemNotifications).visibility)

        controller.pause().stop()
        repository.save(listOf(IcsFeed("feed", "Calendar", "https://example.com", enabled = false)))
        controller.start().resume().visible()
        assertEquals(View.VISIBLE, feedAlerts.visibility)
        feedAlerts.performClick()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as AlertDialog
        assertEquals("Calendar", dialog.listView.getItemAtPosition(0))
        dialog.dismiss()

        repository.save(emptyList())
        activity.onBackPressedDispatcher.onBackPressed()
        activity.findViewById<Button>(R.id.btnNotificationSettings).performClick()
        assertEquals(View.GONE, feedAlerts.visibility)
        controller.recreate()
        assertEquals(View.GONE, controller.get().findViewById<View>(R.id.btnFeedAlerts).visibility)
        controller.pause().stop().destroy()
    }

    @Test
    fun accountsAndCalendarsHaveDistinctNavigationAndOrderedRows() {
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val activity = controller.get()
        val feeds = activity.findViewById<ViewGroup>(R.id.settingsFeeds)
        assertEquals(listOf(R.id.spinnerSync, R.id.btnManageFeeds, R.id.btnNotificationSettings, R.id.btnImportExportSettings),
            (0 until feeds.childCount).map { feeds.getChildAt(it).id }.filter { it != View.NO_ID })
        activity.findViewById<Button>(R.id.btnAccounts).performClick()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.settingsAccounts).visibility)
        activity.findViewById<Button>(R.id.btnConnectionSettings).performClick()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.settingsConnections).visibility)
        activity.onBackPressedDispatcher.onBackPressed()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.settingsAccounts).visibility)
        activity.onBackPressedDispatcher.onBackPressed()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.settingsHome).visibility)
        controller.pause().stop().destroy()
        val intent = android.content.Intent(activity, OptionsActivity::class.java)
            .putExtra(OptionsActivity.EXTRA_OPEN_ACCOUNTS, true)
        val direct = Robolectric.buildActivity(OptionsActivity::class.java, intent).setup()
        assertEquals(View.VISIBLE, direct.get().findViewById<View>(R.id.settingsAccounts).visibility)
        direct.get().onBackPressedDispatcher.onBackPressed()
        assertEquals(View.VISIBLE, direct.get().findViewById<View>(R.id.settingsHome).visibility)
        direct.pause().stop().destroy()
    }

    @Test
    fun iCloudViewDefaultsAndAlertsHaveSingleSettingsLocation() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove(CalendarSettings.KEY_SHOW_ICLOUD_EVENTS)
            .remove(CalendarSettings.KEY_SHOW_ICLOUD_DIAGNOSTICS).commit()
        context.getSharedPreferences("icloud_reminder_settings", Context.MODE_PRIVATE).edit().clear().commit()
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<Button>(R.id.btnViewSettings).performClick()
        activity.findViewById<Button>(R.id.btnICloudView).performClick()
        val events = activity.findViewById<Switch>(R.id.switchICloudEvents)
        val diagnostics = activity.findViewById<Switch>(R.id.switchICloudDiagnostics)
        assertTrue(events.isChecked)
        assertEquals(false, diagnostics.isChecked)
        events.isChecked = false
        diagnostics.isChecked = true
        assertEquals(false, prefs.getBoolean(CalendarSettings.KEY_SHOW_ICLOUD_EVENTS, true))
        assertTrue(prefs.getBoolean(CalendarSettings.KEY_SHOW_ICLOUD_DIAGNOSTICS, false))
        val saved = android.os.Bundle()
        controller.saveInstanceState(saved).pause().stop().destroy()
        val restored = Robolectric.buildActivity(OptionsActivity::class.java).create(saved).start().resume().visible()
        assertEquals(View.VISIBLE, restored.get().findViewById<View>(R.id.settingsICloudView).visibility)
        assertTrue(restored.get().findViewById<Switch>(R.id.switchICloudDiagnostics).isChecked)
        val recreated = restored.get()
        recreated.onBackPressedDispatcher.onBackPressed()
        assertEquals(View.VISIBLE, recreated.findViewById<View>(R.id.settingsView).visibility)
        recreated.onBackPressedDispatcher.onBackPressed()
        recreated.findViewById<Button>(R.id.btnFeedSettings).performClick()
        recreated.findViewById<Button>(R.id.btnNotificationSettings).performClick()
        val alerts = recreated.findViewById<Switch>(R.id.switchICloudAlerts)
        assertEquals(false, alerts.isChecked)
        alerts.isChecked = true
        assertTrue(ICloudReminders.enabled(context))
        alerts.isChecked = false
        restored.pause().stop().destroy()
    }

    @Test
    fun availableUpdateRetainsStatusAndShowsScrollableChangelog() {
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<Button>(R.id.btnUpdateSettings).performClick()
        assertEquals(View.GONE, activity.findViewById<View>(R.id.btnUpdateChangelog).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.btnInstalledChangelog).visibility)
        val notes = (1..80).joinToString("\n") { "Change $it" }
        activity.presentAvailableUpdate("v3.0", "https://example.test/update.apk", notes, false)
        val prompt = org.robolectric.shadows.ShadowDialog.getLatestDialog() as AlertDialog
        prompt.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_LEFT))
        val fromPrompt = org.robolectric.shadows.ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(fromPrompt !== prompt && fromPrompt.isShowing)
        fromPrompt.dismiss()
        prompt.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        assertEquals("v3.0 available", activity.findViewById<TextView>(R.id.tvUpdateStatus).text.toString())
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.btnUpdateChangelog).visibility)
        activity.findViewById<Button>(R.id.btnUpdateChangelog).performClick()
        val fromButton = org.robolectric.shadows.ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(fromButton.isShowing)
        fromButton.dismiss()
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SOFT_LEFT))
        val changelog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as AlertDialog
        fun findScroll(view: View): ScrollView? {
            if (view is ScrollView && view.childCount > 0 &&
                (view.getChildAt(0) as? TextView)?.text?.toString() == notes) return view
            if (view is ViewGroup) for (index in 0 until view.childCount) {
                findScroll(view.getChildAt(index))?.let { return it }
            }
            return null
        }
        assertTrue(changelog.isShowing)
        assertTrue(findScroll(changelog.window!!.decorView) != null)
        changelog.dismiss()
        controller.pause().stop().destroy()
    }

    @Test
    fun installedChangelogUsesInstalledReleaseAndRejectsMismatches() {
        var requested = ""
        val notes = installedChangelog { url ->
            requested = url
            JSONObject().put("tag_name", BuildConfig.FORK_RELEASE_TAG).put("body", "Installed notes")
        }
        assertEquals("https://api.github.com/repos/walleye001/flipcal2/releases/tags/${BuildConfig.FORK_RELEASE_TAG}", requested)
        assertEquals("Installed notes", notes)
        assertEquals("", installedChangelog {
            JSONObject().put("tag_name", BuildConfig.FORK_RELEASE_TAG).put("body", JSONObject.NULL)
        })
        assertThrows(IllegalStateException::class.java) {
            installedChangelog { JSONObject().put("tag_name", "v3.0").put("body", "Update notes") }
        }
    }

    @Test
    fun updateInstallerUsesCurrentProviderAndRejectsOtherPackages() {
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val activity = controller.get()
        val apk = File(activity.cacheDir, "updates/test-update.apk")
        apk.parentFile!!.mkdirs()
        apk.writeText("Synthetic APK fixture")
        val manager = org.robolectric.Shadows.shadowOf(activity.packageManager)
        manager.setCanRequestPackageInstalls(true)
        manager.setPackageArchiveInfo(apk.absolutePath, PackageInfo().apply {
            packageName = activity.packageName
        })
        activity.installApk(apk)
        val shadow = org.robolectric.Shadows.shadowOf(activity)
        val chooser = shadow.nextStartedActivity
        val installer = androidx.core.content.IntentCompat.getParcelableExtra(
            chooser, Intent.EXTRA_INTENT, Intent::class.java
        )!!
        assertEquals("${activity.packageName}.fileprovider", installer.data!!.authority)
        assertEquals("application/vnd.android.package-archive", installer.type)

        manager.setPackageArchiveInfo(apk.absolutePath, PackageInfo().apply {
            packageName = "com.evdeman.flip2calendar"
        })
        assertThrows(IllegalStateException::class.java) { activity.installApk(apk) }
        assertNull(shadow.nextStartedActivity)
        controller.pause().stop().destroy()
    }

    @Test
    fun malformedUpdateDoesNotOpenInstaller() {
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val activity = controller.get()
        val apk = File(activity.cacheDir, "invalid-update.apk")
        apk.writeText("Not an APK")
        assertThrows(IllegalStateException::class.java) { activity.installApk(apk) }
        assertNull(org.robolectric.Shadows.shadowOf(activity).nextStartedActivity)
        controller.pause().stop().destroy()
    }

    @Test
    fun viewSettingsHaveBreathingRoomOnSmallScreen() {
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<Button>(R.id.btnViewSettings).performClick()
        activity.findViewById<Button>(R.id.btnViewPreferences).performClick()
        val root = activity.findViewById<View>(android.R.id.content)
        val density = activity.resources.displayMetrics.density
        val width = (240 * density).toInt()
        val height = (320 * density).toInt()
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, width, height)
        val spinner = activity.findViewById<View>(R.id.spinnerTheme)
        val agenda = activity.findViewById<View>(R.id.btnAgendaSettings)
        assertTrue(agenda.top - spinner.bottom >= 12 * density)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.settingsPreferences).visibility)
        activity.onBackPressedDispatcher.onBackPressed()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.settingsView).visibility)
        controller.pause().stop().destroy()
    }

    @Test
    fun dropdownSelectionKeepsContentsVisibleInEveryTheme() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        for (index in CalendarSettings.themeNames.indices) {
            prefs.edit().putInt(CalendarSettings.KEY_THEME, index).commit()
            val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
            val activity = controller.get()
            val attr = TypedValue()
            assertTrue(activity.theme.resolveAttribute(R.attr.calendarDropdownSelector, attr, true))
            val selector = androidx.core.content.ContextCompat.getDrawable(activity, attr.resourceId) as StateListDrawable
            for (state in listOf(android.R.attr.state_focused, android.R.attr.state_selected, android.R.attr.state_pressed)) {
                selector.state = intArrayOf(state)
                assertEquals(Color.TRANSPARENT, (selector.current as GradientDrawable).color!!.defaultColor)
            }
            val style = TypedValue()
            assertTrue(activity.theme.resolveAttribute(android.R.attr.dropDownListViewStyle, style, true))
            val listStyle = activity.obtainStyledAttributes(style.resourceId,
                intArrayOf(android.R.attr.listSelector, android.R.attr.drawSelectorOnTop))
            assertEquals(attr.resourceId, listStyle.getResourceId(0, 0))
            assertTrue(listStyle.getBoolean(1, false))
            listStyle.recycle()
            controller.pause().stop().destroy()
        }
        val main = Robolectric.buildActivity(MainActivity::class.java).setup()
        val selector = main.get().findViewById<android.widget.GridView>(R.id.monthGrid).selector as StateListDrawable
        selector.state = intArrayOf(android.R.attr.state_focused)
        assertEquals(Color.TRANSPARENT, (selector.current as GradientDrawable).color!!.defaultColor)
        main.pause().stop().destroy()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun dropdownFocusDrawsBorderWithoutCoveringContent() {
        val selector = androidx.core.content.ContextCompat.getDrawable(
            RuntimeEnvironment.getApplication(), R.drawable.dropdown_item_selector
        )!!
        selector.state = intArrayOf(android.R.attr.state_focused)
        selector.setBounds(0, 0, 48, 48)
        val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        selector.draw(Canvas(bitmap))
        assertEquals(Color.TRANSPARENT, bitmap.getPixel(24, 24))
        assertTrue(Color.alpha(bitmap.getPixel(24, 0)) > 0)
    }

    @Test
    fun oceanRowsUseOceanSurfaceInsteadOfMaterialPurple() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt(CalendarSettings.KEY_THEME, 2).commit()
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val row = controller.get().findViewById<Button>(R.id.btnViewSettings)
        assertEquals(Color.parseColor("#174564"), (row.background as ColorDrawable).color)
        assertNull(androidx.core.view.ViewCompat.getBackgroundTintList(row))
        controller.pause().stop().destroy()
    }

    @Test
    fun themeChoicePersistsWithoutSaving() {
        val context = RuntimeEnvironment.getApplication()
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<Button>(R.id.btnViewSettings).performClick()
        activity.findViewById<Button>(R.id.btnViewPreferences).performClick()
        activity.findViewById<Spinner>(R.id.spinnerTheme).setSelection(2)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(2, CalendarSettings.themeIndex(context))
        controller.pause().stop().destroy()
    }

    @Test
    fun newThemesApplyToMenusCalendarAndSelectionWithReadableContrast() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        for (index in 4..7) {
            prefs.edit().putInt(CalendarSettings.KEY_THEME, index).commit()
            val optionsController = Robolectric.buildActivity(OptionsActivity::class.java).setup()
            val options = optionsController.get()
            val surface = themeColor(options, R.attr.calendarSurface)
            val toolbar = themeColor(options, R.attr.calendarToolbarSurface)
            val accent = themeColor(options, androidx.appcompat.R.attr.colorAccent)
            val selection = themeColor(options, R.attr.calendarSelection)
            assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(Color.WHITE, surface) >= 4.5)
            assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(Color.WHITE, toolbar) >= 4.5)
            assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(Color.WHITE, selection) >= 4.5)
            assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(accent, surface) >= 3.0)
            assertEquals(toolbar, (options.findViewById<Button>(R.id.btnViewSettings).background as ColorDrawable).color)
            options.findViewById<Button>(R.id.btnViewSettings).performClick()
            val viewPage = options.findViewById<ViewGroup>(R.id.settingsView)
            assertEquals(R.id.btnViewPreferences, viewPage.getChildAt(0).id)
            options.findViewById<Button>(R.id.btnViewPreferences).performClick()
            val spinner = options.findViewById<Spinner>(R.id.spinnerTheme)
            assertEquals(toolbar, (spinner.adapter.getView(0, null, spinner).background as ColorDrawable).color)
            val attr = TypedValue()
            assertTrue(options.theme.resolveAttribute(R.attr.calendarListSelector, attr, true))
            val selector = androidx.core.content.ContextCompat.getDrawable(options, attr.resourceId) as StateListDrawable
            selector.state = intArrayOf(android.R.attr.state_focused)
            assertEquals(selection, (selector.current as ColorDrawable).color)
            val dialog = AlertDialog.Builder(options).setMessage("Theme check").setPositiveButton("OK", null).create()
            dialog.show()
            assertEquals(surface, themeColor(dialog.context, com.google.android.material.R.attr.colorSurface))
            dialog.dismiss()
            optionsController.pause().stop().destroy()

            val mainController = Robolectric.buildActivity(MainActivity::class.java).setup()
            val main = mainController.get()
            assertEquals(surface, (main.findViewById<View>(R.id.toolbar).background as ColorDrawable).color)
            mainController.pause().stop().destroy()

            val feedController = Robolectric.buildActivity(IcsFeedManagerActivity::class.java).setup()
            val feed = feedController.get()
            assertEquals(surface, (feed.findViewById<View>(R.id.tvFeedsTitle).background as ColorDrawable).color)
            feedController.pause().stop().destroy()
        }
    }
}
