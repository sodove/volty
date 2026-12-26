package ru.sodovaya.volty.presentation.common

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import org.jetbrains.compose.resources.stringResource
import volty.composeapp.generated.resources.Res
import volty.composeapp.generated.resources.battery_voltage_value
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.sodovaya.volty.domain.model.Chemistry
import ru.sodovaya.volty.util.formatFixed
import kotlin.math.round

/** Pure UI model for a single cell row in the dashboard cell grid. */
data class CellUiModel(
    val index: Int,
    val voltageV: Float,
    /** [0, 1] fraction within the chemistry's nominal operating range. */
    val rangeFraction: Float
)

/**
 * Maps a cell voltage to a [0, 1] fraction within the chemistry's operating range.
 * A fully charged Li-ion cell at 4.20V yields 1.0; a fully discharged cell at 2.80V yields 0.0.
 */
fun chemistryFraction(voltage: Float, chemistry: Chemistry): Float {
    val span = chemistry.defaultHighV - chemistry.defaultLowV
    if (span <= 0f) return 0f
    return ((voltage - chemistry.defaultLowV) / span).coerceIn(0f, 1f)
}

/** Subtract the same millivolts we print, avoiding both truncation and Float cancellation. */
internal fun displayedCellSpreadMv(minV: Float, maxV: Float): Int =
    round(maxV.toDouble() * 1000).toInt() - round(minV.toDouble() * 1000).toInt()

/** Room for the cell number, a three-decimal reading and its unit at the current font scale. */
internal fun cellGridColumns(availableDp: Float, fontScale: Float, compact: Boolean, count: Int): Int {
    val gap = if (compact) 3f else 4f
    val scale = fontScale.coerceAtLeast(1f)
    val minWidth = if (compact) 18f + 60f * scale else 20f + 62f * scale
    val capacity = ((availableDp + gap) / (minWidth + gap)).toInt().coerceIn(1, 10)
    // Prefer complete rows on 20S/40S without stretching small packs across a tablet.
    return (capacity downTo maxOf(2, capacity - 1)).firstOrNull { count % it == 0 } ?: capacity
}

/** Keep the same physical cell numbers when the available width or font size changes. */
@Composable
fun CellGrid(
    cells: List<CellUiModel>,
    maxIdx: Int,
    minIdx: Int,
    highlightSpread: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    numbered: Boolean = true,
) {
    if (cells.isEmpty()) return
    BoxWithConstraints(modifier) {
        val columns = cellGridColumns(maxWidth.value, LocalDensity.current.fontScale, compact, cells.size)
        val spacing = Arrangement.spacedBy(if (compact) 3.dp else 4.dp)
        Column(verticalArrangement = spacing) {
            for (start in cells.indices step columns) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = spacing) {
                    repeat(columns) { offset ->
                        val idx = start + offset
                        val cell = cells.getOrNull(idx)
                        if (cell == null) Spacer(Modifier.weight(1f))
                        else CellCell(
                            cell = cell,
                            numbered = numbered,
                            isMax = highlightSpread && idx == maxIdx,
                            isMin = highlightSpread && idx == minIdx,
                            compact = compact,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CellCell(
    cell: CellUiModel,
    numbered: Boolean,
    isMax: Boolean,
    isMin: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    val bg = when {
        isMax -> MaterialTheme.colorScheme.primaryContainer
        isMin -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f)
        else -> MaterialTheme.colorScheme.surfaceContainer
    }
    val animatedFraction by animateFloatAsState(
        targetValue = cell.rangeFraction,
        animationSpec = tween(durationMillis = 400),
        label = "cellBar"
    )
    val vPad: Dp = if (compact) 3.dp else 4.dp
    val hPad: Dp = if (compact) 6.dp else 8.dp
    val barH: Dp = if (compact) 2.dp else 3.dp
    val voltSize = if (compact) 10.sp else 11.sp
    val idxSize = if (compact) 8.sp else 9.sp
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(if (compact) 10.dp else 12.dp))
            .background(bg)
            .padding(horizontal = hPad, vertical = vPad),
        verticalArrangement = Arrangement.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (numbered) Text(
                "${cell.index}",
                fontSize = idxSize,
                lineHeight = 14.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
            )
            Text(
                stringResource(Res.string.battery_voltage_value, formatFixed(cell.voltageV, 3)),
                fontSize = voltSize,
                lineHeight = 14.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace
            )
        }
        Spacer(Modifier.height(2.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(barH)
                .clip(RoundedCornerShape(barH / 2))
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animatedFraction)
                    .height(barH)
                    .clip(RoundedCornerShape(barH / 2))
                    .background(MaterialTheme.colorScheme.primary)
            )
        }
    }
}
