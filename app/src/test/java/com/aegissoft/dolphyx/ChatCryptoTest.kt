package com.aegissoft.dolphyx

import com.aegissoft.dolphyx.engine.ble.ChatCrypto
import com.aegissoft.dolphyx.engine.ble.ChatFraming
import java.io.ByteArrayOutputStream
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatCryptoTest {

    private val alice = ChatCrypto.newKeyPair()
    private val bob = ChatCrypto.newKeyPair()

    @Test
    fun publicKeyEncodingRoundTrips() {
        val decoded = ChatCrypto.parsePublicKey(ChatCrypto.encodePublicKey(alice))
        assertNotNull(decoded)
        val original = alice.public as java.security.interfaces.ECPublicKey
        assertEquals(original.w.affineX, decoded!!.w.affineX)
        assertEquals(original.w.affineY, decoded.w.affineY)
    }

    @Test
    fun sessionKeysMatchOnBothSides() {
        val keyAlice = ChatCrypto.sessionKey(alice, bob.public as java.security.interfaces.ECPublicKey)
        val keyBob = ChatCrypto.sessionKey(bob, alice.public as java.security.interfaces.ECPublicKey)
        assertEquals(keyAlice, keyBob)
        assertEquals("AES", keyAlice.algorithm)
        assertEquals(32, keyAlice.encoded.size)
    }

    @Test
    fun fingerprintsMatchOnBothSides() {
        val a = ChatCrypto.fingerprint(alice, bob.public as java.security.interfaces.ECPublicKey)
        val b = ChatCrypto.fingerprint(bob, alice.public as java.security.interfaces.ECPublicKey)
        assertEquals(a, b)
        assertTrue(a.matches(Regex("([0-9A-F]{2}:){7}[0-9A-F]{2}")))
    }

    @Test
    fun encryptedPayloadRoundTrips() {
        val key = ChatCrypto.sessionKey(alice, bob.public as java.security.interfaces.ECPublicKey)
        val frame = ChatCrypto.encrypt(key, "merhaba dünya")
        assertTrue(frame.startsWith(ChatCrypto.ENC_PREFIX))
        assertEquals("merhaba dünya", ChatCrypto.decrypt(key, frame))
    }

    @Test
    fun tamperedPayloadIsRejected() {
        val key = ChatCrypto.sessionKey(alice, bob.public as java.security.interfaces.ECPublicKey)
        val frame = ChatCrypto.encrypt(key, "tamper me")
        val body = Base64.getUrlDecoder().decode(frame.removePrefix(ChatCrypto.ENC_PREFIX))
        body[body.size - 1] = (body[body.size - 1].toInt() xor 0x01).toByte()
        val tampered = ChatCrypto.ENC_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(body)
        assertNull(ChatCrypto.decrypt(key, tampered))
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
