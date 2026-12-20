package com.evdeman.flip2calendar

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import java.util.UUID

internal data class ICloudEventRecord(
    val id: String,
    val calendarUrl: String,
    val uid: String,
    val remoteUrl: String?,
    val etag: String?,
    val serverData: String?,
    val localData: String?,
    val latestUrl: String?,
    val latestEtag: String?,
    val latestData: String?,
    val latestKnown: Boolean,
    val error: String?
)

internal data class ICloudOperation(
    val sequence: Long, val eventId: String, val kind: String, val data: String?, val attempted: Boolean
)

internal class ICloudStore private constructor(context: Context, accountId: UUID) :
    SQLiteOpenHelper(context.applicationContext,
        File(context.applicationContext.noBackupFilesDir, "icloud-$accountId.db").absolutePath, null, 2) {

    companion object {
        private val instances = mutableMapOf<Context, MutableMap<UUID, ICloudStore>>()

        fun get(context: Context, accountId: UUID): ICloudStore = synchronized(this) {
            val app = context.applicationContext
            instances.getOrPut(app) { mutableMapOf() }.getOrPut(accountId) { ICloudStore(app, accountId) }
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE events (
            id TEXT PRIMARY KEY, calendar_url TEXT NOT NULL, uid TEXT NOT NULL,
            remote_url TEXT, etag TEXT, server_data TEXT, local_data TEXT,
            latest_url TEXT, latest_etag TEXT, latest_data TEXT, latest_known INTEGER NOT NULL DEFAULT 0, error TEXT)""")
        db.execSQL("""CREATE TABLE operations (
            sequence INTEGER PRIMARY KEY AUTOINCREMENT,
            event_id TEXT NOT NULL REFERENCES events(id) ON DELETE CASCADE,
            kind TEXT NOT NULL, data TEXT, attempted INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("CREATE INDEX operations_event ON operations(event_id)")
        db.execSQL("CREATE UNIQUE INDEX events_remote ON events(calendar_url, remote_url)")
        db.execSQL("CREATE UNIQUE INDEX events_uid ON events(calendar_url, uid) WHERE uid <> ''")
        db.execSQL("""CREATE TABLE selected_calendar (
            id INTEGER PRIMARY KEY CHECK(id=1), url TEXT NOT NULL, name TEXT NOT NULL, writable INTEGER NOT NULL)""")
        createICloudDisplayTables(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion == 1 && newVersion == 2) { "Unsupported iCloud calendar database upgrade" }
        createICloudDisplayTables(db)
    }

    @Synchronized
    fun selectedCalendar(): DavCalendar? =
        readableDatabase.query("selected_calendar", arrayOf("url", "name", "writable"),
            "id=1", null, null, null, null).use { cursor ->
            if (!cursor.moveToFirst()) null else {
                val url = cursor.getString(0).toHttpUrl()
                requireICloudUrl(url)
                DavCalendar(url, cursor.getString(1), cursor.getInt(2) != 0)
            }
        }

    @Synchronized
    fun selectCalendar(calendar: DavCalendar) {
        requireICloudUrl(calendar.url)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val current = selectedCalendar()
            check(current == null || current.url == calendar.url || pendingCount() == 0) {
                "Finish or discard pending changes before switching calendars"
            }
            db.insertWithOnConflict("selected_calendar", null, ContentValues().apply {
                put("id", 1)
                put("url", calendar.url.toString())
                put("name", calendar.name)
                put("writable", if (calendar.writable) 1 else 0)
            }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun pendingCount(): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM operations", null).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getInt(0)
        }

    @Synchronized
    fun events(calendarUrl: String): List<ICloudEventRecord> =
        readableDatabase.query("events", null, "calendar_url=?", arrayOf(calendarUrl), null, null, "rowid")
            .use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        fun text(name: String): String? = cursor.getString(cursor.getColumnIndexOrThrow(name))
                        add(ICloudEventRecord(text("id")!!, text("calendar_url")!!, text("uid")!!,
                            text("remote_url"), text("etag"), text("server_data"), text("local_data"), text("latest_url"),
                            text("latest_etag"), text("latest_data"), text("latest_known") == "1", text("error")))
                    }
                }
            }

    @Synchronized
    fun queueCreate(calendar: DavCalendar, uid: String, data: String): String {
        check(calendar.writable) { "Calendar is read-only" }
        require(uid.matches(Regex("[A-Za-z0-9._-]{1,128}"))) { "Invalid event UID" }
        require(eventHasUid(data, uid)) { "Event data must contain the selected UID" }
        val id = UUID.randomUUID().toString()
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.insertOrThrow("events", null, ContentValues().apply {
                put("id", id)
                put("calendar_url", calendar.url.toString())
                put("uid", uid)
                put("local_data", data)
            })
            addOperation(db, id, "CREATE", data)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return id
    }

    @Synchronized
    fun queueUpdate(calendar: DavCalendar, id: String, data: String) {
        queueChange(calendar, id, "UPDATE", data)
    }

    @Synchronized
    fun queueDelete(calendar: DavCalendar, id: String) {
        queueChange(calendar, id, "DELETE", null)
    }

    private fun queueChange(calendar: DavCalendar, id: String, kind: String, data: String?) {
        check(calendar.writable) { "Calendar is read-only" }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val event = events(calendar.url.toString()).firstOrNull { it.id == id }
                ?: throw IllegalArgumentException("Event not found in the selected calendar")
            check(event.localData != null) { "Event is already pending deletion" }
            check(event.error != "CONFLICT") { "Resolve the conflict before editing" }
            db.update("events", ContentValues().apply {
                put("local_data", data)
                putNull("error")
            }, "id=?", arrayOf(id))
            addOperation(db, id, kind, data)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun addOperation(db: SQLiteDatabase, id: String, kind: String, data: String?) {
        db.insertOrThrow("operations", null, ContentValues().apply {
            put("event_id", id)
            put("kind", kind)
            put("data", data)
        })
    }

    @Synchronized
    fun operations(calendarUrl: String): List<ICloudOperation> =
        readableDatabase.rawQuery("""SELECT o.sequence,o.event_id,o.kind,o.data,o.attempted FROM operations o
            JOIN events e ON e.id=o.event_id WHERE e.calendar_url=? ORDER BY o.sequence""",
            arrayOf(calendarUrl)).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(ICloudOperation(cursor.getLong(0), cursor.getString(1), cursor.getString(2),
                        cursor.getString(3), cursor.getInt(4) != 0))
                }
            }
        }

    @Synchronized
    fun complete(operation: ICloudOperation, resource: DavResource?): Boolean {
        val db = writableDatabase
        var conflict = false
        db.beginTransaction()
        try {
            val deleted = db.delete("operations", "sequence=? AND event_id=?",
                arrayOf(operation.sequence.toString(), operation.eventId))
            check(deleted == 1) { "Pending operation changed during sync" }
            if (operation.kind == "DELETE") {
                check(resource == null)
                db.delete("events", "id=?", arrayOf(operation.eventId))
            } else {
                requireNotNull(resource)
                val pending = db.rawQuery("SELECT 1 FROM operations WHERE event_id=? LIMIT 1",
                    arrayOf(operation.eventId)).use { it.moveToFirst() }
                conflict = pending && !sameCalendarData(resource.calendarData, requireNotNull(operation.data))
                check(db.update("events", ContentValues().apply {
                    put("remote_url", resource.url.toString())
                    put("etag", resource.etag)
                    put("server_data", resource.calendarData)
                    put("latest_url", resource.url.toString())
                    put("latest_etag", resource.etag)
                    put("latest_data", resource.calendarData)
                    put("latest_known", if (conflict) 0 else 1)
                    if (conflict) put("error", "CONFLICT") else putNull("error")
                    if (!pending) put("local_data", resource.calendarData)
                }, "id=?", arrayOf(operation.eventId)) == 1)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return conflict
    }

    @Synchronized
    fun markAttempted(operation: ICloudOperation) {
        check(writableDatabase.update("operations", ContentValues().apply { put("attempted", 1) },
            "sequence=? AND event_id=?", arrayOf(operation.sequence.toString(), operation.eventId)) == 1)
    }

    @Synchronized
    fun markNotAttempted(operation: ICloudOperation) {
        check(writableDatabase.update("operations", ContentValues().apply { put("attempted", 0) },
            "sequence=? AND event_id=? AND kind='CREATE' AND attempted=1",
            arrayOf(operation.sequence.toString(), operation.eventId)) == 1)
    }

    @Synchronized
    fun setError(id: String, error: String) {
        require(error in setOf("CONFLICT", "NETWORK", "READ_ONLY", "UNCERTAIN"))
        check(writableDatabase.update("events", ContentValues().apply {
            put("error", error)
            if (error == "CONFLICT" || error == "UNCERTAIN" || error == "READ_ONLY") put("latest_known", 0)
        },
            "id=?", arrayOf(id)) == 1)
    }

    @Synchronized
    fun refresh(calendar: DavCalendar, resources: List<DavResource>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            require(resources.map { it.url }.distinct().size == resources.size) { "Duplicate calendar resource" }
            val existing = events(calendar.url.toString())
            val pending = operations(calendar.url.toString()).map { it.eventId }.toSet()
            val pendingCreates = existing.filter { it.remoteUrl == null && it.id in pending && it.uid.isNotEmpty() }
            val byUrl = existing.mapNotNull { event ->
                val url = event.remoteUrl ?: if (event.uid.isNotEmpty())
                    calendar.url.newBuilder().addPathSegment("${event.uid}.ics").build().toString() else null
                url?.let { it to event }
            }.toMap()
            val seen = mutableSetOf<String>()
            for (resource in resources) {
                val matches = pendingCreates.filter { eventHasUid(resource.calendarData, it.uid) }
                check(matches.size <= 1) { "Ambiguous calendar event UID" }
                val current = byUrl[resource.url.toString()] ?: matches.firstOrNull()
                if (current == null) {
                    val id = UUID.randomUUID().toString()
                    db.insertOrThrow("events", null, ContentValues().apply {
                        put("id", id)
                        put("calendar_url", calendar.url.toString())
                        put("uid", "")
                        put("remote_url", resource.url.toString())
                        put("etag", resource.etag)
                        put("server_data", resource.calendarData)
                        put("local_data", resource.calendarData)
                        put("latest_url", resource.url.toString())
                        put("latest_etag", resource.etag)
                        put("latest_data", resource.calendarData)
                        put("latest_known", 1)
                    })
                } else {
                    check(seen.add(current.id)) { "Duplicate calendar event UID" }
                    db.update("events", ContentValues().apply {
                        put("latest_url", resource.url.toString())
                        put("latest_etag", resource.etag)
                        put("latest_data", resource.calendarData)
                        put("latest_known", 1)
                        if (current.id !in pending) {
                            put("remote_url", resource.url.toString())
                            put("etag", resource.etag)
                            put("server_data", resource.calendarData)
                            put("local_data", resource.calendarData)
                            putNull("error")
                        }
                    }, "id=?", arrayOf(current.id))
                }
            }
            for (event in existing.filter { it.id !in seen }) {
                if (event.id in pending) {
                    db.update("events", ContentValues().apply {
                        putNull("latest_etag")
                        putNull("latest_data")
                        putNull("latest_url")
                        put("latest_known", 1)
                    }, "id=?", arrayOf(event.id))
                } else {
                    db.delete("events", "id=?", arrayOf(event.id))
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun discardAndUseServer(calendarUrl: String, id: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val event = events(calendarUrl).firstOrNull { it.id == id }
                ?: throw IllegalArgumentException("Event not found")
            check(event.error == "CONFLICT" || event.error == "UNCERTAIN" || event.error == "READ_ONLY") {
                "Event has no resolvable sync issue"
            }
            check(event.latestKnown) { "Refresh the server version before resolving the conflict" }
            db.delete("operations", "event_id=?", arrayOf(id))
            if (event.latestEtag == null || event.latestData == null) {
                db.delete("events", "id=?", arrayOf(id))
            } else {
                val url = event.latestUrl ?: throw IllegalStateException("Server event URL is unavailable")
                db.update("events", ContentValues().apply {
                    put("remote_url", url)
                    put("etag", event.latestEtag)
                    put("server_data", event.latestData)
                    put("local_data", event.latestData)
                    putNull("error")
                }, "id=?", arrayOf(id))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun clear() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("events", null, null)
            db.delete("selected_calendar", null, null)
            db.delete("display_ranges", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
