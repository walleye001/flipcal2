package com.evdeman.flip2calendar

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.UUID

internal data class LocalCalendar(val id: String, val name: String)

internal data class ExportedLocalEvent(val event: LocalEvent, val occurrence: LocalDate?)

internal data class LocalEvent(
    val id: String,
    val calendarId: String,
    val title: String,
    val date: LocalDate,
    val startMinutes: Int,
    val endMinutes: Int,
    val allDay: Boolean,
    val location: String,
    val description: String,
    val tag: String,
    val recurrence: String,
    val reminders: List<Int>,
    val excludedDates: Set<LocalDate> = emptySet(),
    val endDate: LocalDate = date,
    val startSecond: Int = 0,
    val endSecond: Int = 0
)

internal fun LocalEvent.startAt(day: LocalDate = date): LocalDateTime =
    day.atTime(if (allDay) LocalTime.MIDNIGHT else LocalTime.of(startMinutes / 60, startMinutes % 60, startSecond))

internal fun LocalEvent.endAt(day: LocalDate = date): LocalDateTime =
    day.plusDays(ChronoUnit.DAYS.between(date, endDate)).let {
        if (allDay) it.plusDays(1).atStartOfDay()
        else it.atTime(LocalTime.of(endMinutes / 60, endMinutes % 60, endSecond))
    }

internal fun LocalEvent.validateTiming() {
    require(endDate >= date) { "End date must not be before start date" }
    require(startMinutes in 0..1439 && endMinutes in 0..1439 &&
        startSecond in 0..59 && endSecond in 0..59) { "Invalid event time" }
    require(allDay || endAt() > startAt()) { "End must be after start; choose a later end date for overnight events" }
}

internal fun localOccurrences(event: LocalEvent, start: LocalDate, end: LocalDate): List<LocalDate> {
    if (end < event.date || end < start) return emptyList()
    if (event.recurrence.isEmpty()) {
        return listOf(event.date).filter { it in start..end && it !in event.excludedDates }
    }
    val result = mutableListOf<LocalDate>()
    var index = when (event.recurrence) {
        "WEEKLY" -> (ChronoUnit.DAYS.between(event.date, start).coerceAtLeast(0) / 7)
        "MONTHLY" -> ChronoUnit.MONTHS.between(YearMonth.from(event.date), YearMonth.from(start)).coerceAtLeast(0)
        "YEARLY" -> (start.year - event.date.year).toLong().coerceAtLeast(0)
        else -> throw IllegalArgumentException("Unsupported recurrence: ${event.recurrence}")
    }
    while (true) {
        val month = when (event.recurrence) {
            "WEEKLY" -> null
            "MONTHLY" -> YearMonth.from(event.date).plusMonths(index)
            else -> YearMonth.from(event.date).plusYears(index)
        }
        val candidate = if (month == null) event.date.plusWeeks(index)
            else if (event.date.dayOfMonth <= month.lengthOfMonth()) month.atDay(event.date.dayOfMonth)
            else null
        val boundary = candidate ?: month!!.atEndOfMonth()
        if (boundary > end) break
        if (candidate != null && candidate >= event.date && candidate >= start && candidate !in event.excludedDates) {
            result.add(candidate)
        }
        index++
    }
    return result
}

internal class LocalCalendarStore private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "local-calendars.db", null, 2) {
    private val appContext = context.applicationContext

    companion object {
        const val PREFIX = "local:"
        const val DEFAULT_ID = "local:default"
        @Volatile private var instance: LocalCalendarStore? = null

        fun get(context: Context): LocalCalendarStore {
            val app = context.applicationContext
            return synchronized(this) {
                instance?.takeIf { it.appContext === app } ?: LocalCalendarStore(app).also {
                    instance?.close()
                    instance = it
                }
            }
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE calendars (id TEXT PRIMARY KEY, name TEXT NOT NULL)")
        db.execSQL("""CREATE TABLE events (
            id TEXT PRIMARY KEY, calendar_id TEXT NOT NULL REFERENCES calendars(id) ON DELETE CASCADE,
            title TEXT NOT NULL, event_date TEXT NOT NULL, start_minutes INTEGER NOT NULL,
            end_minutes INTEGER NOT NULL, all_day INTEGER NOT NULL, location TEXT NOT NULL,
            description TEXT NOT NULL, tag TEXT NOT NULL, recurrence TEXT NOT NULL, reminders TEXT NOT NULL,
            end_date TEXT NOT NULL, start_second INTEGER NOT NULL DEFAULT 0, end_second INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("""CREATE TABLE exclusions (
            event_id TEXT NOT NULL REFERENCES events(id) ON DELETE CASCADE,
            event_date TEXT NOT NULL, PRIMARY KEY(event_id, event_date))""")
        db.insertOrThrow("calendars", null, ContentValues().apply {
            put("id", DEFAULT_ID)
            put("name", "Device")
        })
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion == 1 && newVersion == 2) { "Unsupported local calendar database upgrade" }
        db.execSQL("ALTER TABLE events ADD COLUMN end_date TEXT NOT NULL DEFAULT ''")
        db.execSQL("UPDATE events SET end_date=event_date")
        db.execSQL("ALTER TABLE events ADD COLUMN start_second INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE events ADD COLUMN end_second INTEGER NOT NULL DEFAULT 0")
    }

    fun calendars(): List<LocalCalendar> = readableDatabase.query(
        "calendars", arrayOf("id", "name"), null, null, null, null, "rowid"
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(LocalCalendar(cursor.getString(0), cursor.getString(1)))
        }
    }

    fun createCalendar(name: String) {
        require(name.isNotBlank())
        writableDatabase.insertOrThrow("calendars", null, ContentValues().apply {
            put("id", PREFIX + UUID.randomUUID())
            put("name", name.trim())
        })
    }

    fun renameCalendar(id: String, name: String) {
        require(name.isNotBlank())
        check(writableDatabase.update("calendars", ContentValues().apply { put("name", name.trim()) },
            "id=?", arrayOf(id)) == 1) { "Calendar not found" }
    }

    fun deleteCalendar(id: String) {
        require(id != DEFAULT_ID) { "The default calendar cannot be deleted" }
        check(writableDatabase.delete("calendars", "id=?", arrayOf(id)) == 1) { "Calendar not found" }
    }

    fun events(): List<LocalEvent> {
        val exclusions = mutableMapOf<String, MutableSet<LocalDate>>()
        readableDatabase.query("exclusions", arrayOf("event_id", "event_date"), null, null, null, null, null).use {
            while (it.moveToNext()) exclusions.getOrPut(it.getString(0)) { mutableSetOf() }.add(LocalDate.parse(it.getString(1)))
        }
        return readableDatabase.query("events", null, null, null, null, null, null).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    fun text(column: String) = cursor.getString(cursor.getColumnIndexOrThrow(column))
                    fun number(column: String) = cursor.getInt(cursor.getColumnIndexOrThrow(column))
                    val id = text("id")
                    val reminders = text("reminders")
                    add(LocalEvent(id, text("calendar_id"), text("title"), LocalDate.parse(text("event_date")),
                        number("start_minutes"), number("end_minutes"), number("all_day") != 0,
                        text("location"), text("description"), text("tag"), text("recurrence"),
                        if (reminders.isEmpty()) emptyList() else reminders.split(',').map(String::toInt),
                        exclusions[id] ?: emptySet(), LocalDate.parse(text("end_date")),
                        number("start_second"), number("end_second")))
                }
            }
        }
    }

    fun save(event: LocalEvent, occurrence: LocalDate? = null, shiftExclusions: Long = 0) {
        event.validateTiming()
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (occurrence != null) exclude(db, event.id, occurrence)
            val saved = if (occurrence != null) event.copy(id = UUID.randomUUID().toString(), recurrence = "") else event
            val values = ContentValues().apply {
                put("id", saved.id)
                put("calendar_id", saved.calendarId)
                put("title", saved.title)
                put("event_date", saved.date.toString())
                put("start_minutes", saved.startMinutes)
                put("end_minutes", saved.endMinutes)
                put("end_date", saved.endDate.toString())
                put("start_second", saved.startSecond)
                put("end_second", saved.endSecond)
                put("all_day", if (saved.allDay) 1 else 0)
                put("location", saved.location)
                put("description", saved.description)
                put("tag", saved.tag)
                put("recurrence", saved.recurrence)
                put("reminders", saved.reminders.joinToString(","))
            }

            val updated = db.update("events", values, "id=?", arrayOf(saved.id))
            if (updated == 0) db.insertOrThrow("events", null, values)
            if (occurrence == null && updated != 0 && shiftExclusions != 0L) {
                val dates = db.query("exclusions", arrayOf("event_date"), "event_id=?", arrayOf(saved.id),
                    null, null, null).use { cursor ->
                    buildList { while (cursor.moveToNext()) add(LocalDate.parse(cursor.getString(0)).plusDays(shiftExclusions)) }
                }
                db.delete("exclusions", "event_id=?", arrayOf(saved.id))
                dates.forEach { exclude(db, saved.id, it) }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun importEvents(events: List<LocalEvent>) {
        require(events.isNotEmpty())
        val db = writableDatabase
        db.beginTransaction()
        try {
            events.forEach { event ->
                save(event)
                event.excludedDates.forEach { exclude(db, event.id, it) }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun delete(eventId: String, occurrence: LocalDate? = null) {
        val db = writableDatabase
        if (occurrence != null) exclude(db, eventId, occurrence)
        else check(db.delete("events", "id=?", arrayOf(eventId)) == 1) { "Event not found" }
    }

    fun deleteExported(snapshot: List<LocalEvent>, occurrence: LocalDate? = null) {
        require(occurrence == null || snapshot.size == 1)
        deleteExportedSelections(snapshot.map { ExportedLocalEvent(it, occurrence) })
    }

    fun deleteExportedSelections(selections: List<ExportedLocalEvent>) {
        require(selections.isNotEmpty())
        require(selections.map { it.event.id }.distinct().size == selections.size)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val current = events().associateBy { it.id }
            check(selections.all { current[it.event.id] == it.event }) {
                "Events changed since export; nothing was deleted"
            }
            for ((event, occurrence) in selections) {
                if (occurrence != null) {
                    check(localOccurrences(event, occurrence, occurrence).isNotEmpty()) {
                        "Occurrence changed since export; nothing was deleted"
                    }
                    check(exclude(db, event.id, occurrence) != -1L) { "Could not remove occurrence; nothing was deleted" }
                } else check(db.delete("events", "id=?", arrayOf(event.id)) == 1)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun exclude(db: SQLiteDatabase, id: String, date: LocalDate): Long =
        db.insertWithOnConflict("exclusions", null, ContentValues().apply {
            put("event_id", id)
            put("event_date", date.toString())
        }, SQLiteDatabase.CONFLICT_IGNORE)
}
