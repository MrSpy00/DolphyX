package com.aegissoft.dolphyx

import com.aegissoft.dolphyx.engine.usb.IrToyCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IrToyCodecTest {

    @Test
    fun recognizesKnownProductIds() {
        assertTrue(IrToyCodec.isIrToy(0x04D8, 0xFD08))
        assertTrue(IrToyCodec.isIrToy(0x04D8, 0xFDFB))
        assertFalse(IrToyCodec.isIrToy(0x04D8, 0x0001))
        assertFalse(IrToyCodec.isIrToy(0x1234, 0xFD08))
    }

    @Test
    fun handshakeFrameIsSingleX() {
        assertEquals(1, IrToyCodec.handshakeFrame().size)
        assertEquals('X'.code.toByte(), IrToyCodec.handshakeFrame()[0])
    }

    @Test
    fun validatesIrioReply() {
        assertTrue(IrToyCodec.isIrioReply("X01".toByteArray()))
        assertTrue(IrToyCodec.isIrioReply("X02".toByteArray()))
        assertTrue(IrToyCodec.isHandshakeReply("X01extra".toByteArray()))
        assertFalse(IrToyCodec.isIrioReply("X11".toByteArray()))
        assertFalse(IrToyCodec.isIrioReply("X0".toByteArray()))
        assertFalse(IrToyCodec.isIrioReply("Y01".toByteArray()))
        assertFalse(IrToyCodec.isIrioReply(ByteArray(0)))
    }

    @Test
    fun describesReplyAndDevice() {
        assertEquals("X01", IrToyCodec.describeReply("X01".toByteArray()))
        assertEquals("X01", IrToyCodec.describeReply("X01trailing".toByteArray()))
        assertEquals("USB IR Toy (04D8:FD08)", IrToyCodec.describeDevice(0x04D8, 0xFD08, "USB IR Toy"))
        assertEquals("USB device (04D8:FDFB)", IrToyCodec.describeDevice(0x04D8, 0xFDFB, null))
    }

    @Test
    fun formatsHex() {
        assertEquals("00 7F FF", IrToyCodec.hex(byteArrayOf(0x00, 0x7F, 0xFF.toByte())))
    }
}
