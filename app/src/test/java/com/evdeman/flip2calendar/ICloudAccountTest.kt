package com.evdeman.flip2calendar

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.io.IOException
import java.time.LocalDate
import okhttp3.HttpUrl.Companion.toHttpUrl
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ICloudAccountTest {
    private class TestCipher : CredentialCipher {
        private val key = KeyGenerator.getInstance("AES").apply { init(128) }.generateKey()
        override fun encrypt(plaintext: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            return cipher.iv + cipher.doFinal(plaintext)
        }
        override fun decrypt(ciphertext: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, ciphertext.copyOfRange(0, 12)))
            return cipher.doFinal(ciphertext, 12, ciphertext.size - 12)
        }
        override fun deleteKey() = Unit
    }

    private class Server : DavTransport {
        var reportStarted: CountDownLatch? = null
        var allowReport: CountDownLatch? = null
        var writable = true
        var failReport = false
        var calendarVisible = true
        private var saved: String? = null
        private var path: String? = null
        private var version = 0
        private val etag get() = "\"v$version\""
        private fun xml(href: String, props: String) = """
            <d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
            <d:response><d:href>$href</d:href><d:propstat><d:prop>$props</d:prop>
            <d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>
        """.trimIndent()

        override fun execute(request: DavRequest): DavResponse = when (request.method) {
            "PROPFIND" -> when (request.url.encodedPath) {
                "/.well-known/caldav" -> DavResponse(207, xml("/", "<d:current-user-principal><d:href>/principal/</d:href></d:current-user-principal>"))
                "/principal/" -> DavResponse(207, xml("/principal/", "<c:calendar-home-set><d:href>/home/</d:href></c:calendar-home-set>"))
                else -> if (!calendarVisible) DavResponse(207, "<d:multistatus xmlns:d=\"DAV:\"/>")
                else DavResponse(207, xml("/home/family/", "<d:displayname>Family</d:displayname>" +
                    "<d:resourcetype><c:calendar/></d:resourcetype>" +
                    if (writable) "<d:current-user-privilege-set><d:privilege><d:write/></d:privilege></d:current-user-privilege-set>" else ""))
            }
            "REPORT" -> {
                reportStarted?.countDown()
                check(allowReport?.await(5, TimeUnit.SECONDS) != false)
                if (failReport) throw IOException("Simulated report failure")
                val data = saved
                if (data == null) DavResponse(207, "<d:multistatus xmlns:d=\"DAV:\"/>")
                else DavResponse(207, xml(path!!, "<d:getetag>&quot;v$version&quot;</d:getetag>" +
                    "<c:calendar-data>${data.replace("&", "&amp;").replace("<", "&lt;")}</c:calendar-data>"))
            }
            "PUT" -> {
                if ((request.headers["If-None-Match"] == "*" && saved != null) ||
                    (request.headers["If-Match"] != null && request.headers["If-Match"] != etag)) {
                    DavResponse(412, "")
                } else {
                    saved = request.body
                    path = request.url.encodedPath
                    version++
                    DavResponse(201, "", etag)
                }
            }
            "GET" -> if (saved == null) DavResponse(404, "") else DavResponse(200, saved!!, etag)
            "DELETE" -> if (request.headers["If-Match"] != etag) DavResponse(412, "") else {
                saved = null
                DavResponse(204, "")
            }
            else -> throw AssertionError("Unexpected calendar request")
        }
    }

    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var credentialStore: ICloudCredentialStore
    private lateinit var server: Server
    private lateinit var account: ICloudAccount
    private fun newEvent() = LocalEvent("new", account.state()!!.calendarId, "Test",
        LocalDate.of(2026, 3, 1), 0, 0, true, "", "", "", "", emptyList())

    @Before fun setup() {
        credentialStore = ICloudCredentialStore(context, TestCipher())
        credentialStore.remove()
        server = Server()
        account = ICloudAccount(context, credentialStore) { server }
    }

    @After fun cleanup() {
        account.disconnect(discardPending = true)
    }

    @Test
    fun requiresExplicitDiscardAndDoesNotCarryPendingChangesToNewAccount() {
        val selected = account.connect("one@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        account.createEvent(newEvent())
        assertEquals(1, account.state()!!.pending)
        assertThrows(IllegalStateException::class.java) { account.disconnect() }
        assertTrue(account.connected())
        account.disconnect(discardPending = true)
        assertFalse(account.connected())
        val newCalendar = account.connect("two@example.invalid", "another-fake-password").single()
        account.selectCalendar(newCalendar.url.toString())
        assertEquals(0, account.state()!!.pending)
        assertTrue(account.state()!!.events.isEmpty())
    }

    @Test
    fun disconnectWaitsForAnInFlightSync() {
        val selected = account.connect("one@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        server.reportStarted = CountDownLatch(1)
        server.allowReport = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val sync = executor.submit<ICloudSyncResult> { account.sync() }
            assertTrue(server.reportStarted!!.await(5, TimeUnit.SECONDS))
            val disconnect = executor.submit { account.disconnect() }
            assertThrows(TimeoutException::class.java) { disconnect.get(150, TimeUnit.MILLISECONDS) }
            server.allowReport!!.countDown()
            sync.get(5, TimeUnit.SECONDS)
            disconnect.get(5, TimeUnit.SECONDS)
            assertFalse(account.connected())
        } finally {
            server.allowReport!!.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun cachedEventsRemainReadableWhileNetworkSyncIsBlocked() {
        val selected = account.connect("one@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        account.createEvent(newEvent())
        account.sync()
        val cached = account.state()
        server.reportStarted = CountDownLatch(1)
        server.allowReport = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val sync = executor.submit<ICloudSyncResult> { account.sync() }
            assertTrue(server.reportStarted!!.await(5, TimeUnit.SECONDS))
            val snapshot = executor.submit<ICloudAccountState?> { account.state() }
            assertEquals(cached, snapshot.get(1, TimeUnit.SECONDS))
            server.allowReport!!.countDown()
            sync.get(5, TimeUnit.SECONDS)
        } finally {
            server.allowReport!!.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun explainsCalendarPermissionLossAndPendingDeletion() {
        val selected = account.connect("one@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        val id = account.createEvent(newEvent())
        assertEquals(null, account.readOnlyReason(id))
        account.sync()
        server.writable = false
        server.failReport = true
        assertThrows(IOException::class.java) { account.sync() }
        assertTrue(account.readOnlyReason(id).orEmpty().contains("write access"))
        server.writable = true
        server.failReport = false
        account.sync()
        account.deleteEvent(account.editable(id))
        assertTrue(account.readOnlyReason(id).orEmpty().contains("pending deletion"))
    }

    @Test
    fun rejectsSavingAStaleEditorSnapshot() {
        val selected = account.connect("one@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        val id = account.createEvent(newEvent())
        val firstEditor = account.editable(id)
        val staleEditor = account.editable(id)
        account.saveEdit(firstEditor, firstEditor.original.event.copy(title = "Changed"))
        assertThrows(IllegalStateException::class.java) {
            account.saveEdit(staleEditor, staleEditor.original.event.copy(title = "Stale"))
        }
        assertEquals("Changed", account.editable(id).original.event.title)
        assertEquals(2, account.state()!!.pending)
    }

    @Test
    fun createsEditsAndDeletesThroughTheQueuedSync() {
        val selected = account.connect("one@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        val id = account.createEvent(newEvent())
        assertEquals(0, account.sync().pending)
        val edit = account.editable(id)
        account.saveEdit(edit, edit.original.event.copy(title = "Changed"))
        assertEquals(0, account.sync().pending)
        val saved = account.editable(id)
        assertEquals("Changed", saved.original.event.title)
        account.deleteEvent(saved)
        assertEquals(0, account.sync().pending)
        assertTrue(account.state()!!.events.isEmpty())
    }

    @Test
    fun refusesCreatingInADifferentCalendarThanTheEditorSelected() {
        val selected = account.connect("one@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        val draft = newEvent()
        val accountId = credentialStore.load()!!.accountId
        val store = ICloudStore.get(context, accountId)
        store.selectCalendar(selected.copy(url = "https://caldav.icloud.com/home/other/".toHttpUrl()))
        assertThrows(IllegalArgumentException::class.java) { account.createEvent(draft) }
        assertEquals(0, account.state()!!.pending)
    }

    @Test
    fun persistsPermissionLossEvenWhenEventRefreshFails() {
        val selected = account.connect("one@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        account.createEvent(newEvent())
        server.writable = false
        server.failReport = true

        assertThrows(IOException::class.java) { account.sync() }
        val state = account.state()!!
        assertFalse(state.selected!!.writable)
        assertEquals("READ_ONLY", state.events.single().error)
        assertEquals(1, state.pending)
        assertThrows(IllegalStateException::class.java) { account.createEvent(newEvent()) }

        server.writable = true
        assertThrows(IOException::class.java) { account.sync() }
        assertTrue(account.state()!!.selected!!.writable)
        assertEquals(0, account.state()!!.pending)
    }

    @Test
    fun missingCalendarDoesNotKeepStaleWritePermission() {
        val selected = account.connect("one@example.invalid", "fake-password").single()
        account.selectCalendar(selected.url.toString())
        account.createEvent(newEvent())
        server.calendarVisible = false

        assertThrows(IOException::class.java) { account.sync() }
        assertFalse(account.state()!!.selected!!.writable)
        assertEquals(1, account.state()!!.pending)
        assertThrows(IllegalStateException::class.java) { account.createEvent(newEvent()) }

        server.calendarVisible = true
        assertEquals(0, account.sync().pending)
        assertTrue(account.state()!!.selected!!.writable)
    }
}
