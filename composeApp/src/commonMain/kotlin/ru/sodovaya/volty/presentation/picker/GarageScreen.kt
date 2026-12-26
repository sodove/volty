package ru.sodovaya.volty.presentation.picker

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource
import ru.sodovaya.volty.domain.history.HistoryUnit
import ru.sodovaya.volty.domain.model.DemoProfile
import ru.sodovaya.volty.domain.model.Vehicle
import ru.sodovaya.volty.domain.model.primaryAddress
import ru.sodovaya.volty.presentation.common.VehicleMark
import ru.sodovaya.volty.presentation.history.historyTotalPrefix
import ru.sodovaya.volty.presentation.history.historyUnitText
import ru.sodovaya.volty.presentation.history.text
import ru.sodovaya.volty.presentation.history.title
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
    val visit = remember(component) { GarageVisits.open() }
    val now = remember { Clock.System.now().toEpochMilliseconds() }
    // Keep one reveal clock above the lazy items so newly composed cards join it in progress.
    val glanceAlpha = animateFloatAsState(
        targetValue = if (state.glancesLoaded) 1f else 0f,
        animationSpec = tween(GLANCE_REVEAL_MILLIS),
        label = "garage recorded data",
    )
    val glanceModifier = Modifier.graphicsLayer { alpha = glanceAlpha.value }
    fun summary(v: Vehicle): GarageSummary? {
        val glance = state.glances[v.id]
        return garageBattery(glance, state.batteries[v.id].orEmpty())?.garageReadings() ?: glance?.garageSummary()
    }
    fun connect(v: Vehicle) = if (v.id in inRange) component.onConnectKnown(v) else component.onConnectSaved(v)

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.garage_title), modifier = Modifier.weight(1f),
                    fontSize = 28.sp, fontWeight = FontWeight.Bold)
                ScanChip(found = state.myInRange.size + state.otherNearby.size)
            }
        }
        state.error?.let { error -> item {
            Text(stringResource(Res.string.picker_error, ru.sodovaya.volty.presentation.autoconnect.connectionFailureText(error)), color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
        } }
        val hero = layout.hero
        if (hero == null && state.savedLoaded) item { EmptyGarage(component::onAddNewBattery) }
        if (hero != null) item(key = "hero-" + hero.id) {
            val scene = remember(visit, hero.id, hero.vehicleType) { garageScene(hero.id, hero.vehicleType, visit) }
            HeroCard(hero, scene, summary(hero), hero.id in inRange, state.glancesLoaded, now,
                modifier = Modifier.animateItem(fadeInSpec = tween(GLANCE_REVEAL_MILLIS), placementSpec = null),
                glanceModifier = glanceModifier,
                connecting = state.connecting == hero.primaryAddress,
                onConnect = { connect(hero) }, onDetails = { component.onOpenSaved(hero) })
        }
        if (layout.others.isNotEmpty()) {
            item(key = "garage-more") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.garage_more), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = component::onAddNewBattery) { Text(stringResource(Res.string.garage_add)) }
                }
                ElevatedCard(shape = RoundedCornerShape(20.dp)) {
                    layout.others.forEachIndexed { i, v ->
                        key(v.id) {
                            if (i > 0) HorizontalDivider(Modifier.padding(start = 64.dp), color = MaterialTheme.colorScheme.outlineVariant)
                            GarageRow(v, summary(v), v.id in inRange, now, glanceModifier) { component.onOpenSaved(v) }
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
                if (hero != null && layout.others.isEmpty()) OutlinedButton(onClick = component::onAddNewBattery,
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
    Row(Modifier.padding(horizontal = 4.dp, vertical = 7.dp),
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
private fun HeroCard(vehicle: Vehicle, scene: GarageScene, summary: GarageSummary?, near: Boolean, loaded: Boolean, now: Long,
    modifier: Modifier, glanceModifier: Modifier, connecting: Boolean, onConnect: () -> Unit, onDetails: () -> Unit) {
    val heading = garageHeading(vehicle.name)
    ElevatedCard(shape = RoundedCornerShape(24.dp), modifier = modifier.fillMaxWidth().clickable(onClick = onDetails)) {
        Box(Modifier.fillMaxWidth().heightIn(min = 144.dp), contentAlignment = Alignment.CenterStart) {
            GarageLandscape(scene, Modifier.matchParentSize())
            Column(Modifier.fillMaxWidth(.64f).padding(start = 18.dp, top = 18.dp, bottom = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    GarageBadge(vehicle, 34.dp)
                    Text(heading.title, fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleLarge.copy(lineBreak = androidx.compose.ui.text.style.LineBreak.Heading),
                        maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                heading.fullName?.let {
                    Text(it, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(18.dp))
                NearPill(near)
                vehicle.lastConnectedAt?.let { at ->
                    Text(stringResource(Res.string.ux_connected_at, connectionTime(at.toEpochMilliseconds(), now)),
                        modifier = Modifier.padding(top = 5.dp), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        Column(Modifier.padding(16.dp)) {
            val textScale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
            Column(Modifier.fillMaxWidth().heightIn(min = 94.dp * textScale), verticalArrangement = Arrangement.Center) {
                if (!loaded && summary == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 12.dp))
                }
                Row(glanceModifier,
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Schedule, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(when {
                        summary != null -> garageDataLabel(summary, now, hero = true)
                        loaded -> stringResource(Res.string.garage_no_rides)
                        else -> " "
                    }, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!summary?.metrics.isNullOrEmpty()) {
                    Row(glanceModifier.fillMaxWidth().height(IntrinsicSize.Min).padding(top = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        summary?.metrics?.forEachIndexed { index, metric ->
                            if (index > 0) VerticalDivider(Modifier.fillMaxHeight().padding(end = 16.dp),
                                color = MaterialTheme.colorScheme.outlineVariant)
                            GarageReading(metric, Modifier.weight(1f))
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
private fun garageDataLabel(summary: GarageSummary, now: Long, hero: Boolean): String {
    val date = garageWhen(summary.atMillis, now)
    val stamp = if (date is GarageWhen.Date) stringResource(
        Res.string.garage_date, date.day, stringArrayResource(Res.array.garage_months)[date.month - 1]
    ) else whenText(summary.atMillis, now)
    val label = when {
        !summary.hasBatteryData -> Res.string.garage_last_ride
        hero -> Res.string.garage_last_data
        date is GarageWhen.Date -> Res.string.garage_data_on
        else -> Res.string.garage_data_recent
    }
    return stringResource(label, stamp)
}

@Composable
private fun GarageReading(metric: GarageMetric, modifier: Modifier) {
    val label = when (metric) {
        is GarageMetric.Battery -> readingLabel(metric.reading.metricId)
        is GarageMetric.Ride -> stringResource(metric.total.kind.title())
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        when (metric) {
            is GarageMetric.Battery -> {
                val reading = metric.reading
                val suffix = historyUnitText(reading.unit)
                Text(buildAnnotatedString {
                    append(formatFixed(reading.value.toFloat(), if (reading.unit == HistoryUnit.VOLT) 1 else 0))
                    withStyle(SpanStyle(fontSize = 17.sp)) { append(" $suffix") }
                }, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            }
            is GarageMetric.Ride -> Text(historyTotalPrefix(metric.total) + metric.total.text(),
                style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun GarageBadge(vehicle: Vehicle, size: Dp) {
    val type = stringResource(vehicleTypeLabel(vehicle.vehicleType))
    Box(Modifier.semantics { contentDescription = type }) {
        GarageTypeBadge(vehicle.vehicleType, size)
    }
}

@Composable
private fun GarageRow(vehicle: Vehicle, summary: GarageSummary?, near: Boolean, now: Long,
    glanceModifier: Modifier, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        GarageBadge(vehicle, 38.dp)
        Column(Modifier.weight(1f)) {
            Text(vehicle.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(summary?.let { garageDataLabel(it, now, hero = false) }
                ?: vehicle.lastConnectedAt?.let { stringResource(Res.string.ux_connected_at, connectionTime(it.toEpochMilliseconds(), now)) }
                ?: stringResource(Res.string.garage_no_rides),
                modifier = glanceModifier, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val soc = summary?.metrics?.filterIsInstance<GarageMetric.Battery>()?.firstOrNull { it.reading.metricId == "soc_percent" }?.reading?.value
        if (near) NearPill(true)
        else if (soc != null && soc.isFinite()) Text("${formatFixed(soc.toFloat(), 0)}%", modifier = glanceModifier,
            fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
