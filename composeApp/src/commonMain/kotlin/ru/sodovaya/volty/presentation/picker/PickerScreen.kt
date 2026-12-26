package ru.sodovaya.volty.presentation.picker

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.sodovaya.volty.domain.model.BmsType
import ru.sodovaya.volty.domain.model.ControllerType
import ru.sodovaya.volty.domain.model.DemoProfile
import ru.sodovaya.volty.domain.repository.DiscoveredDevice
import ru.sodovaya.volty.presentation.common.bmsTypeLabel
import org.jetbrains.compose.resources.stringResource
import volty.composeapp.generated.resources.Res
import volty.composeapp.generated.resources.picker_add_new
import volty.composeapp.generated.resources.picker_add_advanced
import volty.composeapp.generated.resources.picker_add_title
import volty.composeapp.generated.resources.picker_cold_title
import volty.composeapp.generated.resources.picker_detected
import volty.composeapp.generated.resources.picker_error
import volty.composeapp.generated.resources.picker_found_nearby
import volty.composeapp.generated.resources.picker_guest_subtitle
import volty.composeapp.generated.resources.picker_guest_title
import volty.composeapp.generated.resources.picker_other_nearby
import volty.composeapp.generated.resources.picker_pick_type_title
import volty.composeapp.generated.resources.picker_scanning
import volty.composeapp.generated.resources.ux_no_devices
import volty.composeapp.generated.resources.ux_wizard_scan_retry
import ru.sodovaya.volty.presentation.autoconnect.connectionFailureText
import volty.composeapp.generated.resources.picker_section_battery
import volty.composeapp.generated.resources.picker_section_controller
import volty.composeapp.generated.resources.picker_signal_colder
import volty.composeapp.generated.resources.picker_signal_warmer
import volty.composeapp.generated.resources.picker_try_demo
import volty.composeapp.generated.resources.picker_try_demo_wheel
import volty.composeapp.generated.resources.picker_type_unknown

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PickerScreen(component: PickerComponent) {
    val state by component.state.collectAsState()
    // Without a connection the picker is the app's home: it reads as a garage, not a device list.
    if (state.mode == "cold") {
        GarageScreen(component, state)
        PickerTypeSheet(state, component)
        return
    }
    val title = when (state.mode) {
        "add" -> stringResource(Res.string.picker_add_title)
        "guest" -> stringResource(Res.string.picker_guest_title)
        else -> stringResource(Res.string.picker_cold_title)
    }
    val subtitle = when (state.mode) {
        "guest" -> stringResource(Res.string.picker_guest_subtitle)
        else -> stringResource(Res.string.picker_found_nearby, state.otherNearby.size + state.otherDevices.size)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = component::onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        BoxWithConstraints(Modifier.padding(padding).fillMaxSize().padding(horizontal = 12.dp)) {
            // Fixed actions used to leave only a few pixels for the scan in landscape.
            val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
            val inlineActions = maxHeight < 360.dp * fontScale
            Column(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.weight(1f)) {
                    state.error?.let { error ->
                        item(key = "scan-error") {
                            Text(
                                stringResource(Res.string.picker_error, connectionFailureText(error)),
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(vertical = 8.dp),
                                fontSize = 12.sp,
                            )
                        }
                    }
                    pickerScanItems(state, component) {
                        SectionHeader(
                            if (state.mode == "guest") stringResource(Res.string.picker_detected)
                            else stringResource(Res.string.picker_other_nearby)
                        )
                    }
                    if (state.otherNearby.isEmpty() && state.otherDevices.isEmpty()) {
                        item(key = "scan-empty") { EmptyScan(state, component) }
                    }
                    if (inlineActions) item(key = "scan-actions") { PickerActions(state, component) }
                }
                if (!inlineActions) PickerActions(state, component)
            }
        }

        PickerTypeSheet(state, component)
    }
}

@Composable
private fun EmptyScan(state: PickerComponent.State, component: PickerComponent) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        val emptyHint by androidx.compose.runtime.produceState(false, state.connecting, state.scanAttempt) {
            value = false
            kotlinx.coroutines.delay(4_000)
            value = state.connecting == null
        }
        Text(stringResource(if (emptyHint) Res.string.ux_no_devices else Res.string.picker_scanning),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (emptyHint) TextButton(onClick = component::onRetryScan) {
            Text(stringResource(Res.string.ux_wizard_scan_retry))
        }
    }
}

@Composable
private fun PickerActions(state: PickerComponent.State, component: PickerComponent) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider()
        TextButton(
            onClick = component::onAddNewBattery,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
        ) {
            Text(stringResource(if (state.mode == "add") Res.string.picker_add_advanced else Res.string.picker_add_new))
        }
        if (state.mode != "add") {
            TextButton(
                onClick = { component.onTryDemo(DemoProfile.SCOOTER) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(Res.string.picker_try_demo))
            }
            TextButton(
                onClick = { component.onTryDemo(DemoProfile.WHEEL) },
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
            ) {
                Text(stringResource(Res.string.picker_try_demo_wheel))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PickerTypeSheet(state: PickerComponent.State, component: PickerComponent) {
    state.typePickerFor?.let { device ->
        ModalBottomSheet(onDismissRequest = component::onTypeSheetDismissed) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val preselected = preselectedChoice(device)
                val manualBmsTypes = BmsType.entries.filter {
                    it != BmsType.BEGODE &&
                        it != BmsType.LEAPERKIM &&
                        it != BmsType.VESC_BMS
                }

                // The sheet reports the available height to the lazy list,
                // so long type lists scroll inside the sheet on compact
                // windows instead of extending under the app navigation bar.
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxHeight)
                        .padding(horizontal = 16.dp)
                ) {
                    item(key = "picker-title") {
                        Text(
                            stringResource(Res.string.picker_pick_type_title),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                    item(key = "controller-section") {
                        SectionHeader(stringResource(Res.string.picker_section_controller))
                    }
                    items(ControllerType.entries, key = { "controller-${it.name}" }) { type ->
                        TypeRow(
                            label = type.label,
                            selected = preselected == SourceChoice.Controller(type),
                            onClick = { component.onConnectWithType(device, SourceChoice.Controller(type)) }
                        )
                    }
                    item(key = "battery-section") {
                        SectionHeader(stringResource(Res.string.picker_section_battery))
                    }
                    items(manualBmsTypes, key = { "bms-${it.name}" }) { type ->
                        TypeRow(
                            label = bmsTypeLabel(type),
                            selected = preselected == SourceChoice.Battery(type),
                            onClick = { component.onConnectWithType(device, SourceChoice.Battery(type)) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TypeRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        Text(
            label,
            fontSize = 14.sp,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
    )
}

@Composable
internal fun DeviceRow(
    device: DiscoveredDevice,
    isConnecting: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val identity = device.scanDeviceLabel()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(enabled = !isConnecting, onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Avatar(letter = "?", bg = MaterialTheme.colorScheme.outline)
        Column(modifier = Modifier.weight(1f)) {
            Text(identity.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val typeLabel = when (val choice = preselectedChoice(device)) {
                is SourceChoice.Battery -> bmsTypeLabel(choice.type)
                is SourceChoice.Controller -> choice.type.label
                null -> stringResource(Res.string.picker_type_unknown)
            }
            val details = listOfNotNull(
                identity.address,
                typeLabel,
                signalProximityText(device.signalProximity())
            ).joinToString("  ·  ")
            Text(details, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
        }
        if (isConnecting) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
    }
}

@Composable
private fun signalProximityText(proximity: SignalProximity): String = stringResource(
    when (proximity) {
        SignalProximity.WARMER -> Res.string.picker_signal_warmer
        SignalProximity.COLDER -> Res.string.picker_signal_colder
    }
)

@Composable
private fun Avatar(letter: String, bg: Color) {
    Box(
        modifier = Modifier.size(36.dp).clip(RoundedCornerShape(14.dp, 22.dp, 22.dp, 14.dp)).background(bg),
        contentAlignment = Alignment.Center
    ) {
        Text(letter, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}
