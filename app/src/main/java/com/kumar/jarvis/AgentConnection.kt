package com.kumar.jarvis

import org.json.JSONArray
import org.json.JSONObject

/** A failed decision is never an executable plan or a confirmed result. */
object AgentConnection {
    fun failure(code: String, message: String): JSONObject = JSONObject()
        .put("say", message).put("actions", JSONArray()).put("remember", JSONArray())
        .put("continue", false).put("ai_failed", true).put("error_code", code)

    fun failed(result: JSONObject): Boolean =
        result.optBoolean("ai_failed") || result.optBoolean("stream_error") ||
            result.optBoolean("cancelled")

    fun retryText(result: JSONObject, imageSent: Boolean, remainingMs: Long): Boolean {
        if (remainingMs < 8_000 || result.optBoolean("cancelled")) return false
        val code = result.optString("error_code")
        if (code in setOf("auth", "rate_limit", "request", "redirect")) return false
        return result.optBoolean("stream_error") ||
            (imageSent && failed(result)) || (failed(result) && code in setOf("model_unavailable", "server", "invalid_decision"))
    }

    fun message(result: JSONObject, acted: Boolean): String {
        val detail = when (result.optString("error_code")) {
            "auth" -> "Сессия истекла. Войди в аккаунт заново."
            "rate_limit" -> "Достигнут лимит запросов к ИИ. Подожди минуту."
            "model_unavailable" -> "ИИ-провайдеры не ответили. Попробуй чуть позже."
            "invalid_decision" -> "ИИ вернул некорректный план. Повтори команду."
            "server" -> "Сервер Кумара временно недоступен."
            "request" -> "Сервер отклонил запрос. Проверь версию приложения."
            "redirect" -> "Запрос заблокирован: требуется защищённый адрес сервера."
            else -> "Не удалось получить полный ответ ИИ. Проверь интернет и повтори команду."
        }
        return if (acted) "$detail Некоторые действия уже могли выполниться. Проверь экран." else detail
    }

    fun httpFailure(code: Int): JSONObject = when (code) {
        401, 403 -> failure("auth", "Нет доступа к ИИ.")
        429 -> failure("rate_limit", "Слишком много запросов.")
        in 300..399 -> failure("redirect", "Перенаправление запрещено.")
        in 500..599 -> failure("server", "Сервер недоступен.")
        else -> failure("request", "Ошибка запроса.")
    }

    fun validFinal(payload: JSONObject): Boolean =
        failed(payload) || (payload.has("say") && payload.opt("say") is String &&
            payload.optJSONArray("actions") != null)
}
