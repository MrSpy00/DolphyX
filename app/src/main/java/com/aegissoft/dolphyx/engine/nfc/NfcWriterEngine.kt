package com.aegissoft.dolphyx.engine.nfc

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * Small, local NDEF writer. It only writes to a tag the user has physically tapped.
 */
object NfcWriterEngine {

    private const val VCARD_FOLD_OCTETS = 74
    private const val WSC_MIME = "application/vnd.wfa.wsc"

    fun writeText(tag: Tag, text: String, language: String = "en"): Result<String> {
        if (text.isBlank()) return Result.failure(IllegalArgumentException("Text is empty"))
        return write(tag, NdefMessage(NdefRecord.createTextRecord(language, text)))
    }

    fun writeUri(tag: Tag, uri: String): Result<String> {
        val clean = uri.trim()
        if (clean.isBlank()) return Result.failure(IllegalArgumentException("URI is empty"))
        return try {
            write(tag, NdefMessage(NdefRecord.createUri(clean)))
        } catch (e: IllegalArgumentException) {
            Result.failure(e)
        }
    }

    /**
     * Android only offers to join a network from a `application/vnd.wfa.wsc` MIME
     * record; a plain TEXT record with "WIFI:..." is inert text.
     */
    fun writeWifi(tag: Tag, ssid: String, password: String, security: String = "WPA"): Result<String> {
        if (ssid.isBlank()) return Result.failure(IllegalArgumentException("SSID is empty"))
        val payload = buildWifiWsc(ssid, password, security)
        return write(tag, NdefMessage(NdefRecord.createMime(WSC_MIME, payload)))
    }

    fun writeVCard(tag: Tag, name: String, phone: String, email: String): Result<String> {
        if (name.isBlank()) return Result.failure(IllegalArgumentException("Name is empty"))
        val vcard = buildVCard(name, phone, email)
        return write(
            tag,
            NdefMessage(
                NdefRecord.createMime("text/vcard", vcard.toByteArray(StandardCharsets.UTF_8)),
            ),
        )
    }

    fun erase(tag: Tag): Result<String> {
        val ndef = try {
            Ndef.get(tag)
        } catch (e: Exception) {
            null
        } ?: return Result.failure(IllegalStateException("Tag does not expose NDEF"))
        return try {
            ndef.connect()
            if (!ndef.isWritable) return Result.failure(IllegalStateException("Tag is read-only"))
            ndef.writeNdefMessage(NdefMessage(NdefRecord.createTextRecord("en", "")))
            Result.success("NDEF payload cleared")
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            runCatching { ndef.close() }
        }
    }

    /** Wi-Fi Simple Configuration TLV payload for the WSC MIME record. */
    fun buildWifiWsc(ssid: String, password: String, security: String = "WPA"): ByteArray {
        val authType = when (security.trim().uppercase()) {
            "NONE", "OPEN" -> 0x0001
            "WEP" -> 0x0002
            "WPA" -> 0x0002
            else -> 0x0020
        }
        val encryptionType = when (security.trim().uppercase()) {
            "NONE", "OPEN" -> 0x0001
            "WEP" -> 0x0002
            else -> 0x0008
        }
        val out = ByteArrayOutputStream()
        out.write(wscAttribute(0x104A, byteArrayOf(0x10, 0x00))) // version 1.0
        out.write(wscAttribute(0x100E, byteArrayOf((authType shr 8).toByte(), authType.toByte())))
        out.write(
            wscAttribute(
                0x100F,
                byteArrayOf((encryptionType shr 8).toByte(), encryptionType.toByte()),
            ),
        )
        out.write(wscAttribute(0x1045, ssid.toByteArray(StandardCharsets.UTF_8)))
        if (password.isNotEmpty()) {
            out.write(wscAttribute(0x1027, password.toByteArray(StandardCharsets.UTF_8)))
        }
        return out.toByteArray()
    }

    /** vCard 3.0 with RFC 2426 escaping and 75-octet line folding. */
    fun buildVCard(name: String, phone: String, email: String): String {
        val lines = mutableListOf<String>()
        lines += "BEGIN:VCARD"
        lines += "VERSION:3.0"
        val escaped = escapeVCard(name)
        lines += "FN:$escaped"
        lines += "N:$escaped"
        if (phone.isNotBlank()) lines += "TEL:${escapeVCard(phone)}"
        if (email.isNotBlank()) lines += "EMAIL:${escapeVCard(email)}"
        lines += "END:VCARD"
        return lines.joinToString("\r\n") { foldVCardLine(it) }
    }

    private fun wscAttribute(type: Int, value: ByteArray): ByteArray {
        val out = ByteArray(4 + value.size)
        out[0] = (type shr 8).toByte()
        out[1] = type.toByte()
        out[2] = (value.size shr 8).toByte()
        out[3] = value.size.toByte()
        value.copyInto(out, 4)
        return out
    }

    private fun escapeVCard(value: String): String = buildString(value.length) {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                ';' -> append("\\;")
                ',' -> append("\\,")
                '\n' -> append("\\n")
                '\r' -> Unit
                else -> append(ch)
            }
        }
    }

    /** Folds a line at 75 octets using CRLF + space, counting UTF-8 bytes per code point. */
    private fun foldVCardLine(line: String): String {
        val bytes = line.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size <= VCARD_FOLD_OCTETS) return line
        val out = StringBuilder(line.length + line.length / VCARD_FOLD_OCTETS * 3)
        var used = 0
        var index = 0
        while (index < line.length) {
            val codePoint = line.codePointAt(index)
            val charCount = Character.charCount(codePoint)
            val piece = line.substring(index, index + charCount)
            val pieceBytes = piece.toByteArray(StandardCharsets.UTF_8).size
            if (used + pieceBytes > VCARD_FOLD_OCTETS) {
                out.append("\r\n ")
                used = 1
            }
            out.append(piece)
            used += pieceBytes
            index += charCount
        }
        return out.toString()
    }

    private fun write(tag: Tag, message: NdefMessage): Result<String> {
        val bytes = message.toByteArray()
        val ndef = try {
            Ndef.get(tag)
        } catch (e: Exception) {
            null
        }
        if (ndef != null) {
            return try {
                ndef.connect()
                if (!ndef.isWritable) return Result.failure(IllegalStateException("Tag is read-only"))
                // maxSize 0 means "unknown", not "full": let the write attempt decide.
                if (ndef.maxSize > 0 && bytes.size > ndef.maxSize) {
                    return Result.failure(IllegalArgumentException("Payload exceeds tag capacity"))
                }
                ndef.writeNdefMessage(message)
                Result.success("NDEF written (${bytes.size} bytes)")
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                runCatching { ndef.close() }
            }
        }

        val formatable = try {
            NdefFormatable.get(tag)
        } catch (e: Exception) {
            null
        } ?: return Result.failure(IllegalStateException("Tag is not NDEF compatible"))
        return try {
            formatable.connect()
            formatable.format(message)
            Result.success("Tag formatted and written (${bytes.size} bytes)")
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            runCatching { formatable.close() }
        }
    }
}
