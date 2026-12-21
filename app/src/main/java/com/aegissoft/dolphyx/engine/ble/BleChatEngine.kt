package com.aegissoft.dolphyx.engine.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import com.aegissoft.dolphyx.R
import com.aegissoft.dolphyx.core.security.SecurePreferences
import java.io.ByteArrayOutputStream
import java.security.KeyPair
import java.security.interfaces.ECPublicKey
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class ChatPeer(val name: String, val address: String)

data class ChatMessage(
    val id: Long,
    val from: String,
    val text: String,
    val outgoing: Boolean,
    val timeMillis: Long,
)

/**
 * Newline framing for BLE writes: chunks are reassembled until a '\n' separator.
 * A peer that never sends a separator is capped at [MAX_LINE_BYTES] so it cannot
 * grow the buffer until the process is killed.
 */
object ChatFraming {

    const val MAX_LINE_BYTES = 4096

    fun chunk(text: String, maxBytes: Int): List<ByteArray> {
        val limit = maxBytes.coerceAtLeast(1)
        val bytes = (text.replace('\n', ' ') + "\n").toByteArray(Charsets.UTF_8)
        val chunks = mutableListOf<ByteArray>()
        var offset = 0
        while (offset < bytes.size) {
            val end = minOf(offset + limit, bytes.size)
            chunks += bytes.copyOfRange(offset, end)
            offset = end
        }
        return chunks
    }

    fun append(
        accumulator: ByteArrayOutputStream,
        data: ByteArray,
        limit: Int = MAX_LINE_BYTES,
    ): List<String> {
        val messages = mutableListOf<String>()
        for (byte in data) {
            if (byte == '\n'.code.toByte()) {
                val line = accumulator.toString(Charsets.UTF_8.name()).trim()
                accumulator.reset()
                if (line.isNotEmpty()) messages += line
            } else {
                if (accumulator.size() >= limit) accumulator.reset()
                accumulator.write(byte.toInt())
            }
        }
        return messages
    }
}

/**
 * Nearby chat over BLE: one custom service, a write characteristic (peer -> us)
 * and a notify characteristic (us -> peer). Messages are UTF-8, newline framed.
 * When both peers run this build the link upgrades to ECDH + AES-GCM; older
 * peers stay on plaintext and the UI says so.
 *
 * Writes are serialised through one queue and every chunk waits for its
 * `onNotificationSent` / `onCharacteristicWrite` callback before the next one is
 * handed to the stack. The previous code pushed every chunk of a frame at once and
 * silently truncated frames when the stack said "busy".
 */
@SuppressLint("MissingPermission")
class BleChatEngine(context: Context) {

    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter get() = manager?.adapter
    private val localName = appContext.getString(R.string.app_name)
    private val prefs by lazy { runCatching { SecurePreferences(appContext) }.getOrNull() }

    private val _peers = MutableStateFlow<List<ChatPeer>>(emptyList())
    val peers: StateFlow<List<ChatPeer>> = _peers.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status.asStateFlow()

    private val _hosting = MutableStateFlow(false)
    val hosting: StateFlow<Boolean> = _hosting.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _connectedName = MutableStateFlow<String?>(null)
    val connectedName: StateFlow<String?> = _connectedName.asStateFlow()

    private val _secure = MutableStateFlow(false)
    val secure: StateFlow<Boolean> = _secure.asStateFlow()

    private val _fingerprint = MutableStateFlow<String?>(null)
    val fingerprint: StateFlow<String?> = _fingerprint.asStateFlow()

    private var server: BluetoothGattServer? = null

    @Volatile
    private var serverDevice: BluetoothDevice? = null

    @Volatile
    private var serverRx: BluetoothGattCharacteristic? = null
    private var advertiseCallback: AdvertiseCallback? = null

    @Volatile
    private var gatt: BluetoothGatt? = null

    @Volatile
    private var clientRx: BluetoothGattCharacteristic? = null

    @Volatile
    private var clientTx: BluetoothGattCharacteristic? = null
    private val clientAccumulator = ByteArrayOutputStream()
    private val serverAccumulator = ByteArrayOutputStream()
    private val nextId = AtomicLong(1)

    private val sessionLock = Any()
    private var localKeyPair: KeyPair? = null
    private var peerPublicKey: ECPublicKey? = null
    private var sessionKey: SecretKeySpec? = null

    /** 1 = original framing, 2 = counter + AAD framing announced by the peer. */
    private var peerVersion = 1
    private var keySent = false
    private var sendCounter = 1L
    private var receiveCounter = 0L

    @Volatile
    private var serverMtu = DEFAULT_MTU

    @Volatile
    private var clientMtu = DEFAULT_MTU

    private val senderScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val outbound = Channel<PendingFrame>(Channel.UNLIMITED)
    private val writeAcks = Channel<Boolean>(Channel.UNLIMITED)

    private data class PendingFrame(val chunks: List<ByteArray>, val onResult: (Boolean) -> Unit)

    private sealed class Transport {
        data class Notify(
            val device: BluetoothDevice,
            val characteristic: BluetoothGattCharacteristic,
            val server: BluetoothGattServer,
        ) : Transport()

        data class Write(
            val gatt: BluetoothGatt,
            val characteristic: BluetoothGattCharacteristic,
        ) : Transport()
    }

    init {
        senderScope.launch {
            for (frame in outbound) {
                var delivered = true
                for (chunk in frame.chunks) {
                    if (!sendChunk(chunk)) {
                        delivered = false
                        break
                    }
                }
                frame.onResult(delivered)
            }
        }
    }

    val hasPermissions: Boolean
        get() {
            val required = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                listOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                )
            } else {
                listOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            return required.all {
                ContextCompat.checkSelfPermission(appContext, it) == PackageManager.PERMISSION_GRANTED
            }
        }

    /** User setting: refuse to send anything the peer cannot decrypt. */
    fun requireSecureSession(): Boolean =
        runCatching { prefs?.isChatRequireSecure() ?: true }.getOrDefault(true)

    fun startHosting() {
        val bluetoothAdapter = adapter
        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled) {
            _status.value = appContext.getString(R.string.chat_status_bt_off)
            return
        }
        if (!hasPermissions) {
            _status.value = appContext.getString(R.string.chat_status_permission)
            return
        }
        if (_hosting.value) return

        val rx = BluetoothGattCharacteristic(
            RX_CHARACTERISTIC,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ,
        )
        rx.addDescriptor(
            BluetoothGattDescriptor(
                CCCD,
                BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE,
            ),
        )
        val tx = BluetoothGattCharacteristic(
            TX_CHARACTERISTIC,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE,
        )
        val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
            addCharacteristic(rx)
            addCharacteristic(tx)
        }

        server = manager?.openGattServer(appContext, object : BluetoothGattServerCallback() {
            override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    serverDevice = device
                    _connectedName.value = safeName(device)
                    _status.value = appContext.getString(R.string.chat_status_peer_connected)
                    startSession()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    if (serverDevice?.address == device.address) {
                        serverDevice = null
                        _connectedName.value = null
                        serverAccumulator.reset()
                        resetSession()
                        clearOutbound()
                    }
                }
            }

            override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
                serverMtu = mtu.coerceAtLeast(DEFAULT_MTU)
            }

            override fun onNotificationSent(device: BluetoothDevice, status: Int) {
                writeAcks.trySend(status == BluetoothGatt.GATT_SUCCESS)
            }

            // API 26-32 call this overload; the SDK 33+ stubs dropped it, so it
            // cannot carry @Override when compiling against SDK 36.
            @Suppress("unused", "DEPRECATION")
            fun onCharacteristicWriteRequest(
                device: BluetoothDevice,
                requestId: Int,
                characteristic: BluetoothGattCharacteristic,
                preparedWrite: Boolean,
                responseNeeded: Boolean,
                offset: Int,
            ) {
                handleWriteRequest(
                    device,
                    requestId,
                    characteristic,
                    responseNeeded,
                    characteristic.value ?: ByteArray(0),
                )
            }

            override fun onCharacteristicWriteRequest(
                device: BluetoothDevice,
                requestId: Int,
                characteristic: BluetoothGattCharacteristic,
                preparedWrite: Boolean,
                responseNeeded: Boolean,
                offset: Int,
                value: ByteArray,
            ) {
                handleWriteRequest(device, requestId, characteristic, responseNeeded, value)
            }
            override fun onDescriptorWriteRequest(
                device: BluetoothDevice,
                requestId: Int,
                descriptor: BluetoothGattDescriptor,
                preparedWrite: Boolean,
                responseNeeded: Boolean,
                offset: Int,
                value: ByteArray,
            ) {
                if (responseNeeded) {
                    runCatching { server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null) }
                }
                // The client just subscribed to notifications: now a key notify can
                // actually be delivered, so (re)send it.
                if (descriptor.uuid == CCCD &&
                    value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                ) {
                    startSession()
                }
            }
        })?.apply {
            runCatching { addService(service) }
                .onFailure { _status.value = it.message }
        }
        serverRx = rx

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(SERVICE_UUID))
            .build()
        val scanResponse = AdvertiseData.Builder().setIncludeDeviceName(true).build()
        advertiseCallback = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
                _hosting.value = true
                _status.value = appContext.getString(R.string.chat_status_hosting, localName)
            }

            override fun onStartFailure(errorCode: Int) {
                _hosting.value = false
                _status.value = appContext.getString(R.string.chat_status_advertise_failed, errorCode)
            }
        }
        runCatching {
            bluetoothAdapter.bluetoothLeAdvertiser?.startAdvertising(settings, data, scanResponse, advertiseCallback)
        }.onFailure { _status.value = it.message }
    }

    fun stopHosting() {
        runCatching { advertiseCallback?.let { adapter?.bluetoothLeAdvertiser?.stopAdvertising(it) } }
        advertiseCallback = null
        runCatching { server?.close() }
        server = null
        serverDevice = null
        serverRx = null
        serverAccumulator.reset()
        resetSession()
        clearOutbound()
        _hosting.value = false
    }

    fun startScan() {
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null || !hasPermissions) {
            _status.value = appContext.getString(R.string.chat_status_scan_unavailable)
            return
        }
        if (_scanning.value) return
        _peers.value = emptyList()
        _scanning.value = true
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE_UUID)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        runCatching { scanner.startScan(listOf(filter), settings, scanCallback) }
            .onFailure {
                _scanning.value = false
                _status.value = it.message
            }
    }

    fun stopScan() {
        runCatching { adapter?.bluetoothLeScanner?.stopScan(scanCallback) }
        _scanning.value = false
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            if (device.address == adapter?.address) return
            val peer = ChatPeer(name = safeName(device), address = device.address)
            _peers.update { current -> (current + peer).distinctBy { it.address } }
        }
    }

    fun connect(address: String) {
        val bluetoothAdapter = adapter ?: return
        if (!hasPermissions) {
            _status.value = appContext.getString(R.string.chat_status_permission)
            return
        }
        val device = runCatching { bluetoothAdapter.getRemoteDevice(address) }.getOrNull() ?: return
        disconnectClient()
        _status.value = appContext.getString(R.string.chat_status_connecting, safeName(device))
        gatt = runCatching {
            device.connectGatt(appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        }.getOrNull()
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (this@BleChatEngine.gatt !== gatt) return
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                _connectedName.value = safeName(gatt.device)
                runCatching { gatt.requestMtu(247) }
                runCatching { gatt.discoverServices() }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                clientRx = null
                clientTx = null
                _connectedName.value = null
                clientAccumulator.reset()
                resetSession()
                clearOutbound()
                runCatching { gatt.close() }
                if (this@BleChatEngine.gatt === gatt) this@BleChatEngine.gatt = null
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (this@BleChatEngine.gatt !== gatt) return
            if (status == BluetoothGatt.GATT_SUCCESS) clientMtu = mtu.coerceAtLeast(DEFAULT_MTU)
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (this@BleChatEngine.gatt !== gatt) return
            val service = gatt.getService(SERVICE_UUID)
            if (status != BluetoothGatt.GATT_SUCCESS || service == null) {
                _status.value = appContext.getString(R.string.chat_status_service_missing)
                return
            }
            val rx = service.getCharacteristic(RX_CHARACTERISTIC)
            val tx = service.getCharacteristic(TX_CHARACTERISTIC)
            if (rx == null || tx == null) {
                _status.value = appContext.getString(R.string.chat_status_chars_missing)
                return
            }
            clientRx = rx
            clientTx = tx
            runCatching { gatt.setCharacteristicNotification(rx, true) }
            val cccd = rx.getDescriptor(CCCD)
            if (cccd != null) {
                val queued = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                            BluetoothStatusCodes.SUCCESS
                    } else {
                        @Suppress("DEPRECATION")
                        run {
                            cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                            gatt.writeDescriptor(cccd)
                        }
                    }
                }.getOrDefault(false)
                if (!queued) startSession()
            } else {
                startSession()
            }
            _status.value = appContext.getString(R.string.chat_status_connected, safeName(gatt.device))
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (this@BleChatEngine.gatt !== gatt) return
            if (descriptor.uuid == CCCD && status == BluetoothGatt.GATT_SUCCESS) {
                // Notifications are confirmed now; the key can finally be delivered.
                startSession()
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (this@BleChatEngine.gatt !== gatt) return
            if (characteristic.uuid == TX_CHARACTERISTIC) {
                writeAcks.trySend(status == BluetoothGatt.GATT_SUCCESS)
            }
        }

        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (this@BleChatEngine.gatt !== gatt) return
            handleNotification(safeName(gatt.device), characteristic, characteristic.value ?: ByteArray(0))
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (this@BleChatEngine.gatt !== gatt) return
            handleNotification(safeName(gatt.device), characteristic, value)
        }
    }

    fun send(text: String) {
        val clean = text.trim().replace('\n', ' ').filterNot { it.isISOControl() }
        if (clean.isEmpty()) return
        val target = _connectedName.value ?: run {
            _status.value = appContext.getString(R.string.chat_status_no_peer)
            return
        }
        val frame = synchronized(sessionLock) {
            val key = sessionKey
            when {
                // No session key yet. Refuse when the user requires encryption;
                // otherwise fall back to the documented plaintext mode.
                key == null && requireSecureSession() -> null
                key == null -> clean
                peerVersion >= ChatCrypto.PROTOCOL_VERSION -> {
                    val counter = sendCounter
                    sendCounter += 1
                    ChatCrypto.encrypt(key, clean, counter)
                }
                else -> ChatCrypto.encryptLegacy(key, clean)
            }
        }
        if (frame == null) {
            _status.value = appContext.getString(R.string.chat_status_secure_required)
            return
        }
        val chunks = ChatFraming.chunk(frame, chunkBytes())
        outbound.trySend(
            PendingFrame(chunks) { delivered ->
                if (delivered) {
                    addMessage(from = localName, text = clean, outgoing = true)
                } else {
                    _status.value = appContext.getString(R.string.chat_status_send_failed, target)
                }
            },
        )
    }

    private fun chunkBytes(): Int {
        val mtu = if (serverDevice != null) serverMtu else clientMtu
        return (mtu - ATT_OVERHEAD).coerceIn(MIN_CHUNK_BYTES, MAX_CHUNK_BYTES)
    }

    private fun currentTransport(): Transport? {
        val device = serverDevice
        val notifyChar = serverRx
        val gattServer = server
        if (device != null && notifyChar != null && gattServer != null) {
            return Transport.Notify(device, notifyChar, gattServer)
        }
        val activeGatt = gatt
        val tx = clientTx
        if (activeGatt != null && tx != null) return Transport.Write(activeGatt, tx)
        return null
    }

    /**
     * Writes one chunk and waits for the stack to confirm it. The transport is
     * resolved per chunk so a mid-frame disconnect fails the frame instead of
     * duplicating its tail on the other transport.
     */
    private suspend fun sendChunk(bytes: ByteArray): Boolean {
        val transport = currentTransport() ?: return false
        drainAcks()
        val queued = runCatching {
            when (transport) {
                is Transport.Notify -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        transport.server.notifyCharacteristicChanged(
                            transport.device,
                            transport.characteristic,
                            false,
                            bytes,
                        ) == BluetoothStatusCodes.SUCCESS
                    } else {
                        @Suppress("DEPRECATION")
                        run {
                            transport.characteristic.value = bytes
                            transport.server.notifyCharacteristicChanged(
                                transport.device,
                                transport.characteristic,
                                false,
                            )
                        }
                    }
                }
                is Transport.Write -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        transport.gatt.writeCharacteristic(
                            transport.characteristic,
                            bytes,
                            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
                        ) == BluetoothStatusCodes.SUCCESS
                    } else {
                        @Suppress("DEPRECATION")
                        run {
                            transport.characteristic.writeType =
                                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                            transport.characteristic.value = bytes
                            transport.gatt.writeCharacteristic(transport.characteristic)
                        }
                    }
                }
            }
        }.getOrDefault(false)
        if (!queued) return false
        return withTimeoutOrNull(ACK_TIMEOUT_MS) { writeAcks.receive() } == true
    }

    private fun drainAcks() {
        while (writeAcks.tryReceive().isSuccess) {
            // Discard results that belong to a previous frame or a dead link.
        }
    }

    private fun clearOutbound() {
        while (true) {
            val pending = outbound.tryReceive().getOrNull() ?: break
            pending.onResult(false)
        }
    }

    /**
     * Idempotent: called from the connection callback, from the CCCD write and
     * from the first inbound key, whichever happens first. A second call must not
     * discard a key that already produced a shared secret.
     */
    private fun startSession() {
        val needsKey = synchronized(sessionLock) {
            if (localKeyPair == null) localKeyPair = ChatCrypto.newKeyPair()
            !keySent
        }
        if (needsKey) sendSessionKey()
    }

    private fun sendSessionKey(force: Boolean = false) {
        val keyPair = synchronized(sessionLock) {
            if (keySent && !force) return
            localKeyPair ?: ChatCrypto.newKeyPair().also { localKeyPair = it }
        }
        val keyFrame = ChatCrypto.KEY_PREFIX + ChatCrypto.encodePublicKey(keyPair)
        outbound.trySend(
            PendingFrame(ChatFraming.chunk(keyFrame, chunkBytes())) { delivered ->
                if (delivered) synchronized(sessionLock) { keySent = true }
            },
        )
        // Announce the counter-based frame so the peer can switch to it. Older
        // builds ignore this line: it carries no key payload, so parsePublicKey
        // rejects it and the handshake stays on v1 framing.
        val capability = ChatCrypto.KEY_PREFIX + ChatCrypto.CAPABILITY_V2
        outbound.trySend(PendingFrame(ChatFraming.chunk(capability, chunkBytes())) { })
    }

    private fun resetSession() {
        synchronized(sessionLock) {
            localKeyPair = null
            peerPublicKey = null
            sessionKey = null
            peerVersion = 1
            keySent = false
            sendCounter = 1
            receiveCounter = 0
        }
        _secure.value = false
        _fingerprint.value = null
    }

    private fun handleWriteRequest(
        device: BluetoothDevice,
        requestId: Int,
        characteristic: BluetoothGattCharacteristic,
        responseNeeded: Boolean,
        value: ByteArray = ByteArray(0),
    ) {
        if (characteristic.uuid == TX_CHARACTERISTIC) {
            ChatFraming.append(serverAccumulator, value).forEach { line ->
                handleIncomingLine(safeName(device), line)
            }
        }
        if (responseNeeded) {
            runCatching { server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null) }
        }
    }

    private fun handleNotification(
        from: String,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
    ) {
        if (characteristic.uuid != RX_CHARACTERISTIC) return
        ChatFraming.append(clientAccumulator, value).forEach { line ->
            handleIncomingLine(from, line)
        }
    }

    private fun handleIncomingLine(from: String, line: String) {
        when {
            line.startsWith(ChatCrypto.KEY_PREFIX) -> receiveKeyOrCapability(line)
            line.startsWith(ChatCrypto.ENC_PREFIX) -> receiveEncrypted(from, line)
            else -> {
                val secured = synchronized(sessionLock) { sessionKey != null }
                if (secured) {
                    // A plaintext line inside an established session is either a
                    // downgrade attempt or a peer that lost its key. Never show it.
                    _status.value = appContext.getString(R.string.chat_status_plaintext_rejected)
                    return
                }
                val text = line.filterNot { it.isISOControl() }
                if (text.isNotEmpty()) addMessage(from = from, text = text, outgoing = false)
            }
        }
    }

    private fun receiveKeyOrCapability(line: String) {
        val payload = line.removePrefix(ChatCrypto.KEY_PREFIX)
        if (ChatCrypto.isCapabilityFrame(payload)) {
            synchronized(sessionLock) {
                peerVersion = maxOf(peerVersion, ChatCrypto.PROTOCOL_VERSION)
            }
            return
        }
        val peer = ChatCrypto.parsePublicKey(payload) ?: return
        val (local, alreadyDone) = synchronized(sessionLock) {
            val already = peerPublicKey != null
            val keyPair = localKeyPair ?: ChatCrypto.newKeyPair().also { localKeyPair = it }
            keyPair to already
        }
        if (alreadyDone) return
        val derived = runCatching { ChatCrypto.sessionKey(local, peer) }.getOrNull()
        if (derived == null) {
            _status.value = appContext.getString(R.string.chat_status_bad_peer_key)
            return
        }
        val accepted = synchronized(sessionLock) {
            if (peerPublicKey != null) {
                false
            } else {
                peerPublicKey = peer
                sessionKey = derived
                sendCounter = 1
                receiveCounter = 0
                keySent = false
                true
            }
        }
        if (!accepted) return
        _fingerprint.value = ChatCrypto.fingerprint(local, peer)
        _secure.value = true
        // The peer may have advertised before we subscribed; always answer once.
        sendSessionKey(force = true)
    }

    private fun receiveEncrypted(from: String, line: String) {
        val snapshot = synchronized(sessionLock) { sessionKey to peerVersion }
        val key = snapshot.first ?: run {
            _status.value = appContext.getString(R.string.chat_status_locked)
            return
        }
        val version = snapshot.second
        var frame = ChatCrypto.decrypt(key, line, expectCounter = version >= ChatCrypto.PROTOCOL_VERSION)
        if (frame == null && version < ChatCrypto.PROTOCOL_VERSION) {
            // The peer switched to v2 before its announcement arrived; accept the
            // authenticated frame and remember the upgrade.
            frame = ChatCrypto.decrypt(key, line, expectCounter = true)
            if (frame != null) {
                synchronized(sessionLock) { peerVersion = ChatCrypto.PROTOCOL_VERSION }
            }
        }
        if (frame == null) {
            _status.value = appContext.getString(R.string.chat_status_bad_cipher)
            return
        }
        if (version >= ChatCrypto.PROTOCOL_VERSION) {
            val fresh = synchronized(sessionLock) {
                if (frame.counter > receiveCounter) {
                    receiveCounter = frame.counter
                    true
                } else {
                    false
                }
            }
            if (!fresh) {
                _status.value = appContext.getString(R.string.chat_status_replay)
                return
            }
        }
        val text = frame.text.filterNot { it.isISOControl() }
        if (text.isNotEmpty()) addMessage(from = from, text = text, outgoing = false)
    }

    private fun addMessage(from: String, text: String, outgoing: Boolean) {
        val message = ChatMessage(
            id = nextId.getAndIncrement(),
            from = from,
            text = text,
            outgoing = outgoing,
            timeMillis = System.currentTimeMillis(),
        )
        _messages.update { current -> (current + message).takeLast(MAX_MESSAGES) }
    }

    private fun disconnectClient() {
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
        clientRx = null
        clientTx = null
        clientAccumulator.reset()
        resetSession()
        clearOutbound()
        _connectedName.value = null
    }

    private fun safeName(device: BluetoothDevice): String {
        val name = runCatching { device.name }.getOrNull()
        return name?.takeIf { it.isNotBlank() } ?: device.address
    }

    fun release() {
        stopScan()
        stopHosting()
        disconnectClient()
        senderScope.cancel()
    }

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("6b1f0001-8c3d-4a55-9c2f-d0d1e2f3a4b5")
        val TX_CHARACTERISTIC: UUID = UUID.fromString("6b1f0002-8c3d-4a55-9c2f-d0d1e2f3a4b5")
        val RX_CHARACTERISTIC: UUID = UUID.fromString("6b1f0003-8c3d-4a55-9c2f-d0d1e2f3a4b5")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val DEFAULT_MTU = 23
        private const val ATT_OVERHEAD = 3
        private const val MIN_CHUNK_BYTES = 20
        private const val MAX_CHUNK_BYTES = 180
        private const val ACK_TIMEOUT_MS = 2000L
        private const val MAX_MESSAGES = 200
    }
}
