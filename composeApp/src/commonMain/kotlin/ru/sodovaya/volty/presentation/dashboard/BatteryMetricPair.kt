package ru.sodovaya.volty.presentation.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.stringResource
import ru.sodovaya.volty.domain.model.BmsData
import ru.sodovaya.volty.presentation.common.MetricCard
import ru.sodovaya.volty.util.formatFixed
import volty.composeapp.generated.resources.*

/**
 * The foreground measures once at the real column width, including any wrapped lines.
 * Only the two surfaces match the resulting height. Intrinsics undercounted auto-sized
 * text and wrapped sensors, leaving the bottom line clipped on some phones.
 */
@Composable
internal fun BatteryMetricPair(
    modifier: Modifier = Modifier,
    endColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable RowScope.() -> Unit,
) {
    val gap = Arrangement.spacedBy(8.dp)
    val shape = RoundedCornerShape(20.dp)
    Box(modifier.fillMaxWidth()) {
        Row(Modifier.matchParentSize(), horizontalArrangement = gap) {
            Spacer(Modifier.weight(1f).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainer, shape))
            Spacer(Modifier.weight(1f).fillMaxHeight().background(endColor, shape))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = gap, content = content)
    }
}

@Composable
internal fun BatteryDetails(state: DashboardComponent.State) {
    val temperatures = state.data.temperatures
    val hottest = temperatures.indices.maxByOrNull { temperatures[it] }
    val cells = cellSummary(state.data.cellVoltages, state.numberedCells)
    BatteryMetricPair {
        MetricCard(
            label = stringResource(Res.string.metric_temperature),
            value = hottest?.let { stringResource(Res.string.battery_temperature_value, formatFixed(temperatures[it], 0)) } ?: "—",
            modifier = Modifier.weight(1f),
            containerColor = Color.Transparent,
            extra = {
                if (temperatures.size > 1) SensorReadings(temperatures, hottest)
            }
        )
        MetricCard(
            label = stringResource(Res.string.metric_cells),
            value = if (cells != null) stringResource(Res.string.battery_cell_delta, state.cellsDeltaMv) else "—",
            modifier = Modifier.weight(1f),
            containerColor = Color.Transparent,
            sub = cells?.let { stringResource(Res.string.battery_average_cell, formatFixed(it.mean, 3)) },
            extra = {
                if (cells != null) Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    CellLimit(stringResource(Res.string.cells_min), cells.lowNumber, cells.low)
                    CellLimit(stringResource(Res.string.cells_max), cells.highNumber, cells.high)
                }
            }
        )
    }
}

@Composable
internal fun CellLimit(title: String, number: Int?, voltage: Float) {
    val label = if (number == null) title else stringResource(Res.string.battery_cell_number, title, number)
    ReadingLine(label, stringResource(Res.string.battery_voltage_value, formatFixed(voltage, 3)))
}

@Composable
internal fun branchCurrent(data: BmsData): String {
    val current = dashboardCurrent(data) ?: return "—"
    val value = stringResource(Res.string.battery_current_value, current.magnitude)
    val direction = when (current.direction) {
        BatteryDirection.CHARGE -> stringResource(Res.string.battery_charging)
        BatteryDirection.DISCHARGE -> stringResource(Res.string.battery_discharging)
        BatteryDirection.IDLE -> return value
    }
    return "$value · $direction"
}

/** Keep each value with its unit. When the two fields cannot fit, wrap the whole value. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReadingLine(
    label: String, value: String, color: Color = MaterialTheme.colorScheme.onSurface,
) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, Modifier.padding(end = 6.dp), fontSize = 11.sp, lineHeight = 15.sp, color = color.copy(alpha = 0.72f))
        Text(value, fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, color = color)
    }
}

@Composable
private fun SensorReadings(temperatures: List<Float>, hottest: Int?) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = ((maxWidth.value + 4f) / (44f * scale + 4f)).toInt().coerceIn(1, temperatures.size)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (start in temperatures.indices step columns) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    repeat(columns) { offset ->
                        val index = start + offset
                        val temp = temperatures.getOrNull(index)
                        if (temp == null) Spacer(Modifier.weight(1f))
                        else {
                            val selected = index == hottest
                            val palette = MaterialTheme.colorScheme
                            val background = if (selected) palette.primaryContainer else palette.surfaceContainerHigh
                            Box(
                                Modifier.weight(1f).background(background, RoundedCornerShape(8.dp)).padding(vertical = 4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    stringResource(Res.string.battery_sensor_value, index + 1, formatFixed(temp, 0)),
                                    fontSize = 11.sp, lineHeight = 14.sp,
                                    color = if (selected) palette.onPrimaryContainer else palette.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
