package com.aegissoft.dolphyx.engine.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import com.aegissoft.dolphyx.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque

/**
 * Shared mDNS/DNS-SD discovery plumbing for the printer and camera screens.
 *
 * [NsdManager] permits exactly one `resolveService()` call at a time: a second call
 * fails with `FAILURE_ALREADY_ACTIVE`. The previous implementation also claimed the
 * dedupe key *before* resolving and never released it, so a printer or camera that
 * lost that race stayed invisible for the rest of the session.
 *
 * Everything here funnels through a single slot: a service is claimed, queued,
 * resolved, then released. A failed resolve drops the claim so the next
 * `onServiceFound` can retry it, and `FAILURE_ALREADY_ACTIVE` is retried shortly
 * instead of being reported as a permanent failure.
 */
class MdnsDiscovery(
    context: Context,
    private val serviceTypes: List<String>,
    private val onResolved: (NsdServiceInfo) -> Unit,
    private val onLost: (NsdServiceInfo) -> Unit,
) {

    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val handler = Handler(Looper.getMainLooper())

    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val activeTypes = mutableSetOf<String>()
    private val claimed = mutableSetOf<String>()
    private val pending = ArrayDeque<NsdServiceInfo>()
    private var resolvingKey: String? = null
    private var stopped = true

    private val _isDiscovering = MutableStateFlow(false)
    val isDiscovering: StateFlow<Boolean> = _isDiscovering.asStateFlow()

    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status.asStateFlow()

    fun start() {
        val manager = nsdManager ?: run {
            _status.value = appContext.getString(R.string.nsd_status_unavailable)
            return
        }
        if (_isDiscovering.value) return
        synchronized(this) {
            stopped = false
            claimed.clear()
            pending.clear()
            resolvingKey = null
            activeTypes.clear()
        }
        _isDiscovering.value = true
        serviceTypes.forEach { type ->
            val listener = createListener(type)
            listeners += listener
            try {
                manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
            } catch (e: Exception) {
                listeners.remove(listener)
                _status.value = e.message
            }
        }
    }

    fun stop() {
        val manager = nsdManager ?: return
        synchronized(this) {
            stopped = true
            pending.clear()
            claimed.clear()
            resolvingKey = null
            activeTypes.clear()
        }
        listeners.forEach { listener -> runCatching { manager.stopServiceDiscovery(listener) } }
        listeners.clear()
        _isDiscovering.value = false
    }

    private fun createListener(serviceType: String): NsdManager.DiscoveryListener =
        object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {
                synchronized(this@MdnsDiscovery) { activeTypes += type }
                _isDiscovering.value = true
                _status.value = appContext.getString(R.string.nsd_status_searching)
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType != serviceType) return
                enqueue(serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                onLost(serviceInfo)
            }

            override fun onDiscoveryStopped(type: String) {
                val remaining = synchronized(this@MdnsDiscovery) {
                    activeTypes -= type
                    activeTypes.size
                }
                if (remaining == 0) _isDiscovering.value = false
            }

            override fun onStartDiscoveryFailed(type: String, errorCode: Int) {
                synchronized(this@MdnsDiscovery) { activeTypes -= type }
                _status.value = appContext.getString(R.string.nsd_status_discovery_failed, errorCode)
                if (activeTypes.isEmpty()) _isDiscovering.value = false
            }

            override fun onStopDiscoveryFailed(type: String, errorCode: Int) {
                _status.value = appContext.getString(R.string.nsd_status_stop_failed, errorCode)
            }
        }

    private fun enqueue(info: NsdServiceInfo) {
        val key = keyOf(info)
        synchronized(this) {
            if (stopped || resolvingKey == key || !claimed.add(key)) return
            pending.addLast(info)
        }
        pump()
    }

    private fun pump() {
        val manager = nsdManager ?: return
        val next: NsdServiceInfo
        val key: String
        synchronized(this) {
            if (stopped || resolvingKey != null) return
            next = pending.pollFirst() ?: return
            key = keyOf(next)
            resolvingKey = key
        }

        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                var message: String? = null
                val retry = synchronized(this@MdnsDiscovery) {
                    if (resolvingKey == key) resolvingKey = null
                    if (errorCode == NsdManager.FAILURE_ALREADY_ACTIVE && !stopped) {
                        // Another resolve is still in flight somewhere; keep the claim
                        // and try again instead of declaring the device dead.
                        pending.addFirst(info)
                        true
                    } else {
                        claimed.remove(key)
                        message = appContext.getString(R.string.nsd_status_resolve_failed, errorCode)
                        false
                    }
                }
                message?.let { _status.value = it }
                if (retry) {
                    handler.postDelayed({ pump() }, RESOLVE_RETRY_MS)
                } else {
                    pump()
                }
            }

            override fun onServiceResolved(info: NsdServiceInfo) {
                val accepted = synchronized(this@MdnsDiscovery) {
                    if (resolvingKey == key) resolvingKey = null
                    !stopped
                }
                if (accepted) onResolved(info)
                pump()
            }
        }

        try {
            manager.resolveService(next, listener)
        } catch (e: Exception) {
            synchronized(this) {
                if (resolvingKey == key) resolvingKey = null
                claimed.remove(key)
            }
            _status.value = e.message
            pump()
        }
    }

    private fun keyOf(info: NsdServiceInfo): String =
        "${info.serviceName}|${info.serviceType}"

    private companion object {
        const val RESOLVE_RETRY_MS = 350L
    }
}
