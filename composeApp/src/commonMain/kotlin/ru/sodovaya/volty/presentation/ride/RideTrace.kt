package ru.sodovaya.volty.presentation.ride

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import ru.sodovaya.volty.domain.model.BmsData
import ru.sodovaya.volty.domain.model.ControllerData
import ru.sodovaya.volty.domain.repository.BmsRepository
import ru.sodovaya.volty.util.UnitFormatter
import ru.sodovaya.volty.util.UnitSystem
import kotlin.time.Instant

private fun List<Float>.appendReading(value: Float?): List<Float> =
    if (value == null || !value.isFinite()) this else (this + value).takeLast(40)

private fun Float?.peak(value: Float?): Float? = when {
    value == null || !value.isFinite() -> this
    this == null || value > this -> value
    else -> this
}

data class RideTrace(
    val vehicleId: String? = null,
    val speed: List<Float> = emptyList(),
    val duty: List<Float> = emptyList(),
    val motorTemps: List<Float> = emptyList(),
    val controllerTemps: List<Float> = emptyList(),
    val motorCurrents: List<Float> = emptyList(),
    val batteryCurrents: List<Float> = emptyList(),
    val maxSpeed: Float? = null,
    val maxDuty: Float? = null,
    val dutyEstimated: Boolean = false,
    val dutyCeiling: Boolean = false,
    private val lastMotion: Instant? = null,
    private val lastBattery: Instant? = null,
    private val lastCurrent: Long? = null,
) {
    fun speedLabel(units: UnitSystem): String = maxSpeed?.let {
        "max ${UnitFormatter.speed(it, units)} ${UnitFormatter.speedUnit(units)}"
    } ?: "—"

    fun dutyLabel(): String = maxDuty?.let {
        LightDashboardMapper.dutyPeakLabel(it, dutyEstimated, dutyCeiling)
    } ?: "—"

    internal fun gps(value: Float) = copy(speed = speed.appendReading(value), maxSpeed = maxSpeed.peak(value))

    internal fun next(motion: ControllerData, battery: BmsData): RideTrace {
        val freshMotion = motion.isConnected && motion.timestamp != lastMotion
        val freshBattery = battery.isConnected && battery.timestamp != lastBattery
        if (!freshMotion && !freshBattery) return this
        val values = LightDashboardMapper.values(motion, battery)
        val speedSample = values.speedKmh.takeIf { freshMotion }
        val dutySample = values.dutyPercent?.takeIf { freshMotion && motion.dutyFresh && it.isFinite() }
        val current = ru.sodovaya.volty.domain.stats.batteryInputCurrent(motion, battery)
        val newPeak = dutySample != null && (maxDuty == null || dutySample > maxDuty)
        return copy(
            lastMotion = if (freshMotion) motion.timestamp else lastMotion,
            lastBattery = if (freshBattery) battery.timestamp else lastBattery,
            speed = speed.appendReading(speedSample), maxSpeed = maxSpeed.peak(speedSample),
            duty = duty.appendReading(dutySample), maxDuty = maxDuty.peak(dutySample),
            dutyEstimated = if (newPeak) values.dutyEstimated else dutyEstimated,
            dutyCeiling = if (newPeak) values.dutyAtCeiling else dutyCeiling,
            motorTemps = motorTemps.appendReading(values.motorTemperatureC.takeIf { freshMotion }),
            controllerTemps = controllerTemps.appendReading(values.controllerTemperatureC.takeIf { freshMotion }),
            motorCurrents = motorCurrents.appendReading(values.motorCurrentA.takeIf { freshMotion }),
            lastCurrent = current?.sampleEpochMillis ?: lastCurrent,
            batteryCurrents = batteryCurrents.appendReading(current?.takeIf { it.sampleEpochMillis != lastCurrent }?.dischargePositiveAmps),
        )
    }
}

/** App lifetime. Tab changes and activity recreation leave a connection and its peaks intact. */
class RideTraceStore {
    private val trace = MutableStateFlow(RideTrace())
    val state = trace.asStateFlow()

    fun start(scope: CoroutineScope, repo: BmsRepository) {
        scope.launch {
            repo.activeVehicle.map { it?.id }.distinctUntilChanged().collectLatest { id ->
                trace.value = RideTrace(vehicleId = id)
                if (id != null) repo.activeVehicleData.collect { data ->
                    trace.update { it.next(data.motion, data.aggregate) }
                }
            }
        }
    }

    fun addGps(id: String, speed: Float) {
        if (speed.isFinite() && speed >= 0f) trace.update { if (it.vehicleId == id) it.gps(speed) else it }
    }
}
