package ru.sodovaya.volty.presentation.vehicle

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import ru.sodovaya.volty.domain.model.VehicleType
import ru.sodovaya.volty.presentation.common.VehicleMark
import volty.composeapp.generated.resources.Res
import volty.composeapp.generated.resources.mark_boat
import volty.composeapp.generated.resources.mark_ev
import volty.composeapp.generated.resources.mark_moto
import volty.composeapp.generated.resources.mark_rv
import volty.composeapp.generated.resources.mark_skateboard
import volty.composeapp.generated.resources.vehicle_type_field_label
import volty.composeapp.generated.resources.vehicle_type_other
import volty.composeapp.generated.resources.vehicle_type_solar
import volty.composeapp.generated.resources.wizard_archetype_bicycle
import volty.composeapp.generated.resources.wizard_archetype_scooter
import volty.composeapp.generated.resources.wizard_archetype_wheel

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun VehicleTypeField(
    value: VehicleType,
    onChange: (VehicleType) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var pickerOpen by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val shape = RoundedCornerShape(18.dp)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button) { pickerOpen = true },
        shape = shape,
        color = if (enabled) MaterialTheme.colorScheme.surfaceContainer else
            MaterialTheme.colorScheme.surfaceContainer.copy(alpha = .55f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 68.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            VehicleMark(
                value.iconKey,
                Modifier.size(30.dp),
                ink = MaterialTheme.colorScheme.onSurfaceVariant,
                accent = MaterialTheme.colorScheme.primary,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(Res.string.vehicle_type_field_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(vehicleTypeLabel(value)),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (pickerOpen) {
        ModalBottomSheet(
            onDismissRequest = { pickerOpen = false },
            sheetState = sheetState,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(Res.string.vehicle_type_field_label),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 12.dp),
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    items(VehicleType.entries, key = { it.name }) { type ->
                        val selected = type == value
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 56.dp)
                                .selectable(
                                    selected = selected,
                                    enabled = enabled,
                                    role = Role.RadioButton,
                                    onClick = {
                                        onChange(type)
                                        scope.launch {
                                            sheetState.hide()
                                            pickerOpen = false
                                        }
                                    },
                                )
                                .padding(horizontal = 24.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            VehicleMark(
                                type.iconKey,
                                Modifier.size(32.dp),
                                ink = MaterialTheme.colorScheme.onSurfaceVariant,
                                accent = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = stringResource(vehicleTypeLabel(type)),
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f),
                            )
                            RadioButton(selected = selected, onClick = null, enabled = enabled)
                        }
                    }
                }
            }
        }
    }
}

internal fun vehicleTypeLabel(type: VehicleType) = when (type) {
    VehicleType.UNICYCLE -> Res.string.wizard_archetype_wheel
    VehicleType.SCOOTER -> Res.string.wizard_archetype_scooter
    VehicleType.BICYCLE -> Res.string.wizard_archetype_bicycle
    VehicleType.MOTORCYCLE -> Res.string.mark_moto
    VehicleType.SKATEBOARD -> Res.string.mark_skateboard
    VehicleType.CAR -> Res.string.mark_ev
    VehicleType.BOAT -> Res.string.mark_boat
    VehicleType.MOTORHOME -> Res.string.mark_rv
    VehicleType.SOLAR -> Res.string.vehicle_type_solar
    VehicleType.OTHER -> Res.string.vehicle_type_other
}
