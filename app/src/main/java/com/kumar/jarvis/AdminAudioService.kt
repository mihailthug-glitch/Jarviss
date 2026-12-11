package com.kumar.jarvis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * Plays an admin "postcard" audio file from HTTPS URL at a requested volume.
 * Started from FCM (type=admin_audio). Shows a public notification so the user
 * understands what is playing even on the lock screen.
 */
class AdminAudioService : Service() {

    private var player: MediaPlayer? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val url = intent?.getStringExtra(EXTRA_URL).orEmpty()
        val title = intent?.getStringExtra(EXTRA_TITLE).orEmpty()
            .ifBlank { "Вам открытка от администратора!" }
        val volume = (intent?.getFloatExtra(EXTRA_VOLUME, 0.8f) ?: 0.8f).coerceIn(0.05f, 1f)

        if (!url.startsWith("https://")) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        ensureChannel()
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentTitle(title)
            .setContentText("Открытка от администратора")
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        try {
            startForeground(NOTIFICATION_ID, notification)
        } catch (_: Exception) {
            // Older devices / restricted OEMs — continue without FGS if needed.
        }

        acquireWakeLock()
        stopPlayer()

        Thread {
            try {
                val mp = MediaPlayer()
                player = mp
                mp.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                mp.setDataSource(url)
                mp.setVolume(volume, volume)
                mp.setOnCompletionListener {
                    stopSelf()
                }
                mp.setOnErrorListener { _, _, _ ->
                    stopSelf()
                    true
                }
                mp.prepare()
                // Also nudge STREAM_MUSIC so volume is audible on silent-ish devices.
                try {
                    val am = getSystemService(AudioManager::class.java)
                    val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    val target = (max * volume).toInt().coerceIn(1, max)
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                } catch (_: Exception) {
                }
                mp.start()
            } catch (e: Exception)
            {
                Bus.log("AdminAudio: ${e.message}")
                stopSelf()
            }
        }.start()

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopPlayer()
        releaseWakeLock()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    private fun stopPlayer() {
        try {
            player?.setOnCompletionListener(null)
            player?.setOnErrorListener(null)
            if (player?.isPlaying == true) player?.stop()
            player?.release()
        } catch (_: Exception) {
        }
        player = null
    }

    private fun acquireWakeLock() {
        try {
            val pm = getSystemService(PowerManager::class.java)
            val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kumar:admin_audio")
            wl.setReferenceCounted(false)
            wl.acquire(10 * 60 * 1000L)
            wakeLock = wl
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = getSystemService(NotificationManager::class.java)
        if (mgr.getNotificationChannel(CHANNEL_ID) != null) return
        val ch = NotificationChannel(
            CHANNEL_ID,
            "Открытки администратора",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Голосовые открытки от администратора Kumar"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setSound(null, null)
        }
        mgr.createNotificationChannel(ch)
    }

    companion object {
        const val CHANNEL_ID = "kumar_admin_audio"
        private const val NOTIFICATION_ID = 71042
        const val EXTRA_URL = "admin_audio_url"
        const val EXTRA_VOLUME = "admin_audio_volume"
        const val EXTRA_TITLE = "admin_audio_title"

        fun start(context: Context, url: String, volume: Float, title: String) {
            val i = Intent(context, AdminAudioService::class.java)
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_VOLUME, volume)
                .putExtra(EXTRA_TITLE, title)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(i)
                } else {
                    context.startService(i)
                }
            } catch (e: Exception) {
                Bus.log("AdminAudio start: ${e.message}")
            }
        }
    }
}
