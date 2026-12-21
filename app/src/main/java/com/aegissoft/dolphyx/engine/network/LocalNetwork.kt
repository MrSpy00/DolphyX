package com.aegissoft.dolphyx.engine.network

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

/**
 * Guard for the only cleartext HTTP this app performs: DLNA device descriptions
 * and IPP print jobs on the user's own LAN. SSDP replies and mDNS records are
 * untrusted input, so a public host must never turn DolphyX into an SSRF pivot.
 */
object LocalNetwork {

    /** True for loopback, RFC1918, link-local (169.254/fe80) and IPv6 ULA (fc00::/7). */
    fun isPrivateAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isMulticastAddress) return false
        if (address.isLoopbackAddress) return true
        if (address.isSiteLocalAddress || address.isLinkLocalAddress) return true
        val bytes = address.address
        return address is Inet6Address && bytes.isNotEmpty() && (bytes[0].toInt() and 0xFE) == 0xFC
    }

    /** Parses an IP literal or resolves a local mDNS name; public results are rejected. */
    fun isPrivateHost(host: String): Boolean {
        val clean = host.trim().removePrefix("[").removeSuffix("]")
        if (clean.isBlank()) return false
        val address = runCatching { InetAddress.getByName(clean) }.getOrNull() ?: return false
        return isPrivateAddress(address)
    }

    /** LAN-only variant used for SSDP/mDNS results: loopback never counts as a device. */
    fun isLanHost(host: String): Boolean = isPrivateHost(host) && !isLoopbackHost(host)

    fun isLoopbackHost(host: String): Boolean {
        val clean = host.trim().removePrefix("[").removeSuffix("]")
        val address = runCatching { InetAddress.getByName(clean) }.getOrNull() ?: return false
        return address.isLoopbackAddress
    }

    fun isLanUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host ?: return false
        return isLanHost(host)
    }

    fun hostOf(url: String): String? = runCatching { URI(url).host }.getOrNull()

    /** Bare IPv6 literals must be bracketed before they are pasted into a URL. */
    fun urlHost(host: String): String {
        val clean = host.trim().removePrefix("[").removeSuffix("]")
        return if (clean.contains(':')) "[$clean]" else clean
    }

    /** Picks the first non-loopback IPv4 LAN address, used to bind local servers. */
    fun localIpv4(): String? {
        return runCatching {
            java.net.NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()
    }
}
