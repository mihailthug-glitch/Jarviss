package com.kumar.jarvis

import android.content.Context
import com.google.firebase.messaging.FirebaseMessaging
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object KumarPushRegistration {
    fun sync(context: Context) {
        val app = context.applicationContext
        if (!Auth.isLoggedIn(app)) return
        FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
            if (token.isNullOrBlank()) return@addOnSuccessListener
            Thread { register(app, token) }.start()
        }
    }

    private fun register(context: Context, token: String) {
        val access = Auth.accessToken(context)
        if (access.isBlank()) return
        val base = (Brain.prefs(context).getString("url", Brain.DEFAULT_SERVER_URL)
            ?: Brain.DEFAULT_SERVER_URL).trim().trimEnd('/')
        val connection = (URL("$base/jarvis/messenger/push-token").openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 8000
            connection.readTimeout = 10000
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer $access")
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val body = JSONObject().put("action", "register").put("token", token)
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (connection.responseCode in 200..299) {
                context.getSharedPreferences("kumar_fcm", Context.MODE_PRIVATE)
                    .edit().putString("registered_token", token).apply()
            }
        } catch (_: Exception) {
            // Retried on the next activity resume.
        } finally {
            connection.disconnect()
        }
    }
}
