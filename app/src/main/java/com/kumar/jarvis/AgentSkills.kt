package com.kumar.jarvis

import android.content.Context
import android.os.SystemClock
import java.security.MessageDigest

/** In-memory manual demonstration; saved only after explicit review, encrypted per account/server. */
internal object AgentSkills {
    private data class Teaching(val scope: String, val goal: String, val expires: Long, val steps: List<String> = emptyList(), val finished: Boolean = false)
    @Volatile private var teaching: Teaching? = null
    private fun scope(ctx: Context): String? {
        if (!Auth.isLoggedIn(ctx) || Auth.username(ctx).isBlank()) return null
        val key = Auth.username(ctx) + "|" + Brain.prefs(ctx).getString("url", Brain.DEFAULT_SERVER_URL)
        return "agent_skills_" + MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    @Synchronized fun list(ctx: Context): List<AgentSkill> = scope(ctx)?.let { AgentSkillModel.decode(SecretStore.get(ctx, it)) } ?: emptyList()
    @Synchronized fun match(ctx: Context, command: String): AgentSkill? = AgentSkillModel.match(list(ctx), command)
    @Synchronized fun save(ctx: Context, skill: AgentSkill): Boolean {
        val key = scope(ctx) ?: return false
        val current = teaching ?: return false
        if (current.scope != key || !current.finished || current.goal != skill.goal || current.steps != skill.steps || skill.steps.isEmpty()) return false
        val updated = list(ctx).filter { AgentSkillModel.normalized(it.goal) != AgentSkillModel.normalized(skill.goal) }
        if (updated.size >= AgentSkillModel.MAX_SKILLS) return false
        if (!SecretStore.put(ctx, AgentSkillModel.encode(updated + skill), key)) return false
        teaching = null
        return true
    }
    @Synchronized fun remove(ctx: Context, goal: String): Boolean {
        val key = scope(ctx) ?: return false
        return SecretStore.put(ctx, AgentSkillModel.encode(list(ctx).filter { it.goal != goal }), key)
    }
    @Synchronized fun begin(ctx: Context, rawGoal: String): Boolean {
        val key = scope(ctx) ?: return false
        val goal = AgentSkillModel.goal(rawGoal) ?: return false
        if (teaching != null || JarvisService.running) return false
        val existing = list(ctx)
        if (existing.size >= AgentSkillModel.MAX_SKILLS && existing.none { AgentSkillModel.normalized(it.goal) == AgentSkillModel.normalized(goal) }) return false
        teaching = Teaching(key, goal, SystemClock.elapsedRealtime() + 90_000L)
        return true
    }
    @Synchronized fun recording(ctx: Context): Boolean {
        val t = teaching ?: return false
        if (t.scope != scope(ctx)) { teaching = null; return false }
        if (!t.finished && (SystemClock.elapsedRealtime() >= t.expires || t.steps.size >= AgentSkillModel.MAX_STEPS)) teaching = t.copy(finished = true)
        return teaching?.finished == false
    }
    @Synchronized fun pending(ctx: Context): Boolean {
        recording(ctx)
        return teaching != null
    }
    @Synchronized fun addStep(ctx: Context, step: String) {
        if (!recording(ctx)) return
        val t = teaching ?: return
        teaching = t.copy(steps = AgentSkillModel.append(t.steps, step))
    }
    @Synchronized fun finish(ctx: Context): AgentSkill? {
        if (!pending(ctx)) return null
        val t = teaching ?: return null
        teaching = t.copy(finished = true)
        return AgentSkill(t.goal, t.steps)
    }
    @Synchronized fun discard() { teaching = null }
}
