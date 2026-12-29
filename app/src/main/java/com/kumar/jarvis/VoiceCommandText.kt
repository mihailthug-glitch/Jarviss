package com.kumar.jarvis

/**
 * Voice parsing is deterministic and independent of Android's speech service implementation.
 * Normalizes common Russian/Latin wake-word recognition variants without matching
 * inside unrelated words. Kept pure so speech-command behavior is covered by JVM tests.
 */
internal object VoiceCommandText {
    private val wakePattern = Regex(
        """(?<![\p{L}\p{N}])(кумарчик|комерс|кумыс|кумар|кумер|комар|комер|кума|кум|камар|кумор|кумэр|kumar|kumaar)(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )
    private val stopPattern = Regex(
        """^\s*(?:(?:кумарчик|комерс|кумыс|кумар|кумер|комар|комер|кума|кум|камар|кумор|кумэр|kumar|kumaar)[,\s:]+)?(?:стоп|хватит|замолчи|тихо|отмена|отбой|остановись|заткнись|хорош(?:о)?)(?:\s*[.!?]*)$""",
        RegexOption.IGNORE_CASE
    )

    /** null means no wake word; empty string means the wake word was heard alone. */
    fun commandAfterWake(hypothesis: String): String? {
        val match = wakePattern.find(hypothesis) ?: return null
        return hypothesis.substring(match.range.last + 1)
            .trim()
            .trim(',', '.', '!', '?', ':', ';')
            .trim()
    }

    /**
     * Picks a useful transcript from Android's N-best list. A bare wake-word hypothesis
     * never hides a later candidate that contains the actual command.
     */
    fun bestCommand(hypotheses: List<String>, wakeRequired: Boolean): String? {
        var wakeOnlySeen = false
        var commandWithoutWakeAfterWakeOnly: String? = null
        for (hypothesis in hypotheses) {
            val candidate = hypothesis.trim()
            if (candidate.isBlank()) continue
            val afterWake = commandAfterWake(candidate)
            if (afterWake != null) {
                if (afterWake.isNotBlank()) return afterWake
                wakeOnlySeen = true
            } else if (!wakeRequired) {
                return candidate
            } else if (wakeOnlySeen && commandWithoutWakeAfterWakeOnly == null) {
                commandWithoutWakeAfterWakeOnly = candidate
            }
        }
        return commandWithoutWakeAfterWakeOnly ?: if (wakeOnlySeen) "" else null
    }

    fun isStopCommand(hypothesis: String): Boolean = stopPattern.matches(hypothesis.trim())

    /** Only unambiguous, complete offline requests may bypass the agent planner. */
    fun useLocalFastPath(command: String): Boolean {
        val normalized = command.trim().lowercase().replace('ё', 'е').trimEnd('.', '!', '?')
        return normalized in setOf("который час", "сколько времени", "скажи время",
            "включи фонарик", "выключи фонарик", "пауза", "громче", "тише",
            "следующий трек", "предыдущий трек", "продолжи музыку", "останови музыку",
            "что ты обо мне знаешь", "покажи память")
    }

    private const val VERBS = "открой|открыть|включи|включить|запусти|запустить|поставь|поставить|найди|поищи|загугли|погугли|" +
        "позвони|набери|вызови|выключи|выключить|прокрути|листай|пролистай|увеличь|прибавь|убавь|уменьши|сделай|нажми|" +
        "вруби|воспроизведи|покажи|зайди|перейди|вернись|закрой|пауза|дальше|громче|тише|домой|назад|играй|продолжи"
    private val splitPattern = Regex(
        """\s*[,;]?\s+(?:а\s+)?(?:(?:и\s+)?(?:потом|затем|после\s+этого)|и)\s+(?=(?:$VERBS)(?![\p{L}\p{N}]))|(?<=[\p{L}\p{N}])\s+(?=(?:включи|открой|запусти|поставь|найди|поищи)(?![\p{L}\p{N}]))""",
        RegexOption.IGNORE_CASE
    )
    /** В тексте сообщения «и» делить нельзя: «напиши маме привет и позвони» остаётся одной командой. */
    private val noSplitPrefix = Regex("""^\s*(?:напиши|отправь|пошли|скажи|запомни|запиши|забудь)(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)

    /**
     * Делит «включи Ютуб и включи там музыку» на отдельные команды. Делим только перед новым
     * глаголом-командой, чтобы «найди кошки и собаки» осталось целым.
     */
    fun splitCommands(command: String): List<String> {
        val text = command.trim()
        if (text.isBlank() || noSplitPrefix.containsMatchIn(text)) return listOf(text)
        val parts = text.split(splitPattern)
            .map { it.trim().trim(',', '.', ';', '!', '?').trim() }
            .filter { it.isNotBlank() }
        return if (parts.isEmpty()) listOf(text) else parts.take(4)
    }
}
