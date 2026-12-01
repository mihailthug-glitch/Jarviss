package com.kumar.jarvis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.media.RingtoneManager
import android.os.Build
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * Receives data-only Kumar push messages. The token is stored locally for the
 * authenticated registration step that is added alongside the backend endpoint.
 */
class KumarFirebaseMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        getSharedPreferences(PREFS, MODE_PRIVATE)
            .edit()
            .putString(KEY_TOKEN, token)
            .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
            .apply()
        KumarPushRegistration.sync(this)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        val type = data["type"] ?: data["event"] ?: return
        if (type != "incoming_call" && type != "call_invite") return

        val callId = data["call_id"].orEmpty()
        if (callId.isBlank()) return

        val channelId = ensureCallChannel()
        val caller = data["caller_name"].orEmpty().ifBlank { "Пользователь Kumar" }
        val video = data["video"] == "true" || data["video"] == "1"
        val title = if (video) "Видеозвонок от $caller" else "Входящий звонок от $caller"
        val text = data["body"].orEmpty().ifBlank { "Нажми, чтобы открыть Kumar и ответить" }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_CALL_ID, callId)
            putExtra(EXTRA_CONVERSATION_ID, data["conv_id"].orEmpty())
            putExtra(EXTRA_CALLER_NAME, caller)
            putExtra(EXTRA_CALL_VIDEO, video)
            putExtra(EXTRA_CALL_PUSH, true)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            callId.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(Notification.CATEGORY_CALL)
            .setPriority(Notification.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))
            .build()

        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(callId.hashCode(), notification)
    }

    private fun ensureCallChannel(): String {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            manager.getNotificationChannel(KUMAR_CALL_CHANNEL_ID) == null
        ) {
            val channel = NotificationChannel(
                KUMAR_CALL_CHANNEL_ID,
                "Входящие звонки Kumar",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Уведомления о входящих голосовых и видеозвонках"
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE), null)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(channel)
        }
        return KUMAR_CALL_CHANNEL_ID
    }

    companion object {
        private const val PREFS = "kumar_fcm"
        private const val KEY_TOKEN = "registration_token"
        private const val KEY_UPDATED_AT = "registration_token_updated_at"
        private const val KUMAR_CALL_CHANNEL_ID = "kumar_incoming_calls"

        const val EXTRA_CALL_ID = "kumar.push.call_id"
        const val EXTRA_CONVERSATION_ID = "kumar.push.conv_id"
        const val EXTRA_CALLER_NAME = "kumar.push.caller_name"
        const val EXTRA_CALL_VIDEO = "kumar.push.video"
        const val EXTRA_CALL_PUSH = "kumar.push.incoming"

        fun storedToken(context: android.content.Context): String =
            context.getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_TOKEN, "").orEmpty()
    }
}
