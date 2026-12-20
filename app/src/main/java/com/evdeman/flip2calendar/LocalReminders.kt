package com.evdeman.flip2calendar

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import java.time.LocalDate
import java.time.LocalTime
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal fun localDisplayEvents(store: LocalCalendarStore, start: LocalDate, end: LocalDate): List<CalendarEvent> {
    val names = store.calendars().associate { it.id to it.name }
    val formatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    fun format(minutes: Int, second: Int) = LocalTime.of(minutes / 60, minutes % 60, second)
        .format(if (second == 0) formatter else DateTimeFormatter.ofPattern("h:mm:ss a", Locale.US))
    val zone = ZoneId.systemDefault()
    return store.events().flatMap { event ->
        val span = java.time.temporal.ChronoUnit.DAYS.between(event.date, event.endDate)
        localOccurrences(event, start.minusDays(span), end).flatMap { day ->
            calendarOccurrenceDays(CalendarEvent(
                title = event.title,
                startTime = if (event.allDay) "All day" else format(event.startMinutes, event.startSecond),
                endTime = if (event.allDay) "All day" else format(event.endMinutes, event.endSecond),
                isAllDay = event.allDay,
                calendarName = names[event.calendarId] ?: throw IllegalStateException("Local calendar not found"),
                calendarColor = 0xff4285f4.toInt(),
                isHoliday = false,
                dateKey = day.toString(),
                eventId = event.id,
                calendarId = event.calendarId,
                source = CalendarSource.LOCAL,
                isRecurring = event.recurrence.isNotEmpty(),
                location = event.location,
                description = event.description,
                tag = event.tag,
                startMillis = event.startAt(day).atZone(zone).toInstant().toEpochMilli(),
                endMillis = event.endAt(day).atZone(zone).toInstant().toEpochMilli(),
                allDayEndDate = if (event.allDay) event.endAt(day).toLocalDate().toString() else null
            ), start, end)
        }
    }
}

internal fun planLocalReminders(
    events: List<LocalEvent>, names: Map<String, String>, now: Long, zone: ZoneId
): List<ScheduledReminder> {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return events.flatMap { event ->
        localOccurrences(event, today, today.plusDays(60)).flatMap { date ->
            val start = event.startAt(date).atZone(zone)
            event.reminders.mapNotNull { minutes ->
                val time = start.minusMinutes(minutes.toLong()).toInstant().toEpochMilli()
                if (time <= now) null else ScheduledReminder(
                    reminderKey("${event.id}\u0000$date\u0000$minutes"), time, event.title,
                    "${event.title} • ${names[event.calendarId] ?: throw IllegalStateException("Local calendar not found")}"
                )
            }
        }
    }.distinctBy { it.key }
}

internal object LocalReminders {
    private const val JOB_ID = 73103
    private val executor = Executors.newSingleThreadExecutor()

    fun updateSchedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (scheduler.getPendingJob(JOB_ID) == null) {
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, LocalReminderJob::class.java))
                .setPeriodic(TimeUnit.HOURS.toMillis(24))
                .setPersisted(true)
                .build()
            check(scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS) { "Could not schedule local reminders" }
        }
    }

    fun enqueue(context: Context) {
        val app = context.applicationContext
        executor.execute {
            try {
                reschedule(app)
            } catch (e: Exception) {
                Log.e("LocalReminders", "Could not schedule local reminders", e)
            }
        }
    }

    @Synchronized
    fun reschedule(context: Context) {
        val store = LocalCalendarStore.get(context)
        val names = store.calendars().associate { it.id to it.name }
        val zone = ZoneId.systemDefault()
        val reminders = planLocalReminders(store.events(), names, System.currentTimeMillis(), zone)
        ReminderAlarmStore.replace(context, "local_reminder_alarms", "scheduled", "local-reminder", true, reminders)
    }
}

class LocalReminderJob : JobService() {
    private class Run(val params: JobParameters) {
        var stopped = false
        lateinit var thread: Thread
    }
    private val lock = Any()
    private var currentRun: Run? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val run = Run(params)
        run.thread = Thread {
            var retry = false
            try {
                LocalReminders.reschedule(applicationContext)
            } catch (e: Exception) {
                Log.e("LocalReminders", "Periodic reminder scheduling failed", e)
                retry = true
            } finally {
                synchronized(lock) {
                    if (!run.stopped) jobFinished(run.params, retry)
                    if (currentRun === run) currentRun = null
                }
            }
        }
        synchronized(lock) {
            currentRun = run
            run.thread.start()
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        synchronized(lock) {
            currentRun?.let {
                it.stopped = true
                it.thread.interrupt()
            }
        }
        return true
    }
}
