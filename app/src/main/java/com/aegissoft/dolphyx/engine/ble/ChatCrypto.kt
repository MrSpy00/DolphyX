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

/**
 * Link encryption for Dolphy Chat.
 *
 * Ephemeral P-256 ECDH -> HKDF-SHA256 -> per-message AES-256-GCM. Frames are
 * newline-delimited so the existing byte accumulator can reassemble them:
 *
 *   "\u0001K:<base64url public key>"        key exchange
 *   "\u0002<base64url iv || ciphertext>"    encrypted message
 *
 * Any other line is legacy plaintext, so older builds still interoperate; the
 * UI keeps a plaintext warning until a peer key arrives.
 */
object ChatCrypto {

    const val KEY_PREFIX = "\u0001K:"
    const val ENC_PREFIX = "\u0002"
    const val FINGERPRINT_BYTES = 8

    private const val CURVE = "secp256r1"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val KEY_BYTES = 32
    private const val HKDF_INFO = "DolphyX Chat v1"

    private val random = SecureRandom()

    fun newKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec(CURVE), random)
        }.generateKeyPair()

    fun encodePublicKey(keyPair: KeyPair): String =
        Base64.getUrlEncoder().withoutPadding()
            .encodeToString(uncompressed(keyPair.public as ECPublicKey))

    fun parsePublicKey(encoded: String): ECPublicKey? = runCatching {
        val bytes = Base64.getUrlDecoder().decode(encoded)
        require(bytes.size == 65 && bytes[0].toInt() == 0x04)
        val x = BigInteger(1, bytes.copyOfRange(1, 33))
        val y = BigInteger(1, bytes.copyOfRange(33, 65))
        KeyFactory.getInstance("EC")
            .generatePublic(ECPublicKeySpec(ECPoint(x, y), ecParams())) as ECPublicKey
    }.getOrNull()

    /** Both sides must derive the same key from their own private key and the peer public key. */
    fun sessionKey(local: KeyPair, peer: ECPublicKey): SecretKeySpec {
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

    fun encrypt(key: SecretKeySpec, text: String): String {
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        }
        val body = iv + cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        return ENC_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(body)
    }

    fun decrypt(key: SecretKeySpec, frame: String): String? = runCatching {
        if (!frame.startsWith(ENC_PREFIX)) return null
        val body = Base64.getUrlDecoder().decode(frame.removePrefix(ENC_PREFIX))
        require(body.size > IV_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(
                Cipher.DECRYPT_MODE,
                key,
                GCMParameterSpec(TAG_BITS, body.copyOfRange(0, IV_BYTES)),
            )
        }
        String(cipher.doFinal(body.copyOfRange(IV_BYTES, body.size)), Charsets.UTF_8)
    }.getOrNull()

    private fun uncompressed(key: ECPublicKey): ByteArray =
        ByteArray(65).also { out ->
            out[0] = 0x04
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
