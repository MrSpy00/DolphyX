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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.aegissoft.dolphyx.engine.led.LedCommandBuilder
import com.aegissoft.dolphyx.engine.led.LedDevice
import com.aegissoft.dolphyx.engine.led.LedStripEngine
import com.aegissoft.dolphyx.ui.components.DolphyEmptyState
import com.aegissoft.dolphyx.ui.components.DolphyFilterDropdown
import com.aegissoft.dolphyx.ui.components.DolphyPrimaryPillButton
import com.aegissoft.dolphyx.ui.components.DolphyScreenHeader
import com.aegissoft.dolphyx.ui.components.DolphyXCard
import com.aegissoft.dolphyx.ui.components.DolphyXStatusBadge

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LedScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val engine = remember { LedStripEngine(context) }
    val state by engine.state.collectAsState()
    val presets = remember { engine.presets }

    var permissionsGranted by remember { mutableStateOf(hasLedPermission(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { permissionsGranted = hasLedPermission(context) }
    val permissionMessage = stringResource(R.string.led_permission_required)

    var modelId by remember { mutableStateOf(presets.firstOrNull()?.id.orEmpty()) }
    val model = presets.firstOrNull { it.id == modelId } ?: presets.firstOrNull()
    var red by remember { mutableIntStateOf(255) }
    var green by remember { mutableIntStateOf(255) }
    var blue by remember { mutableIntStateOf(255) }
    var brightness by remember { mutableIntStateOf(128) }
    var effect by remember { mutableIntStateOf(1) }
    var rawCommand by remember { mutableStateOf("") }
    var rawError by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose { engine.release() }
    }

    fun guarded(action: () -> Unit) {
        if (!permissionsGranted) {
            permissionLauncher.launch(ledPermissions())
        } else {
            action()
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            DolphyScreenHeader(
                title = stringResource(R.string.led_title),
                subtitle = stringResource(R.string.led_subtitle),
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
                            label = state.connectedName ?: stringResource(R.string.led_ready),
                            active = state.ready,
                            icon = Icons.Rounded.Lightbulb,
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.led_experimental),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!permissionsGranted) {
                    DolphyPrimaryPillButton(
                        text = stringResource(R.string.action_grant_permission),
                        icon = Icons.Rounded.Bluetooth,
                        onClick = { permissionLauncher.launch(ledPermissions()) },
                    )
                }
                DolphyPrimaryPillButton(
                    text = if (state.scanning) {
                        stringResource(R.string.led_stop)
                    } else {
                        stringResource(R.string.led_scan)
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
                        text = stringResource(R.string.led_control_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = state.connectedAddress.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (presets.isNotEmpty()) {
                        DolphyFilterDropdown(
                            label = stringResource(R.string.led_model),
                            value = model?.name ?: stringResource(R.string.led_model_unknown),
                            options = presets.map { it.name },
                            onSelect = { name ->
                                presets.firstOrNull { it.name == name }?.let { modelId = it.id }
                            },
                        )
                    }

                    val send = { command: String, values: Map<String, Int> ->
                        val selected = model
                        if (selected == null) {
                            false
                        } else {
                            val frame = LedCommandBuilder.build(selected, command, values)
                            if (frame == null) false else engine.send(frame)
                        }
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LedActionChip(
                            text = stringResource(R.string.led_power_on),
                            enabled = state.ready,
                            onClick = { send(LedCommandBuilder.POWER_ON, emptyMap()) },
                        )
                        LedActionChip(
                            text = stringResource(R.string.led_power_off),
                            enabled = state.ready,
                            onClick = { send(LedCommandBuilder.POWER_OFF, emptyMap()) },
                        )
                        LedActionChip(
                            text = stringResource(R.string.led_white),
                            enabled = state.ready,
                            onClick = {
                                send(
                                    LedCommandBuilder.WHITE,
                                    mapOf("w" to 255, "c" to 128),
                                )
                            },
                        )
                        LedActionChip(
                            text = stringResource(R.string.led_query),
                            enabled = state.ready,
                            onClick = { send(LedCommandBuilder.QUERY, emptyMap()) },
                        )
                    }

                    Text(
                        text = stringResource(R.string.led_color),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LedChannelSlider(stringResource(R.string.led_red), red, onChange = { red = it })
                    LedChannelSlider(stringResource(R.string.led_green), green, onChange = { green = it })
                    LedChannelSlider(stringResource(R.string.led_blue), blue, onChange = { blue = it })
                    LedChannelSlider(stringResource(R.string.led_brightness), brightness, onChange = { brightness = it })
                    LedActionChip(
                        text = stringResource(R.string.led_apply_color),
                        enabled = state.ready,
                        onClick = {
                            send(
                                LedCommandBuilder.COLOR,
                                mapOf("r" to red, "g" to green, "b" to blue),
                            )
                        },
                    )

                    LedChannelSlider(
                        label = stringResource(R.string.led_effect_label, effect),
                        value = effect - 1,
                        onChange = { effect = (it + 1).coerceIn(1, 255) },
                        range = 0f..254f,
                    )
                    LedActionChip(
                        text = stringResource(R.string.led_effect_apply),
                        enabled = state.ready,
                        onClick = { send(LedCommandBuilder.EFFECT, mapOf("v" to effect)) },
                    )

                    OutlinedTextField(
                        value = rawCommand,
                        onValueChange = {
                            rawCommand = it
                            rawError = false
                        },
                        label = { Text(stringResource(R.string.led_raw)) },
                        placeholder = { Text(stringResource(R.string.led_raw_hint)) },
                        isError = rawError,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (rawError) {
                        Text(
                            text = stringResource(R.string.led_invalid_hex),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LedActionChip(
                            text = stringResource(R.string.led_send),
                            enabled = state.ready,
                            onClick = {
                                val bytes = LedCommandBuilder.parseHex(rawCommand)
                                if (bytes == null) rawError = true else engine.send(bytes)
                            },
                        )
                        LedActionChip(
                            text = stringResource(R.string.led_disconnect),
                            enabled = true,
                            onClick = { engine.disconnect() },
                        )
                    }

                    state.lastNotification?.let { notification ->
                        Text(
                            text = stringResource(R.string.led_notification, notification),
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

        if (state.connectedAddress == null) {
            if (state.devices.isEmpty()) {
                item {
                    DolphyXCard {
                        DolphyEmptyState(
                            title = stringResource(R.string.led_empty),
                            subtitle = stringResource(R.string.led_empty_hint),
                            icon = Icons.Rounded.Lightbulb,
                        )
                    }
                }
            } else {
                items(state.devices.size) { index ->
                    val device: LedDevice = state.devices[index]
                    Surface(
                        onClick = { guarded { engine.connect(device.address, device.name) } },
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp),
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
}

@Composable
private fun LedChannelSlider(
    label: String,
    value: Int,
    onChange: (Int) -> Unit,
    range: ClosedFloatingPointRange<Float> = 0f..255f,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(min = 76.dp),
        )
        Slider(
            value = value.toFloat().coerceIn(range.start, range.endInclusive),
            onValueChange = { onChange(it.toInt().coerceIn(0, 255)) },
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.onSurface,
                activeTrackColor = MaterialTheme.colorScheme.onSurface,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun LedActionChip(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(999.dp),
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

private fun hasLedPermission(context: Context): Boolean {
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

private fun ledPermissions(): Array<String> = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
} else {
    arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
}
