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

/** Foreground-process protection and a persistent return-to-call notification. */
class KumarCallService : Service() {
    private var callSession: KumarCallSession? = null

    inner class LocalBinder : Binder() {
        fun adoptSession(session: KumarCallSession) { this@KumarCallService.adoptSession(session) }
        fun clearSession(session: KumarCallSession?) { this@KumarCallService.clearSession(session) }
        fun endCall() { this@KumarCallService.endCall() }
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
                endCall()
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

    private fun endCall() {
        clearSession(null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        clearSession(null)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder = binder
}
