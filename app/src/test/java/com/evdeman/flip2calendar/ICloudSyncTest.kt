package com.evdeman.flip2calendar

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ICloudSyncTest {
    private val store get() = ICloudStore.get(RuntimeEnvironment.getApplication(), UUID.fromString("22222222-2222-4222-8222-222222222222"))
    private val calendar = DavCalendar("https://caldav.icloud.com/home/family/".toHttpUrl(), "Family", true)
    private val data = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:test-uid\r\nSUMMARY:Test\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"

    @Before fun setup() = store.clear()
    @After fun cleanup() = store.clear()

    private class FakeServer : DavTransport {
        var saved: String? = null
        var etag = "\"v1\""
        var putCount = 0
        var loseCreateResponse = false
        var failCreateBeforeSave = false
        var failCreateBeforeSend = false
        var failReadBeforeSend = false
        var failReport = false
        var reportResponse: DavResponse? = null
        var reportFailure: IOException? = null
        var getResponse: DavResponse? = null
        var addServerProperty = false
        var writable = true
        private fun xml(href: String, props: String) = """
            <d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
            <d:response><d:href>$href</d:href><d:propstat><d:prop>$props</d:prop>
            <d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>
        """.trimIndent()

        override fun execute(request: DavRequest): DavResponse = when (request.method) {
            "PROPFIND" -> when (request.url.encodedPath) {
                "/.well-known/caldav" -> DavResponse(207, xml("/", "<d:current-user-principal><d:href>/principal/</d:href></d:current-user-principal>"))
                "/principal/" -> DavResponse(207, xml("/principal/", "<c:calendar-home-set><d:href>/home/</d:href></c:calendar-home-set>"))
                else -> DavResponse(207, xml("/home/family/", "<d:resourcetype><c:calendar/></d:resourcetype>" +
                    if (writable) "<d:current-user-privilege-set><d:privilege><d:write/></d:privilege></d:current-user-privilege-set>" else ""))
            }
            "REPORT" -> {
                if (failReport) throw IOException("Simulated report failure")
                reportFailure?.let { throw it }
                val value = saved
                reportResponse ?: if (value == null) DavResponse(207, "<d:multistatus xmlns:d=\"DAV:\"/>")
                else DavResponse(207, xml("/home/family/test-uid.ics",
                    "<d:getetag>&quot;${etag.trim('"')}&quot;</d:getetag><c:calendar-data>" +
                        value.replace("&", "&amp;").replace("<", "&lt;") + "</c:calendar-data>"))
            }
            "PUT" -> {
                putCount++
                if (failCreateBeforeSend) {
                    failCreateBeforeSend = false
                    throw DavNotSentException()
                }
                if (failCreateBeforeSave) {
                    failCreateBeforeSave = false
                    throw IOException("Simulated network failure")
                }
                if (request.headers["If-None-Match"] == "*" && saved != null ||
                    request.headers["If-Match"] != null && request.headers["If-Match"] != etag) {
                    DavResponse(412, "")
                } else {
                    saved = if (addServerProperty) request.body?.replace("END:VEVENT", "X-SERVER:extra\r\nEND:VEVENT")
                        else request.body
                    if (loseCreateResponse) {
                        loseCreateResponse = false
                        throw IOException("Simulated lost response")
                    }
                    DavResponse(201, "", etag)
                }
            }
            "GET" -> {
                if (failReadBeforeSend) {
                    failReadBeforeSend = false
                    throw DavNotSentException()
                }
                getResponse ?: if (saved == null) DavResponse(404, "") else DavResponse(200, saved!!, etag)
            }
            "DELETE" -> if (request.headers["If-Match"] != etag) DavResponse(412, "") else {
                saved = null
                DavResponse(204, "")
            }
            else -> throw AssertionError("Unexpected method")
        }
    }

    @Test
    fun lostCreateResponseIsRecoveredWithoutAnotherCreate() {
        val server = FakeServer().apply { loseCreateResponse = true }
        val id = store.queueCreate(calendar, "test-uid", data)
        val sync = ICloudSync(store, CalDavClient(server))
        assertThrows(IOException::class.java) { sync.sync(calendar) }
        assertEquals("NETWORK", store.events(calendar.url.toString()).single().error)
        assertEquals(0, sync.sync(calendar).pending)
        assertEquals(1, server.putCount)
        assertEquals(id, store.events(calendar.url.toString()).single().id)
    }

    @Test
    fun concurrentRemoteChangeRemainsAVisibleConflict() {
        val server = FakeServer().apply { saved = data }
        val sync = ICloudSync(store, CalDavClient(server))
        sync.sync(calendar)
        val id = store.events(calendar.url.toString()).single().id
        val local = data.replace("SUMMARY:Test", "SUMMARY:Local")
        store.queueUpdate(calendar, id, local)
        server.saved = data.replace("SUMMARY:Test", "SUMMARY:Remote")
        server.etag = "\"v2\""
        val result = sync.sync(calendar)
        assertEquals(1, result.conflicts)
        val event = store.events(calendar.url.toString()).single()
        assertEquals(local, event.localData)
        assertEquals(server.saved?.replace("\r\n", "\n"), event.latestData)
        assertEquals(1, result.pending)
    }

    @Test
    fun uncertainCreateIsNotRetriedWithoutEvidence() {
        val server = FakeServer().apply { failCreateBeforeSave = true }
        store.queueCreate(calendar, "test-uid", data)
        val sync = ICloudSync(store, CalDavClient(server))
        assertThrows(IOException::class.java) { sync.sync(calendar) }
        assertEquals(1, sync.sync(calendar).uncertain)
        assertEquals(1, sync.sync(calendar).uncertain)
        assertEquals(1, server.putCount)
        assertEquals(1, store.operations(calendar.url.toString()).size)
    }

    @Test
    fun createDefinitelyNotSentCanBeRetriedWhenBackOnline() {
        val server = FakeServer().apply { failCreateBeforeSend = true }
        store.queueCreate(calendar, "test-uid", data)
        val sync = ICloudSync(store, CalDavClient(server))
        assertThrows(IOException::class.java) { sync.sync(calendar) }
        assertEquals(false, store.operations(calendar.url.toString()).single().attempted)
        assertEquals(0, sync.sync(calendar).pending)
        assertEquals(2, server.putCount)
        assertEquals(data, server.saved)
    }

    @Test
    fun failedReadAfterCreateDoesNotRetryTheCreate() {
        val server = FakeServer().apply { failReadBeforeSend = true }
        store.queueCreate(calendar, "test-uid", data)
        val sync = ICloudSync(store, CalDavClient(server))
        assertThrows(IOException::class.java) { sync.sync(calendar) }
        assertEquals(true, store.operations(calendar.url.toString()).single().attempted)
        assertEquals(0, sync.sync(calendar).pending)
        assertEquals(1, server.putCount)
    }

    @Test
    fun permissionLossNeverWritesElsewhere() {
        val server = FakeServer().apply { writable = false }
        store.queueCreate(calendar, "test-uid", data)
        val result = ICloudSync(store, CalDavClient(server)).sync(calendar)
        assertEquals(true, result.readOnly)
        assertEquals(0, server.putCount)
        assertEquals("READ_ONLY", store.events(calendar.url.toString()).single().error)
    }

    @Test
    fun reportsSafeFailureDetailsWithoutServerOrAccountData() {
        val server = FakeServer()
        val sync = ICloudSync(store, CalDavClient(server))
        server.reportResponse = DavResponse(403, "private calendar and fake-password")
        val http = assertThrows(ICloudSyncFailure::class.java) { sync.sync(calendar) }
        assertEquals("reading events: HTTP 403", http.safeDescription)

        server.reportResponse = DavResponse(207, """<d:multistatus xmlns:d="DAV:"
            xmlns:c="urn:ietf:params:xml:ns:caldav"><d:response><d:href>/home/family/private.ics</d:href>
            <d:propstat><d:prop><c:calendar-data>private calendar</c:calendar-data></d:prop>
            <d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>""")
        server.getResponse = DavResponse(200, "private calendar")
        val missing = assertThrows(ICloudSyncFailure::class.java) { sync.sync(calendar) }
        assertEquals("reading events: event is missing an ETag", missing.safeDescription)

        server.reportResponse = null
        server.reportFailure = DavResponseTooLargeException()
        val large = assertThrows(ICloudSyncFailure::class.java) { sync.sync(calendar) }
        assertEquals("reading events: response exceeds 8 MB", large.safeDescription)

        server.reportFailure = IOException("fake-password private@example.invalid")
        val offline = assertThrows(ICloudSyncFailure::class.java) { sync.sync(calendar) }
        assertEquals("reading events: connection or server response error", offline.safeDescription)
        assertEquals(null, offline.cause)
    }

    @Test
    fun failedEventFetchPreservesCachedEvents() {
        val server = FakeServer().apply { saved = data }
        val sync = ICloudSync(store, CalDavClient(server))
        sync.sync(calendar)
        val before = store.events(calendar.url.toString())
        server.reportResponse = DavResponse(207, """<d:multistatus xmlns:d="DAV:"><d:response>
            <d:href>/home/family/test-uid.ics</d:href><d:propstat><d:prop><d:getetag>&quot;v2&quot;</d:getetag>
            </d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>""")
        server.getResponse = DavResponse(403, "")

        val error = assertThrows(ICloudSyncFailure::class.java) { sync.sync(calendar) }
        assertEquals("reading events: HTTP 403", error.safeDescription)
        assertEquals(before, store.events(calendar.url.toString()))
    }

    @Test
    fun permissionLossDoesNotClearAnExistingConflict() {
        val server = FakeServer().apply { saved = data }
        val sync = ICloudSync(store, CalDavClient(server))
        sync.sync(calendar)
        val id = store.events(calendar.url.toString()).single().id
        store.queueUpdate(calendar, id, data.replace("SUMMARY:Test", "SUMMARY:Local"))
        store.setError(id, "CONFLICT")
        server.writable = false
        assertEquals(1, sync.sync(calendar).conflicts)
        assertEquals("CONFLICT", store.events(calendar.url.toString()).single().error)
        assertEquals(0, server.putCount)
    }

    @Test
    fun serverChangesBlockSubsequentQueuedWrites() {
        val server = FakeServer().apply { addServerProperty = true }
        val id = store.queueCreate(calendar, "test-uid", data)
        store.queueUpdate(calendar, id, data.replace("SUMMARY:Test", "SUMMARY:Local"))
        val result = ICloudSync(store, CalDavClient(server)).sync(calendar)
        assertEquals(1, server.putCount)
        assertEquals(1, result.conflicts)
        assertEquals(1, result.pending)
        assertEquals(true, server.saved!!.contains("X-SERVER:extra"))
    }

    @Test
    fun serverPropertiesSurviveAnotherEditAfterRefreshFails() {
        val server = FakeServer().apply { addServerProperty = true; failReport = true }
        val id = store.queueCreate(calendar, "test-uid", data)
        val sync = ICloudSync(store, CalDavClient(server))

        assertThrows(IOException::class.java) { sync.sync(calendar) }
        val current = store.events(calendar.url.toString()).single()
        assertEquals(0, store.pendingCount())
        assertEquals(server.saved, current.localData)
        store.queueUpdate(calendar, id, current.localData!!.replace("SUMMARY:Test", "SUMMARY:Edited"))

        server.addServerProperty = false
        server.failReport = false
        assertEquals(0, sync.sync(calendar).pending)
        assertEquals(true, server.saved!!.contains("X-SERVER:extra"))
        assertEquals(true, server.saved!!.contains("SUMMARY:Edited"))
    }

    @Test
    fun serverChangeStillBlocksQueuedEditWhenRefreshFails() {
        val server = FakeServer().apply { addServerProperty = true; failReport = true }
        val id = store.queueCreate(calendar, "test-uid", data)
        store.queueUpdate(calendar, id, data.replace("SUMMARY:Test", "SUMMARY:Edited"))
        val sync = ICloudSync(store, CalDavClient(server))

        assertThrows(IOException::class.java) { sync.sync(calendar) }
        assertEquals("CONFLICT", store.events(calendar.url.toString()).single().error)
        assertEquals(false, store.events(calendar.url.toString()).single().latestKnown)
        assertEquals(1, store.pendingCount())

        server.failReport = false
        assertEquals(1, sync.sync(calendar).conflicts)
        assertEquals(1, server.putCount)
        assertEquals(true, server.saved!!.contains("X-SERVER:extra"))
    }

    @Test
    fun queuedCreateUpdateAndDeleteAreAppliedInOrder() {
        val server = FakeServer()
        val id = store.queueCreate(calendar, "test-uid", data)
        store.queueUpdate(calendar, id, data.replace("SUMMARY:Test", "SUMMARY:Edited"))
        store.queueDelete(calendar, id)
        val result = ICloudSync(store, CalDavClient(server)).sync(calendar)
        assertEquals(2, server.putCount)
        assertEquals(null, server.saved)
        assertEquals(0, result.pending)
        assertEquals(emptyList<ICloudEventRecord>(), store.events(calendar.url.toString()))
    }

    @Test
    fun createdEventRemainsVisibleAfterServerRefresh() {
        val date = LocalDate.of(2026, 6, 2)
        val event = LocalEvent("local", "icloud:account", "Test event", date, 540, 600, false,
            "", "", "", "", emptyList())
        val data = ICalendarCodec.create(event, "test-uid", ZoneId.of("UTC"))
        store.queueCreate(calendar, "test-uid", data)
        val result = ICloudSync(store, CalDavClient(FakeServer())).sync(calendar)

        assertEquals(0, result.pending)
        val state = ICloudAccountState("icloud:account", calendar, store.events(calendar.url.toString()), 0)
        val display = iCloudDisplayEvents(state, date, date, ZoneId.of("UTC"))
        assertEquals(0, display.unsupported)
        assertEquals(listOf("Test event"), display.events.map { it.title })
    }

    @Test
    fun keepsConfirmedEventWhenReportTemporarilyOmitsIt() {
        val date = LocalDate.of(2026, 6, 2)
        val event = LocalEvent("local", "icloud:account", "Test event", date, 540, 600, false,
            "", "", "", "", emptyList())
        val data = ICalendarCodec.create(event, "test-uid", ZoneId.of("UTC"))
        store.queueCreate(calendar, "test-uid", data)
        val server = FakeServer().apply {
            reportResponse = DavResponse(207, "<d:multistatus xmlns:d=\"DAV:\"/>")
        }

        val result = ICloudSync(store, CalDavClient(server)).sync(calendar)

        assertEquals(1, result.downloaded)
        val state = ICloudAccountState("icloud:account", calendar, store.events(calendar.url.toString()), 0)
        assertEquals(listOf("Test event"), iCloudDisplayEvents(state, date, date, ZoneId.of("UTC"))
            .events.map { it.title })
    }

    @Test
    fun confirmsMissingEventsBeforeRemovingThemAndPreservesThemOnReadFailure() {
        val server = FakeServer().apply { saved = data }
        val sync = ICloudSync(store, CalDavClient(server))
        sync.sync(calendar)
        val before = store.events(calendar.url.toString())
        server.reportResponse = DavResponse(207, "<d:multistatus xmlns:d=\"DAV:\"/>")
        server.getResponse = DavResponse(403, "")

        assertThrows(ICloudSyncFailure::class.java) { sync.sync(calendar) }
        assertEquals(before, store.events(calendar.url.toString()))

        server.getResponse = DavResponse(404, "")
        assertEquals(0, sync.sync(calendar).downloaded)
        assertEquals(emptyList<ICloudEventRecord>(), store.events(calendar.url.toString()))
    }
}
