package ru.sodovaya.volty.domain.model

import ru.sodovaya.volty.domain.alert.AlarmDefaults
import ru.sodovaya.volty.domain.alert.AlertRule
import ru.sodovaya.volty.domain.alert.NotifyKind
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
data class Vehicle(
    val id: String,
    val name: String,
    val iconKey: String,
    /** Never empty unless [controllers] carries at least one source instead. */
    val packs: List<Pack>,
    val controllers: List<Controller> = emptyList(),
    val topology: PackTopology = PackTopology.PARALLEL,
    val chemistry: Chemistry,
    val averagingWindowMin: Int = 5,
    val alertConfig: AlertConfig = AlertConfig(),
    val createdAt: Instant,
    val lastConnectedAt: Instant? = null,
    val isPinned: Boolean = false,
    /** Which Ride renderer this vehicle uses. Null = follow the app-level default. */
    val dashboardStyle: DashboardStyle? = null,
    /** What the secondary gauge shows on this vehicle's dashboard. */
    val secondaryGauge: SecondaryGauge = SecondaryGauge.DUTY,
    /**
     * "Yield BMS to head unit while riding" (C §5).
     *
     * When this vehicle's battery is reachable over TWO paths sharing an
     * `aliasGroup` — a direct BMS link and a battery hosted behind a gateway
     * head unit — both cannot hold the BMS at once: the head unit takes its
     * single BLE central slot. With the handoff on, the app releases its own
     * direct link once the hosted path is actually delivering, and re-raises
     * it when the head-unit link drops.
     *
     * **Null means "follow the default", which is ON** — and, because the
     * handoff is only ever planned for an alias group that genuinely spans a
     * direct and a gateway-hosted BMS
     * ([ru.sodovaya.volty.data.ble.planAliasHandoffs]), null resolves to
     * "release the direct link" exactly where the contention exists and to
     * "do nothing" everywhere else. Persisted as a nullable column for the
     * same reason [dashboardStyle] is: an unset value is not the same
     * statement as an explicit `true`, and a NOT NULL DEFAULT 1 would claim
     * every pre-existing vehicle had opted in.
     */
    val yieldBmsToHeadUnit: Boolean? = null,
    /**
     * The rider's motion alert configuration (F §10.2), or **null when they have
     * never configured one** — in which case [ru.sodovaya.volty.domain.alert.AlarmDefaults]
     * apply. Use [motionAlertRules] rather than reading this directly.
     *
     * The nullability is the whole point and it is *not* a second way to say
     * "off". "Off" is an [AlertRule][ru.sodovaya.volty.domain.alert.AlertRule]
     * with no levels, and only that — so a rider who deletes every level of
     * every kind gets `listOf(AlertRule(DUTY, []), ...)`, an empty-*ish* but
     * non-null list, and silence survives a restart. Null is the strictly
     * different statement "nobody has ever answered this question", which only
     * the storage layer can make; nothing inside
     * [AlertRule][ru.sodovaya.volty.domain.alert.AlertRule] knows about it.
     */
    val motionAlerts: List<AlertRule>? = null,
    /** Speed-based media-volume curve, disabled by default. */
    val autoVolume: AutoVolumeSettings = AutoVolumeSettings(),
    /** The nameplate pack capacity the rider typed, or null when none was. */
    val batteryCapacity: BatteryCapacity? = null,
    /**
     * Which alert kinds may raise a **notification** on this vehicle, or **null when the rider has
     * never chosen** — then [NotifyKind.DEFAULTS] apply (use [notifies]). Null is not a second way
     * to say "none": an empty set is the explicit "notify nothing".
     *
     * Gates the notification only; the live sound alarm and its rules are independent of it.
     */
    val notifyKinds: Set<NotifyKind>? = null,
    /**
     * The duty percentage at which THIS wheel's own PWM alarm sounds (default 80, the T4's mode 2,
     * "80% PWM only"). Read by the per-wheel PWM calibration: an alarm onset satisfies
     * `threshold / 100 * packV = k * speed + R * current`. A per-vehicle setting because the alarm mode is
     * the rider's wheel setting, not a property of the model.
     */
    val pwmAlarmThresholdPercent: Int = DEFAULT_PWM_ALARM_THRESHOLD_PERCENT,
    /** The rider's typed free-spin point (see [PwmManual]), or null when none was typed. */
    val pwmManual: PwmManual? = null,
    val vehicleType: VehicleType = VehicleType.fromLegacyIcon(iconKey)
) {
    init {
        require(packs.isNotEmpty() || controllers.isNotEmpty()) { "Vehicle needs a source" }
        // One rule per kind. Storage keys AlertLevelRow by (vehicleId, kind,
        // position), so a duplicated kind would be silently half-overwritten on
        // save and come back as something the caller never asked for. Refusing
        // it here turns a silent round-trip corruption into a caller bug.
        require(motionAlerts == null || motionAlerts.distinctBy { it.kind }.size == motionAlerts.size) {
            "duplicate MotionAlertKind in motionAlerts: ${motionAlerts?.map { it.kind }}"
        }
    }
}

/** The wheel's alarm threshold when the rider never set one (the T4's alarm mode 2). */
const val DEFAULT_PWM_ALARM_THRESHOLD_PERCENT: Int = 80

/**
 * A free-spin point the rider typed instead of running the wizard: the wheel's top speed [freeSpinKmh]
 * with the pack at [atVoltage]. Seeds a calibration with `k = atVoltage / freeSpinKmh` (100 % at the
 * plateau). No per-model value exists anywhere in the app - this is always the rider's own number.
 */
data class PwmManual(val freeSpinKmh: Float, val atVoltage: Float)

/**
 * This vehicle's motion alert rules with "never configured" already resolved to
 * [AlarmDefaults] — the form every consumer wants. Still ungated: pass it
 * through [ru.sodovaya.volty.domain.alert.armedRules] before an alarm engine
 * sees it.
 */
val Vehicle.motionAlertRules: List<AlertRule> get() = motionAlerts ?: AlarmDefaults.all()

/** The notify switches with "never chosen" resolved to [NotifyKind.DEFAULTS]. */
val Vehicle.effectiveNotifyKinds: Set<NotifyKind> get() = notifyKinds ?: NotifyKind.DEFAULTS

/** May [kind] raise a notification on this vehicle? */
fun Vehicle.notifies(kind: NotifyKind): Boolean = kind in effectiveNotifyKinds

/** True when this vehicle has at least one motor controller wired in. */
val Vehicle.hasControllers: Boolean get() = controllers.isNotEmpty()

/**
 * Pack types whose own protocol is a whole wheel and decodes a CONTROLLER source off the battery's link (the decoder
 * plan `batteryDecoderPlan` gives BEGODE and LEAPERKIM the full wheel plan). `VehicleMotionSourceTest` pins this set
 * against that plan for every [BmsType], so the two cannot drift.
 */
val BmsType.decodesMotion: Boolean get() = this == BmsType.BEGODE || this == BmsType.LEAPERKIM

/**
 * Whether this vehicle produces a motion (speed) source: a configured controller, or a wheel configured as a battery
 * pack. Review I2 (2026-11-04): the dashboard's GPS-speed demand used [hasControllers], the recorder the source
 * registry, so a Begode added as a BATTERY (no controllers, yet decoded with a CONTROLLER source) was "battery-only" to
 * one and not the other, and held GPS for its whole Ride screen. This is the dashboard's rule now; it agrees with the
 * recorder's registry by test (`VehicleMotionSourceTest`).
 */
val Vehicle.hasMotionSource: Boolean get() = hasControllers || packs.any { it.bmsType.decodesMotion }

/**
 * The three-valued [Vehicle.yieldBmsToHeadUnit] resolved: unset (null) follows
 * the default, which is ON. Only an explicit opt-OUT switches the handoff off —
 * see the field's doc for why "on by default" is safe to state unconditionally.
 *
 * **Stated once, on the nullable, because it has two readers on opposite sides
 * of the app**: the runtime, through [Vehicle.yieldsBmsToHeadUnit] below, and
 * the composer's own form state
 * ([ru.sodovaya.volty.presentation.vehicle.VehicleEditComponent.State.yieldsBmsToHeadUnit]),
 * which holds the same nullable while the rider is editing. Two spellings of
 * `!= false` would be two places to drift, and drifting means the switch renders
 * ON while `planAliasHandoffs` plans nothing — a setting that lies about itself.
 * `the form and the runtime resolve the handoff default identically` spans them.
 */
val Boolean?.yieldsBms: Boolean get() = this != false

/** [Vehicle.yieldBmsToHeadUnit] resolved — see [yieldsBms]. */
val Vehicle.yieldsBmsToHeadUnit: Boolean get() = yieldBmsToHeadUnit.yieldsBms

/** The lowest-indexed controller, or null when the vehicle has none. */
val Vehicle.primaryController: Controller? get() = controllers.minByOrNull { it.index }

/**
 * The address volty identifies/connects this vehicle by. Prefers the
 * primary controller over the primary pack — safe because [init] guarantees
 * at least one of [packs] / [controllers] is non-empty.
 */
val Vehicle.primaryAddress: String get() =
    primaryController?.address ?: packs.first().bmsAddress

/**
 * Builds a conventional one-BMS vehicle. Keeps the pre-multi-pack parameter
 * names so call sites read the same as before.
 */
@OptIn(ExperimentalTime::class)
fun singlePackVehicle(
    id: String,
    name: String,
    iconKey: String,
    bmsType: BmsType,
    bmsAddress: String,
    chemistry: Chemistry,
    cellCount: Int? = null,
    averagingWindowMin: Int = 5,
    alertConfig: AlertConfig = AlertConfig(),
    createdAt: Instant,
    lastConnectedAt: Instant? = null,
    isPinned: Boolean = false
): Vehicle = Vehicle(
    id = id,
    name = name,
    iconKey = iconKey,
    packs = listOf(
        Pack(index = 0, label = name, bmsType = bmsType, bmsAddress = bmsAddress, cellCount = cellCount)
    ),
    topology = PackTopology.PARALLEL,
    chemistry = chemistry,
    averagingWindowMin = averagingWindowMin,
    alertConfig = alertConfig,
    createdAt = createdAt,
    lastConnectedAt = lastConnectedAt,
    isPinned = isPinned
)

val Vehicle.isMultiPack: Boolean get() = packs.size > 1

/**
 * Cell count is auto-filled from live telemetry — see KableBmsRepository.
 *
 * A Begode's branches are one physical pack split in two, so a count derived
 * from one branch is also the count of every branch on that same BLE device.
 * Packs on another address remain independent batteries with their own count.
 */
fun Vehicle.withCellCount(count: Int): Vehicle {
    val primaryPack = packs.firstOrNull() ?: return this
    return copy(
        packs = packs.map { pack ->
            if (pack.bmsAddress == primaryPack.bmsAddress) {
                pack.copy(cellCount = count)
            } else {
                pack
            }
        }
    )
}

/**
 * Marker for transient (guest) vehicles synthesized by [BmsRepository.connectGuest].
 * Their [Vehicle.id] uses the sentinel prefix `guest:` so they are never confused
 * with persisted vehicles and never touched in the saved-vehicle store.
 */
const val GUEST_VEHICLE_ID_PREFIX: String = "guest:"

/**
 * True when this vehicle is a transient guest, not persisted in the
 * [ru.sodovaya.volty.domain.repository.VehicleRepository].
 */
val Vehicle.isGuest: Boolean get() = id.startsWith(GUEST_VEHICLE_ID_PREFIX)

/**
 * Sentinel id for the simulated "Try demo" vehicle synthesized by
 * [ru.sodovaya.volty.domain.repository.BmsRepository.connectDemo]. Like a guest,
 * it is never written to the saved-vehicle store.
 */
const val DEMO_VEHICLE_ID: String = "demo"

/**
 * Sentinel id for the simulated "Try demo" WHEEL — a Begode electric unicycle
 * ([DemoProfile.WHEEL]). A second id rather than a prefix test: vehicle ids are
 * caller-supplied strings, and `startsWith("demo")` would silently swallow a
 * real vehicle somebody named `demo-2`, whereas an exact pair cannot.
 */
const val DEMO_WHEEL_VEHICLE_ID: String = "demo-wheel"

/**
 * True when this vehicle is one of the simulated demo vehicles (see
 * [DEMO_VEHICLE_ID], [DEMO_WHEEL_VEHICLE_ID]). Demo is non-persistent like a
 * guest, but distinct: it has no real BLE device behind it at all.
 *
 * Every guard in the app that refuses to persist, touch or prefill from a demo
 * reads THIS, so both demo vehicles must answer true — a wheel demo that
 * answered false would be written to the saved-vehicle store on connect.
 */
val Vehicle.isDemo: Boolean get() = id == DEMO_VEHICLE_ID || id == DEMO_WHEEL_VEHICLE_ID
