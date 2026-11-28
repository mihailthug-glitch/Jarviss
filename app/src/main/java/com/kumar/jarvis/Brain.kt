package com.kumar.jarvis

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object Brain {
    fun prefs(ctx: Context) = ctx.getSharedPreferences("kumar", Context.MODE_PRIVATE)

    fun ask(ctx: Context, text: String, screen: String, step: Int, history: String): JSONObject {
        val p = prefs(ctx)
        val base = (p.getString("url", "") ?: "").trim().trimEnd('/')
        if (base.isBlank()) return JSONObject().put("say", "Не задан адрес сервера.")
        val endpoint = try { URL(base) } catch (_: Exception) { null }
        if (endpoint == null || endpoint.protocol != "https" || endpoint.host.isNullOrBlank())
            return JSONObject().put("say", "Запрос заблокирован: нужен HTTPS адрес.")
        val c = URL("$base/jarvis").openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.requestMethod = "POST"
            c.connectTimeout = 15000
            c.readTimeout = 60000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val token = SecretStore.get(ctx)
            if (token.isNotBlank()) c.setRequestProperty("Authorization", "Bearer $token")
            val body = JSONObject().put("text", text).put("screen", screen).put("step", step).put("history", history)
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            if (code in 300..399) return JSONObject().put("say", "Перенаправление сервера заблокировано.")
            val stream = if (code < 400) c.inputStream else c.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
            return try { JSONObject(response) } catch (_: Exception) { JSONObject().put("say", "Ошибка ответа сервера: $code") }
        } finally { c.disconnect() }
    }
}