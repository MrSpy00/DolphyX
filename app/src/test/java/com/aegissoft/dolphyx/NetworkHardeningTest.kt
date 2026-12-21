package com.aegissoft.dolphyx

import com.aegissoft.dolphyx.engine.cast.DlnaCastEngine
import com.aegissoft.dolphyx.engine.cast.LocalMediaServer
import com.aegissoft.dolphyx.engine.network.IppPrintClient
import com.aegissoft.dolphyx.engine.network.LanScannerEngine
import com.aegissoft.dolphyx.engine.network.LocalNetwork
import com.aegissoft.dolphyx.engine.network.SecureLocalQrServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the LAN-only, XML and URI rules that keep the cleartext exception narrow. */
class NetworkHardeningTest {

    @Test
    fun privateAddressClassification() {
        assertTrue(LocalNetwork.isPrivateHost("192.168.1.20"))
        assertTrue(LocalNetwork.isPrivateHost("10.1.2.3"))
        assertTrue(LocalNetwork.isPrivateHost("172.16.5.4"))
        assertTrue(LocalNetwork.isPrivateHost("127.0.0.1"))
        assertTrue(LocalNetwork.isPrivateHost("169.254.10.10"))
        assertTrue(LocalNetwork.isPrivateHost("fe80::1"))
        assertTrue(LocalNetwork.isPrivateHost("fd00::5"))
        assertFalse(LocalNetwork.isPrivateHost("8.8.8.8"))
        assertFalse(LocalNetwork.isPrivateHost(""))
    }

    @Test
    fun loopbackIsNotALanDevice() {
        assertTrue(LocalNetwork.isLoopbackHost("127.0.0.1"))
        assertTrue(LocalNetwork.isLoopbackHost("::1"))
        assertTrue(LocalNetwork.isLanHost("192.168.0.9"))
        assertFalse(LocalNetwork.isLanHost("127.0.0.1"))
        assertFalse(LocalNetwork.isLanHost("8.8.8.8"))
    }

    @Test
    fun lanUrlRequiresHttpAndPrivateHost() {
        assertTrue(LocalNetwork.isLanUrl("http://192.168.1.30:631/ipp/print"))
        assertTrue(LocalNetwork.isLanUrl("https://10.0.0.5:443/"))
        assertFalse(LocalNetwork.isLanUrl("file:///etc/passwd"))
        assertFalse(LocalNetwork.isLanUrl("http://1.1.1.1/"))
        assertFalse(LocalNetwork.isLanUrl("ftp://192.168.1.2/"))
        assertFalse(LocalNetwork.isLanUrl("not a url"))
    }

    @Test
    fun ipv6HostsAreBracketedForUrls() {
        assertEquals("[fe80::1]", LocalNetwork.urlHost("fe80::1"))
        assertEquals("[fe80::1]", LocalNetwork.urlHost("[fe80::1]"))
        assertEquals("192.168.1.2", LocalNetwork.urlHost("192.168.1.2"))
    }

    @Test
    fun ssdpLocationMustStayOnLan() {
        val good = "HTTP/1.1 200 OK\r\nLOCATION: http://192.168.1.42:8080/desc.xml\r\n"
        assertEquals("http://192.168.1.42:8080/desc.xml", DlnaCastEngine.parseLocation(good))
        val public = "HTTP/1.1 200 OK\r\nLOCATION: http://203.0.113.9/steal.xml\r\n"
        assertNull(DlnaCastEngine.parseLocation(public))
        val loopback = "HTTP/1.1 200 OK\r\nLOCATION: http://127.0.0.1:8080/x.xml\r\n"
        assertNull(DlnaCastEngine.parseLocation(loopback))
    }

    @Test
    fun deviceDescriptionRejectsDoctype() {
        val xxe = """
            <?xml version="1.0"?>
            <!DOCTYPE root [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
            <root><device><friendlyName>&xxe;</friendlyName></device></root>
        """.trimIndent()
        val (name, control) = DlnaCastEngine.parseDeviceDescription(xxe, "http://192.168.1.5:80/desc.xml")
        assertEquals("", name)
        assertNull(control)
    }

    @Test
    fun deviceDescriptionResolvesControlUrl() {
        val xml = """
            <root>
              <device>
                <friendlyName>Living Room TV</friendlyName>
                <serviceList>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                    <controlURL>/ctl/AVTransport</controlURL>
                  </service>
                </serviceList>
              </device>
            </root>
        """.trimIndent()
        val (name, control) = DlnaCastEngine.parseDeviceDescription(xml, "http://192.168.1.5:9000/desc.xml")
        assertEquals("Living Room TV", name)
        assertEquals("http://192.168.1.5:9000/ctl/AVTransport", control)
    }

    @Test
    fun xmlEscapingCoversEveryMetacharacter() {
        assertEquals(
            "a&amp;b&lt;c&gt;d&quot;e&apos;f",
            DlnaCastEngine.escapeXml("a&b<c>d\"e'f"),
        )
    }

    @Test
    fun ippPathSanitisationDropsTraversal() {
        assertEquals("/ipp/print", IppPrintClient.sanitizePath(""))
        assertEquals("/printers/lab", IppPrintClient.sanitizePath("printers/lab"))
        assertEquals("/printers/lab", IppPrintClient.sanitizePath("/printers/lab"))
        assertEquals("/printers/lab", IppPrintClient.sanitizePath("../printers/./lab"))
        assertFalse(IppPrintClient.sanitizePath("printers/../../etc").contains(".."))
    }

    @Test
    fun ippSuccessRangeIsNotOnlyZero() {
        // 0x0000 is "successful-ok", 0x0001..0x00FF are other successful statuses.
        assertTrue(IppPrintClient.parseStatusCode(byteArrayOf(0x01, 0x01, 0x00, 0x01)) in 0x0000..0x00FF)
        assertTrue(IppPrintClient.parseStatusCode(byteArrayOf(0x01, 0x01, 0x04, 0x06)) !in 0x0000..0x00FF)
    }

    @Test
    fun ipLiteralDetection() {
        assertTrue(LanScannerEngine.isIpLiteral("192.168.1.1"))
        assertTrue(LanScannerEngine.isIpLiteral("::1"))
        assertTrue(LanScannerEngine.isIpLiteral("fe80::1234"))
        assertFalse(LanScannerEngine.isIpLiteral("example.com"))
        assertFalse(LanScannerEngine.isIpLiteral("999.1.1.1"))
        assertFalse(LanScannerEngine.isIpLiteral(""))
    }

    @Test
    fun rangeParsingHandlesEveryForm() {
        assertNull(LocalMediaServer.parseRange(null, 100))
        assertEquals(0L to 9L, LocalMediaServer.parseRange("bytes=0-9", 100))
        assertEquals(90L to 99L, LocalMediaServer.parseRange("bytes=-10", 100))
        assertEquals(95L to 99L, LocalMediaServer.parseRange("bytes=95-200", 100))
        assertEquals(50L to 99L, LocalMediaServer.parseRange("bytes=50-", 100))
        assertNull(LocalMediaServer.parseRange("bytes=100-", 100))
        assertNull(LocalMediaServer.parseRange("bytes=abc-def", 100))
        assertNull(LocalMediaServer.parseRange("items=0-5", 100))
    }

    @Test
    fun mediaTokenComparisonIsConstantTimeAndRejectsEmpty() {
        assertTrue(LocalMediaServer.constantTimeEquals("token", "token"))
        assertFalse(LocalMediaServer.constantTimeEquals("token", "other"))
        assertFalse(LocalMediaServer.constantTimeEquals(null, "token"))
        assertFalse(LocalMediaServer.constantTimeEquals("token", ""))
    }

    @Test
    fun qrServerTokenRules() {
        assertTrue(SecureLocalQrServer.verifyToken("abc123", "abc123"))
        assertFalse(SecureLocalQrServer.verifyToken("abc", "abc123"))
        assertFalse(SecureLocalQrServer.verifyToken(null, "abc"))
        assertFalse(SecureLocalQrServer.verifyToken("abc", ""))
        assertNull(SecureLocalQrServer.sanitizePathSegment(".."))
        assertNull(SecureLocalQrServer.sanitizePathSegment("a/b"))
        assertEquals("share", SecureLocalQrServer.sanitizePathSegment("share"))
    }
}
