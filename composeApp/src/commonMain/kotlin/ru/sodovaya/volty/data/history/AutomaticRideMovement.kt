package ru.sodovaya.volty.data.history

import kotlin.math.*
import ru.sodovaya.volty.domain.history.*

/** Qualifies a continuous stretch from one motion source, without counting one jump as a ride. */
internal class AutomaticRideMovement(sources: List<HistorySource>) {
    private val controllers = sources.filter { it.kind in historyMotionSourceKinds }
        .associate { it.id to ControllerMovement() }
    val hasController: Boolean get() = controllers.isNotEmpty()
    private val gps = GpsMovement()

    fun observe(batch: HistoryBatch): HistoryTick? {
        batch.markers.forEach { marker ->
            when (marker.kind) {
                HistoryMarkerKind.BLE_GAP -> {
                    if (marker.sourceId == null) {
                        controllers.values.forEach { it.reset() }
                        gps.reset()
                    } else controllers[marker.sourceId]?.reset()
                }
                HistoryMarkerKind.GPS_GAP -> gps.reset()
                else -> Unit
            }
        }
        return if (hasController) batch.samples.firstNotNullOfOrNull { controllers[it.key.sourceId]?.observe(it) }
        else batch.gps.firstNotNullOfOrNull(gps::observe)
    }

    private class ControllerMovement {
        private val speed = WheelMovement(isSpeed = true)
        private val odometer = WheelMovement(isSpeed = false)
        private val trip = WheelMovement(isSpeed = false)

        fun observe(sample: HistorySample): HistoryTick? = when (sample.key.metricId) {
            "speed_kmh" -> speed.observe(sample)
            "odometer_km" -> odometer.observe(sample)
            "trip_distance_km" -> trip.observe(sample)
            else -> null
        }

        fun reset() {
            speed.reset()
            odometer.reset()
            trip.reset()
        }
    }

    private class WheelMovement(private val isSpeed: Boolean) {
        private var previous: HistorySample? = null
        private var start: HistoryTick? = null
        private var lastMoving: HistoryTick? = null
        private var steps = 0
        private var meters = 0.0

        fun observe(sample: HistorySample): HistoryTick? {
            val value = sample.value?.takeIf { if (isSpeed) abs(it) <= MAX_SPEED_KMH else it >= 0.0 }
            if (value == null) {
                reset()
                return null
            }
            val prior = previous
            if (prior != null && sample.tick.clockGeneration == prior.tick.clockGeneration &&
                sample.tick.elapsedMillis <= prior.tick.elapsedMillis) return null
            previous = sample
            val priorValue = prior?.value ?: return null
            val interval = elapsedBetween(prior.tick, sample.tick)
            val timeLimit = if (isSpeed) MAX_FIX_INTERVAL else STILLNESS_MILLIS
            if (interval == null || interval > timeLimit) {
                clearProgress()
                return null
            }
            if (lastMoving?.let { sample.tick.elapsedMillis - it.elapsedMillis > STILLNESS_MILLIS } == true)
                clearProgress()

            val seconds = interval / 1000.0
            val distance = if (isSpeed) {
                if (abs(value) < MIN_SPEED_KMH || abs(priorValue) < MIN_SPEED_KMH) 0.0
                else (abs(priorValue) + abs(value)) / 2 / 3.6 * seconds
            } else (value - priorValue) * 1000
            if (distance < 0 || distance > MAX_SPEED_KMH / 3.6 * seconds + COUNTER_TOLERANCE_METERS) {
                clearProgress()
                return null
            }
            if (distance < MIN_COUNTER_STEP_METERS) return null

            // The first delta belongs between these two samples. Retain its baseline too.
            if (start == null) start = prior.tick
            lastMoving = sample.tick
            steps++
            meters += distance
            return start.takeIf { steps >= 2 && meters + DISTANCE_ROUNDING_METERS >= START_METERS }
        }

        fun reset() {
            previous = null
            clearProgress()
        }

        private fun clearProgress() {
            start = null
            lastMoving = null
            steps = 0
            meters = 0.0
        }
    }

    private class GpsMovement {
        private var anchor: HistoryGpsFix? = null
        private var lastFix: HistoryGpsFix? = null
        private var lastMoving: HistoryGpsFix? = null
        private var firstMovement: HistoryTick? = null
        private var movingSteps = 0
        private var pathMeters = 0.0

        fun observe(fix: HistoryGpsFix): HistoryTick? {
            if (fix.provider != HistoryGpsProvider.GPS || fix.accuracyMeters > MAX_GPS_ACCURACY_METERS)
                return null
            val previous = lastFix
            if (previous != null && fix.tick.clockGeneration == previous.tick.clockGeneration &&
                fix.tick.elapsedMillis <= previous.tick.elapsedMillis) return null
            val interval = previous?.let { elapsedBetween(it.tick, fix.tick) }
            val base = lastMoving
            if (previous == null || base == null || interval == null || interval > MAX_FIX_INTERVAL ||
                fix.tick.elapsedMillis - base.tick.elapsedMillis > STILLNESS_MILLIS) {
                reset(fix)
                return null
            }
            lastFix = fix
            val step = gpsDistance(base, fix)
            if (step < maxOf(3.0, (base.accuracyMeters + fix.accuracyMeters) / 2)) return null
            val seconds = (fix.tick.elapsedMillis - base.tick.elapsedMillis) / 1000.0
            if (step > MAX_SPEED_KMH / 3.6 * seconds + base.accuracyMeters + fix.accuracyMeters) {
                reset(fix)
                return null
            }
            if (firstMovement == null) firstMovement = base.tick
            lastMoving = fix
            movingSteps++
            pathMeters += step
            val initial = checkNotNull(anchor)
            val displacement = gpsDistance(initial, fix)
            val confirmedMeters = displacement - initial.accuracyMeters - fix.accuracyMeters
            return firstMovement.takeIf {
                movingSteps >= 3 && confirmedMeters >= START_METERS && displacement >= pathMeters * 0.65
            }
        }

        fun reset(fix: HistoryGpsFix? = null) {
            anchor = fix
            lastFix = fix
            lastMoving = fix
            firstMovement = null
            movingSteps = 0
            pathMeters = 0.0
        }
    }

    private companion object {
        const val START_METERS = 30.0
        const val DISTANCE_ROUNDING_METERS = 0.001
        const val MIN_COUNTER_STEP_METERS = 0.001
        const val COUNTER_TOLERANCE_METERS = 2.0
        const val MIN_SPEED_KMH = 1.0
        const val MAX_SPEED_KMH = 130.0
        const val MAX_FIX_INTERVAL = 3_000L
        const val STILLNESS_MILLIS = 8_000L
        const val MAX_GPS_ACCURACY_METERS = 15.0

        fun elapsedBetween(from: HistoryTick, to: HistoryTick): Long? =
            (to.elapsedMillis - from.elapsedMillis).takeIf { from.clockGeneration == to.clockGeneration && it > 0 }

        fun gpsDistance(from: HistoryGpsFix, to: HistoryGpsFix): Double {
            val radians = PI / 180
            val latitude = (to.lat - from.lat) * radians
            val longitude = (to.lon - from.lon) * radians
            val a = sin(latitude / 2).pow(2) + cos(from.lat * radians) * cos(to.lat * radians) * sin(longitude / 2).pow(2)
            return 12_742_000 * asin(sqrt(a.coerceIn(0.0, 1.0)))
        }
    }
}
