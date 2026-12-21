package com.aegissoft.dolphyx.engine.ble

/**
 * Pure helpers for the read-only scooter telemetry screen. Nothing here writes
 * to a vehicle: it only decodes bytes that standard GATT characteristics return.
 */
object ScooterTelemetry {

    /** Names that usually belong to a scooter controller (case-insensitive match). */
    private val NAME_KEYWORDS = listOf(
        "NINEBOT",
        "SEGWAY",
        "ES2",
        "ES4",
        "MAX G30",
        "G30",
        "G2",
        "E22",
        "F40",
        "F2",
        "XIAOMI",
        "MI ELECTRIC",
        "M365",
        "PRO 2",
        "1S",
        "SCOOTER",
    )

    /** Ninebot/Segway UART service and its notify/read/write characteristics. */
    const val UART_SERVICE_UUID = "6e400001-b5a3-f393-e0a9-e50e24dcca9e"
    const val UART_NOTIFY_UUID = "6e400003-b5a3-f393-e0a9-e50e24dcca9e"
    const val UART_WRITE_UUID = "6e400002-b5a3-f393-e0a9-e50e24dcca9e"

    const val BATTERY_UUID = "00002a19-0000-1000-8000-00805f9b34fb"
    const val MANUFACTURER_UUID = "00002a29-0000-1000-8000-00805f9b34fb"
    const val MODEL_UUID = "00002a24-0000-1000-8000-00805f9b34fb"
    const val SERIAL_UUID = "00002a25-0000-1000-8000-00805f9b34fb"
    const val FIRMWARE_UUID = "00002a26-0000-1000-8000-00805f9b34fb"
    const val APPEARANCE_UUID = "00002a01-0000-1000-8000-00805f9b34fb"

    const val MAX_FRAME_LOG = 24

    fun looksLikeScooter(name: String): Boolean {
        val upper = name.uppercase()
        return NAME_KEYWORDS.any { upper.contains(it) }
    }

    /**
     * Battery Level (0x2A19) is a single unsigned byte in 0..100; 0xFF or values
     * above 100 mean "unknown", so they are returned as null instead of a bogus
     * percentage.
     */
    fun decodeBattery(bytes: ByteArray): Int? {
        if (bytes.isEmpty()) return null
        val value = bytes[0].toInt() and 0xFF
        return value.takeIf { it in 0..100 }
    }

    /** UTF-8 text characteristic value with control characters stripped. */
    fun decodeText(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return null
        val text = String(bytes, Charsets.UTF_8)
            .filter { !it.isISOControl() }
            .trim()
        return text.ifEmpty { null }
    }

    /** Upper-case hex, space separated, for the raw notification log. */
    fun hex(bytes: ByteArray): String = bytes.joinToString(" ") {
        (it.toInt() and 0xFF).toString(16).padStart(2, '0').uppercase()
    }

    /** True when a frame starts with the `5A A5` header used by Ninebot packets. */
    fun hasNinebotHeader(bytes: ByteArray): Boolean =
        bytes.size >= 2 && (bytes[0].toInt() and 0xFF) == 0x5A && (bytes[1].toInt() and 0xFF) == 0xA5

    /** Appends a frame, keeping the most recent [MAX_FRAME_LOG] entries. */
    fun appendFrame(existing: List<String>, frame: String): List<String> {
        val next = existing + frame
        return if (next.size <= MAX_FRAME_LOG) next else next.takeLast(MAX_FRAME_LOG)
    }
}
