package com.kumar.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Локальная память Jarviss. Содержимое шифруется Android Keystore перед сохранением. */
object Memory {
    private const val MAX_FACTS = 60
    private const val MAX_TURNS = 8
    private const val ENCRYPTED_FIELD = "memory_encrypted"
    private val lock = Any()

    // Defense in depth: these patterns prevent sensitive details from entering long-term memory
    // and recent-turn context that is sent to the assistant server.
    private val sensitive = Regex(
        "(парол|pin|пин-код|cvv|cvc|\\b\\d{12,}\\b|номер карт|паспорт|pesel|iban|\\b\\d{26,}\\b|" +
            "диагноз|болезн|лекарств|таблет|медицин|здоровь|аллерг|депресс|анализ кров|номер документ|" +
            "домашн.{0,12}адрес|адрес прожив|код доступа|одноразов.{0,12}код|секретн.{0,12}ключ)",
        RegexOption.IGNORE_CASE
    )

    private fun file(ctx: Context) = File(ctx.filesDir, "memory.json")
    private fun empty() = JSONObject().put("facts", JSONArray()).put("turns", JSONArray())

    private fun parse(raw: String): JSONObject = try {
        JSONObject(raw).let { value ->
            if (!value.has("facts")) value.put("facts", JSONArray())
            if (!value.has("turns")) value.put("turns", JSONArray())
            value
        }
    } catch (_: Exception) {
        empty()
    }

    private fun load(ctx: Context): JSONObject {
        val encrypted = SecretStore.get(ctx, ENCRYPTED_FIELD)
        if (encrypted.isNotBlank()) return parse(encrypted)

        // One-time migration from the old plaintext file. Never write plaintext again.
        val legacy = file(ctx)
        if (!legacy.exists()) return empty()
        return try {
            val value = parse(legacy.readText())
            val facts = value.optJSONArray("facts") ?: JSONArray()
            val safeFacts = (0 until facts.length()).map { facts.optString(it) }
                .filter { it.length in 3..200 && !isSensitive(it) }
            val turns = value.optJSONArray("turns") ?: JSONArray()
            val safeTurns = JSONArray()
            for (i in 0 until turns.length()) {
                val turn = turns.optJSONArray(i) ?: continue
                val user = turn.optString(0)
                val answer = turn.optString(1)
                if (user.isNotBlank() && answer.isNotBlank() && !isSensitive(user) && !isSensitive(answer)) {
                    safeTurns.put(JSONArray().put(user.take(160)).put(answer.take(220)))
                }
            }
            value.put("facts", JSONArray(safeFacts.takeLast(MAX_FACTS)))
            value.put("turns", JSONArray((0 until safeTurns.length()).map { safeTurns.getJSONArray(it) }.takeLast(MAX_TURNS)))
            SecretStore.put(ctx, value.toString(), ENCRYPTED_FIELD)
            legacy.delete()
            value
        } catch (_: Exception) {
            // Fail closed: if Keystore encryption is unavailable, do not keep plaintext memory.
            legacy.delete()
            empty()
        }
    }

    private fun save(ctx: Context, o: JSONObject) {
        try {
            SecretStore.put(ctx, o.toString(), ENCRYPTED_FIELD)
            file(ctx).delete()
        } catch (_: Exception) {
            // Do not fall back to plaintext storage if Keystore is unavailable.
        }
    }

    private fun isSensitive(value: String): Boolean = sensitive.containsMatchIn(value)

    fun facts(ctx: Context): List<String> = synchronized(lock) {
        val a = load(ctx).optJSONArray("facts") ?: JSONArray()
        (0 until a.length()).map { a.optString(it) }
    }

    fun addFact(ctx: Context, fact: String): Boolean = synchronized(lock) {
        val f = fact.trim().trim('.', ' ').take(200)
        if (f.length < 3 || isSensitive(f)) return false
        val o = load(ctx)
        val a = o.optJSONArray("facts") ?: JSONArray()
        for (i in 0 until a.length()) if (a.optString(i).equals(f, ignoreCase = true)) return true
        val list = (0 until a.length()).map { a.optString(it) }.toMutableList()
        list.add(f)
        while (list.size > MAX_FACTS) list.removeAt(0)
        o.put("facts", JSONArray(list))
        save(ctx, o)
        true
    }

    /** Забыть факты, содержащие слово; пустой запрос или «всё» — очистить всё. Возвращает число удалённых. */
    fun forget(ctx: Context, query: String): Int = synchronized(lock) {
        val o = load(ctx)
        val a = o.optJSONArray("facts") ?: JSONArray()
        val all = (0 until a.length()).map { a.optString(it) }
        val q = query.trim().lowercase()
        val keep = if (q.isEmpty() || q == "всё" || q == "все") emptyList() else all.filterNot { it.lowercase().contains(q) }
        o.put("facts", JSONArray(keep))
        if (keep.isEmpty()) o.put("turns", JSONArray())
        save(ctx, o)
        all.size - keep.size
    }

    fun addTurn(ctx: Context, user: String, answer: String) = synchronized(lock) {
        if (user.isBlank() || answer.isBlank() || isSensitive(user) || isSensitive(answer)) return@synchronized
        val o = load(ctx)
        val a = o.optJSONArray("turns") ?: JSONArray()
        val list = (0 until a.length()).map { a.optJSONArray(it) }.filterNotNull().toMutableList()
        list.add(JSONArray().put(user.take(160)).put(answer.take(220)))
        while (list.size > MAX_TURNS) list.removeAt(0)
        o.put("turns", JSONArray(list))
        save(ctx, o)
    }

    /** Текст для сервера: факты + последние реплики (≈1500 символов). */
    fun context(ctx: Context): String = synchronized(lock) {
        val o = load(ctx)
        val sb = StringBuilder()
        val f = o.optJSONArray("facts") ?: JSONArray()
        if (f.length() > 0) {
            sb.append("Факты о хозяине:\n")
            for (i in 0 until f.length()) sb.append("- ").append(f.optString(i)).append('\n')
        }
        val t = o.optJSONArray("turns") ?: JSONArray()
        if (t.length() > 0) {
            sb.append("Недавний разговор:\n")
            for (i in 0 until t.length()) {
                val p = t.optJSONArray(i) ?: continue
                sb.append("Хозяин: ").append(p.optString(0)).append("\nКумар: ").append(p.optString(1)).append('\n')
            }
        }
        sb.toString().takeLast(1800)
    }
}
