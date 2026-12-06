package ru.sodovaya.volty.presentation.picker

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import ru.sodovaya.volty.domain.repository.DiscoveredDevice
import volty.composeapp.generated.resources.Res
import volty.composeapp.generated.resources.picker_other_devices
import volty.composeapp.generated.resources.scan_devices_unnamed

internal fun LazyListScope.pickerScanItems(
    state: PickerComponent.State,
    component: PickerComponent,
    detectedHeading: @Composable () -> Unit,
) {
    val (detected, other, unnamed) = state.scanGroups()
    val render: @Composable LazyItemScope.(DiscoveredDevice) -> Unit = { device ->
        DeviceRow(
            device = device,
            isConnecting = state.connecting == device.address,
            onClick = { component.onDeviceTapped(device) },
            modifier = Modifier.animateItem(placementSpec = null, fadeOutSpec = null),
        )
    }
    if (detected.isNotEmpty()) {
        item(key = "scan-detected-heading") { detectedHeading() }
        items(detected, key = DiscoveredDevice::address, itemContent = render)
    }
    if (other.isNotEmpty()) {
        scanGroupHeader(
            "scan-other-heading", Res.string.picker_other_devices, other.size,
            state.showAll, component::onToggleShowAll,
        )
        if (state.showAll) items(other, key = DiscoveredDevice::address, itemContent = render)
    }
    if (unnamed.isNotEmpty()) {
        scanGroupHeader(
            "scan-unnamed-heading", Res.string.scan_devices_unnamed, unnamed.size,
            state.showUnnamedDevices, component::onToggleUnnamedDevices,
        )
        if (state.showUnnamedDevices) items(unnamed, key = DiscoveredDevice::address, itemContent = render)
    }
}

internal fun <T> LazyListScope.scanDeviceItems(
    rows: List<T>,
    device: (T) -> DiscoveredDevice,
    showUnnamed: Boolean,
    onToggleUnnamed: () -> Unit,
    render: @Composable LazyItemScope.(T) -> Unit,
) {
    val (named, unnamed) = rows.partition { device(it).hasScanName() }
    items(named, key = { device(it).address }, itemContent = render)
    if (unnamed.isNotEmpty()) {
        scanGroupHeader(
            "scan-unnamed-heading", Res.string.scan_devices_unnamed, unnamed.size,
            showUnnamed, onToggleUnnamed,
        )
        if (showUnnamed) items(unnamed, key = { device(it).address }, itemContent = render)
    }
}

private fun LazyListScope.scanGroupHeader(
    key: String,
    label: StringResource,
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    item(key = key) {
        TextButton(onClick = onToggle, modifier = Modifier.fillMaxWidth()) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(label, count))
                Icon(
                    if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
