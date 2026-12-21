package com.aegissoft.dolphyx.engine.usb

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Build.VERSION_CODES
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.aegissoft.dolphyx.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.concurrent.thread

data class UsbIrDeviceInfo(
    val id: String,
    val label: String,
    val vendorId: Int,
    val productId: Int,
    val isIrToy: Boolean,
)

data class UsbIrState(
    val supported: Boolean = true,
    val devices: List<UsbIrDeviceInfo> = emptyList(),
    val connectedId: String? = null,
    val irioReady: Boolean = false,
    val received: List<String> = emptyList(),
    val message: String? = null,
)

/**
 * USB host detection and receive-only IRIO session for the USB IR Toy.
 *
 * Only enumeration, handshake and receive are implemented; transmission is
 * intentionally absent because the TX framing is not verified.
 */
@SuppressLint("MissingPermission")
class UsbIrEngine(private val context: Context) {

    private val appContext = context.applicationContext
    private val usbManager: UsbManager? =
        appContext.getSystemService(Context.USB_SERVICE) as? UsbManager

    private val _state = MutableStateFlow(UsbIrState())
    val state: StateFlow<UsbIrState> = _state.asStateFlow()

    private var connection: UsbDeviceConnection? = null
    private var claimedInterface: UsbInterface? = null
    private var readerThread: Thread? = null
    @Volatile
    private var sessionOpen = false
    private var receiverRegistered = false

    private val permissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_USB_PERMISSION) return
            val device = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                ?: return
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            if (granted) {
                openSession(device)
            } else {
                _state.update { it.copy(message = appContext.getString(R.string.usb_ir_permission_denied)) }
            }
        }
    }

    fun refresh() {
        val manager = usbManager
        val supported = context.packageManager.hasSystemFeature("android.hardware.usb.host")
        if (manager == null || !supported) {
            _state.update {
                it.copy(
                    supported = false,
                    devices = emptyList(),
                    message = appContext.getString(R.string.usb_ir_no_host),
                )
            }
            return
        }
        val devices = runCatching { manager.deviceList.values.toList() }.getOrDefault(emptyList())
            .mapIndexed { index, device ->
                val vid = runCatching { device.vendorId }.getOrDefault(0)
                val pid = runCatching { device.productId }.getOrDefault(0)
                val name = runCatching { device.productName }.getOrNull()
                UsbIrDeviceInfo(
                    id = device.deviceId.toString().ifBlank { "dev-$index" },
                    label = IrToyCodec.describeDevice(vid, pid, name),
                    vendorId = vid,
                    productId = pid,
                    isIrToy = IrToyCodec.isIrToy(vid, pid),
                )
            }
            .sortedByDescending { it.isIrToy }
        _state.update { it.copy(supported = true, devices = devices) }
    }

    fun connect(info: UsbIrDeviceInfo) {
        val manager = usbManager ?: return
        if (!info.isIrToy) {
            _state.update { it.copy(message = appContext.getString(R.string.usb_ir_unsupported_device)) }
            return
        }
        val device = findDevice(info.id) ?: run {
            refresh()
            return
        }
        if (manager.hasPermission(device)) {
            openSession(device)
        } else {
            registerReceiver()
            val flags = if (Build.VERSION.SDK_INT >= VERSION_CODES.S) {
                android.app.PendingIntent.FLAG_MUTABLE
            } else {
                0
            }
            val intent = Intent(ACTION_USB_PERMISSION).setPackage(appContext.packageName)
            val pending = android.app.PendingIntent.getBroadcast(
                appContext,
                0,
                intent,
                flags or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            )
            manager.requestPermission(device, pending)
            _state.update { it.copy(message = appContext.getString(R.string.usb_ir_permission_request)) }
        }
    }

    fun disconnect() {
        sessionOpen = false
        readerThread?.let { runCatching { it.interrupt() } }
        readerThread = null
        claimedInterface?.let { iface ->
            runCatching { connection?.releaseInterface(iface) }
        }
        claimedInterface = null
        runCatching { connection?.close() }
        connection = null
        _state.update { it.copy(connectedId = null, irioReady = false) }
    }

    fun release() {
        disconnect()
        if (receiverRegistered) {
            runCatching { appContext.unregisterReceiver(permissionReceiver) }
            receiverRegistered = false
        }
    }

    private fun registerReceiver() {
        if (receiverRegistered) return
        runCatching {
            ContextCompat.registerReceiver(
                appContext,
                permissionReceiver,
                IntentFilter(ACTION_USB_PERMISSION),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
        }
    }

    private fun findDevice(id: String): UsbDevice? {
        val manager = usbManager ?: return null
        return runCatching {
            manager.deviceList.values.firstOrNull { it.deviceId.toString() == id }
        }.getOrNull() ?: runCatching {
            manager.deviceList.values.firstOrNull {
                IrToyCodec.isIrToy(it.vendorId, it.productId)
            }
        }.getOrNull()
    }

    private fun openSession(device: UsbDevice) {
        disconnect()
        val manager = usbManager ?: return
        val conn = runCatching { manager.openDevice(device) }.getOrNull()
        if (conn == null) {
            _state.update { it.copy(message = appContext.getString(R.string.usb_ir_open_failed)) }
            return
        }
        // Prefer the CDC data interface (bulk endpoints); fall back to interface 0.
        val iface = (0 until runCatching { device.interfaceCount }.getOrDefault(0))
            .mapNotNull { runCatching { device.getInterface(it) }.getOrNull() }
            .firstOrNull { candidate ->
                (0 until candidate.endpointCount).any {
                    val ep = candidate.getEndpoint(it)
                    ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK
                }
            } ?: runCatching { device.getInterface(0) }.getOrNull()
        if (iface == null) {
            runCatching { conn.close() }
            _state.update { it.copy(message = appContext.getString(R.string.usb_ir_open_failed)) }
            return
        }
        if (!runCatching { conn.claimInterface(iface, true) }.getOrDefault(false)) {
            runCatching { conn.close() }
            _state.update { it.copy(message = appContext.getString(R.string.usb_ir_claim_failed)) }
            return
        }
        val bulkOut = findEndpoint(iface, UsbConstants.USB_DIR_OUT)
        if (bulkOut == null) {
            runCatching { conn.releaseInterface(iface) }
            runCatching { conn.close() }
            _state.update { it.copy(message = appContext.getString(R.string.usb_ir_not_irio)) }
            return
        }
        connection = conn
        claimedInterface = iface
        _state.update {
            it.copy(
                connectedId = device.deviceId.toString(),
                irioReady = false,
                received = emptyList(),
                message = appContext.getString(R.string.usb_ir_handshake),
            )
        }

        val frame = IrToyCodec.handshakeFrame()
        val written = runCatching {
            conn.bulkTransfer(bulkOut, frame, frame.size, WRITE_TIMEOUT_MS)
        }.getOrDefault(-1)
        if (written < 0) {
            _state.update { it.copy(message = appContext.getString(R.string.usb_ir_not_irio)) }
            disconnect()
            return
        }

        sessionOpen = true
        readerThread = thread(isDaemon = true, name = "dolphyx-usb-ir") {
            val buffer = ByteArray(64)
            val bulkIn = findEndpoint(iface, UsbConstants.USB_DIR_IN)
            var handshakeChecked = false
            val iterations = if (bulkIn == null) RECEIVE_POLLS_WITHOUT_IN else Int.MAX_VALUE
            var poll = 0
            while (sessionOpen && poll < iterations) {
                poll++
                if (bulkIn == null) {
                    runCatching { Thread.sleep(RECEIVE_IDLE_MS) }
                    continue
                }
                val read = runCatching {
                    conn.bulkTransfer(bulkIn, buffer, buffer.size, RECEIVE_TIMEOUT_MS)
                }.getOrDefault(-1)
                if (read <= 0) continue
                val chunk = buffer.copyOf(read)
                if (!handshakeChecked) {
                    handshakeChecked = true
                    if (IrToyCodec.isIrioReply(chunk)) {
                        _state.update {
                            it.copy(
                                irioReady = true,
                                message = appContext.getString(R.string.usb_ir_ready),
                            )
                        }
                        continue
                    } else {
                        _state.update {
                            it.copy(
                                irioReady = false,
                                message = appContext.getString(R.string.usb_ir_not_irio),
                            )
                        }
                    }
                }
                val hex = IrToyCodec.hex(chunk)
                _state.update { current ->
                    val next = (current.received + hex)
                    current.copy(received = if (next.size <= MAX_RECEIVED) next else next.takeLast(MAX_RECEIVED))
                }
            }
        }
    }

    private fun findEndpoint(iface: UsbInterface, direction: Int): UsbEndpoint? {
        val count = runCatching { iface.endpointCount }.getOrDefault(0)
        return (0 until count)
            .mapNotNull { runCatching { iface.getEndpoint(it) }.getOrNull() }
            .firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == direction }
    }

    companion object {
        private const val ACTION_USB_PERMISSION = "com.aegissoft.dolphyx.action.USB_PERMISSION"
        private const val WRITE_TIMEOUT_MS = 500
        private const val RECEIVE_TIMEOUT_MS = 1000
        private const val RECEIVE_IDLE_MS = 250L
        private const val RECEIVE_POLLS_WITHOUT_IN = 20
        private const val MAX_RECEIVED = 16
    }
}
