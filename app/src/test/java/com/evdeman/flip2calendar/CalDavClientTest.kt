package com.evdeman.flip2calendar

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.UnknownHostException
import java.net.InetAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class CalDavClientTest {
    private fun response(href: String, props: String, rejected: String = "") = """
        <d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
          <d:response><d:href>$href</d:href>
            <d:propstat><d:prop>$props</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
            $rejected
          </d:response>
        </d:multistatus>
    """.trimIndent()

    @Test
    fun createsCalendarInDiscoveredHomeEscapesNamesAndDoesNotRepeatDeniedWrites() {
        val requests = mutableListOf<DavRequest>()
        fun transport(status: Int) = DavTransport { request ->
            requests.add(request)
            when (requests.size % 3) {
                1 -> DavResponse(207, response("/", "<d:current-user-principal><d:href>/principal/</d:href></d:current-user-principal>"))
                2 -> DavResponse(207, response("/principal/", "<c:calendar-home-set><d:href>/home/</d:href></c:calendar-home-set>"))
                else -> DavResponse(status, "")
            }
        }
        CalDavClient(transport(201)).createCalendar("Family & Friends <2026>")
        val create = requests.last()
        assertEquals("MKCALENDAR", create.method)
        assertTrue(create.url.encodedPath.startsWith("/home/"))
        assertTrue(create.url.encodedPath.endsWith("/"))
        assertTrue(create.body!!.contains("Family &amp; Friends &lt;2026&gt;"))
        assertTrue(create.body!!.contains("VEVENT"))
        assertThrows(DavException::class.java) { CalDavClient(transport(403)).createCalendar("Denied") }
        assertEquals(2, requests.count { it.method == "MKCALENDAR" })
    }

    @Test
    fun discoversPrincipalHomeAndPermissionsWithoutTrustingRejectedProperties() {
        val requests = mutableListOf<DavRequest>()
        val replies = ArrayDeque(listOf(
            DavResponse(207, response("/", "<d:current-user-principal><d:href>/principal/</d:href></d:current-user-principal>")),
            DavResponse(207, response("/principal/", "<c:calendar-home-set><d:href>/home/</d:href></c:calendar-home-set>")),
            DavResponse(207, response("/home/family/",
                "<d:displayname>Family</d:displayname><d:resourcetype><c:calendar/></d:resourcetype>",
                """<d:propstat><d:prop><d:current-user-privilege-set><d:privilege><d:write/></d:privilege>
                    </d:current-user-privilege-set></d:prop><d:status>HTTP/1.1 403 Forbidden</d:status></d:propstat>"""))
        ))
        val calendars = CalDavClient(DavTransport { requests.add(it); replies.removeFirst() }).calendars()
        assertEquals(listOf("PROPFIND", "PROPFIND", "PROPFIND"), requests.map { it.method })
        assertEquals("/principal/", requests[1].url.encodedPath)
        assertEquals("/home/", requests[2].url.encodedPath)
        assertEquals("Family", calendars.single().name)
        assertFalse(calendars.single().writable)
    }

    @Test
    fun readsResourcesAndUsesConditionalWrites() {
        val requests = mutableListOf<DavRequest>()
        val data = "BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n"
        val replies = ArrayDeque(listOf(
            DavResponse(207, response("/home/family/one.ics",
                "<d:getetag>&quot;v1&quot;</d:getetag><c:calendar-data>$data</c:calendar-data>")),
            DavResponse(201, "", "\"v1\""),
            DavResponse(204, "", "\"v2\""),
            DavResponse(204, "")
        ))
        val client = CalDavClient(DavTransport { requests.add(it); replies.removeFirst() })
        val calendar = DavCalendar("https://caldav.icloud.com/home/family/".toHttpUrl(), "Family", true)
        val existing = client.resources(calendar).single()
        assertEquals("\"v1\"", existing.etag)
        assertTrue(existing.calendarData.contains("BEGIN:VCALENDAR"))
        val created = client.create(calendar, "sample-uid", data)
        val updated = client.update(calendar, created, data)
        client.delete(calendar, updated)
        assertEquals("/home/family/sample-uid.ics", requests[1].url.encodedPath)
        assertEquals("*", requests[1].headers["If-None-Match"])
        assertEquals("\"v1\"", requests[2].headers["If-Match"])
        assertEquals("\"v2\"", requests[3].headers["If-Match"])
    }

    @Test
    fun fetchesEventWhenReportOmitsDataOrEtag() {
        val requests = mutableListOf<DavRequest>()
        val replies = ArrayDeque(listOf(
            DavResponse(207, response("/home/family/one.ics",
                "<d:getetag>&quot;report-version&quot;</d:getetag>",
                """<d:propstat><d:prop><c:calendar-data/></d:prop>
                    <d:status>HTTP/1.1 404 Not Found</d:status></d:propstat>""")),
            DavResponse(200, "BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n", "\"get-version\""),
            DavResponse(207, response("/home/family/two.ics",
                "<c:calendar-data>old data</c:calendar-data>")),
            DavResponse(200, "fresh data", "\"fresh-version\"")
        ))
        val client = CalDavClient(DavTransport { requests.add(it); replies.removeFirst() })
        val calendar = DavCalendar("https://caldav.icloud.com/home/family/".toHttpUrl(), "Family", true)
        val first = client.resources(calendar).single()
        val second = client.resources(calendar).single()
        assertEquals("\"get-version\"", first.etag)
        assertTrue(first.calendarData.contains("BEGIN:VCALENDAR"))
        assertEquals("\"fresh-version\"", second.etag)
        assertEquals("fresh data", second.calendarData)
        assertEquals(listOf("REPORT", "GET", "REPORT", "GET"), requests.map { it.method })
    }

    @Test
    fun skipsCollectionMetadataWhenReportAlsoContainsEvents() {
        val body = """<d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
            <d:response><d:href>/home/family/</d:href><d:propstat><d:prop>
            <d:getetag>&quot;collection&quot;</d:getetag></d:prop><d:status>HTTP/1.1 200 OK</d:status>
            </d:propstat></d:response><d:response><d:href>/home/family/one.ics</d:href>
            <d:propstat><d:prop><d:getetag>&quot;v1&quot;</d:getetag><c:calendar-data>event data</c:calendar-data>
            </d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>"""
        val requests = mutableListOf<DavRequest>()
        val client = CalDavClient(DavTransport { requests.add(it); DavResponse(207, body) })
        val calendar = DavCalendar("https://caldav.icloud.com/home/family/".toHttpUrl(), "Family", true)
        val events = client.resources(calendar)
        assertEquals(1, events.size)
        assertEquals("/home/family/one.ics", events.single().url.encodedPath)
        assertEquals(listOf("REPORT"), requests.map { it.method })
    }

    @Test
    fun doesNotTreatCollectionOnlyResponseAsAnEmptyCalendar() {
        val body = response("/home/family/", "<d:getetag>&quot;collection&quot;</d:getetag>")
        val client = CalDavClient(DavTransport { DavResponse(207, body) })
        val calendar = DavCalendar("https://caldav.icloud.com/home/family/".toHttpUrl(), "Family", true)
        val error = assertThrows(DavResourceOutsideCalendarException::class.java) {
            client.resources(calendar)
        }
        assertEquals(DavResourceMismatch.COLLECTION, error.mismatch)
    }

    @Test
    fun skipsCollectionAndFetchesEventWhenReportOmitsData() {
        val body = """<d:multistatus xmlns:d="DAV:">
            <d:response><d:href>/home/family/</d:href><d:propstat><d:prop>
            <d:getetag>&quot;collection&quot;</d:getetag></d:prop><d:status>HTTP/1.1 200 OK</d:status>
            </d:propstat></d:response><d:response><d:href>/home/family/one.ics</d:href>
            <d:propstat><d:prop><d:getetag>&quot;v1&quot;</d:getetag></d:prop>
            <d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>"""
        val replies = ArrayDeque(listOf(DavResponse(207, body), DavResponse(200, "event data", "\"v2\"")))
        val client = CalDavClient(DavTransport { replies.removeFirst() })
        val calendar = DavCalendar("https://caldav.icloud.com/home/family/".toHttpUrl(), "Family", true)
        val result = client.resources(calendar).single()
        assertEquals("event data", result.calendarData)
        assertEquals("\"v2\"", result.etag)
        assertTrue(replies.isEmpty())
    }

    @Test
    fun failedFallbackNeverSilentlyDropsEvents() {
        val replies = ArrayDeque(listOf(
            DavResponse(207, response("/home/family/one.ics", "<d:getetag>&quot;v1&quot;</d:getetag>")),
            DavResponse(403, "")
        ))
        val client = CalDavClient(DavTransport { replies.removeFirst() })
        val calendar = DavCalendar("https://caldav.icloud.com/home/family/".toHttpUrl(), "Family", true)
        val error = assertThrows(DavException::class.java) { client.resources(calendar) }
        assertEquals(403, error.status)
    }

    @Test
    fun classifiesOutOfCalendarAddressesWithoutIncludingThemInErrors() {
        val client = CalDavClient(DavTransport { throw AssertionError("Unexpected network request") })
        val calendar = DavCalendar("https://caldav.icloud.com/home/family/".toHttpUrl(), "Family", true)
        val cases = listOf(
            "https://other.icloud.com/home/family/private.ics" to DavResourceMismatch.HOST,
            "https://caldav.icloud.com:8443/home/family/private.ics" to DavResourceMismatch.PORT,
            "https://caldav.icloud.com/home/family/" to DavResourceMismatch.COLLECTION,
            "https://caldav.icloud.com/home/other/private.ics" to DavResourceMismatch.PATH
        )
        for ((url, expected) in cases) {
            val error = assertThrows(DavResourceOutsideCalendarException::class.java) {
                client.readInCalendar(calendar, url.toHttpUrl())
            }
            assertEquals(expected, error.mismatch)
            assertFalse(error.message.orEmpty().contains("private"))
        }
    }

    @Test
    fun rejectsReadOnlyForeignResourcesConflictsAndUntrustedHosts() {
        val client = CalDavClient(DavTransport { DavResponse(412, "") })
        val url = "https://caldav.icloud.com/home/family/".toHttpUrl()
        val calendar = DavCalendar(url, "Family", true)
        val event = DavResource("https://caldav.icloud.com/home/family/event.ics".toHttpUrl(), "\"old\"", "old")
        assertThrows(IllegalStateException::class.java) { client.create(calendar.copy(writable = false), "uid", "data") }
        assertThrows(DavConflictException::class.java) { client.update(calendar, event, "data") }
        assertThrows(IllegalArgumentException::class.java) {
            client.delete(calendar, event.copy(url = "https://caldav.icloud.com/home/other/event.ics".toHttpUrl()))
        }
        assertThrows(IllegalArgumentException::class.java) {
            client.readInCalendar(calendar, calendar.url)
        }
        assertThrows(IllegalArgumentException::class.java) { requireICloudUrl("https://icloud.com.evil.example/".toHttpUrl()) }
        assertThrows(IllegalArgumentException::class.java) { requireICloudUrl("http://caldav.icloud.com/".toHttpUrl()) }
    }

    @Test
    fun failsExplicitlyOnInvalidXmlAndHttpErrors() {
        val broken = CalDavClient(DavTransport { DavResponse(207, "<bad/>") })
        assertThrows(IOException::class.java) { broken.calendars() }
        val malformed = CalDavClient(DavTransport {
            DavResponse(207, "<d:multistatus xmlns:d=\"DAV:\"><d:response>private-data</d:multistatus>")
        })
        val parseError = assertThrows(IOException::class.java) { malformed.calendars() }
        assertFalse(parseError.message.orEmpty().contains("private-data"))
        val unauthorized = CalDavClient(DavTransport { DavResponse(401, "server details") })
        val error = assertThrows(DavException::class.java) { unauthorized.calendars() }
        assertEquals(401, error.status)
        assertFalse(error.message.orEmpty().contains("server details"))
        val offline = CalDavClient(DavTransport { throw IOException("offline") })
        assertThrows(IOException::class.java) { offline.calendars() }
    }

    @Test
    fun connectionFailureBeforeRequestHeadersIsSafeToRetryAndRedacted() {
        val client = OkHttpClient.Builder().dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = throw UnknownHostException("private test detail")
        }).build()
        val transport = ICloudTransport("fake@example.invalid", "fake-password", client)
        val error = assertThrows(DavNotSentException::class.java) {
            transport.execute(DavRequest("PUT", "https://caldav.icloud.com/event.ics".toHttpUrl(), body = "data"))
        }
        assertFalse(error.message.orEmpty().contains("fake"))
        assertFalse(error.message.orEmpty().contains("private"))
        val tracker = DavRequestSendTracker()
        assertFalse(tracker.headersStarted)
        tracker.requestHeadersStart(client.newCall(Request.Builder().url("https://caldav.icloud.com/").build()))
        assertTrue(tracker.headersStarted)
    }

    @Test
    fun resolvesDiscoveryHrefsAgainstRedirectDestination() {
        val shard = "https://p01-caldav.icloud.com/".toHttpUrl()
        val requests = mutableListOf<DavRequest>()
        val replies = ArrayDeque(listOf(
            DavResponse(207, response("/", "<d:current-user-principal><d:href>principal/</d:href></d:current-user-principal>"),
                finalUrl = shard),
            DavResponse(207, response("/principal/", "<c:calendar-home-set><d:href>/home/</d:href></c:calendar-home-set>")),
            DavResponse(207, response("/home/family/",
                "<d:resourcetype><c:calendar/></d:resourcetype><d:current-user-privilege-set>" +
                    "<d:privilege><d:write/></d:privilege></d:current-user-privilege-set>"))
        ))
        val calendars = CalDavClient(DavTransport { requests.add(it); replies.removeFirst() }).calendars()
        assertEquals("p01-caldav.icloud.com", requests[1].url.host)
        assertTrue(calendars.single().writable)
    }

    @Test
    fun recognizesIndividualPrivilegesOnlyWhenAllCrudPermissionsAreGranted() {
        fun discover(privileges: String): Boolean {
            val replies = ArrayDeque(listOf(
                DavResponse(207, response("/", "<d:current-user-principal><d:href>/principal/</d:href></d:current-user-principal>")),
                DavResponse(207, response("/principal/", "<c:calendar-home-set><d:href>/home/</d:href></c:calendar-home-set>")),
                DavResponse(207, response("/home/family/",
                    "<d:resourcetype><c:calendar/></d:resourcetype><d:current-user-privilege-set>" +
                        privileges + "</d:current-user-privilege-set>"))
            ))
            return CalDavClient(DavTransport { replies.removeFirst() }).calendars().single().writable
        }
        val bind = "<d:privilege><d:bind/></d:privilege>"
        val unbind = "<d:privilege><d:unbind/></d:privilege>"
        val content = "<d:privilege><d:write-content/></d:privilege>"
        assertTrue(discover(bind + unbind + content))
        assertFalse(discover(bind + content))
    }
}
