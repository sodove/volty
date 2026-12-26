package ru.sodovaya.volty.presentation.ride

import ru.sodovaya.volty.domain.history.HistoryRecordingRouteStatus
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.text.style.TextOverflow
import ru.sodovaya.volty.presentation.root.nearby.*

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.LocationSearching
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.stringResource
import ru.sodovaya.volty.domain.model.DutySource
import ru.sodovaya.volty.presentation.common.SparklineGraph
import ru.sodovaya.volty.presentation.common.LocalVoltyDarkTheme
import ru.sodovaya.volty.presentation.navigation.LightNavigationCallbacks
import ru.sodovaya.volty.presentation.navigation.LightNavigationDockPolicy
import ru.sodovaya.volty.presentation.navigation.LightNearbyPlacement
import ru.sodovaya.volty.presentation.navigation.LightNearbyPlacementPolicy
import ru.sodovaya.volty.presentation.navigation.LightNavigationNearby
import ru.sodovaya.volty.presentation.navigation.LightNavigationOverlay
import ru.sodovaya.volty.presentation.navigation.LightNavigationPanelPlacement
import ru.sodovaya.volty.presentation.navigation.LightNavigationPanelPolicy
import ru.sodovaya.volty.presentation.navigation.LightNavigationState
import ru.sodovaya.volty.presentation.navigation.LightNavigationSurface
import ru.sodovaya.volty.presentation.navigation.LightNavigationSurfacePolicy
import ru.sodovaya.volty.presentation.navigation.LightNavigationUiMapper
import volty.composeapp.generated.resources.nearby_channel_active
import volty.composeapp.generated.resources.nearby_map_positions
import volty.composeapp.generated.resources.nearby_map_loading
import volty.composeapp.generated.resources.nearby_panel_connected_count
import volty.composeapp.generated.resources.nearby_map_open
import volty.composeapp.generated.resources.Res
import volty.composeapp.generated.resources.dashboard_light_battery
import volty.composeapp.generated.resources.dashboard_light_battery_current
import volty.composeapp.generated.resources.dashboard_light_controller
import volty.composeapp.generated.resources.dashboard_light_duty
import volty.composeapp.generated.resources.dashboard_light_group_map
import volty.composeapp.generated.resources.dashboard_light_group_map_unavailable
import volty.composeapp.generated.resources.dashboard_light_group_online
import volty.composeapp.generated.resources.dashboard_light_group_ride
import volty.composeapp.generated.resources.dashboard_light_motor
import volty.composeapp.generated.resources.dashboard_light_motor_current
import volty.composeapp.generated.resources.dashboard_light_speed
import volty.composeapp.generated.resources.ride_speed_gps_tag
import volty.composeapp.generated.resources.no_battery
import volty.composeapp.generated.resources.navigation_open
import volty.composeapp.generated.resources.navigation_recenter
import kotlin.math.roundToInt
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private fun lightTopGraphHeight(layoutMode: LightLayoutMode): Float = when (layoutMode) {
    LightLayoutMode.COMPACT -> 20f
    LightLayoutMode.MEDIUM -> 23f
    LightLayoutMode.WIDE -> 25f
}

@Composable
internal fun LightRideDashboard(
    component: RideDashboardComponent,
    state: RideDashboardComponent.State,
    maxSpeedKmh: Float,
    recentSpeeds: List<Float>,
    layoutMode: LightLayoutMode,
    statusColor: Color,
    recordingRoute: HistoryRecordingRouteStatus = HistoryRecordingRouteStatus.IDLE,
    faults: List<RideDashboardComponent.FaultEntry> = emptyList(),
    modifier: Modifier = Modifier,
    mapLayer: (@Composable () -> Unit)? = null,
    onOpenBattery: () -> Unit = {},
    onOpenNearby: () -> Unit = {},
    onOpenGroupMap: () -> Unit = {},
    onRecenterMap: () -> Unit = {},
    onOpenGraph: () -> Unit = {},
    trace: RideTrace,
    gpsSpeedKmh: Float? = null,
    nearbyMap: ru.sodovaya.volty.presentation.root.nearby.NearbyChannelMapState = ru.sodovaya.volty.presentation.root.nearby.NearbyChannelMapState(),
    nearbyVoice: NearbyVoiceView = NearbyVoiceView(),
    nearbySharing: NearbySharingView = NearbySharingView(),
    onOpenConversation: () -> Unit = {},
    navigationState: LightNavigationState? = null,
    navigationCallbacks: LightNavigationCallbacks? = null,
) {
    val palette = lightHudPalette()
    val targetTelemetry = LightDashboardMapper.values(
        motion = state.motion,
        battery = state.battery,
        gpsSpeedKmh = gpsSpeedKmh,
    )
    val latestTelemetry = rememberUpdatedState(targetTelemetry)
    val telemetrySmoother = remember(state.vehicle?.id) { LightTelemetrySmoother() }
    var displayedTelemetry by remember(state.vehicle?.id) { mutableStateOf(targetTelemetry) }
    LaunchedEffect(state.vehicle?.id) {
        var previousFrameNanos = Long.MIN_VALUE
        while (isActive) {
            val frameNanos = withFrameNanos { it }
            val deltaMillis = if (previousFrameNanos == Long.MIN_VALUE) 0L
            else ((frameNanos - previousFrameNanos) / 1_000_000L).coerceAtMost(250L)
            previousFrameNanos = frameNanos
            displayedTelemetry = telemetrySmoother.advance(latestTelemetry.value, deltaMillis)
        }
    }
    val readouts = LightDashboardMapper.map(displayedTelemetry, state.units)
    val channelRide = lightChannelRideUiState(nearbyMap)
    val conversationVisible = nearbyConversationPanelVisible(nearbyVoice, nearbySharing)
    val conversation = nearbyConversationPanel(nearbyVoice, nearbySharing)
    val conversationRoster = nearbyChannelRosterPanel(nearbyVoice)
    val conversationStatus = nearbyConversationStatusText(nearbyVoice, nearbySharing)
    val navigationSurface = navigationState?.let { currentState ->
        LightNavigationSurfacePolicy.forPhase(
            LightNavigationUiMapper.map(currentState, state.units).phase,
        )
    } ?: LightNavigationSurface.HIDDEN
    val nearbyPlacement = LightNearbyPlacementPolicy.forSurface(
        navigationSurface = navigationSurface,
        nearbyActive = channelRide != null || conversationVisible,
    )
    val navigationPanelPlacement = LightNavigationPanelPolicy.forSurface(navigationSurface)
    val navigationNearby = (channelRide != null || conversationVisible).takeIf { it && (
        nearbyPlacement == LightNearbyPlacement.PLANNER_ROW ||
            nearbyPlacement == LightNearbyPlacement.GUIDANCE_DOCK)
    }?.let {
        LightNavigationNearby(
            positionCount = channelRide?.positionCount,
            label = nearbyVoice.label.takeIf { it.isNotBlank() },
            status = conversationStatus.takeIf { conversationVisible },
        )
    }
    val motorTemperatures = trace.motorTemps
    val controllerTemperatures = trace.controllerTemps
    val motorCurrents = trace.motorCurrents
    val batteryCurrents = trace.batteryCurrents
    val dutyHistory = trace.duty

    CompositionLocalProvider(LocalLightHudPalette provides palette) {
        Box(modifier = modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (mapLayer == null) LightMapFallback()
            else mapLayer()
        }

        if (lightVignettePlacement == LightVignettePlacement.BETWEEN_MAP_AND_HUD) {
            LightMapVignette(
                darkTheme = LocalVoltyDarkTheme.current,
                modifier = Modifier.fillMaxSize(),
            )
        }

        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                .padding(start = 10.dp, top = 6.dp, end = 10.dp, bottom = 8.dp),
        ) {
        val shortLandscape = lightDashboardShortLandscape(maxWidth.value, maxHeight.value)
        val telemetryColumns = lightTelemetryColumns(maxWidth.value, LocalDensity.current.fontScale)
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (shortLandscape) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    LightTopBar(
                        recordingRoute = recordingRoute,
                        name = state.vehicle?.name ?: stringResource(Res.string.no_battery),
                        statusColor = if (state.connection is ru.sodovaya.volty.domain.model.ConnectionState.Connected) LocalLightHudPalette.current.battery else statusColor,
                        onPillClick = component::onPillClicked,
                        onNearby = onOpenNearby,
                        onSettings = component::onOpenSettings,
                        layoutMode = layoutMode,
                        modifier = Modifier.weight(1f),
                    )
                    LightRideActions(onOpenGraph, onOpenBattery, compact = true)
                }
                Row(
                    Modifier.fillMaxWidth().height(80.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LightTopGraphs(
                        speed = recentSpeeds,
                        duty = dutyHistory,
                        speedLabel = trace.speedLabel(state.units),
                        dutyLabel = trace.dutyLabel(),
                        layoutMode = layoutMode,
                        modifier = Modifier.weight(1f),
                    )
                    LightGauges(
                        state, displayedTelemetry, readouts, maxSpeedKmh, gpsSpeedKmh,
                        LightLayoutMode.COMPACT, Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            } else {
                LightTopBar(
                    recordingRoute = recordingRoute,
                    name = state.vehicle?.name ?: stringResource(Res.string.no_battery),
                    statusColor = if (state.connection is ru.sodovaya.volty.domain.model.ConnectionState.Connected) LocalLightHudPalette.current.battery else statusColor,
                    onPillClick = component::onPillClicked,
                    onNearby = onOpenNearby,
                    onSettings = component::onOpenSettings,
                    layoutMode = layoutMode,
                )

                LightTopGraphs(
                    speed = recentSpeeds,
                    duty = dutyHistory,
                    speedLabel = trace.speedLabel(state.units),
                    dutyLabel = trace.dutyLabel(),
                    layoutMode = layoutMode,
                )

                LightGauges(
                    state, displayedTelemetry, readouts, maxSpeedKmh, gpsSpeedKmh, layoutMode,
                    Modifier.fillMaxWidth().height(lightGaugeBlockHeight(layoutMode).dp)
                        .padding(top = lightGaugeBlockTopSpacing(layoutMode).dp),
                )
            }

            if (navigationSurface == LightNavigationSurface.GUIDANCE_DOCK &&
                navigationState != null && navigationCallbacks != null
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(lightDashboardMiddleSpacerWeight()),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    LightNavigationOverlay(
                        state = navigationState,
                        callbacks = navigationCallbacks,
                        units = state.units,
                        nearby = navigationNearby,
                        onOpenNearby = onOpenConversation,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = LightNavigationDockPolicy.guidanceHudGap().dp)
                            .zIndex(2f),
                    )
                }
            } else {
                Spacer(Modifier.weight(lightDashboardMiddleSpacerWeight()))
            }

            AnimatedVisibility(
                visible = nearbyPlacement == LightNearbyPlacement.DASHBOARD_CARD,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                LightChannelRideCard(
                    label = nearbyVoice.label.takeIf { it.isNotBlank() }
                        ?: nearbyVoice.starting?.label ?: nearbyVoice.pending?.label,
                    status = if (conversationVisible) conversationStatus else
                        channelRide?.positionCount?.let { stringResource(Res.string.nearby_map_positions, it) }
                            ?: stringResource(Res.string.nearby_map_loading),
                    connected = conversationRoster.connected,
                    onOpenConversation = onOpenConversation,
                )
            }

            if (!shortLandscape) {
                LightRideActions(onOpenGraph, onOpenBattery)
            }
            LightTelemetryStrip(
                readouts = readouts,
                motorTemperatures = motorTemperatures,
                controllerTemperatures = controllerTemperatures,
                motorCurrents = motorCurrents,
                batteryCurrents = batteryCurrents,
                layoutMode = layoutMode,
                columns = telemetryColumns,
            )
            LightBatteryLine(
                readout = readouts.batteryVoltage,
                soc = readouts.batterySoc,
                line = LightDashboardMapper.batteryLine(state.battery, localizedRangeLabel(state.range, state.units)),
                fraction = LightDashboardMapper.batteryFraction(state.battery),
                layoutMode = layoutMode,
            )
        }
        }

        if (navigationPanelPlacement == LightNavigationPanelPlacement.MAP_BOTTOM_PANEL &&
            navigationSurface == LightNavigationSurface.PLANNER &&
            navigationState != null && navigationCallbacks != null
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 10.dp)
                    .padding(bottom = LightNavigationDockPolicy.plannerImeGap().dp)
                    .zIndex(2f),
            ) {
                LightNavigationOverlay(
                    state = navigationState,
                    callbacks = navigationCallbacks,
                    units = state.units,
                    nearby = navigationNearby,
                    onOpenNearby = onOpenConversation,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (navigationSurface != LightNavigationSurface.PLANNER) {
            val mapControlsPlacement = lightMapControlsPlacement()
            Box(
                modifier = Modifier.fillMaxSize().padding(end = 2.dp).zIndex(3f),
                contentAlignment = when {
                    mapControlsPlacement.edge == LightMapControlsEdge.RIGHT &&
                        mapControlsPlacement.vertical == LightMapControlsVertical.CENTER -> Alignment.CenterEnd
                    mapControlsPlacement.edge == LightMapControlsEdge.LEFT &&
                        mapControlsPlacement.vertical == LightMapControlsVertical.CENTER -> Alignment.CenterStart
                    mapControlsPlacement.edge == LightMapControlsEdge.RIGHT -> Alignment.BottomEnd
                    else -> Alignment.BottomStart
                },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LightCircleButton(
                        Icons.Default.Navigation,
                        stringResource(Res.string.navigation_open),
                        onClick = { navigationCallbacks?.onOpenPlanner?.invoke() },
                    )
                    LightCircleButton(
                        Icons.Default.LocationSearching,
                        stringResource(Res.string.navigation_recenter),
                        onClick = onRecenterMap,
                    )
                }
            }
        }

        if (faults.isNotEmpty() && (navigationSurface != LightNavigationSurface.PLANNER || bannerTone(faults) == BannerTone.ERROR)) {
            RideFaultsBanner(
                faults = faults,
                units = state.units,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 10.dp)
                    .zIndex(4f),
            )
        }


        }
    }
}
}


@Composable
private fun LightChannelRideCard(
    label: String?,
    status: String,
    connected: Int?,
    onOpenConversation: () -> Unit,
) {
    val palette = LocalLightHudPalette.current
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.surfaceStrong)
            .border(1.dp, palette.green.copy(alpha = 0.35f), shape)
            .clickable(onClick = onOpenConversation)
            .minimumInteractiveComponentSize()
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(palette.green.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Default.Groups,
                contentDescription = null,
                tint = palette.green,
                modifier = Modifier.size(16.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label ?: stringResource(Res.string.nearby_channel_active),
                color = palette.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = status,
                color = palette.muted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            connected?.let { Text(stringResource(Res.string.nearby_panel_connected_count, it), color = palette.green, fontSize = 12.sp) }
            Text("›", color = palette.muted, fontSize = 20.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
private fun LightTopGraphs(
    speed: List<Float>,
    duty: List<Float>,
    speedLabel: String,
    dutyLabel: String,
    layoutMode: LightLayoutMode,
    modifier: Modifier = Modifier,
) {
    // These labels describe observed samples, not the minimum scale used by
    // the gauges. In particular, a parked vehicle must not claim "max 70".
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 1.dp),
        horizontalArrangement = Arrangement.spacedBy(28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LightTopGraph(
            label = speedLabel,
            values = speed,
            color = LocalLightHudPalette.current.cyan,
            layoutMode = layoutMode,
            modifier = Modifier.weight(1f),
        )
        LightTopGraph(
            label = dutyLabel,
            values = duty,
            color = LocalLightHudPalette.current.green,
            layoutMode = layoutMode,
            modifier = Modifier.weight(1f),
        )
    }
}

internal fun lightGraphPeak(values: List<Float>): Int =
    values.asSequence().filter { it.isFinite() }.maxOrNull()?.roundToInt() ?: 0

@Composable
private fun LightTopGraph(
    label: String,
    values: List<Float>,
    color: Color,
    layoutMode: LightLayoutMode,
    modifier: Modifier,
) {
    val palette = LocalLightHudPalette.current
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(
            label,
            color = LocalLightHudPalette.current.muted.copy(alpha = 0.8f),
            style = TextStyle(fontSize = lightHudSp(8.5f, layoutMode), lineHeight = lightHudSp(10f, layoutMode)),
        )
        Box(Modifier.fillMaxWidth().height(lightTopGraphHeight(layoutMode).dp)) {
            Canvas(Modifier.fillMaxSize()) {
                val baseline = size.height - 2.dp.toPx()
                drawLine(
                    color = palette.muted.copy(alpha = 0.22f),
                    start = Offset(0f, baseline),
                    end = Offset(size.width, baseline),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            if (values.size >= 2) {
                SparklineGraph(
                    values = values,
                    color = color,
                    glowAlpha = 0.05f,
                    minRange = values.maxOrNull()?.coerceAtLeast(1f) ?: 1f,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun LightTopBar(
    recordingRoute: HistoryRecordingRouteStatus,
    name: String,
    statusColor: Color,
    onPillClick: () -> Unit,
    onNearby: () -> Unit,
    onSettings: () -> Unit,
    layoutMode: LightLayoutMode,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LightCircleButton(Icons.Default.Groups, "Nearby", onClick = onNearby)
        LightVehiclePill(name, layoutMode, onPillClick, Modifier.weight(1f), statusColor = statusColor,
            recordingRoute = recordingRoute)
        LightCircleButton(Icons.Default.Settings, "Настройки", onClick = onSettings)
    }
}

@Composable
private fun LightRideActions(onOpenGraph: () -> Unit, onOpenBattery: () -> Unit, compact: Boolean = false) {
    Row(
        modifier = if (compact) Modifier else Modifier.fillMaxWidth().padding(bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LightCircleButton(Icons.Default.ShowChart, "Графики", onClick = onOpenGraph)
        ru.sodovaya.volty.presentation.video.RideVideoButton(
            fill = LocalLightHudPalette.current.surface,
            tint = LocalLightHudPalette.current.text.copy(alpha = 0.85f),
        )
        if (!compact) Spacer(Modifier.weight(1f))
        LightCircleButton(Icons.Default.BatteryFull, "Батарея", onClick = onOpenBattery)
    }
}

@Composable
private fun LightGauges(
    state: RideDashboardComponent.State,
    telemetry: LightTelemetryValues,
    readouts: LightTelemetryReadouts,
    maxSpeedKmh: Float,
    gpsSpeedKmh: Float?,
    layoutMode: LightLayoutMode,
    modifier: Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LightGauge(
            label = stringResource(Res.string.dashboard_light_speed) +
                (if (RideSpeed.reading(state.motion, gpsSpeedKmh)?.source == RideSpeedSource.GPS)
                    " · " + stringResource(Res.string.ride_speed_gps_tag) else ""),
            readout = readouts.speed,
            fraction = (telemetry.speedKmh?.div(maxSpeedKmh) ?: 0f).coerceIn(0f, 1f),
            color = LocalLightHudPalette.current.cyan,
            layoutMode = layoutMode,
            arcSide = LightArcSide.LEFT,
            modifier = Modifier.weight(1f),
        )
        LightGauge(
            label = stringResource(Res.string.dashboard_light_duty),
            readout = readouts.duty,
            fraction = (telemetry.dutyPercent?.div(100f) ?: 0f).coerceIn(0f, 1f),
            color = LocalLightHudPalette.current.green,
            layoutMode = layoutMode,
            arcSide = LightArcSide.RIGHT,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun LightGauge(
    label: String,
    readout: LightReadout,
    fraction: Float,
    color: Color,
    layoutMode: LightLayoutMode,
    arcSide: LightArcSide,
    modifier: Modifier,
) {
    val palette = LocalLightHudPalette.current
    val geometry = lightGaugeGeometry(layoutMode, arcSide)
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().fillMaxHeight()) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = 1.5.dp.toPx()
                val arcDiameter = minOf(
                    size.width * geometry.arcWidthFraction,
                    size.height * geometry.arcHeightFraction,
                )
                val arcTop = (size.height - arcDiameter) / 2f
                val arcLeft = if (arcSide == LightArcSide.LEFT) {
                    0f
                } else {
                    size.width - arcDiameter
                }
                val arcSize = androidx.compose.ui.geometry.Size(arcDiameter, arcDiameter)
                drawArc(
                    color = palette.muted.copy(alpha = 0.25f),
                    startAngle = geometry.arcStartDegrees,
                    sweepAngle = geometry.arcSweepDegrees,
                    useCenter = false,
                    topLeft = Offset(arcLeft, arcTop),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
                if (fraction > 0f) {
                    drawArc(
                        color = color,
                        startAngle = geometry.arcStartDegrees,
                        sweepAngle = geometry.arcSweepDegrees * fraction.coerceIn(0f, 1f),
                        useCenter = false,
                        topLeft = Offset(arcLeft, arcTop),
                        size = arcSize,
                        style = Stroke(width = stroke * 2.2f, cap = StrokeCap.Round),
                    )
                }
            }
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    label.uppercase(),
                    color = color,
                    style = TextStyle(fontSize = geometry.labelSizeSp.sp, lineHeight = 9.sp, letterSpacing = 1.sp, fontWeight = FontWeight(geometry.labelWeight)),
                )
                Text(
                    readout.value,
                    color = LocalLightHudPalette.current.text,
                    fontFamily = FontFamily.Monospace,
                    style = TextStyle(
                        fontSize = geometry.valueSizeSp.sp,
                        lineHeight = (geometry.valueSizeSp + 2f).sp,
                        fontWeight = FontWeight(geometry.valueWeight),
                    ),
                )
                if (readout.unit.isNotEmpty()) Text(
                    readout.unit,
                    color = LocalLightHudPalette.current.muted,
                    style = TextStyle(fontSize = 9.sp, lineHeight = 10.sp, fontWeight = FontWeight.SemiBold),
                )
            }
        }
    }
}

@Composable
private fun LightTelemetryStrip(
    readouts: LightTelemetryReadouts,
    motorTemperatures: List<Float>,
    controllerTemperatures: List<Float>,
    motorCurrents: List<Float>,
    batteryCurrents: List<Float>,
    layoutMode: LightLayoutMode,
    columns: Int,
) {
    val cells = listOf(
        LightMetric(stringResource(Res.string.dashboard_light_motor), readouts.motorTemperature, motorTemperatures, LocalLightHudPalette.current.pink),
        LightMetric(stringResource(Res.string.dashboard_light_controller), readouts.controllerTemperature, controllerTemperatures, LocalLightHudPalette.current.orange),
        LightMetric(stringResource(Res.string.dashboard_light_motor_current), readouts.motorCurrent, motorCurrents, LocalLightHudPalette.current.cyan),
        LightMetric(stringResource(Res.string.dashboard_light_battery_current), readouts.batteryCurrent, batteryCurrents, LocalLightHudPalette.current.battery),
    )
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        cells.chunked(columns).forEach { row ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(if (layoutMode == LightLayoutMode.COMPACT) 3.dp else 6.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                row.forEach { cell ->
                    Column(
                        modifier = Modifier.weight(1f).padding(horizontal = 2.dp, vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            cell.label.uppercase(), color = cell.color, fontSize = lightHudSp(8.5f, layoutMode),
                            fontWeight = FontWeight.Bold, maxLines = 2,
                        )
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(cell.readout.value, color = LocalLightHudPalette.current.text, fontFamily = FontFamily.Monospace, fontSize = lightHudSp(16f, layoutMode), fontWeight = FontWeight.SemiBold, maxLines = 1)
                            if (cell.readout.unit.isNotEmpty()) Text(" ${cell.readout.unit}", color = LocalLightHudPalette.current.muted, fontSize = lightHudSp(9.5f, layoutMode), fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                        if (cell.history.size >= 2) SparklineGraph(cell.history, color = cell.color, modifier = Modifier.fillMaxWidth().height(18.dp))
                        else Spacer(Modifier.height(18.dp))
                    }
                }
            }
        }
    }
}

private data class LightMetric(val label: String, val readout: LightReadout, val history: List<Float>, val color: Color)

@Composable
private fun LightBatteryLine(readout: LightReadout, soc: LightReadout, line: LightBatteryLineSpec, fraction: Float, layoutMode: LightLayoutMode) {
    val palette = LocalLightHudPalette.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 5.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Canvas(Modifier.fillMaxWidth().height(13.dp)) {
            val y = size.height / 2f
            drawLine(palette.muted.copy(alpha = 0.35f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            if (fraction > 0f) drawLine(palette.battery, Offset(0f, y), Offset(size.width * fraction, y), strokeWidth = 2.dp.toPx())
            repeat(11) { i ->
                val x = size.width * i / 10f
                drawLine(palette.muted.copy(alpha = 0.55f), Offset(x, y - 4.dp.toPx()), Offset(x, y + 4.dp.toPx()), strokeWidth = 1.dp.toPx())
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(if (readout.unit.isNotEmpty()) "${readout.value} ${readout.unit}" else UNKNOWN_READOUT, color = LocalLightHudPalette.current.muted, fontSize = lightHudSp(line.voltageSp, layoutMode))
            Row(verticalAlignment = Alignment.Bottom) {
                // Range first, charge last: the percentage stays at the right edge where the rider looks for it.
                line.rangeText?.let { Text(it, color = LocalLightHudPalette.current.muted, fontSize = lightHudSp(line.rangeSp, layoutMode)) }
                Text(if (soc.unit.isNotEmpty()) "${soc.value}${soc.unit}" else UNKNOWN_READOUT, color = LocalLightHudPalette.current.battery, fontSize = lightHudSp(line.socSp, layoutMode), fontWeight = FontWeight.Bold)
            }
        }
    }
}

/**
 * Shown only when no map is mounted under the HUD. It is the theme's map
 * background, the same colour the real map's backing box paints. Retraction:
 * an earlier revision drew a fixed navy (#081725 to #142B33) placeholder with a
 * fake street grid and road, in both themes; the outgoing HUD painted it on
 * the first frame of every Ride -> other-screen crossfade (see
 * [ru.sodovaya.volty.presentation.map.rideHudMapBacked]), and it matched
 * neither the light nor the dark map.
 */
@Composable
private fun LightMapFallback() {
    val background = Color(ru.sodovaya.volty.presentation.map.LocalVoltyMapPalette.current.background)
    Box(Modifier.fillMaxSize().background(background))
}

/**
 * Light-theme HUD card opacity over the map. Raised from 0.72 / 0.85 after the themes review:
 * in direct sun the light map ground washes out, and the lower alphas let it through the cards.
 * The dark theme keeps its own (0.40 / 0.50) pair, set inline where the palette is built.
 */
internal const val LIGHT_HUD_SURFACE_ALPHA = 0.80f
internal const val LIGHT_HUD_SURFACE_STRONG_ALPHA = 0.90f
