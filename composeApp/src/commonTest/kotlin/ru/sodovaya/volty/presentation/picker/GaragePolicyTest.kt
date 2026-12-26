package ru.sodovaya.volty.presentation.picker

import kotlin.test.*
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import ru.sodovaya.volty.domain.history.*
import ru.sodovaya.volty.domain.model.*
import ru.sodovaya.volty.presentation.history.HistoryTotal
import ru.sodovaya.volty.presentation.history.HistoryTotalKind
import ru.sodovaya.volty.presentation.vehicle.VehicleBatterySnapshot
import ru.sodovaya.volty.presentation.vehicle.VehicleGlance
import ru.sodovaya.volty.presentation.vehicle.VehicleReading

@OptIn(ExperimentalTime::class)
class GaragePolicyTest {
    private fun v(id: String, connectedAt: Long? = null, pinned: Boolean = false) = Vehicle(id, id, "bicycle",
        listOf(Pack(0, "Pack", BmsType.ANT_BMS, "AA:$id")), emptyList(),
        chemistry = Chemistry.LI_ION_NMC, createdAt = Instant.fromEpochSeconds(0),
        lastConnectedAt = connectedAt?.let { Instant.fromEpochSeconds(it) }, isPinned = pinned)

    @Test fun heroIsPinnedThenLastConnectedAndNearbyOnlyBreaksTies() {
        val old = v("old", 100); val recent = v("recent", 900); val near = v("near", 50); val pinned = v("pinned", 10, pinned = true)
        assertEquals("recent", garageLayout(listOf(old, recent), emptySet()).hero?.id)
        // The scooter parked nearby must not take the top from the wheel just ridden.
        assertEquals("recent", garageLayout(listOf(old, recent, near), setOf("near")).hero?.id)
        val layout = garageLayout(listOf(old, recent, near, pinned), setOf("near"))
        assertEquals("pinned", layout.hero?.id)
        assertEquals(listOf("recent", "old", "near"), layout.others.map { it.id })
        assertEquals("b", garageLayout(listOf(v("a"), v("b")), setOf("b")).hero?.id, "never connected: nearby first")
    }

    @Test fun neverConnectedVehiclesGoLastAndAnEmptyGarageHasNoHero() {
        assertEquals(listOf("a", "b"), garageLayout(listOf(v("b"), v("a", 5)), emptySet()).let { listOf(it.hero!!.id) + it.others.map { o -> o.id } })
        assertNull(garageLayout(emptyList(), emptySet()).hero)
    }

    @Test fun whenCountsCalendarDaysNotHours() {
        val utc = TimeZone.UTC
        val day = 86_400_000L
        val now = 10 * day + 10 * 60_000 // 00:10 on day 10
        assertEquals(GarageWhen.Today(0, 5), garageWhen(10 * day + 5 * 60_000, now, utc))
        assertEquals(GarageWhen.Yesterday(23, 50), garageWhen(10 * day - 10 * 60_000, now, utc), "twenty minutes ago is still yesterday")
        assertEquals(GarageWhen.DaysAgo(6), garageWhen(4 * day, now, utc))
        assertEquals(GarageWhen.Date(3, 1), garageWhen(2 * day, now, utc))
    }

    @Test fun compoundHeadingKeepsTheOriginalAndPlainNamesAreNotDuplicated() {
        assertEquals(GarageHeading("Bumble", "Bumble_history_wheel"), garageHeading("Bumble_history_wheel"))
        for (name in listOf("My Bike", "ET Max", "_wheel", "A_1", "Wheel_")) {
            assertEquals(GarageHeading(name), garageHeading(name))
        }
    }

    private fun glance(vararg readings: VehicleReading): VehicleGlance {
        val ride = HistoryRide("r", "v", HistoryTick(1000L, 0, 0), HistoryTick(90_000_000L, 100, 0), HistoryRideStatus.COMPLETED)
        val snapshot = if (readings.isEmpty()) null else VehicleBatterySnapshot("B", readings.toList(), 89_000_000L, sourceId = "pack")
        return VehicleGlance(ride, snapshot, listOf(HistoryTotal(HistoryTotalKind.DISTANCE_KM, 8.0)))
    }

    @Test fun stationaryReadSupersedesRideWithoutRetimingOrRequiringARide() {
        val ride = glance(VehicleReading("soc_percent", 65.0, HistoryUnit.PERCENT))
        val snapshot = VehicleBatterySnapshot("B", listOf(VehicleReading("soc_percent", 74.0, HistoryUnit.PERCENT)),
            91_000_000L, sourceId = "connection")
        assertEquals(snapshot, garageBattery(ride, listOf(snapshot)))
        assertEquals(snapshot, garageBattery(null, listOf(snapshot)))
        assertEquals(ride.battery, garageBattery(ride, listOf(snapshot.copy(atEpochMillis = 100L))))
        assertEquals(89_000_000L, ride.garageSummary().atMillis)
    }

    @Test fun latestBatterySamplesDetermineTheDateAndTheTwoPrimaryMetrics() {
        val model = glance(
            VehicleReading("voltage_v", 83.3, HistoryUnit.VOLT),
            VehicleReading("battery_temperature_c", 0.0, HistoryUnit.CELSIUS),
            VehicleReading("soc_percent", 94.0, HistoryUnit.PERCENT)
        ).garageSummary()
        assertEquals(89_000_000L, model.atMillis)
        assertEquals(listOf(
            GarageMetric.Battery(VehicleReading("soc_percent", 94.0, HistoryUnit.PERCENT)),
            GarageMetric.Battery(VehicleReading("battery_temperature_c", 0.0, HistoryUnit.CELSIUS)),
        ), model.metrics)
        assertTrue(model.hasBatteryData)
    }

    @Test fun missingChargeDoesNotBecomeZeroOrMakeARideTotalLookLikeABatteryReading() {
        val model = glance(VehicleReading("soc_percent", Double.NaN, HistoryUnit.PERCENT),
            VehicleReading("voltage_v", 79.0, HistoryUnit.VOLT)).garageSummary()
        assertEquals(listOf(GarageMetric.Battery(VehicleReading("voltage_v", 79.0, HistoryUnit.VOLT))), model.metrics)
        val distance = GarageMetric.Ride(HistoryTotal(HistoryTotalKind.DISTANCE_KM, 8.0))
        assertEquals(GarageSummary(1000L, listOf(distance)), glance().garageSummary())
    }
}
