package com.evdeman.flip2calendar

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

internal object IcsExport {
    private val dateFormat = DateTimeFormatter.BASIC_ISO_DATE
    private val localDateTime = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val utcDateTime = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

    fun local(calendarName: String, events: List<LocalEvent>, timestamp: Instant = Instant.now()): String {
        val lines = mutableListOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//flipcal2//EN",
            "CALSCALE:GREGORIAN", "X-WR-CALNAME:${escape(calendarName)}")
        for (event in events) {
            event.validateTiming()
            lines += "BEGIN:VEVENT"
            lines += "UID:${escape(event.id)}@flipcal2.local"
            lines += "DTSTAMP:${utcDateTime.format(timestamp)}"
            if (event.allDay) {
                lines += "DTSTART;VALUE=DATE:${dateFormat.format(event.date)}"
                lines += "DTEND;VALUE=DATE:${dateFormat.format(event.endDate.plusDays(1))}"
            } else {
                lines += "DTSTART:${localDateTime.format(event.startAt())}"
                lines += "DTEND:${localDateTime.format(event.endAt())}"
            }
            if (event.recurrence.isNotEmpty()) lines += "RRULE:FREQ=${event.recurrence}"
            for (excluded in event.excludedDates.sorted()) {
                lines += if (event.allDay) "EXDATE;VALUE=DATE:${dateFormat.format(excluded)}"
                    else "EXDATE:${localDateTime.format(event.startAt(excluded))}"
            }
            lines += "SUMMARY:${escape(EmojiTags.title(event.title, event.tag))}"
            if (event.tag.isNotEmpty()) lines += "X-FLIPCAL2-TITLE:${escape(event.title)}"
            if (event.location.isNotEmpty()) lines += "LOCATION:${escape(event.location)}"
            if (event.description.isNotEmpty()) lines += "DESCRIPTION:${escape(event.description)}"
            if (event.tag.isNotEmpty()) lines += "CATEGORIES:${escape(event.tag)}"
            for (minutes in event.reminders.distinct()) {
                require(minutes >= 0)
                lines += listOf("BEGIN:VALARM", "ACTION:DISPLAY", "DESCRIPTION:${escape(event.title)}",
                    "TRIGGER:${if (minutes == 0) "" else "-"}PT${minutes}M", "END:VALARM")
            }
            lines += "END:VEVENT"
        }
        lines += "END:VCALENDAR"
        return lines.joinToString("") { fold(it) + "\r\n" }
    }

    fun occurrence(event: LocalEvent, date: LocalDate): LocalEvent =
        event.copy(id = "${event.id}-$date", date = date, endDate = event.endAt(date).toLocalDate()
            .let { if (event.allDay) it.minusDays(1) else it }, recurrence = "", excludedDates = emptySet())

    fun external(event: CalendarEvent, timestamp: Instant = Instant.now()): String {
        val lines = mutableListOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//flipcal2//EN",
            "CALSCALE:GREGORIAN", "BEGIN:VEVENT",
            "UID:${reminderKey("${event.calendarId}\u0000${event.eventId}\u0000${event.dateKey}")}@flipcal2.local",
            "DTSTAMP:${utcDateTime.format(timestamp)}")
        if (event.isAllDay) {
            val date = LocalDate.parse(event.occurrenceDateKey)
            val end = event.allDayEndDate?.takeIf { it.isNotEmpty() }?.let(LocalDate::parse) ?: date.plusDays(1)
            lines += "DTSTART;VALUE=DATE:${dateFormat.format(date)}"
            lines += "DTEND;VALUE=DATE:${dateFormat.format(end)}"
        } else {
            val start = event.startMillis ?: throw IllegalStateException("Event start time is unavailable")
            lines += "DTSTART:${utcDateTime.format(Instant.ofEpochMilli(start))}"
            event.endMillis?.takeIf { it > start }?.let {
                lines += "DTEND:${utcDateTime.format(Instant.ofEpochMilli(it))}"
            }
        }
        lines += "SUMMARY:${escape(EmojiTags.title(event.title, event.tag))}"
        if (event.tag.isNotEmpty()) lines += "X-FLIPCAL2-TITLE:${escape(event.title)}"
        if (event.location.isNotEmpty()) lines += "LOCATION:${escape(event.location)}"
        if (event.description.isNotEmpty()) lines += "DESCRIPTION:${escape(event.description)}"
        if (event.tag.isNotEmpty()) lines += "CATEGORIES:${escape(event.tag)}"
        for (alarm in event.reminderMillis.orEmpty().distinct()) {
            lines += listOf("BEGIN:VALARM", "ACTION:DISPLAY", "DESCRIPTION:${escape(event.title)}",
                "TRIGGER;VALUE=DATE-TIME:${utcDateTime.format(Instant.ofEpochMilli(alarm))}", "END:VALARM")
        }
        lines += listOf("END:VEVENT", "END:VCALENDAR")
        return lines.joinToString("") { fold(it) + "\r\n" }
    }

    private fun escape(value: String): String = value.replace("\\", "\\\\")
        .replace("\r\n", "\n").replace('\r', '\n').replace("\n", "\\n")
        .replace(",", "\\,").replace(";", "\\;")

    private fun fold(line: String): String {
        val result = StringBuilder()
        var bytes = 0
        var index = 0
        while (index < line.length) {
            val codePoint = line.codePointAt(index)
            val value = String(Character.toChars(codePoint))
            val size = value.toByteArray(Charsets.UTF_8).size
            if (bytes + size > 75) {
                result.append("\r\n ")
                bytes = 1
            }
            result.append(value)
            bytes += size
            index += Character.charCount(codePoint)
        }
        return result.toString()
    }
}
