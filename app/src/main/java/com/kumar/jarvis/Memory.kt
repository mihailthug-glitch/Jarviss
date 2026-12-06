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

    internal fun parseDocument(raw: String): JSONObject {
        val value = JSONObject(raw)
        arrayKeys.forEach { key ->
            if (value.has(key) && value.optJSONArray(key) == null) {
                throw IllegalStateException("Invalid memory section: $key")
            }
            if (!value.has(key)) value.put(key, JSONArray())
        }

        // Validate every row before accepting the document. Silently skipping a malformed
        // row during a later save could permanently erase otherwise recoverable memory.
        for (i in 0 until value.getJSONArray("facts").length()) {
            if (value.getJSONArray("facts").get(i) !is String) {
                throw IllegalStateException("Invalid memory fact at index $i")
            }
        }
        for (i in 0 until value.getJSONArray("turns").length()) {
            val turn = value.getJSONArray("turns").get(i) as? JSONArray
                ?: throw IllegalStateException("Invalid memory turn at index $i")
            if (turn.length() < 2 || turn.get(0) !is String || turn.get(1) !is String) {
                throw IllegalStateException("Invalid memory turn at index $i")
            }
        }
        val recordFields = mapOf(
            "projects" to setOf("name", "summary", "status"),
            "episodes" to setOf("title", "detail"),
            "knowledge" to setOf("topic", "content"),
            "tasks" to setOf("task", "status", "result"),
        )
        (arrayKeys - setOf("facts", "turns")).forEach { key ->
            val rows = value.getJSONArray(key)
            for (i in 0 until rows.length()) {
                val item = rows.get(i) as? JSONObject
                    ?: throw IllegalStateException("Invalid memory record in $key at index $i")
                recordFields[key].orEmpty().forEach { field ->
                    if (item.has(field) && item.get(field) !is String) {
                        throw IllegalStateException("Invalid $key.$field at index $i")
                    }
                }
                listOf("created_at", "updated_at").forEach { field ->
                    if (item.has(field) && item.get(field) !is Number) {
                        throw IllegalStateException("Invalid $key.$field at index $i")
                    }
                }
            }
        }
        return value
    }

    private fun parse(raw: String): JSONObject = parseDocument(raw)

    private fun load(ctx: Context): JSONObject {
        val encrypted = SecretStore.get(ctx, ENCRYPTED_FIELD)
        if (encrypted.isNotBlank()) {
            return try { parse(encrypted) } catch (_: Exception) { empty() }
        }
        // A present but unreadable encrypted value is corruption, not an empty first run.
        // Keep it intact and block writes until the user can recover or reset storage.
        if (SecretStore.hasValue(ctx, ENCRYPTED_FIELD)) return empty()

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

            // Preserve structured memory from older plaintext versions as well.
            fun migrateObjects(key: String, maxItems: Int, fields: Array<String>): JSONArray {
                val source = value.optJSONArray(key) ?: JSONArray()
                val safe = mutableListOf<JSONObject>()
                for (i in 0 until source.length()) {
                    val item = source.optJSONObject(i) ?: continue
                    val text = objectText(item, *fields)
                    if (text.isBlank() || isSensitive(text)) continue
                    val copy = JSONObject()
                    fields.forEach { field ->
                        val raw = item.optString(field)
                        if (raw.isNotBlank()) copy.put(field, clean(raw, when (field) {
                            "summary", "content" -> 900
                            "detail", "result" -> 600
                            "name", "topic", "title", "task" -> 180
                            else -> 40
                        }))
                    }
                    val updatedAt = item.optLong("updated_at")
                    val createdAt = item.optLong("created_at")
                    if (updatedAt > 0) copy.put("updated_at", updatedAt)
                    if (createdAt > 0) copy.put("created_at", createdAt)
                    if (copy.length() > 0) safe.add(copy)
                }
                return JSONArray(safe.takeLast(maxItems))
            }
            value.put("projects", migrateObjects("projects", MAX_PROJECTS, arrayOf("name", "summary", "status")))
            value.put("episodes", migrateObjects("episodes", MAX_EPISODES, arrayOf("title", "detail")))
            value.put("knowledge", migrateObjects("knowledge", MAX_KNOWLEDGE, arrayOf("topic", "content")))
            value.put("tasks", migrateObjects("tasks", MAX_TASKS, arrayOf("task", "status", "result")))

            if (!SecretStore.put(ctx, value.toString(), ENCRYPTED_FIELD)) {
                // Keep the legacy file for a later retry; never expose it as active memory.
                return empty()
            }
            legacy.delete()
            value
        } catch (_: Exception) {
            // Keep the source until encryption succeeds so a transient Keystore failure
            // cannot permanently erase the user's existing memory.
            empty()
        }
    }

    private fun save(ctx: Context, value: JSONObject): Boolean {
        return try {
            if (SecretStore.hasValue(ctx, ENCRYPTED_FIELD)) {
                val current = SecretStore.get(ctx, ENCRYPTED_FIELD)
                if (current.isBlank()) return false
                parse(current)
            }
            val persisted = SecretStore.put(ctx, value.toString(), ENCRYPTED_FIELD)
            if (persisted) file(ctx).delete()
            persisted
        } catch (_: Exception) {
            // Do not fall back to plaintext storage if Keystore is unavailable.
            false
        }
    }

    private fun isSensitive(value: String): Boolean = sensitive.containsMatchIn(value)

    private fun clean(value: String, max: Int): String =
        value.trim().replace(Regex("\\s+"), " ").take(max)

    internal fun normalizeMemoryText(text: String): String = text.trim().lowercase()
        .replace('ё', 'е')
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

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
        val identity = identityField?.let { normalizeMemoryText(values.optString(it)) }
        if (identityField != null && identity.isNullOrBlank()) return@synchronized false
        val value = load(ctx)
        val array = value.optJSONArray(key) ?: JSONArray()
        val items = (0 until array.length()).mapNotNull { array.optJSONObject(it) }.toMutableList()
        val existing = if (identity.isNullOrBlank()) -1 else items.indexOfFirst {
            normalizeMemoryText(it.optString(identityField)) == identity
        }
        if (existing >= 0) items[existing] = values else items.add(values)
        while (items.size > maxItems) items.removeAt(0)
        value.put(key, JSONArray(items))
        save(ctx, value)
    }

    fun facts(ctx: Context): List<String> = synchronized(lock) {
        val array = load(ctx).optJSONArray("facts") ?: JSONArray()
        (0 until array.length()).map { array.optString(it) }
    }

    fun addFact(ctx: Context, fact: String): Boolean = synchronized(lock) {
        val cleaned = clean(fact.trim('.', ' '), 200)
        if (cleaned.length < 3 || normalizeMemoryText(cleaned).isBlank() || isSensitive(cleaned)) return false
        val value = load(ctx)
        val array = value.optJSONArray("facts") ?: JSONArray()
        val items = (0 until array.length()).map { array.optString(it) }.toMutableList()
        if (items.any { normalizeMemoryText(it) == normalizeMemoryText(cleaned) }) return true
        items.add(cleaned)
        while (items.size > MAX_FACTS) items.removeAt(0)
        value.put("facts", JSONArray(items))
        save(ctx, value)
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
            "task",
        )
    }

    /** Локальный гибридный поиск: фраза, точные токены, префиксы и свежесть записи. */
    fun search(ctx: Context, query: String, limit: Int = 8): List<String> = synchronized(lock) {
        fun normalize(text: String): String = text.lowercase()
            .replace('ё', 'е')
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()

        val stopWords = setOf(
            "и", "в", "во", "на", "а", "но", "или", "что", "это", "как", "где",
            "когда", "мне", "меня", "мой", "моя", "мое", "мои", "ты", "мы",
            "the", "and", "for", "with", "from", "that", "this"
        )
        val normalizedQuery = normalize(query)
        val terms = normalizedQuery.split(' ')
            .filter { it.length >= 2 && it !in stopWords }
            .distinct()
            .take(12)
        if (terms.isEmpty()) return emptyList()

        val value = load(ctx)
        data class Candidate(val score: Int, val updatedAt: Long, val text: String)
        val candidates = mutableListOf<Candidate>()

        fun score(primary: String, fullText: String): Int {
            val normalizedPrimary = normalize(primary)
            val normalizedFull = normalize(fullText)
            val primaryTokens = normalizedPrimary.split(' ').filter { it.isNotBlank() }.toSet()
            val allTokens = normalizedFull.split(' ').filter { it.isNotBlank() }.toSet()
            val phraseBonus = if (normalizedQuery.length >= 3 && normalizedFull.contains(normalizedQuery)) 10 else 0
            var points = phraseBonus
            var matched = 0
            for (term in terms) {
                val exactPrimary = term in primaryTokens
                val prefixPrimary = term.length >= 4 && primaryTokens.any { it.startsWith(term) || term.startsWith(it) && it.length >= 4 }
                val exactAny = term in allTokens
                val prefixAny = term.length >= 4 && allTokens.any { it.startsWith(term) || term.startsWith(it) && it.length >= 4 }
                when {
                    exactPrimary -> { points += 6; matched++ }
                    prefixPrimary -> { points += 4; matched++ }
                    exactAny -> { points += 3; matched++ }
                    prefixAny -> { points += 2; matched++ }
                }
            }
            if (matched == terms.size && terms.size > 1) points += 4
            return points
        }

        fun add(primary: String, fullText: String, prefix: String, updatedAt: Long = 0L) {
            if (fullText.isBlank() || isSensitive(fullText)) return
            val points = score(primary, fullText)
            if (points > 0) candidates.add(
                Candidate(points, updatedAt, "$prefix: $fullText")
            )
        }

        val facts = value.optJSONArray("facts") ?: JSONArray()
        for (i in 0 until facts.length()) {
            val fact = facts.optString(i)
            add(fact, fact, "Факт")
        }

        val turns = value.optJSONArray("turns") ?: JSONArray()
        for (i in 0 until turns.length()) {
            val turn = turns.optJSONArray(i) ?: continue
            val userText = turn.optString(0)
            val answerText = turn.optString(1)
            add(userText, "$userText $answerText", "Разговор")
        }

        val projects = value.optJSONArray("projects") ?: JSONArray()
        for (i in 0 until projects.length()) {
            val item = projects.optJSONObject(i) ?: continue
            val primary = item.optString("name")
            val full = objectText(item, "name", "summary", "status")
            add(primary, full, "Проект", item.optLong("updated_at"))
        }

        val episodes = value.optJSONArray("episodes") ?: JSONArray()
        for (i in 0 until episodes.length()) {
            val item = episodes.optJSONObject(i) ?: continue
            val primary = item.optString("title")
            val full = objectText(item, "title", "detail")
            add(primary, full, "Событие", item.optLong("created_at"))
        }

        val knowledge = value.optJSONArray("knowledge") ?: JSONArray()
        for (i in 0 until knowledge.length()) {
            val item = knowledge.optJSONObject(i) ?: continue
            val primary = item.optString("topic")
            val full = objectText(item, "topic", "content")
            add(primary, full, "Знание", item.optLong("updated_at"))
        }

        val tasks = value.optJSONArray("tasks") ?: JSONArray()
        for (i in 0 until tasks.length()) {
            val item = tasks.optJSONObject(i) ?: continue
            val primary = item.optString("task")
            val full = objectText(item, "task", "status", "result")
            add(primary, full, "Задача", item.optLong("updated_at"))
        }

        candidates
            .sortedWith(compareByDescending<Candidate> { it.score }.thenByDescending { it.updatedAt })
            .distinctBy { it.text.lowercase() }
            .take(limit.coerceIn(1, 20))
            .map { it.text.take(320) }
    }

    /** Безопасный обзор сохранённой памяти для экрана настроек и голосовой команды. */
    fun overview(ctx: Context, limitPerCategory: Int = 5): String = synchronized(lock) {
        val value = load(ctx)
        val sections = mutableListOf<String>()
        val facts = value.optJSONArray("facts") ?: JSONArray()
        val safeFacts = (0 until facts.length()).map { facts.optString(it) }
            .filter { it.isNotBlank() && !isSensitive(it) }
        if (safeFacts.isNotEmpty()) {
            sections.add("Факты:\n" + safeFacts.takeLast(limitPerCategory.coerceIn(1, 10)).joinToString("\n") { "• $it" })
        }
        fun appendObjects(key: String, title: String, fields: Array<String>) {
            val items = value.optJSONArray(key) ?: JSONArray()
            val lines = (0 until items.length()).mapNotNull { index ->
                items.optJSONObject(index)
            }.sortedByDescending {
                maxOf(it.optLong("updated_at"), it.optLong("created_at"))
            }.mapNotNull { item ->
                objectText(item, *fields).takeIf { it.isNotBlank() && !isSensitive(it) }?.let { "• $it" }
            }.take(limitPerCategory.coerceIn(1, 10))
            if (lines.isNotEmpty()) sections.add(title + ":\n" + lines.joinToString("\n"))
        }
        appendObjects("projects", "Проекты", arrayOf("name", "summary", "status"))
        appendObjects("episodes", "События", arrayOf("title", "detail"))
        appendObjects("knowledge", "Знания", arrayOf("topic", "content"))
        appendObjects("tasks", "Задачи", arrayOf("task", "status", "result"))
        if (sections.isEmpty()) "Память пуста."
        else sections.joinToString("\n\n").take(2600)
    }

    /** Удаляет совпадающие записи во всех разделах; пустой запрос или «всё» очищает всю память. */
    fun forget(ctx: Context, query: String): Int = synchronized(lock) {
        val value = load(ctx)
        val q = normalizeMemoryText(query)
        var removed = 0
        if (query.isBlank() || q == "все") {
            arrayKeys.forEach { key ->
                val array = value.optJSONArray(key) ?: JSONArray()
                removed += array.length()
                value.put(key, JSONArray())
            }
            return if (save(ctx, value)) removed else -1
        }
        // Punctuation-only input must never be interpreted as a request to erase everything.
        if (q.isBlank()) return 0

        fun filterStrings(key: String) {
            val array = value.optJSONArray(key) ?: JSONArray()
            val keep = (0 until array.length()).map { array.optString(it) }.filterNot {
                if (normalizeMemoryText(it).contains(q)) { removed++; true } else false
            }
            value.put(key, JSONArray(keep))
        }

        fun filterObjects(key: String, fields: Array<String>) {
            val array = value.optJSONArray(key) ?: JSONArray()
            val keep = mutableListOf<JSONObject>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val text = objectText(item, *fields)
                if (normalizeMemoryText(text).contains(q)) removed++ else keep.add(item)
            }
            value.put(key, JSONArray(keep))
        }

        filterStrings("facts")
        val turns = value.optJSONArray("turns") ?: JSONArray()
        val keepTurns = JSONArray()
        for (i in 0 until turns.length()) {
            val turn = turns.optJSONArray(i) ?: continue
            val combined = turn.optString(0) + " " + turn.optString(1)
            if (normalizeMemoryText(combined).contains(q)) removed++ else keepTurns.put(turn)
        }
        value.put("turns", keepTurns)
        filterObjects("projects", arrayOf("name", "summary", "status"))
        filterObjects("episodes", arrayOf("title", "detail"))
        filterObjects("knowledge", arrayOf("topic", "content"))
        filterObjects("tasks", arrayOf("task", "status", "result"))
        if (save(ctx, value)) removed else -1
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
        fun appendObjects(key: String, heading: String, fields: Array<String>, maxItems: Int) {
            val items = value.optJSONArray(key) ?: JSONArray()
            val recent = (0 until items.length()).mapNotNull { items.optJSONObject(it) }
                .sortedByDescending { maxOf(it.optLong("updated_at"), it.optLong("created_at")) }
                .take(maxItems)
            if (recent.isEmpty()) return
            builder.append(heading).append(":\n")
            for (item in recent) {
                val line = objectText(item, *fields)
                if (line.isNotBlank() && !isSensitive(line)) builder.append("- ").append(line).append('\n')
            }
        }
        if (relevant.isNotEmpty()) {
            builder.append("Релевантная память (локальный поиск):\n")
            relevant.forEach { builder.append("- ").append(it).append('\n') }
        } else {
            val facts = value.optJSONArray("facts") ?: JSONArray()
            if (facts.length() > 0) {
                builder.append("Факты:\n")
                for (i in maxOf(0, facts.length() - 8) until facts.length()) {
                    val fact = facts.optString(i)
                    if (!isSensitive(fact)) builder.append("- ").append(fact).append('\n')
                }
            }
            appendObjects("episodes", "События", arrayOf("title", "detail"), 4)
            appendObjects("knowledge", "Знания", arrayOf("topic", "content"), 4)
        }
        // Keep project and task state available even when query search finds a match.
        // This is the recovery snapshot used by commands such as "continue Jarviss".
        appendObjects("projects", "Проекты и их статус", arrayOf("name", "summary", "status"), 4)
        appendObjects("tasks", "Задачи и их статус", arrayOf("task", "status", "result"), 6)
        val turns = value.optJSONArray("turns") ?: JSONArray()
        if (turns.length() > 0) {
            builder.append("Недавний разговор:\n")
            for (i in maxOf(0, turns.length() - 4) until turns.length()) {
                val turn = turns.optJSONArray(i) ?: continue
                val userText = turn.optString(0)
                val answerText = turn.optString(1)
                if (isSensitive("$userText $answerText")) continue
                builder.append("Хозяин: ").append(userText)
                    .append("\nКумар: ").append(answerText).append('\n')
            }
        }
        builder.toString().takeLast(CONTEXT_LIMIT)
    }
}
