package ru.sodovaya.volty.presentation.picker

import ru.sodovaya.volty.presentation.common.VehicleMark
import ru.sodovaya.volty.presentation.common.RideLandscape
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.animation.expandVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import org.jetbrains.compose.resources.stringResource
import ru.sodovaya.volty.domain.model.DemoProfile
import ru.sodovaya.volty.domain.model.Vehicle
import ru.sodovaya.volty.domain.model.primaryAddress
import ru.sodovaya.volty.presentation.history.HistoryTotalKind
import ru.sodovaya.volty.presentation.history.text
import ru.sodovaya.volty.presentation.vehicle.*
import ru.sodovaya.volty.util.formatFixed
import volty.composeapp.generated.resources.*

private const val GLANCE_REVEAL_MILLIS = 220

/**
 * The cold picker as a garage: saved vehicles first, with what was recorded last, and the scan quietly
 * marking which of them are nearby. New devices and demo sit below, small.
 */
@OptIn(ExperimentalTime::class)
@Composable
internal fun GarageScreen(component: PickerComponent, state: PickerComponent.State) {
    val inRange = state.myInRange.map { it.id }.toSet()
    val layout = garageLayout(state.saved, inRange)
    val now = remember { Clock.System.now().toEpochMilliseconds() }
    // Keep one reveal clock above the lazy items so newly composed cards join it in progress.
    val glanceAlpha = animateFloatAsState(
        targetValue = if (state.glancesLoaded) 1f else 0f,
        animationSpec = tween(GLANCE_REVEAL_MILLIS),
        label = "garage recorded data",
    )
    val glanceModifier = Modifier.graphicsLayer { alpha = glanceAlpha.value }
    fun connect(v: Vehicle) = if (v.id in inRange) component.onConnectKnown(v) else component.onConnectSaved(v)

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(Res.string.garage_title), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    if (state.saved.isNotEmpty()) Text(stringResource(Res.string.garage_count, state.saved.size),
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                ScanChip(found = state.myInRange.size + state.otherNearby.size)
            }
        }
        state.error?.let { error -> item {
            Text(stringResource(Res.string.picker_error, error), color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
        } }
        val hero = layout.hero
        if (hero == null && state.savedLoaded) item { EmptyGarage(component::onAddNewBattery) }
        if (hero != null) item(key = "hero-" + hero.id) {
            HeroCard(hero, state.glances[hero.id], hero.id in inRange, state.glancesLoaded, now,
                modifier = Modifier.animateItem(fadeInSpec = tween(GLANCE_REVEAL_MILLIS), placementSpec = null),
                glanceModifier = glanceModifier,
                connecting = state.connecting == hero.primaryAddress,
                onConnect = { connect(hero) }, onDetails = { component.onOpenSaved(hero) })
        }
        if (layout.others.isNotEmpty()) {
            item(key = "garage-more-label") { SectionLabel(stringResource(Res.string.garage_more)) }
            item(key = "garage-more") {
                ElevatedCard(shape = RoundedCornerShape(20.dp)) {
                    layout.others.forEachIndexed { i, v ->
                        key(v.id) {
                            if (i > 0) HorizontalDivider(Modifier.padding(start = 64.dp), color = MaterialTheme.colorScheme.outlineVariant)
                            GarageRow(v, state.glances[v.id], v.id in inRange, now, glanceModifier) { component.onOpenSaved(v) }
                        }
                    }
                }
            }
        }
        pickerScanItems(state, component) {
            SectionLabel(stringResource(Res.string.garage_new_nearby))
        }
        if (state.savedLoaded) item(key = "garage-actions") {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (hero != null) OutlinedButton(onClick = component::onAddNewBattery,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(16.dp)) {
                    Text(stringResource(Res.string.garage_add_vehicle))
                }
                var demosOpen by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { demosOpen = true }) {
                        Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(Res.string.garage_try_demo))
                    }
                    DropdownMenu(expanded = demosOpen, onDismissRequest = { demosOpen = false }) {
                        DropdownMenuItem(text = { Text(stringResource(Res.string.garage_demo_scooter)) },
                            leadingIcon = { VehicleMark("scooter", Modifier.size(28.dp)) },
                            onClick = { demosOpen = false; component.onTryDemo(DemoProfile.SCOOTER) })
                        DropdownMenuItem(text = { Text(stringResource(Res.string.garage_demo_wheel)) },
                            leadingIcon = { VehicleMark("unicycle", Modifier.size(28.dp)) },
                            onClick = { demosOpen = false; component.onTryDemo(DemoProfile.WHEEL) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ScanChip(found: Int) {
    val pulse = rememberInfiniteTransition()
    val a by pulse.animateFloat(0.35f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse))
    Row(Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(8.dp).alpha(a).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
        Text(if (found > 0) stringResource(Res.string.garage_found, found) else stringResource(Res.string.garage_scanning),
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
}

@Composable
private fun HeroCard(vehicle: Vehicle, glance: VehicleGlance?, near: Boolean, loaded: Boolean, now: Long,
    modifier: Modifier, glanceModifier: Modifier, connecting: Boolean, onConnect: () -> Unit, onDetails: () -> Unit) {
    ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = modifier.fillMaxWidth().clickable(onClick = onDetails)) {
        Box(Modifier.fillMaxWidth().heightIn(min = 126.dp), contentAlignment = Alignment.CenterStart) {
            RideLandscape(Modifier.matchParentSize())
            VehicleMark(vehicle.iconKey, Modifier.align(Alignment.CenterEnd).fillMaxWidth(.35f)
                .height(110.dp).padding(end = 16.dp))
            Column(Modifier.fillMaxWidth(.67f).padding(start = 18.dp, top = 18.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(vehicle.name, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.titleLarge.copy(lineBreak = androidx.compose.ui.text.style.LineBreak.Heading),
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                NearPill(near)
            }
        }
        Column(Modifier.padding(16.dp)) {
            Row(glanceModifier.animateContentSize(tween(GLANCE_REVEAL_MILLIS)),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.Schedule, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                val distance = glance?.total(HistoryTotalKind.DISTANCE_KM)?.text()
                Text(when {
                    glance != null -> stringResource(Res.string.garage_last_data, whenText(glance.ride.started.epochMillis, now)) +
                        (distance?.let { " · $it" } ?: "")
                    loaded -> stringResource(Res.string.garage_no_rides)
                    else -> " "
                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val battery = glance?.battery
            AnimatedVisibility(
                visible = battery != null || glance?.totals?.isNotEmpty() == true,
                enter = expandVertically(tween(GLANCE_REVEAL_MILLIS), expandFrom = Alignment.Top),
            ) {
                Row(glanceModifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    SocRing(battery?.value("soc_percent"), caption = stringResource(Res.string.garage_soc))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row {
                            battery?.value("voltage_v")?.let { StatCell(stringResource(Res.string.vehicle_reading_voltage),
                                "${formatFixed(it.toFloat(), 1)} ${stringResource(Res.string.history_unit_volt)}", Modifier.weight(1f)) }
                            battery?.value("cell_delta_mv")?.let { StatCell(stringResource(Res.string.vehicle_reading_cell_delta),
                                "${formatFixed(it.toFloat(), 0)} ${stringResource(Res.string.history_unit_millivolt)}", Modifier.weight(1f)) }
                        }
                        Row {
                            glance?.total(HistoryTotalKind.WH_PER_KM)?.let { StatCell(stringResource(Res.string.history_total_consumption), it.text(), Modifier.weight(1f)) }
                            battery?.value("battery_temperature_c")?.let { StatCell(stringResource(Res.string.vehicle_reading_temperature),
                                "${formatFixed(it.toFloat(), 0)} ${stringResource(Res.string.unit_celsius)}", Modifier.weight(1f)) }
                        }
                    }
                }
            }
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onConnect, enabled = !connecting, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    contentPadding = PaddingValues(8.dp), shape = RoundedCornerShape(14.dp)) {
                    if (connecting) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Text(stringResource(Res.string.vehicle_overview_connect))
                }
                FilledTonalButton(onClick = onDetails, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    contentPadding = PaddingValues(8.dp), shape = RoundedCornerShape(14.dp)) {
                    Text(stringResource(Res.string.garage_details))
                }
            }
        }
    }
}

@Composable
private fun GarageRow(vehicle: Vehicle, glance: VehicleGlance?, near: Boolean, now: Long,
    glanceModifier: Modifier, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        VehicleBadge(vehicle.iconKey, size = 38.dp)
        Column(Modifier.weight(1f)) {
            Text(vehicle.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            AnimatedVisibility(
                visible = glance != null,
                enter = expandVertically(tween(GLANCE_REVEAL_MILLIS), expandFrom = Alignment.Top),
            ) {
                glance?.let {
                    Text(whenText(it.ride.started.epochMillis, now) +
                        (it.total(HistoryTotalKind.DISTANCE_KM)?.let { distance -> " · " + distance.text() } ?: ""),
                        modifier = glanceModifier, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        val soc = glance?.battery?.value("soc_percent")
        if (near) NearPill(true)
        else if (soc != null) Text("${formatFixed(soc.toFloat(), 0)}%", modifier = glanceModifier,
            fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = socColor(soc))
    }
}

@Composable
private fun EmptyGarage(onAdd: () -> Unit) {
    ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            VehicleMark("unicycle", Modifier.size(78.dp))
            Text(stringResource(Res.string.garage_empty_title), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(Res.string.garage_empty_text), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Button(onClick = onAdd, shape = RoundedCornerShape(14.dp)) { Text(stringResource(Res.string.garage_add_vehicle)) }
        }
    }
}
