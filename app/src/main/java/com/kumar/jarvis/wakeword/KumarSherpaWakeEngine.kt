package com.kumar.jarvis.wakeword

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.kumar.jarvis.VoiceCommandText
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Always-on Russian wake-word recognition using the small streaming Zipformer2 model.
 * Audio is processed locally by Sherpa-ONNX; Android SpeechRecognizer is not used here.
 */
internal class KumarSherpaWakeEngine(
    context: Context,
    private val onReady: () -> Unit,
    private val onProgress: (String, Int) -> Unit,
    private val onTranscript: (String) -> Unit,
    private val onDetected: (String) -> Unit,
    private val onError: (String) -> Unit
) : Closeable {
    private val app = context.applicationContext
    private val active = AtomicBoolean(false)

    @Volatile private var worker: Thread? = null
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var recognizer: OnlineRecognizer? = null
    @Volatile private var connection: HttpURLConnection? = null

    fun start() {
        if (!active.compareAndSet(false, true)) return
        worker = Thread({ runEngine() }, "Kumar-Sherpa-Wake").apply {
            isDaemon = true
            start()
        }
    }

    private fun runEngine() {
        try {
            val modelDir = ensureModel()
            if (!active.get()) return

            val config = OnlineRecognizerConfig(
                featConfig = FeatureConfig(
                    sampleRate = SAMPLE_RATE,
                    featureDim = 80,
                    dither = 3e-5f
                ),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = File(modelDir, ENCODER_FILE).absolutePath,
                        decoder = File(modelDir, DECODER_FILE).absolutePath,
                        joiner = File(modelDir, JOINER_FILE).absolutePath
                    ),
                    tokens = File(modelDir, TOKENS_FILE).absolutePath,
                    numThreads = 2,
                    provider = "cpu",
                    modelType = "zipformer2"
                ),
                endpointConfig = EndpointConfig(
                    rule1 = EndpointRule(false, 0.8f, 0.0f),
                    rule2 = EndpointRule(true, 0.5f, 0.0f),
                    rule3 = EndpointRule(false, 0.0f, 20.0f)
                ),
                enableEndpoint = true,
                decodingMethod = "modified_beam_search",
                maxActivePaths = 4
            )
            val asr = OnlineRecognizer(config = config)
            recognizer = asr
            if (!active.get()) return

            val audio = createRecorder()
            recorder = audio
            audio.startRecording()
            check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                "AudioRecord не перешёл в режим записи"
            }

            onReady()
            captureLoop(audio, asr)
        } catch (e: InterruptedException) {
            if (active.get()) onError(e.message ?: "Загрузка модели прервана")
        } catch (e: Throwable) {
            if (active.get()) onError(e.message ?: e.javaClass.simpleName)
        } finally {
            active.set(false)
            releaseResources()
            if (worker === Thread.currentThread()) worker = null
        }
    }

    private fun captureLoop(audio: AudioRecord, asr: OnlineRecognizer) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val pcm = ShortArray(CHUNK_SAMPLES)
        val stream = asr.createStream()
        var lastTranscript = ""

        try {
            while (active.get()) {
                val count = audio.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                if (count > 0) {
                    val samples = FloatArray(count) { pcm[it] / 32768.0f }
                    stream.acceptWaveform(samples, SAMPLE_RATE)

                    while (asr.isReady(stream)) {
                        asr.decode(stream)
                    }

                    val transcript = asr.getResult(stream).text.trim()
                    if (transcript.isNotBlank() && transcript != lastTranscript) {
                        lastTranscript = transcript
                        onTranscript(transcript)
                    }

                    if (asr.isEndpoint(stream)) {
                        val finalTranscript = asr.getResult(stream).text.trim()
                        if (VoiceCommandText.commandAfterWake(finalTranscript) != null) {
                            active.set(false)
                            onDetected(finalTranscript)
                            break
                        }
                        asr.reset(stream)
                        lastTranscript = ""
                    }
                } else if (count == AudioRecord.ERROR_DEAD_OBJECT ||
                    count == AudioRecord.ERROR_INVALID_OPERATION
                ) {
                    throw IllegalStateException("AudioRecord завершил запись (код " + count + ")")
                }
            }
        } finally {
            stream.release()
        }
    }

    private fun createRecorder(): AudioRecord {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("Разреши доступ к микрофону для локального wake word.")
        }
        val minBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        require(minBytes > 0) {
            "AudioRecord не поддерживает 16 кГц mono PCM16 (код " + minBytes + ")"
        }
        val bufferBytes = maxOf(minBytes * 2, CHUNK_SAMPLES * 2 * 4)

        val preferred = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferBytes
        )
        if (preferred.state == AudioRecord.STATE_INITIALIZED) return preferred
        preferred.release()

        val fallback = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferBytes
        )
        check(fallback.state == AudioRecord.STATE_INITIALIZED) {
            "Не удалось открыть локальный микрофон (VOICE_RECOGNITION и MIC недоступны)"
        }
        return fallback
    }

    private data class ModelFile(
        val name: String,
        val relativeUrl: String,
        val minBytes: Long,
        val maxBytes: Long,
        val sha256: String? = null
    )

    private fun ensureModel(): File {
        val dir = File(app.filesDir, MODEL_DIR).apply { mkdirs() }
        val files = listOf(
            ModelFile(
                ENCODER_FILE,
                "am-onnx/encoder.int8.onnx",
                25_000_000L,
                28_000_000L,
                ENCODER_SHA256
            ),
            ModelFile(
                DECODER_FILE,
                "am-onnx/decoder.int8.onnx",
                1_200_000L,
                1_500_000L,
                DECODER_SHA256
            ),
            ModelFile(
                JOINER_FILE,
                "am-onnx/joiner.int8.onnx",
                220_000L,
                300_000L,
                JOINER_SHA256
            ),
            ModelFile(
                TOKENS_FILE,
                "lang/tokens.txt",
                5_000L,
                8_000L
            )
        )

        files.forEach { spec ->
            if (!active.get()) throw InterruptedException("Загрузка модели остановлена")
            val target = File(dir, spec.name)
            if (isValid(target, spec)) return@forEach
            downloadFile(spec, target)
        }

        check(files.all { isValid(File(dir, it.name), it) }) {
            "Русская модель Sherpa-ONNX загружена не полностью"
        }
        return dir
    }

    private fun isValid(file: File, spec: ModelFile): Boolean {
        if (!file.isFile || file.length() !in spec.minBytes..spec.maxBytes) return false
        val expected = spec.sha256 ?: return true
        return runCatching { sha256(file) == expected }.getOrDefault(false)
    }

    private fun downloadFile(spec: ModelFile, target: File) {
        val temp = File(target.parentFile, target.name + ".part")
        temp.delete()
        val url = MODEL_BASE_URL + spec.relativeUrl
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Kumar-Jarviss-Android")
        }
        connection = conn
        try {
            conn.connect()
            check(conn.responseCode in 200..299) {
                "Не удалось скачать " + spec.name + ": HTTP " + conn.responseCode
            }
            val total = conn.contentLengthLong
            var downloaded = 0L
            var lastPercent = -1
            onProgress(spec.name, 0)
            conn.inputStream.use { input ->
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (!active.get()) throw InterruptedException("Загрузка модели остановлена")
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        downloaded += count
                        if (total > 0L) {
                            val percent = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(spec.name, percent)
                            }
                        }
                    }
                    output.fd.sync()
                }
            }
            check(temp.length() in spec.minBytes..spec.maxBytes) {
                "Размер файла модели не совпадает: " + spec.name + " (" + temp.length() + " байт)"
            }
            if (spec.sha256 != null) {
                check(sha256(temp) == spec.sha256) {
                    "Контрольная сумма файла модели не совпала: " + spec.name
                }
            }
            if (target.exists()) target.delete()
            check(temp.renameTo(target)) { "Не удалось сохранить файл модели: " + spec.name }
            onProgress(spec.name, 100)
        } finally {
            if (connection === conn) connection = null
            conn.disconnect()
            temp.delete()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count <= 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun releaseResources() {
        val audio = recorder
        recorder = null
        try {
            if (audio?.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop()
        } catch (_: Exception) { }
        try { audio?.release() } catch (_: Exception) { }

        val asr = recognizer
        recognizer = null
        try { asr?.release() } catch (_: Exception) { }
    }

    override fun close() {
        active.set(false)
        try { connection?.disconnect() } catch (_: Exception) { }
        try {
            if (recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder?.stop()
        } catch (_: Exception) { }
        worker?.interrupt()
        val thread = worker
        if (thread != null && thread !== Thread.currentThread()) {
            try { thread.join(1_500L) } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val CHUNK_SAMPLES = 1_600 // 100 ms
        private const val MODEL_DIR = "sherpa-vosk-small-streaming-ru-v054"
        private const val ENCODER_FILE = "encoder.int8.onnx"
        private const val DECODER_FILE = "decoder.int8.onnx"
        private const val JOINER_FILE = "joiner.int8.onnx"
        private const val TOKENS_FILE = "tokens.txt"
        private const val MODEL_REVISION = "e18123ee13f694036a1eea82eb43f9895387cb59"
        private const val MODEL_BASE_URL =
            "https://huggingface.co/alphacep/vosk-model-small-streaming-ru/resolve/" +
                MODEL_REVISION + "/"
        private const val ENCODER_SHA256 =
            "e0db705e94ec35d803b1df4f40cda23d064e1142977c80ab288430b109777a9d"
        private const val DECODER_SHA256 =
            "2b0df458692e1d090075c8249001136ef05240dd0d726a6b56552fd46c538b2d"
        private const val JOINER_SHA256 =
            "b55784b071ab7512eab4c7c44e4f5478284ef33c83562cc6a249b972515a31e5"
    }
}
