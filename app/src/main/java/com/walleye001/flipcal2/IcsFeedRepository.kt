package com.walleye001.flipcal2

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class IcsFeed(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val alertsEnabled: Boolean = true
)

class IcsFeedRepository(private val context: Context) {
    companion object {
        const val PREFS_NAME = "ics_feeds"
        const val FEEDS_KEY = "feeds"
        const val CACHE_PREFIX = "cache:"
        private val refreshLock = Any()
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun feeds(): List<IcsFeed> {
        val raw = prefs.getString(FEEDS_KEY, "[]") ?: "[]"
        val array = JSONArray(raw)
        return buildList {
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                add(IcsFeed(
                    o.getString("id"),
                    o.optString("name", "Remote calendar"),
                    o.getString("url"),
                    o.optBoolean("enabled", true),
                    o.optBoolean("alertsEnabled", true)
                ))
            }
        }
    }

    fun save(feeds: List<IcsFeed>) {
        val array = JSONArray()
        feeds.forEach {
            array.put(JSONObject().apply {
                put("id", it.id)
                put("name", it.name)
                put("url", it.url)
                put("enabled", it.enabled)
                put("alertsEnabled", it.alertsEnabled)
            })
        }
        prefs.edit().putString(FEEDS_KEY, array.toString()).apply()
        IcsFeedReminderScheduler.enqueueAll(context)
    }

    fun cached(feedId: String): String? = prefs.getString(CACHE_PREFIX + feedId, null)

    fun cache(feedId: String, ics: String) {
        prefs.edit().putString(CACHE_PREFIX + feedId, ics).apply()
    }

    fun refresh(feed: IcsFeed): String {
        val normalized = normalizeUrl(feed.url)
        val url = URL(normalized)
        val connection = url.openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        connection.requestMethod = "GET"
        connection.instanceFollowRedirects = true
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw IcsFeedException("HTTP $code")
            if (!body.contains("BEGIN:VCALENDAR", ignoreCase = true))
                throw IcsFeedException("Response is not an iCalendar feed")
            IcsParser.parse(body, feed.name)
            synchronized(refreshLock) {
                val old = cached(feed.id)
                cache(feed.id, body)
                if (old != null && feed.alertsEnabled && !AppVisibility.isVisible()) {
                    val previous = IcsParser.feedChanges(old).map { it.uid }.toSet()
                    IcsParser.feedChanges(body).filter { it.uid !in previous }.forEach {
                        NewEventNotifications.notify(context, feed.id, it)
                    }
                }
            }
            IcsFeedReminderScheduler.enqueueFeed(context, feed.id)
            return body
        } finally {
            connection.disconnect()
        }
    }

    fun normalizeUrl(input: String): String {
        val trimmed = input.trim()
        return when {
            trimmed.startsWith("webcal://", ignoreCase = true) ->
                "https://" + trimmed.substringAfter("://")
            trimmed.startsWith("webcals://", ignoreCase = true) ->
                "https://" + trimmed.substringAfter("://")
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            else -> throw IcsFeedException("Enter an http, https, webcal, or webcals URL")
        }
    }
}

class IcsFeedException(message: String) : Exception(message)
