package com.aegissoft.dolphyx.engine.led

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** One slot of a preset frame: either a literal byte or a named variable. */
sealed interface LedToken {
    data class Fixed(val value: Int) : LedToken
    data class Variable(val name: String) : LedToken
}

data class LedModel(
    val id: String,
    val name: String,
    val serviceUuid: String,
    val writeUuid: String,
    val notifyUuid: String,
    val commands: Map<String, List<LedToken>>,
) {
    fun commandNames(): List<String> = commands.keys.sorted()
}

/**
 * Turns the preset table in `assets/led_presets.json` into frames and validates
 * raw user-supplied hex. Pure Kotlin so the packet rules can be unit tested
 * without a Bluetooth adapter.
 */
object LedCommandBuilder {

    const val MAX_FRAME_BYTES = 20

    const val POWER_ON = "power_on"
    const val POWER_OFF = "power_off"
    const val COLOR = "color"
    const val WHITE = "white"
    const val BRIGHTNESS = "brightness"
    const val EFFECT = "effect"
    const val QUERY = "query"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Parses the bundled preset table. Malformed entries are skipped, never fatal. */
    fun parsePresets(source: String): List<LedModel> {
        val root = runCatching { json.parseToJsonElement(source) }.getOrNull() as? JsonObject ?: return emptyList()
        val array = root["models"] as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            runCatching { parseModel(element as JsonObject) }.getOrNull()
        }
    }

    private fun parseModel(obj: JsonObject): LedModel {
        val id = obj.str("id") ?: return fail()
        val name = obj.str("name") ?: id
        val service = obj.str("service") ?: return fail()
        val write = obj.str("write") ?: return fail()
        val notify = obj.str("notify") ?: service
        val commandsJson = obj["commands"] as? JsonObject ?: return fail()
        val commands = commandsJson.mapValues { (_, value) ->
            val frame = value as? JsonArray ?: return fail()
            frame.map { part ->
                when (part) {
                    is JsonPrimitive -> {
                        part.intOrNull?.let { LedToken.Fixed(it) }
                            ?: part.content.takeIf { it.isNotEmpty() }?.let { LedToken.Variable(it) }
                            ?: return fail()
                    }
                    else -> return fail()
                }
            }
        }.filterValues { it.isNotEmpty() && it.size <= MAX_FRAME_BYTES }
        if (commands.isEmpty()) return fail()
        return LedModel(id, name, service, write, notify, commands)
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }

    private fun fail(): Nothing = throw IllegalArgumentException("invalid LED preset")

    /**
     * Fills [command]'s template for [model]. Returns null when the command is
     * not in the preset or a required variable has no value. Every variable is
     * clamped to a single byte (0..255).
     */
    fun build(model: LedModel, command: String, values: Map<String, Int>): ByteArray? {
        val template = model.commands[command] ?: return null
        if (template.size > MAX_FRAME_BYTES) return null
        val out = ByteArray(template.size)
        for ((index, token) in template.withIndex()) {
            val byte = when (token) {
                is LedToken.Fixed -> token.value
                is LedToken.Variable -> values[token.name] ?: return null
            }
            out[index] = byte.coerceIn(0, 255).toByte()
        }
        return out
    }

    /** Parses "7e 00 05 03 ff 00 00 00 ef" or "7e000503ff0000ef" (0x prefix allowed). */
    fun parseHex(text: String): ByteArray? {
        val cleaned = text.trim()
            .replace("0x", "", ignoreCase = true)
            .replace(",", " ")
            .replace("-", " ")
        if (cleaned.isBlank()) return null
        val parts = cleaned.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val bytes = if (parts.size > 1) {
            parts.map { part ->
                val value = part.toIntOrNull(16) ?: return null
                if (value !in 0..255) return null
                value.toByte()
            }
        } else {
            val joined = parts.single()
            if (joined.length % 2 != 0) return null
            val chunked = joined.chunked(2).map { pair ->
                pair.toIntOrNull(16) ?: return null
            }
            chunked.map { it.toByte() }
        }
        if (bytes.isEmpty() || bytes.size > MAX_FRAME_BYTES) return null
        return bytes.toByteArray()
    }

    /** Uppercase space-separated hex, used for the notification log and raw field. */
    fun hex(bytes: ByteArray): String = bytes.joinToString(" ") {
        (it.toInt() and 0xFF).toString(16).padStart(2, '0').uppercase()
    }
}
