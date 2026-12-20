package com.evdeman.flip2calendar

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import java.net.UnknownHostException
import java.net.SocketTimeoutException
import java.time.LocalDate

internal fun googleFailureDescription(error: Throwable): String {
    val causes = generateSequence(error) { it.cause }.take(8).toList()
    return when {
        causes.any { it is UnknownHostException } -> "Google hostname lookup failed; check network/DNS. Cached events kept."
        causes.any { it is SocketTimeoutException } -> "Google request timed out; cached events kept."
        else -> Regex("HTTP \\d{3}").find(error.message.orEmpty())?.value?.let { "Google returned $it" }
            ?: "Google connection or response failed; cached events kept."
    }
}

internal data class CalendarRefreshResult(
    val local: List<CalendarEvent>?,
    val feeds: List<CalendarEvent>?,
    val google: List<CalendarEvent>?,
    val cloud: ICloudDisplayResult?,
    val notices: Map<CalendarSource, String>,
    val failures: List<String>
) {
    val summary: String get() = if (failures.isEmpty()) "All enabled calendars refreshed"
        else "Refresh incomplete: ${failures.joinToString("; ")}"
}

internal fun refreshCalendarSources(context: Context, from: LocalDate, through: LocalDate,
                                    saveGoogleSnapshot: Boolean = true): CalendarRefreshResult {
    val notices = linkedMapOf<CalendarSource, String>()
    val failures = mutableListOf<String>()
    fun <T> load(source: CalendarSource, name: String, work: () -> T): T? = try {
        work()
    } catch (e: CancellationException) {
        throw e
    } catch (e: InterruptedException) {
        throw e
    } catch (e: Exception) {
        val reason = when (source) {
            CalendarSource.GOOGLE -> googleFailureDescription(e)
            CalendarSource.ICLOUD -> (e as? ICloudSyncFailure)?.safeDescription ?: "connection or response failed"
            else -> "refresh failed; cached events kept"
        }
        notices[source] = "$name: $reason"
        failures.add("$name failed")
        Log.w("CalendarSync", "$name: $reason")
        null
    }
    val local = load(CalendarSource.LOCAL, "Device") {
        localDisplayEvents(LocalCalendarStore.get(context), from, through).also {
            notices[CalendarSource.LOCAL] = "Device: ${it.size} loaded"
        }
    }
    val feeds = load(CalendarSource.ICAL, "iCal") {
        val repository = IcsFeedRepository(context)
        val enabled = repository.feeds().filter { it.enabled }
        var failed = 0
        val events = enabled.flatMap { feed ->
            val data = try {
                repository.refresh(feed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed++
                Log.w("CalendarSync", "iCal refresh failed; using saved feed")
                repository.cached(feed.id)
            }
            if (data == null) emptyList() else IcsParser.parse(data, feed.name, rangeStart = from, rangeEnd = through)
                .map { it.copy(markerCalendarId = feed.id) }
        }
        if (failed > 0) failures.add("$failed iCal feed(s) failed")
        notices[CalendarSource.ICAL] = "iCal: ${enabled.size} feeds; ${events.size} loaded" +
            if (failed > 0) "; $failed failed; cache kept" else ""
        events
    }
    val google = load(CalendarSource.GOOGLE, "Google") {
        if (!GoogleSettings.enabled(context) || !GoogleSettings.connected(context)) {
            notices[CalendarSource.GOOGLE] = "Google: off or not connected"
            emptyList()
        } else {
            val result = GoogleCalendarRepository(context).refresh(from, through, saveGoogleSnapshot)
            notices[CalendarSource.GOOGLE] = "Google: ${result.events.size} loaded" +
                if (result.failures.isEmpty()) "" else "; ${result.failures.size} calendar(s) failed"
            if (result.failures.isNotEmpty()) failures.add("Google calendar refresh failed")
            try {
                GoogleReminders.reschedule(context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures.add("Google reminders failed")
                Log.w("GoogleSync", googleFailureDescription(e))
            }
            result.events
        }
    }
    val cloud = load(CalendarSource.ICLOUD, "iCloud") {
        val account = ICloudAccount.get(context)
        if (account.state()?.selected == null) {
            notices[CalendarSource.ICLOUD] = "iCloud: no selected calendar"
            ICloudDisplayResult(emptyList(), 0, 0)
        } else {
            val result = account.sync()
            account.refreshDisplayCache()
            val state = account.state() ?: throw java.io.IOException("iCloud account changed")
            account.display(state, from, through).also {
                notices[CalendarSource.ICLOUD] = "iCloud: ${it.events.size} loaded; ${result.pending} pending"
                if (result.pending > 0 || result.conflicts > 0 || result.uncertain > 0) {
                    failures.add(if (result.readOnly) "iCloud is read only; changes pending" else "iCloud changes need attention")
                    notices[CalendarSource.ICLOUD] = "${notices[CalendarSource.ICLOUD]}; changes need attention"
                }
            }
        }
    }
    return CalendarRefreshResult(local, feeds, google, cloud, notices, failures)
}
