package com.kumar.jarvis.wakeword

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import androidx.core.content.ContextCompat
import org.json.JSONObject
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * On-device Heed LiteRT detector. The small TFLite model is bundled in the APK
 * and copied into private app storage on first use. Audio never leaves device.
 */
internal class KumarHeedEngine(
    private val context: Context,
    private val onDetected: (Float) -> Unit,
    private val onError: (String) -> Unit,
    private val onDiagnostic: (micDb: Float, maxScore: Float, threshold: Float, energyPassed: Boolean) -> Unit
) : Closeable {
    private val active = AtomicBoolean(false)
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var worker: Thread? = null
    @Volatile private var interpreter: Interpreter? = null
    private var preprocessor: HeedPreprocessor? = null
    private var threshold = DEFAULT_THRESHOLD
    private var consecutiveFrames = 2
    private var refractoryMs = 700L
    @Volatile private var lastTriggerAt = 0L
    private val input = Array(1) { Array(40) { FloatArray(101) } }
    @Volatile private var output: Any? = null

    @Synchronized
    fun start(): Boolean {
        if (active.get()) return true
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onError("Разреши доступ к микрофону для локального wake word.")
            return false
        }
        try {
            val model = installModel(context)
            val metadata = File(model.parentFile, "wake.json")
            val meta = JSONObject(metadata.readText())
            require(meta.optString("phrase") == "Кумар") { "Файл модели предназначен не для фразы «Кумар»" }
            require(meta.optInt("sample_rate", 0) == HeedPreprocessor.SAMPLE_RATE) { "Неподдерживаемая частота модели" }
            require(meta.optInt("n_fft", 0) == 512 && meta.optInt("n_mels", 0) == 40) { "Неподдерживаемые параметры Heed" }
            threshold = meta.optDouble("threshold", DEFAULT_THRESHOLD.toDouble()).toFloat()
            consecutiveFrames = meta.optJSONObject("trigger")?.optInt("consecutive_frames", 2) ?: 2
            refractoryMs = ((meta.optJSONObject("trigger")?.optDouble("refractory_seconds", 0.7) ?: 0.7) * 1000).toLong()

            val options = Interpreter.Options().setNumThreads(2)
            val tflite = Interpreter(model, options)
            try {
                val inputTensor = tflite.getInputTensor(0)
                val outputTensor = tflite.getOutputTensor(0)
                require(inputTensor.shape().contentEquals(intArrayOf(1, 40, 101))) {
                    "Ожидается вход Heed [1, 40, 101], получено: ${inputTensor.shape().contentToString()}"
                }
                require(inputTensor.dataType() == DataType.FLOAT32) { "Вход Heed должен быть FLOAT32" }
                require(outputTensor.dataType() == DataType.FLOAT32) { "Выход Heed должен быть FLOAT32" }
                require(outputTensor.numElements() == 1) { "Ожидается один logit на выходе Heed" }
                // The bundled Heed model exports a rank-1 [1] output, while some
                // compatible exports use [1, 1]. TFLite requires the Java output
                // container to match the tensor rank exactly.
                val outputShape = outputTensor.shape()
                output = when (outputShape.size) {
                    1 -> FloatArray(outputShape[0])
                    2 -> Array(outputShape[0]) { FloatArray(outputShape[1]) }
                    else -> throw IllegalArgumentException(
                        "Неподдерживаемая форма выхода Heed: ${outputShape.contentToString()}"
                    )
                }
            } catch (e: Throwable) {
                tflite.close()
                throw e
            }
            interpreter = tflite

            val minBytes = AudioRecord.getMinBufferSize(
                HeedPreprocessor.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            require(minBytes > 0) { "AudioRecord не поддерживает 16 кГц mono PCM16 (код $minBytes)" }
            val bufferBytes = maxOf(minBytes, CHUNK_SAMPLES * 2 * 3)
            val preferredAudio = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                HeedPreprocessor.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes
            )
            val audio = if (preferredAudio.state == AudioRecord.STATE_INITIALIZED) {
                preferredAudio
            } else {
                // Some Android vendors do not expose VOICE_RECOGNITION at 16 kHz.
                // Retry the same local stream through MIC instead of falling back to
                // the noisy system SpeechRecognizer loop.
                preferredAudio.release()
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    HeedPreprocessor.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes
                )
            }
            require(audio.state == AudioRecord.STATE_INITIALIZED) {
                "Не удалось открыть локальный микрофон Heed (VOICE_RECOGNITION и MIC недоступны)"
            }
            recorder = audio
            preprocessor = HeedPreprocessor()
            active.set(true)
            audio.startRecording()
            worker = Thread({ captureLoop(audio) }, "Kumar-Heed-WakeWord").apply {
                isDaemon = true
                start()
            }
            return true
        } catch (e: Throwable) {
            active.set(false)
            releaseResources()
            onError(e.message ?: e.javaClass.simpleName)
            return false
        }
    }

    private fun captureLoop(audio: AudioRecord) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val pcm = ShortArray(CHUNK_SAMPLES)
        var above = 0
        var diagnosticWindowAt = android.os.SystemClock.elapsedRealtime()
        var maxMicDb = -180f
        var maxScore = 0f
        var energyPassed = false
        try {
            while (active.get()) {
                val count = audio.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                if (count > 0) {
                    // Only calculate levels. Raw audio is never stored, logged, or transmitted.
                    var squareSum = 0.0
                    for (i in 0 until count) {
                        val sample = pcm[i].toDouble() / 32768.0
                        squareSum += sample * sample
                    }
                    val rms = sqrt(squareSum / count)
                    val micDb = if (rms < 1e-9) -180.0 else 20.0 * log10(rms)
                    if (micDb > maxMicDb) maxMicDb = micDb.toFloat()

                    val processor = preprocessor ?: break
                    processor.ingest(pcm, count)
                    energyPassed = processor.energyPasses()
                    if (!energyPassed) {
                        above = 0
                    } else {
                        val features = processor.features()
                        for (mel in 0 until 40) {
                            System.arraycopy(features, mel * 101, input[0][mel], 0, 101)
                        }
                        val currentInterpreter = interpreter ?: break
                        val currentOutput = output ?: break
                        currentInterpreter.run(input, currentOutput)
                        val probability = HeedScore.probability(currentOutput)
                        if (probability > maxScore) maxScore = probability
                        if (probability > threshold) above++ else above = 0
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (above >= consecutiveFrames && now - lastTriggerAt >= refractoryMs) {
                            lastTriggerAt = now
                            active.set(false)
                            onDetected(probability)
                            break
                        }
                    }

                    val diagnosticNow = android.os.SystemClock.elapsedRealtime()
                    if (diagnosticNow - diagnosticWindowAt >= 1_000L) {
                        onDiagnostic(maxMicDb, maxScore, threshold, energyPassed)
                        diagnosticWindowAt = diagnosticNow
                        maxMicDb = -180f
                        maxScore = 0f
                    }
                } else if (count == AudioRecord.ERROR_DEAD_OBJECT || count == AudioRecord.ERROR_INVALID_OPERATION) {
                    throw IllegalStateException("AudioRecord завершил запись (код $count)")
                }
            }
        } catch (e: Throwable) {
            if (active.get()) onError(e.message ?: e.javaClass.simpleName)
        } finally {
            active.set(false)
            try { if (audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop() } catch (_: Exception) { }
            try { audio.release() } catch (_: Exception) { }
            if (recorder === audio) recorder = null
            releaseResources()
            if (worker === Thread.currentThread()) worker = null
        }
    }

    @Synchronized
    private fun releaseResources() {
        try { interpreter?.close() } catch (_: Exception) { }
        interpreter = null
        preprocessor = null
    }

    override fun close() {
        active.set(false)
        val audio = recorder
        try { if (audio?.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop() } catch (_: Exception) { }
        val thread = worker
        if (thread != null && thread !== Thread.currentThread()) {
            try { thread.join(900) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        }
        if (thread == null || !thread.isAlive) {
            try { audio?.release() } catch (_: Exception) { }
            recorder = null
            releaseResources()
            worker = null
        }
    }

    companion object {
        private const val DEFAULT_THRESHOLD = 0.626f
        private const val CHUNK_SAMPLES = 1600 // 100 ms
        private const val MODEL_SHA256 = "87a4433ba3ff8ea1990d7401227041fb215a1f80e6850919def3eb5eca64c841"
        private const val META_SHA256 = "113903c1d42b5ae7a1f0a81e84ad38f4608bb18dfb9df1040fc523fa70707329"

        @Synchronized
        fun installModel(context: Context): File {
            val dir = File(context.filesDir, "wakeword").apply { mkdirs() }
            val model = File(dir, "wake.tflite")
            val metadata = File(dir, "wake.json")
            copyVerifiedAsset(context, "kumar-heed/wake.tflite", model, MODEL_SHA256)
            copyVerifiedAsset(context, "kumar-heed/wake.json", metadata, META_SHA256)
            return model
        }

        private fun copyVerifiedAsset(context: Context, asset: String, target: File, expectedHash: String) {
            require(expectedHash.length == 64) { "Хеш модели ещё не настроен: $asset" }
            if (target.isFile && sha256(target) == expectedHash) return
            val temp = File(target.parentFile, target.name + ".tmp")
            context.assets.open(asset).use { input ->
                FileOutputStream(temp).use { output -> input.copyTo(output) }
            }
            require(sha256(temp) == expectedHash) { "Контрольная сумма файла модели не совпала: $asset" }
            if (target.exists()) target.delete()
            check(temp.renameTo(target)) { "Не удалось установить файл модели: $asset" }
        }

        private fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n <= 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

/** Pure helpers for the model output: the exported Heed model emits one raw logit, sigmoid gives the probability. */
internal object HeedScore {
    fun logit(container: Any?): Float = when (container) {
        is FloatArray -> container[0]
        is Array<*> -> (container[0] as FloatArray)[0]
        else -> throw IllegalStateException("Неизвестный контейнер выхода Heed")
    }

    fun sigmoid(logit: Float): Float = (1.0 / (1.0 + kotlin.math.exp(-logit.toDouble()))).toFloat()

    fun probability(container: Any?): Float = sigmoid(logit(container))
}
