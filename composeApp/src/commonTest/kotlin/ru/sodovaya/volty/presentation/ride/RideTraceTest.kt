package ru.sodovaya.volty.presentation.ride

import kotlin.test.*
import ru.sodovaya.volty.domain.model.*
import ru.sodovaya.volty.util.UnitSystem
import kotlin.time.Instant

class RideTraceTest {
    @Test fun unknownIsNotParkedAndImperialPeakUsesMph() {
        val trace = RideTrace()
        assertEquals("—", trace.speedLabel(UnitSystem.IMPERIAL))
        val unknown = ControllerData(isConnected = true, speedKmh = 80f, speedSource = SpeedSource.NONE, hasDuty = false)
        val missing = trace.next(unknown, BmsData())
        assertNull(missing.maxSpeed)
        assertTrue(missing.duty.isEmpty())
        val parked = missing.next(unknown.copy(speedKmh = 0f, speedSource = SpeedSource.REPORTED,
            timestamp = Instant.fromEpochSeconds(3)), BmsData())
        assertEquals("max 0 mph", parked.speedLabel(UnitSystem.IMPERIAL))
        assertEquals("max 50 mph", parked.copy(maxSpeed = 80f).speedLabel(UnitSystem.IMPERIAL))
    }

    @Test fun oneSampleIsCountedOnceAndThePeakOutlivesTheTrace() {
        val battery = BmsData()
        val first = ControllerData(isConnected = true, speedKmh = 80f, speedSource = SpeedSource.REPORTED,
            dutyPercent = 88f, timestamp = Instant.fromEpochSeconds(1))
        var trace = RideTrace().next(first, battery).next(first, battery)
        assertEquals(listOf(80f), trace.speed)
        repeat(50) { trace = trace.next(first.copy(speedKmh = 5f, dutyPercent = 4f,
            timestamp = Instant.fromEpochSeconds(2L + it)), battery) }
        assertEquals(40, trace.speed.size)
        assertEquals(80f, trace.maxSpeed)
        assertEquals(88f, trace.maxDuty)
    }
}
