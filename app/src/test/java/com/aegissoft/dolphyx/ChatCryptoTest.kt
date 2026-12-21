package com.aegissoft.dolphyx

import com.aegissoft.dolphyx.engine.ble.ChatCrypto
import com.aegissoft.dolphyx.engine.ble.ChatFraming
import java.io.ByteArrayOutputStream
import java.security.interfaces.ECPublicKey
import java.util.Base64
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatCryptoTest {

    private val alice = ChatCrypto.newKeyPair()
    private val bob = ChatCrypto.newKeyPair()

    private fun bobKey(): ECPublicKey = bob.public as ECPublicKey

    private fun aliceKey(): ECPublicKey = alice.public as ECPublicKey

    @Test
    fun publicKeyEncodingRoundTrips() {
        val decoded = ChatCrypto.parsePublicKey(ChatCrypto.encodePublicKey(alice))
        assertNotNull(decoded)
        val original = alice.public as ECPublicKey
        assertEquals(original.w.affineX, decoded!!.w.affineX)
        assertEquals(original.w.affineY, decoded.w.affineY)
    }

    @Test
    fun sessionKeysMatchOnBothSides() {
        val keyAlice = ChatCrypto.sessionKey(alice, bobKey())
        val keyBob = ChatCrypto.sessionKey(bob, aliceKey())
        assertEquals(keyAlice, keyBob)
        assertEquals("AES", keyAlice.algorithm)
        assertEquals(32, keyAlice.encoded.size)
    }

    @Test
    fun fingerprintsMatchOnBothSides() {
        val a = ChatCrypto.fingerprint(alice, bobKey())
        val b = ChatCrypto.fingerprint(bob, aliceKey())
        assertEquals(a, b)
        assertTrue(a.matches(Regex("([0-9A-F]{2}:){7}[0-9A-F]{2}")))
    }

    @Test
    fun encryptedPayloadRoundTrips() {
        val key = ChatCrypto.sessionKey(alice, bobKey())
        val frame = ChatCrypto.encrypt(key, "merhaba dünya", counter = 1)
        assertTrue(frame.startsWith(ChatCrypto.ENC_PREFIX))
        val decoded = ChatCrypto.decrypt(key, frame, expectCounter = true)
        assertEquals("merhaba dünya", decoded?.text)
        assertEquals(1L, decoded?.counter)
    }

    @Test
    fun counterIsCarriedAndAuthenticated() {
        val key = ChatCrypto.sessionKey(alice, bobKey())
        val frame = ChatCrypto.encrypt(key, "second", counter = 42)
        assertEquals(42L, ChatCrypto.decrypt(key, frame, expectCounter = true)?.counter)
    }

    @Test
    fun tamperedPayloadIsRejected() {
        val key = ChatCrypto.sessionKey(alice, bobKey())
        val frame = ChatCrypto.encrypt(key, "tamper me", counter = 1)
        val body = Base64.getUrlDecoder().decode(frame.removePrefix(ChatCrypto.ENC_PREFIX))
        body[body.size - 1] = (body[body.size - 1].toInt() xor 0x01).toByte()
        val tampered = ChatCrypto.ENC_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(body)
        assertNull(ChatCrypto.decrypt(key, tampered, expectCounter = true))
    }

    @Test
    fun tamperedCounterBreaksAuthentication() {
        val key = ChatCrypto.sessionKey(alice, bobKey())
        val frame = ChatCrypto.encrypt(key, "replay", counter = 7)
        val body = Base64.getUrlDecoder().decode(frame.removePrefix(ChatCrypto.ENC_PREFIX))
        body[8] = (body[8].toInt() xor 0x01).toByte()
        val mutated = ChatCrypto.ENC_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(body)
        assertNull(ChatCrypto.decrypt(key, mutated, expectCounter = true))
    }

    @Test
    fun legacyFramesStillDecrypt() {
        val key = ChatCrypto.sessionKey(alice, bobKey())
        val legacy = ChatCrypto.encryptLegacy(key, "eski sürüm")
        val decoded = ChatCrypto.decrypt(key, legacy, expectCounter = false)
        assertEquals("eski sürüm", decoded?.text)
        assertEquals(0L, decoded?.counter)
    }

    @Test
    fun v1FrameIsRejectedOnceTheSessionIsV2() {
        val key = ChatCrypto.sessionKey(alice, bobKey())
        val legacy = ChatCrypto.encryptLegacy(key, "downgrade")
        assertNull(ChatCrypto.decrypt(key, legacy, expectCounter = true))
    }

    @Test
    fun capabilityFrameIsRecognisedNotParsedAsKey() {
        assertTrue(ChatCrypto.isCapabilityFrame(ChatCrypto.CAPABILITY_V2))
        assertFalse(ChatCrypto.isCapabilityFrame(ChatCrypto.encodePublicKey(alice)))
        // The announcement must never be mistaken for a valid point.
        assertNull(ChatCrypto.parsePublicKey(ChatCrypto.CAPABILITY_V2))
    }

    @Test
    fun offCurvePublicKeyIsRejected() {
        val valid = Base64.getUrlDecoder().decode(ChatCrypto.encodePublicKey(alice))
        val broken = valid.copyOf()
        broken[64] = (broken[64].toInt() xor 0x01).toByte()
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(broken)
        assertNull("an off-curve point must not parse", ChatCrypto.parsePublicKey(encoded))
    }

    @Test
    fun garbageKeyPayloadsAreRejected() {
        val random = Random(7)
        repeat(20) {
            val bytes = ByteArray(65).also { random.nextBytes(it) }
            bytes[0] = 0x04
            val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            assertNull(ChatCrypto.parsePublicKey(encoded))
        }
        assertNull(ChatCrypto.parsePublicKey(""))
        assertNull(ChatCrypto.parsePublicKey("not base64 !!"))
    }

    @Test
    fun keyFrameSurvivesChunkReassembly() {
        val frame = ChatCrypto.KEY_PREFIX + ChatCrypto.encodePublicKey(alice)
        val accumulator = ByteArrayOutputStream()
        val lines = mutableListOf<String>()
        ChatFraming.chunk(frame, 20).forEach { lines += ChatFraming.append(accumulator, it) }
        assertEquals(listOf(frame), lines)
    }

    @Test
    fun plaintextFrameStillReassembles() {
        val accumulator = ByteArrayOutputStream()
        val lines = ChatFraming.chunk("legacy peer", 5).flatMap { ChatFraming.append(accumulator, it) }
        assertEquals(listOf("legacy peer"), lines)
    }
}
