package com.aegissoft.dolphyx.engine.usb

/**
 * Detection and IRIO handshake rules for the Dangerous Prototypes USB IR Toy
 * (Microchip CDC-ACM, VID 0x04D8).
 *
 * This build only enables detection and receive. The transmit frame encoding
 * could not be verified against firmware documentation, so no TX command is
 * implemented and none will be guessed: a wrong frame is worse than no frame.
 */
object IrToyCodec {

    const val VENDOR_ID = 0x04D8
    val PRODUCT_IDS: Set<Int> = setOf(0xFD08, 0xFDFB)

    /** IRIO protocol handshake byte; the toy answers with "X0n". */
    const val HANDSHAKE = 'X'

    private const val HANDSHAKE_PREFIX = 'X'
    private const val HANDSHAKE_OK = '0'
    private const val REPLY_LENGTH = 3

    fun isIrToy(vendorId: Int, productId: Int): Boolean =
        vendorId == VENDOR_ID && productId in PRODUCT_IDS

    fun handshakeFrame(): ByteArray = byteArrayOf(HANDSHAKE.code.toByte())

    /**
     * IRIO replies start with 'X', then a status digit ('0' = OK) and a mode
     * digit. Anything else (or a short/oversized buffer) is not a handshake.
     */
    fun isHandshakeReply(bytes: ByteArray): Boolean {
        if (bytes.size < REPLY_LENGTH) return false
        return bytes[0].toInt().toChar() == HANDSHAKE_PREFIX &&
            bytes[1].toInt().toChar() == HANDSHAKE_OK &&
            bytes[2].toInt().toChar().isDigit()
    }

    /** True when the reply confirms IRIO mode (status '0'). */
    fun isIrioReply(bytes: ByteArray): Boolean = isHandshakeReply(bytes)

    fun describeReply(bytes: ByteArray): String = buildString {
        for (byte in bytes.take(REPLY_LENGTH)) {
            val value = byte.toInt() and 0xFF
            if (value in 0x20..0x7E) append(value.toChar()) else append("?" + value.toString(16))
        }
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString(" ") {
        (it.toInt() and 0xFF).toString(16).padStart(2, '0').uppercase()
    }

    /**
     * The IR Toy streams receive samples as two bytes (pulse/space width) or a
     * version byte in IRIO mode; this only groups them for display.
     */
    fun describeDevice(vendorId: Int, productId: Int, productName: String?): String {
        val vid = vendorId.toString(16).padStart(4, '0').uppercase()
        val pid = productId.toString(16).padStart(4, '0').uppercase()
        val name = productName?.takeIf { it.isNotBlank() } ?: "USB device"
        return "$name ($vid:$pid)"
    }
}
