package com.aegissoft.dolphyx.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.ElectricScooter
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.aegissoft.dolphyx.R
import com.aegissoft.dolphyx.engine.ble.ScooterDevice
import com.aegissoft.dolphyx.engine.ble.ScooterReading
import com.aegissoft.dolphyx.engine.ble.ScooterTelemetryEngine
import com.aegissoft.dolphyx.ui.components.DolphyEmptyState
import com.aegissoft.dolphyx.ui.components.DolphyPrimaryPillButton
import com.aegissoft.dolphyx.ui.components.DolphyScreenHeader
import com.aegissoft.dolphyx.ui.components.DolphyValueRow
import com.aegissoft.dolphyx.ui.components.DolphyXCard
import com.aegissoft.dolphyx.ui.components.DolphyXStatusBadge

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScooterScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val engine = remember { ScooterTelemetryEngine(context) }
    val state by engine.state.collectAsState()
    var permissionsGranted by remember { mutableStateOf(hasScooterPermission(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { permissionsGranted = hasScooterPermission(context) }

    DisposableEffect(Unit) {
        onDispose { engine.release() }
    }

    fun guarded(action: () -> Unit) {
        if (permissionsGranted) action() else permissionLauncher.launch(scooterPermissions())
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            DolphyScreenHeader(
                title = stringResource(R.string.scooter_title),
                subtitle = stringResource(R.string.scooter_subtitle),
                onBack = onBack,
            )
        }
        item {
            DolphyXCard {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DolphyXStatusBadge(
                        label = if (state.scanning) stringResource(R.string.status_scanning) else stringResource(R.string.status_idle),
                        active = state.scanning,
                        icon = Icons.Rounded.Radar,
                    )
                    if (state.connectedAddress != null) {
                        DolphyXStatusBadge(
                            label = state.connectedName ?: stringResource(R.string.scooter_connected),
                            active = true,
                            icon = Icons.Rounded.ElectricScooter,
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.scooter_read_only),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!permissionsGranted) {
                    DolphyPrimaryPillButton(
                        text = stringResource(R.string.action_grant_permission),
                        icon = Icons.Rounded.Bluetooth,
                        onClick = { permissionLauncher.launch(scooterPermissions()) },
                    )
                }
                DolphyPrimaryPillButton(
                    text = if (state.scanning) {
                        stringResource(R.string.scooter_stop)
                    } else {
                        stringResource(R.string.scooter_scan)
                    },
                    icon = if (state.scanning) Icons.Rounded.Stop else Icons.Rounded.Bluetooth,
                    enabled = permissionsGranted && state.supported,
                    onClick = { guarded { if (state.scanning) engine.stopScan() else engine.startScan() } },
                )
                state.message?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (state.connectedAddress != null) {
            item {
                DolphyXCard {
                    Text(
                        text = stringResource(R.string.scooter_readings),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    ReadingRows(state.reading)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ScooterChip(
                            text = stringResource(R.string.scooter_disconnect),
                            enabled = true,
                            onClick = { engine.disconnect() },
                        )
                    }
                }
            }
            if (state.frames.isNotEmpty()) {
                item {
                    DolphyXCard {
                        Text(
                            text = stringResource(R.string.scooter_frames),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        state.frames.takeLast(6).forEach { frame ->
                            Text(
                                text = frame,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        } else if (state.devices.isEmpty()) {
            item {
                DolphyXCard {
                    DolphyEmptyState(
                        title = stringResource(R.string.scooter_empty),
                        subtitle = stringResource(R.string.scooter_empty_hint),
                        icon = Icons.Rounded.ElectricScooter,
                    )
                }
            }
        } else {
            items(state.devices.size) { index ->
                val device: ScooterDevice = state.devices[index]
                Surface(
                    onClick = { guarded { engine.connect(device.address, device.name) } },
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = device.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = device.address,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        Text(
                            text = stringResource(R.string.led_rssi, device.rssi),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadingRows(reading: ScooterReading) {
    val unknown = stringResource(R.string.scooter_unknown)
    DolphyValueRow(
        label = stringResource(R.string.scooter_battery),
        value = reading.batteryPercent?.let { "$it%" } ?: unknown,
    )
    DolphyValueRow(
        label = stringResource(R.string.scooter_manufacturer),
        value = reading.manufacturer ?: unknown,
    )
    DolphyValueRow(
        label = stringResource(R.string.scooter_model),
        value = reading.model ?: unknown,
    )
    DolphyValueRow(
        label = stringResource(R.string.scooter_serial),
        value = reading.serial ?: unknown,
    )
    DolphyValueRow(
        label = stringResource(R.string.scooter_firmware),
        value = reading.firmware ?: unknown,
    )
}

@Composable
private fun ScooterChip(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.heightIn(min = 48.dp),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun hasScooterPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
    }
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.BLUETOOTH_SCAN,
    ) == PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT,
        ) == PackageManager.PERMISSION_GRANTED
}

private fun scooterPermissions(): Array<String> = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
} else {
    arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
}
