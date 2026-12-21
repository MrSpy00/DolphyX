package com.aegissoft.dolphyx.ui.screens

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aegissoft.dolphyx.R
import com.aegissoft.dolphyx.core.config.DolphyXConfig
import com.aegissoft.dolphyx.engine.network.DnsLookupResult
import com.aegissoft.dolphyx.engine.network.LanHost
import com.aegissoft.dolphyx.engine.network.LanScannerEngine
import com.aegissoft.dolphyx.engine.network.TlsCertificateInfo
import com.aegissoft.dolphyx.ui.components.DolphyEmptyState
import com.aegissoft.dolphyx.ui.components.DolphyPrimaryPillButton
import com.aegissoft.dolphyx.ui.components.DolphyScreenHeader
import com.aegissoft.dolphyx.ui.components.DolphyValueRow
import com.aegissoft.dolphyx.ui.components.DolphyXCard
import com.aegissoft.dolphyx.ui.components.DolphyXSectionHeader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull

private enum class ScanOutcome { NONE, COMPLETED, CANCELLED, TIMED_OUT }

private const val SCAN_TIMEOUT_MS = 15_000L
private const val DNS_TIMEOUT_MS = 8_000L
private const val TLS_TIMEOUT_MS = 14_000L

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LanScannerScreen(onBack: () -> Unit) {
    val engine = remember { LanScannerEngine() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val vpnActive = remember(context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        cm?.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }
    var scanning by remember { mutableStateOf(false) }
    var scanned by remember { mutableStateOf(false) }
    var scanOutcome by remember { mutableStateOf(ScanOutcome.NONE) }
    var scanJob by remember { mutableStateOf<Job?>(null) }
    val progressFlow = remember { MutableStateFlow(0) }
    val progress by progressFlow.collectAsState()
    val foundHosts = remember { MutableStateFlow<List<LanHost>>(emptyList()) }
    val hosts by foundHosts.collectAsState()
    var dnsHost by remember { mutableStateOf(DolphyXConfig.appWebsite) }
    var dnsResult by remember { mutableStateOf<DnsLookupResult?>(null) }
    var tlsResult by remember { mutableStateOf<TlsCertificateInfo?>(null) }
    var dnsLoading by remember { mutableStateOf(false) }
    var tlsLoading by remember { mutableStateOf(false) }
    var dnsJob by remember { mutableStateOf<Job?>(null) }
    var tlsJob by remember { mutableStateOf<Job?>(null) }

    val localIp = remember { engine.localIpv4() }
    val subnet = remember { engine.localSubnetBase() }

    DisposableEffect(Unit) {
        onDispose {
            scanJob?.cancel()
            dnsJob?.cancel()
            tlsJob?.cancel()
        }
    }

    fun startScan() {
        if (scanning || vpnActive || subnet == null) return
        foundHosts.value = emptyList()
        progressFlow.value = 0
        scanned = false
        scanOutcome = ScanOutcome.NONE
        scanning = true
        val job = scope.launch {
            try {
                val result = withTimeoutOrNull(SCAN_TIMEOUT_MS) {
                    engine.scan(
                        onHost = { host ->
                            foundHosts.update { current ->
                                (current.filterNot { it.ip == host.ip } + host)
                                    .sortedBy { it.ip.substringAfterLast('.').toIntOrNull() ?: 0 }
                            }
                        },
                        onProgress = { octet -> progressFlow.update { maxOf(it, octet) } },
                    )
                }
                if (result == null) {
                    scanOutcome = ScanOutcome.TIMED_OUT
                } else {
                    foundHosts.value = result
                    scanOutcome = ScanOutcome.COMPLETED
                }
                scanned = true
            } catch (e: CancellationException) {
                scanOutcome = ScanOutcome.CANCELLED
                scanned = true
                throw e
            } finally {
                scanning = false
                scanJob = null
            }
        }
        scanJob = job
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            DolphyScreenHeader(
                title = stringResource(R.string.lan_title),
                subtitle = stringResource(R.string.lan_subtitle),
                onBack = onBack,
            )
        }
        item {
            DolphyXCard {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Wifi,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "${stringResource(R.string.lan_local_ip)}: ${localIp ?: stringResource(R.string.status_unavailable)}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "${stringResource(R.string.lan_subnet)}: ${subnet ?: "-"}.0/24",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DolphyPrimaryPillButton(
                        text = if (scanning) {
                            stringResource(R.string.lan_scanning, progress)
                        } else {
                            stringResource(R.string.lan_scan)
                        },
                        icon = Icons.Rounded.Radar,
                        enabled = !scanning && !vpnActive && subnet != null,
                        modifier = Modifier.weight(1f),
                        onClick = ::startScan,
                    )
                    if (scanning) {
                        FilledTonalButton(
                            onClick = { scanJob?.cancel() },
                            modifier = Modifier.height(64.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = stringResource(R.string.action_stop), maxLines = 1)
                        }
                    }
                }
                if (scanning) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0, 254) / 254f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                val statusText = when {
                    vpnActive -> stringResource(R.string.lan_vpn_warning)
                    subnet == null -> stringResource(R.string.lan_no_network)
                    scanning -> stringResource(R.string.lan_scanning, progress)
                    scanOutcome == ScanOutcome.CANCELLED -> stringResource(R.string.lan_scan_cancelled)
                    scanOutcome == ScanOutcome.TIMED_OUT -> stringResource(R.string.lan_scan_timeout)
                    scanned -> pluralStringResource(R.plurals.lan_scan_hint, hosts.size, hosts.size)
                    else -> stringResource(R.string.lan_scan_idle_hint)
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (vpnActive || subnet == null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }

        if (!scanning && scanned && hosts.isEmpty()) {
            item {
                DolphyXCard {
                    DolphyEmptyState(
                        title = stringResource(R.string.lan_no_hosts),
                        subtitle = stringResource(R.string.lan_no_hosts_hint),
                        icon = Icons.Rounded.Lan,
                    )
                }
            }
        } else {
            items(hosts, key = { it.ip }) { host ->
                LanHostRow(host)
            }
        }

        item {
            DolphyXCard {
                DolphyXSectionHeader(
                    title = stringResource(R.string.lan_dns_title),
                    subtitle = stringResource(R.string.lan_dns_hint),
                    icon = Icons.Rounded.Dns,
                )
                OutlinedTextField(
                    value = dnsHost,
                    onValueChange = { value ->
                        if (value.trim() != dnsHost.trim()) {
                            dnsResult = null
                            tlsResult = null
                        }
                        dnsHost = value
                    },
                    label = { Text(text = stringResource(R.string.lan_dns_host)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    FilledTonalButton(
                        onClick = {
                            val target = dnsHost.trim()
                            if (target.isBlank()) return@FilledTonalButton
                            dnsJob?.cancel()
                            dnsLoading = true
                            dnsResult = null
                            val job = scope.launch {
                                try {
                                    val result = withTimeoutOrNull(DNS_TIMEOUT_MS) {
                                        runInterruptible(Dispatchers.IO) { engine.resolveDns(target) }
                                    } ?: DnsLookupResult(
                                        host = target,
                                        addresses = emptyList(),
                                        error = resources.getString(R.string.lan_dns_timeout),
                                    )
                                    dnsResult = result
                                } finally {
                                    dnsLoading = false
                                    dnsJob = null
                                }
                            }
                            dnsJob = job
                        },
                        enabled = !dnsLoading && dnsHost.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) {
                        if (dnsLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = LocalContentColor.current,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.lan_dns_running),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 14.sp),
                            )
                        } else {
                            Text(text = stringResource(R.string.lan_dns_button), maxLines = 1)
                        }
                    }
                    FilledTonalButton(
                        onClick = {
                            val target = dnsHost.trim()
                            if (target.isBlank()) return@FilledTonalButton
                            tlsJob?.cancel()
                            tlsLoading = true
                            tlsResult = null
                            val job = scope.launch {
                                try {
                                    val result = withTimeoutOrNull(TLS_TIMEOUT_MS) {
                                        runInterruptible(Dispatchers.IO) { engine.inspectTls(target) }
                                    } ?: TlsCertificateInfo(
                                        host = target,
                                        subject = "",
                                        issuer = "",
                                        notAfter = "",
                                        protocol = "",
                                        cipher = "",
                                        error = resources.getString(R.string.lan_tls_timeout),
                                    )
                                    tlsResult = result
                                } finally {
                                    tlsLoading = false
                                    tlsJob = null
                                }
                            }
                            tlsJob = job
                        },
                        enabled = !tlsLoading && dnsHost.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) {
                        if (tlsLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = LocalContentColor.current,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.lan_tls_running),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 14.sp),
                            )
                        } else {
                            Icon(imageVector = Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(text = stringResource(R.string.lan_tls_button), maxLines = 1)
                        }
                    }
                }
                val dns = dnsResult
                if (dns != null) {
                    DolphyValueRow(
                        label = stringResource(R.string.lan_dns_result),
                        value = dns.addresses.joinToString(", ").ifBlank { dns.error ?: "-" },
                    )
                }
                val tls = tlsResult
                if (tls != null) {
                    Text(
                        text = stringResource(R.string.lan_tls_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (tls.error != null) {
                        Text(
                            text = tls.error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        DolphyValueRow(label = stringResource(R.string.lan_tls_subject), value = tls.subject)
                        DolphyValueRow(label = stringResource(R.string.lan_tls_issuer), value = tls.issuer)
                        DolphyValueRow(label = stringResource(R.string.lan_tls_expiry), value = tls.notAfter)
                        DolphyValueRow(label = stringResource(R.string.lan_tls_protocol), value = "${tls.protocol} / ${tls.cipher}")
                    }
                }
            }
        }
    }
}

@Composable
private fun LanHostRow(host: LanHost) {
    DolphyXCard(contentPadding = PaddingValues(13.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = host.hostname ?: host.ip,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = host.ip,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                )
            }
            Text(
                text = if (host.latencyMs >= 0) stringResource(R.string.unit_milliseconds, host.latencyMs) else "-",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            host.openPorts.forEach { port ->
                Text(
                    text = ":$port",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}
