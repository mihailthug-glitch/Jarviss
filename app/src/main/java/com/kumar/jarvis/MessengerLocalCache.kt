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

    /** Partition cache by server + account without storing any auth token. */
    fun accountKey(context: Context): String {
        val server = (Brain.prefs(context).getString("url", Brain.DEFAULT_SERVER_URL)
            ?: Brain.DEFAULT_SERVER_URL).trim().trimEnd('/')
        val username = Auth.username(context).trim().lowercase()
        val raw = "$server|$username"
        val bytes = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    fun load(context: Context, accountKey: String, convId: String): JSONArray {
        val out = JSONArray()
        synchronized(lock) {
            val database = db(context).readableDatabase
            database.query(
                "messages", arrayOf("payload"),
                "account_key=? AND conv_id=?",
                arrayOf(accountKey, convId), null, null, "created ASC, rowid ASC"
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    try { out.put(JSONObject(cursor.getString(0))) } catch (_: Exception) { }
                }
            }
        }
        return out
    }

    fun merge(context: Context, accountKey: String, convId: String, messages: JSONArray) {
        if (convId.isBlank() || messages.length() == 0) return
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
                database.setTransactionSuccessful()
            } finally {
                database.endTransaction()
            }
        }
    }

    /** Most recent locally cached message ID, used for lightweight background sync. */
    fun latestMessageId(context: Context, accountKey: String, convId: String): String {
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
        synchronized(lock) {
            db(context).writableDatabase.delete("messages", "account_key=?", arrayOf(accountKey))
            db(context).writableDatabase.delete("cache_state", "account_key=?", arrayOf(accountKey))
        }
    }
}
