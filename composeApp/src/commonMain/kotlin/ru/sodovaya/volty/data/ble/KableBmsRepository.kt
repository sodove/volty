package ru.sodovaya.volty.data.ble

import ru.sodovaya.volty.domain.model.supportsPwmEstimation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CompletableDeferred

import com.juul.kable.Peripheral
import ru.sodovaya.volty.data.bms.AntBmsProtocol
import ru.sodovaya.volty.data.bms.BegodeProtocol
import ru.sodovaya.volty.data.bms.BmsProtocol
import ru.sodovaya.volty.data.bms.ProtocolDiagnosticValues
import ru.sodovaya.volty.domain.model.DeviceFact
import ru.sodovaya.volty.domain.plausibility.RejectedFrame
import ru.sodovaya.volty.domain.model.DutySource
import ru.sodovaya.volty.data.bms.ControllerConfigSource
import ru.sodovaya.volty.data.bms.LearnedCellCountSource
import ru.sodovaya.volty.data.bms.BmsTypeDetector
import ru.sodovaya.volty.data.bms.DalyBmsProtocol
import ru.sodovaya.volty.data.bms.JbdBmsProtocol
import ru.sodovaya.volty.data.bms.JkBmsProtocol
import ru.sodovaya.volty.data.bms.TeverunProtocol
import ru.sodovaya.volty.data.bms.VeteranProtocol
import ru.sodovaya.volty.data.demo.DemoBmsSimulator
import ru.sodovaya.volty.data.history.HistoryPwmView
import ru.sodovaya.volty.data.history.HistorySocView
import ru.sodovaya.volty.data.history.historySocView
import ru.sodovaya.volty.data.history.RideTelemetryRecorder
import ru.sodovaya.volty.data.history.historyPwmView
import ru.sodovaya.volty.data.memory.SampleRingBuffer
import ru.sodovaya.volty.domain.model.BmsData
import ru.sodovaya.volty.domain.model.typedDerivedCellCount
import ru.sodovaya.volty.domain.model.BleDiagnosticRecord
import ru.sodovaya.volty.domain.model.BleDiagnosticLink
import ru.sodovaya.volty.domain.model.BleDiagnosticBatterySample
import ru.sodovaya.volty.domain.model.BleDiagnosticControllerSample
import ru.sodovaya.volty.domain.model.BmsType
import ru.sodovaya.volty.domain.model.Chemistry
import ru.sodovaya.volty.domain.model.ConnectionState
import ru.sodovaya.volty.domain.model.Controller
import ru.sodovaya.volty.domain.model.ControllerData
import ru.sodovaya.volty.domain.model.ControllerState
import ru.sodovaya.volty.domain.model.ControllerType
import ru.sodovaya.volty.domain.model.DEMO_VEHICLE_ID
import ru.sodovaya.volty.domain.model.DEMO_WHEEL_VEHICLE_ID
import ru.sodovaya.volty.domain.model.DemoProfile
import ru.sodovaya.volty.domain.model.GUEST_VEHICLE_ID_PREFIX
import ru.sodovaya.volty.domain.model.MotorConfig
import ru.sodovaya.volty.domain.model.Pack
import ru.sodovaya.volty.domain.model.PackState
import ru.sodovaya.volty.domain.model.PackTopology
import ru.sodovaya.volty.domain.model.SectionState
import ru.sodovaya.volty.domain.energy.EnergyMemory
import ru.sodovaya.volty.domain.energy.VehicleEnergyStore
import ru.sodovaya.volty.domain.energy.BegodeCurrentSettings
import ru.sodovaya.volty.domain.energy.BegodeCurrentSign
import ru.sodovaya.volty.domain.energy.BegodeCurrentStore
import ru.sodovaya.volty.domain.energy.VehicleEnergyTracker
import ru.sodovaya.volty.domain.pwm.PwmCalibration
import ru.sodovaya.volty.domain.pwm.PwmCalibrationLearner
import ru.sodovaya.volty.domain.pwm.PwmEstimator
import ru.sodovaya.volty.domain.pwm.PwmEvidence
import ru.sodovaya.volty.domain.pwm.PwmMemory
import ru.sodovaya.volty.domain.pwm.VehiclePwmStore
import ru.sodovaya.volty.domain.model.Vehicle
import ru.sodovaya.volty.domain.model.VehicleData
import ru.sodovaya.volty.domain.model.bmsTypeOrNull
import ru.sodovaya.volty.domain.model.expandedTo
import ru.sodovaya.volty.domain.model.hasControllers
import ru.sodovaya.volty.domain.model.isDemo
import ru.sodovaya.volty.domain.model.isGuest
import ru.sodovaya.volty.domain.model.primaryAddress
import ru.sodovaya.volty.domain.model.singlePackVehicle
import ru.sodovaya.volty.domain.model.vehiclesByAddress
import ru.sodovaya.volty.domain.model.withCellCount
import ru.sodovaya.volty.domain.model.yieldsBmsToHeadUnit
import ru.sodovaya.volty.domain.repository.BmsRepository
import ru.sodovaya.volty.domain.repository.BleDiagnosticsRepository
import ru.sodovaya.volty.domain.repository.CanDiscovery
import ru.sodovaya.volty.domain.repository.CanScanRefusal
import ru.sodovaya.volty.domain.repository.CanScanRefusedException
import ru.sodovaya.volty.domain.repository.DiscoveredDevice
import ru.sodovaya.volty.domain.repository.VehicleRepository
import ru.sodovaya.volty.domain.repository.NoOpRideHistoryRepository
import ru.sodovaya.volty.domain.repository.RideHistoryRepository
import ru.sodovaya.volty.domain.stats.MovingAvg
import ru.sodovaya.volty.domain.stats.MovingAverage
import ru.sodovaya.volty.domain.stats.PackAggregator
import ru.sodovaya.volty.domain.stats.VoltageSocEstimator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import ru.sodovaya.volty.domain.repository.LinkLoss
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Opt-in gate on [KableBmsRepository.forTesting] — a compile-time forcing
 * function for [ru.sodovaya.volty.data.ble.bleRepositoryTest]'s "own it
 * through the harness" contract (`BleRepositoryTest.kt`).
 *
 * [KableBmsRepository.forTesting] hands back a repository whose reconnect
 * loop (`startLinkReconnectLoop`) is `while (isActive) { attempt;
 * delay(backoff) }` — an unbounded stream of *delayed* tasks. A test that
 * builds one directly and drives it inside `runTest` does not fail: `runTest`
 * advances virtual time until every coroutine on its scheduler is idle, and
 * the loop is never idle, so the test **wedges the build** — spinning a fresh
 * connect attempt per virtual iteration until the Gradle daemon dies of an
 * OOM with no test XML written at all. That happened once already, for over
 * an hour, and cost far more than the bug it was hiding.
 *
 * Neither `@AfterTest { repo.close() }` (runs AFTER `runTest` returns, i.e.
 * after the wedge) nor a `repo.disconnect()` as the test's last line (skipped
 * the moment an assertion above it fails) actually prevents this. The only
 * fix that cannot be forgotten is making the repository unobtainable without
 * a harness that cancels its scope in a `finally` — that is
 * `bleRepositoryTest`, the sole opt-in site. Reach for that instead of
 * `forTesting` directly; that is the entire point of this annotation existing.
 */
@RequiresOptIn(
    message = "KableBmsRepository.forTesting() builds a repository whose reconnect loop is an " +
        "unbounded stream of delayed coroutines; driving it inside runTest without owning its " +
        "lifetime wedges the build (advanceUntilIdle never finds the scheduler idle, and the " +
        "Gradle daemon eventually OOMs with no test XML written) instead of failing a test. " +
        "Use bleRepositoryTest { repo -> ... } instead — it cancels the repository's scope in a " +
        "finally so the loop always stops. See BleRepositoryTest.kt.",
    level = RequiresOptIn.Level.ERROR
)
@Retention(AnnotationRetention.BINARY)
internal annotation class DelicateBmsRepositoryTestApi

@OptIn(ExperimentalUuidApi::class, ExperimentalTime::class)
class KableBmsRepository private constructor(
    private val vehicleRepository: VehicleRepository,
    private val serviceStart: () -> Unit,
    private val serviceStop: () -> Unit,
    /**
     * Coroutine context for repo-internal work. Production uses
     * [kotlinx.coroutines.Dispatchers.Default]; tests can inject a
     * [kotlinx.coroutines.test.TestDispatcher] so `runTest { advanceUntilIdle() }`
     * actually drives the reconnect / watchdog loops.
     */
    private val coroutineContext: kotlin.coroutines.CoroutineContext,
    private val rideHistoryRepository: RideHistoryRepository,
    private val bleAdapterStateProvider: BleAdapterStateProvider,
    private val historyStartup: (suspend () -> HistoryTelemetryIngress)? = null,
    private val historyShutdown: (suspend () -> Unit)? = null,
    /**
     * Where the energy model keeps what it learns per vehicle. **Null = the energy model is off**: no
     * tracker is built and snapshots are published exactly as aggregated (the default, so every existing
     * construction site and test keeps its behaviour). Koin binds the SQLDelight store.
     */
    private val energyStore: VehicleEnergyStore? = null,
    /**
     * Where the per-wheel PWM evidence and calibration live. **Null = the PWM estimator is off** (the default, so
     * every existing construction site keeps its behaviour). Koin binds the SQLDelight store.
     */
    private val pwmStore: VehiclePwmStore? = null,
    private val begodeCurrentStore: BegodeCurrentStore? = null,
    private val vehicleMemory: ru.sodovaya.volty.data.prefs.VehicleMemoryStore? = null,
) : BmsRepository, CanDiscovery, ControllerConfigSource, LearnedCellCountSource, BleDiagnosticsRepository {

    private val diagnosticBuffer = BleDiagnosticBuffer()

    @Volatile
    private var historyTelemetryIngress: HistoryTelemetryIngress? = null

    // Guarded by sessionLock, sealed before any initial connection preparation.
    private var historyTelemetryConfigurationSealed = false
    internal var beforeHistorySampleConsumeForTest: (suspend () -> Unit)? = null
    internal var beforeHistoryDisconnectForTest: (suspend () -> Unit)? = null

    private val historyStartupLock = Mutex()
    private val recordingShutdownLock = Mutex()
    @Volatile private var recordingShutdownRequested = false
    // Acknowledged phases are retained across failure; guarded by recordingShutdownLock.
    private var recordingShutdownAcknowledged = false
    private var bleShutdownAcknowledged = false
    private var recordingShutdownComplete = false
    // Accepted disconnects may own detached native sessions outside sessionLock.
    private val pendingDisconnects = mutableSetOf<AcceptedDisconnect>()

    private suspend fun sealHistoryTelemetryConfiguration() = historyStartupLock.withLock {
        currentCoroutineContext().ensureActive()
        ensureConnectionAllowed()
        if (sessionLock.withLock { historyTelemetryConfigurationSealed }) return@withLock
        // DB recovery/native preparation must never hold the BLE session mutex.
        // Failed or cancelled preparation remains retryable, with no legacy fallback.
        val prepared = historyStartup?.invoke()
        currentCoroutineContext().ensureActive()
        ensureConnectionAllowed()
        sessionLock.withLock {
            currentCoroutineContext().ensureActive()
            ensureConnectionAllowed()
            if (historyStartup != null) historyTelemetryIngress = checkNotNull(prepared)
            historyTelemetryConfigurationSealed = true
            // One immutable recorder choice across unsupported sources and reconnects.
            if (historyTelemetryIngress == null) rideTelemetryRecorder.start()
        }
    }

    private fun ensureConnectionAllowed() {
        scope.ensureActive()
        if (recordingShutdownRequested) throw kotlinx.coroutines.CancellationException("Recording runtime is shutting down")
    }

    private suspend fun prepareConnectionIntent(): Any {
        currentCoroutineContext().ensureActive()
        val intent = sessionLock.withLock {
            ensureConnectionAllowed()
            Any().also { connectionIntent = it }
        }
        sealHistoryTelemetryConfiguration()
        return intent
    }

    private suspend fun publishConnectionFailure(intent: Any, reason: String) = sessionLock.withLock {
        if (scope.isActive && !recordingShutdownRequested && connectionIntent === intent) _connectionState.value = ConnectionState.Failed(reason)
    }

    internal suspend fun sealHistoryTelemetryConfigurationForTest() = sealHistoryTelemetryConfiguration()

    /** Startup opt-in only; active attempts retain their immutable recording binding. */
    internal suspend fun configureHistoryTelemetryIngress(ingress: HistoryTelemetryIngress?) = sessionLock.withLock {
        check(historyStartup == null && !historyTelemetryConfigurationSealed && links.isEmpty() && vehicleConnection == null) { "Configure recording ingress before connecting" }
        historyTelemetryIngress = ingress
    }

    private fun makeHistoryTelemetryCapture(protocol: BmsProtocol, link: PackLink,
        ownership: SampleSessionOwnership, channel: Channel<Sample>): SessionTelemetryCapture? =
        historyTelemetryIngress?.capture(protocol, Uuid.random().toString(), link.spec, link.vehicle, ownership, channel,
            pwmView = { historyPwmViewFromActivePipeline() }, socView = { historySocViewFromActivePipeline() })

    /**
     * The live PWM estimator's evidence and latest estimate, for the history enrichment ([withHistoryEstimatedDuty]).
     * Written on the sample funnel after each publish of the ACTIVE orchestrator (and cleared when a new one is
     * built), read lock-free from the decoder's notification path; it carries its vehicle id so a reader scoped
     * to another vehicle ignores it.
     */
    @Volatile
    private var historyPwmOwned: Pair<VehicleConnection, HistoryPwmView?>? = null

    /**
     * The view belongs to the orchestrator that published it: once [vehicleConnection] moves on (a reconnect, a
     * disconnect, the demo) the pair no longer matches and nothing is read, so a superseded orchestrator's late
     * publish can never be mistaken for the active one's. True by construction, with no clear sites to forget.
     */
    private fun historyPwmViewFromActivePipeline(): HistoryPwmView? =
        historyPwmOwned?.takeIf { ownsActivePipeline(it.first) }?.second

    /**
     * The energy tracker's charge for the history enrichment ([withHistoryEstimatedSoc]), published and owned exactly
     * like [historyPwmOwned]: written after each publish of the active orchestrator, read lock-free, dead with it.
     */
    @Volatile
    private var historySocOwned: Pair<VehicleConnection, HistorySocView?>? = null

    private fun historySocViewFromActivePipeline(): HistorySocView? =
        historySocOwned?.takeIf { ownsActivePipeline(it.first) }?.second

    /** What the history enrichment would read right now (see [historySocOwned]). */
    internal fun historySocViewForTest(): HistorySocView? = historySocViewFromActivePipeline()

    private fun publishHistorySocView(orchestrator: VehicleConnection, vd: VehicleData) {
        val tracker = orchestrator.energy
        historySocOwned = orchestrator to if (tracker == null) null else historySocView(tracker.vehicleId, vd.energy)
    }

    private fun publishHistoryPwmView(orchestrator: VehicleConnection, vd: VehicleData) {
        val estimator = orchestrator.pwm
        historyPwmOwned = orchestrator to
            if (estimator == null) null else historyPwmView(estimator.vehicleId, estimator.evidence, estimator.memoryReady, vd.motion)
    }

    private suspend fun prepareHistoryForInstalledLinks(installed: List<PackLink>, vehicleId: String, vehicle: Vehicle?) {
        val ingress = historyTelemetryIngress ?: return
        // A guest has no saved vehicle. Use the same transient, address-based
        // identity as the live dashboard; this never persists a vehicle profile.
        val recordingVehicle = vehicle ?: installed.singleOrNull()?.spec?.let {
            buildGuestVehicle(it.address, it.protocolKind.toBmsType())
        }
        ingress.installNativePlan(vehicleId, installed.map { it.spec }, recordingVehicle) {
            !recordingShutdownRequested && !userInitiatedDisconnect && installed.any { planned -> links.any { it === planned } }
        }
    }

    internal suspend fun prepareInstalledHistoryForTest() {
        val installed = links
        val vehicle = installed.first().vehicle
        prepareHistoryForInstalledLinks(installed, vehicle?.id ?: GUEST_VEHICLE_ID_PREFIX + installed.first().spec.address, vehicle)
    }

    internal fun historyTelemetryCaptureForTest(protocol: BmsProtocol, address: String,
        ownership: SampleSessionOwnership): SessionTelemetryCapture? = makeHistoryTelemetryCapture(
            protocol, checkNotNull(links.find { it.spec.address == address }), ownership, checkNotNull(sampleChannel))
    private val protocolDiagnosticsByAddress = mutableMapOf<String, ProtocolDiagnosticValues>()
    /** Per-link notification rate and protocol facts, stored by the session, published with the diagnostics. */
    private class LinkStats(val framesPerSecond: Float?, val facts: List<DeviceFact>, val atEpochMillis: Long,
        val rejectedFrames: List<RejectedFrame> = emptyList())
    private val linkStatsByAddress = mutableMapOf<String, LinkStats>()
    private val retiredRings = RetiredRejectionRings()

    private fun retireStatsLocked(address: String) {
        linkStatsByAddress.remove(address)?.let { retiredRings.retire(address, it.rejectedFrames) }
    }

    private fun retireAllStatsLocked() {
        linkStatsByAddress.keys.toList().forEach { retireStatsLocked(it) }
    }
    private val diagnosticBatteriesByAddress = mutableMapOf<String, MutableMap<Int, BleDiagnosticBatterySample>>()
    private val diagnosticControllersByAddress = mutableMapOf<String, MutableMap<Int, BleDiagnosticControllerSample>>()
    override val state get() = diagnosticBuffer.state
    override fun startCapture() = diagnosticBuffer.start()
    override fun stopCapture() = diagnosticBuffer.stop()
    override fun clearCapture() = diagnosticBuffer.clear()
    override fun captureSnapshot() = diagnosticBuffer.snapshot()

    /** Legacy compatibility constructor. Production Koin uses the native runtime overload below. */
    constructor(
        vehicleRepository: VehicleRepository,
        serviceController: ru.sodovaya.volty.service.ServiceController,
        rideHistoryRepository: RideHistoryRepository,
        bleAdapterStateProvider: BleAdapterStateProvider,
    ) : this(
        vehicleRepository = vehicleRepository,
        serviceStart = { serviceController.start() },
        serviceStop = { serviceController.stop() },
        coroutineContext = Dispatchers.Default,
        rideHistoryRepository = rideHistoryRepository,
        bleAdapterStateProvider = bleAdapterStateProvider,
    )

    /** Native mode: the app owns runtime shutdown, independently of this BLE scope. */
    internal constructor(
        vehicleRepository: VehicleRepository,
        serviceController: ru.sodovaya.volty.service.ServiceController,
        rideHistoryRepository: RideHistoryRepository,
        bleAdapterStateProvider: BleAdapterStateProvider,
        historyRuntime: ru.sodovaya.volty.data.history.HistoryRecordingRuntime,
        energyStore: VehicleEnergyStore? = null,
        pwmStore: VehiclePwmStore? = null,
        begodeCurrentStore: BegodeCurrentStore? = null,
        vehicleMemory: ru.sodovaya.volty.data.prefs.VehicleMemoryStore? = null,
    ) : this(vehicleRepository, { serviceController.start() }, { serviceController.stop() },
        Dispatchers.Default, rideHistoryRepository, bleAdapterStateProvider,
        historyStartup = { historyRuntime.prepare().ingress }, historyShutdown = historyRuntime::close,
        energyStore = energyStore, pwmStore = pwmStore, begodeCurrentStore = begodeCurrentStore, vehicleMemory = vehicleMemory)

    internal companion object {
        /**
         * Buffer of the sample funnel channel. BMS links sample at 1-6 Hz and
         * the consumer resumes inline on the sender's thread (see
         * [launchSampleConsumer]), so the buffer only ever holds samples that
         * raced a concurrent drain — 64 slots absorb a burst from several
         * links hundreds of times over. In practice `trySend` can therefore
         * fail only on a CLOSED channel (a late sample from a session already
         * torn down); a genuinely full buffer would mean the consumer stopped
         * draining, and the drop is logged either way, never silent.
         */
        const val SAMPLE_FUNNEL_CAPACITY = 64

        /** The energy memory is written at most this often while connected (and once more on disconnect). */
        const val ENERGY_SAVE_INTERVAL_MS = 30_000L

        /** After a FAILED PWM save, the next prompt retry waits this long (a disconnect still tries at once). */
        const val PWM_RETRY_MS = 30_000L

        /**
         * Reason stamped on a link re-raised after the head unit it was
         * yielded to went away (Part C §5). Surfaces through the fold as the
         * Reconnecting message, so the rider is told why the app is dialling
         * the BMS directly again.
         */
        internal const val HANDOFF_RERAISE_REASON = "Head unit link dropped"

        /**
         * Reason stamped on a link re-raised because the head unit stayed
         * connected but stopped SERVING the battery (the ANT drifting out of
         * the head unit's own range, C §5). Distinct from
         * [HANDOFF_RERAISE_REASON] because the rider's situation is different
         * — the head unit is fine, the battery behind it is not — and the fold
         * shows this string.
         */
        internal const val HANDOFF_SILENT_REASON = "Head unit stopped serving the battery"

        /**
         * How long after taking a released link back a gateway must wait
         * before it may take it again — the flapping damper described on
         * [lastReRaiseAtMsByGateway].
         *
         * 60 s, chosen against the failure it damps rather than tuned: the
         * cycle needs a hosted battery reporting on roughly
         * [BleConfig.packOfflineAfterMs] (12 s) centres, so a hold-down of a
         * few times that collapses a run of blinks into at most one per
         * minute while still letting a head unit that settles down take the
         * battery on its next report.
         */
        internal const val HANDOFF_RELEASE_HOLD_DOWN_MS: Long = 60_000L

        /**
         * Distinct BLE-style address for [DEMO_CONTROLLER]. The demo pack and
         * the demo controller are two different sources on the (synthetic)
         * vehicle, so they must NOT share [DEMO_VEHICLE_ID] as their address:
         * [planLinks] requires one address to resolve to exactly one
         * [ProtocolKind], and JK (pack) + VESC (controller) at the same
         * address would throw `IllegalArgumentException` if this vehicle ever
         * reached link planning. It doesn't today (`connectDemo` bypasses the
         * orchestrator entirely and the demo vehicle is never persisted, so it
         * can never reach `connect(vehicle)`), but the model should still be
         * coherent on its own terms rather than relying on that bypass forever.
         */
        private const val DEMO_CONTROLLER_ADDRESS = "demo-controller"

        /**
         * Synthetic controller backing "Try demo" mode's motion feed (Task 12):
         * a single VESC-shaped source so the demo vehicle has a coherent
         * controller behind the ride curve, the same way it has a stored pack
         * behind the battery curve — [ru.sodovaya.volty.domain.stats.MotionAggregator]
         * / [activeMotion] see a real (if synthetic) controller rather than an
         * empty list.
         */
        private val DEMO_CONTROLLER = Controller(
            index = 0,
            label = "Demo motor",
            controllerType = ControllerType.VESC,
            address = DEMO_CONTROLLER_ADDRESS
        )

        /**
         * The synthetic vehicle that powers "Try demo" mode. Its id is
         * [DEMO_VEHICLE_ID] (see [ru.sodovaya.volty.domain.model.isDemo]) so it is
         * never confused with a saved or guest vehicle and is never persisted.
         * Carries [DEMO_CONTROLLER] alongside its single pack so the demo
         * exercises the motion path end-to-end, not just the battery one. The
         * pack and controller use distinct addresses ([DEMO_VEHICLE_ID] vs.
         * [DEMO_CONTROLLER_ADDRESS]) so the model would still pass [planLinks]
         * if it ever reached link planning — see [DEMO_CONTROLLER_ADDRESS].
         */
        val DEMO_VEHICLE: Vehicle = singlePackVehicle(
            id = DEMO_VEHICLE_ID,
            name = "Demo battery",
            iconKey = "scooter",
            bmsType = BmsType.JK_BMS,
            bmsAddress = DEMO_VEHICLE_ID,
            chemistry = Chemistry.LI_ION_NMC,
            cellCount = DemoBmsSimulator.CELL_COUNT,
            createdAt = Clock.System.now()
        ).copy(controllers = listOf(DEMO_CONTROLLER))

        /**
         * The ONE BLE address a demo wheel's controller and both its battery
         * branches sit behind.
         *
         * Unlike the demo scooter above — whose pack and controller are
         * deliberately given two addresses because a JK BMS and a VESC are two
         * devices — a Begode wheel really is one device: `BegodeProtocol`
         * decodes the branches AND the motherboard off the same notify
         * characteristic. [planLinks] therefore folds all three sources into a
         * single link, which is what a wheel physically is, and both kinds
         * resolve to [ProtocolKind.BEGODE] so nothing conflicts.
         */
        private const val DEMO_WHEEL_ADDRESS = "demo-wheel-link"

        /**
         * The synthetic Begode wheel that powers "Try demo (wheel)".
         *
         * Shaped like the real thing rather than like the demo scooter:
         *  - **one controller and two packs at one address** — the wheel's own
         *    topology, and the reason [planLinks] plans exactly ONE link for it;
         *  - **[BmsType.BEGODE] packs**, whose `reportsStateOfCharge` is false,
         *    so the SoC a rider sees comes from [VoltageSocEstimator] over the
         *    branch cells — the same object, on the same terms, as a real wheel;
         *  - **[PackTopology.PARALLEL]**, because the branches are parallel;
         *  - **[ControllerType.BEGODE]**, which is what routes it to the Ride
         *    dashboard (`homeConfigFor`) and what the DUTY alert's availability
         *    table keys on;
         *  - no `MotorConfig` anywhere: a wheel REPORTS ground speed, so there
         *    is nothing to derive it from and nothing configured to try.
         *
         * Its id is [DEMO_WHEEL_VEHICLE_ID], so [isDemo] is true and it is never
         * persisted, touched or used to prefill a saved vehicle.
         */
        val DEMO_WHEEL_VEHICLE: Vehicle = Vehicle(
            id = DEMO_WHEEL_VEHICLE_ID,
            name = "Demo wheel",
            iconKey = "unicycle",
            packs = List(DemoBmsSimulator.WHEEL_PACK_COUNT) { i ->
                Pack(
                    index = i,
                    label = "Branch ${i + 1}",
                    bmsType = BmsType.BEGODE,
                    bmsAddress = DEMO_WHEEL_ADDRESS,
                    cellCount = DemoBmsSimulator.WHEEL_CELL_COUNT
                )
            },
            controllers = listOf(
                Controller(
                    index = 0,
                    label = "Wheel",
                    controllerType = ControllerType.BEGODE,
                    address = DEMO_WHEEL_ADDRESS
                )
            ),
            topology = PackTopology.PARALLEL,
            chemistry = Chemistry.LI_ION_NMC,
            createdAt = Clock.System.now()
        )

        /** Which synthetic vehicle a [DemoProfile] brings up. */
        fun demoVehicleFor(profile: DemoProfile): Vehicle = when (profile) {
            DemoProfile.SCOOTER -> DEMO_VEHICLE
            DemoProfile.WHEEL -> DEMO_WHEEL_VEHICLE
        }

        /**
         * Test-only factory: construct with noop start/stop callbacks and a
         * test dispatcher. Used by [KableBmsRepositoryDisconnectRaceTest] to
         * avoid the platform `ServiceController` expect/actual.
         */
        @DelicateBmsRepositoryTestApi
        internal fun forTesting(
            vehicleRepository: VehicleRepository,
            serviceStart: () -> Unit,
            serviceStop: () -> Unit,
            coroutineContext: kotlin.coroutines.CoroutineContext,
            rideHistoryRepository: RideHistoryRepository = NoOpRideHistoryRepository,
            bleAdapterStateProvider: BleAdapterStateProvider = BleAdapterStateProvider { true },
            historyStartup: (suspend () -> HistoryTelemetryIngress)? = null,
            historyShutdown: (suspend () -> Unit)? = null,
            energyStore: VehicleEnergyStore? = null,
            pwmStore: VehiclePwmStore? = null,
        ): KableBmsRepository = KableBmsRepository(
            vehicleRepository = vehicleRepository,
            serviceStart = serviceStart,
            serviceStop = serviceStop,
            coroutineContext = coroutineContext,
            rideHistoryRepository = rideHistoryRepository,
            bleAdapterStateProvider = bleAdapterStateProvider,
            historyStartup = historyStartup,
            historyShutdown = historyShutdown,
            energyStore = energyStore,
            pwmStore = pwmStore,
        )
    }

    private val scope = CoroutineScope(coroutineContext + SupervisorJob())
    private val begodeCurrentSettings: StateFlow<Map<String, BegodeCurrentSettings>?>? =
        begodeCurrentStore?.settings?.retryWhen { error, _ ->
            println("[VOLTY-BLE] Begode current calibration load failed: $error")
            delay(5_000L)
            true
        }?.stateIn(scope, SharingStarted.Eagerly, null)

    private val _activeData = MutableStateFlow(BmsData())
    override val activeData: StateFlow<BmsData> = _activeData.asStateFlow()

    private val _activeVehicleData = MutableStateFlow(VehicleData())
    override val activeVehicleData: StateFlow<VehicleData> = _activeVehicleData.asStateFlow()

    private val _activeMotion = MutableStateFlow(ControllerData())
    override val activeMotion: StateFlow<ControllerData> = _activeMotion.asStateFlow()

    /**
     * Orchestrator for the currently connected vehicle. Null when nothing is
     * connected.
     *
     * Every PRODUCTION write goes through [sessionLock], and every
     * check-then-write (the identity-guarded failure cleanup) is performed
     * inside a single critical section, so a failed attempt can never null out
     * the orchestrator a concurrent attempt installed in between. [doConnect]
     * installs it, [rebuildPipelineLocked] atomically replaces it during a
     * reconnect, and [clearOrchestratorLocked], [connectDemo], and [disconnect]
     * clear it under the same lock.
     *
     * The test pipeline installers ([installSampleFunnelForTest] and
     * [installLinksForTest]) are the only unlocked replacement seam. They have
     * no production call site and run on a single-threaded test dispatcher;
     * [rebuildPipelineForTest], by contrast, deliberately takes [sessionLock]
     * so callback/rebuild races exercise the production boundary.
     *
     * [sessionLock] is a plain non-reentrant [Mutex]. The two cleanup helpers
     * have opposite locking contracts: [clearOrchestratorLocked] ASSUMES the
     * lock is already held and never takes it itself, whereas
     * [clearOrchestratorAfterFailure] takes [sessionLock] itself and must
     * therefore never be called from inside a critical section — the mutex is
     * not reentrant, so doing so hangs silently instead of throwing.
     *
     * Sample callbacks publish through the single consumer while holding
     * [sessionLock]: owner validation, submit/callback publication, alias
     * handoff decisions, ring-buffer mutation, and active-flow publication are
     * one transaction. A reconnect replacement therefore runs entirely before
     * or after an accepted old-owner sample, never through its middle.
     */
    private var vehicleConnection: VehicleConnection? = null

    private val _activeVehicle = MutableStateFlow<Vehicle?>(null)
    override val activeVehicle: StateFlow<Vehicle?> = _activeVehicle.asStateFlow()

    // Rare edges have one consumer (AlertEngine). Keep them across collector startup,
    // including a drop during the app's first connection.
    private val losses = Channel<LinkLoss>(Channel.UNLIMITED)
    override val linkLosses: Flow<LinkLoss> = losses.receiveAsFlow()
    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Idle)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    // Default 4-hour time-based cap. Holds enough history for ALL / 1h graph
    // windows regardless of per-BMS poll rate (JK ~1Hz, ANT 2Hz, etc).
    private val ringBuffer = SampleRingBuffer<BmsData> { it.timestamp }

    // Motion twin of [ringBuffer]: retains the VEHICLE-LEVEL motion aggregates
    // produced by the SAME single consumer, keyed by their own timestamp — the
    // motion mirror of `ringBuffer` holding `forActive` rather than one pack's
    // sample. Read through [motionSamples]; see the funnel's motion branch for
    // why the aggregate and not the raw contributor.
    private val motionRingBuffer = SampleRingBuffer<ControllerData> { it.timestamp }

    private val rideTelemetryRecorder = RideTelemetryRecorder(
        activeVehicle = _activeVehicle,
        connectionState = _connectionState,
        batterySamples = { window -> samples(window) },
        motionSamples = { window -> motionSamples(window) },
        history = rideHistoryRepository,
        context = coroutineContext
    )

    /** Lock guarding session swap + the userInitiatedDisconnect flag. */
    private val sessionLock = Mutex()
    private val energyStoreWriteLock = Mutex()
    private class EnergyWriteTicket(val cells: Int, val chemistry: Chemistry)
    private val pendingEnergyWrites = MutableStateFlow<Map<String, EnergyWriteTicket>>(emptyMap())

    /**
     * The links of the current connection — one [PackLink] per distinct pack
     * address, successor of the single `currentSession` / `reconnectJob`
     * pair. A single-address vehicle (every stored vehicle until sub-project
     * B) holds exactly one link and behaves as the old fields did.
     *
     * The LIST reference follows the [vehicleConnection] locking discipline:
     * every production write ([doConnect] install, [disconnect] /
     * [connectDemo] clear, [onAppResumed] resurrect) happens inside a
     * `sessionLock.withLock` block; the test seams write it unlocked under
     * the same single sanctioned exception. Reads are unlocked — the list is
     * immutable, and a coroutine holding a stale reference only ever finds
     * links whose identity guards (`links.any { it === link }`) fail closed.
     */
    @Volatile
    private var links: List<PackLink> = emptyList()

    /**
     * The alias-path handoffs of the CURRENT connection (Part C §5) — planned
     * once, beside the link list, by [planAliasHandoffs]. Empty for every
     * vehicle without a battery reachable over both a direct link and a
     * gateway head unit, which is every vehicle that existed before this
     * feature: the release/re-raise machinery below all short-circuits on
     * `isEmpty()`, so a single-BMS vehicle executes one field read and nothing
     * else.
     */
    @Volatile
    private var aliasHandoffs: List<AliasHandoff> = emptyList()

    /**
     * Links this connection has RELEASED to a head unit and owes a re-raise
     * on, keyed by the gateway whose hosted battery displaced them.
     *
     * Read from several coroutines (the sample consumer releases and detects
     * the silent-hosted case; [onLinkDrop] re-raises), so `@Volatile` for
     * publication — but publication is NOT the property that matters here.
     * `list + x` and `list - x` are read-modify-writes, and two of them
     * interleaving would either lose a release (a link disconnected with
     * nothing owing it a return) or double-raise one. Every mutation
     * therefore goes through [addYieldedLink] / [takeYieldedLinksFor], which
     * hold [yieldedLinksLock] across the read AND the write; those two are the
     * only writers in the class.
     */
    @Volatile
    private var yieldedLinks: List<YieldedLink> = emptyList()

    /**
     * Guards the read-modify-write of [yieldedLinks] and of
     * [lastReRaiseAtMsByGateway]. These helpers also run from drop/reconnect
     * coroutines, so the plain monitor keeps their non-suspending contract.
     * When both locks are needed the order is always [sessionLock] then this
     * monitor; no helper holding this monitor enters [sessionLock].
     */
    private val yieldedLinksLock = Any()

    /**
     * When each gateway last had a released link taken back off it — the one
     * field that damps handoff flapping (C §5 follow-up).
     *
     * A hosted BMS that reports once every 12-25 s sits right on
     * [BleConfig.packOfflineAfterMs]: it reports (we release the direct link),
     * goes quiet past the threshold (we take the link back), reports again (we
     * release it again), and so on. Every cycle leaves the battery on NEITHER
     * path for a moment — the direct link is down while it reconnects and the
     * hosted one has just been retired — so what the rider actually sees is the
     * battery BLINKING ABSENT, over and over, which is worse than either path
     * alone.
     *
     * So a re-raise starts a hold-down: for [HANDOFF_RELEASE_HOLD_DOWN_MS]
     * afterwards this gateway may not take the direct link again, however
     * confidently its hosted battery reports. That deliberately biases towards
     * the path we can see working. It is a DELAY, never a veto — the hold-down
     * expires on its own and the next hosted sample releases as usual, so a
     * head unit that genuinely settles down still wins the battery, just a
     * minute later. Never keyed on anything that could grow without bound: one
     * entry per gateway of the current connection, cleared with the plan.
     */
    @Volatile
    private var lastReRaiseAtMsByGateway: Map<String, Long> = emptyMap()

    /**
     * The repository's own wall clock, sharing the orchestrator's test
     * override so a test that drives staleness under virtual time drives the
     * handoff hold-down with the same hand — two clocks would let a test pass
     * against a timeline no device can produce.
     */
    private fun nowMs(): Long =
        (orchestratorClockForTest?.invoke() ?: Clock.System.now()).toEpochMilliseconds()

    /**
     * Is [gatewayAddress] still inside the hold-down a re-raise started? See
     * [lastReRaiseAtMsByGateway] for why the release is damped at all.
     */
    private fun withinReReleaseHoldDown(gatewayAddress: String): Boolean {
        val last = lastReRaiseAtMsByGateway[gatewayAddress] ?: return false
        val elapsed = nowMs() - last
        // A clock that went backwards (NTP step, a test rewinding its own
        // source) must not arm the hold-down forever: treat it as expired.
        return elapsed in 0 until HANDOFF_RELEASE_HOLD_DOWN_MS
    }

    /** Start [gatewayAddress]'s hold-down. Same monitor as [yieldedLinks]: they change together. */
    private fun noteReRaise(gatewayAddress: String) = synchronized(yieldedLinksLock) {
        lastReRaiseAtMsByGateway = lastReRaiseAtMsByGateway + (gatewayAddress to nowMs())
    }

    /**
     * Record a link as released, unless one for the same address already is.
     * Check and insert under one lock: this is the dedup that stops a burst of
     * hosted samples queueing a second `disconnectLink` behind the first, and
     * it only holds if no other coroutine can slip its own insert between the
     * two halves.
     *
     * @return true when this call is the one that released the link.
     */
    private fun addYieldedLink(link: YieldedLink): Boolean = synchronized(yieldedLinksLock) {
        if (yieldedLinks.any { it.spec.address == link.spec.address }) return false
        yieldedLinks = yieldedLinks + link
        true
    }

    /**
     * Decide which of the links owed to [gatewayAddress] may be raised right
     * now and take **exactly those** out of [yieldedLinks] — the claim step of
     * every re-raise. Atomic for the same reason [addYieldedLink] is, and it
     * doubles as the re-raise's own dedup: of two coroutines racing to bring
     * one link back (a duplicate drop report, a drop racing the silent-hosted
     * detector) exactly one gets a non-empty list and the other gets nothing
     * to do.
     *
     * **Deciding and consuming are ONE step, and that is the fix for a debt
     * that could be silently discarded.** This used to take every entry owed
     * to the gateway unconditionally and only then ask [yieldedLinksToRaise]
     * whether any of them could be installed; an entry it refused was already
     * out of [yieldedLinks] and was simply dropped. That is a live race, not a
     * theoretical one: [releaseDirectLinkIfHostedReported] launches its
     * `disconnectLink` asynchronously, so for a moment the direct link is BOTH
     * owed a re-raise and still in [links] — and "already installed" is one of
     * the three refusals. A gateway drop inside that window took the debt,
     * refused it, discarded it, and the teardown then ran with nothing owing
     * the link a return: no battery for the rest of the ride. Refusing without
     * consuming leaves the debt standing for whoever can honour it, which is
     * [settleReleaseAgainstGatewayDrop] the instant the window closes.
     *
     * The refusals that are NOT about the window (the rider disconnected, the
     * connection was swept) leave their entries in place too. That is
     * deliberate and harmless: both [disconnect] and [doConnect] clear
     * [yieldedLinks] wholesale, so nothing outlives the connection that owed
     * it.
     *
     * @param installedAddresses read by the caller INSIDE [sessionLock],
     * together with the install that follows — see [raiseYieldedLinksFor].
     */
    private fun claimYieldedLinksToRaise(
        gatewayAddress: String,
        installedAddresses: List<String>,
        userInitiated: Boolean
    ): List<YieldedLink> =
        synchronized(yieldedLinksLock) {
            val owed = yieldedLinks.filter { it.gatewayAddress == gatewayAddress }
            if (owed.isEmpty()) return@synchronized emptyList()
            val raisable = yieldedLinksToRaise(owed, installedAddresses, userInitiated)
            if (raisable.isNotEmpty()) yieldedLinks = yieldedLinks - raisable.toSet()
            raisable
        }

    /**
     * Guards every link STATUS mutation and the fold that derives the
     * vehicle's [ConnectionState] from them, so the fold never reads a
     * half-updated link and two links' concurrent transitions cannot
     * interleave their state writes. Deliberately NOT [sessionLock]: status
     * changes happen on non-suspending paths (including inside `synchronized`
     * from drop callbacks) where taking a suspending mutex is impossible, and
     * the fold never touches the session / channel fields the mutex guards.
     */
    private val linkStateLock = Any()

    /**
     * The serialisation barrier of the sample funnel: sessions enrich on their
     * own coroutine and only SEND a [Sample] here — battery ([PackSample]) or
     * motion ([MotionSample]); the single consumer launched by
     * [launchSampleConsumer] owns every shared-state mutation
     * ([VehicleConnection.submit] / [VehicleConnection.submitMotion],
     * [ringBuffer] / [motionRingBuffer], [_activeData]). One channel +
     * consumer pair per connection, installed in the same [sessionLock]
     * critical section as [vehicleConnection] so the identity-guarded failure
     * cleanup covers both, and closed wherever the orchestrator is cleared.
     * Same locking discipline — and the same single unlocked test-seam
     * exception — as the [vehicleConnection] field itself.
     */
    private var sampleChannel: Channel<Sample>? = null
    private var sampleConsumerJob: Job? = null

    /**
     * Job driving the [DemoBmsSimulator] feed in "Try demo" mode. Lives entirely
     * outside the BLE session machinery: there is no [ConnectionSession], no
     * watchdog and no reconnect loop for demo. Cancelled on [disconnect], on a
     * real [doConnect], and before starting a fresh [connectDemo].
     */
    private var demoJob: Job? = null

    /**
     * Cached (address, type) of the most recent connection attempt. [onAppResumed]
     * replays this through the same reconnect pathway the watchdog uses, which is
     * the only way to re-fire the loop for a guest connection (whose Vehicle is
     * synthetic and not reconstructable from the [ConnectionState] alone).
     */
    private data class ConnectionTarget(
        val vehicle: Vehicle?,
        val address: String,
        /** Null for a vehicle with no stored pack — see [connect]. */
        val type: BmsType?
    )
    @Volatile
    private var lastConnectionTarget: ConnectionTarget? = null

    /**
     * Flag set by [disconnect] to prevent the watchdog / state observer /
     * reconnect loop from resurrecting a connection the user explicitly
     * closed. Cleared on the next user-initiated [connect].
     *
     * Atomic-ish via [sessionLock]; readers in coroutines must also re-check
     * after any suspension point.
     */
    @Volatile
    private var userInitiatedDisconnect: Boolean = false

    /** Exact global intent; mutated with sessionLock, read by history retirement predicates. */
    @Volatile
    private var connectionIntent: Any = Any()

    /** Guarded by [advertisementCacheLock]: written from the scan flow on
     *  Dispatchers.Default, read from connect paths on arbitrary coroutines. */
    private val advertisementCacheLock = Any()
    private val advertisementCache = mutableMapOf<String, com.juul.kable.Advertisement>()

    private fun cacheAdvertisement(id: String, ad: com.juul.kable.Advertisement) {
        synchronized(advertisementCacheLock) { advertisementCache[id] = ad }
    }

    private fun cachedAdvertisement(id: String): com.juul.kable.Advertisement? =
        synchronized(advertisementCacheLock) { advertisementCache[id] }

    init {
        scope.launch {
            vehicleRepository.vehicles.collect { list ->
                val current = _activeVehicle.value
                val updated = current?.let { c -> list.firstOrNull { it.id == c.id } }
                if (current != null && updated != null && updated != current) {
                    _activeVehicle.value = updated
                }
                refreshEnergyVehicle(list)
                refreshPwmVehicle(list)
                reconcilePwmThresholds(list)
            }
        }
        scope.launch {
            _activeData.collect { data -> maybePersistCellCount(data) }
        }
        scope.launch {
            _activeVehicleData.collect { vd -> maybePersistPacks(vd) }
        }
    }

    // ----- Cell-count auto-fill -----

    /**
     * Consecutive samples with an identical cell count required before we
     * trust it. Multi-frame protocols emit partial lists mid-cycle (Daly
     * streams 3 cells per 0x95 frame), so a single sample can undercount.
     */
    private val cellCountStableSamples = 3

    private var observedCellCount = 0
    private var observedCellCountStreak = 0
    private var lastPersistedCellCount: Pair<String, Int>? = null

    /**
     * The live protocol instance handling the vehicle's PRIMARY pack (global
     * index 0) for the current connection, or null when none is wired (no
     * pack, or the orchestrator has not been built yet). Set inside
     * [createProtocol] the moment a link claiming global pack 0 builds its
     * protocol — production ([connectLinkAttempt]) and the test seams that
     * share that factory ([installLinksForTest], [createProtocolForTest],
     * [linkSampleFunnelsForTest]) alike — and directly by
     * [installProtocolPipelineForTest] for the single-link seam that never
     * builds a [LinkSpec] at all. Cleared on terminal teardown, demo takeover,
     * and failed-pipeline cleanup so a stale reference cannot answer for a new
     * connection. A reconnect's [rebuildPipelineLocked] reset is the deliberate
     * exception: [connectLinkAttempt] has just created and captured the fresh
     * protocol before rebuilding the orchestrator, so that reset must preserve
     * it.
     *
     * **Why this exists at all (Task 3's post-review redesign).** The first
     * version of this gate tried to recompute a completeness ratio from
     * [BmsData] alone (`cellVoltages.sum()` against `voltage`) — and that is
     * unsound at THIS call site specifically: [BegodeProtocol.branchVoltage]
     * already substitutes the cell sum into the published `voltage` once the
     * sum clears its own LOOSE 90 % cutoff, so a ratio recomputed here from
     * the published sample reduces to that same loose cutoff no matter what
     * threshold the recomputation uses — a stuck 36-of-40 branch (ratio
     * 0.9076, comfortably above 90 %) passes ANY one-sided ratio test built on
     * the published sample, while [BegodeProtocol.derivedCellCount] correctly
     * refuses it against the RAW, un-substituted frame field it holds
     * internally. There is no way to reach that raw field from a published
     * [BmsData] — so the fix is to ask the object that still has it.
     */
    @Volatile
    private var primaryPackProtocol: BmsProtocol? = null

    /** Current connection's controller-indexed setup accessors. */
    private val controllerConfigLock = Any()
    private var controllerConfigSources: Map<Int, Pair<ControllerConfigSource, Int>> = emptyMap()

    override val controllerConfigCount: Int
        get() = synchronized(controllerConfigLock) {
            controllerConfigSources.keys.maxOrNull()?.plus(1) ?: 0
        }

    override fun latestControllerConfig(controllerIndex: Int): ru.sodovaya.volty.data.bms.vesc.VescSetupConfig? {
        val (source, localIndex) = synchronized(controllerConfigLock) {
            controllerConfigSources[controllerIndex]
        } ?: return null
        return source.latestControllerConfig(localIndex)
    }

    /** See [LearnedCellCountSource]: the primary pack's Begode decoder, else null. */
    override fun learnedCellCount(): Int? = (primaryPackProtocol as? BegodeProtocol)?.derivedCellCount()

    private fun clearControllerConfigSources() = synchronized(controllerConfigLock) {
        controllerConfigSources = emptyMap()
    }

    /**
     * The profile's cell count is an auto-filled cache of live telemetry, not
     * user input: once a candidate is CONFIRMED, write it back to the saved
     * vehicle so the UI can show "16s" before the first sample arrives on
     * later connects. Guests and demo are transient and never persisted.
     *
     * **Two different notions of "confirmed", by protocol (Task 3).**
     *  - **Begode** ([primaryPackProtocol] is one): ask the decoder. Only
     *    [BegodeProtocol.derivedCellCount] has ever seen the RAW,
     *    un-substituted 0x01 frame field a completeness ratio needs — see
     *    [primaryPackProtocol]'s KDoc for why nothing computed one layer up
     *    from a published [BmsData] can reproduce that judgement. No
     *    stability streak either: the decoder's own confirmation is a
     *    single-shot, per-connection latch (`updateDerivedCellCount`), not
     *    something this repository needs to re-derive by sampling it
     *    repeatedly.
     *  - **Every other BMS type:** the ORIGINAL rule — three consecutive
     *    samples with an identical cell-list size. Restored verbatim rather
     *    than gated by any ratio: a band measured on one Begode capture has
     *    no evidence behind it for a Daly (whose 0.1 V/LSB total-voltage
     *    field is 0.76 % of a 13.2 V 4S pack — quantisation plus a
     *    charge-time offset could block that pack's auto-fill permanently).
     *    A silent regression on hardware nobody here owns is worse than the
     *    defect this task exists to fix.
     */
    private suspend fun maybePersistCellCount(data: BmsData) {
        if (!data.isConnected) {
            observedCellCountStreak = 0
            return
        }
        val n = confirmedCellCount(data) ?: return
        val vehicle = _activeVehicle.value ?: return
        if (vehicle.isGuest || vehicle.isDemo) return
        // packs.firstOrNull(), not the `Vehicle.cellCount` shim: that is
        // `packs.first()` and THROWS on a zero-pack (controller-only) vehicle.
        // This runs inside the _activeData collector on the repo's
        // SupervisorJob scope with no exception handler, so a throw here is
        // app-fatal on Android. Unreachable only by accident today (a derived
        // VESC pack carries no cells, so a non-Begode candidate of 0 already
        // short-circuits in [confirmedCellCount]) — exactly the kind of
        // accident a later protocol change would undo.
        val primaryPack = vehicle.packs.firstOrNull()
        if (primaryPack != null && vehicle.packs.all { pack ->
                pack.bmsAddress != primaryPack.bmsAddress || pack.cellCount == n
            }
        ) return
        if (lastPersistedCellCount == vehicle.id to n) return
        lastPersistedCellCount = vehicle.id to n
        println("[VOLTY-BLE] cell count auto-fill: ${vehicle.name} -> ${n}s")
        vehicleRepository.upsert(vehicle.withCellCount(n))
    }

    /**
     * The confirmed candidate cell count for the primary pack, or null when
     * nothing has confirmed one yet — see [maybePersistCellCount]'s KDoc for
     * the two different routes to "confirmed" this dispatches between.
     */
    private fun confirmedCellCount(data: BmsData): Int? {
        val begode = primaryPackProtocol as? BegodeProtocol
        if (begode != null) return begode.derivedCellCount()

        val candidate = primaryPackCellCount() ?: data.cellVoltages.size
        if (candidate == 0) {
            observedCellCountStreak = 0
            return null
        }
        if (candidate == observedCellCount) {
            observedCellCountStreak++
        } else {
            observedCellCount = candidate
            observedCellCountStreak = 1
        }
        return candidate.takeIf { observedCellCountStreak >= cellCountStableSamples }
    }

    /**
     * Cell count of the PRIMARY pack, or null when the orchestrator has not
     * published one yet (then [confirmedCellCount] falls back to the sample
     * it was handed).
     *
     * [Vehicle.cellCount] describes one pack, but [_activeData] carries the
     * vehicle-level AGGREGATE, whose `cellVoltages` is the union of every
     * online pack — 80 values for a two-branch Begode. Persisting that would
     * store a 40S wheel as "80s".
     *
     * INVARIANT: [_activeVehicleData] is assumed to describe the SAME
     * connection as [_activeVehicle], which [maybePersistCellCount] persists
     * into — nothing here checks it. The guarantee is [doConnect]'s teardown
     * ordering (previous session torn down under [sessionLock] before the
     * new vehicle identity is written); the device-switch branch resets
     * [_activeData] and the ring buffer but leaves [_activeVehicleData]
     * alone, so the safety rests entirely on that ordering. A violation
     * would persist one vehicle's branch cell count into another's profile.
     */
    private fun primaryPackCellCount(): Int? =
        _activeVehicleData.value.packs
            .firstOrNull()
            ?.takeIf { it.isOnline }
            ?.data?.cellVoltages?.size
            ?.takeIf { it > 0 }

    override fun scanAll(): Flow<DiscoveredDevice> = flow {
        val unavailableReason = bleUnavailableReason(
            bleAvailability(bleAdapterStateProvider.isBluetoothEnabled())
        )
        if (unavailableReason != null) {
            publishScanState(ConnectionState.Failed(unavailableReason))
            println("[VOLTY-BLE] scan skipped: $unavailableReason")
            return@flow
        }

        // Keyed by EVERY address each vehicle can be recognised by — the same
        // index the Scanning and Picker screens use, see [vehiclesByAddress].
        // The primary pack alone is not enough: a controller-only vehicle
        // (legal since Part A) has no pack address at all, and a vehicle with
        // both sources was invisible whenever its controller was the thing
        // advertising.
        val knownAddresses: Map<String, Vehicle> =
            vehiclesByAddress(vehicleRepository.vehicles.first())
        val rememberedTypes = vehicleRepository.deviceTypeMemories.first()
        publishScanState(ConnectionState.Scanning)
        try {
            val scanner = nonBlockingBleScanner()
            scanner.advertisements.collect { ad ->
                val name = ad.name
                val serviceList = ad.uuids.map { it.toString().lowercase() }
                // May be null: the picker now lists every device and lets the user
                // pick the type manually, so we no longer drop unrecognized ads.
                val type = BmsTypeDetector.detect(name = name, serviceUuids = serviceList)
                val controllerType = BmsTypeDetector.detectController(name = name, serviceUuids = serviceList)
                val id = ad.identifier.toString()
                val knownVehicle = knownAddresses[id]
                val resolved = resolveDeviceTypes(
                    address = id,
                    knownVehicle = knownVehicle,
                    rememberedType = rememberedTypes[id],
                    detectedBmsType = type,
                    detectedControllerType = controllerType
                )
                cacheAdvertisement(id, ad)
                emit(
                    DiscoveredDevice(
                        address = id,
                        name = name,
                        rssi = ad.rssi,
                        bmsType = resolved.bmsType,
                        controllerType = resolved.controllerType,
                        typeProvenance = resolved.provenance,
                        knownVehicle = knownVehicle
                    )
                )
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val reason = readableBleFailureReason(e)
            publishScanState(ConnectionState.Failed(reason))
            println("[VOLTY-BLE] scan stopped: $reason")
        }
    }.flowOn(Dispatchers.Default)

    // The picker may scan while a vehicle connects or while its links are live.
    // Retraction: preserving the link state only at scan start still allowed
    // scan failures to hide the live tabs and blind the Connected watchdog.
    private fun publishScanState(scanState: ConnectionState) {
        _connectionState.update { current ->
            when (current) {
                is ConnectionState.Connected,
                is ConnectionState.Connecting,
                is ConnectionState.Reconnecting -> current
                else -> scanState
            }
        }
    }

    override suspend fun connect(vehicle: Vehicle): Result<Unit> {
        // Retraction: guests used to be exclusively BMS-shaped. Controller guests must
        // keep their full topology, including a Begode's battery on the same address.
        if (vehicle.isGuest && vehicle.controllers.isEmpty()) {
            val guestPackType = vehicle.bmsTypeOrNull
                ?: error(
                    "guest vehicle ${vehicle.id} has zero packs — connectGuest() " +
                        "needs a pack template, and buildGuestVehicle() always " +
                        "supplies one, so this guest was built by something else"
                )
            return connectGuest(vehicle.primaryAddress, guestPackType)
        }
        // primaryAddress / packs.firstOrNull(), NOT the bmsAddress / bmsType
        // shims: both are `packs.first()` and a controller-only vehicle (a
        // VESC whose battery is derived at runtime) legally stores ZERO packs
        // since Part A — the shims THROW on it before a single link is
        // planned. The links themselves are planned from the VEHICLE (packs
        // AND controllers, see [effectiveLinkSpecs]), so [address] is only
        // this connection's identity and [type] only the guest fallback's
        // pack template — null when there is no stored pack to describe.
        return doConnect(vehicle.primaryAddress, vehicle.packs.firstOrNull()?.bmsType, vehicle)
    }

    override suspend fun connectGuest(address: String, type: BmsType): Result<Unit> =
        doConnect(address, type, vehicle = buildGuestVehicle(address, type))

    override suspend fun connectDemo(profile: DemoProfile): Result<Unit> {
        val intent = try { prepareConnectionIntent() }
        catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (error: Exception) { return Result.failure(error) }
        println("[VOLTY-BLE] connectDemo: starting simulated session (profile=$profile)")
        val demoVehicle = demoVehicleFor(profile)
        return try {
            // Detach under the lock, then join outside: session callbacks/queued
            // history must be able to acquire sessionLock while teardown waits.
            val (outgoingHistory, releaseBleService) = sessionLock.withLock {
                ensureConnectionAllowed()
                if (connectionIntent !== intent) return Result.failure(IllegalStateException("Connection request superseded"))
                val outgoing = links.mapNotNull { it.session }
                userInitiatedDisconnect = false
                for (l in links) {
                    l.session = null
                    l.reconnectJob?.cancel()
                    l.reconnectJob = null
                }
                links = emptyList()
                // No links, no handoff: a demo session has no BLE contention
                // to resolve, and a stale plan would outlive the connection it
                // was made for.
                aliasHandoffs = emptyList()
                yieldedLinks = emptyList()
                // The hold-down belongs to the plan it damps: carried into a new
                // connection it would refuse that connection's FIRST release.
                lastReRaiseAtMsByGateway = emptyMap()
                demoJob?.cancel()
                demoJob = null
                // Demo bypasses the orchestrator entirely — the simulator
                // feeds _activeData directly and has no BLE lines to route.
                // Reset the vehicle-level flow together with the orchestrator so
                // a previous real connection's packs are not left published
                // while the demo runs. disconnect() reaches the same end state
                // by a different route — it clears the flow outside any lock and
                // takes sessionLock separately for the orchestrator, because it
                // must not hold the lock across tearDown(). Here both writes fit
                // in the one critical section this method already holds.
                vehicleConnection = null
                _activeVehicleData.value = VehicleData()
                primaryPackProtocol = null // see disconnect()'s note on this line
                clearControllerConfigSources()
                // Reset the motion flow alongside the vehicle-level one so a
                // prior connection's motion does not linger before the demo's
                // own ride curve (Task 12) starts publishing its own.
                _activeMotion.value = ControllerData()
                // No orchestrator, no funnel: close any previous connection's
                // channel so its consumer ends with it.
                closeSampleFunnelLocked()
                // No real link to resurrect on resume — there is no
                // ConnectionSession behind a demo connection.
                lastConnectionTarget = null
                outgoing to (_activeVehicle.value?.isDemo == false)
            }
            tearDownRemovedSessionsWithHistory(outgoingHistory)
            currentCoroutineContext().ensureActive()
            synchronized(linkStateLock) {
                protocolDiagnosticsByAddress.clear()
                retireAllStatsLocked()
                diagnosticBatteriesByAddress.clear()
                diagnosticControllersByAddress.clear()
            }
            publishActiveDiagnosticLinks()
            sessionLock.withLock {
                ensureConnectionAllowed()
                if (connectionIntent !== intent) return Result.failure(IllegalStateException("Connection request superseded"))
                _activeVehicle.value = demoVehicle
            }
            historyTelemetryIngress?.installNativePlan(demoVehicle.id, emptyList(), demoVehicle) {
                scope.isActive && !recordingShutdownRequested && connectionIntent === intent && !userInitiatedDisconnect && _activeVehicle.value === demoVehicle
            }
            sessionLock.withLock {
                ensureConnectionAllowed()
                if (connectionIntent !== intent) return Result.failure(IllegalStateException("Connection request superseded"))
                ringBuffer.clear()
                motionRingBuffer.clear()
                _connectionState.value = ConnectionState.Connected(demoVehicle)
                // Retraction: demo used to start the connected-device foreground
                // service for a fuller preview. A permission-free simulator must
                // not acquire physical monitoring's native service demand. Release
                // an outgoing real BLE demand; recording/location retain their own.
                if (releaseBleService) serviceStop()
                demoJob = scope.launch {
                    DemoBmsSimulator(profile = profile).run { tick ->
                        // One PackState per pack of the demo vehicle, positionally
                        // against the simulator's own per-pack samples — a scooter
                        // has one, a wheel has its two parallel branches.
                        //
                        // VoltageSocEstimator is applied here for the same reason
                        // the real path applies it in the sample funnel: it is the
                        // one place holding both a sample and the vehicle it
                        // belongs to. It is an IDENTITY for the scooter's JK packs
                        // (reportsStateOfCharge = true) and the whole fuel gauge for
                        // the wheel's Begode branches, which report none — exactly
                        // as on hardware.
                        val packStates = demoVehicle.packs.mapIndexed { i, pack ->
                            val sample = tick.packs[i]
                            PackState(
                                pack = pack,
                                data = VoltageSocEstimator.withEstimatedSoc(sample, demoVehicle, pack.index),
                                isOnline = true,
                                lastSeenAt = sample.timestamp
                            )
                        }
                        // Mirrors VehicleConnection.snapshot()'s battery half via the
                        // same PackAggregator a real connection uses — an identity
                        // transform for a one-pack vehicle, and the real parallel fold
                        // (average voltage, summed current) for the wheel's two
                        // branches. Keeping the demo on the one true path rather than
                        // on a bespoke shortcut is what makes the wheel demo's numbers
                        // the numbers a real wheel would produce.
                        val demoBattery = PackAggregator.build(packStates, demoVehicle.topology)
                        ringBuffer.push(demoBattery.aggregate)
                        _activeData.value = demoBattery.aggregate
                        // Motion twin of the two lines above: demo bypasses the
                        // orchestrator entirely (no VehicleConnection, no funnel),
                        // so the ride curve is fed straight into the SAME flows a
                        // real connection's onVehicleData hook would publish —
                        // activeMotion directly, and the motion ring buffer /
                        // vehicle-level snapshot alongside it. The demo vehicle
                        // carries a controller, so this controller state is coherent
                        // with the vehicle it is published under.
                        val motion = tick.motion
                        motionRingBuffer.push(motion)
                        _activeMotion.value = motion
                        // Battery twin of the same idea: without this, packs/aggregate
                        // stay at VehicleData()'s all-zero default for the whole demo
                        // session (only _activeData — the Battery tab's own flow — saw
                        // the sample), so the Ride dashboard's BATTERY tile (which reads
                        // activeVehicleData.aggregate, not activeData) would be stuck
                        // at "0% / 0.0V" forever instead of tracking the demo's SoC
                        // curve.
                        _activeVehicleData.value = _activeVehicleData.value.copy(
                            packs = demoBattery.packs,
                            aggregate = demoBattery.aggregate,
                            topology = demoBattery.topology,
                            isPartial = demoBattery.isPartial,
                            controllers = demoVehicle.controllers.map {
                                ControllerState(controller = it, data = motion, isOnline = true)
                            },
                            motion = motion,
                            motionPartial = false
                        )
                    }
                }
            }
            Result.success(Unit)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            publishConnectionFailure(intent, e.message ?: "Demo failed")
            Result.failure(e)
        }
    }

    /**
     * Build a transient [Vehicle] that powers the dashboard pill / charge bars
     * for an ad-hoc (guest) connection. The id uses [GUEST_VEHICLE_ID_PREFIX]
     * as a sentinel — see [isGuest] — and the entity is never written to the
     * saved-vehicle store.
     */
    private fun buildGuestVehicle(address: String, type: BmsType): Vehicle {
        val advName = cachedAdvertisement(address)?.name?.takeIf { it.isNotBlank() }
        return singlePackVehicle(
            id = "$GUEST_VEHICLE_ID_PREFIX$address",
            name = advName ?: "Guest BMS",
            iconKey = "battery",
            bmsType = type,
            bmsAddress = address,
            chemistry = Chemistry.LI_ION_NMC,
            createdAt = Clock.System.now()
        )
    }

    /**
     * The pack list the orchestrator is built from: the vehicle's own packs,
     * grown to [protocolPackCount] slots when the protocol knows about more
     * batteries than the stored profile does.
     *
     * A Begode wheel is two parallel branches multiplexed over ONE BLE link and
     * its [BmsProtocol.packCount] is 2, but the vehicle was created as a
     * single-pack profile. Without this, slot 1 does not exist, `submit(1, ...)`
     * hits [VehicleConnection]'s unknown-index path and the second branch's
     * samples are silently dropped — which does not look like a missing pack in
     * the UI, it looks like HALF the wheel's current and power (parallel,
     * near-identical branches make the voltage and cells look fine).
     *
     * Sized once, at construction time, on purpose: [VehicleConnection] is not
     * thread-safe by design and the sample funnel calls into it from the
     * session's own coroutine, so resizing or rebuilding it mid-session would
     * race with the samples flowing through it.
     */
    private fun connectionPacks(
        vehicle: Vehicle?,
        address: String,
        type: BmsType,
        protocolPackCount: Int
    ): List<Pack> = storedPacks(vehicle, address, type).expandedTo(protocolPackCount)

    /**
     * The packs the profile actually knows about — the vehicle's own list, or
     * a single default slot for a guest. These are published from the first
     * snapshot; the slots [connectionPacks] synthesises beyond them are handed
     * to [VehicleConnection] as LATENT and appear only once they report, so a
     * Begode without a smart BMS (which never fills its second branch) shows
     * one pack instead of a permanently-offline phantom "Pack 2".
     *
     * [type] is the fallback slot's BMS type and may be null: a controller-only
     * vehicle names no BMS at all. Such a vehicle gets NO fallback slot — a
     * fabricated pack would sit at the controller's own address and
     * [planLinks] would then reject the vehicle outright ("conflicting
     * protocol kinds"), since a BMS type can never resolve to a controller
     * kind. Its battery, when the controller derives one, arrives as a derived
     * slot from [planLinkPacks] instead.
     */
    private fun storedPacks(vehicle: Vehicle?, address: String, type: BmsType?): List<Pack> {
        val stored = vehicle?.packs.orEmpty()
        if (stored.isNotEmpty()) return stored
        if (vehicle?.hasControllers == true || type == null) return emptyList()
        return listOf(Pack(index = 0, label = "Battery", bmsType = type, bmsAddress = address))
    }

    // ----- Discovered-pack auto-fill -----

    /** Vehicle id whose extended pack list was already written back. */
    private var lastPersistedPackVehicleId: String? = null

    /**
     * Sibling of [maybePersistCellCount] for the pack list: once a pack the
     * protocol invented has actually produced data, write the extended list
     * back into the saved vehicle so the profile matches the battery on later
     * launches (and the pack cards keep their names).
     *
     * Same terms as the cell-count auto-fill: proof before writing (there, a
     * stable count over consecutive samples; here, the extra pack reporting —
     * a slot that never comes online is a guess and must not reach the
     * database), never for guests or demo, and never a rewrite of what is
     * already stored.
     *
     * INVARIANT: [vd] (from [_activeVehicleData]) is assumed to describe the
     * SAME connection as [_activeVehicle] — nothing here checks it. The
     * guarantee is [doConnect]'s teardown ordering: the previous session is
     * torn down under [sessionLock] BEFORE the new vehicle identity is
     * written, so a snapshot from the old orchestrator can no longer arrive
     * once [_activeVehicle] has moved on. Note the device-switch branch in
     * [doConnect] resets [_activeData] and the ring buffer but deliberately
     * leaves [_activeVehicleData] alone, so this safety rests entirely on
     * that ordering. If it is ever violated, this method appends one
     * vehicle's discovered pack to ANOTHER vehicle's saved profile.
     */
    private suspend fun maybePersistPacks(vd: VehicleData) {
        val discovered = vd.packs
        if (discovered.isEmpty()) return
        val vehicle = _activeVehicle.value ?: return
        if (vehicle.isGuest || vehicle.isDemo) return
        if (discovered.size <= vehicle.packs.size) return
        // Only the slots this vehicle does not know about need proving; the
        // stored ones are user configuration and may legitimately be offline.
        //
        // A slot only counts as DISCOVERED HARDWARE when it sits behind a link
        // the profile already names a pack on — which is exactly what
        // [expandedTo] synthesises, and what this auto-fill has always meant.
        // A slot behind a CONTROLLER link (a VESC's derived battery, see
        // [planLinkPacks]) is computed from the controller's own telemetry,
        // not a battery the profile is missing: persisting it would store a
        // pack at the controller's address whose BmsType can never resolve to
        // the controller's protocol kind, and the NEXT connect's [planLinks]
        // would reject the vehicle outright.
        val extraSlots = discovered.drop(vehicle.packs.size)
            .filter { slot -> vehicle.packs.any { it.bmsAddress == slot.pack.bmsAddress } }
        if (extraSlots.isEmpty()) return
        if (extraSlots.any { !it.isOnline }) return
        if (lastPersistedPackVehicleId == vehicle.id) return
        lastPersistedPackVehicleId = vehicle.id
        // Only APPEND the newly discovered slots. The vehicle's own packs are
        // user configuration plus the cell-count auto-fill, both of which can
        // have changed since the orchestrator was built — taking the
        // orchestrator's copies wholesale would silently revert them.
        val packs = vehicle.packs + extraSlots.map { it.pack }
        println("[VOLTY-BLE] pack auto-fill: ${vehicle.name} -> ${packs.size} packs")
        vehicleRepository.upsert(vehicle.copy(packs = packs))
    }

    /**
     * The orchestrator plus the per-sample funnel [doConnect] wires into a
     * [ConnectionSession]. Built as one unit so the funnel, the channel and
     * the orchestrator are guaranteed to agree on the pack list.
     */
    private class SamplePipeline(
        val orchestrator: VehicleConnection,
        val channel: Channel<Sample>,
        val onSample: (packIndex: Int, sample: BmsData, sections: List<SectionState>) -> Unit
    )

    /**
     * Build the orchestrator, the funnel channel and the onSample enrichment
     * stage for one connection attempt. Shared between [doConnect] and the
     * test seam [installSampleFunnelForTest], so tests exercise the exact
     * production wiring rather than a copy that can drift.
     *
     * [localToGlobal] translates the session's LOCAL pack index (0-based
     * within its own protocol) to the vehicle-global index the orchestrator
     * is keyed by. With a single link the two are identical — the default —
     * so this is only the seam the multi-link fan-out will populate from its
     * [LinkSpec.globalPackIndex].
     */
    private fun buildSamplePipeline(
        vehicle: Vehicle?,
        address: String,
        type: BmsType?,
        protocol: BmsProtocol,
        localToGlobal: (localIndex: Int) -> Int = { it }
    ): SamplePipeline {
        val orchestrator = buildOrchestrator(vehicle, address, type)
        val channel = sampleFunnelChannel()
        val onSample = makeLinkOnSample(
            protocol = protocol,
            socVehicle = socVehicleFor(vehicle, address, type),
            channel = channel,
            localToGlobal = localToGlobal
        )
        return SamplePipeline(orchestrator, channel, onSample)
    }

    /**
     * The vehicle's pack list expanded PER LINK: each distinct address's
     * stored packs grown to that link's protocol [BmsProtocol.packCount]
     * (a Begode link owns two branch slots, an ANT link one). For a
     * single-address vehicle this is exactly the old
     * `stored.expandedTo(protocol.packCount)`.
     *
     * Includes the DERIVED slot of a controller link that backs a battery of
     * its own — see [planLinkPacks], which is where both this and
     * [effectiveLinkSpecs] come from.
     *
     * Known limit, still deliberate: [expandedTo] synthesises global indices
     * after the LINK's own highest index, which is collision-free while
     * multi-address vehicles only combine single-pack-protocol links (no way
     * to CREATE anything else exists yet). Derived slots do not share that
     * limit — [planLinkPacks] numbers them after every expanded index.
     */
    private fun expandedVehiclePacks(vehicle: Vehicle?, address: String, type: BmsType?): List<Pack> =
        planLinkPacks(vehicle, address, type).flatMap { it.packs }.sortedBy { it.index }

    /**
     * The link plan for one connection, with each link's owned indices grown
     * to its protocol's pack count — [planLinks] only sees the STORED packs,
     * but a Begode session speaks local indices up to packCount - 1, so the
     * link must own the synthesised branch slots too or
     * [LinkSpec.globalPackIndex] could not translate them. The controllers a
     * link owns come straight from [planLinks] — this is what makes
     * [ConnectionSession.onMotionSample] fire at all.
     *
     * Each surviving slot keeps the [OwnedSource] [planLinks] built for it,
     * matched BY GLOBAL INDEX rather than by position. Rebuilding them as a
     * bare `OwnedSource(index)` — as this did until Part C — silently discarded
     * `canId` and `kind`. That was invisible while no pack could carry either,
     * but a gateway's HOSTED battery is exactly such a source: stripped of its
     * `kind = VESC_BMS` tag it is indistinguishable from a controller-derived
     * slot, and [LinkSpec.isGatewayLink] would then answer differently here
     * than it does inside [planLinkPacks] — the protocol that SIZES the pack
     * list and the protocol the session speaks would disagree. Slots that
     * [expandedTo] / the derived-slot pass synthesised have no planned
     * counterpart and stay untagged, which is exactly what they are.
     */
    private fun effectiveLinkSpecs(vehicle: Vehicle?, address: String, type: BmsType?): List<LinkSpec> =
        planLinkPacks(vehicle, address, type).map { (spec, packs) ->
            val planned = spec.ownedPacks.associateBy { it.globalIndex }
            spec.copy(ownedPacks = packs.map { planned[it.index] ?: OwnedSource(it.index) })
        }

    /**
     * The alias-path handoffs this connection should honour (C §5): the pure
     * [planAliasHandoffs] applied to the link plan, gated by the vehicle's own
     * **"yield BMS to head unit while riding"** toggle.
     *
     * An explicit opt-out ([Vehicle.yieldsBmsToHeadUnit] false) plans nothing
     * at all, so the toggle switches off the mechanism rather than merely its
     * last step — there is no released link to re-raise, no marked-offline
     * pack, nothing. Unset is ON: see [Vehicle.yieldBmsToHeadUnit] for why the
     * default can be stated unconditionally here.
     *
     * Planned from the EXPANDED pack list, the same one the orchestrator is
     * sized from, so a handoff's pack indices are the vehicle-global indices
     * [VehicleConnection] is keyed by — not the stored profile's, which can be
     * a shorter list.
     */
    private fun planHandoffs(vehicle: Vehicle?, address: String, type: BmsType?): List<AliasHandoff> {
        if (vehicle == null || !vehicle.yieldsBmsToHeadUnit) return emptyList()
        return planAliasHandoffs(
            specs = effectiveLinkSpecs(vehicle, address, type),
            packs = expandedVehiclePacks(vehicle, address, type)
        )
    }

    /** One link's spec paired with the pack slots it is responsible for. */
    private data class LinkPacks(val spec: LinkSpec, val packs: List<Pack>)

    /**
     * THE single source of truth for "which links does this vehicle have and
     * which pack slots does each own" — [expandedVehiclePacks] and
     * [effectiveLinkSpecs] are both projections of it, so the orchestrator's
     * slots and the links' index translation can never drift apart.
     *
     * Planning runs over the vehicle's packs AND its controllers, so a
     * controller shares its address's link with the packs behind it (a Begode
     * multiplexes both over one address) or raises its own (a VESC beside a
     * separate BMS).
     *
     * Two passes, because pack indices are vehicle-global and must stay unique:
     *  1. every link that owns STORED packs grows them to its protocol's
     *     [BmsProtocol.packCount] — bit-for-bit the pre-controller behaviour;
     *  2. a link with NO stored pack behind it but whose protocol still backs
     *     one (a VESC with `providesDerivedBattery`) gets freshly numbered
     *     DERIVED slots, allocated after every index pass 1 produced so they
     *     can never collide with an [expandedTo] slot. They reach
     *     [VehicleConnection] as latent slots and materialise on their first
     *     sample, exactly like a Begode's second branch.
     */
    private fun planLinkPacks(vehicle: Vehicle?, address: String, type: BmsType?): List<LinkPacks> {
        val stored = storedPacks(vehicle, address, type)
        val specs = planLinks(stored, vehicle?.controllers ?: emptyList())
        // Retraction: this used to allocate buildProtocol just to read a count.
        // Pure configuration now supplies the same count without constructing
        // a throwaway decoder or touching primaryPackProtocol's live owner.
        val counts = specs.map { nativeDecoderPlan(it, vehicle).packCount }
        val sized = specs.mapIndexed { i, spec ->
            LinkPacks(
                spec = spec,
                packs = stored.filter { it.bmsAddress == spec.address }
                    .sortedBy { it.index }
                    .expandedTo(counts[i])
            )
        }
        // The series count the rider typed for the controller-provided battery: the synthesised slot has
        // no Pack row to hold one. It outranks the count a wheel learns from its own frames (see
        // [makeLinkOnSample]); both are shadowed by a stored pack's explicit count, which never gets here.
        var nextDerivedIndex = (sized.flatMap { it.packs }.maxOfOrNull { it.index } ?: -1) + 1
        return sized.mapIndexed { i, linkPacks ->
            if (linkPacks.packs.isNotEmpty() || counts[i] == 0) return@mapIndexed linkPacks
            linkPacks.copy(
                packs = List(counts[i]) {
                    val index = nextDerivedIndex++
                    Pack(
                        index = index,
                        label = if (index == 0) "Battery" else "Pack ${index + 1}",
                        // The controller IS the battery source for a derived
                        // pack; VESC_BMS is the closest honest label. It is
                        // never persisted (see [maybePersistPacks]) so it can
                        // never be fed back into [planLinks].
                        // Except behind a Begode: its slots are the wheel's own
                        // battery branches, which report no charge of their own.
                        // Labelled VESC_BMS they claimed to, and the voltage
                        // estimate never ran (a T4's dashboard showed volts, no %).
                        bmsType = if (linkPacks.spec.protocolKind == ProtocolKind.BEGODE) BmsType.BEGODE else BmsType.VESC_BMS,
                        bmsAddress = linkPacks.spec.address,
                        cellCount = vehicle.typedDerivedCellCount(linkPacks.spec.address)
                    )
                }
            )
        }
    }

    /**
     * The vehicle the SoC estimator sees: the SAME expanded pack list the
     * orchestrator is sized from. The stored vehicle can know fewer packs
     * than the protocols do (a one-pack Begode profile vs. two branches):
     * handed the stored list, the estimator's per-pack lookup misses for
     * the synthesised slot, that branch's Begode sample keeps its reported
     * soc = 0, and the parallel aggregate — a plain mean when no pack
     * reports capacity — HALVES the wheel's state of charge, feeding the
     * same halved value into the SOC_LOW / SOC_CUTOFF alerts.
     */
    private fun socVehicleFor(vehicle: Vehicle?, address: String, type: BmsType?): Vehicle? =
        vehicle?.copy(packs = expandedVehiclePacks(vehicle, address, type))

    /**
     * Build the ONE orchestrator of a connection, sized from the full vehicle
     * pack list ([expandedVehiclePacks]) regardless of how many links feed it.
     */
    private fun buildOrchestrator(vehicle: Vehicle?, address: String, type: BmsType?): VehicleConnection {
        val stored = storedPacks(vehicle, address, type)
        val expanded = expandedVehiclePacks(vehicle, address, type)
        lateinit var orchestrator: VehicleConnection
        val energy = buildEnergyTracker(vehicle, address, type) { orchestrator }
        val pwm = buildPwmEstimator(vehicle) { orchestrator }
        orchestrator = VehicleConnection(
            packs = stored,
            // Protocol-synthesised slots stay invisible until they report:
            // a Begode without a smart BMS never fills its second branch,
            // and an eager slot would be a permanently-offline phantom.
            latentPacks = expanded.filter { ep -> stored.none { it.index == ep.index } },
            // The vehicle's controllers, so submitMotion has a slot to route
            // into. Named arg: two defaulted params sit before `topology`
            // (latentControllers / the controller list) so positional would
            // bind the wrong slot. No latent controllers in Part A — nothing
            // synthesises controller slots beyond the stored profile yet.
            controllers = vehicle?.controllers ?: emptyList(),
            topology = vehicle?.topology ?: PackTopology.PARALLEL,
            onVehicleData = onVehicleData@ { vd ->
                // A closed funnel drains its already-buffered samples. Once a
                // reconnect replaces this orchestrator, those samples belong
                // to the dead session and must not republish its snapshot.
                if (!ownsActivePipeline(orchestrator)) return@onVehicleData
                beforeVehicleDataPublishForTest?.invoke()
                _activeVehicleData.value = vd
                if (vehicle != null) vehicleMemory?.observe(vehicle, vd)
                // The motion aggregate rides the same snapshot; publish it on
                // the motion StateFlow beside the vehicle-level one.
                _activeMotion.value = vd.motion
                vehicleDataTapForTest?.invoke(vd)
                maybeSaveEnergy(orchestrator)
                maybeSavePwm(orchestrator)
                publishPwmEvidence(orchestrator)
                publishHistoryPwmView(orchestrator, vd)
                publishHistorySocView(orchestrator, vd)
            },
            clock = orchestratorClockForTest ?: { Clock.System.now() },
            energy = energy,
            pwm = pwm
        )
        return orchestrator
    }

    /**
     * The energy model for one connection, or null when it is off: no [energyStore] injected, or no
     * vehicle. It runs against the SAME expanded pack list the SoC estimator sees ([socVehicleFor]) and
     * the Begode decoder's proven cell count ([BegodeProtocol.derivedCellCount], read live through
     * [primaryPackProtocol]) - one rule for "how many series cells", not a second.
     *
     * Memory is loaded off the funnel: the tracker reports the series count the moment it resolves one
     * ([VehicleEnergyTracker.onSeriesCells]) and this launches the (suspend) load and installs the result
     * under [sessionLock], i.e. between two sample transactions, never inside one. The counter needs
     * seconds of stable voltage before it seeds, so the load lands first; if it ever did not, the install
     * is simply refused once the counter has seeded. Guests and demos are not persisted: they run the
     * model with empty memory and save nothing.
     */
    private fun buildEnergyTracker(
        vehicle: Vehicle?,
        address: String,
        type: BmsType?,
        orchestrator: () -> VehicleConnection,
    ): VehicleEnergyTracker? {
        val store = energyStore ?: return null
        val socVehicle = socVehicleFor(vehicle, address, type) ?: return null
        val persisted = !socVehicle.isGuest && !socVehicle.isDemo
        lateinit var tracker: VehicleEnergyTracker
        tracker = VehicleEnergyTracker(
            vehicle = socVehicle,
            memory = EnergyMemory.EMPTY,
            seriesCellsHint = { (primaryPackProtocol as? BegodeProtocol)?.derivedCellCount() },
            onSeriesCells = { cells ->
                if (persisted) {
                    val owner = orchestrator()
                    // Captured NOW (on the funnel, under the lock) together with the cell count: the memory is
                    // keyed by (vehicle, cells, chemistry), and reading the chemistry later - in the launched
                    // load, or at install - could pair the old battery's row with the new battery's engine.
                    val chemistry = tracker.chemistry
                    scope.launch {
                        fun ownsMemoryKey() = ownsActivePipeline(owner) && tracker.seriesCells == cells && tracker.chemistry == chemistry
                        energyStoreWriteLock.withLock {
                            // A load can delete a stale row. Check the key before touching it, and keep reset
                            // out until installation so a pre-reset load cannot bring back deleted evidence.
                            val canLoad = sessionLock.withLock {
                                val owns = ownsMemoryKey()
                                if (owns) pendingEnergyWrites.update { pending ->
                                    val write = pending[socVehicle.id]
                                    if (write != null && (write.cells != cells || write.chemistry != chemistry))
                                        pending - socVehicle.id else pending
                                }
                                owns
                            }
                            if (!canLoad) return@withLock
                            val loaded = try {
                                store.load(socVehicle.id, cells, chemistry)
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                // Installing EMPTY after a failed read would let the next save wipe the row.
                                println("[VOLTY-BLE] energy memory load failed for ${socVehicle.id}: $e")
                                return@withLock
                            }
                            sessionLock.withLock {
                                if (ownsMemoryKey()) tracker.installMemory(loaded)
                            }
                        }
                    }
                } else tracker.installMemory(EnergyMemory.EMPTY)
            },
            awaitMemory = persisted,
        )
        return tracker
    }

    /**
     * The PWM estimator for one connection, or null when it is off (no [pwmStore], no vehicle). Same rules as
     * the energy tracker: the (suspend) memory load runs off the funnel and installs under [sessionLock] only for
     * the connection that still owns the active pipeline; a FAILED load never becomes empty memory (the estimator
     * stays not-ready, so it publishes nothing and saves nothing, and the stored row is never overwritten).
     * The load is started by the first sample ([PwmEstimator.apply]'s hook), i.e. once the pipeline is active.
     * Guests and demos run it with empty memory and persist nothing.
     */
    private fun buildPwmEstimator(vehicle: Vehicle?, orchestrator: () -> VehicleConnection): PwmEstimator? {
        val store = pwmStore ?: return null
        val v = vehicle?.takeIf { it.supportsPwmEstimation } ?: return null
        val persisted = !v.isGuest && !v.isDemo
        lateinit var estimator: PwmEstimator
        estimator = PwmEstimator(
            vehicle = v,
            memory = PwmMemory.EMPTY,
            awaitMemory = persisted,
            onFirstApply = {
                if (persisted) {
                    val owner = orchestrator()
                    scope.launch {
                        val loaded = try {
                            // Behind any pending save of the previous connection (R4): one ordered path.
                            pwmSaveMutex.withLock { store.load(v.id) }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            println("[VOLTY-BLE] pwm memory load failed for ${v.id}: $e")
                            return@launch
                        }
                        sessionLock.withLock {
                            if (ownsActivePipeline(owner)) estimator.installMemory(loaded)
                        }
                    }
                }
            },
        )
        return estimator
    }

    /**
     * The ONE ordered path for everything that touches the PWM rows (ruling R4): saves, the reset and the loads
     * all run under this mutex (FIFO), and a save captures the estimator's memory only once it holds it. So a
     * capture taken before [resetPwmCalibration] cannot write back after it, an older save cannot land after a
     * newer one, and a new connection's load queues behind the previous connection's pending save (prompt saves
     * are launched UNDISPATCHED from the funnel so they are already queued by the time anything else asks).
     * Lock order: [pwmSaveMutex] then [sessionLock]; the funnel (holding [sessionLock]) never waits on this mutex.
     */
    private val pwmSaveMutex = kotlinx.coroutines.sync.Mutex()

    /** Guarded by [sessionLock]: a prompt save is queued and has not captured yet (avoids one launch per publish). */
    private var pwmSaveQueued = false

    /** Guarded by [sessionLock]: no prompt retry of a FAILED save before this time; the disconnect save always tries. */
    private var pwmRetryNotBeforeMs = Long.MIN_VALUE

    /** Persist promptly whenever the estimator's evidence or calibration changed. Called on the funnel, under sessionLock. */
    private fun maybeSavePwm(orchestrator: VehicleConnection) {
        val estimator = orchestrator.pwm ?: return
        if (pwmStore == null || pwmSaveQueued || !estimator.memoryReady || !estimator.dirty) return
        if (nowMs() < pwmRetryNotBeforeMs) return
        pwmSaveQueued = true
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { persistPwm(estimator, prompt = true) }
    }

    /**
     * Writes [estimator]'s unsaved state, if any. The memory is captured INSIDE the ordered section, under
     * [sessionLock] (the estimator belongs to the funnel). A failed write re-marks the state dirty and holds off
     * prompt retries for [PWM_RETRY_MS]; cancellation is never swallowed.
     */
    private suspend fun persistPwm(estimator: PwmEstimator, prompt: Boolean) {
        val store = pwmStore ?: return
        var memory: PwmMemory? = null
        try {
            pwmSaveMutex.withLock {
                memory = sessionLock.withLock {
                    if (prompt) pwmSaveQueued = false
                    pwmSaveOf(estimator)
                }
                val m = memory ?: return@withLock
                store.save(estimator.vehicleId, m)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (memory != null) estimator.markDirty()
            throw e
        } catch (e: Exception) {
            if (memory != null) {
                estimator.markDirty()
                sessionLock.withLock { pwmRetryNotBeforeMs = nowMs() + PWM_RETRY_MS }
            }
            println("[VOLTY-BLE] pwm memory save failed: $e")
        }
    }

    /** What to save now, or null when nothing changed, memory is not loaded, or the vehicle is a guest/demo. Clears the dirty flag. */
    private fun pwmSaveOf(estimator: PwmEstimator): PwmMemory? {
        val id = estimator.vehicleId
        if (id.startsWith(GUEST_VEHICLE_ID_PREFIX) || id == DEMO_VEHICLE_ID || id == DEMO_WHEEL_VEHICLE_ID) return null
        if (!estimator.memoryReady || !estimator.dirty) return null
        estimator.markSaved()
        return estimator.memory()
    }

    /**
     * The wizard / editor wiped the calibration: forget it in the live estimator AND the row, in one ordered
     * section, so no save captured earlier can write it back.
     */
    override suspend fun resetPwmCalibration(vehicleId: String) {
        pwmSaveMutex.withLock {
            sessionLock.withLock {
                val estimator = vehicleConnection?.pwm
                if (estimator != null && estimator.vehicleId == vehicleId) estimator.resetCalibration()
            }
            pwmStore?.resetCalibration(vehicleId)
        }
    }

    /**
     * The wizard's result: installed in the live estimator (when [vehicleId] is the connected vehicle) and written to
     * the row in ONE ordered section, so a save captured earlier cannot overwrite it and the estimator and the row
     * cannot disagree.
     *
     * **Refused unless the wheel's evidence is NEVER_REPORTED** (live evidence and the stored row, whichever is
     * higher; an unreadable row refuses too): the rider rule holds here as well as on the screens, so a restored back
     * stack, a deep link or a wheel that latched REPORTS while the wizard was open cannot calibrate a wheel that
     * reports its own PWM. Guests and demos are refused (nothing is persisted for them).
     */
    override suspend fun applyPwmCalibration(vehicleId: String, calibration: PwmCalibration): Result<Unit> {
        if (vehicleId.startsWith(GUEST_VEHICLE_ID_PREFIX) || vehicleId == DEMO_VEHICLE_ID || vehicleId == DEMO_WHEEL_VEHICLE_ID) {
            return Result.failure(IllegalStateException("a guest or demo vehicle keeps no PWM calibration"))
        }
        val store = pwmStore ?: return Result.failure(IllegalStateException("no PWM store"))
        return try {
            pwmSaveMutex.withLock {
                if (vehicleRepository.get(vehicleId)?.supportsPwmEstimation != true) {
                    return@withLock Result.failure(IllegalStateException("Controller cannot use PWM calibration"))
                }
                val live = sessionLock.withLock {
                    vehicleConnection?.pwm?.takeIf { it.vehicleId == vehicleId }?.evidence
                }
                val evidence = PwmEvidence.monotone(live ?: PwmEvidence.UNKNOWN, store.load(vehicleId).evidence)
                if (evidence != PwmEvidence.NEVER_REPORTED) {
                    return@withLock Result.failure(IllegalStateException("PWM evidence is $evidence: calibration refused"))
                }
                sessionLock.withLock {
                    val estimator = vehicleConnection?.pwm
                    if (estimator != null && estimator.vehicleId == vehicleId) estimator.installCalibration(calibration)
                }
                store.save(vehicleId, PwmMemory(calibration, evidence))
                Result.success(Unit)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            println("[VOLTY-BLE] pwm calibration apply failed for $vehicleId: $e")
            Result.failure(e)
        }
    }

    /** Latest (vehicle, evidence) of the live estimator, published from the funnel; see [pwmEvidence]. */
    private val pwmEvidenceLive = kotlinx.coroutines.flow.MutableStateFlow<Pair<String, PwmEvidence>?>(null)

    /**
     * The live evidence of [vehicleId]: the stored/live value first, then every change the estimator proves.
     * Monotone (REPORTS > NEVER_REPORTED > UNKNOWN), like the persisted evidence, so a reconnect that starts the
     * next estimator at UNKNOWN cannot look like a downgrade.
     */
    override fun pwmEvidence(vehicleId: String): kotlinx.coroutines.flow.Flow<PwmEvidence> = kotlinx.coroutines.flow.flow {
        var current = pwmMemory(vehicleId).evidence
        emit(current)
        pwmEvidenceLive.collect { live ->
            if (live != null && live.first == vehicleId) {
                val next = PwmEvidence.monotone(current, live.second)
                if (next != current) { current = next; emit(next) }
            }
        }
    }

    /** Called on the funnel after each publish. */
    private fun publishPwmEvidence(orchestrator: VehicleConnection) {
        val estimator = orchestrator.pwm ?: return
        if (!estimator.memoryReady) return
        pwmEvidenceLive.value = estimator.vehicleId to estimator.evidence
    }

    /** vehicle id -> the threshold last seen; touched only by the single collector in `init`. */
    private val seenPwmThresholds = HashMap<String, Int>()

    /**
     * Ruling R5: when a saved vehicle's alarm threshold changes, every stored onset is re-read against it at once.
     * The live estimator did so in `updateVehicle` (and is persisted here through the ordered path); a vehicle that is
     * not connected has its row refit in place. Failures are logged, never thrown into the vehicle collector.
     */
    private suspend fun reconcilePwmThresholds(list: List<Vehicle>) {
        val store = pwmStore ?: return
        for (v in list) {
            if (!v.supportsPwmEstimation) continue
            val before = seenPwmThresholds.put(v.id, v.pwmAlarmThresholdPercent)
            if (before == null || before == v.pwmAlarmThresholdPercent) continue
            try {
                val live = sessionLock.withLock { vehicleConnection?.pwm?.takeIf { it.vehicleId == v.id && it.memoryReady } }
                if (live != null) {
                    persistPwm(live, prompt = false)
                } else {
                    pwmSaveMutex.withLock {
                        val row = store.load(v.id)
                        val cal = row.calibration ?: return@withLock
                        val refit = PwmCalibrationLearner.refit(cal, v.pwmAlarmThresholdPercent.toFloat())
                        if (refit != cal) store.save(v.id, PwmMemory(refit, row.evidence))
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                println("[VOLTY-BLE] pwm threshold refit failed for ${v.id}: $e")
            }
        }
    }

    /** See [BmsRepository.pwmMemory]. A failed store read is no information, not an empty row: the live memory (or EMPTY) is returned. */
    override suspend fun pwmMemory(vehicleId: String): PwmMemory = pwmSaveMutex.withLock {
        val live = sessionLock.withLock {
            vehicleConnection?.pwm?.takeIf { it.vehicleId == vehicleId && it.memoryReady }?.memory()
        }
        val stored = try {
            pwmStore?.load(vehicleId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            println("[VOLTY-BLE] pwm memory read failed for $vehicleId: $e")
            null
        } ?: PwmMemory.EMPTY
        PwmMemory(live?.calibration ?: stored.calibration, PwmEvidence.monotone(stored.evidence, live?.evidence ?: PwmEvidence.UNKNOWN))
    }

    /**
     * Hand the live tracker the edited profile, so a capacity typed in the editor takes effect now and
     * not at the next connect. Under [sessionLock]: the tracker is single-threaded and its owner is the
     * sample funnel, which holds that lock for each transaction.
     */
    private suspend fun refreshEnergyVehicle(list: List<Vehicle>) = sessionLock.withLock {
        val tracker = vehicleConnection?.energy ?: return@withLock
        val updated = list.firstOrNull { it.id == tracker.vehicleId } ?: return@withLock
        tracker.updateVehicle(updated)
    }

    private suspend fun refreshPwmVehicle(list: List<Vehicle>) = sessionLock.withLock {
        val estimator = vehicleConnection?.pwm ?: return@withLock
        val updated = list.firstOrNull { it.id == estimator.vehicleId } ?: return@withLock
        estimator.updateVehicle(updated)
    }

    override suspend fun resetLearnedEnergy(vehicleId: String) {
        energyStoreWriteLock.withLock {
            sessionLock.withLock {
                pendingEnergyWrites.update { it - vehicleId }
                val tracker = vehicleConnection?.energy
                if (tracker != null && tracker.vehicleId == vehicleId) tracker.resetLearned()
            }
            energyStore?.reset(vehicleId)
        }
    }

    /** Save a capacity decision promptly. Other energy readings keep the periodic save interval. */
    private fun maybeSaveEnergy(orchestrator: VehicleConnection) {
        val store = energyStore ?: return
        // Derived from the pipeline being published, never from a separate slot: only the connection that
        // owns the active pipeline (checked by the caller) can save, so a superseded connect cannot steal it.
        val tracker = orchestrator.energy ?: return
        val now = nowMs()
        if (tracker.lastSaveAtMs == Long.MIN_VALUE) tracker.lastSaveAtMs = now
        val learningChanged = tracker.capacityLearningRevision != tracker.savedCapacityLearningRevision
        if (!learningChanged && now - tracker.lastSaveAtMs < ENERGY_SAVE_INTERVAL_MS) return
        val save = energySaveOf(tracker) ?: return
        tracker.lastSaveAtMs = now
        tracker.savedCapacityLearningRevision = tracker.capacityLearningRevision
        scope.launch { saveEnergyLogged(store, save) }
    }

    /** A snapshot of what to save for [owner] now, or null when nothing may be saved yet (no count, memory not loaded, guest/demo). */
    private fun energySaveOf(tracker: VehicleEnergyTracker): (suspend (VehicleEnergyStore) -> Unit)? {
        val vehicleId = tracker.vehicleId
        if (vehicleId.startsWith(GUEST_VEHICLE_ID_PREFIX) || vehicleId == DEMO_VEHICLE_ID ||
            vehicleId == DEMO_WHEEL_VEHICLE_ID
        ) return null
        val cells = tracker.seriesCells ?: return null
        if (!tracker.memoryReady) return null
        val memory = tracker.memory()
        // Chemistry is captured with the cells and the memory, under the same lock: a chemistry edit between
        // here and the write must not store this battery's learning under the next battery's key.
        val chemistry = tracker.chemistry
        val ticket = EnergyWriteTicket(cells, chemistry)
        pendingEnergyWrites.update { it + (vehicleId to ticket) }
        return { store ->
            try {
                energyStoreWriteLock.withLock {
                    if (pendingEnergyWrites.value[vehicleId] === ticket) {
                        store.save(vehicleId, cells, chemistry, memory)
                    }
                }
            } finally {
                pendingEnergyWrites.update { if (it[vehicleId] === ticket) it - vehicleId else it }
            }
        }
    }

    /** A failed write is logged and dropped (the next interval retries); cancellation is never swallowed. */
    private suspend fun saveEnergyLogged(store: VehicleEnergyStore, save: suspend (VehicleEnergyStore) -> Unit) {
        try {
            save(store)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            println("[VOLTY-BLE] energy memory save failed: $e")
        }
    }

    /**
     * The per-link enrichment stage: everything that must run on the SESSION
     * side of the channel because it depends on this link's protocol state.
     * Each connect attempt builds a fresh one around its own protocol
     * instance and the connection's CURRENT channel; [localToGlobal] is the
     * link's [LinkSpec.globalPackIndex] (identity for a single link).
     */
    private fun makeLinkOnSample(
        protocol: BmsProtocol,
        socVehicle: Vehicle?,
        channel: Channel<Sample>,
        localToGlobal: (localIndex: Int) -> Int,
        onDiagnosticSample: (localIndex: Int, globalIndex: Int, data: BmsData) -> Unit = { _, _, _ -> },
        sessionOwnership: SampleSessionOwnership? = null
    ): (Int, BmsData, List<SectionState>) -> Unit =
        { localIndex, sample, sections ->
            // Translate to the vehicle-global index FIRST: the scaler and the
            // estimator both look the pack up by its global index in the
            // expanded vehicle, and the orchestrator downstream of the
            // channel is keyed by it too.
            val packIndex = localToGlobal(localIndex)
            // A Begode without a smart BMS publishes its synthetic pack with
            // voltage = 0 and offers the live-frame reading (on the 67.2 V
            // scale) separately — the protocol cannot scale it because the
            // multiplier needs a cell count it must not invent. This is the
            // one place where the sample meets the vehicle profile, whose
            // cell count is user-set or auto-filled from a prior smart-BMS
            // connect — so the scaling lands here, before SoC estimation.
            // When no cell count is known the voltage honestly stays 0
            // ("unknown") rather than reading 59 V on a 168 V pack.
            val scaled = withScaledBegodeLiveVoltage(protocol, packIndex, sample, socVehicle)
            // Devices that report no SoC at all (a Begode wheel gives
            // voltage and cells only) get one estimated from average
            // cell voltage against the vehicle's configured cell-voltage
            // bounds — BEFORE aggregation, so per-pack SoC maths sees
            // it. The estimator keys on the PACK's BmsType (packIndex,
            // not the vehicle-level shortcut — a future BMS group can
            // mix types): a coulomb-counting BMS's sample passes
            // through untouched, including a genuine 0 % on a flat
            // pack (see VoltageSocEstimator).
            // A Begode that proved its own series count (cells, or branch vs live voltage) lends it to
            // a pack whose profile names none: that is what turns a T4's volts into a charge.
            val derivedCount = (protocol as? BegodeProtocol)?.derivedCellCount()
            val estimatorVehicle = if (derivedCount == null) socVehicle else socVehicle?.let { v ->
                v.copy(packs = v.packs.map { if (it.index == packIndex && it.cellCount == null) it.copy(cellCount = derivedCount) else it })
            }
            val enriched = VoltageSocEstimator.withEstimatedSoc(scaled, estimatorVehicle, packIndex)
            // Enrichment ends the per-link work: it depends on THIS link's
            // protocol state, so it must run here on the session's own
            // coroutine. Everything that mutates shared state crosses the
            // channel to the single consumer (see [launchSampleConsumer]).
            // trySend, not send — onSample is not suspending, and the buffer
            // is sized so a drop can only mean a closed (torn-down) funnel
            // or a stopped consumer; either way it must be visible.
            val sent = channel.trySend(PackSample(packIndex, enriched, sections, sessionOwnership))
            if (sent.isFailure) {
                println("[VOLTY-BLE] sample funnel: dropped sample for pack=$packIndex (channel closed or full)")
            } else onDiagnosticSample(localIndex, packIndex, enriched)
        }

    /**
     * The motion twin of [makeLinkOnSample]: translate the session's LOCAL
     * controller index to the vehicle-global one (through this link's
     * [LinkSpec.ownedControllers]) and funnel it as a [MotionSample] into the
     * SAME channel, so battery and motion cross one serialisation barrier.
     *
     * Fires only when the link's protocol is a
     * [ru.sodovaya.volty.data.bms.MotionSource]. **That is no longer the same
     * thing as "this link owns a controller".** [BegodeProtocol] decodes a
     * wheel's motion over the very link that carries its batteries, so a
     * vehicle configured as a Begode BATTERY and nothing else — every existing
     * Begode profile, until its owner adds a Begode controller — now reaches
     * here with an EMPTY [LinkSpec.ownedControllers]. Translating index 0
     * against that list threw, inside the session's observe loop, which would
     * have taken the whole link down on the first frame and left riders'
     * batteries reconnecting in a loop.
     *
     * A sample with nowhere to go is dropped: the link plan gave this
     * connection no controller, so there is no [ControllerState] to submit it
     * to. The vehicle's motion appears the moment its profile carries a
     * controller — which is what makes the plan, not this lambda, the place the
     * decision lives.
     *
     * The drop is logged **once per funnel**, not per notification (which would
     * print at the wheel's frame rate). Once is what keeps the expected case
     * quiet while stopping the unexpected one from hiding: a planning bug that
     * left `ownedControllers.size < controllerCount` — a gateway spec, say —
     * would otherwise turn into silently missing motion instead of a loud
     * crash, which is the failure mode this whole guard was written for.
     *
     * Factored out for the same reason [makeLinkOnSample] is: the test seam
     * drives the production lambda rather than a copy that can drift.
     */
    private fun makeLinkOnMotionSample(
        spec: LinkSpec,
        channel: Channel<Sample>,
        onDiagnosticSample: (localIndex: Int, globalIndex: Int?, data: ControllerData) -> Unit = { _, _, _ -> },
        sessionOwnership: SampleSessionOwnership? = null
    ): (controllerIndex: Int, data: ControllerData) -> Unit {
        var warnedUnowned = false
        return { localCtrlIndex, data ->
            val owned = spec.ownedControllers.getOrNull(localCtrlIndex)
            if (owned != null) {
                val sent = channel.trySend(MotionSample(owned.globalIndex, data, sessionOwnership))
                if (sent.isFailure) {
                    println("[VOLTY-BLE] motion funnel: dropped sample for controller=$localCtrlIndex (channel closed or full)")
                } else onDiagnosticSample(localCtrlIndex, owned.globalIndex, data)
            } else {
                onDiagnosticSample(localCtrlIndex, null, data)
                if (!warnedUnowned) {
                    warnedUnowned = true
                    println(
                        "[VOLTY-BLE] motion funnel: link ${spec.address} decodes motion for " +
                            "controller=$localCtrlIndex but owns ${spec.ownedControllers.size} — dropping (logged once)"
                    )
                }
            }
        }
    }

    /**
     * Launch the single consumer coroutine that owns every shared-state
     * mutation of one connection: [VehicleConnection.submit], the ring
     * buffer, [_activeData]. N session coroutines funnel their enriched
     * samples into [channel]; because one coroutine drains it, no two
     * submits can ever overlap — [VehicleConnection] keeps its
     * single-threaded-by-construction invariant without growing a lock.
     *
     * [Dispatchers.Unconfined] + [CoroutineStart.UNDISPATCHED] on purpose:
     * the consumer resumes INLINE on the sender's thread, so with a single
     * link the submit → ring buffer → _activeData sequence still executes
     * synchronously inside the session's onSample call, on the same thread,
     * exactly as before the channel existed — behaviour-identical, no added
     * latency, and the single-threaded test seam observes the effects
     * immediately while the session mutex is uncontended. Each accepted
     * sample then holds [sessionLock] through submit, publication, handoff and
     * ring-buffer mutation. That is the ownership boundary with rebuild and
     * replacement: neither can clear a sample transaction halfway through.
     * The body launches (rather than awaits) teardown/reconnect work while it
     * holds the mutex, so there is no recursive acquisition. A second sender
     * simply buffers while this consumer is suspended or mid-transaction.
     */
    private fun launchSampleConsumer(
        channel: Channel<Sample>,
        orchestrator: VehicleConnection
    ): Job =
        scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            try {
                for (sample in channel) {
                    try {
                        if (sample is HistoryTelemetrySample) beforeHistorySampleConsumeForTest?.invoke()
                        sessionLock.withLock transaction@ {
                            // Pipeline ownership, every publish, and every handoff
                            // decision are one transaction with pipeline replacement.
                            // A consumer accepted here therefore finishes against its
                            // own orchestrator and link plan before a rebuild can clear
                            // and replace them.
                            if (!ownsActivePipeline(orchestrator)) return@transaction
                            // Same pipeline can outlive one of its BLE attempts. Check
                            // again here, after queueing, under the teardown/install lock.
                            if (sample.sessionOwnership?.isCurrent() == false) return@transaction
                            when (sample) {
                            is HistoryTelemetrySample -> {
                                try {
                                    sample.consume()
                                } catch (_: Exception) {
                                    // The controller recorded failure before releasing
                                    // its writer reservation. Recording must not kill
                                    // live telemetry; actual consumer cancellation wins.
                                    currentCoroutineContext().ensureActive()
                                }
                            }
                            is PackSample -> {
                                // The aggregate is a true identity for a single pack
                                // (cell voltages included), so every vehicle routes
                                // through it. submit() returns the snapshot it just
                                // emitted, so the aggregate is built once per sample.
                                val submitted = orchestrator
                                    .submit(sample.globalPackIndex, sample.data, sample.sections)
                                // The owner can change while submit invokes its
                                // callback; that callback is identity-guarded too.
                                if (!ownsActivePipeline(orchestrator)) return@transaction
                                beforeHandoffForTest?.invoke()
                                // THE alias-path handoff trigger (C §5 / §9.4). It sits
                                // HERE, after the submit that just put the hosted pack
                                // online, and nowhere else — this is the one place the
                                // app learns that the hosted battery is genuinely
                                // REPORTING rather than merely that its link came up.
                                // Releasing on "link up" instead would let a momentarily
                                // silent hosted BMS leave the battery on no path at all.
                                // Runs on the consumer coroutine, so its mark-offline is
                                // serialised with every other VehicleConnection mutation
                                // exactly like the submit above.
                                val afterHandoff = releaseDirectLinkIfHostedReported(
                                    orchestrator,
                                    sample.globalPackIndex
                                )
                                // The handoff's other half (C §5): a head unit that is
                                // still delivering THIS sample may have stopped
                                // delivering the battery we released our own link for.
                                // Checked on every sample because that is the only
                                // clock either half of the handoff uses.
                                val afterSilence = reRaiseYieldedLinksWhoseHostedWentSilent(orchestrator)
                                // This consumer owns a concrete orchestrator, so its
                                // submitted snapshot is always available while the
                                // identity guards above admit the sample.
                                val forActive = (afterSilence ?: afterHandoff ?: submitted).aggregate
                                // Ring buffer before activeData: the graph collector maps
                                // over _activeData and reads the buffer, so announcing the
                                // sample first would make every graph emit lag by one.
                                ringBuffer.push(forActive)
                                _activeData.value = forActive
                            }
                            is MotionSample -> {
                                // Motion twin of the battery branch: route into the
                                // orchestrator's controller state and retain it. The
                                // orchestrator publishes the fresh motion aggregate
                                // through onVehicleData, which sets _activeMotion — so
                                // nothing sets it here (mirrors how _activeData rides
                                // off the battery submit's snapshot, not a direct write).
                                val motionSnap = orchestrator
                                    .submitMotion(sample.globalControllerIndex, sample.data)
                                if (!ownsActivePipeline(orchestrator)) return@transaction
                                // The VEHICLE-LEVEL fold, not this controller's own
                                // sample. (`submitMotion`'s snapshot used to be
                                // discarded here; the "dropped on purpose" note below
                                // is about `reRaiseYieldedLinksWhoseHostedWentSilent`,
                                // which still is.)
                                //
                                // [motionSamples] is integrated as `power x dt`, and on
                                // a two-controller vehicle the raw samples INTERLEAVE:
                                // a trapezoid over front, rear, front, rear reads one
                                // controller's power as the whole vehicle's and reports
                                // half the energy. Buffering the same aggregate
                                // `activeMotion` publishes makes the integral the
                                // vehicle's, and is an identity on the one-controller
                                // vehicles this buffer used to see.
                                //
                                // `isConnected` is the guard, not a null check: an
                                // orchestrator that could not place this controller
                                // index returns its unchanged snapshot, and with no
                                // online controller at all that snapshot is
                                // `ControllerData(isConnected = false)` — a fresh
                                // timestamp over a 0 W placeholder whose `hasPower`
                                // still defaults true, i.e. precisely the phantom zero
                                // the integrator must never be handed. A sample the
                                // vehicle refused to attribute contributed no distance
                                // either, so it contributes no energy: nothing is
                                // buffered.
                                motionSnap.motion.takeIf { it.isConnected }
                                    ?.let { motionRingBuffer.push(it) }
                                // THE sample kind that matters for the silent-hosted
                                // case: a head unit whose CAN controllers keep
                                // reporting while the battery it hosts has gone quiet
                                // produces exactly this and nothing else. Its return
                                // value is dropped on purpose — the motion branch never
                                // writes _activeData, and the mark-offline it may
                                // perform publishes itself through onVehicleData.
                                reRaiseYieldedLinksWhoseHostedWentSilent(orchestrator)
                            }
                            }
                        }
                    } finally { (sample as? HistoryTelemetrySample)?.discard() }
                }
            } finally { channel.cancel() }
        }

    // ----- Alias-path handoff (Part C §5) -----

    /**
     * The head unit's hosted battery just delivered a sample for
     * [hostedPackIndex] — let go of the direct link to the same battery, so
     * the head unit can hold the BMS's one BLE central slot.
     *
     * Called from the sample consumer and ONLY from there. That placement is
     * the whole point of §9.4: "the hosted BMS is reporting" is a statement
     * about a decoded sample, and this is the single place in the repository
     * where one is observed. A trigger hung off the link-online transition
     * instead would fire while the hosted battery was still silent and leave
     * the rider with the battery on neither path.
     *
     * **The ordering is the acceptance property, not an implementation
     * detail.** By the time this runs, the caller has already `submit`ted the
     * hosted sample, so the hosted pack is ONLINE. Marking the direct pack
     * offline can therefore never empty the alias group:
     * `PackAggregator.collapseAliases` still finds an online member and the
     * vehicle-level battery carries straight over. Reverse the two and the
     * mark-offline publishes a snapshot in which the group has no online
     * member at all — `aggregate.isConnected` false, i.e. the battery gap this
     * task exists to prevent.
     *
     * That inversion is pinned, and pinning it took a seam: both calls run in
     * ONE synchronous consumer pass, so the bad snapshot never survives to
     * [activeVehicleData] — a [kotlinx.coroutines.flow.StateFlow] conflates it
     * away and a collector sees only the good final value. `the aggregated
     * battery never gaps across the swap` therefore records through
     * [vehicleDataTapForTest], which sits on the orchestrator's own
     * `onVehicleData` and drops nothing; swap these two lines and it fails.
     *
     * The mark-offline itself is not bookkeeping either. Without it the
     * released path keeps its `isOnline = true` and its last sample, and since
     * `collapseAliases` prefers the LOWEST-INDEXED online member — normally
     * the direct one — the dashboard would keep showing the frozen parked
     * reading for a full `packOfflineAfterMs` while a live hosted sample sat
     * right beside it. Retiring the path we just released is what makes the
     * aggregate follow the battery instead of the pack numbering.
     *
     * @return the snapshot taken after the handover, or null when nothing
     * happened (then the caller keeps the submit's own snapshot).
     */
    private fun releaseDirectLinkIfHostedReported(
        orchestrator: VehicleConnection,
        hostedPackIndex: Int
    ): VehicleData? {
        // The fast path for every vehicle that predates this feature: one
        // volatile read, no allocation, no behaviour.
        val handoffs = aliasHandoffs
        if (handoffs.isEmpty()) return null
        val handoff = handoffs.firstOrNull { it.hostedPackIndex == hostedPackIndex } ?: return null
        val current = links
        val direct = current.firstOrNull { it.spec.address == handoff.directAddress } ?: return null
        // Defensive, and load-bearing: disconnectLink degenerates to a FULL
        // disconnect when it names the only remaining link, which would tear
        // down the very connection the head unit is riding on. A handoff
        // always has at least the gateway beside the direct link, so this can
        // only fire if the plan and the live link list have diverged — fail
        // closed rather than take the whole vehicle down.
        if (current.size < 2 || current.none { it.spec.address == handoff.gatewayAddress }) return null
        // Damping (C §5 follow-up): this gateway had the link taken back off it
        // very recently, so its hosted battery has not yet shown it can hold
        // one. Releasing again now is how the rider ends up watching the
        // battery blink absent — see [lastReRaiseAtMsByGateway].
        if (withinReReleaseHoldDown(handoff.gatewayAddress)) return null

        // Claim the release BEFORE performing it, and atomically: if the
        // gateway drops between here and the launched disconnectLink, the drop
        // path must already know it owes a re-raise — and a burst of hosted
        // samples must not queue a second disconnectLink behind the first.
        // A false return means this link was already released and not yet
        // re-raised: nothing owed, nothing to do.
        if (!addYieldedLink(YieldedLink(direct.spec, direct.vehicle, handoff.gatewayAddress))) return null
        println(
            "[VOLTY-BLE] alias handoff: hosted pack ${handoff.hostedPackIndex} is reporting — " +
                "releasing the direct link ${handoff.directAddress} to ${handoff.gatewayAddress}"
        )
        orchestrator.markOffline(handoff.directPackIndex)
        // disconnectLinkOwnedBy suspends and takes sessionLock, which this
        // transaction already holds and the mutex cannot re-enter. Launch the
        // teardown on the repo scope; it validates this orchestrator again
        // after the transaction releases the lock.
        scope.launch {
            val removed = disconnectLinkOwnedBy(orchestrator, handoff.directAddress)
            ownedDisconnectResultForTest?.invoke(removed)
            if (removed) settleReleaseAgainstGatewayDrop(orchestrator, handoff.gatewayAddress)
        }
        return orchestrator.snapshot()
    }

    /**
     * Close the release window: the direct link is now really gone, so honour
     * a re-raise that could not be honoured while it was still installed.
     *
     * **The second half of the fix [claimYieldedLinksToRaise] describes, and
     * neither half works alone.** Between this coroutine's launch and the
     * `disconnectLink` above returning, the direct link is owed a re-raise AND
     * still in [links]. A gateway drop in that window reaches
     * [reRaiseYieldedLinksFor], which correctly refuses to install a second
     * [PackLink] for an address that already has one — and after that refusal
     * nothing else will ever fire: [onLinkDrop] runs once per death, and the
     * silent-hosted detector is driven by samples that a dead head unit is no
     * longer producing. Not consuming the debt keeps it; this is what spends
     * it.
     *
     * Guarded on the gateway not being ONLINE so the ordinary handoff — head
     * unit healthy, release uncontested — costs one status read and does
     * nothing. The two orderings that remain are both covered: a drop that
     * lands after this check finds the direct link already gone and raises it
     * itself, and a drop racing this one serialises on [sessionLock] inside
     * [raiseYieldedLinksFor], where whichever arrives second finds the debt
     * already claimed.
     */
    private suspend fun settleReleaseAgainstGatewayDrop(
        orchestrator: VehicleConnection,
        gatewayAddress: String
    ) {
        val shouldRaise = sessionLock.withLock {
            if (!ownsActivePipeline(orchestrator)) return@withLock false
            if (yieldedLinks.none { it.gatewayAddress == gatewayAddress }) return@withLock false
            val gateway = links.firstOrNull { it.spec.address == gatewayAddress }
            gateway == null || gateway.status != LinkStatus.ONLINE
        }
        if (!shouldRaise) return
        println(
            "[VOLTY-BLE] alias handoff: $gatewayAddress went down while the direct link was still " +
                "being released — honouring the re-raise now that it is gone"
        )
        reRaiseYieldedLinksFor(orchestrator, gatewayAddress)
    }

    /**
     * The head-unit link at [gatewayAddress] is going down — bring back every
     * direct link released to it, or the battery is left on no path at all.
     *
     * The FIRST of the re-raise's two triggers; the other, for a head unit
     * that stays up while the battery behind it goes quiet, is
     * [reRaiseYieldedLinksWhoseHostedWentSilent]. Both claim their links
     * through [claimYieldedLinksToRaise], which is what makes them safe to
     * fire concurrently for the same gateway.
     */
    private suspend fun reRaiseYieldedLinksFor(
        orchestrator: VehicleConnection,
        gatewayAddress: String
    ) {
        raiseYieldedLinksFor(orchestrator, gatewayAddress, HANDOFF_RERAISE_REASON)
    }

    /**
     * The head unit is still connected but has stopped SERVING the battery we
     * released our own link for — bring that link back.
     *
     * **The second trigger of the re-raise, and the one that keeps the battery
     * from vanishing for the rest of a ride.** [reRaiseYieldedLinksFor] fires
     * when the head-unit LINK drops; that covers a head unit that is unplugged
     * or goes out of range, and — because a link with nothing to report at all
     * trips [ConnectionSession]'s own stale-sample watchdog — it also covers a
     * head unit that goes silent entirely. What it does NOT cover is the head
     * unit that keeps talking while the battery behind it goes quiet: the ANT
     * drifting out of the HEAD UNIT's range, the rider unplugging the BMS from
     * it. The uBoxes keep reporting, so the link stays healthy and never
     * drops, and without this the rider has no battery data until something
     * else disconnects.
     *
     * Driven by the sample stream rather than a timer, and by BOTH kinds of
     * sample: the case that matters is precisely the one where the gateway is
     * still delivering motion. The staleness verdict itself is
     * [VehicleConnection.isPackStale] — the same `packOfflineAfterMs` and the
     * same clock as the orchestrator's own sweep, so there is no second notion
     * of "too old" in the codebase.
     *
     * Retiring the silent hosted pack ([VehicleConnection.markOffline]) is the
     * mirror of what the release did to the direct pack, and for the same
     * reason: left online it would pin a frozen, plausible-looking reading on
     * the dashboard — for the whole ride if the direct link never gets back.
     * Absent is honest; stale-but-plausible is not.
     *
     * Runs on the sample consumer, so — exactly like the release — the
     * mark-offline is synchronous and only the suspending raise is launched.
     *
     * @return the snapshot taken after retiring the silent paths, or null when
     * nothing happened.
     */
    private fun reRaiseYieldedLinksWhoseHostedWentSilent(
        orchestrator: VehicleConnection
    ): VehicleData? {
        // The fast path for every vehicle that never released anything, which
        // is every vehicle that predates this feature: one volatile read.
        if (yieldedLinks.isEmpty()) return null
        val handoffs = aliasHandoffs
        val silent = yieldedLinks.mapNotNull { yielded ->
            handoffs.firstOrNull {
                it.directAddress == yielded.spec.address && it.gatewayAddress == yielded.gatewayAddress
            }
        }.filter { orchestrator.isPackStale(it.hostedPackIndex) }
        if (silent.isEmpty()) return null

        // Retire every silent path first, so the snapshot below already shows
        // the truth, then take back the links owed by each distinct gateway.
        for (handoff in silent) orchestrator.markOffline(handoff.hostedPackIndex)
        for (gatewayAddress in silent.map { it.gatewayAddress }.distinct()) {
            println(
                "[VOLTY-BLE] alias handoff: $gatewayAddress is up but its hosted battery went silent — " +
                    "taking its released link(s) back"
            )
            // The claim now happens INSIDE the launched raise, under
            // sessionLock and in one step with the install (see
            // [claimYieldedLinksToRaise]) — so a second sample arriving before
            // this coroutine runs re-enters here, finds the debt still owed and
            // launches a second raise, of which exactly one claims anything.
            scope.launch {
                raiseYieldedLinksFor(orchestrator, gatewayAddress, HANDOFF_SILENT_REASON)
            }
        }
        return orchestrator.snapshot()
    }

    /**
     * Claim whatever [gatewayAddress] owes, install it back into [links] and
     * hand each one to the ordinary reconnect loop — the shared tail of both
     * re-raise triggers.
     *
     * Which of the owed links may actually be raised is [yieldedLinksToRaise]'s
     * decision, kept pure and outside this class so each of its three refusals
     * can be pinned on its own; [claimYieldedLinksToRaise] applies it and
     * consumes ONLY what it approves.
     *
     * The claim, the decision it rests on and the install are one
     * [sessionLock] critical section on purpose. The decision reads [links]
     * ("is this address already installed?") and the install writes it, so
     * splitting them would let a concurrent connect slip an address in
     * between and give it two [PackLink]s — the exact duplicate the refusal
     * exists to prevent — while the debt that would have caught it was
     * already spent.
     *
     * Re-raised through the ordinary reconnect loop rather than a bespoke
     * connect: a returning link has to survive the head unit's own flapping,
     * and that loop already owns the backoff, the supersession guards and the
     * user-disconnect checks. Its attempts run with `isReconnectAttempt = true`,
     * which is correct here as well — the pipeline is rebuilt only when NO
     * sibling link is alive, and while the gateway is merely reconnecting it
     * still holds its session, so the orchestrator (and with it every pack's
     * state) survives the re-raise untouched.
     */
    private suspend fun raiseYieldedLinksFor(
        orchestrator: VehicleConnection,
        gatewayAddress: String,
        reason: String
    ) {
        sessionLock.withLock {
            if (!ownsActivePipeline(orchestrator)) return
            val fresh = claimYieldedLinksToRaise(
                gatewayAddress = gatewayAddress,
                installedAddresses = links.map { it.spec.address },
                userInitiated = userInitiatedDisconnect
            ).map { PackLink(spec = it.spec, vehicle = it.vehicle) }
            if (fresh.isEmpty()) return
            links = links + fresh
            // Keep the global hold-down and reconnect-loop installation in
            // this owner's transaction too: neither may leak into a pipeline
            // that replaces it immediately after the claim.
            noteReRaise(gatewayAddress)
            for (link in fresh) {
                println("[VOLTY-BLE] alias handoff: re-raising ${link.spec.address} — $reason")
                setLinkState(link, LinkStatus.RECONNECTING, attempt = 0, reason = reason)
                startLinkReconnectLoop(link, initialReason = reason)
            }
        }
    }

    /**
     * Close the sample funnel and forget it. The consumer drains whatever
     * the channel still buffers and its job then completes on its own —
     * [Channel.close] does not suspend or wait for the consumer. The consumer
     * may itself be queued on [sessionLock], but closing here only makes it
     * finish after this critical section releases the mutex; teardown never
     * joins it while holding the lock.
     *
     * PRECONDITION: caller holds [sessionLock] — the funnel fields share the
     * [vehicleConnection] locking discipline, including its one unlocked
     * test-seam exception ([installProtocolPipelineForTest]).
     */
    private fun closeSampleFunnelLocked() {
        sampleChannel?.close()
        sampleChannel = null
        sampleConsumerJob = null
    }

    /** True only while [orchestrator] owns the currently published pipeline. */
    private fun ownsActivePipeline(orchestrator: VehicleConnection): Boolean =
        vehicleConnection === orchestrator

    /**
     * Scale the synthetic no-BMS Begode pack's live-frame voltage to real
     * pack volts, when — and only when — the protocol is currently offering
     * one ([BegodeProtocol.liveVoltageOn672ScaleV] is non-null exactly while
     * the synthetic pack is active) and this pack's profile knows its cell
     * count. Every other sample passes through untouched: a smart-BMS branch
     * sample (the protocol retires the live voltage on the first BMS frame),
     * any non-Begode protocol, and the synthetic pack of a profile with no
     * cell count — for that last one the voltage stays at the protocol's 0
     * ("unknown"), which downstream renders as no voltage instead of the raw
     * 58.92 V reading masquerading as pack volts.
     *
     * Same single-funnel guarantee as the sections read in
     * [routePackSamples]: this runs on the session's own coroutine right
     * after the decode, so the protocol state it reads and the sample it
     * scales describe one moment.
     */
    private fun withScaledBegodeLiveVoltage(
        protocol: BmsProtocol,
        packIndex: Int,
        sample: BmsData,
        socVehicle: Vehicle?
    ): BmsData {
        if (protocol !is BegodeProtocol || packIndex != 0) return sample
        val liveV = protocol.liveVoltageOn672ScaleV() ?: return sample
        val cellCount = socVehicle?.packs?.firstOrNull { it.index == packIndex }?.cellCount
            ?: return sample
        if (cellCount <= 0) return sample
        val voltage = BegodeProtocol.scaleLiveVoltage(liveV, cellCount)
        // Power is voltage-derived and was equally unknown in the sample.
        return sample.copy(voltage = voltage, power = voltage * sample.current)
    }

    /**
     * Failure-path cleanup for [doConnect]: drop the orchestrator installed by
     * the failed attempt and reset the vehicle-level flow, so the field's
     * "null when nothing is connected" contract holds and a failed connect
     * never leaves the previous vehicle's packs published. Identity-guarded:
     * a concurrent connect that already installed its own orchestrator is
     * left alone.
     *
     * PRECONDITION: the caller holds [sessionLock]. The identity check and the
     * write must be one critical section — otherwise a competing attempt can
     * install its orchestrator between them and have it wiped. [sessionLock]
     * is not reentrant, so this helper must never take it; callers that do not
     * already hold it go through [clearOrchestratorAfterFailure].
     */
    private fun clearOrchestratorLocked(installed: VehicleConnection?) {
        if (installed == null) return
        if (vehicleConnection === installed) {
            vehicleConnection = null
            _activeVehicleData.value = VehicleData()
            primaryPackProtocol = null // see disconnect()'s note on this line
            clearControllerConfigSources()
            // The funnel was installed in the same critical section as the
            // orchestrator, so it belongs to the same failed attempt — the
            // identity guard above covers both.
            closeSampleFunnelLocked()
        }
    }

    /**
     * [clearOrchestratorLocked] for callers that do NOT hold [sessionLock].
     * Every [doConnect] failure path except the prep-abort one (which already
     * runs inside a locked section) uses this.
     */
    private suspend fun clearOrchestratorAfterFailure(installed: VehicleConnection?) {
        if (installed == null) return
        sessionLock.withLock { clearOrchestratorLocked(installed) }
    }

    // ----- Link state fold -----

    /**
     * Move one link to [status] and refold the vehicle's [ConnectionState] —
     * THE one place a link status becomes a vehicle state. The fold:
     *
     *  - any link ONLINE → [ConnectionState.Connected];
     *  - none online, any CONNECTING → [ConnectionState.Connecting];
     *  - all down, any RECONNECTING → [ConnectionState.Reconnecting] with the
     *    first retrying link's attempt / reason;
     *  - all FAILED → [ConnectionState.Failed] with the first link's reason.
     *
     * A single-link vehicle degenerates to exactly the pre-multi-link state
     * machine: its one link's transitions produce the same writes, in the
     * same order, that used to be inlined at each call site.
     *
     * The fold only fires while [link] is still installed — a straggler
     * transition on a superseded link (an old loop outliving a new connect,
     * a late drop report after [disconnect]) must never clobber the state the
     * current owner wrote.
     *
     * @return true when this transition moved the vehicle INTO Connected —
     * the moment the old code ran its `Connected → serviceStart → touch`
     * tail, so a link coming online behind an already-Connected vehicle does
     * not restart the service.
     */
    private fun setLinkState(
        link: PackLink,
        status: LinkStatus,
        attempt: Int = 0,
        reason: String? = null
    ): Boolean {
        val becameConnected = synchronized(linkStateLock) {
            if (!scope.isActive || recordingShutdownRequested) return@synchronized false
            // Only a live, installed link entering reconnect has actually dropped. Intentional
            // removals, failed initial dials and subsequent attempts never cross this edge.
            if (link.status == LinkStatus.ONLINE && status == LinkStatus.RECONNECTING &&
                !userInitiatedDisconnect && links.any { it === link }
            ) {
                val vehicle = _activeVehicle.value?.takeIf { it.id == link.vehicle?.id } ?: link.vehicle
                if (vehicle != null) {
                    val address = link.spec.address
                    val label = if (links.size == 1) null else
                        vehicle.controllers.firstOrNull { it.address == address }?.label
                            ?: vehicle.packs.firstOrNull { it.bmsAddress == address }?.label
                    losses.trySend(LinkLoss(vehicle, label))
                }
            }
            link.status = status
            link.reconnectAttempt = attempt
            if (reason != null) link.lastReason = reason
            val current = links
            if (current.none { it === link }) false else refoldConnectionStateLocked(current)
        }
        publishActiveDiagnosticLinks()
        return becameConnected
    }

    private fun publishActiveDiagnosticLinks() {
        val snapshots = synchronized(linkStateLock) {
            val onlineLinks = links.filter { it.status == LinkStatus.ONLINE }
            val retainedAddresses = onlineLinks.map { it.spec.address }.toSet()
            protocolDiagnosticsByAddress.keys.retainAll(retainedAddresses)
            linkStatsByAddress.keys.filter { it !in retainedAddresses }.forEach { retireStatsLocked(it) }
            diagnosticBatteriesByAddress.keys.retainAll(retainedAddresses)
            diagnosticControllersByAddress.keys.retainAll(retainedAddresses)
            onlineLinks.map { link ->
                val identity = link.spec.ownedControllers.mapNotNull { source ->
                    link.vehicle?.controllers?.firstOrNull { it.index == source.globalIndex }?.controllerType?.name
                }.distinct().takeIf { it.isNotEmpty() }?.joinToString("/")
                val decoded = protocolDiagnosticsByAddress[link.spec.address]
                val stats = linkStatsByAddress[link.spec.address]
                BleDiagnosticLink(link.spec.address, cachedAdvertisement(link.spec.address)?.name,
                    link.spec.protocolKind.name, identity, decoded?.hardwareCode, decoded?.model, decoded?.firmwareVersion,
                    diagnosticBatteriesByAddress[link.spec.address]?.values?.sortedBy { it.localPackIndex }.orEmpty(),
                    diagnosticControllersByAddress[link.spec.address]?.values?.sortedBy { it.localControllerIndex }.orEmpty(),
                    facts = stats?.facts.orEmpty(), framesPerSecond = stats?.framesPerSecond, reconnects = link.reconnects,
                    statsAtEpochMillis = stats?.atEpochMillis, rejectedFrames = stats?.rejectedFrames.orEmpty())
            }
        }
        diagnosticBuffer.updateActiveLinks(snapshots, synchronized(linkStateLock) { retiredRings.snapshot() })
    }

    private fun retainDiagnosticBattery(
        link: PackLink,
        localIndex: Int,
        globalIndex: Int,
        data: BmsData,
    ) {
        synchronized(linkStateLock) {
            if (links.none { it === link }) return
            val identity = link.vehicle?.packs?.firstOrNull { it.index == globalIndex }?.bmsType?.name
            diagnosticBatteriesByAddress.getOrPut(link.spec.address) { mutableMapOf() }[localIndex] =
                BleDiagnosticBatterySample(localIndex, globalIndex, identity, data)
        }
        publishActiveDiagnosticLinks()
    }

    private fun retainDiagnosticController(
        link: PackLink,
        localIndex: Int,
        globalIndex: Int?,
        data: ControllerData,
    ) {
        synchronized(linkStateLock) {
            if (links.none { it === link }) return
            val identity = globalIndex?.let { index ->
                link.vehicle?.controllers?.firstOrNull { it.index == index }?.controllerType?.name
            }
            diagnosticControllersByAddress.getOrPut(link.spec.address) { mutableMapOf() }[localIndex] =
                BleDiagnosticControllerSample(localIndex, globalIndex, identity, data)
        }
        publishActiveDiagnosticLinks()
    }

    /**
     * Keep burst write health on its own [PackLink]. A sibling state transition
     * re-folds from this record instead of erasing the fault into vehicle-wide
     * state, and an accepted write clears only this link's streak.
     */
    private fun recordLinkPollWriteFailure(link: PackLink, failure: Exception) = synchronized(linkStateLock) {
        val current = links
        if (current.none { it === link }) return@synchronized
        link.consecutivePollWriteFailures += 1
        link.lastPollWriteFailure = failure.message ?: failure::class.simpleName
        // A poll that cannot reach the wire is a more specific diagnosis than
        // a prior no-decode report. It must not leave the rider with both.
        link.notificationsNotUnderstood = false
        refoldConnectionStateLocked(current)
    }

    private fun clearLinkPollWriteFailures(link: PackLink) = synchronized(linkStateLock) {
        val current = links
        if (current.none { it === link }) return@synchronized
        if (link.consecutivePollWriteFailures == 0 && link.lastPollWriteFailure == null) {
            return@synchronized
        }
        link.consecutivePollWriteFailures = 0
        link.lastPollWriteFailure = null
        refoldConnectionStateLocked(current)
    }

    /** Keep the "wrong question" diagnosis on its owning plain-VESC link. */
    private fun recordLinkNotUnderstood(link: PackLink) = synchronized(linkStateLock) {
        val current = links
        if (current.none { it === link } || link.notificationsNotUnderstood) return@synchronized
        link.notificationsNotUnderstood = true
        refoldConnectionStateLocked(current)
    }

    /** A real decode supersedes the earlier no-decode diagnosis on this link only. */
    private fun clearLinkNotUnderstood(link: PackLink) = synchronized(linkStateLock) {
        val current = links
        if (current.none { it === link } || !link.notificationsNotUnderstood) return@synchronized
        link.notificationsNotUnderstood = false
        refoldConnectionStateLocked(current)
    }

    /**
     * The fold body itself, factored out of [setLinkState] so a structural
     * change to the link list — [disconnectLink] dropping one link — can
     * recompute [ConnectionState] from the surviving links without
     * hand-rolling a second copy of the fold. [current] must be non-empty
     * (an empty link list is the "nothing connected" state, which
     * [disconnectLink] handles by degenerating to [disconnect] instead of
     * calling this).
     *
     * PRECONDITION: caller holds [linkStateLock] — the fold must never read a
     * half-updated link, exactly as [setLinkState]'s callers require.
     *
     * @return true when this recompute moved the vehicle INTO Connected.
     */
    private fun refoldConnectionStateLocked(current: List<PackLink>): Boolean {
        val wasConnected = _connectionState.value is ConnectionState.Connected
        val vehicle = current.first().vehicle
        _connectionState.value = when {
            current.any { it.status == LinkStatus.ONLINE } ->
                ConnectionState.Connected(
                    vehicle = vehicle,
                    linkWriteFailures = current.mapNotNull { link ->
                        val message = link.lastPollWriteFailure ?: return@mapNotNull null
                        if (link.consecutivePollWriteFailures == 0) return@mapNotNull null
                        ConnectionState.LinkWriteFailure(
                            address = link.spec.address,
                            consecutiveFailures = link.consecutivePollWriteFailures,
                            lastFailure = message
                        )
                    },
                    linkNotUnderstood = current.mapNotNull { link ->
                        link.spec.address.takeIf { link.notificationsNotUnderstood }
                            ?.let(ConnectionState::LinkNotUnderstood)
                    },
                    linkReconnecting = current.mapNotNull { link ->
                        if (link.spec.ownedControllers.isEmpty()) return@mapNotNull null
                        val reconnecting = link.status == LinkStatus.RECONNECTING ||
                            (link.status != LinkStatus.ONLINE &&
                                link.reconnectJob != null &&
                                link.lastReason.isNotEmpty())
                        if (!reconnecting) return@mapNotNull null
                        ConnectionState.LinkReconnecting(
                            address = link.spec.address,
                            attempt = link.reconnectAttempt,
                            reason = link.lastReason
                        )
                    }
                )
            current.any { it.status == LinkStatus.CONNECTING } ->
                ConnectionState.Connecting(vehicle)
            current.any { it.status == LinkStatus.RECONNECTING } ->
                current.first { it.status == LinkStatus.RECONNECTING }
                    .let { ConnectionState.Reconnecting(it.reconnectAttempt, it.lastReason) }
            else ->
                ConnectionState.Failed(current.first().lastReason.ifEmpty { "Connection failed" })
        }
        return !wasConnected && _connectionState.value is ConnectionState.Connected
    }

    // ----- Connect: one vehicle, N links -----

    private suspend fun doConnect(address: String, type: BmsType?, vehicle: Vehicle?): Result<Unit> {
        val intent = try { prepareConnectionIntent() }
        catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (error: Exception) { return Result.failure(error) }
        val unavailableReason = bleUnavailableReason(
            bleAvailability(bleAdapterStateProvider.isBluetoothEnabled())
        )
        if (unavailableReason != null) {
            sessionLock.withLock {
                ensureConnectionAllowed()
                if (connectionIntent !== intent) return Result.failure(IllegalStateException("Connection request superseded"))
                _connectionState.value = ConnectionState.Failed(unavailableReason)
            }
            println("[VOLTY-BLE] connect skipped: $unavailableReason")
            return Result.failure(IllegalStateException(unavailableReason))
        }

        println("[VOLTY-BLE] doConnect: starting addr=$address type=$type vehicle=${vehicle?.name}")
        // Tracks the orchestrator THIS attempt installed, so every failure
        // path (including the catch-all below) can undo exactly its own
        // installation and nothing else's.
        var installedOrchestrator: VehicleConnection? = null
        return try {
            // User-initiated entry — clear the disconnect flag and tear down
            // every existing link's ownership under the lock so a concurrent
            // disconnect() sees a consistent view. The outgoing links'
            // reconnect loops are deliberately NOT cancelled here (the old
            // code could not cancel its single loop either — this method may
            // be reached from a stack the loop owns); they stop on their own
            // via the link-identity guard once the new list is installed.
            val outgoingHistory = sessionLock.withLock {
                ensureConnectionAllowed()
                if (connectionIntent !== intent) return Result.failure(IllegalStateException("Connection request superseded"))
                val outgoing = links.mapNotNull { it.session }
                userInitiatedDisconnect = false
                for (l in links) {
                    l.session = null
                }
                clearControllerConfigSources()
                // Connecting to a real BMS kills any running demo simulation.
                demoJob?.cancel()
                demoJob = null
                outgoing
            }
            tearDownRemovedSessionsWithHistory(outgoingHistory)
            currentCoroutineContext().ensureActive()
            // Connecting to a DIFFERENT device (picker switch without an explicit
            // disconnect, or a real connect right after demo) must not mix the
            // previous battery's samples into the new graph. Reconnects to the
            // same address keep the buffer so the graph survives link drops.
            // primaryAddress, the same identity [connect] hands us as
            // [address] — and the only one that does not throw when the
            // previously active vehicle stores no packs.
            sessionLock.withLock {
                ensureConnectionAllowed()
                if (connectionIntent !== intent) return Result.failure(IllegalStateException("Connection request superseded"))
                val previousAddress = _activeVehicle.value?.primaryAddress
                if (previousAddress != null && previousAddress != address) {
                    ringBuffer.clear()
                    _activeData.value = BmsData()
                    // Same reasoning on the motion side: a different device's
                    // motion must not bleed into the new vehicle's graph / flow.
                    motionRingBuffer.clear()
                    _activeMotion.value = ControllerData()
                    // Same reasoning on the vehicle-level snapshot: without this,
                    // a stale demo (or previous real vehicle's) packs/aggregate
                    // survive into the new connection and RideDashboardComponent's
                    // BATTERY tile shows the WRONG vehicle's SoC/voltage until the
                    // new vehicle's first sample overwrites it. Reachable via the
                    // Picker's "+ Add battery" from a live demo session, which
                    // connects without disconnecting first.
                    _activeVehicleData.value = VehicleData()
                    primaryPackProtocol = null // see disconnect()'s note on this line
                    clearControllerConfigSources()
                }
                // Initial state, written directly: the links are not installed yet,
                // so the fold cannot own this first transition. From installation
                // on, every state write goes through [setLinkState].
                _connectionState.value = ConnectionState.Connecting(vehicle)
                _activeVehicle.value = vehicle

            }
            val specs = effectiveLinkSpecs(vehicle, address, type)
            val newLinks = specs.map { PackLink(spec = it, vehicle = vehicle) }
            val orchestrator = buildOrchestrator(vehicle, address, type)
            installedOrchestrator = orchestrator
            // Install under the lock: the failure cleanup below is an
            // identity-guarded check-then-write, and it can only be safe if
            // the competing writer — a concurrent connect / reconnect attempt
            // installing ITS orchestrator — is serialised against it. The
            // funnel and the link list are installed in the SAME critical
            // section (replacing the previous connection's, whose consumer
            // ends when its channel closes) so orchestrator, funnel and links
            // always belong to the same attempt; launching inside the section
            // is fine — the consumer runs undispatched only to its first
            // channel receive, before any sample transaction takes the lock.
            sessionLock.withLock {
                ensureConnectionAllowed()
                if (connectionIntent !== intent) return Result.failure(IllegalStateException("Connection request superseded"))
                val channel = sampleFunnelChannel()
                vehicleConnection = orchestrator
                closeSampleFunnelLocked()
                sampleChannel = channel
                sampleConsumerJob = launchSampleConsumer(channel, orchestrator)
                links = newLinks
                // Planned in the SAME critical section as the links they
                // describe: a handoff naming an address no longer installed is
                // exactly the divergence releaseDirectLinkIfHostedReported has
                // to fail closed on, so the two must never be published apart.
                aliasHandoffs = planHandoffs(vehicle, address, type)
                yieldedLinks = emptyList()
                // The hold-down belongs to the plan it damps: carried into a new
                // connection it would refuse that connection's FIRST release.
                lastReRaiseAtMsByGateway = emptyMap()
                lastConnectionTarget = ConnectionTarget(vehicle, address, type)
            }

            prepareHistoryForInstalledLinks(newLinks, vehicle?.id ?: GUEST_VEHICLE_ID_PREFIX + address, vehicle)

            // Raise the links. A single link runs INLINE in this coroutine —
            // the exact pre-multi-link call shape, preserving its cancellation
            // and ordering behaviour to the byte. Several links run
            // concurrently, each started linkStaggerMs after the previous
            // (simultaneous GATT connects are flaky on Android), inside
            // coroutineScope so a superseding connect / disconnect cancelling
            // THIS coroutine takes the whole fan-out down with it.
            val results: List<Result<Unit>> =
                if (newLinks.size == 1) {
                    listOf(connectLinkAttempt(newLinks[0], isReconnectAttempt = false))
                } else {
                    coroutineScope {
                        newLinks.mapIndexed { i, link ->
                            async {
                                if (i > 0) delay(i * BleConfig.linkStaggerMs)
                                connectLinkAttempt(link, isReconnectAttempt = false)
                            }
                        }.awaitAll()
                    }
                }

            if (newLinks.none { it.status == LinkStatus.ONLINE }) {
                // Every link failed (or the connect was aborted): the fold has
                // already published Failed / left Connecting for disconnect()
                // to overwrite — mirror the old failure tail: drop what this
                // attempt installed and report the first error.
                val firstFailure = results.firstNotNullOfOrNull { it.exceptionOrNull() }
                    ?: IllegalStateException("Connection failed")
                clearOrchestratorAfterFailure(orchestrator)
                return Result.failure(firstFailure)
            }
            // Partial initial connect: at least one link answered, so the
            // vehicle is Connected (the fold already says so). The links that
            // did not answer are pushed by their own background loops instead
            // of failing the whole connect — no "wait for all".
            startRetriesForMissingLinks(newLinks)
            Result.success(Unit)
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Deliberately NO orchestrator cleanup here: cancellation means a
            // newer connect / disconnect superseded this attempt and owns the
            // field now; clearing from a late-running cancelled coroutine
            // could clobber the successor's freshly installed orchestrator.
            throw e
        } catch (e: Exception) {
            publishConnectionFailure(intent, readableBleFailureReason(e))
            clearOrchestratorAfterFailure(installedOrchestrator)
            Result.failure(e)
        }
    }

    /**
     * One connect attempt for ONE link — the per-address body of what
     * doConnect used to inline for its single session, preserved
     * transition-for-transition (state writes now via [setLinkState], whose
     * single-link fold produces the identical sequence): resolve the
     * advertisement, raise the session, install it under [sessionLock] with
     * the userInitiatedDisconnect prep check, connect, re-check the flag
     * after the suspension, then Connected → serviceStart → touch.
     *
     * [isReconnectAttempt] gates the pipeline rebuild: every pre-multi-link
     * reconnect attempt rebuilt the orchestrator and funnel from scratch, and
     * the degenerate single-link path must keep doing so — but only when NO
     * sibling link is up or mid-attempt, because a live sibling is actively
     * feeding the current pipeline and replacing it would orphan that link's
     * channel. Initial attempts never rebuild: doConnect just installed the
     * pipeline they feed.
     */
    private suspend fun connectLinkAttempt(
        link: PackLink,
        isReconnectAttempt: Boolean
    ): Result<Unit> {
        ensureConnectionAllowed()
        var historyProtocol: Any? = null
        var completed = false
        val vehicle = link.vehicle
        val address = link.spec.address
        // NOT `protocolKind.toBmsType()`: that THROWS for a controller kind by
        // design. Downstream this value is only the guest fallback's pack
        // template, which a controller link never needs.
        val type = link.spec.protocolKind.batteryBmsTypeOrNull()
        // Tracks the orchestrator THIS attempt installed (rebuild path only),
        // so every failure path can undo exactly its own installation.
        var installedOrchestrator: VehicleConnection? = null
        val unavailableReason = bleUnavailableReason(
            bleAvailability(bleAdapterStateProvider.isBluetoothEnabled())
        )
        if (unavailableReason != null) {
            setLinkState(link, LinkStatus.FAILED, reason = unavailableReason)
            return Result.failure(IllegalStateException(unavailableReason))
        }
        return try {
            // Retraction: the old implementation joined the previous session under
            // sessionLock. Its callbacks/queued facts can need that lock: detach here,
            // then join and reconcile recording outside it.
            val outgoingHistory = sessionLock.withLock {
                beforeReconnectTeardownForTest?.invoke()
                val outgoing = link.session
                link.session = null
                outgoing
            }
            tearDownRemovedSessionWithHistory(outgoingHistory)
            setLinkState(
                link,
                status = if (isReconnectAttempt) LinkStatus.RECONNECTING else LinkStatus.CONNECTING,
                attempt = if (isReconnectAttempt) link.reconnectAttempt else 0
            )
            // The protocol instance is shared by the enrichment funnel and
            // the session — both must read the same decode state. Plain
            // object, no I/O; constructing it this early cannot fail. Built
            // from the SPEC (not a bare BmsType) so a controller link gets its
            // controller's own VescProtocol — a MotionSource, which is what
            // makes ConnectionSession.onMotionSample fire.
            if (link.spec.protocolKind == ProtocolKind.BEGODE && begodeCurrentSettings?.value == null) {
                withTimeoutOrNull(1_000L) { begodeCurrentSettings?.first { it != null } }
            }
            val protocol = createProtocol(link.spec, vehicle)
            historyProtocol = protocol
            val channel: Channel<Sample> = sessionLock.withLock {
                if (links.none { it === link }) {
                    return Result.failure(IllegalStateException("Link superseded"))
                }
                if (isReconnectAttempt && links.none {
                        it !== link &&
                            (it.status == LinkStatus.ONLINE ||
                                it.status == LinkStatus.CONNECTING ||
                                it.session != null)
                    }
                ) {
                    installedOrchestrator = rebuildPipelineLocked(vehicle, address, type)
                }
                sampleChannel
                    ?: return Result.failure(IllegalStateException("No sample funnel"))
            }
            val sessionOwnership = SampleSessionOwnership {
                links.any { it === link } && link.session?.ownsProtocol(protocol) == true
            }
            val onSample = makeLinkOnSample(
                sessionOwnership = sessionOwnership,
                protocol = protocol,
                socVehicle = socVehicleFor(vehicle, address, type),
                channel = channel,
                // THIS is where the local→global seam is populated: the
                // session speaks indices local to its protocol, the shared
                // funnel is keyed by the vehicle's global pack indices.
                localToGlobal = link.spec::globalPackIndex,
                onDiagnosticSample = { localIndex, globalIndex, data ->
                    retainDiagnosticBattery(link, localIndex, globalIndex, data)
                }
            )

            val advertisement = resolveAdvertisement(address)
            if (advertisement == null) {
                setLinkState(link, LinkStatus.FAILED, reason = "Device not found")
                clearOrchestratorAfterFailure(installedOrchestrator)
                return Result.failure(IllegalStateException("Device not found"))
            }

            if (protocol is TeverunProtocol) advertisement.name?.let(protocol::identify)
            val peripheral = Peripheral(advertisement)
            val liveBegodeAdvertisement = BmsTypeDetector.detect(
                name = advertisement.name,
                serviceUuids = advertisement.uuids.map { it.toString().lowercase() }
            ) == BmsType.BEGODE
            val session = ConnectionSession(
                parentScope = scope,
                peripheral = peripheral,
                protocol = protocol,
                vehicle = vehicle,
                liveBegodeAdvertisement = liveBegodeAdvertisement,
                connectionState = _connectionState,
                onBurstPollWriteFailure = { failure -> recordLinkPollWriteFailure(link, failure) },
                onBurstPollWriteSuccess = { clearLinkPollWriteFailures(link) },
                onPlainVescNotificationsNotUnderstood = { recordLinkNotUnderstood(link) },
                onPlainVescDecode = { clearLinkNotUnderstood(link) },
                onNotification = { bytes ->
                    diagnosticBuffer.appendNotification(
                        timestampEpochMillis = Clock.System.now().toEpochMilliseconds(),
                        address = address,
                        name = advertisement.name,
                        protocol = link.spec.protocolKind.name,
                        notifyUuid = protocol.uuids.notifyCharUuid,
                        bytes = bytes,
                    )
                },
                onLinkStats = { framesPerSecond, facts ->
                    synchronized(linkStateLock) {
                        if (links.any { it === link }) linkStatsByAddress[address] = LinkStats(framesPerSecond, facts, Clock.System.now().toEpochMilliseconds(), protocol.rejectedFrames())
                    }
                },
                onProtocolDiagnostics = { values ->
                    synchronized(linkStateLock) {
                        if (links.any { it === link }) {
                            if (values == null) protocolDiagnosticsByAddress.remove(address)
                            else protocolDiagnosticsByAddress[address] = values
                        }
                    }
                    publishActiveDiagnosticLinks()
                },
                onSample = onSample,
                onMotionSample = makeLinkOnMotionSample(
                    link.spec,
                    channel,
                    sessionOwnership = sessionOwnership,
                    onDiagnosticSample = { localIndex, globalIndex, data ->
                        retainDiagnosticController(link, localIndex, globalIndex, data)
                    }
                ),
                telemetryCapture = makeHistoryTelemetryCapture(protocol, link, sessionOwnership, channel),
                onDropDetected = { reason ->
                    // Retire ingress immediately: teardown is deferred to avoid
                    // joining the state/watchdog job from its own callback.
                    sessionOwnership.retire()
                    historyTelemetryIngress?.retireNativeAttempt(protocol)
                    // The session detected a drop. Schedule THIS link's
                    // reconnect — unless the user disconnected in the meantime.
                    onLinkDrop(link, reason) { link.session?.ownsProtocol(protocol) == true }
                }
            )

            // Install the session under the lock so a racing disconnect()
            // can't see a partially-set state.
            sessionLock.withLock {
                ensureConnectionAllowed()
                if (userInitiatedDisconnect) {
                    // Someone called disconnect() while we were preparing —
                    // honour it: don't even attempt to bring the link up.
                    println("[VOLTY-BLE] link $address: aborted, userInitiatedDisconnect set during prep")
                    // Already inside sessionLock — use the locked variant, the
                    // mutex is not reentrant.
                    clearOrchestratorLocked(installedOrchestrator)
                    return Result.failure(IllegalStateException("Disconnect requested"))
                }
                if (links.none { it === link }) {
                    clearOrchestratorLocked(installedOrchestrator)
                    return Result.failure(IllegalStateException("Link superseded"))
                }
                link.session = session
                protocolDiagnosticsByAddress.remove(address)
                retireStatsLocked(address)
                diagnosticBatteriesByAddress.remove(address)
                diagnosticControllersByAddress.remove(address)
            }

            val connectResult = session.connect()
            ensureConnectionAllowed()
            if (connectResult.isFailure) {
                val err = connectResult.exceptionOrNull()?.message ?: "Connection failed"
                setLinkState(link, LinkStatus.FAILED, reason = err)
                println("[VOLTY-BLE] link $address: $err")
                sessionLock.withLock {
                    if (link.session === session) link.session = null
                }
                session.tearDown()
                clearOrchestratorAfterFailure(installedOrchestrator)
                return Result.failure(IllegalStateException(err))
            }

            // Re-check after suspension: did the user disconnect while we were
            // mid-handshake?
            val shouldAbort = sessionLock.withLock {
                if (userInitiatedDisconnect) {
                    println("[VOLTY-BLE] link $address: post-connect, disconnect was requested — tearing down")
                    if (link.session === session) link.session = null
                    true
                } else false
            }
            if (shouldAbort) {
                session.tearDown()
                clearOrchestratorAfterFailure(installedOrchestrator)
                return Result.failure(IllegalStateException("Disconnect requested"))
            }

            val becameConnected = setLinkState(link, LinkStatus.ONLINE)
            publishActiveDiagnosticLinks()
            println("[VOLTY-BLE] link $address up (${vehicle?.name ?: "guest"})")
            if (becameConnected) {
                serviceStart()
                // Guests are transient — never write them to the saved-vehicle store.
                if (vehicle != null && !vehicle.isGuest) vehicleRepository.touch(vehicle.id)
            }
            completed = true
            Result.success(Unit)
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Retraction/clarification: NO cleanup means native orchestrator state, as in
            // doConnect. Exact recording-attempt retirement in finally cannot touch a successor.
            throw e
        } catch (e: Exception) {
            val reason = readableBleFailureReason(e)
            setLinkState(link, LinkStatus.FAILED, reason = reason)
            clearOrchestratorAfterFailure(installedOrchestrator)
            Result.failure(e)
        } finally {
            if (!completed) historyProtocol?.let { protocol ->
                // Recording-only exact-attempt retirement cannot clobber a successor's BLE state.
                withContext(kotlinx.coroutines.NonCancellable) {
                    historyTelemetryIngress?.retireNativeAttempt(protocol)
                }
            }
        }
    }

    /**
     * Replace the orchestrator + funnel with fresh ones — what every
     * pre-multi-link reconnect attempt did by re-running doConnect. Called
     * only from [connectLinkAttempt] when no sibling link is feeding the
     * current pipeline.
     *
     * PRECONDITION: caller holds [sessionLock] — this is the same install
     * block doConnect runs, minus the link list (the links persist across
     * their attempts).
     */
    private fun rebuildPipelineLocked(vehicle: Vehicle?, address: String, type: BmsType?): VehicleConnection {
        val orchestrator = buildOrchestrator(vehicle, address, type)
        val channel = sampleFunnelChannel()
        // The old orchestrator's last snapshot belongs to a dead BLE session.
        // Clear it before publishing the replacement so the reconnect gap
        // takes the existing offline presentation until fresh samples arrive.
        _activeVehicleData.value = VehicleData() // reconnect boundary
        _activeData.value = BmsData() // reconnect boundary legacy flow
        vehicleConnection = orchestrator
        closeSampleFunnelLocked()
        sampleChannel = channel
        sampleConsumerJob = launchSampleConsumer(channel, orchestrator) // replacement consumer
        return orchestrator
    }

    /**
     * The initial-partial tail of [doConnect]: at least one link is online,
     * so the links that failed their first attempt are handed to their own
     * background reconnect loops instead of failing the connect. Never
     * called when the whole connect failed — that path keeps the old
     * "Failed, no retry" semantics a single-link vehicle always had.
     */
    private fun startRetriesForMissingLinks(newLinks: List<PackLink>) {
        if (userInitiatedDisconnect) return
        for (l in newLinks) {
            if (l.status != LinkStatus.FAILED) continue
            val reason = l.lastReason.ifEmpty { "Initial connect failed" }
            setLinkState(l, LinkStatus.RECONNECTING, attempt = 0, reason = reason)
            startLinkReconnectLoop(l, initialReason = reason)
        }
    }

    private suspend fun resolveAdvertisement(address: String): com.juul.kable.Advertisement? {
        val cached = cachedAdvertisement(address)
        if (cached != null) return cached
        val found = withTimeoutOrNull(BleConfig.advertisementSearchMs) {
            nonBlockingBleScanner().advertisements.first { it.identifier.toString() == address }
        }
        if (found != null) cacheAdvertisement(address, found)
        return found
    }

    private suspend fun onLinkDrop(link: PackLink, reason: String, ownsAttempt: () -> Boolean = { true }) {
        var energySave: (suspend (VehicleEnergyStore) -> Unit)? = null
        val recovery = sessionLock.withLock {
            if (userInitiatedDisconnect) {
                println("[VOLTY-BLE] onLinkDrop ignored — user disconnected")
                return
            }
            // React only while THIS link is still installed and believed up —
            // identity rejects callbacks from a superseded plan. Capture the
            // owning orchestrator in the same transaction so the deferred
            // re-raise below can reject a later replacement too.
            val believedUp = synchronized(linkStateLock) {
                links.any { it === link } && ownsAttempt() &&
                    (link.status == LinkStatus.ONLINE || link.status == LinkStatus.CONNECTING)
            }
            if (!believedUp) return@withLock null
            if (links.none { it !== link && (it.status == LinkStatus.ONLINE || it.status == LinkStatus.CONNECTING) }) {
                energySave = vehicleConnection?.energy?.let { tracker ->
                    tracker.finish()
                    energySaveOf(tracker)?.also {
                        tracker.lastSaveAtMs = nowMs()
                        tracker.savedCapacityLearningRevision = tracker.capacityLearningRevision
                    }
                }
            }
            // Leave the up state BEFORE starting the loop — its "already
            // online" guard would otherwise short-circuit on the very first
            // iteration and the link would never come back. The dead session
            // is NOT torn down here: onDropDetected is invoked from inside
            // the session's own state/watchdog jobs, and tearDown()
            // cancelAndJoin-ing the calling job would deadlock. The next
            // attempt in the loop tears it down safely. The fold keeps the
            // vehicle Connected while any sibling is still up.
            vehicleConnection?.markControllersOffline(
                link.spec.ownedControllers.map { it.globalIndex }
            )
            setLinkState(link, LinkStatus.RECONNECTING, attempt = 0, reason = reason)
            val reconnect = startLinkReconnectLoop(
                link,
                initialReason = reason,
                start = CoroutineStart.LAZY
            )
            // Part C §5: if this is the head unit a direct BMS link was
            // yielded to, that link has to come back NOW — while the gateway
            // is merely reconnecting, not after it gives up. Inside the
            // believedUp guard so a duplicate drop report (state event plus
            // watchdog for one death) cannot raise the link twice.
            //
            // LOAD-BEARING, and easy to break from a distance: the re-raise
            // depends on the line above it NOT tearing this link's session
            // down. The returning link reconnects with isReconnectAttempt =
            // true, and that path rebuilds the whole pipeline — resetting
            // every pack's state — unless some sibling still holds a session.
            // While the gateway is merely reconnecting it still holds its own,
            // so the orchestrator survives. Tear the session down here and the
            // re-raise starts wiping the vehicle's state instead of restoring
            // one link of it.
            vehicleConnection to reconnect
        } ?: return
        try {
            val save = energySave
            val store = energyStore
            if (save != null && store != null) saveEnergyLogged(store, save)
            recovery.first?.let { orchestrator ->
                beforeDropReraiseForTest?.invoke()
                reRaiseYieldedLinksFor(orchestrator, link.spec.address)
            }
        } finally {
            // Starting is the callback's final non-suspending action. The job
            // was installed lazily under sessionLock (so duplicate drops see
            // one loop), but cannot enter old-session teardown until this drop
            // has completed every owner-validated re-raise step that may need
            // the same mutex.
            recovery.second.start()
        }
    }

    private fun startLinkReconnectLoop(
        link: PackLink,
        initialReason: String,
        start: CoroutineStart = CoroutineStart.DEFAULT
    ): Job {
        val address = link.spec.address
        link.reconnectJob?.cancel()
        link.reconnects++
        println("[VOLTY-BLE] reconnect loop[$address]: starting reason=$initialReason")
        val reconnect = scope.launch(start = start) {
            var attempt = 0
            while (isActive) {
                // Honour user-initiated disconnect, vehicle clearance,
                // supersession by a newer connect, and "already online by
                // some other path".
                if (userInitiatedDisconnect) {
                    println("[VOLTY-BLE] reconnect loop[$address]: userInitiatedDisconnect — stopping")
                    return@launch
                }
                if (_activeVehicle.value == null && link.vehicle != null) {
                    println("[VOLTY-BLE] reconnect loop[$address]: vehicle cleared — stopping")
                    return@launch
                }
                if (links.none { it === link }) {
                    println("[VOLTY-BLE] reconnect loop[$address]: link superseded — stopping")
                    return@launch
                }
                if (link.status == LinkStatus.ONLINE) {
                    println("[VOLTY-BLE] reconnect loop[$address]: already online — stopping")
                    return@launch
                }
                attempt++
                println("[VOLTY-BLE] reconnect loop[$address]: attempt #$attempt")
                val result = connectLinkAttempt(link, isReconnectAttempt = true)
                if (result.isSuccess) {
                    println("[VOLTY-BLE] reconnect loop[$address]: attempt #$attempt succeeded")
                    return@launch
                }
                if (userInitiatedDisconnect) {
                    println("[VOLTY-BLE] reconnect loop[$address]: disconnect requested mid-attempt — stopping")
                    return@launch
                }
                println("[VOLTY-BLE] reconnect loop[$address]: attempt #$attempt failed — ${result.exceptionOrNull()?.message}")
                // Settle into Reconnecting BETWEEN attempts so the UI sees a
                // stable "trying again, attempt #N" message instead of the
                // Connecting → Failed flicker the attempt emits internally
                // (the fold masks that flicker entirely while a sibling link
                // keeps the vehicle Connected).
                setLinkState(link, LinkStatus.RECONNECTING, attempt = attempt, reason = initialReason)
                val delayMs = if (attempt < BleConfig.reconnectBackoffAfter)
                    BleConfig.reconnectDelayMs
                else
                    BleConfig.reconnectDelayAfter10Ms
                delay(delayMs)
            }
        }
        link.reconnectJob = reconnect
        return reconnect
    }

    /** Only for sessions whose native ownership was removed; caller must not hold sessionLock. */
    private suspend fun tearDownRemovedSessionWithHistory(session: ConnectionSession?) {
        if (session == null) return
        tearDownRemovedSessionsWithHistory(listOf(session))
    }

    private suspend fun tearDownRemovedSessionsWithHistory(sessions: List<ConnectionSession>) {
        completeDetachedSessionCleanup(sessions, { it.tearDown() }, {
            historyTelemetryIngress?.retireNativeAttempt(it.recordingAttempt)
        })
    }

    private class AcceptedDisconnect(
        val intent: Any, val sessions: List<ConnectionSession>, val reconnects: List<Job>,
        val demo: Job?, cleanup: suspend (AcceptedDisconnect) -> Unit,
    ) {
        val receipt = CompletableDeferred<Result<Unit>>()
        val cleanupOwner = SessionTeardownOwner { cleanup(this) }
    }

    override suspend fun disconnect() = disconnect(allowDuringShutdown = false)

    private suspend fun disconnect(allowDuringShutdown: Boolean) {
        // Admission and terminal-shutdown delegation share the same mutex: a
        // negative is either already accepted with its original resources, or
        // joins shutdown without independently releasing its BLE service early.
        var energySave: (suspend (VehicleEnergyStore) -> Unit)? = null
        var pwmEstimator: PwmEstimator? = null
        val accepted = sessionLock.withLock {
            if (recordingShutdownRequested && !allowDuringShutdown) return@withLock null
            val disconnectIntent = Any()
            connectionIntent = disconnectIntent
            userInitiatedDisconnect = true
            // Capture what the energy model learned while the pipeline is still current; written below,
            // outside the lock, before the native release.
            energySave = vehicleConnection?.energy?.let { tracker ->
                tracker.finish()
                energySaveOf(tracker)
            }
            pwmEstimator = vehicleConnection?.pwm
            val current = links
            val sessionsToTear = current.mapNotNull { it.session }
            val reconnectsToCancel = current.mapNotNull { it.reconnectJob }
            for (l in current) {
                l.session = null
                l.reconnectJob = null
            }
            links = emptyList()
            // The connection is over: nothing is owed a re-raise, and a plan
            // that outlived its links would be read by the NEXT connection's
            // first sample before doConnect replaced it.
            aliasHandoffs = emptyList()
            yieldedLinks = emptyList()
            // The hold-down belongs to the plan it damps: carried into a new
            // connection it would refuse that connection's FIRST release.
            lastReRaiseAtMsByGateway = emptyMap()
            val demoToCancel = demoJob
            demoJob = null
            // Forget the target so a later onAppResumed cannot resurrect it.
            lastConnectionTarget = null
            AcceptedDisconnect(disconnectIntent, sessionsToTear, reconnectsToCancel, demoToCancel,
                ::cleanupAcceptedDisconnect).also { pendingDisconnects += it }
        }
        if (accepted == null) { shutdownRecordingRuntime(); return }
        try {
            beforeHistoryDisconnectForTest?.invoke()
        } finally {
            // The caller's cancellation is not a failed native cleanup ACK. Keep
            // this original capability (including detached sessions) until success.
            withContext(kotlinx.coroutines.NonCancellable) {
                val store = energyStore
                val save = energySave
                if (store != null && save != null) saveEnergyLogged(store, save)
                pwmEstimator?.let { persistPwm(it, prompt = false) }
                val outcome = runCatching { releaseAcceptedDisconnect(accepted) }
                accepted.receipt.complete(outcome) // Outside sessionLock.
                outcome.getOrThrow()
            }
        }
    }

    private suspend fun cleanupAcceptedDisconnect(accepted: AcceptedDisconnect) {
        accepted.reconnects.forEach { it.cancel() }
        accepted.demo?.cancel()
        try {
            completeDetachedSessionCleanup(accepted.sessions, { it.tearDown() })
        } finally {
            try {
                historyTelemetryIngress?.disconnectNative {
                    connectionIntent === accepted.intent && userInitiatedDisconnect && links.isEmpty()
                }
            } finally {
                finishAcceptedDisconnect(accepted.intent)
            }
        }
    }

    private suspend fun releaseAcceptedDisconnect(accepted: AcceptedDisconnect) {
        accepted.cleanupOwner.run()
        // Retirement alone is not completion. Failed cleanup retains the exact
        // original session objects; their own teardown owners also retain ACKs.
        sessionLock.withLock { pendingDisconnects -= accepted }
    }

    private suspend fun awaitAcceptedDisconnects(): Boolean {
        // Terminal admission fenced new ordinary negatives: they join shutdown.
        val accepted = sessionLock.withLock { pendingDisconnects.toList() }
        var currentNegativeAcknowledged = false
        for (owner in accepted) {
            if (owner.receipt.isCompleted) {
                // An earlier attempt already reported failure; this shutdown may
                // retry its ORIGINAL cleanup capability, not a new empty detach.
                if (owner.receipt.await().isFailure) releaseAcceptedDisconnect(owner)
            } else owner.receipt.await().getOrThrow()
            if (sessionLock.withLock { connectionIntent === owner.intent }) currentNegativeAcknowledged = true
        }
        return currentNegativeAcknowledged
    }

    /** An earlier revision reset state unconditionally after off-lock native joins.
     * A delayed disconnect could erase a newer connection or stop its service.
     */
    private suspend fun finishAcceptedDisconnect(disconnectIntent: Any) = sessionLock.withLock {
        if (connectionIntent !== disconnectIntent || !userInitiatedDisconnect || links.isNotEmpty()) return@withLock
        _activeData.value = BmsData()
        _activeVehicleData.value = VehicleData()
        // Reset alongside _activeVehicleData, same reason as that field's
        // own INVARIANT note (primaryPackCellCount's KDoc): without this, a
        // stale BegodeProtocol from THIS connection would still answer for
        // the next one. Pinned by
        // KableBmsRepositoryCellCountTest.`a stale Begode decoder does not
        // answer for the next connected vehicle` — install a real Begode
        // pipeline, confirm 40S, disconnect, connect a different (JK, 4S)
        // vehicle, and feed three stable samples: with this line removed,
        // the stale decoder answers 40 for the new vehicle instead of the
        // real 4. No ConnectionSession or Kable peripheral needed — the test
        // seams this file already uses (installProtocolPipelineForTest,
        // disconnect, primeConnectedForTest) reach it directly.
        primaryPackProtocol = null
        clearControllerConfigSources()
        _activeMotion.value = ControllerData()
        // Native jobs were joined outside sessionLock. Closing the funnel is nonblocking.
        vehicleConnection = null
        closeSampleFunnelLocked()
        _activeVehicle.value = null
        synchronized(linkStateLock) {
            protocolDiagnosticsByAddress.clear()
            retireAllStatsLocked()
            diagnosticBatteriesByAddress.clear()
            diagnosticControllersByAddress.clear()
        }
        publishActiveDiagnosticLinks()
        ringBuffer.clear()
        motionRingBuffer.clear()
        // Direct write, not the fold: the link list is empty (the fold no
        // longer owns the state) and any straggler link transition is
        // identity-guarded against the emptied list, so nothing can clobber
        // this.
        _connectionState.value = ConnectionState.Disconnected
        serviceStop()
    }

    /**
     * The three outcomes [disconnectLink]'s lookup can reach, decided inside
     * one [sessionLock] critical section and acted on AFTER it releases —
     * [ConnectionSession.tearDown] is suspending and, like every other
     * teardown in this class, must never run while the lock is held.
     */
    private sealed interface LinkRemoval {
        /** No link at that address is installed — [disconnectLink] no-ops. */
        object NotFound : LinkRemoval

        /**
         * The address named the vehicle's ONLY link — degenerate to the full
         * [disconnect] sweep rather than leaving the repository half torn
         * down (funnel/orchestrator/ring buffers still holding a connection
         * with zero links behind it).
         */
        object LastLink : LinkRemoval

        /** The link was removed from [links]; [remaining] feeds the fold. */
        data class Removed(
            val session: ConnectionSession?,
            val reconnectJob: Job?,
            val remaining: List<PackLink>
        ) : LinkRemoval
    }

    /**
     * Remove a yielded direct link only while [orchestrator] still owns the
     * complete pipeline plan that requested the removal. Unlike the public
     * [disconnectLink], an unexpected last-link shape fails closed: a stale
     * handoff must never escalate into a full disconnect.
     */
    private suspend fun disconnectLinkOwnedBy(
        orchestrator: VehicleConnection,
        address: String
    ): Boolean {
        beforeOwnedDisconnectForTest?.invoke()
        var sessionToTearDown: ConnectionSession? = null
        val removed = sessionLock.withLock {
            if (!ownsActivePipeline(orchestrator)) return@withLock false // handoff owner
            val link = links.firstOrNull { it.spec.address == address }
                ?: return@withLock false
            if (links.size == 1) return@withLock false

            sessionToTearDown = link.session
            link.reconnectJob?.cancel()
            link.session = null
            link.reconnectJob = null
            val remaining = links.filterNot { it === link }
            links = remaining
            synchronized(linkStateLock) {
                refoldConnectionStateLocked(remaining)
            }
            println("[VOLTY-BLE] disconnectLink: dropping $address, ${remaining.size} link(s) remain")
            true
        }
        if (removed) {
            synchronized(linkStateLock) { protocolDiagnosticsByAddress.remove(address); retireStatsLocked(address) }
            tearDownRemovedSessionWithHistory(sessionToTearDown)
            publishActiveDiagnosticLinks()
        }
        return removed
    }

    override suspend fun disconnectLink(address: String) {
        val outcome: LinkRemoval = sessionLock.withLock {
            val link = links.firstOrNull { it.spec.address == address }
                ?: return@withLock LinkRemoval.NotFound
            if (links.size == 1) return@withLock LinkRemoval.LastLink
            val session = link.session
            val reconnectJob = link.reconnectJob
            link.session = null
            link.reconnectJob = null
            val remaining = links.filterNot { it === link }
            links = remaining
            LinkRemoval.Removed(session, reconnectJob, remaining)
        }
        when (outcome) {
            is LinkRemoval.NotFound -> Unit
            // Reuse the existing full teardown path instead of duplicating
            // it: stops the funnel/consumer, clears the orchestrator,
            // _activeData / _activeMotion / _activeVehicleData, the ring
            // buffers, and sets ConnectionState.Disconnected.
            is LinkRemoval.LastLink -> disconnect()
            is LinkRemoval.Removed -> {
                println("[VOLTY-BLE] disconnectLink: dropping $address, ${outcome.remaining.size} link(s) remain")
                outcome.reconnectJob?.cancel()
                tearDownRemovedSessionWithHistory(outcome.session)
                synchronized(linkStateLock) { protocolDiagnosticsByAddress.remove(address); retireStatsLocked(address) }
                // Reuse the existing fold — do not hand-roll a second copy of
                // it. Guarded by linkStateLock, same as every other fold
                // write, so a sibling link's concurrent status transition
                // can't interleave with this recompute.
                synchronized(linkStateLock) {
                    refoldConnectionStateLocked(outcome.remaining)
                }
                publishActiveDiagnosticLinks()
            }
        }
    }

    /**
     * [CanDiscovery.discoverCanIds] — `PING_CAN` against one live link.
     *
     * Four refusals before anything reaches the wire, each with its own message
     * because they are four different things a rider can fix: no link at that
     * address (they are editing a vehicle they are not connected to), a link
     * that is not up, a link that does not speak VESC (a JK BMS has no bus),
     * and a link whose protocol declines to scan.
     *
     * Deliberately **not** guarded by [sessionLock]: the scan holds the link for
     * seconds, and taking the lock that every connect and disconnect needs would
     * make a CAN scan block them all. The link is read once and the session is
     * captured with it; a link torn down underneath us answers null through
     * `ConnectionSession.tearDown` → `protocol.reset()`, which is the same
     * outcome as a timeout.
     */
    override suspend fun discoverCanIds(address: String): Result<List<Int>> {
        fun refuse(refusal: CanScanRefusal, message: String): Result<List<Int>> =
            Result.failure(CanScanRefusedException(refusal, message))

        val link = links.firstOrNull { it.spec.address == address }
            ?: return refuse(CanScanRefusal.NOT_CONNECTED, "Not connected to $address")
        if (link.status != LinkStatus.ONLINE) {
            return refuse(CanScanRefusal.LINK_NOT_READY, "Link $address is not online")
        }
        // `hasCanBus`, not a second copy of the criterion: the composer decides
        // whether to OFFER a scan from the same fact, and when the two were
        // stated separately they disagreed — the screen offered a target this
        // function then refused, so the button could only ever fail.
        if (!link.spec.protocolKind.hasCanBus) {
            return refuse(
                CanScanRefusal.NO_CAN_BUS,
                "Link $address speaks ${link.spec.protocolKind}, which has no CAN bus"
            )
        }
        val session = link.session
            ?: return refuse(CanScanRefusal.LINK_NOT_READY, "Link $address has no session")
        val ids = session.scanCanBus()
            ?: return refuse(CanScanRefusal.NO_REPLY, "No PING_CAN reply from $address")
        return Result.success(ids)
    }

    override suspend fun onAppResumed() {
        // Only meaningful if the repo still thinks it's connected. If we're
        // Idle / Disconnected / Failed / Connecting, the user's flow will sort
        // itself out without our help.
        val state = _connectionState.value
        if (state !is ConnectionState.Connected) return

        // Snapshot target under the lock so a concurrent disconnect doesn't
        // pull the rug. We tolerate a missing link structure (paper-trail
        // Connected state without live links): the cached target is enough to
        // rebuild the links and let their loops spin up fresh sessions.
        //
        // Demo mode is inherently safe here: connectDemo() clears
        // lastConnectionTarget, so even though the state is Connected the
        // snapshot below is null and we return early — no BLE reconnect is ever
        // attempted for the simulated session, and the demoJob keeps emitting.
        val target = sessionLock.withLock {
            if (userInitiatedDisconnect) return@withLock null
            lastConnectionTarget
        } ?: return

        val nowMs = Clock.System.now().toEpochMilliseconds()
        val currentLinks = links

        // Restore the foreground radio hint for links that survived the
        // background transition. This does not rebuild or otherwise alter a
        // healthy protocol session.
        currentLinks
            .filter { it.status == LinkStatus.ONLINE }
            .forEach { it.session?.setForeground(foreground = true) }

        if (currentLinks.isEmpty()) {
            // Paper-trail Connected with no link structure behind it (a state
            // restored without sessions). One freshness verdict for the whole
            // vehicle, exactly as before multi-link: never sampled counts as
            // long stale.
            val lastSampleMs = testLastSampleAtMsOverride ?: 0L
            val sampleAge = nowMs - lastSampleMs
            val isStale = lastSampleMs == 0L || sampleAge > BleConfig.staleSampleMs
            if (!isStale) return
            val reason = "Background drop (stale ${sampleAge}ms)"
            println("[VOLTY-BLE] onAppResumed: stale sample age=${sampleAge}ms (lastSampleAtMs=$lastSampleMs) — forcing reconnect")
            val newLinks = effectiveLinkSpecs(target.vehicle, target.address, target.type)
                .map { PackLink(spec = it, vehicle = target.vehicle) }
            sessionLock.withLock {
                if (userInitiatedDisconnect) return
                links = newLinks
                // The link list was rebuilt from the cached target, so the
                // handoff plan is rebuilt with it — same critical section, same
                // reason as in doConnect. Anything previously yielded is part of
                // newLinks again, so nothing is owed a re-raise.
                aliasHandoffs = planHandoffs(target.vehicle, target.address, target.type)
                yieldedLinks = emptyList()
                // The hold-down belongs to the plan it damps: carried into a new
                // connection it would refuse that connection's FIRST release.
                lastReRaiseAtMsByGateway = emptyMap()
            }
            prepareHistoryForInstalledLinks(newLinks, target.vehicle?.id ?: GUEST_VEHICLE_ID_PREFIX + target.address, target.vehicle)
            for (l in newLinks) {
                // Transition out of Connected before kicking each loop — the
                // loop's "already online" guard would otherwise short-circuit
                // before the first attempt.
                setLinkState(l, LinkStatus.RECONNECTING, attempt = 0, reason = reason)
                startLinkReconnectLoop(l, initialReason = reason)
            }
            return
        }

        // Live link structure: re-check each link's freshness independently
        // and reconnect only the stale ones — a healthy sibling stays
        // untouched and keeps the vehicle Connected through the fold.
        for (link in currentLinks) {
            // Links already retrying (or still on their initial attempt) have
            // an owner; only believed-online links need the staleness check.
            if (link.status != LinkStatus.ONLINE) continue
            val lastSampleMs = link.session?.lastSampleAtMs() ?: testLastSampleAtMsOverride ?: 0L
            val sampleAge = nowMs - lastSampleMs
            // Treat "never received a sample" the same as "long stale" —
            // either way the in-session watchdog should have caught it by now
            // if the link were healthy and the dispatcher were running.
            val isStale = lastSampleMs == 0L || sampleAge > BleConfig.staleSampleMs
            if (!isStale) continue
            val reason = "Background drop (stale ${sampleAge}ms)"
            println("[VOLTY-BLE] onAppResumed[${link.spec.address}]: stale sample age=${sampleAge}ms (lastSampleAtMs=$lastSampleMs) — forcing reconnect")
            // Tear down the stale session and transition the LINK out of
            // online before kicking its loop — mirrors the watchdog drop flow,
            // where the link state has already changed by the time the loop
            // runs. tearDown() outside the lock, as everywhere.
            val sessionToTear = sessionLock.withLock {
                val s = link.session
                link.session = null
                s
            }
            tearDownRemovedSessionWithHistory(sessionToTear)
            setLinkState(link, LinkStatus.RECONNECTING, attempt = 0, reason = reason)
            startLinkReconnectLoop(link, initialReason = reason)
        }
    }

    override suspend fun onAppPaused() {
        // Lower the connection interval hint while no dashboard is visible.
        // Snapshotting avoids holding sessionLock across the platform call and
        // lets a concurrent disconnect tear down normally.
        val sessions = sessionLock.withLock {
            links
                .filter { it.status == LinkStatus.ONLINE }
                .mapNotNull { it.session }
        }
        sessions.forEach { it.setForeground(foreground = false) }
    }

    /**
     * Test-only override of [ConnectionSession.lastSampleAtMs] when no real
     * session exists in the test harness. Production code never reads this.
     */
    @Volatile
    private var testLastSampleAtMsOverride: Long? = null

    override fun samples(window: Duration): Flow<List<BmsData>> =
        _activeData.map { ringBuffer.within(window) }

    /**
     * Motion twin of [samples], off [motionRingBuffer] and keyed to
     * [_activeMotion] — which is the flow that moves when a motion sample
     * arrives, exactly as `_activeData` is on the battery side.
     *
     * **This trails the newest sample by one emission**, and unlike the battery
     * side that cannot be fixed by ordering: `VehicleConnection.submitMotion`
     * publishes through `onVehicleData` from *inside* itself, so the aggregate
     * that gets buffered only exists after `_activeMotion` has already moved.
     * Harmless for the one consumer — a cumulative integral recomputed from the
     * whole buffer converges on the next sample, i.e. within one BLE
     * notification — and the alternative (buffering the raw per-controller
     * sample, which is available before the submit) is the multi-controller
     * defect this buffer's contents were changed to avoid. Said out loud here
     * because the battery branch's own note takes the opposite decision for a
     * consumer that PLOTS its samples, where a one-frame lag is visible.
     */
    override fun motionSamples(window: Duration): Flow<List<ControllerData>> =
        _activeMotion.map { motionRingBuffer.within(window) }

    /**
     * Cold flow — one collector per consumer, cancelled with the consumer's
     * scope. Previously this returned a hot StateFlow whose collector was
     * tied to the repo's lifetime, leaking one collector per Dashboard init.
     */
    override fun movingAverage(window: Duration): Flow<MovingAvg> =
        _activeData.map { MovingAverage.over(ringBuffer.within(window), window) }

    /**
     * [buildProtocol] plus the one side effect every caller needs and none
     * should have to remember: capturing [primaryPackProtocol] when this link
     * owns the vehicle's PRIMARY pack (global index 0) — the same pack
     * [primaryPackCellCount] / [confirmedCellCount] read, so this is the link
     * [maybePersistCellCount] must be able to ask for a Begode-confirmed
     * count. See [primaryPackProtocol]'s KDoc for why asking the decoder
     * matters. Every caller of the factory goes through here (production
     * [connectLinkAttempt] and every test seam that shares it), so there is
     * exactly one place this capture happens.
     */
    private fun createProtocol(spec: LinkSpec, vehicle: Vehicle?): BmsProtocol {
        val protocol = buildProtocol(spec, vehicle)
        if (protocol is BegodeProtocol) attachBegodeCurrentCalibration(protocol, spec.address)
        if (spec.ownedPacks.any { it.globalIndex == 0 }) primaryPackProtocol = protocol
        val configSource = protocol as? ControllerConfigSource
        if (configSource != null) {
            synchronized(controllerConfigLock) {
                val updated = controllerConfigSources.toMutableMap()
                spec.ownedControllers.forEachIndexed { localIndex, controller ->
                    updated[controller.globalIndex] = configSource to localIndex
                }
                controllerConfigSources = updated
            }
        }
        return protocol
    }

    private fun attachBegodeCurrentCalibration(protocol: BegodeProtocol, address: String) {
        val store = begodeCurrentStore ?: return
        val saving = Mutex()
        protocol.configureCurrentCalibration(
            settings = { begodeCurrentSettings?.value?.get(address) ?: BegodeCurrentSettings.DEFAULT },
            onEvidence = { settings, evidence ->
                val sign = BegodeCurrentSign.entries.firstOrNull { it.multiplier == evidence.sign }
                val bmsSign = if (settings.learnedBmsSign == null)
                    BegodeCurrentSign.entries.firstOrNull { it.multiplier == evidence.bmsSign } else null
                val offset = evidence.offsetA
                if (sign != null || offset != null || bmsSign != null) scope.launch {
                    if (!saving.tryLock()) return@launch
                    try {
                        store.saveEvidence(address, sign, offset, bmsSign, settings.confirmedSign ?: sign)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        println("[VOLTY-BLE] Begode current calibration save failed: $e")
                        delay(5_000L)
                    } finally {
                        saving.unlock()
                    }
                }
            },
        )
    }

    /**
     * The decode protocol ONE link speaks — the controller-aware factory.
     *
     * A controller kind has no [BmsType] at all ([ProtocolKind.toBmsType]
     * throws for it by design), so the controller factory must be asked BEFORE
     * any `toBmsType()` call: a VESC link built through the battery factory
     * would crash there. The controller behind the link is the one this link
     * owns (its first [LinkSpec.ownedControllers] entry, matched against the
     * vehicle's controllers by index), so its own motor geometry and
     * derived-battery choice reach the protocol.
     *
     * **Adding a controller protocol? Add it to [controllerMotionProtocol]
     * (`ControllerProtocols.kt`), not here.** That function is the single
     * statement of controller coverage: this factory builds every controller
     * link from it, and the picker refuses a pick it has no answer for. Adding
     * an arm there is what makes a newly supported type connectable AND
     * offerable in one edit — writing a protocol into this `when` instead would
     * leave the picker refusing a controller that works.
     *
     * Every battery-only kind falls through (null) to [createProtocol]
     * (BmsType) unchanged. [ProtocolKind.BEGODE] no longer does, because a
     * wheel is a controller and two packs over one link and the controller
     * factory answers for it — the SAME [BegodeProtocol] the fallback would
     * have built, now told the pack's cell count. A Begode vehicle configured
     * as batteries only therefore decodes exactly as before.
     *
     * The whole [spec] goes to the factory, not just its first controller's
     * kind: a GATEWAY link (CAN-forwarded controllers, a hosted battery)
     * resolves there to the multiplexer instead of the single-source protocol.
     * `deriveBattery` / `motor` below still describe the first owned controller
     * because that is what the single-source branch needs; the gateway branch
     * reads every controller's geometry through `motorFor`.
     */
    private fun buildProtocol(spec: LinkSpec, vehicle: Vehicle?): BmsProtocol =
        nativeDecoderPlan(spec, vehicle).create()

    /**
     * The [BmsType] a link's battery half decodes with, or null for a
     * controller kind that has none. The non-throwing sibling of
     * [ProtocolKind.toBmsType] — the branches must stay in step: every kind
     * `toBmsType` rejects is a kind that must land in null here.
     *
     * Deliberately exhaustive with NO `else` branch: `toBmsType()` is itself
     * exhaustive over [ProtocolKind], so an `else -> toBmsType()` here would
     * silently route any future controller kind through the throwing branch
     * instead of failing to compile — exactly the pairing this KDoc promises
     * stays in step. Adding a [ProtocolKind] entry now forces a decision here
     * at compile time, not a runtime `error()` inside [connectLinkAttempt].
     */
    private fun ProtocolKind.batteryBmsTypeOrNull(): BmsType? = when (this) {
        ProtocolKind.VESC, ProtocolKind.FARDRIVER, ProtocolKind.KELLY,
        ProtocolKind.NINEBOT, ProtocolKind.NINEBOT_LEGACY,
        ProtocolKind.KINGSONG, ProtocolKind.INMOTION, ProtocolKind.SV_WHEEL, ProtocolKind.TEVERUN -> null
        ProtocolKind.VETERAN -> BmsType.LEAPERKIM
        ProtocolKind.JK -> BmsType.JK_BMS
        ProtocolKind.JBD -> BmsType.JBD_BMS
        ProtocolKind.ANT -> BmsType.ANT_BMS
        ProtocolKind.DALY -> BmsType.DALY_BMS
        ProtocolKind.BEGODE -> BmsType.BEGODE
        ProtocolKind.VESC_BMS -> BmsType.VESC_BMS
    }

    private fun createProtocol(type: BmsType): BmsProtocol = batteryDecoderPlan(type).create()

    /** App-owner native disposal, called outside this repository's own jobs.
     * Keep the funnel and its original sample ownership alive until recording ACK.
     * Activity destruction/backgrounding must not call this terminal operation.
     */
    internal suspend fun shutdownRecordingRuntime() {
        currentCoroutineContext().ensureActive()
        val stopRecording = checkNotNull(historyShutdown) { "Native recording shutdown owner is required" }
        withContext(kotlinx.coroutines.NonCancellable) {
            sessionLock.withLock {
                if (!recordingShutdownRequested) {
                    recordingShutdownRequested = true
                    // Retraction: rotating connectionIntent here invalidated a prior
                    // accepted disconnect's cleanup. The terminal positive guards
                    // suffice; preserve all original sample and negative owners.
                }
            }
            recordingShutdownLock.withLock {
                if (recordingShutdownComplete) return@withLock
                if (!recordingShutdownAcknowledged) {
                    stopRecording()
                    recordingShutdownAcknowledged = true
                }
                if (!bleShutdownAcknowledged) {
                    if (!awaitAcceptedDisconnects()) disconnect(allowDuringShutdown = true)
                    bleShutdownAcknowledged = true
                }
                scope.coroutineContext[Job]?.cancelAndJoin()
                recordingShutdownComplete = true
            }
        }
        currentCoroutineContext().ensureActive()
    }

    fun close() {
        runCatching { scope.cancel() }
    }

    // ----- Test seams (package-private, used only by commonTest) -----

    /**
     * Test-only: simulate a link drop / stale-sample detection by driving the
     * REAL [onLinkDrop] pathway, exactly as a [ConnectionSession] state
     * observer / watchdog would. Lets unit tests exercise the
     * disconnect-vs-reconnect race without needing a real BLE stack.
     */
    internal fun simulateConnectionDropForTest(
        vehicle: Vehicle?,
        address: String,
        type: BmsType,
        reason: String,
        ownsAttempt: () -> Boolean = { true },
    ) {
        // Mimic pre-drop state: vehicle present, one believed-online link —
        // exactly what a live single-link connection holds. The production
        // drop path (onLinkDrop) is then responsible for moving the link (and
        // through the fold the state machine) to Reconnecting and spinning up
        // the loop. Unlocked link-list write — the sanctioned test-seam
        // exception, see [vehicleConnection].
        _activeVehicle.value = vehicle
        _connectionState.value = ConnectionState.Connected(vehicle)
        val link = PackLink(spec = effectiveLinkSpecs(vehicle, address, type).first(), vehicle = vehicle)
        link.status = LinkStatus.ONLINE
        links = listOf(link)
        scope.launch { onLinkDrop(link, reason, ownsAttempt) }
    }

    /** Test-only: peek at the (first) reconnect job so tests can await its termination. */
    internal fun reconnectJobForTest(): Job? = links.firstNotNullOfOrNull { it.reconnectJob }

    /** Test-only: peek at the user-disconnect flag. */
    internal fun isUserInitiatedDisconnectForTest(): Boolean = userInitiatedDisconnect

    /** Test-only: push a sample into the activeData pipeline (drives the
     *  cell-count auto-fill collector without a real BLE session). */
    internal fun emitActiveDataForTest(sample: BmsData) { _activeData.value = sample }

    /** Test-only: push a vehicle snapshot into the pack auto-fill collector. */
    internal fun emitVehicleDataForTest(vd: VehicleData) { _activeVehicleData.value = vd }

    /**
     * Test-only: the pack list [doConnect] would build for this target,
     * including the protocol lookup that decides how many slots exist.
     */
    internal fun connectionPacksForTest(vehicle: Vehicle?, address: String, type: BmsType): List<Pack> =
        connectionPacks(vehicle, address, type, createProtocol(type).packCount)

    /**
     * Test-only: build and install the exact sample pipeline [doConnect]
     * wires into a [ConnectionSession] — expanded pack list, SoC-estimation
     * vehicle, orchestrator — without a BLE link, and return the onSample
     * funnel so tests can push per-pack samples through the production path.
     *
     * [ConnectionSession] requires a real Kable [Peripheral], so this seam is
     * the only way commonTest can reach the funnel. It shares
     * [buildSamplePipeline] with [doConnect] on purpose: the test drives the
     * production wiring itself, not a copy that can drift. The unlocked field
     * write is fine here — tests run single-threaded on a test dispatcher.
     */
    internal fun installSampleFunnelForTest(
        vehicle: Vehicle?,
        address: String,
        type: BmsType
    ): (packIndex: Int, sample: BmsData, sections: List<SectionState>) -> Unit =
        installProtocolPipelineForTest(vehicle, address, type).second

    /**
     * [installSampleFunnelForTest] that also exposes the protocol instance the
     * pipeline captured. Lets a test drive the REAL decode → scale → estimate
     * chain — feed the protocol raw notifications, route its packs through
     * the returned funnel via [routePackSamples] — which is the only way to
     * exercise the Begode live-voltage scaling: it reads the protocol's own
     * state, so a hand-built sample cannot reach it.
     */
    /** Builds an orchestrator (and its energy tracker) WITHOUT installing it: the loser of two overlapping connects. */
    internal fun buildOrchestratorForTest(vehicle: Vehicle?, address: String, type: BmsType?): VehicleConnection =
        buildOrchestrator(vehicle, address, type)

    internal fun installProtocolPipelineForTest(
        vehicle: Vehicle?,
        address: String,
        type: BmsType
    ): Pair<BmsProtocol, (packIndex: Int, sample: BmsData, sections: List<SectionState>) -> Unit> {
        val protocol = createProtocol(type)
        // This seam builds no LinkSpec at all, so [createProtocol]'s
        // ownedPacks-based capture never runs — set it directly. Single-link
        // by construction here, so whatever this builds IS the vehicle's one
        // pack's protocol; see [primaryPackProtocol]'s KDoc.
        primaryPackProtocol = protocol
        val pipeline = buildSamplePipeline(vehicle, address, type, protocol)
        // Unlocked writes — the one sanctioned test-seam exception to the
        // sessionLock discipline, see [vehicleConnection]. The REAL channel
        // consumer is launched too: samples pushed through the returned
        // funnel cross the production serialisation barrier, not a shortcut.
        vehicleConnection = pipeline.orchestrator
        closeSampleFunnelLocked()
        sampleChannel = pipeline.channel
        sampleConsumerJob = launchSampleConsumer(pipeline.channel, pipeline.orchestrator)
        return protocol to pipeline.onSample
    }

    /**
     * Test-only: the live funnel channel, so tests can inject a fully
     * enriched [Sample] directly — a [PackSample] (the exact shape a second
     * link's session produces once the fan-out lands) or a [MotionSample] (a
     * controller session's output, which Part A has no protocol to emit) —
     * and prove the consumer routes it into the shared state by its global
     * pack / controller index.
     */
    internal fun sampleFunnelChannelForTest(): SendChannel<Sample>? = sampleChannel

    /** Test-only: the orchestrator that currently owns the pipeline (its [VehicleConnection.pwm] is the live estimator). */
    internal fun vehicleConnectionForTest(): VehicleConnection? = vehicleConnection

    /**
     * Test-only: prime a "stuck Connected" state — as if the app had been
     * connected pre-background and dispatchers were just unfrozen on resume.
     * No real [ConnectionSession] is involved; [lastSampleAtMs] is faked via
     * [testLastSampleAtMsOverride].
     */
    internal fun primeConnectedForTest(
        vehicle: Vehicle?,
        address: String,
        type: BmsType,
        lastSampleAtMs: Long
    ) {
        _activeVehicle.value = vehicle
        _connectionState.value = ConnectionState.Connected(vehicle)
        lastConnectionTarget = ConnectionTarget(vehicle, address, type)
        testLastSampleAtMsOverride = lastSampleAtMs
    }

    // ----- Multi-link test seams -----

    /**
     * Test-only override of the orchestrator's time source, so tests can
     * drive the per-pack staleness sweep (12 s of real time at production
     * values) under virtual time. Null in production — [buildOrchestrator]
     * falls back to the system clock. Set BEFORE installing a pipeline; the
     * clock is captured at orchestrator construction.
     */
    @Volatile
    internal var orchestratorClockForTest: (() -> Instant)? = null

    /**
     * Test-only tee on EVERY snapshot the orchestrator publishes, before
     * [activeVehicleData] gets it.
     *
     * Exists because [activeVehicleData] is a [StateFlow] and a StateFlow
     * CONFLATES: two mutations inside one synchronous consumer pass — which is
     * exactly what the alias handoff's `submit` then `markOffline` is — reach a
     * collector as one value, and the intermediate one is the value under test.
     * Without this seam, "the aggregated battery never gaps across the swap"
     * cannot distinguish the correct order from the inverted one, because the
     * gap the inversion opens is precisely the emission StateFlow drops.
     *
     * Set BEFORE installing a pipeline; the callback is captured at
     * orchestrator construction. Null in production.
     */
    @Volatile
    internal var vehicleDataTapForTest: ((VehicleData) -> Unit)? = null

    /** Test-only pause after callback ownership acceptance, before publication. */
    @Volatile
    internal var beforeVehicleDataPublishForTest: (() -> Unit)? = null

    /** Test-only pause after submit ownership acceptance, before alias handoffs. */
    @Volatile
    internal var beforeHandoffForTest: (() -> Unit)? = null

    /** Test-only pause before a deferred handoff disconnect validates ownership. */
    @Volatile
    internal var beforeOwnedDisconnectForTest: (suspend () -> Unit)? = null

    /** Test-only result of the deferred, owner-validated handoff disconnect. */
    @Volatile
    internal var ownedDisconnectResultForTest: ((Boolean) -> Unit)? = null

    /** Test-only pause after drop recovery is reserved, before its re-raise. */
    @Volatile
    internal var beforeDropReraiseForTest: (suspend () -> Unit)? = null

    /** Test-only pause after a reconnect attempt owns sessionLock, before old-session teardown. */
    @Volatile
    internal var beforeReconnectTeardownForTest: (suspend () -> Unit)? = null

    /**
     * Test-only: install the exact multi-link wiring [doConnect] builds —
     * effective link specs, one orchestrator sized from the full vehicle pack
     * list, one channel + consumer, one [PackLink] per distinct address — and
     * return each link's session funnel (LOCAL pack indices, translated to
     * global through that link's [LinkSpec.globalPackIndex], in link order).
     *
     * [ConnectionSession] requires a real Kable peripheral, so this seam is
     * the only way commonTest can reach the fan-out. It shares
     * [effectiveLinkSpecs] / [buildOrchestrator] / [makeLinkOnSample] with
     * [doConnect] on purpose: the test drives the production wiring itself,
     * not a copy that can drift. Links start CONNECTING, as after doConnect's
     * install block. Unlocked writes — the sanctioned test-seam exception,
     * see [vehicleConnection].
     */
    internal fun installLinksForTest(
        vehicle: Vehicle?,
        address: String,
        type: BmsType?
    ): List<(packIndex: Int, sample: BmsData, sections: List<SectionState>) -> Unit> {
        val newLinks = effectiveLinkSpecs(vehicle, address, type)
            .map { PackLink(spec = it, vehicle = vehicle) }
        val orchestrator = buildOrchestrator(vehicle, address, type)
        val channel = sampleFunnelChannel()
        vehicleConnection = orchestrator
        closeSampleFunnelLocked()
        sampleChannel = channel
        sampleConsumerJob = launchSampleConsumer(channel, orchestrator)
        links = newLinks
        // The production pairing (see doConnect): the plan and the links it
        // names are installed together, so a test drives the real trigger
        // rather than a hand-fed one.
        aliasHandoffs = planHandoffs(vehicle, address, type)
        yieldedLinks = emptyList()
        // The hold-down belongs to the plan it damps: carried into a new
        // connection it would refuse that connection's FIRST release.
        lastReRaiseAtMsByGateway = emptyMap()
        lastConnectionTarget = ConnectionTarget(vehicle, address, type)
        _activeVehicle.value = vehicle
        _connectionState.value = ConnectionState.Connecting(vehicle)
        val socVehicle = socVehicleFor(vehicle, address, type)
        return newLinks.map { link ->
            makeLinkOnSample(
                protocol = createProtocol(link.spec, vehicle),
                socVehicle = socVehicle,
                channel = channel,
                localToGlobal = link.spec::globalPackIndex
            )
        }
    }

    /**
     * Test-only: cross the exact reconnect session boundary without touching
     * Android's BLE scanner. Production reaches this choke point from
     * [connectLinkAttempt] while holding [sessionLock]; this seam takes the
     * same lock so concurrent callback/rebuild tests exercise that boundary.
     */
    internal suspend fun rebuildPipelineForTest(vehicle: Vehicle?, address: String, type: BmsType?) {
        sessionLock.withLock {
            rebuildPipelineLocked(vehicle, address, type)
        }
    }

    /** Test-only replacement of the complete link/pipeline plan. */
    internal suspend fun replaceLinksForTest(
        vehicle: Vehicle?,
        address: String,
        type: BmsType?
    ): List<(packIndex: Int, sample: BmsData, sections: List<SectionState>) -> Unit> =
        sessionLock.withLock { installLinksForTest(vehicle, address, type) }

    /**
     * Test-only: the MOTION funnels of the installed links, in link order —
     * the motion twin of what [installLinksForTest] returns for the battery
     * side. Built through the production [makeLinkOnMotionSample] against the
     * live channel, so a test drives the exact lambda a [ConnectionSession]
     * is handed. Empty when no funnel is installed.
     */
    internal fun linkMotionFunnelsForTest(): List<(controllerIndex: Int, data: ControllerData) -> Unit> {
        val channel = sampleChannel ?: return emptyList()
        return links.map { makeLinkOnMotionSample(it.spec, channel) }
    }

    /**
     * Test-only: the BATTERY funnels of the links installed **right now**, in
     * link order — the battery twin of [linkMotionFunnelsForTest], built
     * through the production [makeLinkOnSample] against the live channel.
     *
     * Distinct from what [installLinksForTest] returns, and that distinction
     * is the point: those funnels are captured at install time and keep
     * working after their link is gone, so a test that drives one proves
     * nothing about whether the app still holds that link. These are derived
     * from [links], so a test can say "let every link the app actually holds
     * report" and have the answer depend on the link topology it is asserting
     * about — which is what the alias handoff's re-raise needs.
     */
    internal fun linkSampleFunnelsForTest(): List<(packIndex: Int, sample: BmsData, sections: List<SectionState>) -> Unit> {
        val channel = sampleChannel ?: return emptyList()
        val target = lastConnectionTarget ?: return emptyList()
        val socVehicle = socVehicleFor(target.vehicle, target.address, target.type)
        return links.map { link ->
            makeLinkOnSample(
                protocol = createProtocol(link.spec, target.vehicle),
                socVehicle = socVehicle,
                channel = channel,
                localToGlobal = link.spec::globalPackIndex
            )
        }
    }

    /**
     * Test-only: the specs of the installed links — how the vehicle's packs
     * and controllers were actually planned into BLE links.
     */
    internal fun linkSpecsForTest(): List<LinkSpec> = links.map { it.spec }

    /**
     * Test-only: the protocol [connectLinkAttempt] would build for one link,
     * through the production controller-aware factory.
     */
    internal fun createProtocolForTest(spec: LinkSpec, vehicle: Vehicle?): BmsProtocol =
        createProtocol(spec, vehicle)

    /** Test-only: how many links the current connection holds. */
    internal fun linkCountForTest(): Int = links.size

    /** Test-only: the addresses of the currently installed links, in order. */
    internal fun linkAddressesForTest(): List<String> = links.map { it.spec.address }

    /**
     * Test-only: the alias-path handoffs [doConnect] planned for the installed
     * connection (Part C §5) — empty for every vehicle without a battery
     * reachable both directly and through a gateway head unit.
     */
    internal fun aliasHandoffsForTest(): List<AliasHandoff> = aliasHandoffs

    /** Test-only: one link's reconnect loop job, or null when it has none. */
    internal fun linkReconnectJobForTest(address: String): Job? =
        links.firstOrNull { it.spec.address == address }?.reconnectJob

    /**
     * Test-only: drive the production link-online transition (what a
     * successful [connectLinkAttempt] performs after its session handshake)
     * so tests can exercise the fold without a real peripheral.
     */
    internal fun markLinkOnlineForTest(address: String) {
        setLinkState(links.first { it.spec.address == address }, LinkStatus.ONLINE)
    }

    /**
     * Test-only: drive the production link-failure transition (what a failed
     * [connectLinkAttempt] performs) so tests can exercise the fold's
     * Failed branch without a real peripheral.
     */
    internal fun markLinkFailedForTest(address: String, reason: String) {
        setLinkState(links.first { it.spec.address == address }, LinkStatus.FAILED, reason = reason)
    }

    /** Test-only route through the same per-link write-failure callback a session receives. */
    internal fun recordPollWriteFailureForTest(address: String, failure: Exception) {
        recordLinkPollWriteFailure(links.first { it.spec.address == address }, failure)
    }

    /** Test-only route through the same accepted-write callback a session receives. */
    internal fun recordPollWriteSuccessForTest(address: String) {
        clearLinkPollWriteFailures(links.first { it.spec.address == address })
    }

    /** Test-only route through the session's plain-VESC no-decode callback. */
    internal fun recordLinkNotUnderstoodForTest(address: String) {
        recordLinkNotUnderstood(links.first { it.spec.address == address })
    }

    /** Test-only route through the session's later-decoded-sample callback. */
    internal fun clearLinkNotUnderstoodForTest(address: String) {
        clearLinkNotUnderstood(links.first { it.spec.address == address })
    }

    /**
     * Test-only: run [doConnect]'s initial-partial tail — failed links are
     * promoted to background retry — against the installed link list.
     */
    internal fun settleInitialPartialForTest() {
        startRetriesForMissingLinks(links)
    }

    /**
     * Test-only: simulate one link's drop by driving the REAL [onLinkDrop]
     * pathway, exactly as that link's [ConnectionSession] state observer /
     * watchdog would — the multi-link sibling of
     * [simulateConnectionDropForTest].
     */
    internal fun simulateLinkDropForTest(address: String, reason: String): Job {
        val link = links.first { it.spec.address == address }
        return scope.launch { onLinkDrop(link, reason) }
    }
}

/**
 * Immutable binding to one connection attempt. The repository predicate checks
 * both the exact link and its fresh protocol; equal addresses/indices do not
 * make an older attempt current. Null ownership is reserved for demo/test input.
 */
internal class SampleSessionOwnership(private val ownsSession: () -> Boolean) {
    @Volatile
    private var retired = false

    fun isCurrent(): Boolean = !retired && ownsSession()

    fun retire() { retired = true }
}

/**
 * One enriched sample crossing the serialisation barrier between a link's
 * session coroutine and the single consumer that owns the shared state. The
 * funnel carries battery OR motion: a link's battery stream and its controller
 * stream enter the SAME single-consumer channel, so the consumer serialises
 * every mutation of [VehicleConnection] regardless of which side produced it.
 */

internal sealed interface Sample {
    val sessionOwnership: SampleSessionOwnership?
}

/**
 * A battery sample. By the time it enters the channel its enrichment (Begode
 * live-voltage scaling, SoC estimation) is done and [globalPackIndex] is the
 * VEHICLE-global pack index — the session's local index has already been
 * translated.
 */
internal data class PackSample(
    val globalPackIndex: Int,
    val data: BmsData,
    val sections: List<SectionState>,
    override val sessionOwnership: SampleSessionOwnership? = null
) : Sample

/**
 * A motion sample. [globalControllerIndex] is the VEHICLE-global controller
 * index — the session's local index has already been translated through the
 * link's [LinkSpec.globalControllerIndex]. No controller protocol emits these
 * in Part A; the path is exercised by tests and the demo until Part B wires a
 * real [ru.sodovaya.volty.data.bms.MotionSource] session in.
 */
internal data class MotionSample(
    val globalControllerIndex: Int,
    val data: ControllerData,
    override val sessionOwnership: SampleSessionOwnership? = null
) : Sample


/** Fresh attributed observations travel beside, never through, dashboard aggregates. */
internal data class HistoryTelemetrySample(
    val telemetry: ru.sodovaya.volty.data.history.CapturedHistoryTelemetry,
    val controller: ru.sodovaya.volty.data.history.RideRecordingController,
    override val sessionOwnership: SampleSessionOwnership,
    private val queued: ru.sodovaya.volty.data.history.QueuedHistoryTelemetry? = null,
    private val onDiscard: () -> Unit = {},
) : Sample {
    fun consume(): ru.sodovaya.volty.data.history.HistoryOffer {
        val reservation = queued ?: return telemetry.offer(controller, sessionOwnership::isCurrent)
        try {
            if (!sessionOwnership.isCurrent()) return ru.sodovaya.volty.data.history.HistoryOffer.RETIRED
            return reservation.offer(ru.sodovaya.volty.domain.history.HistoryBatch(telemetry.recording.rideId,
                ru.sodovaya.volty.data.history.historyTelemetrySamples(telemetry.source, telemetry.tick, telemetry.received.observation),
                emptyList(), emptyList()))
        } finally { discard() }
    }
    fun discard() { if (queued?.discard() == true) onDiscard() }
}

/** Every native funnel must release queued recording reservations on undelivered elements. */
internal fun sampleFunnelChannel(capacity: Int = KableBmsRepository.SAMPLE_FUNNEL_CAPACITY): Channel<Sample> =
    Channel(capacity, onUndeliveredElement = { (it as? HistoryTelemetrySample)?.discard() })
