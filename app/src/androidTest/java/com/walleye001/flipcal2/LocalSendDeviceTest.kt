package com.walleye001.flipcal2

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

@RunWith(AndroidJUnit4::class)
class LocalSendDeviceTest {
    @Test
    fun androidKeystoreIdentityCanSendOverMutualTls() = runBlocking {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val oldAlias = "flipcal2-localsend"
        if (!store.containsAlias(oldAlias)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(oldAlias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                    .setKeySize(2048)
                    .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, KeyProperties.SIGNATURE_PADDING_RSA_PSS)
                    .build())
                generateKeyPair()
            }
        }
        val identity = localSendIdentity()
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                requireNotNull(chain)
                check(sha256(chain.first().encoded) == identity.fingerprint)
            }
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                throw UnsupportedOperationException()
            }
        }
        val ssl = SSLContext.getInstance("TLS").apply { init(identity.managers, arrayOf(trust), null) }
        val server = ssl.serverSocketFactory.createServerSocket(0, 1, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
        server.needClientAuth = true
        server.soTimeout = 10000
        val executor = Executors.newSingleThreadExecutor()
        val received = executor.submit<ByteArray> {
            var fileId = ""
            var uploaded = byteArrayOf()
            repeat(2) { index ->
                (server.accept() as SSLSocket).use { socket ->
                    socket.soTimeout = 10000
                    val input = socket.inputStream
                    val header = ByteArrayOutputStream()
                    while (!header.toString("UTF-8").endsWith("\r\n\r\n")) {
                        val byte = input.read()
                        check(byte >= 0)
                        header.write(byte)
                    }
                    val headers = header.toString("UTF-8")
                    val size = Regex("(?im)^Content-Length: (\\d+)").find(headers)!!.groupValues[1].toInt()
                    val body = ByteArray(size)
                    var offset = 0
                    while (offset < size) {
                        val read = input.read(body, offset, size - offset)
                        check(read > 0)
                        offset += read
                    }
                    val response = if (index == 0) {
                        val files = JSONObject(String(body)).getJSONObject("files")
                        fileId = files.keys().next()
                        JSONObject().put("sessionId", "session").put("files", JSONObject().put(fileId, "token")).toString()
                    } else {
                        uploaded = body
                        ""
                    }.toByteArray()
                    socket.outputStream.write("HTTP/1.1 200 OK\r\nContent-Length: ${response.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    socket.outputStream.write(response)
                    socket.outputStream.flush()
                }
            }
            uploaded
        }
        try {
            val contents = "BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n".toByteArray()
            try {
                LocalSendClient(LocalSendPeer("test", "127.0.0.1", server.localPort, identity.fingerprint), identity)
                    .send(contents, null)
            } catch (e: Exception) {
                try {
                    received.get(10, TimeUnit.SECONDS)
                } catch (serverError: Exception) {
                    throw AssertionError("TLS server failed", serverError)
                }
                throw e
            }
            assertArrayEquals(contents, received.get(10, TimeUnit.SECONDS))
        } finally {
            server.close()
            executor.shutdownNow()
        }
    }
}
