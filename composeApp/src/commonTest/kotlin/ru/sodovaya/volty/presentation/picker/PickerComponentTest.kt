package ru.sodovaya.volty.presentation.picker

import app.cash.turbine.test
import ru.sodovaya.volty.presentation.vehicle.wizard.DefaultSetupWizardComponent
import ru.sodovaya.volty.presentation.vehicle.wizard.SetupWizardComponent.Child
import ru.sodovaya.volty.presentation.vehicle.wizard.SetupWizardComponent.ExitPrompt
import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import ru.sodovaya.volty.domain.model.DemoProfile
import ru.sodovaya.volty.domain.model.BmsData
import ru.sodovaya.volty.domain.model.BmsType
import ru.sodovaya.volty.domain.model.Chemistry
import ru.sodovaya.volty.domain.model.ConnectionState
import ru.sodovaya.volty.domain.model.Controller
import ru.sodovaya.volty.domain.model.ControllerData
import ru.sodovaya.volty.domain.model.ControllerType
import ru.sodovaya.volty.domain.model.Pack
import ru.sodovaya.volty.domain.model.Vehicle
import ru.sodovaya.volty.domain.model.VehicleData
import ru.sodovaya.volty.domain.model.singlePackVehicle
import ru.sodovaya.volty.domain.repository.BmsRepository
import ru.sodovaya.volty.domain.repository.DeviceTypeMemory
import ru.sodovaya.volty.domain.repository.DiscoveredDevice
import ru.sodovaya.volty.domain.repository.GaugePeaks
import ru.sodovaya.volty.domain.repository.VehicleRepository
import ru.sodovaya.volty.domain.stats.MovingAvg
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTime::class)
class PickerComponentTest {

    private class FakeBmsRepo(
        private val scan: List<DiscoveredDevice>,
        /** What [connect] answers — a failure stands in for an unreachable device. */
        private val connectResult: Result<Unit> = Result.success(Unit),
        private val completeConnection: CompletableDeferred<Unit>? = null,
    ) : BmsRepository {
        val guestConnects = mutableListOf<Pair<String, BmsType>>()
        val vehicleConnects = mutableListOf<Vehicle>()
        override val activeVehicleData = MutableStateFlow(VehicleData())
        override val activeData = MutableStateFlow(BmsData())
        override val activeMotion = MutableStateFlow(ControllerData())
        override val activeVehicle = MutableStateFlow<Vehicle?>(null)
        override val connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Idle)
        var scans = 0
        override fun scanAll(): Flow<DiscoveredDevice> {
            scans++
            return scan.asFlow()
        }
        override suspend fun connect(vehicle: Vehicle): Result<Unit> {
            vehicleConnects += vehicle
            completeConnection?.await()
            return connectResult
        }
        override suspend fun connectGuest(address: String, type: BmsType): Result<Unit> { guestConnects += address to type; return Result.success(Unit) }
        override suspend fun connectDemo(profile: DemoProfile): Result<Unit> = Result.success(Unit)
        override suspend fun disconnect() {}
        override suspend fun disconnectLink(address: String) {}
        override fun samples(window: Duration): Flow<List<BmsData>> = flowOf(emptyList())
        override fun motionSamples(window: Duration): Flow<List<ControllerData>> = flowOf(emptyList())
        override fun movingAverage(window: Duration): Flow<MovingAvg> = emptyFlow()
        override suspend fun onAppResumed() {}
    }

    /**
     * Keeps a real store, not just a call log: "the connect rolled back" has to
     * be asserted as *the repository holds no vehicle*, which a `deletes`
     * counter cannot tell apart from a delete of the wrong id.
     */
    private class FakeVehicleRepo(private val saved: List<Vehicle>) : VehicleRepository {
        private val store = saved.associateBy { it.id }.toMutableMap()
        val upserts = mutableListOf<Vehicle>()
        val deletes = mutableListOf<String>()
        val rememberedTypes = mutableListOf<DeviceTypeMemory>()

        /** Everything the store holds right now — an orphan row shows up here. */
        val stored: List<Vehicle> get() = store.values.toList()

        override val vehicles = MutableStateFlow(saved)
        override suspend fun get(id: String): Vehicle? = store[id]
        override suspend fun upsert(vehicle: Vehicle) {
            upserts += vehicle
            store[vehicle.id] = vehicle
            vehicles.value = stored
        }
        override suspend fun delete(id: String) {
            deletes += id
            store.remove(id)
            vehicles.value = stored
        }
        override suspend fun touch(id: String) {}
        // Explicit, because both of VehicleRepository's gauge-peak members are abstract:
        // no fake gets a silent default. Nothing in this file rides a learned dial range
        // (G §9.2), and an EMPTY map is the honest answer rather than a missing one --
        // absence in that map means "has learned nothing", which is exactly the case here.
        override val gaugePeaks: Flow<Map<String, GaugePeaks>> = flowOf(emptyMap())
        override suspend fun updateGaugePeaks(id: String, currentA: Float, powerW: Float) {}
        override suspend fun rememberDeviceType(memory: DeviceTypeMemory) {
            rememberedTypes += memory
        }
    }

    private fun vehicle(id: String, address: String) = singlePackVehicle(
        id = id, name = "Saved", iconKey = "generic",
        bmsType = BmsType.JK_BMS, bmsAddress = address,
        chemistry = Chemistry.LI_ION_NMC, createdAt = Instant.fromEpochSeconds(0)
    )

    /** Zero packs, one VESC — the shape G1 exists to make reachable. */
    private fun controllerVehicle(id: String, address: String) = Vehicle(
        id = id, name = "Scooter", iconKey = "scooter",
        packs = emptyList(),
        controllers = listOf(
            Controller(index = 0, label = "ESC", controllerType = ControllerType.VESC, address = address)
        ),
        chemistry = Chemistry.LI_ION_NMC, createdAt = Instant.fromEpochSeconds(0)
    )

    /** A pack AND a controller: recognisable by either address. */
    private fun dualSourceVehicle(id: String, packAddress: String, ctrlAddress: String) = Vehicle(
        id = id, name = "Rig", iconKey = "generic",
        packs = listOf(Pack(index = 0, label = "P0", bmsType = BmsType.JK_BMS, bmsAddress = packAddress)),
        controllers = listOf(
            Controller(index = 0, label = "ESC", controllerType = ControllerType.VESC, address = ctrlAddress)
        ),
        chemistry = Chemistry.LI_ION_NMC, createdAt = Instant.fromEpochSeconds(0)
    )

    private fun device(address: String, type: BmsType?, rssi: Int = -50, controllerType: ControllerType? = null) =
        DiscoveredDevice(address = address, name = "dev-$address", rssi = rssi, bmsType = type, controllerType = controllerType)

    private fun component(
        mode: String,
        scan: List<DiscoveredDevice>,
        saved: List<Vehicle> = emptyList(),
        bmsRepo: FakeBmsRepo = FakeBmsRepo(scan),
        vehicleRepo: FakeVehicleRepo = FakeVehicleRepo(saved),
        /** Vehicle ids the component routed to the edit form. */
        editRoutes: MutableList<String> = mutableListOf(),
    ): Pair<DefaultPickerComponent, FakeBmsRepo> {
        val ctx = DefaultComponentContext(LifecycleRegistry())
        val c = DefaultPickerComponent(
            componentContext = ctx,
            mode = mode,
            bmsRepository = bmsRepo,
            vehicleRepository = vehicleRepo,
            onConnectedKnown = {},
            onConnectedForEdit = { editRoutes += it },
            onConnectedGuestNoSave = {},
            onAddNewBatteryRequested = {},
            onDemoConnected = {},
            onCancelled = {},
        )
        return c to bmsRepo
    }

    private fun setup(
        startSimple: Boolean = false,
        bms: FakeBmsRepo = FakeBmsRepo(emptyList()),
        vehicles: FakeVehicleRepo = FakeVehicleRepo(emptyList()),
        onEdit: (String) -> Unit = {},
        onCancel: () -> Unit = {},
    ) = DefaultSetupWizardComponent(
        componentContext = DefaultComponentContext(LifecycleRegistry()),
        startSimple = startSimple,
        simplePicker = { context, advanced, back ->
            DefaultPickerComponent(
                componentContext = context, mode = "add",
                bmsRepository = bms, vehicleRepository = vehicles,
                onConnectedKnown = {}, onConnectedGuestNoSave = {}, onDemoConnected = {},
                onConnectedForEdit = onEdit, onAddNewBatteryRequested = advanced, onCancelled = back
            )
        },
        scanAll = bms::scanAll, saveVehicle = { error("quick add should save through the picker") },
        onCancelled = onCancel, onShowVehicleList = {}, onConnected = {}
    )

    @Test
    fun `simple uses the first vehicle picker and saves before opening the same vehicle for editing`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val hit = device("BB:01", BmsType.JK_BMS)
        for (first in listOf(false, true)) {
            val bms = FakeBmsRepo(listOf(hit))
            val repo = FakeVehicleRepo(emptyList())
            val edited = mutableListOf<String>()
            val wizard = setup(first, bms, repo, onEdit = { edited += it })
            if (!first) (wizard.stack.value.active.instance as Child.Mode).component.onSimple()
            val picker = (wizard.stack.value.active.instance as Child.Simple).component
            runCurrent()
            assertEquals(hit.address, picker.state.value.otherNearby.single().address)
            picker.onConnectWithType(hit, SourceChoice.Battery(BmsType.JK_BMS))
            runCurrent()
            val saved = repo.stored.single()
            assertEquals(listOf(saved.id), edited)
            assertEquals(listOf(saved), bms.vehicleConnects)
            assertTrue(bms.guestConnects.isEmpty())
        }
    }

    @Test
    fun `simple back and switch to advanced have no picker loop`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var cancelled = 0
        val first = setup(startSimple = true, onCancel = { cancelled++ })
        (first.stack.value.active.instance as Child.Simple).component.onBack()
        assertEquals(1, cancelled)
        val wizard = setup()
        (wizard.stack.value.active.instance as Child.Mode).component.onSimple()
        (wizard.stack.value.active.instance as Child.Simple).component.onBack()
        (wizard.stack.value.active.instance as Child.Mode).component.onSimple()
        (wizard.stack.value.active.instance as Child.Simple).component.onAddNewBattery()
        (wizard.stack.value.active.instance as Child.Controllers).component.onBack()
        assertTrue(wizard.stack.value.active.instance is Child.Mode)
        assertEquals(1, wizard.stack.value.items.size)
    }

    @Test
    fun `switching to simple asks before discarding a complex draft`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val wizard = setup()
        (wizard.stack.value.active.instance as Child.Mode).component.onAdvanced()
        val controllers = (wizard.stack.value.active.instance as Child.Controllers).component
        controllers.onAddScannedDevice(device("VE:01", null, controllerType = ControllerType.VESC), ScannedAdd.CONTROLLER)
        controllers.onBack()
        val mode = (wizard.stack.value.active.instance as Child.Mode).component
        mode.onSimple()
        assertEquals(ExitPrompt.SWITCH_TO_SIMPLE, wizard.state.value.exitPrompt)
        wizard.onDiscardDismissed()
        assertEquals("VE:01", wizard.state.value.draft.controllers.single().address)
        assertTrue(wizard.stack.value.active.instance is Child.Mode)
        mode.onSimple()
        wizard.onDiscardConfirmed()
        assertTrue(wizard.stack.value.active.instance is Child.Simple)
        assertFalse(wizard.hasUnsavedDraft)
        assertTrue(wizard.state.value.draft.controllers.isEmpty())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `retained garage shows new vehicles and drops deleted vehicles and their presence`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val existing = vehicle("existing", "AA:BB")
        val new = controllerVehicle("new", "CC:DD")
        val repo = FakeVehicleRepo(listOf(existing))
        val (garage, _) = component(
            mode = "cold",
            scan = listOf(device("AA:BB", BmsType.JK_BMS), device("CC:DD", null)),
            vehicleRepo = repo,
        )
        runCurrent()
        assertEquals(listOf(existing), garage.state.value.saved)
        assertEquals(listOf(existing), garage.state.value.myInRange)

        repo.upsert(new)
        runCurrent()
        assertEquals(listOf(existing, new), garage.state.value.saved)
        assertEquals(listOf(existing, new), garage.state.value.myInRange)
        assertTrue(garage.state.value.otherDevices.none { it.address == "CC:DD" })

        repo.delete(existing.id)
        runCurrent()
        assertEquals(listOf(new), garage.state.value.saved)
        assertEquals(listOf(new), garage.state.value.myInRange)
    }

    @Test
    fun `failed provisional connection restores its discovered device without another scan hit`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val hit = device("AA:BB", null, controllerType = ControllerType.VESC)
        val completeConnection = CompletableDeferred<Unit>()
        val ble = FakeBmsRepo(
            scan = listOf(hit),
            connectResult = Result.failure(IllegalStateException("Out of range")),
            completeConnection = completeConnection,
        )
        val (garage, _) = component(mode = "cold", scan = emptyList(), bmsRepo = ble)
        runCurrent()
        assertEquals(listOf(hit), garage.state.value.otherDevices)

        garage.onConnectWithType(hit, SourceChoice.Controller(ControllerType.VESC))
        runCurrent()
        assertEquals(listOf(hit.address), garage.state.value.saved.map { it.controllers.single().address })
        assertTrue(garage.state.value.otherDevices.isEmpty())

        completeConnection.complete(Unit)
        runCurrent()
        assertTrue(garage.state.value.saved.isEmpty())
        assertTrue(garage.state.value.myInRange.isEmpty())
        assertEquals(listOf(hit), garage.state.value.otherDevices)
        assertEquals("Out of range", garage.state.value.error)
    }

    @Test
    fun `scan results are classified into saved, detected and undetected`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val saved = vehicle(id = "v1", address = "AA:SAVED")
        val scan = listOf(
            device("AA:SAVED", BmsType.JK_BMS),
            device("BB:DETECT", BmsType.JBD_BMS),
            device("CC:UNKNOWN", null),
        )
        val (c, _) = component(mode = "cold", scan = scan, saved = listOf(saved))
        advanceUntilIdle()

        val s = c.state.value
        assertEquals(listOf("v1"), s.myInRange.map { it.id })
        assertEquals(listOf("BB:DETECT"), s.otherNearby.map { it.address })
        assertEquals(listOf("CC:UNKNOWN"), s.otherDevices.map { it.address })
    }

    @Test
    fun `undetected devices stay in discovery order as signal changes`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val scan = listOf(
            device("FAR", null, rssi = -90),
            device("NEAR", null, rssi = -40),
            device("MID", null, rssi = -65),
            device("FAR", null, rssi = -56),
        )
        val (c, _) = component(mode = "guest", scan = scan)
        advanceUntilIdle()

        assertEquals(listOf("FAR", "NEAR", "MID"), c.state.value.otherDevices.map { it.address })
        assertEquals(-56, c.state.value.otherDevices.first().rssi)
    }

    @Test
    fun `repeated picker hits update proximity and keep one row`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val scan = listOf(
            device("SAME", BmsType.ANT_BMS, rssi = -82),
            device("SAME", BmsType.ANT_BMS, rssi = -54)
        )
        val (c, _) = component(mode = "guest", scan = scan)
        advanceUntilIdle()

        assertEquals(1, c.state.value.otherNearby.size)
        assertEquals(-54, c.state.value.otherNearby.single().rssi)
        assertEquals(SignalProximity.WARMER, c.state.value.otherNearby.single().signalProximity())
    }

    @Test
    fun `onConnectWithType uses the chosen type, overriding the guess (guest mode)`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val unknown = device("CC:UNKNOWN", null)
        val vehicleRepo = FakeVehicleRepo(emptyList())
        val (c, repo) = component(
            mode = "guest",
            scan = listOf(unknown),
            vehicleRepo = vehicleRepo
        )
        advanceUntilIdle()

        c.onConnectWithType(unknown, SourceChoice.Battery(BmsType.JBD_BMS))
        advanceUntilIdle()

        assertEquals(listOf("CC:UNKNOWN" to BmsType.JBD_BMS), repo.guestConnects)
        assertTrue(vehicleRepo.rememberedTypes.isEmpty(), "a guest choice is temporary")
    }

    @Test
    fun failedGuestConnectionResumesDiscoveryAndRetryOnlyRestartsScan() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val device = device("CTRL:VESC", null, controllerType = ControllerType.VESC)
        val repo = FakeBmsRepo(listOf(device), Result.failure(IllegalStateException("Device not found")))
        val (picker, _) = component("guest", listOf(device), bmsRepo = repo)
        advanceUntilIdle()
        assertEquals(1, repo.scans)
        picker.onConnectWithType(device, SourceChoice.Controller(ControllerType.VESC))
        advanceUntilIdle()
        assertEquals(2, repo.scans)
        assertEquals("Device not found", picker.state.value.error)
        picker.onRetryScan()
        advanceUntilIdle()
        assertEquals(3, repo.scans)
        assertEquals(null, picker.state.value.error)
        assertEquals(1, repo.vehicleConnects.size)
    }

    @Test
    fun guestControllerNeverEntersGarageOrTypeMemory() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val device = device("CTRL:VESC", null, controllerType = ControllerType.VESC)
        val vehicles = FakeVehicleRepo(emptyList())
        val edits = mutableListOf<String>()
        val (picker, repo) = component("guest", listOf(device), vehicleRepo = vehicles, editRoutes = edits)
        advanceUntilIdle()
        picker.onConnectWithType(device, SourceChoice.Controller(ControllerType.VESC))
        advanceUntilIdle()
        assertEquals("guest:CTRL:VESC", repo.vehicleConnects.single().id)
        assertTrue(vehicles.stored.isEmpty() && vehicles.rememberedTypes.isEmpty() && edits.isEmpty())
    }

    // ----- G1 Task 3: the type sheet learns controllers -----

    @Test
    fun `tapping a device detected as a controller preselects the matching Controller choice`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val d = device("CTRL:VESC", type = null, controllerType = ControllerType.VESC)
        val (c, _) = component(mode = "guest", scan = listOf(d))
        advanceUntilIdle()

        c.onDeviceTapped(d)

        val opened = c.state.value.typePickerFor
        assertEquals(d.address, opened?.address)
        assertEquals(SourceChoice.Controller(ControllerType.VESC), opened?.let(::preselectedChoice))
    }

    @Test
    fun `tapping a device detected as a BMS preselects the matching Battery choice`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val d = device("BATT:JK", type = BmsType.JK_BMS)
        val (c, _) = component(mode = "guest", scan = listOf(d))
        advanceUntilIdle()

        c.onDeviceTapped(d)

        val opened = c.state.value.typePickerFor
        assertEquals(SourceChoice.Battery(BmsType.JK_BMS), opened?.let(::preselectedChoice))
    }

    @Test
    fun `tapping an unrecognised device preselects nothing, leaving both sections unselected`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val d = device("UNKNOWN:01", type = null)
        val (c, _) = component(mode = "guest", scan = listOf(d))
        advanceUntilIdle()

        c.onDeviceTapped(d)

        val opened = c.state.value.typePickerFor
        assertEquals(d.address, opened?.address, "the sheet still opens for an unrecognised device")
        assertEquals(null, opened?.let(::preselectedChoice))
    }

    // ----- G1 Task 5: a Controller pick actually creates and connects -----

    /**
     * The headline of the whole part: the tap that used to close the sheet and
     * do nothing now produces a persisted, connected, controller-only vehicle
     * and hands the user to its edit form. Every assertion here is one the
     * inert placeholder failed.
     */
    @Test
    fun `picking a controller creates a zero-pack vehicle, connects it and routes to its edit form`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val d = device("CTRL:VESC", type = null, controllerType = ControllerType.VESC)
        val vehicleRepo = FakeVehicleRepo(emptyList())
        val edits = mutableListOf<String>()
        val (c, bmsRepo) = component(
            mode = "add", scan = listOf(d), vehicleRepo = vehicleRepo, editRoutes = edits
        )
        advanceUntilIdle()
        c.onDeviceTapped(d)

        c.onConnectWithType(d, SourceChoice.Controller(ControllerType.VESC))
        advanceUntilIdle()

        val created = vehicleRepo.upserts.single()
        assertTrue(created.packs.isEmpty(), "a controller vehicle stores no pack")
        val ctrl = created.controllers.single()
        assertEquals(ControllerType.VESC, ctrl.controllerType)
        assertEquals("CTRL:VESC", ctrl.address)
        assertTrue(ctrl.providesDerivedBattery, "its controller is the only possible battery source")
        assertEquals(null, ctrl.canId, "G1 never writes a CAN id")

        // Connected as THE vehicle just built — not a guest, not a rebuilt copy.
        assertEquals(listOf(created.id), bmsRepo.vehicleConnects.map { it.id })
        assertEquals(listOf(created.id), edits, "and the user lands on its edit form")
        assertEquals(listOf(created), vehicleRepo.stored, "the row survives a successful connect")
        assertTrue(vehicleRepo.deletes.isEmpty())
        assertEquals(null, c.state.value.typePickerFor)
    }

    /** A supported FarDriver that cannot be reached still rolls back cleanly. */
    @Test
    fun `a FarDriver controller that fails to connect leaves no orphan vehicle`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val d = device("CTRL:FD", type = null, controllerType = ControllerType.FARDRIVER)
        val vehicleRepo = FakeVehicleRepo(emptyList())
        val edits = mutableListOf<String>()
        val (c, bmsRepo) = component(
            mode = "add",
            scan = listOf(d),
            bmsRepo = FakeBmsRepo(listOf(d), Result.failure(IllegalStateException("out of range"))),
            vehicleRepo = vehicleRepo,
            editRoutes = edits
        )
        advanceUntilIdle()

        c.onConnectWithType(d, SourceChoice.Controller(ControllerType.FARDRIVER))
        advanceUntilIdle()

        val s = c.state.value
        assertEquals(null, s.connecting, "the spinner clears, exactly as on an unreachable device")
        assertEquals("out of range", s.error)
        assertTrue(vehicleRepo.stored.isEmpty(), "the persisted vehicle is rolled back — no orphan row")
        assertTrue(edits.isEmpty(), "and the user is not sent to an edit form for a vehicle that is gone")
        assertEquals(1, bmsRepo.vehicleConnects.size, "the supported type reached the repository")
    }

    /**
     * The rollback must also fire for a SUPPORTED controller that simply did
     * not answer — otherwise the previous test would only be proving that the
     * unsupported-type gate short-circuits, not that the failure path works.
     */
    @Test
    fun `a supported controller that fails to connect is rolled back too`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val d = device("CTRL:VESC", type = null, controllerType = ControllerType.VESC)
        val vehicleRepo = FakeVehicleRepo(emptyList())
        val edits = mutableListOf<String>()
        val (c, bmsRepo) = component(
            mode = "add",
            scan = listOf(d),
            bmsRepo = FakeBmsRepo(listOf(d), Result.failure(IllegalStateException("out of range"))),
            vehicleRepo = vehicleRepo,
            editRoutes = edits
        )
        advanceUntilIdle()

        c.onConnectWithType(d, SourceChoice.Controller(ControllerType.VESC))
        advanceUntilIdle()

        assertEquals(1, bmsRepo.vehicleConnects.size, "this one DID reach the repository")
        assertEquals("out of range", c.state.value.error)
        assertTrue(vehicleRepo.stored.isEmpty(), "and the row it wrote first is gone again")
        assertTrue(edits.isEmpty())
    }

    /**
     * The earlier rule persisted a controller in every mode. A guest now uses a
     * transient vehicle. A cold pick still creates a saved vehicle.
     */
    @Test
    fun `a cold controller pick creates a saved vehicle`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val d = device("CTRL:VESC", type = null, controllerType = ControllerType.VESC)
        val vehicleRepo = FakeVehicleRepo(emptyList())
        val (c, bmsRepo) = component(mode = "cold", scan = listOf(d), vehicleRepo = vehicleRepo)
        advanceUntilIdle()

        c.onConnectWithType(d, SourceChoice.Controller(ControllerType.VESC))
        advanceUntilIdle()

        assertEquals(1, vehicleRepo.stored.size)
        assertEquals(1, bmsRepo.vehicleConnects.size)
        assertTrue(bmsRepo.guestConnects.isEmpty(), "and never through the pack-shaped guest path")
    }

    /**
     * The other side of the same branch: picking a BmsType in "add" mode must
     * still do precisely what it did before Task 5 touched this method.
     */
    @Test
    fun `the add-mode BMS path still creates a single-pack vehicle`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val d = device("BATT:JK", type = BmsType.JK_BMS)
        val vehicleRepo = FakeVehicleRepo(emptyList())
        val edits = mutableListOf<String>()
        val (c, bmsRepo) = component(
            mode = "add", scan = listOf(d), vehicleRepo = vehicleRepo, editRoutes = edits
        )
        advanceUntilIdle()

        c.onConnectWithType(d, SourceChoice.Battery(BmsType.JK_BMS))
        advanceUntilIdle()

        val created = vehicleRepo.upserts.single()
        assertEquals(BmsType.JK_BMS, created.packs.single().bmsType)
        assertEquals("BATT:JK", created.packs.single().bmsAddress)
        assertTrue(created.controllers.isEmpty())
        assertEquals(listOf(created.id), bmsRepo.vehicleConnects.map { it.id })
        assertEquals(listOf(created.id), edits)
    }

    @Test
    fun `the add-mode BMS path still rolls back a failed connect`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val d = device("BATT:JK", type = BmsType.JK_BMS)
        val vehicleRepo = FakeVehicleRepo(emptyList())
        val (c, _) = component(
            mode = "add",
            scan = listOf(d),
            bmsRepo = FakeBmsRepo(listOf(d), Result.failure(IllegalStateException("out of range"))),
            vehicleRepo = vehicleRepo
        )
        advanceUntilIdle()

        c.onConnectWithType(d, SourceChoice.Battery(BmsType.JK_BMS))
        advanceUntilIdle()

        assertTrue(vehicleRepo.stored.isEmpty())
        assertEquals("out of range", c.state.value.error)
    }

    @Test
    fun `every controller type is offered by the picker`() {
        // The gate is derived from the same protocol factory used by connect;
        // all current controller protocols are now decodable.
        ControllerType.entries.forEach { t ->
            assertEquals(null, unsupportedControllerReason(t), "$t is connectable and must not be refused")
        }
    }

    // ----- G1: the picker must see a controller vehicle, and must not die on one -----

    /**
     * `startScan()` used to index saved vehicles with
     * `saved.associateBy { it.bmsAddress }` — a `packs.first()` shim that threw
     * on a zero-pack vehicle, killing Picker init in all three modes. It now
     * indexes by every address, which is also the only way a controller
     * vehicle can be matched to the address it actually advertises.
     */
    @Test
    fun `a saved controller-only vehicle is matched by its controller advertisement`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val saved = controllerVehicle(id = "v-vesc", address = "CTRL:01")
        val (c, _) = component(
            mode = "cold",
            scan = listOf(device("CTRL:01", null)),
            saved = listOf(saved)
        )

        c.state.test {
            advanceUntilIdle()
            val s = expectMostRecentItem()
            assertEquals(listOf("v-vesc"), s.myInRange.map { it.id }, "matched as MINE, not a stranger")
            assertTrue(s.otherDevices.isEmpty(), "and therefore not listed as an unknown device")
            assertTrue(s.otherNearby.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a saved vehicle with both sources is matched by its controller advertisement`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val saved = dualSourceVehicle(id = "v-both", packAddress = "PACK:01", ctrlAddress = "CTRL:01")
        val (c, _) = component(
            mode = "cold",
            scan = listOf(device("CTRL:01", null)),
            saved = listOf(saved)
        )

        c.state.test {
            advanceUntilIdle()
            assertEquals(listOf("v-both"), expectMostRecentItem().myInRange.map { it.id })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `reconnecting saved vehicle with no scan hits is not marked nearby`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val saved = vehicle(id = "v-wheel", address = "AA:WHEEL")
        val repo = FakeBmsRepo(emptyList()).apply {
            activeVehicle.value = saved
            connectionState.value = ConnectionState.Reconnecting(attempt = 1, reason = "link lost")
        }
        val (c, _) = component(
            mode = "cold",
            scan = emptyList(),
            saved = listOf(saved),
            bmsRepo = repo
        )

        assertFalse(c.state.value.savedLoaded, "an empty result has not been read at initial composition")
        advanceUntilIdle()

        assertTrue(c.state.value.savedLoaded)
        assertTrue(c.state.value.myInRange.isEmpty(), "a retrying connection is not proof the wheel is nearby")
    }

    @Test
    fun `connected vehicle seed is withdrawn when connection starts reconnecting`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val saved = vehicle(id = "v-wheel", address = "AA:WHEEL")
        val repo = FakeBmsRepo(emptyList()).apply {
            activeVehicle.value = saved
            connectionState.value = ConnectionState.Connected(saved)
        }
        val (c, _) = component(
            mode = "cold",
            scan = emptyList(),
            saved = listOf(saved),
            bmsRepo = repo
        )

        advanceUntilIdle()
        assertEquals(listOf("v-wheel"), c.state.value.myInRange.map { it.id }, "a live connection is visible while it is live")

        repo.connectionState.value = ConnectionState.Reconnecting(attempt = 1, reason = "link lost")
        runCurrent()

        assertTrue(c.state.value.myInRange.isEmpty(), "the synthetic connected row must not outlive the live state")
    }

    @Test
    fun `scan sighting keeps a saved vehicle nearby after connected seed is withdrawn`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val saved = vehicle(id = "v-wheel", address = "AA:WHEEL")
        val hit = device("AA:WHEEL", BmsType.JK_BMS)
        val repo = FakeBmsRepo(listOf(hit)).apply {
            activeVehicle.value = saved
            connectionState.value = ConnectionState.Connected(saved)
        }
        val (c, _) = component(
            mode = "cold",
            scan = listOf(hit),
            saved = listOf(saved),
            bmsRepo = repo
        )

        advanceUntilIdle()
        repo.connectionState.value = ConnectionState.Reconnecting(attempt = 1, reason = "link lost")
        runCurrent()

        assertEquals(listOf("v-wheel"), c.state.value.myInRange.map { it.id }, "a real scan hit remains independent of the connection seed")
    }

    @Test
    fun `a controller-only vehicle in the store does not break classification of others`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        // Merely BUILDING the index over a zero-pack vehicle used to throw, so
        // no device was classified at all. The ordinary BMS vehicle alongside
        // it must still land in myInRange exactly as it always did.
        val (c, _) = component(
            mode = "cold",
            scan = listOf(device("AA:SAVED", BmsType.JK_BMS), device("CC:UNKNOWN", null)),
            saved = listOf(controllerVehicle("v-vesc", "CTRL:01"), vehicle("v1", "AA:SAVED"))
        )

        c.state.test {
            advanceUntilIdle()
            val s = expectMostRecentItem()
            assertEquals(listOf("v1"), s.myInRange.map { it.id })
            assertEquals(listOf("CC:UNKNOWN"), s.otherDevices.map { it.address })
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * `connecting` is compared against `v.primaryAddress` by PickerScreen's
     * row, so the two must agree — and for a controller vehicle the only
     * address that exists is the controller's.
     */
    @Test
    fun `onConnectKnown marks a controller-only vehicle as connecting by its controller address`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val saved = controllerVehicle(id = "v-vesc", address = "CTRL:01")
        val (c, repo) = component(mode = "cold", scan = emptyList(), saved = listOf(saved))
        advanceUntilIdle()

        c.onConnectKnown(saved)
        // onConnectKnown's body runs in scope.launch on the (test) Main
        // dispatcher, so pump it before reading the state it publishes.
        runCurrent()
        assertEquals("CTRL:01", c.state.value.connecting)
        advanceUntilIdle()
        assertEquals(listOf("v-vesc"), repo.vehicleConnects.map { it.id })
    }

    @Test
    fun `onConnectKnown still marks a pack-only vehicle by its BMS address`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val saved = vehicle(id = "v1", address = "AA:SAVED")
        val (c, _) = component(mode = "cold", scan = emptyList(), saved = listOf(saved))
        advanceUntilIdle()

        c.onConnectKnown(saved)
        runCurrent()
        assertEquals("AA:SAVED", c.state.value.connecting, "the BMS path is unchanged")
    }

    @Test
    fun `onDeviceTapped opens and onTypeSheetDismissed closes the type sheet`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val d = device("CC:UNKNOWN", null)
        val (c, _) = component(mode = "guest", scan = listOf(d))
        advanceUntilIdle()

        c.onDeviceTapped(d)
        assertEquals("CC:UNKNOWN", c.state.value.typePickerFor?.address)
        c.onTypeSheetDismissed()
        assertTrue(c.state.value.typePickerFor == null)
    }
}
