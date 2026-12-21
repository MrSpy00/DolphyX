package com.aegissoft.dolphyx.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegissoft.dolphyx.R
import com.aegissoft.dolphyx.engine.cast.DlnaCastEngine
import com.aegissoft.dolphyx.engine.cast.DlnaDevice
import com.aegissoft.dolphyx.engine.cast.LocalMediaServer
import com.aegissoft.dolphyx.ui.components.DolphyEmptyState
import com.aegissoft.dolphyx.ui.components.DolphyPrimaryPillButton
import com.aegissoft.dolphyx.ui.components.DolphyScreenHeader
import com.aegissoft.dolphyx.ui.components.DolphyXCard
import com.aegissoft.dolphyx.ui.components.DolphyXStatusBadge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private enum class CastDiscoveryOutcome { NONE, DONE, CANCELLED, TIMED_OUT, FAILED }

private const val DISCOVERY_TIMEOUT_MS = 8_000L

@Composable
fun CastScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val engine = remember { DlnaCastEngine() }
    val mediaServer = remember { LocalMediaServer() }

    var devices by remember { mutableStateOf<List<DlnaDevice>>(emptyList()) }
    var discovering by remember { mutableStateOf(false) }
    var discoveryOutcome by remember { mutableStateOf(CastDiscoveryOutcome.NONE) }
    var discoverJob by remember { mutableStateOf<Job?>(null) }
    var selected by remember { mutableStateOf<DlnaDevice?>(null) }
    var mediaUri by remember { mutableStateOf<Uri?>(null) }
    var mediaName by remember { mutableStateOf<String?>(null) }
    var casting by remember { mutableStateOf(false) }
    var preparing by remember { mutableStateOf(false) }
    var castJob by remember { mutableStateOf<Job?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var localUrl by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            discoverJob?.cancel()
            castJob?.cancel()
            mediaServer.stop()
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            mediaUri = uri
            mediaName = uri.lastPathSegment?.substringAfterLast('/')
            statusMessage = null
            statusIsError = false
        }
    }

    fun startDiscovery() {
        if (discovering) return
        discovering = true
        discoveryOutcome = CastDiscoveryOutcome.NONE
        val job = scope.launch {
            try {
                val found = withTimeoutOrNull(DISCOVERY_TIMEOUT_MS) { engine.discover() }
                if (found == null) {
                    discoveryOutcome = CastDiscoveryOutcome.TIMED_OUT
                } else {
                    devices = found
                    discoveryOutcome = CastDiscoveryOutcome.DONE
                }
            } catch (e: CancellationException) {
                discoveryOutcome = CastDiscoveryOutcome.CANCELLED
                throw e
            } catch (_: Exception) {
                discoveryOutcome = CastDiscoveryOutcome.FAILED
            } finally {
                discovering = false
                discoverJob = null
            }
        }
        discoverJob = job
    }

    fun stopCasting() {
        castJob?.cancel()
        castJob = null
        preparing = false
        val target = selected
        scope.launch {
            if (target != null) {
                withContext(Dispatchers.IO) { runCatching { engine.stop(target) } }
            }
            mediaServer.stop()
            casting = false
            localUrl = null
            statusMessage = null
            statusIsError = false
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            DolphyScreenHeader(
                title = stringResource(R.string.cast_title),
                subtitle = stringResource(R.string.cast_subtitle),
                onBack = onBack,
            )
        }

        item {
            DolphyXCard {
                DolphyXStatusBadge(
                    label = if (discovering) {
                        stringResource(R.string.cast_discovering)
                    } else {
                        stringResource(R.string.status_idle)
                    },
                    active = discovering,
                    icon = Icons.Rounded.Radar,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DolphyPrimaryPillButton(
                        text = if (discovering) {
                            stringResource(R.string.cast_discovering)
                        } else {
                            stringResource(R.string.cast_discover)
                        },
                        icon = if (discovering) Icons.Rounded.Radar else Icons.Rounded.Cast,
                        enabled = !discovering,
                        modifier = Modifier.weight(1f),
                        onClick = ::startDiscovery,
                    )
                    if (discovering) {
                        FilledTonalButton(
                            onClick = { discoverJob?.cancel() },
                            modifier = Modifier.height(64.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = stringResource(R.string.cast_stop), maxLines = 1)
                        }
                    }
                }
                if (discovering) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                val discoveryMessage = when (discoveryOutcome) {
                    CastDiscoveryOutcome.CANCELLED -> stringResource(R.string.cast_discovery_cancelled) to false
                    CastDiscoveryOutcome.TIMED_OUT -> stringResource(R.string.cast_discovery_timeout) to true
                    CastDiscoveryOutcome.FAILED -> stringResource(R.string.cast_discovery_failed) to true
                    CastDiscoveryOutcome.DONE -> pluralStringResource(
                        R.plurals.cast_discovery_found,
                        devices.size,
                        devices.size,
                    ) to false
                    CastDiscoveryOutcome.NONE -> null to false
                }
                val message = discoveryMessage.first
                if (message != null) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (discoveryMessage.second) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (discovering) {
            item {
                DolphyXCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        Text(
                            text = stringResource(R.string.cast_discovering),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        } else if (devices.isEmpty()) {
            item {
                DolphyXCard {
                    DolphyEmptyState(
                        title = stringResource(R.string.cast_empty),
                        subtitle = stringResource(R.string.cast_empty_hint),
                        icon = Icons.Rounded.LiveTv,
                    )
                }
            }
        } else {
            items(devices, key = { it.controlUrl }) { device ->
                val isSelected = selected?.controlUrl == device.controlUrl
                Surface(
                    onClick = { selected = device },
                    shape = RoundedCornerShape(28.dp),
                    color = if (isSelected) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LiveTv,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(24.dp),
                        )
                        Text(
                            text = device.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        item {
            DolphyXCard {
                Text(
                    text = stringResource(R.string.cast_select_media),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                OutlinedButton(
                    onClick = { picker.launch(arrayOf("video/*", "audio/*")) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.VideoFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(
                        text = mediaName ?: stringResource(R.string.cast_no_media),
                        modifier = Modifier.padding(start = 8.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DolphyPrimaryPillButton(
                        text = if (preparing) {
                            stringResource(R.string.cast_preparing)
                        } else {
                            stringResource(R.string.cast_action)
                        },
                        icon = if (preparing) Icons.Rounded.Radar else Icons.Rounded.Cast,
                        enabled = !casting && !preparing,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val target = selected
                            val uri = mediaUri
                            when {
                                target == null -> {
                                    statusMessage = resources.getString(R.string.cast_need_device)
                                    statusIsError = true
                                }
                                uri == null -> {
                                    statusMessage = resources.getString(R.string.cast_need_media)
                                    statusIsError = true
                                }
                                else -> {
                                    castJob?.cancel()
                                    statusMessage = null
                                    statusIsError = false
                                    preparing = true
                                    val job = scope.launch {
                                        try {
                                            val session = withContext(Dispatchers.IO) {
                                                mediaServer.start(context, uri)
                                            }
                                            if (session == null) {
                                                statusMessage = resources.getString(R.string.cast_failed)
                                                statusIsError = true
                                                return@launch
                                            }
                                            localUrl = session.url
                                            val configured = engine.setAvTransportUri(target, session.url)
                                            val playing = configured && engine.play(target)
                                            casting = playing
                                            statusIsError = !playing
                                            statusMessage = if (playing) {
                                                resources.getString(R.string.cast_playing, mediaName.orEmpty())
                                            } else {
                                                resources.getString(R.string.cast_failed)
                                            }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            statusMessage = resources.getString(R.string.cast_failed)
                                            statusIsError = true
                                        } finally {
                                            preparing = false
                                            castJob = null
                                        }
                                    }
                                    castJob = job
                                }
                            }
                        },
                    )
                    Surface(
                        onClick = ::stopCasting,
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.size(56.dp),
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(Icons.Rounded.Stop, contentDescription = stringResource(R.string.cast_stop), tint = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
                if (preparing) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(
                            text = stringResource(R.string.cast_preparing),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (!statusMessage.isNullOrBlank()) {
                    Text(
                        text = statusMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (statusIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val url = localUrl
                if (url != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = url,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Surface(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                clipboard?.setPrimaryClip(ClipData.newPlainText("cast", url))
                                Toast.makeText(context, resources.getString(R.string.cast_copied), Toast.LENGTH_SHORT).show()
                            },
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = stringResource(R.string.cast_copy_url),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(10.dp).size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
