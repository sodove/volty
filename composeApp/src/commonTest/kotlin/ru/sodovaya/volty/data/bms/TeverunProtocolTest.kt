package ru.sodovaya.volty.data.bms

import ru.sodovaya.volty.domain.model.TelemetryMetric
import ru.sodovaya.volty.domain.model.TelemetryObservation
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TeverunProtocolTest {
    @Test
    fun only_the_stream_request_is_sent_periodically() {
        val protocol = TeverunProtocol(true)
        val request = byteArrayOf(0xAA.toByte(), 0x01, 0x10, 0x00) +
            ByteArray(15) { -1 } + byteArrayOf(0x50)
        assertTrue(protocol.handshakeCommands().isEmpty())
        assertContentEquals(request, protocol.pollCommands().single())
        assertEquals(6_500L, protocol.pollIntervalMs)
    }

    @Test
    fun fragmented_frames_resynchronize_after_a_bad_crc_and_decode_kilometres_per_hour() {
        val protocol = TeverunProtocol(true)
        val geometry = frame(0x71) { this[6] = 100; this[17] = 2 }
        val motor = frame(0x72) { word(15, 100); this[9] = 40; this[17] = 53 }
        val bad = motor.copyOf().apply { this[19] = (this[19].toInt() xor 1).toByte() }
        protocol.onNotification(byteArrayOf(3, 5) + geometry.take(8).toByteArray())
        protocol.onNotification(geometry.drop(8).toByteArray() + bad)
        assertNull(protocol.latestMotion(0))
        protocol.onNotification(motor + frame(0x73) { word(6, 25); word(9, 1500) })
        val live = assertNotNull(protocol.latestMotion(0))
        assertEquals(28.7f, live.speedKmh, 0.001f)
        assertEquals(53f, live.motorTempC)
        assertEquals(2.5f, live.tripKm)
        assertEquals(1500f, live.odometerKm)
        assertFalse(live.hasDuty)
    }

    @Test
    fun measured_pack_current_has_the_correct_sign_and_absence_does_not_create_power() {
        val protocol = TeverunProtocol(true)
        val observations = mutableListOf<TelemetryObservation>()
        protocol.telemetryObserver = { observations += it }
        protocol.onNotification(batteryFrame(9_875))
        assertEquals(12.5f, assertNotNull(protocol.latestData(0)).current)
        assertEquals(-12.5f, assertNotNull(protocol.latestMotion(0)).batteryCurrentA)
        assertEquals(-750f, assertNotNull(protocol.latestMotion(0)).powerW)
        assertFalse(observations.any { event -> event.readings.any { it.metric == TelemetryMetric.SPEED } })
        protocol.onNotification(batteryFrame(0))
        assertFalse(assertNotNull(protocol.latestData(0)).hasCurrent)
        assertFalse(assertNotNull(protocol.latestMotion(0)).hasPower)
        protocol.onNotification(batteryFrame(10_000))
        assertTrue(assertNotNull(protocol.latestData(0)).hasCurrent)
        assertEquals(0f, assertNotNull(protocol.latestMotion(0)).powerW)
    }

    @Test
    fun capacity_layout_uses_device_identity_and_cells_need_a_complete_sweep() {
        val metadata = frame(0x53) { word(8, 25); word(10, 32); this[14] = 10 }
        for ((identity, capacity) in listOf("TDE0000" to 25f, "T20000" to 32f, "" to 0f)) {
            val protocol = TeverunProtocol(true)
            protocol.identify(identity)
            protocol.onNotification(metadata + batteryFrame(10_000))
            assertEquals(capacity, assertNotNull(protocol.latestData(0)).capacity)
            protocol.onNotification(cells(0x55, 3_900))
            protocol.onNotification(cells(0x51, 4_000))
            assertTrue(assertNotNull(protocol.latestData(0)).cellVoltages.isEmpty())
            protocol.onNotification(cells(0x55, 3_900))
            val pack = assertNotNull(protocol.latestData(0))
            assertEquals(10, pack.cellVoltages.size)
            assertEquals(3.9f, pack.cellVoltages.last())
            protocol.reset()
            assertNull(protocol.latestData(0))
            assertNull(protocol.latestMotion(0))
        }
    }

    private fun batteryFrame(rawCurrent: Int): ByteArray = frame(0x52) {
        word(2, 600)
        word(6, rawCurrent)
        this[8] = 65
        this[10] = 62
    }

    private fun cells(type: Int, voltageMv: Int): ByteArray = frame(type) {
        for (index in 0 until 8) word(2 + index * 2, voltageMv)
    }

    private fun frame(type: Int, payload: ByteArray.() -> Unit): ByteArray =
        ByteArray(20).apply {
            this[0] = 0x55
            this[1] = type.toByte()
            payload()
            var remainder = 0
            take(19).forEach { byte ->
                remainder = remainder xor (byte.toInt() and 255)
                repeat(8) {
                    remainder = ((remainder shl 1) xor (if (remainder >= 128) 7 else 0)) and 255
                }
            }
            this[19] = remainder.toByte()
        }

    private fun ByteArray.word(index: Int, value: Int) {
        this[index] = (value ushr 8).toByte()
        this[index + 1] = value.toByte()
    }
}
