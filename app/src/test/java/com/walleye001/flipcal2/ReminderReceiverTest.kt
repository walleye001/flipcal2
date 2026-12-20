package com.walleye001.flipcal2

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ReminderReceiverTest {
    @Test
    fun reminderIdentifiesCalendarAndKeepsEventDetails() {
        val context = RuntimeEnvironment.getApplication()
        val intent = Intent(context, ReminderReceiver::class.java)
            .putExtra(ReminderReceiver.EXTRA_TITLE, "Meeting")
            .putExtra(ReminderReceiver.EXTRA_MESSAGE, "Meeting • Device")
            .putExtra(ReminderReceiver.EXTRA_NOTIFICATION_ID, 123)
        ReminderReceiver().onReceive(context, intent)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = Shadows.shadowOf(manager).getNotification(123)
        assertEquals("Calendar Event · Meeting", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Meeting • Device", notification.extras.getString(Notification.EXTRA_TEXT))
    }
}
