package com.kumar.jarvis

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** "Отклонить" button of the incoming-call notification: tells the server and dismisses the notification. */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_DECLINE) return
        val callId = intent.getStringExtra(KumarFirebaseMessagingService.EXTRA_CALL_ID).orEmpty()
        if (callId.isBlank()) return
        context.getSystemService(NotificationManager::class.java).cancel(callId.hashCode())
        val app = context.applicationContext
        val pending = goAsync()
        Thread {
            try {
                val token = Auth.accessToken(app)
                val base = (Brain.prefs(app).getString("url", Brain.DEFAULT_SERVER_URL) ?: Brain.DEFAULT_SERVER_URL).trim().trimEnd('/')
                if (token.isNotBlank() && base.startsWith("https://")) {
                    val c = URL("$base/jarvis/messenger/call").openConnection() as HttpURLConnection
                    try {
                        c.instanceFollowRedirects = false
                        c.requestMethod = "POST"
                        c.connectTimeout = 6000
                        c.readTimeout = 8000
                        c.doOutput = true
                        c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        c.setRequestProperty("Authorization", "Bearer $token")
                        c.outputStream.use { it.write(JSONObject().put("action", "decline").put("call_id", callId).toString().toByteArray()) }
                        c.responseCode
                    } finally { c.disconnect() }
                }
            } catch (_: Exception) {
            } finally { pending.finish() }
        }.start()
    }

    companion object { const val ACTION_DECLINE = "com.kumar.jarvis.CALL_DECLINE" }
}
