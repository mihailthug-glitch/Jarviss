package com.kumar.jarvis

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object Brain {
    const val DEFAULT_SERVER_URL = "https://kumar-bot.ethiodeploy.app"
    fun prefs(ctx: Context) = ctx.getSharedPreferences("kumar", Context.MODE_PRIVATE).apply {
        if (!contains("url")) edit().putString("url", DEFAULT_SERVER_URL).apply()
    }

    fun ask(ctx: Context, text: String, screen: String, step: Int, history: String): JSONObject {
        val p = prefs(ctx)
        val base = (p.getString("url", DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL).trim().trimEnd('/')
        if (base.isBlank()) return JSONObject().put("say", "Не задан адрес сервера.")
        val endpoint = try { URL(base) } catch (_: Exception) { null }
        if (endpoint == null || endpoint.protocol != "https" || endpoint.host.isNullOrBlank())
            return JSONObject().put("say", "Запрос заблокирован: нужен HTTPS адрес.")
        val token = SecretStore.get(ctx)
        if (token.isBlank()) return JSONObject().put("say", "Сначала задай токен сервера в настройках.")
        val c = URL("$base/jarvis").openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.requestMethod = "POST"
            c.connectTimeout = 6000
            c.readTimeout = 25000
            c.doOutput = true
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setRequestProperty("Authorization", "Bearer $token")
            val body = JSONObject()
                .put("text", text.take(2000))
                .put("screen", screen.take(1800))
                .put("step", step.coerceIn(0, 5))
                .put("history", history.take(1000))
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            if (code in 300..399) return JSONObject().put("say", "Перенаправление сервера заблокировано.")
            val stream = if (code < 400) c.inputStream else c.errorStream
            val out = java.io.ByteArrayOutputStream()
            if (stream != null) stream.use { input ->
                val buf = ByteArray(4096)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > 65536) return JSONObject().put("say", "Ответ сервера слишком большой и был отклонён.")
                }
            }
            val response = String(out.toByteArray(), Charsets.UTF_8)
            return try { JSONObject(response) } catch (_: Exception) { JSONObject().put("say", "Ошибка ответа сервера: $code") }
        } finally { c.disconnect() }
    }
}