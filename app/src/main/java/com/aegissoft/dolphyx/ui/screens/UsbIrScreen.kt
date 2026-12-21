package com.aegissoft.dolphyx.ui.screens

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
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegissoft.dolphyx.R
import com.aegissoft.dolphyx.engine.usb.UsbIrDeviceInfo
import com.aegissoft.dolphyx.engine.usb.UsbIrEngine
import com.aegissoft.dolphyx.ui.components.DolphyEmptyState
import com.aegissoft.dolphyx.ui.components.DolphyPrimaryPillButton
import com.aegissoft.dolphyx.ui.components.DolphyScreenHeader
import com.aegissoft.dolphyx.ui.components.DolphyXCard
import com.aegissoft.dolphyx.ui.components.DolphyXStatusBadge

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UsbIrScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val engine = remember { UsbIrEngine(context) }
    val state by engine.state.collectAsState()

    LaunchedEffect(Unit) { engine.refresh() }
    DisposableEffect(Unit) {
        onDispose { engine.release() }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            DolphyScreenHeader(
                title = stringResource(R.string.usb_ir_title),
                subtitle = stringResource(R.string.usb_ir_subtitle),
                onBack = onBack,
            )
        }
        item {
            DolphyXCard {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DolphyXStatusBadge(
                        label = if (state.connectedId != null) {
                            stringResource(R.string.usb_ir_connected)
                        } else {
                            stringResource(R.string.status_idle)
                        },
                        active = state.connectedId != null,
                        icon = Icons.Rounded.SettingsRemote,
                    )
                    if (state.irioReady) {
                        DolphyXStatusBadge(
                            label = stringResource(R.string.usb_ir_irio),
                            active = true,
                            icon = Icons.Rounded.Radar,
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.usb_ir_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                DolphyPrimaryPillButton(
                    text = stringResource(R.string.usb_ir_refresh),
                    icon = Icons.Rounded.Radar,
                    enabled = state.supported,
                    onClick = { engine.refresh() },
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

        if (state.connectedId != null) {
            item {
                DolphyXCard {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        UsbIrChip(
                            text = stringResource(R.string.usb_ir_disconnect),
                            onClick = { engine.disconnect() },
                        )
                    }
                    if (state.received.isEmpty()) {
                        Text(
                            text = stringResource(R.string.usb_ir_waiting),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.usb_ir_received),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        state.received.takeLast(8).forEach { frame ->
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
                        title = stringResource(R.string.usb_ir_empty),
                        subtitle = stringResource(
                            if (state.supported) R.string.usb_ir_empty_hint else R.string.usb_ir_no_host,
                        ),
                        icon = Icons.Rounded.SettingsRemote,
                    )
                }
            }
        } else {
            items(state.devices.size) { index ->
                val device: UsbIrDeviceInfo = state.devices[index]
                Surface(
                    onClick = { engine.connect(device) },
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
                                text = device.label,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (device.isIrToy) {
                                Text(
                                    text = stringResource(R.string.usb_ir_ir_toy),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (device.isIrToy) {
                            UsbIrChip(
                                text = stringResource(R.string.usb_ir_connect),
                                onClick = { engine.connect(device) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UsbIrChip(
    text: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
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
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
