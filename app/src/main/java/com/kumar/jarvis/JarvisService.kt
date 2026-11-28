package com.kumar.jarvis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.widget.Toast
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.Executors

class JarvisService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val ACTION_STOP = "com.kumar.jarvis.STOP"
        @Volatile var running = false
        private val WAKE = Regex("(кумар|кумер|кумор|kumar|kumaar)", RegexOption.IGNORE_CASE)
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var rec: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speaking = false
    private var awaiting = false
    @Volatile private var busy = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        tts = TextToSpeech(this, this)
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            Bus.log("Озвучка недоступна (проверь движок TTS)")
            return
        }
        tts?.language = Locale("ru", "RU")
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { afterSpeech() }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { afterSpeech() }
        })
        ttsReady = true
    }

    private fun afterSpeech() = main.post {
        speaking = false
        if (!busy) listen()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_STICKY
        startInForeground()
        running = true
        Bus.log("Кумар запущен. Привет! Я на связи.")
        Toast.makeText(this, "💎 Кумар запущен", Toast.LENGTH_SHORT).show()
        main.post { listen() }
        return START_STICKY
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("kumar", "Кумар", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            this, 0, Intent(this, JarvisService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, "kumar")
            .setContentTitle("Кумар слушает")
            .setContentText("Скажи «Кумар» и команду")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_pause, "Стоп", stop).build())
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(1, n)
        }
    }

    private fun listen() {
        if (!running || speaking || busy) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Bus.log("Нет сервиса распознавания речи (нужен Google)")
            return
        }
        rec?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(this)
        rec = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onError(error: Int) {
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    Bus.log("Нет разрешения на микрофон")
                    return
                }
                val delay = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1500L else 400L
                main.postDelayed({ listen() }, delay)
            }
            override fun onResults(results: Bundle?) {
                val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
                handle(list)
            }
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        r.startListening(i)
    }

    private fun handle(heard: List<String>) {
        if (heard.isEmpty()) { listen(); return }
        var command: String? = null
        if (awaiting) {
            command = heard[0]
            awaiting = false
        } else {
            for (h in heard) {
                val m = WAKE.find(h) ?: continue
                command = h.substring(m.range.last + 1).trim(' ', ',', '.', '!', '?')
                if (command.isEmpty()) {
                    awaiting = true
                    Bus.log("Услышал «Кумар», жду команду")
                    say("Слушаю")
                    return
                }
                break
            }
        }
        if (command.isNullOrBlank()) { listen(); return }
        Bus.log("Команда: $command")
        process(command)
    }

    private fun process(command: String) {
        busy = true
        worker.execute {
            var history = ""
            try {
                for (step in 0 until 6) {
                    // Privacy-first: never transmit screen contents to the remote model.
                    val screen = if (Brain.prefs(this).getBoolean("share_screen_context", false)) {
                        KumarAccessibility.instance?.dump().orEmpty().take(1800)
                    } else ""
                    val r = Brain.ask(this, command, screen, step, history)
                    val phrase = r.optString("say")
                    if (phrase.isNotBlank()) { Bus.log("Кумар: $phrase"); say(phrase) }
                    val acts = r.optJSONArray("actions")
                    if (acts != null) {
                        for (k in 0 until acts.length()) {
                            val a = acts.optJSONObject(k) ?: continue
                            val res = Actions.run(this, a)
                            Bus.log("→ ${a.optString("type")}: $res")
                            history += "${a.optString("type")}: $res; "
                        }
                    }
                    if (!r.optBoolean("continue", false)) break
                    Thread.sleep(1200)
                }
            } catch (e: Exception) {
                Bus.log("Ошибка: ${e.message}")
                say("Сорян, братан, что-то сломалось")
            } finally {
                busy = false
                main.post { if (!speaking) listen() }
            }
        }
    }

    private fun say(text: String) {
        main.post {
            if (!ttsReady) return@post
            speaking = true
            rec?.cancel()
            tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "u" + System.nanoTime())
        }
    }

    override fun onDestroy() {
        running = false
        rec?.destroy()
        tts?.shutdown()
        worker.shutdownNow()
        Bus.log("Кумар остановлен")
        Toast.makeText(this, "Кумар остановлен", Toast.LENGTH_SHORT).show()
        super.onDestroy()
    }
}
