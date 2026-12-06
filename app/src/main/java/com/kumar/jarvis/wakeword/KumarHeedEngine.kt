package com.kumar.jarvis.wakeword

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.exp

/**
 * On-device Heed ONNX detector. Audio is processed locally and never uploaded.
 * Bundled model assets are copied to private app storage on first use.
 */
internal class KumarHeedEngine(
    private val context: Context,
    private val onDetected: (Float) -> Unit,
    private val onError: (String) -> Unit
) : Closeable {
    private val active = AtomicBoolean(false)
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var worker: Thread? = null
    @Volatile private var session: OrtSession? = null
    private var environment: OrtEnvironment? = null
    private var preprocessor: HeedPreprocessor? = null
    private var threshold = DEFAULT_THRESHOLD
    private var consecutiveFrames = 2
    private var refractoryMs = 700L
    @Volatile private var lastTriggerAt = 0L

    @Synchronized
    fun start() {
        if (active.get()) return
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

            val env = OrtEnvironment.getEnvironment()
            val options = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(1)
                setInterOpNumThreads(1)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
            }
            environment = env
            session = env.createSession(model.absolutePath, options)

            val minBytes = AudioRecord.getMinBufferSize(
                HeedPreprocessor.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            require(minBytes > 0) { "AudioRecord не поддерживает 16 кГц mono PCM16 (код $minBytes)" }
            val audio = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                HeedPreprocessor.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBytes, CHUNK_SAMPLES * 2 * 3)
            )
            require(audio.state == AudioRecord.STATE_INITIALIZED) { "Не удалось открыть микрофон для локального wake word" }
            recorder = audio
            preprocessor = HeedPreprocessor()
            active.set(true)
            audio.startRecording()
            worker = Thread({ captureLoop(audio) }, "Kumar-Heed-WakeWord").apply {
                isDaemon = true
                start()
            }
        } catch (e: Throwable) {
            active.set(false)
            releaseResources()
            onError(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun captureLoop(audio: AudioRecord) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val pcm = ShortArray(CHUNK_SAMPLES)
        var above = 0
        try {
            while (active.get()) {
                val count = audio.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                if (count > 0) {
                    val processor = preprocessor ?: break
                    processor.ingest(pcm, count)
                    if (!processor.energyPasses()) {
                        above = 0
                        continue
                    }
                    val features = processor.features()
                    val env = environment ?: break
                    val currentSession = session ?: break
                    val tensor = OnnxTensor.createTensor(
                        env,
                        FloatBuffer.wrap(features),
                        longArrayOf(1, 40, 101)
                    )
                    val probability = try {
                        currentSession.run(mapOf("mel" to tensor)).use { result ->
                            val raw = result[0].value
                            val logit = when (raw) {
                                is Array<*> -> (raw[0] as FloatArray)[0]
                                is FloatArray -> raw[0]
                                else -> error("Неожиданный формат выхода ONNX: ${raw?.javaClass?.name}")
                            }
                            (1.0 / (1.0 + exp(-logit.toDouble()))).toFloat()
                        }
                    } finally {
                        tensor.close()
                    }
                    if (probability > threshold) above++ else above = 0
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (above >= consecutiveFrames && now - lastTriggerAt >= refractoryMs) {
                        lastTriggerAt = now
                        active.set(false)
                        onDetected(probability)
                        break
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
        try { session?.close() } catch (_: Exception) { }
        session = null
        try { environment?.close() } catch (_: Exception) { }
        environment = null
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
        private const val MODEL_SHA256 = "c1acbbe842b2e8f081b974813e0f8eefe8f1d46dd5aa14345bbc38402fec90991"
        private const val META_SHA256 = "3a6471eb1d1bd9529a40bdcb617c235742f4a5693f133f49cc2e4251bb627066"

        @Synchronized
        fun installModel(context: Context): File {
            val dir = File(context.filesDir, "wakeword").apply { mkdirs() }
            val model = File(dir, "wake.onnx")
            val metadata = File(dir, "wake.json")
            copyVerifiedAsset(context, "kumar-heed/wake.onnx", model, MODEL_SHA256)
            copyVerifiedAsset(context, "kumar-heed/wake.json", metadata, META_SHA256)
            return model
        }

        private fun copyVerifiedAsset(context: Context, asset: String, target: File, expectedHash: String) {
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
