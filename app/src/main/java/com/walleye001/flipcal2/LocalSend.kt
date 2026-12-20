package com.walleye001.flipcal2

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.math.BigInteger
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Date
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class LocalSendPeer(val name: String, val host: String, val port: Int, val fingerprint: String)

internal fun localSendPeer(payload: String, address: InetAddress): LocalSendPeer? {
    if (address !is Inet4Address || address.isLoopbackAddress || address.isAnyLocalAddress) return null
    val json = try { JSONObject(payload) } catch (_: org.json.JSONException) { return null }
    val name = json.optString("alias", "").trim()
    val fingerprint = json.optString("fingerprint", "").uppercase()
    val port = json.optInt("port", 53317)
    if (name.isEmpty() || name.length > 100 || port !in 1..65535 ||
        json.optString("protocol") != "https" || !fingerprint.matches(Regex("[0-9A-F]{64}"))) return null
    return LocalSendPeer(name, address.hostAddress ?: return null, port, fingerprint)
}

internal suspend fun discoverLocalSend(context: Context): List<LocalSendPeer> = withContext(Dispatchers.IO) {
    val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    val lock = wifi.createMulticastLock("flipcal2-localsend")
    val peers = linkedMapOf<String, LocalSendPeer>()
    lock.acquire()
    try {
        MulticastSocket(null).use { socket ->
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(53317))
            @Suppress("DEPRECATION")
            socket.joinGroup(InetAddress.getByName("224.0.0.167"))
            socket.soTimeout = 400
            val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(12)
            while (System.nanoTime() < until) {
                currentCoroutineContext().ensureActive()
                val packet = DatagramPacket(ByteArray(8192), 8192)
                try {
                    socket.receive(packet)
                    val peer = localSendPeer(String(packet.data, 0, packet.length, Charsets.UTF_8), packet.address)
                    if (peer != null) peers[peer.fingerprint] = peer
                } catch (_: SocketTimeoutException) {
                    // Recheck cancellation while waiting for announcements.
                }
            }
        }
    } finally {
        lock.release()
    }
    peers.values.toList()
}

internal data class LocalSendIdentity(val managers: Array<KeyManager>, val fingerprint: String)

@Synchronized
internal fun localSendIdentity(): LocalSendIdentity {
    val alias = "flipcal2-localsend-v2"
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    if (!store.containsAlias(alias)) {
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
        generator.initialize(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, KeyProperties.SIGNATURE_PADDING_RSA_PSS)
                // Android 11 Conscrypt performs TLS RSA signatures through this raw private-key operation.
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setCertificateSubject(X500Principal("CN=LocalSend User"))
                .setCertificateSerialNumber(BigInteger.ONE)
                .setCertificateNotBefore(Date(0))
                .setCertificateNotAfter(Date(2461449600000L))
                .build()
        )
        generator.generateKeyPair()
    }
    val certificate = store.getCertificate(alias) as X509Certificate
    certificate.checkValidity()
    certificate.verify(certificate.publicKey)
    val privateKey = store.getKey(alias, null) as? PrivateKey
        ?: throw GeneralSecurityException("LocalSend private key is unavailable")
    val manager = object : X509ExtendedKeyManager() {
        private fun supports(keyType: String?) = keyType == "RSA" || keyType?.startsWith("RSA_") == true
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
            if (supports(keyType)) arrayOf(alias) else null
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String? =
            if (keyType?.any { supports(it) } == true) alias else null
        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
            getClientAliases(keyType, issuers)
        override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? =
            if (supports(keyType)) alias else null
        override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?): String? =
            chooseClientAlias(keyType, issuers, null)
        override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out Principal>?, engine: SSLEngine?): String? =
            chooseServerAlias(keyType, issuers, null)
        override fun getCertificateChain(requestedAlias: String?): Array<X509Certificate>? =
            if (requestedAlias == alias) arrayOf(certificate) else null
        override fun getPrivateKey(requestedAlias: String?): PrivateKey? =
            if (requestedAlias == alias) privateKey else null
    }
    return LocalSendIdentity(arrayOf(manager), sha256(certificate.encoded))
}

internal fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02X".format(it.toInt() and 0xff) }

internal class LocalSendPinRequired : IOException("The receiver requires a PIN")

private fun verifyLocalSendCertificate(chain: Array<out X509Certificate>?): X509Certificate {
    val cert = chain?.firstOrNull() ?: throw CertificateException("Missing receiver certificate")
    try {
        cert.checkValidity()
        cert.verify(cert.publicKey)
    } catch (e: GeneralSecurityException) {
        throw CertificateException("Invalid receiver certificate", e)
    }
    return cert
}

@SuppressLint("CustomX509TrustManager")
internal suspend fun localSendAtAddress(address: String, identity: LocalSendIdentity): LocalSendPeer {
    val match = Regex("^(\\d{1,3}(?:\\.\\d{1,3}){3})(?::(\\d{1,5}))?$").matchEntire(address.trim())
        ?: throw IOException("Enter an IPv4 address, optionally followed by :port")
    val host = match.groupValues[1]
    if (host.split('.').any { it.toInt() !in 0..255 }) throw IOException("Invalid IP address")
    val port = match.groupValues[2].takeIf { it.isNotEmpty() }?.toInt() ?: 53317
    if (port !in 1..65535) throw IOException("Invalid port")
    val trust = object : X509TrustManager {
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("Client certificate validation is not supported")
        }
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            verifyLocalSendCertificate(chain)
        }
    }
    val ssl = SSLContext.getInstance("TLS").apply { init(identity.managers, arrayOf(trust), null) }
    val fingerprint = (ssl.socketFactory.createSocket() as SSLSocket).use { socket ->
        socket.soTimeout = 5000
        socket.connect(InetSocketAddress(host, port), 5000)
        socket.startHandshake()
        sha256(socket.session.peerCertificates.first().encoded)
    }
    currentCoroutineContext().ensureActive()
    val peer = LocalSendPeer(host, host, port, fingerprint)
    return peer.copy(name = LocalSendClient(peer, identity).receiverName())
}

@SuppressLint("BadHostnameVerifier", "CustomX509TrustManager")
internal class LocalSendClient(private val peer: LocalSendPeer, private val identity: LocalSendIdentity) {
    private val trust = object : X509TrustManager {
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("Client certificate validation is not supported")
        }
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val cert = verifyLocalSendCertificate(chain)
            if (sha256(cert.encoded) != peer.fingerprint) throw CertificateException("Receiver fingerprint changed")
        }
    }
    private val client: OkHttpClient
    private val base = HttpUrl.Builder().scheme("https").host(peer.host).port(peer.port).build()

    init {
        val ssl = SSLContext.getInstance("TLS")
        ssl.init(identity.managers, arrayOf(trust), null)
        client = OkHttpClient.Builder()
            .sslSocketFactory(ssl.socketFactory, trust)
            // LocalSend certificates identify devices by fingerprint, not IP hostname.
            .hostnameVerifier { _, _ -> true }
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    suspend fun receiverName(): String {
        val url = base.newBuilder().addPathSegments("api/localsend/v2/info").build()
        val request = Request.Builder().url(url).get().build()
        return client.newCall(request).await().use { response ->
            if (!response.isSuccessful) throw IOException("Receiver returned HTTP ${response.code}")
            val name = JSONObject(response.peekBody(65536).string()).optString("alias", "").trim()
            if (name.isEmpty() || name.length > 100) throw IOException("Invalid receiver name")
            name
        }
    }

    suspend fun send(contents: ByteArray, pin: String?, filename: String = "flipcal2.ics") {
        val id = UUID.randomUUID().toString()
        val info = JSONObject().put("alias", "flipcal2").put("version", "2.2")
            .put("deviceType", "mobile").put("fingerprint", identity.fingerprint)
            .put("port", 53317).put("protocol", "https").put("download", false)
        val file = JSONObject().put("id", id).put("fileName", filename)
            .put("size", contents.size).put("fileType", "text/calendar").put("sha256", sha256(contents))
        val payload = JSONObject().put("info", info).put("files", JSONObject().put(id, file))
        val prepareUrl = base.newBuilder().addPathSegments("api/localsend/v2/prepare-upload")
        if (!pin.isNullOrEmpty()) prepareUrl.addQueryParameter("pin", pin)
        val request = Request.Builder().url(prepareUrl.build())
            .post(payload.toString().toRequestBody("application/json".toMediaType())).build()
        val prepared = client.newCall(request).await().use { response ->
            when (response.code) {
                401 -> throw LocalSendPinRequired()
                403 -> throw IOException("Transfer rejected by receiver")
                409 -> throw IOException("Receiver is busy")
                204 -> throw IOException("Receiver did not accept the file")
            }
            if (!response.isSuccessful) throw IOException("Receiver returned HTTP ${response.code}")
            val data = JSONObject(response.peekBody(65536).string())
            val session = data.getString("sessionId")
            val token = data.getJSONObject("files").optString(id)
            if (session.isEmpty() || token.isEmpty()) throw IOException("Receiver did not accept the file")
            session to token
        }
        var sent = false
        try {
            currentCoroutineContext().ensureActive()
            val uploadUrl = base.newBuilder().addPathSegments("api/localsend/v2/upload")
                .addQueryParameter("sessionId", prepared.first).addQueryParameter("fileId", id)
                .addQueryParameter("token", prepared.second).build()
            val upload = Request.Builder().url(uploadUrl).post(contents.toRequestBody("application/octet-stream".toMediaType())).build()
            client.newCall(upload).await().use { response ->
                if (!response.isSuccessful) throw IOException("Upload failed: HTTP ${response.code}")
            }
            sent = true
        } finally {
            if (!sent) withContext(NonCancellable) {
                val url = base.newBuilder().addPathSegments("api/localsend/v2/cancel")
                    .addQueryParameter("sessionId", prepared.first).build()
                val cancel = Request.Builder().url(url).post(ByteArray(0).toRequestBody(null)).build()
                try {
                    client.newBuilder().callTimeout(3, TimeUnit.SECONDS).build().newCall(cancel).await().use {
                        if (!it.isSuccessful) Log.w("LocalSend", "Receiver cancellation returned HTTP ${it.code}")
                    }
                } catch (e: IOException) {
                    Log.w("LocalSend", "Could not cancel receiver session", e)
                }
            }
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }
        override fun onResponse(call: Call, response: Response) {
            continuation.resume(response) { response.close() }
        }
    })
}
