package com.kumar.jarvis

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class E2eeCryptoCoreTest {
    private fun keyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()

    @Test
    fun backupKeyPairValidationRejectsMismatchedKeys() {
        val valid = keyPair()
        val unrelated = keyPair()
        org.junit.Assert.assertTrue(
            E2eeCryptoCore.hasMatchingP256KeyPair(valid.private, valid.public)
        )
        org.junit.Assert.assertFalse(
            E2eeCryptoCore.hasMatchingP256KeyPair(valid.private, unrelated.public)
        )
    }

    @Test
    fun bothPeersDeriveTheSameSessionKey() {
        val alice = keyPair()
        val bob = keyPair()
        val aliceKey = E2eeCryptoCore.deriveSessionKey(
            alice.private, alice.public.encoded, bob.public.encoded
        )
        val bobKey = E2eeCryptoCore.deriveSessionKey(
            bob.private, bob.public.encoded, alice.public.encoded
        )
        assertNotNull(aliceKey)
        assertNotNull(bobKey)
        assertArrayEquals(aliceKey!!.encoded, bobKey!!.encoded)
    }

    @Test
    fun encryptedMessageRoundTripsAndBindsConversationId() {
        val alice = keyPair()
        val bob = keyPair()
        val aliceKey = E2eeCryptoCore.deriveSessionKey(
            alice.private, alice.public.encoded, bob.public.encoded
        )!!
        val bobKey = E2eeCryptoCore.deriveSessionKey(
            bob.private, bob.public.encoded, alice.public.encoded
        )!!
        val envelope = E2eeCryptoCore.encrypt(aliceKey, "dm-123", "секретное сообщение")
        assertNotNull(envelope)
        assertEquals("секретное сообщение", E2eeCryptoCore.decrypt(bobKey, "dm-123", envelope!!))
        assertNull(E2eeCryptoCore.decrypt(bobKey, "dm-other", envelope))
    }

    @Test
    fun modifiedCiphertextFailsAuthentication() {
        val alice = keyPair()
        val bob = keyPair()
        val key = E2eeCryptoCore.deriveSessionKey(
            alice.private, alice.public.encoded, bob.public.encoded
        )!!
        val envelope = E2eeCryptoCore.encrypt(key, "dm-1", "payload")!!
        val encoded = envelope.removePrefix(E2eeCryptoCore.PREFIX)
        val changed = if (encoded[encoded.length - 2] == 'A') 'B' else 'A'
        val tampered = E2eeCryptoCore.PREFIX + encoded.dropLast(2) + changed + encoded.last()
        assertNull(E2eeCryptoCore.decrypt(key, "dm-1", tampered))
    }
}
