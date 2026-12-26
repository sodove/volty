package ru.sodovaya.volty.presentation.dashboard

import ru.sodovaya.volty.domain.model.BmsData
import ru.sodovaya.volty.domain.model.ControllerData
import ru.sodovaya.volty.domain.stats.BmsReadings
import ru.sodovaya.volty.util.formatFixed
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun dashboardSocFraction(data: BmsData): Float? =
    data.soc.takeIf { data.isConnected && data.socKnown && it.isFinite() && it in 0f..100f }
        ?.let { (it / 100f).coerceIn(0f, 1f) }

internal fun dashboardSocValue(data: BmsData): String =
    if (dashboardSocFraction(data) == null) "—"
    else formatFixed(data.soc, if (data.soc % 1f == 0f) 0 else 1)

/** Both readings and the range graph use the ride dashboard's discharge-positive convention. */
internal data class DashboardPowerReading(val dischargePositiveW: Float, val fromController: Boolean) {
    val reading get() = batteryReading(dischargePositiveW, 0)
}

internal fun dashboardPower(data: BmsData, motion: ControllerData): DashboardPowerReading? {
    if (data.isConnected) {
        BmsReadings.power(data)?.takeIf { it.isFinite() }?.let {
            return DashboardPowerReading(if (it == 0f) 0f else -it, fromController = false)
        }
    }
    if (motion.isConnected && motion.hasPower && motion.powerW.isFinite()) {
        return DashboardPowerReading(motion.powerW, fromController = true)
    }
    return null
}

internal enum class BatteryDirection { CHARGE, DISCHARGE, IDLE }

internal data class BatteryReading(val magnitude: String, val direction: BatteryDirection)

private fun batteryReading(dischargePositive: Float, decimals: Int): BatteryReading {
    val magnitude = formatFixed(abs(dischargePositive), decimals)
    val direction = when {
        // Match rounding at the displayed precision. A zero has no direction.
        magnitude.none { it in '1'..'9' } -> BatteryDirection.IDLE
        dischargePositive < 0f -> BatteryDirection.CHARGE
        else -> BatteryDirection.DISCHARGE
    }
    return BatteryReading(magnitude, direction)
}

internal fun dashboardCurrent(data: BmsData): BatteryReading? =
    BmsReadings.current(data)?.takeIf { data.isConnected && it.isFinite() }
        ?.let { batteryReading(-it, 1) }

/** A single direction has a magnitude range. A mixed window has one peak per direction. */
internal data class PowerRange(val start: Float, val end: Float, val now: Float, val mixed: Boolean)

internal fun dashboardRange(low: Float?, high: Float?, now: Float): PowerRange? {
    if (low == null || high == null || !low.isFinite() || !high.isFinite() || low > high) return null
    if (high <= 0f) return PowerRange(-high, -low, -now, mixed = false)
    return PowerRange(low, high, now, mixed = low < 0f)
}

/** A sparse report can omit earlier cell positions. Never label those list indices as physical numbers. */
internal fun canNumberCells(data: BmsData, seriesCount: Int?, branches: Boolean): Boolean {
    val cells = data.cellVoltages
    if (branches || cells.isEmpty() || cells.any { !it.isFinite() || it <= 0f }) return false
    val expected = seriesCount?.takeIf { it > 0 } ?: run {
        if (!data.voltage.isFinite() || data.voltage <= 0f) return false
        (data.voltage / cells.average()).roundToInt()
    }
    return cells.size == expected
}

internal data class CellSummary(
    val low: Float, val high: Float, val mean: Float,
    val lowNumber: Int?, val highNumber: Int?,
)

internal fun cellSummary(cells: List<Float>, numbered: Boolean): CellSummary? {
    if (cells.isEmpty() || cells.any { !it.isFinite() || it <= 0f }) return null
    // An index into the concatenated branches is never a physical cell number.
    fun number(value: Float): Int? {
        if (!numbered) return null
        val index = cells.indexOf(value)
        return (index + 1).takeIf { index == cells.lastIndexOf(value) }
    }
    val low = cells.min()
    val high = cells.max()
    return CellSummary(low, high, cells.average().toFloat(), number(low), number(high))
}

internal fun dashboardRemainingAh(data: BmsData): Float? =
    data.charge.takeIf {
        dashboardSocFraction(data) != null && data.capacity.isFinite() && data.capacity > 0f &&
            it.isFinite() && it in 0f..data.capacity
    }

internal enum class BatteryEtaReason { BATTERY, PARTIAL, SOC, CAPACITY, POWER, VOLTAGE, TARGET }

internal sealed interface BatteryEta {
    data class Available(val minutes: Int, val averagePowerW: Int) : BatteryEta
    data class Unavailable(val reason: BatteryEtaReason) : BatteryEta
}

/** Uses the same Ah / estimated-current calculation as timeRemainingDescription. */
internal fun dashboardEta(data: BmsData, charging: Boolean, avgPowerW: Float?, nominalV: Float, isPartial: Boolean = false): BatteryEta {
    fun unavailable(reason: BatteryEtaReason) = BatteryEta.Unavailable(reason)
    if (!data.isConnected) return unavailable(BatteryEtaReason.BATTERY)
    if (isPartial) return unavailable(BatteryEtaReason.PARTIAL)
    if (dashboardSocFraction(data) == null) return unavailable(BatteryEtaReason.SOC)
    if (dashboardRemainingAh(data) == null) return unavailable(BatteryEtaReason.CAPACITY)
    // BMS averages are charge-positive. A conflicting window cannot support this estimate.
    if (avgPowerW == null || !avgPowerW.isFinite() ||
        (if (charging) avgPowerW < 1f else avgPowerW > -1f)
    ) {
        return unavailable(BatteryEtaReason.POWER)
    }
    if (!nominalV.isFinite() || nominalV <= 0f) return unavailable(BatteryEtaReason.VOLTAGE)
    val targetAh = if (charging) data.capacity - data.charge else data.charge
    if (targetAh <= 0f) return unavailable(BatteryEtaReason.TARGET)
    val minutes = (targetAh / (abs(avgPowerW) / nominalV) * 60f).toInt()
    return BatteryEta.Available(minutes, abs(avgPowerW).toInt())
}
