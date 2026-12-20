package com.walleye001.flipcal2

import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsExchange
import com.sun.net.httpserver.HttpsParameters
import com.sun.net.httpserver.HttpsServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.KeyStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class LocalSendTest {
    companion object {
        private const val password = "test-password"
    }

    @Rule @JvmField val folder = TemporaryFolder()
    private lateinit var server: HttpsServer
    private lateinit var peer: LocalSendPeer
    private lateinit var identity: LocalSendIdentity
    private var prepareStatus = 200
    private var uploadStatus = 200
    private var accepted = true
    private var waitForCancellation = false
    private val requestArrived = CountDownLatch(1)
    private val uploadSeen = AtomicBoolean(false)
    private val cancelSeen = AtomicBoolean(false)
    private var received = byteArrayOf()
    private var metadata = ""
    private var clientFingerprint = ""
    private var prepareQuery: String? = null

    @Before
    fun startReceiver() {
        fun makeStore(name: String): KeyStore {
            val file = File(folder.root, "$name.p12")
            val executable = if (System.getProperty("os.name", "")!!.startsWith("Windows")) "keytool.exe" else "keytool"
            val keytool = File(System.getProperty("java.home"), "bin${File.separator}$executable")
            val process = ProcessBuilder(keytool.path, "-genkeypair", "-alias", name, "-keyalg", "RSA",
                "-keysize", "2048", "-dname", "CN=$name", "-validity", "365", "-storetype", "PKCS12",
                "-keystore", file.path, "-storepass", password, "-keypass", password, "-noprompt")
                .redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            check(process.waitFor() == 0) { "keytool failed: $output" }
            return KeyStore.getInstance("PKCS12").apply {
                file.inputStream().use { load(it, password.toCharArray()) }
            }
        }
        val clientStore = makeStore("client")
        val serverStore = makeStore("server")
        val serverKeys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(serverStore, password.toCharArray())
        }
        val clientKeys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(clientStore, password.toCharArray())
        }
        val trustedClient = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setCertificateEntry("client", clientStore.getCertificate("client"))
        }
        val trusts = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trustedClient) }
        val context = SSLContext.getInstance("TLS").apply { init(serverKeys.keyManagers, trusts.trustManagers, null) }
        server = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.httpsConfigurator = object : HttpsConfigurator(context) {
            override fun configure(params: HttpsParameters) {
                params.setSSLParameters(sslContext.defaultSSLParameters.apply { needClientAuth = true })
            }
        }
        server.createContext("/api/localsend/v2/prepare-upload") { exchange ->
            metadata = exchange.requestBody.bufferedReader().readText()
            prepareQuery = exchange.requestURI.rawQuery
            clientFingerprint = sha256((exchange as HttpsExchange).sslSession.peerCertificates[0].encoded)
            requestArrived.countDown()
            if (waitForCancellation) Thread.sleep(1500)
            val id = JSONObject(metadata).getJSONObject("files").keys().next()
            val files = JSONObject()
            if (accepted) files.put(id, "a token & more")
            val response = JSONObject().put("sessionId", "a session").put("files", files).toString().toByteArray()
            try {
                exchange.sendResponseHeaders(prepareStatus, response.size.toLong())
                exchange.responseBody.use { it.write(response) }
            } catch (_: java.io.IOException) {
                exchange.close()
            }
        }
        server.createContext("/api/localsend/v2/upload") { exchange ->
            uploadSeen.set(true)
            val params = exchange.requestURI.rawQuery.split("&").associate {
                val pair = it.split("=", limit = 2)
                URLDecoder.decode(pair[0], "UTF-8") to URLDecoder.decode(pair[1], "UTF-8")
            }
            assertEquals("a session", params["sessionId"])
            assertEquals("a token & more", params["token"])
            received = exchange.requestBody.readBytes()
            exchange.sendResponseHeaders(uploadStatus, -1)
            exchange.close()
        }
        server.createContext("/api/localsend/v2/cancel") { exchange ->
            cancelSeen.set(true)
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        server.createContext("/api/localsend/v2/info") { exchange ->
            val response = """{"alias":"Test receiver","version":"2.2"}""".toByteArray()
            exchange.sendResponseHeaders(200, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.start()
        peer = LocalSendPeer("Test receiver", "127.0.0.1", server.address.port,
            sha256(serverStore.getCertificate("server").encoded))
        identity = LocalSendIdentity(clientKeys.keyManagers, sha256(clientStore.getCertificate("client").encoded))
    }

    @After
    fun stopReceiver() {
        if (::server.isInitialized) server.stop(0)
    }

    @Test
    fun sendsFileWithMutualTlsAndChecksummedMetadata() = runBlocking {
        val contents = "BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n".toByteArray()
        LocalSendClient(peer, identity).send(contents, null)
        assertTrue(uploadSeen.get())
        assertArrayEquals(contents, received)
        assertEquals(identity.fingerprint, clientFingerprint)
        val request = JSONObject(metadata)
        assertEquals(identity.fingerprint, request.getJSONObject("info").getString("fingerprint"))
        val files = request.getJSONObject("files")
        val file = files.getJSONObject(files.keys().next())
        assertEquals("flipcal2.ics", file.getString("fileName"))
        assertEquals(contents.size, file.getInt("size"))
        assertEquals(sha256(contents), file.getString("sha256"))
    }

    @Test
    fun wrongFingerprintNeverSendsMetadata() = runBlocking {
        try {
            LocalSendClient(peer.copy(fingerprint = "0".repeat(64)), identity).send(byteArrayOf(1), null)
            throw AssertionError("Expected certificate failure")
        } catch (_: java.io.IOException) {
            assertFalse(uploadSeen.get())
            assertFalse(requestArrived.await(100, TimeUnit.MILLISECONDS))
        }
    }

    @Test
    fun manualAddressUsesTheObservedCertificateAndRejectsBadAddresses() = runBlocking {
        val result = localSendAtAddress("127.0.0.1:${server.address.port}", identity)
        assertEquals(peer, result)
        try {
            localSendAtAddress("999.1.1.1", identity)
            throw AssertionError("Expected invalid address")
        } catch (_: java.io.IOException) { }
    }

    @Test
    fun pinRequirementDoesNotUpload() = runBlocking {
        prepareStatus = 401
        try {
            LocalSendClient(peer, identity).send(byteArrayOf(1), null)
            throw AssertionError("Expected PIN request")
        } catch (_: LocalSendPinRequired) {
            assertFalse(uploadSeen.get())
        }
        prepareStatus = 200
        LocalSendClient(peer, identity).send(byteArrayOf(1), "1234")
        assertEquals("pin=1234", prepareQuery)
    }

    @Test
    fun failedUploadCancelsTheAcceptedReceiverSession() = runBlocking {
        uploadStatus = 500
        try {
            LocalSendClient(peer, identity).send(byteArrayOf(1), null)
            throw AssertionError("Expected upload failure")
        } catch (_: java.io.IOException) {
            assertTrue(uploadSeen.get())
            assertTrue(cancelSeen.get())
        }
    }

    @Test
    fun rejectedAndUnacceptedFilesAreNotUploaded() = runBlocking {
        prepareStatus = 403
        try {
            LocalSendClient(peer, identity).send(byteArrayOf(1), null)
            throw AssertionError("Expected rejection")
        } catch (e: java.io.IOException) {
            assertTrue(e.message, e.message!!.contains("rejected"))
        }
        assertFalse(uploadSeen.get())
        prepareStatus = 200
        accepted = false
        try {
            LocalSendClient(peer, identity).send(byteArrayOf(1), null)
            throw AssertionError("Expected missing token")
        } catch (e: java.io.IOException) {
            assertTrue(e.message!!.contains("did not accept"))
        }
        assertFalse(uploadSeen.get())
    }

    @Test
    fun cancelWhileWaitingForAcceptanceDoesNotUpload() = runBlocking {
        waitForCancellation = true
        val job = async(Dispatchers.IO) { LocalSendClient(peer, identity).send(byteArrayOf(1), null) }
        assertTrue(requestArrived.await(5, TimeUnit.SECONDS))
        job.cancel()
        try { job.await() } catch (_: CancellationException) { }
        delay(1600)
        assertFalse(uploadSeen.get())
    }

    @Test
    fun onlySecureWellFormedAnnouncementsAreListed() {
        val address = InetAddress.getByName("192.168.1.9")
        val payload = JSONObject().put("alias", "Phone").put("port", 53317).put("protocol", "https")
            .put("fingerprint", "ab".repeat(32))
        val found = localSendPeer(payload.toString(), address)
        assertNotNull(found)
        assertEquals("AB".repeat(32), found!!.fingerprint)
        assertNull(localSendPeer(payload.put("protocol", "http").toString(), address))
        assertNull(localSendPeer(payload.put("protocol", "https").put("fingerprint", "fake").toString(), address))
        assertNull(localSendPeer("bad json", address))
    }

    @Test
    fun builtInReceiverRejectsThenAcceptsCalendar() = runBlocking {
        val port = java.net.ServerSocket(0).use { it.localPort }
        val ready = CompletableDeferred<Unit>()
        var allow = false
        var receivedBytes = byteArrayOf()
        val receiver = LocalSendReceiver(identity, { _, _, _ -> allow },
            { receivedBytes = it }, port) { ready.complete(Unit) }
        val job = async(Dispatchers.IO) { receiver.run() }
        try {
            withTimeout(5000) { ready.await() }
            val client = LocalSendClient(LocalSendPeer("test", "127.0.0.1", port, identity.fingerprint), identity)
            try {
                client.send("{}".toByteArray(), null, "client.json")
                throw AssertionError("Calendar receiver must reject JSON")
            } catch (_: java.io.IOException) {
                assertFalse(job.isCompleted)
            }
            try {
                client.send("BEGIN:VCALENDAR".toByteArray(), null, "meeting.ics")
                throw AssertionError("Expected rejection")
            } catch (e: java.io.IOException) {
                if (job.isCompleted) job.await()
                assertTrue(e.message, e.message!!.contains("rejected"))
            }
            allow = true
            val contents = "BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n".toByteArray()
            client.send(contents, null, "meeting.ics")
            withTimeout(5000) { job.await() }
            assertArrayEquals(contents, receivedBytes)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun credentialReceiverAcceptsJsonOnlyAfterConfirmation() = runBlocking {
        val port = java.net.ServerSocket(0).use { it.localPort }
        val ready = CompletableDeferred<Unit>()
        var allow = false
        var credentials: GoogleCredentials? = null
        val receiver = LocalSendReceiver(identity, { _, _, _ -> allow },
            { credentials = parseGoogleCredentials(it) }, port, LocalSendFileType.GOOGLE_CREDENTIALS) {
            ready.complete(Unit)
        }
        val job = async(Dispatchers.IO) { receiver.run() }
        try {
            withTimeout(5000) { ready.await() }
            val client = LocalSendClient(LocalSendPeer("test", "127.0.0.1", port, identity.fingerprint), identity)
            val json = """{"web":{"client_id":"test.apps.googleusercontent.com","client_secret":"example"}}""".toByteArray()
            for ((name, contents) in listOf(
                "meeting.ics" to json,
                "client.json" to ByteArray(LocalSendFileType.GOOGLE_CREDENTIALS.maxBytes + 1),
                "client.json" to json
            )) {
                try {
                    client.send(contents, null, name)
                    throw AssertionError("Expected rejection")
                } catch (_: java.io.IOException) {
                    assertNull(credentials)
                }
            }
            allow = true
            client.send(json, null, "client.JSON")
            withTimeout(5000) { job.await() }
            assertEquals("test.apps.googleusercontent.com", credentials!!.clientId)
            assertEquals("example", credentials!!.clientSecret)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun builtInReceiverAcceptsChunkedUploadWithoutChecksum() = runBlocking {
        val port = java.net.ServerSocket(0).use { it.localPort }
        val ready = CompletableDeferred<Unit>()
        var receivedBytes = byteArrayOf()
        val receiver = LocalSendReceiver(identity, { _, _, _ -> true },
            { receivedBytes = it }, port) { ready.complete(Unit) }
        val job = async(Dispatchers.IO) { receiver.run() }
        try {
            withTimeout(5000) { ready.await() }
            val trust = object : javax.net.ssl.X509TrustManager {
                override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
                override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {
                    if (chain == null || sha256(chain.first().encoded) != identity.fingerprint)
                        throw java.security.cert.CertificateException("Wrong receiver")
                }
            }
            val ssl = SSLContext.getInstance("TLS").apply { init(identity.managers, arrayOf(trust), null) }
            val client = okhttp3.OkHttpClient.Builder().sslSocketFactory(ssl.socketFactory, trust)
                .hostnameVerifier { _, _ -> true }.build()
            val contents = "BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n".toByteArray()
            val info = JSONObject().put("alias", "sender").put("fingerprint", identity.fingerprint)
            val file = JSONObject().put("fileName", "meeting.ics").put("size", contents.size)
                .put("sha256", JSONObject.NULL)
            val payload = JSONObject().put("info", info).put("files", JSONObject().put("file", file))
            val prepared = withContext(Dispatchers.IO) {
                val request = okhttp3.Request.Builder().url("https://127.0.0.1:$port/api/localsend/v2/prepare-upload")
                    .post(payload.toString().toByteArray().toRequestBody()).build()
                client.newCall(request).execute().use {
                    assertEquals(200, it.code)
                    JSONObject(it.body!!.string())
                }
            }
            val uploadUrl = okhttp3.HttpUrl.Builder().scheme("https").host("127.0.0.1").port(port)
                .addPathSegments("api/localsend/v2/upload")
                .addQueryParameter("sessionId", prepared.getString("sessionId"))
                .addQueryParameter("fileId", "file")
                .addQueryParameter("token", prepared.getJSONObject("files").getString("file")).build()
            val chunked = object : okhttp3.RequestBody() {
                override fun contentType(): okhttp3.MediaType? = null
                override fun writeTo(sink: okio.BufferedSink) { sink.write(contents) }
            }
            withContext(Dispatchers.IO) {
                client.newCall(okhttp3.Request.Builder().url(uploadUrl).post(chunked).build()).execute().use {
                    assertEquals(200, it.code)
                }
            }
            withTimeout(5000) { job.await() }
            assertArrayEquals(contents, receivedBytes)
        } finally {
            job.cancel()
        }
    }
}
