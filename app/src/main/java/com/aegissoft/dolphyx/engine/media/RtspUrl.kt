package com.aegissoft.dolphyx.engine.media

import java.util.Base64

/**
 * Validation and URL-safe transport for the camera stream URLs DolphyX hands to
 * the in-app player.
 *
 * The URL travels through a navigation route as a Base64 token so a camera
 * credential (`rtsp://user:pass@host/...`) never lands in a route string, a log
 * line or an activity extra. Only `rtsp://` and `rtsps://` are accepted: the
 * player never opens arbitrary schemes.
 */
object RtspUrl {

    const val MAX_URL_LENGTH = 2048
    private const val DEFAULT_PORT = 554

    data class Endpoint(
        val scheme: String,
        val host: String,
        val port: Int,
        val path: String,
        val hasCredentials: Boolean,
    )

    /** True when [url] is a syntactically valid RTSP/RTSPS endpoint DolphyX will open. */
    fun isSupported(url: String): Boolean = parse(url) != null

    /**
     * Parses an RTSP URL. Returns null for any other scheme, blank host,
     * out-of-range port, embedded whitespace or control characters, or an
     * oversized URL.
     */
    fun parse(url: String): Endpoint? {
        val raw = url.trim()
        if (raw.isEmpty() || raw.length > MAX_URL_LENGTH) return null
        if (raw.any { it.isWhitespace() || it.isISOControl() }) return null

        val schemeEnd = raw.indexOf("://").takeIf { it > 0 } ?: return null
        val scheme = raw.substring(0, schemeEnd).lowercase()
        if (scheme != "rtsp" && scheme != "rtsps") return null

        val rest = raw.substring(schemeEnd + 3)
        if (rest.isEmpty()) return null

        val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val authority = if (authorityEnd < 0) rest else rest.substring(0, authorityEnd)
        val tail = if (authorityEnd < 0) "" else rest.substring(authorityEnd)
        if (authority.isEmpty()) return null

        val atIndex = authority.lastIndexOf('@')
        val userInfo = if (atIndex >= 0) authority.substring(0, atIndex) else null
        val hostPort = if (atIndex >= 0) authority.substring(atIndex + 1) else authority
        if (hostPort.isEmpty()) return null

        val host: String
        val port: Int
        if (hostPort.startsWith("[")) {
            // IPv6 literal: [::1]:554
            val close = hostPort.indexOf(']')
            if (close < 0) return null
            host = hostPort.substring(1, close)
            val remainder = hostPort.substring(close + 1)
            port = when {
                remainder.isEmpty() -> DEFAULT_PORT
                remainder.startsWith(":") -> remainder.substring(1).toIntOrNull() ?: return null
                else -> return null
            }
        } else {
            val colon = hostPort.lastIndexOf(':')
            if (colon >= 0 && hostPort.indexOf(':') == colon) {
                host = hostPort.substring(0, colon)
                port = hostPort.substring(colon + 1).toIntOrNull() ?: return null
            } else {
                host = hostPort
                port = DEFAULT_PORT
            }
        }
        if (host.isBlank()) return null
        if (port !in 1..65535) return null
        if (host.any { it.isWhitespace() || it.isISOControl() }) return null

        val path = tail.substringBefore('?').substringBefore('#').ifEmpty { "/" }
        return Endpoint(
            scheme = scheme,
            host = host,
            port = port,
            path = path,
            hasCredentials = !userInfo.isNullOrEmpty(),
        )
    }

    /**
     * Encodes a validated URL into the opaque route token. Returns null when the
     * URL is not supported so callers never navigate to a dead player.
     */
    fun encode(url: String): String? {
        val trimmed = url.trim()
        if (parse(trimmed) == null) return null
        val bytes = trimmed.toByteArray(Charsets.UTF_8)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /** Decodes a route token and re-validates the URL it contains. */
    fun decode(token: String): Result<String> = runCatching {
        require(token.isNotEmpty() && token.length <= MAX_TOKEN_LENGTH) { "Empty player token" }
        require(token.all { it.isLetterOrDigit() || it == '-' || it == '_' }) { "Malformed player token" }
        val padded = token + "=".repeat((4 - token.length % 4) % 4)
        val url = String(Base64.getUrlDecoder().decode(padded), Charsets.UTF_8)
        require(parse(url) != null) { "Unsupported stream URL" }
        url
    }

    /** Rebuilds a credential-free label such as `rtsp://192.168.1.20:554/live`. */
    fun displayLabel(url: String): String {
        val endpoint = parse(url) ?: return url
        val host = if (endpoint.host.contains(':')) "[${endpoint.host}]" else endpoint.host
        return "${endpoint.scheme}://$host:${endpoint.port}${endpoint.path}"
    }

    private const val MAX_TOKEN_LENGTH = ((MAX_URL_LENGTH * 4) / 3) + 8
}
