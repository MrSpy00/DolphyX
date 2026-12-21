package com.aegissoft.dolphyx.engine.ir

import android.content.Context
import android.hardware.ConsumerIrManager
import com.aegissoft.dolphyx.data.IrSignal

class IrTransmitterEngine(context: Context) {

    private val irManager: ConsumerIrManager? =
        context.applicationContext.getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager

    fun hasIrEmitter(): Boolean {
        return irManager?.hasIrEmitter() == true
    }

    fun getCarrierFrequencies(): List<Pair<Int, Int>> {
        val mgr = irManager ?: return emptyList()
        if (!mgr.hasIrEmitter()) return emptyList()
        return mgr.carrierFrequencies?.map { range ->
            range.minFrequency to range.maxFrequency
        }.orEmpty()
    }

    fun transmit(signal: IrSignal): Result<String> {
        val mgr = irManager ?: return Result.failure(
            IllegalStateException("ConsumerIrManager unavailable on this device"),
        )
        if (!mgr.hasIrEmitter()) {
            return Result.failure(IllegalStateException("No hardware IR emitter detected"))
        }
        val pattern = IrProtocolEncoder.encodeSignal(signal) ?: return Result.failure(
            IllegalArgumentException("Unsupported or invalid IR signal: ${signal.sigType}/${signal.protocol}"),
        )
        // The HAL rejects frequencies the emitter cannot produce; check first so the
        // user gets a clear failure instead of a silent no-op.
        val ranges = getCarrierFrequencies()
        if (ranges.isNotEmpty() && ranges.none { pattern.frequencyHz in it.first..it.second }) {
            return Result.failure(
                IllegalArgumentException(
                    "Carrier ${pattern.frequencyHz} Hz is outside the emitter range " +
                        ranges.joinToString { "${it.first}-${it.second} Hz" },
                ),
            )
        }
        if (pattern.patternMicros.isEmpty() || pattern.patternMicros.size > IrProtocolEncoder.MAX_RAW_PULSES) {
            return Result.failure(IllegalArgumentException("IR pattern length is out of range"))
        }
        return try {
            mgr.transmit(pattern.frequencyHz, pattern.patternMicros)
            Result.success("Transmitted ${signal.name} at ${pattern.frequencyHz} Hz (${pattern.patternMicros.size} pulses)")
        } catch (e: RuntimeException) {
            Result.failure(e)
        }
    }
}
