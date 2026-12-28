package com.kumar.jarvis

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Private on-device mirror of messages already received from the Kumar server.
 * The server remains authoritative; this database only accelerates opening and
 * keeps previously downloaded history readable while offline.
 */
object MessengerLocalCache {
    private const val DB_NAME = "kumar_messenger_cache.db"
    private const val DB_VERSION = 2
    private const val MAX_ACCOUNT_ROWS = 16_000L
    private const val MAX_ACCOUNT_BYTES = 48L * 1024L * 1024L
    private const val EVICTION_BATCH_ROWS = 1_000

    private class Helper(context: Context) : SQLiteOpenHelper(
        context.applicationContext, DB_NAME, null, DB_VERSION
    ) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE messages (
                    account_key TEXT NOT NULL,
                    conv_id TEXT NOT NULL,
                    message_id TEXT NOT NULL,
                    created REAL NOT NULL DEFAULT 0,
                    payload TEXT NOT NULL,
                    PRIMARY KEY(account_key, conv_id, message_id)
                )"""
            )
            db.execSQL("CREATE INDEX messages_order ON messages(account_key, conv_id, created)")
            db.execSQL(
                """CREATE TABLE cache_state (
                    account_key TEXT NOT NULL,
                    conv_id TEXT NOT NULL,
                    history_complete INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(account_key, conv_id)
                )"""
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS cache_state (
                        account_key TEXT NOT NULL,
                        conv_id TEXT NOT NULL,
                        history_complete INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(account_key, conv_id)
                    )"""
                )
            }
        }
    }

    private val lock = Any()
    @Volatile private var helper: Helper? = null

    private fun db(context: Context): Helper = helper ?: synchronized(lock) {
        helper ?: Helper(context).also { helper = it }
    }

    /** Partition cache by server + authenticated account without storing auth tokens. */
    private fun scopedAccountKey(context: Context, identity: String): String {
        val server = (Brain.prefs(context).getString("url", Brain.DEFAULT_SERVER_URL)
            ?: Brain.DEFAULT_SERVER_URL).trim().trimEnd('/')
        // Before the backend confirms a numeric account ID, preserve the pre-E2EE
        // username-based cache key so existing offline messages remain available.
        val stableIdentity = if (identity.startsWith("user_")) identity.removePrefix("user_") else identity
        val raw = "$server|$stableIdentity"
        val bytes = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    fun accountKey(context: Context): String {
        val identity = E2ee.accountScope(context)
        if (identity == "pending") return ""
        return scopedAccountKey(context, identity)
    }

    /**
     * Re-key an existing username-scoped cache after the server authenticates the
     * account ID. Message IDs already present in the destination win on conflicts.
     */
    fun migrateAccountIdentity(context: Context, oldIdentity: String, newIdentity: String) {
        if (!oldIdentity.startsWith("user_") || !newIdentity.startsWith("uid_") || oldIdentity == newIdentity) return
        val oldKey = scopedAccountKey(context, oldIdentity)
        val newKey = scopedAccountKey(context, newIdentity)
        if (oldKey.isBlank() || newKey.isBlank() || oldKey == newKey) return
        synchronized(lock) {
            val database = db(context).writableDatabase
            database.beginTransaction()
            try {
                database.execSQL(
                    """INSERT OR IGNORE INTO messages(account_key, conv_id, message_id, created, payload)
                       SELECT ?, conv_id, message_id, created, payload FROM messages WHERE account_key=?""",
                    arrayOf(newKey, oldKey)
                )
                database.execSQL(
                    """INSERT OR IGNORE INTO cache_state(account_key, conv_id, history_complete)
                       SELECT ?, conv_id, history_complete FROM cache_state WHERE account_key=?""",
                    arrayOf(newKey, oldKey)
                )
                database.delete("messages", "account_key=?", arrayOf(oldKey))
                database.delete("cache_state", "account_key=?", arrayOf(oldKey))
                trimAccountCache(database, newKey)
                database.setTransactionSuccessful()
            } finally {
                database.endTransaction()
            }
        }
    }

    fun load(context: Context, accountKey: String, convId: String): JSONArray {
        val out = JSONArray()
        if (accountKey.isBlank()) return out
        synchronized(lock) {
            val database = db(context).readableDatabase
            val recent = mutableListOf<JSONObject>()
            database.query(
                "messages", arrayOf("payload"),
                "account_key=? AND conv_id=?",
                arrayOf(accountKey, convId), null, null, "created DESC, rowid DESC", "60"
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    try { recent.add(JSONObject(cursor.getString(0))) } catch (_: Exception) { }
                }
            }
            recent.asReversed().forEach { out.put(it) }
        }
        return out
    }

    /** Bounded local-only search over text-sized payloads, newest first. */
    fun searchCandidates(context: Context, accountKey: String, convId: String): List<JSONObject> {
        if (accountKey.isBlank() || convId.isBlank()) return emptyList()
        return synchronized(lock) {
            val result = ArrayList<JSONObject>()
            var bytes = 0L
            db(context).readableDatabase.query(
                "messages", arrayOf("payload"),
                "account_key=? AND conv_id=? AND length(CAST(payload AS BLOB)) <= 65536",
                arrayOf(accountKey, convId), null, null, "created DESC, rowid DESC", "1200"
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val raw = cursor.getString(0)
                    bytes += raw.length * 2L
                    if (bytes > 8L * 1024 * 1024) break
                    runCatching { JSONObject(raw) }.getOrNull()?.let { result.add(it) }
                }
            }
            result
        }
    }

    /** Fetch a small cached window around a known ID without contacting the server. */
    fun around(context: Context, accountKey: String, convId: String, messageId: String): JSONArray {
        val out = JSONArray()
        if (accountKey.isBlank() || convId.isBlank() || messageId.isBlank()) return out
        synchronized(lock) {
            val database = db(context).readableDatabase
            val stamp = database.query("messages", arrayOf("created"),
                "account_key=? AND conv_id=? AND message_id=?",
                arrayOf(accountKey, convId, messageId), null, null, null, "1").use {
                if (it.moveToFirst()) it.getDouble(0) else return out
            }
            val items = LinkedHashMap<String, JSONObject>()
            // Include the exact target even when many messages share a timestamp.
            database.query("messages", arrayOf("payload"),
                "account_key=? AND conv_id=? AND message_id=?",
                arrayOf(accountKey, convId, messageId), null, null, null, "1").use {
                if (it.moveToFirst()) runCatching { JSONObject(it.getString(0)) }.getOrNull()
                    ?.let { m -> items[messageId] = m }
            }
            for ((op, order) in listOf("<=" to "DESC", ">=" to "ASC")) {
                database.query("messages", arrayOf("payload"),
                    "account_key=? AND conv_id=? AND created $op ?",
                    arrayOf(accountKey, convId, stamp.toString()), null, null,
                    "created $order, rowid $order", "30").use { cursor ->
                    while (cursor.moveToNext()) runCatching { JSONObject(cursor.getString(0)) }.getOrNull()
                        ?.let { m -> items[m.optString("id")] = m }
                }
            }
            items.values.sortedBy { it.optDouble("created", 0.0) }.forEach { out.put(it) }
        }
        return out
    }

    fun merge(context: Context, accountKey: String, convId: String, messages: JSONArray) {
        if (accountKey.isBlank() || convId.isBlank() || messages.length() == 0) return
        synchronized(lock) {
            val database = db(context).writableDatabase
            database.beginTransaction()
            try {
                for (i in 0 until messages.length()) {
                    val message = messages.optJSONObject(i) ?: continue
                    val id = message.optString("id")
                    if (id.isBlank()) continue
                    val values = ContentValues().apply {
                        put("account_key", accountKey)
                        put("conv_id", convId)
                        put("message_id", id)
                        put("created", message.optDouble("created", 0.0))
                        put("payload", message.toString())
                    }
                    database.insertWithOnConflict("messages", null, values, SQLiteDatabase.CONFLICT_REPLACE)
                }
                trimAccountCache(database, accountKey)
                database.setTransactionSuccessful()
            } finally {
                database.endTransaction()
            }
        }
    }


    /**
     * Bound the account-scoped mirror so old media/history cannot grow without limit.
     * Any conversation that loses old rows is marked incomplete and can be backfilled
     * from the authoritative server when the user opens it again.
     */
    private fun trimAccountCache(database: SQLiteDatabase, accountKey: String) {
        while (true) {
            var rowCount = 0L
            var payloadBytes = 0L
            database.rawQuery(
                "SELECT COUNT(*), COALESCE(SUM(LENGTH(CAST(payload AS BLOB))),0) FROM messages WHERE account_key=?",
                arrayOf(accountKey)
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    rowCount = cursor.getLong(0)
                    payloadBytes = cursor.getLong(1)
                }
            }
            if (rowCount <= MAX_ACCOUNT_ROWS && payloadBytes <= MAX_ACCOUNT_BYTES) return

            val affectedConversations = linkedSetOf<String>()
            database.rawQuery(
                "SELECT DISTINCT conv_id FROM (SELECT conv_id FROM messages WHERE account_key=? ORDER BY created ASC, rowid ASC LIMIT $EVICTION_BATCH_ROWS)",
                arrayOf(accountKey)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.takeIf { it.isNotBlank() }?.let(affectedConversations::add)
                }
            }
            if (affectedConversations.isEmpty()) return

            database.delete(
                "messages",
                "rowid IN (SELECT rowid FROM messages WHERE account_key=? ORDER BY created ASC, rowid ASC LIMIT $EVICTION_BATCH_ROWS)",
                arrayOf(accountKey)
            )
            for (conversationId in affectedConversations) {
                val state = ContentValues().apply {
                    put("account_key", accountKey)
                    put("conv_id", conversationId)
                    put("history_complete", 0)
                }
                database.insertWithOnConflict(
                    "cache_state", null, state, SQLiteDatabase.CONFLICT_REPLACE
                )
            }
        }
    }

    /** Most recent locally cached message ID, used for lightweight background sync. */
    fun latestMessageId(context: Context, accountKey: String, convId: String): String {
        if (accountKey.isBlank()) return ""
        synchronized(lock) {
            db(context).readableDatabase.query(
                "messages", arrayOf("message_id"),
                "account_key=? AND conv_id=?", arrayOf(accountKey, convId),
                null, null, "created DESC, rowid DESC", "1"
            ).use { cursor ->
                return if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else ""
            }
        }
    }

    /** Oldest locally cached message ID, used to resume complete-history preloading. */
    fun oldestMessageId(context: Context, accountKey: String, convId: String): String {
        if (accountKey.isBlank()) return ""
        synchronized(lock) {
            db(context).readableDatabase.query(
                "messages", arrayOf("message_id"),
                "account_key=? AND conv_id=?", arrayOf(accountKey, convId),
                null, null, "created ASC, rowid ASC", "1"
            ).use { cursor ->
                return if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else ""
            }
        }
    }

    fun isHistoryComplete(context: Context, accountKey: String, convId: String): Boolean {
        if (accountKey.isBlank()) return false
        synchronized(lock) {
            db(context).readableDatabase.query(
                "cache_state", arrayOf("history_complete"),
                "account_key=? AND conv_id=?", arrayOf(accountKey, convId),
                null, null, null
            ).use { cursor ->
                return cursor.moveToFirst() && cursor.getInt(0) == 1
            }
        }
    }

    fun markHistoryComplete(context: Context, accountKey: String, convId: String) {
        if (accountKey.isBlank()) return
        synchronized(lock) {
            val values = ContentValues().apply {
                put("account_key", accountKey)
                put("conv_id", convId)
                put("history_complete", 1)
            }
            db(context).writableDatabase.insertWithOnConflict(
                "cache_state", null, values, SQLiteDatabase.CONFLICT_REPLACE
            )
        }
    }

    fun clearAccount(context: Context, accountKey: String) {
        if (accountKey.isBlank()) return
        synchronized(lock) {
            db(context).writableDatabase.delete("messages", "account_key=?", arrayOf(accountKey))
            db(context).writableDatabase.delete("cache_state", "account_key=?", arrayOf(accountKey))
        }
    }
}
