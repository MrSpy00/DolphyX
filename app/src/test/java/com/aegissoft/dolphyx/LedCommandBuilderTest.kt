package com.aegissoft.dolphyx

import com.aegissoft.dolphyx.engine.led.LedCommandBuilder
import com.aegissoft.dolphyx.engine.led.LedModel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LedCommandBuilderTest {

    private val presets: List<LedModel> by lazy {
        val file = listOf(
            File("src/main/assets/led_presets.json"),
            File("app/src/main/assets/led_presets.json"),
        ).firstOrNull { it.exists() }
        LedCommandBuilder.parsePresets(file?.readText().orEmpty())
    }

    @Test
    fun bundledPresetsParse() {
        assertTrue(presets.size >= 4)
        val ids = presets.map { it.id }
        assertTrue(ids.contains("elk-btc"))
        assertTrue(ids.contains("elk-bledom"))
        presets.forEach { model ->
            assertTrue(model.writeUuid.isNotBlank())
            assertTrue(model.commands.isNotEmpty())
            model.commands.values.forEach { frame ->
                assertTrue(frame.size in 1..LedCommandBuilder.MAX_FRAME_BYTES)
            }
        }
    }

    @Test
    fun fillsColorTemplate() {
        val model = presets.first { it.id == "elk-btc" }
        val frame = LedCommandBuilder.build(
            model,
            LedCommandBuilder.COLOR,
            mapOf("r" to 0x12, "g" to 0x34, "b" to 0x56),
        )
        assertNotNull(frame)
        assertEquals(9, frame!!.size)
        assertEquals(listOf(126, 0, 5, 3, 0x12, 0x34, 0x56, 10, 239), frame.map { it.toInt() and 0xFF })
    }

    @Test
    fun fixedFramesNeedNoValues() {
        val model = presets.first { it.id == "elk-btc" }
        val on = LedCommandBuilder.build(model, LedCommandBuilder.POWER_ON, emptyMap())!!
        assertArrayEquals(
            byteArrayOf(126, 0, 4, 0xF0.toByte(), 0, 1, 0xFF.toByte(), 0, 0xEF.toByte()),
            on,
        )
        val off = LedCommandBuilder.build(model, LedCommandBuilder.POWER_OFF, emptyMap())!!
        assertArrayEquals(
            byteArrayOf(126, 0, 4, 0, 0, 0, 0xFF.toByte(), 0, 0xEF.toByte()),
            off,
        )
    }

    @Test
    fun clampsValuesAndRejectsMissingOnes() {
        val model = presets.first { it.id == "elk-bledom" }
        val high = LedCommandBuilder.build(model, LedCommandBuilder.COLOR, mapOf("r" to 999, "g" to -5, "b" to 10))!!
        assertEquals(255, high[4].toInt() and 0xFF)
        assertEquals(0, high[5].toInt() and 0xFF)
        assertEquals(10, high[6].toInt() and 0xFF)
        assertNull(LedCommandBuilder.build(model, LedCommandBuilder.COLOR, mapOf("r" to 1, "g" to 2)))
        assertNull(LedCommandBuilder.build(model, "not_a_command", emptyMap()))
    }

    @Test
    fun variantPresetsUseSevenPrefix() {
        val variant = presets.first { it.id == "elk-bleddm" }
        val on = LedCommandBuilder.build(variant, LedCommandBuilder.POWER_ON, emptyMap())!!
        assertEquals(126, on[0].toInt() and 0xFF)
        assertEquals(7, on[1].toInt() and 0xFF)
    }

    @Test
    fun parsesHexFrames() {
        assertArrayEquals(
            byteArrayOf(0x7E, 0x00, 0x05, 0x03, 0xFF.toByte(), 0x00, 0x00, 0x00, 0xEF.toByte()),
            LedCommandBuilder.parseHex("7e 00 05 03 ff 00 00 00 ef"),
        )
        assertArrayEquals(
            byteArrayOf(0x7E, 0x00, 0x05, 0x03, 0xFF.toByte(), 0x00, 0x00, 0x00, 0xEF.toByte()),
            LedCommandBuilder.parseHex("0x7e0x000x050x030xff0x000x000x000xef"),
        )
        assertArrayEquals(
            byteArrayOf(0x7E, 0xEF.toByte()),
            LedCommandBuilder.parseHex("7e, ef"),
        )
    }

    @Test
    fun rejectsBadHex() {
        assertNull(LedCommandBuilder.parseHex(""))
        assertNull(LedCommandBuilder.parseHex("zz"))
        assertNull(LedCommandBuilder.parseHex("7e gg"))
        assertNull(LedCommandBuilder.parseHex("7e 100"))
        assertNull(LedCommandBuilder.parseHex("7e".repeat(21)))
        assertNull(LedCommandBuilder.parseHex("7e00050"))
    }

    @Test
    fun hexFormatterUppercases() {
        assertEquals("7E 00 05 03 FF EF", LedCommandBuilder.hex(byteArrayOf(0x7E, 0, 5, 3, 0xFF.toByte(), 0xEF.toByte())))
    }

    @Test
    fun malformedPresetSourceIsSkipped() {
        assertEquals(emptyList<LedModel>(), LedCommandBuilder.parsePresets("not json"))
        assertEquals(emptyList<LedModel>(), LedCommandBuilder.parsePresets("{}"))
        val partly = """{"models":[{"id":"x","service":"s","write":"w","commands":{"on":[1,2]}},{"id":"","service":"s"}]}"""
        val parsed = LedCommandBuilder.parsePresets(partly)
        assertEquals(1, parsed.size)
        assertEquals("x", parsed.first().id)
    }
}
