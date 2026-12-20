package com.evdeman.flip2calendar

import android.content.Context
import android.net.Uri
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.concurrent.TimeUnit

internal object GoogleSettings {
    private const val ENABLED = "google_sync_enabled"
    private const val DISABLED_CALENDARS = "google_disabled_calendars"
    private const val GENERATION = "google_settings_generation"
    private val lock = Any()

    private fun prefs(context: Context) =
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)

    fun enabled(context: Context) = prefs(context).getBoolean(ENABLED, true)
    fun setEnabled(context: Context, enabled: Boolean) {
        synchronized(lock) {
            val prefs = prefs(context)
            prefs.edit().putBoolean(ENABLED, enabled).putLong(GENERATION, prefs.getLong(GENERATION, 0) + 1).apply()
        }
    }

    fun calendarEnabled(context: Context, id: String) =
        id !in (prefs(context).getStringSet(DISABLED_CALENDARS, emptySet()) ?: emptySet())

    fun setCalendarEnabled(context: Context, id: String, enabled: Boolean) {
        synchronized(lock) {
            val prefs = prefs(context)
            val disabled = (prefs.getStringSet(DISABLED_CALENDARS, emptySet()) ?: emptySet()).toMutableSet()
            if (enabled) disabled.remove(id) else disabled.add(id)
            prefs.edit().putStringSet(DISABLED_CALENDARS, disabled)
                .putLong(GENERATION, prefs.getLong(GENERATION, 0) + 1).apply()
        }
    }

    fun connected(context: Context) =
        !prefs(context).getString(MainActivity.KEY_ACCESS_TOKEN, null).isNullOrEmpty()

    fun forget(context: Context) {
        synchronized(lock) {
            val prefs = prefs(context)
            if (!prefs.edit().remove(MainActivity.KEY_CLIENT_ID).remove(MainActivity.KEY_CLIENT_SECRET)
                    .remove(MainActivity.KEY_ACCESS_TOKEN).remove(MainActivity.KEY_REFRESH_TOKEN)
                    .remove(DISABLED_CALENDARS).putLong(GENERATION, prefs.getLong(GENERATION, 0) + 1).commit()) {
                throw IOException("Could not remove Google credentials")
            }
            clearCache(context)
        }
    }

    fun clearCache(context: Context) {
        if (!context.getSharedPreferences("google_calendar_cache", Context.MODE_PRIVATE).edit().clear().commit()) {
            throw IOException("Could not clear Google calendar cache")
        }
    }

    fun configure(context: Context, clientId: String, clientSecret: String) {
        synchronized(lock) {
            val prefs = prefs(context)
            if (!prefs.edit().putString(MainActivity.KEY_CLIENT_ID, clientId)
                    .putString(MainActivity.KEY_CLIENT_SECRET, clientSecret)
                    .remove(MainActivity.KEY_ACCESS_TOKEN).remove(MainActivity.KEY_REFRESH_TOKEN)
                    .putBoolean(ENABLED, true).putLong(GENERATION, prefs.getLong(GENERATION, 0) + 1).commit()) {
                throw IOException("Could not save Google credentials")
            }
            clearCache(context)
        }
    }

    fun generation(context: Context) = prefs(context).getLong(GENERATION, 0)
    fun <T> ifCurrent(context: Context, generation: Long, action: () -> T): T = synchronized(lock) {
        if (generation(context) != generation) throw IOException("Google settings changed; retry")
        action()
    }
}

internal data class GoogleHttpResponse(val code: Int, val body: String)
internal data class GoogleRefreshResult(val events: List<CalendarEvent>, val failures: List<String>)

internal class GoogleCalendarRepository(
    context: Context,
    private val execute: (Request) -> GoogleHttpResponse = { request ->
        client.newCall(request).execute().use { GoogleHttpResponse(it.code, it.body?.string() ?: "") }
    }
) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
    private val cache = app.getSharedPreferences("google_calendar_cache", Context.MODE_PRIVATE)

    companion object {
        private const val CALENDARS = "calendars"
        private const val SNAPSHOT = "snapshot"
        private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS).build()
        private val lock = Any()
        private val timeFormat = DateTimeFormatter.ofPattern("h:mm a")
    }

    fun calendars(): List<CalendarInfo> = synchronized(lock) {
        check(GoogleSettings.enabled(app)) { "Google sync is off" }
        val generation = GoogleSettings.generation(app)
        val items = pages("https://www.googleapis.com/calendar/v3/users/me/calendarList")
        val array = JSONArray(items)
        GoogleSettings.ifCurrent(app, generation) {
            if (!cache.edit().putString(CALENDARS, array.toString()).commit()) {
                throw IOException("Could not save Google calendar list")
            }
        }
        parseCalendars(array)
    }

    fun cachedCalendars(): List<CalendarInfo> =
        parseCalendars(JSONArray(cache.getString(CALENDARS, "[]") ?: "[]"))

    fun createCalendar(name: String): CalendarInfo = synchronized(lock) {
        require(name.isNotBlank()) { "Enter a calendar name" }
        val generation = GoogleSettings.generation(app)
        val created = request("https://www.googleapis.com/calendar/v3/calendars",
            JSONObject().put("summary", name.trim()).put("timeZone", ZoneId.systemDefault().id))
        val id = created.getString("id")
        check(id.isNotBlank()) { "Calendar creation was not confirmed; refresh calendars before trying again" }
        created.put("accessRole", "owner")
        GoogleSettings.ifCurrent(app, generation) {
            val items = JSONArray(cache.getString(CALENDARS, "[]") ?: "[]")
            items.put(created)
            if (!cache.edit().putString(CALENDARS, items.toString()).commit())
                throw IOException("Calendar created, but its local list could not be saved. Refresh calendars.")
        }
        parseCalendars(JSONArray().put(created)).single()
    }

    private fun parseCalendars(items: JSONArray): List<CalendarInfo> = buildList {
        for (i in 0 until items.length()) {
            val item = items.getJSONObject(i)
            val role = item.optString("accessRole")
            add(CalendarInfo(item.getString("id"), item.optString("summary", "Unknown"),
                googleCalendarColor(item), role == "reader" || role == "freeBusyReader"))
        }
    }

    fun refresh(start: LocalDate, end: LocalDate, saveSnapshot: Boolean): GoogleRefreshResult =
        synchronized(lock) {
            check(GoogleSettings.enabled(app)) { "Google sync is off" }
            require(end >= start)
            val generation = GoogleSettings.generation(app)
            val calendars = calendars()
            val zone = ZoneId.systemDefault()
            val timeMin = start.atStartOfDay(zone).toInstant().toString()
            val timeMax = end.plusDays(1).atStartOfDay(zone).toInstant().toString()
            val entries = JSONArray()
            val failures = mutableListOf<String>()
            val oldSnapshot = cache.getString(SNAPSHOT, null)?.let(::JSONObject)
            val oldCoversRange = oldSnapshot != null &&
                LocalDate.parse(oldSnapshot.getString("start")) <= start &&
                LocalDate.parse(oldSnapshot.getString("end")) >= end
            var missingCache = false
            for (calendar in calendars.filter { GoogleSettings.calendarEnabled(app, it.id) }) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val url = "https://www.googleapis.com/calendar/v3/calendars/${Uri.encode(calendar.id)}/events" +
                    "?timeMin=${Uri.encode(timeMin)}&timeMax=${Uri.encode(timeMax)}" +
                    "&singleEvents=true&orderBy=startTime&maxResults=300"
                try {
                    val items = JSONArray(pages(url))
                    for (i in 0 until items.length()) {
                        parseEvent(items.getJSONObject(i), calendar.id, calendar.name, calendar.color, calendar.isReadOnly)
                    }
                    entries.put(JSONObject().put("id", calendar.id).put("name", calendar.name)
                        .put("color", calendar.color ?: JSONObject.NULL)
                        .put("readOnly", calendar.isReadOnly).put("items", items))
                } catch (e: InterruptedException) {
                    throw e
                } catch (e: Exception) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    failures.add("${calendar.name}: ${e.message ?: "sync failed"}")
                    val oldEntries = if (oldCoversRange) oldSnapshot!!.getJSONArray("calendars") else JSONArray()
                    val old = (0 until oldEntries.length()).map { oldEntries.getJSONObject(it) }
                        .firstOrNull { it.getString("id") == calendar.id }
                    if (old == null) missingCache = true else entries.put(old)
                }
            }
            val snapshot = JSONObject().put("start", start.toString()).put("end", end.toString())
                .put("calendars", entries)
            val events = parseSnapshot(snapshot, start, end)
            GoogleSettings.ifCurrent(app, generation) {
                if (saveSnapshot && !missingCache && !cache.edit().putString(SNAPSHOT, snapshot.toString()).commit()) {
                    throw IOException("Could not save Google calendar cache")
                }
            }
            GoogleRefreshResult(events, failures)
        }

    fun cached(start: LocalDate, end: LocalDate): List<CalendarEvent>? {
        if (!GoogleSettings.enabled(app)) return emptyList()
        val raw = cache.getString(SNAPSHOT, null) ?: return null
        val snapshot = JSONObject(raw)
        if (start < LocalDate.parse(snapshot.getString("start")) ||
            end > LocalDate.parse(snapshot.getString("end"))) return null
        return parseSnapshot(snapshot, start, end)
    }

    private fun parseSnapshot(snapshot: JSONObject, start: LocalDate, end: LocalDate): List<CalendarEvent> =
        buildList {
            val calendars = snapshot.getJSONArray("calendars")
            for (i in 0 until calendars.length()) {
                val calendar = calendars.getJSONObject(i)
                val id = calendar.getString("id")
                if (!GoogleSettings.calendarEnabled(app, id)) continue
                val name = calendar.getString("name")
                val items = calendar.getJSONArray("items")
                for (j in 0 until items.length()) {
                    val event = parseEvent(items.getJSONObject(j), id, name,
                        if (calendar.isNull("color")) null else calendar.getInt("color"),
                        calendar.getBoolean("readOnly"))
                    addAll(calendarOccurrenceDays(event, start, end))
                }
            }
        }

    internal fun parseEvent(item: JSONObject, calendarId: String, name: String, color: Int?, readOnly: Boolean): CalendarEvent {
        val start = item.optJSONObject("start") ?: throw IOException("Google event has no start")
        val end = item.optJSONObject("end") ?: throw IOException("Google event has no end")
        val allDay = start.has("date")
        val startText = start.optString(if (allDay) "date" else "dateTime")
        val endText = end.optString(if (allDay) "date" else "dateTime")
        require(startText.length >= 10 && endText.isNotEmpty()) { "Google event has invalid dates" }
        val startInstant = if (allDay) null else googleInstant(start)
        val endInstant = if (allDay) null else googleInstant(end)
        val zone = ZoneId.systemDefault()
        return CalendarEvent(
            title = item.optString("summary", "(No title)"),
            startTime = if (allDay) "All day" else startInstant!!.atZone(zone).format(timeFormat),
            endTime = if (allDay) "All day" else endInstant!!.atZone(zone).format(timeFormat),
            isAllDay = allDay, calendarName = name, calendarColor = color,
            isHoliday = name.contains("Holiday", ignoreCase = true),
            dateKey = if (allDay) startText else startInstant!!.atZone(zone).toLocalDate().toString(),
            eventId = item.optString("id"), calendarId = calendarId,
            isRecurring = item.has("recurringEventId") || item.has("recurrence"),
            location = item.optString("location"), description = item.optString("description"),
            isReadOnly = readOnly, startMillis = startInstant?.toEpochMilli(),
            endMillis = endInstant?.toEpochMilli(), allDayEndDate = if (allDay) endText else null,
            tag = item.optJSONObject("extendedProperties")?.optJSONObject("private")
                ?.optString("flip2calendar_tag", "") ?: "", source = CalendarSource.GOOGLE
        )
    }

    private fun googleInstant(value: JSONObject): Instant {
        val text = value.getString("dateTime")
        return try {
            OffsetDateTime.parse(text).toInstant()
        } catch (_: DateTimeParseException) {
            LocalDateTime.parse(text).atZone(
                ZoneId.of(value.optString("timeZone", ZoneId.systemDefault().id))).toInstant()
        }
    }

    fun pages(baseUrl: String): List<JSONObject> {
        val result = mutableListOf<JSONObject>()
        var page: String? = null
        do {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val separator = if (baseUrl.contains("?")) "&" else "?"
            val url = baseUrl + (page?.let { "${separator}pageToken=${Uri.encode(it)}" } ?: "")
            val response = request(url)
            val items = response.optJSONArray("items") ?: JSONArray()
            for (i in 0 until items.length()) result.add(items.getJSONObject(i))
            page = response.optString("nextPageToken").takeIf { it.isNotEmpty() }
        } while (page != null)
        return result
    }

    fun request(url: String, body: JSONObject? = null, method: String = if (body == null) "GET" else "POST",
                ifMatch: String? = null, expectedGeneration: Long? = null): JSONObject = synchronized(lock) {
        check(GoogleSettings.enabled(app)) { "Google sync is off" }
        val generation = expectedGeneration ?: GoogleSettings.generation(app)
        var token = GoogleSettings.ifCurrent(app, generation) {
            prefs.getString(MainActivity.KEY_ACCESS_TOKEN, null)
                ?.takeIf { it.isNotBlank() } ?: throw IOException("Google Calendar needs sign-in")
        }
        fun execute(): Pair<Int, String> {
            val builder = Request.Builder().url(url).header("Authorization", "Bearer $token")
            ifMatch?.let { builder.header("If-Match", it) }
            builder.method(method, body?.toString()?.toRequestBody("application/json; charset=utf-8".toMediaType()))
            val response = try {
                execute(builder.build())
            } catch (e: IOException) {
                android.util.Log.w("GoogleSync", googleFailureDescription(e))
                throw e
            }
            return response.code to response.body
        }
        var response = execute()
        if (response.first == 401) {
            token = refreshToken(generation)
            response = execute()
        }
        if (response.first !in 200..299) throw IOException("Google Calendar returned HTTP ${response.first}")
        GoogleSettings.ifCurrent(app, generation) {
            if (response.second.isBlank()) JSONObject() else JSONObject(response.second)
        }
    }

    private fun refreshToken(generation: Long): String {
        val refresh = prefs.getString(MainActivity.KEY_REFRESH_TOKEN, null)
            ?.takeIf { it.isNotBlank() } ?: throw IOException("Google Calendar needs sign-in again")
        val body = FormBody.Builder().add("refresh_token", refresh)
            .add("client_id", MainActivity.getClientId(app))
            .add("client_secret", MainActivity.getClientSecret(app))
            .add("grant_type", "refresh_token").build()
        val request = Request.Builder().url("https://oauth2.googleapis.com/token").post(body).build()
        val response = execute(request)
        if (response.code !in 200..299) throw IOException("Google token refresh failed (HTTP ${response.code})")
        if (response.body.isBlank()) throw IOException("Empty token response")
        val token = JSONObject(response.body).getString("access_token")
        GoogleSettings.ifCurrent(app, generation) {
            if (!prefs.edit().putString(MainActivity.KEY_ACCESS_TOKEN, token).commit()) {
                throw IOException("Could not save Google access token")
            }
        }
        return token
    }
}
