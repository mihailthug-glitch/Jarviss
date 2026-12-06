package com.kumar.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Локальная память Jarviss. Всё содержимое шифруется Android Keystore. */
object Memory {
    private const val MAX_FACTS = 80
    private const val MAX_TURNS = 10
    private const val MAX_PROJECTS = 20
    private const val MAX_EPISODES = 60
    private const val MAX_KNOWLEDGE = 80
    private const val MAX_TASKS = 40
    private const val ENCRYPTED_FIELD = "memory_encrypted"
    private const val CONTEXT_LIMIT = 2400
    private val lock = Any()

    // Defense in depth: sensitive details never enter long-term memory or server context.
    private val sensitive = Regex(
        "(парол|password|pin|пин-код|cvv|cvc|\\b\\d{12,}\\b|номер карт|паспорт|pesel|iban|\\b\\d{26,}\\b|" +
            "диагноз|болезн|лекарств|таблет|медицин|здоровь|аллерг|депресс|анализ кров|номер документ|" +
            "домашн.{0,12}адрес|адрес прожив|код доступа|одноразов.{0,12}код|секретн.{0,12}ключ)",
        RegexOption.IGNORE_CASE
    )

    private val arrayKeys = listOf("facts", "turns", "projects", "episodes", "knowledge", "tasks")

    private fun file(ctx: Context) = File(ctx.filesDir, "memory.json")

    private fun empty(): JSONObject {
        val value = JSONObject()
        arrayKeys.forEach { value.put(it, JSONArray()) }
        return value
    }

    private fun parse(raw: String): JSONObject = try {
        JSONObject(raw).also { value ->
            arrayKeys.forEach { if (value.optJSONArray(it) == null) value.put(it, JSONArray()) }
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

    private fun save(ctx: Context, value: JSONObject) {
        try {
            SecretStore.put(ctx, value.toString(), ENCRYPTED_FIELD)
            file(ctx).delete()
        } catch (_: Exception) {
            // Do not fall back to plaintext storage if Keystore is unavailable.
        }
    }

    private fun isSensitive(value: String): Boolean = sensitive.containsMatchIn(value)

    private fun clean(value: String, max: Int): String =
        value.trim().replace(Regex("\\s+"), " ").take(max)

    private fun objectText(value: JSONObject, vararg fields: String): String =
        fields.map { value.optString(it) }.filter { it.isNotBlank() }.joinToString(" ")

    private fun addObject(
        ctx: Context,
        key: String,
        maxItems: Int,
        values: JSONObject,
        identityField: String? = null,
    ): Boolean = synchronized(lock) {
        val searchable = values.toString()
        if (isSensitive(searchable)) return@synchronized false
        val value = load(ctx)
        val array = value.optJSONArray(key) ?: JSONArray()
        val items = (0 until array.length()).mapNotNull { array.optJSONObject(it) }.toMutableList()
        val identity = identityField?.let { values.optString(it).trim().lowercase() }
        val existing = if (identity.isNullOrBlank()) -1 else items.indexOfFirst {
            it.optString(identityField).trim().lowercase() == identity
        }
        if (existing >= 0) items[existing] = values else items.add(values)
        while (items.size > maxItems) items.removeAt(0)
        value.put(key, JSONArray(items))
        save(ctx, value)
        true
    }

    fun facts(ctx: Context): List<String> = synchronized(lock) {
        val array = load(ctx).optJSONArray("facts") ?: JSONArray()
        (0 until array.length()).map { array.optString(it) }
    }

    fun addFact(ctx: Context, fact: String): Boolean = synchronized(lock) {
        val cleaned = clean(fact.trim('.', ' '), 200)
        if (cleaned.length < 3 || isSensitive(cleaned)) return false
        val value = load(ctx)
        val array = value.optJSONArray("facts") ?: JSONArray()
        val items = (0 until array.length()).map { array.optString(it) }.toMutableList()
        if (items.any { it.equals(cleaned, ignoreCase = true) }) return true
        items.add(cleaned)
        while (items.size > MAX_FACTS) items.removeAt(0)
        value.put("facts", JSONArray(items))
        save(ctx, value)
        true
    }

    /** Сохраняет сводку проекта локально; повторное имя обновляет существующую запись. */
    fun addProject(ctx: Context, name: String, summary: String, status: String = "active"): Boolean {
        val cleanName = clean(name, 80)
        val cleanSummary = clean(summary, 700)
        val cleanStatus = clean(status, 40)
        if (cleanName.length < 2 || cleanSummary.length < 3 || isSensitive("$cleanName $cleanSummary $cleanStatus")) return false
        return addObject(
            ctx, "projects", MAX_PROJECTS,
            JSONObject()
                .put("name", cleanName)
                .put("summary", cleanSummary)
                .put("status", cleanStatus)
                .put("updated_at", System.currentTimeMillis()),
            "name",
        )
    }

    /** Записывает важное событие, не сохраняя секретные или чувствительные подробности. */
    fun addEpisode(ctx: Context, title: String, detail: String): Boolean {
        val cleanTitle = clean(title, 100)
        val cleanDetail = clean(detail, 600)
        if (cleanTitle.length < 2 || cleanDetail.length < 3) return false
        return addObject(
            ctx, "episodes", MAX_EPISODES,
            JSONObject()
                .put("title", cleanTitle)
                .put("detail", cleanDetail)
                .put("created_at", System.currentTimeMillis()),
        )
    }

    /** Сохраняет проверенное знание или инструкцию для последующего поиска. */
    fun addKnowledge(ctx: Context, topic: String, content: String): Boolean {
        val cleanTopic = clean(topic, 100)
        val cleanContent = clean(content, 900)
        if (cleanTopic.length < 2 || cleanContent.length < 3) return false
        return addObject(
            ctx, "knowledge", MAX_KNOWLEDGE,
            JSONObject()
                .put("topic", cleanTopic)
                .put("content", cleanContent)
                .put("updated_at", System.currentTimeMillis()),
            "topic",
        )
    }

    /** Сохраняет результат задачи для восстановления незавершённой работы. */
    fun recordTask(ctx: Context, task: String, status: String, result: String): Boolean {
        val cleanTask = clean(task, 180)
        val cleanStatus = clean(status, 32)
        val cleanResult = clean(result, 500)
        if (cleanTask.length < 3 || cleanStatus.isBlank() || isSensitive("$cleanTask $cleanStatus $cleanResult")) return false
        return addObject(
            ctx, "tasks", MAX_TASKS,
            JSONObject()
                .put("task", cleanTask)
                .put("status", cleanStatus)
                .put("result", cleanResult)
                .put("updated_at", System.currentTimeMillis()),
        )
    }

    /** Локальный поиск по смысловым словам и совпадениям. Не использует платные embeddings/API. */
    fun search(ctx: Context, query: String, limit: Int = 8): List<String> = synchronized(lock) {
        val terms = query.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 2 }.distinct().take(12)
        if (terms.isEmpty()) return emptyList()
        val value = load(ctx)
        val candidates = mutableListOf<Pair<Int, String>>()

        fun score(text: String): Int {
            val normalized = text.lowercase()
            val exact = if (normalized.contains(query.trim().lowercase())) 3 else 0
            return exact + terms.count { normalized.contains(it) } * 2
        }

        fun add(text: String, prefix: String) {
            if (text.isBlank() || isSensitive(text)) return
            val points = score(text)
            if (points > 0) candidates.add(points to "$prefix: $text")
        }

        val facts = value.optJSONArray("facts") ?: JSONArray()
        for (i in 0 until facts.length()) add(facts.optString(i), "Факт")
        val projects = value.optJSONArray("projects") ?: JSONArray()
        for (i in 0 until projects.length()) {
            val item = projects.optJSONObject(i) ?: continue
            add(objectText(item, "name", "summary", "status"), "Проект")
        }
        val episodes = value.optJSONArray("episodes") ?: JSONArray()
        for (i in 0 until episodes.length()) {
            val item = episodes.optJSONObject(i) ?: continue
            add(objectText(item, "title", "detail"), "Событие")
        }
        val knowledge = value.optJSONArray("knowledge") ?: JSONArray()
        for (i in 0 until knowledge.length()) {
            val item = knowledge.optJSONObject(i) ?: continue
            add(objectText(item, "topic", "content"), "Знание")
        }
        val tasks = value.optJSONArray("tasks") ?: JSONArray()
        for (i in 0 until tasks.length()) {
            val item = tasks.optJSONObject(i) ?: continue
            add(objectText(item, "task", "status", "result"), "Задача")
        }
        candidates.sortedByDescending { it.first }.take(limit.coerceIn(1, 20)).map { it.second.take(320) }
    }

    /** Удаляет совпадающие записи во всех разделах; пустой запрос или «всё» очищает всю память. */
    fun forget(ctx: Context, query: String): Int = synchronized(lock) {
        val value = load(ctx)
        val q = query.trim().lowercase()
        var removed = 0
        if (q.isEmpty() || q == "всё" || q == "все") {
            arrayKeys.forEach { key ->
                val array = value.optJSONArray(key) ?: JSONArray()
                removed += array.length()
                value.put(key, JSONArray())
            }
            save(ctx, value)
            return removed
        }

        fun filterStrings(key: String) {
            val array = value.optJSONArray(key) ?: JSONArray()
            val keep = (0 until array.length()).map { array.optString(it) }.filterNot {
                if (it.lowercase().contains(q)) { removed++; true } else false
            }
            value.put(key, JSONArray(keep))
        }

        fun filterObjects(key: String, fields: Array<String>) {
            val array = value.optJSONArray(key) ?: JSONArray()
            val keep = mutableListOf<JSONObject>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val text = objectText(item, *fields)
                if (text.lowercase().contains(q)) removed++ else keep.add(item)
            }
            value.put(key, JSONArray(keep))
        }

        filterStrings("facts")
        val turns = value.optJSONArray("turns") ?: JSONArray()
        val keepTurns = JSONArray()
        for (i in 0 until turns.length()) {
            val turn = turns.optJSONArray(i) ?: continue
            val combined = turn.optString(0) + " " + turn.optString(1)
            if (combined.lowercase().contains(q)) removed++ else keepTurns.put(turn)
        }
        value.put("turns", keepTurns)
        filterObjects("projects", arrayOf("name", "summary", "status"))
        filterObjects("episodes", arrayOf("title", "detail"))
        filterObjects("knowledge", arrayOf("topic", "content"))
        filterObjects("tasks", arrayOf("task", "status", "result"))
        save(ctx, value)
        removed
    }

    fun addTurn(ctx: Context, user: String, answer: String) = synchronized(lock) {
        if (user.isBlank() || answer.isBlank() || isSensitive(user) || isSensitive(answer)) return@synchronized
        val value = load(ctx)
        val array = value.optJSONArray("turns") ?: JSONArray()
        val items = (0 until array.length()).mapNotNull { array.optJSONArray(it) }.toMutableList()
        items.add(JSONArray().put(user.take(160)).put(answer.take(220)))
        while (items.size > MAX_TURNS) items.removeAt(0)
        value.put("turns", JSONArray(items))
        save(ctx, value)
    }

    /** Собирает релевантную память для запроса, сохраняя лимит контекста и приватность. */
    fun context(ctx: Context, query: String = ""): String = synchronized(lock) {
        val value = load(ctx)
        val builder = StringBuilder()
        val relevant = if (query.isBlank()) emptyList() else search(ctx, query, 6)
        if (relevant.isNotEmpty()) {
            builder.append("Релевантная память (локальный поиск):\n")
            relevant.forEach { builder.append("- ").append(it).append('\n') }
        } else {
            val facts = value.optJSONArray("facts") ?: JSONArray()
            if (facts.length() > 0) {
                builder.append("Факты:\n")
                for (i in maxOf(0, facts.length() - 8) until facts.length()) {
                    builder.append("- ").append(facts.optString(i)).append('\n')
                }
            }
            val projects = value.optJSONArray("projects") ?: JSONArray()
            if (projects.length() > 0) {
                builder.append("Проекты:\n")
                for (i in maxOf(0, projects.length() - 4) until projects.length()) {
                    val item = projects.optJSONObject(i) ?: continue
                    builder.append("- ").append(item.optString("name")).append(": ")
                        .append(item.optString("summary")).append(" [")
                        .append(item.optString("status")).append("]\n")
                }
            }
        }
        val turns = value.optJSONArray("turns") ?: JSONArray()
        if (turns.length() > 0) {
            builder.append("Недавний разговор:\n")
            for (i in maxOf(0, turns.length() - 4) until turns.length()) {
                val turn = turns.optJSONArray(i) ?: continue
                builder.append("Хозяин: ").append(turn.optString(0))
                    .append("\nКумар: ").append(turn.optString(1)).append('\n')
            }
        }
        builder.toString().takeLast(CONTEXT_LIMIT)
    }
}
