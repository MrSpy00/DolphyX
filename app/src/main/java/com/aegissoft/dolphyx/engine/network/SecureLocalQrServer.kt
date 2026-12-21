package com.aegissoft.dolphyx.engine.network

import android.util.Log
import com.aegissoft.dolphyx.core.config.DolphyXConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class ServerState(
    val isRunning: Boolean,
    val bindHost: String,
    val port: Int,
    val shareUrl: String?,
    val token: String?,
    val requestCount: Int,
    val error: String? = null,
)

/**
 * Loopback (or explicit LAN) HTTP server that renders one text payload for a device
 * that scanned the on-screen QR code.
 *
 * Hardening: the client count is capped, every live socket is tracked so [stop]
 * really disconnects them, request lines and header counts are bounded, and the
 * request counter is updated atomically instead of read-modify-write.
 */
class SecureLocalQrServer {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    @Volatile
    private var sharedText: String = ""

    @Volatile
    private var activeToken: String = ""

    private val clients: MutableSet<Socket> =
        Collections.newSetFromMap(ConcurrentHashMap<Socket, Boolean>())
    private val clientCount = AtomicInteger(0)

    private val _state = MutableStateFlow(
        ServerState(
            isRunning = false,
            bindHost = LOOPBACK_HOST,
            port = 0,
            shareUrl = null,
            token = null,
            requestCount = 0,
            error = null,
        ),
    )
    val state: StateFlow<ServerState> = _state.asStateFlow()

    fun startTextShare(text: String, bindLan: Boolean = false, lanIp: String? = null) {
        stop()
        val requested = lanIp?.trim().orEmpty()
        val bindHost = if (bindLan && requested.isNotEmpty() && LocalNetwork.isPrivateHost(requested)) {
            requested
        } else {
            LOOPBACK_HOST
        }
        val token = generateTokenHex()
        sharedText = text
        activeToken = token

        val socket = try {
            ServerSocket(0, 16, InetAddress.getByName(bindHost))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start SecureLocalQrServer on $bindHost", e)
            activeToken = ""
            sharedText = ""
            _state.value = ServerState(
                isRunning = false,
                bindHost = LOOPBACK_HOST,
                port = 0,
                shareUrl = null,
                token = null,
                requestCount = 0,
                error = e.message,
            )
            return
        }

        serverSocket = socket
        val boundPort = socket.localPort
        val hostForUrl = LocalNetwork.urlHost(bindHost)
        _state.value = ServerState(
            isRunning = true,
            bindHost = bindHost,
            port = boundPort,
            shareUrl = "http://$hostForUrl:$boundPort/share?token=$token",
            token = token,
            requestCount = 0,
            error = null,
        )
        acceptJob = scope.launch {
            while (isActive && !socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (e: Exception) {
                    if (!socket.isClosed) Log.w(TAG, "Accept loop error", e)
                    break
                }
                if (clientCount.get() >= MAX_CLIENTS) {
                    runCatching {
                        client.getOutputStream().write(
                            "HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                                .toByteArray(StandardCharsets.US_ASCII),
                        )
                    }
                    runCatching { client.close() }
                    continue
                }
                clientCount.incrementAndGet()
                clients.add(client)
                launch {
                    try {
                        handleClient(client)
                    } finally {
                        clients.remove(client)
                        clientCount.decrementAndGet()
                    }
                }
            }
        }
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        clients.forEach { runCatching { it.close() } }
        clients.clear()
        clientCount.set(0)
        activeToken = ""
        sharedText = ""
        _state.value = ServerState(
            isRunning = false,
            bindHost = LOOPBACK_HOST,
            port = 0,
            shareUrl = null,
            token = null,
            requestCount = 0,
            error = null,
        )
    }

    private fun handleClient(client: Socket) {
        client.use { socket ->
            socket.soTimeout = SOCKET_TIMEOUT_MS
            val reader = BufferedReader(
                InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1),
            )
            val requestLine = reader.readLine()?.take(MAX_REQUEST_LINE) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) {
                writeResponse(socket, 400, "Bad Request", "text/plain", "Bad Request")
                return
            }

            val rawTarget = parts[1]
            val headers = mutableMapOf<String, String>()
            var headerCount = 0
            while (headerCount < MAX_HEADERS) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] =
                        line.substring(colon + 1).trim()
                }
                headerCount++
            }

            val expected = activeToken
            val queryToken = extractQueryToken(rawTarget)
            val bearerToken = headers["authorization"]
                ?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
                ?.substring(7)
                ?.trim()

            if (!verifyToken(queryToken ?: bearerToken, expected)) {
                writeResponse(socket, 401, "Unauthorized", "text/plain", "401 Unauthorized")
                return
            }

            val pathOnly = rawTarget.substringBefore('?')
            val segment = pathOnly.trimStart('/')
            if (segment.isNotEmpty() && sanitizePathSegment(segment) == null) {
                writeResponse(socket, 400, "Bad Request", "text/plain", "Invalid path")
                return
            }

            _state.update { it.copy(requestCount = it.requestCount + 1) }

            val escaped = escapeHtml(sharedText)
            val html = """
                <!doctype html>
                <html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
                <title>DolphyX Local Share</title>
                <style>body{font-family:monospace;background:#09060F;color:#F3F4F6;padding:24px;}pre{background:#140E21;padding:16px;border-radius:12px;white-space:pre-wrap;word-break:break-word;}</style>
                </head><body><h3>DolphyX Local Share</h3><pre>$escaped</pre></body></html>
            """.trimIndent()
            writeResponse(socket, 200, "OK", "text/html; charset=utf-8", html)
        }
    }

    private fun extractQueryToken(rawTarget: String): String? {
        val query = rawTarget.substringAfter('?', "")
        if (query.isEmpty()) return null
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq > 0 && pair.substring(0, eq) == "token") {
                return pair.substring(eq + 1)
            }
        }
        return null
    }

    private fun writeResponse(
        socket: Socket,
        status: Int,
        reason: String,
        contentType: String,
        body: String,
    ) {
        val bodyBytes = body.toByteArray(StandardCharsets.UTF_8)
        val writer = OutputStreamWriter(socket.getOutputStream(), StandardCharsets.US_ASCII)
        writer.write("HTTP/1.1 $status $reason\r\n")
        writer.write("Content-Type: $contentType\r\n")
        writer.write("Content-Length: ${bodyBytes.size}\r\n")
        writer.write("Cache-Control: no-store\r\n")
        writer.write("Connection: close\r\n\r\n")
        writer.flush()
        socket.getOutputStream().write(bodyBytes)
        socket.getOutputStream().flush()
    }

    private fun escapeHtml(input: String): String = buildString(input.length) {
        for (ch in input) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    companion object {
        private const val TAG = "SecureLocalQrServer"
        private const val MAX_CLIENTS = 4
        private const val MAX_HEADERS = 32
        private const val MAX_REQUEST_LINE = 2048
        private const val SOCKET_TIMEOUT_MS = 5000
        private val LOOPBACK_HOST: String = DolphyXConfig.localBindHost
        private val SAFE_SEGMENT_REGEX = Regex("^[A-Za-z0-9._-]+$")

        fun sanitizePathSegment(segment: String): String? {
            if (segment.isEmpty()) return null
            if (segment.contains("..") || segment.contains('/') || segment.contains('\\') || segment.contains('\u0000')) {
                return null
            }
            return if (SAFE_SEGMENT_REGEX.matches(segment)) segment else null
        }

        fun verifyToken(provided: String?, expected: String): Boolean {
            if (provided.isNullOrEmpty() || expected.isEmpty()) return false
            val a = provided.toByteArray(StandardCharsets.UTF_8)
            val b = expected.toByteArray(StandardCharsets.UTF_8)
            return MessageDigest.isEqual(a, b)
        }

        private fun generateTokenHex(): String {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
