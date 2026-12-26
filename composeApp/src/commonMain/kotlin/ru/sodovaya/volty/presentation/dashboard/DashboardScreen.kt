package ru.sodovaya.volty.presentation.dashboard

import ru.sodovaya.volty.domain.history.HistoryRecordingRouteStatus
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.sodovaya.volty.domain.model.Chemistry
import ru.sodovaya.volty.domain.model.BmsData
import ru.sodovaya.volty.domain.model.ConnectionState
import ru.sodovaya.volty.domain.model.cellCountOrNull
import ru.sodovaya.volty.presentation.common.CellGrid
import ru.sodovaya.volty.presentation.common.CellUiModel
import ru.sodovaya.volty.presentation.common.chemistryFraction
import ru.sodovaya.volty.presentation.common.GraphLinkButton
import ru.sodovaya.volty.presentation.common.MetricCard
import ru.sodovaya.volty.presentation.common.PowerRangeBar
import ru.sodovaya.volty.presentation.common.ResponsiveLayoutMode
import ru.sodovaya.volty.presentation.common.SparklineGraph
import ru.sodovaya.volty.presentation.common.VehiclePill
import ru.sodovaya.volty.presentation.common.voltyStatusColors
import ru.sodovaya.volty.presentation.common.SourcePreference
import ru.sodovaya.volty.presentation.common.vehicleSourceLabel
import ru.sodovaya.volty.presentation.common.responsiveLayoutMode
import ru.sodovaya.volty.util.formatFixed
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource
import volty.composeapp.generated.resources.Res
import volty.composeapp.generated.resources.bms_faults_title
import volty.composeapp.generated.resources.cells_section_title
import volty.composeapp.generated.resources.hero_ah_remaining
import volty.composeapp.generated.resources.hero_cycles_ah
import volty.composeapp.generated.resources.hero_cycles_count
import volty.composeapp.generated.resources.hero_charging_to_full
import volty.composeapp.generated.resources.hero_state_of_charge
import volty.composeapp.generated.resources.hero_to_empty
import volty.composeapp.generated.resources.hero_to_full
import volty.composeapp.generated.resources.metric_power
import volty.composeapp.generated.resources.metric_temperature
import volty.composeapp.generated.resources.metric_voltage
import volty.composeapp.generated.resources.mosfet_charge_off
import volty.composeapp.generated.resources.mosfet_charge_on
import volty.composeapp.generated.resources.mosfet_discharge_off
import volty.composeapp.generated.resources.mosfet_discharge_on
import volty.composeapp.generated.resources.no_battery
import volty.composeapp.generated.resources.power_last_5_min
import volty.composeapp.generated.resources.power_source_controller_estimate
import volty.composeapp.generated.resources.status_connected
import volty.composeapp.generated.resources.status_connecting
import volty.composeapp.generated.resources.status_disconnected
import volty.composeapp.generated.resources.status_idle
import volty.composeapp.generated.resources.status_reconnecting
import volty.composeapp.generated.resources.status_scanning
import volty.composeapp.generated.resources.battery_cell_voltage
import volty.composeapp.generated.resources.battery_voltage_value
import volty.composeapp.generated.resources.battery_power_value
import volty.composeapp.generated.resources.battery_current_value
import volty.composeapp.generated.resources.battery_charging
import volty.composeapp.generated.resources.battery_discharging
import volty.composeapp.generated.resources.battery_charge_current
import volty.composeapp.generated.resources.battery_discharge_current
import volty.composeapp.generated.resources.graph_current
import volty.composeapp.generated.resources.battery_range_min
import volty.composeapp.generated.resources.battery_range_peak
import volty.composeapp.generated.resources.battery_peak_charge
import volty.composeapp.generated.resources.battery_peak_discharge
import volty.composeapp.generated.resources.battery_eta_hours_minutes
import volty.composeapp.generated.resources.battery_eta_minutes
import volty.composeapp.generated.resources.battery_eta_no_battery
import volty.composeapp.generated.resources.battery_eta_no_capacity
import volty.composeapp.generated.resources.battery_eta_no_power
import volty.composeapp.generated.resources.battery_eta_no_voltage
import volty.composeapp.generated.resources.battery_eta_at_target
import volty.composeapp.generated.resources.battery_eta_no_soc
import volty.composeapp.generated.resources.battery_partial

@Composable
fun DashboardScreen(
    component: DashboardComponent,
    recordingRoute: HistoryRecordingRouteStatus = HistoryRecordingRouteStatus.IDLE,
) {
    val state by component.state.collectAsState()
    val data = state.data
    val vehicle = state.vehicle
    val chemistry = vehicle?.chemistry ?: Chemistry.LI_ION_NMC

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        val layoutMode = responsiveLayoutMode(maxWidth.value, maxHeight.value)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
        // BMS-first on THIS screen specifically: everything below renders cell
        // voltages, BMS faults and chemistry, so naming the battery is what
        // tells the user something. Ride leads with the controller for the
        // mirror-image reason. Same helper, same fallback chain — only the
        // order differs, and either way a single-source vehicle reads the same.
        // The em-dash is the "no vehicle connected at all" placeholder the
        // format string needs, exactly as before; it never stands in for a
        // real source.
        val bmsLabel = vehicleSourceLabel(vehicle, prefer = SourcePreference.BMS) ?: "—"
        val (statusLabel, statusColor) = when (val c = state.connection) {
            is ConnectionState.Connected -> ("● " + stringResource(Res.string.status_connected, bmsLabel)) to voltyStatusColors().connected
            is ConnectionState.Connecting -> ("● " + stringResource(Res.string.status_connecting)) to MaterialTheme.colorScheme.secondary
            is ConnectionState.Reconnecting -> ("● " + stringResource(Res.string.status_reconnecting, c.reason)) to MaterialTheme.colorScheme.secondary
            is ConnectionState.Failed -> ("● " + stringResource(Res.string.status_reconnecting, c.reason)) to MaterialTheme.colorScheme.error
            ConnectionState.Disconnected -> ("● " + stringResource(Res.string.status_disconnected)) to MaterialTheme.colorScheme.outline
            ConnectionState.Scanning -> ("● " + stringResource(Res.string.status_scanning)) to MaterialTheme.colorScheme.secondary
            ConnectionState.Idle -> ("● " + stringResource(Res.string.status_idle)) to MaterialTheme.colorScheme.outline
        }
        VehiclePill(
            name = vehicle?.name ?: stringResource(Res.string.no_battery),
            statusText = statusLabel,
            statusColor = statusColor,
            recordingRoute = recordingRoute,
            iconKey = vehicle?.vehicleType?.iconKey,
            onClick = component::onPillClicked
        )
        if (state.isPartial) {
            Text(
                stringResource(Res.string.battery_partial),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error
            )
        }
        // BMS faults — only shown when non-empty so the dashboard isn't cluttered
        if (data.bmsFaults.isNotEmpty()) {
            FaultsBanner(faults = data.bmsFaults)
        }

        // MOSFET state chips — quick at-a-glance health
        MosfetRow(
            chargeOn = data.chargeEnabled,
            dischargeOn = data.dischargeEnabled
        )

        if (layoutMode == ResponsiveLayoutMode.WIDE) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top
            ) {
                HeroCard(state, modifier = Modifier.weight(1f))
                PrimaryMetrics(state = state, data = data, modifier = Modifier.weight(1f))
            }
        } else {
            HeroCard(state)
            PrimaryMetrics(state = state, data = data)
        }

        // The primary metric cards stay together above so the wide branch can
        // place them beside the hero without changing their mapping. Secondary
        // telemetry remains below in the same scroll surface for both modes.


        // Wide sparkline
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(12.dp)
                .animateContentSize()
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(Res.string.power_last_5_min),
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        lineHeight = 14.sp,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                    )
                    // Graph is no longer a bottom tab — this is its entry point
                    // from the battery dashboard.
                    GraphLinkButton(onClick = component::onOpenGraph)
                }
                Spacer(Modifier.height(6.dp))
                SparklineGraph(
                    values = if (dashboardPower(data, state.motion)?.fromController == true) {
                        state.motionSparkline
                    } else {
                        state.sparkline
                    },
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                    minRange = 100f
                )
            }
        }

        BatteryDetails(state)

        // Branch summary block — one card per pack. Guarded by showBranches so a
        // single-pack battery renders exactly the pre-multi-pack dashboard.
        if (state.showBranches) {
            BranchesSection(
                packs = state.packs,
                chemistry = chemistry,
                onPackClicked = component::onPackClicked
            )
        }

        // Inline cells grid — compact renderer of all cell voltages. Multi-pack
        // batteries skip it: the aggregate list is a concatenation whose indices
        // match no physical cell, and per the design cells live on the branch
        // detail screen (an ET Max would otherwise dump 80 cells here).
        if (!state.showBranches && data.cellVoltages.isNotEmpty()) {
            DashboardCellsSection(
                voltages = data.cellVoltages,
                numbered = state.numberedCells,
                chemistry = chemistry,
                deltaMv = state.cellsDeltaMv,
                cellsMinV = state.cellsMinV,
                cellsMaxV = state.cellsMaxV
            )
        }
        }
    }

    if (state.sheetOpen) {
        VehicleSheet(
            saved = state.savedVehicles,
            activeId = state.vehicle?.id,
            onSwitch = component::onSwitchVehicle,
            onAdd = component::onAddBattery,
            onDisconnect = component::onDisconnect,
            onDismiss = component::onSheetDismiss
        )
    }
}

@Composable
private fun PrimaryMetrics(
    state: DashboardComponent.State,
    data: BmsData,
    modifier: Modifier = Modifier
) {
    val power = dashboardPower(data, state.motion)
    val reading = power?.reading
    val powerMin = if (power?.fromController == true) state.motionPowerMin else state.powerMin
    val powerPeak = if (power?.fromController == true) state.motionPowerPeak else state.powerPeak
    val charging = reading?.direction == BatteryDirection.CHARGE
    val surface = if (charging) Color(0xFF184D24) else MaterialTheme.colorScheme.surfaceContainer
    val ink = if (charging) Color(0xFFE8F5EA) else MaterialTheme.colorScheme.onSurface
    val direction = when (reading?.direction) {
        BatteryDirection.CHARGE -> stringResource(Res.string.battery_charging)
        BatteryDirection.DISCHARGE -> stringResource(Res.string.battery_discharging)
        else -> null
    }
    BatteryMetricPair(modifier, endColor = surface) {
        MetricCard(
            label = stringResource(Res.string.metric_voltage),
            // Zero is never a real pack voltage — it means "unknown": a
            // Begode without a smart BMS whose profile has no cell count
            // yet (the live-frame reading cannot be scaled honestly), or
            // no sample at all. Show a dash rather than "0.00 V".
            value = if (data.isConnected && data.voltage.isFinite() && data.voltage > 0f) {
                stringResource(Res.string.battery_voltage_value, fmt2(data.voltage))
            } else "—",
            modifier = Modifier.weight(1f),
            containerColor = Color.Transparent,
            sub = if (data.isConnected && data.voltage.isFinite() && data.voltage > 0f &&
                data.cellVoltages.isNotEmpty() && data.cellVoltages.all { it.isFinite() && it > 0f }) {
                // Cells in SERIES behind the aggregate voltage — not the raw
                // cell count. For a parallel multi-branch pack the cell list
                // is every branch's cells unioned (80 on a two-branch 40S
                // wheel) while the voltage is one branch's, so the raw count
                // would read "80s · 2.08 V/cell". Derive the series count
                // from the mean cell voltage instead, so count × per-cell
                // reconciles with the tile's own voltage. For a single pack
                // this equals cellVoltages.size exactly — unchanged.
                val perCell = data.cellVoltages.average().toFloat()
                val seriesCells =
                    if (perCell > 0f) (data.voltage / perCell).roundToInt()
                    else data.cellVoltages.size
                stringResource(Res.string.battery_cell_voltage, seriesCells, fmt2(perCell))
            } else null
        )
        MetricCard(
            label = stringResource(Res.string.metric_power),
            value = reading?.let { stringResource(Res.string.battery_power_value, it.magnitude) } ?: "—",
            modifier = Modifier.weight(1f),
            sub = listOfNotNull(
                direction,
                if (power?.fromController == true) stringResource(Res.string.power_source_controller_estimate) else null
            ).joinToString(" · ").ifEmpty { null },
            containerColor = Color.Transparent,
            onColor = ink,
            extra = {
                power?.let { dashboardRange(powerMin, powerPeak, it.dischargePositiveW) }?.let { range ->
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        PowerRangeBar(
                            min = range.start, peak = range.end, now = range.now,
                            modifier = Modifier.fillMaxWidth().height(12.dp),
                            track = ink.copy(alpha = 0.1f), fill = ink.copy(alpha = 0.32f),
                            marker = if (charging) ink else MaterialTheme.colorScheme.primary,
                        )
                        ReadingLine(
                            stringResource(if (range.mixed) Res.string.battery_peak_charge else Res.string.battery_range_min),
                            stringResource(Res.string.battery_power_value, fmt0(kotlin.math.abs(range.start))), ink
                        )
                        ReadingLine(
                            stringResource(if (range.mixed) Res.string.battery_peak_discharge else Res.string.battery_range_peak),
                            stringResource(Res.string.battery_power_value, fmt0(range.end)), ink
                        )
                    }
                }
            }
        )
    }
}

@Composable
private fun DashboardCellsSection(
    voltages: List<Float>,
    numbered: Boolean,
    chemistry: Chemistry,
    deltaMv: Int,
    cellsMinV: Float,
    cellsMaxV: Float
) {
    val cells = voltages.mapIndexed { i, v ->
        CellUiModel(
            index = i + 1,
            voltageV = v,
            rangeFraction = chemistryFraction(v, chemistry)
        )
    }
    val maxIdx = if (voltages.isEmpty()) -1 else voltages.indexOf(cellsMaxV)
    val minIdx = if (voltages.isEmpty()) -1 else voltages.indexOf(cellsMinV)
    val highlightSpread = deltaMv >= 30

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(12.dp)
    ) {
        Text(
            stringResource(Res.string.cells_section_title).uppercase(),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
        )
        Spacer(Modifier.height(8.dp))
        CellGrid(
            cells = cells,
            maxIdx = maxIdx,
            minIdx = minIdx,
            highlightSpread = highlightSpread,
            compact = true,
            numbered = numbered,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun MosfetRow(chargeOn: Boolean, dischargeOn: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        MosfetChip(
            label = stringResource(
                if (chargeOn) Res.string.mosfet_charge_on else Res.string.mosfet_charge_off
            ),
            on = chargeOn,
            modifier = Modifier.weight(1f)
        )
        MosfetChip(
            label = stringResource(
                if (dischargeOn) Res.string.mosfet_discharge_on else Res.string.mosfet_discharge_off
            ),
            on = dischargeOn,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun MosfetChip(label: String, on: Boolean, modifier: Modifier = Modifier) {
    val accent = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
    val container = if (on) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
    } else {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f)
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(container)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Filled dot for ON, hollow ring for OFF — readable even when red/green
        // is hard to tell apart (e.g. greyscale screenshot).
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(accent),
            contentAlignment = Alignment.Center
        ) {
            if (!on) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(RoundedCornerShape(2.5.dp))
                        .background(container)
                )
            }
        }
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun FaultsBanner(faults: List<String>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("!", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
            Text(
                stringResource(Res.string.bms_faults_title),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            faults.joinToString(" · "),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onErrorContainer
        )
    }
}

@Composable
private fun HeroCard(
    state: DashboardComponent.State,
    modifier: Modifier = Modifier
) {
    val data = state.data
    val socFraction = dashboardSocFraction(data)
    val socKnown = socFraction != null
    val v = state.vehicle
    val power = dashboardPower(data, state.motion)
    // Direction from short window (30 s) — switches fast on real flips, ignores
    // brief regen blips during a long discharge. We keep the per-vehicle long
    // window (state.avgPowerW) for the ETA magnitude below.
    val dirAvg = state.recentAvgPowerW
    val isCharging = when {
        dirAvg != null && dirAvg > 1f -> true
        dirAvg != null && dirAvg < -1f -> false
        else -> power?.dischargePositiveW?.let { it < -0.05f } ?: false
    }
    // Fixed darker-green palette for the charging hero so dynamic-color wallpapers
    // can't wash the card out. Other UI keeps the dynamic palette.
    val chargingContainer = Color(0xFF184D24) // dark forest green
    val chargingOn = Color(0xFFE8F5EA)        // near-white on-container
    val chargingAccent = Color(0xFF7FCB8A)    // mid green for bar + SOC %
    val containerColor = if (isCharging) chargingContainer else MaterialTheme.colorScheme.primaryContainer
    val onColor = if (isCharging) chargingOn else MaterialTheme.colorScheme.onPrimaryContainer
    val barColor = if (isCharging) chargingAccent else MaterialTheme.colorScheme.primary
    // `count > 0`, matching every other reader of a stored cell count
    // (VoltageSocEstimator, BegodeProtocol.inputVoltageOrNull,
    // withScaledBegodeLiveVoltage): the field is typeable again since Task 3,
    // and a typed literal "0" is `cellCount = 0`, not null — `nominalV = 0f`
    // would force `timeRemainingDescription` to a permanent "—" even though
    // the real live `data.voltage` fallback right below it is sitting there
    // unused, which is worse than the blank this guard already handles.
    val nominalV = v?.cellCountOrNull?.takeIf { it > 0 }?.let { count -> count * v.chemistry.nominalCellV }
        ?: data.voltage.takeIf { data.isConnected && it > 0f } ?: 0f
    val eta = dashboardEta(data, isCharging, state.avgPowerW, nominalV, isPartial = state.isPartial)
    val animatedContainer by animateColorAsState(
        targetValue = containerColor,
        animationSpec = tween(durationMillis = 400),
        label = "heroBg"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp, 36.dp, 28.dp, 36.dp))
            .background(animatedContainer)
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .animateContentSize()
    ) {
        Text(
            text = if (isCharging) stringResource(Res.string.hero_charging_to_full) else stringResource(Res.string.hero_state_of_charge),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = onColor.copy(alpha = 0.7f)
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicText(
                text = buildAnnotatedString {
                    append(dashboardSocValue(data))
                    if (socKnown) withStyle(SpanStyle(fontSize = 0.4.em, color = onColor.copy(alpha = 0.7f))) { append("%") }
                },
                modifier = Modifier.weight(0.58f),
                style = TextStyle(fontWeight = FontWeight.Medium, color = onColor),
                maxLines = 1, softWrap = false,
                autoSize = TextAutoSize.StepBased(24.sp, 80.sp, 1.sp),
            )
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.weight(0.42f)) {
                // Cycles, above the Ah block: an integer count for count-based BMS
                // (JK/JBD/Daly), or ANT's cumulative "total Ah cycle" in Ah.
                val cyclesText = when {
                    data.cycleCapacityAh > 0f ->
                        stringResource(Res.string.hero_cycles_ah, fmt0(data.cycleCapacityAh))
                    data.numCycles > 0 ->
                        stringResource(Res.string.hero_cycles_count, data.numCycles)
                    else -> null
                }
                if (cyclesText != null) {
                    Text(cyclesText, fontSize = 10.sp, lineHeight = 14.sp, textAlign = TextAlign.End, color = onColor.copy(alpha = 0.7f))
                }
                // Remaining / total on one line — remaining stays bold, total
                // lighter. A device that never reported a capacity (a Begode
                // wheel has no Ah counters at all) leaves it at 0 — showing a
                // fabricated "0.0 / 0.0" would be a lie, so render the "—"
                // placeholder this screen uses for unavailable values instead.
                val remainingAh = dashboardRemainingAh(data)
                if (remainingAh != null) {
                    BasicText(
                        text = buildAnnotatedString {
                            append(fmt1(remainingAh))
                            withStyle(SpanStyle(fontSize = 0.78.em, color = onColor.copy(alpha = 0.78f))) {
                                append(" / ${fmt1(data.capacity)}")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        style = TextStyle(fontWeight = FontWeight.SemiBold, color = onColor, textAlign = TextAlign.End),
                        maxLines = 1, softWrap = false,
                        autoSize = TextAutoSize.StepBased(10.sp, 20.sp, 1.sp),
                    )
                } else {
                    Text("—", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = onColor)
                }
                Text(stringResource(Res.string.hero_ah_remaining), fontSize = 10.sp, lineHeight = 14.sp, textAlign = TextAlign.End, color = onColor.copy(alpha = 0.7f))
            }
        }

        Spacer(Modifier.height(12.dp))
        if (socFraction != null) Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(onColor.copy(alpha = 0.1f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(socFraction)
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(barColor)
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!state.isPartial) Column(Modifier.weight(1f)) {
                val etaText = when (eta) {
                    is BatteryEta.Available -> {
                        val hours = eta.minutes / 60
                        val minutes = eta.minutes % 60
                        val duration = if (hours > 0) {
                            stringResource(Res.string.battery_eta_hours_minutes, hours, minutes)
                        } else stringResource(Res.string.battery_eta_minutes, minutes)
                        "≈ $duration"
                    }
                    is BatteryEta.Unavailable -> "—"
                }
                val etaLabel = when (eta) {
                    is BatteryEta.Available -> stringResource(
                        if (isCharging) Res.string.hero_to_full else Res.string.hero_to_empty,
                        eta.averagePowerW
                    )
                    is BatteryEta.Unavailable -> stringResource(when (eta.reason) {
                        BatteryEtaReason.BATTERY -> Res.string.battery_eta_no_battery
                        BatteryEtaReason.PARTIAL -> Res.string.battery_partial
                        BatteryEtaReason.SOC -> Res.string.battery_eta_no_soc
                        BatteryEtaReason.CAPACITY -> Res.string.battery_eta_no_capacity
                        BatteryEtaReason.POWER -> Res.string.battery_eta_no_power
                        BatteryEtaReason.VOLTAGE -> Res.string.battery_eta_no_voltage
                        BatteryEtaReason.TARGET -> Res.string.battery_eta_at_target
                    })
                }
                Text(etaText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = onColor)
                Text(etaLabel, fontSize = 10.sp, lineHeight = 14.sp, color = onColor.copy(alpha = 0.55f))
            }
            else Spacer(Modifier.weight(1f))
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                val current = dashboardCurrent(data)
                Text(
                    current?.let { stringResource(Res.string.battery_current_value, it.magnitude) } ?: "—",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = onColor
                )
                Text(
                    stringResource(when (current?.direction) {
                        BatteryDirection.CHARGE -> Res.string.battery_charge_current
                        BatteryDirection.DISCHARGE -> Res.string.battery_discharge_current
                        else -> Res.string.graph_current
                    }),
                    fontSize = 10.sp, lineHeight = 14.sp, textAlign = TextAlign.End, color = onColor.copy(alpha = 0.7f)
                )
            }
        }
    }
}

// --- Number formatting delegates to util.NumberFormat (KMP-safe, negative-correct) ---

private fun fmt0(v: Float): String = formatFixed(v, 0)
private fun fmt1(v: Float): String = formatFixed(v, 1)
private fun fmt2(v: Float): String = formatFixed(v, 2)
