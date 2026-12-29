package com.kumar.jarvis

/**
 * A short-lived, account/server-scoped command session. Never reconstruct
 * a phone goal from durable chat history. Survives ordinary service teardown
 * in the same process, but not logout, cancellation, expiry or process death.
 */
internal class AgentGoalSession(private val now: () -> Long) {
    data class Scope(val owner: String, val server: String)
    data class Goal(val id: Long, val original: String, val command: String,
                    val context: String, val recall: Boolean, val previousApp: String)
    private data class Last(val scope: Scope, val id: Long, val original: String, val effective: String,
                            var at: Long, var app: String = "", var question: String = "",
                            var replaySafe: Boolean = true)
    private var last: Last? = null
    private var sequence = 0L
    private val ttl = 5 * 60_000L

    private fun normalized(s: String) = s.lowercase(java.util.Locale.ROOT).replace('ё', 'е')
        .trim().trimEnd('.', '!', '?').replace(Regex("""\s+"""), " ")
    private val retry = setOf("еще раз", "повтори", "повтори еще раз", "попробуй снова",
        "попробуй еще раз", "давай еще раз", "давай теперь", "снова", "повтори команду",
        "try again", "retry", "repeat")
    private val choice = Regex("""(?:\d{1,2}|\d{1,2}:\d{2}|(?:номер|вариант)\s+\d{1,2}|перв(?:ый|ую|ое)|втор(?:ой|ую|ое)|трет(?:ий|ью|ье)|четверт(?:ый|ую|ое)|последн(?:ий|юю|ее)|да|нет|yes|no)""")
    private val recallPattern = Regex("""^(?:вспомни|помнишь|запомни|сохрани в памяти|забудь|что ты (?:обо мне|о нас) знаешь|покажи память|что в памяти|remember|recall)(?:\s|$)""")

    @Synchronized fun begin(scope: Scope, raw: String): Goal? {
        val text = raw.trim().take(500)
        val norm = normalized(text)
        if (norm.isBlank()) return null
        val t = now()
        val previous = last?.takeIf { it.scope == scope && t >= it.at && t - it.at <= ttl }
        val replay = norm in retry
        val selection = previous?.question?.isNotBlank() == true && choice.matches(norm)
        if ((replay || selection) && (previous == null || !previous.replaySafe)) {
            last = null
            return null
        }
        // Only a narrow explicit repeat/choice may refer to a past goal.
        // Any other utterance is a new task, even if the old task asked a question.
        val original = if (replay || selection) previous!!.original else text
        val context = buildString {
            append("Новая сессия задачи. Выполняй только текущую цель. Не переносить старые поисковые запросы, контакты, черновики или решения из предыдущих задач. Поле поиска, заполненное до текущей задачи, не считается поиском нужного контакта: при другой цели сначала замени запрос, затем проверь результаты. Не выбирай одноимённых людей из раздела сообщений при наличии точного результата в разделе чатов/контактов. ")
            if (previous != null && previous.app.isNotBlank()) {
                append("Предыдущее приложение: ${previous.app}. Это лишь подсказка, если приложение в новой цели не указано. ")
            }
            if (selection) append("Уточнение только к текущей цели: ${text}. Последний вопрос агента: ${previous!!.question.take(180)}. ")
            if (replay) append("Пользователь явно повторил последнюю цель. Сверь её с текущим экраном, не повторяй выполненные действия вслепую. ")
        }
        val command = when {
            selection -> original.take(420) + "\nУточнение пользователя: " + text
            replay -> previous!!.effective
            else -> original
        }
        val item = Last(scope, ++sequence, original, command, t, previous?.app.orEmpty())
        last = item
        return Goal(item.id, original, command, context, recallPattern.containsMatchIn(normalized(original)), item.app)
    }

    /** Record only a name of an app we actually opened, never a contact or field value. */
    @Synchronized fun openedApp(id: Long, name: String) {
        val safe = name.trim().takeIf { it.length in 1..48 && it.matches(Regex("""[\p{L}\p{N} ._-]+""")) }
        if (safe != null && last?.id == id) last?.app = safe
    }

    /** A task that may have made external/irreversible changes is not blindly repeated. */
    @Synchronized fun actionStarted(id: Long, type: String) {
        if (type !in setOf("open_app", "open_chat", "open_chat_for_call", "open_url", "search", "maps_search",
                "settings_panel", "app_info", "youtube_search", "play_music", "scroll", "swipe", "click", "long_press",
                "type", "back", "home", "recents", "notifications", "wait")) {
            if (last?.id == id) last?.replaySafe = false
        }
    }

    @Synchronized fun finish(id: Long, question: String = "") {
        last?.takeIf { it.id == id }?.let {
            it.at = now()
            it.question = question.take(300).takeIf { q -> q.trim().endsWith("?") }.orEmpty()
        }
    }

    @Synchronized fun isCurrent(id: Long): Boolean = last?.id == id

    @Synchronized fun clear() { last = null }
}
