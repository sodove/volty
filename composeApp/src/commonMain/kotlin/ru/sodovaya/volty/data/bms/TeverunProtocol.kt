package ru.sodovaya.volty.data.bms

import ru.sodovaya.volty.domain.model.BmsData
import ru.sodovaya.volty.domain.model.ControllerData
import ru.sodovaya.volty.domain.model.ControllerInputSample
import ru.sodovaya.volty.domain.model.SpeedSource
import ru.sodovaya.volty.domain.model.SpeedUnknownReason
import ru.sodovaya.volty.domain.model.TelemetryMetric
import ru.sodovaya.volty.domain.model.TelemetryRole
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.TimeSource

/** Teverun ISSC UART telemetry. The only command is the stream request. */
@OptIn(ExperimentalTime::class)
internal class TeverunProtocol(private val deriveBattery: Boolean) : BmsProtocol(), MotionSource {
    override val uuids = BmsUuids(
        serviceUuid = "49535343-fe7d-4ae5-8fa9-9fafd205e455",
        notifyCharUuid = "49535343-1e4d-4bd9-ba61-23c647249616",
        writeCharUuid = "49535343-aca3-481c-91ec-d85e28a60318",
    )
    override val packCount: Int = if (deriveBattery) 1 else 0
    override val controllerCount = 1
    override val pollIntervalMs = 6_500L

    private val frames = TeverunFrames()
    private var capacityOffset: Int? = null
    private var wheelSize: Float? = null
    private var capacityAh = 0f
    private var chargeCycles = 0
    private var cellCount = 0
    private var pendingCells: MutableList<Float>? = null
    private var cellSweepStart: TimeSource.Monotonic.ValueTimeMark? = null
    private var cellVoltages: List<Float> = emptyList()
    private var motion: ControllerData? = null
    private var battery: BmsData? = null
    val hasDeviceIdentity: Boolean get() = capacityOffset != null

    /** The profile name is editable. Only the peripheral's identity can select a layout. */
    fun identify(name: String) {
        capacityOffset = when {
            name.startsWith("T2", ignoreCase = true) -> 10
            name.startsWith("T", ignoreCase = true) -> 8
            else -> null
        }
    }

    override fun handshakeCommands(): List<ByteArray> = emptyList()
    override fun pollCommands(): List<ByteArray> = listOf(teverunStreamRequest())
    override fun latestMotion(controllerIndex: Int): ControllerData? = motion.takeIf { controllerIndex == 0 }
    override fun latestData(packIndex: Int): BmsData? = battery.takeIf { packIndex == 0 }

    override fun onNotification(data: ByteArray) {
        frames.add(data) { frame ->
            when (frame.u8(1)) {
                0x51 -> readCells(frame, 0)
                0x52 -> readBattery(frame)
                0x53 -> readBatteryDetails(frame)
                0x55 -> readCells(frame, 8)
                0x56 -> readCells(frame, 16)
                0x71 -> wheelSize = frame.u8(6).takeIf { it in 1..254 }?.div(10f)
                0x72 -> readMotion(frame)
                0x73 -> readDistance(frame)
            }
        }
    }

    private fun readBattery(frame: ByteArray) {
        val voltage = frame.u16BE(2).takeIf { it in 1 until 0xFFFF }?.div(10f)
        // A zero word is a missing sensor on some units. 10000 means zero amps.
        val current = frame.u16BE(6).takeIf { it in 1 until 0xFFFF }?.let { (it - 10_000) / 10f }
        val power = if (voltage != null && current != null) voltage * current else null
        val now = Clock.System.now()
        motion = publishControllerUpdate(
            (motion ?: blankMotion()).copy(
                inputVoltageV = voltage ?: 0f,
                hasInputVoltage = voltage != null,
                batteryCurrentA = current ?: 0f,
                hasBatteryCurrent = current != null,
                powerW = power ?: 0f,
                hasPower = power != null,
                inputSample = ControllerInputSample(now.toEpochMilliseconds(), power),
                timestamp = now,
            ),
            RAIL_METRICS,
        )
        if (!deriveBattery || voltage == null) {
            battery = null
            return
        }
        val soc = frame.u8(8).takeIf { it <= 100 }?.toFloat()
        val temperatures = (10..16).mapNotNull { frame.u8(it).takeIf { raw -> raw in 1..254 }?.minus(40)?.toFloat() }
        battery = publishBatteryUpdate(
            BmsData(
                voltage = voltage,
                // The VCU and Volty's controller data are discharge-positive; BmsData is charge-positive.
                current = current?.unaryMinus() ?: 0f,
                hasCurrent = current != null,
                power = power?.unaryMinus() ?: 0f,
                hasPower = power != null,
                soc = soc ?: 0f,
                socKnown = soc != null,
                capacity = capacityAh,
                charge = if (soc != null) capacityAh * soc / 100f else 0f,
                numCycles = chargeCycles,
                cellVoltages = cellVoltages,
                temperatures = temperatures,
                isConnected = true,
                timestamp = now,
            ),
            BATTERY_METRICS,
            role = TelemetryRole.DERIVED,
        )
    }

    private fun readBatteryDetails(frame: ByteArray) {
        if (!deriveBattery) return
        capacityAh = capacityOffset?.let(frame::u16BE)?.takeUnless { it == 0xFFFF }?.toFloat() ?: 0f
        chargeCycles = frame.u16BE(12).takeUnless { it == 0xFFFF } ?: 0
        val reportedCount = frame.u8(14).takeIf { it in 1..24 } ?: 0
        if (cellCount != reportedCount) {
            cellCount = reportedCount
            pendingCells = null
            cellSweepStart = null
            cellVoltages = emptyList()
        }
        battery = battery?.let {
            it.copy(
                capacity = capacityAh,
                charge = if (it.socKnown) capacityAh * it.soc / 100f else 0f,
                numCycles = chargeCycles,
                cellVoltages = cellVoltages,
            )
        }
    }

    private fun readCells(frame: ByteArray, first: Int) {
        if (first >= cellCount) return
        val page = List(minOf(8, cellCount - first)) { frame.u16BE(2 + it * 2) }
        if (first == 0) {
            pendingCells = mutableListOf()
            cellSweepStart = TimeSource.Monotonic.markNow()
        }
        val sweep = pendingCells ?: return
        if (first != sweep.size || page.any { it == 0 || it == 0xFFFF } ||
            (cellSweepStart?.elapsedNow()?.inWholeMilliseconds ?: Long.MAX_VALUE) > 2_500
        ) {
            pendingCells = null
            return
        }
        sweep.addAll(page.map { it / 1000f })
        if (sweep.size != cellCount) return
        cellVoltages = sweep.toList()
        pendingCells = null
        battery = battery?.let {
            publishBatteryUpdate(it.copy(cellVoltages = cellVoltages), CELL_METRICS, role = TelemetryRole.DERIVED)
        }
    }

    private fun readMotion(frame: ByteArray) {
        val speedRaw = frame.u16BE(15)
        val speed = when {
            speedRaw == 0xFFFF -> null
            speedRaw == 0 || speedRaw >= 3000 -> 0f
            else -> wheelSize?.let { (287 * it / speedRaw).takeIf { speed -> speed > 0.5f } ?: 0f }
        }
        val dual = frame.u8(3) != 0xFF && frame.u8(3) and 8 != 0
        val motorWords = if (dual) listOf(frame.u16BE(4), frame.u16BE(12)) else listOf(frame.u16BE(12))
        val motorCurrent = motorWords.sum().div(10f).takeIf { motorWords.none { it == 0xFFFF } }
        val temperature = listOf(frame.u8(9), frame.u8(17)).filter { it in 1..254 }.maxOrNull()
        motion = publishControllerUpdate(
            (motion ?: blankMotion()).copy(
                speedKmh = speed ?: 0f,
                speedSource = if (speed == null) SpeedSource.NONE else SpeedSource.DERIVED,
                speedUnknownReason = when {
                    speed != null -> null
                    speedRaw == 0xFFFF -> SpeedUnknownReason.FIRMWARE_DID_NOT_REPORT
                    else -> SpeedUnknownReason.NO_WHEEL_GEOMETRY
                },
                motorCurrentA = motorCurrent ?: 0f,
                motorTempC = temperature?.toFloat() ?: 0f,
                hasMotorTemp = temperature != null,
                inputSample = null,
                timestamp = Clock.System.now(),
            ),
            if (motorCurrent == null) MOTION_METRICS else MOTION_METRICS + TelemetryMetric.MOTOR_CURRENT,
        )
    }

    private fun readDistance(frame: ByteArray) {
        val odometer = (frame.u8(8) shl 16) or frame.u16BE(9)
        val trip = frame.u16BE(6)
        val valid = odometer != 0xFFFFFF && trip != 0xFFFF
        motion = publishControllerUpdate(
            (motion ?: blankMotion()).copy(
                odometerKm = if (valid) odometer.toFloat() else 0f,
                tripKm = if (valid) trip / 10f else 0f,
                hasDistance = valid,
                inputSample = null,
                timestamp = Clock.System.now(),
            ),
            DISTANCE_METRICS,
        )
    }

    private fun blankMotion() = ControllerData(
        isConnected = true,
        hasDuty = false,
        escTempC = NO_TEMP_SENSOR_C,
        hasInputVoltage = false,
        hasBatteryCurrent = false,
        hasPower = false,
        hasDistance = false,
        hasEnergyCounters = false,
    )

    override fun reset() {
        frames.reset()
        resetLedger()
        wheelSize = null
        capacityAh = 0f
        chargeCycles = 0
        cellCount = 0
        pendingCells = null
        cellSweepStart = null
        cellVoltages = emptyList()
        motion = null
        battery = null
    }

    private companion object {
        const val NO_TEMP_SENSOR_C = -100f
        val RAIL_METRICS = setOf(
            TelemetryMetric.INPUT_VOLTAGE, TelemetryMetric.CONTROLLER_BATTERY_CURRENT, TelemetryMetric.CONTROLLER_POWER,
        )
        val MOTION_METRICS = setOf(TelemetryMetric.SPEED, TelemetryMetric.MOTOR_TEMPERATURE)
        val DISTANCE_METRICS = setOf(TelemetryMetric.ODOMETER, TelemetryMetric.TRIP)
        val BATTERY_METRICS = setOf(
            TelemetryMetric.VOLTAGE, TelemetryMetric.CURRENT, TelemetryMetric.POWER,
            TelemetryMetric.SOC, TelemetryMetric.BATTERY_TEMPERATURE,
        )
        val CELL_METRICS = setOf(TelemetryMetric.CELL, TelemetryMetric.CELL_MIN, TelemetryMetric.CELL_MAX, TelemetryMetric.CELL_DELTA)
    }
}
