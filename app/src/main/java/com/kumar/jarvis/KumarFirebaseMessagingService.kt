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
        if (type == "admin_audio") {
            handleAdminAudio(data)
            return
        }
        if (type == "missed_call") { showMissedCall(data); return }
        if (type == "message") { showMessage(data); return }
        if (type == "app_update") { showAppUpdate(data); return }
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
            .setFullScreenIntent(pendingIntent, true)
            .setTimeoutAfter(60_000L)
            .setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))
            .addAction(Notification.Action.Builder(null, "Отклонить", PendingIntent.getBroadcast(
                this, callId.hashCode(),
                Intent(this, CallActionReceiver::class.java).setAction(CallActionReceiver.ACTION_DECLINE).putExtra(EXTRA_CALL_ID, callId),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build())
            .addAction(Notification.Action.Builder(null, "Ответить", pendingIntent).build())
            .build()

        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(callId.hashCode(), notification)
    }

    /** New APKs: download + play. Notification is also shown by FCM / service. */
    private fun handleAdminAudio(data: Map<String, String>) {
        val url = data["audio_url"].orEmpty()
        if (!url.startsWith("https://")) return
        val volume = data["volume"]?.toFloatOrNull()?.coerceIn(0.05f, 1f) ?: 0.8f
        val title = data["title"].orEmpty().ifBlank { "Вам открытка от администратора!" }
        // Visible notification even if MediaPlayer fails (OEM battery limits).
        try {
            val mgr = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && mgr.getNotificationChannel(AdminAudioService.CHANNEL_ID) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(
                        AdminAudioService.CHANNEL_ID,
                        "Открытки администратора",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply { lockscreenVisibility = Notification.VISIBILITY_PUBLIC }
                )
            }
            val open = PendingIntent.getActivity(
                this, 71043,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            mgr.notify(
                71043,
                Notification.Builder(this, AdminAudioService.CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
                    .setContentTitle(title)
                    .setContentText("Открытка от администратора")
                    .setAutoCancel(true)
                    .setContentIntent(open)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .build()
            )
        } catch (_: Exception) {
        }
        AdminAudioService.start(applicationContext, url, volume, title)
    }

    private fun showMessage(data: Map<String, String>) {
        val convId = data["conv_id"].orEmpty()
        if (convId.isBlank()) return
        val sound = data["sound"] != "false"
        val channelId = if (sound) MESSAGE_SOUND_CHANNEL_ID else MESSAGE_SILENT_CHANNEL_ID
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.getNotificationChannel(channelId) == null) {
            val channel = NotificationChannel(
                channelId,
                if (sound) "Сообщения Kumar со звуком" else "Сообщения Kumar без звука",
                NotificationManager.IMPORTANCE_HIGH
            )
            if (!sound) {
                channel.setSound(null, null)
                channel.enableVibration(false)
            }
            manager.createNotificationChannel(channel)
        }
        val sender = data["sender_name"].orEmpty().ifBlank { "Новое сообщение" }
        val preview = data["preview"].orEmpty().ifBlank { "Новое сообщение" }
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_MESSAGE_PUSH, true)
            putExtra(EXTRA_MESSAGE_CONVERSATION_ID, convId)
        }
        val pending = PendingIntent.getActivity(
            this, ("message:$convId").hashCode(), openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        manager.notify(("message:$convId").hashCode(), Notification.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(sender)
            .setContentText(preview)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setGroup("kumar_messages")
            .build())
    }

    private fun showAppUpdate(data: Map<String, String>) {
        val build = data["build"]?.toIntOrNull() ?: return
        if (build <= Updater.currentBuild(this)) return
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        if (prefs.getInt("update_notified", 0) >= build) return
        prefs.edit().putInt("update_notified", build).apply()
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.getNotificationChannel(UPDATE_CHANNEL_ID) == null) {
            manager.createNotificationChannel(NotificationChannel(UPDATE_CHANNEL_ID, "Обновления Kumar", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val link = data["apk_url"].orEmpty().ifBlank { data["page_url"].orEmpty() }
        val open = if (link.startsWith("https://")) Intent(Intent.ACTION_VIEW, android.net.Uri.parse(link))
            else Intent(this, MainActivity::class.java)
        val pending = PendingIntent.getActivity(this, 7001, open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(7001, Notification.Builder(this, UPDATE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Вышла новая версия Kumar")
            .setContentText("Сборка $build. Нажми, чтобы скачать и установить.")
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build())
    }

    private fun showMissedCall(data: Map<String, String>) {
        val callId = data["call_id"].orEmpty()
        val manager = getSystemService(NotificationManager::class.java)
        if (callId.isNotBlank()) manager.cancel(callId.hashCode())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.getNotificationChannel(MISSED_CHANNEL_ID) == null) {
            manager.createNotificationChannel(NotificationChannel(MISSED_CHANNEL_ID, "Пропущенные звонки Kumar", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val caller = data["caller_name"].orEmpty().ifBlank { "Пользователь Kumar" }
        val video = data["video"] == "true"
        val open = PendingIntent.getActivity(
            this, ("missed" + callId).hashCode(),
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, MISSED_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_call_missed)
            .setContentTitle(if (video) "Пропущенный видеозвонок" else "Пропущенный звонок")
            .setContentText(caller)
            .setCategory(Notification.CATEGORY_MISSED_CALL)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        manager.notify(("missed" + callId).hashCode(), n)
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
        private const val MISSED_CHANNEL_ID = "kumar_missed_calls"
        private const val UPDATE_CHANNEL_ID = "kumar_updates"
        private const val MESSAGE_SOUND_CHANNEL_ID = "kumar_messages_sound"
        private const val MESSAGE_SILENT_CHANNEL_ID = "kumar_messages_silent"

        const val EXTRA_CALL_ID = "kumar.push.call_id"
        const val EXTRA_CONVERSATION_ID = "kumar.push.conv_id"
        const val EXTRA_CALLER_NAME = "kumar.push.caller_name"
        const val EXTRA_CALL_VIDEO = "kumar.push.video"
        const val EXTRA_CALL_PUSH = "kumar.push.incoming"
        const val EXTRA_MESSAGE_PUSH = "kumar.push.message"
        const val EXTRA_MESSAGE_CONVERSATION_ID = "kumar.push.message_conv_id"

        fun storedToken(context: android.content.Context): String =
            context.getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_TOKEN, "").orEmpty()
    }
}
