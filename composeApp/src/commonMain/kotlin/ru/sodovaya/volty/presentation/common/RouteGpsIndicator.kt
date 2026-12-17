package ru.sodovaya.volty.presentation.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.stringResource
import ru.sodovaya.volty.domain.history.HistoryRecordingRouteStatus
import volty.composeapp.generated.resources.Res
import volty.composeapp.generated.resources.history_recording_gps_connected
import volty.composeapp.generated.resources.history_recording_gps_gap
import volty.composeapp.generated.resources.history_recording_gps_ready
import volty.composeapp.generated.resources.history_recording_gps_starting
import volty.composeapp.generated.resources.history_recording_gps_stopping
import volty.composeapp.generated.resources.history_recording_gps_unavailable

/** Full localized route meaning shared by the dashboard badge and recording panel. */
@Composable
internal fun historyRecordingRouteStatusLabel(status: HistoryRecordingRouteStatus): String? = when (status) {
    HistoryRecordingRouteStatus.IDLE -> null
    HistoryRecordingRouteStatus.STARTING -> stringResource(Res.string.history_recording_gps_starting)
    HistoryRecordingRouteStatus.READY -> stringResource(Res.string.history_recording_gps_ready)
    HistoryRecordingRouteStatus.RECORDING -> stringResource(Res.string.history_recording_gps_connected)
    HistoryRecordingRouteStatus.GAP -> stringResource(Res.string.history_recording_gps_gap)
    HistoryRecordingRouteStatus.UNAVAILABLE -> stringResource(Res.string.history_recording_gps_unavailable)
    HistoryRecordingRouteStatus.STOPPING -> stringResource(Res.string.history_recording_gps_stopping)
}

/** Compact, non-interactive GPS status chip for dashboard headers. IDLE has no visible badge. */
@Composable
internal fun RouteGpsIndicator(
    status: HistoryRecordingRouteStatus,
    modifier: Modifier = Modifier,
) {
    if (status == HistoryRecordingRouteStatus.IDLE) return

    val label = historyRecordingRouteStatusLabel(status) ?: return
    val statusMark = when (status) {
        HistoryRecordingRouteStatus.IDLE -> ""
        HistoryRecordingRouteStatus.STARTING -> "…"
        HistoryRecordingRouteStatus.READY -> "✓"
        HistoryRecordingRouteStatus.RECORDING -> "●"
        HistoryRecordingRouteStatus.GAP -> "!"
        HistoryRecordingRouteStatus.UNAVAILABLE -> "×"
        HistoryRecordingRouteStatus.STOPPING -> "↻"
    }
    val statusColor = when (status) {
        HistoryRecordingRouteStatus.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
        HistoryRecordingRouteStatus.STARTING, HistoryRecordingRouteStatus.GAP -> voltyStatusColors().warn
        HistoryRecordingRouteStatus.READY, HistoryRecordingRouteStatus.RECORDING -> voltyStatusColors().connected
        HistoryRecordingRouteStatus.UNAVAILABLE -> MaterialTheme.colorScheme.error
        HistoryRecordingRouteStatus.STOPPING -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clearAndSetSemantics { contentDescription = label }
            .padding(horizontal = 3.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Default.GpsFixed,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp),
        )
        Text("GPS", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp, lineHeight = 12.sp,
            maxLines = 1, softWrap = false)
        Text(statusMark, color = statusColor, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, softWrap = false)
    }
}
