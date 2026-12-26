package com.kumar.jarvis

import java.security.KeyFactory
import java.security.PrivateKey
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * JVM-testable E2EE primitives. Both peers derive the same AES-256 key from
 * P-256 ECDH; AES-GCM authenticates the conversation ID as associated data.
 */
internal object E2eeCryptoCore {
    const val PREFIX = "e2e1:"
    private const val INFO = "kumar-chat-key"
    private val random = SecureRandom()

    internal fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256")
            .apply { init(SecretKeySpec(key, "HmacSHA256")) }
            .doFinal(data)

    fun deriveSessionKey(
        localPrivateKey: PrivateKey,
        localPublicEncoded: ByteArray,
        peerPublicEncoded: ByteArray
    ): SecretKeySpec? = try {
        val peerPublic = KeyFactory.getInstance("EC")
            .generatePublic(X509EncodedKeySpec(peerPublicEncoded))
        val sharedSecret = KeyAgreement.getInstance("ECDH")
            .apply {
                init(localPrivateKey)
                doPhase(peerPublic, true)
            }
            .generateSecret()
        val sortedKeys = listOf(localPublicEncoded, peerPublicEncoded)
            .sortedBy { Base64.getEncoder().encodeToString(it) }
        val salt = MessageDigest.getInstance("SHA-256").digest(
            "kumar-e2ee-v1".toByteArray(Charsets.UTF_8) + sortedKeys[0] + sortedKeys[1]
        )
        val prk = hmac(salt, sharedSecret)
        SecretKeySpec(hmac(prk, INFO.toByteArray(Charsets.UTF_8) + byteArrayOf(1)), "AES")
    } catch (_: Exception) {
        null
    }

    fun encrypt(key: SecretKeySpec, conversationId: String, plaintext: String): String? = try {
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            updateAAD(conversationId.toByteArray(Charsets.UTF_8))
        }
        PREFIX + Base64.getEncoder().encodeToString(
            iv + cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        )
    } catch (_: Exception) {
        null
    }

    fun decrypt(key: SecretKeySpec, conversationId: String, envelope: String): String? {
        if (!envelope.startsWith(PREFIX)) return null
        return try {
            val raw = Base64.getDecoder().decode(envelope.removePrefix(PREFIX))
            if (raw.size < 28) return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, raw.copyOfRange(0, 12)))
                updateAAD(conversationId.toByteArray(Charsets.UTF_8))
            }
            String(cipher.doFinal(raw.copyOfRange(12, raw.size)), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}
