package com.aegissoft.dolphyx.engine.led

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.util.Log
import com.aegissoft.dolphyx.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

data class LedDevice(
    val name: String,
    val address: String,
    val rssi: Int,
)

data class LedState(
    val supported: Boolean = true,
    val scanning: Boolean = false,
    val devices: List<LedDevice> = emptyList(),
    val connectedAddress: String? = null,
    val connectedName: String? = null,
    val ready: Boolean = false,
    val lastNotification: String? = null,
    val message: String? = null,
)

/**
 * ELK-BLEDOM family BLE strips: scans for likely controllers, connects, discovers
 * the vendor service (fff0) and writes 9-byte frames to fff3 while logging
 * notifications from fff4.
 *
 * Experimental: packet presets come from a community model table and are not
 * validated against physical hardware in this repository.
 */
@SuppressLint("MissingPermission")
class LedStripEngine(private val context: Context) {

    private val appContext = context.applicationContext
    private val adapter: BluetoothAdapter? =
        (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private val _state = MutableStateFlow(LedState())
    val state: StateFlow<LedState> = _state.asStateFlow()

    private var scannerCallback: ScanCallback? = null
    private var gatt: BluetoothGatt? = null
    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    private var notificationCharacteristic: BluetoothGattCharacteristic? = null
    private val seen = LinkedHashMap<String, LedDevice>()

    val presets: List<LedModel> by lazy {
        val raw = runCatching {
            appContext.assets.open(PRESETS_ASSET).bufferedReader().use { it.readText() }
        }.getOrDefault("")
        LedCommandBuilder.parsePresets(raw)
    }

    fun startScan() {
        if (_state.value.scanning) return
        val bt = adapter
        if (bt == null || !bt.isEnabled) {
            _state.update {
                it.copy(supported = false, message = appContext.getString(R.string.led_bt_unavailable))
            }
            return
        }
        val scanner = runCatching { bt.bluetoothLeScanner }.getOrNull()
        if (scanner == null) {
            _state.update { it.copy(message = appContext.getString(R.string.led_bt_unavailable)) }
            return
        }
        seen.clear()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val name = runCatching { device.name }.getOrNull().orEmpty()
                val advertisedService = result.scanRecord?.serviceUuids?.any {
                    it.uuid.toString().equals(LED_SERVICE_UUID, ignoreCase = true)
                } ?: false
                if (!advertisedService && !looksLikeStrip(name)) return
                val cleanName = name.ifBlank { appContext.getString(R.string.led_unknown_device) }
                val entry = LedDevice(cleanName, device.address, result.rssi)
                seen[device.address] = entry
                val sorted = seen.values.sortedByDescending { it.rssi }
                _state.update { it.copy(devices = sorted) }
            }

            override fun onScanFailed(errorCode: Int) {
                _state.update {
                    it.copy(
                        scanning = false,
                        message = appContext.getString(R.string.led_scan_failed, errorCode),
                    )
                }
                scannerCallback = null
            }
        }
        scannerCallback = callback
        val started = runCatching {
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            scanner.startScan(null, settings, callback)
        }.isSuccess
        if (!started) {
            scannerCallback = null
            _state.update { it.copy(message = appContext.getString(R.string.led_permission_required)) }
            return
        }
        _state.update { it.copy(scanning = true, devices = emptyList(), message = null) }
    }

    fun stopScan() {
        if (!_state.value.scanning) return
        val callback = scannerCallback
        scannerCallback = null
        if (callback != null) {
            runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
        }
        _state.update { it.copy(scanning = false) }
    }

    fun connect(address: String, displayName: String) {
        val bt = adapter ?: return
        if (!bt.isEnabled) return
        stopScan()
        disconnect()
        val device = runCatching { bt.getRemoteDevice(address) }.getOrNull() ?: return
        writeCharacteristic = null
        notificationCharacteristic = null
        _state.update {
            it.copy(
                connectedAddress = address,
                connectedName = displayName,
                ready = false,
                lastNotification = null,
                message = appContext.getString(R.string.led_connecting, displayName),
            )
        }
        gatt = runCatching { device.connectGatt(appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE) }
            .getOrNull()
        if (gatt == null) {
            _state.update { it.copy(message = appContext.getString(R.string.led_connect_failed)) }
        }
    }

    /** Writes a frame to the write characteristic. Returns false when not connected. */
    fun send(bytes: ByteArray): Boolean {
        val g = gatt ?: return false
        val c = writeCharacteristic ?: return false
        if (!_state.value.ready) return false
        val type = if ((c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(c, bytes, type) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                c.writeType = type
                @Suppress("DEPRECATION")
                c.value = bytes
                @Suppress("DEPRECATION")
                g.writeCharacteristic(c)
            }
        }.getOrDefault(false).also { ok ->
            if (!ok) _state.update { it.copy(message = appContext.getString(R.string.led_send_failed)) }
        }
    }

    fun disconnect() {
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
        writeCharacteristic = null
        notificationCharacteristic = null
        _state.update {
            it.copy(connectedAddress = null, connectedName = null, ready = false)
        }
    }

    fun release() {
        stopScan()
        disconnect()
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (gatt !== this@LedStripEngine.gatt) return
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    runCatching { gatt.discoverServices() }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    this@LedStripEngine.gatt = null
                    writeCharacteristic = null
                    notificationCharacteristic = null
                    _state.update {
                        it.copy(
                            connectedAddress = null,
                            connectedName = null,
                            ready = false,
                            message = appContext.getString(R.string.led_disconnected),
                        )
                    }
                    runCatching { gatt.close() }
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (gatt !== this@LedStripEngine.gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _state.update { it.copy(message = appContext.getString(R.string.led_service_failed)) }
                return
            }
            val services = gatt.services.orEmpty()
            val vendor = services.firstOrNull {
                it.uuid.toString().equals(LED_SERVICE_UUID, ignoreCase = true)
            } ?: services.firstOrNull { svc ->
                svc.characteristics.any { c -> c.uuid.toString().equals(LED_WRITE_UUID, ignoreCase = true) }
            }
            val write = vendor?.characteristics?.firstOrNull {
                it.uuid.toString().equals(LED_WRITE_UUID, ignoreCase = true)
            } ?: vendor?.characteristics?.firstOrNull {
                (it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or
                    BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0
            }
            val notify = vendor?.characteristics?.firstOrNull {
                it.uuid.toString().equals(LED_NOTIFY_UUID, ignoreCase = true)
            }
            if (write == null) {
                _state.update { it.copy(message = appContext.getString(R.string.led_no_write_char)) }
                return
            }
            writeCharacteristic = write
            if (notify != null) {
                notificationCharacteristic = notify
                runCatching { gatt.setCharacteristicNotification(notify, true) }
                val cccd = notify.getDescriptor(CCCD_UUID)
                if (cccd != null) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        runCatching {
                            gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                        }
                    } else {
                        @Suppress("DEPRECATION")
                        runCatching {
                            cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                            gatt.writeDescriptor(cccd)
                        }
                    }
                } else {
                    markReady()
                }
            } else {
                markReady()
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (gatt !== this@LedStripEngine.gatt) return
            if (descriptor.uuid == CCCD_UUID) markReady()
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (gatt !== this@LedStripEngine.gatt) return
            publishNotification(value)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (gatt !== this@LedStripEngine.gatt) return
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: return
            publishNotification(value)
        }
    }

    private fun markReady() {
        _state.update {
            it.copy(ready = true, message = appContext.getString(R.string.led_ready))
        }
    }

    private fun publishNotification(value: ByteArray) {
        val hex = LedCommandBuilder.hex(value)
        _state.update { it.copy(lastNotification = hex) }
    }

    private fun looksLikeStrip(name: String): Boolean {
        val upper = name.uppercase()
        return KEYWORDS.any { upper.contains(it) }
    }

    companion object {
        private const val TAG = "DolphyXLed"
        private const val PRESETS_ASSET = "led_presets.json"
        private const val LED_SERVICE_UUID = "0000fff0-0000-1000-8000-00805f9b34fb"
        private const val LED_WRITE_UUID = "0000fff3-0000-1000-8000-00805f9b34fb"
        private const val LED_NOTIFY_UUID = "0000fff4-0000-1000-8000-00805f9b34fb"
        private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private val KEYWORDS = listOf("ELK", "BLEDOM", "LEDBLE", "BTC", "LED")
    }
}
