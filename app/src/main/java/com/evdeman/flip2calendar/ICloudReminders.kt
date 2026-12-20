package com.evdeman.flip2calendar

import android.content.Context
import android.util.Log
import net.fortuna.ical4j.model.Period
import net.fortuna.ical4j.model.Property
import net.fortuna.ical4j.model.component.CalendarComponent
import net.fortuna.ical4j.model.component.VAlarm
import net.fortuna.ical4j.model.component.VEvent
import net.fortuna.ical4j.model.property.DateProperty
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.Temporal
import java.util.concurrent.Executors

internal fun iCloudReminderTimes(
    calendar: net.fortuna.ical4j.model.Calendar,
    occurrence: ICloudOccurrence,
    zone: ZoneId
): List<Long>? {
    val events = calendar.getComponents<CalendarComponent>().filterIsInstance<VEvent>()
    fun prop(event: VEvent, name: String) = event.propertyList.all.singleOrNull { it.name == name }
    val master = events.singleOrNull { prop(it, Property.RECURRENCE_ID) == null } ?: return emptyList()
    fun same(a: Temporal, b: Temporal): Boolean =
        if (a is LocalDate || b is LocalDate) a == b
        else ICloudEventReader.instant(a, zone) == ICloudEventReader.instant(b, zone)
    return try {
        val overrides = events.filter { it !== master }.filter {
            val start = (prop(it, Property.DTSTART) as? DateProperty<*>)?.date
            start != null && same(start, occurrence.start)
        }
        if (overrides.size > 1) return emptyList()
        val override = overrides.singleOrNull()
        if (override != null) {
            val recurrenceId = (prop(override, Property.RECURRENCE_ID) as? DateProperty<*>)?.date
                ?: return emptyList()
            if (!same(recurrenceId, occurrence.start) && masterHasStart(master, occurrence.start, zone)) {
                return emptyList()
            }
        }
        val event = override ?: master
        val alarms = event.componentList.all.filterIsInstance<VAlarm>()
        if (alarms.isEmpty()) {
            return if (override != null && master.componentList.all.any { it is VAlarm }) emptyList() else null
        }
        alarms.flatMap { alarm ->
            try {
                fun one(name: String) = alarm.propertyList.all.singleOrNull { it.name == name }
                if (alarm.propertyList.all.filter {
                        it.name in setOf(Property.ACTION, Property.TRIGGER, Property.REPEAT, Property.DURATION)
                    }.groupingBy { it.name }.eachCount().values.any { it > 1 }) return@flatMap emptyList<Long>()
                val action = one(Property.ACTION)?.value?.uppercase()
                if (action !in setOf("DISPLAY", "AUDIO")) return@flatMap emptyList<Long>()
                val trigger = one(Property.TRIGGER) ?: return@flatMap emptyList<Long>()
                if (trigger.parameterList.all.any { it.name.uppercase() !in setOf("VALUE", "RELATED") })
                    return@flatMap emptyList<Long>()
                val params = trigger.parameterList.all.groupBy { it.name.uppercase() }
                if (params.values.any { it.size != 1 }) return@flatMap emptyList<Long>()
                val value = params["VALUE"]?.single()?.value?.uppercase()
                val related = params["RELATED"]?.single()?.value?.uppercase()
                val first = when (value) {
                    "DATE-TIME" -> {
                        if (related != null || !Regex("\\d{8}T\\d{6}Z").matches(trigger.value))
                            return@flatMap emptyList<Long>()
                        LocalDateTime.parse(trigger.value.removeSuffix("Z"),
                            DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss")).toInstant(ZoneOffset.UTC)
                    }
                    null, "DURATION" -> {
                        if (related != null && related !in setOf("START", "END"))
                            return@flatMap emptyList<Long>()
                        val base = if (related == "END") occurrence.end else occurrence.start
                        val instant = if (base is LocalDate) base.atStartOfDay(zone).toInstant()
                            else ICloudEventReader.instant(base, zone)
                        instant.plus(alarmDuration(trigger.value) ?: return@flatMap emptyList<Long>())
                    }
                    else -> return@flatMap emptyList<Long>()
                }
                val repeatProp = one(Property.REPEAT)
                val durationProp = one(Property.DURATION)
                if ((repeatProp == null) != (durationProp == null)) return@flatMap emptyList<Long>()
                val repeat = repeatProp?.value?.toIntOrNull() ?: if (repeatProp == null) 0 else return@flatMap emptyList<Long>()
                if (repeat !in 0..100 || repeatProp != null && repeat == 0) return@flatMap emptyList<Long>()
                val interval = durationProp?.value?.let(::alarmDuration) ?: if (durationProp == null) Duration.ZERO
                    else return@flatMap emptyList<Long>()
                if (repeat > 0 && (interval.isNegative || interval.isZero)) return@flatMap emptyList<Long>()
                (0..repeat).map { first.plus(interval.multipliedBy(it.toLong())).toEpochMilli() }
            } catch (_: Exception) {
                emptyList()
            }
        }.distinct()
    } catch (_: Exception) {
        emptyList()
    }
}

private fun alarmDuration(value: String): Duration? = try {
    val weeks = Regex("^([+-]?)P(\\d+)W$", RegexOption.IGNORE_CASE).matchEntire(value)
    if (weeks != null) Duration.ofDays(Math.multiplyExact(weeks.groupValues[2].toLong(),
        if (weeks.groupValues[1] == "-") -7 else 7))
    else if (Regex("^[+-]?P(?=\\d|T\\d)(?:\\d+D)?(?:T(?:\\d+H)?(?:\\d+M)?(?:\\d+S)?)?$",
            RegexOption.IGNORE_CASE).matches(value)) Duration.parse(value.uppercase()) else null
} catch (_: Exception) {
    null
}

private fun masterHasStart(master: VEvent, start: Temporal, zone: ZoneId): Boolean {
    val initial = (master.propertyList.all.singleOrNull { it.name == Property.DTSTART } as? DateProperty<*>)?.date
        ?: return true
    val day = ICloudEventReader.localDate(start, zone)
    val from = day.minusDays(1)
    val until = day.plusDays(2)
    val range = when (initial) {
        is LocalDate -> Period(from, until)
        is LocalDateTime -> Period(from.atStartOfDay(), until.atStartOfDay())
        is Instant -> Period(from.atStartOfDay(zone).toInstant(), until.atStartOfDay(zone).toInstant())
        is ZonedDateTime -> Period(from.atStartOfDay(zone).withZoneSameInstant(initial.zone),
            until.atStartOfDay(zone).withZoneSameInstant(initial.zone))
        is OffsetDateTime -> Period(from.atStartOfDay(zone).toOffsetDateTime(), until.atStartOfDay(zone).toOffsetDateTime())
        else -> return true
    }
    return master.calculateRecurrenceSet<Temporal>(range).any {
        if (start is LocalDate || it.start is LocalDate) it.start == start
        else ICloudEventReader.instant(it.start, zone) == ICloudEventReader.instant(start, zone)
    }
}

internal fun planICloudReminders(events: List<CalendarEvent>, now: Long, zone: ZoneId): List<ScheduledReminder> =
    events.flatMap { event ->
        val start = event.startMillis ?: return@flatMap emptyList()
        val times = event.reminderMillis ?: listOf(
            if (event.isAllDay) Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
                .minusDays(1).atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
            else start - 10 * 60_000L
        )
        times.filter { it > now }.map { time ->
            val identity = "${event.calendarId}\u0000${event.eventId}\u0000$start\u0000$time"
            ScheduledReminder(reminderKey(identity), time, event.title, "${event.title} • ${event.calendarName}")
        }
    }.distinctBy { it.key }

internal fun newICloudUids(previous: Set<String>?, current: Set<String>): Set<String> =
    if (previous == null) emptySet() else current - previous

internal object ICloudReminders {
    private const val SETTINGS = "icloud_reminder_settings"
    private const val PREFS = "icloud_reminder_alarms"
    private const val GROUP = "scheduled"
    private val executor = Executors.newSingleThreadExecutor()

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).getBoolean("enabled", false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).edit().putBoolean("enabled", enabled).apply()
        enqueue(context)
    }

    fun enqueue(context: Context) {
        val app = context.applicationContext
        executor.execute {
            try {
                reschedule(app)
            } catch (_: Exception) {
                Log.w("ICloudReminders", "Could not schedule iCloud reminders")
            }
        }
    }

    @Synchronized
    fun reschedule(context: Context) {
        schedule(context, restore = false)
    }

    @Synchronized
    fun restore(context: Context) {
        schedule(context, restore = true)
    }

    private fun schedule(context: Context, restore: Boolean) {
        val account = ICloudAccount.get(context)
        if (!enabled(context)) {
            clearAlarms(context)
            return
        }
        if (account.state()?.selected == null) {
            clear(context)
            return
        }
        val today = LocalDate.now()
        val from = today.minusDays(1)
        val cached = if (restore) {
            (60 downTo 0).firstNotNullOfOrNull { days ->
                account.cachedDisplay(from, today.plusDays(days.toLong()), requireCurrent = true)
            }
        } else account.cachedDisplay(from, today.plusDays(60), requireCurrent = true)
        if (cached == null) return
        if (cached.unsupported > 0) {
            Log.w("ICloudReminders", "Keeping iCloud alarms because some saved events could not be displayed")
            return
        }
        val reminders = planICloudReminders(cached.events, System.currentTimeMillis(), ZoneId.systemDefault())
        ReminderAlarmStore.replace(context, PREFS, GROUP, "icloud-reminder", true, reminders)
    }

    @Synchronized
    fun clear(context: Context) {
        clearAlarms(context)
        if (!context.getSharedPreferences("icloud_new_events", Context.MODE_PRIVATE).edit().clear().commit()) {
            Log.w("ICloudReminders", "Could not clear iCloud new-event baseline")
        }
    }

    private fun clearAlarms(context: Context) {
        ReminderAlarmStore.replace(context, PREFS, GROUP, "icloud-reminder", true, emptyList())
    }

    @Synchronized
    fun notifyAfterSync(context: Context, state: ICloudAccountState, events: List<CalendarEvent>) {
        if (state.selected == null) return
        val prefs = context.getSharedPreferences("icloud_new_events", Context.MODE_PRIVATE)
        val group = reminderKey(state.calendarId)
        val current = state.events.filter { it.serverData != null && it.uid.isNotBlank() }
            .associateBy { reminderKey(it.uid) }
        val previous = if (prefs.contains(group)) prefs.getStringSet(group, emptySet())?.toSet() else null
        val added = newICloudUids(previous, current.keys)
        if (!prefs.edit().putStringSet(group, previous.orEmpty() + current.keys).commit()) {
            Log.w("ICloudReminders", "Could not save iCloud new-event baseline")
            return
        }
        if (!enabled(context)) return
        val displayed = events.groupBy { it.eventId }
        added.forEach { uid ->
            val record = current.getValue(uid)
            val event = displayed[record.id]?.minByOrNull { it.startMillis ?: Long.MAX_VALUE } ?: return@forEach
            try {
                NewEventNotifications.notify(context, state.calendarId,
                    IcsParser.FeedChange(record.uid, event.title, "${event.dateKey} ${event.startTime}"))
            } catch (_: Exception) {
                Log.w("ICloudReminders", "Could not notify about a new iCloud event")
            }
        }
    }
}
