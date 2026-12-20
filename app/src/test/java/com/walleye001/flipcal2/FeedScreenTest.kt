package com.walleye001.flipcal2

import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowDialog
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w240dp-h320dp")
class FeedScreenTest : GoogleCredentialTestSupport() {
    @Test
    fun addIncludesAllSourcesAndRoutesDisconnectedProvidersToTheirAccounts() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val controller = Robolectric.buildActivity(IcsFeedManagerActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<Button>(R.id.btnAddFeed).performClick()
        var dialog = ShadowDialog.getLatestDialog() as AlertDialog
        assertEquals(listOf("iCal feed", "Device calendar", "Google calendar", "iCloud calendar"),
            (0 until dialog.listView.adapter.count).map { dialog.listView.adapter.getItem(it).toString() })
        dialog.listView.performItemClick(null, 2, 2)
        var intent = shadowOf(activity).nextStartedActivity
        assertEquals(OptionsActivity::class.java.name, intent.component!!.className)
        assertEquals("google", intent.getStringExtra(OptionsActivity.EXTRA_ACCOUNT_PROVIDER))
        activity.findViewById<Button>(R.id.btnAddFeed).performClick()
        dialog = ShadowDialog.getLatestDialog() as AlertDialog
        dialog.listView.performItemClick(null, 3, 3)
        intent = shadowOf(activity).nextStartedActivity
        assertEquals("icloud", intent.getStringExtra(OptionsActivity.EXTRA_ACCOUNT_PROVIDER))
        controller.pause().stop().destroy()
    }

    private fun title(list: ListView, position: Int): String {
        val row = list.adapter.getView(position, null, list) as LinearLayout
        return ((row.getChildAt(1) as LinearLayout).getChildAt(0) as TextView).text.toString()
    }

    private fun click(list: ListView, position: Int) =
        list.performItemClick(list.adapter.getView(position, null, list), position, position.toLong())

    @Test
    fun allGroupsExpandAndKeepCalendarActionsUnderTheirHeaders() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit().clear()
            .putString(MainActivity.KEY_ACCESS_TOKEN, "test").commit()
        GoogleSettings.setEnabled(context, false)
        context.getSharedPreferences("google_calendar_cache", Context.MODE_PRIVATE).edit()
            .putString("calendars", """[{"id":"g","summary":"Work","accessRole":"owner"}]""").commit()
        val repository = IcsFeedRepository(context)
        repository.save(listOf(IcsFeed("feed", "Family", "https://example.com/feed")))
        val controller = Robolectric.buildActivity(IcsFeedManagerActivity::class.java).setup()
        val list = controller.get().findViewById<ListView>(R.id.lvFeeds)
        assertEquals(4, list.adapter.count)
        assertTrue(title(list, 0).contains("Device"))
        assertTrue(title(list, 1).contains("iCal"))
        assertTrue(title(list, 2).contains("Google"))
        assertTrue(title(list, 3).contains("iCloud"))
        click(list, 0)
        assertTrue((1 until list.adapter.count).any { title(list, it) == "Add device calendar" })
        val feedHeader = (0 until list.adapter.count).first { title(list, it).contains("iCal feeds") }
        click(list, feedHeader)
        assertEquals("Family", title(list, feedHeader + 1))
        assertEquals("Add iCal feed", title(list, feedHeader + 2))
        click(list, feedHeader + 1)
        var dialog = ShadowDialog.getLatestDialog() as AlertDialog
        dialog.listView.performItemClick(null, 0, 0)
        assertFalse(repository.feeds().single().enabled)
        val header = list.adapter.getView(feedHeader, null, list) as LinearLayout
        val child = list.adapter.getView(feedHeader + 1, null, list) as LinearLayout
        assertTrue(child.paddingLeft > header.paddingLeft)
        val googleHeader = (0 until list.adapter.count).first { title(list, it).contains("Google calendars") }
        click(list, googleHeader)
        assertEquals("Work", title(list, googleHeader + 1))
        click(list, googleHeader + 1)
        dialog = ShadowDialog.getLatestDialog() as AlertDialog
        dialog.listView.performItemClick(null, 0, 0)
        assertFalse(GoogleSettings.calendarEnabled(context, "g"))
        assertFalse((0 until list.adapter.count).any { title(list, it) == "Account settings" })
        for (position in listOf(0, googleHeader, list.adapter.count - 1)) {
            val icon = (list.adapter.getView(position, null, list) as LinearLayout).getChildAt(0) as FrameLayout
            assertTrue(icon.getChildAt(0) is ImageView)
        }
        click(list, feedHeader)
        assertFalse((0 until list.adapter.count).any { title(list, it) == "Family" })
        controller.pause().stop().destroy()
    }

    @Test
    fun disconnectedGroupsDirectToAccountsAndExpandedStateRestores() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        IcsFeedRepository(context).save(emptyList())
        val controller = Robolectric.buildActivity(IcsFeedManagerActivity::class.java).setup()
        val list = controller.get().findViewById<ListView>(R.id.lvFeeds)
        click(list, 0)
        val feedHeader = (0 until list.adapter.count).first { title(list, it).contains("iCal feeds") }
        click(list, feedHeader)
        val google = (0 until list.adapter.count).first { title(list, it).contains("Google calendars") }
        click(list, google)
        assertEquals("Set up in Accounts", title(list, google + 1))
        click(list, google + 1)
        val intent: Intent = shadowOf(controller.get()).nextStartedActivity
        assertEquals(OptionsActivity::class.java.name, intent.component!!.className)
        assertTrue(intent.getBooleanExtra(OptionsActivity.EXTRA_OPEN_ACCOUNTS, false))
        val state = android.os.Bundle()
        controller.saveInstanceState(state).pause().stop().destroy()
        val recreated = Robolectric.buildActivity(IcsFeedManagerActivity::class.java).create(state).start().resume().visible()
        ShadowLooper.idleMainLooper()
        val restored = recreated.get().findViewById<ListView>(R.id.lvFeeds)
        assertTrue((0 until restored.adapter.count).any { title(restored, it) == "Add device calendar" })
        assertTrue((0 until restored.adapter.count).any { title(restored, it) == "Add iCal feed" })
        assertTrue((0 until restored.adapter.count).any { title(restored, it) == "Set up in Accounts" })
        recreated.pause().stop().destroy()
    }

    @Test
    fun dpadCenterExpandsAndCollapsesHeader() {
        val controller = Robolectric.buildActivity(IcsFeedManagerActivity::class.java).setup()
        val activity = controller.get()
        val root = activity.findViewById<View>(android.R.id.content)
        val density = activity.resources.displayMetrics.density
        val width = (240 * density).toInt()
        val height = (320 * density).toInt()
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, width, height)
        val list = activity.findViewById<ListView>(R.id.lvFeeds)
        list.requestFocus()
        list.setSelection(0)
        ShadowLooper.idleMainLooper()
        fun pressCenter() {
            list.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
            list.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
            ShadowLooper.idleMainLooper()
        }
        pressCenter()
        assertTrue(list.adapter.count > 4)
        pressCenter()
        assertEquals(4, list.adapter.count)
        for (id in listOf(R.id.btnAddFeed, R.id.btnRefreshFeeds)) {
            val button = activity.findViewById<Button>(id)
            assertTrue(button.paint.measureText(button.text.toString()) <=
                button.width - button.compoundPaddingLeft - button.compoundPaddingRight)
        }
        controller.pause().stop().destroy()
    }
}
