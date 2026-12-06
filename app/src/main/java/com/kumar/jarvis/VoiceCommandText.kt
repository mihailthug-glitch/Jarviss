package com.kumar.jarvis

/**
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

    fun isStopCommand(hypothesis: String): Boolean = stopPattern.matches(hypothesis.trim())
}
