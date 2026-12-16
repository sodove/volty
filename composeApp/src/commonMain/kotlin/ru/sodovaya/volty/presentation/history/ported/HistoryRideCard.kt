// SPDX-License-Identifier: GPL-3.0-or-later
// Adapted from Vescape HistoryRideRow.tsx, revision 2527c346bbdb25d4e018fdd68e916621e20fac27.
// Original project author: Kacper Kozak. See README.md and LICENSE in this directory.
package ru.sodovaya.volty.presentation.history

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import volty.composeapp.generated.resources.*

internal const val HISTORY_PREVIEW_WIDTH_DP = 58
internal const val HISTORY_PREVIEW_HEIGHT_DP = 56

/** [peakPwm] is the optional third line, already formatted (for example "PWM ≤ ~87 %"); null shows nothing. */
data class HistoryRideCardText(val title: String, val subtitle: String, val details: String?, val peakPwm: String? = null)

/** The upstream row hierarchy/preview proportions, adapted to Volty typography,
 * source-aware segmented routes and content that may grow with system font size.
 *
 * The peak-PWM line comes from a one-page budget per duty series (`readCardMaxDuty`, about 1.5 to 3 h at Begode cadence):
 * on a longer ride the card shows the stats maximum marked approximate (a needle included) while the summary shows the
 * robust peak, so the two may disagree by design (final review M3).
 */
@Composable
fun HistoryRideCard(text: HistoryRideCardText, segments: List<HistoryMapSegment>, selected: Boolean,
    onClick: () -> Unit, modifier: Modifier = Modifier, previewLoading: Boolean = false,
    previewPartial: Boolean = false, previewError: Boolean = false, statsError: Boolean = false, onRetry: () -> Unit = {},
    image: HistoryPreviewImage? = null, onDelete: (() -> Unit)? = null,
    enabled: Boolean = true, checked: Boolean? = null, onToggleSelection: () -> Unit = {}, onLongClick: (() -> Unit)? = null) {
    val accent = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
    val hasRoute = hasPreviewRoute(segments)
    val showRoute = hasRoute && !previewLoading && !previewError
    val cardShape = RoundedCornerShape(20.dp)
    val longClickLabel = onLongClick?.let { stringResource(Res.string.history_rides_select) }
    Surface(modifier = modifier.fillMaxWidth().clip(cardShape).combinedClickable(
        enabled = enabled,
        onClick = onClick,
        onLongClick = onLongClick,
        onLongClickLabel = longClickLabel,
    ), shape = cardShape,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.52f)
            else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, if (selected) accent.copy(alpha = 0.42f) else Color.Transparent)) {
        Row(Modifier.defaultMinSize(minHeight = 76.dp).padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            when {
                previewLoading -> {
                    val label = stringResource(Res.string.history_preview_loading)
                    CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = label },
                        strokeWidth = 2.dp, color = accent)
                }
                previewError -> RetryAction(onRetry, Modifier.size(40.dp))
                showRoute -> {
                    val previewShape = RoundedCornerShape(16.dp)
                    Box(Modifier.size(width = HISTORY_PREVIEW_WIDTH_DP.dp, height = HISTORY_PREVIEW_HEIGHT_DP.dp).clip(previewShape)
                        .background(MaterialTheme.colorScheme.surfaceContainer), contentAlignment = Alignment.Center) {
                        HistoryRoutePreview(segments, accent, Modifier.fillMaxSize())
                        image?.let { PlatformHistoryPreviewImage(it, Modifier.fillMaxSize()) }
                        // Final review M2: the card line (peak PWM) failed while the preview did not; retry stays reachable.
                        // Layout judged on a device (Compose is not unit-testable here).
                        if (statsError) RetryAction(onRetry, Modifier.align(Alignment.BottomEnd).size(32.dp))
                    }
                }
                statsError -> RetryAction(onRetry, Modifier.size(40.dp))
                else -> HistoryTimelineMotif(accent)
            }
            Column(Modifier.weight(1f).padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text.title, style = MaterialTheme.typography.titleMedium)
                Text(text.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                text.details?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                text.peakPwm?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = accent) }
                if (previewPartial) Text(stringResource(Res.string.history_preview_partial), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (previewError) Text(stringResource(Res.string.history_preview_unavailable), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when {
                checked != null -> {
                    val label = stringResource(Res.string.history_rides_select_one)
                    Checkbox(checked, { onToggleSelection() }, Modifier.semantics { contentDescription = label })
                }
                onDelete != null -> IconButton(onClick = onDelete) {
                    Icon(Icons.Default.DeleteOutline, stringResource(Res.string.history_ride_delete_title), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                enabled -> Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun RetryAction(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(Res.string.history_retry)
    IconButton(onClick = onRetry, modifier = modifier) {
        Icon(Icons.Default.Refresh, label, tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp))
    }
}

/** A quiet timeline mark keeps GPS-less rides identifiable without reserving a thumbnail-sized block. */
@Composable
private fun HistoryTimelineMotif(color: Color) {
    val motifColor = color.copy(alpha = 0.58f)
    val background = MaterialTheme.colorScheme.surfaceContainerLow
    Canvas(Modifier.width(24.dp).height(44.dp)) {
        val x = size.width / 2
        val top = size.height * 0.18f
        val bottom = size.height * 0.82f
        drawLine(motifColor, Offset(x, top), Offset(x, bottom), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(background, radius = 5.dp.toPx(), center = Offset(x, top))
        drawCircle(motifColor, radius = 3.dp.toPx(), center = Offset(x, top))
        drawCircle(background, radius = 5.dp.toPx(), center = Offset(x, bottom))
        drawCircle(motifColor, radius = 3.dp.toPx(), center = Offset(x, bottom))
    }
}
