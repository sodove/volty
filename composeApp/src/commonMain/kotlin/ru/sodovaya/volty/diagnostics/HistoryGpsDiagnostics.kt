package ru.sodovaya.volty.diagnostics

import kotlin.time.Instant

// Shared by the native service, the recorder and support export. No database or process restart retention.
internal val historyGpsLog = HistoryGpsDiagnostics()

/**
 * Keeps a small in-process history of GPS recording lifecycle events for support exports.
 * Entries contain only a timestamp and a closed event vocabulary; this class performs no I/O.
 */
internal class HistoryGpsDiagnostics(
    private val nowMillis: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) {
    private data class Entry(val timestampMillis: Long, val event: HistoryGpsEvent)

    private val lock = Any()
    private val entries = arrayOfNulls<Entry>(CAPACITY)
    private var nextIndex = 0
    private var size = 0

    fun record(event: HistoryGpsEvent) {
        val entry = Entry(nowMillis(), event)
        synchronized(lock) {
            entries[nextIndex] = entry
            nextIndex = (nextIndex + 1) % CAPACITY
            if (size < CAPACITY) size++
        }
    }

    /** Returns the retained events in append order, with ISO-8601 timestamps in UTC. */
    fun render(): String {
        val snapshot = synchronized(lock) {
            val oldestIndex = (nextIndex - size + CAPACITY) % CAPACITY
            List(size) { offset -> entries[(oldestIndex + offset) % CAPACITY]!! }
        }

        return buildString {
            append(HEADER)
            snapshot.forEach { entry ->
                append('\n')
                append(Instant.fromEpochMilliseconds(entry.timestampMillis))
                append(' ')
                append(entry.event.name)
            }
        }
    }

    private companion object {
        const val CAPACITY = 64
        const val HEADER = "History GPS diagnostics (UTC)"
    }
}

internal enum class HistoryGpsEvent {
    CONNECTED,
    RIDE_STARTED,
    RIDE_ENDED,
    DISCARDED,
    RETRY,
    LAUNCH,
    NO_PERMISSION,
    LOCATION_DISABLED,
    NO_VISIBLE_ACTIVITY,
    SERVICE_REJECTED,
    SERVICE_READY,
    SERVICE_LOST,
    PROVIDER_READY,
    PROVIDER_FAILED,
    FIRST_FIX,
    FIX_LOST,
    FIX_RESUMED,
    FIX_REJECTED,
    CLEANUP_FAILED,
    RELEASED,
}
