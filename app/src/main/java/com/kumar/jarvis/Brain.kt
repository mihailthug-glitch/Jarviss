package com.kumar.jarvis

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object Brain {
    const val DEFAULT_SERVER_URL = "https://kumar-os.duckdns.org"
    fun prefs(ctx: Context) = ctx.getSharedPreferences("kumar", Context.MODE_PRIVATE).apply {
        val savedUrl = getString("url", null)
        if (savedUrl == "https://kumar-bot.ethiodeploy.app") {
            edit().putString("url", DEFAULT_SERVER_URL).apply()
        } else if (savedUrl == null) {
            edit().putString("url", DEFAULT_SERVER_URL).apply()
        }
        // Kumar AI is opt-in: after this migration it stays off until the user enables it.
        if (!getBoolean("manual_ai_default_off_v1", false)) {
            edit().putBoolean("always_listen", false)
                .putBoolean("manual_ai_default_off_v1", true)
                .apply()
        }
        // Keep the floating microphone disabled unless the user explicitly enables it.
        if (!contains("bubble_enabled")) edit().putBoolean("bubble_enabled", false).apply()
    }

    fun ask(ctx: Context, text: String, screen: String, step: Int, history: String, memory: String = "", retry: Boolean = true, screenImage: ByteArray? = null, skillHint: String = ""): JSONObject {
        val p = prefs(ctx)
        val base = (p.getString("url", DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL).trim().trimEnd('/')
        if (base.isBlank()) return AgentConnection.failure("request", "Не задан адрес сервера.")
        val endpoint = try { URL(base) } catch (_: Exception) { null }
        if (endpoint == null || endpoint.protocol != "https" || endpoint.host.isNullOrBlank())
            return AgentConnection.failure("redirect", "Запрос заблокирован: нужен HTTPS адрес.")
        val token = Auth.accessToken(ctx)
        if (token.isBlank()) return AgentConnection.failure("auth", "Сначала войди в аккаунт в настройках приложения.")
        val c = URL("$base/jarvis").openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.requestMethod = "POST"
            c.connectTimeout = 6000
            c.readTimeout = 36_000
            c.doOutput = true
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setRequestProperty("Authorization", "Bearer $token")
            val body = JSONObject()
                .put("text", text.take(2000))
                .put("screen", screen.take(3000))
                .put("step", step.coerceIn(0, 9))
                .put("history", history.takeLast(1500))
                .put("memory", memory.take(2400))
                .put("skill_hint", skillHint.take(2000))
            if (screenImage != null && screenImage.size <= 180_000) {
                body.put("screen_image", Base64.encodeToString(screenImage, Base64.NO_WRAP))
            }
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            if (code in 300..399) return AgentConnection.httpFailure(code)
            if (code == 401) {
                Auth.expireAccess(ctx)
                return if (retry) ask(ctx, text, screen, step, history, memory, retry = false, screenImage = screenImage, skillHint = skillHint)
                else AgentConnection.httpFailure(401)
            }
            if (code != 200) return AgentConnection.httpFailure(code)
            val stream = c.inputStream
            val out = java.io.ByteArrayOutputStream()
            if (stream != null) stream.use { input ->
                val buf = ByteArray(4096)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > 65536) return AgentConnection.failure("invalid_decision", "Ответ сервера слишком большой.")
                }
            }
            val response = String(out.toByteArray(), Charsets.UTF_8)
            return try { JSONObject(response).takeIf(AgentConnection::validFinal) ?: AgentConnection.failure("invalid_decision", "Некорректный ответ.") } catch (_: Exception) { AgentConnection.failure("invalid_decision", "Некорректный ответ.") }
        } catch (_: Exception) {
            return AgentConnection.failure("network", "Нет связи с сервером.").put("stream_error", true)
        } finally { c.disconnect() }
    }


    /**
     * Server-sent events: text deltas arrive before the final action JSON.
     * Returns null only when the streaming route is unavailable, allowing legacy fallback.
     */
    fun askStreaming(
        ctx: Context,
        text: String,
        screen: String,
        step: Int,
        history: String,
        memory: String = "",
        screenImage: ByteArray? = null,
        skillHint: String = "",
        isActive: () -> Boolean = { true },
        onDelta: (String) -> Unit
    ): JSONObject? {
        val p = prefs(ctx)
        val base = (p.getString("url", DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL).trim().trimEnd('/')
        val endpoint = try { URL(base) } catch (_: Exception) { null }
        if (endpoint == null || endpoint.protocol != "https" || endpoint.host.isNullOrBlank()) return null
        val token = Auth.accessToken(ctx)
        if (token.isBlank()) return AgentConnection.failure("auth", "Сначала войди в аккаунт в настройках приложения.")
        val c = URL("$base/jarvis_stream").openConnection() as HttpURLConnection
        val streamedText = StringBuilder()
        fun partialResult(): JSONObject = JSONObject()
            .put("say", streamedText.toString())
            .put("actions", org.json.JSONArray())
            .put("remember", "")
            .put("continue", false)
            .put("stream_error", true)
            .put("error_code", "network")
        val deadline = android.os.SystemClock.elapsedRealtime() + 40_000L
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        Thread {
            while (!finished.get()) {
                if (!isActive() || android.os.SystemClock.elapsedRealtime() >= deadline) { try { c.disconnect() } catch (_: Exception) { }; break }
                try { Thread.sleep(150) } catch (_: InterruptedException) { break }
            }
        }.apply { isDaemon = true; start() }
        try {
            c.instanceFollowRedirects = false
            c.requestMethod = "POST"
            c.connectTimeout = 6000
            // Раньше было 1 с: если сервер не успевал ответить за секунду, поток обрывался и запрос
            // шёл второй раз обычным способом (двойное ожидание). Отмену теперь делает сторож ниже.
            c.readTimeout = 20_000
            c.doOutput = true
            c.setRequestProperty("Accept", "text/event-stream")
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setRequestProperty("Authorization", "Bearer $token")
            val body = JSONObject()
                .put("text", text.take(500))
                .put("screen", screen.take(3000))
                .put("step", step.coerceIn(0, 9))
                .put("history", history.takeLast(1500))
                .put("memory", memory.take(2400))
                .put("skill_hint", skillHint.take(2000))
            if (screenImage != null && screenImage.size <= 180_000) {
                body.put("screen_image", Base64.encodeToString(screenImage, Base64.NO_WRAP))
            }
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            if (code in 300..399) return AgentConnection.httpFailure(code)
            if (code == 401) {
                Auth.expireAccess(ctx)
                return ask(ctx, text, screen, step, history, memory, screenImage = screenImage, skillHint = skillHint)
            }
            if (code == 404 || code == 405 || code == 501) return null
            if (code != 200) return AgentConnection.httpFailure(code)
            val reader = java.io.BufferedReader(java.io.InputStreamReader(c.inputStream, Charsets.UTF_8))
            var eventName = ""
            var finalResult: JSONObject? = null
            while (isActive() && android.os.SystemClock.elapsedRealtime() < deadline) {
                val line = try {
                    reader.readLine()
                } catch (_: java.net.SocketTimeoutException) {
                    if (!isActive()) break
                    continue
                } ?: break
                if (line.startsWith("event:")) {
                    eventName = line.substringAfter(':').trim()
                } else if (line.startsWith("data:")) {
                    val payload = try { JSONObject(line.substringAfter(':').trim()) } catch (_: Exception) { continue }
                    when (eventName) {
                        "delta" -> {
                            val piece = payload.optString("text")
                            if (streamedText.length + piece.length > 16_000) return partialResult()
                            if (piece.isNotEmpty() && isActive()) {
                                streamedText.append(piece)
                                onDelta(piece)
                            }
                        }
                        "final" -> {
                            finalResult = payload.takeIf(AgentConnection::validFinal)
                            break
                        }
                        "error" -> {
                            return partialResult()
                        }
                    }
                }
            }
            if (!isActive()) return JSONObject().put("cancelled", true)
            return finalResult ?: partialResult()
        } catch (_: java.net.SocketTimeoutException) {
            return when {
                !isActive() -> JSONObject().put("cancelled", true)
                else -> partialResult()
            }
        } catch (_: Exception) {
            return when {
                !isActive() -> JSONObject().put("cancelled", true)
                else -> partialResult()
            }
        } finally {
            finished.set(true)
            c.disconnect()
        }
    }

    /** Нейроголос с сервера (MP3). null — недоступно, тогда говорит системный голос. */
    fun tts(ctx: Context, text: String): java.io.File? {
        val base = (prefs(ctx).getString("url", DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL).trim().trimEnd('/')
        val token = Auth.accessToken(ctx)
        if (token.isBlank() || !base.startsWith("https://")) return null
        val c = URL("$base/jarvis_tts").openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.requestMethod = "POST"
            c.connectTimeout = 2500
            c.readTimeout = 8000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setRequestProperty("Authorization", "Bearer $token")
            c.outputStream.use { it.write(JSONObject().put("text", text.take(900)).toString().toByteArray(Charsets.UTF_8)) }
            if (c.responseCode != 200) return null
            val f = java.io.File.createTempFile("tts", ".mp3", ctx.cacheDir)
            var total = 0
            f.outputStream().use { o ->
                c.inputStream.use { i ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = i.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > 3_000_000) { f.delete(); return null }
                        o.write(buf, 0, n)
                    }
                }
            }
            if (total < 500) { f.delete(); return null }
            return f
        } finally { c.disconnect() }
    }

    private fun httpGet(u: String): String? {
        val c = URL(u).openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 5000
            c.readTimeout = 7000
            c.setRequestProperty("User-Agent", "KumarJarviss/1.0")
            if (c.responseCode != 200) null else c.inputStream.use { String(it.readBytes().take(200000).toByteArray(), Charsets.UTF_8) }
        } catch (_: Exception) { null } finally { c.disconnect() }
    }

    /** Запасной ответ без ИИ сервера: короткая выдержка из Википедии. null — не нашли. */
    fun wikiAnswer(question: String): String? {
        val q = question.lowercase()
            .replace(Regex("^(кумар[, ]*)?(скажи|расскажи|объясни|подскажи)?[, ]*(мне)?[, ]*(пожалуйста)?[, ]*(кто такой|кто такая|кто такие|что такое|что такой|что значит|что за|про|о|об)?\\s*"), "")
            .trim(' ', '?', '.', '!')
        if (q.length < 2) return null
        val enc = java.net.URLEncoder.encode(q, "UTF-8")
        val search = httpGet("https://ru.wikipedia.org/w/api.php?action=query&list=search&srlimit=1&format=json&srsearch=$enc") ?: return null
        val title = try {
            JSONObject(search).getJSONObject("query").getJSONArray("search").getJSONObject(0).getString("title")
        } catch (_: Exception) { return null }
        val sum = httpGet("https://ru.wikipedia.org/api/rest_v1/page/summary/" + java.net.URLEncoder.encode(title.replace(' ', '_'), "UTF-8").replace("+", "%20")) ?: return null
        val extract = try { JSONObject(sum).optString("extract") } catch (_: Exception) { "" }
        if (extract.isBlank()) return null
        val sentences = extract.split(Regex("(?<=[.!?])\\s+")).take(2).joinToString(" ")
        return sentences.take(420)
    }

    /** Прогрев DNS/TLS до первого запроса — первая команда уходит быстрее. */
    fun warmUp(ctx: Context) {
        Thread {
            try {
                val base = (prefs(ctx).getString("url", DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL).trim().trimEnd('/')
                if (!base.startsWith("https://")) return@Thread
                val c = URL("$base/").openConnection() as HttpURLConnection
                c.connectTimeout = 4000; c.readTimeout = 4000; c.requestMethod = "HEAD"
                c.responseCode
                c.disconnect()
            } catch (_: Exception) { }
        }.start()
    }

    /** Озвучка с кэшем: короткие фразы («Слушаю», «Готово») берутся с диска без сети. Возвращает (файл, постоянный ли). */
    fun ttsCached(ctx: Context, text: String): Pair<java.io.File, Boolean>? {
        val cacheable = text.length <= 90
        if (cacheable) {
            val key = java.security.MessageDigest.getInstance("SHA-1").digest(text.lowercase().toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
            val dir = java.io.File(ctx.cacheDir, "tts").apply { mkdirs() }
            val f = java.io.File(dir, "c_$key.mp3")
            if (f.exists() && f.length() > 500) return f to true
            val t = tts(ctx, text) ?: return null
            return try {
                dir.listFiles()?.sortedBy { it.lastModified() }?.let { l -> if (l.size > 80) l.take(l.size - 80).forEach { it.delete() } }
                if (t.renameTo(f)) f to true else t to false
            } catch (_: Exception) { t to false }
        }
        val t = tts(ctx, text) ?: return null
        return t to false
    }
}
