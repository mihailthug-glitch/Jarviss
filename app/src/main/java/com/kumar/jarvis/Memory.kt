package com.kumar.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Память Jarviss: факты о хозяине и последние реплики. Хранится только на телефоне, на сервер уходит краткая выжимка вместе с запросом. */
object Memory {
    private const val MAX_FACTS = 60
    private const val MAX_TURNS = 8
    private val lock = Any()
    private val secret = Regex("(парол|pin|пин-код|cvv|\\b\\d{12,}\\b|номер карт|паспорт)", RegexOption.IGNORE_CASE)

    private fun file(ctx: Context) = File(ctx.filesDir, "memory.json")

    private fun load(ctx: Context): JSONObject = try {
        JSONObject(file(ctx).readText())
    } catch (_: Exception) { JSONObject().put("facts", JSONArray()).put("turns", JSONArray()) }

    private fun save(ctx: Context, o: JSONObject) { try { file(ctx).writeText(o.toString()) } catch (_: Exception) { } }

    fun facts(ctx: Context): List<String> = synchronized(lock) {
        val a = load(ctx).optJSONArray("facts") ?: JSONArray()
        (0 until a.length()).map { a.optString(it) }
    }

    fun addFact(ctx: Context, fact: String): Boolean = synchronized(lock) {
        val f = fact.trim().trim('.', ' ').take(200)
        if (f.length < 3 || secret.containsMatchIn(f)) return false
        val o = load(ctx)
        val a = o.optJSONArray("facts") ?: JSONArray()
        for (i in 0 until a.length()) if (a.optString(i).equals(f, ignoreCase = true)) return true
        val list = (0 until a.length()).map { a.optString(it) }.toMutableList()
        list.add(f)
        while (list.size > MAX_FACTS) list.removeAt(0)
        o.put("facts", JSONArray(list)); save(ctx, o)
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
        if (user.isBlank() || answer.isBlank()) return@synchronized
        val o = load(ctx)
        val a = o.optJSONArray("turns") ?: JSONArray()
        val list = (0 until a.length()).map { a.optJSONArray(it) }.filterNotNull().toMutableList()
        list.add(JSONArray().put(user.take(160)).put(answer.take(220)))
        while (list.size > MAX_TURNS) list.removeAt(0)
        o.put("turns", JSONArray(list)); save(ctx, o)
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
