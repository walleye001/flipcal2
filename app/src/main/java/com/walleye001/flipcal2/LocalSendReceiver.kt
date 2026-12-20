package com.walleye001.flipcal2

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

internal enum class LocalSendFileType(val extension: String, val maxBytes: Int, val sizeLabel: String) {
    CALENDAR(".ics", MAX_CALENDAR_BYTES, "2 MB"),
    GOOGLE_CREDENTIALS(".json", 64 * 1024, "64 KB")
}

internal class LocalSendReceiver(
    private val identity: LocalSendIdentity,
    private val confirm: suspend (String, String, String) -> Boolean,
    private val receive: suspend (ByteArray) -> Unit,
    private val port: Int = 53317,
    private val fileType: LocalSendFileType = LocalSendFileType.CALENDAR,
    private val onListening: () -> Unit = {}
) {
    private data class Session(val id: String, val token: String, val fileId: String,
                               val ip: String, val fingerprint: String, val size: Int, val checksum: String?,
                               val expiresAt: Long)
    private var session: Session? = null

    suspend fun run() {
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val cert = chain?.firstOrNull() ?: throw java.security.cert.CertificateException("Missing sender certificate")
                try {
                    cert.checkValidity()
                    cert.verify(cert.publicKey)
                } catch (e: java.security.GeneralSecurityException) {
                    throw java.security.cert.CertificateException("Invalid sender certificate", e)
                }
            }
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                throw java.security.cert.CertificateException("Not a client")
            }
        }
        val ssl = SSLContext.getInstance("TLS").apply { init(identity.managers, arrayOf(trust), null) }
        val server = ssl.serverSocketFactory.createServerSocket() as SSLServerSocket
        server.use {
            server.reuseAddress = true
            server.bind(InetSocketAddress(port))
            server.needClientAuth = true
            server.soTimeout = 1000
            onListening()
            DatagramSocket().use { multicast ->
                val announcement = info().put("announce", true).toString().toByteArray()
                var nextAnnouncement = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    if (System.nanoTime() >= nextAnnouncement) {
                        multicast.send(DatagramPacket(announcement, announcement.size,
                            InetAddress.getByName("224.0.0.167"), 53317))
                        nextAnnouncement = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                    }
                    val socket = try { server.accept() as SSLSocket } catch (_: SocketTimeoutException) { continue }
                    socket.use {
                        socket.soTimeout = 15000
                        try {
                            if (handle(socket)) return
                        } catch (e: LocalSendImportException) {
                            throw e
                        } catch (e: IOException) {
                            android.util.Log.w("LocalSendReceiver", "Connection failed", e)
                        } catch (e: org.json.JSONException) {
                            respond(socket, 400, """{"error":"Invalid request"}""")
                        } catch (e: IllegalArgumentException) {
                            respond(socket, 400, JSONObject().put("error", e.message).toString())
                        }
                    }
                }
            }
        }
    }

    private fun info() = JSONObject().put("alias", "flipcal2").put("version", "2.2")
        .put("deviceType", "mobile").put("fingerprint", identity.fingerprint)
        .put("port", port).put("protocol", "https").put("download", false)

    private suspend fun handle(socket: SSLSocket): Boolean {
        socket.startHandshake()
        val sender = socket.session.peerCertificates.firstOrNull() as? X509Certificate
            ?: throw IOException("Sender certificate missing")
        val fingerprint = sha256(sender.encoded)
        val request = readRequest(socket.inputStream)
        val ip = socket.inetAddress.hostAddress ?: throw IOException("Sender address unavailable")
        if (session?.let { System.nanoTime() >= it.expiresAt } == true) session = null
        return when (request.path) {
            "/api/localsend/v2/info", "/api/localsend/v2/register" -> {
                respond(socket, 200, info().toString())
                false
            }
            "/api/localsend/v2/prepare-upload" -> {
                if (session != null) {
                    respond(socket, 409, "{}")
                } else {
                    val data = JSONObject(request.body.toString(Charsets.UTF_8))
                    val senderInfo = data.getJSONObject("info")
                    require(senderInfo.getString("fingerprint").equals(fingerprint, true)) { "Sender identity mismatch" }
                    val files = data.getJSONObject("files")
                    require(files.length() == 1) { "Send one ${fileType.extension} file at a time" }
                    val id = files.keys().next()
                    val file = files.getJSONObject(id)
                    val name = file.getString("fileName")
                    val size = file.getLong("size")
                    require(name.endsWith(fileType.extension, true) && size in 1..fileType.maxBytes.toLong()) {
                        "Only ${fileType.extension} files up to ${fileType.sizeLabel} are supported"
                    }
                    val checksum = if (file.isNull("sha256")) null else file.getString("sha256")
                    require(checksum == null || checksum.matches(Regex("[0-9a-fA-F]{64}"))) {
                        "Invalid checksum"
                    }
                    val accepted = confirm(senderInfo.optString("alias", "LocalSend device").take(100), ip, name.take(120))
                    if (!accepted) {
                        respond(socket, 403, "{}")
                    } else {
                        val next = Session(UUID.randomUUID().toString(), UUID.randomUUID().toString(), id,
                            ip, fingerprint, size.toInt(), checksum,
                            System.nanoTime() + TimeUnit.MINUTES.toNanos(2))
                        session = next
                        respond(socket, 200, JSONObject().put("sessionId", next.id)
                            .put("files", JSONObject().put(id, next.token)).toString())
                    }
                }
                false
            }
            "/api/localsend/v2/upload" -> {
                val active = session
                if (active == null || request.query["sessionId"] != active.id ||
                    request.query["fileId"] != active.fileId || request.query["token"] != active.token ||
                    active.ip != ip || active.fingerprint != fingerprint) {
                    respond(socket, 403, "{}")
                    false
                } else if (request.body.size != active.size ||
                    (active.checksum != null && !sha256(request.body).equals(active.checksum, true))) {
                    session = null
                    respond(socket, 422, "{}")
                    false
                } else {
                    try {
                        receive(request.body)
                        respond(socket, 200, "{}")
                        true
                    } catch (e: IllegalArgumentException) {
                        session = null
                        respond(socket, 400, JSONObject().put("error", e.message).toString())
                        throw LocalSendImportException("Import failed: ${e.message}", e)
                    }

                }

            }
            "/api/localsend/v2/cancel" -> {
                if (session?.id == request.query["sessionId"] && session?.ip == ip &&
                    session?.fingerprint == fingerprint) session = null
                respond(socket, 200, "{}")
                false
            }
            else -> {
                respond(socket, 404, "{}")
                false
            }
        }
    }

    private data class Request(val path: String, val query: Map<String, String>, val body: ByteArray)

    private fun readRequest(raw: java.io.InputStream): Request {
        val input = BufferedInputStream(raw)
        fun line(): String {
            val out = ByteArrayOutputStream()
            while (out.size() < 8192) {
                val b = input.read()
                if (b < 0) throw EOFException("Incomplete request")
                if (b == 10) return out.toString("UTF-8").trimEnd('\r')
                out.write(b)
            }
            throw IOException("Request header too long")
        }
        val parts = line().split(' ')
        require(parts.size == 3 && parts[0] in listOf("POST", "GET")) { "Invalid request" }
        val target = parts[1].split('?', limit = 2)
        val query = target.getOrNull(1)?.split('&')?.associate {
            val pair = it.split('=', limit = 2)
            URLDecoder.decode(pair[0], "UTF-8") to URLDecoder.decode(pair.getOrElse(1) { "" }, "UTF-8")
        }.orEmpty()
        val headers = mutableMapOf<String, String>()
        repeat(64) {
            val header = line()
            if (header.isEmpty()) {
                val body = ByteArrayOutputStream()
                fun readBytes(count: Int) {
                    require(count >= 0 && body.size().toLong() + count <= fileType.maxBytes) { "File too large" }
                    val buffer = ByteArray(8192)
                    var remaining = count
                    while (remaining > 0) {
                        val n = input.read(buffer, 0, minOf(remaining, buffer.size))
                        if (n < 0) throw EOFException("Incomplete request body")
                        body.write(buffer, 0, n)
                        remaining -= n
                    }
                }
                if (headers["transfer-encoding"]?.equals("chunked", true) == true) {
                    while (true) {
                        val size = line().substringBefore(';').trim().toIntOrNull(16)
                            ?: throw IOException("Invalid chunk size")
                        if (size == 0) {
                            while (line().isNotEmpty()) { }
                            break
                        }
                        readBytes(size)
                        require(line().isEmpty()) { "Invalid chunk ending" }
                    }
                } else readBytes(headers["content-length"]?.toIntOrNull() ?: 0)
                return Request(target[0], query, body.toByteArray())
            }
            val index = header.indexOf(':')
            require(index > 0) { "Invalid header" }
            headers[header.substring(0, index).lowercase()] = header.substring(index + 1).trim()
        }
        throw IOException("Too many headers")
    }

    private fun respond(socket: SSLSocket, code: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason = when (code) { 200 -> "OK"; 400 -> "Bad Request"; 403 -> "Forbidden"; 404 -> "Not Found"; 409 -> "Conflict"; else -> "Unprocessable Entity" }
        socket.outputStream.write("HTTP/1.1 $code $reason\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
        socket.outputStream.write(bytes)
        socket.outputStream.flush()
    }
}

internal class LocalSendImportException(message: String, cause: Throwable) : IOException(message, cause)
