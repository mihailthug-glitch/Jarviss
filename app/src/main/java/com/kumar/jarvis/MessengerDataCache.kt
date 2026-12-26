package com.kumar.jarvis

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Persistent, account-scoped cache for non-secret Messenger read responses.
 * Messages and their attachments remain in MessengerLocalCache. Auth and E2EE
 * private/backup material are deliberately excluded.
 */
object MessengerDataCache {
    private const val DB_NAME = "kumar_data_cache.db"
    private const val DB_VERSION = 1
    private const val MAX_ROWS = 320
    private const val MAX_BYTES = 12L * 1024L * 1024L
    private const val MAX_STALE_MS = 7L * 24L * 60L * 60L * 1000L

    private class Helper(context: Context) : SQLiteOpenHelper(
        context.applicationContext, DB_NAME, null, DB_VERSION
    ) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE api_cache (
                    account_key TEXT NOT NULL,
                    cache_key TEXT NOT NULL,
                    updated_at INTEGER NOT NULL,
                    payload TEXT NOT NULL,
                    PRIMARY KEY(account_key, cache_key)
                )"""
            )
            db.execSQL("CREATE INDEX api_cache_lru ON api_cache(account_key, updated_at)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    private val lock = Any()
    @Volatile private var helper: Helper? = null

    private fun db(context: Context): Helper = helper ?: synchronized(lock) {
        helper ?: Helper(context).also { helper = it }
    }

    /** Only ordinary read views are eligible. Never cache message pages or key material here. */
    private fun digest(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    fun keyFor(body: JSONObject): String? {
        if (!body.optBoolean("view")) return null
        val section = body.optString("section")
        if (section !in setOf("list", "profile", "members", "pinned", "conv", "relation", "users", "search")) return null
        return digest("messenger|" + body.toString())
    }

    /** Whitelist only immutable/read-only Market and wallet-history operations. */
    fun keyForAction(path: String, body: JSONObject): String? {
        val action = body.optString("action")
        val allowed = when (path) {
            "/jarviss/market" -> action in setOf("catalog", "inventory")
            "/jarviss/wallet" -> action == "history"
            "/jarvis/messenger/music" -> action == "library"
            else -> false
        }
        if (!allowed) return null
        return digest(path + "|" + body.toString())
    }

    fun get(context: Context, accountKey: String, cacheKey: String): JSONObject? {
        if (accountKey.isBlank()) return null
        synchronized(lock) {
            val database = db(context).readableDatabase
            database.query(
                "api_cache", arrayOf("updated_at", "payload"),
                "account_key=? AND cache_key=?", arrayOf(accountKey, cacheKey),
                null, null, null, "1"
            ).use { cursor ->
                if (!cursor.moveToFirst()) return null
                val age = System.currentTimeMillis() - cursor.getLong(0)
                if (age < 0L || age > MAX_STALE_MS) return null
                return try { JSONObject(cursor.getString(1)) } catch (_: Exception) { null }
            }
        }
    }

    fun put(context: Context, accountKey: String, cacheKey: String, payload: JSONObject) {
        if (accountKey.isBlank()) return
        val serialized = payload.toString()
        if (serialized.length > 4 * 1024 * 1024) return
        synchronized(lock) {
            val database = db(context).writableDatabase
            database.beginTransaction()
            try {
                val values = ContentValues().apply {
                    put("account_key", accountKey)
                    put("cache_key", cacheKey)
                    put("updated_at", System.currentTimeMillis())
                    put("payload", serialized)
                }
                database.insertWithOnConflict("api_cache", null, values, SQLiteDatabase.CONFLICT_REPLACE)

                while (true) {
                    var count = 0L
                    var bytes = 0L
                    database.rawQuery(
                        "SELECT COUNT(*), COALESCE(SUM(LENGTH(CAST(payload AS BLOB))),0) FROM api_cache WHERE account_key=?",
                        arrayOf(accountKey)
                    ).use { if (it.moveToFirst()) { count = it.getLong(0); bytes = it.getLong(1) } }
                    if (count <= MAX_ROWS && bytes <= MAX_BYTES) break
                    database.delete(
                        "api_cache",
                        "rowid=(SELECT rowid FROM api_cache WHERE account_key=? ORDER BY updated_at ASC LIMIT 1)",
                        arrayOf(accountKey)
                    )
                    if (count == 0L) break
                }
                database.setTransactionSuccessful()
            } finally {
                database.endTransaction()
            }
        }
    }

    fun clearAccount(context: Context, accountKey: String) {
        if (accountKey.isBlank()) return
        synchronized(lock) {
            db(context).writableDatabase.delete("api_cache", "account_key=?", arrayOf(accountKey))
        }
    }
}
