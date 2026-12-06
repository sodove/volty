package ru.sodovaya.volty.data.bms

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SvWheelFramesTest {
    @Test
    fun reassemblesSplitHeaderAndBodyAfterNoise() {
        val parser = SvWheelFrames()
        val emitted = mutableListOf<SvWheelFrame>()
        val frame = liveFrame(
            voltageRaw = 8_400,
            speedRaw = 2_500,
            batteryCurrentRaw = -125,
            phaseCurrentRaw = -345,
            temperatureRaw = 333,
            dutyRaw = 755,
        )

        parser.add(byteArrayOf(0x13, 0x55), emitted::add)
        assertTrue(emitted.isEmpty())
        parser.add(byteArrayOf(0xAA.toByte()) + frame.copyOfRange(2, 13), emitted::add)
        assertTrue(emitted.isEmpty())
        parser.add(frame.copyOfRange(13, frame.size), emitted::add)

        val live = assertIs<SvWheelFrame.Live>(emitted.single())
        assertEquals(84.0, live.referenceVoltageV.toDouble(), 1e-6)
        assertEquals(90.0, live.speedKmh.toDouble(), 1e-6)
        assertEquals(1.25, live.batteryCurrentA.toDouble(), 1e-6)
        assertEquals(-34.5, live.phaseCurrentA.toDouble(), 1e-6)
        assertEquals(21.997, live.temperatureC.toDouble(), 1e-3)
        assertEquals(75.5, live.dutyPercent.toDouble(), 1e-6)
    }

    @Test
    fun emitsMultipleKnownFramesAndSkipsFfAndUnknownTypes() {
        val parser = SvWheelFrames()
        val emitted = mutableListOf<SvWheelFrame>()
        val attitude = frame(0x01).also {
            it.putI16Be(2, -123)
            it.putI16Be(4, 456)
        }
        val odometer = frame(0x04).also { it.putU32Be(2, 0xF1234567L) }

        parser.add(
            liveFrame() + frame(0xFF) + attitude + odometer + frame(0x7E),
            emitted::add,
        )

        assertEquals(3, emitted.size)
        val live = assertIs<SvWheelFrame.Live>(emitted[0])
        assertEquals(0.0, live.referenceVoltageV.toDouble(), 0.0)
        val motion = assertIs<SvWheelFrame.Attitude>(emitted[1])
        assertEquals(-12.3f, motion.pitchDegrees)
        assertEquals(45.6f, motion.rollDegrees)
        val odometerReading = assertIs<SvWheelFrame.Odometer>(emitted[2])
        assertEquals(0xF1234567L, odometerReading.meters)
        assertContentEquals(odometer, odometerReading.raw)
    }

    @Test
    fun normalizesBatteryCurrentSignAndKeepsPhaseCurrentSign() {
        val parser = SvWheelFrames()
        val emitted = mutableListOf<SvWheelFrame>()
        parser.add(liveFrame(batteryCurrentRaw = 100, phaseCurrentRaw = -100), emitted::add)
        parser.add(liveFrame(speedRaw = 0x8000, batteryCurrentRaw = -250, phaseCurrentRaw = 250), emitted::add)

        val first = assertIs<SvWheelFrame.Live>(emitted[0])
        assertEquals(-1.0, first.batteryCurrentA.toDouble(), 1e-6)
        assertEquals(-10.0, first.phaseCurrentA.toDouble(), 1e-6)
        val second = assertIs<SvWheelFrame.Live>(emitted[1])
        assertEquals(1_179.648, second.speedKmh.toDouble(), 1e-3)
        assertEquals(2.5, second.batteryCurrentA.toDouble(), 1e-6)
        assertEquals(25.0, second.phaseCurrentA.toDouble(), 1e-6)
    }

    @Test
    fun resetDiscardsAnIncompleteFrame() {
        val parser = SvWheelFrames()
        val emitted = mutableListOf<SvWheelFrame>()
        val frame = liveFrame()

        parser.add(frame.copyOfRange(0, 12), emitted::add)
        parser.reset()
        parser.add(frame.copyOfRange(12, frame.size), emitted::add)
        assertTrue(emitted.isEmpty())

        parser.add(frame, emitted::add)
        assertEquals(1, emitted.size)
    }

    private fun liveFrame(
        voltageRaw: Int = 0,
        speedRaw: Int = 0,
        batteryCurrentRaw: Int = 0,
        phaseCurrentRaw: Int = 0,
        temperatureRaw: Int = 0,
        dutyRaw: Int = 0,
    ): ByteArray = frame(0x00).also {
        it.putU16Be(2, voltageRaw)
        it.putU16Be(4, speedRaw)
        it.putI16Be(8, batteryCurrentRaw)
        it.putI16Be(10, phaseCurrentRaw)
        it.putI16Be(12, temperatureRaw)
        it.putU16Be(14, dutyRaw)
    }

    private fun frame(type: Int): ByteArray = ByteArray(FRAME_SIZE).also {
        it[0] = 0x55
        it[1] = 0xAA.toByte()
        it[18] = type.toByte()
    }

    private fun ByteArray.putU16Be(offset: Int, value: Int) {
        this[offset] = (value ushr 8).toByte()
        this[offset + 1] = value.toByte()
    }

    private fun ByteArray.putI16Be(offset: Int, value: Int) = putU16Be(offset, value and 0xFFFF)

    private fun ByteArray.putU32Be(offset: Int, value: Long) {
        for (i in 0..3) this[offset + i] = (value ushr ((3 - i) * 8)).toByte()
    }

    private companion object {
        const val FRAME_SIZE = 24
    }
}
