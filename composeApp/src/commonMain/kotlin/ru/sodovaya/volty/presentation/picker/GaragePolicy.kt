package ru.sodovaya.volty.presentation.picker

import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import ru.sodovaya.volty.domain.model.Vehicle
import ru.sodovaya.volty.presentation.history.HistoryTotal
import ru.sodovaya.volty.presentation.history.HistoryTotalKind
import ru.sodovaya.volty.presentation.vehicle.VehicleGlance
import ru.sodovaya.volty.presentation.vehicle.VehicleBatterySnapshot
import ru.sodovaya.volty.presentation.vehicle.newestBattery
import ru.sodovaya.volty.presentation.vehicle.VehicleReading

data class GarageLayout(val hero: Vehicle?, val others: List<Vehicle>)

/**
 * The hero is the vehicle the rider most likely means: a pinned one, else the last connected; being
 * in range only breaks ties. Retraction: in-range used to outrank recency, so a scooter's BMS parked
 * next to the rider took the top over the wheel they had just ridden.
 */
@OptIn(ExperimentalTime::class)
fun garageLayout(saved: List<Vehicle>, inRangeIds: Set<String>): GarageLayout {
    val ordered = saved.sortedWith(
        compareByDescending<Vehicle> { it.isPinned }
            .thenByDescending { it.lastConnectedAt?.toEpochMilliseconds() ?: Long.MIN_VALUE }
            .thenByDescending { it.id in inRangeIds }
    )
    return GarageLayout(ordered.firstOrNull(), ordered.drop(1))
}

sealed interface GarageWhen {
    data class Today(val hour: Int, val minute: Int) : GarageWhen
    data class Yesterday(val hour: Int, val minute: Int) : GarageWhen
    data class DaysAgo(val days: Int) : GarageWhen
    data class Date(val day: Int, val month: Int) : GarageWhen
}

/** Calendar days in the rider's zone, not 24-hour spans: 23:50 yesterday is "yesterday" at 00:10. */
fun garageWhen(epochMillis: Long, nowMillis: Long, zone: TimeZone = TimeZone.currentSystemDefault()): GarageWhen {
    val at = Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(zone)
    val now = Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone)
    val days = (now.date.toEpochDays() - at.date.toEpochDays()).toInt()
    return when {
        days <= 0 -> GarageWhen.Today(at.hour, at.minute)
        days == 1 -> GarageWhen.Yesterday(at.hour, at.minute)
        days < 7 -> GarageWhen.DaysAgo(days)
        else -> GarageWhen.Date(at.day, at.month.ordinal + 1)
    }
}

/** A short display heading for compound BLE names. Never rename the stored vehicle. */
internal data class GarageHeading(val title: String, val fullName: String? = null)

internal fun garageHeading(name: String): GarageHeading {
    val prefix = name.substringBefore('_').trim()
    return if (prefix.length >= 2 && name.substringAfter('_', "").isNotBlank()) GarageHeading(prefix, name)
    else GarageHeading(name)
}

internal sealed interface GarageMetric {
    data class Battery(val reading: VehicleReading) : GarageMetric
    data class Ride(val total: HistoryTotal) : GarageMetric
}

internal data class GarageSummary(val atMillis: Long, val metrics: List<GarageMetric>) {
    val hasBatteryData get() = metrics.firstOrNull() is GarageMetric.Battery
}

private val garageBatteryPriority = listOf("soc_percent", "battery_temperature_c", "voltage_v", "cell_delta_mv")

/** Never mix the time of a battery sample with totals from the ride. */
internal fun garageBattery(glance: VehicleGlance?, connected: List<VehicleBatterySnapshot>): VehicleBatterySnapshot? =
    newestBattery(listOfNotNull(glance?.battery), connected).maxByOrNull { it.atEpochMillis }

internal fun VehicleBatterySnapshot.garageReadings(): GarageSummary? {
    val readings = garageBatteryPriority.mapNotNull { id ->
        this.readings.firstOrNull { it.metricId == id && it.value.isFinite() }
    }
    return readings.takeIf { it.isNotEmpty() }?.let { GarageSummary(atEpochMillis, it.take(2).map(GarageMetric::Battery)) }
}

internal fun VehicleGlance.garageSummary(): GarageSummary {
    battery?.garageReadings()?.let { return it }
    val totals = listOfNotNull(total(HistoryTotalKind.DISTANCE_KM), total(HistoryTotalKind.WH_PER_KM))
    return GarageSummary(ride.started.epochMillis, totals.filter { it.value.isFinite() }.map { GarageMetric.Ride(it) })
}
