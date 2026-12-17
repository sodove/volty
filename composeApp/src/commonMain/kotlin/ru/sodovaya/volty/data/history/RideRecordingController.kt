package ru.sodovaya.volty.data.history

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ru.sodovaya.volty.diagnostics.HistoryGpsEvent
import ru.sodovaya.volty.diagnostics.historyGpsLog
import ru.sodovaya.volty.domain.history.*

data class HistoryRecordingFailure(val rideId: String, val failureType: String)

fun interface HistoryRecordingDemand { suspend fun setEnabled(enabled: Boolean) }
data class HistoryRecordingRuntimeState(
    val intent: RecordingIntent = RecordingIntent(),
    val demandFailure: String? = null,
    val awaitingMovement: Boolean = false,
)

/** Immutable capability for one controller admission segment, captured at native receipt. */
internal class CapturedHistoryRecording internal constructor(
    val rideId: String,
    val connectionGeneration: Long,
    internal val generation: Long,
    internal val gate: HistoryAdmissionGate,
)

/** GPS recording lifetime spans BLE admission segments, but never another recording owner. */
internal class CapturedHistoryGpsRecording internal constructor(
    val rideId: String,
    internal val generation: Long,
    internal val identity: Any,
)

/** Recording lifetime is independent of screens, BLE reconnects and GPS availability. */
class RideRecordingController(
    private val writer: HistoryWriter,
    private val demand: HistoryRecordingDemand,
    private val newId: () -> String,
    private val recoverInterrupted: suspend () -> Int,
    private val automaticRideScope: CoroutineScope? = null,
) {
    private data class Owner(val generation: Long, val intent: RecordingIntent, val sources: Set<String>,
        val last: HistoryTick, val gate: HistoryAdmissionGate = HistoryAdmissionGate(last),
        val failure: MutableStateFlow<String?> = MutableStateFlow(null), val identity: Any = Any(),
        val prelude: AutomaticRidePrelude? = null)
    private val mutableState = MutableStateFlow(HistoryRecordingRuntimeState())
    val state: StateFlow<HistoryRecordingRuntimeState> = mutableState
    private val admission = MutableStateFlow<Owner?>(null)
    // Reopen is observable even when the ride survives a BLE control. A GPS event
    // rejected while intake was fenced must be reconciled without a new provider fix.
    internal val gpsAdmissionChanges = admission.map { Unit }
    private val mutableTelemetryFailure = MutableStateFlow<HistoryRecordingFailure?>(null)
    val telemetryFailure: StateFlow<HistoryRecordingFailure?> = mutableTelemetryFailure
    private val controls = Mutex()
    private var owned: Owner? = null
    /**
     * GPS while the vehicle is away. A short dropout gets it back when the link returns, so the
     * track has no hole; a ride ended for the vehicle's absence drops it, because waiting for a
     * switched-off wheel is not riding. An earlier revision wrote it at once, and every such ride
     * ended five minutes after the wheel did, with a duration and average to match.
     */
    private val heldGps = MutableStateFlow<List<HistoryBatch>>(emptyList())
    private var nextGeneration = 0L
    private var recovered = false

    /** Foreground/permission opportunity: reconcile current intent, not a delayed ride snapshot. */
    internal suspend fun retryDemand() {
        currentCoroutineContext().ensureActive()
        controls.withLock {
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                // A failed durable finish still owns its writer/service obligation. Its
                // intake is fenced; retrying GPS cannot reopen it or clear that failure.
                if (owned != null && admission.value == null) return@withContext
                val owner = owned
                val start = owner?.prelude?.confirmedStart
                if (owner != null && start != null) activatePending(owner, start)
                requestDemand(owned != null)
            }
        }
        currentCoroutineContext().ensureActive()
    }

    internal suspend fun sourceUnavailable(connectionGeneration: Long, sourceIds: Set<String>, tick: HistoryTick): Boolean =
        changeSourceAvailability(connectionGeneration, sourceIds, tick, available = false)

    internal suspend fun sourceReady(connectionGeneration: Long, sourceIds: Set<String>, tick: HistoryTick): Boolean =
        changeSourceAvailability(connectionGeneration, sourceIds, tick, available = true)

    /** Physical-attempt owner qualifies the event; this control qualifies its recording registry.
     * Only the affected prefix drains. The global gate and GPS capability remain unchanged.
     */
    private suspend fun changeSourceAvailability(connectionGeneration: Long, sourceIds: Set<String>,
        tick: HistoryTick, available: Boolean): Boolean = controls.withLock {
        val snapshot = sourceIds.toSet()
        val owner = admission.value ?: return@withLock false
        val ride = owner.intent.ride ?: return@withLock false
        if (snapshot.isEmpty() || snapshot.any { it !in owner.sources } ||
            connectionGeneration != owner.intent.connectionGeneration || !owner.intent.linkConnected ||
            historyAxisEpochMillis(ride.started, tick) == null) return@withLock false
        withContext(NonCancellable) {
            val blocked = owner.gate.blockedSources(snapshot)
            val changed = if (available) blocked else snapshot - blocked
            if (changed.isEmpty()) return@withContext false
            val last = owner.gate.closeSources(changed)
            val boundaryTick = if (last != null && last.elapsedMillis > tick.elapsedMillis) last else tick
            val reservation = owner.gate.reserveBoundary(boundaryTick, changed) ?: return@withContext false
            try {
                offerMarkers(owner, changed.map { source -> HistoryMarker(boundaryTick,
                    if (available) HistoryMarkerKind.CONNECTED else HistoryMarkerKind.BLE_GAP, source) })
            } catch (error: Exception) {
                recordTelemetryFailure(owner, error::class.simpleName ?: "SourceBoundaryFailure")
                throw error
            } finally { reservation.release() }
            if (available) owner.gate.reopenSources(changed) else true
        }
    }

    /** Null retains an active same-vehicle registry; explicit empty starts a GPS-only segment.
     * A new ride never inherits a retired registry. IDs must encode physical/calibration identity.
     */
    suspend fun execute(input: RecordingInput, sources: List<HistorySource>? = null) = controls.withLock {
        val sourceSnapshot = sources?.toList()
        val sourcePlan = if (input is RecordingInput.Connected || input is RecordingInput.Start || input is RecordingInput.Selected) {
            sourceSnapshot?.let { registry ->
                require(registry.map { it.id }.distinct().size == registry.size)
                registry.associate { it.id to it.kind }
            }
        } else null
        // Once submitted, control receipts must reconcile with ownership even if the requesting screen closes.
        withContext(NonCancellable) {
            if (!recovered) { recoverInterrupted(); recovered = true }
            val previous = mutableState.value.intent
            val proposed = recordingTransition(previous, input, sourcePlan, newId)
            val tick = input.tick()
            if (previous.ride?.let { historyAxisEpochMillis(it.started, tick) == null } == true) return@withContext
            if (proposed.intent == previous && proposed.markers.isEmpty() && proposed.finish == null && proposed.begin == null) {
                val owner = owned
                if (input is RecordingInput.Start && owner?.prelude != null && previous.linkConnected &&
                    previous.connectionGeneration == input.generation && previous.ride?.vehicleId == input.vehicleId)
                    activatePending(owner, owner.prelude.confirmedStart ?: tick)
                return@withContext
            }
            fence()?.let { owned = it }
            // Admission is closed now, so no GPS can join the hold while it is settled.
            val held = heldGps.value; heldGps.value = emptyList()
            owned?.let { owner -> settleHeldGps(owner, held, keep = input !is RecordingInput.Absent)?.let { owned = it } }
            val last = owned?.last
            // A queued UI command cannot end the ride before facts reserved before its ingress fence.
            val effective = if (last != null && last.elapsedMillis > tick.elapsedMillis) input.withTick(last) else input
            val transition = if (effective == input) proposed else recordingTransition(previous, effective, sourcePlan,
                { checkNotNull(proposed.begin).id })
            transition.finish?.let { finished ->
                val candidate = checkNotNull(owned)
                val start = candidate.prelude?.confirmedStart
                val owner = if (start == null) candidate else materialize(candidate, start).also { owned = it }
                if (owner.prelude == null) {
                    offerMarkers(owner, transition.finishedMarkers)
                    val status = if (writer.diagnostics.value.failure != null || owner.failure.value != null)
                        HistoryRideStatus.INTERRUPTED else finished.status
                    writer.finish(owner.generation, checkNotNull(finished.ended), status, finished.id)
                }
                owned = null
                mutableState.value = mutableState.value.copy(
                    intent = previous.copy(ride = null, linkConnected = false), awaitingMovement = false)
                historyGpsLog.record(if (owner.prelude == null) HistoryGpsEvent.RIDE_ENDED else HistoryGpsEvent.DISCARDED)
                requestDemand(false)
            }
            transition.begin?.let { ride ->
                check(nextGeneration < Long.MAX_VALUE) { "Recording generation exhausted" }
                val generation = ++nextGeneration
                // A ride with no motion source also records the phone's GPS speed under a source of its own
                // (HistoryGpsSpeed.kt). Added here, after the plan comparison, so it never takes part in deciding
                // whether a later registry is the same vehicle.
                val recordedSources = historyRecordedSources(sourceSnapshot ?: emptyList())
                val prelude = if (input is RecordingInput.Connected && automaticRideScope != null)
                    AutomaticRidePrelude(recordedSources) else null
                if (prelude == null) {
                    writer.begin(generation, ride, recordedSources)
                    historyGpsLog.record(HistoryGpsEvent.RIDE_STARTED)
                } else historyGpsLog.record(HistoryGpsEvent.CONNECTED)
                owned = Owner(generation, transition.intent, recordedSources.map { it.id }.toSet(),
                    ride.started, prelude = prelude)
                mutableTelemetryFailure.value = null
            }
            val owner = owned?.let {
                val markerTick = transition.markers.maxByOrNull { marker -> marker.tick.elapsedMillis }?.tick
                val lastFact = if (markerTick != null && markerTick.elapsedMillis > it.last.elapsedMillis) markerTick else it.last
                it.copy(intent = transition.intent, last = lastFact, gate = HistoryAdmissionGate(lastFact))
            }
            if (owner != null) offerMarkers(owner, transition.markers)
            owned = owner
            mutableState.value = mutableState.value.copy(intent = transition.intent,
                awaitingMovement = owner?.prelude != null)
            admission.value = owner
            // Waiting for controller movement used to defer GPS as well. By 30 m the screen
            // could already be locked and Android could refuse location foreground promotion.
            // Arm GPS with the connection. Only the writer waits for confirmed movement.
            if (transition.begin != null) requestDemand(true)
        }
    }

    private suspend fun activatePending(candidate: Owner, start: HistoryTick) {
        val fenced = fence() ?: return
        val gate = HistoryAdmissionGate(fenced.last)
        val blocked = fenced.gate.blockedSources(fenced.sources)
        if (blocked.isNotEmpty()) gate.closeSources(blocked)
        val reopened = fenced.copy(gate = gate)
        val active = try {
            materialize(reopened, start)
        } catch (error: Exception) {
            owned = reopened
            admission.value = reopened
            throw error
        }
        owned = active
        admission.value = active
        mutableState.value = mutableState.value.copy(intent = active.intent, awaitingMovement = false)
    }

    private suspend fun materialize(owner: Owner, start: HistoryTick): Owner {
        val prelude = checkNotNull(owner.prelude)
        val ride = checkNotNull(owner.intent.ride).copy(started = start)
        val replay = prelude.replay(ride)
        writer.begin(owner.generation, ride, prelude.sources)
        historyGpsLog.record(HistoryGpsEvent.RIDE_STARTED)
        val active = owner.copy(intent = owner.intent.copy(ride = ride), prelude = null)
        try {
            if (writer.offer(active.generation, replay) != HistoryOffer.ACCEPTED)
                recordTelemetryFailure(active, "AutomaticRideReplayRejected")
        } catch (error: Exception) {
            recordTelemetryFailure(active, error::class.simpleName ?: "AutomaticRideReplayFailure")
        }
        return active
    }

    private fun offer(owner: Owner, batch: HistoryBatch): HistoryOffer {
        val prelude = owner.prelude ?: return writer.offer(owner.generation, batch)
        if (prelude.offer(batch)) checkNotNull(automaticRideScope).launch {
            controls.withLock {
                val current = owned?.takeIf { it.prelude === prelude } ?: return@withLock
                withContext(NonCancellable) {
                    try {
                        activatePending(current, checkNotNull(prelude.confirmedStart))
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        recordTelemetryFailure(current, error::class.simpleName ?: "AutomaticRideStartFailure")
                    }
                }
            }
        }
        return HistoryOffer.ACCEPTED
    }

    private fun settleHeldGps(owner: Owner, held: List<HistoryBatch>, keep: Boolean): Owner? {
        val rideId = owner.intent.ride?.id ?: return null
        val own = held.filter { it.rideId == rideId }
        if (!keep || own.isEmpty()) return null
        own.forEach { batch ->
            try { offer(owner, batch) }
            catch (error: Exception) { recordTelemetryFailure(owner, "GpsOfferFailure") }
        }
        val latest = own.mapNotNull { it.gps.maxByOrNull { f -> f.tick.elapsedMillis }?.tick ?: it.markers.maxByOrNull { m -> m.tick.elapsedMillis }?.tick }
            .maxByOrNull { it.elapsedMillis } ?: return null
        return if (latest.elapsedMillis > owner.last.elapsedMillis) owner.copy(last = latest) else null
    }

    private fun holdGps(batch: HistoryBatch): HistoryOffer {
        heldGps.update { (it + batch).takeLast(MAX_HELD_GPS) }
        return HistoryOffer.ACCEPTED
    }

    /** Nonblocking ownership transfer to the bounded native queue, before notification returns. */
    internal fun reserveQueuedTelemetry(context: CapturedHistoryRecording, tick: HistoryTick,
        sourceId: String): QueuedHistoryTelemetry? {
        val owner = admission.value ?: return null
        val ride = owner.intent.ride ?: return null
        if (context.gate !== owner.gate || context.generation != owner.generation || context.rideId != ride.id ||
            sourceId !in owner.sources || sourceId == HISTORY_GPS_SPEED_SOURCE_ID || !acceptsRecordingTick(owner.intent, context.connectionGeneration, tick) ||
            historyAxisEpochMillis(ride.started, tick) == null) return null
        val reservation = owner.gate.reserveTelemetry(tick, setOf(sourceId)) ?: return null
        return QueuedHistoryTelemetry(onOffer = { batch ->
            // Admission may now be closed. This exact previously reserved prefix still belongs
            // to the captured owner; no later owner can begin until its reservation is released.
            if (batch.rideId != ride.id || batch.gps.isNotEmpty() || batch.markers.isNotEmpty() ||
                batch.buckets.isNotEmpty() || batch.samples.any { it.key.sourceId != sourceId || it.tick != tick }) {
                recordTelemetryFailure(owner, "QueuedPayloadMismatch")
                HistoryOffer.RETIRED
            } else try { offer(owner, batch) }
            catch (error: Exception) {
                recordTelemetryFailure(owner, error::class.simpleName ?: "QueuedTelemetryFailure")
                throw error
            }
        }, onDiscard = { recordTelemetryFailure(owner, "IngressLoss") }, onRelease = reservation::release)
    }

    internal fun captureTelemetryRecording(): CapturedHistoryRecording? {
        val owner = admission.value ?: return null
        val ride = owner.intent.ride ?: return null
        if (!owner.intent.linkConnected) return null
        val connectionGeneration = owner.intent.connectionGeneration ?: return null
        return CapturedHistoryRecording(ride.id, connectionGeneration, owner.generation, owner.gate)
    }

    internal fun offerTelemetry(context: CapturedHistoryRecording, batch: HistoryBatch): HistoryOffer {
        val owner = admission.value ?: return HistoryOffer.RETIRED
        if (context.gate !== owner.gate || context.generation != owner.generation ||
            context.rideId != batch.rideId) return HistoryOffer.RETIRED
        return offerTelemetry(owner, context.connectionGeneration, batch)
    }

    /** Loss verdict without invented numeric readings or writer IO on the BLE callback. */
    internal fun reportTelemetryIngressLoss(context: CapturedHistoryRecording, tick: HistoryTick, sourceId: String): Boolean =
        reportCapturedTelemetryLoss(context, tick, sourceId, "IngressLoss")

    internal fun reportTelemetryReceiptLoss(context: CapturedHistoryRecording, sourceId: String): Boolean =
        reportCapturedTelemetryLoss(context, null, sourceId, "ReceiptLoss")

    /** Caller must qualify the current BLE attempt; the captured recording cannot move to a new owner. */
    internal fun reportTelemetrySetupFailure(context: CapturedHistoryRecording, vehicleId: String): Boolean =
        reportCapturedTelemetryLoss(context, null, null, "SetupFailure", vehicleId)

    private fun reportCapturedTelemetryLoss(context: CapturedHistoryRecording, receiptTick: HistoryTick?,
        sourceId: String?, reason: String, vehicleId: String? = null): Boolean {
        val owner = admission.value ?: return false
        val ride = owner.intent.ride ?: return false
        // Receipt loss/setup failure cannot create a new acquired tick. Reuse only this
        // validated owner's existing admission bound for the failure verdict.
        val tick = receiptTick ?: owner.last
        val targetMatches = if (sourceId != null) sourceId in owner.sources
            else vehicleId == ride.vehicleId && owner.sources.any { it != HISTORY_GPS_SPEED_SOURCE_ID }
        if (context.gate !== owner.gate || context.generation != owner.generation ||
            context.rideId != ride.id || !targetMatches ||
            !acceptsRecordingTick(owner.intent, context.connectionGeneration, tick) ||
            historyAxisEpochMillis(ride.started, tick) == null) return false
        if (!owner.gate.reserve(tick)) return false
        try { recordTelemetryFailure(owner, reason); return true }
        finally { owner.gate.release() }
    }

    private fun recordTelemetryFailure(owner: Owner, type: String) {
        if (owner.failure.compareAndSet(null, type))
            mutableTelemetryFailure.value = HistoryRecordingFailure(checkNotNull(owner.intent.ride).id, type)
    }

    /** Called from accepted decoded telemetry, never from a conflated UI snapshot. No IO or suspension. */
    fun offerTelemetry(connectionGeneration: Long, batch: HistoryBatch): HistoryOffer {
        val owner = admission.value ?: return HistoryOffer.RETIRED
        return offerTelemetry(owner, connectionGeneration, batch)
    }

    private fun offerTelemetry(owner: Owner, connectionGeneration: Long, batch: HistoryBatch): HistoryOffer {
        val ride = owner.intent.ride ?: return HistoryOffer.RETIRED
        if (batch.rideId != ride.id || batch.gps.isNotEmpty() || batch.markers.isNotEmpty() || batch.buckets.isNotEmpty()) return HistoryOffer.RETIRED
        if (batch.samples.any { it.key.sourceId !in owner.sources || it.key.sourceId == HISTORY_GPS_SPEED_SOURCE_ID ||
                !acceptsRecordingTick(owner.intent, connectionGeneration, it.tick) ||
                historyAxisEpochMillis(ride.started, it.tick) == null }) return HistoryOffer.RETIRED
        if (!owner.intent.linkConnected || connectionGeneration != owner.intent.connectionGeneration) return HistoryOffer.RETIRED
        val latest = batch.samples.maxByOrNull { it.tick.elapsedMillis }?.tick ?: owner.last
        val sourceIds = batch.samples.map { it.key.sourceId }.toSet()
        val reservation = if (sourceIds.isEmpty()) null else
            owner.gate.reserveTelemetry(latest, sourceIds) ?: return HistoryOffer.RETIRED
        if (sourceIds.isEmpty() && !owner.gate.reserve(latest)) return HistoryOffer.RETIRED
        // Earlier CAS-only reservation could be overtaken by finish before this send returned.
        try {
            val result = offer(owner, batch)
            // The writer's real bounded queue owns native delivery. Record its
            // rejection before releasing admission, so a concurrent Stop cannot
            // label a lossy ride completed merely because no exception escaped.
            when (result) {
                HistoryOffer.OVERFLOW -> recordTelemetryFailure(owner, "WriterOverflow")
                HistoryOffer.RETIRED -> recordTelemetryFailure(owner, "WriterRetired")
                HistoryOffer.ACCEPTED -> Unit
            }
            return result
        }
        catch (error: Exception) {
            // Record failure BEFORE releasing the reservation: finish cannot
            // outrun this verdict. Owner copies keep it across BLE reconnects.
            val type = error::class.simpleName ?: "TelemetryFailure"
            recordTelemetryFailure(owner, type)
            throw error
        }
        finally { if (reservation == null) owner.gate.release() else reservation.release() }
    }

    internal fun captureGpsRecording(): CapturedHistoryGpsRecording? {
        val owner = admission.value ?: return null
        return CapturedHistoryGpsRecording(checkNotNull(owner.intent.ride).id, owner.generation, owner.identity)
    }

    /** No clock read required: qualify the captured recording identity, even across BLE reconnects. */
    internal fun reportGpsObservationFailure(context: CapturedHistoryGpsRecording): Boolean {
        val owner = admission.value ?: return false
        if (context.identity !== owner.identity || context.generation != owner.generation ||
            context.rideId != owner.intent.ride?.id) return false
        if (!owner.gate.reserve(owner.last)) return false
        try { recordTelemetryFailure(owner, "GpsObservationFailure"); return true }
        finally { owner.gate.release() }
    }

    /** GPS keeps participating while BLE is reconnecting; the observer stamps the ride it captured.
     * [speedMetersPerSecond] is the provider's speed for [fix] (null: the fix reported none). It is stored only for a
     * ride that registered the GPS speed source ([historyRecordedSources]), in the fix's own batch and at its tick, so
     * it is held, released and dropped with the track across a BLE dropout, never on its own.
     */
    fun offerGps(rideId: String, fix: HistoryGpsFix, speedMetersPerSecond: Double? = null): HistoryOffer {
        val owner = admission.value ?: return HistoryOffer.RETIRED
        val ride = owner.intent.ride ?: return HistoryOffer.RETIRED
        if (rideId != ride.id || historyAxisEpochMillis(ride.started, fix.tick) == null) return HistoryOffer.RETIRED
        val speed = if (HISTORY_GPS_SPEED_SOURCE_ID in owner.sources) listOf(historyGpsSpeedSample(fix, speedMetersPerSecond))
            else emptyList()
        val batch = HistoryBatch(ride.id, speed, listOf(fix), emptyList())
        if (!owner.intent.linkConnected) return holdGps(batch)
        return offerGpsBatch(owner, fix.tick, batch)
    }

    /** GPS status/expiry boundary, independent of BLE admission. No invented coordinate. */
    internal fun offerGpsGap(rideId: String, tick: HistoryTick): HistoryOffer {
        val owner = admission.value ?: return HistoryOffer.RETIRED
        val ride = owner.intent.ride ?: return HistoryOffer.RETIRED
        if (rideId != ride.id || historyAxisEpochMillis(ride.started, tick) == null) return HistoryOffer.RETIRED
        val batch = HistoryBatch(ride.id, emptyList(), emptyList(), listOf(HistoryMarker(tick, HistoryMarkerKind.GPS_GAP)))
        if (!owner.intent.linkConnected) return holdGps(batch)
        return offerGpsBatch(owner, tick, batch)
    }

    private fun offerGpsBatch(owner: Owner, tick: HistoryTick, batch: HistoryBatch): HistoryOffer {
        if (!owner.gate.reserve(tick)) return HistoryOffer.RETIRED
        try { return offer(owner, batch) }
        catch (error: Exception) {
            // The failure verdict must precede reservation release: a waiting stop owns finish.
            recordTelemetryFailure(owner, "GpsOfferFailure")
            throw error
        }
        finally { owner.gate.release() }
    }

    private suspend fun fence(): Owner? {
        while (true) {
            val current = admission.value ?: return null
            if (admission.compareAndSet(current, null)) {
                val last = current.gate.close()
                current.gate.awaitIdle()
                return current.copy(last = last)
            }
        }
    }

    private fun offerMarkers(owner: Owner, markers: List<HistoryMarker>) {
        if (markers.isNotEmpty()) offer(owner,
            HistoryBatch(checkNotNull(owner.intent.ride).id, emptyList(), emptyList(), markers))
    }

    private suspend fun requestDemand(enabled: Boolean) {
        try {
            demand.setEnabled(enabled)
            mutableState.value = mutableState.value.copy(demandFailure = null)
        } catch (error: CancellationException) { throw error }
        catch (error: Exception) {
            // Telemetry remains usable if GPS/service demand cannot be admitted.
            mutableState.value = mutableState.value.copy(demandFailure = error.message ?: "Recording demand failed")
        }
    }
}

private fun RecordingInput.tick(): HistoryTick = when (this) {
    is RecordingInput.Selected -> tick
    is RecordingInput.Connected -> tick
    is RecordingInput.LinkLost -> tick
    is RecordingInput.Stop -> tick
    is RecordingInput.ExplicitDisconnect -> tick
    is RecordingInput.Start -> tick
    is RecordingInput.Absent -> tick
}

private fun RecordingInput.withTick(value: HistoryTick): RecordingInput = when (this) {
    is RecordingInput.Selected -> copy(tick = value)
    is RecordingInput.Connected -> copy(tick = value)
    is RecordingInput.LinkLost -> copy(tick = value)
    is RecordingInput.Stop -> copy(tick = value)
    is RecordingInput.ExplicitDisconnect -> copy(tick = value)
    is RecordingInput.Start -> copy(tick = value)
    is RecordingInput.Absent -> copy(tick = value)
}

/** About ten minutes of 1 Hz fixes: more than the absence window, so a dropout keeps all of it. */
private const val MAX_HELD_GPS = 600
