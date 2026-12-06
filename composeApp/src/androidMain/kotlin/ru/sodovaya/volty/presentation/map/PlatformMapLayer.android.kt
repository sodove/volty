package ru.sodovaya.volty.presentation.map

import android.view.View
import android.content.Context
import android.graphics.Color
import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.koin.compose.koinInject
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.textAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.sources.GeoJsonSource
import ru.sodovaya.volty.data.navigation.offline.AndroidDefaultNetwork
import ru.sodovaya.volty.data.navigation.offline.AndroidOfflineNetworkStatus
import ru.sodovaya.volty.domain.location.RideLocationFix
import ru.sodovaya.volty.domain.navigation.GeoCoordinate
import ru.sodovaya.volty.domain.navigation.offline.OfflineMapPackKey
import ru.sodovaya.volty.domain.navigation.offline.OfflineMapPackManager
import ru.sodovaya.volty.domain.navigation.offline.OfflineMapPackState
import ru.sodovaya.volty.domain.navigation.region.OfflineNetworkAvailability
import ru.sodovaya.volty.presentation.nearby.ParticipantMarker
import ru.sodovaya.volty.presentation.history.HistoryMapScene
import ru.sodovaya.volty.presentation.history.HISTORY_MAP_LOW_ARGB
import ru.sodovaya.volty.presentation.history.HISTORY_MAP_HIGH_ARGB
import ru.sodovaya.volty.presentation.history.HISTORY_MAP_MAX_COLOR_STROKES
import ru.sodovaya.volty.domain.history.HistoryGpsFix
import kotlin.coroutines.resume
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val TRAIL_SOURCE_ID = "volty-trail-source"
private const val TRAIL_LAYER_ID = "volty-trail-layer"
private const val TRAIL_CASING_LAYER_ID = "volty-trail-casing-layer"
private const val OWN_SOURCE_ID = "volty-own-source"
private const val OWN_LAYER_ID = "volty-own-layer"
private const val GROUP_SOURCE_ID = "volty-group-source"
private const val GROUP_LAYER_ID = "volty-group-layer"
private const val GROUP_LABEL_LAYER_ID = "volty-group-label-layer"
private const val INACTIVE_ROUTE_SOURCE_ID = "volty-route-inactive-source"
private const val INACTIVE_ROUTE_LAYER_ID = "volty-route-inactive-layer"
private const val SELECTED_ROUTE_SOURCE_ID = "volty-route-selected-source"
private const val SELECTED_ROUTE_LAYER_ID = "volty-route-selected-layer"
private const val COMPLETED_ROUTE_SOURCE_ID = "volty-route-completed-source"
private const val COMPLETED_ROUTE_LAYER_ID = "volty-route-completed-layer"
private const val DESTINATION_SOURCE_ID = "volty-destination-source"
private const val DESTINATION_LAYER_ID = "volty-destination-layer"
private const val HISTORY_ROUTE_SOURCE_ID = "volty-history-route-source"
private const val HISTORY_ROUTE_LAYER_ID = "volty-history-route-layer"
private const val HISTORY_COLOR_SOURCE_ID = "volty-history-color-source"
private const val HISTORY_COLOR_LAYER_ID = "volty-history-color-layer"
private const val HISTORY_POINTS_SOURCE_ID = "volty-history-points-source"
private const val HISTORY_POINTS_LAYER_ID = "volty-history-points-layer"
private const val HISTORY_CURSOR_SOURCE_ID = "volty-history-cursor-source"
private const val HISTORY_CURSOR_LAYER_ID = "volty-history-cursor-layer"
private const val MAX_TRAIL_POINTS = 240
private const val MAP_STYLE_LOG_TAG = "VoltyMapStyle"

/** Keeps the native GL surface and its loaded style alive between tab changes. */
private object MapViewCache {
    private val views = mutableMapOf<String, MapView>()
    private data class BundledStyle(val remoteUrl: String, val style: Style)
    private val bundledStyles = mutableMapOf<String, BundledStyle>()

    fun matchesStyle(key: String, style: Style, url: String): Boolean =
        style.uri == url || bundledStyles[key]?.let { it.remoteUrl == url && it.style === style } == true

    fun rememberStyle(key: String, style: Style, url: String) {
        if (style.uri == url) bundledStyles.remove(key)
        else bundledStyles[key] = BundledStyle(url, style)
    }

    fun obtain(key: String, context: Context, loadColor: Int): MapView = synchronized(this) {
        views[key] ?: run {
            MapLibre.getInstance(context.applicationContext)
            MapView(
                context,
                // The load colour is the MapView foreground until its first
                // rendered frame. Built without attributes it is 0 (transparent,
                // read from the 13.0.2 bytecode), which already showed the themed
                // box behind; it is set explicitly so a library default can
                // never put an off-theme frame on screen.
                MapLibreMapOptions()
                    .textureMode(rideMapTextureModeRequiredForMapCapture)
                    .foregroundLoadColor(loadColor),
            ).also { view ->
                view.onCreate(null)
                views[key] = view
            }
        }
    }
}

@Composable
actual fun PlatformRideMapLayer(
    scene: NavigationMapScene,
    darkTheme: Boolean,
    onCameraGesture: (Long) -> Unit,
    modifier: Modifier,
    onCameraGestureEnd: (Long) -> Unit,
    onHistoryMediaClick: (String) -> Unit,
    showAttribution: Boolean,
    active: Boolean,
    historyCoverKey: HistoryMapCoverKey?,
) {
    AndroidMapLibreView(
        cacheKey = "ride",
        darkTheme = darkTheme,
        scene = scene,
        onCameraGesture = onCameraGesture,
        onCameraGestureEnd = onCameraGestureEnd,
        onHistoryMediaClick = onHistoryMediaClick,
        showAttribution = showAttribution,
        active = active,
        historyCoverKey = historyCoverKey,
        modifier = modifier,
    )
}

/** Compatibility adapter for the pre-retention root host; it renders remote markers only. */
@Composable
actual fun PlatformRideMapLayer(
    darkTheme: Boolean,
    markers: List<ParticipantMarker>,
    requestLocationPermission: Boolean,
    vehicleSpeedKmh: Float?,
    recenterRequest: Long,
    // Retraction: the ignored `onGpsSpeedKmhChanged` parameter went with the expect declaration's (2026-11-04).
    modifier: Modifier,
) {
    AndroidMapLibreView(
        cacheKey = "ride",
        darkTheme = darkTheme,
        scene = NavigationMapScene(
            ownFix = null,
            trail = emptyList(),
            participantMarkers = markers,
            routes = emptyList(),
            destination = null,
            followState = RideMapFollowState(),
            cameraRequest = null,
        ),
        onCameraGesture = {},
        modifier = modifier,
    )
}

@Composable
private fun AndroidMapLibreView(
    cacheKey: String,
    darkTheme: Boolean,
    scene: NavigationMapScene,
    onCameraGesture: (Long) -> Unit,
    modifier: Modifier,
    onCameraGestureEnd: (Long) -> Unit = {},
    onHistoryMediaClick: (String) -> Unit = {},
    showAttribution: Boolean = true,
    active: Boolean = true,
    historyCoverKey: HistoryMapCoverKey? = null,
) {
    val context = LocalContext.current
    val palette = LocalVoltyMapPalette.current
    val latestPalette = rememberUpdatedState(palette)
    val latestDarkTheme = rememberUpdatedState(darkTheme)
    val styleThemer = remember(context) { MapThemeStyleApplier(context.applicationContext) }
    val lifecycleOwner = LocalLifecycleOwner.current
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var loadedStyle by remember(cacheKey) { mutableStateOf<Style?>(null) }
    val styleReady = loadedStyle != null
    var lastCameraRequest by remember(cacheKey) { mutableStateOf<MapCameraRequest?>(null) }
    var historyFitRendered by remember(historyCoverKey, darkTheme) {
        mutableStateOf(false)
    }
    val latestScene = rememberUpdatedState(scene)
    val latestGestureCallback = rememberUpdatedState(onCameraGesture)
    val latestGestureEndCallback = rememberUpdatedState(onCameraGestureEnd)
    val latestMediaCallback = rememberUpdatedState(onHistoryMediaClick)
    val motionEstimator = remember(cacheKey) { RideMapMotionEstimator() }
    val cameraSmoother = remember(cacheKey) { RideMapCameraSmoother() }
    val hazeState = rememberHazeState()
    val mapView = remember(context, cacheKey) { MapViewCache.obtain(cacheKey, context, palette.background) }
    val offlineMapPacks: OfflineMapPackManager = koinInject()
    val network: AndroidOfflineNetworkStatus = koinInject()
    var mapLoadFinished by remember(mapView) { mutableStateOf(false) }
    var mapRendering by remember(mapView) { mutableStateOf(false) }

    DisposableEffect(hazeState) {
        publishMapHazeState(hazeState)
        onDispose { publishMapHazeState(null) }
    }

    DisposableEffect(mapView) {
        val loaded = MapView.OnDidFinishLoadingMapListener { mapLoadFinished = true }
        val failed = MapView.OnDidFailLoadingMapListener { mapLoadFinished = false }
        mapView.addOnDidFinishLoadingMapListener(loaded)
        mapView.addOnDidFailLoadingMapListener(failed)
        onDispose {
            mapView.removeOnDidFinishLoadingMapListener(loaded)
            mapView.removeOnDidFailLoadingMapListener(failed)
        }
    }

    LaunchedEffect(map, darkTheme, offlineMapPacks, network) {
        val readyMap = map ?: return@LaunchedEffect
        val targetStyleUrl = MapRenderSourcePolicy.styleUrl(darkTheme)
        val proxyStyleUrl = MapRenderSourcePolicy.proxyStyleUrl(darkTheme)
        fun online() = network.current() != OfflineNetworkAvailability.OFFLINE
        val cachedStyle = readyMap.style?.takeIf { style ->
            style.isFullyLoaded && if (style.uri == proxyStyleUrl) online()
            else MapViewCache.matchesStyle(cacheKey, style, targetStyleUrl)
        }
        fun readyPacks(packs: Map<OfflineMapPackKey, OfflineMapPackState>): Set<OfflineMapPackKey> =
            packs.filter { (key, state) ->
                key.ofmStyleUrl == targetStyleUrl && state == OfflineMapPackState.Ready
            }.keys

        var knownReady = readyPacks(offlineMapPacks.states.value)
        var initializeCamera = cachedStyle == null
        var styleRequest: Job? = null
        var usingProxy = cachedStyle?.uri == proxyStyleUrl

        fun needsRecovery(): Boolean = !mapLoadFinished || loadedStyle?.uri != targetStyleUrl

        suspend fun loadStyle(builder: Style.Builder) {
            loadedStyle = null
            mapLoadFinished = false
            val style = readyMap.awaitStyle(builder)
            if (darkTheme != latestDarkTheme.value) return
            LegacyBuildingLayer.add(style)
            configureStyle(style, darkTheme)
            styleThemer.apply(style, latestPalette.value, darkTheme)
            applyOverlayTheme(style, latestPalette.value)
            if (initializeCamera) {
                initializeCamera = false
                lastCameraRequest = null
                if (defaultRideMapCameraPolicy.appliesWithoutTarget) {
                    readyMap.moveCamera(
                        CameraUpdateFactory.newCameraPosition(
                            CameraPosition.Builder(readyMap.cameraPosition)
                                .tilt(defaultRideMapCameraPolicy.tiltDegrees)
                                .build(),
                        ),
                    )
                }
            }
            if (!usingProxy) MapViewCache.rememberStyle(cacheKey, style, targetStyleUrl)
            loadedStyle = style
        }

        fun requestStyle() {
            styleRequest?.cancel()
            usingProxy = false
            styleRequest = launch {
                loadMapStyleWithFallback(
                    remote = {
                        loadStyle(Style.Builder().fromUri(targetStyleUrl))
                        // A cached JSON can be ready while the initial online tiles still time out.
                        if (mapRendering && online()) {
                            snapshotFlow { mapLoadFinished || !mapRendering }.first { it }
                        }
                    },
                    proxy = {
                        if (!mapRendering || !online()) null
                        else {
                            usingProxy = true
                            Log.i(MAP_STYLE_LOG_TAG, "Direct map timed out, retrying through Volty")
                            loadStyle(Style.Builder().fromUri(proxyStyleUrl))
                        }
                    },
                    bundled = {
                        usingProxy = false
                        Log.i(MAP_STYLE_LOG_TAG, "Map style timed out, using bundled style")
                        loadStyle(styleThemer.bundledStyle(darkTheme))
                    },
                )
            }
        }

        if (cachedStyle == null) {
            requestStyle()
        } else {
            styleThemer.apply(cachedStyle, latestPalette.value, darkTheme)
            applyOverlayTheme(cachedStyle, latestPalette.value)
            loadedStyle = cachedStyle
        }

        launch {
            var previous: AndroidDefaultNetwork? = null
            network.defaultNetworks.collect { current ->
                val retry = current.becameUsableAfter(previous)
                previous = current
                if (usingProxy && current.availability == OfflineNetworkAvailability.OFFLINE) {
                    // Downloads are keyed by the direct OFM URLs.
                    Log.i(MAP_STYLE_LOG_TAG, "Default network lost, returning to direct OFM cache")
                    requestStyle()
                } else if (retry && needsRecovery()) {
                    Log.i(MAP_STYLE_LOG_TAG, "Default network changed, retrying map style")
                    requestStyle()
                }
            }
        }

        offlineMapPacks.states.map(::readyPacks).distinctUntilChanged().collect { ready ->
            val added = ready.any { it !in knownReady }
            knownReady = ready
            if (added && needsRecovery()) requestStyle()
        }
    }

    LaunchedEffect(loadedStyle, palette) {
        loadedStyle?.let { style ->
            styleThemer.apply(style, palette, darkTheme)
            applyOverlayTheme(style, palette)
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { readyMap ->
            map = readyMap
            readyMap.uiSettings.isCompassEnabled = false
            readyMap.uiSettings.isLogoEnabled = false
            readyMap.uiSettings.isAttributionEnabled = false
        }
    }

    // Rendering runs only while the activity is started AND the map is wanted.
    // A paused MapView keeps its style, tiles and camera, so resuming does not
    // reload anything. Retraction: an earlier revision followed the activity
    // lifecycle alone, so a hidden (alpha 0) map kept drawing every update,
    // and it was never stopped when this composable left the composition.
    DisposableEffect(lifecycleOwner, mapView, active) {
        var started = false
        fun reconcile() {
            val wanted = active && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (wanted && !started) {
                mapView.visibility = View.VISIBLE
                mapView.onStart()
                started = true
                mapRendering = true
            } else if (!wanted && started) {
                mapRendering = false
                mapView.onStop()
                mapView.visibility = View.INVISIBLE
                started = false
            }
        }
        val observer = LifecycleEventObserver { _, _ -> reconcile() }
        lifecycleOwner.lifecycle.addObserver(observer)
        reconcile()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapRendering = false
            if (started) {
                mapView.onStop()
                mapView.visibility = View.INVISIBLE
            }
        }
    }

    DisposableEffect(map) {
        val readyMap = map ?: return@DisposableEffect onDispose { }
        // A gesture starts at REASON_API_GESTURE and ends when the camera next goes idle (finger up, any fling settled).
        // Whether MapLibre fires idle exactly then, also after a fling, is device behaviour no unit test can pin.
        var gestureActive = false
        val listener = MapLibreMap.OnCameraMoveStartedListener { reason ->
            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                gestureActive = true
                latestGestureCallback.value(SystemClock.elapsedRealtime())
            }
        }
        val idleListener = MapLibreMap.OnCameraIdleListener {
            if (gestureActive) {
                gestureActive = false
                latestGestureEndCallback.value(SystemClock.elapsedRealtime())
            }
        }
        readyMap.addOnCameraMoveStartedListener(listener)
        readyMap.addOnCameraIdleListener(idleListener)
        onDispose {
            readyMap.removeOnCameraMoveStartedListener(listener)
            readyMap.removeOnCameraIdleListener(idleListener)
        }
    }

    DisposableEffect(map) {
        val readyMap = map ?: return@DisposableEffect onDispose { }
        val listener = MapLibreMap.OnMapClickListener { coordinate ->
            val current = latestScene.value.history
            if (current == null || current.mediaFixes.isEmpty()) false else {
                val screen = readyMap.projection.toScreenLocation(coordinate)
                val radius = 24f * context.resources.displayMetrics.density
                val id = readyMap.queryRenderedFeatures(android.graphics.RectF(screen.x - radius, screen.y - radius,
                    screen.x + radius, screen.y + radius), HISTORY_POINTS_LAYER_ID)
                    .firstOrNull { it.hasProperty("mediaId") && it.getStringProperty("mediaId") in current.mediaFixes }
                    ?.getStringProperty("mediaId")
                if (id == null) false else { latestMediaCallback.value(id); true }
            }
        }
        readyMap.addOnMapClickListener(listener)
        onDispose { readyMap.removeOnMapClickListener(listener) }
    }

    LaunchedEffect(map, loadedStyle, latestScene.value.cameraRequest, historyCoverKey, darkTheme) {
        val readyMap = map ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        val request = latestScene.value.cameraRequest ?: return@LaunchedEffect
        val coldHistoryFit = historyCoverKey != null && !historyFitRendered && request is MapCameraRequest.FitHistory
        if (!coldHistoryFit && sameMapCameraCommand(lastCameraRequest, request)) return@LaunchedEffect
        if (!mapCameraRequestApplies(latestScene.value, request)) return@LaunchedEffect
        if (request is MapCameraRequest.FitAlternatives || request is MapCameraRequest.FitParticipants || request is MapCameraRequest.FitHistory) {
            var frames = 0
            while ((readyMap.width <= 0 || readyMap.height <= 0) && frames < 120) {
                withFrameNanos { }
                frames += 1
            }
            if (readyMap.width <= 0 || readyMap.height <= 0) return@LaunchedEffect
        }
        // A frame wait may outlive the scene that issued this command.
        if (latestScene.value.cameraRequest != request || !mapCameraRequestApplies(latestScene.value, request)) return@LaunchedEffect
        when (request) {
            is MapCameraRequest.FitHistory -> {
                val history = checkNotNull(latestScene.value.history)
                if (coldHistoryFit) {
                    // The initial history viewport has no live camera to animate from.
                    // Keep drawing under the cover until the fitted map has a frame.
                    historyFitRendered = mapView.awaitFittedHistoryFrame(readyMap) {
                        updateHistoryRouteGeoJson(readyMap, history)
                        fitHistory(readyMap, history, request.copy(reduceMotion = true))
                    }
                } else {
                    fitHistory(readyMap, history, request)
                }
            }
            is MapCameraRequest.FitAlternatives -> fitAlternatives(readyMap, request.points)
            is MapCameraRequest.FitParticipants -> fitAlternatives(readyMap, request.points)
            is MapCameraRequest.Recenter -> recenter(readyMap, request.fix)
            is MapCameraRequest.FollowFix -> Unit
        }
        lastCameraRequest = request
    }

    LaunchedEffect(map, loadedStyle, latestScene.value.history != null) {
        val readyMap = map ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        if (latestScene.value.history != null) {
            updateOwnGeoJson(readyMap, null)
            updateTrailGeoJson(readyMap, emptyList(), System.currentTimeMillis())
            return@LaunchedEffect // Recorded fixes never enter the live motion predictor.
        }
        var lastFrameNanos = Long.MIN_VALUE
        var lastFixKey: FixRenderKey? = null
        var lastTrail: List<NavigationTrailPoint>? = null
        while (isActive) {
            val frameNanos = withFrameNanos { it }
            val previousFrameNanos = lastFrameNanos
            if (previousFrameNanos != Long.MIN_VALUE &&
                frameNanos - previousFrameNanos < defaultRideMapLocationUpdatePolicy.renderIntervalMillis * 1_000_000L
            ) continue
            lastFrameNanos = frameNanos

            val current = latestScene.value
            val raw = current.ownFix
            val fixKey = raw?.let { FixRenderKey(it.capturedAtEpochMillis, it.coordinate) }
            if (fixKey != null && fixKey != lastFixKey) {
                motionEstimator.accept(raw.toMapMotionFix())
                lastFixKey = fixKey
            }
            if (current.trail != lastTrail) {
                updateTrailGeoJson(readyMap, current.trail, System.currentTimeMillis())
                lastTrail = current.trail.toList()
            }

            val nowMillis = System.currentTimeMillis()
            val estimate = motionEstimator.estimate(nowMillis)
            val predicted = estimate?.coordinate ?: raw?.coordinate?.let {
                RideMapPredictedCoordinate(it.latitude, it.longitude)
            }
            updateOwnGeoJson(readyMap, predicted)
            if (current.followState.mode == RideMapFollowMode.FOLLOWING && predicted != null) {
                val currentCamera = readyMap.cameraPosition
                val speedKmh = estimate?.speedMetersPerSecond?.times(3.6f) ?: 0f
                val cameraFrame = cameraSmoother.advance(
                    targetZoom = clampRideMapCameraZoom(
                        rideMapZoomForSpeed(speedKmh, fallbackZoom = currentCamera.zoom),
                    ),
                    targetBearingDegrees = rideMapBearingDegrees(
                        gpsBearingDegrees = estimate?.bearingDegrees,
                        speedKmh = speedKmh,
                        fallbackDegrees = currentCamera.bearing,
                    ),
                    targetCenter = predicted,
                    deltaMillis = if (previousFrameNanos == Long.MIN_VALUE) 0L
                    else ((frameNanos - previousFrameNanos) / 1_000_000L).coerceAtMost(250L),
                )
                readyMap.moveCamera(
                    CameraUpdateFactory.newCameraPosition(
                        CameraPosition.Builder(readyMap.cameraPosition)
                            .target(cameraFrame.center?.let { LatLng(it.latitude, it.longitude) })
                            .zoom(cameraFrame.zoom)
                            .tilt(defaultRideMapCameraPolicy.tiltDegrees)
                            .bearing(cameraFrame.bearingDegrees)
                            .build(),
                    ),
                )
            } else {
                val camera = readyMap.cameraPosition
                cameraSmoother.reset(
                    RideMapCameraFrame(
                        zoom = camera.zoom,
                        bearingDegrees = camera.bearing,
                        center = camera.target?.let { RideMapPredictedCoordinate(it.latitude, it.longitude) },
                    ),
                )
            }
        }
    }

    LaunchedEffect(map, loadedStyle, latestScene.value.routes, latestScene.value.destination, latestScene.value.history != null) {
        val readyMap = map ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        val current = latestScene.value
        updateRouteGeoJson(readyMap, if (current.history == null) current.routes else emptyList())
        updateDestinationGeoJson(readyMap, if (current.history == null) current.destination else null)
    }

    LaunchedEffect(map, loadedStyle, latestScene.value.participantMarkers, latestScene.value.history != null) {
        val readyMap = map ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect
        updateMarkerGeoJson(readyMap, if (latestScene.value.history == null) latestScene.value.participantMarkers else emptyList())
    }

    LaunchedEffect(map, loadedStyle, latestScene.value.history?.segments) {
        val readyMap = map ?: return@LaunchedEffect
        if (styleReady) updateHistoryRouteGeoJson(readyMap, latestScene.value.history)
    }
    LaunchedEffect(map, loadedStyle, latestScene.value.history?.coloring) {
        val readyMap = map ?: return@LaunchedEffect
        if (styleReady) updateHistoryColorGeoJson(readyMap, latestScene.value.history)
    }
    LaunchedEffect(map, loadedStyle, latestScene.value.history?.startFix, latestScene.value.history?.endFix, latestScene.value.history?.gapFixes,
        latestScene.value.history?.mediaFixes) {
        val readyMap = map ?: return@LaunchedEffect
        if (styleReady) updateHistoryAnchorsGeoJson(readyMap, latestScene.value.history)
    }
    LaunchedEffect(map, styleReady, latestScene.value.history?.selectedFix) {
        val readyMap = map ?: return@LaunchedEffect
        if (styleReady) readyMap.style?.getSourceAs<GeoJsonSource>(HISTORY_CURSOR_SOURCE_ID)?.setGeoJson(
            FeatureCollection.fromFeatures(listOfNotNull(latestScene.value.history?.selectedFix?.let {
                Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat))
            })))
    }

    Box(modifier = modifier.background(ComposeColor(palette.background))) {
        AndroidView(
            // The map is retained across root destinations.  AndroidView's
            // holder always attaches the factory result to a new parent, so a
            // retained MapView must be detached from a stale holder first
            // (for example after Activity recreation).  Without this the
            // platform throws "The specified child already has a parent".
            factory = {
                (mapView.parent as? ViewGroup)?.removeView(mapView)
                mapView
            },
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(state = hazeState, zIndex = 0f),
        )
        if (scene.history == null) MapTopBottomBlur(hazeState, Modifier.fillMaxSize())
        if (historyCoverKey != null) {
            key(historyCoverKey, darkTheme) {
                val coverAlpha by animateFloatAsState(
                    targetValue = if (historyFitRendered) 0f else 1f,
                    animationSpec = tween(RIDE_MAP_FADE_MILLIS),
                    label = "historyMapCover",
                )
                Box(Modifier.matchParentSize().alpha(coverAlpha).background(ComposeColor(palette.background)))
            }
        }
        if (showAttribution) MapAttributionCorner(
            darkTheme = darkTheme,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 4.dp, bottom = 2.dp),
        )
    }
}

private data class FixRenderKey(
    val timestamp: Long,
    val coordinate: GeoCoordinate,
)

private fun RideLocationFix.toMapMotionFix() = RideMapMotionFix(
    latitude = coordinate.latitude,
    longitude = coordinate.longitude,
    timestampMillis = capturedAtEpochMillis,
    accuracyMeters = accuracyMeters.toFloat(),
    speedMetersPerSecond = speedMetersPerSecond?.toFloat(),
    bearingDegrees = bearingDegrees?.toFloat(),
)

private fun fitAlternatives(map: MapLibreMap, points: List<GeoCoordinate>) {
    val latLngs = points.map { LatLng(it.latitude, it.longitude) }
    if (latLngs.isEmpty()) return
    if (latLngs.size == 1) {
        map.moveCamera(
            CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder(map.cameraPosition)
                    .target(latLngs.single())
                    .zoom(15.0)
                    .tilt(0.0)
                    .bearing(0.0)
                    .build(),
            ),
        )
        return
    }
    val boundsBuilder = LatLngBounds.Builder()
    latLngs.forEach(boundsBuilder::include)
    val bounds = boundsBuilder.build()
    // Keep the preview in the unobstructed map band: the HUD and the route card
    // occupy the top and bottom edges of the native map view. Flattening the
    // camera also prevents the retained ride tilt from projecting a long route
    // underneath the dashboard chrome.
    val padding = RoutePreviewCameraPolicy.paddingFor(map.width.toInt(), map.height.toInt())
    map.moveCamera(
        CameraUpdateFactory.newLatLngBounds(
            bounds,
            0.0,
            0.0,
            padding.left,
            padding.top,
            padding.right,
            padding.bottom,
        ),
    )
    map.moveCamera(
        CameraUpdateFactory.newCameraPosition(
            CameraPosition.Builder(map.cameraPosition)
                .tilt(0.0)
                .bearing(0.0)
                .build(),
        ),
    )
}

private fun recenter(map: MapLibreMap, fix: RideLocationFix) {
    map.animateCamera(
        CameraUpdateFactory.newLatLngZoom(
            LatLng(fix.coordinate.latitude, fix.coordinate.longitude),
            map.cameraPosition.zoom.coerceAtLeast(15.0),
        ),
    )
}

private suspend fun MapLibreMap.awaitStyle(builder: Style.Builder): Style = suspendCancellableCoroutine { continuation ->
    setStyle(builder) { style ->
        if (continuation.isActive) continuation.resume(style)
    }
}

private suspend fun MapView.awaitFittedHistoryFrame(map: MapLibreMap, fit: () -> Boolean): Boolean = coroutineScope {
    if (!fit()) return@coroutineScope false
    var listener: MapView.OnDidFinishRenderingFrameListener? = null
    var fallback: Job? = null
    try {
        suspendCancellableCoroutine<Boolean> { continuation ->
            var firstFrame = true
            var allowMissingTiles = false
            val callback = MapView.OnDidFinishRenderingFrameListener { fullyRendered, _, _ ->
                if (firstFrame) {
                    // A render may already have been in flight when the camera moved.
                    firstFrame = false
                    map.triggerRepaint()
                } else if ((fullyRendered || allowMissingTiles) && continuation.isActive) {
                    continuation.resume(true)
                }
            }
            listener = callback
            addOnDidFinishRenderingFrameListener(callback)
            map.triggerRepaint()
            fallback = launch {
                // Missing tiles must not keep a positioned offline route covered.
                // Still wait for a frame, even if rendering is paused in the background.
                delay(1_500L)
                allowMissingTiles = true
                map.triggerRepaint()
            }
        }
    } finally {
        fallback?.cancel()
        listener?.let(::removeOnDidFinishRenderingFrameListener)
    }
}

private fun fitHistory(map: MapLibreMap, scene: HistoryMapScene, request: MapCameraRequest.FitHistory): Boolean {
    val padding = historyFitPadding(map.width.toInt(), map.height.toInt(), request.insets) ?: return false
    val points = scene.segments.flatMap { it.fixes }.map { LatLng(it.lat, it.lon) }.distinct()
    if (points.isEmpty()) return false
    val update = if (points.size == 1) CameraUpdateFactory.newCameraPosition(
        CameraPosition.Builder(map.cameraPosition).target(points.single()).zoom(15.0).tilt(0.0).bearing(0.0).build())
    else {
        val bounds = LatLngBounds.Builder().also { builder -> points.forEach(builder::include) }.build()
        CameraUpdateFactory.newLatLngBounds(bounds, 0.0, 0.0, padding.left, padding.top, padding.right, padding.bottom)
    }
    if (request.reduceMotion) map.moveCamera(update) else map.animateCamera(update)
    return true
}

@Composable
private fun MapTopBottomBlur(hazeState: HazeState, modifier: Modifier = Modifier) {
    Box(modifier = modifier) {
        MapBlurBand(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .fillMaxHeight(MAP_TOP_BLUR_BAND_FRACTION)
                .hazeEffect(state = hazeState) {
                    blurRadius = 24.dp
                    inputScale = HazeInputScale.Auto
                    noiseFactor = 0f
                    mask = Brush.verticalGradient(
                        listOf(ComposeColor.White, ComposeColor.White, ComposeColor.Transparent),
                    )
                },
        )
        MapBlurBand(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(MAP_BOTTOM_BLUR_BAND_FRACTION)
                .hazeEffect(state = hazeState) {
                    blurRadius = 24.dp
                    inputScale = HazeInputScale.Auto
                    noiseFactor = 0f
                    mask = Brush.verticalGradient(
                        listOf(ComposeColor.Transparent, ComposeColor.White, ComposeColor.White),
                    )
                },
        )
    }
}

private const val MAP_TOP_BLUR_BAND_FRACTION = 0.30f
private const val MAP_BOTTOM_BLUR_BAND_FRACTION = 0.40f

@Composable
private fun MapBlurBand(modifier: Modifier) {
    Box(modifier = modifier)
}

private fun applyOverlayTheme(style: Style, palette: MapThemePalette) {
    mapOf(
        HISTORY_ROUTE_LAYER_ID to palette.routeInactive,
        INACTIVE_ROUTE_LAYER_ID to palette.routeInactive,
        SELECTED_ROUTE_LAYER_ID to palette.accent,
    ).forEach { (id, color) -> style.getLayerAs<LineLayer>(id)?.setProperties(lineColor(color)) }
    listOf(OWN_LAYER_ID, HISTORY_CURSOR_LAYER_ID).forEach { id ->
        style.getLayerAs<CircleLayer>(id)?.setProperties(circleColor(palette.accent), circleStrokeColor(palette.halo))
    }
    // The trail core keeps its own vivid colour in both themes (it used to be recoloured to the
    // pale accentSecondary, tone 72 at chroma 20, which is why it looked half dead); only the
    // casing follows the map, so it is always the contrasting edge: near-black on dark, white on light.
    style.getLayerAs<LineLayer>(TRAIL_CASING_LAYER_ID)?.setProperties(lineColor(palette.halo))
    style.getLayerAs<SymbolLayer>(GROUP_LABEL_LAYER_ID)?.setProperties(textColor(palette.text), textHaloColor(palette.halo))
}

private fun configureStyle(style: Style, darkTheme: Boolean) {
    // Full neutral geometry remains underneath the bounded earned-value overlay.
    addLineSourceAndLayer(style, HISTORY_ROUTE_SOURCE_ID, HISTORY_ROUTE_LAYER_ID, "#94A8B8", 5f, 0.95f)
    if (style.getSource(HISTORY_COLOR_SOURCE_ID) == null) style.addSource(GeoJsonSource(HISTORY_COLOR_SOURCE_ID, emptyFeatureCollection()))
    if (style.getLayer(HISTORY_COLOR_LAYER_ID) == null) style.addLayer(
        LineLayer(HISTORY_COLOR_LAYER_ID, HISTORY_COLOR_SOURCE_ID).withProperties(
            lineColor(Expression.interpolate(Expression.linear(), Expression.get("fraction"),
                Expression.stop(0f, Expression.color(HISTORY_MAP_LOW_ARGB.toInt())),
                Expression.stop(1f, Expression.color(HISTORY_MAP_HIGH_ARGB.toInt())))),
            lineWidth(6f), lineOpacity(0.95f), lineCap("round")))
    if (style.getSource(HISTORY_POINTS_SOURCE_ID) == null) style.addSource(GeoJsonSource(HISTORY_POINTS_SOURCE_ID, emptyFeatureCollection()))
    if (style.getLayer(HISTORY_POINTS_LAYER_ID) == null) style.addLayer(
        CircleLayer(HISTORY_POINTS_LAYER_ID, HISTORY_POINTS_SOURCE_ID).withProperties(
            circleColor(Expression.switchCase(
                Expression.eq(Expression.get("role"), "gap"), Expression.color(Color.parseColor("#FFB454")),
                Expression.eq(Expression.get("role"), "media"), Expression.color(Color.parseColor("#C084FC")),
                Expression.color(Color.parseColor("#94A8B8")))),
            circleRadius(7f), circleStrokeColor(Color.WHITE), circleStrokeWidth(2f)))
    if (style.getSource(HISTORY_CURSOR_SOURCE_ID) == null) style.addSource(GeoJsonSource(HISTORY_CURSOR_SOURCE_ID, emptyFeatureCollection()))
    if (style.getLayer(HISTORY_CURSOR_LAYER_ID) == null) style.addLayer(
        CircleLayer(HISTORY_CURSOR_LAYER_ID, HISTORY_CURSOR_SOURCE_ID).withProperties(
            circleColor(Color.parseColor("#39B9FF")), circleRadius(8f), circleStrokeColor(Color.WHITE), circleStrokeWidth(2f)))
    addLineSourceAndLayer(style, TRAIL_SOURCE_ID, TRAIL_CASING_LAYER_ID, "#000000", TRAIL_LINE_WIDTH + TRAIL_CASING_EXTRA_WIDTH, Expression.get("opacity"))
    addLineSourceAndLayer(style, TRAIL_SOURCE_ID, TRAIL_LAYER_ID, "#D16AFF", TRAIL_LINE_WIDTH, Expression.get("opacity"))
    addLineSourceAndLayer(style, INACTIVE_ROUTE_SOURCE_ID, INACTIVE_ROUTE_LAYER_ID, "#8496A1", 4.0f, 0.50f)
    addLineSourceAndLayer(style, SELECTED_ROUTE_SOURCE_ID, SELECTED_ROUTE_LAYER_ID, "#39B9FF", 6.0f, 0.96f)
    addLineSourceAndLayer(style, COMPLETED_ROUTE_SOURCE_ID, COMPLETED_ROUTE_LAYER_ID, "#72E3A2", 7.0f, 0.95f)

    if (style.getSource(DESTINATION_SOURCE_ID) == null) style.addSource(GeoJsonSource(DESTINATION_SOURCE_ID, emptyFeatureCollection()))
    if (style.getLayer(DESTINATION_LAYER_ID) == null) {
        style.addLayer(
            CircleLayer(DESTINATION_LAYER_ID, DESTINATION_SOURCE_ID).withProperties(
                circleColor(Color.parseColor("#FF668C")),
                circleRadius(8f),
                circleStrokeColor(Color.WHITE),
                circleStrokeWidth(2f),
            ),
        )
    }
    if (style.getSource(OWN_SOURCE_ID) == null) style.addSource(GeoJsonSource(OWN_SOURCE_ID, emptyFeatureCollection()))
    if (style.getLayer(OWN_LAYER_ID) == null) {
        style.addLayer(
            CircleLayer(OWN_LAYER_ID, OWN_SOURCE_ID).withProperties(
                circleColor(Color.parseColor("#4DC7FF")),
                circleRadius(8f),
                circleStrokeColor(Color.WHITE),
                circleStrokeWidth(2f),
            ),
        )
    }
    if (style.getSource(GROUP_SOURCE_ID) == null) style.addSource(GeoJsonSource(GROUP_SOURCE_ID, emptyFeatureCollection()))
    if (style.getLayer(GROUP_LAYER_ID) == null) {
        style.addLayer(
            CircleLayer(GROUP_LAYER_ID, GROUP_SOURCE_ID).withProperties(
                circleColor(
                    Expression.switchCase(
                        Expression.eq(Expression.get("stale"), true),
                        Expression.color(Color.parseColor("#FFB454")),
                        Expression.color(Color.parseColor("#35E6A2")),
                    ),
                ),
                circleRadius(7f),
                circleStrokeColor(Color.WHITE),
                circleStrokeWidth(2f),
            ),
        )
    }
    if (style.getLayer(GROUP_LABEL_LAYER_ID) == null) {
        style.addLayer(
            SymbolLayer(GROUP_LABEL_LAYER_ID, GROUP_SOURCE_ID).withProperties(
                textField(Expression.get("label")),
                textFont(arrayOf("Noto Sans Regular")),
                textSize(10f),
                textColor(Color.parseColor(if (darkTheme) "#F1F7FA" else "#15232B")),
                textHaloColor(Color.parseColor(if (darkTheme) "#07131E" else "#FFFFFF")),
                textHaloWidth(1.25f),
                textAllowOverlap(true),
                textIgnorePlacement(true),
            ),
        )
    }
}

private fun addLineSourceAndLayer(
    style: Style,
    sourceId: String,
    layerId: String,
    color: String,
    width: Float,
    opacity: Any,
) {
    if (style.getSource(sourceId) == null) style.addSource(GeoJsonSource(sourceId, emptyFeatureCollection()))
    if (style.getLayer(layerId) == null) {
        val opacityProperty = when (opacity) {
            is Expression -> lineOpacity(opacity)
            is Float -> lineOpacity(opacity)
            else -> error("Unsupported line opacity")
        }
        style.addLayer(
            LineLayer(layerId, sourceId).withProperties(
                lineColor(Color.parseColor(color)),
                opacityProperty,
                lineWidth(width),
                lineCap("round"),
            ),
        )
    }
}

private fun updateRouteGeoJson(map: MapLibreMap, routes: List<NavigationRouteLine>) {
    val style = map.style ?: return
    style.getSourceAs<GeoJsonSource>(INACTIVE_ROUTE_SOURCE_ID)?.setGeoJson(
        routeFeatureCollection(routes.filter { !it.active }),
    )
    style.getSourceAs<GeoJsonSource>(SELECTED_ROUTE_SOURCE_ID)?.setGeoJson(
        routeFeatureCollection(routes.filter { it.active && it.selected }),
    )
    style.getSourceAs<GeoJsonSource>(COMPLETED_ROUTE_SOURCE_ID)?.setGeoJson(
        routeFeatureCollection(routes.flatMap(::completedRouteLines)),
    )
}

private fun completedRouteLines(route: NavigationRouteLine): List<NavigationRouteLine> =
    if (route.completedFraction <= 0.0) emptyList()
    else listOf(route.copy(points = completedPoints(route.points, route.completedFraction)))

private fun completedPoints(points: List<GeoCoordinate>, fraction: Double): List<GeoCoordinate> {
    if (points.size < 2) return emptyList()
    if (fraction >= 1.0) return points
    val target = (points.size - 1) * fraction
    val fullSegments = target.toInt().coerceIn(0, points.lastIndex - 1)
    val result = points.take(fullSegments + 1).toMutableList()
    val remainder = target - fullSegments
    if (remainder > 0.0) {
        val start = points[fullSegments]
        val end = points[fullSegments + 1]
        result += GeoCoordinate(
            latitude = start.latitude + (end.latitude - start.latitude) * remainder,
            longitude = start.longitude + (end.longitude - start.longitude) * remainder,
        )
    }
    return result.takeIf { it.size >= 2 } ?: emptyList()
}

private fun routeFeatureCollection(routes: List<NavigationRouteLine>): FeatureCollection =
    FeatureCollection.fromFeatures(
        routes.mapNotNull { route ->
            if (route.points.size < 2) return@mapNotNull null
            Feature.fromGeometry(
                LineString.fromLngLats(route.points.map { Point.fromLngLat(it.longitude, it.latitude) }),
            ).apply { addStringProperty("routeId", route.routeId) }
        },
    )

private fun updateDestinationGeoJson(map: MapLibreMap, destination: GeoCoordinate?) {
    map.style?.getSourceAs<GeoJsonSource>(DESTINATION_SOURCE_ID)?.setGeoJson(
        destination?.let {
            FeatureCollection.fromFeatures(listOf(Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude))))
        } ?: emptyFeatureCollection(),
    )
}

private fun updateHistoryRouteGeoJson(map: MapLibreMap, scene: HistoryMapScene?) {
    val style = map.style ?: return
    style.getSourceAs<GeoJsonSource>(HISTORY_ROUTE_SOURCE_ID)?.setGeoJson(FeatureCollection.fromFeatures(
        scene?.segments.orEmpty().filter { it.fixes.size >= 2 }.map { segment ->
            Feature.fromGeometry(LineString.fromLngLats(segment.fixes.map { Point.fromLngLat(it.lon, it.lat) }))
        }))
}

private fun updateHistoryColorGeoJson(map: MapLibreMap, scene: HistoryMapScene?) {
    map.style?.getSourceAs<GeoJsonSource>(HISTORY_COLOR_SOURCE_ID)?.setGeoJson(FeatureCollection.fromFeatures(
        scene?.coloring?.strokes.orEmpty().take(HISTORY_MAP_MAX_COLOR_STROKES).mapNotNull { stroke ->
            if (!stroke.fraction.isFinite() || stroke.fraction !in 0.0..1.0) return@mapNotNull null
            Feature.fromGeometry(LineString.fromLngLats(listOf(
                Point.fromLngLat(stroke.start.lon, stroke.start.lat), Point.fromLngLat(stroke.end.lon, stroke.end.lat))))
                .apply { addNumberProperty("fraction", stroke.fraction) }
        }))
}

private fun updateHistoryAnchorsGeoJson(map: MapLibreMap, scene: HistoryMapScene?) {
    val style = map.style ?: return
    val points = mutableListOf<Feature>()
    fun point(fix: HistoryGpsFix?, role: String) {
        if (fix != null) points += Feature.fromGeometry(Point.fromLngLat(fix.lon, fix.lat)).apply { addStringProperty("role", role) }
    }
    // These are loaded-portion endpoints, not invented full-trip start/finish claims.
    point(scene?.startFix, "endpoint"); point(scene?.endFix, "endpoint")
    scene?.gapFixes?.forEach { point(it, "gap") }
    scene?.mediaFixes?.forEach { (id, fix) ->
        points += Feature.fromGeometry(Point.fromLngLat(fix.lon, fix.lat)).apply {
            addStringProperty("role", "media"); addStringProperty("mediaId", id)
        }
    }
    style.getSourceAs<GeoJsonSource>(HISTORY_POINTS_SOURCE_ID)?.setGeoJson(FeatureCollection.fromFeatures(points))
}

private fun updateMarkerGeoJson(map: MapLibreMap, markers: List<ParticipantMarker>) {
    map.style?.getSourceAs<GeoJsonSource>(GROUP_SOURCE_ID)?.setGeoJson(
        FeatureCollection.fromFeatures(markers.map { marker ->
            Feature.fromGeometry(Point.fromLngLat(marker.longitude, marker.latitude)).apply {
                addStringProperty("label", rideMapMarkerLabel(marker))
                addBooleanProperty("stale", marker.stale)
            }
        }),
    )
}

private fun updateTrailGeoJson(map: MapLibreMap, trail: List<NavigationTrailPoint>, nowMillis: Long) {
    val samples = trail.takeLast(MAX_TRAIL_POINTS).map { it.sample }
    map.style?.getSourceAs<GeoJsonSource>(TRAIL_SOURCE_ID)?.setGeoJson(
        trailFeatureCollection(samples, nowMillis),
    )
}

private fun updateOwnGeoJson(map: MapLibreMap, coordinate: RideMapPredictedCoordinate?) {
    map.style?.getSourceAs<GeoJsonSource>(OWN_SOURCE_ID)?.setGeoJson(
        coordinate?.let {
            FeatureCollection.fromFeatures(listOf(Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude))))
        } ?: emptyFeatureCollection(),
    )
}

private fun trailFeatureCollection(samples: List<RideMapTrailSample>, nowMillis: Long): FeatureCollection {
    if (samples.size < 2) return emptyFeatureCollection()
    val features = mutableListOf<Feature>()
    var distanceBehind = 0.0
    connectedRideMapTrailSegments(samples).asReversed().forEach { segment ->
        for (index in segment.lastIndex downTo 1) {
            val older = segment[index - 1]
            val newer = segment[index]
            val ageMillis = (nowMillis - newer.timestampMillis).coerceAtLeast(0L)
            val opacity = trailSegmentOpacity(distanceBehind, ageMillis)
            if (opacity > 0f) {
                Feature.fromGeometry(
                    LineString.fromLngLats(
                        listOf(
                            Point.fromLngLat(older.longitude, older.latitude),
                            Point.fromLngLat(newer.longitude, newer.latitude),
                        ),
                    ),
                ).apply { addNumberProperty("opacity", opacity) }.also(features::add)
            }
            distanceBehind += distanceMeters(older, newer)
        }
    }
    return FeatureCollection.fromFeatures(features.reversed())
}

private fun distanceMeters(first: RideMapTrailSample, second: RideMapTrailSample): Double {
    val lat1 = Math.toRadians(first.latitude)
    val lat2 = Math.toRadians(second.latitude)
    val dLat = lat2 - lat1
    val dLon = Math.toRadians(second.longitude - first.longitude)
    val a = sin(dLat / 2.0).pow(2.0) + cos(lat1) * cos(lat2) * sin(dLon / 2.0).pow(2.0)
    return 6_371_000.0 * 2.0 * kotlin.math.atan2(sqrt(a), sqrt(1.0 - a))
}

private fun emptyFeatureCollection(): FeatureCollection = FeatureCollection.fromFeatures(emptyList())
