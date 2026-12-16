package ru.sodovaya.volty.data.db

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import ru.sodovaya.volty.domain.alert.AlertLevel
import ru.sodovaya.volty.domain.alert.AlertRule
import ru.sodovaya.volty.domain.alert.MotionAlertKind
import ru.sodovaya.volty.domain.alert.NotifyKind
import ru.sodovaya.volty.domain.alert.sortedLevels
import ru.sodovaya.volty.domain.model.AlertConfig
import ru.sodovaya.volty.domain.model.AutoVolumeSettings
import ru.sodovaya.volty.domain.model.BatteryCapacity
import ru.sodovaya.volty.domain.model.BmsType
import ru.sodovaya.volty.domain.model.CapacityUnit
import ru.sodovaya.volty.domain.model.Chemistry
import ru.sodovaya.volty.domain.model.Controller
import ru.sodovaya.volty.domain.model.ControllerType
import ru.sodovaya.volty.domain.model.DashboardStyle
import ru.sodovaya.volty.domain.model.MotorConfig
import ru.sodovaya.volty.domain.model.Pack
import ru.sodovaya.volty.domain.model.PackTopology
import ru.sodovaya.volty.domain.model.DEFAULT_PWM_ALARM_THRESHOLD_PERCENT
import ru.sodovaya.volty.domain.model.PwmManual
import ru.sodovaya.volty.domain.model.SecondaryGauge
import ru.sodovaya.volty.domain.model.Vehicle
import ru.sodovaya.volty.domain.model.VehicleType
import ru.sodovaya.volty.domain.repository.GaugePeaks
import ru.sodovaya.volty.domain.repository.DeviceTypeMemory
import ru.sodovaya.volty.domain.repository.VehicleRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class SqlDelightVehicleRepository(provider: VoltyDatabaseProvider) : VehicleRepository {

    private val queries = provider.database.vehicleRowQueries
    private val packQueries = provider.database.packRowQueries
    private val controllerQueries = provider.database.controllerRowQueries
    private val alertLevelQueries = provider.database.alertLevelRowQueries
    private val gaugePeakQueries = provider.database.gaugePeakRowQueries
    private val energyQueries = provider.database.vehicleEnergyRowQueries
    private val pwmQueries = provider.database.vehiclePwmRowQueries
    private val deviceTypeMemoryQueries = provider.database.deviceTypeMemoryRowQueries

    private val vehicleRows: Flow<List<VehicleRow>> = queries.selectAll()
        .asFlow()
        .mapToList(Dispatchers.Default)

    private val packRows: Flow<List<PackRow>> = packQueries.selectAll()
        .asFlow()
        .mapToList(Dispatchers.Default)

    private val controllerRows: Flow<List<ControllerRow>> = controllerQueries.selectAll()
        .asFlow()
        .mapToList(Dispatchers.Default)

    private val alertLevelRows: Flow<List<AlertLevelRow>> = alertLevelQueries.selectAll()
        .asFlow()
        .mapToList(Dispatchers.Default)

    /**
     * Only the vehicles that have learned something are in this map — nothing is
     * padded with zeroes, because absence and zero are the same statement (see
     * [GaugePeaks]). Its own flow, off `GaugePeakRow` alone, so a peak write
     * notifies it without re-emitting the whole vehicle list, and so an `upsert`
     * of a vehicle cannot carry a stale value into it.
     */
    override val gaugePeaks: Flow<Map<String, GaugePeaks>> = gaugePeakQueries.selectAll()
        .asFlow()
        .mapToList(Dispatchers.Default)
        .map { rows ->
            rows.associate { it.vehicleId to GaugePeaks(it.currentA.toFloat(), it.powerW.toFloat()) }
        }

    override val deviceTypeMemories: Flow<Map<String, DeviceTypeMemory>> =
        deviceTypeMemoryQueries.selectAll()
            .asFlow()
            .mapToList(Dispatchers.Default)
            .map { rows ->
                rows.associate { row ->
                    row.address to DeviceTypeMemory(
                        address = row.address,
                        bmsType = row.bmsType?.let(BmsType::valueOf),
                        controllerType = row.controllerType?.let(ControllerType::valueOf)
                    )
                }
            }

    override val vehicles: Flow<List<Vehicle>> =
        combine(vehicleRows, packRows, controllerRows, alertLevelRows) { rows, packs, ctrls, levels ->
            val packsByVehicle = packs.groupBy { it.vehicleId }
            val controllersByVehicle = ctrls.groupBy { it.vehicleId }
            val levelsByVehicle = levels.groupBy { it.vehicleId }
            // A vehicle with neither packs nor controllers cannot be
            // constructed (Vehicle.init requires at least one source), and
            // would mean a broken migration — drop it rather than crash the
            // whole list. A controller-only vehicle (no packs) is valid.
            rows.mapNotNull { row ->
                val ownPacks = packsByVehicle[row.id].orEmpty()
                val ownControllers = controllersByVehicle[row.id].orEmpty()
                if (ownPacks.isEmpty() && ownControllers.isEmpty()) null
                else row.toDomain(ownPacks, ownControllers, levelsByVehicle[row.id].orEmpty())
            }
        }.flowOn(Dispatchers.Default)

    override suspend fun get(id: String): Vehicle? {
        val row = queries.selectById(id).executeAsOneOrNull() ?: return null
        val packs = packQueries.selectByVehicle(id).executeAsList()
        val controllers = controllerQueries.selectByVehicle(id).executeAsList()
        if (packs.isEmpty() && controllers.isEmpty()) return null
        return row.toDomain(packs, controllers, alertLevelQueries.selectByVehicle(id).executeAsList())
    }

    override suspend fun upsert(vehicle: Vehicle) {
        val a = vehicle.alertConfig
        // One transaction for the vehicle row and its packs: a crash between
        // the writes must never leave a packless VehicleRow behind (get() and
        // the vehicles flow would silently drop it forever), and committing
        // both tables together collapses their change notifications into a
        // single emission instead of two.
        queries.transaction {
            queries.upsert(
                id = vehicle.id,
                name = vehicle.name,
                iconKey = vehicle.iconKey,
                vehicleType = vehicle.vehicleType.name,
                topology = vehicle.topology.name,
                chemistry = vehicle.chemistry.name,
                averagingWindowMin = vehicle.averagingWindowMin.toLong(),
                cellHighV = a.cellHighV?.toDouble(),
                cellLowV = a.cellLowV?.toDouble(),
                cellDeltaMv = a.cellDeltaMv?.toLong(),
                temperatureWarnC = a.temperatureWarnC?.toDouble(),
                temperatureHighC = a.temperatureHighC?.toDouble(),
                socLowPercent = a.socLowPercent?.toLong(),
                socCutoffPercent = a.socCutoffPercent?.toLong(),
                cellHighEnabled = if (a.cellHighEnabled) 1L else 0L,
                cellLowEnabled = if (a.cellLowEnabled) 1L else 0L,
                cellDeltaEnabled = if (a.cellDeltaEnabled) 1L else 0L,
                temperatureWarnEnabled = if (a.temperatureWarnEnabled) 1L else 0L,
                temperatureHighEnabled = if (a.temperatureHighEnabled) 1L else 0L,
                socLowEnabled = if (a.socLowEnabled) 1L else 0L,
                socCutoffEnabled = if (a.socCutoffEnabled) 1L else 0L,
                disconnectNotify = if (a.disconnectNotify) 1L else 0L,
                chargeCompleteNotify = if (a.chargeCompleteNotify) 1L else 0L,
                createdAt = vehicle.createdAt.toString(),
                lastConnectedAt = vehicle.lastConnectedAt?.toString(),
                isPinned = if (vehicle.isPinned) 1L else 0L,
                dashboardStyle = vehicle.dashboardStyle?.name,
                secondaryGauge = vehicle.secondaryGauge.name,
                // Three-valued on purpose (see Vehicle.yieldBmsToHeadUnit):
                // NULL is "unset / follow the default", NOT the same row state
                // as an explicit 0 or 1.
                yieldBmsToHeadUnit = vehicle.yieldBmsToHeadUnit?.let { if (it) 1L else 0L },
                // The "never configured" bit, and the reason it is a column and
                // not `AlertLevelRow is empty`: a rider who switches every kind
                // off writes zero level rows, exactly like a rider who has never
                // opened the screen — and the two must not read back the same.
                // See AlertLevelRow.sq / Vehicle.motionAlerts.
                motionAlertsConfigured = if (vehicle.motionAlerts != null) 1L else 0L,
                autoVolumeEnabled = if (vehicle.autoVolume.enabled) 1L else 0L,
                autoVolumeMinPercent = vehicle.autoVolume.minVolumePercent.toLong(),
                autoVolumeMaxPercent = vehicle.autoVolume.maxVolumePercent.toLong(),
                autoVolumeMinSpeedKmh = vehicle.autoVolume.minSpeedKmh.toLong(),
                autoVolumeMaxSpeedKmh = vehicle.autoVolume.maxSpeedKmh.toLong(),
                autoVolumeDeadbandKmh = vehicle.autoVolume.deadbandKmh.toLong(),
                capacityValue = vehicle.batteryCapacity?.value?.toDouble(),
                capacityUnit = vehicle.batteryCapacity?.unit?.name,
                notifyKinds = vehicle.notifyKinds?.let(::encodeNotifyKinds),
                pwmAlarmThresholdPercent = vehicle.pwmAlarmThresholdPercent.toLong(),
                pwmManualKmh = vehicle.pwmManual?.freeSpinKmh?.takeIf { it.isFinite() }?.toDouble(),
                pwmManualVolts = vehicle.pwmManual?.atVoltage?.takeIf { it.isFinite() }?.toDouble()
            )
            // GaugePeakRow is deliberately NOT touched here — not written, and
            // not deleted either. It is not part of a vehicle's description; a
            // rider renaming their scooter has not unlearned its dial. Since
            // `8.sqm` there is nothing on the `Vehicle` this could even write
            // from, which is the whole point of that migration: the preserve
            // rule used to live in a COALESCE inside the statement above, where
            // a caller could not see it.
            // Replace the pack set wholesale. Stored indices are whatever the
            // caller provided — nothing guarantees a contiguous 0..n-1 — so
            // trimming by index cannot be trusted to remove every stale row.
            packQueries.deleteByVehicle(vehicle.id)
            vehicle.packs.forEach { p ->
                packQueries.upsert(
                    vehicleId = vehicle.id,
                    packIndex = p.index.toLong(),
                    label = p.label,
                    bmsType = p.bmsType.name,
                    bmsAddress = p.bmsAddress,
                    cellCount = p.cellCount?.toLong(),
                    canId = p.canId?.toLong(),
                    aliasGroup = p.aliasGroup
                )
            }
            // Same wholesale-replace treatment for controllers.
            controllerQueries.deleteByVehicle(vehicle.id)
            vehicle.controllers.forEach { c ->
                controllerQueries.upsert(
                    vehicleId = vehicle.id,
                    controllerIndex = c.index.toLong(),
                    label = c.label,
                    controllerType = c.controllerType.name,
                    address = c.address,
                    canId = c.canId?.toLong(),
                    polePairs = c.motor.polePairs.toLong(),
                    wheelDiameterMm = c.motor.wheelDiameterMm.toLong(),
                    gearRatio = c.motor.gearRatio.toDouble(),
                    providesDerivedBattery = if (c.providesDerivedBattery) 1L else 0L,
                    derivedCellCount = c.derivedCellCount?.toLong()
                )
            }
            // And for the alert levels. Inside the SAME transaction as the
            // vehicle row on purpose: motionAlertsConfigured and the rows it
            // vouches for are one fact split across two tables, and a crash
            // between them would leave the flag set over a stale level set —
            // i.e. the rider's alarm firing at somebody else's numbers.
            //
            // THE SECOND HALF OF THE DOWNGRADE PATH. `toRules()` below is
            // non-destructively tolerant — it skips rows it cannot represent
            // (an unknown `kind`, levels past MAX_LEVELS) and leaves them in the
            // table, so a newer version's data survives being *read* by an older
            // build. This write is not: it replaces the level set wholesale from
            // the in-memory list, which by construction contains only what
            // `toRules()` could represent. So on a downgrade those rows live
            // exactly until the rider touches any vehicle setting, and are then
            // deleted for good, silently and unrecoverably.
            //
            // Unreachable today — nothing writes an unknown kind and `upsert`
            // cannot exceed MAX_LEVELS — and not worth a merge strategy now. But
            // read-tolerance is NOT downgrade-safety, and a future release that
            // wants it must fix this write, not just that read.
            alertLevelQueries.deleteByVehicle(vehicle.id)
            vehicle.motionAlerts?.forEach { rule ->
                rule.levels.forEachIndexed { position, level ->
                    alertLevelQueries.upsert(
                        vehicleId = vehicle.id,
                        kind = rule.kind.name,
                        position = position.toLong(),
                        threshold = level.thresholdValue.toDouble(),
                        enabled = if (level.enabled) 1L else 0L
                    )
                }
            }
        }
    }

    override suspend fun delete(id: String) {
        // Explicit rather than relying on ON DELETE CASCADE: foreign keys are
        // off by default in SQLite unless PRAGMA foreign_keys is enabled, and
        // neither driver factory enables it (AndroidSqliteDriver and
        // JdbcSqliteDriver are both constructed stock — see SqlDriverFactory).
        // A cascade that silently does not fire is a guard indistinguishable
        // from its absence; `deleting a vehicle deletes its learned dial widths`
        // is what actually holds this.
        //
        // In one transaction for the same reason upsert is: five statements
        // means four windows in which process death leaves child rows behind
        // with no parent, and a recycled vehicle id would then adopt a stranger's
        // packs, controllers, alarm thresholds and dial ranges. It also collapses
        // five change notifications into one.
        queries.transaction {
            packQueries.deleteByVehicle(id)
            controllerQueries.deleteByVehicle(id)
            alertLevelQueries.deleteByVehicle(id)
            gaugePeakQueries.deleteByVehicle(id)
            energyQueries.deleteByVehicle(id)
            pwmQueries.deleteByVehicle(id)
            queries.delete(id)
        }
    }

    override suspend fun touch(id: String) {
        queries.touch(now = Clock.System.now().toString(), id = id)
    }

    /**
     * One row in one table, no children, no transaction — the same shape as
     * [touch], and **the only writer of the learned dial widths**.
     *
     * It touches neither `VehicleRow` nor any child table, and that is not an
     * optimisation: it runs while the rider is riding, from a snapshot the
     * dashboard may have loaded minutes ago, so anything that went through
     * [upsert] would replay that snapshot's packs, controllers and alert levels
     * over rows the live connection has since moved — and `upsert` replaces the
     * alert-level set *wholesale from the in-memory list*, while `toRules()`
     * deliberately SKIPS rows it cannot represent and leaves them in the table. A
     * mid-ride peak write must not be the event that deletes a newer version's
     * alert rows for good. A single statement also needs no transaction: there is
     * no second one for a crash to land between.
     *
     * **An id nobody stored creates nothing**, and the guard for that is in the
     * statement (`GaugePeakRow.sq`'s `WHERE EXISTS`) rather than here. It is not
     * theoretical. `GaugePeakRow` has no row to update for a vehicle that has
     * never been ridden, so this is an INSERT — which, unguarded, writes a
     * parentless row where the `UPDATE ... WHERE id` it replaced was a no-op. And
     * `RideDashboardComponent.persistPeaksIfRungChanged` can reach it: its guard
     * is non-guest and non-demo, **not persisted**, and its vehicle comes from
     * `BmsRepository.activeVehicle`, which nothing disconnects when a vehicle is
     * deleted (`SettingsComponent` just calls [delete]). A rider who deletes the
     * vehicle they are riding keeps a live dashboard, and its next rung crossing
     * would land after the delete that could have cleaned up after it.
     */
    override suspend fun updateGaugePeaks(id: String, currentA: Float, powerW: Float) {
        gaugePeakQueries.upsert(
            vehicleId = id,
            currentA = currentA.toDouble(),
            powerW = powerW.toDouble()
        )
    }

    override suspend fun rememberDeviceType(memory: DeviceTypeMemory) {
        deviceTypeMemoryQueries.upsert(
            address = memory.address,
            bmsType = memory.bmsType?.name,
            controllerType = memory.controllerType?.name
        )
    }
}

@OptIn(ExperimentalTime::class)
private fun VehicleRow.toDomain(
    packRows: List<PackRow>,
    controllerRows: List<ControllerRow>,
    alertLevelRows: List<AlertLevelRow>
): Vehicle = Vehicle(
    id = id,
    name = name,
    iconKey = iconKey,
    vehicleType = if (vehicleType == null) VehicleType.fromLegacyIcon(iconKey)
        else VehicleType.entries.firstOrNull { it.name == vehicleType } ?: VehicleType.OTHER,
    packs = packRows.sortedBy { it.packIndex }.map { p ->
        Pack(
            index = p.packIndex.toInt(),
            label = p.label,
            bmsType = BmsType.valueOf(p.bmsType),
            bmsAddress = p.bmsAddress,
            cellCount = p.cellCount?.toInt(),
            canId = p.canId?.toInt(),
            aliasGroup = p.aliasGroup
        )
    },
    controllers = controllerRows.sortedBy { it.controllerIndex }.map { c ->
        Controller(
            index = c.controllerIndex.toInt(),
            label = c.label,
            controllerType = ControllerType.valueOf(c.controllerType),
            address = c.address,
            canId = c.canId?.toInt(),
            motor = MotorConfig(
                polePairs = c.polePairs.toInt(),
                wheelDiameterMm = c.wheelDiameterMm.toInt(),
                gearRatio = c.gearRatio.toFloat()
            ),
            providesDerivedBattery = c.providesDerivedBattery == 1L,
            derivedCellCount = c.derivedCellCount?.toInt()
        )
    },
    topology = PackTopology.valueOf(topology),
    chemistry = Chemistry.valueOf(chemistry),
    averagingWindowMin = averagingWindowMin.toInt(),
    alertConfig = AlertConfig(
        cellHighV = cellHighV?.toFloat(),
        cellLowV = cellLowV?.toFloat(),
        cellDeltaMv = cellDeltaMv?.toInt(),
        temperatureWarnC = temperatureWarnC?.toFloat(),
        temperatureHighC = temperatureHighC?.toFloat(),
        socLowPercent = socLowPercent?.toInt(),
        socCutoffPercent = socCutoffPercent?.toInt(),
        cellHighEnabled = cellHighEnabled == 1L,
        cellLowEnabled = cellLowEnabled == 1L,
        cellDeltaEnabled = cellDeltaEnabled == 1L,
        temperatureWarnEnabled = temperatureWarnEnabled == 1L,
        temperatureHighEnabled = temperatureHighEnabled == 1L,
        socLowEnabled = socLowEnabled == 1L,
        socCutoffEnabled = socCutoffEnabled == 1L,
        disconnectNotify = disconnectNotify == 1L,
        chargeCompleteNotify = chargeCompleteNotify == 1L
    ),
    createdAt = Instant.parse(createdAt),
    lastConnectedAt = lastConnectedAt?.let { Instant.parse(it) },
    isPinned = isPinned == 1L,
    dashboardStyle = DashboardStyle.fromPersistedName(dashboardStyle),
    secondaryGauge = secondaryGauge?.let { runCatching { SecondaryGauge.valueOf(it) }.getOrNull() }
        ?: SecondaryGauge.DUTY,
    // NULL stays null (unset) rather than collapsing to false: `yieldsBmsToHeadUnit`
    // is what resolves the default, and it must be able to tell the two apart.
    yieldBmsToHeadUnit = yieldBmsToHeadUnit?.let { it != 0L },
    // Null — "never configured, use AlarmDefaults" — comes from the column, NOT
    // from the row list being empty. `motionAlertsConfigured = 1` with no rows
    // is a rider who switched everything off, and stays off.
    motionAlerts = if (motionAlertsConfigured == 1L) alertLevelRows.toRules() else null,
    autoVolume = AutoVolumeSettings(
        enabled = autoVolumeEnabled == 1L,
        minVolumePercent = autoVolumeMinPercent.toInt(),
        maxVolumePercent = autoVolumeMaxPercent.toInt(),
        minSpeedKmh = autoVolumeMinSpeedKmh.toInt(),
        maxSpeedKmh = autoVolumeMaxSpeedKmh.toInt(),
        deadbandKmh = autoVolumeDeadbandKmh.toInt()
    ),
    batteryCapacity = capacityValue?.toFloat()?.takeIf { it.isFinite() }?.let { v ->
        capacityUnit?.let { u -> runCatching { CapacityUnit.valueOf(u) }.getOrNull() }?.let { BatteryCapacity(v, it) }
    },
    notifyKinds = notifyKinds?.let(::decodeNotifyKinds),
    // NULL (an old row) and an out-of-range value both read as the default: a threshold of 0 or 500 %
    // would make every onset impossible or meaningless.
    pwmAlarmThresholdPercent = pwmAlarmThresholdPercent?.toInt()?.takeIf { it in 1..100 }
        ?: DEFAULT_PWM_ALARM_THRESHOLD_PERCENT,
    // Both halves, finite and positive, or no manual point at all.
    pwmManual = run {
        val kmh = pwmManualKmh?.toFloat()?.takeIf { it.isFinite() && it > 0f }
        val volts = pwmManualVolts?.toFloat()?.takeIf { it.isFinite() && it > 0f }
        if (kmh != null && volts != null) PwmManual(kmh, volts) else null
    }
)

/** Enum names in declaration order, comma-separated: stable bytes for equal sets. "" = the empty set. */
internal fun encodeNotifyKinds(kinds: Set<NotifyKind>): String =
    NotifyKind.entries.filter { it in kinds }.joinToString(",") { it.name }

/** Inverse of [encodeNotifyKinds]; a name this build does not know is skipped, never fatal. */
internal fun decodeNotifyKinds(text: String): Set<NotifyKind> =
    text.split(',').mapNotNull { name -> NotifyKind.entries.firstOrNull { it.name == name.trim() } }.toSet()

/**
 * Rows -> one [AlertRule] per [MotionAlertKind], in enum order. A kind with no
 * rows becomes an empty rule, which is exactly [AlertRule.isOff] — the caller
 * only reaches here when the vehicle *has* been configured, so an absent kind
 * means the rider removed its levels.
 *
 * **Every step below exists to keep a hostile row set from crashing the app at
 * startup rather than merely failing to load a value.** [AlertRule] and
 * [AlertLevel] enforce their invariants with `require`, so a database that
 * violates one throws `IllegalArgumentException` out of `get()` / the vehicles
 * flow — on the launch path, before any screen. Nothing here can be trusted:
 * SQLite is a file on the device, backups get restored across app versions, and
 * a future writer bug would land its damage here.
 *
 *  - **sorted by threshold, not by `position`.** [AlertRule] requires ascending
 *    thresholds; stored positions are only what some past writer believed. A row
 *    set whose positions disagree with its thresholds is the crash. `position`
 *    survives as the tie-break, since [sortedLevels] is stable — two levels
 *    sharing a threshold keep the order the rider typed;
 *  - **non-finite thresholds dropped.** [AlertLevel] rejects them (a NaN level
 *    can never fire and never release, while `isOff` stays false — an alarm that
 *    silently does not exist). SQLite will happily hand back an infinity;
 *  - **at most [AlertRule.MAX_LEVELS], keeping the HIGHEST.** Over-long row sets
 *    are impossible through [upsert] but trivial to hand-edit. Dropping from the
 *    top would discard the most urgent step, so the mildest goes instead;
 *  - **unrecognised `kind` strings ignored** — same treatment `dashboardStyle`
 *    gets above, and the path a downgrade takes.
 */
private fun List<AlertLevelRow>.toRules(): List<AlertRule> {
    val byKind = groupBy { runCatching { MotionAlertKind.valueOf(it.kind) }.getOrNull() }
    return MotionAlertKind.entries.map { kind ->
        val levels = byKind[kind].orEmpty()
            .sortedBy { it.position }
            .filter { it.threshold.toFloat().isFinite() }
            .map { AlertLevel(thresholdValue = it.threshold.toFloat(), enabled = it.enabled == 1L) }
        AlertRule(kind = kind, levels = sortedLevels(levels).takeLast(AlertRule.MAX_LEVELS))
    }
}
