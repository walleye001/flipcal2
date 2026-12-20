package com.evdeman.flip2calendar

import net.fortuna.ical4j.data.CalendarParserFactory
import net.fortuna.ical4j.data.ContentHandler
import net.fortuna.ical4j.data.ParserException
import net.fortuna.ical4j.data.UnfoldingReader
import net.fortuna.ical4j.model.Period
import net.fortuna.ical4j.model.Property
import net.fortuna.ical4j.model.component.CalendarComponent
import net.fortuna.ical4j.model.component.VEvent
import net.fortuna.ical4j.model.property.DateProperty
import net.fortuna.ical4j.model.property.RDate
import java.io.IOException
import java.io.StringReader
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.DateTimeException
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.Temporal
import java.util.Locale

internal data class ICloudOccurrence(
    val start: Temporal,
    val end: Temporal,
    val title: String,
    val location: String,
    val description: String,
    val recurring: Boolean
)

internal class ICloudPreparedEvent(
    private val data: String,
    private val simple: List<ICloudOccurrence>?,
    private val uid: String?,
    private val zone: ZoneId
) {
    private val parsed by lazy {
        ICloudEventReader.rejectExplicitGapTimes(data, zone)
        ICalendarCodec.parse(data)
    }
    private val editable = mutableMapOf<Pair<String, String>, EditableICloudEvent?>()

    fun read(from: LocalDate, through: LocalDate, zone: ZoneId): List<ICloudOccurrence> =
        simple?.filter { ICloudEventReader.overlaps(it, from, through, zone) }
            ?: ICloudEventReader.readValidated(parsed, from, through, zone)

    fun editable(eventId: String, calendarId: String): EditableICloudEvent? =
        (eventId to calendarId).let { key ->
            if (!editable.containsKey(key)) editable[key] = try {
                if (simple != null) ICalendarCodec.importEditable(data, eventId, calendarId, requireNotNull(uid))
                else ICalendarCodec.readEditable(data, eventId, calendarId, parsed)
            } catch (_: IOException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
            editable[key]
        }

    fun reminderTimes(occurrence: ICloudOccurrence, zone: ZoneId): List<Long>? =
        if (simple != null) null else iCloudReminderTimes(parsed, occurrence, zone)
}

internal object ICloudEventReader {
    private val basicDate = DateTimeFormatter.ofPattern("uuuuMMdd").withResolverStyle(ResolverStyle.STRICT)
    private val basicTime = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss").withResolverStyle(ResolverStyle.STRICT)
    private val simpleDate = Regex("\\d{8}(T\\d{6}Z?)?")
    private val simpleProperties = setOf("UID", "DTSTART", "DTEND", "SUMMARY", "LOCATION", "DESCRIPTION",
        "STATUS", "DTSTAMP", "CREATED", "LAST-MODIFIED", "SEQUENCE", "TRANSP", "CLASS")

    // The streaming parser avoids constructing the full recurrence model for ordinary events.
    fun prepare(data: String, zone: ZoneId): ICloudPreparedEvent {
        ICalendarCodec.ensureNoLogging()
        data class RawProperty(val name: String, val value: String, val parameters: Map<String, String>)
        val properties = mutableListOf<RawProperty>()
        var events = 0
        var nested = false
        var timezone = false
        var inEvent = false
        var depth = 0
        var eligible = true
        val handler = object : ContentHandler {
            private var name = ""
            private val parameters = mutableMapOf<String, String>()

            override fun startCalendar() = Unit
            override fun endCalendar() = Unit
            override fun startComponent(name: String) {
                if (inEvent) {
                    depth++
                    nested = true
                } else if (name.equals("VEVENT", true)) {
                    events++
                    inEvent = true
                    depth = 1
                } else if (name.equals("VTIMEZONE", true)) timezone = true
                else eligible = false
            }
            override fun endComponent(name: String) {
                if (inEvent) {
                    depth--
                    if (depth == 0) inEvent = false
                }
            }
            override fun startProperty(name: String) {
                this.name = name.uppercase(Locale.ROOT)
                parameters.clear()
            }
            override fun parameter(name: String, value: String) {
                if (parameters.put(name.uppercase(Locale.ROOT), value.removeSurrounding("\"")) != null) {
                    eligible = false
                }
            }
            override fun propertyValue(value: String) {
                if (inEvent && depth == 1) properties.add(RawProperty(name, value.trim { it <= ' ' }, parameters.toMap()))
                else if (!inEvent && name !in setOf("VERSION", "PRODID", "CALSCALE", "METHOD", "TZID",
                        "LAST-MODIFIED", "TZURL") && !name.startsWith("X-")) eligible = false
            }
            override fun endProperty(name: String) = Unit
        }
        try {
            UnfoldingReader(StringReader(data)).use { CalendarParserFactory.getInstance().get().parse(it, handler) }
        } catch (_: ParserException) {
            throw IOException("Invalid calendar resource")
        }
        if (!eligible || events != 1 || nested || properties.any {
                it.name !in simpleProperties && !it.name.startsWith("X-") ||
                    it.parameters.keys.any { parameter -> parameter !in setOf("TZID", "VALUE") }
            } || properties.groupBy { it.name }.any { (name, values) -> name in simpleProperties && values.size > 1 }) {
            return ICloudPreparedEvent(data, null, null, zone)
        }
        fun property(name: String) = properties.firstOrNull { it.name == name }
        fun date(property: RawProperty): Temporal {
            val value = property.value
            val type = property.parameters["VALUE"]
            require(type == null || type.equals("DATE", true) || type.equals("DATE-TIME", true)) {
                "Unsupported event date type"
            }
            val tzid = property.parameters["TZID"]
            if (type.equals("DATE", true) || value.length == 8) {
                require(tzid == null && !type.equals("DATE-TIME", true)) { "Invalid all-day event date" }
                return LocalDate.parse(value, basicDate)
            }
            val local = LocalDateTime.parse(value.removeSuffix("Z"), basicTime)
            if (value.endsWith("Z")) {
                require(tzid == null) { "UTC event has a time zone parameter" }
                return local.toInstant(java.time.ZoneOffset.UTC)
            }
            val actualZone = tzid?.let(ZoneId::of) ?: zone
            require(actualZone.rules.getValidOffsets(local).isNotEmpty()) {
                "An event time falls in a daylight-saving gap"
            }
            return if (tzid == null) local else local.atZone(actualZone)
        }
        val startProperty = property("DTSTART") ?: throw IOException("Event has no start")
        if (timezone || properties.any { it.name in setOf("DTSTART", "DTEND", "DTSTAMP", "CREATED",
                "LAST-MODIFIED") && !simpleDate.matches(it.value) }) {
            return ICloudPreparedEvent(data, null, null, zone)
        }
        try {
            val uid = property("UID")?.value?.takeIf { it.isNotBlank() } ?: throw IOException("Event has no UID")
            val start = date(startProperty)
            // Preserve ical4j's implicit duration, including its handling of an omitted VALUE parameter.
            val end = property("DTEND")?.let(::date) ?: if (
                startProperty.parameters["VALUE"].equals("DATE-TIME", true)) start else start.plus(1, ChronoUnit.DAYS)
            require(if (start is LocalDate && end is LocalDate) end > start
                else start !is LocalDate && end !is LocalDate && instant(end, zone) >= instant(start, zone)) {
                "Invalid event end"
            }
            require(ChronoUnit.DAYS.between(localDate(start, zone), localDate(end, zone)) <= 366) {
                "Event duration is too long to display"
            }
            for (name in listOf("DTSTAMP", "CREATED", "LAST-MODIFIED")) property(name)?.let { date(it) }
            property("SEQUENCE")?.let { require(it.value.toInt() >= 0) { "Invalid event sequence" } }
            if (properties.any { it.name in setOf("SUMMARY", "LOCATION", "DESCRIPTION") &&
                    it.parameters["VALUE"]?.equals("TEXT", true) == false }) {
                return ICloudPreparedEvent(data, null, null, zone)
            }
            fun text(name: String) = property(name)?.value?.let(ICalendarCodec::decodeText)
            val occurrence = ICloudOccurrence(start, end, text("SUMMARY") ?: "(No title)",
                text("LOCATION").orEmpty(), text("DESCRIPTION").orEmpty(), false)
            return ICloudPreparedEvent(data, if (property("STATUS")?.value.equals("CANCELLED", true))
                emptyList() else listOf(occurrence), uid, zone)
        } catch (_: DateTimeException) {
            throw IOException("Invalid event date and time")
        }
    }

    fun read(data: String, from: LocalDate, through: LocalDate, zone: ZoneId): List<ICloudOccurrence> {
        require(!through.isBefore(from) && ChronoUnit.DAYS.between(from, through) <= 366) {
            "Invalid calendar display range"
        }
        return readParsed(data, ICalendarCodec.parse(data), from, through, zone)
    }

    fun readParsed(data: String, calendar: net.fortuna.ical4j.model.Calendar,
                   from: LocalDate, through: LocalDate, zone: ZoneId): List<ICloudOccurrence> {
        rejectExplicitGapTimes(data, zone)
        return readValidated(calendar, from, through, zone)
    }

    internal fun readValidated(calendar: net.fortuna.ical4j.model.Calendar,
                              from: LocalDate, through: LocalDate, zone: ZoneId): List<ICloudOccurrence> {
        require(!through.isBefore(from) && ChronoUnit.DAYS.between(from, through) <= 366) {
            "Invalid calendar display range"
        }
        val events = calendar.getComponents<CalendarComponent>().filterIsInstance<VEvent>()
        require(events.isNotEmpty()) { "Calendar resource has no events" }
        fun property(event: VEvent, name: String): Property? {
            val matches = event.propertyList.all.filter { it.name == name }
            require(matches.size <= 1) { "Ambiguous calendar event property" }
            return matches.singleOrNull()
        }
        val master = events.filter { property(it, Property.RECURRENCE_ID) == null }.singleOrNull()
            ?: throw IOException("Calendar resource has no unique master event")
        val uid = property(master, Property.UID)?.value?.takeIf { it.isNotBlank() }
            ?: throw IOException("Calendar event has no UID")
        require(events.all { property(it, Property.UID)?.value == uid }) { "Calendar resource has multiple UIDs" }
        val masterStart = (property(master, Property.DTSTART) as? DateProperty<*>)?.date
            ?: throw IOException("Event has no start")
        val recurring = master.propertyList.all.any { it.name == Property.RRULE || it.name == Property.RDATE } ||
            events.size > 1

        for (event in events) {
            require(event.propertyList.all.count { it.name == Property.RRULE } <= 1) {
                "Ambiguous recurrence rules"
            }
            for (p in event.propertyList.all) {
                p.parameterList.all.filter { it.name.equals("TZID", true) }.forEach {
                    try {
                        ZoneId.of(it.value)
                    } catch (_: java.time.DateTimeException) {
                        throw IOException("Unsupported calendar time zone")
                    }
                }
                if (p.name == Property.RECURRENCE_ID && p.parameterList.all.any { it.name.equals("RANGE", true) }) {
                    throw IOException("This recurrence exception is not supported")
                }
                if (p.name == Property.RRULE) {
                    val parts = p.value.uppercase().split(';')
                    require(parts.any { it in setOf("FREQ=DAILY", "FREQ=WEEKLY", "FREQ=MONTHLY", "FREQ=YEARLY") } &&
                        parts.none { it.startsWith("BYSECOND=") || it.startsWith("BYMINUTE=") ||
                            it.startsWith("BYHOUR=") }) { "This recurrence frequency is not supported" }
                }
            }
        }
        val overrides = mutableMapOf<String, VEvent>()
        events.filter { it !== master }.forEach { event ->
            val recurrence = property(event, Property.RECURRENCE_ID) as? DateProperty<*>
                ?: throw IOException("Invalid recurrence exception")
            require((recurrence.date is LocalDate) == (masterStart is LocalDate)) {
                "Recurrence exception has an incompatible date type"
            }
            require(event.propertyList.all.none {
                it.name == Property.RRULE || it.name == Property.RDATE || it.name == Property.EXDATE
            }) { "Recurrence exception has its own recurrence rules" }
            require(overrides.put(key(recurrence.date, zone), event) == null) { "Duplicate recurrence exception" }
        }

        fun occurrences(event: VEvent): List<ICloudOccurrence> {
            if (property(event, Property.STATUS)?.value.equals("CANCELLED", true)) return emptyList()
            val start = (property(event, Property.DTSTART) as? DateProperty<*>)?.date
                ?: throw IOException("Event has no start")
            if (property(event, Property.RRULE) != null) rejectGapRecurrence(start, through, zone)
            val end = event.getEndDate<Temporal>(true).orElseThrow { IOException("Event has no end") }.date
            require(if (start is LocalDate && end is LocalDate) end > start
                else start !is LocalDate && end !is LocalDate && instant(end, zone) >= instant(start, zone)) {
                "Invalid event end"
            }
            val additionalDurations = event.propertyList.all.filterIsInstance<RDate<*>>().flatMap { rdate ->
                rdate.periods.orElse(emptySet()).map { period ->
                    val periodStart = period.start
                    val periodEnd = period.end
                    require(instant(periodEnd, zone) > instant(periodStart, zone)) { "Invalid recurrence period" }
                    ChronoUnit.DAYS.between(localDate(periodStart, zone), localDate(periodEnd, zone))
                }
            }
            val duration = (additionalDurations + ChronoUnit.DAYS.between(
                localDate(start, zone), localDate(end, zone))).maxOrNull()!!.coerceAtLeast(0)
            require(duration <= 366) { "Event duration is too long to display" }
            val range = range(start, from.minusDays(duration + 1), through.plusDays(1), zone)
            val title = property(event, Property.SUMMARY)?.value ?: property(master, Property.SUMMARY)?.value ?: "(No title)"
            val location = property(event, Property.LOCATION)?.value ?: property(master, Property.LOCATION)?.value.orEmpty()
            val description = property(event, Property.DESCRIPTION)?.value ?: property(master, Property.DESCRIPTION)?.value.orEmpty()
            val instances = if (event.propertyList.all.none { it.name in setOf(
                Property.RRULE, Property.RDATE, Property.EXDATE, Property.EXRULE) }) {
                listOf(ICloudOccurrence(start, end, title, location, description, recurring))
            } else event.calculateRecurrenceSet<Temporal>(range).map {
                ICloudOccurrence(it.start, it.end, title, location, description, recurring)
            }
            return instances.filter { overlaps(it, from, through, zone) }
        }
        val ordinary = occurrences(master).filter { key(it.start, zone) !in overrides }
        return ordinary + overrides.values.flatMap(::occurrences)
    }

    private fun key(value: Temporal, zone: ZoneId): String = when (value) {
        is LocalDate -> "D:$value"
        else -> "T:${instant(value, zone)}"
    }

    internal fun instant(value: Temporal, zone: ZoneId): Instant = when (value) {
        is Instant -> value
        is ZonedDateTime -> value.toInstant()
        is OffsetDateTime -> value.toInstant()
        is LocalDateTime -> value.atZone(zone).toInstant()
        else -> throw IOException("Unsupported event date and time")
    }

    internal fun localDate(value: Temporal, zone: ZoneId): LocalDate =
        if (value is LocalDate) value else instant(value, zone).atZone(zone).toLocalDate()

    internal fun overlaps(occurrence: ICloudOccurrence, from: LocalDate, through: LocalDate, zone: ZoneId): Boolean {
        val first = localDate(occurrence.start, zone)
        val last = if (occurrence.end is LocalDate) occurrence.end.minusDays(1)
            else if (key(occurrence.start, zone) == key(occurrence.end, zone)) first
            else localDate(occurrence.end.minus(1, ChronoUnit.NANOS), zone)
        return first <= through && last >= from
    }

    internal fun rejectExplicitGapTimes(data: String, displayZone: ZoneId) {
        val dateTimeFormat = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss").withResolverStyle(ResolverStyle.STRICT)
        val localDateTime = Regex("\\d{8}T\\d{6}")
        val dateProperties = setOf("DTSTART", "DTEND", "RECURRENCE-ID", "RDATE", "EXDATE")
        val handler = object : ContentHandler {
            var eventDepth = 0
            var property = ""
            var timeZone: String? = null

            override fun startCalendar() = Unit
            override fun endCalendar() = Unit
            override fun startComponent(name: String) {
                if (eventDepth > 0) eventDepth++ else if (name.equals("VEVENT", true)) eventDepth = 1
            }
            override fun endComponent(name: String) {
                if (eventDepth > 0) eventDepth--
            }
            override fun startProperty(name: String) {
                property = name.uppercase()
                timeZone = null
            }
            override fun parameter(name: String, value: String) {
                if (name.equals("TZID", true)) timeZone = value.removeSurrounding("\"")
            }
            override fun propertyValue(value: String) {
                if (eventDepth != 1 || property !in dateProperties) return
                val zone = try {
                    timeZone?.let(ZoneId::of) ?: displayZone
                } catch (_: java.time.DateTimeException) {
                    throw IOException("Unsupported calendar time zone")
                }
                value.split(',', '/').filter { localDateTime.matches(it) }.forEach {
                    val local = try {
                        LocalDateTime.parse(it, dateTimeFormat)
                    } catch (_: java.time.DateTimeException) {
                        throw IOException("Invalid event date and time")
                    }
                    if (zone.rules.getValidOffsets(local).isEmpty()) {
                        throw IOException("An event time falls in a daylight-saving gap")
                    }
                }
            }
            override fun endProperty(name: String) = Unit
        }
        try {
            UnfoldingReader(StringReader(data)).use { CalendarParserFactory.getInstance().get().parse(it, handler) }
        } catch (_: ParserException) {
            throw IOException("Invalid calendar resource")
        }
    }

    private fun rejectGapRecurrence(start: Temporal, through: LocalDate, displayZone: ZoneId) {
        val zoned = when (start) {
            is ZonedDateTime -> start
            is LocalDateTime -> start.atZone(displayZone)
            else -> return
        }
        val zone = zoned.zone
        val until = through.plusDays(2).atStartOfDay(displayZone).toInstant()
        var transition = zone.rules.nextTransition(zoned.toInstant().minusNanos(1))
        while (transition != null && transition.instant < until) {
            if (transition.isGap) {
                val candidate = transition.dateTimeBefore.toLocalDate().atTime(zoned.toLocalTime())
                if (!candidate.isBefore(transition.dateTimeBefore) && candidate.isBefore(transition.dateTimeAfter)) {
                    throw IOException("A recurring event crosses a daylight-saving gap")
                }
            }
            transition = zone.rules.nextTransition(transition.instant.plusNanos(1))
        }
    }

    private fun range(value: Temporal, from: LocalDate, until: LocalDate, zone: ZoneId): Period<out Temporal> =
        when (value) {
            is LocalDate -> Period(from, until)
            is LocalDateTime -> Period(from.atStartOfDay(), until.atStartOfDay())
            is Instant -> Period(from.atStartOfDay(zone).toInstant(), until.atStartOfDay(zone).toInstant())
            is ZonedDateTime -> Period(from.atStartOfDay(zone).withZoneSameInstant(value.zone),
                until.atStartOfDay(zone).withZoneSameInstant(value.zone))
            is OffsetDateTime -> Period(from.atStartOfDay(zone).toOffsetDateTime(),
                until.atStartOfDay(zone).toOffsetDateTime())
            else -> throw IOException("Unsupported event date and time")
        }
}
