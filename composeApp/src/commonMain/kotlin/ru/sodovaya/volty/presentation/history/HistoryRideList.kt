package ru.sodovaya.volty.presentation.history

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.Alignment
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import ru.sodovaya.volty.domain.history.*
import volty.composeapp.generated.resources.*
import kotlin.math.roundToInt

/**
 * Whether the card shows a retry affordance. It is offered when EITHER read failed; before this (final review M2) only a preview failure showed it, and a failed
 * duty read silently left the PWM line absent until a pull-to-refresh bumped the revision. `retryPreview` retries both.
 */
internal fun historyCardRetryVisible(rideId: String, previews: HistoryPreviewsState, cardStats: HistoryCardStatsState): Boolean =
    rideId in previews.errors || rideId in cardStats.errors

/** The part of [historyCardRetryVisible] that the preview's own retry icon does not already cover. */
internal fun historyCardStatsRetryOnly(rideId: String, previews: HistoryPreviewsState, cardStats: HistoryCardStatsState): Boolean =
    historyCardRetryVisible(rideId, previews, cardStats) && rideId !in previews.errors

/** A thumbnail is available whenever the ride has any GPS fix, including stationary fixes. */
internal fun hasPreviewRoute(segments: List<HistoryMapSegment>): Boolean = segments.any { it.fixes.isNotEmpty() }

/** Paged recorded catalog. Preview ownership stays with the caller; drawing a
 * row never starts a route/series query or allocates a native map.
 */
@Composable
fun HistoryRideList(state: HistoryCatalogState, selectedRideId: String?, onOpen: (String) -> Unit,
    onRefresh: () -> Unit, onLoadOlder: () -> Unit, modifier: Modifier = Modifier,
    vehicleNames: Map<String, String> = emptyMap(), previews: HistoryPreviewsState = HistoryPreviewsState(),
    reduceMotion: Boolean = false, onVisibleChanged: (List<String>) -> Unit = {}, onRetryPreview: (String) -> Unit = {},
    listState: LazyListState = rememberLazyListState(), previewImages: HistoryPreviewImagesState = HistoryPreviewImagesState(),
    previewRevision: Long = 0, onVisibleImagesChanged: (List<HistoryPreviewImageKey>) -> Unit = {},
    onDelete: ((HistoryRide) -> Unit)? = null, cardStats: HistoryCardStatsState = HistoryCardStatsState(),
    selection: Set<HistoryFavoriteSource>? = null, onToggleSelection: (HistoryRide) -> Unit = {},
    onStartSelection: ((HistoryRide) -> Unit)? = null) {
    val zone = TimeZone.currentSystemDefault()
    var query by remember { mutableStateOf("") }
    val visibleRides = remember(state.rides, query, vehicleNames, zone) {
        state.rides.filter { historyRideMatches(it, query, vehicleNames, zone) }
    }
    var previousQuery by remember { mutableStateOf(query) }
    LaunchedEffect(query) {
        if (previousQuery != query) {
            listState.scrollToItem(0)
            previousQuery = query
        }
    }
    val latestVisible by rememberUpdatedState(onVisibleChanged)
    val latestImages by rememberUpdatedState(onVisibleImagesChanged)
    val density = LocalDensity.current.density
    val imageHeight = (HISTORY_PREVIEW_HEIGHT_DP * density).roundToInt().coerceIn(1,512)
    val imageWidth = (imageHeight.toDouble() * HISTORY_PREVIEW_WIDTH_DP / HISTORY_PREVIEW_HEIGHT_DP).roundToInt().coerceIn(1,512)
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val primary = MaterialTheme.colorScheme.primary.toArgb(); val tertiary = MaterialTheme.colorScheme.tertiary.toArgb()
    val mapPalette = ru.sodovaya.volty.presentation.map.LocalVoltyMapPalette.current
    val renderKeys = remember(previews.previews,selectedRideId,previewRevision,imageWidth,imageHeight,dark,primary,tertiary,mapPalette) {
        previews.previews.mapNotNull { (id,data) ->
            if (!hasPreviewRoute(data.segments)) null else id to HistoryPreviewImageKey(id,previewRevision,imageWidth,imageHeight,
                dark,if (id == selectedRideId) primary else tertiary,data.segments,mapPalette = mapPalette)
        }.toMap()
    }
    val rideKeys = remember(visibleRides) { visibleRides.associateBy { "ride:${it.id}" } }
    LaunchedEffect(listState, rideKeys) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String } }.distinctUntilChanged().collect { keys ->
            latestVisible(keys.mapNotNull { rideKeys[it]?.id }.take(20))
        }
    }
    LaunchedEffect(listState, rideKeys, renderKeys) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String } }.distinctUntilChanged().collect { keys ->
            latestImages(keys.mapNotNull { rideKeys[it]?.id?.let(renderKeys::get) }.take(20))
        }
    }
    DisposableEffect(Unit) { onDispose { latestVisible(emptyList()); latestImages(emptyList()) } }
    val refresh: @Composable () -> Unit = {
        IconButton(onClick = onRefresh, enabled = !state.refreshing && !state.loadingOlder) {
            Icon(Icons.Default.Refresh, stringResource(Res.string.history_refresh))
        }
    }
    Column(modifier) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = query, onValueChange = { query = it }, modifier = Modifier.weight(1f),
            label = { Text(stringResource(Res.string.history_ux_search)) }, singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = if (query.isNotEmpty()) ({
                IconButton(onClick = { query = "" }) {
                    Icon(Icons.Default.Close, stringResource(Res.string.history_ux_clear_search))
                }
            }) else null,
        )
        if (selection == null) refresh()
    }
    LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.refreshing) item("loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (state.loaded && state.rides.isEmpty() && state.error == null) item("empty") {
            Text(stringResource(Res.string.history_empty), Modifier.padding(16.dp))
        }
        if (state.loaded && state.rides.isNotEmpty() && visibleRides.isEmpty()) item("no-matches") {
            Text(stringResource(Res.string.history_ux_no_matches), Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        itemsIndexed(visibleRides, key = { _, ride -> "ride:${ride.id}" }) { index, ride ->
            val selectable = canRequestRideDeletion(ride)
            val checked = selection?.contains(ride.favoriteSource())?.takeIf { selectable }
            val start = remember(ride.started.epochMillis, zone) { ride.localStart(zone) }
            val previous = visibleRides.getOrNull(index - 1)
            val groupStart = previous == null || previous.vehicleId != ride.vehicleId ||
                previous.localStart(zone)?.date != start?.date
            val date = start?.date?.toString() ?: stringResource(Res.string.history_date_unknown)
            val time = start?.let { "${it.hour.toString().padStart(2, '0')}:${it.minute.toString().padStart(2, '0')}" }
            val vehicle = vehicleNames[ride.vehicleId] ?: stringResource(Res.string.history_ride_title)
            val duration = historyRideDurationMillis(ride)?.let {
                val seconds = it / 1000
                val remaining = stringResource(Res.string.settings_seconds, (seconds % 60).toInt())
                when {
                    seconds < 60 -> remaining
                    seconds < 3600 -> stringResource(Res.string.history_duration_minutes, (seconds / 60).toInt()) + " " + remaining
                    else -> stringResource(Res.string.history_duration_hours, (seconds / 3600).toInt(), (seconds / 60 % 60).toInt()) + " " + remaining
                }
            }
            val status = stringResource(when (ride.status) {
                HistoryRideStatus.RECORDING -> Res.string.history_recording
                HistoryRideStatus.LEGACY -> Res.string.history_legacy
                HistoryRideStatus.INTERRUPTED -> Res.string.history_interrupted
                HistoryRideStatus.COMPLETED -> Res.string.history_completed
            })
            if (groupStart) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("$date  ·  $vehicle", Modifier.weight(1f).padding(start = 4.dp, top = 6.dp, bottom = 10.dp),
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HistoryRideCard(HistoryRideCardText(listOfNotNull(time ?: date, duration).joinToString("  ·  "),
                status, null,
                cardStats.stats[ride.id]?.maxDuty?.let { stringResource(Res.string.history_card_max_duty, historyCardMark(it) + it.text()) }),
                previews.previews[ride.id]?.segments.orEmpty(), checked ?: (selection == null && ride.id == selectedRideId),
                { if (selection == null) onOpen(ride.id) else if (selectable) onToggleSelection(ride) },
                if (reduceMotion) Modifier else Modifier.animateItem(), previewLoading = ride.id in previews.loading,
                previewPartial = previews.previews[ride.id]?.partial == true, previewError = ride.id in previews.errors, statsError = historyCardStatsRetryOnly(ride.id, previews, cardStats),
                onRetry = { onRetryPreview(ride.id) }, image = previewImages.images[ride.id]?.takeIf {
                    renderKeys[ride.id] != null && previewImages.renderKeys[ride.id] == renderKeys[ride.id]
                }, onDelete = onDelete?.takeIf { selection == null && selectable }?.let { action -> { action(ride) } },
                enabled = selection == null || selectable, checked = checked,
                onToggleSelection = { onToggleSelection(ride) },
                onLongClick = onStartSelection?.takeIf { selection == null && selectable }?.let { select -> { select(ride) } })
        }
        if (state.error != null) item("error") {
            Text(stringResource(Res.string.history_load_error), color = MaterialTheme.colorScheme.error)
        }
        if (state.hasMore) item("older") {
            TextButton(onClick = onLoadOlder, enabled = !state.refreshing && !state.loadingOlder) {
                Text(stringResource(Res.string.history_load_older))
            }
        }
        if (state.loadingOlder) item("loading-older") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (state.truncated && !state.hasMore) item("partial") {
            Text(stringResource(Res.string.history_catalog_partial), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (previewImages.images.isNotEmpty()) HistoryPreviewAttribution()
    }
}

private fun HistoryRide.localStart(zone: TimeZone) = runCatching {
    Instant.fromEpochMilliseconds(started.epochMillis).toLocalDateTime(zone)
}.getOrNull()

internal fun canRequestRideDeletion(ride: HistoryRide): Boolean =
    ride.status == HistoryRideStatus.LEGACY || (ride.status != HistoryRideStatus.RECORDING && ride.ended != null)
