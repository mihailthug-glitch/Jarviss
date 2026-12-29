package com.kumar.jarvis

/** Limited, demand-driven frames. The caller must enforce consent and window privacy. */
internal class AgentVisionBudget(private val maximum: Int = 3) {
    private var attempted = 0
    private var disabled = false

    fun disableForTask() { disabled = true }
    private val seen = HashSet<String>()

    fun shouldCapture(enabled: Boolean, screen: String, recovery: Boolean, requestedVisual: Boolean): Boolean {
        if (disabled || !enabled || attempted >= maximum || screen.isBlank() || screen in seen) return false
        val actionable = Regex("@ui:[0-9a-f]{16}").findAll(screen).count()
        if (!recovery && !requestedVisual && actionable >= 3) return false
        seen.add(screen)
        attempted++
        return true
    }
}
