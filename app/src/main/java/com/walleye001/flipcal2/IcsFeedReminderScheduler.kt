package com.walleye001.flipcal2

import android.content.Context
import android.util.Log
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Executors

internal fun planFeedReminders(
    feed: IcsFeed,
    events: List<CalendarEvent>,
    now: Long,
    zone: ZoneId
): List<ScheduledReminder> {
    if (!feed.enabled || !feed.alertsEnabled) return emptyList()
    return events.flatMap { event ->
        val start = event.startMillis ?: return@flatMap emptyList()
        val times = event.reminderMillis ?: listOf(
            if (event.isAllDay) Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
                .minusDays(1).atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
            else start - 10 * 60_000L
        )
        times.filter { it > now }.map { time ->
            val identity = "${feed.id}\u0000${event.seriesId}\u0000$time"
            ScheduledReminder(reminderKey(identity), time, event.title, "${event.title} • ${feed.name}")
        }
    }.distinctBy { it.key }
}

object IcsFeedReminderScheduler {
    private const val PREFS = "feed_reminder_alarms"
    private const val PREFIX = "feed:"
    private const val TAG = "IcsReminders"
    private val executor = Executors.newSingleThreadExecutor()

    fun enqueueAll(context: Context) {
        val app = context.applicationContext
        executor.execute {
            try {
                rescheduleAll(app)
            } catch (e: Exception) {
                Log.e(TAG, "Could not reschedule feed reminders", e)
            }
        }
    }

    fun enqueueFeed(context: Context, feedId: String) {
        val app = context.applicationContext
        executor.execute {
            try {
                rescheduleFeed(app, feedId)
            } catch (e: Exception) {
                Log.e(TAG, "Could not reschedule feed reminders for $feedId", e)
            }
        }
    }

    @Synchronized
    fun rescheduleAll(context: Context) {
        val repository = IcsFeedRepository(context)
        val feeds = repository.feeds()
        val ids = feeds.map { it.id }.toSet()
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.all.keys.filter { it.startsWith(PREFIX) && it.removePrefix(PREFIX) !in ids }
            .forEach { replaceAlarms(context, it.removePrefix(PREFIX), emptyList()) }
        feeds.forEach { rescheduleFeed(context, it.id) }
    }

    @Synchronized
    internal fun rescheduleFeed(context: Context, feedId: String) {
        val repository = IcsFeedRepository(context)
        val feed = repository.feeds().firstOrNull { it.id == feedId }
        val cached = repository.cached(feedId)
        val reminders = if (feed == null || !feed.enabled || !feed.alertsEnabled || cached == null) {
            emptyList()
        } else {
            val events = IcsParser.parse(cached, feed.name)
            if (events.any { it.unsupportedAlarm }) {
                Log.w(TAG, "Some alarms in feed $feedId use unsupported triggers")
            }
            planFeedReminders(feed, events, System.currentTimeMillis(), ZoneId.systemDefault())
        }
        replaceAlarms(context, feedId, reminders)
    }

    private fun replaceAlarms(context: Context, feedId: String, reminders: List<ScheduledReminder>) {
        ReminderAlarmStore.replace(context, PREFS, PREFIX + feedId, "feed-reminder", true, reminders)
    }
}
