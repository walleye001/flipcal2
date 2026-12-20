package com.evdeman.flip2calendar

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlin.concurrent.thread

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val pending = goAsync()
            thread(name = "restore-feed-reminders") {
                try {
                    IcsFeedReminderScheduler.rescheduleAll(context.applicationContext)
                } catch (e: Exception) {
                    Log.e("IcsReminders", "Could not restore feed reminders after reboot", e)
                }
                try {
                    LocalReminders.reschedule(context.applicationContext)
                } catch (e: Exception) {
                    Log.e("LocalReminders", "Could not restore local reminders after reboot", e)
                }
                try {
                    ICloudReminders.restore(context.applicationContext)
                } catch (_: Exception) {
                    Log.w("ICloudReminders", "Could not restore iCloud reminders after reboot")
                } finally {
                    pending.finish()
                }
            }
            val serviceIntent = Intent(context, ReminderSchedulerService::class.java)
            try {
                context.startForegroundService(serviceIntent)
            } catch (e: IllegalStateException) {
                Log.e("GoogleReminders", "Could not restore Google reminders after reboot", e)
            } catch (e: SecurityException) {
                Log.e("GoogleReminders", "Could not restore Google reminders after reboot", e)
            }
        }
    }
}