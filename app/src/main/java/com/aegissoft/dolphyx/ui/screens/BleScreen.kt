package com.aegissoft.dolphyx.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegissoft.dolphyx.R
import com.aegissoft.dolphyx.engine.ble.BleDeviceItem
import com.aegissoft.dolphyx.engine.ble.GattDiscoveryState
import com.aegissoft.dolphyx.ui.DolphyXViewModel
import com.aegissoft.dolphyx.ui.components.DolphyEmptyState
import com.aegissoft.dolphyx.ui.components.DolphyScreenHeader
import com.aegissoft.dolphyx.ui.components.DolphySegmentedPill
import com.aegissoft.dolphyx.ui.components.DolphyXCard
import com.aegissoft.dolphyx.ui.components.DolphyXStatusBadge

private enum class BleFilter {
    ALL,
    BONDED,
    LIVE,
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BleScreen(
    viewModel: DolphyXViewModel,
    onRequestBlePermissions: (() -> Unit) -> Unit,
    onBack: () -> Unit,
) {
    val isScanning by viewModel.bleEngine.isScanning.collectAsState()
    val devices by viewModel.bleEngine.devices.collectAsState()
    val gattServices by viewModel.bleEngine.gattServices.collectAsState()
    val gattDiscoveryState by viewModel.bleEngine.gattDiscoveryState.collectAsState()
    val connectingAddress by viewModel.bleEngine.connectingAddress.collectAsState()
    val connectedAddress by viewModel.bleEngine.connectedAddress.collectAsState()
    val statusMessage by viewModel.bleEngine.statusMessage.collectAsState()
    val statusIsError by viewModel.bleEngine.statusIsError.collectAsState()
    val adapterEnabled by viewModel.bleEngine.adapterEnabled.collectAsState()

    var activeFilter by remember { mutableStateOf(BleFilter.ALL) }

    val filteredDevices = remember(devices, activeFilter) {
        when (activeFilter) {
            BleFilter.ALL -> devices
            BleFilter.BONDED -> devices.filter { it.isBonded }
            BleFilter.LIVE -> devices.filter { !it.isBonded || it.rssi != 0 }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            DolphyScreenHeader(
                title = stringResource(R.string.ble_title),
                subtitle = stringResource(R.string.ble_subtitle),
                onBack = onBack,
            )
        }

        item {
            DolphyXCard {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DolphyXStatusBadge(
                        label = if (adapterEnabled) {
                            stringResource(R.string.status_active)
                        } else {
                            stringResource(R.string.ble_adapter_disabled)
                        },
                        active = adapterEnabled,
                        icon = Icons.Rounded.Bluetooth,
                    )
                    DolphyXStatusBadge(
                        label = if (isScanning) {
                            stringResource(R.string.status_scanning)
                        } else {
                            stringResource(R.string.status_idle)
                        },
                        active = isScanning,
                        icon = Icons.Rounded.BluetoothSearching,
                    )
                }

                if (isScanning) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            if (isScanning) {
                                viewModel.bleEngine.stopScan()
                            } else {
                                onRequestBlePermissions {
                                    viewModel.bleEngine.refreshBondedDevices()
                                    viewModel.bleEngine.startScan()
                                }
                            }
                        },
                        enabled = isScanning || adapterEnabled,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = if (isScanning) Icons.Rounded.Stop else Icons.Rounded.BluetoothSearching,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isScanning) {
                                stringResource(R.string.ble_stop_scan)
                            } else {
                                stringResource(R.string.ble_start_scan)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    FilledTonalButton(
                        onClick = {
                            onRequestBlePermissions { viewModel.bleEngine.refreshBondedDevices() }
                        },
                        enabled = adapterEnabled,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.action_refresh),
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = stringResource(R.string.ble_bonded_devices), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }

                    val status = if (!adapterEnabled) {
                        stringResource(R.string.ble_status_bt_disabled) to true
                    } else {
                        statusMessage?.let { it to statusIsError } ?: (null to false)
                    }
                    val (statusText, isError) = status
                    if (!statusText.isNullOrBlank()) {
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                val filterLabels = listOf(
                    stringResource(R.string.ble_filter_all),
                    stringResource(R.string.ble_filter_bonded),
                    stringResource(R.string.ble_filter_live),
                )
                DolphySegmentedPill(
                    options = filterLabels,
                    selectedIndex = when (activeFilter) {
                        BleFilter.ALL -> 0
                        BleFilter.BONDED -> 1
                        BleFilter.LIVE -> 2
                    },
                    onSelect = { index ->
                        activeFilter = when (index) {
                            1 -> BleFilter.BONDED
                            2 -> BleFilter.LIVE
                            else -> BleFilter.ALL
                        }
                    },
                )
            }
        }

        val connecting = connectingAddress
        if (connectedAddress == null && connecting != null) {
            item {
                DolphyXCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = stringResource(R.string.ble_status_connecting, connecting),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = connecting,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { viewModel.bleEngine.disconnectGatt() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LinkOff,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = stringResource(R.string.ble_disconnect_gatt), maxLines = 1)
                    }
                }
            }
        }

        val connected = connectedAddress
        if (connected != null) {
            item {
                DolphyXCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.ble_services_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = connected,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        OutlinedButton(onClick = { viewModel.bleEngine.disconnectGatt() }) {
                            Icon(
                                imageVector = Icons.Rounded.LinkOff,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(text = stringResource(R.string.ble_disconnect_gatt))
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    when (gattDiscoveryState) {
                        GattDiscoveryState.IDLE,
                        GattDiscoveryState.DISCOVERING,
                        -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text(
                                    text = stringResource(R.string.ble_services_discovering),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        GattDiscoveryState.READY -> {
                            if (gattServices.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.ble_services_empty),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                gattServices.forEach { svc ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp),
                                    ) {
                                        Text(
                                            text = svc.uuid,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.secondary,
                                        )
                                        svc.characteristicUuids.forEach { chUuid ->
                                            Text(
                                                text = "  $chUuid",
                                                style = MaterialTheme.typography.bodySmall,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        GattDiscoveryState.EMPTY -> {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.ble_services_empty),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedButton(
                                    onClick = { viewModel.bleEngine.retryServiceDiscovery() },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(text = stringResource(R.string.action_retry), maxLines = 1)
                                }
                            }
                        }

                        GattDiscoveryState.FAILED -> {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = statusMessage ?: stringResource(R.string.ble_status_discovery_start_failed),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                OutlinedButton(
                                    onClick = { viewModel.bleEngine.retryServiceDiscovery() },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(text = stringResource(R.string.action_retry), maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (filteredDevices.isEmpty()) {
            item {
                DolphyXCard {
                    if (isScanning) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = stringResource(R.string.ble_scanning_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        DolphyEmptyState(
                            title = stringResource(R.string.ble_empty_devices),
                            subtitle = stringResource(R.string.ble_empty_devices_hint),
                            icon = Icons.Rounded.BluetoothSearching,
                        )
                    }
                }
            }
        } else {
            items(filteredDevices, key = { it.address }) { device ->
                BleDeviceRow(
                    device = device,
                    isConnected = connectedAddress == device.address,
                    onConnect = {
                        onRequestBlePermissions { viewModel.bleEngine.connectGatt(device.address) }
                    },
                    onDisconnect = { viewModel.bleEngine.disconnectGatt() },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BleDeviceRow(
    device: BleDeviceItem,
    isConnected: Boolean,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    DolphyXCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = device.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = device.address,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = device.vendor ?: stringResource(R.string.ble_vendor_unknown),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }

            if (isConnected) {
                OutlinedButton(onClick = onDisconnect) {
                    Icon(
                        imageVector = Icons.Rounded.LinkOff,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = stringResource(R.string.ble_disconnect_gatt))
                }
            } else {
                FilledTonalButton(onClick = onConnect) {
                    Icon(
                        imageVector = Icons.Rounded.Link,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = stringResource(R.string.ble_connect_gatt))
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (device.isBonded) {
                DolphyXStatusBadge(
                    label = stringResource(R.string.ble_bonded_devices),
                    active = true,
                    icon = Icons.Rounded.BluetoothConnected,
                )
            }
            if (device.rssi != 0) {
                DolphyXStatusBadge(
                    label = stringResource(R.string.ble_rssi_label, device.rssi),
                    active = device.rssi > -75,
                    icon = Icons.Rounded.Memory,
                )
            }
            DolphyXStatusBadge(
                label = stringResource(R.string.ble_transport_le),
                active = true,
                icon = Icons.Rounded.Security,
            )
        }
    }
}
