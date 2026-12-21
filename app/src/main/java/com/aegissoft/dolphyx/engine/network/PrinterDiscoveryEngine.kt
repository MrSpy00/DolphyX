package com.aegissoft.dolphyx.engine.network

import android.content.Context
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DiscoveredPrinter(
    val name: String,
    val host: String,
    val port: Int,
    val serviceType: String,
    val path: String,
) {
    val httpUrl: String
        get() = "${if (serviceType.startsWith("_ipps")) "https" else "http"}://" +
            "${LocalNetwork.urlHost(host)}:$port$path"

    val ippUri: String get() = IppPrintClient.ippUri(host, port, path)
}

/**
 * mDNS/DNS-SD discovery for IPP printers. Discovery only; no print job is sent here.
 *
 * `_printer._tcp` advertises LPD (port 515), which DolphyX does not speak. Printers
 * that publish it almost always run IPP on 631 as well, so the entry is mapped to the
 * standard IPP port with the advertised resource path; if the device really is
 * LPD-only the print request fails and the user sees that failure, never a fake
 * success.
 */
class PrinterDiscoveryEngine(context: Context) {

    private val appContext = context.applicationContext

    private val _printers = MutableStateFlow<List<DiscoveredPrinter>>(emptyList())
    val printers: StateFlow<List<DiscoveredPrinter>> = _printers.asStateFlow()

    private val discovery = MdnsDiscovery(
        context = appContext,
        serviceTypes = SERVICE_TYPES,
        onResolved = ::onServiceResolved,
        onLost = ::onServiceLost,
    )

    val isDiscovering: StateFlow<Boolean> = discovery.isDiscovering
    val status: StateFlow<String?> = discovery.status

    fun start() {
        _printers.value = emptyList()
        discovery.start()
    }

    fun stop() {
        discovery.stop()
    }

    fun release() {
        discovery.stop()
    }

    private fun onServiceResolved(info: NsdServiceInfo) {
        val host = info.host?.hostAddress ?: return
        val isLpd = info.serviceType == LPD_TYPE
        val rawPath = info.attributes["rp"]
            ?.toString(Charsets.UTF_8)
            .orEmpty()
            .ifBlank { IppPrintClient.DEFAULT_PATH }
        val printer = DiscoveredPrinter(
            name = info.serviceName,
            host = host,
            port = if (isLpd) IPP_PORT else info.port,
            serviceType = info.serviceType,
            path = IppPrintClient.sanitizePath(rawPath),
        )
        _printers.value = (_printers.value + printer).distinctBy { "${it.host}:${it.port}" }
    }

    private fun onServiceLost(info: NsdServiceInfo) {
        // A service instance is identified by name + type, not by host, so a printer
        // re-announcing on a new address does not leave a ghost row behind.
        _printers.value = _printers.value.filterNot { it.name == info.serviceName }
    }

    private companion object {
        val SERVICE_TYPES = listOf("_ipp._tcp", "_ipps._tcp", LPD_TYPE)
        const val LPD_TYPE = "_printer._tcp"
        const val IPP_PORT = 631
    }
}
