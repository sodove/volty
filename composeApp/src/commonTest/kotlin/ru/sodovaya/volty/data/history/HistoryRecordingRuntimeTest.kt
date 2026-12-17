package ru.sodovaya.volty.data.history

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import ru.sodovaya.volty.data.ble.*
import ru.sodovaya.volty.data.bms.*
import ru.sodovaya.volty.domain.history.*
import ru.sodovaya.volty.domain.location.*
import ru.sodovaya.volty.domain.navigation.GeoCoordinate
import ru.sodovaya.volty.domain.model.*
import kotlin.test.*
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTime::class)
class HistoryRecordingRuntimeTest {
    @Test fun locationRetryUsesExistingDemandWithoutAllocatingAnotherWriterOrStartingAnUnpreparedRuntime() = runTest {
        val f = Fixture(this); val repository = RuntimeHistoryRecordingRepository(f.runtime)
        val channel = kotlinx.coroutines.channels.Channel<Sample>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        try {
            assertEquals(HistoryRecordingActionResult.Failed(HistoryRecordingActionFailure.UNAVAILABLE), repository.retryLocation())
            assertEquals(0, f.allocations); assertEquals(0, f.preparations)
            f.failService = true
            val binding = f.runtime.prepare(); f.start(binding, channel)
            assertTrue(f.natives.isEmpty()); assertEquals(listOf("ride"), f.writer.begins)
            f.failService = false
            assertEquals(HistoryRecordingActionResult.Applied, repository.retryLocation())
            assertEquals(1, f.natives.size); assertEquals(1, f.natives.single().starts)
            assertEquals(1, f.allocations); assertEquals(1, f.preparations); assertEquals(listOf("ride"), f.writer.begins)
            assertEquals(HistoryRecordingRouteStatus.STARTING, repository.states.first().route)
        } finally { f.failService = false; f.runtime.close(); channel.close() }
    }
    @Test fun routeObserverSeesAdmissionFenceWhileDurableStopStillAwaitsItsReceipt() = runTest {
        val f = Fixture(this); val repository = RuntimeHistoryRecordingRepository(f.runtime)
        val channel = kotlinx.coroutines.channels.Channel<Sample>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val gate = CompletableDeferred<Unit>()
        var collector: Job? = null
        var stopping: Deferred<HistoryRecordingActionResult>? = null
        try {
            val binding = f.runtime.prepare(); f.start(binding, channel)
            f.writer.diagnostics.value = HistoryWriterDiagnostics(accepting = true)
            f.natives.single().state.value = HistoryLocationCaptureState(capturing = true)
            val observed = mutableListOf<HistoryRecordingStatus>()
            collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { repository.states.collect { observed += it } }
            runCurrent(); assertEquals(HistoryRecordingRouteStatus.STARTING, observed.last().route)
            val controls = assertNotNull(repository.captureControls(observed.last()))
            f.writer.finishGate = gate
            stopping = backgroundScope.async { controls.stop("ride") }
            runCurrent()
            assertEquals(listOf<String?>("ride"), f.writer.finishes)
            assertFalse(stopping.isCompleted); assertNull(binding.controller.captureGpsRecording())
            assertEquals(HistoryRecordingRouteStatus.STOPPING, observed.last().route)
            assertNotNull(observed.last().ride, "Stop has not received its durable finish acknowledgement")
            f.writer.diagnostics.value = HistoryWriterDiagnostics(accepting = false)
            runCurrent()
            assertEquals(HistoryRecordingRouteStatus.STOPPING, observed.last().route)
            assertFalse(observed.last().storageFailure,
                "The writer fences intake while draining; that alone is not a storage failure")
            gate.complete(Unit); assertEquals(HistoryRecordingActionResult.Applied, stopping.await())
            runCurrent(); assertEquals(HistoryRecordingRouteStatus.IDLE, observed.last().route)
        } finally {
            gate.complete(Unit); stopping?.cancelAndJoin(); collector?.cancelAndJoin(); f.runtime.close(); channel.close()
        }
    }
    @Test fun recordingRepositoryObservationNeverAllocatesAndOnlyExposesPreparedRuntime() = runTest {
        val f = Fixture(this); val repository = RuntimeHistoryRecordingRepository(f.runtime)
        try {
            assertEquals(HistoryRecordingStatus(), repository.states.first())
            assertNull(repository.captureControls(repository.states.first())); assertEquals(0, f.preparations); assertEquals(0, f.allocations)
            f.runtime.prepare()
            val prepared = repository.states.first()
            assertTrue(prepared.available); assertNull(prepared.ride); assertFalse(prepared.canStart); assertFalse(prepared.canStop)
            assertNull(repository.captureControls(prepared)); assertTrue(f.service.isEmpty())
            f.runtime.close(); assertEquals(HistoryRecordingStatus(), repository.states.first())
        } finally { f.runtime.close() }
    }
    @Test fun recordingRepositoryUsesActualRouteAndWriterStateAndExplicitStartStopAcknowledgements() = runTest {
        val f = Fixture(this); val repository = RuntimeHistoryRecordingRepository(f.runtime)
        val channel = kotlinx.coroutines.channels.Channel<Sample>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        try {
            val binding = f.runtime.prepare(); f.start(binding, channel)
            // A temporary intake fence is not evidence that persistence failed.
            assertFalse(repository.states.first().storageFailure)
            f.writer.diagnostics.value = HistoryWriterDiagnostics(failure = "append failed")
            assertTrue(repository.states.first().storageFailure)
            f.writer.diagnostics.value = HistoryWriterDiagnostics(closed = true)
            assertTrue(repository.states.first().storageFailure)
            f.writer.diagnostics.value = HistoryWriterDiagnostics(accepting = true)
            val recording = repository.states.first()
            assertEquals("ride", recording.ride?.id); assertTrue(recording.canStop); assertFalse(recording.canStart)
            assertFalse(recording.storageFailure); assertEquals(HistoryRecordingRouteStatus.STARTING, recording.route)
            assertFalse(recording.telemetryLimited, "qualified ANT telemetry remains numerically available")
            f.natives.single().state.value = HistoryLocationCaptureState(capturing = true)
            assertEquals(HistoryRecordingRouteStatus.STARTING, repository.states.first().route)
            val controls = assertNotNull(repository.captureControls(repository.states.first()))
            assertEquals(HistoryRecordingActionResult.Failed(HistoryRecordingActionFailure.NOT_APPLIED), controls.stop("other"))
            assertTrue(f.writer.finishes.isEmpty())
            assertEquals(HistoryRecordingActionResult.Applied, controls.stop("ride"))
            assertEquals(listOf<String?>("ride"), f.writer.finishes)
            val stopped = repository.states.first(); assertNull(stopped.ride); assertTrue(stopped.manuallyStopped); assertTrue(stopped.canStart)
            assertEquals(HistoryRecordingRouteStatus.IDLE, stopped.route)
            f.nextId = "ride-2"
            assertEquals(HistoryRecordingActionResult.Applied, assertNotNull(repository.captureControls(stopped)).start())
            assertEquals("ride-2", repository.states.first().ride?.id)
            assertEquals(listOf("ride", "ride-2"), f.writer.begins)
            assertEquals(HistoryRecordingActionResult.Failed(HistoryRecordingActionFailure.NOT_APPLIED), controls.stop("ride"))
            assertEquals(listOf<String?>("ride"), f.writer.finishes)
        } finally { f.runtime.close(); channel.close() }
    }
    // Retraction: KingSong formerly had no numeric history output. Its common
    // decoder now publishes fresh fields; GPS-only coverage uses an explicit
    // empty source plan in NativeHistoryGpsFallbackTest instead.
    @Test fun savedControllerOnlyLinkWaitsForMovementAndAllowsManualStart() = runTest {
        val f = Fixture(this); val repository = RuntimeHistoryRecordingRepository(f.runtime)
        val channel = kotlinx.coroutines.channels.Channel<Sample>(capacity = 4)
        val vehicle = Vehicle("kingsong", "KingSong", "wheel", emptyList(),
            controllers = listOf(Controller(0, "KingSong", ControllerType.KINGSONG, "KS")),
            chemistry = Chemistry.LI_ION_NMC, createdAt = Instant.fromEpochSeconds(0))
        val spec = LinkSpec("KS", ProtocolKind.KINGSONG, listOf(OwnedSource(0), OwnedSource(1)), listOf(OwnedSource(0)))
        try {
            val binding = f.runtime.prepare()
            binding.ingress.installNativePlan(vehicle.id, listOf(spec), vehicle) { true }
            val capture = assertNotNull(binding.ingress.capture(Emitter(), "attempt", spec, vehicle,
                SampleSessionOwnership { true }, channel))
            assertTrue(capture.prepareForObservation())

            val status = repository.states.first()
            assertNull(status.ride, "A connected but stationary wheel does not start a ride")
            assertTrue(status.linkConnected)
            assertTrue(status.canStart)
            assertTrue(f.writer.begins.isEmpty())
            assertEquals(listOf(true), f.service)
            assertEquals(1, f.natives.single().starts)
            assertFalse(status.telemetryLimited)
            assertEquals(HistoryRecordingActionResult.Applied, assertNotNull(repository.captureControls(status)).start())
            assertNotNull(repository.states.first().ride)
            assertEquals(listOf(true), f.service, "Manual start reuses the GPS session opened on connection")
            assertFalse(status.storageFailure)
        } finally { f.runtime.close(); channel.close() }
    }

    @Test fun controllerPlusBatteryDoesNotSaveChargingOrAnIndoorNudge() = runTest {
        val f = Fixture(this)
        val binding = f.runtime.prepare()
        val sources = listOf(HistorySource("controller", HistorySourceKind.CONTROLLER, "Wheel"),
            HistorySource("battery", HistorySourceKind.BATTERY, "Pack"))
        try {
            val controller = binding.controller
            controller.execute(RecordingInput.Connected("wheel", 1, f.clock.readTick()), sources)
            for ((seconds, distance) in listOf(0.0, 0.002, 0.005, 0.005).withIndex()) {
                f.elapsed = 100L + seconds * 1000
                assertEquals(HistoryOffer.ACCEPTED, controller.offerTelemetry(1,
                    HistoryBatch("ride", listOf(
                        HistorySample(f.clock.readTick(), HistorySeriesKey("controller", "trip_distance_km"), distance),
                        HistorySample(f.clock.readTick(), HistorySeriesKey("battery", "current_a"), 4.0),
                    ), emptyList(), emptyList())))
            }
            runCurrent()
            assertTrue(controller.state.value.awaitingMovement)
            assertEquals(listOf(true), f.service)
            controller.execute(RecordingInput.ExplicitDisconnect(f.clock.readTick(), 1))
            assertEquals(listOf(true, false), f.service)
            assertEquals(1, f.natives.single().closes)
            assertTrue(f.writer.begins.isEmpty())
            assertTrue(f.writer.finishes.isEmpty())
        } finally { f.runtime.close() }
    }

    @Test fun controllerOpensRideWithoutGpsAndReplaysFromFirstMovingSample() = runTest {
        val f = Fixture(this)
        val binding = f.runtime.prepare()
        val controller = binding.controller
        try {
            val source = HistorySource("wheel", HistorySourceKind.VEHICLE_MOTION, "Wheel")
            controller.execute(RecordingInput.Connected("wheel", 1, f.clock.readTick()), listOf(source))
            for (seconds in 0..6) {
                f.elapsed = 61_000L + seconds * 1000L
                val tick = f.clock.readTick()
                val speed = if (seconds == 0) 0.0 else 24.0
                val packet = HistoryBatch("ride", listOf(
                    HistorySample(tick, HistorySeriesKey(source.id, "speed_kmh"), speed),
                ), emptyList(), emptyList())
                // Native ingress reserves the packet before handing it to the consumer.
                val captured = assertNotNull(controller.captureTelemetryRecording())
                val queued = assertNotNull(controller.reserveQueuedTelemetry(captured, tick, source.id))
                assertEquals(HistoryOffer.ACCEPTED, queued.offer(packet))
                runCurrent()
                assertEquals(seconds == 6, f.writer.begins.isNotEmpty())
            }
            assertEquals(62_000L, controller.state.value.intent.ride?.started?.elapsedMillis)
            assertFalse(controller.state.value.awaitingMovement)
            assertEquals(List<Double?>(6) { 24.0 }, f.writer.values)
            assertEquals(listOf(true), f.service)
            controller.execute(RecordingInput.ExplicitDisconnect(f.clock.readTick(), 1))
            assertEquals(listOf<String?>("ride"), f.writer.finishes)
        } finally { f.runtime.close() }
    }

    @Test fun controllerWarmsGpsOnConnectionButOnlyReplaysPointsFromConfirmedMovement() = runTest {
        val f = Fixture(this)
        val repository = RuntimeHistoryRecordingRepository(f.runtime)
        val controller = f.runtime.prepare().controller
        val source = HistorySource("wheel", HistorySourceKind.CONTROLLER, "Wheel")
        fun point() {
            val fix = RideLocationFix(GeoCoordinate(56.0, 60.0), 5.0, null, null,
                10_000 + f.elapsed, f.elapsed, LocationSource.GPS, 10_000 + f.elapsed)
            f.locations.value = RideLocationState(RideLocationStatus.Available(fix), setOf(LocationConsumer.HISTORY_RECORDING))
            runCurrent()
        }
        fun meter(value: Int) {
            val counter = HistorySample(f.clock.readTick(), HistorySeriesKey(source.id, "trip_distance_km"), value / 1000.0)
            assertEquals(HistoryOffer.ACCEPTED, controller.offerTelemetry(1,
                HistoryBatch("ride", listOf(counter), emptyList(), emptyList())))
            runCurrent()
        }
        try {
            controller.execute(RecordingInput.Connected("wheel", 1, f.clock.readTick()), listOf(source))
            runCurrent()
            assertEquals(listOf(true), f.service, "Must start while the activity is still visible")
            val native = f.natives.single()
            val ticket = f.foreground.request(assertNotNull(controller.captureGpsRecording())) {}
            assertTrue(f.foreground.acknowledge(ticket, Any()))
            assertTrue(f.foreground.admitCapture(ticket))
            native.state.value = HistoryLocationCaptureState(capturing = true)
            assertEquals(HistoryRecordingRouteStatus.STARTING, repository.states.first().route)
            f.elapsed = 100; point()
            val waiting = repository.states.first()
            assertEquals(HistoryRecordingRouteStatus.READY, waiting.routeFor("wheel"))
            assertEquals(HistoryRecordingRouteStatus.IDLE, waiting.routeFor("other"))
            assertEquals(HistoryRecordingRouteStatus.IDLE, waiting.routeFor(null))
            f.elapsed = 1_000; meter(0)
            f.elapsed = 2_000; meter(15); point()
            f.elapsed = 3_000; meter(29); point()
            assertNull(repository.states.first().ride)
            assertTrue(f.writer.begins.isEmpty())
            assertTrue(f.writer.points.isEmpty())
            f.elapsed = 4_000; meter(30)
            assertEquals(listOf("ride"), f.writer.begins)
            assertEquals(listOf(2_000L, 3_000L), f.writer.points.map { it.tick.elapsedMillis })
            assertEquals(listOf(true), f.service, "No second foreground launch in the background")
            assertEquals(1, native.starts)
            assertEquals(HistoryRecordingRouteStatus.RECORDING, repository.states.first().route)
            f.elapsed = 14_000; advanceTimeBy(10_001); runCurrent()
            assertEquals(HistoryRecordingRouteStatus.GAP, repository.states.first().route)
            f.elapsed = 15_000; point()
            assertEquals(HistoryRecordingRouteStatus.RECORDING, repository.states.first().route)
            controller.execute(RecordingInput.ExplicitDisconnect(f.clock.readTick(), 1))
            assertEquals(HistoryRecordingRouteStatus.IDLE, repository.states.first().route)
        } finally { f.runtime.close() }
    }

    @Test fun rejectedGpsWhileStationaryIsUnavailableAndRetryPreservesTheCandidate() = runTest {
        val f = Fixture(this)
        val repository = RuntimeHistoryRecordingRepository(f.runtime)
        val controller = f.runtime.prepare().controller
        try {
            controller.execute(RecordingInput.Connected("wheel", 1, f.clock.readTick()),
                listOf(HistorySource("wheel", HistorySourceKind.CONTROLLER, "Wheel")))
            val first = f.natives.single()
            first.state.value = HistoryLocationCaptureState(wanted = false, failure = HistoryLocationCaptureFailure.FOREGROUND)
            assertEquals(HistoryRecordingRouteStatus.UNAVAILABLE, repository.states.first().route)
            assertEquals(HistoryRecordingActionResult.Applied, repository.retryLocation())
            assertEquals(1, first.closes)
            assertEquals(2, f.natives.size)
            assertEquals(HistoryRecordingRouteStatus.STARTING, repository.states.first().route)
            assertTrue(f.writer.begins.isEmpty())
            controller.execute(RecordingInput.Start("wheel", 1, f.clock.readTick()))
            assertEquals(listOf("ride"), f.writer.begins)
            assertEquals(2, f.natives.size)
        } finally { f.runtime.close() }
    }

    @Test fun batteryOnlyConnectionsCanRepeatAllNightWithoutRecordingAndUseGpsOnDeparture() = runTest {
        val f = Fixture(this)
        val binding = f.runtime.prepare()
        val controller = binding.controller
        val sources = listOf(HistorySource("battery", HistorySourceKind.BATTERY, "Pack"))
        try {
            for (generation in 1L..4L) {
                f.nextId = "ride-$generation"
                f.elapsed = generation * 900_000
                controller.execute(RecordingInput.Connected("bike", generation, f.clock.readTick()), sources)
                assertEquals(HistoryOffer.ACCEPTED, controller.offerGps(f.nextId,
                    HistoryGpsFix(f.clock.readTick(), 0.0, 0.0, 5.0, null, HistoryGpsProvider.GPS)))
                if (generation < 4) {
                    f.elapsed += 899_000
                    controller.execute(RecordingInput.ExplicitDisconnect(f.clock.readTick(), generation))
                }
            }
            runCurrent()
            assertTrue(f.writer.begins.isEmpty())
            assertTrue(f.writer.finishes.isEmpty())
            for (i in 1..5) {
                f.elapsed += 1000
                assertEquals(HistoryOffer.ACCEPTED, controller.offerGps("ride-4",
                    HistoryGpsFix(f.clock.readTick(), 0.0, i * 0.00009, 5.0, null, HistoryGpsProvider.GPS)))
                runCurrent()
                if (!controller.state.value.awaitingMovement) break
            }
            assertEquals(listOf("ride-4"), f.writer.begins)
            assertFalse(controller.state.value.awaitingMovement)
            controller.execute(RecordingInput.ExplicitDisconnect(f.clock.readTick(), 4))
        } finally { f.runtime.close() }
    }
    @Test fun capturedRecordingControlsCannotRetargetAReplacementPhysicalSelection() = runTest {
        val f = Fixture(this); val repository = RuntimeHistoryRecordingRepository(f.runtime)
        val channel = kotlinx.coroutines.channels.Channel<Sample>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        try {
            val binding = f.runtime.prepare(); f.start(binding, channel)
            val captured = assertNotNull(repository.captureControls(repository.states.first()))
            val other = f.vehicle.copy(id = "other")
            binding.ingress.installNativePlan(other.id, listOf(f.spec), other) { true }
            assertEquals(HistoryRecordingActionResult.Failed(HistoryRecordingActionFailure.NOT_APPLIED), captured.start())
            assertEquals(HistoryRecordingActionResult.Failed(HistoryRecordingActionFailure.NOT_APPLIED), captured.stop("ride"))
            assertEquals(listOf("ride"), f.writer.begins); assertEquals(listOf<String?>("ride"), f.writer.finishes)
        } finally { f.runtime.close(); channel.close() }
    }
    @Test fun clickOnAStaleDisplayedStoppedStatusCannotStartTheNewlySelectedVehicle() = runTest {
        val f = Fixture(this); val repository = RuntimeHistoryRecordingRepository(f.runtime)
        val channel = kotlinx.coroutines.channels.Channel<Sample>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        try {
            val binding = f.runtime.prepare(); f.start(binding, channel)
            assertEquals(HistoryRecordingActionResult.Applied,
                assertNotNull(repository.captureControls(repository.states.first())).stop("ride"))
            val displayed = repository.states.first(); assertTrue(displayed.canStart)
            val other = f.vehicle.copy(id = "other"); f.nextId = "ride-2"
            binding.ingress.installNativePlan(other.id, listOf(f.spec), other) { true }
            val incoming = assertNotNull(binding.ingress.capture(Emitter(), "replacement", f.spec, other,
                SampleSessionOwnership { true }, channel))
            assertTrue(incoming.prepareForObservation())
            val replacement = repository.states.first(); assertTrue(replacement.canStart)
            val result = assertNotNull(repository.captureControls(displayed)).start()
            assertEquals(listOf("ride"), f.writer.begins, "Displayed old controls must not start the new vehicle")
            assertEquals(HistoryRecordingActionResult.Failed(HistoryRecordingActionFailure.NOT_APPLIED), result)
            assertNotEquals(displayed, replacement, "A physical selection change must remain observable")
        } finally { f.runtime.close(); channel.close() }
    }
    @Test fun observingRuntimeDoesNotPrepareOrAllocateAndOnlyACompleteBindingIsPublished() = runTest {
        val f = Fixture(this)
        try {
            assertNull(f.runtime.status.value.binding)
            assertFalse(f.runtime.status.value.closing)
            assertEquals(0, f.preparations); assertEquals(0, f.allocations)
            val binding = f.runtime.prepare()
            assertSame(binding, f.runtime.status.value.binding)
            assertSame(binding, f.runtime.prepare()); assertEquals(1, f.allocations)
            f.runtime.close()
            assertNull(f.runtime.status.value.binding); assertTrue(f.runtime.status.value.closing)
        } finally { f.runtime.close() }
    }
    @Test fun blockedOrFailedPreparationNeverPublishesPartialUiControls() = runTest {
        val f = Fixture(this); val gate = CompletableDeferred<Unit>(); f.prepareGate = gate
        supervisorScope {
            val preparation = async { f.runtime.prepare() }
            try {
                runCurrent(); assertEquals(1, f.preparations); assertEquals(0, f.allocations)
                assertNull(f.runtime.status.value.binding)
                f.failPrepare = true; gate.complete(Unit)
                assertFailsWith<IllegalStateException> { preparation.await() }
                assertNull(f.runtime.status.value.binding)
                f.failPrepare = false
                val ready = f.runtime.prepare(); assertSame(ready, f.runtime.status.value.binding)
            } finally { gate.complete(Unit); preparation.cancel(); f.runtime.close() }
        }
    }
    @Test fun failedShutdownRetiresUiControlsWhileKeepingOriginalResourcesForRetry() = runTest {
        val f = Fixture(this)
        try {
            f.runtime.prepare(); f.writer.failClose = true
            assertFailsWith<IllegalStateException> { f.runtime.close() }
            assertNull(f.runtime.status.value.binding); assertTrue(f.runtime.status.value.closing)
            assertEquals(1, f.allocations); assertEquals(0, f.writer.closed)
            assertFailsWith<IllegalStateException> { f.runtime.prepare() }
            assertNull(f.runtime.status.value.binding)
            f.writer.failClose = false; f.runtime.close()
            assertEquals(1, f.allocations); assertEquals(1, f.writer.closed)
        } finally { f.writer.failClose = false; f.runtime.close() }
    }
    private class Writer : HistoryWriter {
        override val diagnostics = MutableStateFlow(HistoryWriterDiagnostics())
        val begins = mutableListOf<String>()
        val finishes = mutableListOf<String?>()
        val values = mutableListOf<Double?>()
        val points = mutableListOf<HistoryGpsFix>()
        var closed = 0
        var closeAttempts = 0
        var failClose = false
        var failFinish = false
        var finishGate: CompletableDeferred<Unit>? = null
        override suspend fun begin(generation: Long, ride: HistoryRide, sources: List<HistorySource>) { begins += ride.id }
        override fun offer(generation: Long, batch: HistoryBatch): HistoryOffer {
            points += batch.gps
            values += batch.samples.map { it.value }; return HistoryOffer.ACCEPTED
        }
        override suspend fun finish(generation: Long, tick: HistoryTick, status: HistoryRideStatus, rideId: String?) {
            finishes += rideId; finishGate?.await(); check(!failFinish) { "finish unavailable" }
        }
        override suspend fun flush() = Unit
        override suspend fun delete(rideId: String) = Unit
        override suspend fun close() { closeAttempts++; check(!failClose) { "close unavailable" }; closed++ }
    }
    private class Native(val scope: CoroutineScope) : HistoryRecordingLocationSession {
        override val state = MutableStateFlow(HistoryLocationCaptureState())
        var starts = 0
        var closes = 0
        var cleanup = true
        override fun start(): Deferred<Boolean> { starts++; return CompletableDeferred() }
        override suspend fun close(): Boolean { closes++; return cleanup }
    }
    private class Emitter : BmsProtocol() {
        override val uuids = BmsUuids("s", "n", "w")
        override fun handshakeCommands() = emptyList<ByteArray>()
        override fun pollCommands() = emptyList<ByteArray>()
        override fun latestData(packIndex: Int): BmsData? = null
        override fun reset() = Unit
        override fun onNotification(data: ByteArray) {
            observeTelemetry(TelemetryOrigin.BATTERY, 0) {
                listOf(TelemetryReading.measured(TelemetryMetric.CURRENT, data.single().toDouble()))
            }
        }
    }
    private class Fixture(test: TestScope) {
        val writer = Writer()
        var preparations = 0
        var failPrepare = false
        var prepareGate: CompletableDeferred<Unit>? = null
        var databaseGate: CompletableDeferred<Unit>? = null
        var allocations = 0
        var failAllocation = false
        var onAllocate: (() -> Unit)? = null
        var elapsed = 10L
        var nextId = "ride"
        var failService = false
        val service = mutableListOf<Boolean>()
        val natives = mutableListOf<Native>()
        val opportunities = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val clock = HistoryRecordingClock({
            preparations++; prepareGate?.await(); check(!failPrepare) { "recovery unavailable" }; 7
        }, { 10000 + elapsed }, { elapsed })
        val locations = MutableStateFlow(RideLocationState())
        val foreground = HistoryLocationForegroundAuthority({ true }) { "10000000-0000-0000-0000-000000000001" }
        val runtime = HistoryRecordingRuntime(clock, StandardTestDispatcher(test.testScheduler),
            { check(!failAllocation) { "writer unavailable" }; allocations++; onAllocate?.invoke(); writer }, locations,
            foreground,
            { service += it; check(!it || !failService) { "service unavailable" } },
            { scope, _ -> Native(scope).also { natives += it } }, { nextId }, opportunities) { databaseGate?.await() }
        val vehicle = Vehicle("bike", "Bike", "bicycle", listOf(Pack(0, "Pack", BmsType.ANT_BMS, "AA")), emptyList(),
            chemistry = Chemistry.LI_ION_NMC, createdAt = Instant.fromEpochSeconds(0))
        val spec = LinkSpec("AA", ProtocolKind.ANT, listOf(OwnedSource(0)))
        suspend fun start(binding: HistoryRecordingRuntime.Binding, channel: kotlinx.coroutines.channels.SendChannel<Sample>): SessionTelemetryCapture {
            binding.ingress.installNativePlan("bike", listOf(spec), vehicle) { true }
            return assertNotNull(binding.ingress.capture(Emitter(), "attempt", spec, vehicle,
                SampleSessionOwnership { true }, channel)).also {
                assertTrue(it.prepareForObservation())
                assertTrue(assertNotNull(binding.ingress.manualControls()).start())
            }
        }
    }

    @Test fun nothingIsPreparedRecoveredOrAllocatedBeforeTheDatabaseIsReady() = runTest {
        val f = Fixture(this); val database = CompletableDeferred<Unit>(); f.databaseGate = database
        val preparing = async { f.runtime.prepare() }
        try {
            runCurrent()
            assertFalse(preparing.isCompleted)
            assertEquals(0, f.preparations, "interrupted-ride recovery reads the database"); assertEquals(0, f.allocations, "no writer before the database")
            assertTrue(f.service.isEmpty())
            database.complete(Unit)
            preparing.await()
            assertEquals(1, f.preparations); assertEquals(1, f.allocations)
        } finally { database.complete(Unit); runCatching { preparing.await() }; f.runtime.close() }
    }

    @Test fun closingWhilePreparationWaitsForTheDatabaseDoesNotQueueBehindTheWait() = runTest {
        val f = Fixture(this); val database = CompletableDeferred<Unit>(); f.databaseGate = database
        val preparing = async { runCatching { f.runtime.prepare() } }
        runCurrent()
        f.runtime.close()
        database.complete(Unit)
        assertTrue(preparing.await().isFailure, "a runtime closed during the wait must not come up afterwards")
        assertEquals(0, f.preparations); assertEquals(0, f.allocations)
    }

    @Test fun vehicleGoneForTheAbsenceWindowFinishesTheRideAndReleasesGps() = runTest {
        val f = Fixture(this)
        val channel = kotlinx.coroutines.channels.Channel<Sample>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        try {
            val binding = f.runtime.prepare(); f.start(binding, channel)
            val generation = assertNotNull(binding.controller.state.value.intent.connectionGeneration)
            f.elapsed = 1_000; binding.controller.execute(RecordingInput.LinkLost(generation, f.clock.readTick()))
            advanceTimeBy(RIDE_ABSENCE_MILLIS - 1); runCurrent()
            assertTrue(f.writer.finishes.isEmpty())
            advanceTimeBy(2); runCurrent()
            assertEquals(listOf<String?>("ride"), f.writer.finishes)
            assertNull(binding.controller.state.value.intent.ride); assertEquals(false, f.service.last())
        } finally { f.runtime.close(); channel.close() }
    }
    @Test fun vehicleBackWithinTheAbsenceWindowKeepsTheRide() = runTest {
        val f = Fixture(this)
        val channel = kotlinx.coroutines.channels.Channel<Sample>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        try {
            val binding = f.runtime.prepare(); f.start(binding, channel)
            val generation = assertNotNull(binding.controller.state.value.intent.connectionGeneration)
            f.elapsed = 1_000; binding.controller.execute(RecordingInput.LinkLost(generation, f.clock.readTick()))
            advanceTimeBy(RIDE_ABSENCE_MILLIS / 2); runCurrent()
            f.elapsed = 2_000; binding.controller.execute(RecordingInput.Connected("bike", generation, f.clock.readTick()))
            advanceTimeBy(RIDE_ABSENCE_MILLIS * 2); runCurrent()
            assertTrue(f.writer.finishes.isEmpty())
            assertEquals("ride", binding.controller.state.value.intent.ride?.id)
        } finally { f.runtime.close(); channel.close() }
    }

    @Test fun writerFactoryFailureCanRetryWithoutRunningRecoveryAgain() = runTest {
        val f = Fixture(this); f.failAllocation = true
        try {
            assertFailsWith<IllegalStateException> { f.runtime.prepare() }
            assertEquals(0, f.allocations); assertEquals(1, f.preparations)
            f.failAllocation = false; val binding = f.runtime.prepare()
            assertSame(binding, f.runtime.prepare()); assertEquals(1, f.preparations)
            assertEquals(1, f.allocations)
        } finally { f.failAllocation = false; f.runtime.close() }
    }

    @Test fun failedWriterDisposalRetainsSameInstanceForCloseRetry() = runTest {
        val f = Fixture(this)
        try {
            f.runtime.prepare(); f.writer.failClose = true
            assertFailsWith<IllegalStateException> { f.runtime.close() }
            assertEquals(1, f.writer.closeAttempts); assertEquals(0, f.writer.closed)
            assertFailsWith<IllegalStateException> { f.runtime.prepare() }
            f.writer.failClose = false; f.runtime.close(); f.runtime.close()
            assertEquals(2, f.writer.closeAttempts); assertEquals(1, f.writer.closed)
            assertEquals(1, f.allocations)
        } finally { f.writer.failClose = false; f.runtime.close() }
    }

    @Test fun partialAssemblyCleanupFailureRetainsWriterForTerminalRetry() = runTest {
        val f = Fixture(this); f.writer.failClose = true
        var closing: Deferred<Result<Unit>>? = null
        f.onAllocate = {
            closing = backgroundScope.async(start = CoroutineStart.UNDISPATCHED) { runCatching { f.runtime.close() } }
        }
        try {
            assertFailsWith<IllegalStateException> { f.runtime.prepare() }
            assertIs<IllegalStateException>(assertNotNull(closing).await().exceptionOrNull())
            assertEquals(2, f.writer.closeAttempts); assertEquals(0, f.writer.closed)
            assertFailsWith<IllegalStateException> { f.runtime.prepare() }
            f.writer.failClose = false; f.runtime.close(); f.runtime.close()
            assertEquals(3, f.writer.closeAttempts); assertEquals(1, f.writer.closed)
            assertEquals(1, f.allocations)
        } finally { f.writer.failClose = false; closing?.cancelAndJoin(); f.runtime.close() }
    }

    @Test fun concurrentPreparationWaitsForRecoveryAndPublishesOneBindingAndWriter() = runTest {
        val f = Fixture(this); val release = CompletableDeferred<Unit>(); f.prepareGate = release
        val first = backgroundScope.async { f.runtime.prepare() }
        val second = backgroundScope.async { f.runtime.prepare() }
        try {
            runCurrent(); assertEquals(0, f.allocations); assertFalse(first.isCompleted); assertFalse(second.isCompleted)
            release.complete(Unit)
            assertSame(first.await(), second.await())
            assertEquals(1, f.preparations); assertEquals(1, f.allocations)
        } finally { release.complete(Unit); first.cancelAndJoin(); second.cancelAndJoin(); f.runtime.close() }
        assertEquals(1, f.writer.closed)
    }

    @Test fun failedRecoveryAllocatesNothingAndCanBeRetriedBeforeFirstWriter() = runTest {
        val f = Fixture(this); f.failPrepare = true
        try {
            assertFailsWith<IllegalStateException> { f.runtime.prepare() }
            assertEquals(0, f.allocations)
            f.failPrepare = false; val binding = f.runtime.prepare()
            assertSame(binding, f.runtime.prepare())
            assertEquals(2, f.preparations); assertEquals(1, f.allocations)
        } finally { f.failPrepare = false; f.runtime.close() }
    }

    @Test fun closeDuringRecoveryPreventsWriterPublicationAndAllLaterPreparation() = runTest {
        val f = Fixture(this); val release = CompletableDeferred<Unit>(); f.prepareGate = release
        val preparing = backgroundScope.async { runCatching { f.runtime.prepare() } }
        var closing: Job? = null
        try {
            runCurrent(); assertEquals(1, f.preparations)
            closing = backgroundScope.launch { f.runtime.close() }; runCurrent()
            release.complete(Unit); closing.join()
            assertIs<IllegalStateException>(preparing.await().exceptionOrNull())
            assertEquals(0, f.allocations)
            assertFailsWith<IllegalStateException> { f.runtime.prepare() }
        } finally { release.complete(Unit); preparing.cancelAndJoin(); closing?.cancelAndJoin(); f.runtime.close() }
    }

    @Test fun managedRideClosesNativeDemandAndWriterWithoutWaitingForStartupAck() = runTest {
        val f = Fixture(this); val channel = sampleFunnelChannel(4)
        try {
            val binding = f.runtime.prepare(); f.start(binding, channel)
            assertEquals(listOf("ride"), f.writer.begins); assertEquals(listOf(true), f.service)
            assertEquals(1, f.natives.single().starts)
            f.runtime.close(); f.runtime.close()
            assertNull(binding.controller.state.value.intent.ride)
            assertEquals(listOf<String?>("ride"), f.writer.finishes)
            assertTrue(f.natives.single().closes >= 1); assertFalse(f.service.last())
            assertFalse(f.natives.single().scope.isActive); assertEquals(1, f.writer.closed)
            assertFailsWith<IllegalStateException> { f.runtime.prepare() }
        } finally { channel.cancel(); f.runtime.close() }
    }

    @Test fun failedNativeCleanupRetainsRuntimeAndWriterUntilOriginalCleanupAck() = runTest {
        val f = Fixture(this); val channel = sampleFunnelChannel(4)
        try {
            f.start(f.runtime.prepare(), channel); val native = f.natives.single(); native.cleanup = false
            assertFailsWith<IllegalStateException> { f.runtime.close() }
            assertEquals(0, f.writer.closed); assertTrue(native.scope.isActive); assertFalse(f.service.last())
            assertEquals(listOf<String?>("ride"), f.writer.finishes)
            val attempts = native.closes; assertTrue(attempts >= 1)
            native.cleanup = true; f.runtime.close()
            assertTrue(native.closes > attempts); assertEquals(1, f.natives.size)
            assertEquals(1, f.writer.closed); assertFalse(native.scope.isActive)
        } finally { f.natives.forEach { it.cleanup = true }; channel.cancel(); f.runtime.close() }
    }

    @Test fun failedDurableFinishCannotDisposeWriterOrReopenRuntime() = runTest {
        val f = Fixture(this); val channel = sampleFunnelChannel(4)
        try {
            val binding = f.runtime.prepare(); f.start(binding, channel); f.writer.failFinish = true
            assertFailsWith<IllegalStateException> { f.runtime.close() }
            assertEquals(0, f.writer.closed); assertNull(binding.controller.captureTelemetryRecording())
            assertEquals("ride", binding.controller.state.value.intent.ride?.id)
            assertFailsWith<IllegalStateException> { f.runtime.prepare() }
            f.writer.failFinish = false; f.runtime.close()
            assertEquals(listOf<String?>("ride", "ride"), f.writer.finishes)
            assertEquals(1, f.writer.closed); assertEquals(1, f.allocations)
        } finally { f.writer.failFinish = false; channel.cancel(); f.runtime.close() }
    }

    @Test fun foregroundOpportunityRetriesThroughControllerAndClearsDemandFailure() = runTest {
        val f = Fixture(this); val channel = sampleFunnelChannel(4)
        try {
            val binding = f.runtime.prepare(); runCurrent(); f.failService = true
            f.start(binding, channel); assertNotNull(binding.controller.state.value.demandFailure)
            assertTrue(f.natives.isEmpty())
            f.failService = false; assertTrue(f.opportunities.tryEmit(Unit)); runCurrent()
            assertNull(binding.controller.state.value.demandFailure)
            assertEquals(1, f.natives.single().starts); assertEquals(1, f.allocations)
            assertEquals(listOf("ride"), f.writer.begins)
        } finally { f.failService = false; channel.cancel(); f.runtime.close() }
    }

    @Test fun terminalCloseWaitsDurableFinishAndSurvivesRequestingCallerCancellation() = runTest {
        val f = Fixture(this); val channel = sampleFunnelChannel(4)
        val binding = f.runtime.prepare(); val capture = f.start(binding, channel)
        f.elapsed = 20; assertTrue(capture.processNotification(byteArrayOf(9)))
        assertTrue(channel.tryReceive().isFailure, "native recording no longer shares the dashboard queue")
        assertEquals(listOf<Double?>(9.0), f.writer.values)
        val release = CompletableDeferred<Unit>(); f.writer.finishGate = release
        val close = backgroundScope.launch { f.runtime.close() }
        try {
            runCurrent(); assertFalse(close.isCompleted); assertEquals(0, f.writer.closed)
            assertFalse(capture.processNotification(byteArrayOf(10)))
            assertEquals(listOf<String?>("ride"), f.writer.finishes)
            close.cancel(); runCurrent(); assertFalse(close.isCompleted)
            release.complete(Unit); close.join()
            assertEquals(listOf<Double?>(9.0), f.writer.values); assertEquals(1, f.writer.closed)
            assertNull(binding.controller.state.value.intent.ride)
        } finally { release.complete(Unit); channel.cancel(); close.cancelAndJoin(); f.runtime.close() }
    }
}
