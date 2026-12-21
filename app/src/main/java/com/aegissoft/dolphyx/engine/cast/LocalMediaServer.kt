package com.aegissoft.dolphyx.engine.cast

import android.content.Context
import android.net.Uri
import com.aegissoft.dolphyx.engine.network.LocalNetwork
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * Authenticated LAN HTTP file server with byte-range support for DLNA/browser playback.
 * The selected document is copied into cache while the session is alive and the URL
 * carries a random per-session token, so another device on the network cannot pull the
 * user's media without the link the user chose to share.
 */
class LocalMediaServer {

    data class Session(val url: String, val mime: String)

    private var serverSocket: ServerSocket? = null
    private var cacheFile: File? = null
    private var worker: Thread? = null
    private var executor: ExecutorService? = null
    private var mime: String = "video/mp4"

    @Volatile
    private var token: String = ""

    private val clients: MutableSet<Socket> =
        Collections.newSetFromMap(ConcurrentHashMap<Socket, Boolean>())

    fun start(context: Context, uri: Uri, mimeOverride: String? = null): Session? {
        stop()
        val copied = runCatching {
            val suffix = context.contentResolver.getType(uri)?.substringAfterLast('/')?.let { ".$it" } ?: ".mp4"
            val target = File.createTempFile("dolphyx_cast_", suffix, context.cacheDir)
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                } ?: run {
                    target.delete()
                    return null
                }
            } catch (e: Exception) {
                target.delete()
                throw e
            }
            target
        }.getOrNull() ?: return null

        cacheFile = copied
        mime = mimeOverride
            ?: context.contentResolver.getType(uri)
            ?: mimeFor(copied.name)

        val bindIp = LocalNetwork.localIpv4()
        val bindAddress = runCatching {
            if (bindIp != null) InetAddress.getByName(bindIp) else InetAddress.getLoopbackAddress()
        }.getOrElse { InetAddress.getLoopbackAddress() }
        val socket = runCatching { ServerSocket(0, 16, bindAddress) }.getOrNull() ?: run {
            copied.delete()
            cacheFile = null
            return null
        }
        serverSocket = socket
        token = newToken()
        val pool = Executors.newFixedThreadPool(MAX_CLIENTS)
        executor = pool
        worker = thread(isDaemon = true, name = "dolphyx-media-server") {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                if (clients.size >= MAX_CLIENTS) {
                    runCatching { client.close() }
                    continue
                }
                clients.add(client)
                runCatching { pool.execute { serve(client, copied) } }
                    .onFailure { clients.remove(client); runCatching { client.close() } }
            }
        }
        val host = bindIp ?: "127.0.0.1"
        return Session("http://$host:${socket.localPort}/media?token=$token", mime)
    }

    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        clients.forEach { runCatching { it.close() } }
        clients.clear()
        executor?.shutdownNow()
        executor = null
        worker = null
        cacheFile?.delete()
        cacheFile = null
        token = ""
    }

    private fun serve(client: Socket, file: File) {
        try {
            client.soTimeout = SOCKET_TIMEOUT_MS
            client.use { socket ->
                val reader = socket.getInputStream().bufferedReader()
                val requestLine = reader.readLine().orEmpty().take(MAX_REQUEST_LINE)
                val headers = mutableMapOf<String, String>()
                var headerCount = 0
                while (headerCount < MAX_HEADERS) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                    headerCount++
                }
                val output = socket.getOutputStream()
                val parts = requestLine.split(' ')
                if (parts.size < 2) {
                    writeStatus(output, 400, "Bad Request")
                    return
                }
                val method = parts[0].uppercase()
                if (method != "GET" && method != "HEAD") {
                    writeStatus(output, 405, "Method Not Allowed")
                    return
                }
                val target = runCatching { URI(parts[1]) }.getOrNull()
                if (target == null || target.path != MEDIA_PATH) {
                    writeStatus(output, 404, "Not Found")
                    return
                }
                if (!constantTimeEquals(queryToken(target.rawQuery), token)) {
                    writeStatus(output, 403, "Forbidden")
                    return
                }
                val length = file.length()
                if (length <= 0) {
                    writeStatus(output, 404, "Not Found")
                    return
                }
                val rangeHeader = headers["range"]
                val range = parseRange(rangeHeader, length)
                if (range == null && rangeHeader != null) {
                    writeStatus(output, 416, "Range Not Satisfiable", extra = "Content-Range: bytes */$length\r\n")
                    return
                }
                if (range == null) {
                    writeCommon(output, 200, "OK", mime, length, null)
                    if (method == "GET") file.inputStream().use { it.copyTo(output) }
                } else {
                    val (start, end) = range
                    val count = end - start + 1
                    writeCommon(output, 206, "Partial Content", mime, count, "bytes $start-$end/$length")
                    if (method == "GET") {
                        RandomAccessFile(file, "r").use { raf ->
                            raf.seek(start)
                            val buffer = ByteArray(64 * 1024)
                            var remaining = count
                            while (remaining > 0) {
                                val read = raf.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                                if (read <= 0) break
                                output.write(buffer, 0, read)
                                remaining -= read
                            }
                        }
                    }
                }
                output.flush()
            }
        } catch (_: Exception) {
            // A browser/DLNA player that disconnects mid-response is normal.
        } finally {
            clients.remove(client)
            runCatching { client.close() }
        }
    }

    private fun writeStatus(output: OutputStream, code: Int, reason: String, extra: String = "") {
        output.write(
            (
                "HTTP/1.1 $code $reason\r\n" +
                    "Content-Length: 0\r\n" +
                    extra +
                    "Connection: close\r\n\r\n"
                ).toByteArray(),
        )
        output.flush()
    }

    private fun writeCommon(
        output: OutputStream,
        code: Int,
        reason: String,
        contentType: String,
        contentLength: Long,
        contentRange: String?,
    ) {
        val head = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: $contentLength\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Cache-Control: no-store\r\n")
            if (contentRange != null) append("Content-Range: $contentRange\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(head.toByteArray())
    }

    private fun queryToken(rawQuery: String?): String? {
        if (rawQuery.isNullOrBlank()) return null
        return rawQuery.split('&').firstNotNullOfOrNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) return@firstNotNullOfOrNull null
            if (pair.substring(0, idx) != "token") return@firstNotNullOfOrNull null
            runCatching { java.net.URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrNull()
        }
    }

    companion object {
        private const val MEDIA_PATH = "/media"
        private const val MAX_CLIENTS = 4
        private const val MAX_HEADERS = 32
        private const val MAX_REQUEST_LINE = 2048
        private const val SOCKET_TIMEOUT_MS = 8000

        private fun newToken(): String {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }

        internal fun constantTimeEquals(provided: String?, expected: String): Boolean {
            if (provided == null || expected.isEmpty()) return false
            return MessageDigest.isEqual(
                provided.toByteArray(Charsets.UTF_8),
                expected.toByteArray(Charsets.UTF_8),
            )
        }

        /** Parses a single `bytes=start-end` range. Invalid or multi ranges return null (416). */
        fun parseRange(header: String?, length: Long): Pair<Long, Long>? {
            if (header == null || !header.startsWith("bytes=") || length <= 0) return null
            val spec = header.removePrefix("bytes=").substringBefore(',')
            val parts = spec.split('-')
            if (parts.size != 2) return null
            return if (parts[0].isBlank()) {
                val suffix = parts[1].toLongOrNull() ?: return null
                if (suffix <= 0) return null
                val start = (length - suffix).coerceAtLeast(0)
                start to (length - 1)
            } else {
                val start = parts[0].toLongOrNull() ?: return null
                if (start < 0 || start >= length) return null
                val end = parts[1].toLongOrNull()?.coerceAtMost(length - 1) ?: (length - 1)
                if (start > end) null else start to end
            }
        }

        fun localIpv4(): String? = LocalNetwork.localIpv4()

        private fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "wav" -> "audio/wav"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            else -> "application/octet-stream"
        }
    }
}
