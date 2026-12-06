package ru.sodovaya.volty.data.history

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import ru.sodovaya.volty.domain.history.HistoryBatch
import ru.sodovaya.volty.domain.history.HistoryGpsFix
import ru.sodovaya.volty.domain.history.HistoryGpsProvider
import ru.sodovaya.volty.domain.history.HistoryMarker
import ru.sodovaya.volty.domain.history.HistoryMarkerKind
import ru.sodovaya.volty.domain.history.HistorySample
import ru.sodovaya.volty.domain.history.HistorySeriesKey
import ru.sodovaya.volty.domain.history.HistorySource
import ru.sodovaya.volty.domain.history.HistorySourceKind
import ru.sodovaya.volty.domain.history.HistoryTick

class AutomaticRideMovementTest {
    @Test
    fun stationaryBatteryAndGpsDriftDoNotStartARide() {
        val tracker = AutomaticRideMovement(listOf(battery))

        val fixes = listOf(
            gps(0, 0.0, 0.0),
            gps(1_000, 0.0, metersToLatitude(2.0)),
            gps(2_000, metersToLatitude(1.0), metersToLatitude(-1.0)),
            gps(3_000, metersToLatitude(-2.0), metersToLatitude(1.0)),
            gps(4_000, metersToLatitude(1.0), metersToLatitude(2.0)),
        )

        assertFalse(tracker.hasController)
        assertNull(tracker.observe(batch(gps = fixes)))
    }

    @Test
    fun fiveMetresOfControllerCounterMovementDoesNotQualifyRide() {
        val tracker = AutomaticRideMovement(listOf(controller))

        val first = tracker.observe(batch(samples = listOf(counter(0, 0.000))))
        val second = tracker.observe(batch(samples = listOf(counter(1_000, 0.002))))
        val third = tracker.observe(batch(samples = listOf(counter(2_000, 0.005))))

        assertNull(first)
        assertNull(second)
        assertNull(third)
    }

    @Test
    fun controllerCounterQualifiesWithoutGpsAndReportsFirstMovementTick() {
        val tracker = AutomaticRideMovement(listOf(controller))

        assertNull(tracker.observe(batch(samples = listOf(counter(0, 4.000)))))
        assertNull(tracker.observe(batch(samples = listOf(counter(1_000, 4.010)))))
        assertNull(tracker.observe(batch(samples = listOf(counter(2_000, 4.020)))))
        val confirmed = tracker.observe(batch(samples = listOf(counter(3_000, 4.030))))

        assertEquals(0L, assertNotNull(confirmed).elapsedMillis)
    }

    @Test
    fun controllerIgnoresBatteryAndGpsWhenControllerSourceExists() {
        val tracker = AutomaticRideMovement(listOf(controller, battery))
        val samples = listOf(
            counter(0, 0.0),
            HistorySample(tick(0), HistorySeriesKey(battery.id, "trip_distance_km"), 1.0),
        )
        val fixes = listOf(
            gps(0, 0.0, 0.0),
            gps(1_000, metersToLatitude(20.0), 0.0),
            gps(2_000, metersToLatitude(40.0), 0.0),
        )

        assertNull(tracker.observe(batch(samples = samples, gps = fixes)))
    }

    @Test
    fun isolatedControllerSpeedSpikeDoesNotStartMovement() {
        val tracker = AutomaticRideMovement(listOf(controller))

        assertNull(tracker.observe(batch(samples = listOf(speed(0, 45.0)))))
        assertNull(tracker.observe(batch(samples = listOf(speed(1_000, 0.0)))))
        assertNull(tracker.observe(batch(samples = listOf(speed(2_000, 0.0)))))
    }

    @Test
    fun sustainedControllerSpeedQualifiesRide() {
        val tracker = AutomaticRideMovement(listOf(controller))
        var confirmed: HistoryTick? = null

        for (elapsed in 0L..7_000L step 1_000L) {
            confirmed = tracker.observe(batch(samples = listOf(speed(elapsed, 20.0)))) ?: confirmed
        }

        assertEquals(0L, assertNotNull(confirmed).elapsedMillis)
    }

    @Test
    fun sustainedControllerStillnessClearsPartialCounterProgress() {
        val tracker = AutomaticRideMovement(listOf(controller))

        tracker.observe(batch(samples = listOf(counter(0, 0.0))))
        tracker.observe(batch(samples = listOf(counter(1_000, 0.010))))
        tracker.observe(batch(samples = listOf(counter(2_000, 0.020))))

        for (elapsed in 3_000L..12_000L step 1_000L) {
            tracker.observe(batch(samples = listOf(counter(elapsed, 0.020))))
        }
        tracker.observe(batch(samples = listOf(counter(13_000, 0.030))))
        tracker.observe(batch(samples = listOf(counter(14_000, 0.040))))
        val confirmed = tracker.observe(batch(samples = listOf(counter(15_000, 0.045))))

        assertNull(confirmed)
    }

    @Test
    fun bleGapClearsPartialControllerEvidence() {
        val tracker = AutomaticRideMovement(listOf(controller))

        tracker.observe(batch(samples = listOf(counter(0, 0.000))))
        tracker.observe(batch(samples = listOf(counter(1_000, 0.010))))
        tracker.observe(batch(samples = listOf(counter(2_000, 0.020))))

        val gap = HistoryMarker(tick(2_500), HistoryMarkerKind.BLE_GAP, controller.id)
        assertNull(tracker.observe(batch(markers = listOf(gap), samples = listOf(counter(3_000, 0.020)))))
        tracker.observe(batch(samples = listOf(counter(4_000, 0.030))))
        val confirmed = tracker.observe(batch(samples = listOf(counter(5_000, 0.040))))

        assertNull(confirmed)
    }

    @Test
    fun gpsOnlyRideNeedsSeveralAccurateConsistentGpsFixes() {
        val tracker = AutomaticRideMovement(listOf(battery))
        val fixes = (0..9).map { index -> gps(index * 1_000L, 0.0, metersToLatitude(index * 10.0)) }

        val confirmed = tracker.observe(batch(gps = fixes))

        assertEquals(0L, assertNotNull(confirmed).elapsedMillis)
    }

    @Test
    fun loneGpsJumpDoesNotQualifyGpsOnlyRide() {
        val tracker = AutomaticRideMovement(listOf(battery))
        val fixes = listOf(
            gps(0, 0.0, 0.0),
            gps(1_000, 0.0, metersToLatitude(40.0)),
            gps(2_000, 0.0, metersToLatitude(40.5)),
            gps(3_000, 0.0, metersToLatitude(40.2)),
        )

        assertNull(tracker.observe(batch(gps = fixes)))
    }

    @Test
    fun gpsOnlyModeRejectsNonGpsAndPoorAccuracyFixes() {
        val tracker = AutomaticRideMovement(listOf(battery))
        val fixes = listOf(
            gps(0, 0.0, 0.0, provider = HistoryGpsProvider.NETWORK),
            gps(1_000, 0.0, metersToLatitude(20.0), provider = HistoryGpsProvider.PASSIVE),
            gps(2_000, 0.0, metersToLatitude(40.0), accuracy = 30.0),
            gps(3_000, 0.0, metersToLatitude(60.0), provider = null),
            gps(4_000, 0.0, metersToLatitude(80.0)),
        )

        assertNull(tracker.observe(batch(gps = fixes)))
    }

    @Test
    fun longGapAndUnknownControllerSamplesDoNotBridgeSpeedEvidence() {
        val tracker = AutomaticRideMovement(listOf(controller))

        tracker.observe(batch(samples = listOf(speed(0, 20.0))))
        tracker.observe(batch(samples = listOf(speed(1_000, 20.0))))
        tracker.observe(batch(samples = listOf(
            HistorySample(tick(2_000), HistorySeriesKey(controller.id, "speed_kmh"), null,
                ru.sodovaya.volty.domain.history.HistoryUnknownReason.UNAVAILABLE),
        )))
        tracker.observe(batch(samples = listOf(speed(10_000, 20.0))))
        val confirmed = tracker.observe(batch(samples = listOf(speed(11_000, 20.0))))

        assertNull(confirmed)
    }

    private fun batch(
        samples: List<HistorySample> = emptyList(),
        gps: List<HistoryGpsFix> = emptyList(),
        markers: List<HistoryMarker> = emptyList(),
    ) = HistoryBatch("ride", samples, gps, markers)

    private fun counter(elapsed: Long, km: Double) =
        HistorySample(tick(elapsed), HistorySeriesKey(controller.id, "trip_distance_km"), km)

    private fun speed(elapsed: Long, kmh: Double) =
        HistorySample(tick(elapsed), HistorySeriesKey(controller.id, "speed_kmh"), kmh)

    private fun gps(
        elapsed: Long,
        lat: Double,
        lon: Double,
        accuracy: Double = 3.0,
        provider: HistoryGpsProvider? = HistoryGpsProvider.GPS,
    ) = HistoryGpsFix(tick(elapsed), lat, lon, accuracy, heading = null, provider = provider)

    private fun tick(elapsed: Long) = HistoryTick(1_000_000L + elapsed, elapsed, 0)

    private fun metersToLatitude(meters: Double) = meters / 111_195.0

    private companion object {
        val controller = HistorySource("controller", HistorySourceKind.CONTROLLER, "Wheel")
        val battery = HistorySource("battery", HistorySourceKind.BATTERY, "Pack")
    }
}
