package ru.sodovaya.volty.presentation.history

import kotlinx.datetime.TimeZone
import ru.sodovaya.volty.domain.history.HistoryRide
import ru.sodovaya.volty.domain.history.HistoryRideStatus
import ru.sodovaya.volty.domain.history.HistoryTick
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HistoryBrowsePolicyTest {
    @Test fun durationUsesClockFieldsWithoutWrappingAtADay() {
        assertEquals("0:00", historyTrimDuration(0))
        assertEquals("0:59", historyTrimDuration(59))
        assertEquals("1:00", historyTrimDuration(60))
        assertEquals("59:59", historyTrimDuration(3599))
        assertEquals("1:00:00", historyTrimDuration(3600))
        assertEquals("25:02:03", historyTrimDuration(90123))
        assertEquals("0:00", historyTrimDuration(-1))
    }

    @Test fun searchMatchesVehicleAndLocalDateInEitherCommonDateFormat() {
        val ride = HistoryRide("ride", "wheel", HistoryTick(1_704_067_200_000, 10, 1), null, HistoryRideStatus.RECORDING)
        val zone = TimeZone.UTC
        assertTrue(historyRideMatches(ride, "  begode  2024-01 ", mapOf("wheel" to "Begode ET Max"), zone))
        assertTrue(historyRideMatches(ride, "01.01.2024", emptyMap(), zone))
        assertFalse(historyRideMatches(ride, "Begode", emptyMap(), zone))
        assertFalse(historyRideMatches(ride, "Begode 02.01.2024", mapOf("wheel" to "Begode ET Max"), zone))
        assertTrue(historyRideMatches(ride, "  ", emptyMap(), zone))
    }

    @Test fun searchUsesTheProvidedTimeZoneAtMidnight() {
        val ride = HistoryRide("ride", "wheel", HistoryTick(1_704_067_200_000, 10, 1), null, HistoryRideStatus.RECORDING)
        assertTrue(historyRideMatches(ride, "31.12.2023", emptyMap(), TimeZone.of("America/New_York")))
        assertFalse(historyRideMatches(ride, "2024-01-01", emptyMap(), TimeZone.of("America/New_York")))
    }
}
