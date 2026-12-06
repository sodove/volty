package ru.sodovaya.volty.data.ble

import ru.sodovaya.volty.data.bms.BegodeProtocol
import ru.sodovaya.volty.data.bms.BmsTypeDetector
import ru.sodovaya.volty.data.bms.MotionSource
import ru.sodovaya.volty.data.bms.ProtocolFacts
import ru.sodovaya.volty.data.history.HistoryTelemetrySource
import ru.sodovaya.volty.data.history.historyTelemetrySamples
import ru.sodovaya.volty.domain.history.HistoryMetricRegistry
import ru.sodovaya.volty.domain.history.HistorySourceKind
import ru.sodovaya.volty.domain.history.HistoryTick
import ru.sodovaya.volty.domain.model.BmsType
import ru.sodovaya.volty.domain.model.Chemistry
import ru.sodovaya.volty.domain.model.ControllerData
import ru.sodovaya.volty.domain.model.ControllerType
import ru.sodovaya.volty.domain.model.DeviceFactKey
import ru.sodovaya.volty.domain.model.Pack
import ru.sodovaya.volty.domain.model.TelemetryMetric
import ru.sodovaya.volty.domain.model.TelemetryObservation
import ru.sodovaya.volty.domain.model.Vehicle
import ru.sodovaya.volty.domain.model.pickedControllerVehicle
import ru.sodovaya.volty.domain.model.primaryAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class SvWheelIntegrationTest {
    @Test
    fun knownSvNamesAndAmbiguousBegodeTransportKeepSeparateRoutes() {
        for (name in listOf("SV Wheel", "SmirnoV_01", "Alexovik-123")) {
            assertNull(BmsTypeDetector.detect(name, services))
            assertEquals("SV_WHEEL", BmsTypeDetector.detectController(name, services)?.name, name)
        }
        assertNull(BmsTypeDetector.detect(null, services))
        assertNull(BmsTypeDetector.detectController(null, services))
        for (name in listOf("GotWay_75042", "Begode ET Max", "T4", "EXN")) {
            assertEquals(BmsType.BEGODE, BmsTypeDetector.detect(name, services), name)
            assertNull(BmsTypeDetector.detectController(name, services), name)
        }
        val begode = profile(ControllerType.BEGODE, null)
        assertIs<BegodeProtocol>(nativeDecoderPlan(planLinks(begode.packs, begode.controllers).single(), begode).create())
        val knownSv = profile(ControllerType.SV_WHEEL, null)
        val resolved = resolveDeviceTypes(knownSv.primaryAddress, knownSv, detectedBmsType = BmsType.BEGODE,
            detectedControllerType = null)
        assertEquals(ControllerType.SV_WHEEL, resolved.controllerType)
        assertNull(resolved.bmsType)
    }

    @Test
    fun pickedSvProfileRoutesLiveMotionAndHistoryThroughItsOwnNotifyOnlyLink() {
        val profile = profile(ControllerType.SV_WHEEL, 24)
        assertTrue(profile.packs.isEmpty())
        assertTrue(profile.controllers.single().providesDerivedBattery)
        val link = planLinks(profile.packs, profile.controllers).single().copy(ownedPacks = listOf(OwnedSource(0)))
        val sources = nativeHistorySourcesForLink(link, profile)
        val protocol = nativeDecoderPlan(link, profile).create()
        assertEquals(services.single(), protocol.uuids.serviceUuid)
        assertEquals("0000ffe1-0000-1000-8000-00805f9b34fb", protocol.uuids.notifyCharUuid)
        assertTrue(protocol.handshakeCommands().isEmpty())
        assertTrue(protocol.pollCommands().isEmpty())
        assertFalse(shouldWriteProtocolCommand(protocol, liveBegodeAdvertisement = false))

        val observations = mutableListOf<TelemetryObservation>()
        protocol.telemetryObserver = observations::add
        val activity = NoSampleEverWatchdogActivity(protocol)
        processObservedSessionNotification(protocol, frame(1, 123, -456) + frame(4, 0, 1000) + live(), activity)
        val routedMotion = mutableListOf<ControllerData>()
        val routed = routeObservedSessionSamples(protocol, PackSampleGate(1), MotionSampleGate(1), activity,
            onNewSample = { _, _, _ -> }, onNewMotion = { slot, data ->
                assertEquals(0, slot)
                routedMotion += data
            })
        assertTrue(routed.producedNewDecode)
        val motion = routedMotion.single()
        assertEquals(96f, motion.inputVoltageV, 0.0001f)
        assertEquals(29.988f, motion.speedKmh, 0.001f)
        assertEquals(12.5f, motion.batteryCurrentA, 0.0001f)
        assertEquals(-32f, motion.motorCurrentA, 0.0001f)
        assertEquals(1200f, motion.powerW, 0.0001f)
        assertEquals(52.3f, motion.dutyPercent, 0.0001f)
        assertEquals(31f, motion.escTempC, 0.01f)
        assertEquals(1f, motion.odometerKm, 0.0001f)
        assertEquals(0f, motion.tripKm)
        assertFalse(motion.hasEnergyCounters)
        assertEquals(-12.5f, assertNotNull(protocol.latestData()).current)
        assertEquals(setOf(HistorySourceKind.CONTROLLER, HistorySourceKind.DERIVED_BATTERY),
            observations.map { sources.getValue(
                HistoryTelemetrySource(it.origin, it.localIndex, it.role, it.assemblyIndex),
            ).kind }.toSet())
        val samples = observations.flatMap { observation ->
            val source = sources.getValue(HistoryTelemetrySource(
                observation.origin, observation.localIndex, observation.role, observation.assemblyIndex,
            ))
            historyTelemetrySamples(source, HistoryTick(1000, 10, 1), observation)
        }
        assertEquals(observations.sumOf { it.readings.size }, samples.size)
        val readings = observations.flatMap { it.readings }.associateBy { it.metric.id }
        assertEquals(12.3, assertNotNull(readings["pitch_deg"]?.value), 0.001)
        assertEquals(-45.6, assertNotNull(readings["roll_deg"]?.value), 0.001)
        assertNotNull(HistoryMetricRegistry.descriptor("pitch_deg"))
        assertNotNull(HistoryMetricRegistry.descriptor("roll_deg"))
        assertEquals(1.0, readings.getValue(TelemetryMetric.ODOMETER.id).value)
        assertEquals(12.5, readings.getValue(TelemetryMetric.CONTROLLER_BATTERY_CURRENT.id).value)
        assertEquals(listOf(DeviceFactKey.PITCH_DEGREES, DeviceFactKey.ROLL_DEGREES),
            assertIs<ProtocolFacts>(protocol).deviceFacts().map { it.key })

        protocol.onNotification(frame(4, 0, 1020) + frame(4, 0, 1040) + live())
        val updated = assertNotNull(assertIs<MotionSource>(protocol).latestMotion(0))
        assertEquals(1.04f, updated.odometerKm, 0.0001f)
        assertEquals(0.02f, updated.tripKm, 0.0001f)
    }

    @Test
    fun noSeriesCountStillPublishesMotionWithoutGuessingVoltageOrPower() {
        val profile = profile(ControllerType.SV_WHEEL, null)
        val link = planLinks(profile.packs, profile.controllers).single()
        val protocol = nativeDecoderPlan(link, profile).create()
        protocol.onNotification(live(1250))
        val motion = assertNotNull(assertIs<MotionSource>(protocol).latestMotion(0))
        assertEquals(-12.5f, motion.batteryCurrentA)
        assertFalse(motion.hasPower)
        assertFalse(motion.hasInputVoltage)
        assertFalse(motion.hasDistance)
        assertNull(protocol.latestData())
        protocol.reset()
        assertNull(protocol.latestMotion(0))
    }

    @Test
    fun soleConfiguredPackCanSupplySeriesCountWithoutCreatingAnotherBatterySource() {
        val externalPack = Pack(0, "Battery", BmsType.JK_BMS, "AA:BB:CC:DD:EE:02", cellCount = 20)
        val base = profile(ControllerType.SV_WHEEL, 24)
        val profile = base.copy(packs = listOf(externalPack),
            controllers = listOf(base.controllers.single().copy(providesDerivedBattery = false)))
        val link = planLinks(profile.packs, profile.controllers).single { it.address == profile.primaryAddress }
        val protocol = nativeDecoderPlan(link, profile).create()

        protocol.onNotification(live())

        assertEquals(0, protocol.packCount)
        assertNull(protocol.latestData())
        assertEquals(80f, assertNotNull(assertIs<MotionSource>(protocol).latestMotion(0)).inputVoltageV)
    }

    private fun profile(type: ControllerType, cells: Int?): Vehicle {
        val profile = pickedControllerVehicle("wheel", "Wheel", "wheel", type, "AA:BB:CC:DD:EE:01",
            Chemistry.LI_ION_NMC, Instant.fromEpochSeconds(0))
        return profile.copy(controllers = listOf(profile.controllers.single().copy(derivedCellCount = cells)))
    }

    private fun live(current: Int = -1250): ByteArray = frame(0, 6400, 833, 0, current, -320, 3339, 523)

    private fun frame(type: Int, vararg fields: Int): ByteArray = ByteArray(24).apply {
        this[0] = 0x55
        this[1] = 0xAA.toByte()
        fields.forEachIndexed { index, value ->
            this[2 + index * 2] = (value shr 8).toByte()
            this[3 + index * 2] = value.toByte()
        }
        this[18] = type.toByte()
    }

    private val services = listOf("0000ffe0-0000-1000-8000-00805f9b34fb")
}
