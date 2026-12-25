package com.kumar.jarvis

import android.content.Context
import android.util.Base64
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * End-to-end encryption for direct chats.
 *
 *  - Every account has an EC P-256 key pair on the phone. The private half never leaves the device and is stored
 *    encrypted with an Android Keystore key ([SecretStore]); only the public half is published to the server.
 *  - Two people derive the same secret with ECDH, then HKDF-SHA256 turns it into an AES-256-GCM key.
 *  - The server only relays "e2e1:" + base64(iv + ciphertext) and cannot read it.
 *  - The conversation id is authenticated as AAD, so a ciphertext cannot be replayed into another chat.
 *  - Peer keys are pinned on first use; a different key later blocks sending until the user accepts it.
 */
object E2ee {
    private const val PREFIX = "e2e1:"
    private val rng = SecureRandom()
    private val sessionKeys = ConcurrentHashMap<String, SecretKeySpec>()

    /** Stable account scope. A missing authenticated user ID must never fall back to a shared "legacy" key. */
    fun accountScope(ctx: Context): String {
        val prefs = Brain.prefs(ctx)
        val username = Auth.username(ctx).trim().lowercase()
        val accountId = prefs.getString("e2ee_account_id", "").orEmpty()
        val boundUsername = prefs.getString("e2ee_account_username", "").orEmpty().trim().lowercase()
        return when {
            accountId.isNotBlank() && boundUsername == username -> "uid_$accountId"
            username.isNotBlank() -> "user_$username"
            else -> "pending"
        }
    }

    private fun owner(ctx: Context): String =
        accountScope(ctx).also { check(it != "pending") { "Жду подтверждения ID аккаунта от сервера перед созданием E2EE-ключа." } }

    private fun privField(ctx: Context) = "e2ee_priv_" + owner(ctx)
    private fun pubPref(ctx: Context) = "e2ee_pub_" + owner(ctx)

    /**
     * Bind local E2EE material to the server-authenticated identity. Existing username-scoped
     * keys/pins are migrated once; one account's uid-scoped identity is never copied to another.
     */
    @Synchronized
    fun bindServerAccount(ctx: Context, userId: Long) {
        if (userId == 0L) return
        val prefs = Brain.prefs(ctx)
        val currentUsername = Auth.username(ctx).trim().lowercase()
        val oldOwner = accountScope(ctx)
        val newOwner = "uid_$userId"
        if (oldOwner != newOwner && !oldOwner.startsWith("uid_") && oldOwner != "pending") {
            val oldPrivate = SecretStore.get(ctx, "e2ee_priv_$oldOwner")
            val oldPublic = prefs.getString("e2ee_pub_$oldOwner", null).orEmpty()
            if (oldPrivate.isNotBlank() && oldPublic.isNotBlank() &&
                SecretStore.get(ctx, "e2ee_priv_$newOwner").isBlank()
            ) {
                if (SecretStore.put(ctx, oldPrivate, "e2ee_priv_$newOwner")) {
                    prefs.edit().putString("e2ee_pub_$newOwner", oldPublic).apply()
                }
            }
            val oldPinPrefix = "e2ee_pin_${oldOwner}_"
            val editor = prefs.edit()
            prefs.all.forEach { (key, value) ->
                if (key.startsWith(oldPinPrefix) && value is String) {
                    editor.putString("e2ee_pin_${newOwner}_${key.removePrefix(oldPinPrefix)}", value)
                }
            }
            editor.apply()
        }
        prefs.edit()
            .putString("e2ee_account_id", userId.toString())
            .putString("e2ee_account_username", currentUsername)
            .commit()
        sessionKeys.clear()
    }

    fun hasLocalIdentity(ctx: Context): Boolean = runCatching {
        Brain.prefs(ctx).getString(pubPref(ctx), null).orEmpty().isNotBlank() &&
            SecretStore.get(ctx, privField(ctx)).isNotBlank()
    }.getOrDefault(false)

    /** Returns the base64 public key of this account, creating the key pair on first use. */
    @Synchronized
    fun myPublicKey(ctx: Context): String {
        val prefs = Brain.prefs(ctx)
        val storedPub = prefs.getString(pubPref(ctx), null)
        if (storedPub != null && SecretStore.get(ctx, privField(ctx)).isNotBlank()) return storedPub
        val gen = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), rng) }
        val pair = gen.generateKeyPair()
        val privateValue = Base64.encodeToString(pair.private.encoded, Base64.NO_WRAP)
        check(SecretStore.put(ctx, privateValue, privField(ctx))) {
            "Не удалось сохранить приватный ключ в Android Keystore."
        }
        val pub = Base64.encodeToString(pair.public.encoded, Base64.NO_WRAP)
        if (!prefs.edit().putString(pubPref(ctx), pub).commit()) {
            SecretStore.put(ctx, "", privField(ctx))
            throw IllegalStateException("Не удалось сохранить публичный ключ.")
        }
        sessionKeys.clear()
        return pub
    }

    private fun myKeyPair(ctx: Context): KeyPair? {
        return try {
            // Decryption must never silently create a replacement identity on a new device.
            val pub = Brain.prefs(ctx).getString(pubPref(ctx), null) ?: return null
            val priv = SecretStore.get(ctx, privField(ctx))
            if (priv.isBlank()) return null
            val kf = KeyFactory.getInstance("EC")
            KeyPair(
                kf.generatePublic(X509EncodedKeySpec(Base64.decode(pub, Base64.NO_WRAP))),
                kf.generatePrivate(PKCS8EncodedKeySpec(Base64.decode(priv, Base64.NO_WRAP)))
            )
        } catch (_: Exception) { null }
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

    private fun sessionKey(ctx: Context, peerPubB64: String): SecretKeySpec? {
        val mine = myKeyPair(ctx) ?: return null
        val minePub = Base64.encodeToString(mine.public.encoded, Base64.NO_WRAP)
        val cacheId = owner(ctx) + ":" + minePub + ":" + peerPubB64
        sessionKeys[cacheId]?.let { return it }
        return try {
            val peerPub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.decode(peerPubB64, Base64.NO_WRAP)))
            val secret = KeyAgreement.getInstance("ECDH").apply { init(mine.private); doPhase(peerPub, true) }.generateSecret()
            val keys = listOf(mine.public.encoded, peerPub.encoded).sortedBy { Base64.encodeToString(it, Base64.NO_WRAP) }
            val salt = MessageDigest.getInstance("SHA-256").digest("kumar-e2ee-v1".toByteArray() + keys[0] + keys[1])
            val prk = hmac(salt, secret)
            SecretKeySpec(hmac(prk, "kumar-chat-key".toByteArray() + byteArrayOf(1)), "AES").also {
                if (sessionKeys.size > 64) sessionKeys.clear()
                sessionKeys[cacheId] = it
            }
        } catch (_: Exception) { null }
    }

    /** Encrypts [plaintext] for the chat [convId]. Returns null when the keys are unusable. */
    fun encrypt(ctx: Context, peerPubB64: String, convId: String, plaintext: String): String? {
        val key = sessionKey(ctx, peerPubB64) ?: return null
        return try {
            val iv = ByteArray(12).also { rng.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
                updateAAD(convId.toByteArray())
            }
            PREFIX + Base64.encodeToString(iv + cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        } catch (_: Exception) { null }
    }

    /** Decrypts a blob made by [encrypt]; null when it cannot be read (wrong key, tampering, other device). */
    fun decrypt(ctx: Context, peerPubB64: String, convId: String, blob: String): String? {
        if (!blob.startsWith(PREFIX)) return null
        val key = sessionKey(ctx, peerPubB64) ?: return null
        return try {
            val raw = Base64.decode(blob.removePrefix(PREFIX), Base64.NO_WRAP)
            if (raw.size < 13 + 16) return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, raw.copyOfRange(0, 12)))
                updateAAD(convId.toByteArray())
            }
            String(cipher.doFinal(raw.copyOfRange(12, raw.size)), Charsets.UTF_8)
        } catch (_: Exception) { null }
    }

    /**
     * Creates an account-portable backup of the existing identity key.
     * The server receives only AES-GCM ciphertext; the recovery phrase never leaves this device.
     * PBKDF2-HMAC-SHA256 with a random salt makes the backup independent of Android Keystore.
     */
    fun exportAccountBackup(ctx: Context, passphrase: CharArray): String? {
        if (passphrase.size < 10) return null
        return try {
            val pub = myPublicKey(ctx)
            val priv = SecretStore.get(ctx, privField(ctx))
            if (pub.isBlank() || priv.isBlank()) return null
            val plain = JSONObject().put("v", 1).put("public", pub).put("private", priv)
                .toString().toByteArray(Charsets.UTF_8)
            val salt = ByteArray(16).also { rng.nextBytes(it) }
            val iv = ByteArray(12).also { rng.nextBytes(it) }
            val key = backupKey(passphrase, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
                updateAAD("kumar-e2ee-account-backup-v1".toByteArray())
            }
            "e2b1:" + Base64.encodeToString(salt + iv + cipher.doFinal(plain), Base64.NO_WRAP)
        } catch (_: Exception) { null }
    }

    /** Restores the same account identity on a second device; wrong phrases fail closed. */
    fun importAccountBackup(ctx: Context, passphrase: CharArray, blob: String): Boolean {
        if (passphrase.size < 10 || !blob.startsWith("e2b1:")) return false
        return try {
            val raw = Base64.decode(blob.removePrefix("e2b1:"), Base64.NO_WRAP)
            if (raw.size < 16 + 12 + 16) return false
            val salt = raw.copyOfRange(0, 16)
            val iv = raw.copyOfRange(16, 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, backupKey(passphrase, salt), GCMParameterSpec(128, iv))
                updateAAD("kumar-e2ee-account-backup-v1".toByteArray())
            }
            val data = JSONObject(String(cipher.doFinal(raw.copyOfRange(28, raw.size)), Charsets.UTF_8))
            if (data.optInt("v") != 1) return false
            val pub = data.optString("public")
            val priv = data.optString("private")
            val kf = KeyFactory.getInstance("EC")
            val publicKey = kf.generatePublic(X509EncodedKeySpec(Base64.decode(pub, Base64.NO_WRAP)))
            val privateKey = kf.generatePrivate(PKCS8EncodedKeySpec(Base64.decode(priv, Base64.NO_WRAP)))
            if (publicKey.algorithm != "EC" || privateKey.algorithm != "EC") return false
            val agreement = KeyAgreement.getInstance("ECDH").apply {
                init(privateKey)
                doPhase(publicKey, true)
            }
            if (agreement.generateSecret().size != 32) return false
            if (!SecretStore.put(ctx, priv, privField(ctx))) return false
            Brain.prefs(ctx).edit().putString(pubPref(ctx), pub).commit()
        } catch (_: Exception) { false }
    }

    private fun backupKey(passphrase: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, 310_000, 256)
        return try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    /** 60-digit safety number identical on both phones; compare it in person or over another channel. */
    fun safetyNumber(ctx: Context, peerPubB64: String): String {
        val mine = myPublicKey(ctx)
        val sorted = listOf(mine, peerPubB64).sorted()
        val digest = MessageDigest.getInstance("SHA-256").digest((sorted[0] + "|" + sorted[1]).toByteArray())
        val digits = StringBuilder()
        for (i in 0 until 12) {
            val n = ((digest[i * 2].toInt() and 0xFF) shl 8 or (digest[i * 2 + 1].toInt() and 0xFF)) % 100000
            digits.append("%05d".format(n))
            if (i < 11) digits.append(if (i % 4 == 3) "\n" else " ")
        }
        return digits.toString()
    }

    /** Trust-on-first-use pin of a peer's key. */
    enum class Pin { NEW, SAME, CHANGED }

    fun checkPin(ctx: Context, peerId: Long, peerPubB64: String): Pin {
        val prefs = Brain.prefs(ctx)
        val name = "e2ee_pin_" + owner(ctx) + "_" + peerId
        val pinned = prefs.getString(name, null)
        return when {
            pinned == null -> { prefs.edit().putString(name, peerPubB64).apply(); Pin.NEW }
            pinned == peerPubB64 -> Pin.SAME
            else -> Pin.CHANGED
        }
    }

    fun acceptKey(ctx: Context, peerId: Long, peerPubB64: String) {
        Brain.prefs(ctx).edit().putString("e2ee_pin_" + owner(ctx) + "_" + peerId, peerPubB64).apply()
    }
}
