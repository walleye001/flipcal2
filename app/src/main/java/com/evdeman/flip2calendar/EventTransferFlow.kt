package com.evdeman.flip2calendar

import android.net.Uri
import android.util.Log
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
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

internal data class TransferDestination(
    val source: CalendarSource, val id: String, val name: String, val generation: Long? = null
)

internal fun transferOccurrence(event: CalendarEvent, reminders: List<Int>? = null): LocalEvent {
    require(!event.unsupportedAlarm) { "This event has a reminder that cannot be preserved" }
    val zone = ZoneId.systemDefault()
    val start = if (event.isAllDay) LocalDate.parse(event.occurrenceDateKey).atStartOfDay(zone)
        else Instant.ofEpochMilli(event.startMillis ?: throw IOException("Event start time is unavailable")).atZone(zone)
    val end = if (event.isAllDay)
        LocalDate.parse(event.allDayEndDate ?: start.toLocalDate().plusDays(1).toString()).atStartOfDay(zone)
        else Instant.ofEpochMilli(event.endMillis ?: throw IOException("Event end time is unavailable")).atZone(zone)
    require(end.toInstant() > start.toInstant()) { "Event end time is invalid" }
    require(start.nano == 0 && end.nano == 0) { "Sub-second event times cannot be preserved" }
    val alarms = reminders ?: event.reminderMillis.orEmpty().map {
        val difference = start.toInstant().toEpochMilli() - it
        require(difference >= 0 && difference % 60000 == 0L && difference / 60000 <= Int.MAX_VALUE) {
            "This event has a reminder that cannot be preserved"
        }
        (difference / 60000).toInt()
    }
    require(alarms.all { it >= 0 }) { "This event has an unsupported reminder" }
    return LocalEvent(UUID.randomUUID().toString(), "", event.title, start.toLocalDate(),
        start.hour * 60 + start.minute, end.hour * 60 + end.minute, event.isAllDay,
        event.location, event.description, event.tag, "", alarms.distinct(),
        endDate = if (event.isAllDay) end.toLocalDate().minusDays(1) else end.toLocalDate(),
        startSecond = start.second, endSecond = end.second).also {
            it.validateTiming()
            require(event.isAllDay || (it.startAt().atZone(zone).toInstant() == start.toInstant() &&
                it.endAt().atZone(zone).toInstant() == end.toInstant())) {
                "This event uses an ambiguous daylight-saving time that cannot be preserved"
            }
        }
}

internal class EventTransferFlow(
    private val activity: AppCompatActivity,
    private val google: GoogleCalendarRepository = GoogleCalendarRepository(activity),
    private val cloud: ICloudAccount = ICloudAccount.get(activity),
    private val changed: () -> Unit = {}
) {
    private val local = LocalCalendarStore.get(activity)
    private data class Prepared(
        val occurrence: LocalEvent,
        val series: LocalEvent?,
        val recurring: Boolean,
        val deleteOccurrence: (() -> Boolean)?,
        val deleteSeries: (() -> Boolean)?,
        val keepReason: String,
        val source: CalendarSource
    )

    fun share(event: CalendarEvent, export: () -> Unit, text: () -> Unit) {
        activity.lifecycleScope.launch {
            val warnings = mutableListOf<String>()
            val targets = try {
                withContext(Dispatchers.IO) { destinations(event) { warnings.add(it) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify("Copy destinations could not be loaded. Export and text sharing are still available.")
                Log.w("EventTransfer", "Destination discovery failed")
                emptyList()
            }
            if (warnings.isNotEmpty()) notify(warnings.joinToString("\n"))
            val groups = targets.groupBy { it.source }.entries.toList()
            val labels = listOf("Export .ics", "Share text") +
                groups.map { "Copy / convert to ${sourceName(it.key)}" }
            AlertDialog.Builder(activity).setTitle("Share event")
                .setItems(labels.toTypedArray()) { _, choice ->
                    when (choice) {
                        0 -> export()
                        1 -> text()
                        else -> {
                            val calendars = groups[choice - 2].value
                            if (calendars.size == 1) prepare(event, calendars.single())
                            else AlertDialog.Builder(activity).setTitle("Destination calendar")
                                .setItems(calendars.map { it.name }.toTypedArray()) { _, index ->
                                    prepare(event, calendars[index])
                                }.setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
                        }
                    }
                }.setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
        }
    }

    internal fun destinations(event: CalendarEvent, warning: (String) -> Unit = { throw IOException(it) }): List<TransferDestination> = buildList {
        if (event.source != CalendarSource.LOCAL)
            local.calendars().forEach { add(TransferDestination(CalendarSource.LOCAL, it.id, it.name)) }
        if (event.source != CalendarSource.GOOGLE && GoogleSettings.enabled(activity) && GoogleSettings.connected(activity)) {
            try {
                val generation = GoogleSettings.generation(activity)
                val calendars = google.cachedCalendars().ifEmpty { google.calendars() }
                GoogleSettings.ifCurrent(activity, generation) {
                    calendars.filter { !it.isReadOnly && GoogleSettings.calendarEnabled(activity, it.id) }
                        .forEach { add(TransferDestination(CalendarSource.GOOGLE, it.id, it.name, generation)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("EventTransfer", googleFailureDescription(e))
                warning("Google destinations could not be checked; refresh Manage feeds.")
            }
        }
        if (event.source != CalendarSource.ICLOUD) {
            try {
                cloud.state()?.let { state ->
                    state.selected?.takeIf { it.writable }?.let {
                        add(TransferDestination(CalendarSource.ICLOUD, state.calendarId, it.name))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("EventTransfer", "Could not check iCloud destination")
                warning("iCloud destination could not be checked; refresh Manage feeds.")
            }
        }
    }

    private fun prepare(event: CalendarEvent, target: TransferDestination) {
        activity.lifecycleScope.launch {
            try {
                val original = withContext(Dispatchers.IO) { source(event) }
                val series = original.series?.takeUnless {
                    target.source == CalendarSource.ICLOUD && it.excludedDates.isNotEmpty()
                }
                if (original.recurring && series != null) {
                    AlertDialog.Builder(activity).setTitle("Copy recurring event")
                        .setItems(arrayOf("This occurrence", "Entire series")) { _, choice ->
                            confirm(target, original, if (choice == 1) series else original.occurrence, choice == 1)
                        }.setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
                } else confirm(target, original, original.occurrence, false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify("Could not prepare event: ${safeFailure(e)}")
            }
        }
    }

    private fun source(event: CalendarEvent): Prepared = when (event.source) {
        CalendarSource.LOCAL -> {
            val saved = local.events().firstOrNull { it.id == event.eventId && it.calendarId == event.calendarId }
                ?: throw IOException("The saved event no longer exists")
            val date = LocalDate.parse(event.occurrenceDateKey)
            check(localOccurrences(saved, date, date).isNotEmpty()) { "This occurrence no longer exists" }
            Prepared(IcsExport.occurrence(saved, date), saved, saved.recurrence.isNotEmpty(),
                { local.deleteExportedSelections(listOf(ExportedLocalEvent(saved,
                    if (saved.recurrence.isEmpty()) null else date))); true },
                { local.deleteExportedSelections(listOf(ExportedLocalEvent(saved, null))); true }, "", event.source)
        }
        CalendarSource.ICLOUD -> {
            val state = cloud.state() ?: throw IOException("iCloud is disconnected")
            check(state.calendarId == event.calendarId) { "The selected iCloud calendar changed" }
            val record = state.events.firstOrNull { it.id == event.eventId }
                ?: throw IOException("The iCloud event no longer exists")
            require(record.localData.orEmpty().lineSequence().none {
                it.startsWith("ATTENDEE:", true) || it.startsWith("ATTENDEE;", true) ||
                    it.startsWith("ORGANIZER:", true) || it.startsWith("ORGANIZER;", true)
            }) { "Meeting invitations cannot be safely converted" }
            val day = LocalDate.parse(event.dateKey)
            val current = cloud.display(state, day, day).events.firstOrNull {
                it.eventId == event.eventId && it.occurrenceDateKey == event.occurrenceDateKey
            } ?: throw IOException("This occurrence no longer exists; refresh the calendar")
            val edit = try {
                cloud.editable(event.eventId)
            } catch (e: IOException) {
                Log.i("EventTransfer", "iCloud editor cannot safely represent the full event; copying occurrence only")
                null
            } catch (e: IllegalArgumentException) {
                Log.i("EventTransfer", "iCloud editor cannot safely represent the full event; copying occurrence only")
                null
            }
            check(edit == null || edit.snapshot == record.localData) { "The iCloud event changed; reopen it before copying" }
            val canDelete = edit != null && state.selected?.writable == true && record.error == null && !current.isReadOnly
            val delete: (() -> Boolean)? = if (canDelete) ({
                cloud.deleteEvent(edit)
                cloud.sync()
                val after = cloud.state()
                after?.calendarId == state.calendarId && after.events.none { it.id == event.eventId }
            }) else null
            Prepared(transferOccurrence(current), edit?.original?.event, current.isRecurring,
                if (current.isRecurring) null else delete, delete,
                if (current.isRecurring) "The original iCloud series was kept; deleting just one occurrence is not supported."
                else "The original was kept because it cannot be safely deleted.", event.source)
        }
        CalendarSource.GOOGLE -> googleSource(event)
        else -> Prepared(transferOccurrence(event), null, event.isRecurring, null, null,
            "Read-only feed originals are always kept.", event.source)
    }

    private fun googleSource(event: CalendarEvent): Prepared {
        val generation = GoogleSettings.generation(activity)
        val url = googleEventUrl(event.calendarId, event.eventId)
        val data = google.request(url, expectedGeneration = generation)
        check(data.optString("id") == event.eventId && data.optString("status") != "cancelled") {
            "The Google event changed; refresh the calendar"
        }
        require(data.optJSONArray("attendees").let { it == null || it.length() == 0 } &&
            !data.has("conferenceData") && data.optJSONArray("attachments").let { it == null || it.length() == 0 } &&
            data.optString("eventType", "default") == "default") {
            "Invitations, attachments and special Google events cannot be safely converted"
        }
        require(data.optString("visibility", "default") == "default") {
            "This event has privacy settings that another calendar type cannot preserve"
        }
        val reminderData = data.optJSONObject("reminders") ?: throw IOException("Google reminder settings are unavailable")
        val alarms = if (reminderData.optBoolean("useDefault", false)) {
            google.request("https://www.googleapis.com/calendar/v3/users/me/calendarList/${Uri.encode(event.calendarId)}",
                expectedGeneration = generation).optJSONArray("defaultReminders") ?: JSONArray()
        } else reminderData.optJSONArray("overrides") ?: JSONArray()
        val minutes = (0 until alarms.length()).map {
            val alarm = alarms.getJSONObject(it)
            require(alarm.optString("method") == "popup") { "Email reminders cannot be preserved in another calendar type" }
            alarm.getInt("minutes").also { value -> require(value >= 0) { "Unsupported Google reminder" } }
        }
        val current = google.parseEvent(data, event.calendarId, event.calendarName, event.calendarColor, event.isReadOnly)
        val etag = data.optString("etag")
        val delete: (() -> Boolean)? = if (!event.isReadOnly && etag.isNotBlank() && !data.has("recurrence")) ({
            google.request(url, method = "DELETE", ifMatch = etag, expectedGeneration = generation)
            true
        }) else null
        return Prepared(transferOccurrence(current, minutes), null, current.isRecurring, delete, null,
            "The original was kept because a safe conditional deletion is unavailable.", event.source)
    }

    private fun confirm(target: TransferDestination, original: Prepared, event: LocalEvent, entire: Boolean) {
        val delete = if (entire) original.deleteSeries else original.deleteOccurrence
        AlertDialog.Builder(activity).setTitle("Copy to ${target.name}?")
            .setMessage(buildString {
                append(if (entire) "Copy the entire series as an independent event?" else "Copy this event occurrence as an independent event?")
                if (original.recurring && !entire) append("\nOnly this occurrence will be copied. Entire series are offered only when recurrence and exceptions can be safely preserved.")
                append("\nThe destination calendar controls visibility.")
                append(if (delete != null) "\nAfter a confirmed copy, choose Delete or Keep for the original."
                    else "\n${original.keepReason}")
            }).setPositiveButton("Copy") { _, _ -> send(target, event, delete, original.keepReason, entire, original.source) }
            .setNegativeButton("Cancel", null).create().showWithDpadFocusHighlight()
    }

    internal fun copy(target: TransferDestination, event: LocalEvent) {
        val fresh = event.copy(id = UUID.randomUUID().toString(), calendarId = target.id)
        when (target.source) {
            CalendarSource.LOCAL -> {
                local.importEvents(listOf(fresh))
                check(local.events().any { it == fresh }) { "Device copy was not confirmed" }
            }
            CalendarSource.GOOGLE -> {
                check(GoogleSettings.generation(activity) == target.generation) { "Google settings changed; choose the destination again" }
                check(google.calendars().any { it.id == target.id && !it.isReadOnly &&
                    GoogleSettings.calendarEnabled(activity, it.id) }) { "The destination is no longer writable or enabled" }
                val result = google.request(
                    "https://www.googleapis.com/calendar/v3/calendars/${Uri.encode(target.id)}/events",
                    GoogleExport.local(fresh, null), expectedGeneration = target.generation)
                check(result.optString("id").isNotBlank()) { "Google did not confirm the copied event" }
            }
            CalendarSource.ICLOUD -> {
                val id = cloud.createEvent(fresh)
                cloud.sync()
                val state = cloud.state()
                val saved = state?.events?.firstOrNull { it.id == id }
                check(state?.calendarId == target.id && saved != null && saved.remoteUrl != null &&
                    !saved.etag.isNullOrBlank() && saved.serverData != null && saved.localData == saved.serverData &&
                    saved.error == null) { "iCloud copy is queued or uncertain; sync and check the destination before retrying" }
            }
            else -> throw IllegalArgumentException("This calendar type is read only")
        }
    }

    private fun send(target: TransferDestination, event: LocalEvent, delete: (() -> Boolean)?, keepReason: String,
                     entire: Boolean, source: CalendarSource) {
        activity.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { copy(target, event) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                changed()
                AlertDialog.Builder(activity).setTitle("Copy incomplete")
                    .setMessage("The original was kept. Check the destination before retrying: a queued or interrupted copy may still arrive.\n\n${safeFailure(e)}")
                    .setPositiveButton("OK", null).create().showWithDpadFocusHighlight()
                return@launch
            }
            changed()
            val reminderWarning = withContext(Dispatchers.IO) { updateReminders(target.source) }
            if (delete == null) {
                AlertDialog.Builder(activity).setTitle("Event copied")
                    .setMessage("$keepReason$reminderWarning").setPositiveButton("OK", null).create().showWithDpadFocusHighlight()
            } else AlertDialog.Builder(activity).setTitle("Delete original?")
                .setMessage("Copy confirmed. Check the destination before deleting.${if (entire) "\nThe entire original series will be deleted." else ""}$reminderWarning")
                .setPositiveButton("Delete") { _, _ ->
                    activity.lifecycleScope.launch {
                        try {
                            val removed = withContext(Dispatchers.IO) { delete() }
                            changed()
                            val warning = withContext(Dispatchers.IO) { updateReminders(source) }
                            notify(if (removed) "Original deleted$warning" else "iCloud deletion is queued or needs attention; sync and check Accounts > iCloud")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            changed()
                            notify("Original deletion was not confirmed: ${safeFailure(e)}. The copy was kept.")
                        }
                    }
                }.setNegativeButton("Keep", null).create().showWithDpadFocusHighlight()
        }
    }

    private fun updateReminders(source: CalendarSource): String = try {
        when (source) {
            CalendarSource.LOCAL -> LocalReminders.enqueue(activity)
            CalendarSource.GOOGLE -> if (GoogleSettings.enabled(activity) && GoogleSettings.connected(activity))
                GoogleReminders.reschedule(activity, google)
            CalendarSource.ICLOUD -> cloud.refreshDisplayCache()
            else -> Unit
        }
        ""
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("EventTransfer", "Could not refresh reminders after transfer")
        "\nCopy/deletion succeeded, but reminders could not be refreshed; sync again."
    }

    private fun safeFailure(e: Exception): String = when (e) {
        is ICloudSyncFailure -> e.safeDescription
        is IllegalArgumentException, is IllegalStateException -> e.message ?: "The event or account changed; reopen it"
        else -> "Check the network and account permissions, then refresh the calendars"
    }

    private fun notify(message: String) = Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    private fun sourceName(source: CalendarSource) = when (source) {
        CalendarSource.LOCAL -> "Device"
        CalendarSource.GOOGLE -> "Google"
        CalendarSource.ICLOUD -> "iCloud"
        else -> throw IllegalArgumentException("Read-only destination")
    }
    private fun googleEventUrl(calendar: String, event: String) =
        "https://www.googleapis.com/calendar/v3/calendars/${Uri.encode(calendar)}/events/${Uri.encode(event)}"
}
