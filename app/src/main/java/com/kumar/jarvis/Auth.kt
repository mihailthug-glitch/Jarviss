package com.kumar.jarvis

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Вход по логину и паролю. Пароль нигде не хранится: после входа сервер выдаёт короткий access-токен (1 час)
 * и refresh-токен (90 дней), оба лежат в SecretStore под защитой Android Keystore.
 * Все запросы к серверу берут токен через [accessToken], он сам обновляется.
 */
object Auth {
    private const val ACCESS = "access_encrypted"
    private const val REFRESH = "refresh_encrypted"
    private val lock = Any()

    class Result(val ok: Boolean, val message: String)

    private fun base(ctx: Context): String =
        (Brain.prefs(ctx).getString("url", Brain.DEFAULT_SERVER_URL) ?: Brain.DEFAULT_SERVER_URL).trim().trimEnd('/')

    fun isLoggedIn(ctx: Context): Boolean = SecretStore.get(ctx, REFRESH).isNotBlank()

    fun username(ctx: Context): String = Brain.prefs(ctx).getString("username", "") ?: ""

    fun register(ctx: Context, username: String, password: String): Result = authenticate(ctx, "/auth/register", username, password)

    fun login(ctx: Context, username: String, password: String): Result = authenticate(ctx, "/auth/login", username, password)

    /** Выход: токены стираются на телефоне сразу, на сервере сессия отзывается в фоне. */
    fun logout(ctx: Context) {
        KumarAccessibility.instance?.stopTeaching(discard = true)
        AgentSkills.discard()
        val refresh = SecretStore.get(ctx, REFRESH)
        // Keep the non-secret account binding so locally cached E2EE history
        // remains readable offline and can be safely reused after signing in again.
        // A different username clears the binding in authenticate().
        clear(ctx)
        if (refresh.isBlank()) return
        val app = ctx.applicationContext
        Thread {
            try { post(app, "/auth/logout", JSONObject().put("refresh_token", refresh)) } catch (_: Exception) { }
        }.start()
    }

    /** Действующий access-токен или "" (если не вошли / сессия истекла). Может ходить в сеть: вызывать не из главного потока. */
    fun accessToken(ctx: Context): String = synchronized(lock) {
        val access = SecretStore.get(ctx, ACCESS)
        val exp = Brain.prefs(ctx).getLong("access_exp", 0L)
        if (access.isNotBlank() && System.currentTimeMillis() < exp - 60_000L) return access
        val refresh = SecretStore.get(ctx, REFRESH)
        if (refresh.isBlank()) return ""
        try {
            val (code, json) = post(ctx, "/auth/refresh", JSONObject().put("refresh_token", refresh))
            when {
                code == 200 && json.optString("access_token").isNotBlank() ->
                    if (store(ctx, json)) json.optString("access_token") else ""
                code == 401 -> { clear(ctx); "" }          // сессия отозвана или истекла — нужно войти заново
                else -> if (access.isNotBlank()) access else ""
            }
        } catch (_: Exception) {
            access                                          // нет сети: пробуем со старым токеном
        }
    }

    /** Сервер ответил 401: считаем access-токен просроченным, следующий вызов обновит его. */
    fun expireAccess(ctx: Context) {
        Brain.prefs(ctx).edit().putLong("access_exp", 0L).apply()
    }

    private fun authenticate(ctx: Context, path: String, username: String, password: String): Result {
        val u = username.trim().lowercase()
        if (u.isBlank() || password.isBlank()) return Result(false, "Введи логин и пароль")
        return try {
            val (code, json) = post(ctx, path, JSONObject().put("username", u).put("password", password))
            if (code == 200 && json.optString("access_token").isNotBlank()) {
                if (!store(ctx, json)) {
                    return Result(false, "Не удалось безопасно сохранить сессию. Проверь память телефона и повтори вход.")
                }
                val previousUsername = username(ctx).trim().lowercase()
                val prefs = Brain.prefs(ctx)
                if (previousUsername.isNotBlank() && previousUsername != u) {
                    prefs.edit().remove("e2ee_account_id").remove("e2ee_account_username").apply()
                }
                prefs.edit().putString("username", u).apply()
                Result(true, if (path.endsWith("register")) "Аккаунт создан, ты вошёл как $u" else "Ты вошёл как $u")
            } else {
                Result(false, json.optString("msg").ifBlank { "Ошибка сервера: HTTP $code" })
            }
        } catch (e: Exception) {
            Result(false, "Нет связи с сервером: ${e.message ?: "проверь адрес и интернет"}")
        }
    }

    /** Store both session tokens atomically from the app's point of view. Never report login success
     * when either encrypted write or the expiry metadata commit fails. */
    private fun store(ctx: Context, json: JSONObject): Boolean {
        val access = json.optString("access_token")
        val refresh = json.optString("refresh_token")
        if (access.isBlank() || refresh.isBlank()) return false

        if (!SecretStore.put(ctx, access, ACCESS)) return false
        if (!SecretStore.put(ctx, refresh, REFRESH)) {
            SecretStore.put(ctx, "", ACCESS)
            SecretStore.put(ctx, "", REFRESH)
            return false
        }

        val ttl = json.optLong("expires_in", 3600L).coerceIn(60L, 86400L * 90L)
        val committed = Brain.prefs(ctx).edit()
            .putLong("access_exp", System.currentTimeMillis() + ttl * 1000L)
            .commit()
        if (!committed) {
            SecretStore.put(ctx, "", ACCESS)
            SecretStore.put(ctx, "", REFRESH)
        }
        return committed
    }

    private fun clear(ctx: Context) {
        AgentGoalState.session.clear()
        SecretStore.put(ctx, "", ACCESS)
        SecretStore.put(ctx, "", REFRESH)
        Brain.prefs(ctx).edit().remove("access_exp").apply()
    }

    private fun post(ctx: Context, path: String, body: JSONObject): Pair<Int, JSONObject> {
        val b = base(ctx)
        val url = URL(b + path)
        if (url.protocol != "https" || url.host.isNullOrBlank()) throw IllegalStateException("нужен адрес сервера с HTTPS")
        val c = url.openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.requestMethod = "POST"
            c.connectTimeout = 8000
            c.readTimeout = 15000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setRequestProperty("Accept", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val stream = if (code < 400) c.inputStream else c.errorStream
            val raw = stream?.use { String(it.readBytes().take(65536).toByteArray(), Charsets.UTF_8) }.orEmpty()
            val json = try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
            return code to json
        } finally { c.disconnect() }
    }
}
