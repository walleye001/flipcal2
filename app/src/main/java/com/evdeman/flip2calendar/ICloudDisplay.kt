package com.evdeman.flip2calendar

import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

internal data class ICloudDisplayResult(
    val events: List<CalendarEvent>,
    val unsupported: Int,
    val viewOnly: Int,
    val viewOnlyIds: Set<String> = emptySet()
)

internal class ICloudDisplayCache {
    private data class Window(val from: LocalDate, val through: LocalDate, val result: ICloudDisplayResult)
    private data class Resource(val data: String, val event: ICloudPreparedEvent?)

    private var snapshot: ICloudAccountState? = null
    private var zone: ZoneId? = null
    private val windows = mutableListOf<Window>()
    private val resources = mutableMapOf<String, Resource>()

    @Synchronized
    fun read(state: ICloudAccountState, start: LocalDate, end: LocalDate,
             displayZone: ZoneId = ZoneId.systemDefault(), store: ICloudStore? = null): ICloudDisplayResult {
        require(!end.isBefore(start) && ChronoUnit.DAYS.between(start, end) <= 366) {
            "Invalid calendar display range"
        }
        if (snapshot != state || zone != displayZone) {
            windows.clear()
            if (snapshot?.calendarId != state.calendarId || zone != displayZone) resources.clear()
            val ids = state.events.map { it.id }.toSet()
            resources.keys.retainAll(ids)
            resources.keys.removeAll { id -> state.events.none { it.id == id && it.localData != null } }
            snapshot = state
            zone = displayZone
        }
        var window = windows.firstOrNull { start >= it.from && end <= it.through }
        if (window == null) {
            val monthStart = start.withDayOfMonth(1)
            val monthEnd = end.withDayOfMonth(end.lengthOfMonth())
            val expand = ChronoUnit.DAYS.between(monthStart, monthEnd) <= 366
            val windowStart = if (expand) monthStart else start
            val windowEnd = if (expand) monthEnd else end
            val expanded = buildWindow(state, windowStart, windowEnd, displayZone, store)
            val useWindow = expanded.unsupported == 0 || windowStart == start && windowEnd == end
            window = Window(if (useWindow) windowStart else start, if (useWindow) windowEnd else end,
                if (useWindow) expanded else buildWindow(state, start, end, displayZone, store))
        }
        windows.remove(window)
        windows.add(window)
        if (windows.size > 4) windows.removeAt(0)
        val cached = window.result
        val events = cached.events.filter { it.dateKey >= start.toString() && it.dateKey <= end.toString() }
        val viewOnly = cached.viewOnlyIds.intersect(events.map { it.eventId }.toSet())
        return cached.copy(events = events, viewOnly = viewOnly.size, viewOnlyIds = viewOnly)
    }

    private fun buildWindow(state: ICloudAccountState, from: LocalDate, through: LocalDate,
                            zone: ZoneId, store: ICloudStore?): ICloudDisplayResult {
        val calendar = state.selected ?: return ICloudDisplayResult(emptyList(), 0, 0)
        val stored = store?.storedDisplays(calendar.url.toString(), from, through, zone).orEmpty()
        val changed = mutableMapOf<String, StoredICloudDisplay>()
        val results = state.events.mapNotNull { record ->
            val data = record.localData ?: return@mapNotNull null
            val hash = iCloudDataHash(data)
            val previous = stored[record.id]
            if (previous?.hash == hash) previous.result else {
                val resource = resources[record.id]?.takeIf { it.data == data }
                    ?: Resource(data, prepareICloudEvent(data, zone)).also { resources[record.id] = it }
                iCloudDisplayEvents(state.copy(events = listOf(record)), from, through, zone,
                    mapOf(record.id to resource.event)).also { changed[record.id] = StoredICloudDisplay(hash, it) }
            }
        }
        store?.saveDisplays(state, from, through, zone, changed)
        val viewOnlyIds = results.flatMap { it.viewOnlyIds }.toSet()
        val conflicts = state.events.filter { it.error == "CONFLICT" }.map { it.id }.toSet()
        val events = results.flatMap { it.events }.filter {
            it.dateKey >= from.toString() && it.dateKey <= through.toString()
        }.map {
            if (store == null) it else it.copy(calendarId = state.calendarId, calendarName = calendar.name,
                isReadOnly = !calendar.writable || it.eventId in viewOnlyIds || it.eventId in conflicts)
        }
        val viewOnly = viewOnlyIds.intersect(events.map { it.eventId }.toSet())
        return ICloudDisplayResult(events, results.sumOf { it.unsupported }, viewOnly.size, viewOnly)
    }
}

private fun prepareICloudEvent(data: String, zone: ZoneId): ICloudPreparedEvent? = try {
    ICloudEventReader.prepare(data, zone)
} catch (_: IOException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

internal fun iCloudDisplayEvents(
    state: ICloudAccountState,
    from: LocalDate,
    through: LocalDate,
    zone: ZoneId = ZoneId.systemDefault(),
    prepared: Map<String, ICloudPreparedEvent?>? = null
): ICloudDisplayResult {
    val calendar = state.selected ?: return ICloudDisplayResult(emptyList(), 0, 0)
    val formatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    val displayed = mutableListOf<CalendarEvent>()
    var unsupported = 0
    var viewOnly = 0
    val viewOnlyIds = mutableSetOf<String>()
    for (record in state.events) {
        val data = record.localData ?: continue
        val resource = if (prepared == null) prepareICloudEvent(data, zone) else prepared[record.id]
        if (resource == null) {
            unsupported++
            continue
        }
        val occurrences = try {
            resource.read(from, through, zone)
        } catch (_: IOException) {
            unsupported++
            continue
        } catch (_: IllegalArgumentException) {
            unsupported++
            continue
        }
        if (occurrences.isEmpty()) continue
        val editable = resource.editable(record.id, state.calendarId)
        if (editable == null && occurrences.isNotEmpty()) {
            viewOnly++
            viewOnlyIds.add(record.id)
        }
        for (occurrence in occurrences) {
            val reminders = resource.reminderTimes(occurrence, zone)
            val allDay = occurrence.start is LocalDate
            val startDate = ICloudEventReader.localDate(occurrence.start, zone)
            val endDate = if (allDay) (occurrence.end as LocalDate).minusDays(1) else {
                val startInstant = ICloudEventReader.instant(occurrence.start, zone)
                val endInstant = ICloudEventReader.instant(occurrence.end, zone)
                ICloudEventReader.localDate(if (startInstant == endInstant) occurrence.end
                    else occurrence.end.minus(1, ChronoUnit.NANOS), zone)
            }
            val first = maxOf(startDate, from)
            val last = minOf(endDate, through)
            val startTime = if (allDay) "All day" else
                ICloudEventReader.instant(occurrence.start, zone).atZone(zone).format(formatter)
            val endTime = if (allDay) "All day" else
                ICloudEventReader.instant(occurrence.end, zone).atZone(zone).format(formatter)
            var day = first
            while (day <= last) {
                displayed.add(CalendarEvent(
                    title = editable?.event?.title ?: occurrence.title,
                    startTime = startTime,
                    endTime = endTime,
                    isAllDay = allDay,
                    calendarName = calendar.name,
                    calendarColor = null,
                    isHoliday = false,
                    dateKey = day.toString(),
                    eventId = record.id,
                    calendarId = state.calendarId,
                    isRecurring = occurrence.recurring,
                    location = occurrence.location,
                    description = occurrence.description,
                    isReadOnly = !calendar.writable || editable == null || record.error == "CONFLICT",
                    startMillis = if (allDay) (occurrence.start as LocalDate).atStartOfDay(zone).toInstant().toEpochMilli()
                        else ICloudEventReader.instant(occurrence.start, zone).toEpochMilli(),
                    endMillis = if (allDay) (occurrence.end as LocalDate).atStartOfDay(zone).toInstant().toEpochMilli()
                        else ICloudEventReader.instant(occurrence.end, zone).toEpochMilli(),
                    allDayEndDate = if (allDay) occurrence.end.toString() else null,
                    tag = editable?.event?.tag.orEmpty(),
                    reminderMillis = reminders,
                    unsupportedAlarm = reminders != null && reminders.isEmpty(),
                    source = CalendarSource.ICLOUD,
                    occurrenceDateKey = startDate.toString()
                ))
                day = day.plusDays(1)
            }
        }
    }
    return ICloudDisplayResult(displayed, unsupported, viewOnly, viewOnlyIds)
}
