package com.walleye001.flipcal2

import net.fortuna.ical4j.data.CalendarParserFactory
import net.fortuna.ical4j.data.CalendarOutputter
import net.fortuna.ical4j.data.ContentHandlerContext
import net.fortuna.ical4j.data.DefaultContentHandler
import net.fortuna.ical4j.data.ParserException
import net.fortuna.ical4j.data.UnfoldingReader
import net.fortuna.ical4j.model.Encodable
import net.fortuna.ical4j.model.Parameter
import net.fortuna.ical4j.model.ParameterList
import net.fortuna.ical4j.model.Property
import net.fortuna.ical4j.model.PropertyBuilder
import net.fortuna.ical4j.model.PropertyFactory
import net.fortuna.ical4j.model.TextList
import net.fortuna.ical4j.model.TimeZoneRegistry
import net.fortuna.ical4j.model.TimeZoneRegistryFactory
import net.fortuna.ical4j.model.component.VAlarm
import net.fortuna.ical4j.model.component.CalendarComponent
import net.fortuna.ical4j.model.component.Observance
import net.fortuna.ical4j.model.component.VEvent
import net.fortuna.ical4j.model.component.VTimeZone
import net.fortuna.ical4j.model.parameter.TzId
import net.fortuna.ical4j.model.property.Action
import net.fortuna.ical4j.model.property.Categories
import net.fortuna.ical4j.model.property.Description
import net.fortuna.ical4j.model.property.DtEnd
import net.fortuna.ical4j.model.property.DtStart
import net.fortuna.ical4j.model.property.DateListProperty
import net.fortuna.ical4j.model.property.DateProperty
import net.fortuna.ical4j.model.property.Location
import net.fortuna.ical4j.model.property.ProdId
import net.fortuna.ical4j.model.property.RRule
import net.fortuna.ical4j.model.property.RequestStatus
import net.fortuna.ical4j.model.property.Resources
import net.fortuna.ical4j.model.property.Summary
import net.fortuna.ical4j.model.property.Uid
import net.fortuna.ical4j.model.property.UtcProperty
import net.fortuna.ical4j.model.property.Version
import net.fortuna.ical4j.model.property.XProperty
import net.fortuna.ical4j.util.CompatibilityHints
import org.slf4j.LoggerFactory
import org.slf4j.helpers.NOPLoggerFactory
import java.io.IOException
import java.io.StringReader
import java.io.StringWriter
import java.time.Duration
import java.time.ZoneId
import java.time.temporal.Temporal
import java.util.Locale

internal data class ICalendarTextChanges(
    val summary: String? = null,
    val location: String? = null,
    val description: String? = null
)

internal data class EditableICloudEvent(val uid: String, val event: LocalEvent)

internal object ICalendarCodec {
    private val handlerContext by lazy {
        val defaults = ContentHandlerContext()
        val properties = defaults.propertyFactorySupplier.get().toList()
        val parameters = defaults.parameterFactorySupplier.get().toList()
        val components = defaults.componentFactorySupplier.get().toList()
        defaults.withPropertyFactorySupplier { properties }
            .withParameterFactorySupplier { parameters }
            .withComponentFactorySupplier { components }
    }

    fun create(event: LocalEvent, uid: String, zone: ZoneId = ZoneId.systemDefault()): String {
        require(uid.matches(Regex("[A-Za-z0-9._-]{1,128}"))) { "Invalid event UID" }
        require(event.title.isNotBlank()) { "An event title is required" }
        require(event.recurrence in setOf("", "WEEKLY", "MONTHLY", "YEARLY")) { "Unsupported recurrence" }
        require(event.excludedDates.isEmpty()) { "A new event cannot have excluded occurrences" }
        require(event.reminders.all { it in 0..40320 }) { "Invalid event reminder" }
        validateTiming(event)
        ensureNoLogging()

        fun dateTime(local: java.time.LocalDateTime): Temporal {
            val offsets = zone.rules.getValidOffsets(local)
            require(offsets.size == 1) { "The selected time is ambiguous or does not exist in this time zone" }
            val zoned = local.atZone(zone)
            return if (zone.rules.isFixedOffset && offsets.single().totalSeconds == 0) zoned.toInstant() else zoned
        }

        val start: Temporal = if (event.allDay) event.date else dateTime(event.startAt())
        val end: Temporal = if (event.allDay) event.endDate.plusDays(1) else dateTime(event.endAt())
        val component = VEvent(start, end, EmojiTags.title(event.title, event.tag))
        fun add(property: Property) {
            component.propertyList = component.propertyList.add(property)
        }
        add(Uid(uid))
        if (event.location.isNotEmpty()) add(Location(event.location))
        if (event.description.isNotEmpty()) add(Description(event.description))
        if (event.tag.isNotEmpty()) {
            add(Categories(TextList(listOf(event.tag))))
            add(XProperty("X-FLIPCAL2-TITLE", event.title))
        }
        if (event.recurrence.isNotEmpty()) add(RRule<Temporal>("FREQ=${event.recurrence}"))
        for (minutes in event.reminders.distinct()) {
            val alarm = VAlarm(Duration.ofMinutes(-minutes.toLong()))
            alarm.propertyList = alarm.propertyList.add(Action(Action.VALUE_DISPLAY)).add(Description(event.title))
            component.componentList = component.componentList.add(alarm)
        }
        val calendar = net.fortuna.ical4j.model.Calendar()
        calendar.propertyList = calendar.propertyList.add(ProdId("-//flipcal2//EN"))
            .add(Version().apply { value = Version.VALUE_2_0 })
        if (!event.allDay && zone.id != "UTC" && zone.id != "Z") {
            // The library's timezone loader uses its incompatible default CalendarBuilder.
            val resource = ICalendarCodec::class.java.classLoader?.getResourceAsStream("zoneinfo/${zone.id}.ics")
                ?: throw IOException("The event time zone is unavailable")
            val timezone = resource.bufferedReader(Charsets.UTF_8).use { parse(it.readText()) }
                .getComponents<CalendarComponent>().filterIsInstance<VTimeZone>().singleOrNull()
                ?: throw IOException("The event time zone is unavailable")
            calendar.componentList = calendar.componentList.add(timezone)
        }
        calendar.componentList = calendar.componentList.add(component)
        return serialize(calendar)
    }

    fun updateMasterText(data: String, uid: String, changes: ICalendarTextChanges): String {
        require(uid.isNotBlank()) { "An event UID is required" }
        val calendar = parse(data)
        val event = master(calendar, uid)
        require(event.propertyList.all.none { it.name == Property.ATTENDEE || it.name == Property.ORGANIZER }) {
            "Meeting invitations cannot be edited safely"
        }
        changeText(event, Property.SUMMARY, changes.summary, ::Summary)
        changeText(event, Property.LOCATION, changes.location, ::Location)
        changeText(event, Property.DESCRIPTION, changes.description, ::Description)
        return serialize(calendar)
    }

    fun readEditable(data: String, eventId: String, calendarId: String,
                     calendar: net.fortuna.ical4j.model.Calendar = parse(data)): EditableICloudEvent {
        val events = calendar.getComponents<CalendarComponent>().filterIsInstance<VEvent>()
        require(events.size == 1) { "Events with recurrence exceptions cannot be edited safely" }
        val properties = events.single().propertyList.all
        require(properties.none { it.name == Property.ATTENDEE || it.name == Property.ORGANIZER }) {
            "Meeting invitations cannot be edited safely"
        }
        val singletonProperties = setOf(Property.UID, Property.DTSTART, Property.DTEND, Property.SUMMARY,
            Property.LOCATION, Property.DESCRIPTION, Property.RRULE, Property.CATEGORIES)
        require(singletonProperties.all { name -> properties.count { it.name == name } <= 1 }) {
            "Calendar event properties are ambiguous"
        }
        val ids = properties.filter { it.name == Property.UID }
        require(ids.size == 1 && ids.single().value.isNotBlank()) { "Calendar event UID is missing or ambiguous" }
        return importEditable(data, eventId, calendarId, ids.single().value)
    }

    internal fun importEditable(data: String, eventId: String, calendarId: String, uid: String): EditableICloudEvent {
        val local = try {
            IcsParser.importEvents(data, calendarId).single()
        } catch (e: IllegalArgumentException) {
            val reason = when (e.message) {
                "This recurrence rule cannot be preserved" ->
                    "This event uses a recurrence rule the current editor does not support"
                "This file has recurrence or duration details that device calendars cannot preserve" ->
                    "This event has additional dates, recurrence exceptions, or duration details the editor cannot represent"
                "Recurring events in another time zone cannot be preserved" ->
                    "This recurring event uses a different time zone from the phone"
                "This alarm cannot be preserved", "Unsupported alarm" ->
                    "This event has an alarm pattern the current editor cannot preserve"
                else -> if (e.message?.startsWith("Unsupported time zone:") == true)
                    "This event uses a time zone the current editor does not support"
                else "This event has details that cannot be edited safely"
            }
            throw IOException(reason)
        }
        return EditableICloudEvent(uid, local.copy(id = eventId))
    }

    fun update(data: String, original: EditableICloudEvent, changed: LocalEvent,
               zone: ZoneId = ZoneId.systemDefault()): String {
        val old = original.event
        require(changed.id == old.id && changed.calendarId == old.calendarId) { "Event identity changed" }
        require(changed.title.isNotBlank()) { "An event title is required" }
        require(changed.tag == old.tag && changed.recurrence == old.recurrence &&
            changed.reminders == old.reminders && changed.excludedDates == old.excludedDates) {
            "Changing recurrence, tags, or reminders is not supported for this event"
        }
        val timeChanged = changed.date != old.date || changed.allDay != old.allDay ||
            changed.startMinutes != old.startMinutes || changed.endMinutes != old.endMinutes ||
            changed.endDate != old.endDate || changed.startSecond != old.startSecond || changed.endSecond != old.endSecond
        require(!timeChanged || old.recurrence.isEmpty()) { "Changing recurring event times is not supported" }
        val calendar = parse(data)
        val event = master(calendar, original.uid)
        require(event.propertyList.all.none { it.name == Property.ATTENDEE || it.name == Property.ORGANIZER }) {
            "Meeting invitations cannot be edited safely"
        }
        if (changed.title != old.title) {
            val savedTitle = event.propertyList.all.filter { it.name == "X-FLIPCAL2-TITLE" }
            require(savedTitle.size <= 1) { "Calendar event title is ambiguous" }
            if (savedTitle.isNotEmpty()) {
                val summary = event.propertyList.all.singleOrNull { it.name == Property.SUMMARY }?.value
                require(old.tag.isNotEmpty() && savedTitle.single().value == old.title &&
                    summary != null && EmojiTags.matchesTitle(old.title, old.tag, summary)) {
                    "Calendar event title metadata cannot be edited safely"
                }
                changeText(event, Property.SUMMARY, EmojiTags.title(changed.title, old.tag), ::Summary)
                savedTitle.single().value = changed.title
            } else changeText(event, Property.SUMMARY, changed.title, ::Summary)
        }
        if (changed.location != old.location) changeText(event, Property.LOCATION, changed.location, ::Location)
        if (changed.description != old.description) changeText(event, Property.DESCRIPTION, changed.description, ::Description)
        if (timeChanged) {
            validateTiming(changed)
            fun utcTime(local: java.time.LocalDateTime): Temporal {
                val offsets = zone.rules.getValidOffsets(local)
                require(offsets.size == 1) { "The selected time is ambiguous or does not exist in this time zone" }
                return local.atZone(zone).toInstant()
            }
            val start: Temporal = if (changed.allDay) changed.date else utcTime(changed.startAt())
            val end: Temporal = if (changed.allDay) changed.endDate.plusDays(1) else utcTime(changed.endAt())
            require(event.propertyList.all.count { it.name == Property.DTSTART } == 1 &&
                event.propertyList.all.count { it.name == Property.DTEND } <= 1) {
                "Calendar event times are ambiguous"
            }
            event.propertyList = event.propertyList.replace(DtStart(start)).replace(DtEnd(end))
        }
        return serialize(calendar)
    }

    private fun validateTiming(event: LocalEvent) {
        event.validateTiming()
        require(java.time.temporal.ChronoUnit.DAYS.between(event.date, event.endAt().toLocalDate()) <= 366) {
            "iCloud events cannot span more than 366 days"
        }
    }

    internal fun parse(data: String): net.fortuna.ical4j.model.Calendar {
        ensureNoLogging()
        return try {
            val registry = TimeZoneRegistryFactory.getInstance().createRegistry()
            val context = handlerContext
            val factories = context.propertyFactorySupplier.get()
            var calendar: net.fortuna.ical4j.model.Calendar? = null
            val handler = object : DefaultContentHandler({ calendar = it }, registry, context) {
                override fun startProperty(name: String) {
                    propertyBuilder = AndroidPropertyBuilder(factories, registry).name(name)
                }

                override fun parameter(name: String, value: String) {
                    if (!name.equals(Parameter.TZID, ignoreCase = true)) {
                        super.parameter(name, value)
                        return
                    }
                    val component = componentBuilder
                    if (component?.hasName(Observance.STANDARD) == true ||
                        component?.hasName(Observance.DAYLIGHT) == true) return
                    propertyBuilder?.parameter(TzId(decodeText(value)))
                }
            }
            CalendarParserFactory.getInstance().get().parse(UnfoldingReader(StringReader(data)), handler)
            calendar ?: throw IOException("Could not parse calendar event")
        } catch (_: ParserException) {
            throw IOException("Could not parse calendar event")
        } catch (_: IOException) {
            throw IOException("Could not read calendar event")
        } catch (_: IllegalArgumentException) {
            throw IOException("Invalid calendar event data")
        }
    }

    // ical4j 4.5's PropertyBuilder calls a Matcher overload unavailable on older Android.
    private class AndroidPropertyBuilder(
        private val factories: List<PropertyFactory<out Property>>,
        private val registry: TimeZoneRegistry
    ) : PropertyBuilder() {
        private var propertyName = ""
        private var rawValue = ""
        private val parameters = mutableListOf<Parameter>()

        override fun name(name: String): PropertyBuilder {
            super.name(name)
            propertyName = name
            return this
        }

        override fun value(value: String): PropertyBuilder {
            rawValue = value.trim { it <= ' ' }
            return this
        }

        override fun parameter(parameter: Parameter): PropertyBuilder {
            parameters.add(parameter)
            return this
        }

        override fun build(): Property {
            val name = propertyName.substringAfterLast('.')
            val actualParameters = if (CompatibilityHints.isHintEnabled(CompatibilityHints.KEY_RELAXED_PARSING)) {
                parameters.filterNot { it.value == "UTC" }
            } else parameters
            val parameterList = ParameterList(actualParameters)
            val property = when (name.uppercase(Locale.ROOT)) {
                Property.CATEGORIES -> Categories(parameterList, TextList(decodeList(rawValue, ',')))
                Property.RESOURCES -> Resources(parameterList, decodeList(rawValue, ','))
                Property.REQUEST_STATUS -> {
                    val parts = decodeList(rawValue, ';', 3)
                    RequestStatus().apply {
                        actualParameters.forEach { add<RequestStatus>(it) }
                        statusCode = parts[0]
                        parts.getOrNull(1)?.let { setDescription(it) }
                        parts.getOrNull(2)?.let { setExData(it) }
                    }
                }
                else -> factories.firstOrNull { it.supports(name) }
                    ?.createProperty(parameterList, rawValue) ?: XProperty(name, parameterList, rawValue)
            }
            when (property) {
                is DateProperty<*> -> if (property !is UtcProperty) {
                    property.setTimeZoneRegistry(registry)
                    property.value = rawValue
                }
                is DateListProperty<*> -> {
                    property.setTimeZoneRegistry(registry)
                    property.value = rawValue
                }
            }
            if (property is Encodable && actualParameters.firstOrNull { it.name == Parameter.VALUE }
                    ?.value?.equals("TEXT", ignoreCase = true) != false) {
                property.value = decodeText(rawValue)
            }
            if ('.' in propertyName) property.prefix = propertyName.substringBeforeLast('.')
            return property
        }
    }

    private fun decodeList(value: String, separator: Char, limit: Int = Int.MAX_VALUE): List<String> {
        val result = mutableListOf<String>()
        var start = 0
        var index = 0
        while (index < value.length) {
            when (value[index]) {
                '\\' -> index += if (index + 1 < value.length) 2 else 1
                separator -> {
                    if (result.size < limit - 1) {
                        result.add(decodeText(value.substring(start, index)))
                        start = index + 1
                    }
                    index++
                }
                else -> index++
            }
        }
        result.add(decodeText(value.substring(start)))
        return result
    }

    internal fun decodeText(value: String): String = buildString {
        var index = 0
        while (index < value.length) {
            val character = value[index++]
            if (character == '\\' && index < value.length) {
                val escaped = value[index]
                when (escaped) {
                    'n', 'N' -> { append('\n'); index++ }
                    '\\', ',', ';', '"' -> { append(escaped); index++ }
                    else -> append(character)
                }
            } else append(character)
        }
    }

    private fun master(calendar: net.fortuna.ical4j.model.Calendar, uid: String): VEvent {
        val candidates = calendar.getComponents<CalendarComponent>().filterIsInstance<VEvent>().filter { event ->
            val ids = event.propertyList.all.filter { it.name == Property.UID }
            ids.size == 1 && ids.single().value == uid &&
                event.propertyList.all.none { it.name == Property.RECURRENCE_ID }
        }
        require(candidates.size == 1) { "Calendar event master is missing or ambiguous" }
        return candidates.single()
    }

    private fun changeText(event: VEvent, name: String, value: String?, create: (String) -> Property) {
        if (value == null) return
        val properties = event.propertyList.all.filter { it.name == name }
        require(properties.size <= 1) { "Calendar event has ambiguous $name properties" }
        if (properties.isEmpty()) event.propertyList = event.propertyList.add(create(value))
        else properties.single().value = value
    }

    internal fun ensureNoLogging() {
        if (LoggerFactory.getILoggerFactory() !is NOPLoggerFactory) {
            throw IOException("iCalendar logging must be disabled to protect calendar data")
        }
    }

    private fun serialize(calendar: net.fortuna.ical4j.model.Calendar): String {
        val output = StringWriter()
        try {
            CalendarOutputter(false).output(calendar, output)
        } catch (_: IOException) {
            throw IOException("Could not serialize calendar event")
        }
        return output.toString()
    }
}
