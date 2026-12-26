package ru.sodovaya.volty.presentation.dashboard

import com.arkivanov.decompose.ComponentContext
import com.arkivanov.essenty.lifecycle.doOnDestroy
import ru.sodovaya.volty.domain.model.BmsData
import ru.sodovaya.volty.domain.model.ConnectionState
import ru.sodovaya.volty.domain.model.ControllerData
import ru.sodovaya.volty.domain.model.PackState
import ru.sodovaya.volty.domain.model.Vehicle
import ru.sodovaya.volty.domain.repository.BmsRepository
import ru.sodovaya.volty.domain.repository.VehicleRepository
import ru.sodovaya.volty.domain.stats.BmsReadings
import ru.sodovaya.volty.domain.model.cellCountOrNull
import ru.sodovaya.volty.presentation.common.displayedCellSpreadMv
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

interface DashboardComponent {
    val state: StateFlow<State>
    fun onPillClicked()
    fun onSheetDismiss()
    fun onSwitchVehicle(v: Vehicle)
    fun onAddBattery()
    fun onDisconnect()
    /** Graph is no longer a top-level tab — every dashboard carries a button to it. */
    fun onOpenGraph()
    fun onPackClicked(packIndex: Int)

    data class State(
        val vehicle: Vehicle? = null,
        val data: BmsData = BmsData(),
        /** Null means this averaging window has no measured power. */
        val avgPowerW: Float? = null,
        /** Null means this averaging window has no measured current. */
        val avgCurrentA: Float? = null,
        // 30 s window — used only for the charge/discharge direction decision so
        // brief regen bursts during a long discharge don't flip the label, but
        // plugging in a charger flips it within ~30 s.
        val recentAvgPowerW: Float? = null,
        val powerMin: Float? = null,
        val powerPeak: Float? = null,
        val sparkline: List<Float> = emptyList(),
        /** Controller-side estimate, used only when packs have no power reading. */
        val motion: ControllerData = ControllerData(),
        /** Controller history is discharge-positive, matching the graph's display convention. */
        val motionPowerMin: Float? = null,
        val motionPowerPeak: Float? = null,
        val motionSparkline: List<Float> = emptyList(),
        val cellsMinV: Float = 0f,
        val cellsMaxV: Float = 0f,
        val cellsDeltaMv: Int = 0,
        /** Per-pack state. Exactly one entry for a conventional battery. */
        val packs: List<PackState> = emptyList(),
        /** true when some pack is offline and the aggregate covers only the rest. */
        val isPartial: Boolean = false,
        val savedVehicles: List<Vehicle> = emptyList(),
        val sheetOpen: Boolean = false,
        val isCharging: Boolean = false,
        val connection: ConnectionState = ConnectionState.Idle
    ) {
        /**
         * The branch summary block renders only for a genuinely multi-branch
         * battery. With one pack (every existing user) it must not render at
         * all, keeping the dashboard pixel-identical to the single-pack layout.
         */
        val showBranches: Boolean get() = packs.size > 1
        val numberedCells: Boolean get() = canNumberCells(
            data, vehicle?.cellCountOrNull, showBranches || isPartial || (vehicle?.packs?.size ?: 0) > 1
        )
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultDashboardComponent(
    componentContext: ComponentContext,
    private val bmsRepository: BmsRepository,
    private val vehicleRepository: VehicleRepository,
    // Renamed from onOpenGraph so it doesn't collide with the interface's
    // onOpenGraph() method (a same-named property would make `onOpenGraph()`
    // resolve to the function and recurse forever).
    private val onOpenGraphRequested: () -> Unit,
    private val onOpenSettings: () -> Unit,
    private val onOpenAddBattery: () -> Unit,
    private val onOpenPackDetail: (packIndex: Int) -> Unit,
    private val onDisconnectRequested: () -> Unit,
    private val onSwitchRequested: ((String) -> Unit)? = null,
) : DashboardComponent, ComponentContext by componentContext {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val _state: MutableStateFlow<DashboardComponent.State> = run {
        val initialData = bmsRepository.activeData.value
        val initialVehicle = bmsRepository.activeVehicle.value
        val initialSnapshot = bmsRepository.activeVehicleData.value
        val cells = initialData.cellVoltages
        val minV = if (cells.isEmpty()) 0f else cells.min()
        val maxV = if (cells.isEmpty()) 0f else cells.max()
        // movingAverage is a cold Flow — its initial seed comes from the
        // collector launched in `init`. Until then (and when every sample is
        // unavailable) the state remains explicitly unknown, never zero.
        MutableStateFlow(
            DashboardComponent.State(
                data = initialData,
                vehicle = initialVehicle,
                motion = initialSnapshot.motion,
                packs = initialSnapshot.packs,
                isPartial = initialSnapshot.isPartial,
                cellsMinV = minV,
                cellsMaxV = maxV,
                cellsDeltaMv = displayedCellSpreadMv(minV, maxV),
                isCharging = BmsReadings.current(initialData)?.let { it > 0.05f } ?: false,
                connection = bmsRepository.connectionState.value,
            )
        )
    }
    override val state: StateFlow<DashboardComponent.State> = _state.asStateFlow()

    init {
        lifecycle.doOnDestroy { scope.coroutineContext[Job]?.cancel() }

        scope.launch {
            bmsRepository.activeData
                .combine(bmsRepository.activeVehicle) { d, v -> d to v }
                .collect { (data, vehicle) ->
                    _state.update { current ->
                        val cells = data.cellVoltages
                        val minV = if (cells.isEmpty()) 0f else cells.min()
                        val maxV = if (cells.isEmpty()) 0f else cells.max()
                        current.copy(
                            data = data,
                            vehicle = vehicle,
                            cellsMinV = minV,
                            cellsMaxV = maxV,
                            cellsDeltaMv = displayedCellSpreadMv(minV, maxV),
                            isCharging = BmsReadings.current(data)?.let { it > 0.05f } ?: false
                        )
                    }
                }
        }

        scope.launch {
            bmsRepository.activeVehicleData.collect { vd ->
                _state.update {
                    it.copy(
                        packs = vd.packs,
                        isPartial = vd.isPartial,
                        motion = vd.motion
                    )
                }
            }
        }

        scope.launch {
            vehicleRepository.vehicles.collect { list ->
                _state.update { it.copy(savedVehicles = list) }
            }
        }

        scope.launch {
            bmsRepository.connectionState.collect { c ->
                _state.update { it.copy(connection = c) }
            }
        }

        scope.launch {
            // Follow the active vehicle: its averagingWindowMin may differ per
            // battery and can change after a vehicle switch or an edit. A
            // one-shot read at init raced the (initially null) vehicle and
            // silently fell back to 5 min forever.
            bmsRepository.activeVehicle
                .map { (it?.averagingWindowMin ?: 5).minutes }
                .distinctUntilChanged()
                .flatMapLatest { window -> bmsRepository.movingAverage(window) }
                .collect { avg ->
                    _state.update { it.copy(avgPowerW = avg.avgPowerW, avgCurrentA = avg.avgCurrentA) }
                }
        }

        // Second moving-average subscription with a SHORT window. Drives only the
        // charge/discharge direction decision in HeroCard — fast enough to flip
        // within ~30 s of plugging in / unplugging, slow enough to ignore brief
        // regen blips during a long discharge.
        scope.launch {
            bmsRepository.movingAverage(30.seconds).collect { avg ->
                _state.update { it.copy(recentAvgPowerW = avg.avgPowerW) }
            }
        }

        scope.launch {
            bmsRepository.samples(5.minutes).collect { samples ->
                // Graphs are consumption-positive: discharge plots upward. Domain
                // convention is "+ = charging", so negate power for the sparkline
                // and its range. powerMin/powerPeak are derived from the negated
                // series, so powerPeak = peak consumption and the PowerRangeBar
                // marker (data.power negated at the call site) reads as consumption.
                val powers = samples.mapNotNull { sample ->
                    BmsReadings.power(sample)?.let { power -> (-power).takeUnless { it == 0f } ?: 0f }
                }
                _state.update {
                    it.copy(
                        sparkline = powers,
                        powerMin = powers.minOrNull(),
                        powerPeak = powers.maxOrNull()
                    )
                }
            }
        }

        scope.launch {
            bmsRepository.motionSamples(5.minutes).collect { samples ->
                // Controller power is discharge-positive, already matching the
                // dashboard sparkline's consumption-positive convention.
                val powers = samples.mapNotNull { sample ->
                    sample.powerW.takeIf { sample.isConnected && sample.hasPower }
                }
                _state.update {
                    it.copy(
                        motionSparkline = powers,
                        motionPowerMin = powers.minOrNull(),
                        motionPowerPeak = powers.maxOrNull()
                    )
                }
            }
        }
    }

    override fun onPillClicked() { _state.update { it.copy(sheetOpen = !it.sheetOpen) } }
    override fun onSheetDismiss() { _state.update { it.copy(sheetOpen = false) } }

    private var switchJob: Job? = null

    override fun onSwitchVehicle(v: Vehicle) {
        if (switchJob?.isActive == true) return
        _state.update { it.copy(sheetOpen = false) }
        switchJob = scope.launch {
            bmsRepository.disconnect()
            // The common connection page owns the dial, failure, immediate retry and cancellation.
            if (onSwitchRequested != null) onSwitchRequested.invoke(v.id)
            else if (bmsRepository.connect(v).isFailure) onDisconnectRequested()
        }
    }

    override fun onAddBattery() { onOpenAddBattery() }

    override fun onDisconnect() {
        scope.launch {
            bmsRepository.disconnect()
            onDisconnectRequested()
        }
    }

    override fun onPackClicked(packIndex: Int) { onOpenPackDetail(packIndex) }

    override fun onOpenGraph() { onOpenGraphRequested() }
}

// Helper math: time remaining (to-empty when discharging, to-full when charging)
fun timeRemainingDescription(
    isCharging: Boolean,
    remainingAh: Float,
    capacityAh: Float,
    avgPowerW: Float?,
    nominalV: Float
): String {
    val power = avgPowerW?.let { kotlin.math.abs(it) } ?: return "—"
    if (power < 1f || nominalV <= 0f) return "—"
    val avgCurrentA = power / nominalV
    val targetAh = if (isCharging) (capacityAh - remainingAh) else remainingAh
    if (targetAh <= 0f) return "—"
    val hoursLeft = targetAh / avgCurrentA
    val totalMinutes = (hoursLeft * 60).toInt()
    val h = totalMinutes / 60
    val m = totalMinutes % 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}
