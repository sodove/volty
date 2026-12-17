package ru.sodovaya.volty.presentation.ride

import ru.sodovaya.volty.domain.history.HistoryRecordingRouteStatus
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.sodovaya.volty.domain.alert.ActiveAlert
import ru.sodovaya.volty.domain.usecase.AlertKind
import ru.sodovaya.volty.domain.model.BmsData
import ru.sodovaya.volty.domain.model.ConnectionState
import ru.sodovaya.volty.domain.model.ControllerData
import ru.sodovaya.volty.domain.model.DashboardStyle
import ru.sodovaya.volty.domain.model.primaryController
import ru.sodovaya.volty.domain.stats.DutyLevel
import ru.sodovaya.volty.domain.stats.MotionReadings
import ru.sodovaya.volty.domain.stats.TempBands
import ru.sodovaya.volty.presentation.common.MetricCard
import ru.sodovaya.volty.presentation.common.SparklineGraph
import ru.sodovaya.volty.presentation.common.VehiclePill
import ru.sodovaya.volty.presentation.common.voltyStatusColors
import ru.sodovaya.volty.presentation.common.bmsTypeLabel
import ru.sodovaya.volty.presentation.common.ResponsiveLayoutMode
import ru.sodovaya.volty.presentation.common.responsiveLayoutMode
import ru.sodovaya.volty.presentation.dashboard.VehicleSheet
import ru.sodovaya.volty.presentation.nearby.SocialLiveState
import ru.sodovaya.volty.presentation.navigation.LightNavigationCallbacks
import ru.sodovaya.volty.presentation.navigation.LightNavigationState
import ru.sodovaya.volty.presentation.ride.gauge.RadialGauge
import ru.sodovaya.volty.presentation.video.rememberRideVideoOpener
import ru.sodovaya.volty.util.UnitFormatter
import ru.sodovaya.volty.util.UnitSystem
import ru.sodovaya.volty.util.formatFixed
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource
import volty.composeapp.generated.resources.Res
import volty.composeapp.generated.resources.no_battery
import volty.composeapp.generated.resources.ride_battery
import volty.composeapp.generated.resources.ride_consumption
import volty.composeapp.generated.resources.ride_consumption_avg
import volty.composeapp.generated.resources.ride_esc_temp
import volty.composeapp.generated.resources.ride_motor_temp
import volty.composeapp.generated.resources.ride_odometer
import volty.composeapp.generated.resources.ride_power
import volty.composeapp.generated.resources.ride_sample_rate_no_data
import volty.composeapp.generated.resources.ride_sample_rate_steady
import volty.composeapp.generated.resources.ride_sample_rate_warmup
import volty.composeapp.generated.resources.ride_speed_unknown
import volty.composeapp.generated.resources.ride_speed_gps_tag
import volty.composeapp.generated.resources.ride_speed_reason_mixed
import volty.composeapp.generated.resources.ride_speed_reason_no_firmware_speed
import volty.composeapp.generated.resources.ride_speed_reason_no_geometry
import volty.composeapp.generated.resources.ride_speed_reason_unknown
import volty.composeapp.generated.resources.ride_trip
import volty.composeapp.generated.resources.ride_uptime
import volty.composeapp.generated.resources.ride_faults_title
import volty.composeapp.generated.resources.ride_alerts_title
import volty.composeapp.generated.resources.ride_alert_duty
import volty.composeapp.generated.resources.ride_alert_wheel_pwm
import volty.composeapp.generated.resources.ride_alert_speed_kmh
import volty.composeapp.generated.resources.ride_alert_speed_mph
import volty.composeapp.generated.resources.ride_alert_motor_temp
import volty.composeapp.generated.resources.ride_alert_esc_temp
import volty.composeapp.generated.resources.ride_alert_battery_temp
import volty.composeapp.generated.resources.ride_alert_soc_low
import volty.composeapp.generated.resources.ride_alert_soc_cutoff
import volty.composeapp.generated.resources.ride_alert_cell_high
import volty.composeapp.generated.resources.ride_alert_cell_low
import volty.composeapp.generated.resources.ride_alert_cell_delta
import volty.composeapp.generated.resources.secondary_gauge_battery
import volty.composeapp.generated.resources.secondary_gauge_consumption
import volty.composeapp.generated.resources.secondary_gauge_current
import volty.composeapp.generated.resources.secondary_gauge_duty
import volty.composeapp.generated.resources.secondary_gauge_esc_temp
import volty.composeapp.generated.resources.secondary_gauge_motor_temp
import volty.composeapp.generated.resources.secondary_gauge_power
import volty.composeapp.generated.resources.status_connected
import volty.composeapp.generated.resources.status_mixed
import volty.composeapp.generated.resources.status_controller_unavailable
import volty.composeapp.generated.resources.status_source_neutral
import volty.composeapp.generated.resources.status_connecting
import volty.composeapp.generated.resources.status_disconnected
import volty.composeapp.generated.resources.status_idle
import volty.composeapp.generated.resources.status_reconnecting
import volty.composeapp.generated.resources.tab_graph
import volty.composeapp.generated.resources.tab_nearby
import volty.composeapp.generated.resources.video_title
import org.koin.compose.koinInject
import volty.composeapp.generated.resources.status_scanning
import volty.composeapp.generated.resources.controller_issue_not_reported
import volty.composeapp.generated.resources.controller_issue_not_understood
import volty.composeapp.generated.resources.controller_issue_partial
import volty.composeapp.generated.resources.controller_issue_write_failed
import volty.composeapp.generated.resources.controller_issue_reconnecting

/**
 * The Ride dashboard — the app's home screen for a vehicle with a motor
 * controller. Per the locked design (`docs/design/ride-dashboard-mockup.html`),
 * a vehicle picks one of three renderers via [DashboardStyle]:
 *  - [DashboardStyle.CLEAN]: vehicle pill, a concentric speedo hero, a 2x2
 *    metric cluster, a consumption card with a sparkline.
 *  - [DashboardStyle.CLASSIC]: [ClassicRideCluster], an eight-dial overlapping
 *    VESC-style cluster.
 *  - [DashboardStyle.LIGHT]: a map-first dark telemetry HUD with dual side arcs,
 *    a compact bottom telemetry strip and a battery line.
 *
 * All styles share the vehicle pill, the Graph link, and the monospace
 * odo/trip/uptime strip.
 */
@Composable
fun RideDashboardScreen(
    component: RideDashboardComponent,
    mapLayer: (@Composable () -> Unit)? = null,
    onOpenBattery: () -> Unit = {},
    onOpenNearby: () -> Unit = {},
    onOpenGroupMap: () -> Unit = {},
    onRecenterMap: () -> Unit = {},
    gpsSpeedKmh: Float? = null,
    nearbyMap: ru.sodovaya.volty.presentation.root.nearby.NearbyChannelMapState = ru.sodovaya.volty.presentation.root.nearby.NearbyChannelMapState(),
    nearbyVoice: ru.sodovaya.volty.presentation.root.nearby.NearbyVoiceView = ru.sodovaya.volty.presentation.root.nearby.NearbyVoiceView(),
    nearbySharing: ru.sodovaya.volty.presentation.root.nearby.NearbySharingView = ru.sodovaya.volty.presentation.root.nearby.NearbySharingView(),
    onOpenConversation: () -> Unit = {},
    navigationState: LightNavigationState? = null,
    navigationCallbacks: LightNavigationCallbacks? = null,
    recordingRoute: HistoryRecordingRouteStatus = HistoryRecordingRouteStatus.IDLE,
) {
    val state by component.state.collectAsState()
    val vehicle = state.vehicle
    val motion = state.motion
    val units = state.units

    // Session-local trackers, not part of RideDashboardComponent.State: keyed
    // on the vehicle id so switching vehicles starts each one fresh, without the
    // component needing to know about per-screen presentation history. Every
    // update below lives in a LaunchedEffect keyed on the incoming sample rather
    // than mutating state directly during composition.
    var sessionMaxSpeedKmh by remember(vehicle?.id) { mutableStateOf(0f) }
    var sessionMaxDutyPercent by remember(vehicle?.id) { mutableStateOf(0f) }
    val displayedSpeedKmh = LightDashboardMapper.speedKmh(motion, gpsSpeedKmh)
    LaunchedEffect(vehicle?.id, motion.timestamp, gpsSpeedKmh) {
        if (displayedSpeedKmh != null && displayedSpeedKmh > sessionMaxSpeedKmh) {
            sessionMaxSpeedKmh = displayedSpeedKmh
        }
        MotionReadings.dutyPercent(motion)?.takeIf { motion.isConnected && it.isFinite() }?.let { duty ->
            if (duty > sessionMaxDutyPercent) sessionMaxDutyPercent = duty
        }
    }
    // Never zero: the hero always has at least a 70 km/h scale to draw against.
    val vehicleMaxSpeed = max(70f, ceil(sessionMaxSpeedKmh / 10f) * 10f)

    // Classic's Current and Power dials no longer scale from a session tracker HERE. Their range is
    // learned per VEHICLE and persisted (`G §9.2`), which needs a spike guard and a database write —
    // neither of which is provable inside a LaunchedEffect (Task 6's ledger). Both now arrive
    // already quantised, on the state, from DefaultRideDashboardComponent: state.currentRangeA /
    // state.powerRangeW. The screen is a renderer.
    //
    // The speed tracker above stays where it is: its scale is per-session by design and Part B
    // §15.3 item 1 already tracks lifting it out.

    val recentSpeeds = remember(vehicle?.id) { mutableStateListOf<Float>() }
    LaunchedEffect(vehicle?.id, motion.timestamp, gpsSpeedKmh) {
        if (displayedSpeedKmh != null) {
            recentSpeeds.add(displayedSpeedKmh)
            while (recentSpeeds.size > SPARKLINE_MAX_POINTS) recentSpeeds.removeAt(0)
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .then(if (state.style == DashboardStyle.LIGHT) Modifier else Modifier.statusBarsPadding())
    ) {
        val layoutMode = responsiveLayoutMode(maxWidth.value, maxHeight.value)
        val lightMode = lightLayoutMode(maxWidth.value, maxHeight.value)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (state.style == DashboardStyle.LIGHT) Modifier else Modifier.verticalScroll(rememberScrollState()))
                .background(
                    when {
                        state.style != DashboardStyle.LIGHT -> MaterialTheme.colorScheme.background
                        // Retraction: this was a fixed navy (#07131E) in both themes.
                        mapLayer == null -> Color(ru.sodovaya.volty.presentation.map.LocalVoltyMapPalette.current.background)
                        else -> Color.Transparent
                    }
                )
                .padding(if (state.style == DashboardStyle.LIGHT) 0.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
        // The configured primary controller is not enough evidence for this
        // label: on a mixed connection it can be the one source that never
        // produced a frame. The component supplies types only after their
        // source reported successfully.
        val connectionSummary = state.connectionSummary
        val sourceLabel = when (connectionSummary.pillSource) {
            RideConnectionSummary.PillSource.CONTROLLER -> connectionSummary.reportedControllerType?.label
            RideConnectionSummary.PillSource.BATTERY -> connectionSummary.reportedBatteryType?.let { bmsTypeLabel(it) }
            RideConnectionSummary.PillSource.NEUTRAL -> null
        } ?: stringResource(Res.string.status_source_neutral)
        val controllerIssueLabel = when (connectionSummary.controllerIssue) {
            RideConnectionSummary.ControllerIssue.RECONNECTING ->
                stringResource(
                    Res.string.controller_issue_reconnecting,
                    connectionSummary.controllerIssueReason.orEmpty()
                )
            RideConnectionSummary.ControllerIssue.WRITE_FAILED ->
                stringResource(Res.string.controller_issue_write_failed)
            RideConnectionSummary.ControllerIssue.NOT_UNDERSTOOD ->
                stringResource(Res.string.controller_issue_not_understood)
            RideConnectionSummary.ControllerIssue.PARTIAL ->
                stringResource(Res.string.controller_issue_partial)
            RideConnectionSummary.ControllerIssue.NOT_REPORTED ->
                stringResource(Res.string.controller_issue_not_reported)
            null -> ""
        }
        val (statusLabel, statusColor) = when (val c = state.connection) {
            is ConnectionState.Connected -> when (connectionSummary.kind) {
                RideConnectionSummary.Kind.CONNECTED ->
                    ("● " + stringResource(Res.string.status_connected, sourceLabel)) to voltyStatusColors().connected
                RideConnectionSummary.Kind.MIXED ->
                    ("● " + stringResource(Res.string.status_mixed, sourceLabel, controllerIssueLabel)) to MaterialTheme.colorScheme.secondary
                RideConnectionSummary.Kind.CONTROLLER_UNAVAILABLE ->
                    ("● " + stringResource(Res.string.status_controller_unavailable, controllerIssueLabel)) to MaterialTheme.colorScheme.error
            }
            is ConnectionState.Connecting ->
                ("● " + stringResource(Res.string.status_connecting)) to MaterialTheme.colorScheme.secondary
            is ConnectionState.Reconnecting ->
                ("● " + stringResource(Res.string.status_reconnecting, c.reason)) to MaterialTheme.colorScheme.secondary
            is ConnectionState.Failed ->
                ("● " + stringResource(Res.string.status_reconnecting, c.reason)) to MaterialTheme.colorScheme.error
            ConnectionState.Disconnected ->
                ("● " + stringResource(Res.string.status_disconnected)) to MaterialTheme.colorScheme.outline
            ConnectionState.Scanning ->
                ("● " + stringResource(Res.string.status_scanning)) to MaterialTheme.colorScheme.secondary
            ConnectionState.Idle ->
                ("● " + stringResource(Res.string.status_idle)) to MaterialTheme.colorScheme.outline
        }
        if (state.style != DashboardStyle.LIGHT) {
            VehiclePill(
                name = vehicle?.name ?: stringResource(Res.string.no_battery),
                statusText = statusLabel,
                statusColor = statusColor,
                recordingRoute = recordingRoute,
                iconKey = vehicle?.vehicleType?.iconKey,
                onClick = component::onPillClicked
            )
        }

        if (state.faults.isNotEmpty() && rideFaultPlacement(state.style) == RideFaultPlacement.INLINE) {
            RideFaultsBanner(state.faults, units = state.units)
        }

            when (state.style) {
                DashboardStyle.CLEAN -> {
                    if (layoutMode == ResponsiveLayoutMode.WIDE) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            RideHero(
                                state = state,
                                vehicleMaxSpeed = vehicleMaxSpeed,
                                gpsSpeedKmh = gpsSpeedKmh,
                                modifier = Modifier.weight(1f)
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                MetricCluster(motion = motion, battery = state.battery, state = state)
                                ConsumptionCard(
                                    motion = motion,
                                    sessionWhPerKm = state.sessionWhPerKm,
                                    sessionWhPerKmSynthesised = state.sessionWhPerKmSynthesised,
                                    recentSpeeds = recentSpeeds
                                )
                            }
                        }
                    } else {
                        RideHero(state = state, vehicleMaxSpeed = vehicleMaxSpeed, gpsSpeedKmh = gpsSpeedKmh)
                        MetricCluster(motion = motion, battery = state.battery, state = state)
                        ConsumptionCard(
                            motion = motion,
                            sessionWhPerKm = state.sessionWhPerKm,
                            sessionWhPerKmSynthesised = state.sessionWhPerKmSynthesised,
                            recentSpeeds = recentSpeeds
                        )
                    }
                }
                DashboardStyle.CLASSIC -> ClassicRideCluster(
                    state = state,
                    maxSpeedKmh = vehicleMaxSpeed,
                    modifier = Modifier.fillMaxWidth(),
                    gpsSpeedKmh = gpsSpeedKmh
                )
                DashboardStyle.LIGHT -> LightRideDashboard(
                    recordingRoute = recordingRoute,
                    component = component,
                    state = state,
                    maxSpeedKmh = vehicleMaxSpeed,
                    recentSpeeds = recentSpeeds,
                    layoutMode = lightMode,
                    modifier = Modifier.fillMaxWidth(),
                    faults = state.faults,
                    statusColor = statusColor,
                    mapLayer = mapLayer,
                    onOpenBattery = onOpenBattery,
                    onOpenNearby = onOpenNearby,
                    onOpenGroupMap = onOpenGroupMap,
                    onRecenterMap = onRecenterMap,
                    onOpenGraph = component::onOpenGraph,
                    rideMaxSpeedKmh = sessionMaxSpeedKmh,
                    rideMaxDutyPercent = sessionMaxDutyPercent,
                    gpsSpeedKmh = gpsSpeedKmh,
                    nearbyMap = nearbyMap,
                    nearbyVoice = nearbyVoice,
                    nearbySharing = nearbySharing,
                    onOpenConversation = onOpenConversation,
                    navigationState = navigationState,
                    navigationCallbacks = navigationCallbacks,
                )
            }

        if (state.style != DashboardStyle.LIGHT) {
            RideDashboardActions(onOpenNearby = onOpenNearby, onOpenGraph = component::onOpenGraph)

            OdometerStrip(motion = motion, units = units, uptimeSeconds = state.uptimeSeconds)
            TelemetryRateReadout(state)
        }
        }
    }

    if (state.sheetOpen) {
        VehicleSheet(
            saved = state.savedVehicles,
            activeId = state.vehicle?.id,
            onSwitch = component::onSwitchVehicle,
            onAdd = component::onAddVehicle,
            onDisconnect = component::onDisconnect,
            onDismiss = component::onSheetDismiss
        )
    }
}

@Composable
private fun RideDashboardActions(onOpenNearby: () -> Unit, onOpenGraph: () -> Unit) {
    val openCamera = rememberRideVideoOpener()
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RideDashboardAction(
                icon = Icons.Default.Videocam,
                label = stringResource(Res.string.video_title),
                onClick = openCamera,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            RideDashboardAction(
                icon = Icons.Default.Groups,
                label = stringResource(Res.string.tab_nearby),
                onClick = onOpenNearby,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            RideDashboardAction(
                icon = Icons.Default.ShowChart,
                label = stringResource(Res.string.tab_graph),
                onClick = onOpenGraph,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
    }
}

@Composable
private fun RideDashboardAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceContainerHigh)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, tint = colors.primary, modifier = Modifier.size(20.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurface,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun RideFaultsBanner(
    faults: List<RideDashboardComponent.FaultEntry>,
    units: UnitSystem,
    modifier: Modifier = Modifier,
) {
    // The container colour is the stack's worst severity (bannerTone): the same red as ever for
    // faults and CRITICAL alerts, the fixed amber status pair when only warnings are listed. Which is which
    // is decided in AlertBannerRow.kt; this only paints it.
    val (container, onContainer) = when (bannerTone(faults)) {
        BannerTone.ERROR -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        BannerTone.WARNING -> voltyStatusColors().let { it.warnContainer to it.onWarnContainer }
    }
    Column(
        modifier = Modifier
            .then(modifier)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(container)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("!", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = onContainer)
            Text(
                stringResource(
                    if (bannerTitleIsFaults(faults)) Res.string.ride_faults_title else Res.string.ride_alerts_title
                ),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = onContainer.copy(alpha = 0.85f)
            )
        }
        Spacer(Modifier.height(4.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            faults.forEach { fault ->
                val label = fault.alert?.let { alertRowLabel(it, units) } ?: fault.message
                Text(
                    text = if (fault.occurrences > 1) "$label ×${fault.occurrences}" else label,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = onContainer
                )
            }
        }
    }
}

/** "ШИМ 87 %", "Скорость 52 км/ч", "Заряд 14 %" ... - the template per kind, the number from [alertBannerNumber]. */
@Composable
private fun alertRowLabel(alert: ActiveAlert, units: UnitSystem): String {
    // The wheel's own alarm has no number in its words: the wheel says it is over ITS threshold, whatever that is.
    if (alert.kind == AlertKind.WHEEL_PWM_ALARM) return stringResource(Res.string.ride_alert_wheel_pwm)
    val number = alertBannerNumber(alert.kind, alert.peakValue, units)
    val template = when (alert.kind) {
        AlertKind.DUTY_HIGH -> Res.string.ride_alert_duty
        AlertKind.SPEED_HIGH ->
            if (units == UnitSystem.IMPERIAL) Res.string.ride_alert_speed_mph else Res.string.ride_alert_speed_kmh
        AlertKind.MOTOR_TEMP_HIGH -> Res.string.ride_alert_motor_temp
        AlertKind.ESC_TEMP_HIGH -> Res.string.ride_alert_esc_temp
        AlertKind.TEMPERATURE_WARN, AlertKind.TEMPERATURE_HIGH -> Res.string.ride_alert_battery_temp
        AlertKind.SOC_LOW -> Res.string.ride_alert_soc_low
        AlertKind.SOC_CUTOFF -> Res.string.ride_alert_soc_cutoff
        AlertKind.CELL_HIGH -> Res.string.ride_alert_cell_high
        AlertKind.CELL_LOW -> Res.string.ride_alert_cell_low
        AlertKind.CELL_DELTA -> Res.string.ride_alert_cell_delta
        // Not alerts the tracker ever reports; faults have their own rows.
        AlertKind.DISCONNECT, AlertKind.CHARGE_COMPLETE, AlertKind.CONTROLLER_FAULT, AlertKind.BMS_FAULT,
        AlertKind.WHEEL_PWM_ALARM ->
            return alert.kind.name
    }
    return stringResource(template, number)
}

@Composable
private fun TelemetryRateReadout(state: RideDashboardComponent.State) {
    val text = when (state.sampleRatePhase) {
        SampleCadencePhase.NO_SAMPLES -> stringResource(Res.string.ride_sample_rate_no_data)
        SampleCadencePhase.WARMUP -> stringResource(
            Res.string.ride_sample_rate_warmup,
            state.sampleRateHz?.let { formatFixed(it, 1) } ?: "—"
        )
        SampleCadencePhase.STEADY -> stringResource(
            Res.string.ride_sample_rate_steady,
            state.sampleRateHz?.let { formatFixed(it, 1) } ?: "—"
        )
    }
    Text(
        text = text,
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace
    )
}

private const val SPARKLINE_MAX_POINTS = 40

/** Shared severity->colour mapping, reused by [ClassicRideCluster] so both renderers agree. */
@Composable
internal fun severityColor(level: DutyLevel): Color = when (level) {
    DutyLevel.NORMAL -> MaterialTheme.colorScheme.primary
    DutyLevel.WARN -> voltyStatusColors().warn
    DutyLevel.CRITICAL -> MaterialTheme.colorScheme.error
}

@Composable
private fun RideHero(
    state: RideDashboardComponent.State,
    vehicleMaxSpeed: Float,
    modifier: Modifier = Modifier,
    gpsSpeedKmh: Float? = null
) {
    val motion = state.motion
    // Defect 1 fix: state.secondaryReadout (computed by RideDashboardComponent, which is not
    // Composable) carries SecondaryGaugeMapper's default, unlocalized label — that's how the
    // hardcoded, sometimes-bilingual "DUTY · ШИМ" leaked onto the hero's inner ring. Mirrors
    // ClassicRideCluster/ClassicDialSpecs: the pure mapper stays Compose-free, and the Composable
    // that actually renders resolves the same string_gauge_* keys Classic's dial faces use and
    // recomputes the readout with them, so both renderers agree on language for the same metric.
    val secondaryLabels = SecondaryGaugeLabels(
        duty = stringResource(Res.string.secondary_gauge_duty).uppercase(),
        battery = stringResource(Res.string.secondary_gauge_battery).uppercase(),
        power = stringResource(Res.string.secondary_gauge_power).uppercase(),
        current = stringResource(Res.string.secondary_gauge_current).uppercase(),
        motorTemp = stringResource(Res.string.secondary_gauge_motor_temp).uppercase(),
        escTemp = stringResource(Res.string.secondary_gauge_esc_temp).uppercase(),
        consumption = stringResource(Res.string.secondary_gauge_consumption).uppercase()
    )
    // The two learned dial widths travel with the recomputed readout: this call exists only to
    // resolve the LABELS in the rider's language, so everything else it passes must match what the
    // component already computed — a range dropped here would give the Clean hero a different scale
    // from the Classic dial for the same vehicle (`G §9.2`).
    val secondary = SecondaryGaugeMapper.map(
        state.secondary, motion, state.battery, state.units, secondaryLabels,
        currentRangeA = state.currentRangeA, powerRangeW = state.powerRangeW,
        rangeLabel = localizedRangeLabel(state.range, state.units)
    )
    // Through the mapper, not `motion.speedKmh / vehicleMaxSpeed`: an unobserved
    // speed is 0f in the field, so the raw division drew a confident empty ring
    // beside the `—` the readout below already showed (`G §9`, Part I Task 6).
    val speedFraction = CleanMetricMapper.heroSpeedFraction(motion, vehicleMaxSpeed, gpsSpeedKmh)
    val heroSpeed = CleanMetricMapper.heroSpeed(motion, gpsSpeedKmh)
    val secondaryColor = severityColor(secondary.severity)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            RadialGauge(
                speedFraction = speedFraction,
                secondaryFraction = secondary.fraction,
                speedColor = MaterialTheme.colorScheme.primary,
                secondaryColor = secondaryColor,
                trackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size(250.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (heroSpeed != null) UnitFormatter.speedUnit(state.units).uppercase() +
                            (if (heroSpeed.source == RideSpeedSource.GPS) " · " + stringResource(Res.string.ride_speed_gps_tag) else "")
                        else stringResource(Res.string.ride_speed_unknown),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 2.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    )
                    Text(
                        text = CleanMetricMapper.heroSpeedValue(motion, state.units, gpsSpeedKmh),
                        style = MaterialTheme.typography.displayLarge.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = secondary.label,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    )
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = secondary.value,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = secondaryColor
                        )
                        Text(
                            text = secondary.unit,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                    }
                    secondary.subLabel?.let {
                        Text(
                            text = it,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                    }
                }
            }
        }
        SpeedUnknownReasonLine(motion, gpsSpeedKmh)
    }
}

@Composable
internal fun SpeedUnknownReasonLine(motion: ControllerData, gpsSpeedKmh: Float? = null) {
    val key = CleanMetricMapper.speedUnknownReasonKey(motion, gpsSpeedKmh) ?: return
    val text = when (key) {
        CleanMetricMapper.SpeedUnknownReasonKey.NO_WHEEL_GEOMETRY -> stringResource(Res.string.ride_speed_reason_no_geometry)
        CleanMetricMapper.SpeedUnknownReasonKey.FIRMWARE_DID_NOT_REPORT -> stringResource(Res.string.ride_speed_reason_no_firmware_speed)
        CleanMetricMapper.SpeedUnknownReasonKey.MIXED -> stringResource(Res.string.ride_speed_reason_mixed)
        CleanMetricMapper.SpeedUnknownReasonKey.UNKNOWN -> stringResource(Res.string.ride_speed_reason_unknown)
    }
    Text(
        text = text,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 11.sp
    )
}

@Composable
private fun MetricCluster(motion: ControllerData, battery: BmsData, state: RideDashboardComponent.State) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)
        ) {
            MetricCard(
                label = stringResource(Res.string.ride_power),
                value = CleanMetricMapper.powerValue(motion),
                sub = CleanMetricMapper.powerSub(motion),
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
            MetricCard(
                label = stringResource(Res.string.ride_battery),
                value = CleanMetricMapper.batterySocValue(battery),
                sub = CleanMetricMapper.batteryCardSub(
                    battery, localizedRangeLabel(state.range, state.units), state.secondary
                ),
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)
        ) {
            // Both temperatures come off MotionReadings like every other motion
            // read on this screen, so the card's text and its severity dot are
            // decided by one nullable rather than by a value-and-flag pair each
            // call site re-pairs for itself.
            val escTemp = MotionReadings.escTempC(motion)
            val motorTemp = MotionReadings.motorTempC(motion)
            TempMetricCard(
                label = stringResource(Res.string.ride_esc_temp),
                valueC = escTemp,
                severity = escTemp?.let { TempBands.escLevel(it) } ?: DutyLevel.NORMAL,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
            TempMetricCard(
                label = stringResource(Res.string.ride_motor_temp),
                valueC = motorTemp,
                severity = motorTemp?.let { TempBands.motorLevel(it, known = true) } ?: DutyLevel.NORMAL,
                modifier = Modifier.weight(1f).fillMaxHeight()
            )
        }
    }
}

@Composable
private fun TempMetricCard(
    label: String,
    // Null when no sensor reported — MotionReadings' encoding, rendered as
    // UNKNOWN_READOUT. Replaces the value-and-`known`-flag pair this used to
    // take: two parameters that could disagree, re-paired at every call site.
    valueC: Float?,
    severity: DutyLevel,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier) {
        MetricCard(
            label = label,
            value = valueC.readoutOr { "${it.roundToInt()}°C" },
            modifier = Modifier.fillMaxSize()
        )
        // Small severity dot, top-right — the mockup's `.tstripe` corner marker.
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp)
                .size(8.dp)
                .clip(CircleShape)
                .background(severityColor(severity))
        )
    }
}

@Composable
private fun ConsumptionCard(
    motion: ControllerData,
    sessionWhPerKm: Float?,
    sessionWhPerKmSynthesised: Boolean,
    recentSpeeds: List<Float>
) {
    // Both strings come from CleanMetricMapper rather than being formatted here:
    // Compose is not unit-testable in this repo, and these two readouts are where
    // `G §9`'s "0.0 kW" and `§9.1`'s "avg 0.0 Wh/km" lived.
    val instantConsumption = CleanMetricMapper.instantConsumptionValue(motion)
    val sessionConsumption =
        CleanMetricMapper.sessionConsumptionValue(sessionWhPerKm, sessionWhPerKmSynthesised)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(Res.string.ride_consumption).uppercase(),
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
            )
            if (sessionConsumption != null) {
                Text(
                    text = stringResource(Res.string.ride_consumption_avg, sessionConsumption),
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = instantConsumption,
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                ),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = " Wh/km",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 3.dp)
            )
        }
        Spacer(Modifier.height(6.dp))
        SparklineGraph(
            values = recentSpeeds,
            modifier = Modifier.fillMaxWidth().height(28.dp)
        )
    }
}

@Composable
private fun OdometerStrip(motion: ControllerData, units: UnitSystem, uptimeSeconds: Long) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        StripCell(
            label = stringResource(Res.string.ride_odometer),
            value = RideDistanceMapper.odometerValue(motion, units),
            modifier = Modifier.weight(1f)
        )
        StripDivider()
        StripCell(
            label = stringResource(Res.string.ride_trip),
            value = RideDistanceMapper.tripValue(motion, units),
            modifier = Modifier.weight(1f)
        )
        StripDivider()
        StripCell(
            label = stringResource(Res.string.ride_uptime),
            value = formatUptime(uptimeSeconds),
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun StripDivider() {
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .width(1.dp)
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
    )
}

@Composable
private fun StripCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label.uppercase(),
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            fontFamily = FontFamily.Monospace,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/** "H:MM:SS", zero-padded — matches the mockup's monospace uptime cell. */
private fun formatUptime(totalSeconds: Long): String {
    val s = totalSeconds.coerceAtLeast(0L)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return "${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}:${sec.toString().padStart(2, '0')}"
}
