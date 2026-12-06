package ru.sodovaya.volty.data.bms

import ru.sodovaya.volty.domain.model.BmsData
import ru.sodovaya.volty.domain.model.ControllerData
import ru.sodovaya.volty.domain.model.ControllerInputSample
import ru.sodovaya.volty.domain.model.DeviceFact
import ru.sodovaya.volty.domain.model.DeviceFactKey
import ru.sodovaya.volty.domain.model.SpeedSource
import ru.sodovaya.volty.domain.model.TelemetryMetric
import ru.sodovaya.volty.domain.model.TelemetryOrigin
import ru.sodovaya.volty.domain.model.TelemetryReading
import ru.sodovaya.volty.domain.model.TelemetryRole
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** Read-only SV Wheel telemetry. The controller streams frames without a handshake. */
@OptIn(ExperimentalTime::class)
internal class SvWheelProtocol(
    private val cellCount: Int?,
    private val deriveBattery: Boolean,
) : BmsProtocol(), MotionSource, ProtocolFacts {
    override val uuids = BmsUuids(
        serviceUuid = "0000ffe0-0000-1000-8000-00805f9b34fb",
        notifyCharUuid = "0000ffe1-0000-1000-8000-00805f9b34fb",
        writeCharUuid = "0000ffe1-0000-1000-8000-00805f9b34fb",
    )

    private val frames = SvWheelFrames()
    private val tripCounter = TripCounter(0x04)
    private var odometerKm: Double? = null
    private var facts: List<DeviceFact> = emptyList()
    private var motion: ControllerData? = null
    private var battery: BmsData? = null

    override val controllerCount: Int = 1
    override val packCount: Int = if (deriveBattery) 1 else 0
    override val pollIntervalMs: Long = 0L

    override fun handshakeCommands(): List<ByteArray> = emptyList()
    override fun pollCommands(): List<ByteArray> = emptyList()

    override fun latestMotion(controllerIndex: Int): ControllerData? = motion.takeIf { controllerIndex == 0 }
    override fun latestData(packIndex: Int): BmsData? = battery.takeIf { packIndex == 0 }
    override fun deviceFacts(): List<DeviceFact> = facts

    override fun onNotification(data: ByteArray) {
        frames.add(data) { frame ->
            when (frame) {
                is SvWheelFrame.Live -> acceptLive(frame)
                is SvWheelFrame.Attitude -> acceptAttitude(frame)
                is SvWheelFrame.Odometer -> acceptOdometer(frame)
            }
        }
    }

    private fun acceptLive(frame: SvWheelFrame.Live) {
        val voltage = cellCount?.takeIf { it > 0 && frame.referenceVoltageV > 0f }
            ?.let { frame.referenceVoltageV * it / REFERENCE_SERIES_CELLS }
        val power = voltage?.times(frame.batteryCurrentA)
        val now = Clock.System.now()
        val data = ControllerData(
            speedKmh = frame.speedKmh,
            speedSource = SpeedSource.REPORTED,
            dutyPercent = frame.dutyPercent,
            motorCurrentA = frame.phaseCurrentA,
            batteryCurrentA = frame.batteryCurrentA,
            inputVoltageV = voltage ?: 0f,
            hasInputVoltage = voltage != null,
            powerW = power ?: 0f,
            hasPower = power != null,
            escTempC = frame.temperatureC,
            odometerKm = odometerKm?.toFloat() ?: 0f,
            tripKm = (tripCounter.tripMeters / 1000.0).toFloat(),
            hasDistance = odometerKm != null,
            hasEnergyCounters = false,
            isConnected = true,
            timestamp = now,
            inputSample = ControllerInputSample(now.toEpochMilliseconds(), power),
        )
        motion = publishControllerUpdate(data, LIVE_METRICS)
        // Without a series count the rail voltage is unknown. A virtual BmsData
        // has no voltage-known flag, so publish it only when voltage is earned.
        if (deriveBattery && voltage != null) {
            battery = publishBatteryUpdate(derivedBatteryFrom(data), BATTERY_METRICS, role = TelemetryRole.DERIVED)
        }
    }

    private fun acceptAttitude(frame: SvWheelFrame.Attitude) {
        facts = listOf(
            DeviceFact(DeviceFactKey.PITCH_DEGREES, factNumber(frame.pitchDegrees, 1), "°"),
            DeviceFact(DeviceFactKey.ROLL_DEGREES, factNumber(frame.rollDegrees, 1), "°"),
        )
        observeTelemetry(TelemetryOrigin.CONTROLLER, 0) {
            listOf(
                TelemetryReading.measured(TelemetryMetric.PITCH, frame.pitchDegrees.toDouble()),
                TelemetryReading.measured(TelemetryMetric.ROLL, frame.rollDegrees.toDouble()),
            )
        }
    }

    private fun acceptOdometer(frame: SvWheelFrame.Odometer) {
        val lifetimeKm = frame.meters / 1000.0
        odometerKm = lifetimeKm
        val tripKm = tripCounter.offer(frame.meters.toDouble(), frame.raw) / 1000.0
        observeTelemetry(TelemetryOrigin.CONTROLLER, 0) {
            listOf(
                TelemetryReading.measured(TelemetryMetric.ODOMETER, lifetimeKm),
                TelemetryReading.measured(TelemetryMetric.TRIP, tripKm),
            )
        }
    }

    override fun reset() {
        frames.reset()
        tripCounter.reset()
        resetLedger()
        odometerKm = null
        facts = emptyList()
        motion = null
        battery = null
    }

    private companion object {
        const val REFERENCE_SERIES_CELLS = 16f
        val LIVE_METRICS = setOf(
            TelemetryMetric.SPEED, TelemetryMetric.DUTY, TelemetryMetric.MOTOR_CURRENT,
            TelemetryMetric.CONTROLLER_BATTERY_CURRENT, TelemetryMetric.INPUT_VOLTAGE,
            TelemetryMetric.CONTROLLER_POWER, TelemetryMetric.ESC_TEMPERATURE,
        )
        val BATTERY_METRICS = setOf(TelemetryMetric.VOLTAGE, TelemetryMetric.CURRENT, TelemetryMetric.POWER)
    }
}
