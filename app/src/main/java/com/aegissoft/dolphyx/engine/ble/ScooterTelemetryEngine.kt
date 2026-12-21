package com.aegissoft.dolphyx.engine.ble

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
import com.aegissoft.dolphyx.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

data class ScooterDevice(
    val name: String,
    val address: String,
    val rssi: Int,
)

data class ScooterReading(
    val batteryPercent: Int? = null,
    val manufacturer: String? = null,
    val model: String? = null,
    val serial: String? = null,
    val firmware: String? = null,
)

data class ScooterState(
    val scanning: Boolean = false,
    val supported: Boolean = true,
    val devices: List<ScooterDevice> = emptyList(),
    val connectedAddress: String? = null,
    val connectedName: String? = null,
    val reading: ScooterReading = ScooterReading(),
    val frames: List<String> = emptyList(),
    val message: String? = null,
)

/**
 * Read-only scooter telemetry over standard GATT. It never writes a
 * characteristic and never sends a vendor command; anything beyond the standard
 * Battery/Device Information characteristics is shown as raw notification hex.
 */
@SuppressLint("MissingPermission")
class ScooterTelemetryEngine(private val context: Context) {

    private val appContext = context.applicationContext
    private val adapter: BluetoothAdapter? =
        (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private val _state = MutableStateFlow(ScooterState())
    val state: StateFlow<ScooterState> = _state.asStateFlow()

    private var scannerCallback: ScanCallback? = null
    private var gatt: BluetoothGatt? = null
    private val seen = LinkedHashMap<String, ScooterDevice>()
    private val readQueue = ArrayDeque<BluetoothGattCharacteristic>()

    fun startScan() {
        if (_state.value.scanning) return
        val bt = adapter
        if (bt == null || !bt.isEnabled) {
            _state.update {
                it.copy(supported = false, message = appContext.getString(R.string.scooter_bt_unavailable))
            }
            return
        }
        val scanner = runCatching { bt.bluetoothLeScanner }.getOrNull() ?: run {
            _state.update { it.copy(message = appContext.getString(R.string.scooter_bt_unavailable)) }
            return
        }
        seen.clear()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val name = runCatching { device.name }.getOrNull().orEmpty()
                val uart = result.scanRecord?.serviceUuids?.any {
                    it.uuid.toString().equals(ScooterTelemetry.UART_SERVICE_UUID, ignoreCase = true)
                } ?: false
                if (!uart && !ScooterTelemetry.looksLikeScooter(name)) return
                val clean = name.ifBlank { appContext.getString(R.string.scooter_unknown_device) }
                seen[device.address] = ScooterDevice(clean, device.address, result.rssi)
                val sorted = seen.values.sortedByDescending { it.rssi }
                _state.update { it.copy(devices = sorted) }
            }

            override fun onScanFailed(errorCode: Int) {
                scannerCallback = null
                _state.update {
                    it.copy(
                        scanning = false,
                        message = appContext.getString(R.string.scooter_scan_failed, errorCode),
                    )
                }
            }
        }
        scannerCallback = callback
        val started = runCatching {
            scanner.startScan(
                null,
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                callback,
            )
        }.isSuccess
        if (!started) {
            scannerCallback = null
            _state.update { it.copy(message = appContext.getString(R.string.scooter_permission_required)) }
            return
        }
        _state.update { it.copy(scanning = true, devices = emptyList(), message = null) }
    }

    fun stopScan() {
        if (!_state.value.scanning) return
        val callback = scannerCallback
        scannerCallback = null
        if (callback != null) runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
        _state.update { it.copy(scanning = false) }
    }

    fun connect(address: String, displayName: String) {
        val bt = adapter ?: return
        if (!bt.isEnabled) return
        stopScan()
        disconnect()
        val device = runCatching { bt.getRemoteDevice(address) }.getOrNull() ?: return
        readQueue.clear()
        _state.update {
            it.copy(
                connectedAddress = address,
                connectedName = displayName,
                reading = ScooterReading(),
                frames = emptyList(),
                message = appContext.getString(R.string.scooter_connecting, displayName),
            )
        }
        gatt = runCatching { device.connectGatt(appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE) }
            .getOrNull()
        if (gatt == null) {
            _state.update { it.copy(message = appContext.getString(R.string.scooter_connect_failed)) }
        }
    }

    fun disconnect() {
        readQueue.clear()
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
        _state.update { it.copy(connectedAddress = null, connectedName = null) }
    }

    fun release() {
        stopScan()
        disconnect()
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (gatt !== this@ScooterTelemetryEngine.gatt) return
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> runCatching { gatt.discoverServices() }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    this@ScooterTelemetryEngine.gatt = null
                    readQueue.clear()
                    _state.update {
                        it.copy(
                            connectedAddress = null,
                            connectedName = null,
                            message = appContext.getString(R.string.scooter_disconnected),
                        )
                    }
                    runCatching { gatt.close() }
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (gatt !== this@ScooterTelemetryEngine.gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _state.update { it.copy(message = appContext.getString(R.string.scooter_discovery_failed)) }
                return
            }
            val services = gatt.services.orEmpty()
            val characteristics = services.flatMap { it.characteristics }

            val readable = listOf(
                ScooterTelemetry.BATTERY_UUID,
                ScooterTelemetry.MANUFACTURER_UUID,
                ScooterTelemetry.MODEL_UUID,
                ScooterTelemetry.SERIAL_UUID,
                ScooterTelemetry.FIRMWARE_UUID,
            ).mapNotNull { uuid ->
                characteristics.firstOrNull {
                    it.uuid.toString().equals(uuid, ignoreCase = true) &&
                        (it.properties and BluetoothGattCharacteristic.PROPERTY_READ) != 0
                }
            }
            readQueue.addAll(readable)

            val notify = characteristics.filter {
                (it.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 &&
                    (it.uuid.toString().equals(ScooterTelemetry.UART_NOTIFY_UUID, ignoreCase = true) ||
                        services.any { svc ->
                            svc.uuid.toString().equals(ScooterTelemetry.UART_SERVICE_UUID, ignoreCase = true) &&
                                svc.characteristics.any { c -> c === it }
                        })
            }
            notify.forEach { characteristic ->
                runCatching { gatt.setCharacteristicNotification(characteristic, true) }
                val cccd = characteristic.getDescriptor(CCCD_UUID)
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
                }
            }

            _state.update { it.copy(message = appContext.getString(R.string.scooter_read_only)) }
            readNext(gatt)
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            if (gatt !== this@ScooterTelemetryEngine.gatt) return
            if (status == BluetoothGatt.GATT_SUCCESS) publish(characteristic.uuid, value)
            readNext(gatt)
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (gatt !== this@ScooterTelemetryEngine.gatt) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                @Suppress("DEPRECATION")
                characteristic.value?.let { publish(characteristic.uuid, it) }
            }
            readNext(gatt)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (gatt !== this@ScooterTelemetryEngine.gatt) return
            appendFrame(value)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (gatt !== this@ScooterTelemetryEngine.gatt) return
            @Suppress("DEPRECATION")
            characteristic.value?.let { appendFrame(it) }
        }
    }

    private fun readNext(gatt: BluetoothGatt) {
        val next = readQueue.removeFirstOrNull()
        if (next == null) {
            _state.update { current ->
                current.copy(
                    message = appContext.getString(R.string.scooter_read_complete),
                )
            }
            return
        }
        val requested = runCatching { gatt.readCharacteristic(next) }.getOrDefault(false)
        if (!requested) readNext(gatt)
    }

    private fun publish(uuid: UUID, value: ByteArray) {
        val id = uuid.toString().lowercase()
        _state.update { current ->
            val reading = when (id) {
                ScooterTelemetry.BATTERY_UUID -> current.reading.copy(
                    batteryPercent = ScooterTelemetry.decodeBattery(value),
                )
                ScooterTelemetry.MANUFACTURER_UUID -> current.reading.copy(
                    manufacturer = ScooterTelemetry.decodeText(value),
                )
                ScooterTelemetry.MODEL_UUID -> current.reading.copy(
                    model = ScooterTelemetry.decodeText(value),
                )
                ScooterTelemetry.SERIAL_UUID -> current.reading.copy(
                    serial = ScooterTelemetry.decodeText(value),
                )
                ScooterTelemetry.FIRMWARE_UUID -> current.reading.copy(
                    firmware = ScooterTelemetry.decodeText(value),
                )
                else -> current.reading
            }
            current.copy(reading = reading)
        }
    }

    private fun appendFrame(value: ByteArray) {
        if (value.isEmpty()) return
        val hex = ScooterTelemetry.hex(value)
        _state.update { it.copy(frames = ScooterTelemetry.appendFrame(it.frames, hex)) }
    }

    companion object {
        private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
