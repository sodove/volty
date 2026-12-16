package ru.sodovaya.volty.presentation.vehicle

import ru.sodovaya.volty.domain.model.supportsPwmEstimation
import ru.sodovaya.volty.domain.model.capabilities
import com.arkivanov.decompose.ComponentContext
import com.arkivanov.essenty.backhandler.BackCallback
import com.arkivanov.essenty.lifecycle.doOnDestroy
import ru.sodovaya.volty.domain.model.AlertConfig
import ru.sodovaya.volty.domain.model.AutoVolumeSettings
import ru.sodovaya.volty.domain.model.BatteryCapacity
import ru.sodovaya.volty.domain.model.BmsType
import ru.sodovaya.volty.domain.model.CapacityUnit
import ru.sodovaya.volty.domain.model.Chemistry
import ru.sodovaya.volty.domain.model.ControllerType
import ru.sodovaya.volty.domain.model.DashboardStyle
import ru.sodovaya.volty.domain.model.MotorConfig
import ru.sodovaya.volty.domain.model.MotorConfigProvenance
import ru.sodovaya.volty.domain.model.PackTopology
import ru.sodovaya.volty.domain.model.SecondaryGauge
import ru.sodovaya.volty.domain.model.Vehicle
import ru.sodovaya.volty.domain.model.VehicleType
import ru.sodovaya.volty.data.bms.vesc.VescSetupConfig
import ru.sodovaya.volty.domain.model.VehicleData
import ru.sodovaya.volty.domain.model.bmsAddressOrNull
import ru.sodovaya.volty.domain.model.bmsTypeOrNull
import ru.sodovaya.volty.domain.model.isDemo
import ru.sodovaya.volty.domain.model.primaryAddress
import ru.sodovaya.volty.domain.model.isGuest
import ru.sodovaya.volty.domain.model.yieldsBms
import ru.sodovaya.volty.domain.repository.BmsRepository
import ru.sodovaya.volty.domain.repository.CanDiscovery
import ru.sodovaya.volty.domain.repository.CanScanRefusal
import ru.sodovaya.volty.domain.repository.CanScanRefusedException
import ru.sodovaya.volty.domain.repository.DiscoveredDevice
import ru.sodovaya.volty.domain.repository.DeviceTypeMemory
import ru.sodovaya.volty.domain.repository.VehicleRepository
import ru.sodovaya.volty.domain.stats.GaugeScale
import ru.sodovaya.volty.data.bms.ControllerConfigSource
import ru.sodovaya.volty.data.bms.LearnedCellCountSource
import ru.sodovaya.volty.data.energy.RangeSource
import ru.sodovaya.volty.domain.energy.EnergyRecord
import ru.sodovaya.volty.domain.energy.OcvCurve
import ru.sodovaya.volty.domain.energy.VehicleEnergyStore
import ru.sodovaya.volty.domain.energy.CapacityLearningStatus
import ru.sodovaya.volty.domain.energy.EnergyState
import ru.sodovaya.volty.domain.energy.LearnedCapacity
import ru.sodovaya.volty.domain.model.ConnectionState
import ru.sodovaya.volty.domain.energy.BegodeCurrentSettings
import ru.sodovaya.volty.domain.energy.BegodeCurrentSign
import ru.sodovaya.volty.domain.energy.BegodeCurrentStore
import ru.sodovaya.volty.domain.energy.MAX_BEGODE_CURRENT_OFFSET_A
import ru.sodovaya.volty.domain.stats.VoltageSocEstimator
import ru.sodovaya.volty.presentation.picker.ScannedAdd
import ru.sodovaya.volty.presentation.picker.addBmsType
import ru.sodovaya.volty.presentation.picker.addControllerType
import ru.sodovaya.volty.presentation.picker.withScanHit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import com.arkivanov.essenty.lifecycle.doOnResume
import ru.sodovaya.volty.domain.model.DEFAULT_PWM_ALARM_THRESHOLD_PERCENT
import ru.sodovaya.volty.domain.model.PwmManual
import ru.sodovaya.volty.domain.pwm.PwmEvidence
import ru.sodovaya.volty.presentation.vehicle.pwm.ManualParse
import ru.sodovaya.volty.presentation.vehicle.pwm.PwmCalibrationSummary
import ru.sodovaya.volty.presentation.vehicle.pwm.PwmEntry
import ru.sodovaya.volty.presentation.vehicle.pwm.parsePwmManual
import ru.sodovaya.volty.presentation.vehicle.pwm.parsePwmThreshold
import ru.sodovaya.volty.presentation.vehicle.pwm.pwmEntryOf
import ru.sodovaya.volty.presentation.vehicle.pwm.pwmNumberText
import ru.sodovaya.volty.presentation.vehicle.pwm.pwmSummaryOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

interface VehicleEditComponent : DraftExitComponent {
    val state: StateFlow<State>

    /**
     * The hub page that is open, or null on the hub itself. **View state, not draft state**:
     * opening and closing a section changes nothing in [state], is never dirty, and survives
     * nothing - it is the rider's position in one sitting.
     */
    val section: StateFlow<VehicleEditSection?>
    fun onOpenSection(section: VehicleEditSection)
    fun onCloseSection()

    /**
     * Back from the screen's own arrow: leaves the open section, and only from the hub does
     * what [onCancel] does. The system gesture takes the same route.
     */
    fun onBack()

    fun onNameChanged(name: String)
    fun onVehicleTypeChanged(type: VehicleType)
    fun onChemistryChanged(c: Chemistry)
    fun onAveragingWindowChanged(min: Int)
    fun onCellHighVChanged(v: Float?)
    fun onCellLowVChanged(v: Float?)
    fun onCellDeltaMvChanged(v: Int?)
    fun onTemperatureWarnChanged(v: Float?)
    fun onTemperatureHighChanged(v: Float?)
    fun onSocLowChanged(v: Int?)
    fun onSocCutoffChanged(v: Int?)
    /**
     * The nameplate capacity the rider reads off the pack, as typed. Comma and dot decimals both
     * parse; blank clears it; anything else that is not a positive number is flagged
     * ([State.capacityError]) and counts as no capacity ([State.batteryCapacity] is null).
     */
    fun onCapacityChanged(text: String)

    /** Changes the unit only. The typed number is kept as it is - a Wh figure is not an Ah figure. */
    fun onCapacityUnitChanged(unit: CapacityUnit)

    /** Forget what the app learned about this pack (capacity, resistance). Entered capacity stays. */
    fun onResetLearnedEnergy()
    fun onBegodeCurrentSign(address: String, sign: BegodeCurrentSign?) {}
    fun onBegodeCurrentOffset(address: String, text: String?) {}

    // ----- Estimated PWM -----

    /** The wheel's alarm threshold as typed; valid only as a whole percent in 1..100 ([State.pwmThresholdError]). */
    fun onPwmThresholdChanged(text: String)

    /** The rider's own free-spin point: km/h at V, both or neither ([State.pwmManualError]). Never a per-model value. */
    fun onPwmManualKmhChanged(text: String)
    fun onPwmManualVoltsChanged(text: String)

    /**
     * Open the calibration wizard. **Refused unless the wheel is proven not to report PWM**
     * ([State.pwmEntry] == [PwmEntry.WIZARD]) and the typed threshold has been saved (the wizard fits against the
     * stored one), so a stale or contradicting entry point cannot start a calibration the app would never use.
     */
    fun onOpenPwmWizard()

    /** Forget the stored calibration (live estimator and row); the evidence and the typed manual point stay. */
    fun onResetPwmCalibration()
    fun onDisconnectNotifyChanged(enabled: Boolean)
    fun onChargeCompleteNotifyChanged(enabled: Boolean)
    fun onDashboardStyleChanged(style: DashboardStyle?)
    fun onSecondaryGaugeChanged(gauge: SecondaryGauge)
    fun onAutoVolumeEnabledChanged(enabled: Boolean)
    fun onAutoVolumeVolumeRangeChanged(minPercent: Int, maxPercent: Int)
    fun onAutoVolumeSpeedRangeChanged(minKmh: Int, maxKmh: Int)
    fun onAutoVolumeDeadbandChanged(kmh: Int)
    /**
     * Open the per-vehicle alert settings screen (F Task 9).
     *
     * Navigation only — **no state on this form**, deliberately. The alert rules
     * are edited and persisted by their own component, which is PUSHED on top of
     * this one (RootComponent) and therefore writes while this component is still
     * alive holding a stale snapshot. [onSave] re-reads the vehicle from the
     * repository at save time and edits THAT, so the rules written while this
     * form was in the background are the ones a later save carries forward.
     */
    fun onOpenAlerts()

    /**
     * Open the app-wide unit setting (km / mi, `B §9`) — Settings, pushed on top
     * of this form exactly like [onOpenAlerts].
     *
     * A **link, not a copy** (`G §4`): the unit system is one app-level
     * preference, and a per-vehicle control that wrote the same key would read
     * as a per-vehicle setting and quietly change every other vehicle. Nothing
     * on this form's state moves, so nothing here can go stale.
     */
    fun onOpenUnits()

    /**
     * Open «Всё о ТС» for this vehicle, pushed on top of this form like [onOpenAlerts]. Navigation
     * only; the screen is read-only and only offered for a saved vehicle.
     */
    fun onOpenInfo()
    fun onSave()

    /**
     * The app-bar Cancel slot and the system back gesture. Unsaved work raises
     * [State.discardPrompt]; a clean form invokes the normal cancel route now.
     */
    fun onCancel()

    /**
     * Ask this retained composer to allow a stack-destroying root action.
     *
     * Unlike [onCancel], the continuation is supplied by the caller: a
     * dashboard disconnect lands on Scanning, while another destructive route
     * may have a different destination. The continuation stays private; state
     * exposes only the prompt the renderer needs.
     */
    override fun requestExit(onDiscarded: () -> Unit)
    fun onDiscardConfirmed()
    fun onDiscardDismissed()
    fun onDelete()

    // ----- The composer (G2 Task 2): a vehicle is N sources -----
    //
    // Every one of these is a thin delegation to a pure operation in
    // VehicleComposer.kt, which is where the decisions live and where they are
    // tested. Sources are addressed by [PackDraft.key] / [ControllerDraft.key]
    // rather than by position, because removal and reorder renumber positions
    // under the screen's feet.

    fun onAddPack(bmsType: BmsType, address: String, label: String = "")
    fun onAddController(controllerType: ControllerType, address: String, label: String = "")

    /**
     * Remove a source. **Refused, not thrown, when it would leave the vehicle
     * with none** — [Vehicle]'s own `init` requires a source and this screen
     * must never be able to reach that exception. [State.canRemoveSource] is
     * the same fact for the screen to disable the control with.
     */
    fun onRemovePack(key: String)
    fun onRemoveController(key: String)

    /** Out-of-range moves are no-ops, so a drag gesture can never fail. */
    fun onMovePack(from: Int, to: Int)
    fun onMoveController(from: Int, to: Int)

    fun onPackLabelChanged(key: String, label: String)
    fun onPackTypeChanged(key: String, bmsType: BmsType)
    fun onPackAddressChanged(key: String, address: String)
    fun onPackCanIdChanged(key: String, canId: Int?)

    /**
     * The rider's own series-cell count for this pack (Task 3) — the only path
     * to a rail voltage on a wheel with no smart BMS, since a dumb wheel sends
     * no cell frames and `KableBmsRepository.maybePersistCellCount`'s auto-fill
     * can never derive one. Blank clears to `null`, not `0` — see [PackDraft].
     */
    fun onPackCellCountChanged(key: String, cellCount: Int?)
    /** The series count of the battery a controller provides (1..48; anything else clears it). */
    fun onControllerDerivedCellCountChanged(key: String, cellCount: Int?)

    fun onControllerLabelChanged(key: String, label: String)
    fun onControllerTypeChanged(key: String, controllerType: ControllerType)
    fun onControllerAddressChanged(key: String, address: String)
    fun onControllerCanIdChanged(key: String, canId: Int?)
    fun onControllerMotorChanged(key: String, motor: MotorConfig)

    /**
     * The three [MotorConfig] numbers, per controller and one field at a time —
     * the per-source replacement for the flat Motor card G1 left behind, which
     * was the last positional editor on this screen (it wrote `controllers[0]`).
     *
     * Nullable because that is what a cleared text box is, and the value stays
     * null on the draft until the save resolves it: see [MotorDraft]. That is
     * the rule the flat card carried, rehomed onto the source it edits — where
     * it no longer needs a second copy of the numbers in [State] to keep a
     * cleared box from refilling itself on the next unrelated edit.
     */
    fun onControllerPolePairsChanged(key: String, v: Int?)
    fun onControllerWheelDiameterChanged(key: String, v: Int?)
    fun onControllerGearRatioChanged(key: String, v: Float?)

    /** Feed a one-shot controller setup answer into the editable row. */
    fun onControllerSetupReported(key: String, config: VescSetupConfig)

    /**
     * The rider's word on a controller's derived battery. It is recorded as an
     * explicit choice and a later source-set change will **not** overwrite it —
     * see [DerivedBatteryChoice] for the rule and why.
     */
    fun onControllerDerivedBatteryChanged(key: String, enabled: Boolean)

    fun onTopologyChanged(topology: PackTopology)

    // ----- Alias groups (G2 Task 4): two sources, one physical pack -----

    /**
     * Mark two battery sources as **the same physical pack** reached two ways
     * (`G §5`, `01-linking §4`) — the product owner's ANT, reachable directly
     * over BLE while parked and through the head unit while riding.
     *
     * The rider's word, and it has to be: nothing on the wire says two BLE
     * endpoints lead to one battery. Without it the app counts the pack twice
     * (doubled capacity, doubled energy) and the `C §5` handoff has no way to
     * know which two links contend for it. See [VehicleDraft.groupPacks] for
     * what happens when the pair spans two existing groups.
     */
    fun onGroupPacks(keyA: String, keyB: String)

    /** Take a pack out of its alias group. See [VehicleDraft.ungroupPack]. */
    fun onUngroupPack(key: String)

    /**
     * "Yield BMS to head unit while riding" (`C §5`).
     *
     * Belongs to an alias group rather than to the vehicle at large — it is
     * about which of *two paths to one battery* the app gives up — so the screen
     * shows it only where such a group exists
     * ([VehicleDraft.handoffAliasGroups]). It is stored on [Vehicle] all the
     * same, because a vehicle can have several such groups and the policy is one
     * answer for all of them; splitting it per group would be a storage change
     * for a distinction no rider has asked for.
     *
     * **Unset means ON** ([Vehicle.yieldBmsToHeadUnit]), so the toggle comes up
     * checked on a group that has never been configured, which is the default
     * `C §5` specifies. Tapping it writes an explicit answer; nothing here can
     * write it back to "unset".
     */
    fun onYieldBmsToHeadUnitChanged(enabled: Boolean)

    // ----- Discovery (G2 Task 5): the composer learns an address -----
    //
    // Until this task, adding a second source meant typing a BLE MAC by hand,
    // which made `G §3`'s second flow painful and its third and fourth
    // impossible. Two ways in, and neither of them auto-adds anything:
    //
    //  - a BLE SCAN, which is the picker's own `BmsRepository.scanAll()` — one
    //    scanner, shared, see `presentation/picker/SourceScan.kt`;
    //  - CAN DISCOVERY behind a connected gateway (`ComposerCanDiscovery.kt`).

    /**
     * Open the scan sheet and start collecting. Idempotent: a second call while
     * the sheet is open does not start a second collector.
     */
    fun onStartDeviceScan()

    /** Close the sheet and cancel the scan. A scan must not outlive the sheet. */
    fun onStopDeviceScan()

    /**
     * Add [device] to the draft as [add] — the whole point of the scan, and the
     * only thing that ever writes a scanned address into the draft.
     * [ScannedAdd.WHEEL] is `G §3` flow 3: one add, two sources, one link.
     */
    fun onAddScannedDevice(device: DiscoveredDevice, add: ScannedAdd)

    /**
     * Run one `PING_CAN` against [State.canScanTarget].
     *
     * **Refused while one is running**, because the firmware silently discards a
     * second `PING_CAN` inside its ~2.5 s window and answers neither
     * (`C §10.2`) — a rider who tapped twice would wait out a window that can
     * never reply. Refused too when there is no target: the screen says so
     * rather than offering a scan it cannot perform.
     */
    fun onDiscoverCanDevices()

    /**
     * Add one discovered CAN device. [asBattery] chooses which half — a raw CAN
     * id says nothing about what the node is, so the rider does.
     *
     * Never called by discovery itself (`G §3`: never auto-add).
     */
    fun onAddCanCandidate(candidate: CanCandidate, asBattery: Boolean)

    /** Dismiss the scan result — the offers, not the sources already added. */
    fun onDismissCanScan()

    /**
     * Exactly the values this form can persist. Transient scan, telemetry,
     * validation and progress state are deliberately absent: only rider edits
     * can make a form dirty.
     */
    data class EditableValues(
        val name: String,
        val vehicleType: VehicleType,
        val chemistry: Chemistry,
        val bmsType: BmsType,
        val bmsAddress: String,
        val averagingWindowMin: Int,
        val cellHighV: Float?,
        val cellLowV: Float?,
        val cellDeltaMv: Int?,
        val temperatureWarnC: Float?,
        val temperatureHighC: Float?,
        val socLowPercent: Int?,
        val socCutoffPercent: Int?,
        val cellHighEnabled: Boolean,
        val cellLowEnabled: Boolean,
        val cellDeltaEnabled: Boolean,
        val temperatureWarnEnabled: Boolean,
        val temperatureHighEnabled: Boolean,
        val socLowEnabled: Boolean,
        val socCutoffEnabled: Boolean,
        val disconnectNotify: Boolean,
        val chargeCompleteNotify: Boolean,
        val dashboardStyle: DashboardStyle?,
        val secondaryGauge: SecondaryGauge,
        val autoVolume: AutoVolumeSettings,
        val topology: PackTopology,
        val yieldBmsToHeadUnit: Boolean?,
        val batteryCapacity: BatteryCapacity?,
        val pwmThresholdPercent: Int?,
        val pwmManual: PwmManual?,
        val draft: PersistableVehicleDraft
    )


    data class State(
        val isEditing: Boolean = false,
        val name: String = "",
        val vehicleType: VehicleType = VehicleType.OTHER,
        val chemistry: Chemistry = Chemistry.LI_ION_NMC,
        val bmsType: BmsType = BmsType.JK_BMS,
        val bmsAddress: String = "",
        /**
         * The loaded vehicle, carried ONLY so the read-only source header can
         * name it through the one shared
         * [ru.sodovaya.volty.presentation.common.vehicleSourceLabel] chain
         * instead of growing a second fallback of its own. A controller-only
         * vehicle has no [bmsType] to describe, and rendering the placeholder
         * default made the form claim a JK BMS that does not exist.
         *
         * Null while CREATING — there is no vehicle yet, and the (possibly
         * prefilled) [bmsType] above is genuinely the answer there.
         */
        val sourceVehicle: Vehicle? = null,
        /**
         * The address that header shows. The primary PACK's whenever there is
         * one — byte-for-byte what the row displayed before — else the
         * vehicle's identity address, which for a controller-only vehicle is
         * its controller's.
         *
         * Separate from [bmsAddress] on purpose: the create draft is seeded
         * from it, and a controller's address must never reach that pack.
         * (Editing never builds a pack — see [onSave].)
         * "" (rendered as an em-dash) when neither exists.
         */
        val sourceAddress: String = "",
        val averagingWindowMin: Int = 5,
        val cellHighV: Float? = null,
        val cellLowV: Float? = null,
        val cellDeltaMv: Int? = 200,
        val temperatureWarnC: Float? = 50f,
        val temperatureHighC: Float? = 60f,
        val socLowPercent: Int? = 15,
        val socCutoffPercent: Int? = null,
        val cellHighEnabled: Boolean = true,
        val cellLowEnabled: Boolean = true,
        val cellDeltaEnabled: Boolean = true,
        val temperatureWarnEnabled: Boolean = true,
        val temperatureHighEnabled: Boolean = true,
        val socLowEnabled: Boolean = true,
        val socCutoffEnabled: Boolean = true,
        val disconnectNotify: Boolean = true,
        val chargeCompleteNotify: Boolean = true,
        /** Null = follow the app-level default. */
        val dashboardStyle: DashboardStyle? = null,
        val secondaryGauge: SecondaryGauge = SecondaryGauge.DUTY,
        val autoVolume: AutoVolumeSettings = AutoVolumeSettings(),
        /** How this vehicle's packs are wired. Editable since G2. */
        val topology: PackTopology = PackTopology.PARALLEL,
        /**
         * `C §5`'s ride-time handoff, three-valued exactly as
         * [Vehicle.yieldBmsToHeadUnit] is: **null means "follow the default",
         * which is ON**. Seeded from the loaded vehicle and written straight
         * back, so a vehicle whose rider never touched the toggle keeps its
         * unset column rather than being claimed to have opted in.
         */
        val yieldBmsToHeadUnit: Boolean? = null,
        /**
         * The editable source set (G2 Task 2). Seeded from the loaded vehicle
         * by [draftOf] and round-trips it exactly. Creation is seeded with its
         * initial BMS source and owns the same draft from then on.
         */
        val draft: VehicleDraft = VehicleDraft(),
        /** Everything wrong with [draft] right now — see [ComposerIssue]. */
        val issues: List<ComposerIssue> = emptyList(),
        /**
         * What this sitting has observed of the vehicle being edited (G2 Task
         * 4), and the second input to [issues].
         *
         * Two of the advisories are about the rider's **hardware** rather than
         * their configuration — whether two battery sources are one pack, and
         * whether a head unit is really an ESC — and neither can be decided from
         * a draft. Bounded by construction (see [ComposerTelemetry]) and never
         * persisted: it describes this sitting, which is also the only evidence
         * the rider could be shown.
         */
        val telemetry: ComposerTelemetry = ComposerTelemetry(),
        /**
         * Whether the rider has touched the pack / controller list at all.
         *
         * The save applies [draft] **only** to the half it is set for, and
         * otherwise leaves the stored vehicle's own list alone. That is Task 1's
         * polarity carried into the composer: [draft] is a snapshot taken when
         * the form opened, and the pack auto-fill
         * (`KableBmsRepository.maybePersistPacks`) can append a wheel's second
         * branch to the stored row *while this form is open*. Writing a
         * never-edited draft back would silently drop it — losing a field by
         * saving a stale copy rather than by forgetting to copy it, which is
         * the same defect in a different costume.
         */
        val packsEdited: Boolean = false,
        val controllersEdited: Boolean = false,
        val nameError: Boolean = false,
        /** Save found that the resulting vehicle would have no controller or pack. */
        val missingSourceError: Boolean = false,
        /**
         * [onSave] refused because of a blocking [ComposerIssue] — the
         * counterpart of [nameError], so a screen that wires only the button
         * still says something instead of appearing dead. Cleared by any change
         * to the source set, which is the only thing that can fix it.
         */
        val saveBlocked: Boolean = false,
        val saving: Boolean = false,

        /** Values as loaded, or as last successfully persisted by [onSave]. */
        val savedValues: EditableValues? = null,
        /** True while the established discard dialog is visible. */
        val discardPrompt: Boolean = false,

        // ----- Discovery (G2 Task 5) -----

        /** Whether the scan sheet is open. The scan runs only while it is. */
        val scanning: Boolean = false,
        /** Devices this scan has seen, first-appearance order — see `withScanHit`. */
        val scannedDevices: List<DiscoveredDevice> = emptyList(),
        /**
         * The link a CAN scan would run against, or null when there is none
         * (nothing connected, or nothing VESC in the draft). Recomputed from the
         * live connection and the draft — see [canScanTarget]. **Null is a
         * sentence, not a disabled button**: the screen says "connect to the
         * head unit first" rather than offering a scan that cannot work.
         */
        val canScanTarget: String? = null,
        /**
         * What the live link has proven about this vehicle's series cell count, or null (not
         * connected to THIS vehicle, or not proven yet). Evidence for the S row's "determined
         * by the wheel" label; deliberately not part of [editableValues].
         */
        val learnedCellCount: Int? = null,
        /** Where a `PING_CAN` stands — see [CanScanState]. */
        val canScan: CanScanState = CanScanState.Idle,
        /** The capacity field as typed (Energy block). Seeded from the stored capacity. */
        val capacityText: String = "",
        val capacityUnit: CapacityUnit = CapacityUnit.WH,
        /** Null while creating: a vehicle that does not exist yet has learned nothing. */
        val energy: EnergySummary? = null,
        val begodeCurrent: Map<String, BegodeCurrentSettings> = emptyMap(),
        val begodeCurrentError: Boolean = false,

        // ----- Estimated PWM -----

        /** The alarm threshold as typed, percent. Seeded from [Vehicle.pwmAlarmThresholdPercent]. */
        val pwmThresholdText: String = DEFAULT_PWM_ALARM_THRESHOLD_PERCENT.toString(),
        /** The manual free-spin point as typed (km/h, then V). Seeded from [Vehicle.pwmManual]. */
        val pwmManualKmhText: String = "",
        val pwmManualVoltsText: String = "",
        /** What the app has PROVEN about whether this wheel reports PWM; loaded off the main thread, UNKNOWN until then. */
        val pwmEvidence: PwmEvidence = PwmEvidence.UNKNOWN,
        /**
         * The learned or wizard calibration, or null. NEVER a MANUAL-sourced stored row: that row's k is stale (the
         * estimator replaces it on read with the typed manual value), so showing it as the calibration would be a lie.
         */
        val pwmCalibration: PwmCalibrationSummary? = null,
        /** Any stored calibration row at all (a MANUAL-sourced one included): what the reset would wipe. */
        val pwmHasStoredCalibration: Boolean = false
    ) {
        // Evidence belongs to the saved wheel, not an unsaved replacement at the same vehicle id.
        val pwmSettingsAvailable: Boolean
            get() = isEditing && sourceVehicle?.supportsPwmEstimation == true &&
                draft.controllers.singleOrNull()?.let { candidate ->
                    val saved = sourceVehicle.controllers.single()
                    candidate.controllerType == saved.controllerType && candidate.address == saved.address
                } == true && pwmEvidence != PwmEvidence.REPORTS

        val hasMotorSettings: Boolean get() = draft.controllers.any { it.controllerType.capabilities.needsDiameter }

        val pwmThresholdPercent: Int? get() = parsePwmThreshold(pwmThresholdText)
        val pwmThresholdError: Boolean get() = pwmSettingsAvailable && pwmThresholdPercent == null
        private val pwmManualParse: ManualParse get() = parsePwmManual(pwmManualKmhText, pwmManualVoltsText)
        val pwmManual: PwmManual? get() = (pwmManualParse as? ManualParse.Value)?.manual
        val pwmManualError: Boolean get() = pwmSettingsAvailable && pwmManualParse == ManualParse.Invalid
        val pwmEntry: PwmEntry get() = if (!pwmSettingsAvailable && pwmEvidence != PwmEvidence.REPORTS)
            PwmEntry.NOT_KNOWN_YET else pwmEntryOf(pwmEvidence)

        /** The typed threshold differs from the saved one: the wizard would fit against the wrong number. */
        val pwmWizardNeedsSave: Boolean
            get() = savedValues != null && pwmThresholdPercent != savedValues.pwmThresholdPercent

        /** The typed capacity, or null for blank and for anything that is not a positive number. */
        val batteryCapacity: BatteryCapacity?
            get() = parseCapacity(capacityText, capacityUnit)

        /** Non-blank text that is not a positive number. Blank is a clear, not a mistake. */
        val capacityError: Boolean get() = capacityText.isNotBlank() && batteryCapacity == null

        /**
         * LEARNED when a learned figure exists; LEARNING when nothing is learned AND no capacity is
         * entered (the app is the only source of one); HIDDEN when a capacity is entered and nothing
         * is learned yet - there is nothing honest to add.
         */
        val learnedCaption: LearnedCaption
            get() = when {
                energy?.learnedNameplateWh != null -> LearnedCaption.LEARNED
                batteryCapacity == null -> LearnedCaption.LEARNING
                else -> LearnedCaption.HIDDEN
            }

        val editableValues: EditableValues
            get() = EditableValues(
                name = name,
                vehicleType = vehicleType,
                chemistry = chemistry,
                bmsType = bmsType,
                bmsAddress = bmsAddress,
                averagingWindowMin = averagingWindowMin,
                cellHighV = cellHighV,
                cellLowV = cellLowV,
                cellDeltaMv = cellDeltaMv,
                temperatureWarnC = temperatureWarnC,
                temperatureHighC = temperatureHighC,
                socLowPercent = socLowPercent,
                socCutoffPercent = socCutoffPercent,
                cellHighEnabled = cellHighEnabled,
                cellLowEnabled = cellLowEnabled,
                cellDeltaEnabled = cellDeltaEnabled,
                temperatureWarnEnabled = temperatureWarnEnabled,
                temperatureHighEnabled = temperatureHighEnabled,
                socLowEnabled = socLowEnabled,
                socCutoffEnabled = socCutoffEnabled,
                disconnectNotify = disconnectNotify,
                chargeCompleteNotify = chargeCompleteNotify,
                dashboardStyle = dashboardStyle,
                secondaryGauge = secondaryGauge,
                autoVolume = autoVolume,
                topology = topology,
                yieldBmsToHeadUnit = yieldBmsToHeadUnit,
                batteryCapacity = batteryCapacity,
                pwmThresholdPercent = pwmThresholdPercent,
                pwmManual = pwmManual,
                draft = draft.persistableValues()
            )

        /** Reverting every field to its loaded value is clean again. */
        val isDirty: Boolean get() = savedValues?.let { editableValues != it } ?: false

        /** See [VehicleDraft.canRemoveSource]. False while creating (no draft). */
        val canRemoveSource: Boolean get() = draft.canRemoveSource

        /** Pack wiring affects aggregation only when at least two packs exist. */
        val showTopologyChoice: Boolean get() = draft.packs.size >= 2

        /**
         * [issues] indexed by the source card that must show each one — see
         * [ru.sodovaya.volty.presentation.vehicle.issuesBySource]. A card asks
         * for its own key; nothing on the screen has to know how an issue
         * relates to a row.
         */
        val issuesBySource: Map<String, List<ComposerIssue>>
            get() = issuesBySource(draft, issues)

        /**
         * Whether the source list may be edited at all.
         *
         * Creation owns a seeded draft too: a scanned controller or battery is
         * a source the eventual save must keep, not a special case that waits
         * for a vehicle id. The picker still uses `singlePackVehicle` for its
         * one-tap-connect path; this is only the composer path.
         */
        val canComposeSources: Boolean get() = true

        /**
         * Whether [onSave] will do anything. A blocking issue is a
         * self-contradictory config the connection layer cannot honour, and the
         * component refuses it outright — [saveBlocked] is how that refusal
         * reaches the rider.
         *
         * **The screen deliberately does NOT disable the Save button on this.**
         * A dead button explains nothing, and the explanation is the whole
         * point of `validate` — so Save stays tappable, the refusal prints a
         * banner, and every blocking issue is already marked on the source card
         * it concerns ([issuesBySource]). This property is the same fact for
         * anything that wants to ask *before* the tap; nothing does today.
         */
        val canSave: Boolean
            get() = name.isNotBlank() && draft.sourceCount > 0 && !missingSourceError &&
                !capacityError && !pwmThresholdError && !pwmManualError && issues.none { it.blocksSave(isEditing) }

        /**
         * Whether the "yield BMS to head unit while riding" toggle applies at
         * all — i.e. whether this vehicle has an alias group that genuinely
         * spans a direct BMS and a gateway-hosted one
         * ([VehicleDraft.handoffAliasGroups]).
         *
         * Shown where the contention is, and nowhere else. A switch offered on
         * a vehicle with one battery path would be a setting that can never do
         * anything — `planAliasHandoffs` emits nothing for it — and a rider who
         * turned it off would reasonably believe they had changed something.
         */
        val showYieldToggle: Boolean get() = canComposeSources && draft.handoffAliasGroups.isNotEmpty()

        /**
         * [yieldBmsToHeadUnit] resolved — unset is ON.
         *
         * Through the model's own [yieldsBms] rather than a second `!= false`
         * here: the runtime reads the same nullable through
         * [ru.sodovaya.volty.domain.model.yieldsBmsToHeadUnit], and two copies
         * of the rule are two places to drift. Drifted, the switch would render
         * ON while `planAliasHandoffs` planned nothing.
         */
        val yieldsBmsToHeadUnit: Boolean get() = yieldBmsToHeadUnit.yieldsBms

        /**
         * The offers from the last successful CAN scan, derived on read.
         *
         * Derived rather than stored because `alreadyAdded` changes on every add
         * — a stored list would keep offering a uBox the rider has just taken,
         * and a second tap on it is `DuplicateCanId`. [CanScanState.Found]
         * therefore carries only the raw ids the wire gave us.
         *
         * Empty whenever there is no result to show, including while a scan is
         * running: an empty LIST from a successful scan is still one row (the
         * hosted battery, which no probe can report), so the screen tells
         * "nothing on the bus" from "not scanned" by looking at [canScan], never
         * at this being empty.
         */
        val canCandidates: List<CanCandidate>
            get() {
                val found = canScan as? CanScanState.Found ?: return emptyList()
                // `found.address` — the link the scan ran against — for the same
                // reason `onAddCanCandidate` uses it: the offers must describe
                // the bus that answered, not whatever is live now.
                return canCandidates(draft, found.address, found.ids)
            }
    }
}

/** What the wizard's Skip hands to a new vehicle editor; see [DefaultVehicleEditComponent.seed]. */
data class VehicleEditSeed(
    val draft: VehicleDraft,
    val name: String,
    val vehicleType: VehicleType,
    val secondaryGauge: SecondaryGauge,
    val topology: PackTopology
)

/**
 * What the app has learned about this vehicle's pack, for the Energy block. Every field is null
 * (or 0 rides) until earned. Never part of [EditableValues]: it is evidence, not an edit.
 *
 * [learnedNameplateWh] is the learned USABLE Ah converted back to the nameplate figure the rider
 * types, with the stored record's own cell count and chemistry (see [DefaultVehicleEditComponent]).
 * [avgWhPerKm] is live and not persisted: set only while this vehicle is the connected one.
 */
data class EnergySummary(
    val learnedNameplateWh: Float?,
    val learnRides: Int,
    val resistanceMilliOhm: Int?,
    val avgWhPerKm: Float?,
    val learning: CapacityLearningStatus? = null,
)

/** What the line under the capacity field says. */
enum class LearnedCaption { LEARNED, LEARNING, HIDDEN }

/**
 * The Energy block's capacity field. Comma or dot; positive and finite only. `"NaN"` and
 * `"Infinity"` parse as floats, so finiteness is checked rather than assumed.
 */
internal fun parseCapacity(text: String, unit: CapacityUnit): BatteryCapacity? {
    val v = text.trim().replace(',', '.').toFloatOrNull() ?: return null
    return if (v.isFinite() && v > 0f) BatteryCapacity(v, unit) else null
}

/** A stored 1800.0 reads back as "1800", a stored 12.5 as "12.5". */
internal fun capacityText(capacity: BatteryCapacity?): String {
    val v = capacity?.value ?: return ""
    return if (v == v.toInt().toFloat()) v.toInt().toString() else v.toString()
}

/**
 * The learned pack as the Energy block shows it. Uses the RECORD's own series count and chemistry:
 * the record is what the tracker saved under, and the editor's draft may differ from it or not know
 * a runtime-derived Begode cell count at all (an earlier design called `VehicleEnergyStore.load`
 * with the draft's values; wrong, because `load` deletes a row whose key differs - merely opening
 * the editor would have wiped the learning).
 *
 * usable Ah / usable fraction = nameplate Ah; x series cells x nominal cell voltage = nameplate Wh.
 */
internal fun energySummaryOf(
    record: EnergyRecord?,
    alert: AlertConfig,
    avgWhPerKm: Float?
): EnergySummary {
    val learned = record?.memory?.learned
    val wh = if (record != null && learned != null && record.seriesCells > 0) {
        val (low, high) = VoltageSocEstimator.boundsFor(record.chemistry, alert)
        val fraction = OcvCurve.usableFraction(record.chemistry, low, high)
        nameplateWh(learned, record.seriesCells * record.chemistry.nominalCellV, fraction)
    } else null
    return EnergySummary(
        learnedNameplateWh = wh,
        learnRides = learned?.rides ?: 0,
        resistanceMilliOhm = resistanceMilliOhm(record?.memory?.resistanceOhm),
        avgWhPerKm = avgWhPerKm,
        learning = record?.memory?.capacityLearning?.takeIf { it.lastDecision != null || it.candidateMeasurements > 0 },
    )
}

internal fun liveCapacitySummaryOf(energy: EnergyState?): EnergySummary? {
    val status = energy?.capacityLearning ?: return null
    return EnergySummary(
        learnedNameplateWh = nameplateWh(energy.learned, energy.nominalPackV, energy.detail?.usableFraction),
        learnRides = energy.learned?.rides ?: 0,
        resistanceMilliOhm = resistanceMilliOhm(energy.resistanceOhm),
        avgWhPerKm = null,
        learning = status,
    )
}

private fun nameplateWh(learned: LearnedCapacity?, nominalV: Float?, fraction: Float?): Float? {
    if (learned == null || nominalV == null || fraction == null || fraction <= 0f) return null
    return (learned.usableAh / fraction * nominalV).takeIf { it.isFinite() && it > 0f }
}

private fun resistanceMilliOhm(ohm: Float?): Int? =
    ohm?.takeIf { it.isFinite() && it > 0f }?.let { (it * 1000f).roundToInt() }

@OptIn(ExperimentalTime::class)
class DefaultVehicleEditComponent(
    componentContext: ComponentContext,
    private val vehicleId: String?,
    private val vehicleRepository: VehicleRepository,
    private val bmsRepository: BmsRepository,
    private val onSaved: () -> Unit,
    private val onCancelled: () -> Unit,
    private val onDeleted: () -> Unit,
    /** Defaulted so every existing caller (and test) compiles unchanged. */
    private val onOpenAlertsRequested: () -> Unit = {},
    /** Defaulted for the same reason as [onOpenAlertsRequested]: navigation only. */
    private val onOpenUnitsRequested: () -> Unit = {},
    /** Defaulted for the same reason: navigation only («Всё о ТС»). */
    private val onOpenInfoRequested: () -> Unit = {},
    /** Defaulted for the same reason: navigation only (the PWM calibration wizard). */
    private val onOpenPwmWizardRequested: () -> Unit = {},
    /** Where the PWM store reads and writes run: off Main, as every store call here must. */
    private val pwmIoContext: CoroutineContext = Dispatchers.Default,
    /**
     * CAN discovery (G2 Task 5), or null when this build has none.
     *
     * Its own interface rather than another `BmsRepository` member — see
     * [CanDiscovery] — and nullable rather than defaulted to a stub that always
     * fails, because [VehicleEditComponent.State.canScanTarget] must be able to
     * say "this screen cannot scan" without pretending to try. Null is also what
     * the eleven existing `BmsRepository` fakes get for free.
     */
    private val canDiscovery: CanDiscovery? = null,
    /** Live opcode-91 answers, when the active connection speaks VESC setup. */
    private val controllerConfigSource: ControllerConfigSource? = null,
    /** What the live link has proven about the series cell count; null in builds/tests without one. */
    private val learnedCellCountSource: LearnedCellCountSource? = null,
    /** The Energy block's learned values. Read with `peek` only - never `load`, which deletes. */
    private val energyStore: VehicleEnergyStore? = null,
    /** Live consumption for the Energy block, used only while the edited vehicle is connected. */
    private val rangeSource: RangeSource? = null,
    /**
     * A draft the setup wizard's "Skip" hands over: a NEW vehicle starts from it instead of from
     * the one-pack bootstrap. Ignored when editing a saved vehicle.
     */
    private val seed: VehicleEditSeed? = null,
    // Optional prefilled BMS info when creating from Picker
    private val prefilledBmsType: BmsType? = null,
    private val prefilledBmsAddress: String? = null,
    private val prefilledName: String? = null,
    private val begodeCurrentStore: BegodeCurrentStore? = null,
) : VehicleEditComponent, ComponentContext by componentContext {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val _state = MutableStateFlow(VehicleEditComponent.State())
    override val state: StateFlow<VehicleEditComponent.State> = _state.asStateFlow()

    override val hasUnsavedDraft: Boolean get() = state.value.isDirty

    /**
     * The addresses currently up, refreshed by the collector in `init`.
     *
     * Kept off [VehicleEditComponent.State] because it is an input to
     * [canScanTarget], not something the screen renders — and because it changes
     * on every connection event, which would otherwise recompose the whole form
     * for a fact only one button reads.
     */
    private var liveAddresses: Set<String> = emptySet()

    private val sourceScanner = VehicleSourceScanner(
        scope = scope,
        scanAll = bmsRepository::scanAll,
        publish = { scan ->
            _state.update {
                it.copy(scanning = scan.scanning, scannedDevices = scan.devices)
            }
        }
    )

    private val exitCoordinator = DraftExitCoordinator(
        isDirty = { _state.value.isDirty },
        publishPrompt = { visible -> _state.update { it.copy(discardPrompt = visible) } }
    )

    /** Same interception as VehicleAlerts: child back outranks stack pop. */
    private val backCallback = BackCallback(onBack = ::onCancel)

    private val _section = MutableStateFlow<VehicleEditSection?>(null)
    override val section: StateFlow<VehicleEditSection?> = _section.asStateFlow()

    /**
     * Outranks [backCallback] (priority 1 vs 0) and is enabled only while a page is open, so the
     * first back leaves the page and the ordinary Cancel/discard contract stays untouched.
     */
    private val sectionBackCallback = BackCallback(isEnabled = false, priority = 1) { onCloseSection() }

    private var loadedAlert: AlertConfig = AlertConfig()
    private var storedRecord: EnergyRecord? = null
    private var liveWhPerKm: Float? = null
    private var liveCapacitySummary: EnergySummary? = null

    init {
        lifecycle.doOnDestroy { scope.coroutineContext[Job]?.cancel() }
        backHandler.register(backCallback)
        backHandler.register(sectionBackCallback)
        scope.launch { initialize() }
        // Back from the wizard (or any screen above): the evidence and the calibration may have moved. Skipped until
        // the form has loaded, because initialize() replaces the whole state and would erase an earlier refresh.
        lifecycle.doOnResume { if (_state.value.savedValues != null) scope.launch { refreshPwm() } }
        // A CAN scan needs a live link, and whether there is one changes under
        // the form: the rider can arrive here connected, drop, or reconnect. The
        // button follows, rather than being decided once at load.
        scope.launch {
            combine(bmsRepository.connectionState, bmsRepository.activeVehicle) { st, v ->
                liveLinkAddresses(v, st)
            }.collect { addresses ->
                liveAddresses = addresses
                _state.update { it.copy(canScanTarget = canScanTarget(it.draft, addresses)) }
            }
        }
        // What the vehicle is actually reporting, folded into the bounded window
        // the two hardware advisories read (G2 Task 4). A StateFlow collect and
        // a pure fold — nothing here schedules a delay, which is what keeps a
        // multi-sample rule from being the unbounded loop that wedges `runTest`
        // instead of failing it.
        scope.launch {
            // The controller's setup answer arrives on its motion link. A vehicle
            // can have a separate BMS link that is silent or offline, so waiting
            // only for activeVehicleData would leave opcode 91 stranded in the
            // protocol snapshot forever. Any motion emission is a safe retry
            // boundary and still folds the same vehicle-level telemetry.
            combine(
                bmsRepository.activeVehicle,
                bmsRepository.activeVehicleData,
                bmsRepository.activeMotion,
                bmsRepository.connectionState
            ) { v, d, _, st -> Triple(v, d, st) }
                .collect { (active, data, st) ->
                    observe(active, data)
                    // The connection state is an input so a disconnect clears the learned count.
                    refreshLearnedCellCount(active, st)
                    val energy = data.energy.takeIf {
                        vehicleId != null && active?.id == vehicleId && (st as? ConnectionState.Connected)?.vehicle?.id == vehicleId
                    }
                    val live = liveCapacitySummaryOf(energy)
                    if (live != liveCapacitySummary) {
                        liveCapacitySummary = live
                        publishEnergy()
                    }
                }
        }
        // Average consumption is live, not stored, and meaningful only for the connected vehicle:
        // another vehicle's rate would be another pack's number on this one's block.
        val ranges = rangeSource
        if (vehicleId != null && ranges != null) {
            scope.launch {
                combine(ranges.range, bmsRepository.activeVehicle) { range, active ->
                    if (active?.id == vehicleId) range?.whPerKm?.toFloat()?.takeIf { it.isFinite() } else null
                }.collect { wh ->
                    liveWhPerKm = wh
                    publishEnergy()
                }
            }
        }
    }

    private fun publishEnergy() {
        _state.update { s ->
            if (s.energy == null) s
            else s.copy(energy = currentEnergySummary())
        }
    }

    private fun currentEnergySummary(): EnergySummary = liveCapacitySummary?.copy(avgWhPerKm = liveWhPerKm)
        ?: energySummaryOf(storedRecord, loadedAlert, liveWhPerKm)

    /**
     * Only for the vehicle being edited, for the reason [observe] gives: another vehicle's wheel
     * must not label this vehicle's S row.
     */
    private fun learnedNow(active: Vehicle?, st: ru.sodovaya.volty.domain.model.ConnectionState): Int? =
        if (vehicleId != null && active?.id == vehicleId && st is ru.sodovaya.volty.domain.model.ConnectionState.Connected)
            learnedCellCountSource?.learnedCellCount() else null

    private fun refreshLearnedCellCount(active: Vehicle?, st: ru.sodovaya.volty.domain.model.ConnectionState) {
        val learned = learnedNow(active, st)
        _state.update { if (it.learnedCellCount == learned) it else it.copy(learnedCellCount = learned) }
    }

    /**
     * Fold one live emission into [VehicleEditComponent.State.telemetry].
     *
     * **Only when the connected vehicle IS the one being edited.** Sources are
     * matched to draft rows by stored index, and two different vehicles' indices
     * collide by construction — folding another vehicle's pack 0 into this
     * form's pack 0 would answer "is this the same battery?" with somebody
     * else's battery. Creating (no [vehicleId]) collects nothing at all: there
     * is no stored row for any draft to have been observed as.
     */
    private fun observe(active: Vehicle?, data: VehicleData) {
        if (vehicleId == null || active?.id != vehicleId) return
        _state.update { s ->
            if (!s.isEditing) return@update s
            val t = s.telemetry.observing(s.draft, data)
            val draft = applyLiveControllerSetups(s.draft)
            // Re-validating on every emission would rebuild the issue list at
            // the poll rate; nothing observable changed unless the window did.
            if (t == s.telemetry && draft == s.draft) s
            else s.copy(draft = draft, telemetry = t, issues = validate(draft, t))
        }
    }

    /**
     * Consume one-shot setup answers after the form has loaded. The protocol accessor is a
     * snapshot rather than a flow, so live vehicle-data emissions are the retry boundary; the
     * pure draft operation keeps rider-entered geometry authoritative and retains the answer for
     * mismatch/unconfigured diagnostics.
     */
    private fun applyLiveControllerSetups(draft: VehicleDraft): VehicleDraft {
        val source = controllerConfigSource ?: return draft
        return draft.controllers.foldIndexed(draft) { index, current, controller ->
            val controllerIndex = controller.origin?.index ?: index
            val config = source.latestControllerConfig(controllerIndex) ?: return@foldIndexed current
            current.applyControllerSetup(controller.key, config)
        }
    }

    private suspend fun initialize() {
        if (vehicleId != null) {
            val v = vehicleRepository.get(vehicleId)
            if (v != null) {
                val loaded = VehicleEditComponent.State(
                    isEditing = true,
                    name = v.name,
                    vehicleType = v.vehicleType,
                    chemistry = v.chemistry,
                    // A controller-only vehicle has no pack to describe, so the
                    // form's BMS fields fall back to their own defaults (the
                    // same ones the "create" branch below uses) instead of
                    // throwing on init. Harmless: an edit never reads them back
                    // — onSave() only ever builds a pack when CREATING. These
                    // two stay the PACK's; what the read-only header shows is
                    // sourceVehicle / sourceAddress below, which do describe a
                    // controller.
                    bmsType = v.bmsTypeOrNull ?: VehicleEditComponent.State().bmsType,
                    bmsAddress = v.bmsAddressOrNull ?: VehicleEditComponent.State().bmsAddress,
                    sourceVehicle = v,
                    // primaryAddress prefers the CONTROLLER, so it is only
                    // correct as the fallback: a vehicle with both sources must
                    // keep showing its pack's address, exactly as before.
                    sourceAddress = v.bmsAddressOrNull ?: v.primaryAddress,
                    averagingWindowMin = v.averagingWindowMin,
                    cellHighV = v.alertConfig.cellHighV,
                    cellLowV = v.alertConfig.cellLowV,
                    cellDeltaMv = v.alertConfig.cellDeltaMv,
                    temperatureWarnC = v.alertConfig.temperatureWarnC,
                    temperatureHighC = v.alertConfig.temperatureHighC,
                    socLowPercent = v.alertConfig.socLowPercent,
                    socCutoffPercent = v.alertConfig.socCutoffPercent,
                    cellHighEnabled = v.alertConfig.cellHighEnabled,
                    cellLowEnabled = v.alertConfig.cellLowEnabled,
                    cellDeltaEnabled = v.alertConfig.cellDeltaEnabled,
                    temperatureWarnEnabled = v.alertConfig.temperatureWarnEnabled,
                    temperatureHighEnabled = v.alertConfig.temperatureHighEnabled,
                    socLowEnabled = v.alertConfig.socLowEnabled,
                    socCutoffEnabled = v.alertConfig.socCutoffEnabled,
                    disconnectNotify = v.alertConfig.disconnectNotify,
                    chargeCompleteNotify = v.alertConfig.chargeCompleteNotify,
                    dashboardStyle = v.dashboardStyle,
                    secondaryGauge = v.secondaryGauge,
                    autoVolume = v.autoVolume,
                    topology = v.topology,
                    // Three-valued, and seeded rather than resolved: an unset
                    // column is not the same statement as an explicit `true`,
                    // and `onSave` writes this field back — so resolving it here
                    // would make merely opening and saving the form claim every
                    // rider had opted in. See [Vehicle.yieldBmsToHeadUnit].
                    yieldBmsToHeadUnit = v.yieldBmsToHeadUnit,
                    // The composer's own view of the same vehicle. Seeded even
                    // when the rider never opens the source list, because
                    // [State.issues] must describe the vehicle as STORED —
                    // a config that cannot connect should say so on open, not
                    // only after an edit.
                    draft = draftOf(v),
                    issues = validate(draftOf(v)),
                    // Seeded here as well as by the connection collector: a
                    // rider who arrives already connected (which is the whole of
                    // `G §3` flow 4 — the picker connects, then navigates
                    // straight here) would otherwise see no scan button until
                    // the next connection event, and there may never be one.
                    canScanTarget = canScanTarget(draftOf(v), liveAddresses),
                    learnedCellCount = learnedNow(bmsRepository.activeVehicle.value, bmsRepository.connectionState.value),
                    capacityText = capacityText(v.batteryCapacity),
                    capacityUnit = v.batteryCapacity?.unit ?: CapacityUnit.WH,
                    pwmThresholdText = v.pwmAlarmThresholdPercent.toString(),
                    pwmManualKmhText = pwmNumberText(v.pwmManual?.freeSpinKmh),
                    pwmManualVoltsText = pwmNumberText(v.pwmManual?.atVoltage)
                )
                loadedAlert = v.alertConfig
                storedRecord = energyStore?.peek(v.id)
                _state.value = loaded.copy(
                    savedValues = loaded.editableValues,
                    energy = if (energyStore != null) currentEnergySummary() else null
                )
                observeEnergyRecord(v.id)
                observeBegodeCurrent(v)
                if (v.supportsPwmEstimation) {
                    scope.launch {
                        try {
                            bmsRepository.pwmEvidence(v.id).collect { ev ->
                                _state.update { it.copy(pwmEvidence = PwmEvidence.monotone(it.pwmEvidence, ev)) }
                                if (ev == PwmEvidence.REPORTS && _section.value == VehicleEditSection.PWM) onCloseSection()
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            println("[VOLTY] pwm evidence stream failed: $e")
                        }
                    }
                    refreshPwm()
                }
                return
            }
        }
        if (seed != null) {
            val firstPack = seed.draft.packs.firstOrNull()
            val seeded = VehicleEditComponent.State(
                isEditing = false,
                name = seed.name,
                vehicleType = seed.vehicleType,
                secondaryGauge = seed.secondaryGauge,
                topology = seed.topology,
                bmsType = firstPack?.bmsType ?: BmsType.JK_BMS,
                bmsAddress = firstPack?.address.orEmpty(),
                sourceAddress = firstPack?.address ?: seed.draft.controllers.firstOrNull()?.address.orEmpty(),
                draft = seed.draft,
                issues = validate(seed.draft),
                // The rider composed these sources already: both halves are theirs, so the
                // one-pack "vehicle name renames pack 0" bootstrap rule stands down.
                packsEdited = true,
                controllersEdited = true,
                canScanTarget = canScanTarget(seed.draft, liveAddresses)
            )
            // The baseline is the EMPTY form, not the seed: a handed-over draft is unsaved work,
            // so leaving the editor must ask before throwing it away.
            _state.value = seeded.copy(savedValues = VehicleEditComponent.State().editableValues)
            return
        }
        val createName = prefilledName ?: ""
        val createBmsType = prefilledBmsType ?: BmsType.JK_BMS
        val createBmsAddress = prefilledBmsAddress ?: ""
        // A new vehicle starts with the same editable source representation as
        // an existing one. In particular, the blank address is visible to
        // validation until a scan or edit earns a real link for it.
        val createDraft = VehicleDraft().addPack(createBmsType, createBmsAddress, createName)
        val loaded = VehicleEditComponent.State(
            isEditing = false,
            name = createName,
            bmsType = createBmsType,
            bmsAddress = createBmsAddress,
            // No vehicle to describe yet — the header falls back to the
            // prefilled BMS fields, which is what it always showed here.
            sourceAddress = createBmsAddress,
            draft = createDraft,
            issues = validate(createDraft)
        )
        _state.value = loaded.copy(savedValues = loaded.editableValues)
    }

    override fun onOpenSection(section: VehicleEditSection) {
        if (section == VehicleEditSection.PWM && !_state.value.pwmSettingsAvailable) return
        if (section == VehicleEditSection.MOTOR && !_state.value.hasMotorSettings) return
        _section.value = section
        sectionBackCallback.isEnabled = true
    }

    override fun onCloseSection() {
        _section.value = null
        sectionBackCallback.isEnabled = false
    }

    override fun onBack() {
        if (_section.value != null) onCloseSection() else onCancel()
    }

    override fun onNameChanged(name: String) {
        _state.update { s ->
            // Preserve the old one-pack label rule while the initial source is
            // still only the form's bootstrap. Once the rider edits the pack
            // list, its per-source labels are theirs rather than aliases for
            // the vehicle name.
            val draft = if (!s.isEditing && !s.packsEdited && s.draft.packs.size == 1) {
                val baseline = s.savedValues
                val label = if (name == baseline?.name) {
                    baseline.draft.packs.singleOrNull()?.label ?: name
                } else {
                    name
                }
                s.draft.updatePack(s.draft.packs.single().key) { it.copy(label = label) }
            } else {
                s.draft
            }
            s.copy(
                name = name,
                nameError = name.isBlank(),
                draft = draft,
                issues = validate(draft, s.telemetry)
            )
        }
    }
    override fun onVehicleTypeChanged(type: VehicleType) {
        _state.update { if (it.saving) it else it.copy(vehicleType = type) }
    }
    override fun onChemistryChanged(c: Chemistry) { _state.update { it.copy(chemistry = c) } }
    override fun onAveragingWindowChanged(min: Int) { _state.update { it.copy(averagingWindowMin = min) } }
    override fun onCellHighVChanged(v: Float?) { _state.update { it.copy(cellHighV = v) } }
    override fun onCellLowVChanged(v: Float?) { _state.update { it.copy(cellLowV = v) } }
    override fun onCellDeltaMvChanged(v: Int?) { _state.update { it.copy(cellDeltaMv = v) } }
    override fun onTemperatureWarnChanged(v: Float?) { _state.update { it.copy(temperatureWarnC = v) } }
    override fun onTemperatureHighChanged(v: Float?) { _state.update { it.copy(temperatureHighC = v) } }
    override fun onSocLowChanged(v: Int?) { _state.update { it.copy(socLowPercent = v) } }
    override fun onSocCutoffChanged(v: Int?) { _state.update { it.copy(socCutoffPercent = v) } }
    override fun onCapacityChanged(text: String) { _state.update { it.copy(capacityText = text) } }
    override fun onCapacityUnitChanged(unit: CapacityUnit) { _state.update { it.copy(capacityUnit = unit) } }

    private fun observeBegodeCurrent(vehicle: Vehicle) {
        val store = begodeCurrentStore ?: return
        val addresses = (vehicle.controllers.filter { it.controllerType == ControllerType.BEGODE }.map { it.address } +
            vehicle.packs.filter { it.bmsType == BmsType.BEGODE }.map { it.bmsAddress }).filter { it.isNotBlank() }.distinct()
        if (addresses.isEmpty()) return
        scope.launch {
            try {
                store.settings.collect { all ->
                    _state.update { state ->
                        state.copy(begodeCurrent = addresses.associateWith { all[it] ?: BegodeCurrentSettings() })
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(begodeCurrentError = true) }
            }
        }
    }

    override fun onBegodeCurrentSign(address: String, sign: BegodeCurrentSign?) = updateBegodeCurrent(address) {
        setManualSign(address, sign)
    }

    override fun onBegodeCurrentOffset(address: String, text: String?) {
        val amps = if (text == null) null else parseBegodeCurrentOffset(text) ?: return
        updateBegodeCurrent(address) { setManualOffset(address, amps) }
    }

    private fun updateBegodeCurrent(address: String, change: suspend BegodeCurrentStore.() -> Unit) {
        val store = begodeCurrentStore ?: return
        if (address !in _state.value.begodeCurrent) return
        scope.launch {
            try {
                store.change()
                _state.update { it.copy(begodeCurrentError = false) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(begodeCurrentError = true) }
            }
        }
    }
    override fun onResetLearnedEnergy() {
        val id = vehicleId ?: return
        if (energyStore == null) return
        scope.launch {
            bmsRepository.resetLearnedEnergy(id)
            storedRecord = null
            liveCapacitySummary = null
            publishEnergy()
        }
    }

    private fun observeEnergyRecord(id: String) {
        val store = energyStore ?: return
        scope.launch {
            store.observe(id).catch { println("[VOLTY] energy memory stream failed: $it") }.collect { record ->
                storedRecord = record
                publishEnergy()
            }
        }
    }

    override fun onPwmThresholdChanged(text: String) { _state.update { if (it.pwmSettingsAvailable) it.copy(pwmThresholdText = text) else it } }
    override fun onPwmManualKmhChanged(text: String) { _state.update { if (it.pwmSettingsAvailable) it.copy(pwmManualKmhText = text) else it } }
    override fun onPwmManualVoltsChanged(text: String) { _state.update { if (it.pwmSettingsAvailable) it.copy(pwmManualVoltsText = text) else it } }

    override fun onOpenPwmWizard() {
        val s = _state.value
        if (!s.pwmSettingsAvailable || s.pwmEntry != PwmEntry.WIZARD || s.pwmWizardNeedsSave) return
        onOpenPwmWizardRequested()
    }

    override fun onResetPwmCalibration() {
        if (!_state.value.pwmSettingsAvailable) return
        val id = vehicleId ?: return
        scope.launch {
            try {
                withContext(pwmIoContext) { bmsRepository.resetPwmCalibration(id) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                println("[VOLTY] pwm reset failed: $e")
            }
            refreshPwm()
        }
    }

    /** Evidence and calibration, as the repository holds them now. A failed read leaves the screen as it was. */
    private suspend fun refreshPwm() {
        if (_state.value.sourceVehicle?.supportsPwmEstimation != true) return
        val id = vehicleId ?: return
        val memory = try {
            withContext(pwmIoContext) { bmsRepository.pwmMemory(id) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            println("[VOLTY] pwm memory read failed: $e")
            return
        }
        _state.update {
            it.copy(
                // Merged, not assigned: the read may have been answered before a latch the live stream already
                // delivered (REPORTS wins, NEVER_REPORTED beats UNKNOWN), and the evidence only ever moves up.
                pwmEvidence = ru.sodovaya.volty.domain.pwm.PwmEvidence.monotone(it.pwmEvidence, memory.evidence),
                pwmCalibration = pwmSummaryOf(memory.calibration),
                pwmHasStoredCalibration = memory.calibration != null
            )
        }
    }

    override fun onDisconnectNotifyChanged(enabled: Boolean) { _state.update { it.copy(disconnectNotify = enabled) } }
    override fun onChargeCompleteNotifyChanged(enabled: Boolean) { _state.update { it.copy(chargeCompleteNotify = enabled) } }
    override fun onDashboardStyleChanged(style: DashboardStyle?) { _state.update { it.copy(dashboardStyle = style) } }
    override fun onSecondaryGaugeChanged(gauge: SecondaryGauge) { _state.update { it.copy(secondaryGauge = gauge) } }

    override fun onAutoVolumeEnabledChanged(enabled: Boolean) {
        _state.update { it.copy(autoVolume = it.autoVolume.copy(enabled = enabled)) }
    }

    override fun onAutoVolumeVolumeRangeChanged(minPercent: Int, maxPercent: Int) {
        val min = minPercent.coerceIn(0, 100)
        val max = maxPercent.coerceIn(min, 100)
        _state.update { it.copy(autoVolume = it.autoVolume.copy(minVolumePercent = min, maxVolumePercent = max)) }
    }

    override fun onAutoVolumeSpeedRangeChanged(minKmh: Int, maxKmh: Int) {
        val min = minKmh.coerceAtLeast(0)
        val max = maxKmh.coerceAtLeast(min + 1)
        _state.update { it.copy(autoVolume = it.autoVolume.copy(minSpeedKmh = min, maxSpeedKmh = max)) }
    }

    override fun onAutoVolumeDeadbandChanged(kmh: Int) {
        _state.update { it.copy(autoVolume = it.autoVolume.copy(deadbandKmh = kmh.coerceIn(0, 10))) }
    }
    override fun onOpenAlerts() { onOpenAlertsRequested() }
    override fun onOpenUnits() { onOpenUnitsRequested() }
    override fun onOpenInfo() { onOpenInfoRequested() }

    // ----- The composer -----

    /**
     * Apply a pure draft operation and re-derive what follows from the source
     * set — which, since G2 Task 3 deleted the flat Motor card, is only the
     * issue list.
     *
     * The three `motorXxx` state fields and their re-pointing rule are gone
     * with it: they existed because one positional editor showed
     * `controllers[0]`'s geometry, so a reorder had to re-aim them and a
     * cleared box had to be defended from being refilled by that re-aiming.
     * A per-controller card reads its own row, so there is nothing to re-aim
     * and nothing to defend — see [MotorDraft].
     *
     * [packs] / [controllers] say which half the rider took control of; see
     * [VehicleEditComponent.State.packsEdited].
     */
    private fun mutateDraft(
        packs: Boolean = false,
        controllers: Boolean = false,
        block: (VehicleDraft) -> VehicleDraft
    ) {
        _state.update { s ->
            if (!s.canComposeSources) return@update s
            val d = block(s.draft)
            s.copy(
                draft = d,
                topology = if (s.draft.packs.size >= 2 && d.packs.size < 2) {
                    PackTopology.PARALLEL
                } else {
                    s.topology
                },
                issues = validate(d, s.telemetry),
                packsEdited = s.packsEdited || packs,
                controllersEdited = s.controllersEdited || controllers,
                missingSourceError = s.missingSourceError && d == s.draft,
                saveBlocked = false,
                // Also derived from the draft: editing a controller's address
                // (or removing it) changes whether anything VESC of this
                // vehicle's is on a live link.
                canScanTarget = canScanTarget(d, liveAddresses)
            )
        }
    }

    override fun onAddPack(bmsType: BmsType, address: String, label: String) =
        mutateDraft(packs = true) { it.addPack(bmsType, address, label) }

    override fun onAddController(controllerType: ControllerType, address: String, label: String) =
        mutateDraft(controllers = true) { it.addController(controllerType, address, label) }

    override fun onRemovePack(key: String) = mutateDraft(packs = true) { it.removePack(key) }
    override fun onRemoveController(key: String) = mutateDraft(controllers = true) { it.removeController(key) }

    override fun onMovePack(from: Int, to: Int) = mutateDraft(packs = true) { it.movePack(from, to) }
    override fun onMoveController(from: Int, to: Int) = mutateDraft(controllers = true) { it.moveController(from, to) }

    override fun onPackLabelChanged(key: String, label: String) =
        mutateDraft(packs = true) { d -> d.updatePack(key) { it.copy(label = label) } }
    override fun onPackTypeChanged(key: String, bmsType: BmsType) =
        changePackTypeAndRemember(key, bmsType)
    override fun onPackAddressChanged(key: String, address: String) =
        mutateDraft(packs = true) { d -> d.updatePack(key) { it.copy(address = address) } }
    override fun onPackCanIdChanged(key: String, canId: Int?) =
        mutateDraft(packs = true) { d -> d.updatePack(key) { it.copy(canId = canId) } }
    override fun onPackCellCountChanged(key: String, cellCount: Int?) =
        mutateDraft(packs = true) { d ->
            d.updatePack(key) { it.copy(cellCount = cellCount, cellCountEdited = true) }
        }

    override fun onControllerDerivedCellCountChanged(key: String, cellCount: Int?) =
        mutateDraft(controllers = true) { d ->
            d.updateController(key) { it.copy(derivedCellCount = cellCount?.takeIf { n -> n in 1..48 }) }
        }

    override fun onControllerLabelChanged(key: String, label: String) =
        mutateDraft(controllers = true) { d -> d.updateController(key) { it.copy(label = label) } }
    override fun onControllerTypeChanged(key: String, controllerType: ControllerType) =
        changeControllerTypeAndRemember(key, controllerType)
    override fun onControllerAddressChanged(key: String, address: String) =
        mutateDraft(controllers = true) { d -> d.updateController(key) { it.copy(address = address) } }
    override fun onControllerCanIdChanged(key: String, canId: Int?) =
        mutateDraft(controllers = true) { d -> d.updateController(key) { it.copy(canId = canId) } }
    override fun onControllerMotorChanged(key: String, motor: MotorConfig) =
        mutateDraft(controllers = true) { d ->
            d.updateController(key) {
                it.copy(motor = MotorDraft.of(motor), motorProvenance = MotorConfigProvenance.RIDER)
            }
        }

    override fun onControllerPolePairsChanged(key: String, v: Int?) = editMotor(key) { it.copy(polePairs = v) }
    override fun onControllerWheelDiameterChanged(key: String, v: Int?) =
        editMotor(key) { it.copy(wheelDiameterMm = v) }
    override fun onControllerGearRatioChanged(key: String, v: Float?) = editMotor(key) { it.copy(gearRatio = v) }

    private fun editMotor(key: String, edit: (MotorDraft) -> MotorDraft) =
        mutateDraft(controllers = true) { d ->
            d.updateController(key) {
                it.copy(motor = edit(it.motor), motorProvenance = MotorConfigProvenance.RIDER)
            }
        }

    private fun changePackTypeAndRemember(key: String, bmsType: BmsType) {
        val address = _state.value.draft.packs.firstOrNull { it.key == key }?.address.orEmpty()
        mutateDraft(packs = true) { d -> d.updatePack(key) { it.copy(bmsType = bmsType) } }
        if (address.isNotBlank()) {
            scope.launch {
                vehicleRepository.rememberDeviceType(
                    DeviceTypeMemory(address = address, bmsType = bmsType)
                )
            }
        }
    }

    private fun changeControllerTypeAndRemember(key: String, controllerType: ControllerType) {
        val address = _state.value.draft.controllers.firstOrNull { it.key == key }?.address.orEmpty()
        mutateDraft(controllers = true) { d ->
            d.updateController(key) { it.copy(controllerType = controllerType) }
        }
        if (address.isNotBlank()) {
            scope.launch {
                vehicleRepository.rememberDeviceType(
                    DeviceTypeMemory(address = address, controllerType = controllerType)
                )
            }
        }
    }

    override fun onControllerSetupReported(key: String, config: VescSetupConfig) {
        _state.update { s ->
            val draft = s.draft.applyControllerSetup(key, config)
            s.copy(draft = draft, issues = validate(draft, s.telemetry))
        }
    }

    override fun onControllerDerivedBatteryChanged(key: String, enabled: Boolean) =
        mutateDraft(controllers = true) { d ->
            d.updateController(key) {
                // Always an explicit ON/OFF, never back to AUTO: the rider has
                // answered the question, and a later source change must not
                // quietly un-answer it (DerivedBatteryChoice).
                it.copy(
                    derivedBattery =
                        if (enabled) DerivedBatteryChoice.ON else DerivedBatteryChoice.OFF
                )
            }
        }

    override fun onTopologyChanged(topology: PackTopology) {
        _state.update { state ->
            state.copy(
                topology = if (state.showTopologyChoice) topology else PackTopology.PARALLEL
            )
        }
    }

    // ----- Alias groups (G2 Task 4) -----

    override fun onGroupPacks(keyA: String, keyB: String) =
        mutateDraft(packs = true) { it.groupPacks(keyA, keyB) }

    override fun onUngroupPack(key: String) = mutateDraft(packs = true) { it.ungroupPack(key) }

    override fun onYieldBmsToHeadUnitChanged(enabled: Boolean) {
        // An explicit true, not a return to null: "unset" is the statement
        // "nobody has answered this", and the rider just did.
        _state.update { it.copy(yieldBmsToHeadUnit = enabled) }
    }

    // ----- Discovery (G2 Task 5) -----

    override fun onStartDeviceScan() {
        sourceScanner.start()
    }

    override fun onStopDeviceScan() {
        sourceScanner.stop()
    }

    /**
     * The one writer of a scanned address into the draft.
     *
     * The types come off the device's own detection ([addControllerType] /
     * [addBmsType]), which is what makes a Begode arrive as a Begode on both
     * halves of a wheel add rather than as a VESC beside a JK.
     *
     * Exhaustive over [ScannedAdd] with no `else`.
     */
    override fun onAddScannedDevice(device: DiscoveredDevice, add: ScannedAdd) {
        when (add) {
            ScannedAdd.CONTROLLER ->
                mutateDraft(controllers = true) { sourceScanner.addTo(it, device, add) }
            ScannedAdd.BATTERY ->
                mutateDraft(packs = true) { sourceScanner.addTo(it, device, add) }
            // Both halves, so BOTH edited flags: a wheel add writes a pack and a
            // controller, and `withEdits` must carry both lists.
            ScannedAdd.WHEEL ->
                mutateDraft(packs = true, controllers = true) { sourceScanner.addTo(it, device, add) }
        }
    }

    override fun onDiscoverCanDevices() {
        val s = _state.value
        // The two refusals, both stated on [VehicleEditComponent.onDiscoverCanDevices]:
        // no second scan inside the firmware's ~2.5 s window (it would be
        // silently discarded), and no scan without a live gateway to ask.
        if (s.canScan is CanScanState.Running) return
        val target = s.canScanTarget ?: return
        val discovery = canDiscovery ?: return
        // Set SYNCHRONOUSLY, before `launch`, and that is the whole of the
        // double-fire guard: `scope` is `Dispatchers.Main`, not `.immediate`, so
        // a `Running` written inside the coroutine lands on a later Looper
        // message and two taps within one message would both read `Idle` and
        // both dispatch. It is also what makes the spinner cover the whole
        // window — the firmware blocks ~2.55 s and shows nothing of its own.
        _state.update { it.copy(canScan = CanScanState.Running) }
        scope.launch {
            val result = discovery.discoverCanIds(target)
            _state.update {
                it.copy(
                    canScan = result.fold(
                        onSuccess = { ids -> CanScanState.Found(target, ids) },
                        // Typed, not `e.message`: the four refusals are four
                        // different things a rider can fix and each has to be
                        // said in their language. A failure from some other
                        // implementation has no reason to give, and NO_REPLY is
                        // the honest reading of "it did not come back".
                        onFailure = { e ->
                            CanScanState.Failed(
                                (e as? CanScanRefusedException)?.refusal ?: CanScanRefusal.NO_REPLY
                            )
                        }
                    )
                )
            }
        }
    }

    /**
     * Add one discovered device — **explicitly**, which is the whole difference
     * between a composer and a guess (`G §3`, twice).
     *
     * Every added source carries the candidate's own `canId`, and the only
     * candidate whose id is null is the gateway's hosted battery, which is the
     * one source that legitimately means "the head unit answers this itself"
     * (`C §6`). Anything else with a null id on a gateway link would be
     * [ComposerIssue.AmbiguousGatewaySource] — a config that saves clean,
     * connects, and reports double the current.
     *
     * `VESC_BMS` for a battery either way: a pack behind a VESC gateway — hosted
     * or on its CAN bus — answers `BMS_GET_VALUES`, and `VESC_BMS` beside a VESC
     * controller is the one sanctioned mixed-kind pairing `planLinks` allows.
     */
    override fun onAddCanCandidate(candidate: CanCandidate, asBattery: Boolean) {
        // The address the SCAN ran against, not the one a target recomputed from
        // the live connection currently points at: a link dropping between the
        // scan and the tap would otherwise make the add a silent no-op, and a
        // draft with a second VESC link would put the device on the wrong one.
        val target = (_state.value.canScan as? CanScanState.Found)?.address ?: return
        if (candidate.alreadyAdded) return
        val label = canCandidateLabel(candidate, asBattery)
        if (asBattery || candidate.kind == CanCandidateKind.HOSTED_BATTERY) {
            mutateDraft(packs = true) {
                it.addPack(BmsType.VESC_BMS, target, label, canId = candidate.canId)
            }
        } else {
            // addCanController, not addController: a device found on this bus
            // inherits the gateway's wheel geometry, because a bare
            // MotorConfig() has wheelDiameterMm = 0 and leaves the eRPM->speed
            // fallback permanently unavailable for it. See its doc for why the
            // inheritance is a snapshot rather than a live link.
            mutateDraft(controllers = true) {
                it.addCanController(ControllerType.VESC, target, label, canId = candidate.canId)
            }
        }
    }

    override fun onDismissCanScan() {
        _state.update { it.copy(canScan = CanScanState.Idle) }
    }

    override fun onSave() {
        val s = _state.value
        if (s.name.isBlank()) {
            _state.update { it.copy(nameError = true) }
            // The error renders only on the hub header and the name page; from any other page the
            // refused Save would look dead, so take the rider to where the message is.
            onOpenSection(VehicleEditSection.IDENTITY)
            return
        }
        // An unreadable capacity ("18OO") is flagged on the field but would resolve to NO capacity,
        // and saving that would silently erase the stored one. Refuse instead, and take the rider to
        // the field that shows the error (the same treatment as a blank name). Blank is a clear and
        // saves; only non-blank junk is refused.
        if (s.capacityError) {
            onOpenSection(VehicleEditSection.BATTERY)
            return
        }
        // Same treatment for the PWM fields: a threshold outside 1..100 or half a manual point would resolve to
        // nothing typed and silently overwrite the stored value, so refuse and show the field.
        if (s.pwmThresholdError || s.pwmManualError) {
            onOpenSection(VehicleEditSection.PWM)
            return
        }
        if (s.draft.sourceCount == 0) {
            showMissingSourceError(s.draft)
            return
        }
        // A blocking issue is a self-contradictory config: conflicting protocol
        // kinds at one address or two sources claiming one CAN id (both of
        // which `planLinks` throws on), or two sources on one gateway link both
        // claiming to be the gateway itself (which it cannot see).
        //
        // Reported like [State.nameError] rather than returning silently: a
        // screen that wires only the button would otherwise look dead.
        if (s.issues.any { it.blocksSave(s.isEditing) }) {
            _state.update { it.copy(saveBlocked = true) }
            return
        }
        scope.launch {
            _state.update { it.copy(saving = true) }
            // Re-read rather than reuse State.sourceVehicle: the alerts screen
            // (F Task 9) is PUSHED on top of this one, so it persists
            // motionAlerts while this component is still alive holding the
            // snapshot initialize() took. Editing the stored row is the point —
            // editing a stale copy of it would be the same defect wearing a
            // different hat.
            val existing = if (s.isEditing) vehicleRepository.get(vehicleId!!) else null
            val v = if (existing != null) existing.withEdits(s) else newVehicle(s, id = vehicleId ?: "v-${Random.nextLong()}")
            if (v == null) {
                showMissingSourceError(s.draft)
                return@launch
            }
            vehicleRepository.upsert(v)
            // G §9.2 item 7, and **the whole of it**. The learned dial ranges are not part of a
            // vehicle's description at all since `8.sqm` — they live in `GaugePeakRow`, reached only
            // through `updateGaugePeaks` — so `upsert` above cannot have touched them, and there is
            // no field on `v` to have forgotten. Clearing them is the one event that legitimately
            // lowers them, and this is it. One decision, asked once.
            //
            // A learned dial range describes HARDWARE, so the question is asked of the resulting
            // controller list and not of `controllersEdited`: a rider who retypes a label has edited
            // the controllers without changing an ohm, and losing a hard-learned range to a typo fix
            // would be its own defect. `GaugeScale.peaksStillApply` owns which fields count.
            if (existing != null && !GaugeScale.peaksStillApply(existing.controllers, v.controllers)) {
                vehicleRepository.updateGaugePeaks(v.id, currentA = 0f, powerW = 0f)
            }
            // If the user saved while a guest connection was live, swap the
            // active connection to the freshly-persisted Vehicle so the
            // dashboard immediately reflects the saved identity (pill name,
            // saved-vehicle list, etc.) without a manual reconnect step.
            val active = bmsRepository.activeVehicle.value
            // Only a live GUEST connection should auto-swap to the saved vehicle.
            // Demo is explicitly excluded (it isn't guest, and we never prefill
            // from it) so its synthetic "demo" identity can never trigger a real
            // connect off a saved profile.
            // primaryAddress on both sides: it is the identity connect() uses,
            // it is defined for a vehicle with zero packs, and — unlike
            // comparing two nullable pack addresses — it can never make two
            // source-less vehicles look equal by both being null.
            if (!s.isEditing && active?.isGuest == true && active.isDemo.not() &&
                active.primaryAddress == v.primaryAddress
            ) {
                bmsRepository.connect(v)
            }
            // Establish the persisted snapshot before publishing navigation.
            // If another field changed while this write was in flight, current
            // values still differ from this snapshot and the root guard asks.
            val completed = _state.value.copy(
                saving = false,
                missingSourceError = false,
                savedValues = s.editableValues
            )
            // A prompt and its private continuation are one state-machine
            // fact. Save A may finish after the rider has made edit B and
            // already asked to discard it: in that case the original request
            // stays visible and keeps ownership. If A made the current draft
            // clean, that old request is obsolete and must be retired before
            // onSaved asks the root to leave.
            _state.value = completed.copy(discardPrompt = false)
            exitCoordinator.afterSave()
            onSaved()
        }
    }

    private fun showMissingSourceError(attemptedDraft: VehicleDraft) {
        _state.update { it.copy(saving = false, missingSourceError = it.draft == attemptedDraft) }
        if (_state.value.missingSourceError) onOpenSection(VehicleEditSection.LAYOUT)
    }

    override fun onCancel() = requestExit(onCancelled)

    override fun requestExit(onDiscarded: () -> Unit) = exitCoordinator.requestExit(onDiscarded)

    override fun onDiscardConfirmed() {
        exitCoordinator.confirm()
    }

    override fun onDiscardDismissed() {
        exitCoordinator.dismiss()
    }

    override fun onDelete() {
        if (vehicleId == null) { onCancelled(); return }
        scope.launch {
            vehicleRepository.delete(vehicleId)
            onDeleted()
        }
    }
}

internal fun parseBegodeCurrentOffset(text: String): Float? = text.trim().replace(',', '.').toFloatOrNull()
    ?.takeIf { it.isFinite() && it in -MAX_BEGODE_CURRENT_OFFSET_A..MAX_BEGODE_CURRENT_OFFSET_A }

/**
 * Applies this form's edits **to the vehicle it loaded** — and touches nothing
 * else.
 *
 * The direction is the whole point, and it is the opposite of what this file
 * used to do. Saving once rebuilt the vehicle from scratch through
 * `singlePackVehicle(...)` and then hand-copied back the fields the form does
 * not expose; every field missing from that list was reset to its default on
 * *any* save, including one that never touched it. It ate `controllers` /
 * `topology`, then `yieldBmsToHeadUnit`, then `motionAlerts`, and a comment
 * warning about it did not stop the third (G-vehicle-composer.md §8).
 *
 * A `copy()` on the stored vehicle inverts the failure mode instead of
 * documenting it: **a field nobody names here is preserved**, so forgetting one
 * is a no-op rather than data loss, and a field can only be lost by someone
 * deliberately writing its name below. That also means this list is
 * self-limiting — the only correct entries are the ones
 * [VehicleEditComponent.State] actually edits, and adding a field to [Vehicle]
 * requires no change here at all.
 *
 * Everything not listed follows from that: `createdAt`, `lastConnectedAt`,
 * `isPinned`, `motionAlerts`. (`cellCount` is NOT one of these plain
 * preserved-by-default fields since Task 3 — it is a `Pack` field with its
 * own per-pack, once-touched rule, same shape as `aliasGroup` below.)
 *
 * The learned dial ranges are **not `Vehicle` fields**, so they cannot appear
 * here even by accident — that is what `8.sqm` bought. They are cleared when the
 * controller set changes (`G §9.2` item 7), because a learned range describes
 * hardware and cannot outlive it, and [onSave]'s explicit `updateGaugePeaks` is
 * the whole of that clear.
 *
 * `yieldBmsToHeadUnit` left that list in Task 4 and is now written from
 * [VehicleEditComponent.State.yieldBmsToHeadUnit] — which is **seeded** from
 * the loaded vehicle rather than resolved, so the three-valued column survives
 * a save that never touched the toggle. `aliasGroup` left it too, but only
 * per pack and only once the rider has touched that pack's grouping — see
 * [PackDraft.aliasEdited]. `cellCount` (Task 3) left it on exactly the same
 * terms, per pack and only once touched — see [PackDraft.cellCountEdited].
 *
 * ### The two source lists (G2 Task 2)
 *
 * `packs` and `controllers` are written **only from the half of the composer
 * the rider actually touched** ([VehicleEditComponent.State.packsEdited]).
 * `s.draft` is a snapshot taken when the form opened, and the stored row can
 * move underneath it — `KableBmsRepository.maybePersistPacks` appends a Begode
 * wheel's second branch mid-connection, and this form is open exactly then
 * (Part D navigates a Controller pick straight here). Writing a never-edited
 * draft back would drop it: the same data loss as the rebuild, arriving by a
 * stale copy instead of by a forgotten field.
 *
 * So an untouched half passes through byte-for-byte — the pack list keeps the
 * long-standing "the vehicle name renames pack 0" coupling (`singlePackVehicle`
 * labels pack 0 after the vehicle and `packLabelFor` shows it verbatim on a
 * single-pack card). Once the rider composes that half, it is theirs: the draft
 * carries a label per pack, so the rename coupling stands down rather than
 * overwriting what they typed.
 *
 * The `packsEdited` switch protects an untouched half *wholesale*; a field that
 * moved inside a source the rider also edited needs the second half of the same
 * rule, which is [reanchoredTo] — every draft's `origin` is re-pointed at THIS
 * freshly-read vehicle before it is projected, so a cell count the auto-fill
 * wrote while the form was open is not reverted by a save that renamed a pack.
 */
private fun Vehicle.withEdits(s: VehicleEditComponent.State): Vehicle? {
    // The draft is the ONLY writer of `controllers`, motor geometry included —
    // one writer, so there is no second copy of the "blank field falls back to
    // MotorConfig()'s default" rule to drift (it is stated once, in
    // `MotorDraft.resolve`).
    //
    // `|| packsEdited` is the derived-battery rule showing through, not a
    // sloppy condition: `providesDerivedBattery` is a function of the PACK set
    // (`G §6`), so editing the packs alone still changes every controller. The
    // asymmetry is deliberate — a controller-only edit leaves `packs` to the
    // stored row, which is what keeps a branch persisted underneath this form
    // from being dropped, and nothing writes `controllers` underneath us.
    val editsSources = s.controllersEdited || s.packsEdited
    val draft = if (editsSources) s.draft.reanchoredTo(this) else s.draft
    val nextControllers = if (editsSources) draft.toControllers() else controllers
    val nextPacks = if (s.packsEdited) {
        draft.toPacks()
    } else {
        // The first pack's name follows the vehicle. Later packs keep their own labels.
        if (s.name == name) packs else packs.mapIndexed { i, p -> if (i == 0) p.copy(label = s.name) else p }
    }
    if (nextPacks.isEmpty() && nextControllers.isEmpty()) return null

    return copy(
        name = s.name,
        vehicleType = s.vehicleType,
        iconKey = if (vehicleType == s.vehicleType) iconKey else s.vehicleType.iconKey,
        chemistry = s.chemistry,
        topology = s.topology,
        averagingWindowMin = s.averagingWindowMin,
        alertConfig = alertConfig.withEdits(s),
        packs = nextPacks,
        controllers = nextControllers,
        dashboardStyle = s.dashboardStyle,
        secondaryGauge = s.secondaryGauge,
        yieldBmsToHeadUnit = s.yieldBmsToHeadUnit,
        autoVolume = s.autoVolume,
        batteryCapacity = s.batteryCapacity,
        // Like the alert fields: a value the rider did not touch keeps whatever the row holds now.
        pwmAlarmThresholdPercent = if (s.pwmSettingsAvailable)
            s.alertValue(s.pwmThresholdPercent, pwmAlarmThresholdPercent) { it.pwmThresholdPercent } ?: pwmAlarmThresholdPercent
        else pwmAlarmThresholdPercent,
        pwmManual = if (s.pwmSettingsAvailable) s.alertValue(s.pwmManual, pwmManual) { it.pwmManual } else pwmManual
    )
}

/**
 * Apply the alert values this form owns without clobbering a newer value saved
 * by the dedicated alerts screen while this form was underneath it.
 *
 * [State.savedValues] is the snapshot taken when this form was opened. If the
 * form value still equals that snapshot, the form did not edit that field and
 * the value from the freshly re-read [AlertConfig] wins. If it differs, the
 * rider explicitly changed it on this form and it wins over the newer row.
 * This also makes a change-and-revert behave as an untouched field, which is
 * the same rule used by [State.isDirty].
 */
private fun <T> VehicleEditComponent.State.alertValue(
    formValue: T,
    latestValue: T,
    baseline: (VehicleEditComponent.EditableValues) -> T
): T = if (savedValues != null && formValue == baseline(savedValues)) latestValue else formValue

private fun AlertConfig.withEdits(s: VehicleEditComponent.State): AlertConfig = copy(
    cellHighV = s.alertValue(s.cellHighV, this.cellHighV) { it.cellHighV },
    cellLowV = s.alertValue(s.cellLowV, this.cellLowV) { it.cellLowV },
    cellDeltaMv = s.alertValue(s.cellDeltaMv, this.cellDeltaMv) { it.cellDeltaMv },
    temperatureWarnC = s.alertValue(s.temperatureWarnC, this.temperatureWarnC) { it.temperatureWarnC },
    temperatureHighC = s.alertValue(s.temperatureHighC, this.temperatureHighC) { it.temperatureHighC },
    socLowPercent = s.alertValue(s.socLowPercent, this.socLowPercent) { it.socLowPercent },
    socCutoffPercent = s.alertValue(s.socCutoffPercent, this.socCutoffPercent) { it.socCutoffPercent },
    cellHighEnabled = s.alertValue(s.cellHighEnabled, this.cellHighEnabled) { it.cellHighEnabled },
    cellLowEnabled = s.alertValue(s.cellLowEnabled, this.cellLowEnabled) { it.cellLowEnabled },
    cellDeltaEnabled = s.alertValue(s.cellDeltaEnabled, this.cellDeltaEnabled) { it.cellDeltaEnabled },
    temperatureWarnEnabled = s.alertValue(s.temperatureWarnEnabled, this.temperatureWarnEnabled) { it.temperatureWarnEnabled },
    temperatureHighEnabled = s.alertValue(s.temperatureHighEnabled, this.temperatureHighEnabled) { it.temperatureHighEnabled },
    socLowEnabled = s.alertValue(s.socLowEnabled, this.socLowEnabled) { it.socLowEnabled },
    socCutoffEnabled = s.alertValue(s.socCutoffEnabled, this.socCutoffEnabled) { it.socCutoffEnabled },
    disconnectNotify = s.alertValue(s.disconnectNotify, this.disconnectNotify) { it.disconnectNotify },
    chargeCompleteNotify = s.alertValue(s.chargeCompleteNotify, this.chargeCompleteNotify) { it.chargeCompleteNotify }
)

/** The CREATE path projects the source draft the rider actually assembled. */
@OptIn(ExperimentalTime::class)
private fun newVehicle(s: VehicleEditComponent.State, id: String): Vehicle = newVehicleFromDraft(
    id = id,
    name = s.name,
    vehicleType = s.vehicleType,
    draft = s.draft,
    chemistry = s.chemistry,
    averagingWindowMin = s.averagingWindowMin,
    alertConfig = AlertConfig().withEdits(s),
    createdAt = Clock.System.now(),
    topology = s.topology,
    dashboardStyle = s.dashboardStyle,
    secondaryGauge = s.secondaryGauge,
    yieldBmsToHeadUnit = s.yieldBmsToHeadUnit,
    autoVolume = s.autoVolume
).copy(batteryCapacity = s.batteryCapacity)

/**
 * A blank address remains advisory while editing old rows, so a rider can
 * inspect and repair one. Before a vehicle exists, saving that same row would
 * manufacture an undiallable vehicle, so creation refuses it.
 */
private fun ComposerIssue.blocksSave(isEditing: Boolean): Boolean =
    blocking || (!isEditing && this is ComposerIssue.BlankAddress)
