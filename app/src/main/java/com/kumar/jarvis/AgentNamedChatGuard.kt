package com.kumar.jarvis

/** A safety check, not a local command executor. When a user gives an
 * explicit name for a chat, a stale search or another visible person cannot
 * silently replace that name. Ordinal, descriptive and arbitrary goals still
 * go through the general planner. */
internal class AgentNamedChatGuard private constructor(private val target: List<String>, private val openOnly: Boolean) {
    companion object {
        private val named = Regex("""(?:чат|диалог|переписку)\s+(?:с|со)\s+([^\n,;!?]+?)(?=\s+и\s+(?:напиши|отправь|позвони|набери|открой|покажи)|\s+(?:затем|потом)|[.!?]|$)""", RegexOption.IGNORE_CASE)
        private val short = Regex("""^([^\n,;!?]+?)\s+открой[.!?]?$""", RegexOption.IGNORE_CASE)
        private val descriptive = Regex("""(?:\d|последн|первый|второй|третий|котор|где|старый|новый|самый|следующ)""", RegexOption.IGNORE_CASE)
        private val app = Regex("""telegram|телеграм|viber|вайбер|whatsapp|ватсап|signal|сигнал""", RegexOption.IGNORE_CASE)
        private val search = Regex("""поиск|search|szukaj|buscar|recherche|suche""", RegexOption.IGNORE_CASE)
        private val nav = setOf("poisk","search","szukaj","chati","chats","kontakti","contacts","nazad","back","ochistit","clear","lyudi","people","gruppi","groups","global search","globalnii poisk","soobsheniya","messages","vse","all")
        private val endings = setOf("a","u","om","em","e","i","ya","yu","ey","oy","ei","oi","am","yam","ami","yami")
        private val translit = mapOf('а' to "a",'б' to "b",'в' to "v",'г' to "g",'д' to "d",'е' to "e",'ё' to "e",'ж' to "zh",'з' to "z",'и' to "i",'й' to "i",'к' to "k",'л' to "l",'м' to "m",'н' to "n",'о' to "o",'п' to "p",'р' to "r",'с' to "s",'т' to "t",'у' to "u",'ф' to "f",'х' to "h",'ц' to "ts",'ч' to "ch",'ш' to "sh",'щ' to "shch",'ы' to "y",'э' to "e",'ю' to "yu",'я' to "ya",'ь' to "",'ъ' to "")
        private fun tokens(text: String): List<String> = text.lowercase(java.util.Locale.ROOT)
            .map { translit[it] ?: it.toString() }.joinToString("")
            .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 2 }.take(12)
        fun fromGoal(goal: String, previousApp: String = ""): AgentNamedChatGuard? {
            val label = named.find(goal)?.groupValues?.get(1)?.trim()
                ?: short.matchEntire(goal.trim())?.groupValues?.get(1)?.trim()
                    ?.takeIf { app.containsMatchIn(previousApp) && tokens(it).size in 2..4 }
                ?: return null
            if (descriptive.containsMatchIn(label) || app.containsMatchIn(label) || label.length !in 2..80) return null
            val words = tokens(label)
            val openOnly = Regex("открой|открыть|зайди|зайти|перейди|перейти", RegexOption.IGNORE_CASE).containsMatchIn(goal) &&
                !Regex("напиш|отправ|позвон|набери|вызов|покаж|прочит|найди сообщ|прокрут|затем|потом|и (?:нажми|сделай|введи|поставь)", RegexOption.IGNORE_CASE).containsMatchIn(goal)
            return if (words.isEmpty() || words.size > 5) null else AgentNamedChatGuard(words, openOnly)
        }
        fun isSearchScreen(screen: String): Boolean = screen.lineSequence().any {
            it.contains("[поле ввода, текст скрыт;") && search.containsMatchIn(it.substringAfter(']'))
        }
        private fun equivalent(a: String, b: String): Boolean {
            if (a == b) return true
            val (small, big) = if (a.length <= b.length) a to b else b to a
            if (small.length >= 3 && big.startsWith(small) && big.removePrefix(small) in endings) return true
            fun stems(word: String) = endings.filter { word.endsWith(it) && word.length - it.length >= 3 }
                .map { word.dropLast(it.length) }.toSet()
            return stems(a).any { it in stems(b) }
        }
    }

    /** Queries may use a subset of the name, never an unrelated person. */
    fun acceptsQuery(query: String): Boolean {
        val words = tokens(query)
        return words.isNotEmpty() && words.all { word -> target.any { equivalent(it, word) } }
    }

    /** A search result must contain every name component, not only one token. */
    fun acceptsResult(label: String): Boolean {
        val words = tokens(label).take(target.size)
        return target.all { wanted -> words.any { equivalent(wanted, it) } }
    }

    fun mentionsTarget(text: String): Boolean {
        val words = tokens(text)
        return target.all { wanted -> words.any { equivalent(wanted, it) } }
    }

    /** Search results alone never prove that a conversation was opened. */
    fun screenConfirmsChat(screen: String): Boolean {
        if (isSearchScreen(screen)) return false
        val fields = screen.lineSequence().filter { it.contains("[поле ввода, текст скрыт;") }
            .map { it.substringBefore(' ') }.toSet()
        val labels = AgentVisibleTarget.candidates(screen).filterNot { it.label.isBlank() || it.ref in fields }
        // A toolbar title belongs near the top of the semantic tree. Do not
        // mistake matching text deep inside the message list for the header.
        val hasHeader = labels.take(4).any { acceptsResult(it.label) }
        val messageField = screen.lineSequence().any {
            it.contains("[поле ввода, текст скрыт;") &&
                Regex("сообщение|message|wiadomość", RegexOption.IGNORE_CASE).containsMatchIn(it.substringAfter(']'))
        }
        return hasHeader && messageField
    }

    /** This is a verified terminal condition, not a local execution path:
     * do not ask a stochastic provider to click a chat that is already open.
     * Complex goals (draft, call, further UI actions) must still be planned. */
    fun shouldFinish(screen: String): Boolean = openOnly && screenConfirmsChat(screen)

    fun isNavigation(label: String): Boolean = tokens(label).joinToString(" ") in nav ||
        label.contains("[поле ввода, текст скрыт;")
}
