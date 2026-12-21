package com.aegissoft.dolphyx.engine.network

import android.content.Context
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DiscoveredCamera(
    val name: String,
    val host: String,
    val port: Int,
    val serviceType: String,
) {
    val rtspUrl: String get() = "rtsp://${LocalNetwork.urlHost(host)}:$port/"
}

/** mDNS discovery for network cameras that advertise RTSP/ONVIF services. */
class CameraDiscoveryEngine(context: Context) {

    private val appContext = context.applicationContext

    private val _cameras = MutableStateFlow<List<DiscoveredCamera>>(emptyList())
    val cameras: StateFlow<List<DiscoveredCamera>> = _cameras.asStateFlow()

    private val discovery = MdnsDiscovery(
        context = appContext,
        serviceTypes = SERVICE_TYPES,
        onResolved = ::onServiceResolved,
        onLost = ::onServiceLost,
    )

    val isDiscovering: StateFlow<Boolean> = discovery.isDiscovering
    val status: StateFlow<String?> = discovery.status

    fun start() {
        _cameras.value = emptyList()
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
        val camera = DiscoveredCamera(
            name = info.serviceName,
            host = host,
            port = info.port,
            serviceType = info.serviceType,
        )
        _cameras.value = (_cameras.value + camera).distinctBy { "${it.host}:${it.port}" }
    }

    private fun onServiceLost(info: NsdServiceInfo) {
        _cameras.value = _cameras.value.filterNot {
            it.name == info.serviceName && it.serviceType == info.serviceType
        }
    }

    private companion object {
        val SERVICE_TYPES = listOf(
            "_rtsp._tcp",
            "_onvif._tcp",
            "_axis-video._tcp",
            "_dahua._tcp",
        )
    }
}
