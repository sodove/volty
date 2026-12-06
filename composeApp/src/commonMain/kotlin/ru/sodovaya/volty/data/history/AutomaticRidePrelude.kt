package ru.sodovaya.volty.data.history

import ru.sodovaya.volty.domain.history.HistoryBatch
import ru.sodovaya.volty.domain.history.HistoryMarker
import ru.sodovaya.volty.domain.history.HistoryMarkerKind
import ru.sodovaya.volty.domain.history.HistoryRide
import ru.sodovaya.volty.domain.history.HistorySource
import ru.sodovaya.volty.domain.history.HistoryTick
import ru.sodovaya.volty.domain.history.historyAxisEpochMillis

/** Retain a short prefix in memory while the connected vehicle has no durable ride. */
internal class AutomaticRidePrelude(val sources: List<HistorySource>) {
    private data class Retained(val batch: HistoryBatch, val bytes: Long)

    private val lock = Any()
    private val movement = AutomaticRideMovement(sources)
    private val retained = ArrayDeque<Retained>()
    private var events = 0L
    private var bytes = 0L
    private var firstMovement: HistoryTick? = null

    val needsGps: Boolean get() = !movement.hasController
    val confirmedStart: HistoryTick? get() = synchronized(lock) { firstMovement }

    /** True only for the offer that first qualifies this candidate. */
    fun offer(batch: HistoryBatch): Boolean = synchronized(lock) {
        val count = batch.eventCount
        val batchBytes = batch.retainedBytes()
        if (count in 1..MAX_EVENTS && batchBytes <= MAX_BYTES) {
            retained.addLast(Retained(batch.copy(samples = batch.samples.toList(), gps = batch.gps.toList(),
                markers = batch.markers.toList()), batchBytes))
            events += count
            bytes += batchBytes
            while (events > MAX_EVENTS || bytes > MAX_BYTES) {
                val expired = retained.removeFirst()
                events -= expired.batch.eventCount
                bytes -= expired.bytes
            }
        }
        if (firstMovement != null) return@synchronized false
        firstMovement = movement.observe(batch)
        firstMovement != null
    }

    /** Admission has drained before replay. Discard stationary data preceding the ride. */
    fun replay(ride: HistoryRide): HistoryBatch = synchronized(lock) {
        fun belongs(tick: HistoryTick) = historyAxisEpochMillis(ride.started, tick) != null
        val start = HistoryMarker(ride.started, HistoryMarkerKind.CONNECTED)
        HistoryBatch(ride.id,
            samples = retained.flatMap { it.batch.samples.filter { sample -> belongs(sample.tick) } },
            gps = retained.flatMap { it.batch.gps.filter { fix -> belongs(fix.tick) } },
            markers = listOf(start) + retained.flatMap {
                it.batch.markers.filter { marker -> marker != start && belongs(marker.tick) }
            })
    }

    private companion object {
        // Leave room under the writer's queue limits for fresh data during replay.
        const val MAX_EVENTS = 1536L
        const val MAX_BYTES = 3L * 1024 * 1024
    }
}
