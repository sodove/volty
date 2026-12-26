package ru.sodovaya.volty.notification

import ru.sodovaya.volty.domain.model.BmsData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LiveSummaryTest {
    private val charging = BmsData(
        isConnected = true, socKnown = true, soc = 50f, voltage = 60f,
        current = 5f, power = 300f, charge = 10f, capacity = 20f
    )

    private fun summary(data: BmsData = charging, average: Float? = 300f, recent: Float? = 300f) =
        liveSummary("Wheel", data, average, recent, 60f, false)

    @Test fun chargingUsesTheDashboardEstimate() {
        assertEquals(120, summary().etaMinutes)
    }

    @Test fun dischargeAndUnearnedPowerNeverShowAChargeEstimate() {
        assertNull(summary(charging.copy(current = -5f, power = -300f), -300f, -300f).etaMinutes)
        assertNull(summary(average = null).etaMinutes)
        assertNull(summary(average = -300f).etaMinutes)
        assertNull(summary(charging.copy(hasPower = false), recent = null).etaMinutes)
        assertNull(summary(charging.copy(hasPower = false)).etaMinutes)
        assertNull(summary(charging.copy(power = -300f)).etaMinutes)
        assertNull(summary(charging.copy(capacity = 0f)).etaMinutes)
        assertNull(summary(charging.copy(isConnected = false)).etaMinutes)
    }

    @Test fun missingReadingsCannotBecomeZeroOrRetainedNumbers() {
        val unknown = summary(charging.copy(socKnown = false, hasCurrent = false, voltage = 0f))
        assertNull(unknown.socPercent)
        assertNull(unknown.currentA)
        assertNull(unknown.voltageV)
        assertEquals("— · — · —", LiveNotificationText.content(unknown))
        val offline = summary(charging.copy(isConnected = false))
        assertNull(offline.socPercent)
        assertNull(offline.currentA)
        assertNull(offline.voltageV)
        assertEquals("Disconnected", LiveNotificationText.content(offline))
    }

    @Test fun measuredZeroRemainsVisible() {
        val zero = summary(charging.copy(soc = 0f, current = 0f))
        assertEquals(0, zero.socPercent)
        assertEquals(0f, zero.currentA)
    }

    @Test fun aPartialVehicleCannotClaimWholeVehicleReadings() {
        val partial = liveSummary("Wheel", charging, 300f, 300f, 60f, false, isPartial = true)
        assertNull(partial.socPercent)
        assertNull(partial.voltageV)
        assertNull(partial.currentA)
        assertNull(partial.etaMinutes)
    }

    @Test fun currentUsesDischargePositiveConventionInBothDirections() {
        assertEquals(-5f, summary(charging).currentA)
        assertEquals(5f, summary(charging.copy(current = -5f)).currentA)
        assertEquals("50% · 60.0 V · -5.0 A", LiveNotificationText.content(summary(charging)))
        assertEquals("50% · 60.0 V · +5.0 A", LiveNotificationText.content(summary(charging.copy(current = -5f))))
        assertEquals("50% · 60.0 V · +0.0 A", LiveNotificationText.content(summary(charging.copy(current = -0f))))
    }

    @Test fun invalidSocCannotAppearInNotification() {
        for (soc in listOf(-0.1f, 100.1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertNull(summary(charging.copy(soc = soc)).socPercent)
            assertNull(summary(charging.copy(soc = soc)).etaMinutes)
        }
    }
}
