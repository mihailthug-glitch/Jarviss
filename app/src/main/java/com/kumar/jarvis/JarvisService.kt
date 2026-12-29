package com.kumar.jarvis

import com.kumar.jarvis.wakeword.KumarSherpaWakeEngine


import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.media.AudioManager
import android.os.Handler
import android.os.SystemClock
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.AudioAttributes as Media3AudioAttributes
import androidx.media3.exoplayer.ExoPlayer
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.Executors

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class JarvisService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val ACTION_STOP = "com.kumar.jarvis.STOP"
        const val ACTION_LISTEN = "com.kumar.jarvis.LISTEN"
        const val ACTION_CANCEL = "com.kumar.jarvis.CANCEL"
        const val ACTION_PREVIEW_VOICE = "com.kumar.jarvis.PREVIEW_VOICE"
        const val VOICE_PREVIEW_TEXT = "Ну что, бро? Кумар на связи. Говори, что нужно сделать. Разберёмся спокойно — без лишних слов."
        /** A command typed in the app; handled exactly like a recognized voice command. */
        const val ACTION_COMMAND = "com.kumar.jarvis.COMMAND"
        const val EXTRA_TEXT = "text"
        @Volatile var running = false
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var screenInteractive = true
    private var screenReceiverRegistered = false
    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> pauseVoiceForScreenOff()
                Intent.ACTION_SCREEN_ON -> resumeVoiceForScreenOn()
            }
        }
    }
    private var rec: SpeechRecognizer? = null
    private var wakeEngine: KumarSherpaWakeEngine? = null
    @Volatile private var wakeCommandPending = false
    @Volatile private var wakeEngineFailed = false
    private var wakeRetryPending = false
    private var wakeRetryCount = 0
    private var textOnlySession = false
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speaking = false
    private var awaiting = false
    private var listening = false
    private var retryPending = false
    @Volatile private var busy = false
    @Volatile private var taskGeneration = 0
    private var audioMon: AudioDeviceMonitor? = null
    private var followUp = false
    /** Окно «слушаю дальше» после выполненной команды: тишина в нём — не ошибка. */
    @Volatile private var autoFollow = false
    private var awaitingUntil = 0L
    private var beepsMuted = false
    private var retriedOnce = false
    private var useNetworkRecognizerFallback = false
    private var recognizerModeLogged = false
    @Volatile private var speakGen = 0
    private val neuralQueue = java.util.ArrayDeque<String>()
    private var neuralQueueActive = false
    @Volatile private var streamPlayer: ExoPlayer? = null
    private var bargeRec: SpeechRecognizer? = null
    private var bargeRestarts = 0
    private var lastPartial = ""
    private var lastPartialAt = 0L
    private var lastVoiceAt = 0L
    private var speechEndedAt = 0L
    private fun whisper() = Brain.prefs(this).getBoolean("whisper", false)
    private fun voiceVol() = if (whisper()) 0.3f else 1f
    private fun bargeEnabled() = Brain.prefs(this).getBoolean("barge_in", false)
    private fun convoOn() = Brain.prefs(this).getBoolean("conversation", true)

    /** Свой детектор конца фразы: если текст не меняется ~1.1 с — завершаем запись, кнопку жать не нужно. */
    private val silenceCheck = object : Runnable {
        override fun run() {
            val r = rec ?: return
            if (lastPartial.isNotBlank()) {
                val lastActivity = maxOf(lastPartialAt, lastVoiceAt)
                val gap = SystemClock.elapsedRealtime() - lastActivity
                if (gap > (if (whisper()) 1300L else 900L)) {
                    try { r.stopListening() } catch (_: Exception) { }
                    return
                }
            }
            main.postDelayed(this, 200)
        }
    }

    /** Заглушаем только системные писки, музыку/голос не трогаем (нужно для «Кумар, стоп» во время ответа). */
    private fun muteSoft() {
        try {
            val am = getSystemService(AudioManager::class.java)
            am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_MUTE, 0)
            am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_MUTE, 0)
        } catch (_: Exception) { }
    }

    private fun stopBarge() {
        val b = bargeRec ?: return
        bargeRec = null
        try { b.cancel() } catch (_: Exception) { }
        try { b.destroy() } catch (_: Exception) { }
    }

    /** Пока Кумар говорит, слушаем «Кумар, стоп». */
    private fun startBarge() {
        if (!running || !screenInteractive || !speaking || !bargeEnabled() || bargeRec != null) return
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return
        if (bargeRestarts > 60) return
        try {
            muteSoft()
            val inst = SpeechRecognizer.createSpeechRecognizer(this)
            bargeRec = inst
            fun check(b: Bundle?, finalResult: Boolean = false): Boolean {
                val list = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return false
                val candidates = list.map { it.trim() }.filter { it.isNotBlank() }
                if (candidates.isEmpty()) return false
                if (candidates.any { VoiceCommandText.isStopCommand(it) }) {
                    Bus.log("Перебил: «Кумар, стоп»")
                    stopBarge(); cancelAll(); return true
                }
                val command = VoiceCommandText.bestCommand(candidates, wakeRequired = true)
                if (command != null) {
                    // Execute a new command only after a final result, never from a truncated partial transcript.
                    if (finalResult) {
                        Bus.log(if (command.isBlank()) "Перебил ответ словом активации" else "Перебил ответ новой командой: $command")
                        interruptSpeechForCommand()
                        handle(candidates)
                        return true
                    }
                }
                return false
            }
            fun again() {
                if (bargeRec === inst) { bargeRec = null; try { inst.destroy() } catch (_: Exception) { } }
                bargeRestarts++
                main.postDelayed({ startBarge() }, 350)
            }
            inst.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
                override fun onPartialResults(partialResults: Bundle?) { check(partialResults) }
                override fun onResults(results: Bundle?) { if (!check(results, true)) again() }
                override fun onError(error: Int) { again() }
            })
            inst.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            )
        } catch (e: Exception) { bargeRec = null; Bus.log("Перебивание: ${e.message}") }
    }

    /** One output owner: stop TTS, neural playback and queued phrases before another answer starts. */
    private fun stopSpeechOutput() {
        neuralQueue.clear()
        neuralQueueActive = false
        speakGen++
        try { tts?.stop() } catch (_: Exception) { }
        try { streamPlayer?.stop(); streamPlayer?.release() } catch (_: Exception) { }
        streamPlayer = null
        speaking = false
        stopBarge()
        bargeRestarts = 0
        abandonSpeechFocus()
        unmuteBeeps()
    }

    /** Stop only the current answer, preserving the service so a new spoken command can run. */
    private fun interruptSpeechForCommand() {
        taskGeneration++
        busy = false
        stopSpeechOutput()
    }

    private fun neuralOn() = Brain.prefs(this).getBoolean("neural_voice", true)

    /**
     * Queue local TTS responses. Multi-step AI requests may return several phrases;
     * starting a new ExoPlayer for each phrase used to release and cut off the previous one.
     */
    private fun sayNeural(text: String, expectedTaskGeneration: Int? = null) {
        if (text.isBlank()) return
        main.post {
            if (!running || (expectedTaskGeneration != null && expectedTaskGeneration != taskGeneration)) return@post
            neuralQueue.addLast(text)
            if (!neuralQueueActive) {
                neuralQueueActive = true
                playNextNeural()
            }
        }
    }

    /** Starts exactly one queued phrase. The next phrase starts only after this one ends. */
    private fun playNextNeural() {
        val text = neuralQueue.pollFirst()
        if (text.isNullOrBlank()) {
            neuralQueueActive = false
            afterSpeech()
            return
        }

        // TTS fallback and neural playback must never speak over one another.
        try { tts?.stop() } catch (_: Exception) { }
        speaking = true
        val gen = ++speakGen
        val speechRequestedAt = SystemClock.elapsedRealtime()
        Bubble.setState(Bubble.State.SPEAKING)
        AssistantCard.speaking(this)
        unmuteBeeps()
        try { rec?.cancel() } catch (_: Exception) { }

        if (!neuralOn()) {
            say(text)
            return
        }

        // A voice profile sends no text to any provider: only the verified
        // model is downloaded once. Keep installed Signature/Dmitri as local
        // backups, then use an installed offline Android voice.
        val profile = LocalPiperTts.selected(this)
        val needsDownload = !LocalPiperTts.isModelInstalled(this, profile)
        if (needsDownload) {
            Bus.log("Загружаю локальный голос ${profile.label}. Прогресс виден в уведомлении Кумара.")
            updateVoiceDownloadNotification(0)
        }
        LocalPiperTts.synthesize(
            this, text, profile = profile,
            onProgress = { percent ->
                if (needsDownload && gen == speakGen && running) updateVoiceDownloadNotification(percent)
            }
        ) { file, error ->
            if (needsDownload && running) updateVoiceDownloadNotification(null)
            if (gen != speakGen || !running) return@synthesize
            if (file != null) {
                Bus.log("Локальная озвучка: ${profile.label}")
                playNeuralFile(file, text, gen, speechRequestedAt, "локальная")
            } else {
                val fallback = LocalPiperTts.installedFallback(this, profile)
                if (fallback != null) {
                    Bus.log("Голос ${profile.label} недоступен: $error. Использую установленный ${fallback.label}.")
                    LocalPiperTts.synthesize(this, text, profile = fallback) backupVoice@{ backup, _ ->
                        if (gen != speakGen || !running) return@backupVoice
                        if (backup != null) playNeuralFile(backup, text, gen, speechRequestedAt, "локальная резервная")
                        else say(text)
                    }
                } else {
                    Bus.log("Локальная модель недоступна: $error. Пробую установленный системный офлайн-голос.")
                    say(text)
                }
            }
        }
    }

    private fun playNeuralFile(
        file: java.io.File,
        text: String,
        gen: Int,
        speechRequestedAt: Long,
        source: String
    ) {
        try {
            streamPlayer?.release()
            val exo = ExoPlayer.Builder(this).build()
            streamPlayer = exo
            exo.volume = voiceVol()
            exo.setAudioAttributes(
                Media3AudioAttributes.Builder()
                    .setUsage(C.USAGE_ASSISTANT)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(), false
            )
            requestSpeechFocus()
            var started = false
            exo.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (isPlaying && !started && gen == speakGen) {
                        started = true
                        Bus.log("Озвучка $source запущена за ${SystemClock.elapsedRealtime() - speechRequestedAt} мс")
                        startBarge()
                    }
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED && gen == speakGen) {
                        streamPlayer = null
                        exo.release()
                        finishNeuralItem()
                    }
                }
                override fun onPlayerError(error: PlaybackException) {
                    if (gen != speakGen) return
                    Bus.log("Ошибка воспроизведения $source голоса: ${error.errorCodeName}")
                    streamPlayer = null
                    exo.release()
                    if (!started) say(text) else finishNeuralItem()
                }
            })
            exo.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)))
            exo.playWhenReady = true
            exo.prepare()
        } catch (e: Exception) {
            Bus.log("Ошибка локального аудио: ${e.message}")
            streamPlayer = null
            if (gen == speakGen) say(text)
        }
    }

    private var speechFocus: android.media.AudioFocusRequest? = null

    /** Фокус для голоса вручную: ExoPlayer умеет сам только для USAGE_MEDIA/GAME, а у нас USAGE_ASSISTANT. Музыка при этом приглушается. */
    private fun requestSpeechFocus() {
        try {
            if (speechFocus != null) return
            val req = android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .build()
            getSystemService(AudioManager::class.java).requestAudioFocus(req)
            speechFocus = req
        } catch (_: Exception) { }
    }

    private fun abandonSpeechFocus() {
        val req = speechFocus ?: return
        speechFocus = null
        try { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(req) } catch (_: Exception) { }
    }

    /** Complete a streamed phrase and drain the queue before returning to listening. */
    private fun finishNeuralItem() {
        if (neuralQueue.isNotEmpty()) {
            playNextNeural()
        } else {
            neuralQueueActive = false
            afterSpeech()
        }
    }

    /** TextToSpeech is the fallback for a queued neural phrase. */
    private fun finishTtsSpeech() = main.post {
        if (neuralQueueActive) finishNeuralItem() else afterSpeech()
    }

    /** ИИ сервера недоступен: Википедия, иначе поиск в Google. */
    private fun aiFallback(command: String, generation: Int) {
        val wiki = try { Brain.wikiAnswer(command) } catch (_: Exception) { null }
        if (!wiki.isNullOrBlank()) {
            val text = "ИИ сейчас недоступен, вот что нашёл в Википедии. $wiki"
            Bus.log("Кумар (Википедия): $wiki")
            AssistantCard.answer(this, text)
            sayNeural(text, generation)
            return
        }
        val text = "ИИ сейчас недоступен, открываю поиск в Google."
        AssistantCard.answer(this, text)
        sayNeural(text, generation)
        Actions.run(this, org.json.JSONObject().put("type", "search").put("query", command))
    }

    private fun idleState() = if (running) Bubble.State.ARMED else Bubble.State.IDLE

    /** Закончить сессию диалога: убрать окно, вернуть кнопку в ожидание, вернуть звук. */
    private fun endSession(delayMs: Long = 600L) {
        awaiting = false
        retriedOnce = false
        unmuteBeeps()
        Bubble.setState(idleState())
        AssistantCard.done(this, delayMs)
    }

    private fun cancelAll() {
        AgentGoalState.session.clear()
        taskGeneration++
        busy = false
        main.removeCallbacks(retryListening)
        retryPending = false
        awaiting = false
        followUp = false
        stopBarge()
        stopSpeechOutput()
        stopWakeWordDetection()
        wakeCommandPending = false
        rec?.let { old -> rec = null; try { old.cancel(); old.destroy() } catch (_: Exception) { } }
        listening = false
        endSession(300L)
        if (textOnlySession) stopSelf() else if (wakeWordAvailable()) main.postDelayed({ listen() }, 350L)
    }

    private fun alwaysListen() = Brain.prefs(this).getBoolean("always_listen", false)

    /** Модель Sherpa загружается один раз при первом запуске; ожидание всегда локальное. */
    private fun wakeWordAvailable(): Boolean = alwaysListen() && !wakeEngineFailed

    private fun keepListening(): Boolean =
        if (wakeWordAvailable() && !wakeCommandPending) running && !speaking && !busy
        else wakeCommandPending || (screenInteractive && (alwaysListen() || (awaiting && SystemClock.elapsedRealtime() < awaitingUntil)))

    /** Continuous local Sherpa-ONNX recognition. SpeechRecognizer starts only after the wake phrase is detected. */
    private fun startWakeWordDetection() {
        if (!running || !wakeWordAvailable() || speaking || busy || listening || wakeEngine != null) return

        val engine = KumarSherpaWakeEngine(
            context = this,
            onReady = {
                main.post {
                    if (wakeEngine != null && running) {
                        Bus.log("Локальная Sherpa-ONNX ASR активна. Русская потоковая модель работает на устройстве.")
                    }
                }
            },
            onProgress = { file, percent ->
                if (percent == 0 || percent == 100 || percent % 25 == 0) {
                    main.post {
                        if (wakeEngine != null && running) {
                            Bus.log("Модель распознавания " + file + ": " + percent + "%")
                        }
                    }
                }
            },
            onTranscript = { transcript ->
                main.post {
                    if (wakeEngine != null && running) {
                        Bus.log("Sherpa распознал: «" + transcript + "»")
                    }
                }
            },
            onDetected = { transcript ->
                main.post {
                    if (wakeEngine == null || !running) return@post
                    stopWakeWordDetection()
                    wakeCommandPending = true
                    awaiting = true
                    retriedOnce = false
                    awaitingUntil = SystemClock.elapsedRealtime() + 8000L
                    Bus.log("Услышал «Кумар» по локальной ASR: «" + transcript + "». Жду команду.")
                    Bubble.setState(Bubble.State.LISTENING)
                    AssistantCard.listening(this)
                    val commandAfterWake = VoiceCommandText.commandAfterWake(transcript)
                    if (!commandAfterWake.isNullOrBlank()) {
                        Bus.log("Команда уже распознана локально: " + commandAfterWake)
                        handle(listOf(transcript))
                    } else {
                        listen()
                    }
                }
            },
            onError = { error ->
                main.post {
                    if (wakeEngine == null) return@post
                    stopWakeWordDetection()
                    wakeEngineFailed = true
                    val retryDelay = (5_000L shl wakeRetryCount.coerceAtMost(3)).coerceAtMost(60_000L)
                    wakeRetryCount = (wakeRetryCount + 1).coerceAtMost(4)
                    Bus.log("Локальная Sherpa-ONNX ASR не запустилась: " + error +
                        ". Фоновый Android SpeechRecognizer не включаю. Повтор через " +
                        (retryDelay / 1000) + " сек.")
                    AssistantCard.error(
                        this@JarvisService,
                        "Локальный распознаватель временно недоступен. Повтор через " +
                            (retryDelay / 1000) + " сек."
                    )
                    scheduleWakeWordRetry(retryDelay)
                }
            }
        )
        wakeEngine = engine
        Bus.log("Запускаю локальную русскую модель Sherpa-ONNX. При первом запуске скачается примерно 28 МБ.")
        engine.start()
    }

    private fun stopWakeWordDetection() {
        val engine = wakeEngine ?: return
        wakeEngine = null
        engine.close()
    }

    /** In always-listen mode we never fall back to Android's periodic SpeechRecognizer polling. */
    private fun scheduleWakeWordRetry(delayMs: Long) {
        if (!running || !alwaysListen() || wakeRetryPending) return
        wakeRetryPending = true
        main.postDelayed({
            wakeRetryPending = false
            if (!running || !alwaysListen()) return@postDelayed
            wakeEngineFailed = false
            listen()
        }, delayMs)
    }

    /** In wake-word mode the lightweight local detector, not SpeechRecognizer, owns the mic while idle. */
    private fun pauseVoiceForScreenOff() {
        screenInteractive = false
        if (busy) { cancelAll(); Bus.log("AI Agent: Остановлено") }
        main.removeCallbacks(retryListening)
        retryPending = false
        main.removeCallbacks(silenceCheck)
        stopBarge()
        val active = rec
        rec = null
        listening = false
        try { active?.cancel() } catch (_: Exception) { }
        try { active?.destroy() } catch (_: Exception) { }
        awaiting = false
        followUp = false
        wakeCommandPending = false
        unmuteBeeps()
        Bubble.setState(idleState())
        if (running && alwaysListen()) {
            if (wakeWordAvailable()) {
                Bus.log("Экран выключен: продолжаю ждать «Кумар» локально.")
                startWakeWordDetection()
            } else {
                Bus.log("Экран выключен: жду восстановления локального Sherpa-ONNX. Системный распознаватель не запускаю.")
                scheduleWakeWordRetry(5000L)
            }
        } else {
            Bus.log("Экономия батареи: распознавание при выключенном экране приостановлено.")
        }
    }

    private fun resumeVoiceForScreenOn() {
        screenInteractive = true
        if (running && alwaysListen()) listen()
    }

    /** Глушим писк распознавателя (старт/конец прослушивания), но не трогаем звук, если играет музыка. */
    private fun muteBeeps() {
        try {
            val am = getSystemService(AudioManager::class.java)
            if (am.isMusicActive) { if (beepsMuted) unmuteBeeps(); return }
            if (beepsMuted) return
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            beepsMuted = true
        } catch (_: Exception) { }
        try {
            val am = getSystemService(AudioManager::class.java)
            am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_MUTE, 0)
            am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_MUTE, 0)
        } catch (_: Exception) { }
    }

    private fun unmuteBeeps() {
        try {
            val am = getSystemService(AudioManager::class.java)
            if (beepsMuted) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_UNMUTE, 0)
            am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_UNMUTE, 0)
        } catch (_: Exception) { }
        beepsMuted = false
    }

    private val retryListening = Runnable {
        retryPending = false
        listen()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        screenInteractive = getSystemService(PowerManager::class.java)?.isInteractive ?: true
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screenStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(screenStateReceiver, filter)
            }
            screenReceiverRegistered = true
        } catch (_: Exception) {
            Bus.log("Не удалось включить энергосбережение экрана.")
        }
    }

    override fun onInit(status: Int) {
        ttsReady = false
        if (status != TextToSpeech.SUCCESS) {
            Bus.log("Системная озвучка недоступна; локальная нейромодель остаётся основной.")
            return
        }
        try {
            val engine = tts
            val installed = engine?.voices.orEmpty().filter {
                it.locale.language.equals("ru", true) && !it.isNetworkConnectionRequired &&
                    !it.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
            }
            val chosen = installed.firstOrNull { voice ->
                voice.features.any { it.equals("male", true) } ||
                    voice.name.contains("male", true) || voice.name.contains("man", true)
            } ?: installed.maxByOrNull { it.quality }
            if (chosen == null || engine == null || engine.setVoice(chosen) != TextToSpeech.SUCCESS) {
                Bus.log("Не установлен русский системный офлайн-голос. Серверный TTS не будет вызван.")
                return
            }
            engine.setPitch(0.82f)
            engine.setSpeechRate(0.94f)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { finishTtsSpeech() }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { finishTtsSpeech() }
            })
            ttsReady = true
            Bus.log("Установленный русский системный офлайн-голос готов.")
        } catch (_: Exception) {
            Bus.log("Системный офлайн-голос не удалось выбрать.")
        }
    }

    /** Если Кумар задал вопрос, слушаем ответ ещё 6 секунд без слова «Кумар». */
    private fun armFollowUp() {
        if (followUp) {
            followUp = false
            awaiting = true
            awaitingUntil = SystemClock.elapsedRealtime() + (if (autoFollow) 8000L else 6000L)
            retriedOnce = false
        }
    }

    private fun afterSpeech() = main.post {
        speaking = false
        abandonSpeechFocus()
        stopBarge(); bargeRestarts = 0
        if (!busy) {
            armFollowUp()
            if (wakeWordAvailable()) {
                // Preserve the existing short follow-up conversation window, then return to the local detector.
                wakeCommandPending = awaiting && SystemClock.elapsedRealtime() < awaitingUntil
                listen()
            } else if (keepListening()) listen() else endSession(2500L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PREVIEW_VOICE) {
            if (running && !busy && !speaking) sayNeural(VOICE_PREVIEW_TEXT)
            else if (running) Toast.makeText(this, "Дождись завершения текущей команды.", Toast.LENGTH_SHORT).show()
            else stopSelf(startId)
            return if (running && alwaysListen() && !textOnlySession) START_STICKY else START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            AgentGoalState.session.clear()
            // A manual stop is persistent: do not silently relaunch wake-word listening.
            Brain.prefs(this).edit().putBoolean("always_listen", false).apply()
            Bubble.hide()
            stopSelf()
            return START_NOT_STICKY
        }
        // Android may recreate a sticky service with a null intent. Respect the user's
        // opt-in choice instead of restarting the microphone after a manual session.
        if (intent == null && !alwaysListen()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_CANCEL) {
            cancelAll()
            Bus.log("AI Agent: Остановлено")
            return if (alwaysListen() && !textOnlySession) START_STICKY else START_NOT_STICKY
        }
        if (intent?.action == ACTION_COMMAND) {
            val typed = intent.getStringExtra(EXTRA_TEXT).orEmpty().trim().take(500)
            if (typed.isBlank()) { if (!running) stopSelf(); return START_NOT_STICKY }
            if (!running && !startKumar(textOnly = true)) return START_NOT_STICKY
            // Drop a recognition session in progress so it cannot replace the typed command.
            main.removeCallbacks(retryListening)
            retryPending = false
            awaiting = false
            wakeCommandPending = false
            stopBarge()
            stopWakeWordDetection()
            rec?.let { old -> rec = null; try { old.cancel(); old.destroy() } catch (_: Exception) { } }
            listening = false
            Bus.log("Команда: $typed")
            AssistantCard.dismiss()
            process(typed, typed = true)
            return if (alwaysListen() && !textOnlySession) START_STICKY else START_NOT_STICKY
        }
        if (intent?.action == ACTION_LISTEN) {
            if ((!running || textOnlySession) && !startKumar()) return START_NOT_STICKY
            wakeCommandPending = true
            awaiting = true
            retriedOnce = false
            awaitingUntil = SystemClock.elapsedRealtime() + 8000L
            AssistantCard.listening(this)
            Bubble.setState(Bubble.State.LISTENING)
            main.post { if (!busy && !speaking) listen() }
            return if (alwaysListen()) START_STICKY else START_NOT_STICKY
        }
        if (running) return if (alwaysListen()) START_STICKY else START_NOT_STICKY
        return if (startKumar()) {
            if (alwaysListen()) START_STICKY else START_NOT_STICKY
        } else START_NOT_STICKY
    }

    /** Запускает сервис в фореграунде. false — нет доступа к микрофону. */
    private fun startKumar(textOnly: Boolean = false): Boolean {
        if (!textOnly && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Bus.log("Нет разрешения на микрофон. Открой Jarviss и выдай доступ.")
            stopSelf()
            return false
        }
        textOnlySession = textOnly
        startInForeground(textOnly)
        running = true
        if (textOnly) return true
        if (tts == null) tts = TextToSpeech(this, this)
        wakeEngineFailed = false
        wakeCommandPending = false
        if (alwaysListen()) {
            Bus.log("Локальная русская модель Sherpa проверится и при необходимости скачается при запуске детектора.")
        }
        Bus.log("Кумар запущен. Привет! Я на связи.")
        audioMon = AudioDeviceMonitor(this).also { it.start() }
        if (Brain.prefs(this).getBoolean("bubble_enabled", false)) Bubble.show(this)
        Bubble.setState(Bubble.State.ARMED)
        Hud.show(this)
        Brain.warmUp(this)
        val selectedVoice = LocalPiperTts.selected(this)
        if (Brain.prefs(this).getBoolean("live_voice", true) &&
            !Brain.prefs(this).getBoolean(LocalPiperTts.LIVE_LICENSE_ACCEPTED, false)) {
            Bus.log("Kumar Live выбран по умолчанию. Прими лицензию в настройках голоса; пока используется локальный резерв.")
        }
        if (neuralOn() && !LocalPiperTts.isModelInstalled(this, selectedVoice)) {
            Bus.log("Первый запуск: устанавливаю ${selectedVoice.label}. После загрузки озвучка офлайн.")
            updateVoiceDownloadNotification(0)
            LocalPiperTts.prepare(
                this, profile = selectedVoice,
                onProgress = { percent -> if (running) updateVoiceDownloadNotification(percent) }
            ) { ok, error ->
                if (running) {
                    updateVoiceDownloadNotification(null)
                    if (ok) Bus.log("Голос ${selectedVoice.label} установлен. Озвучка работает офлайн.")
                    else Bus.log("Не удалось установить голос: $error. Будет использован доступный локальный резерв.")
                }
            }
        }
        Toast.makeText(this, "💎 Кумар запущен", Toast.LENGTH_SHORT).show()
        main.post { listen() }
        return true
    }

    private fun updateVoiceDownloadNotification(percent: Int?) {
        if (!running) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val stop = PendingIntent.getService(
            this, 0, Intent(this, JarvisService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val listenNow = PendingIntent.getService(
            this, 1, Intent(this, JarvisService::class.java).setAction(ACTION_LISTEN),
            PendingIntent.FLAG_IMMUTABLE
        )
        val downloading = percent != null
        val builder = Notification.Builder(this, "kumar")
            .setContentTitle(if (downloading) "Загрузка голоса Кумара" else "Кумар слушает")
            .setContentText(
                if (downloading) "${LocalPiperTts.selected(this).label} · ${percent!!.coerceIn(0, 100)}%"
                else if (alwaysListen()) "Скажи «Кумар» и команду" else "Нажми «Говорить» и скажи команду"
            )
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_btn_speak_now, "Говорить", listenNow).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_pause, "Стоп", stop).build())
            .setOngoing(true)
        if (downloading) builder.setProgress(100, percent!!.coerceIn(0, 100), false)
        nm.notify(1, builder.build())
    }

    private fun startInForeground(textOnly: Boolean = false) {
        val nm = getSystemService(NotificationManager::class.java) ?: throw IllegalStateException("Нет службы уведомлений")
        nm.createNotificationChannel(NotificationChannel("kumar", "Кумар", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            this, 0, Intent(this, JarvisService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val listenNow = PendingIntent.getService(
            this, 1, Intent(this, JarvisService::class.java).setAction(ACTION_LISTEN),
            PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, "kumar")
            .setContentTitle(if (textOnly) "Kumar AI · Агент" else "Кумар слушает")
            .setContentText(if (textOnly) "Выполняю команду на телефоне" else if (alwaysListen()) "Скажи «Кумар» и команду" else "Нажми «Говорить» и скажи команду")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_btn_speak_now, "Говорить", listenNow).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_pause, "Стоп", stop).build())
            .setOngoing(true)
            .build()
        if (textOnly && Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
        } else if (textOnly && Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, 0)
        } else if (Build.VERSION.SDK_INT >= 30) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(1, n)
        }
    }

    private fun scheduleListen(delayMs: Long) {
        if (!running || retryPending || !keepListening()) return
        retryPending = true
        main.postDelayed(retryListening, delayMs)
    }

    private fun releaseRecognizer(instance: SpeechRecognizer) {
        if (rec === instance) {
            rec = null
            listening = false
        }
        try { instance.destroy() } catch (_: Exception) { }
    }

    /** Prefer Android's on-device recognizer; fall back when the Russian offline model is unavailable. */
    private fun createKumarRecognizer(): SpeechRecognizer {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !useNetworkRecognizerFallback) {
            val available = try { SpeechRecognizer.isOnDeviceRecognitionAvailable(this) } catch (_: Exception) { false }
            if (available) {
                if (!recognizerModeLogged) {
                    Bus.log("Использую локальное распознавание Android (если установлен русский офлайн-пакет).")
                    recognizerModeLogged = true
                }
                return SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
            }
        }
        if (!recognizerModeLogged) {
            Bus.log("Локальный распознаватель недоступен. Использую системный сервис распознавания.")
            recognizerModeLogged = true
        }
        return SpeechRecognizer.createSpeechRecognizer(this)
    }

    private fun listen() {
        if (!running || speaking || busy || listening) return
        if (alwaysListen() && !wakeCommandPending) {
            if (wakeWordAvailable()) {
                startWakeWordDetection()
            } else if (!wakeRetryPending) {
                wakeEngineFailed = true
                Bus.log("Локальный Sherpa-ONNX пока недоступен. Не запускаю циклическое Android-распознавание; повторяю попытку.")
                scheduleWakeWordRetry(5000L)
            }
            return
        }
        if (!keepListening()) return
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Bus.log("Доступ к микрофону отозван. Остановил голосовое управление.")
            stopSelf()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Bus.log("Не найден сервис распознавания речи. Повторю проверку через 5 секунд.")
            scheduleListen(5000L)
            return
        }

        main.removeCallbacks(retryListening)
        retryPending = false
        try {
            rec?.let { old -> rec = null; try { old.destroy() } catch (_: Exception) { } }
            val instance = createKumarRecognizer()
            rec = instance
            instance.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    listening = true
                    lastPartial = ""
                    lastPartialAt = SystemClock.elapsedRealtime()
                    lastVoiceAt = lastPartialAt
                    speechEndedAt = 0L
                    main.removeCallbacks(silenceCheck); main.postDelayed(silenceCheck, 400)
                    if (awaiting) { Bubble.setState(Bubble.State.LISTENING); AssistantCard.listening(this@JarvisService) }
                }
                override fun onBeginningOfSpeech() { lastVoiceAt = SystemClock.elapsedRealtime() }
                override fun onRmsChanged(rmsdB: Float) {
                    // Interim text can stay unchanged while the user is still speaking.
                    // Track actual audio activity as well, so the silence timer won't cut the sentence short.
                    if (rmsdB > -3.0f) lastVoiceAt = SystemClock.elapsedRealtime()
                    if (!awaiting) return
                    val lvl = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    Bubble.rms(lvl); AssistantCard.rms(lvl)
                }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    listening = false
                    speechEndedAt = SystemClock.elapsedRealtime()
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    if (!awaiting) return
                    val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!p.isNullOrBlank()) {
                        if (p != lastPartial) { lastPartial = p; lastPartialAt = SystemClock.elapsedRealtime() }
                        AssistantCard.user(this@JarvisService, p)
                    }
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onError(error: Int) {
                    main.removeCallbacks(silenceCheck)
                    releaseRecognizer(instance)
                    if (!running) return
                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        Bus.log("Нет разрешения на микрофон. Выдай его в настройках Android.")
                        return
                    }
                    if (!useNetworkRecognizerFallback &&
                        (error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                         error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)) {
                        useNetworkRecognizerFallback = true
                        recognizerModeLogged = false
                        Bus.log("Русский офлайн-пакет недоступен. Переключаюсь на системное распознавание.")
                        scheduleListen(350L)
                        return
                    }
                    if (!alwaysListen()) {
                        // Ручной режим: одна попытка (ещё одна только при BUSY/CLIENT), без бесконечных перезапусков и писков.
                        val transient = error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT
                        if (transient && !retriedOnce && awaiting) {
                            retriedOnce = true
                            scheduleListen(900L)
                        } else if (autoFollow && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                            // Окно после команды истекло тихо: без сообщения об ошибке.
                            autoFollow = false
                            awaiting = false
                            unmuteBeeps()
                            endSession(300L)
                        } else {
                            val msg = when (error) {
                                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Не расслышал. Нажми и скажи ещё раз."
                                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> "Нет связи с распознаванием речи."
                                else -> "Не получилось слушать (код $error)."
                            }
                            awaiting = false
                            unmuteBeeps()
                            Bubble.setState(if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) idleState() else Bubble.State.ERROR)
                            AssistantCard.error(this@JarvisService, msg)
                        }
                        return
                    }
                    if (awaiting && SystemClock.elapsedRealtime() > awaitingUntil + 4000L) {
                        // Окно ожидания команды истекло: возвращаемся к режиму «жду слово Кумар».
                        awaiting = false
                        wakeCommandPending = false
                        autoFollow = false
                        Bubble.setState(idleState())
                        AssistantCard.done(this@JarvisService, 300L)
                    }
                    val delay = when (error) {
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 1800L
                        SpeechRecognizer.ERROR_SERVER -> 2500L
                        SpeechRecognizer.ERROR_AUDIO -> 1500L
                        SpeechRecognizer.ERROR_CLIENT -> 1200L
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> 4000L
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> if (alwaysListen()) 1100L else 450L
                        else -> 900L
                    }
                    scheduleListen(delay)
                }

                override fun onResults(results: Bundle?) {
                    main.removeCallbacks(silenceCheck)
                    releaseRecognizer(instance)
                    unmuteBeeps()
                    if (speechEndedAt > 0L) {
                        Bus.log("⏱ распознавание после конца речи: ${SystemClock.elapsedRealtime() - speechEndedAt} мс")
                        speechEndedAt = 0L
                    }
                    val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
                    handle(list)
                }
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, !useNetworkRecognizerFallback)
                .putExtra("android.speech.extra.SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS", 1700L)
                .putExtra("android.speech.extra.SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS", 1300L)
            muteBeeps()
            instance.startListening(intent)
            listening = true
        } catch (e: Exception) {
            rec?.let { releaseRecognizer(it) }
            listening = false
            Bus.log("Не удалось запустить распознавание: ${e.message ?: "ошибка"}")
            scheduleListen(1500L)
        }
    }

    private fun handle(heard: List<String>) {
        if (!running) return
        if (heard.isEmpty()) {
            if (wakeWordAvailable()) { wakeCommandPending = false; listen() }
            else scheduleListen(if (alwaysListen()) 900L else 250L)
            return
        }
        val candidates = heard.map { it.trim() }.filter { it.isNotBlank() }
        Bus.log("Распознано: "+candidates.joinToString(" | ") { "«"+it+"»" })
        val directMode = awaiting && SystemClock.elapsedRealtime() < awaitingUntil + 4000L
        val command = VoiceCommandText.bestCommand(candidates, wakeRequired = !directMode)
        awaiting = false
        autoFollow = false
        val wakeOnly = command != null && command.isBlank()
        if (wakeOnly) {
            awaiting = true
            awaitingUntil = SystemClock.elapsedRealtime() + 8000L
            Bus.log("Услышал «Кумар», жду команду")
            AssistantCard.listening(this)
            Bubble.setState(Bubble.State.LISTENING)
            say("Слушаю")
            return
        }
        if (command.isNullOrBlank()) {
            if (wakeWordAvailable()) { wakeCommandPending = false; listen() }
            else scheduleListen(if (alwaysListen()) 900L else 250L)
            return
        }
        wakeCommandPending = false
        Bus.log("Команда: $command")
        AssistantCard.user(this, command)
        AssistantCard.thinking(this)
        Bubble.setState(Bubble.State.THINKING)
        process(command)
    }

    /** One goal, one worker: observe, decide, act once, observe again. */
    private fun process(fullCommand: String, typed: Boolean = false) {
        val generation = ++taskGeneration
        stopSpeechOutput()
        busy = true
        val deadline = SystemClock.elapsedRealtime() + 150_000L
        val owner = Auth.username(this)
        val server = Brain.prefs(this).getString("url", Brain.DEFAULT_SERVER_URL)
        val session = AgentGoalState.session
        val request = if (VoiceCommandText.isStopCommand(fullCommand)) {
            session.clear()
            null
        } else session.begin(AgentGoalSession.Scope(owner, server.orEmpty()), fullCommand)
        worker.execute {
            fun sameOwner() = owner == Auth.username(this) && server == Brain.prefs(this).getString("url", Brain.DEFAULT_SERVER_URL) && (request == null || session.isCurrent(request.id))
            fun active() = generation == taskGeneration && running && screenInteractive &&
                sameOwner() && getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked != true &&
                SystemClock.elapsedRealtime() < deadline
            fun reply(text: String) {
                if (generation != taskGeneration || !sameOwner() || text.isBlank()) return
                Bus.log("Кумар: $text")
                if (!typed) {
                    AssistantCard.answer(this, text)
                    sayNeural(text, generation)
                }
            }
            fun snapshot(): String =
                if (Brain.prefs(this).getBoolean("share_screen_context", false))
                    KumarAccessibility.instance?.dump().orEmpty() else ""
            var asked = false
            var complete = false
            var question = ""
            try {
                if (!active()) return@execute
                if (AgentSkills.pending(this)) {
                    reply("Сначала заверши или отмени обучение в разделе Навыки.")
                    complete = true
                    return@execute
                }
                if (VoiceCommandText.isStopCommand(fullCommand)) {
                    reply("Остановился.")
                    complete = true
                    return@execute
                }
                if (request == null) {
                    reply("Назови задачу полностью: последняя команда недоступна для безопасного повтора.")
                    complete = true
                    return@execute
                }
                // Never split a multi-step goal into independent commands that lose intent.
                // A repeat is resolved locally before the model sees the request.
                if (!typed && VoiceCommandText.useLocalFastPath(request.command)) {
                    session.actionStarted(request.id, "local")
                    val local = LocalCommands.tryHandle(this, request.command)
                    if (local != null) {
                        reply(local.ifBlank { LocalCommands.lastResult })
                        asked = local.trim().endsWith("?")
                        complete = true
                        return@execute
                    }
                }
                // Remove the assistant overlay before observing third-party interfaces.
                main.post { AssistantCard.dismiss() }
                Thread.sleep(220)
                var screen = snapshot()
                var history = request.context
                var failures = 0
                var acted = false
                val attempted = HashSet<String>()
                val skill = AgentSkills.match(this, request.command)
                val goal = skill?.goal ?: request.command
                val skillHint = skill?.hint().orEmpty()
                if (skill != null) Bus.log("AI Agent: Навык · ${skill.goal}")
                val memory = if (request.recall) Memory.context(this, goal) else ""
                val namedChat = AgentNamedChatGuard.fromGoal(request.original, request.previousApp)
                var searchOpened = false
                var goalRecoveryCount = 0
                val vision = AgentVisionBudget()
                val visualRequest = Regex("экран|вижу|видно|картин|изображ|визуал|screen|look", RegexOption.IGNORE_CASE).containsMatchIn(goal)
                var textRetryUsed = false
                var duplicateRecoveryUsed = false
                var targetRecoveryCount = 0
                var lastTypeAccepted = false
                for (step in 0 until 10) {
                    if (!active()) break
                    if (namedChat != null && namedChat.shouldFinish(screen)) {
                        val fresh = snapshot()
                        if (namedChat.shouldFinish(fresh) && active()) {
                            Bus.log("AI Agent: Проверка · чат открыт, повторное нажатие не требуется")
                            reply("Нужный чат открыт.")
                            complete = true
                            break
                        }
                        screen = fresh
                    }
                    Bus.log("AI Agent: Анализ · шаг ${step + 1}")
                    val prefs = Brain.prefs(this)
                    val enabled = prefs.getBoolean("share_screen_context", false) && prefs.getBoolean("share_screen_vision", false)
                    var image: ByteArray? = null
                    if (!screen.startsWith("Приложение: $packageName") &&
                        vision.shouldCapture(enabled, screen, failures > 0, visualRequest)) {
                        Bus.log("AI Agent: Vision · анализ окна")
                        image = KumarAccessibility.instance?.captureScreenshotJpeg()
                        // The captured image and semantic tree must describe the same live state.
                        if (snapshot() != screen || !active() || !prefs.getBoolean("share_screen_vision", false)) image = null
                    }
                    if (!active()) break
                    fun decide(frame: ByteArray?): org.json.JSONObject = Brain.askStreaming(
                        this, goal, screen, step, history, memory, screenImage = frame, skillHint = skillHint,
                        isActive = { active() }, onDelta = {}
                    ) ?: Brain.ask(this, goal, screen, step, history, memory, screenImage = frame, skillHint = skillHint)
                    var response = decide(image)
                    if (active() && (image != null || !textRetryUsed) && AgentConnection.retryText(
                            response, image != null, deadline - SystemClock.elapsedRealtime())) {
                        // Only the planning request is retried, never a previously executed UI action.
                        if (image != null) {
                            vision.disableForTask()
                            history = (history + "Снимок недоступен, используй только текст экрана. ").takeLast(1500)
                        } else textRetryUsed = true
                        Bus.log("AI Agent: Восстанавливаю связь · текстовый режим")
                        Thread.sleep(500)
                        if (!active()) break
                        screen = snapshot()
                        response = decide(null)
                    }
                    if (!active()) break
                    if (response.optString("vision_status") == "text_fallback") {
                        vision.disableForTask()
                        history = (history + "Снимок недоступен, используй только текст экрана. ").takeLast(1500)
                    }
                    if (AgentConnection.failed(response)) {
                        reply(AgentConnection.message(response, acted))
                        complete = true
                        break
                    }
                    val plan = response.optJSONArray("actions")
                    val count = plan?.length() ?: 0
                    val phrase = response.optString("say")
                    if (count == 0) {
                        // A model's clarification about an unrelated contact is not
                        // a valid completion/continuation of the current goal.
                        if (namedChat != null && phrase.trim().endsWith("?") &&
                            Regex("како[йяюе]|кого|котор", RegexOption.IGNORE_CASE).containsMatchIn(phrase) &&
                            Regex("контакт|чат|диалог", RegexOption.IGNORE_CASE).containsMatchIn(phrase) &&
                            !namedChat.mentionsTarget(phrase)) {
                            if (++goalRecoveryCount <= 2) {
                                history = (history + "Уточнение относилось не к текущей цели. Уточняй только имя из текущей команды. ").takeLast(1500)
                                continue
                            }
                            reply("Не удалось однозначно определить нужный чат из текущей команды.")
                            complete = true
                            break
                        }
                        if (namedChat != null && !phrase.trim().endsWith("?") &&
                            !Regex("не удалось|не могу|не наш|не смог|не получ|недоступ|уточни|вручную|проверь|запрещ|не найден|останов", RegexOption.IGNORE_CASE).containsMatchIn(phrase) &&
                            Regex("открыл|открыт|готово|выполнен", RegexOption.IGNORE_CASE).containsMatchIn(phrase) &&
                            !namedChat.screenConfirmsChat(screen)) {
                            if (++goalRecoveryCount <= 2) {
                                history = (history + "Завершение не подтверждено: нужен открытый чат с нужным заголовком, не результаты поиска. Проверь текущий экран. ").takeLast(1500)
                                continue
                            }
                            reply("Не могу подтвердить, что нужный чат открыт. Проверь экран.")
                            complete = true
                            break
                        }
                        // Operational goals must not populate durable dialogue memory with
                        // incidental contacts, search results or model-generated questions.
                        if (request.recall) response.optJSONArray("remember")?.let { arr ->
                            for (i in 0 until arr.length()) {
                                if (!active()) break
                                when (val item = arr.opt(i)) {
                                    is org.json.JSONObject -> when (item.optString("type")) {
                                        "fact" -> Memory.addFact(this, item.optString("text"))
                                        "project" -> Memory.addProject(this, item.optString("name"), item.optString("summary"), item.optString("status", "active"))
                                        "episode" -> Memory.addEpisode(this, item.optString("title"), item.optString("detail"))
                                        "knowledge" -> Memory.addKnowledge(this, item.optString("topic"), item.optString("content"))
                                        "task" -> Memory.recordTask(this, item.optString("task"), item.optString("status"), item.optString("result"))
                                    }
                                    is String -> Memory.addFact(this, item)
                                }
                            }
                        }
                        reply(phrase.ifBlank { if (acted) "Дальнейшие действия не определены. Проверь результат на экране." else "Не удалось определить следующий шаг." })
                        if (request.recall && phrase.isNotBlank()) Memory.addTurn(this, goal, phrase)
                        asked = phrase.trim().endsWith("?")
                        if (asked) question = phrase
                        complete = true
                        break
                    }
                    val action = plan?.optJSONObject(0)
                    if (action == null || count > 8) {
                        reply("Некорректный план. Остановился.")
                        complete = true
                        break
                    }
                    val type = action.optString("type")
                    val isTargetedPress = type in setOf("click", "long_press")
                    val requestedTarget = if (isTargetedPress) action.optString("text") else ""
                    val before = snapshot()
                    val searching = AgentNamedChatGuard.isSearchScreen(before) ||
                        (searchOpened && before.contains("[поле ввода, текст скрыт; В ФОКУСЕ;"))
                    val contactValue = action.optString("contact")
                    val wrongQuery = namedChat != null && (
                        (type == "type" && searching && !namedChat.acceptsQuery(action.optString("text"))) ||
                        (type in setOf("open_chat", "open_chat_for_call", "prepare_message") && contactValue.isNotBlank() && !namedChat.acceptsQuery(contactValue)))
                    if (wrongQuery) {
                        if (++goalRecoveryCount <= 2) {
                            screen = before
                            history = (history + "Действие НЕ выполнено: имя поиска не совпадает с текущей целью. Введи только имя из текущей команды, не старое. ").takeLast(1500)
                            continue
                        }
                        reply("Не удалось согласовать поиск с текущей целью, остановился.")
                        complete = true
                        break
                    }
                    // Use the actually observed reference, not a model's
                    // recomposed label (e.g. name plus presence status).
                    var stableTarget = false
                    var selectedLabel = ""
                    if (isTargetedPress) {
                        val resolved = AgentVisibleTarget.resolveSnapshot(requestedTarget, screen)
                        val ref = resolved.ref
                        if (ref == null) {
                            if (targetRecoveryCount < 2 && before.isNotBlank()) {
                                targetRecoveryCount++
                                screen = before
                                val reason = if (resolved.ambiguous) "несколько совпадений" else "цель отсутствует в видимом списке"
                                history = (history + "Нажатие НЕ выполнялось: $reason. Используй точную свежую ссылку @ui из текста экрана; при неоднозначности уточни цель. ").takeLast(1500)
                                Bus.log("AI Agent: выбор цели перепланирован · $reason")
                                continue
                            }
                            reply(if (resolved.ambiguous) "Найдено несколько совпадений; не могу однозначно выбрать элемент." else "Не удалось найти точный видимый элемент.")
                            complete = true
                            break
                        }
                        selectedLabel = AgentVisibleTarget.candidates(screen).singleOrNull { it.ref == ref }?.label.orEmpty()
                        val isField = screen.lineSequence().any { it.startsWith(ref) && it.contains("[поле ввода, текст скрыт;") }
                        if (namedChat != null && searching && !isField &&
                            !namedChat.isNavigation(selectedLabel) && !namedChat.acceptsResult(selectedLabel)) {
                            if (++goalRecoveryCount <= 2) {
                                screen = before
                                history = (history + "Нажатие НЕ выполнено: выбранный результат не соответствует имени в текущей цели. Если поиск старый, замени запрос; выбери только совпадающий результат. ").takeLast(1500)
                                continue
                            }
                            reply("Не найден однозначный результат для текущей цели.")
                            complete = true
                            break
                        }
                        val currentRef = AgentVisibleTarget.rebind(ref, screen, before)
                        stableTarget = currentRef != null
                        action.put("text", currentRef ?: ref)
                    }
                    // Other list rows may change while planning. For a press
                    // only, the exact same current ref is a sufficient check;
                    // Android still resolves the live node again before execution.
                    if (AgentLoopGuard.isScreenAction(type) && (screen.isBlank() || (before != screen && !stableTarget))) {
                        if (before.isBlank()) {
                            reply("Экран недоступен. Включи спецвозможности и передачу контекста экрана.")
                            complete = true
                            break
                        }
                        screen = before
                        history = (history + "Экран изменился до действия; план пересчитан. ").takeLast(1500)
                        continue
                    }
                    if (!attempted.add(AgentLoopGuard.attemptKey(action, before))) {
                        // Do not execute a duplicate. Give the model one
                        // bounded recovery turn with fresh focus/input state.
                        if (!duplicateRecoveryUsed && before.isNotBlank()) {
                            duplicateRecoveryUsed = true
                            screen = before
                            history = (history + AgentLoopGuard.duplicateRecoveryHint(type, before, lastTypeAccepted)).takeLast(1500)
                            Bus.log("AI Agent: повтор заблокирован · перепланирую без исполнения")
                            continue
                        }
                        reply("Повторяющийся шаг без нового состояния. Не нашёл другой безопасный путь, остановился.")
                        complete = true
                        break
                    }
                    if (!active()) break
                    Bus.log("AI Agent: Выполняю · " + Actions.describe(action) +
                        (if (isTargetedPress && requestedTarget != action.optString("text")) " · цель «${requestedTarget.take(100)}»" else ""))
                    session.actionStarted(request.id, type)
                    val result = Actions.run(this, action, showOverlay = false)
                    if (type == "open_app" && !AgentLoopGuard.isActionFailure(result)) session.openedApp(request.id, action.optString("name"))
                    acted = true
                    var after = before
                    if (AgentLoopGuard.needsFreshScreen(type)) {
                        // Allow the UI to settle without screenshots, polling only while the task is active.
                        val started = SystemClock.elapsedRealtime()
                        val settleUntil = started + (if (type == "type") 3000L else 2200L)
                        val minimum = if (type == "type") 900L else 450L
                        var previous = before
                        var stableReadings = 0
                        do {
                            Thread.sleep(250)
                            if (!active()) break
                            after = snapshot()
                            stableReadings = if (after.isNotBlank() && after == previous) stableReadings + 1 else 0
                            previous = after
                            if (after.isNotBlank() && after != before && stableReadings >= 1 &&
                                SystemClock.elapsedRealtime() - started >= minimum) break
                        } while (SystemClock.elapsedRealtime() < settleUntil)
                    }
                    if (!active()) break
                    val observation = AgentLoopGuard.screenObservation(before, after)
                    if (!AgentLoopGuard.isActionFailure(result)) {
                        if (type == "click" && Regex("поиск|search|szukaj", RegexOption.IGNORE_CASE).containsMatchIn(selectedLabel)) searchOpened = true
                        if (!after.contains("[поле ввода, текст скрыт; В ФОКУСЕ;") && !AgentNamedChatGuard.isSearchScreen(after)) searchOpened = false
                    }
                    if (type == "type") lastTypeAccepted = !AgentLoopGuard.isActionFailure(result)
                    else if (before != after && after.contains("[поле ввода, текст скрыт; В ФОКУСЕ; пустое]")) lastTypeAccepted = false
                    // Navigation target is a visible label/ref, never a draft value.
                    val target = if (type in setOf("click", "long_press")) " цель ${action.optString("text").take(100)}" else ""
                    val inputHint = if (type == "click" && after.contains("[поле ввода, текст скрыт; В ФОКУСЕ; пустое]"))
                        " Поле ввода открыто и в фокусе; если цель требует заполнения, используй type, не повторяй click." else ""
                    history = (history + "Шаг ${step + 1} $type$target: ${result.take(180)}; $observation.$inputHint Контрольная точка модели (не подтверждение): ${phrase.take(160)}. ").takeLast(1500)
                    Bus.log("→ $type: $result ($observation)")
                    screen = after
                    if (AgentLoopGuard.isActionFailure(result)) {
                        failures++
                        if (failures >= 2 || result.contains("заблокировано", true)) {
                            reply("Не удалось выполнить задачу: $result.")
                            complete = true
                            break
                        }
                    } else {
                        failures = 0
                        if (before != after) {
                            targetRecoveryCount = 0
                            duplicateRecoveryUsed = false
                        }
                    }
                    // Always obtain a fresh model decision after an action, even if it originally claimed completion.
                    // Never execute the remaining batch against a stale screen or announce its unverified speech.
                }
                if (!complete && generation == taskGeneration) reply("Достигнут лимит выполнения или экран заблокирован. Не могу подтвердить завершение задачи.")
            } catch (e: Exception) {
                if (generation == taskGeneration) reply("Не удалось завершить команду. Проверь экран и повтори при необходимости.")
            } finally {
                if (generation == taskGeneration) {
                    if (request != null && sameOwner()) session.finish(request.id, question)
                    busy = false
                    Bus.log("AI Agent: Готов")
                    autoFollow = !typed && !asked
                    followUp = !typed && (asked || autoFollow)
                    main.post {
                        if (generation != taskGeneration) return@post
                        if (textOnlySession || (typed && !alwaysListen())) stopSelf()
                        else if (!speaking) {
                            armFollowUp()
                            if (keepListening()) listen() else endSession(600L)
                        }
                    }
                }
            }
        }
    }

    private fun say(text: String, expectedTaskGeneration: Int? = null) {
        main.post {
            if (!running || (expectedTaskGeneration != null && expectedTaskGeneration != taskGeneration)) return@post
            if (!ttsReady) {
                Bus.log("Офлайн-голос пока недоступен; ответ остаётся в тексте.")
                if (neuralQueueActive) finishNeuralItem() else afterSpeech()
                return@post
            }
            speaking = true
            unmuteBeeps()
            Bubble.setState(Bubble.State.SPEAKING)
            AssistantCard.speaking(this)
            try {
                rec?.cancel()
                val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, voiceVol()) }
                if (tts?.speak(text, TextToSpeech.QUEUE_ADD, params, "u" + System.nanoTime()) != TextToSpeech.SUCCESS) {
                    Bus.log("Системный офлайн-голос не принял фразу.")
                    if (neuralQueueActive) finishNeuralItem() else afterSpeech()
                    return@post
                }
                muteSoft()
                main.postDelayed({ startBarge() }, 300)
            } catch (e: Exception) {
                speaking = false
                Bus.log("Ошибка локальной озвучки: ${e.message}")
                if (neuralQueueActive) finishNeuralItem() else afterSpeech()
            }
        }
    }

    @android.annotation.TargetApi(34)
    override fun onTimeout(startId: Int) {
        cancelAll()
        stopSelf(startId)
    }

    override fun onDestroy() {
        abandonSpeechFocus()
        taskGeneration++
        busy = false
        running = false
        audioMon?.stop()
        audioMon = null
        stopWakeWordDetection()
        wakeCommandPending = false
        stopBarge()
        neuralQueue.clear()
        neuralQueueActive = false
        Hud.hide()
        // The overlay must not remain visible after the foreground service is destroyed.
        Bubble.hide()
        AssistantCard.dismiss()
        unmuteBeeps()
        main.removeCallbacks(retryListening)
        retryPending = false
        listening = false
        rec?.let { old -> rec = null; try { old.destroy() } catch (_: Exception) { } }
        try { tts?.stop() } catch (_: Exception) { }
        tts?.shutdown()
        LocalPiperTts.shutdown()
        worker.shutdownNow()
        main.removeCallbacks(silenceCheck)
        if (screenReceiverRegistered) {
            try { unregisterReceiver(screenStateReceiver) } catch (_: Exception) { }
            screenReceiverRegistered = false
        }
        try { streamPlayer?.release() } catch (_: Exception) { }
        streamPlayer = null
        Bus.log("Кумар остановлен")
        Toast.makeText(this, "Кумар остановлен", Toast.LENGTH_SHORT).show()
        super.onDestroy()
    }
}
