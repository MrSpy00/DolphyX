package com.aegissoft.dolphyx.engine.ble

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** A decrypted message and the counter that fixes its position in the stream. */
data class DecryptedFrame(val text: String, val counter: Long)

/**
 * Link encryption for Dolphy Chat.
 *
 * Ephemeral P-256 ECDH -> HKDF-SHA256 -> per-message AES-256-GCM. Frames are
 * newline-delimited so the byte accumulator can reassemble them:
 *
 *   "\u0001K:<base64url 0x04 || X || Y>"                  key exchange (same as v1)
 *   "\u0001K:V2"                                          capability announcement
 *   "\u0002<base64url 0x02 || counter || iv || ciphertext>" encrypted message (v2)
 *   "\u0002<base64url iv || ciphertext>"                     encrypted message (v1)
 *
 * The key frame keeps the exact v1 byte layout so an older DolphyX build can still
 * complete the handshake. Replay protection is opt-in through the `V2` announcement:
 * a v1 build ignores it (it holds no key payload), while two current builds both
 * switch to the counter + AAD frame. In a v2 session the 8-byte counter is both
 * authenticated as AAD and required to increase strictly, so a replayed or
 * reordered frame is dropped instead of delivered twice.
 */
object ChatCrypto {

    const val KEY_PREFIX = "\u0001K:"
    const val ENC_PREFIX = "\u0002"
    const val PROTOCOL_VERSION = 2
    const val CAPABILITY_V2 = "V2"
    const val FINGERPRINT_BYTES = 8

    private const val CURVE = "secp256r1"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val KEY_BYTES = 32
    private const val COUNTER_BYTES = 8
    private const val HKDF_INFO = "DolphyX Chat v1"
    private const val VERSION_V2: Byte = 0x02
    private const val UNCOMPRESSED_POINT: Byte = 0x04

    private val random = SecureRandom()

    // Only the two small constants are kept: the curve constants come from the
    // platform ECParameterSpec so they cannot drift from what KeyFactory uses.
    private val TWO = BigInteger.valueOf(2)
    private val THREE = BigInteger.valueOf(3)

    fun newKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec(CURVE), random)
        }.generateKeyPair()

    /** v1-compatible key payload: the uncompressed point, nothing else. */
    fun encodePublicKey(keyPair: KeyPair): String =
        Base64.getUrlEncoder().withoutPadding()
            .encodeToString(uncompressed(keyPair.public as ECPublicKey))

    /** True when a key-prefixed payload is the v2 capability announcement, not a key. */
    fun isCapabilityFrame(encoded: String): Boolean = encoded == CAPABILITY_V2

    fun parsePublicKey(encoded: String): ECPublicKey? {
        val bytes = runCatching { Base64.getUrlDecoder().decode(encoded) }.getOrNull() ?: return null
        if (bytes.size != 65 || bytes[0] != UNCOMPRESSED_POINT) return null
        return pointFrom(bytes)
    }

    /** Both sides must derive the same key from their own private key and the peer public key. */
    fun sessionKey(local: KeyPair, peer: ECPublicKey): SecretKeySpec {
        require(isOnCurve(peer.w.affineX, peer.w.affineY, ecParams()))
        val shared = KeyAgreement.getInstance("ECDH").run {
            init(local.private)
            doPhase(peer, true)
            generateSecret()
        }
        val salt = sha256(sortedPublicKeys(local.public as ECPublicKey, peer))
        return SecretKeySpec(hkdf(shared, salt, KEY_BYTES), "AES")
    }

    /** Short human-comparable digest of the session, identical on both peers. */
    fun fingerprint(local: KeyPair, peer: ECPublicKey): String =
        sha256(sortedPublicKeys(local.public as ECPublicKey, peer))
            .take(FINGERPRINT_BYTES)
            .joinToString(":") { "%02X".format(it.toInt() and 0xFF) }

    /** v2 frame: version byte + counter are authenticated as AAD. */
    fun encrypt(key: SecretKeySpec, text: String, counter: Long): String {
        val counterBytes = ByteArray(COUNTER_BYTES)
        var value = counter
        for (i in COUNTER_BYTES - 1 downTo 0) {
            counterBytes[i] = (value and 0xFF).toByte()
            value = value ushr 8
        }
        val header = byteArrayOf(VERSION_V2) + counterBytes
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            updateAAD(header)
        }
        val body = header + iv + cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        return ENC_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(body)
    }

    /** v1 frame, only used when the peer proved it speaks the older format. */
    fun encryptLegacy(key: SecretKeySpec, text: String): String {
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        }
        val body = iv + cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        return ENC_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(body)
    }

    /**
     * Decrypts one frame. When [expectCounter] is true (a v2 peer) only the v2 shape
     * is accepted, so a downgraded v1 frame cannot slip through a negotiated session.
     */
    fun decrypt(key: SecretKeySpec, frame: String, expectCounter: Boolean): DecryptedFrame? {
        if (!frame.startsWith(ENC_PREFIX)) return null
        val body = runCatching {
            Base64.getUrlDecoder().decode(frame.removePrefix(ENC_PREFIX))
        }.getOrNull() ?: return null
        if (body.isEmpty()) return null
        return runCatching {
            if (expectCounter) decryptV2(key, body) else decryptLegacy(key, body)
        }.getOrNull()
    }

    private fun decryptV2(key: SecretKeySpec, body: ByteArray): DecryptedFrame? {
        val headerSize = 1 + COUNTER_BYTES
        if (body.size <= headerSize + IV_BYTES) return null
        if (body[0] != VERSION_V2) return null
        var counter = 0L
        for (i in 1..COUNTER_BYTES) {
            counter = (counter shl 8) or (body[i].toLong() and 0xFF)
        }
        val header = body.copyOfRange(0, headerSize)
        val iv = body.copyOfRange(headerSize, headerSize + IV_BYTES)
        val cipherText = body.copyOfRange(headerSize + IV_BYTES, body.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            updateAAD(header)
        }
        return DecryptedFrame(String(cipher.doFinal(cipherText), Charsets.UTF_8), counter)
    }

    private fun decryptLegacy(key: SecretKeySpec, body: ByteArray): DecryptedFrame? {
        if (body.size <= IV_BYTES) return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, body.copyOfRange(0, IV_BYTES)))
        }
        val text = String(cipher.doFinal(body.copyOfRange(IV_BYTES, body.size)), Charsets.UTF_8)
        return DecryptedFrame(text, 0)
    }

    private fun pointFrom(bytes: ByteArray): ECPublicKey? = runCatching {
        if (bytes.size != 65 || bytes[0] != UNCOMPRESSED_POINT) return null
        val x = BigInteger(1, bytes.copyOfRange(1, 33))
        val y = BigInteger(1, bytes.copyOfRange(33, 65))
        val params = ecParams()
        if (!isOnCurve(x, y, params)) return null
        KeyFactory.getInstance("EC")
            .generatePublic(ECPublicKeySpec(ECPoint(x, y), params)) as ECPublicKey
    }.getOrNull()

    /** y^2 == x^3 + ax + b (mod p), with both coordinates inside the field. */
    internal fun isOnCurve(x: BigInteger, y: BigInteger, params: ECParameterSpec = ecParams()): Boolean {
        val field = params.curve.field as? java.security.spec.ECFieldFp ?: return false
        val p = field.p
        val a = params.curve.a
        val b = params.curve.b
        if (x.signum() < 0 || y.signum() < 0 || x >= p || y >= p) return false
        val left = y.modPow(TWO, p)
        val right = x.modPow(THREE, p).add(a.multiply(x)).add(b).mod(p)
        return left == right
    }

    private fun uncompressed(key: ECPublicKey): ByteArray =
        ByteArray(65).also { out ->
            out[0] = UNCOMPRESSED_POINT
            key.w.affineX.fixed32().copyInto(out, 1)
            key.w.affineY.fixed32().copyInto(out, 33)
        }

    private fun BigInteger.fixed32(): ByteArray {
        val raw = toByteArray()
        val out = ByteArray(32)
        val start = maxOf(0, raw.size - 32)
        raw.copyInto(out, 32 - (raw.size - start), start)
        return out
    }

    private fun sortedPublicKeys(a: ECPublicKey, b: ECPublicKey): ByteArray {
        val left = uncompressed(a)
        val right = uncompressed(b)
        val cmp = compareBytes(left, right)
        return if (cmp <= 0) left + right else right + left
    }

    private fun compareBytes(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val diff = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (diff != 0) return diff
        }
        return a.size - b.size
    }

    private fun sha256(data: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(data)

    /** Single-block HKDF-Expand is enough for a 32-byte AES key. */
    private fun hkdf(ikm: ByteArray, salt: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        mac.update(HKDF_INFO.toByteArray(Charsets.UTF_8))
        mac.update(1.toByte())
        return mac.doFinal().copyOf(length)
    }

    private fun ecParams(): ECParameterSpec =
        AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec(CURVE))
            getParameterSpec(ECParameterSpec::class.java)
        }
}
