package com.aegissoft.dolphyx.engine.cast

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import com.aegissoft.dolphyx.engine.network.LocalNetwork
import org.w3c.dom.Element
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import javax.xml.parsers.DocumentBuilder
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

data class DlnaDevice(
    val name: String,
    val location: String,
    val controlUrl: String,
)

/**
 * Minimal DLNA/UPnP MediaRenderer client: SSDP discovery, device description parsing
 * and AVTransport SetAVTransportURI / Play / Stop SOAP calls.
 */
class DlnaCastEngine {

    suspend fun discover(timeoutMs: Int = SSDP_TIMEOUT_MS): List<DlnaDevice> = withContext(Dispatchers.IO) {
        ensureActive()
        val locations = linkedSetOf<String>()
        val search = buildString {
            append("M-SEARCH * HTTP/1.1\r\n")
            append("HOST: $SSDP_ADDRESS:$SSDP_PORT\r\n")
            append("MAN: \"ssdp:discover\"\r\n")
            append("MX: $SSDP_MX\r\n")
            append("ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n")
            append("\r\n")
        }.toByteArray()

        try {
            DatagramSocket().use { socket ->
                socket.soTimeout = SSDP_SOCKET_TIMEOUT_MS
                val address = InetAddress.getByName(SSDP_ADDRESS)
                repeat(SSDP_PROBES) {
                    ensureActive()
                    socket.send(DatagramPacket(search, search.size, address, SSDP_PORT))
                }
                val deadline = System.currentTimeMillis() + timeoutMs
                val buffer = ByteArray(4096)
                while (System.currentTimeMillis() < deadline) {
                    ensureActive()
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        runInterruptible { socket.receive(packet) }
                        val message = String(packet.data, 0, packet.length)
                        parseLocation(message)?.let { locations += it }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // timeout slice; keep waiting until the deadline
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Network unavailable or socket creation failed; report no renderers.
        }

        ensureActive()
        val descriptionSlots = Semaphore(DESCRIPTION_CONCURRENCY)
        val devices = coroutineScope {
            locations.take(MAX_LOCATIONS).map { location ->
                async {
                    ensureActive()
                    descriptionSlots.withPermit {
                        ensureActive()
                        try {
                            val xml = runInterruptible { fetchText(location) }
                            val (name, control) = parseDeviceDescription(xml, location)
                            if (control == null) null else DlnaDevice(name = name, location = location, controlUrl = control)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
            }.awaitAll().filterNotNull()
        }
        ensureActive()
        devices.distinctBy { it.controlUrl }
    }

    suspend fun setAvTransportUri(device: DlnaDevice, mediaUrl: String): Boolean = withContext(Dispatchers.IO) {
        if (!LocalNetwork.isLanUrl(device.controlUrl)) return@withContext false
        val escaped = escapeXml(mediaUrl)
        val body = soapEnvelope(
            service = SERVICE,
            action = "SetAVTransportURI",
            inner = "<InstanceID>0</InstanceID><CurrentURI>$escaped</CurrentURI>" +
                "<CurrentURIMetaData></CurrentURIMetaData>",
        )
        soap(device.controlUrl, "urn:schemas-upnp-org:service:AVTransport:1#SetAVTransportURI", body)
    }

    suspend fun play(device: DlnaDevice): Boolean = withContext(Dispatchers.IO) {
        if (!LocalNetwork.isLanUrl(device.controlUrl)) return@withContext false
        val body = soapEnvelope(
            service = SERVICE,
            action = "Play",
            inner = "<InstanceID>0</InstanceID><Speed>1</Speed>",
        )
        soap(device.controlUrl, "urn:schemas-upnp-org:service:AVTransport:1#Play", body)
    }

    suspend fun stop(device: DlnaDevice): Boolean = withContext(Dispatchers.IO) {
        if (!LocalNetwork.isLanUrl(device.controlUrl)) return@withContext false
        val body = soapEnvelope(
            service = SERVICE,
            action = "Stop",
            inner = "<InstanceID>0</InstanceID>",
        )
        soap(device.controlUrl, "urn:schemas-upnp-org:service:AVTransport:1#Stop", body)
    }

    private fun soap(controlUrl: String, soapAction: String, body: String): Boolean {
        val connection = URL(controlUrl).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "POST"
            connection.connectTimeout = HTTP_CONNECT_TIMEOUT_MS
            connection.readTimeout = HTTP_READ_TIMEOUT_MS
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            connection.setRequestProperty("SOAPACTION", "\"$soapAction\"")
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            connection.responseCode in 200..299
        } finally {
            connection.disconnect()
        }
    }

    private fun fetchText(url: String): String {
        if (!LocalNetwork.isLanUrl(url)) return ""
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = HTTP_CONNECT_TIMEOUT_MS
            connection.readTimeout = HTTP_READ_TIMEOUT_MS
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                val out = java.io.ByteArrayOutputStream()
                var total = 0
                while (total < MAX_DESCRIPTION_BYTES) {
                    val read = input.read(buffer, 0, minOf(buffer.size, MAX_DESCRIPTION_BYTES - total))
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    total += read
                }
                out.toString(Charsets.UTF_8.name())
            }
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val SERVICE = "urn:schemas-upnp-org:service:AVTransport:1"
        private const val SSDP_ADDRESS = "239.255.255.250"
        private const val SSDP_PORT = 1900
        private const val SSDP_MX = 2
        private const val SSDP_PROBES = 2
        private const val SSDP_TIMEOUT_MS = 2500
        private const val SSDP_SOCKET_TIMEOUT_MS = 500
        private const val HTTP_CONNECT_TIMEOUT_MS = 4000
        private const val HTTP_READ_TIMEOUT_MS = 5000
        private const val MAX_LOCATIONS = 32
        private const val DESCRIPTION_CONCURRENCY = 4
        private const val MAX_DESCRIPTION_BYTES = 256 * 1024

        private fun soapEnvelope(service: String, action: String, inner: String): String =
            """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:$action xmlns:u="$service">$inner</u:$action>
  </s:Body>
</s:Envelope>"""

        /**
         * Extracts the LOCATION header from an SSDP response. Only private/LAN
         * addresses are accepted so a spoofed reply cannot pivot into public
         * hosts or the loopback interface.
         */
        fun parseLocation(message: String): String? {
            return message.lineSequence()
                .firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
                ?.substringAfter(':')
                ?.trim()
                ?.takeIf { LocalNetwork.isLanUrl(it) }
        }

        /** Returns the friendly name and the AVTransport control URL resolved against [baseUrl]. */
        fun parseDeviceDescription(xml: String, baseUrl: String): Pair<String, String?> {
            if (xml.length > MAX_DESCRIPTION_BYTES) return "" to null
            val document = runCatching {
                secureDocumentBuilder().parse(InputSource(StringReader(xml)))
            }.getOrNull() ?: return "" to null
            val friendlyName = document.getElementsByTagName("friendlyName")
                .item(0)?.textContent?.trim().orEmpty()

            var control: String? = null
            val services = document.getElementsByTagName("service")
            for (i in 0 until services.length) {
                val service = services.item(i) as? Element ?: continue
                val type = service.getElementsByTagName("serviceType").item(0)?.textContent.orEmpty()
                if (!type.contains("AVTransport")) continue
                val raw = service.getElementsByTagName("controlURL").item(0)?.textContent?.trim().orEmpty()
                if (raw.isNotEmpty()) {
                    control = runCatching { URI(baseUrl).resolve(raw).toString() }.getOrDefault(raw)
                    break
                }
            }
            return friendlyName to control
        }

        /** DOCTYPE and every external entity are rejected (XXE / SSRF / billion laughs). */
        fun secureDocumentBuilder(): DocumentBuilder {
            val factory = DocumentBuilderFactory.newInstance()
            runCatching {
                factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            }
            runCatching {
                factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
            }
            runCatching {
                factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            }
            runCatching {
                factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            }
            runCatching { factory.isXIncludeAware = false }
            runCatching { factory.isExpandEntityReferences = false }
            return factory.newDocumentBuilder()
        }

        fun escapeXml(value: String): String = buildString(value.length) {
            for (char in value) {
                when (char) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&apos;")
                    else -> append(char)
                }
            }
        }
    }
}
