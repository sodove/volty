package ru.sodovaya.volty.domain.model

/** What the decoder can supply, independently of whether a particular sample supplies it. */
enum class DutyCapability { NONE, MEASURED, MEASURED_WITH_WHEEL_FALLBACK }
enum class MotorGeometry { NONE, MECHANICAL_RPM, ELECTRICAL_RPM }

data class ControllerCapabilities(
    val duty: DutyCapability,
    val geometry: MotorGeometry = MotorGeometry.NONE,
    val motorTemperature: Boolean = true,
    val escTemperature: Boolean = true,
    val wheelAlarm: Boolean = false,
    // Controller power drives the Power and Consumption gauges. A separate BMS can still supply current.
    val motionPower: Boolean = true,
) {
    val reportsDuty: Boolean get() = duty != DutyCapability.NONE
    val needsDiameter: Boolean get() = geometry != MotorGeometry.NONE
    val needsPolePairs: Boolean get() = geometry == MotorGeometry.ELECTRICAL_RPM
}

private val vesc = ControllerCapabilities(DutyCapability.MEASURED, MotorGeometry.ELECTRICAL_RPM)
private val mechanical = ControllerCapabilities(DutyCapability.NONE, MotorGeometry.MECHANICAL_RPM)
private val kelly = mechanical.copy(motionPower = false)
private val teverun = ControllerCapabilities(DutyCapability.NONE, escTemperature = false)
private val ninebotLegacy = ControllerCapabilities(DutyCapability.NONE, motorTemperature = false)
private val ninebot = ninebotLegacy.copy(motionPower = false)
private val begode = ControllerCapabilities(DutyCapability.MEASURED_WITH_WHEEL_FALLBACK, wheelAlarm = true)
private val measured = ControllerCapabilities(DutyCapability.MEASURED)
private val boardOnly = measured.copy(motorTemperature = false)

// Retraction: the old alert table excluded KingSong even after its F5 decoder started
// publishing duty. Like all measured sources, it still needs a present reading to arm.
val ControllerType.capabilities: ControllerCapabilities
    get() = when (this) {
        ControllerType.VESC -> vesc
        ControllerType.FARDRIVER -> mechanical
        ControllerType.KELLY -> kelly
        ControllerType.TEVERUN -> teverun
        ControllerType.NINEBOT -> ninebot
        ControllerType.NINEBOT_LEGACY -> ninebotLegacy
        ControllerType.BEGODE -> begode
        ControllerType.KINGSONG, ControllerType.INMOTION -> measured
        ControllerType.VETERAN, ControllerType.NOSFET, ControllerType.SV_WHEEL -> boardOnly
    }

/** A folded speed, voltage and alarm edge cannot calibrate one of several different motors. */
val Vehicle.supportsPwmEstimation: Boolean
    get() = controllers.singleOrNull()?.controllerType?.capabilities?.duty == DutyCapability.MEASURED_WITH_WHEEL_FALLBACK
