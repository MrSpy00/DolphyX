package com.aegissoft.dolphyx.engine.ir

import com.aegissoft.dolphyx.data.IrSignal
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class CarrierPattern(
    val frequencyHz: Int,
    val patternMicros: IntArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CarrierPattern) return false
        return frequencyHz == other.frequencyHz && patternMicros.contentEquals(other.patternMicros)
    }

    override fun hashCode(): Int {
        var result = frequencyHz
        result = 31 * result + patternMicros.contentHashCode()
        return result
    }
}

object IrProtocolEncoder {

    const val MIN_FREQUENCY_HZ = 20_000
    const val MAX_FREQUENCY_HZ = 60_000
    const val MAX_RAW_PULSES = 1024
    private const val MAX_PATTERN_PULSES = 1024

    /**
     * RC5/RC5X receivers ignore a second press of the same key while the toggle bit
     * is unchanged, so the bit flips per key press, keyed by the signal identity.
     */
    private val rc5Toggles = ConcurrentHashMap<String, Boolean>()

    fun encodeSignal(signal: IrSignal): CarrierPattern? {
        return when (signal.sigType.lowercase(Locale.ROOT)) {
            "raw" -> encodeRaw(signal)
            "parsed" -> encodeParsed(signal)
            else -> null
        }
    }

    /** True when the frequency is inside what ConsumerIrManager hardware can emit. */
    fun isSupportedFrequency(hz: Int): Boolean = hz in MIN_FREQUENCY_HZ..MAX_FREQUENCY_HZ

    private fun encodeRaw(signal: IrSignal): CarrierPattern? {
        val raw = signal.rawData?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val parts = raw.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
        if (parts.size > MAX_RAW_PULSES) return null
        val values = ArrayList<Int>(parts.size)
        for (part in parts) {
            val parsed = part.toIntOrNull() ?: return null
            if (parsed <= 0) return null
            values.add(parsed)
        }
        if (values.isEmpty()) return null
        val requested = signal.frequency?.takeIf { it > 0 } ?: 38_000
        val freq = if (isSupportedFrequency(requested)) requested else 38_000
        return CarrierPattern(freq, values.toIntArray())
    }

    private fun encodeParsed(signal: IrSignal): CarrierPattern? {
        val protocol = signal.protocol?.trim()?.uppercase(Locale.ROOT) ?: return null
        val addrBytes = parseHexBytes(signal.address)
        val cmdBytes = parseHexBytes(signal.command)
        if (addrBytes.isEmpty() || cmdBytes.isEmpty()) return null

        return when (protocol) {
            // A one-byte address is the 8-bit NEC frame, so the second byte is its
            // complement. Two bytes mean a 16-bit address and must not be inverted.
            "NEC" -> encodeNec(
                addrBytes[0],
                addrBytes.getOrElse(1) { addrBytes[0].inv() and 0xFF },
                cmdBytes[0],
                cmdBytes.getOrElse(1) { cmdBytes[0].inv() and 0xFF },
            )
            "NECEXT" -> encodeNec(
                addrBytes[0],
                addrBytes.getOrElse(1) { 0 },
                cmdBytes[0],
                cmdBytes.getOrElse(1) { 0 },
            )
            "NEC42" -> encodeNec42(addrBytes, cmdBytes)
            "SAMSUNG32" -> encodeSamsung32(addrBytes, cmdBytes)
            "SIRC" -> repeat(encodeSirc(cmdBytes[0], addrBytes[0], totalBits = 12), SIRC_REPEATS, SIRC_GAP_US)
            "SIRC15" -> repeat(encodeSirc(cmdBytes[0], addrBytes[0], totalBits = 15), SIRC_REPEATS, SIRC_GAP_US)
            "SIRC20" -> repeat(encodeSirc20(cmdBytes[0], addrBytes), SIRC_REPEATS, SIRC_GAP_US)
            "RC5" -> encodeRc5(addrBytes[0], cmdBytes[0], extended = false, toggle = nextRc5Toggle(signal))
            "RC5X" -> {
                val extended = cmdBytes[0] and 0x40
                encodeRc5(
                    addrBytes[0],
                    cmdBytes[0],
                    extended = extended != 0,
                    toggle = nextRc5Toggle(signal),
                )
            }
            "RC6" -> repeat(encodeRc6(addrBytes[0], cmdBytes[0]), RC6_REPEATS, RC6_GAP_US)
            else -> null
        }.let { pattern ->
            // NEC and Samsung expect a repeat of the whole frame inside one press.
            if (pattern == null) null else when (protocol) {
                "NEC", "NECEXT", "NEC42" -> repeat(pattern, NEC_REPEATS, NEC_GAP_US)
                "SAMSUNG32" -> repeat(pattern, SAMSUNG_REPEATS, SAMSUNG_GAP_US)
                else -> pattern
            }
        }
    }

    private fun parseHexBytes(hexStr: String?): IntArray {
        val clean = hexStr?.trim().orEmpty()
        if (clean.isEmpty()) return IntArray(0)
        val tokens = clean.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
        val out = IntArray(tokens.size)
        for (i in tokens.indices) {
            val token = tokens[i].removePrefix("0x").removePrefix("0X")
            val v = token.toIntOrNull(16) ?: return IntArray(0)
            out[i] = v and 0xFF
        }
        return out
    }

    private fun nextRc5Toggle(signal: IrSignal): Int {
        val key = "${signal.remoteId}|${signal.protocol}|${signal.address}|${signal.command}"
        val next = rc5Toggles.compute(key) { _, current -> current != true } ?: false
        return if (next) 1 else 0
    }

    /** Repeats a frame with a space gap, staying inside the platform pulse budget. */
    private fun repeat(pattern: CarrierPattern, times: Int, gapMicros: Int): CarrierPattern {
        if (times <= 1) return pattern
        val base = pattern.patternMicros
        if (base.size * times + (times - 1) > MAX_PATTERN_PULSES) return pattern
        val out = ArrayList<Int>(base.size * times + times - 1)
        for (i in 0 until times) {
            if (i > 0) out.add(gapMicros)
            base.forEach { out.add(it) }
        }
        return pattern.copy(patternMicros = out.toIntArray())
    }

    private fun encodeNec(a0: Int, a1: Int, c0: Int, c1: Int): CarrierPattern {
        val pattern = ArrayList<Int>(68)
        pattern.add(9000)
        pattern.add(4500)
        appendLsbByte(pattern, a0, 562, 562, 1687)
        appendLsbByte(pattern, a1, 562, 562, 1687)
        appendLsbByte(pattern, c0, 562, 562, 1687)
        appendLsbByte(pattern, c1, 562, 562, 1687)
        pattern.add(562)
        return CarrierPattern(38000, pattern.toIntArray())
    }

    private fun encodeNec42(addrBytes: IntArray, cmdBytes: IntArray): CarrierPattern {
        val addr13 = (addrBytes[0] or (addrBytes.getOrElse(1) { 0 } shl 8)) and 0x1FFF
        val addrInv13 = addr13.inv() and 0x1FFF
        val cmd8 = cmdBytes[0] and 0xFF
        val cmdInv8 = cmd8.inv() and 0xFF
        val pattern = ArrayList<Int>(88)
        pattern.add(9000)
        pattern.add(4500)
        appendLsbBits(pattern, addr13, 13, 562, 562, 1687)
        appendLsbBits(pattern, addrInv13, 13, 562, 562, 1687)
        appendLsbBits(pattern, cmd8, 8, 562, 562, 1687)
        appendLsbBits(pattern, cmdInv8, 8, 562, 562, 1687)
        pattern.add(562)
        return CarrierPattern(38000, pattern.toIntArray())
    }

    private fun encodeSamsung32(addrBytes: IntArray, cmdBytes: IntArray): CarrierPattern {
        val a0 = addrBytes[0]
        val a1 = addrBytes.getOrElse(1) { a0 }
        val c0 = cmdBytes[0]
        val c1 = cmdBytes.getOrElse(1) { c0.inv() and 0xFF }
        val pattern = ArrayList<Int>(68)
        pattern.add(4500)
        pattern.add(4500)
        appendLsbByte(pattern, a0, 550, 550, 1650)
        appendLsbByte(pattern, a1, 550, 550, 1650)
        appendLsbByte(pattern, c0, 550, 550, 1650)
        appendLsbByte(pattern, c1, 550, 550, 1650)
        pattern.add(550)
        return CarrierPattern(38000, pattern.toIntArray())
    }

    private fun encodeSirc(cmd: Int, addr: Int, totalBits: Int): CarrierPattern {
        val addrBits = totalBits - 7
        val pattern = ArrayList<Int>(2 + totalBits * 2)
        pattern.add(2400)
        pattern.add(600)
        for (i in 0 until 7) {
            val bit = (cmd ushr i) and 1
            pattern.add(if (bit == 1) 1200 else 600)
            pattern.add(600)
        }
        for (i in 0 until addrBits) {
            val bit = (addr ushr i) and 1
            pattern.add(if (bit == 1) 1200 else 600)
            pattern.add(600)
        }
        return CarrierPattern(40000, pattern.toIntArray())
    }

    private fun encodeSirc20(cmd: Int, addrBytes: IntArray): CarrierPattern {
        val addr13 = (addrBytes[0] or (addrBytes.getOrElse(1) { 0 } shl 8)) and 0x1FFF
        val pattern = ArrayList<Int>(42)
        pattern.add(2400)
        pattern.add(600)
        for (i in 0 until 7) {
            val bit = (cmd ushr i) and 1
            pattern.add(if (bit == 1) 1200 else 600)
            pattern.add(600)
        }
        for (i in 0 until 13) {
            val bit = (addr13 ushr i) and 1
            pattern.add(if (bit == 1) 1200 else 600)
            pattern.add(600)
        }
        return CarrierPattern(40000, pattern.toIntArray())
    }

    private fun encodeRc5(addr: Int, cmd: Int, extended: Boolean, toggle: Int): CarrierPattern {
        val halfBit = 889
        val s1 = 1
        val s2 = if (extended) 0 else 1
        val frame = (s1 shl 13) or (s2 shl 12) or ((toggle and 1) shl 11) or
            ((addr and 0x1F) shl 6) or (cmd and 0x3F)
        val levels = ArrayList<Pair<Boolean, Int>>(28)
        for (i in 13 downTo 0) {
            val bit = (frame ushr i) and 1
            if (bit == 1) {
                levels.add(false to halfBit)
                levels.add(true to halfBit)
            } else {
                levels.add(true to halfBit)
                levels.add(false to halfBit)
            }
        }
        val pattern = mergeLevelsToPattern(levels)
        return repeat(CarrierPattern(36000, pattern), RC5_REPEATS, RC5_GAP_US)
    }

    private fun encodeRc6(addr: Int, cmd: Int): CarrierPattern {
        val halfBit = 444
        val levels = ArrayList<Pair<Boolean, Int>>(48)
        levels.add(true to 2666)
        levels.add(false to 889)

        fun appendRc6Bit(bit: Int, width: Int) {
            if (bit == 1) {
                levels.add(true to width)
                levels.add(false to width)
            } else {
                levels.add(false to width)
                levels.add(true to width)
            }
        }

        appendRc6Bit(1, halfBit) // Start bit
        appendRc6Bit(0, halfBit) // Mode bit 2
        appendRc6Bit(0, halfBit) // Mode bit 1
        appendRc6Bit(0, halfBit) // Mode bit 0
        appendRc6Bit(0, halfBit * 2) // Trailer bit (double width)

        val payload = ((addr and 0xFF) shl 8) or (cmd and 0xFF)
        for (i in 15 downTo 0) {
            appendRc6Bit((payload ushr i) and 1, halfBit)
        }
        return CarrierPattern(36000, mergeLevelsToPattern(levels))
    }

    private fun mergeLevelsToPattern(levels: List<Pair<Boolean, Int>>): IntArray {
        val merged = ArrayList<Pair<Boolean, Int>>(levels.size)
        for (entry in levels) {
            if (merged.isEmpty()) {
                if (!entry.first) continue
                merged.add(entry)
            } else {
                val lastIdx = merged.lastIndex
                val last = merged[lastIdx]
                if (last.first == entry.first) {
                    merged[lastIdx] = last.first to (last.second + entry.second)
                } else {
                    merged.add(entry)
                }
            }
        }
        if (merged.isNotEmpty() && !merged.last().first) {
            merged.removeAt(merged.lastIndex)
        }
        return IntArray(merged.size) { idx -> merged[idx].second }
    }

    private fun appendLsbByte(
        out: MutableList<Int>,
        value: Int,
        markUs: Int,
        zeroSpaceUs: Int,
        oneSpaceUs: Int,
    ) {
        appendLsbBits(out, value, 8, markUs, zeroSpaceUs, oneSpaceUs)
    }

    private fun appendLsbBits(
        out: MutableList<Int>,
        value: Int,
        bitCount: Int,
        markUs: Int,
        zeroSpaceUs: Int,
        oneSpaceUs: Int,
    ) {
        for (i in 0 until bitCount) {
            val bit = (value ushr i) and 1
            out.add(markUs)
            out.add(if (bit == 1) oneSpaceUs else zeroSpaceUs)
        }
    }

    private const val NEC_REPEATS = 2
    private const val NEC_GAP_US = 40_000
    private const val SAMSUNG_REPEATS = 2
    private const val SAMSUNG_GAP_US = 40_000
    private const val SIRC_REPEATS = 3
    private const val SIRC_GAP_US = 25_000
    private const val RC5_REPEATS = 2
    private const val RC5_GAP_US = 89_000
    private const val RC6_REPEATS = 2
    private const val RC6_GAP_US = 50_000
}
