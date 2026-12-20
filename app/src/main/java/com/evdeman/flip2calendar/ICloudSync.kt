package com.evdeman.flip2calendar

import android.database.sqlite.SQLiteException
import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrl

internal data class ICloudSyncResult(
    val pending: Int, val conflicts: Int, val uncertain: Int, val readOnly: Boolean, val downloaded: Int
)

internal class ICloudSyncFailure(val safeDescription: String) : IOException(safeDescription)
private class ICloudCalendarUnavailableException : IOException()

private inline fun <T> syncStep(stage: String, work: () -> T): T = try {
    work()
} catch (e: DavException) {
    val status = e.status?.takeIf { it in 100..599 }
    throw ICloudSyncFailure("$stage: ${if (status == null) "connection error" else "HTTP $status"}")
} catch (_: DavNotSentException) {
    throw ICloudSyncFailure("$stage: connection error")
} catch (_: DavCreateNotSentException) {
    throw ICloudSyncFailure("$stage: connection error")
} catch (_: DavResponseTooLargeException) {
    throw ICloudSyncFailure("$stage: response exceeds 8 MB")
} catch (e: DavInvalidResponseException) {
    val detail = when (e.problem) {
        DavResponseProblem.MISSING_ETAG -> "event is missing an ETag"
        DavResponseProblem.MISSING_CALENDAR_DATA -> "event data is missing"
        DavResponseProblem.INVALID_XML -> "invalid server XML"
    }
    throw ICloudSyncFailure("$stage: $detail")
} catch (_: ICloudCalendarUnavailableException) {
    throw ICloudSyncFailure("$stage: selected calendar unavailable")
} catch (e: DavResourceOutsideCalendarException) {
    val detail = when (e.mismatch) {
        DavResourceMismatch.HOST -> "different server"
        DavResourceMismatch.PORT -> "different port"
        DavResourceMismatch.COLLECTION -> "calendar address returned as event"
        DavResourceMismatch.PATH -> "different calendar path"
    }
    throw ICloudSyncFailure("$stage: $detail")
} catch (_: IOException) {
    throw ICloudSyncFailure("$stage: connection or server response error")
} catch (_: IllegalArgumentException) {
    throw ICloudSyncFailure("$stage: invalid calendar address or data")
} catch (_: SQLiteException) {
    throw ICloudSyncFailure("$stage: local storage error")
}

internal class ICloudSync(private val store: ICloudStore, private val client: CalDavClient) {
    fun sync(selected: DavCalendar): ICloudSyncResult = synchronized(this) {
        val calendar = syncStep("finding calendar") {
            val discovered = client.calendars().firstOrNull { it.url == selected.url }
            if (discovered == null) {
                store.selectCalendar(selected.copy(writable = false))
                throw ICloudCalendarUnavailableException()
            }
            store.selectCalendar(discovered)
            discovered
        }
        val calendarUrl = calendar.url.toString()
        syncStep("sending changes") { sendChanges(calendar) }
        val resources = syncStep("reading events") {
            val listed = client.resources(calendar)
            val listedUrls = listed.map { it.url }.toSet()
            val pending = store.operations(calendarUrl).map { it.eventId }.toSet()
            val missing = store.events(calendarUrl).filter { it.id !in pending && it.remoteUrl != null }
                .map { requireNotNull(it.remoteUrl).toHttpUrl() }.filter { it !in listedUrls }
            listed + missing.mapNotNull { url ->
                try {
                    client.readInCalendar(calendar, url)
                } catch (e: DavException) {
                    if (e.status == 404 || e.status == 410) null else throw e
                }
            }
        }
        syncStep("saving events") { store.refresh(calendar, resources) }
        val events = store.events(calendarUrl)
        ICloudSyncResult(store.operations(calendarUrl).size,
            events.count { it.error == "CONFLICT" }, events.count { it.error == "UNCERTAIN" },
            !calendar.writable, resources.size)
    }

    private fun sendChanges(calendar: DavCalendar) {
        val calendarUrl = calendar.url.toString()
        val blocked = mutableSetOf<String>()
        for (operation in store.operations(calendarUrl)) {
            if (operation.eventId in blocked) continue
            val event = store.events(calendarUrl).firstOrNull { it.id == operation.eventId }
                ?: throw IOException("A pending calendar event is missing")
            if (event.error == "CONFLICT") {
                blocked.add(event.id)
                continue
            }
            if (!calendar.writable) {
                store.setError(event.id, "READ_ONLY")
                blocked.add(event.id)
                continue
            }
            try {
                when (operation.kind) {
                    "CREATE" -> {
                        val payload = requireNotNull(operation.data)
                        if (operation.attempted) {
                            val matches = client.resources(calendar).filter { eventHasUid(it.calendarData, event.uid) }
                            when {
                                matches.size == 1 && sameCalendarData(matches.single().calendarData, payload) ->
                                    store.complete(operation, matches.single())
                                matches.isEmpty() -> {
                                    store.setError(event.id, "UNCERTAIN")
                                    blocked.add(event.id)
                                }
                                else -> {
                                    store.setError(event.id, "CONFLICT")
                                    blocked.add(event.id)
                                }
                            }
                        } else {
                            store.markAttempted(operation)
                            val created = try {
                                client.create(calendar, event.uid, payload)
                            } catch (e: DavCreateNotSentException) {
                                store.markNotAttempted(operation)
                                throw e
                            }
                            val actual = client.readInCalendar(calendar, created.url)
                            if (store.complete(operation, actual)) blocked.add(event.id)
                        }
                    }
                    "UPDATE" -> {
                        val resource = event.asResource()
                        val payload = requireNotNull(operation.data)
                        try {
                            val updated = client.update(calendar, resource, payload)
                            val actual = client.readInCalendar(calendar, updated.url)
                            if (store.complete(operation, actual)) blocked.add(event.id)
                        } catch (e: DavConflictException) {
                            val latest = client.readInCalendar(calendar, resource.url)
                            if (sameCalendarData(latest.calendarData, payload)) store.complete(operation, latest)
                            else {
                                store.setError(event.id, "CONFLICT")
                                blocked.add(event.id)
                            }
                        }
                    }
                    "DELETE" -> {
                        try {
                            client.delete(calendar, event.asResource())
                            store.complete(operation, null)
                        } catch (e: DavException) {
                            if (e.status == 404) store.complete(operation, null) else throw e
                        }
                    }
                    else -> throw IOException("Unsupported pending calendar operation")
                }
            } catch (e: DavConflictException) {
                store.setError(event.id, "CONFLICT")
                blocked.add(event.id)
            } catch (e: DavException) {
                if (e.status == 404 && operation.kind != "CREATE") {
                    store.setError(event.id, "CONFLICT")
                    blocked.add(event.id)
                } else {
                    store.setError(event.id, "NETWORK")
                    throw e
                }
            } catch (e: IOException) {
                store.setError(event.id, "NETWORK")
                throw e
            }
        }
    }

    private fun ICloudEventRecord.asResource(): DavResource {
        val url = remoteUrl ?: throw IOException("Pending calendar event has no server URL")
        val version = etag ?: throw IOException("Pending calendar event has no server ETag")
        return DavResource(url.toHttpUrl(), version, serverData.orEmpty())
    }
}

internal fun eventHasUid(data: String, uid: String): Boolean {
    val unfolded = mutableListOf<String>()
    for (line in data.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
        if ((line.startsWith(' ') || line.startsWith('\t')) && unfolded.isNotEmpty()) {
            unfolded[unfolded.lastIndex] += line.substring(1)
        } else unfolded.add(line)
    }
    var depth = 0
    for (line in unfolded) {
        when {
            line.equals("BEGIN:VEVENT", true) && depth == 0 -> depth = 1
            depth > 0 && line.startsWith("BEGIN:", true) -> depth++
            depth > 0 && line.startsWith("END:", true) -> depth--
            depth == 1 && line.substringBefore(':').substringBefore(';').equals("UID", true) &&
                line.substringAfter(':', "") == uid -> return true
        }
    }
    return false
}

internal fun sameCalendarData(first: String, second: String): Boolean =
    first.replace("\r\n", "\n").replace('\r', '\n') == second.replace("\r\n", "\n").replace('\r', '\n')
