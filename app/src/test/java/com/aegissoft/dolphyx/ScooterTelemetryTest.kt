package com.aegissoft.dolphyx

import com.aegissoft.dolphyx.engine.ble.ScooterTelemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScooterTelemetryTest {

    @Test
    fun recognizesScooterNames() {
        assertTrue(ScooterTelemetry.looksLikeScooter("Ninebot ES2"))
        assertTrue(ScooterTelemetry.looksLikeScooter("Segway G30"))
        assertTrue(ScooterTelemetry.looksLikeScooter("Mi Electric Scooter"))
        assertTrue(ScooterTelemetry.looksLikeScooter("ES4_1234"))
        assertFalse(ScooterTelemetry.looksLikeScooter("JBL Charge 5"))
        assertFalse(ScooterTelemetry.looksLikeScooter(""))
    }

    @Test
    fun decodesBatteryLevel() {
        assertEquals(87, ScooterTelemetry.decodeBattery(byteArrayOf(87)))
        assertEquals(0, ScooterTelemetry.decodeBattery(byteArrayOf(0)))
        assertEquals(100, ScooterTelemetry.decodeBattery(byteArrayOf(100)))
        assertNull(ScooterTelemetry.decodeBattery(byteArrayOf(0xFF.toByte())))
        assertNull(ScooterTelemetry.decodeBattery(byteArrayOf(120)))
        assertNull(ScooterTelemetry.decodeBattery(ByteArray(0)))
    }

    @Test
    fun decodesUtf8Text() {
        assertEquals("Ninebot", ScooterTelemetry.decodeText("Ninebot".toByteArray()))
        assertEquals("ES2", ScooterTelemetry.decodeText("  ES2\u0000\n".toByteArray()))
        assertNull(ScooterTelemetry.decodeText(ByteArray(0)))
        assertNull(ScooterTelemetry.decodeText(byteArrayOf(0, 1, 2)))
    }

    @Test
    fun formatsHexAndDetectsHeader() {
        val frame = byteArrayOf(0x5A, 0xA5.toByte(), 0x01, 0x0F)
        assertEquals("5A A5 01 0F", ScooterTelemetry.hex(frame))
        assertTrue(ScooterTelemetry.hasNinebotHeader(frame))
        assertFalse(ScooterTelemetry.hasNinebotHeader(byteArrayOf(0x5A)))
        assertFalse(ScooterTelemetry.hasNinebotHeader(byteArrayOf(0x00, 0xA5.toByte())))
    }

    @Test
    fun frameLogKeepsMostRecentEntries() {
        var frames = emptyList<String>()
        repeat(30) { index -> frames = ScooterTelemetry.appendFrame(frames, "frame-$index") }
        assertEquals(ScooterTelemetry.MAX_FRAME_LOG, frames.size)
        assertEquals("frame-6", frames.first())
        assertEquals("frame-29", frames.last())
    }
}
