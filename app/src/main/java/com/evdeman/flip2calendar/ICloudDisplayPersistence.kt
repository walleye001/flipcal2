package com.evdeman.flip2calendar

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId

internal data class StoredICloudDisplay(val hash: String, val result: ICloudDisplayResult)

internal fun iCloudDataHash(data: String): String =
    MessageDigest.getInstance("SHA-256").digest(("timing-v2\u0000" + data).toByteArray(Charsets.UTF_8))
        .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

internal fun createICloudDisplayTables(db: SQLiteDatabase) {
    db.execSQL("""CREATE TABLE display_cache (
        event_id TEXT NOT NULL REFERENCES events(id) ON DELETE CASCADE, zone TEXT NOT NULL,
        first_date TEXT NOT NULL, last_date TEXT NOT NULL, data_hash TEXT NOT NULL, result TEXT NOT NULL,
        unsupported INTEGER NOT NULL, view_only INTEGER NOT NULL,
        PRIMARY KEY(event_id,zone,first_date,last_date))""")
    db.execSQL("""CREATE TABLE display_events (
        event_id TEXT NOT NULL, zone TEXT NOT NULL, first_date TEXT NOT NULL, last_date TEXT NOT NULL,
        ordinal INTEGER NOT NULL, date_key TEXT NOT NULL, result TEXT NOT NULL,
        PRIMARY KEY(event_id,zone,first_date,last_date,ordinal),
        FOREIGN KEY(event_id,zone,first_date,last_date)
        REFERENCES display_cache(event_id,zone,first_date,last_date) ON DELETE CASCADE)""")
    db.execSQL("CREATE INDEX display_events_date ON display_events(zone,date_key)")
    db.execSQL("""CREATE TABLE display_ranges (
        calendar_url TEXT NOT NULL, zone TEXT NOT NULL, first_date TEXT NOT NULL, last_date TEXT NOT NULL,
        PRIMARY KEY(calendar_url,zone,first_date,last_date))""")
}

internal fun ICloudStore.storedDisplays(calendarUrl: String, from: LocalDate, through: LocalDate,
                                      zone: ZoneId): Map<String, StoredICloudDisplay> = synchronized(this) {
    readableDatabase.rawQuery("""SELECT c.event_id,c.data_hash,c.result FROM display_cache c
        JOIN events e ON e.id=c.event_id WHERE e.calendar_url=? AND e.local_data IS NOT NULL
        AND c.zone=? AND c.first_date<=? AND c.last_date>=?
        ORDER BY c.first_date DESC,c.last_date ASC""",
        arrayOf(calendarUrl, zone.id, from.toString(), through.toString())).use { cursor ->
        buildMap {
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                if (!containsKey(id)) put(id, StoredICloudDisplay(cursor.getString(1),
                    decodeICloudDisplay(cursor.getString(2))))
            }
        }
    }
}

internal fun ICloudStore.saveDisplays(state: ICloudAccountState, from: LocalDate, through: LocalDate,
                                     zone: ZoneId, results: Map<String, StoredICloudDisplay>) = synchronized(this) {
    val selected = state.selected ?: return@synchronized
    val db = writableDatabase
    db.beginTransaction()
    try {
        // A foreground edit or disconnect may occur while a display window is being expanded.
        if (selectedCalendar()?.url == selected.url) {
            val current = events(selected.url.toString()).associateBy { it.id }
            for ((id, result) in results) {
                val data = current[id]?.localData ?: continue
                if (iCloudDataHash(data) != result.hash) continue
                db.insertWithOnConflict("display_cache", null, ContentValues().apply {
                    put("event_id", id)
                    put("zone", zone.id)
                    put("first_date", from.toString())
                    put("last_date", through.toString())
                    put("data_hash", result.hash)
                    put("result", encodeICloudDisplay(result.result))
                    put("unsupported", result.result.unsupported)
                    put("view_only", if (id in result.result.viewOnlyIds) 1 else 0)
                }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) }
                result.result.events.forEachIndexed { index, event ->
                    db.insertOrThrow("display_events", null, ContentValues().apply {
                        put("event_id", id)
                        put("zone", zone.id)
                        put("first_date", from.toString())
                        put("last_date", through.toString())
                        put("ordinal", index)
                        put("date_key", event.dateKey)
                        put("result", encodeICloudDisplay(ICloudDisplayResult(listOf(event), 0, 0)))
                    })
                }
            }
            db.insertWithOnConflict("display_ranges", null, ContentValues().apply {
                put("calendar_url", selected.url.toString())
                put("zone", zone.id)
                put("first_date", from.toString())
                put("last_date", through.toString())
            }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) }
        }
        db.setTransactionSuccessful()
    } finally {
        db.endTransaction()
    }
}

internal fun ICloudStore.cachedDisplay(calendarId: String, from: LocalDate, through: LocalDate,
                                      zone: ZoneId, requireCurrent: Boolean = false): ICloudDisplayResult? = synchronized(this) {
    require(from <= through && java.time.temporal.ChronoUnit.DAYS.between(from, through) <= 366) {
        "Invalid calendar display range"
    }
    val selected = selectedCalendar() ?: return@synchronized null
    data class Coverage(val first: String, val last: String, val unsupported: Int, val viewOnly: Boolean, val hash: String)
    val results = readableDatabase.rawQuery("""SELECT c.event_id,c.first_date,c.last_date,c.unsupported,c.view_only,c.data_hash
        FROM display_cache c JOIN events e ON e.id=c.event_id
        WHERE e.calendar_url=? AND e.local_data IS NOT NULL AND c.zone=? AND c.first_date<=? AND c.last_date>=?
        ORDER BY c.first_date DESC,c.last_date ASC""",
        arrayOf(selected.url.toString(), zone.id, from.toString(), through.toString())).use { cursor ->
        buildMap {
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                if (!containsKey(id)) put(id, Coverage(cursor.getString(1), cursor.getString(2),
                    cursor.getInt(3), cursor.getInt(4) != 0, cursor.getString(5)))
            }
        }
    }
    val covered = readableDatabase.rawQuery("""SELECT 1 FROM display_ranges
        WHERE calendar_url=? AND zone=? AND first_date<=? AND last_date>=? LIMIT 1""",
        arrayOf(selected.url.toString(), zone.id, from.toString(), through.toString()))
        .use { it.moveToFirst() }
    if (!covered && results.isEmpty()) return@synchronized null
    if (requireCurrent && (!covered || events(selected.url.toString()).any { event ->
            event.localData?.let { results[event.id]?.hash != iCloudDataHash(it) } == true
        })) return@synchronized null
    val conflicts = readableDatabase.rawQuery("SELECT id FROM events WHERE calendar_url=? AND error='CONFLICT'",
        arrayOf(selected.url.toString())).use { cursor ->
        buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }
    val viewOnlyIds = results.filterValues { it.viewOnly }.keys
    val cached = readableDatabase.rawQuery("""SELECT c.event_id,c.first_date,c.last_date,c.result
        FROM display_events c JOIN events e ON e.id=c.event_id WHERE e.calendar_url=?
        AND c.zone=? AND c.date_key>=? AND c.date_key<=? AND c.first_date<=? AND c.last_date>=?
        ORDER BY e.rowid,c.ordinal""",
        arrayOf(selected.url.toString(), zone.id, from.toString(), through.toString(),
            from.toString(), through.toString())).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                val coverage = results[cursor.getString(0)] ?: continue
                if (coverage.first == cursor.getString(1) && coverage.last == cursor.getString(2)) {
                    addAll(decodeICloudDisplay(cursor.getString(3)).events)
                }
            }
        }
    }
    val events = cached.map {
        it.copy(calendarId = calendarId, calendarName = selected.name,
            isReadOnly = !selected.writable || it.eventId in viewOnlyIds || it.eventId in conflicts)
    }
    val viewOnly = viewOnlyIds.intersect(events.map { it.eventId }.toSet())
    ICloudDisplayResult(events, results.values.sumOf { it.unsupported }, viewOnly.size, viewOnly)
}

private fun encodeICloudDisplay(result: ICloudDisplayResult): String {
    val events = JSONArray()
    result.events.forEach { event ->
        events.put(JSONObject().put("title", event.title).put("startTime", event.startTime)
            .put("endTime", event.endTime).put("allDay", event.isAllDay).put("name", event.calendarName)
            .put("date", event.dateKey).put("occurrenceDate", event.occurrenceDateKey)
            .put("id", event.eventId).put("calendar", event.calendarId)
            .put("recurring", event.isRecurring).put("location", event.location).put("description", event.description)
            .put("readOnly", event.isReadOnly).put("start", event.startMillis ?: JSONObject.NULL)
            .put("end", event.endMillis ?: JSONObject.NULL).put("allDayEnd", event.allDayEndDate ?: JSONObject.NULL)
            .put("reminders", event.reminderMillis?.let(::JSONArray) ?: JSONObject.NULL)
            .put("unsupportedAlarm", event.unsupportedAlarm).put("series", event.seriesId).put("tag", event.tag))
    }
    return JSONObject().put("events", events).put("unsupported", result.unsupported)
        .put("viewOnly", JSONArray(result.viewOnlyIds.toList())).toString()
}

private fun decodeICloudDisplay(data: String): ICloudDisplayResult {
    val value = JSONObject(data)
    val array = value.getJSONArray("events")
    val events = (0 until array.length()).map { index ->
        val event = array.getJSONObject(index)
        CalendarEvent(event.getString("title"), event.getString("startTime"), event.getString("endTime"),
            event.getBoolean("allDay"), event.getString("name"), null, false, event.getString("date"),
            event.getString("id"), event.getString("calendar"), event.getBoolean("recurring"),
            event.getString("location"), event.getString("description"), event.getBoolean("readOnly"),
            if (event.isNull("start")) null else event.getLong("start"),
            if (event.isNull("end")) null else event.getLong("end"),
            if (event.isNull("allDayEnd")) null else event.getString("allDayEnd"),
            if (event.isNull("reminders")) null else event.getJSONArray("reminders").let { reminders ->
                (0 until reminders.length()).map { reminders.getLong(it) }
            }, event.getBoolean("unsupportedAlarm"), event.getString("series"), event.getString("tag"),
            CalendarSource.ICLOUD, occurrenceDateKey = event.optString("occurrenceDate", event.getString("date")))
    }
    val ids = value.getJSONArray("viewOnly").let { ids -> (0 until ids.length()).map { ids.getString(it) }.toSet() }
    return ICloudDisplayResult(events, value.getInt("unsupported"), ids.size, ids)
}
