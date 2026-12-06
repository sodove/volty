package ru.sodovaya.volty.domain.history

enum class HistoryUnit { PERCENT, VOLT, AMP, WATT, CELSIUS, MILLIVOLT, KMH, ERPM, DEGREE, KM, WH, AH }
enum class HistoryMetricGroup { MOVEMENT, CONTROLLER, BATTERY, CELL }
data class HistoryMetricDescriptor(
    val id: String, val unit: HistoryUnit, val group: HistoryMetricGroup,
    val sourceKinds: Set<HistorySourceKind>, val displayMultiplier: Double = 1.0,
    val consumptionMultiplier: Double? = null, val indexedByCell: Boolean = false,
)
object HistoryMetricRegistry {
    private val batterySources = setOf(HistorySourceKind.BATTERY, HistorySourceKind.VEHICLE_BATTERY)
    private val motionSources = setOf(HistorySourceKind.CONTROLLER, HistorySourceKind.VEHICLE_MOTION)
    private val motionCurrentSources = motionSources + HistorySourceKind.REPORTED_CAN
    private val individualBattery = setOf(HistorySourceKind.BATTERY)
    private val virtualBattery = batterySources + HistorySourceKind.DERIVED_BATTERY
    private val assemblyTemperature = batterySources + HistorySourceKind.BATTERY_ASSEMBLY
    private val batteryVoltage = virtualBattery + HistorySourceKind.BATTERY_ASSEMBLY

    // Keys and canonical units are storage contracts, independent of translated UI labels.
    val descriptors: List<HistoryMetricDescriptor> = listOf(
        HistoryMetricDescriptor("soc_percent", HistoryUnit.PERCENT, HistoryMetricGroup.BATTERY, virtualBattery),
        HistoryMetricDescriptor("power_w", HistoryUnit.WATT, HistoryMetricGroup.BATTERY, virtualBattery,
            displayMultiplier = -1.0, consumptionMultiplier = -1.0),
        HistoryMetricDescriptor("current_a", HistoryUnit.AMP, HistoryMetricGroup.BATTERY, virtualBattery, displayMultiplier = -1.0),
        HistoryMetricDescriptor("voltage_v", HistoryUnit.VOLT, HistoryMetricGroup.BATTERY, batteryVoltage),
        HistoryMetricDescriptor("battery_temperature_c", HistoryUnit.CELSIUS, HistoryMetricGroup.BATTERY, assemblyTemperature),
        HistoryMetricDescriptor("cell_min_v", HistoryUnit.VOLT, HistoryMetricGroup.CELL, batterySources),
        HistoryMetricDescriptor("cell_max_v", HistoryUnit.VOLT, HistoryMetricGroup.CELL, batterySources),
        HistoryMetricDescriptor("cell_delta_mv", HistoryUnit.MILLIVOLT, HistoryMetricGroup.CELL, batterySources),
        HistoryMetricDescriptor("cell_v", HistoryUnit.VOLT, HistoryMetricGroup.CELL, individualBattery, indexedByCell = true),
        HistoryMetricDescriptor("speed_kmh", HistoryUnit.KMH, HistoryMetricGroup.MOVEMENT, motionSources),
        HistoryMetricDescriptor("pitch_deg", HistoryUnit.DEGREE, HistoryMetricGroup.CONTROLLER, setOf(HistorySourceKind.CONTROLLER)),
        HistoryMetricDescriptor("roll_deg", HistoryUnit.DEGREE, HistoryMetricGroup.CONTROLLER, setOf(HistorySourceKind.CONTROLLER)),
        HistoryMetricDescriptor("duty_percent", HistoryUnit.PERCENT, HistoryMetricGroup.CONTROLLER, motionSources),
        HistoryMetricDescriptor("duty_estimated_percent", HistoryUnit.PERCENT, HistoryMetricGroup.CONTROLLER, motionSources),
        HistoryMetricDescriptor("motor_current_a", HistoryUnit.AMP, HistoryMetricGroup.CONTROLLER, motionCurrentSources),
        HistoryMetricDescriptor("battery_current_a", HistoryUnit.AMP, HistoryMetricGroup.CONTROLLER, motionCurrentSources),
        HistoryMetricDescriptor("input_voltage_v", HistoryUnit.VOLT, HistoryMetricGroup.CONTROLLER, motionSources),
        HistoryMetricDescriptor("controller_power_w", HistoryUnit.WATT, HistoryMetricGroup.CONTROLLER, motionSources,
            consumptionMultiplier = 1.0),
        HistoryMetricDescriptor("erpm", HistoryUnit.ERPM, HistoryMetricGroup.CONTROLLER, motionSources),
        HistoryMetricDescriptor("esc_temperature_c", HistoryUnit.CELSIUS, HistoryMetricGroup.CONTROLLER, motionSources),
        HistoryMetricDescriptor("motor_temperature_c", HistoryUnit.CELSIUS, HistoryMetricGroup.CONTROLLER, motionSources),
        HistoryMetricDescriptor("odometer_km", HistoryUnit.KM, HistoryMetricGroup.MOVEMENT, motionSources),
        HistoryMetricDescriptor("trip_distance_km", HistoryUnit.KM, HistoryMetricGroup.MOVEMENT, motionSources),
        // The phone's GPS speed, recorded only for a ride with no motion source (HistoryGpsSpeed.kt). Its own id and
        // its own source kind, so it can never be read as, or merged into, a controller's `speed_kmh`.
        HistoryMetricDescriptor(HISTORY_GPS_SPEED_METRIC, HistoryUnit.KMH, HistoryMetricGroup.MOVEMENT, setOf(HistorySourceKind.GPS)),
    )
    private val byId = descriptors.associateBy { it.id }
    fun descriptor(id: String): HistoryMetricDescriptor? = byId[id]
    fun forSource(kind: HistorySourceKind): List<HistoryMetricDescriptor> = descriptors.filter { kind in it.sourceKinds }
}
