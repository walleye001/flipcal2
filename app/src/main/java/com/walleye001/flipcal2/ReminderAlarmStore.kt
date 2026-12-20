package com.walleye001.flipcal2

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import java.io.IOException
import java.security.MessageDigest

internal data class ScheduledReminder(val key: String, val time: Long, val title: String, val message: String)

internal fun reminderKey(identity: String): String =
    MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

internal object ReminderAlarmStore {
    fun replace(
        context: Context,
        preferences: String,
        group: String,
        uriHost: String,
        negativeIds: Boolean,
        reminders: List<ScheduledReminder>
    ) {
        val prefs = context.getSharedPreferences(preferences, Context.MODE_PRIVATE)
        val oldKeys = prefs.getStringSet(group, emptySet())?.toSet() ?: emptySet()
        val newKeys = reminders.map { it.key }.toSet()
        if (!prefs.edit().putStringSet(group, oldKeys + newKeys).commit()) {
            throw IOException("Could not save reminder identifiers")
        }
        val manager = context.getSystemService(AlarmManager::class.java)
        oldKeys.forEach { manager.cancel(pendingIntent(context, uriHost, it, negativeIds)) }
        reminders.forEach { reminder ->
            val pending = pendingIntent(context, uriHost, reminder.key, negativeIds, reminder)
            try {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.time, pending)
            } catch (e: SecurityException) {
                Log.w("CalendarReminders", "Exact alarms unavailable; using inexact reminders", e)
                manager.set(AlarmManager.RTC_WAKEUP, reminder.time, pending)
            }
        }
        val editor = prefs.edit()
        if (newKeys.isEmpty()) editor.remove(group) else editor.putStringSet(group, newKeys)
        if (!editor.commit()) throw IOException("Could not save scheduled reminders")
    }

    private fun pendingIntent(
        context: Context,
        host: String,
        key: String,
        negativeId: Boolean,
        reminder: ScheduledReminder? = null
    ): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            data = Uri.parse("flip2calendar://$host/$key")
            if (reminder != null) {
                val value = key.take(8).toLong(16).toInt()
                putExtra(ReminderReceiver.EXTRA_TITLE, reminder.title)
                putExtra(ReminderReceiver.EXTRA_MESSAGE, reminder.message)
                putExtra(ReminderReceiver.EXTRA_NOTIFICATION_ID,
                    if (negativeId) value or Int.MIN_VALUE else value and Int.MAX_VALUE)
            }
        }
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
