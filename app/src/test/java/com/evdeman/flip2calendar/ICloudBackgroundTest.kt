package com.evdeman.flip2calendar

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import okhttp3.HttpUrl.Companion.toHttpUrl

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ICloudBackgroundTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test fun selectedICloudAloneSchedulesPersistedNetworkJobAndOffCancelsIt() {
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putInt(CalendarSettings.KEY_SYNC_MINUTES, 15).commit()
        context.getSharedPreferences(IcsFeedRepository.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        val scheduler = context.getSystemService(JobScheduler::class.java)
        IcsFeedRefreshService.updateSchedule(context, iCloudEnabled = true)
        val job = scheduler.allPendingJobs.single { it.service.className == IcsFeedRefreshService::class.java.name }
        assertEquals(15 * 60_000L, job.intervalMillis)
        assertTrue(job.isPersisted)
        assertEquals(JobInfo.NETWORK_TYPE_ANY, job.networkType)
        prefs.edit().putInt(CalendarSettings.KEY_SYNC_MINUTES, 0).commit()
        IcsFeedRefreshService.updateSchedule(context, iCloudEnabled = true)
        assertFalse(scheduler.allPendingJobs.any { it.service.className == IcsFeedRefreshService::class.java.name })
    }

    @Test fun disabledAlertsClearPreviouslyScheduledAlarms() {
        context.getSharedPreferences("icloud_reminder_settings", Context.MODE_PRIVATE).edit().clear().commit()
        val manager = shadowOf(context.getSystemService(AlarmManager::class.java))
        ReminderAlarmStore.replace(context, "icloud_reminder_alarms", "scheduled", "icloud-reminder", true,
            listOf(ScheduledReminder("abc12345", System.currentTimeMillis() + 60_000, "Title", "Message")))
        assertEquals(1, manager.scheduledAlarms.size)
        assertFalse(ICloudReminders.enabled(context))
        ICloudReminders.reschedule(context)
        assertTrue(manager.scheduledAlarms.isEmpty())
    }

    @Test fun newEventNotificationsBaselineFirstImportAndRememberSeenUids() {
        context.getSharedPreferences("icloud_new_events", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("icloud_reminder_settings", Context.MODE_PRIVATE).edit()
            .putBoolean("enabled", true).commit()
        val calendar = DavCalendar("https://caldav.icloud.com/calendar/".toHttpUrl(), "Family", true)
        fun record(uid: String) = ICloudEventRecord(uid, calendar.url.toString(), uid, null, null,
            "saved", "saved", null, null, null, false, null)
        fun event(uid: String) = CalendarEvent("Meeting", "12:00", "13:00", false, "Family", null,
            false, "2030-01-02", eventId = uid, calendarId = "icloud:test")
        val first = ICloudAccountState("icloud:test", calendar, listOf(record("first")), 0)
        val manager = shadowOf(context.getSystemService(NotificationManager::class.java))
        ICloudReminders.notifyAfterSync(context, first, listOf(event("first")))
        assertTrue(manager.allNotifications.isEmpty())
        val second = first.copy(events = first.events + record("second"))
        ICloudReminders.notifyAfterSync(context, second, listOf(event("first"), event("second")))
        assertEquals(1, manager.allNotifications.size)
        context.getSystemService(NotificationManager::class.java).cancelAll()
        ICloudReminders.notifyAfterSync(context, first, listOf(event("first")))
        ICloudReminders.notifyAfterSync(context, second, listOf(event("second").copy(title = "Edited")))
        assertTrue(manager.allNotifications.isEmpty())
        context.getSharedPreferences("icloud_reminder_settings", Context.MODE_PRIVATE).edit().clear().commit()
        val baseline = context.getSharedPreferences("icloud_new_events", Context.MODE_PRIVATE)
        ICloudReminders.reschedule(context)
        assertTrue(baseline.all.isNotEmpty())
        ICloudReminders.clear(context)
        assertTrue(baseline.all.isEmpty())
    }
}
