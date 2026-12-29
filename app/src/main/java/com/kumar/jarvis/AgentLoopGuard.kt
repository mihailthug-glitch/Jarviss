package com.kumar.jarvis

import org.json.JSONObject

/**
 * Deterministic, side-effect-free guardrails for the on-device Agent Loop.
 * Kept independent of Android so safety behavior can be unit tested on the JVM.
 */
internal object AgentLoopGuard {
    private val failureMarkers = listOf(
        "ошибка", "действие не выполнено", "действие отклонено",
        "не нашел", "не смог", "не удалось", "заблокировано",
        "не установлен", "не установлено", "контакт не найден",
        "сначала включи", "android не дал", "нет доступа",
        "не поддерживает ссылку", "не открылся", "не открылась",
        "нет фонарика", "не услышал текст"
    )

    fun isActionFailure(result: String): Boolean {
        val normalized = result.trim().lowercase().replace('ё', 'е')
        return failureMarkers.any { marker -> normalized.contains(marker) }
    }

    /** A protected app must not receive automated UI or global-navigation actions. */
    fun shouldBlockProtectedInteraction(isProtectedWindow: Boolean): Boolean = isProtectedWindow

    /** Continue after a successful batch, or make a bounded recovery turn after a failed action. */
    fun shouldContinue(
        modelRequested: Boolean,
        actionCount: Int,
        successfulCount: Int,
        stopped: Boolean,
        recoveryRequested: Boolean = false
    ): Boolean = !stopped && (
        recoveryRequested || (modelRequested && actionCount > 0 && successfulCount == actionCount)
    )

    /** Safe field state for planning. No editable value is accepted as input. */
    fun fieldState(focused: Boolean, hasValue: Boolean): String =
        "[поле ввода, текст скрыт; " + (if (focused) "В ФОКУСЕ" else "без фокуса") +
            "; " + (if (hasValue) "заполнено" else "пустое") + "]"

    /** A bounded replan, not a second execution, when the model repeats itself. */
    fun duplicateRecoveryHint(type: String, snapshot: String, alreadySubmitted: Boolean): String {
        val focused = snapshot.lineSequence().any { it.contains("[поле ввода, текст скрыт; В ФОКУСЕ;") }
        val empty = snapshot.lineSequence().any { it.contains("[поле ввода, текст скрыт; В ФОКУСЕ; пустое]") }
        val guidance = when {
            focused && empty && !alreadySubmitted -> "Поле ввода уже в фокусе и пустое: если цель требует его заполнить, следующий шаг type с нужным текстом из цели, не нажимай поиск снова."
            focused && alreadySubmitted -> "Ввод уже принят: не вводи снова, оцени результаты на свежем экране. Если результата ещё нет, подожди один раз."
            else -> "Не повторяй тот же шаг; выбери другое видимое действие или честно объясни, что мешает."
        }
        return "Повтор $type на том же состоянии отклонён, действие НЕ выполнялось. $guidance "
    }

    /** Describe only whether the sanitized accessibility snapshot changed, never its contents. */
    fun screenObservation(before: String?, after: String?): String = when {
        before.isNullOrBlank() || after.isNullOrBlank() -> "проверка экрана недоступна"
        before == after -> "снимок экрана пока не изменился"
        else -> "снимок экрана изменился"
    }

    /**
     * Navigation is state-dependent. Repeating a scroll on a different viewport
     * is valid; repeating it on the same viewport (or cycling back to one) is not.
     * Other actions remain one-shot, avoiding repeated side effects.
     */
    fun attemptKey(action: JSONObject, snapshot: String?): String =
        if (action.optString("type") in setOf("scroll", "swipe", "click", "long_press", "back", "wait")) {
            actionKey(action) + "|screen=" + (snapshot?.takeIf { it.isNotBlank() } ?: "(unknown)")
        } else actionKey(action)

    fun needsFreshScreen(type: String): Boolean =
        type in setOf("open_app", "open_chat", "messenger_message", "messenger_call", "open_url", "search", "maps_search",
            "settings_panel", "app_info", "play_music", "scroll", "swipe", "click",
            "long_press", "type", "enter", "back", "home", "recents", "notifications", "wait")

    fun isScreenAction(type: String): Boolean =
        type in setOf("scroll", "swipe", "click", "long_press", "type", "enter",
            "back", "home", "recents", "notifications")

    /** Canonical JSON key: object property order must not bypass duplicate-action protection. */
    fun actionKey(action: JSONObject): String {
        val canonical = JSONObject()
        action.keys().asSequence().toList().sorted().forEach { key ->
            canonical.put(key, action.get(key))
        }
        return canonical.toString()
    }
}
