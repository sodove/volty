package ru.sodovaya.volty.data.bms

// Wire layout: https://github.com/Laufbursche42/tr-lb-edition#ble-protocol-reference
private const val FRAME_SIZE = 20
private const val TELEMETRY_SYNC = 0x55

internal class TeverunFrames {
    private val pending = ByteArray(FRAME_SIZE)
    private var size = 0

    fun add(notification: ByteArray, accept: (ByteArray) -> Unit) {
        for (byte in notification) {
            if (size == 0 && byte.toInt() != TELEMETRY_SYNC) continue
            pending[size++] = byte
            if (size < FRAME_SIZE) continue
            if (crc8Atm(pending) == pending.last()) {
                accept(pending)
                size = 0
            } else {
                // A CRC failure can have swallowed the start of the next valid packet.
                var next = 1
                while (next < FRAME_SIZE && pending[next].toInt() != TELEMETRY_SYNC) next++
                size = FRAME_SIZE - next
                pending.copyInto(pending, startIndex = next)
            }
        }
    }

    fun reset() {
        size = 0
    }
}

internal fun teverunStreamRequest(): ByteArray = ByteArray(FRAME_SIZE) { 0xFF.toByte() }.apply {
    this[0] = 0xAA.toByte()
    this[1] = 0x01
    this[2] = 0x10
    this[3] = 0
    this[lastIndex] = crc8Atm(this)
}

private fun crc8Atm(frame: ByteArray): Byte {
    var remainder = 0
    for (index in 0 until frame.lastIndex) {
        remainder = remainder xor (frame[index].toInt() and 0xFF)
        repeat(8) {
            val polynomial = if (remainder and 0x80 != 0) 0x07 else 0
            remainder = ((remainder shl 1) xor polynomial) and 0xFF
        }
    }
    return remainder.toByte()
}
