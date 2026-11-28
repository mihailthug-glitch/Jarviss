package com.kumar.jarvis

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object Brain {
    fun prefs(ctx: Context) = ctx.getSharedPreferences("kumar", Context.MODE_PRIVATE)

    /** Отправляет команду на сервер бота (/jarvis) и возвращает JSON: say, actions, continue. */
    fun ask(ctx: Context, text: String, screen: String, step: Int, history: String): JSONObject {
        val p = prefs(ctx)
        val base = (p.getString("url", "") ?: "").trim().trimEnd('/')
        val token = (p.getString("token", "") ?: "").trim()
        if (base.isEmpty()) return JSONObject().put("say", "Не задан адрес сервера в настройках.")
        val c = URL("$base/jarvis").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15000
            c.readTimeout = 60000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setRequestProperty("Authorization", "Bearer $token")
            val body = JSONObject()
                .put("text", text).put("screen", screen)
                .put("step", step).put("history", history)
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val stream = if (code < 400) c.inputStream else c.errorStream
            val resp = stream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
            return try {
                JSONObject(resp)
            } catch (e: Exception) {
                JSONObject().put("say", "Сервер ответил странно, код $code.")
            }
        } finally {
            c.disconnect()
        }
    }
}
