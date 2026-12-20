package com.walleye001.flipcal2

import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException

internal object GoogleReminders {
    private const val PREFS = "google_reminder_alarms"
    private const val LEGACY_GROUP = "scheduled"
    private const val GROUP_PREFIX = "calendar:"
    private const val HOST = "google-reminder"

    @Synchronized
    fun cancelAll(context: Context) {
        val groups = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all.keys
            .filter { it == LEGACY_GROUP || it.startsWith(GROUP_PREFIX) }
        groups.forEach { replace(context, it, emptyList()) }
    }

    @Synchronized
    fun cancelCalendar(context: Context, calendarId: String) {
        replace(context, LEGACY_GROUP, emptyList())
        replace(context, GROUP_PREFIX + reminderKey(calendarId), emptyList())
    }

    @Synchronized
    fun reschedule(context: Context, repository: GoogleCalendarRepository = GoogleCalendarRepository(context)) {
        if (!GoogleSettings.enabled(context) || !GoogleSettings.connected(context)) {
            cancelAll(context)
            return
        }
        val now = Instant.now()
        val end = now.plusSeconds(60L * 24 * 60 * 60)
        val calendars = repository.pages("https://www.googleapis.com/calendar/v3/users/me/calendarList")
        val reminders = mutableMapOf<String, MutableList<ScheduledReminder>>()
        for (calendar in calendars) {
            val id = calendar.getString("id")
            if (!GoogleSettings.calendarEnabled(context, id)) continue
            val group = GROUP_PREFIX + reminderKey(id)
            val calendarReminders = reminders.getOrPut(group) { mutableListOf() }
            val name = calendar.optString("summary", "")
            val url = "https://www.googleapis.com/calendar/v3/calendars/${Uri.encode(id)}/events" +
                "?timeMin=${Uri.encode(now.toString())}&timeMax=${Uri.encode(end.toString())}" +
                "&singleEvents=true&orderBy=startTime&maxResults=300"
            for (event in repository.pages(url)) {
                val start = event.optJSONObject("start") ?: continue
                val startTime = eventStart(start) ?: continue
                val eventId = event.getString("id")
                val title = event.optString("summary", "(No title)")
                val reminderObject = event.optJSONObject("reminders")
                val values = if (reminderObject?.optBoolean("useDefault", true) != false) {
                    calendar.optJSONArray("defaultReminders")
                } else reminderObject.optJSONArray("overrides")
                for (minutes in popupMinutes(values)) {
                    val alarm = startTime.minusSeconds(minutes * 60L)
                    if (!alarm.isAfter(now)) continue
                    val key = reminderKey("$id\u0000$eventId\u0000$startTime\u0000$minutes")
                    calendarReminders.add(ScheduledReminder(key, alarm.toEpochMilli(), title, "$title • $name"))
                }
            }
        }
        replace(context, LEGACY_GROUP, emptyList())
        val oldGroups = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all.keys
            .filter { it.startsWith(GROUP_PREFIX) }
        oldGroups.filter { it !in reminders }.forEach { replace(context, it, emptyList()) }
        reminders.forEach { (group, events) -> replace(context, group, events.distinctBy { it.key }) }
    }

    private fun replace(context: Context, group: String, reminders: List<ScheduledReminder>) =
        ReminderAlarmStore.replace(context, PREFS, group, HOST, false, reminders)

    private fun popupMinutes(reminders: JSONArray?): List<Int> {
        if (reminders == null) return emptyList()
        return (0 until reminders.length()).map { reminders.getJSONObject(it) }
            .filter { it.optString("method") == "popup" }.map { it.getInt("minutes") }
    }

    private fun eventStart(start: JSONObject): Instant? = try {
        if (start.has("date")) {
            LocalDate.parse(start.getString("date")).atStartOfDay(ZoneId.systemDefault()).toInstant()
        } else {
            val value = start.getString("dateTime")
            try {
                OffsetDateTime.parse(value).toInstant()
            } catch (_: DateTimeParseException) {
                LocalDateTime.parse(value).atZone(ZoneId.of(start.getString("timeZone"))).toInstant()
            }
        }
    } catch (e: Exception) {
        Log.w("GoogleReminders", "Skipping an event with an invalid start time", e)
        null
    }
}

class ReminderSchedulerService : Service() {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ReminderReceiver.createNotificationChannel(this)
        val notification = androidx.core.app.NotificationCompat.Builder(this, ReminderReceiver.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("flipcal2")
            .setContentText("Scheduling reminders...")
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .build()
        startForeground(9999, notification)
        scope.launch {
            try {
                GoogleReminders.reschedule(applicationContext)
            } catch (e: Exception) {
                Log.e("GoogleReminders", "Could not schedule Google reminders", e)
            } finally {
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
