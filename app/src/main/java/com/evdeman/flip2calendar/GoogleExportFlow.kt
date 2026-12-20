package com.evdeman.flip2calendar

import android.net.Uri
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal object GoogleExport {
    private val dateTime = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val googleDateTime = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")
    private val date = DateTimeFormatter.BASIC_ISO_DATE

    fun local(event: LocalEvent, occurrence: LocalDate?): JSONObject {
        event.validateTiming()
        require(occurrence == null || localOccurrences(event, occurrence, occurrence).isNotEmpty()) {
            "The selected occurrence no longer exists"
        }
        val day = occurrence ?: event.date
        val zone = ZoneId.systemDefault()
        val payload = common(event.title, event.location, event.description, event.tag)
        if (event.allDay) {
            payload.put("start", JSONObject().put("date", day.toString()))
            payload.put("end", JSONObject().put("date", event.endAt(day).toLocalDate().toString()))
        } else {
            payload.put("start", JSONObject().put("dateTime", event.startAt(day).format(googleDateTime)).put("timeZone", zone.id))
            payload.put("end", JSONObject().put("dateTime", event.endAt(day).format(googleDateTime)).put("timeZone", zone.id))
        }
        if (occurrence == null && event.recurrence.isNotEmpty()) {
            val recurrence = JSONArray().put("RRULE:FREQ=${event.recurrence}")
            if (event.excludedDates.isNotEmpty()) {
                val excluded = event.excludedDates.sorted().joinToString(",") {
                    if (event.allDay) it.format(date)
                    else event.startAt(it).format(dateTime)
                }
                recurrence.put(if (event.allDay) "EXDATE;VALUE=DATE:$excluded" else "EXDATE;TZID=${zone.id}:$excluded")
            }
            payload.put("recurrence", recurrence)
        }
        payload.put("reminders", reminders(event.reminders))
        return payload
    }

    fun external(event: CalendarEvent): JSONObject {
        require(!event.unsupportedAlarm) { "This event has an unsupported reminder" }
        val payload = common(event.title, event.location, event.description, event.tag)
        val start = event.startMillis
        if (event.isAllDay) {
            val day = LocalDate.parse(event.occurrenceDateKey)
            val end = event.allDayEndDate?.let(LocalDate::parse) ?: day.plusDays(1)
            require(end > day) { "Event end date is invalid" }
            payload.put("start", JSONObject().put("date", day.toString()))
            payload.put("end", JSONObject().put("date", end.toString()))
        } else {
            val startTime = start ?: throw IllegalArgumentException("Event start time is unavailable")
            val endTime = event.endMillis ?: throw IllegalArgumentException("Event end time is unavailable")
            require(endTime > startTime) { "Event end time is invalid" }
            payload.put("start", JSONObject().put("dateTime", Instant.ofEpochMilli(startTime).toString()))
            payload.put("end", JSONObject().put("dateTime", Instant.ofEpochMilli(endTime).toString()))
        }
        event.reminderMillis?.let { alarms ->
            val startTime = start ?: LocalDate.parse(event.dateKey).atStartOfDay(ZoneId.systemDefault())
                .toInstant().toEpochMilli()
            val minutes = alarms.map { alarm ->
                val difference = startTime - alarm
                require(difference >= 0 && difference % 60_000L == 0L && difference / 60_000L <= 40320) {
                    "This event has a reminder Google cannot preserve"
                }
                (difference / 60_000L).toInt()
            }
            payload.put("reminders", reminders(minutes))
        }
        return payload
    }

    private fun common(title: String, location: String, description: String, tag: String): JSONObject =
        JSONObject().put("summary", title).put("location", location).put("description", description).apply {
            if (tag.isNotEmpty()) put("extendedProperties", JSONObject().put("private",
                JSONObject().put("flip2calendar_tag", tag)))
        }

    private fun reminders(minutes: List<Int>): JSONObject {
        val unique = minutes.distinct()
        require(unique.size <= 5 && unique.all { it in 0..40320 }) {
            "Google supports at most five reminders within 40320 minutes"
        }
        return JSONObject().put("useDefault", false).put("overrides",
            JSONArray().apply { unique.forEach { put(JSONObject().put("method", "popup").put("minutes", it)) } })
    }
}

internal class GoogleExportFlow(
    private val activity: AppCompatActivity,
    private val repository: GoogleCalendarRepository = GoogleCalendarRepository(activity),
    private val changed: () -> Unit = {}
) {
    fun event(event: CalendarEvent) {
        try {
            if (event.source == CalendarSource.LOCAL) {
                val local = LocalCalendarStore.get(activity).events().firstOrNull { it.id == event.eventId }
                    ?: throw IllegalStateException("Event no longer exists")
                if (local.recurrence.isNotEmpty()) {
                    AlertDialog.Builder(activity).setTitle("Copy recurring event")
                        .setItems(arrayOf("This occurrence", "Entire series")) { _, choice ->
                            try {
                                val occurrence = if (choice == 0) LocalDate.parse(event.dateKey) else null
                                prepareLocal(listOf(ExportedLocalEvent(local, occurrence)))
                            } catch (e: Exception) {
                                notify("Could not prepare event: ${e.message}")
                            }
                        }.setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
                } else prepareLocal(listOf(ExportedLocalEvent(local, null)))
            } else {
                AlertDialog.Builder(activity).setTitle("Copy event?")
                    .setMessage(if (event.isRecurring)
                        "Only this occurrence will be copied. Some source reminders may not be available."
                    else "Some source reminders may not be available.")
                    .setPositiveButton("Continue") { _, _ -> prepareExternal(event) }
                    .setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
            }
        } catch (e: Exception) {
            notify("Could not prepare event: ${e.message}")
        }
    }

    private fun prepareExternal(event: CalendarEvent) {
        try {
            prepare(listOf(GoogleExport.external(event)))
        } catch (e: Exception) {
            notify("Could not prepare event: ${e.message}")
        }
    }

    fun calendar(calendar: LocalCalendar) {
        try {
            val events = LocalCalendarStore.get(activity).events().filter { it.calendarId == calendar.id }
                .sortedBy { it.date }
            if (events.isEmpty()) {
                notify("This calendar has no events")
                return
            }
            val checked = BooleanArray(events.size)
            AlertDialog.Builder(activity).setTitle("Select events")
                .setMultiChoiceItems(events.map { "${it.date} ${it.title}" }.toTypedArray(), checked) { _, index, value ->
                    checked[index] = value
                }
                .setPositiveButton("Continue") { _, _ ->
                    val selected = events.filterIndexed { index, _ -> checked[index] }
                    if (selected.isEmpty()) notify("Select at least one event")
                    else if (selected.any { it.recurrence.isNotEmpty() }) {
                        AlertDialog.Builder(activity).setTitle("Recurring events")
                            .setMessage("Copy selected recurring events as complete series or just their first occurrence?")
                            .setItems(arrayOf("Entire series", "First occurrence")) { _, choice ->
                                prepareLocalSelection(selected, choice == 1)
                            }.setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
                    } else prepareLocalSelection(selected, false)
                }.setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
        } catch (e: Exception) {
            notify("Could not load events: ${e.message}")
        }
    }

    private fun prepareLocalSelection(events: List<LocalEvent>, firstOnly: Boolean) {
        try {
            val selections = events.map { event ->
                val occurrence = if (firstOnly && event.recurrence.isNotEmpty()) {
                    localOccurrences(event, event.date, event.date.plusYears(100)).firstOrNull()
                        ?: throw IllegalStateException("No occurrence found for ${event.title}")
                } else null
                ExportedLocalEvent(event, occurrence)
            }
            prepareLocal(selections)
        } catch (e: Exception) {
            notify("Could not prepare events: ${e.message}")
        }
    }

    private fun prepareLocal(selections: List<ExportedLocalEvent>) {
        prepare(selections.map { GoogleExport.local(it.event, it.occurrence) }, selections)
    }

    private fun prepare(payloads: List<JSONObject>, originals: List<ExportedLocalEvent> = emptyList()) {
        if (!GoogleSettings.enabled(activity) || !GoogleSettings.connected(activity)) {
            notify("Turn on Google and sign in first")
            return
        }
        activity.lifecycleScope.launch {
            try {
                val calendars = withContext(Dispatchers.IO) {
                    repository.calendars().filter {
                        !it.isReadOnly && GoogleSettings.calendarEnabled(activity, it.id)
                    }
                }
                if (calendars.isEmpty()) {
                    notify("No enabled writable Google calendars")
                    return@launch
                }
                AlertDialog.Builder(activity).setTitle("Copy to Google")
                    .setItems(calendars.map { it.name }.toTypedArray()) { _, index ->
                        confirm(calendars[index], payloads, originals)
                    }.setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify("Could not load Google calendars: ${e.message}")
            }
        }
    }

    private fun confirm(calendar: CalendarInfo, payloads: List<JSONObject>, originals: List<ExportedLocalEvent>) {
        AlertDialog.Builder(activity).setTitle("Copy to ${calendar.name}?")
            .setMessage(if (originals.isEmpty()) "Copy ${payloads.size} event(s)? Originals will be kept."
                else "Copy ${payloads.size} event(s)? You can choose whether to remove device originals afterward.")
            .setPositiveButton("Copy") { _, _ -> send(calendar, payloads, originals) }
            .setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
    }

    private fun send(calendar: CalendarInfo, payloads: List<JSONObject>, originals: List<ExportedLocalEvent>) {
        activity.lifecycleScope.launch {
            var copied = 0
            try {
                withContext(Dispatchers.IO) {
                    for (payload in payloads) {
                        repository.request("https://www.googleapis.com/calendar/v3/calendars/${Uri.encode(calendar.id)}/events", payload)
                        copied++
                    }
                }
                changed()
                val reminderError = try {
                    withContext(Dispatchers.IO) { GoogleReminders.reschedule(activity, repository) }
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    e.message ?: "Unknown error"
                }
                val reminderMessage = if (reminderError == null) "" else "\nReminder sync failed: $reminderError"
                if (originals.isEmpty()) {
                    AlertDialog.Builder(activity).setTitle("Copied to Google")
                        .setMessage("$copied event(s) copied. Originals were kept.$reminderMessage")
                        .setPositiveButton("OK", null).create().showWithDpadFocusHighlight()
                } else {
                    AlertDialog.Builder(activity).setTitle("Remove device originals?")
                        .setMessage("$copied event(s) accepted by Google. Check Google before deleting device originals. A copied series will be deleted in full; a copied occurrence removes only that date.$reminderMessage")
                        .setPositiveButton("Delete") { _, _ -> deleteOriginals(originals) }
                        .setNegativeButton("Keep", null).create().showWithDpadFocusHighlight()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changed()
                AlertDialog.Builder(activity).setTitle("Google export incomplete")
                    .setMessage("$copied of ${payloads.size} confirmed. Check Google before retrying; the last event may have been copied. Originals were kept.\n\n${e.message}")
                    .setPositiveButton("OK", null).create().showWithDpadFocusHighlight()
            }
        }
    }

    private fun deleteOriginals(originals: List<ExportedLocalEvent>) {
        try {
            LocalCalendarStore.get(activity).deleteExportedSelections(originals)
        } catch (e: Exception) {
            notify("Nothing deleted: ${e.message}")
            return
        }
        changed()
        try {
            LocalReminders.enqueue(activity)
            notify("Device originals removed")
        } catch (e: Exception) {
            notify("Originals removed, but local reminders could not be updated: ${e.message}")
        }
    }

    private fun notify(message: String) = Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
}
