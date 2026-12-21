package com.aegissoft.dolphyx

import com.aegissoft.dolphyx.engine.media.RtspUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class RtspUrlTest {

    @Test
    fun acceptsRtspAndRtsps() {
        assertTrue(RtspUrl.isSupported("rtsp://192.168.1.20:554/stream1"))
        assertTrue(RtspUrl.isSupported("rtsps://camera.local/live"))
        assertTrue(RtspUrl.isSupported("RTSP://user:pass@10.0.0.5:8554/h264"))
        assertTrue(RtspUrl.isSupported("rtsp://[fd00::1]:554/live"))
    }

    @Test
    fun rejectsNonRtspSchemesAndMalformedInput() {
        assertFalse(RtspUrl.isSupported("http://192.168.1.20/stream"))
        assertFalse(RtspUrl.isSupported("file:///etc/passwd"))
        assertFalse(RtspUrl.isSupported("javascript:alert(1)"))
        assertFalse(RtspUrl.isSupported(""))
        assertFalse(RtspUrl.isSupported("rtsp://"))
        assertFalse(RtspUrl.isSupported("rtsp:// host/live"))
        assertFalse(RtspUrl.isSupported("rtsp://host/live\nX-Injected: 1"))
        assertFalse(RtspUrl.isSupported("rtsp://host:99999/live"))
        assertFalse(RtspUrl.isSupported("rtsp://host:0/live"))
        assertFalse(RtspUrl.isSupported("rtsp://host:abc/live"))
        assertFalse(RtspUrl.isSupported("rtsp://" + "a".repeat(RtspUrl.MAX_URL_LENGTH + 10)))
    }

    @Test
    fun parseReportsDefaultPortAndCredentials() {
        val plain = RtspUrl.parse("rtsp://192.168.1.20/stream")!!
        assertEquals("rtsp", plain.scheme)
        assertEquals("192.168.1.20", plain.host)
        assertEquals(554, plain.port)
        assertEquals("/stream", plain.path)
        assertFalse(plain.hasCredentials)

        val authed = RtspUrl.parse("rtsps://admin:secret@cam.example:322/live?channel=1")!!
        assertEquals("rtsps", authed.scheme)
        assertEquals("cam.example", authed.host)
        assertEquals(322, authed.port)
        assertEquals("/live", authed.path)
        assertTrue(authed.hasCredentials)

        val v6 = RtspUrl.parse("rtsp://[fd00::1]:8554/x")!!
        assertEquals("fd00::1", v6.host)
        assertEquals(8554, v6.port)
    }

    @Test
    fun encodeDecodeRoundTrip() {
        val url = "rtsp://192.168.1.20:554/stream1?token=a+b/c"
        val token = RtspUrl.encode(url)
        assertNotNull(token)
        assertTrue(token!!.all { it.isLetterOrDigit() || it == '-' || it == '_' })
        assertEquals(url, RtspUrl.decode(token).getOrThrow())
    }

    @Test
    fun encodeRejectsUnsupportedUrls() {
        assertNull(RtspUrl.encode("http://example.com"))
        assertNull(RtspUrl.encode(""))
        assertNull(RtspUrl.encode("rtsp://host/stream with space"))
    }

    @Test
    fun decodeRejectsTamperedTokens() {
        val httpToken = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("http://192.168.1.20/live".toByteArray())
        assertTrue(RtspUrl.decode(httpToken).isFailure)
        assertTrue(RtspUrl.decode("").isFailure)
        assertTrue(RtspUrl.decode("bad token!").isFailure)
        assertTrue(RtspUrl.decode("a".repeat(4000)).isFailure)
        assertTrue(RtspUrl.decode("!!!notbase64!!!").isFailure)
    }

    @Test
    fun displayLabelDropsCredentials() {
        val label = RtspUrl.displayLabel("rtsp://admin:secret@192.168.1.20:554/stream1")
        assertEquals("rtsp://192.168.1.20:554/stream1", label)
        assertFalse(label.contains("secret"))
        assertEquals(
            "rtsps://[fd00::1]:8554/live",
            RtspUrl.displayLabel("rtsps://[fd00::1]:8554/live"),
        )
    }
}
