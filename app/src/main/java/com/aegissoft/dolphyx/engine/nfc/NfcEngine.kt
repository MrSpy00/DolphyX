package com.aegissoft.dolphyx.engine.nfc

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.core.content.ContextCompat
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ScannedNfcTag(
    val uidHex: String,
    val techList: List<String>,
    val ndefText: String,
    val sizeBytes: Int,
    val isWritable: Boolean,
    val timestampMillis: Long,
)

/** Result of an armed write, surfaced by the NFC screen. */
data class NfcWriteResult(val success: Boolean, val message: String, val timeMillis: Long)

/** Hardware support and current adapter state, observed reactively by the UI. */
data class NfcAvailability(val supported: Boolean, val enabled: Boolean)

class NfcEngine(private val context: Context) {

    private val adapter: NfcAdapter? by lazy {
        try {
            NfcAdapter.getDefaultAdapter(context.applicationContext)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to acquire NfcAdapter", e)
            null
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pendingWrite = AtomicReference<((Tag) -> Result<String>)?>(null)

    private val _lastTag = MutableStateFlow<ScannedNfcTag?>(null)
    val lastTag: StateFlow<ScannedNfcTag?> = _lastTag.asStateFlow()

    private val _lastRawTag = MutableStateFlow<Tag?>(null)
    val lastRawTag: StateFlow<Tag?> = _lastRawTag.asStateFlow()

    private val _writeResult = MutableStateFlow<NfcWriteResult?>(null)
    val writeResult: StateFlow<NfcWriteResult?> = _writeResult.asStateFlow()

    private val _availability = MutableStateFlow(NfcAvailability(isNfcSupported(), isNfcEnabled()))
    val availability: StateFlow<NfcAvailability> = _availability.asStateFlow()

    private val adapterStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == NfcAdapter.ACTION_ADAPTER_STATE_CHANGED) {
                refreshAvailability()
            }
        }
    }

    init {
        runCatching {
            ContextCompat.registerReceiver(
                context.applicationContext,
                adapterStateReceiver,
                IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }.onFailure { Log.w(TAG, "Unable to register NFC adapter receiver", it) }
    }

    fun isNfcSupported(): Boolean = adapter != null

    fun isNfcEnabled(): Boolean = try {
        adapter?.isEnabled == true
    } catch (e: Exception) {
        Log.w(TAG, "Failed to query NFC enabled state", e)
        false
    }

    fun refreshAvailability() {
        _availability.value = NfcAvailability(
            supported = isNfcSupported(),
            enabled = isNfcEnabled(),
        )
    }

    fun enableReaderMode(activity: Activity) {
        refreshAvailability()
        val nfcAdapter = adapter ?: return
        if (!isNfcEnabled()) return
        try {
            val flags = NfcAdapter.FLAG_READER_NFC_A or
                NfcAdapter.FLAG_READER_NFC_B or
                NfcAdapter.FLAG_READER_NFC_F or
                NfcAdapter.FLAG_READER_NFC_V or
                NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS
            nfcAdapter.enableReaderMode(
                activity,
                { tag ->
                    if (tag != null) parseTag(tag)
                },
                flags,
                Bundle(),
            )
        } catch (e: Exception) {
            Log.w(TAG, "enableReaderMode failed", e)
        }
    }

    fun disableReaderMode(activity: Activity) {
        val nfcAdapter = adapter ?: return
        try {
            nfcAdapter.disableReaderMode(activity)
        } catch (e: Exception) {
            Log.w(TAG, "disableReaderMode failed", e)
        }
    }

    /**
     * Arms a write that runs against the next tag that enters the field. The UI no
     * longer writes through a stale [Tag] handle from a card the user already lifted,
     * which always failed with "Tag lost".
     */
    fun armWrite(action: (Tag) -> Result<String>) {
        pendingWrite.set(action)
        _writeResult.value = null
    }

    fun cancelArmedWrite() {
        pendingWrite.set(null)
        _writeResult.value = null
    }

    fun hasArmedWrite(): Boolean = pendingWrite.get() != null

    /**
     * Non-blocking. NDEF reads talk to the tag over NFC and used to run on the main
     * thread, freezing the UI for the whole exchange; the result now lands in the
     * flows from [Dispatchers.IO].
     */
    fun parseTag(tag: Tag, intent: Intent? = null) {
        scope.launch {
            val scanned = runCatching { readTag(tag, intent) }
                .getOrElse { error ->
                    Log.w(TAG, "Reading tag failed", error)
                    ScannedNfcTag(
                        uidHex = uidOf(tag),
                        techList = tag.techList?.map { it.substringAfterLast('.') }.orEmpty(),
                        ndefText = "",
                        sizeBytes = 0,
                        isWritable = false,
                        timestampMillis = System.currentTimeMillis(),
                    )
                }
            _lastTag.value = scanned
            _lastRawTag.value = tag
            runArmedWrite(tag)
        }
    }

    fun release() {
        runCatching { context.applicationContext.unregisterReceiver(adapterStateReceiver) }
        scope.cancel()
        pendingWrite.set(null)
    }

    private fun runArmedWrite(tag: Tag) {
        val action = pendingWrite.getAndSet(null) ?: return
        val result = runCatching { action(tag) }.getOrElse { Result.failure(it) }
        _writeResult.value = result.fold(
            onSuccess = { NfcWriteResult(true, it, System.currentTimeMillis()) },
            onFailure = {
                NfcWriteResult(false, it.message ?: "Write failed", System.currentTimeMillis())
            },
        )
    }

    private fun uidOf(tag: Tag): String =
        tag.id?.joinToString(":") { byte -> "%02X".format(byte) }.orEmpty().ifBlank { "UNKNOWN" }

    private fun readTag(tag: Tag, intent: Intent?): ScannedNfcTag {
        val uidHex = uidOf(tag)
        val techList = tag.techList?.map { it.substringAfterLast('.') }.orEmpty()

        var ndefText = ""
        var sizeBytes = 0
        var isWritable = false

        val ndef = try {
            Ndef.get(tag)
        } catch (e: Exception) {
            Log.w(TAG, "Ndef.get failed", e)
            null
        }

        if (ndef != null) {
            try {
                ndef.connect()
                isWritable = ndef.isWritable
                sizeBytes = ndef.maxSize
                val message = ndef.ndefMessage ?: ndef.cachedNdefMessage
                if (message != null) {
                    ndefText = extractNdefText(message)
                    if (sizeBytes == 0) {
                        sizeBytes = message.toByteArray().size
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Reading NDEF from tag failed", e)
            } finally {
                try {
                    ndef.close()
                } catch (closeErr: Exception) {
                    Log.w(TAG, "Closing NDEF tag failed", closeErr)
                }
            }
        }

        if (ndefText.isBlank() && intent != null) {
            val rawMessages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)
            }
            val messages = rawMessages?.filterIsInstance<NdefMessage>().orEmpty()
            if (messages.isNotEmpty()) {
                ndefText = messages.joinToString("\n") { extractNdefText(it) }.trim()
                if (sizeBytes == 0) {
                    sizeBytes = messages.sumOf { it.toByteArray().size }
                }
            }
        }

        return ScannedNfcTag(
            uidHex = uidHex,
            techList = techList,
            ndefText = ndefText,
            sizeBytes = sizeBytes,
            isWritable = isWritable,
            timestampMillis = System.currentTimeMillis(),
        )
    }

    private fun extractNdefText(message: NdefMessage): String {
        val parts = mutableListOf<String>()
        for (record in message.records) {
            val payload = record.payload ?: continue
            if (record.tnf == NdefRecord.TNF_WELL_KNOWN &&
                record.type.contentEquals(NdefRecord.RTD_TEXT) &&
                payload.isNotEmpty()
            ) {
                val status = payload[0].toInt() and 0xFF
                val langLength = status and 0x3F
                val isUtf16 = (status and 0x80) != 0
                if (1 + langLength <= payload.size) {
                    // The RTD says UTF-16, which on NDEF is big-endian; decoding it as
                    // little-endian produced mojibake for every non-ASCII tag.
                    val charset = if (isUtf16) StandardCharsets.UTF_16BE else StandardCharsets.UTF_8
                    parts += String(payload, 1 + langLength, payload.size - 1 - langLength, charset)
                }
            } else if (record.tnf == NdefRecord.TNF_WELL_KNOWN &&
                record.type.contentEquals(NdefRecord.RTD_URI) &&
                payload.isNotEmpty()
            ) {
                val prefix = URI_PREFIXES.getOrElse(payload[0].toInt() and 0xFF) { "" }
                val body = String(payload, 1, payload.size - 1, StandardCharsets.UTF_8)
                parts += prefix + body
            } else {
                val text = String(payload, StandardCharsets.UTF_8).trim()
                val printable = text.count { !it.isISOControl() }
                parts += if (text.isNotEmpty() && printable * 10 >= text.length * 9) {
                    text
                } else {
                    // Binary payloads are shown as bounded hex instead of mojibake.
                    payload.take(MAX_BINARY_BYTES).joinToString("") { "%02X".format(it) }
                }
            }
        }
        return parts.filter { it.isNotEmpty() }.joinToString("\n").trim()
    }

    companion object {
        private const val TAG = "DolphyXNfcEngine"
        private const val MAX_BINARY_BYTES = 64

        private val URI_PREFIXES = listOf(
            "", "http://www.", "https://www.", "http://", "https://",
            "tel:", "mailto:", "ftp://anonymous:anonymous@", "ftp://ftp.",
            "ftps://", "sftp://", "smb://", "nfs://", "ftp://", "dav://",
            "news:", "telnet://", "imap:", "rtsp://", "urn:", "pop:",
            "sip:", "sips:", "tftp:", "btspp://", "btl2cap://", "btgoep://",
            "tcpobex://", "irdaobex://", "file://", "urn:epc:id:",
            "urn:epc:tag:", "urn:epc:pat:", "urn:epc:raw:", "urn:epc:", "urn:nfc:",
        )
    }
}
