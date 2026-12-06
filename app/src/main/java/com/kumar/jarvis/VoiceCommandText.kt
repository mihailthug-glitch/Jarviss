package com.kumar.jarvis

/**
 * Voice parsing is deterministic and independent of Android's speech service implementation.
 * Normalizes common Russian/Latin wake-word recognition variants without matching
 * inside unrelated words. Kept pure so speech-command behavior is covered by JVM tests.
 */
internal object VoiceCommandText {
    private val wakePattern = Regex(
        """(?<![\p{L}\p{N}])(кумарчик|кумар|кумер|кумор|кумэр|kumar|kumaar)(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE
    )
    private val stopPattern = Regex(
        """^\s*(?:(?:кумарчик|кумар|кумер|кумор|кумэр|kumar|kumaar)[,\s:]+)?(?:стоп|хватит|замолчи|тихо|отмена|отбой|остановись|заткнись|хорош(?:о)?)(?:\s*[.!?]*)$""",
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
}
