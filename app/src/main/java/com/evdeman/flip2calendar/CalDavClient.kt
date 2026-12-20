package com.evdeman.flip2calendar

import android.util.Xml
import okhttp3.Credentials
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.IOException
import java.io.StringReader
import java.util.concurrent.TimeUnit

internal data class DavCalendar(val url: HttpUrl, val name: String, val writable: Boolean)
internal data class DavResource(val url: HttpUrl, val etag: String, val calendarData: String)
internal data class DavResponse(
    val status: Int,
    val body: String,
    val etag: String? = null,
    val location: String? = null,
    val finalUrl: HttpUrl? = null
)
internal data class DavRequest(
    val method: String,
    val url: HttpUrl,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    val contentType: String? = null
)

internal class DavException(val status: Int?, message: String) : IOException(message)
internal class DavConflictException : IOException("Calendar changed on the server; refresh and resolve the conflict")
internal class DavNotSentException : IOException("Could not reach iCloud Calendar")
internal class DavCreateNotSentException : IOException("Could not reach iCloud Calendar")
internal class DavResponseTooLargeException : IOException("Calendar response is too large")
internal enum class DavResponseProblem { MISSING_ETAG, MISSING_CALENDAR_DATA, INVALID_XML }
internal class DavInvalidResponseException(val problem: DavResponseProblem) : IOException("Invalid calendar response")
internal enum class DavResourceMismatch { HOST, PORT, COLLECTION, PATH }
internal class DavResourceOutsideCalendarException(val mismatch: DavResourceMismatch) :
    IllegalArgumentException("Event does not belong to the selected calendar")

internal class DavRequestSendTracker : EventListener() {
    @Volatile
    var headersStarted = false
        private set

    override fun requestHeadersStart(call: Call) {
        headersStarted = true
    }
}

internal fun interface DavTransport {
    fun execute(request: DavRequest): DavResponse
}

internal class ICloudTransport(
    private val email: String,
    private val password: String,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
) : DavTransport {

    override fun execute(request: DavRequest): DavResponse {
        var url = request.url
        repeat(6) {
            requireICloudUrl(url)
            val body = request.body?.toRequestBody(request.contentType?.toMediaType())
            val builder = Request.Builder().url(url)
                .header("Authorization", Credentials.basic(email, password, Charsets.UTF_8))
                .method(request.method, body)
            request.headers.forEach { (name, value) ->
                require(!name.equals("Authorization", ignoreCase = true)) { "Authorization header cannot be overridden" }
                builder.header(name, value)
            }
            val tracker = DavRequestSendTracker()
            val response = try {
                client.newBuilder().followRedirects(false).followSslRedirects(false)
                    .eventListener(tracker).build().newCall(builder.build()).execute()
            } catch (e: IOException) {
                if (!tracker.headersStarted) throw DavNotSentException()
                throw DavException(null, "Could not reach iCloud Calendar")
            }
            response.use {
                if (it.code in listOf(301, 302, 307, 308)) {
                    if (request.method in setOf("PUT", "DELETE", "MKCALENDAR")) {
                        throw DavException(it.code, "Calendar write redirected; refresh the selected calendar")
                    }
                    val location = it.header("Location")
                        ?: throw DavException(it.code, "Calendar redirect has no destination")
                    url = url.resolve(location) ?: throw DavException(it.code, "Invalid calendar redirect")
                } else {
                    val responseBody = it.body?.byteStream()?.use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (output.size().toLong() + count > 8 * 1024 * 1024) {
                                throw DavResponseTooLargeException()
                            }
                            output.write(buffer, 0, count)
                        }
                        output.toString(Charsets.UTF_8.name())
                    }.orEmpty()
                    return DavResponse(it.code, responseBody, it.header("ETag"), it.header("Location"), url)
                }
            }
        }
        throw DavException(null, "Too many calendar redirects")
    }
}

internal fun requireICloudUrl(url: HttpUrl) {
    val host = url.host
    require(url.isHttps && (host == "icloud.com" || host.endsWith(".icloud.com") ||
        host == "icloud.com.cn" || host.endsWith(".icloud.com.cn"))) {
        "Calendar server must use HTTPS on an iCloud host"
    }
    require(url.username.isEmpty() && url.password.isEmpty()) { "Calendar URL must not contain credentials" }
}

internal class CalDavClient(
    private val transport: DavTransport,
    private val discoveryUrl: HttpUrl = "https://caldav.icloud.com/.well-known/caldav".toHttpUrl()
) {
    fun createCalendar(name: String) {
        require(name.isNotBlank() && name.none { it.code < 32 }) { "Enter a valid calendar name" }
        val principal = propertyHref(discoveryUrl, "current-user-principal")
        val home = propertyHref(principal, "calendar-home-set")
        val url = home.newBuilder().addPathSegment(java.util.UUID.randomUUID().toString())
            .addPathSegment("").build()
        val escaped = name.trim().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val body = """<?xml version="1.0" encoding="UTF-8"?>
            <c:mkcalendar xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
              <d:set><d:prop><d:displayname>$escaped</d:displayname>
                <c:supported-calendar-component-set><c:comp name="VEVENT"/></c:supported-calendar-component-set>
              </d:prop></d:set>
            </c:mkcalendar>""".trimIndent()
        val response = try {
            send(DavRequest("MKCALENDAR", url, body = body, contentType = XML))
        } catch (e: IOException) {
            if (e is DavException && e.status != null || e is DavConflictException || e is DavNotSentException) throw e
            throw IOException("Calendar creation was not confirmed. Refresh calendars before trying again; it may already exist.")
        }
        check(response.status == 201) { "Calendar creation was not confirmed; refresh calendars before trying again" }
    }

    fun calendars(): List<DavCalendar> {
        val principal = propertyHref(discoveryUrl, "current-user-principal")
        val home = propertyHref(principal, "calendar-home-set")
        val response = send(DavRequest("PROPFIND", home, mapOf("Depth" to "1"),
            propfind("<d:displayname/><d:resourcetype/><d:current-user-privilege-set/>"), XML))
        return parseDavResponses(response.body).mapNotNull { item ->
            if (!item.calendar) return@mapNotNull null
            val href = item.href ?: throw IOException("Calendar response is missing its URL")
            DavCalendar(resolve(response.finalUrl ?: home, href), item.displayName ?: "Calendar", item.writable)
        }
    }

    fun resources(calendar: DavCalendar): List<DavResource> {
        val body = """<?xml version="1.0" encoding="UTF-8"?>
            <c:calendar-query xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
              <d:prop><d:getetag/><c:calendar-data/></d:prop>
              <c:filter><c:comp-filter name="VCALENDAR"><c:comp-filter name="VEVENT"/></c:comp-filter></c:filter>
            </c:calendar-query>""".trimIndent()
        val response = send(DavRequest("REPORT", calendar.url, mapOf("Depth" to "1"), body, XML))
        val items = parseDavResponses(response.body)
        var sawCollection = false
        val events = items.mapNotNull { item ->
            val href = item.href ?: throw IOException("Calendar event is missing its URL")
            val url = resolve(response.finalUrl ?: calendar.url, href)
            if (isCalendarCollection(calendar, url)) {
                if (!item.calendarData.isNullOrBlank())
                    throw DavResourceOutsideCalendarException(DavResourceMismatch.COLLECTION)
                sawCollection = true
                return@mapNotNull null
            }
            requireResourceInCalendar(calendar, url)
            val etag = item.etag?.takeIf { it.isNotBlank() }
            val data = item.calendarData?.takeIf { it.isNotBlank() }
            if (etag != null && data != null) DavResource(url, etag, data)
            else readInCalendar(calendar, url)
        }
        if (sawCollection && events.isEmpty()) throw DavResourceOutsideCalendarException(DavResourceMismatch.COLLECTION)
        return events
    }

    fun create(calendar: DavCalendar, uid: String, data: String): DavResource {
        check(calendar.writable) { "Calendar is read-only" }
        require(UID.matches(uid)) { "Invalid event UID" }
        val url = calendar.url.newBuilder().addPathSegment("$uid.ics").build()
        val response = try {
            send(DavRequest("PUT", url, mapOf("If-None-Match" to "*"), data, ICAL))
        } catch (_: DavNotSentException) {
            throw DavCreateNotSentException()
        }
        val location = response.location?.let { resolve(response.finalUrl ?: url, it) } ?: response.finalUrl ?: url
        requireResourceInCalendar(calendar, location)
        return response.etag?.takeIf { it.isNotBlank() }?.let { DavResource(location, it, data) }
            ?: read(location).also { requireResourceInCalendar(calendar, it.url) }
    }

    fun update(calendar: DavCalendar, resource: DavResource, data: String): DavResource {
        check(calendar.writable) { "Calendar is read-only" }
        require(resource.etag.isNotBlank()) { "An ETag is required to update an event" }
        requireResourceInCalendar(calendar, resource.url)
        val response = send(DavRequest("PUT", resource.url, mapOf("If-Match" to resource.etag), data, ICAL))
        val location = response.location?.let { resolve(response.finalUrl ?: resource.url, it) }
            ?: response.finalUrl ?: resource.url
        requireResourceInCalendar(calendar, location)
        return response.etag?.takeIf { it.isNotBlank() }?.let { DavResource(location, it, data) }
            ?: read(location).also { requireResourceInCalendar(calendar, it.url) }
    }

    fun delete(calendar: DavCalendar, resource: DavResource) {
        check(calendar.writable) { "Calendar is read-only" }
        require(resource.etag.isNotBlank()) { "An ETag is required to delete an event" }
        requireResourceInCalendar(calendar, resource.url)
        send(DavRequest("DELETE", resource.url, mapOf("If-Match" to resource.etag)))
    }

    fun read(url: HttpUrl): DavResource {
        val response = send(DavRequest("GET", url))
        val data = response.body.takeIf { it.isNotBlank() }
            ?: throw DavInvalidResponseException(DavResponseProblem.MISSING_CALENDAR_DATA)
        return DavResource(response.finalUrl ?: url, response.etag?.takeIf { it.isNotBlank() }
            ?: throw DavInvalidResponseException(DavResponseProblem.MISSING_ETAG), data)
    }

    fun readInCalendar(calendar: DavCalendar, url: HttpUrl): DavResource {
        requireResourceInCalendar(calendar, url)
        return read(url).also { requireResourceInCalendar(calendar, it.url) }
    }

    private fun propertyHref(url: HttpUrl, property: String): HttpUrl {
        val prefix = if (property == "calendar-home-set") "c" else "d"
        val response = send(DavRequest("PROPFIND", url, mapOf("Depth" to "0"),
            propfind("<$prefix:$property/>"), XML))
        val href = parseDavResponses(response.body).firstNotNullOfOrNull { it.properties[property] }
            ?: throw IOException("Calendar discovery did not return $property")
        return resolve(response.finalUrl ?: url, href)
    }

    private fun resolve(base: HttpUrl, href: String): HttpUrl {
        val url = base.resolve(href) ?: throw IOException("Invalid calendar resource URL")
        requireICloudUrl(url)
        return url
    }

    private fun send(request: DavRequest): DavResponse {
        requireICloudUrl(request.url)
        val response = transport.execute(request)
        response.finalUrl?.let(::requireICloudUrl)
        if (response.status == 409 || response.status == 412) throw DavConflictException()
        if (response.status !in 200..299) throw DavException(response.status, "iCloud Calendar returned HTTP ${response.status}")
        return response
    }

    private fun requireResourceInCalendar(calendar: DavCalendar, url: HttpUrl) {
        requireICloudUrl(url)
        val collectionPath = calendar.url.encodedPath.trimEnd('/') + "/"
        val mismatch = when {
            calendar.url.host != url.host -> DavResourceMismatch.HOST
            calendar.url.port != url.port -> DavResourceMismatch.PORT
            url.encodedPath == collectionPath -> DavResourceMismatch.COLLECTION
            !url.encodedPath.startsWith(collectionPath) -> DavResourceMismatch.PATH
            else -> null
        }
        if (mismatch != null) throw DavResourceOutsideCalendarException(mismatch)
    }

    private fun isCalendarCollection(calendar: DavCalendar, url: HttpUrl): Boolean =
        calendar.url.host == url.host && calendar.url.port == url.port &&
            calendar.url.encodedPath.trimEnd('/') == url.encodedPath.trimEnd('/') &&
            calendar.url.encodedQuery == url.encodedQuery && calendar.url.fragment == url.fragment

    companion object {
        private val UID = Regex("[A-Za-z0-9._-]{1,128}")
        private const val XML = "application/xml; charset=utf-8"
        private const val ICAL = "text/calendar; charset=utf-8"
        private fun propfind(properties: String) = """<?xml version="1.0" encoding="UTF-8"?>
            <d:propfind xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
              <d:prop>$properties</d:prop>
            </d:propfind>""".trimIndent()
    }
}

private data class DavItem(
    val href: String?,
    val displayName: String?,
    val etag: String?,
    val calendarData: String?,
    val calendar: Boolean,
    val writable: Boolean,
    val properties: Map<String, String>
)

private class DavXmlNode(val namespace: String, val name: String) {
    val children = mutableListOf<DavXmlNode>()
    val text = StringBuilder()

    fun child(namespace: String, name: String) = children.firstOrNull { it.namespace == namespace && it.name == name }
    fun children(namespace: String, name: String) = children.filter { it.namespace == namespace && it.name == name }
}

private fun parseDavResponses(xml: String): List<DavItem> = try {
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
    parser.setInput(StringReader(xml))
    val stack = mutableListOf<DavXmlNode>()
    var root: DavXmlNode? = null
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
        when (event) {
            XmlPullParser.DOCDECL, XmlPullParser.ENTITY_REF -> throw IOException("Invalid calendar XML")
            XmlPullParser.START_TAG -> {
                if (stack.size >= 64) throw IOException("Calendar XML is too deeply nested")
                val node = DavXmlNode(parser.namespace.orEmpty(), parser.name)
                if (stack.isEmpty()) {
                    if (root != null) throw IOException("Invalid calendar XML")
                    root = node
                } else stack.last().children.add(node)
                stack.add(node)
            }
            XmlPullParser.TEXT, XmlPullParser.CDSECT -> stack.lastOrNull()?.text?.append(parser.text)
            XmlPullParser.END_TAG -> if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
        }
        event = parser.next()
    }
    val document = root ?: throw IOException("Empty calendar XML")
    if (document.namespace != DAV || document.name != "multistatus")
        throw DavInvalidResponseException(DavResponseProblem.INVALID_XML)
    document.children(DAV, "response").map { response ->
        response.child(DAV, "status")?.text?.toString()?.let {
            if (httpStatus(it) !in 200..299) throw IOException("Calendar resource request failed")
        }
        val props = response.children(DAV, "propstat").flatMap { propstat ->
            val status = propstat.child(DAV, "status")?.text?.toString()
                ?: throw IOException("Calendar property status is missing")
            if (httpStatus(status) in 200..299) propstat.child(DAV, "prop")?.children.orEmpty() else emptyList()
        }
        fun property(namespace: String, name: String) = props.firstOrNull { it.namespace == namespace && it.name == name }
        val principal = property(DAV, "current-user-principal")?.child(DAV, "href")?.text?.toString()?.trim()
        val home = property(CALDAV, "calendar-home-set")?.child(DAV, "href")?.text?.toString()?.trim()
        val privileges = property(DAV, "current-user-privilege-set")?.children(DAV, "privilege").orEmpty()
        fun hasPrivilege(name: String) = privileges.any { it.child(DAV, name) != null }
        DavItem(
            response.child(DAV, "href")?.text?.toString()?.trim(),
            property(DAV, "displayname")?.text?.toString(),
            property(DAV, "getetag")?.text?.toString()?.trim(),
            property(CALDAV, "calendar-data")?.text?.toString(),
            property(DAV, "resourcetype")?.child(CALDAV, "calendar") != null,
            hasPrivilege("write") || hasPrivilege("all") ||
                (hasPrivilege("bind") && hasPrivilege("unbind") && hasPrivilege("write-content")),
            buildMap {
                if (!principal.isNullOrEmpty()) put("current-user-principal", principal)
                if (!home.isNullOrEmpty()) put("calendar-home-set", home)
            }
        )
    }
} catch (_: XmlPullParserException) {
    throw DavInvalidResponseException(DavResponseProblem.INVALID_XML)
}

private fun httpStatus(value: String): Int =
    Regex("""^HTTP/\d(?:\.\d)?\s+(\d{3})(?:\s|$)""").find(value.trim())?.groupValues?.get(1)?.toInt()
        ?: throw IOException("Invalid calendar HTTP status")

private const val DAV = "DAV:"
private const val CALDAV = "urn:ietf:params:xml:ns:caldav"
