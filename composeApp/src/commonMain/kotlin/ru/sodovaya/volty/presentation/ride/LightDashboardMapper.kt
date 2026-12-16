package ru.sodovaya.volty.presentation.ride

import ru.sodovaya.volty.domain.model.BmsData
import ru.sodovaya.volty.domain.model.ControllerData
import ru.sodovaya.volty.domain.model.DutySource
import ru.sodovaya.volty.domain.stats.BmsReadings
import ru.sodovaya.volty.domain.stats.MotionReadings
import ru.sodovaya.volty.util.UnitFormatter
import ru.sodovaya.volty.util.UnitSystem
import ru.sodovaya.volty.util.formatFixed
import ru.sodovaya.volty.util.formatSigned
import kotlin.math.roundToInt

enum class LightLayoutMode { COMPACT, MEDIUM, WIDE }

fun lightLayoutMode(widthDp: Float, heightDp: Float): LightLayoutMode = when {
    widthDp >= 600f || widthDp > heightDp * 1.25f -> LightLayoutMode.WIDE
    widthDp < 360f || heightDp < 640f -> LightLayoutMode.COMPACT
    else -> LightLayoutMode.MEDIUM
}

data class LightReadout(val value: String, val unit: String = "")

data class LightTelemetryReadouts(
    val speed: LightReadout,
    val duty: LightReadout,
    val motorCurrent: LightReadout,
    val batteryCurrent: LightReadout,
    val controllerTemperature: LightReadout,
    val motorTemperature: LightReadout,
    val batterySoc: LightReadout,
    val batteryVoltage: LightReadout,
)

/** What the Light battery line draws: sizes and the earned range text, decided here. */
data class LightBatteryLineSpec(
    val voltageSp: Float,
    val socSp: Float,
    val rangeSp: Float,
    /** " · ~42 км", or null when no range is earned (nothing is drawn). */
    val rangeText: String?,
)

/** Pure controller/BMS/GPS-to-HUD mapping; unknown values stay unknown. */
object LightDashboardMapper {
    fun map(
        motion: ControllerData,
        battery: BmsData,
        units: UnitSystem,
        gpsSpeedKmh: Float? = null,
    ): LightTelemetryReadouts = map(values(motion, battery, gpsSpeedKmh), units)

    internal fun values(
        motion: ControllerData,
        battery: BmsData,
        gpsSpeedKmh: Float? = null,
    ): LightTelemetryValues {
        val connected = motion.isConnected
        return LightTelemetryValues(
            speedKmh = speedKmh(motion, gpsSpeedKmh),
            dutyPercent = MotionReadings.dutyPercent(motion)?.takeIf { connected },
            dutyEstimated = connected && motion.hasDuty && motion.dutySource == DutySource.ESTIMATED,
            dutyAtCeiling = connected && motion.hasDuty && motion.dutySource == DutySource.ESTIMATED && motion.dutyAtCeiling,
            motorCurrentA = motion.motorCurrentA.takeIf { connected && (it != 0f || motion.hasPower) },
            batteryCurrentA = batteryCurrentA(motion, battery),
            controllerTemperatureC = MotionReadings.escTempC(motion)?.takeIf { connected },
            motorTemperatureC = MotionReadings.motorTempC(motion)?.takeIf { connected },
            batterySocPercent = if (battery.isConnected && battery.socKnown) battery.soc else null,
            batteryVoltageV = if (battery.isConnected && battery.voltage > 0f) battery.voltage else null,
        )
    }

    internal fun map(values: LightTelemetryValues, units: UnitSystem): LightTelemetryReadouts =
        LightTelemetryReadouts(
            speed = values.speedKmh?.let { LightReadout(UnitFormatter.speed(it, units), UnitFormatter.speedUnit(units)) }
                ?: LightReadout(UNKNOWN_READOUT),
            duty = values.dutyPercent?.let { LightReadout(MotionReadings.dutyText(it, values.dutyEstimated, values.dutyAtCeiling), "%") }
                ?: LightReadout(UNKNOWN_READOUT),
            motorCurrent = values.motorCurrentA?.let { LightReadout(formatFixed(it, 0), "A") }
                ?: LightReadout(UNKNOWN_READOUT),
            batteryCurrent = values.batteryCurrentA?.let { LightReadout(formatSigned(it, 1), "A") }
                ?: LightReadout(UNKNOWN_READOUT),
            controllerTemperature = values.controllerTemperatureC?.let { LightReadout(formatFixed(it, 0), "°C") }
                ?: LightReadout(UNKNOWN_READOUT),
            motorTemperature = values.motorTemperatureC?.let { LightReadout(formatFixed(it, 0), "°C") }
                ?: LightReadout(UNKNOWN_READOUT),
            batterySoc = values.batterySocPercent?.let { LightReadout(it.roundToInt().toString(), "%") }
                ?: LightReadout(UNKNOWN_READOUT),
            batteryVoltage = values.batteryVoltageV?.let { LightReadout(formatFixed(it, 1), "V") }
                ?: LightReadout(UNKNOWN_READOUT),
        )

    /**
     * Battery numbers were enlarged 10/11 -> 12/13 sp at the rider's request. The range is shown only
     * beside a charge that is itself shown ([battery] connected with a known SoC): "~42 км" next to
     * "—" would be a figure derived from a charge the screen admits it does not have.
     */
    fun batteryLine(battery: BmsData, rangeLabel: String?): LightBatteryLineSpec = LightBatteryLineSpec(
        voltageSp = 12f,
        socSp = 13f,
        rangeSp = 13f,
        rangeText = rangeLabel?.takeIf { battery.isConnected && battery.socKnown }?.let { "$it · " },
    )

    /** The rule all three renderers share, [RideSpeed.kmh]; kept here for Light's existing callers. */
    fun speedKmh(motion: ControllerData, gpsSpeedKmh: Float?): Float? = RideSpeed.kmh(motion, gpsSpeedKmh)

    fun batteryCurrentA(motion: ControllerData, battery: BmsData): Float? =
        // Retraction (2026-11-05): controller-first both overrode the smart BMS and mixed current sign conventions.
        ru.sodovaya.volty.domain.stats.batteryInputCurrent(motion, battery)?.dischargePositiveAmps

    fun speedFraction(motion: ControllerData, maxSpeedKmh: Float, gpsSpeedKmh: Float? = null): Float =
        RideSpeed.fraction(motion, maxSpeedKmh, gpsSpeedKmh)

    /** The same graph stays on every dashboard. Missing samples cannot establish even a zero peak. */
    fun peakCaption(ridePeak: Float, samples: List<Float>, motion: ControllerData): String {
        val peak = ridePeak.takeIf { it.isFinite() && it > 0f }
            ?: samples.asSequence().filter { it.isFinite() }.maxOrNull() ?: return "—"
        return dutyPeakLabel(peak, dutyIsEstimated(motion), dutyIsAtCeiling(motion))
    }

    /** The graph's peak caption; an estimated peak keeps the "~" so the graph cannot read as a measurement. */
    fun dutyPeakLabel(peakPercent: Float, estimated: Boolean, atCeiling: Boolean = false): String =
        if (estimated && atCeiling) "max ≥100%"
        else "max ${if (estimated) "~" else ""}${peakPercent.roundToInt()}%"

    /** Whether the live duty is the model estimate - connected samples only, like [values]. */
    fun dutyIsEstimated(motion: ControllerData): Boolean =
        motion.isConnected && motion.hasDuty && motion.dutySource == DutySource.ESTIMATED

    /** Whether the live estimate is at its ceiling (same connected + estimated gate). */
    fun dutyIsAtCeiling(motion: ControllerData): Boolean = dutyIsEstimated(motion) && motion.dutyAtCeiling

    fun dutyFraction(motion: ControllerData): Float =
        (MotionReadings.dutyPercent(motion)?.takeIf { motion.isConnected }?.div(100f) ?: 0f)
            .coerceIn(0f, 1f)

    fun batteryFraction(battery: BmsData): Float =
        if (battery.isConnected && battery.socKnown) (battery.soc / 100f).coerceIn(0f, 1f) else 0f
}
