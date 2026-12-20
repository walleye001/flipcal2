package com.walleye001.flipcal2

import android.content.Context
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w240dp-h320dp")
class OnboardingTest {
    private fun installation(first: Long, updated: Long) {
        val context = RuntimeEnvironment.getApplication()
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.firstInstallTime = first
        info.lastUpdateTime = updated
        shadowOf(context.packageManager).installPackage(info)
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun freshInstallOpensGuideOnlyOnceAndCanSkipAll() {
        installation(100, 100)
        val main = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertEquals(OnboardingActivity::class.java.name, shadowOf(main.get()).nextStartedActivity.component!!.className)
        val guide = Robolectric.buildActivity(OnboardingActivity::class.java).setup()
        guide.get().findViewById<Button>(R.id.btnGuideSkipAll).performClick()
        assertTrue(guide.get().isFinishing)
        guide.pause().stop().destroy()
        main.pause().stop().destroy()
        val again = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertNull(shadowOf(again.get()).nextStartedActivity)
        again.pause().stop().destroy()
    }

    @Test
    fun upgradingAnExistingInstallNeverOpensTheGuide() {
        installation(100, 200)
        assertFalse(OnboardingState.claimFirstLaunch(RuntimeEnvironment.getApplication()))
        assertFalse(OnboardingState.claimFirstLaunch(RuntimeEnvironment.getApplication()))
        val main = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertNull(shadowOf(main.get()).nextStartedActivity)
        main.pause().stop().destroy()
    }

    @Test
    fun customizationPersistsAcrossRecreationAndCalendarStepCanBeSkipped() {
        val controller = Robolectric.buildActivity(OnboardingActivity::class.java).setup()
        controller.get().findViewById<Button>(R.id.btnGuideNext).performClick()
        controller.get().findViewById<Spinner>(R.id.spinnerDefaultView).setSelection(CalendarView.MONTH.ordinal)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        controller.recreate()
        assertEquals("2 / 4", controller.get().findViewById<TextView>(R.id.tvGuideProgress).text.toString())
        assertEquals(CalendarView.MONTH, CalendarSettings.defaultView(controller.get()))
        controller.get().findViewById<Button>(R.id.btnGuideNext).performClick()
        controller.get().findViewById<Button>(R.id.btnGuideSkipStep).performClick()
        assertEquals("4 / 4", controller.get().findViewById<TextView>(R.id.tvGuideProgress).text.toString())
        controller.get().findViewById<Button>(R.id.btnGuideNext).performClick()
        assertTrue(controller.get().isFinishing)
        controller.pause().stop().destroy()
    }

    @Test
    fun guideCanBeReopenedFromAboutHelpWithoutResettingPreferences() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt(CalendarSettings.KEY_DEFAULT_VIEW, CalendarView.WEEK.ordinal).commit()
        val controller = Robolectric.buildActivity(OptionsActivity::class.java).setup()
        val activity = controller.get()
        activity.findViewById<Button>(R.id.btnAbout).performClick()
        activity.findViewById<Button>(R.id.btnCalendarHelp).performClick()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as AlertDialog
        dialog.listView.performItemClick(null, 3, 3)
        assertEquals(OnboardingActivity::class.java.name, shadowOf(activity).nextStartedActivity.component!!.className)
        assertEquals(CalendarView.WEEK, CalendarSettings.defaultView(context))
        controller.pause().stop().destroy()
    }
}
