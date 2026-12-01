package com.kumar.jarvis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Binder
import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Foreground-process protection and a persistent return-to-call notification. */
class KumarCallService : Service() {
    private var callSession: KumarCallSession? = null
    private var activeCallId: String? = null
    private var apiBaseUrl: String? = null
    private var accessToken: String? = null
    private val network = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val socketClient = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private var signalingSocket: WebSocket? = null
    private var signalingConnecting = false
    private var reconnectDelay = 2500L
    private var reconnectTask: Runnable? = null
    private val pendingSignals = ArrayDeque<String>()
    private var signalingListener: ((JSONObject) -> Unit)? = null

    inner class LocalBinder : Binder() {
        fun adoptSession(session: KumarCallSession) { this@KumarCallService.adoptSession(session) }
        fun clearSession(session: KumarCallSession?) { this@KumarCallService.clearSession(session) }
        fun setActiveCall(callId: String, baseUrl: String, token: String) { this@KumarCallService.setActiveCall(callId, baseUrl, token) }
        fun setSignalingListener(listener: ((JSONObject) -> Unit)?) { this@KumarCallService.signalingListener = listener }
        fun sendCallSignal(kind: String, data: JSONObject) { this@KumarCallService.sendCallSignal(kind, data) }
        fun endCall(notifyServer: Boolean = false) { this@KumarCallService.endCall(notifyServer) }
    }
    private val binder = LocalBinder()

    companion object {
        const val ACTION_START_VOICE = "com.kumar.jarvis.call.START_VOICE"
        const val ACTION_START_VIDEO = "com.kumar.jarvis.call.START_VIDEO"
        const val ACTION_HANGUP = "com.kumar.jarvis.call.HANGUP"
        const val ACTION_HANGUP_EVENT = "com.kumar.jarvis.call.HANGUP_EVENT"
        private const val CHANNEL_ID = "kumar_calls"
        private const val NOTIFICATION_ID = 42
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_VOICE, ACTION_START_VIDEO -> {
                startCallNotification(intent.action == ACTION_START_VIDEO)
                return START_NOT_STICKY
            }
            ACTION_HANGUP -> {
                endCall(notifyServer = true)
                sendBroadcast(Intent(ACTION_HANGUP_EVENT).setPackage(packageName))
                return START_NOT_STICKY
            }
            else -> {
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }
    }

    private fun startCallNotification(video: Boolean) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Звонки Kumar", NotificationManager.IMPORTANCE_LOW)
        )
        val openApp = PendingIntent.getActivity(
            this, NOTIFICATION_ID,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val hangupIntent = PendingIntent.getService(
            this, NOTIFICATION_ID + 1,
            Intent(this, KumarCallService::class.java).setAction(ACTION_HANGUP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle(if (video) "Видеозвонок Kumar активен" else "Звонок Kumar активен")
            .setContentText("Нажми, чтобы вернуться к управлению звонком")
            .setCategory(Notification.CATEGORY_CALL)
            .setContentIntent(openApp)
            .addAction(
                Notification.Action.Builder(
                    null,
                    "Завершить",
                    hangupIntent
                ).build()
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

        if (Build.VERSION.SDK_INT >= 30) {
            var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (video) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            startForeground(NOTIFICATION_ID, notification, types)
        } else if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun adoptSession(session: KumarCallSession) {
        if (callSession !== session) callSession?.close()
        callSession = session
    }

    private fun clearSession(session: KumarCallSession?) {
        if (session == null || callSession === session) {
            callSession?.close()
            callSession = null
        }
    }

    private fun setActiveCall(callId: String, baseUrl: String, token: String) {
        val normalizedBase = baseUrl.trimEnd('/')
        val changed = activeCallId != callId || apiBaseUrl != normalizedBase || accessToken != token
        activeCallId = callId
        apiBaseUrl = normalizedBase
        accessToken = token
        if (changed) connectSignaling()
    }

    /** The foreground service owns the call-only WebSocket, independently of MessengerView. */
    private fun connectSignaling() {
        if (activeCallId.isNullOrBlank() || signalingSocket != null || signalingConnecting) return
        val base = apiBaseUrl ?: return
        val token = accessToken ?: return
        signalingConnecting = true
        network.execute {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL("$base/jarvis/messenger/ws-ticket").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8000
                    readTimeout = 8000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $token")
                }
                val status = connection.responseCode
                val raw = (if (status in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val json = if (raw.isBlank()) JSONObject() else JSONObject(raw)
                if (status !in 200..299 || !json.optBoolean("ok")) {
                    throw IllegalStateException(json.optString("msg", "Не удалось получить билет сигнализации"))
                }
                val ticket = URLEncoder.encode(json.optString("ticket"), "UTF-8")
                val wsBase = base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
                val request = Request.Builder().url("$wsBase/jarvis/messenger/ws?ticket=$ticket").build()
                handler.post {
                    if (activeCallId == null) {
                        signalingConnecting = false
                        return@post
                    }
                    signalingSocket = socketClient.newWebSocket(request, object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            handler.post {
                                if (signalingSocket === webSocket) {
                                    signalingConnecting = false
                                    reconnectDelay = 2500L
                                    flushPendingSignals()
                                    dispatchSignalingEvent(JSONObject().put("t", "hello"))
                                }
                            }
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            try {
                                val event = JSONObject(text)
                                if (event.optString("t") in setOf(
                                        "call_joined", "call_signal", "call_left", "call_ended", "call_error"
                                    )
                                ) handler.post { dispatchSignalingEvent(event) }
                            } catch (_: Exception) { }
                        }

                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            handler.post {
                                if (signalingSocket === webSocket) signalingSocket = null
                                signalingConnecting = false
                                scheduleSignalingReconnect()
                            }
                        }

                        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                            handler.post {
                                if (signalingSocket === webSocket) signalingSocket = null
                                signalingConnecting = false
                                scheduleSignalingReconnect()
                            }
                        }
                    })
                }
            } catch (_: Exception) {
                handler.post {
                    signalingConnecting = false
                    scheduleSignalingReconnect()
                }
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun dispatchSignalingEvent(event: JSONObject) {
        signalingListener?.invoke(event)
    }

    private fun sendCallSignal(kind: String, data: JSONObject) {
        val id = activeCallId ?: return
        val wire = JSONObject().put("t", "call_signal").put("call_id", id)
            .put("kind", kind).put("data", data).toString()
        val ws = signalingSocket
        if (ws == null || !ws.send(wire)) {
            if (pendingSignals.size >= 256) pendingSignals.removeFirst()
            pendingSignals.addLast(wire)
            if (!signalingConnecting) connectSignaling()
        }
    }

    private fun flushPendingSignals() {
        val ws = signalingSocket ?: return
        while (pendingSignals.isNotEmpty()) {
            if (!ws.send(pendingSignals.first())) break
            pendingSignals.removeFirst()
        }
    }

    private fun scheduleSignalingReconnect() {
        if (activeCallId == null) return
        reconnectTask?.let { handler.removeCallbacks(it) }
        val delay = reconnectDelay
        reconnectDelay = (reconnectDelay * 2).coerceAtMost(30000L)
        val task = Runnable { connectSignaling() }
        reconnectTask = task
        handler.postDelayed(task, delay)
    }

    private fun closeSignaling() {
        reconnectTask?.let { handler.removeCallbacks(it) }
        reconnectTask = null
        signalingSocket?.close(1000, "Call ended")
        signalingSocket = null
        signalingConnecting = false
        pendingSignals.clear()
    }

    private fun endCall(notifyServer: Boolean) {
        if (notifyServer) sendLeaveRequest()
        closeSignaling()
        activeCallId = null
        apiBaseUrl = null
        accessToken = null
        clearSession(null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Notification hangup also releases the server-side call when the UI is gone. */
    private fun sendLeaveRequest() {
        val id = activeCallId ?: return
        val base = apiBaseUrl ?: return
        val token = accessToken ?: return
        network.execute {
            val body = org.json.JSONObject().put("action", "leave").put("call_id", id)
                .toString().toByteArray(Charsets.UTF_8)
            // A transient radio handoff must not leave the remote participant ringing.
            for (attempt in 0 until 3) {
                var connection: HttpURLConnection? = null
                try {
                    connection = (URL(base + "/jarvis/messenger/call").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 5000
                        readTimeout = 5000
                        doOutput = true
                        setRequestProperty("Authorization", "Bearer " + token)
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    }
                    connection.outputStream.use { it.write(body) }
                    val status = connection.responseCode
                    if (status in 200..299 || status in 400..499) break
                } catch (_: Exception) {
                    // Retry below; the peer-side timeout remains the final fallback.
                } finally {
                    connection?.disconnect()
                }
                if (attempt < 2) {
                    try { Thread.sleep(500L * (attempt + 1)) } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        closeSignaling()
        activeCallId = null
        apiBaseUrl = null
        accessToken = null
        signalingListener = null
        clearSession(null)
        network.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder = binder
}
