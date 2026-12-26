package ru.sodovaya.volty.presentation.vehicle

import ru.sodovaya.volty.data.prefs.StoredBattery
import ru.sodovaya.volty.domain.history.HistoryUnit

internal fun ru.sodovaya.volty.domain.history.HistoryRide.includesEvent(
    event: ru.sodovaya.volty.data.prefs.StoredAlert,
): Boolean {
    val end = ended?.epochMillis ?: return false
    return vehicleId == event.vehicleId && event.atMillis in started.epochMillis..end
}

/** A short connection is allowed to update readings without creating a ride. */
internal fun StoredBattery.asSnapshot(): VehicleBatterySnapshot {
    val readings = buildList {
        soc?.let { add(VehicleReading("soc_percent", it.toDouble(), HistoryUnit.PERCENT)) }
        voltage?.let { add(VehicleReading("voltage_v", it.toDouble(), HistoryUnit.VOLT)) }
        temperature?.let { add(VehicleReading("battery_temperature_c", it.toDouble(), HistoryUnit.CELSIUS)) }
        addAll(recordedCellReadings(cells.map(Float::toDouble)))
    }
    val source = if (kind == ru.sodovaya.volty.domain.model.BmsType.BEGODE)
        "connection:begode:$address" else "connection:$index"
    return VehicleBatterySnapshot(label, readings, atMillis, cells.map(Float::toDouble), source)
}

internal fun newestBattery(
    recorded: List<VehicleBatterySnapshot>, connected: List<VehicleBatterySnapshot>,
): List<VehicleBatterySnapshot> {
    val observed = connected.maxOfOrNull { it.atEpochMillis } ?: return recorded
    val previous = recorded.maxOfOrNull { it.atEpochMillis }
    return if (previous == null || observed >= previous) connected else recorded
}
