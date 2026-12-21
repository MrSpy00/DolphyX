package com.aegissoft.dolphyx.engine.hid

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.aegissoft.dolphyx.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

data class HidStatus(
    val supported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P,
    val registered: Boolean = false,
    val connectedHost: String? = null,
    val message: String? = null,
)

/**
 * Bluetooth HID Device (keyboard + consumer + mouse) for the user's own paired host.
 * Registration only; the host must explicitly pair/connect from its Bluetooth settings.
 *
 * The whole HID Device profile exists from API 28. The hardware profile proxy, the
 * SDP settings and the callback are created lazily inside [start] so that loading
 * this class on API 26-27 never resolves a missing platform class; [supported]
 * stays false there and the UI disables every control.
 */
@SuppressLint("NewApi", "MissingPermission")
class BluetoothHidController(private val context: Context) {

    private val appContext = context.applicationContext

    private val adapter: BluetoothAdapter? =
        (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    @Volatile
    private var hidDevice: BluetoothHidDevice? = null

    @Volatile
    private var host: BluetoothDevice? = null

    @Volatile
    private var released = false

    private val _status = MutableStateFlow(HidStatus())
    val status: StateFlow<HidStatus> = _status.asStateFlow()

    /**
     * Created on first use, never in the constructor: instantiating
     * [BluetoothHidDevice.Callback] on API 26-27 would throw NoClassDefFoundError.
     */
    private val callback: BluetoothHidDevice.Callback by lazy {
        object : BluetoothHidDevice.Callback() {
            override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
                if (released) {
                    // unregisterApp() is asynchronous: the proxy may only be closed
                    // once the stack confirms the app is gone.
                    if (!registered) closeProxy()
                    return
                }
                _status.update {
                    it.copy(
                        registered = registered,
                        message = appContext.getString(
                            if (registered) R.string.hid_registered else R.string.hid_not_registered,
                        ),
                    )
                }
            }

            override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
                if (released) return
                val name = safeName(device)
                when (state) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        host = device
                        _status.update {
                            it.copy(
                                connectedHost = name,
                                message = appContext.getString(R.string.hid_status_connected, name),
                            )
                        }
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        host = null
                        _status.update {
                            it.copy(
                                connectedHost = null,
                                message = appContext.getString(R.string.hid_status_disconnected),
                            )
                        }
                    }
                }
            }

            override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
                val target = device ?: return
                val reportId = id.toInt()
                val baseSize = when (reportId) {
                    REPORT_ID_KEYBOARD -> 8
                    REPORT_ID_CONSUMER -> 1
                    REPORT_ID_MOUSE -> 4
                    else -> return
                }
                val payload = ByteArray(bufferSize.coerceIn(baseSize, MAX_REPORT_BYTES))
                runCatching { hidDevice?.replyReport(target, type, id, payload) }
            }

            override fun onSetReport(device: BluetoothDevice?, type: Byte, id: Byte, data: ByteArray) {
                val target = device ?: return
                runCatching { hidDevice?.reportError(target, BluetoothHidDevice.ERROR_RSP_SUCCESS) }
            }
        }
    }

    private val serviceListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            val device = proxy as? BluetoothHidDevice ?: return
            if (released) {
                runCatching { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, device) }
                return
            }
            hidDevice = device
            register(device)
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                hidDevice = null
                _status.update { it.copy(registered = false, connectedHost = null) }
            }
        }
    }

    fun start() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            _status.value = HidStatus(
                supported = false,
                message = appContext.getString(R.string.hid_status_unavailable),
            )
            return
        }
        val btAdapter = adapter
        if (btAdapter == null) {
            _status.value = HidStatus(
                supported = false,
                message = appContext.getString(R.string.hid_status_unavailable),
            )
            return
        }
        if (!btAdapter.isEnabled) {
            _status.update { it.copy(message = appContext.getString(R.string.hid_status_bt_disabled)) }
            return
        }
        if (hidDevice != null) {
            _status.update { it.copy(message = appContext.getString(R.string.hid_registering)) }
            register(hidDevice!!)
            return
        }
        try {
            btAdapter.getProfileProxy(appContext, serviceListener, BluetoothProfile.HID_DEVICE)
        } catch (e: SecurityException) {
            _status.update { it.copy(message = appContext.getString(R.string.hid_status_permission)) }
        } catch (e: Exception) {
            Log.w(TAG, "HID profile proxy failed", e)
            _status.update { it.copy(message = appContext.getString(R.string.hid_status_unavailable)) }
        }
    }

    private fun register(device: BluetoothHidDevice) {
        try {
            val sdp = BluetoothHidDeviceAppSdpSettings(
                "DolphyX Keyboard",
                "DolphyX HID remote",
                "aegisSoft",
                // Report-protocol only. Advertising COMBO makes boot hosts read the
                // report ID as the modifier byte and type garbage.
                BluetoothHidDevice.SUBCLASS1_NONE,
                COMBO_REPORT_DESCRIPTOR,
            )
            val queued = device.registerApp(
                sdp,
                null,
                null,
                ContextCompat.getMainExecutor(appContext),
                callback,
            )
            _status.update {
                it.copy(
                    message = appContext.getString(
                        if (queued) R.string.hid_registering else R.string.hid_status_register_rejected,
                    ),
                )
            }
        } catch (e: SecurityException) {
            _status.update { it.copy(message = appContext.getString(R.string.hid_status_permission)) }
        } catch (e: Exception) {
            Log.w(TAG, "HID registerApp failed", e)
            _status.update { it.copy(message = appContext.getString(R.string.hid_status_unavailable)) }
        }
    }

    fun connectTo(device: BluetoothDevice): Boolean {
        val target = device
        if (!_status.value.registered) {
            _status.update { it.copy(message = appContext.getString(R.string.hid_register_first)) }
            return false
        }
        return try {
            hidDevice?.connect(target) == true
        } catch (e: SecurityException) {
            _status.update { it.copy(message = appContext.getString(R.string.hid_status_permission)) }
            false
        } catch (e: Exception) {
            _status.update { it.copy(message = appContext.getString(R.string.hid_status_connect_failed)) }
            false
        }
    }

    fun disconnect() {
        try {
            host?.let { hidDevice?.disconnect(it) }
        } catch (e: Exception) {
            Log.w(TAG, "HID disconnect failed", e)
        }
        host = null
        _status.update { it.copy(connectedHost = null) }
    }

    suspend fun sendText(text: String): Result<Int> = withContext(Dispatchers.Default) {
        val target = host ?: return@withContext Result.failure(IllegalStateException("no HID host"))
        val device = hidDevice ?: return@withContext Result.failure(IllegalStateException("HID profile not ready"))
        var sent = 0
        for (char in text) {
            val mapped = HidKeyMapper.map(char)
            if (mapped != null) {
                val down = byteArrayOf(mapped.modifier, 0, mapped.keycode, 0, 0, 0, 0, 0)
                val up = ByteArray(8)
                val okDown = runCatching { device.sendReport(target, REPORT_ID_KEYBOARD, down) }.getOrDefault(false)
                delay(KEY_REPORT_DELAY_MS)
                val okUp = runCatching { device.sendReport(target, REPORT_ID_KEYBOARD, up) }.getOrDefault(false)
                if (okDown && okUp) sent++
            }
            delay(KEY_REPORT_DELAY_MS)
        }
        if (sent == 0) {
            Result.failure(IllegalStateException(appContext.getString(R.string.hid_status_no_mapped)))
        } else {
            Result.success(sent)
        }
    }

    fun sendConsumer(volumeUp: Boolean): Boolean {
        val target = host ?: return false
        val device = hidDevice ?: return false
        return runCatching {
            val payload = byteArrayOf(if (volumeUp) 0x01 else 0x02)
            device.sendReport(target, REPORT_ID_CONSUMER, payload)
            device.sendReport(target, REPORT_ID_CONSUMER, ByteArray(1))
        }.isSuccess
    }

    fun sendMouse(buttons: Int, dx: Int, dy: Int, wheel: Int): Boolean {
        val target = host ?: return false
        val device = hidDevice ?: return false
        val payload = byteArrayOf(
            buttons.toByte(),
            dx.coerceIn(-127, 127).toByte(),
            dy.coerceIn(-127, 127).toByte(),
            wheel.coerceIn(-127, 127).toByte(),
        )
        return runCatching { device.sendReport(target, REPORT_ID_MOUSE, payload) }.getOrDefault(false)
    }

    fun bondedDevices(): List<BluetoothDevice> {
        return try {
            adapter?.bondedDevices?.toList().orEmpty()
        } catch (e: SecurityException) {
            emptyList()
        }
    }

    private fun safeName(device: BluetoothDevice?): String {
        if (device == null) return appContext.getString(R.string.hid_no_host)
        return try {
            device.name ?: device.address
        } catch (e: SecurityException) {
            device.address
        }
    }

    fun release() {
        released = true
        disconnect()
        val device = hidDevice
        if (device == null) return
        val queued = runCatching { device.unregisterApp() }.getOrDefault(false)
        if (!queued) {
            // No callback will arrive, so the proxy has to be closed here.
            closeProxy()
        }
    }

    private fun closeProxy() {
        val device = hidDevice ?: return
        hidDevice = null
        runCatching { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, device) }
    }

    companion object {
        private const val TAG = "DolphyXHid"
        private const val REPORT_ID_KEYBOARD = 1
        private const val REPORT_ID_CONSUMER = 2
        private const val REPORT_ID_MOUSE = 3
        private const val MAX_REPORT_BYTES = 64
        private const val KEY_REPORT_DELAY_MS = 12L

        private val COMBO_REPORT_DESCRIPTOR: ByteArray = byteArrayOf(
            0x05, 0x01, 0x09, 0x06, 0xA1.toByte(), 0x01, 0x85.toByte(), 0x01,
            0x05, 0x07, 0x19, 0xE0.toByte(), 0x29, 0xE7.toByte(), 0x15, 0x00,
            0x25, 0x01, 0x75, 0x01, 0x95.toByte(), 0x08, 0x81.toByte(), 0x02,
            0x95.toByte(), 0x01, 0x75, 0x08, 0x81.toByte(), 0x01, 0x95.toByte(),
            0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65, 0x05, 0x07, 0x19,
            0x00, 0x29, 0x65, 0x81.toByte(), 0x00, 0xC0.toByte(),
            0x05, 0x0C, 0x09, 0x01, 0xA1.toByte(), 0x01, 0x85.toByte(), 0x02,
            0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95.toByte(), 0x02, 0x09,
            0xE9.toByte(), 0x09, 0xEA.toByte(), 0x81.toByte(), 0x02, 0x95.toByte(),
            0x06, 0x81.toByte(), 0x01, 0xC0.toByte(),
            0x05, 0x01, 0x09, 0x02, 0xA1.toByte(), 0x01, 0x85.toByte(), 0x03,
            0x09, 0x01, 0xA1.toByte(), 0x00, 0x05, 0x09, 0x19, 0x01,
            0x29, 0x03, 0x15, 0x00, 0x25, 0x01, 0x95.toByte(), 0x03, 0x75,
            0x01, 0x81.toByte(), 0x02, 0x95.toByte(), 0x01, 0x75, 0x05, 0x81.toByte(),
            0x01, 0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15,
            0x81.toByte(), 0x25, 0x7F, 0x75, 0x08, 0x95.toByte(), 0x03,
            0x81.toByte(), 0x06, 0xC0.toByte(), 0xC0.toByte(),
        )
    }
}

/** ASCII to HID usage/keycode, with shift when needed. */
object HidKeyMapper {

    data class KeyStroke(val modifier: Byte, val keycode: Byte)

    fun map(char: Char): KeyStroke? {
        val lower = char.lowercaseChar()
        val shift = char.isUpperCase()
        val shifted = if (shift) 0x02 else 0x00
        return when (lower) {
            in 'a'..'z' -> KeyStroke(shifted.toByte(), (0x04 + (lower - 'a')).toByte())
            in '1'..'9' -> KeyStroke(shifted.toByte(), (0x1E + (lower - '1')).toByte())
            '0' -> KeyStroke(shifted.toByte(), 0x27)
            ' ' -> KeyStroke(0, 0x2C)
            '\n' -> KeyStroke(0, 0x28)
            '\t' -> KeyStroke(0, 0x2B)
            '\b' -> KeyStroke(0, 0x2A)
            '-' -> KeyStroke(shifted.toByte(), 0x2D)
            '_' -> KeyStroke(0x02, 0x2D)
            '=' -> KeyStroke(shifted.toByte(), 0x2E)
            '+' -> KeyStroke(0x02, 0x2E)
            '[' -> KeyStroke(shifted.toByte(), 0x2F)
            '{' -> KeyStroke(0x02, 0x2F)
            ']' -> KeyStroke(shifted.toByte(), 0x30)
            '}' -> KeyStroke(0x02, 0x30)
            '\\' -> KeyStroke(shifted.toByte(), 0x31)
            '|' -> KeyStroke(0x02, 0x31)
            ';' -> KeyStroke(shifted.toByte(), 0x33)
            ':' -> KeyStroke(0x02, 0x33)
            '\'' -> KeyStroke(shifted.toByte(), 0x34)
            '"' -> KeyStroke(0x02, 0x34)
            '`' -> KeyStroke(shifted.toByte(), 0x35)
            '~' -> KeyStroke(0x02, 0x35)
            ',' -> KeyStroke(shifted.toByte(), 0x36)
            '<' -> KeyStroke(0x02, 0x36)
            '.' -> KeyStroke(shifted.toByte(), 0x37)
            '>' -> KeyStroke(0x02, 0x37)
            '/' -> KeyStroke(shifted.toByte(), 0x38)
            '?' -> KeyStroke(0x02, 0x38)
            '!' -> KeyStroke(0x02, 0x1E)
            '@' -> KeyStroke(0x02, 0x1F)
            '#' -> KeyStroke(0x02, 0x20)
            '$' -> KeyStroke(0x02, 0x21)
            '%' -> KeyStroke(0x02, 0x22)
            '^' -> KeyStroke(0x02, 0x23)
            '&' -> KeyStroke(0x02, 0x24)
            '*' -> KeyStroke(0x02, 0x25)
            '(' -> KeyStroke(0x02, 0x26)
            ')' -> KeyStroke(0x02, 0x27)
            else -> null
        }
    }
}
