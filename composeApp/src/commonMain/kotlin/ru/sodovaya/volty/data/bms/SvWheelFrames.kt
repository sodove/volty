package ru.sodovaya.volty.data.bms

/** Decoded telemetry emitted from one complete SV Wheel wire frame. */
internal sealed interface SvWheelFrame {
    data class Live(
        val referenceVoltageV: Float,
        val speedKmh: Float,
        val batteryCurrentA: Float,
        val phaseCurrentA: Float,
        val temperatureC: Float,
        val dutyPercent: Float,
    ) : SvWheelFrame

    data class Attitude(
        val pitchDegrees: Float,
        val rollDegrees: Float,
    ) : SvWheelFrame

    data class Odometer(val meters: Long, val raw: ByteArray) : SvWheelFrame
}

/**
 * Reassembles SV Wheel's fixed-size 55 AA frames from BLE notification chunks.
 * Notifications are arbitrary byte-stream boundaries; only a trailing partial
 * frame (at most 23 bytes) is retained between calls.
 */
internal class SvWheelFrames {
    private var pending = ByteArray(0)

    fun add(data: ByteArray, emit: (SvWheelFrame) -> Unit) {
        if (data.isEmpty()) return

        val bytes = if (pending.isEmpty()) data else pending + data
        var offset = 0
        while (offset < bytes.size) {
            val header = findHeader(bytes, offset)
            if (header < 0) {
                pending = if (bytes.u8(bytes.lastIndex) == HEADER_FIRST) {
                    byteArrayOf(HEADER_FIRST.toByte())
                } else {
                    ByteArray(0)
                }
                return
            }

            offset = header
            if (bytes.size - offset < FRAME_SIZE) {
                pending = bytes.copyOfRange(offset, bytes.size)
                return
            }

            val raw = bytes.copyOfRange(offset, offset + FRAME_SIZE)
            decode(raw)?.let(emit)
            offset += FRAME_SIZE
        }

        pending = ByteArray(0)
    }

    fun reset() {
        pending = ByteArray(0)
    }

    private fun findHeader(bytes: ByteArray, from: Int): Int {
        for (index in from until bytes.size - 1) {
            if (bytes.u8(index) == HEADER_FIRST && bytes.u8(index + 1) == HEADER_SECOND) {
                return index
            }
        }
        return -1
    }

    private fun decode(raw: ByteArray): SvWheelFrame? = when (raw.u8(TYPE_OFFSET)) {
        TYPE_LIVE -> SvWheelFrame.Live(
            referenceVoltageV = raw.u16BE(2) / 100f,
            speedKmh = raw.u16BE(4) / SPEED_RAW_PER_KMH,
            // SV reports discharge as negative; Volty represents discharge as positive.
            batteryCurrentA = -(raw.i16BE(8) / 100f),
            phaseCurrentA = raw.i16BE(10) / 10f,
            temperatureC = raw.i16BE(12) / TEMPERATURE_RAW_PER_C + 21f,
            dutyPercent = raw.u16BE(14) / 10f,
        )

        TYPE_ATTITUDE -> SvWheelFrame.Attitude(
            pitchDegrees = raw.i16BE(2) / 10f,
            rollDegrees = raw.i16BE(4) / 10f,
        )

        TYPE_ODOMETER -> SvWheelFrame.Odometer(
            meters = raw.u32BE(2),
            raw = raw,
        )

        else -> null
    }

    private companion object {
        const val FRAME_SIZE = 24
        const val HEADER_FIRST = 0x55
        const val HEADER_SECOND = 0xAA
        const val TYPE_OFFSET = 18
        const val TYPE_LIVE = 0x00
        const val TYPE_ATTITUDE = 0x01
        const val TYPE_ODOMETER = 0x04
        const val SPEED_RAW_PER_KMH = 27.7777778f
        const val TEMPERATURE_RAW_PER_C = 333.87f
    }
}
