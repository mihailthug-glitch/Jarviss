package com.kumar.jarvis

import org.json.JSONArray
import org.json.JSONObject

/** User-reviewed navigation hints, never executable macros, passwords, coordinates or entered text. */
internal data class AgentSkill(val goal: String, val steps: List<String>) {
    fun json() = JSONObject().put("goal", goal).put("steps", JSONArray(steps))
    fun hint() = steps.joinToString("\n") { "• $it" }.take(2000)
}

internal object AgentSkillModel {
    const val MAX_SKILLS = 12
    const val MAX_STEPS = 12
    const val MAX_GOAL = 100
    private val secrets = Regex("password|парол|pin.?code|пин.?код|verification|код подтверж|otp|cvv|card number|номер карт|оплат|payment|перевод|transfer|send|отправ|delete|удал|buy|купить|confirm|подтверд|запла|zapłać|wyślij|usuń|potwierd|\\d{6,}|@", RegexOption.IGNORE_CASE)

    fun safeLabel(raw: String): String? {
        val label = raw.lineSequence().firstOrNull().orEmpty().trim()
        return label.takeIf { it.isNotBlank() && it.length <= 70 && !secrets.containsMatchIn(it) }
    }
    fun normalized(text: String): String = text.trim().lowercase(java.util.Locale.ROOT).replace('ё','е').replace(Regex("\\s+")," ")
    fun goal(raw: String): String? = raw.trim().takeIf { it.isNotBlank() && it.length <= MAX_GOAL && !secrets.containsMatchIn(it) }
    fun match(skills: List<AgentSkill>, command: String): AgentSkill? {
        val query = normalized(command).removePrefix("навык:").trim()
        return skills.singleOrNull { normalized(it.goal) == query }
    }
    fun append(steps: List<String>, raw: String): List<String> {
        val step = raw.trim().takeIf { it.isNotEmpty() && it.length <= 150 } ?: return steps
        if (steps.size >= MAX_STEPS || steps.lastOrNull() == step) return steps
        return steps + step
    }
    fun encode(skills: List<AgentSkill>) = JSONArray(skills.take(MAX_SKILLS).map { it.json() }).toString()
    fun decode(raw: String): List<AgentSkill> = try {
        val list = JSONArray(raw)
        (0 until minOf(MAX_SKILLS, list.length())).mapNotNull { i ->
            val item = list.optJSONObject(i) ?: return@mapNotNull null
            val goal = goal(item.optString("goal")) ?: return@mapNotNull null
            val arr = item.optJSONArray("steps") ?: return@mapNotNull null
            val steps = (0 until minOf(MAX_STEPS, arr.length())).mapNotNull { k ->
                arr.optString(k).trim().takeIf { it.isNotBlank() && it.length <= 150 }
            }
            if (steps.isEmpty()) null else AgentSkill(goal, steps)
        }.distinctBy { normalized(it.goal) }
    } catch (_: Exception) { emptyList() }
}
