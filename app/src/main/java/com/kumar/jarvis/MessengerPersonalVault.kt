package com.kumar.jarvis

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Device-private encrypted envelope. A copied file cannot be opened for another account. */
internal object PersonalVaultCodec {
    const val MAX_BYTES = 2 * 1024 * 1024
    private fun aad(scope: String) = "jarviss-personal-v1:$scope".toByteArray(Charsets.UTF_8)
    fun seal(key: SecretKey, scope: String, data: ByteArray): ByteArray {
        require(data.size <= MAX_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        require(cipher.iv.size == 12)
        cipher.updateAAD(aad(scope))
        return byteArrayOf(1) + cipher.iv + cipher.doFinal(data)
    }

    fun open(key: SecretKey, scope: String, data: ByteArray): ByteArray {
        require(data.size in 29..(MAX_BYTES + 29) && data[0] == 1.toByte())
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data.copyOfRange(1, 13)))
        cipher.updateAAD(aad(scope))
        return cipher.doFinal(data.copyOfRange(13, data.size))
    }
}

internal data class MessageMark(val conversationId: String, val messageId: String, val created: Double)

internal class MessageMarkShelf(private val capacity: Int = 300) {
    private val entries = ArrayList<MessageMark>()
    fun contains(cid: String, id: String) = entries.any { it.conversationId == cid && it.messageId == id }
    fun toggle(mark: MessageMark): Boolean {
        if (mark.conversationId.isBlank() || mark.messageId.isBlank()) return false
        if (contains(mark.conversationId, mark.messageId)) {
            remove(mark.conversationId, mark.messageId)
            return false
        }
        entries.add(0, mark)
        while (entries.size > capacity) entries.removeAt(entries.lastIndex)
        return true
    }
    fun remove(cid: String, id: String) { entries.removeAll { it.conversationId == cid && it.messageId == id } }
    fun list(cid: String? = null) = entries.filter { cid == null || it.conversationId == cid }
    fun clear() = entries.clear()
    fun export(): JSONArray = JSONArray().apply {
        entries.forEach { put(JSONObject().put("cid", it.conversationId).put("id", it.messageId).put("created", it.created)) }
    }
    fun restore(data: JSONArray) {
        clear()
        for (i in 0 until minOf(data.length(), capacity)) {
            val item = data.optJSONObject(i) ?: continue
            val cid = item.optString("cid")
            val id = item.optString("id")
            if (cid.isNotBlank() && id.isNotBlank() && !contains(cid, id))
                entries.add(MessageMark(cid, id, item.optDouble("created", 0.0)))
        }
    }
}

/**
 * One active account's personal data in memory; encrypted atomic snapshots in noBackupFilesDir.
 * UI methods run on the main thread. A single worker coalesces disk writes per account.
 * An unreadable vault is never silently replaced.
 */
internal object MessengerPersonalVault {
    val drafts = MessengerDraftShelf()
    val marks = MessageMarkShelf()
    private const val ALIAS = "jarviss_personal_vault_v1"
    private val handler = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadExecutor()
    private val gate = Any()
    private val pending = HashMap<String, String>()
    private val writing = HashSet<String>()
    private val failed = HashSet<String>()
    private var context: Context? = null
    private var account = ""
    private var dirty = false
    private var readable = true
    private var persistent = false
    private val delayed = Runnable { flush() }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build())
            generateKey()
        }
    }

    private fun path(ctx: Context, scope: String): AtomicFile {
        require(scope.matches(Regex("[a-f0-9]{64}")))
        val dir = File(ctx.noBackupFilesDir, "messenger_personal")
        if (!dir.exists()) check(dir.mkdirs() || dir.isDirectory)
        return AtomicFile(File(dir, "$scope.vault"))
    }

    fun bind(ctx: Context, scope: String, confirmedIdentity: Boolean) {
        if (scope == account && persistent == confirmedIdentity) return
        flush()
        context = ctx.applicationContext
        account = scope
        persistent = confirmedIdentity
        drafts.bind(scope)
        marks.clear()
        readable = true
        if (scope.isBlank() || !persistent) return
        try {
            val queued = synchronized(gate) { pending[scope] }
            val json = if (queued != null) JSONObject(queued) else {
                val file = path(ctx, scope)
                if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return
                require(file.baseFile.length() <= PersonalVaultCodec.MAX_BYTES + 29)
                val bytes = synchronized(gate) { PersonalVaultCodec.open(key(), scope, file.readFully()) }
                JSONObject(String(bytes, Charsets.UTF_8))
            }
            drafts.restore(scope, json.optJSONArray("drafts") ?: JSONArray())
            marks.restore(json.optJSONArray("marks") ?: JSONArray())
        } catch (_: Exception) {
            readable = false
        }
    }

    fun status(): String = when {
        account.isBlank() -> "Войди в аккаунт"
        !persistent -> "Ожидает подтверждения ID · только память"
        !readable -> "Хранилище недоступно · только память"
        synchronized(gate) { account in failed } -> "Ошибка сохранения · только память"
        else -> "На устройстве · AES-GCM"
    }

    fun clear(): Boolean {
        if (account.isBlank() || !readable) return false
        drafts.restore(account, JSONArray())
        marks.clear()
        changed()
        flush()
        return true
    }

    fun changed() {
        if (account.isBlank() || !persistent || !readable) return
        dirty = true
        handler.removeCallbacks(delayed)
        handler.postDelayed(delayed, 500)
    }

    fun flush() {
        handler.removeCallbacks(delayed)
        if (!dirty) return
        dirty = false
        val ctx = context ?: return
        val scope = account.takeIf { it.isNotBlank() && persistent && readable } ?: return
        val snapshot = JSONObject().put("drafts", drafts.export(scope)).put("marks", marks.export()).toString()
        synchronized(gate) {
            pending[scope] = snapshot
            if (!writing.add(scope)) return
        }
        writer.execute {
            while (true) {
                val latest = synchronized(gate) {
                    pending[scope] ?: run { writing.remove(scope); return@execute }
                }
                val success = runCatching {
                    val bytes = latest.toByteArray(Charsets.UTF_8)
                    val file = path(ctx, scope)
                    val encrypted = synchronized(gate) { PersonalVaultCodec.seal(key(), scope, bytes) }
                    val stream = file.startWrite()
                    try {
                        stream.write(encrypted)
                        file.finishWrite(stream)
                    } catch (e: Exception) {
                        file.failWrite(stream)
                        throw e
                    }
                }.isSuccess
                synchronized(gate) {
                    if (success) failed.remove(scope) else failed.add(scope)
                    if (pending[scope] == latest) {
                        pending.remove(scope)
                        writing.remove(scope)
                        return@execute
                    }
                }
            }
        }
    }
}
