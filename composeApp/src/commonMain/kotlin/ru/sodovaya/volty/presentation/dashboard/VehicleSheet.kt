package ru.sodovaya.volty.presentation.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.sodovaya.volty.domain.model.Vehicle
import ru.sodovaya.volty.presentation.common.vehicleSourceLabel
import ru.sodovaya.volty.presentation.common.VehicleMark
import org.jetbrains.compose.resources.stringResource
import volty.composeapp.generated.resources.Res
import volty.composeapp.generated.resources.sheet_add_battery
import volty.composeapp.generated.resources.sheet_disconnect
import volty.composeapp.generated.resources.sheet_my_batteries

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VehicleSheet(
    saved: List<Vehicle>,
    activeId: String?,
    onSwitch: (Vehicle) -> Unit,
    onAdd: () -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(
                stringResource(Res.string.sheet_my_batteries),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            saved.forEach { v ->
                VehicleRow(v = v, isActive = v.id == activeId, onClick = { onSwitch(v) })
            }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Text(stringResource(Res.string.sheet_add_battery)) }
            TextButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.sheet_disconnect), color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun VehicleRow(v: Vehicle, isActive: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (isActive) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(14.dp, 22.dp, 22.dp, 14.dp))
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center
        ) { VehicleMark(v.vehicleType.iconKey, Modifier.size(26.dp), MaterialTheme.colorScheme.onPrimary, MaterialTheme.colorScheme.onPrimary) }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                v.name,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (isActive) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
            )
            // Omit the subtitle line entirely when the vehicle has no nameable
            // source, rather than rendering an empty row under the name.
            vehicleSourceLabel(v)?.let { source ->
                Text(
                    source,
                    fontSize = 11.sp,
                    color = (if (isActive) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant).copy(alpha = 0.7f)
                )
            }
        }
    }
}
