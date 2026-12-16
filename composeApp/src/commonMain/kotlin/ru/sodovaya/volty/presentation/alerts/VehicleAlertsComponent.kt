package ru.sodovaya.volty.presentation.alerts

import ru.sodovaya.volty.domain.alert.isConfigurable
import com.arkivanov.decompose.ComponentContext
import com.arkivanov.essenty.backhandler.BackCallback
import com.arkivanov.essenty.lifecycle.doOnDestroy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ru.sodovaya.volty.data.prefs.AppPrefs
import ru.sodovaya.volty.domain.alert.AlarmCommand
import ru.sodovaya.volty.domain.alert.AlarmMusicMode
import ru.sodovaya.volty.domain.alert.AlarmModalities
import ru.sodovaya.volty.domain.alert.AlertRule
import ru.sodovaya.volty.domain.alert.MotionAlertKind
import ru.sodovaya.volty.domain.alert.NotifyKind
import ru.sodovaya.volty.domain.alert.alarmPreviewCommand
import ru.sodovaya.volty.domain.audio.AlertSoundKind
import ru.sodovaya.volty.domain.audio.AlertSoundSettings
import ru.sodovaya.volty.domain.alert.availabilityFor
import ru.sodovaya.volty.domain.alert.estimatedKinds
import ru.sodovaya.volty.domain.model.AlertConfig
import ru.sodovaya.volty.domain.model.ControllerData
import ru.sodovaya.volty.domain.model.Vehicle
import ru.sodovaya.volty.domain.model.effectiveNotifyKinds
import ru.sodovaya.volty.domain.repository.BmsRepository
import ru.sodovaya.volty.domain.repository.VehicleRepository
import ru.sodovaya.volty.notification.AlarmPreview

/**
 * The per-vehicle alert settings screen (F §10, §10.2, §11.2) — the thing that
 * turns a shipped set of thresholds into *the rider's* thresholds.
 *
 * Without it the alarm ships with numbers nobody can change, which is the
 * product owner's explicit rejection (*"все алерты должны быть редактируемыми,
 * что вкл\выкл, что по лимитам"*) and, on a rider who runs his motor to 130 °C
 * by choice, is F §10's train-them-to-ignore-it failure shipped deliberately.
 *
 * Every decision lives in [MotionAlertEditing]'s pure functions or in this
 * component; [VehicleAlertsScreen] renders and nothing more, because Compose UI
 * is not unit-testable in this repo.
 */
interface VehicleAlertsComponent {
    val state: StateFlow<State>

    /** The per-kind switch. Maps onto the level list and nothing else — see [withEnabled]. */
    fun onKindEnabledChanged(kind: MotionAlertKind, enabled: Boolean)
    fun onThresholdChanged(kind: MotionAlertKind, index: Int, text: String)
    fun onLevelEnabledChanged(kind: MotionAlertKind, index: Int, enabled: Boolean)
    fun onAddLevel(kind: MotionAlertKind)
    fun onRemoveLevel(kind: MotionAlertKind, index: Int)

    /**
     * The per-kind "Уведомлять" switch (rider-approved decision 6). Commits with Save like the
     * thresholds; it gates the **notification** only, never the live sound alarm.
     */
    fun onNotifyKindChanged(kind: NotifyKind, enabled: Boolean)

    /** Battery alerts live on this same screen and each has its own gate. */
    fun onCellHighChanged(text: String)
    fun onCellHighEnabledChanged(enabled: Boolean)
    fun onCellLowChanged(text: String)
    fun onCellLowEnabledChanged(enabled: Boolean)
    fun onCellDeltaChanged(text: String)
    fun onCellDeltaEnabledChanged(enabled: Boolean)
    fun onTemperatureWarnChanged(text: String)
    fun onTemperatureWarnEnabledChanged(enabled: Boolean)
    fun onTemperatureHighChanged(text: String)
    fun onTemperatureHighEnabledChanged(enabled: Boolean)
    fun onSocLowChanged(text: String)
    fun onSocLowEnabledChanged(enabled: Boolean)
    fun onSocCutoffChanged(text: String)
    fun onSocCutoffEnabledChanged(enabled: Boolean)
    fun onDisconnectNotifyChanged(enabled: Boolean)
    fun onChargeCompleteNotifyChanged(enabled: Boolean)

    /** The three global modality switches (F §4). Applied immediately, not on save. */
    fun onAlarmEnabledChanged(enabled: Boolean)
    fun onToneEnabledChanged(enabled: Boolean)
    fun onVibrationEnabledChanged(enabled: Boolean)
    fun onAlarmMusicModeChanged(mode: AlarmMusicMode)
    fun onAlertSoundKindChanged(kind: AlertSoundKind)
    fun onAlertGainChanged(db: Float)

    /** "Проверить сигнал" — play one step so the tone design can be judged by ear (F §11). */
    fun onPreview(level: Int)

    fun onSave()

    /**
     * The nav slot **and the system back gesture**. **Not** an unconditional exit:
     * with unsaved threshold edits it raises [State.discardPrompt] instead of
     * dropping them silently.
     */
    fun onBack()

    /** The rider chose to leave anyway. Their threshold edits are gone. */
    fun onDiscardConfirmed()

    /** The rider chose to stay. Nothing changes. */
    fun onDiscardDismissed()

    data class State(
        /** False until the vehicle has been read. The screen shows a spinner and no rows. */
        val loaded: Boolean = false,
        val vehicleName: String = "",
        /** One entry per [MotionAlertKind], in enum order, always. */
        val kinds: List<AlertKindDraft> = emptyList(),
        // Keep all saved levels for round trips, but do not offer unsupported controls.
        val supportedKinds: Set<MotionAlertKind> = emptySet(),
        val notificationOptions: List<NotifyKind> = emptyList(),
        /**
         * The rows **as last persisted** — what [isDirty] compares against.
         *
         * Set when the vehicle is read and again after a successful save, so the
         * two commit models on this screen (see [isDirty]) can each say honestly
         * whether they have anything outstanding.
         */
        val savedLevels: Map<MotionAlertKind, List<AlertLevelDraft>> = emptyMap(),
        val battery: BatteryAlertDraft = BatteryAlertDraft(),
        val savedBattery: BatteryAlertDraft = BatteryAlertDraft(),
        /** The notify switches as the rider has them now; a never-chosen vehicle shows [NotifyKind.DEFAULTS]. */
        val notifyKinds: Set<NotifyKind> = NotifyKind.DEFAULTS,
        /** The switches as last persisted - [isDirty]'s baseline for them. */
        val savedNotifyKinds: Set<NotifyKind> = NotifyKind.DEFAULTS,
        val alarmEnabled: Boolean = true,
        val toneEnabled: Boolean = true,
        val vibrationEnabled: Boolean = true,
        val musicMode: AlarmMusicMode = AlarmMusicMode.DUCK_MEDIA,
        val alertSound: AlertSoundSettings = AlertSoundSettings(),
        val saving: Boolean = false,
        /** True while the "leave without saving?" dialog is up. */
        val discardPrompt: Boolean = false
    ) {
        val visibleKinds: List<AlertKindDraft> get() = kinds.filter { it.kind in supportedKinds }

        /**
         * Has the rider changed a threshold, battery setting or notify switch
         * since the last write?
         *
         * **This screen has two commit models and this covers exactly one of
         * them.** The three sound switches at the top are written to prefs the
         * instant they move (a rider reaching for "tone off" mid-alarm means
         * now), so they are never outstanding and never make this true. The
         * per-vehicle thresholds, battery settings and per-kind notify switches
         * are written on Save, and those are what can be lost by backing out —
         * which is what this exists to prevent.
         * The captions on both sections say which is which.
         *
         * Availability is deliberately not part of the comparison: a link coming
         * up mid-edit re-derives it ([refreshAvailability]) and would otherwise
         * mark an untouched screen dirty. Neither is [AlertKindDraft.stashed] —
         * it is an undo buffer that is never persisted.
         */
        val isDirty: Boolean
            get() = loaded && (editedLevels(kinds) != savedLevels || battery != savedBattery ||
                notifyKinds != savedNotifyKinds)

        /**
         * Blocked while any visible row is half-typed, and **blocked when nothing
         * has been edited**.
         *
         * The half-typed half is what keeps "an empty level list is the only off"
         * honest: a blank threshold parses to nothing, [toRule] would drop the
         * row, and a kind the rider had just switched **on** would be persisted
         * **off** without a word. Refusing the save asks for the number instead.
         *
         * The dirty half closes the other one: a vehicle whose `motionAlerts` is
         * null reads the shipped [ru.sodovaya.volty.domain.alert.AlarmDefaults],
         * so an idle tap on Save would *materialise* those defaults onto it —
         * null becomes non-null — and later changes to the shipped numbers would
         * stop reaching that vehicle for ever, silently. Opening a screen and
         * touching nothing must not pin anything.
         */
        val canSave: Boolean
            get() = loaded && !saving && isDirty && kinds.none { it.hasInvalidThreshold } && !battery.hasInvalidInput

        /** The steps "проверить сигнал" offers — the whole range the rider can configure. */
        val previewLevels: List<Int> get() = (1..AlertRule.MAX_LEVELS).toList()

        /** The three switches as the one value the alarm's gate takes. */
        val modalities: AlarmModalities
            get() = AlarmModalities(alarmEnabled, toneEnabled, vibrationEnabled, musicMode, alertSound)

        /**
         * Can pressing a preview button produce anything at all?
         *
         * With the master switch on but **both** tone and vibration off,
         * [alarmPreviewCommand] returns [AlarmCommand.Silent] and the platform
         * plans nothing — so a rider who pressed "Уровень 1" would feel and hear
         * nothing and conclude the alarm is broken. `AlarmSignal.kt` says the
         * button is to be greyed in that case rather than gated a second time
         * here; this is that greying, asked of the same function the live alarm
         * goes through, so the two can never disagree.
         *
         * Asked at level 1 because the modality gate is level-independent: it
         * runs before any tone is looked up, so every step answers alike.
         */
        val canPreview: Boolean
            get() = alarmPreviewCommand(1, modalities) is AlarmCommand.Play
    }
}

/**
 * Text is kept deliberately, instead of reparsing on every keystroke. That
 * lets the rider type `4.` or clear a field without the UI fighting the cursor.
 * A blank value means "use the chemistry default" (or no cutoff when no cutoff
 * is configured); the separate switch is still the authoritative on/off gate.
 */
data class BatteryAlertDraft(
    val cellHigh: String = "",
    val cellHighEnabled: Boolean = true,
    val cellLow: String = "",
    val cellLowEnabled: Boolean = true,
    val cellDelta: String = "200",
    val cellDeltaEnabled: Boolean = true,
    val temperatureWarn: String = "50",
    val temperatureWarnEnabled: Boolean = true,
    val temperatureHigh: String = "60",
    val temperatureHighEnabled: Boolean = true,
    val socLow: String = "15",
    val socLowEnabled: Boolean = true,
    val socCutoff: String = "",
    val socCutoffEnabled: Boolean = true,
    val disconnectEnabled: Boolean = true,
    val chargeCompleteEnabled: Boolean = true,
) {
    val hasInvalidInput: Boolean
        get() = listOf(cellHigh, cellLow, temperatureWarn, temperatureHigh).any { it.isNotBlank() && it.toFloatOrNull() == null } ||
            listOf(cellDelta, socLow, socCutoff).any { it.isNotBlank() && it.toIntOrNull() == null }

    fun toAlertConfig() = AlertConfig(
        cellHighV = cellHigh.toFloatOrNull(),
        cellLowV = cellLow.toFloatOrNull(),
        cellDeltaMv = cellDelta.toIntOrNull(),
        temperatureWarnC = temperatureWarn.toFloatOrNull(),
        temperatureHighC = temperatureHigh.toFloatOrNull(),
        socLowPercent = socLow.toIntOrNull(),
        socCutoffPercent = socCutoff.toIntOrNull(),
        cellHighEnabled = cellHighEnabled,
        cellLowEnabled = cellLowEnabled,
        cellDeltaEnabled = cellDeltaEnabled,
        temperatureWarnEnabled = temperatureWarnEnabled,
        temperatureHighEnabled = temperatureHighEnabled,
        socLowEnabled = socLowEnabled,
        socCutoffEnabled = socCutoffEnabled,
        disconnectNotify = disconnectEnabled,
        chargeCompleteNotify = chargeCompleteEnabled,
    )

    companion object {
        fun from(config: AlertConfig): BatteryAlertDraft = BatteryAlertDraft(
            cellHigh = config.cellHighV?.compactNumber().orEmpty(),
            cellHighEnabled = config.cellHighEnabled,
            cellLow = config.cellLowV?.compactNumber().orEmpty(),
            cellLowEnabled = config.cellLowEnabled,
            cellDelta = config.cellDeltaMv?.toString().orEmpty(),
            cellDeltaEnabled = config.cellDeltaEnabled,
            temperatureWarn = config.temperatureWarnC?.compactNumber().orEmpty(),
            temperatureWarnEnabled = config.temperatureWarnEnabled,
            temperatureHigh = config.temperatureHighC?.compactNumber().orEmpty(),
            temperatureHighEnabled = config.temperatureHighEnabled,
            socLow = config.socLowPercent?.toString().orEmpty(),
            socLowEnabled = config.socLowEnabled,
            socCutoff = config.socCutoffPercent?.toString().orEmpty(),
            socCutoffEnabled = config.socCutoffEnabled,
            disconnectEnabled = config.disconnectNotify,
            chargeCompleteEnabled = config.chargeCompleteNotify,
        )
    }
}

private fun Float.compactNumber(): String = toString().removeSuffix(".0")

class DefaultVehicleAlertsComponent(
    componentContext: ComponentContext,
    private val vehicleId: String,
    private val vehicleRepository: VehicleRepository,
    private val bmsRepository: BmsRepository,
    private val appPrefs: AppPrefs,
    private val alarmPreview: AlarmPreview,
    private val onSaved: () -> Unit,
    private val onBackRequested: () -> Unit
) : VehicleAlertsComponent, ComponentContext by componentContext {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val _state = MutableStateFlow(
        VehicleAlertsComponent.State(
            alarmEnabled = appPrefs.alarmEnabled.value,
            toneEnabled = appPrefs.alarmToneEnabled.value,
            vibrationEnabled = appPrefs.alarmVibrationEnabled.value,
            musicMode = appPrefs.alarmMusicMode.value,
            alertSound = appPrefs.alertSoundSettings.value
        )
    )
    override val state: StateFlow<VehicleAlertsComponent.State> = _state.asStateFlow()

    /**
     * The last sample that was actually an observation.
     *
     * Kept rather than read live because `activeMotion` emits a default
     * `ControllerData()` whenever nothing is connected, and that placeholder
     * carries `hasMotorTemp = false` / `speedSource = NONE`. `availabilityFor`
     * discards a disconnected sample by itself, so the worst a stale one costs is
     * an out-of-date row; holding the last good one keeps the screen from
     * reverting every sensor row to "no data yet" the moment the link drops
     * mid-edit — exactly what `availabilityFor`'s doc asks callers to do.
     */
    private var lastObservedMotion: ControllerData? = null

    /** The vehicle as loaded, kept only to name it in the app bar. Saving re-reads. */
    private var loadedVehicle: Vehicle? = null

    /**
     * **The way most Android riders actually leave a screen.**
     *
     * `RootComponent` builds its stack with `handleBackButton = true`, so a
     * hardware or gesture back pops the stack without ever consulting the child.
     * Without this callback the discard prompt guarded only the app bar's
     * `Cancel` button, and an edge swipe dropped the rider's half-typed
     * thresholds exactly as before it was written — the stated goal half met, in
     * the half nobody uses.
     *
     * Registered **enabled unconditionally** and routed through the very same
     * [onBack] the button calls, so the two cannot drift: `onBack` is where the
     * "is there anything to lose?" decision lives, and its no-edits path calls
     * `onBackRequested()`, which is the identical `nav.pop()` the stack would
     * have performed. A callback that were instead enabled only while dirty
     * would be a second copy of that decision.
     *
     * A child component's callback outranks the navigation's own: Decompose
     * registers this one later than the stack's (the child is created, and its
     * back handler started, after `childStack` registered its callback), and
     * Essenty's dispatcher picks the last-registered enabled callback at equal
     * priority.
     */
    private val backCallback = BackCallback(onBack = ::onBack)

    init {
        lifecycle.doOnDestroy { scope.coroutineContext[Job]?.cancel() }
        backHandler.register(backCallback)

        scope.launch {
            val vehicle = vehicleRepository.get(vehicleId) ?: return@launch
            loadedVehicle = vehicle
            val supported = availabilityFor(vehicle, null).filterValues { it.isConfigurable }.keys
            val notifications = NotifyKind.entries.filter { kind ->
                when (kind) {
                    NotifyKind.DUTY -> MotionAlertKind.DUTY in supported
                    NotifyKind.SPEED -> MotionAlertKind.SPEED in supported
                    NotifyKind.MOTOR_TEMP -> MotionAlertKind.MOTOR_TEMP in supported
                    NotifyKind.ESC_TEMP -> MotionAlertKind.ESC_TEMP in supported
                    NotifyKind.CONTROLLER_FAULT -> vehicle.controllers.isNotEmpty()
                    NotifyKind.BMS_FAULT -> true
                }
            }
            val drafts = alertDraftsFor(vehicle, availabilityFor(vehicle, lastObservedMotion), estimatedKinds(lastObservedMotion))
            val battery = BatteryAlertDraft.from(vehicle.alertConfig)
            _state.update {
                it.copy(
                    loaded = true,
                    vehicleName = vehicle.name,
                    kinds = drafts,
                    supportedKinds = supported,
                    notificationOptions = notifications,
                    // The baseline both dirty checks read. Taken from the drafts
                    // rather than from the vehicle so that a never-configured
                    // vehicle — which opens on the shipped defaults — starts out
                    // *clean*: those defaults are what it already behaves as, so
                    // showing them is not an edit and must not arm Save.
                    savedLevels = editedLevels(drafts),
                    battery = battery,
                    savedBattery = battery,
                    notifyKinds = vehicle.effectiveNotifyKinds,
                    savedNotifyKinds = vehicle.effectiveNotifyKinds,
                )
            }
        }

        scope.launch {
            bmsRepository.activeMotion.collect { sample ->
                if (!sample.isConnected) return@collect
                val active = bmsRepository.activeVehicle.value
                if (active != null && active.id != vehicleId) return@collect
                lastObservedMotion = sample
                refreshAvailability()
            }
        }

        scope.launch { appPrefs.alarmEnabled.collect { v -> _state.update { it.copy(alarmEnabled = v) } } }
        scope.launch { appPrefs.alarmToneEnabled.collect { v -> _state.update { it.copy(toneEnabled = v) } } }
        scope.launch { appPrefs.alarmVibrationEnabled.collect { v -> _state.update { it.copy(vibrationEnabled = v) } } }
        scope.launch { appPrefs.alarmMusicMode.collect { v -> _state.update { it.copy(musicMode = v) } } }
        scope.launch { appPrefs.alertSoundSettings.collect { v -> _state.update { it.copy(alertSound = v) } } }
    }

    /**
     * Re-evaluate availability against the newest observation **without touching
     * the rider's rows**. Connecting mid-edit must answer "is the sensor there?",
     * not throw away half-typed thresholds.
     */
    private fun refreshAvailability() {
        val vehicle = loadedVehicle ?: return
        val availability = availabilityFor(vehicle, lastObservedMotion)
        val estimated = estimatedKinds(lastObservedMotion)
        _state.update { s ->
            s.copy(
                kinds = s.kinds.map { draft ->
                    draft.copy(
                        availability = availability[draft.kind] ?: draft.availability,
                        estimated = draft.kind in estimated
                    )
                }
            )
        }
    }

    private fun editKind(kind: MotionAlertKind, edit: (AlertKindDraft) -> AlertKindDraft) {
        _state.update { s ->
            if (kind !in s.supportedKinds) return@update s
            s.copy(kinds = s.kinds.map { if (it.kind == kind) edit(it) else it })
        }
    }

    override fun onKindEnabledChanged(kind: MotionAlertKind, enabled: Boolean) =
        editKind(kind) { it.withEnabled(enabled) }

    override fun onThresholdChanged(kind: MotionAlertKind, index: Int, text: String) =
        editKind(kind) { it.withThreshold(index, text) }

    override fun onLevelEnabledChanged(kind: MotionAlertKind, index: Int, enabled: Boolean) =
        editKind(kind) { it.withLevelEnabled(index, enabled) }

    override fun onAddLevel(kind: MotionAlertKind) = editKind(kind) { it.withLevelAdded() }

    override fun onRemoveLevel(kind: MotionAlertKind, index: Int) =
        editKind(kind) { it.withLevelRemoved(index) }

    override fun onNotifyKindChanged(kind: NotifyKind, enabled: Boolean) {
        _state.update { s ->
            if (kind !in s.notificationOptions) return@update s
            s.copy(notifyKinds = if (enabled) s.notifyKinds + kind else s.notifyKinds - kind)
        }
    }

    private fun editBattery(edit: (BatteryAlertDraft) -> BatteryAlertDraft) {
        _state.update { it.copy(battery = edit(it.battery)) }
    }

    override fun onCellHighChanged(text: String) = editBattery { it.copy(cellHigh = text) }
    override fun onCellHighEnabledChanged(enabled: Boolean) = editBattery { it.copy(cellHighEnabled = enabled) }
    override fun onCellLowChanged(text: String) = editBattery { it.copy(cellLow = text) }
    override fun onCellLowEnabledChanged(enabled: Boolean) = editBattery { it.copy(cellLowEnabled = enabled) }
    override fun onCellDeltaChanged(text: String) = editBattery { it.copy(cellDelta = text) }
    override fun onCellDeltaEnabledChanged(enabled: Boolean) = editBattery { it.copy(cellDeltaEnabled = enabled) }
    override fun onTemperatureWarnChanged(text: String) = editBattery { it.copy(temperatureWarn = text) }
    override fun onTemperatureWarnEnabledChanged(enabled: Boolean) = editBattery { it.copy(temperatureWarnEnabled = enabled) }
    override fun onTemperatureHighChanged(text: String) = editBattery { it.copy(temperatureHigh = text) }
    override fun onTemperatureHighEnabledChanged(enabled: Boolean) = editBattery { it.copy(temperatureHighEnabled = enabled) }
    override fun onSocLowChanged(text: String) = editBattery { it.copy(socLow = text) }
    override fun onSocLowEnabledChanged(enabled: Boolean) = editBattery { it.copy(socLowEnabled = enabled) }
    override fun onSocCutoffChanged(text: String) = editBattery { it.copy(socCutoff = text) }
    override fun onSocCutoffEnabledChanged(enabled: Boolean) = editBattery { it.copy(socCutoffEnabled = enabled) }
    override fun onDisconnectNotifyChanged(enabled: Boolean) = editBattery { it.copy(disconnectEnabled = enabled) }
    override fun onChargeCompleteNotifyChanged(enabled: Boolean) = editBattery { it.copy(chargeCompleteEnabled = enabled) }

    override fun onAlarmEnabledChanged(enabled: Boolean) {
        scope.launch { appPrefs.setAlarmEnabled(enabled) }
    }

    override fun onToneEnabledChanged(enabled: Boolean) {
        scope.launch { appPrefs.setAlarmToneEnabled(enabled) }
    }

    override fun onVibrationEnabledChanged(enabled: Boolean) {
        scope.launch { appPrefs.setAlarmVibrationEnabled(enabled) }
    }

    override fun onAlarmMusicModeChanged(mode: AlarmMusicMode) {
        scope.launch { appPrefs.setAlarmMusicMode(mode) }
    }

    override fun onAlertSoundKindChanged(kind: AlertSoundKind) {
        scope.launch { appPrefs.setAlertSoundKind(kind) }
    }

    override fun onAlertGainChanged(db: Float) {
        scope.launch { appPrefs.setAlertGainDb(db) }
    }

    override fun onPreview(level: Int) = alarmPreview.preview(level)

    /**
     * Persist the rider's rules onto the vehicle **as it is right now**.
     *
     * Re-read rather than `loadedVehicle.copy(...)`: this screen is pushed on top
     * of the vehicle edit form, which can have saved a rename in between, and
     * writing a snapshot taken at open time would silently roll that back. The
     * one field this screen owns is the only one it sets.
     */
    override fun onSave() {
        val s = _state.value
        if (!s.canSave) return
        scope.launch {
            _state.update { it.copy(saving = true) }
            val current = vehicleRepository.get(vehicleId)
            if (current == null) {
                _state.update { it.copy(saving = false) }
                onBackRequested()
                return@launch
            }
            vehicleRepository.upsert(
                current.copy(
                    motionAlerts = commitRules(s.kinds),
                    alertConfig = s.battery.toAlertConfig(),
                    // Untouched switches keep whatever is stored - in particular a null
                    // ("never chosen, follow the defaults") is not pinned to today's defaults
                    // by an unrelated threshold edit. Any touched switch stores the set, and an
                    // empty set is the explicit "notify nothing", never null.
                    notifyKinds = if (s.notifyKinds == s.savedNotifyKinds) current.notifyKinds else s.notifyKinds,
                )
            )
            // The rows are now what is stored, so the screen is clean again: if
            // navigation is deferred or refused, backing out afterwards must not
            // ask about edits that have already been written.
            _state.update {
                it.copy(
                    saving = false,
                    savedLevels = editedLevels(s.kinds),
                    savedBattery = s.battery,
                    savedNotifyKinds = s.notifyKinds,
                )
            }
            onSaved()
        }
    }

    /**
     * Backing out with unsaved threshold edits **asks** instead of discarding.
     *
     * The nav slot is a `Cancel` button and the thresholds only exist in memory
     * until Save, so without this a rider who edits a number and taps Cancel — or
     * whose muscle memory takes them back — loses it without a word. The two
     * commit models make that trap worse, not better: the switches above the
     * thresholds *did* save instantly, so the screen appears to save as you go.
     *
     * Reached from the app bar's `Cancel` **and** from [backCallback], so the
     * gesture and the button are the same behaviour rather than two of them.
     *
     * The prompt is raised in the component rather than remembered in the
     * `@Composable`, because whether there is anything to lose is a decision and
     * decisions are what this class is for.
     */
    override fun onBack() {
        if (_state.value.isDirty) {
            _state.update { it.copy(discardPrompt = true) }
            return
        }
        onBackRequested()
    }

    override fun onDiscardConfirmed() {
        _state.update { it.copy(discardPrompt = false) }
        onBackRequested()
    }

    override fun onDiscardDismissed() {
        _state.update { it.copy(discardPrompt = false) }
    }
}
