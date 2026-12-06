package com.kumar.jarvis

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object SecretStore {
    private const val ALIAS = "jarviss_token_v1"
    private const val FIELD = "token_encrypted"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build())
            generateKey()
        }
    }
    fun put(ctx: Context, value: String, field: String = FIELD): Boolean {
        return try {
            val p = ctx.getSharedPreferences("kumar", Context.MODE_PRIVATE)
            if (value.isBlank()) return p.edit().remove(field).remove("token").commit()
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
            val bytes = c.iv + c.doFinal(value.toByteArray(Charsets.UTF_8))
            p.edit().putString(field, Base64.encodeToString(bytes, Base64.NO_WRAP)).remove("token").commit()
        } catch (_: Exception) {
            false
        }
    }
    fun hasValue(ctx: Context, field: String = FIELD): Boolean =
        ctx.getSharedPreferences("kumar", Context.MODE_PRIVATE).contains(field)

    fun get(ctx: Context, field: String = FIELD): String {
        val p = ctx.getSharedPreferences("kumar", Context.MODE_PRIVATE)
        return try {
            // Include the preference read itself: a wrong stored value type can throw
            // ClassCastException before decryption even starts.
            val raw = p.getString(field, null) ?: return ""
            val b = Base64.decode(raw, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b.copyOfRange(0, 12)))
            String(c.doFinal(b.copyOfRange(12, b.size)), Charsets.UTF_8)
        } catch (_: Exception) { "" }
    }
}