package ru.sodovaya.volty.presentation.history

import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import ru.sodovaya.volty.domain.history.HistoryRide

/** Clock duration for the trim sheet. Hours can exceed 24. */
internal fun historyTrimDuration(seconds: Long): String {
    val duration = seconds.coerceAtLeast(0)
    val hours = duration / 3600
    val minutes = duration / 60 % 60
    val remainder = (duration % 60).toString().padStart(2, '0')
    return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$remainder"
    else "$minutes:$remainder"
}

private val wordBreak = Regex("\\s+")

/** Matches the vehicle name and the ride's local start date. All search terms must match. */
internal fun historyRideMatches(ride: HistoryRide, query: String, vehicleNames: Map<String, String>, zone: TimeZone): Boolean {
    if (query.isBlank()) return true
    val terms = query.trim().split(wordBreak)
    val date = runCatching { Instant.fromEpochMilliseconds(ride.started.epochMillis).toLocalDateTime(zone).date }.getOrNull()
    val localDate = date?.let {
        "${it.day.toString().padStart(2, '0')}.${(it.month.ordinal + 1).toString().padStart(2, '0')}.${it.year}"
    }
    val searchable = listOfNotNull(vehicleNames[ride.vehicleId], date?.toString(), localDate)
    return terms.all { term -> searchable.any { it.contains(term, ignoreCase = true) } }
}
