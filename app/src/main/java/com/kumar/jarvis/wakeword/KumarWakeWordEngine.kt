package com.kumar.jarvis.wakeword

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local, streaming microWakeWord runtime.
 *
 * The model must be trained for the same microWakeWord frontend and have a
 * streaming int8 input [1, stride, 40] and a single quantized probability output.
 * No audio leaves the device. One instance owns the microphone until close().
 */
internal class KumarWakeWordEngine(
    private val context: Context,
    private val modelFile: File,
    private val cutoff: Float = 0.90f,
    private val window: Int = 10,
    private val onDetected: (Float) -> Unit,
    private val onError: (String) -> Unit
) : Closeable {
    private val active = AtomicBoolean(false)
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var worker: Thread? = null
    private var interpreter: Interpreter? = null
    private var detector: KumarMicroDetector? = null
    @Volatile private var lastTriggerAt = 0L

    @Synchronized
    fun start() {
        if (active.get()) return
        try {
            require(modelFile.isFile && modelFile.length() > 1024) { "Файл модели Кумара не найден: ${modelFile.absolutePath}" }
            val modelBuffer = FileInputStream(modelFile).use { input ->
                input.channel.map(FileChannel.MapMode.READ_ONLY, 0, modelFile.length())
            }
            val tflite = Interpreter(modelBuffer, Interpreter.Options().setNumThreads(1))
            try {
                val input = tflite.getInputTensor(0)
                val output = tflite.getOutputTensor(0)
                val shape = input.shape()
                require(shape.size == 3 && shape[0] == 1 && shape[1] == 3 && shape[2] == MicroFrontend.CHANNELS) {
                    "Ожидается streaming-вход [1, 3, 40], получено: ${shape.contentToString()}"
                }
                require(input.dataType() == DataType.INT8) { "Вход модели должен быть INT8" }
                require(output.dataType() == DataType.UINT8 && output.numElements() == 1) {
                    "Выход модели должен быть одним UINT8 score"
                }
                val tensors = KumarMicroTensors(
                    stride = shape[1],
                    inputScale = input.quantizationParams().scale,
                    inputZeroPoint = input.quantizationParams().zeroPoint,
                    outputScale = output.quantizationParams().scale,
                    outputZeroPoint = output.quantizationParams().zeroPoint
                )
                require(tensors.inputScale > 0f && tensors.outputScale > 0f) { "У модели отсутствуют параметры quantization" }
                interpreter = tflite
                detector = KumarMicroDetector(tensors, window) { bytes ->
                    val inBuffer = ByteBuffer.allocateDirect(input.numBytes()).order(ByteOrder.nativeOrder())
                    inBuffer.put(bytes).rewind()
                    val outBuffer = ByteBuffer.allocateDirect(output.numBytes()).order(ByteOrder.nativeOrder())
                    tflite.run(inBuffer, outBuffer)
                    outBuffer.get(0).toInt() and 0xFF
                }
            } catch (e: Throwable) {
                tflite.close()
                throw e
            }

            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                throw SecurityException("Разреши доступ к микрофону для локального wake word.")
            }
            val minBytes = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            require(minBytes > 0) { "AudioRecord не поддерживает 16 кГц mono PCM16 (код $minBytes)" }
            val audio = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBytes, FRAME_SAMPLES * 2 * 4)
            )
            require(audio.state == AudioRecord.STATE_INITIALIZED) { "Не удалось открыть микрофон для локального wake word" }
            recorder = audio
            active.set(true)
            audio.startRecording()
            worker = Thread({ captureLoop(audio) }, "Kumar-WakeWord").apply {
                isDaemon = true
                start()
            }
        } catch (e: Throwable) {
            active.set(false)
            recorder?.release()
            recorder = null
            interpreter?.close()
            interpreter = null
            detector = null
            onError(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun captureLoop(audio: AudioRecord) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val frame = ShortArray(FRAME_SAMPLES)
        try {
            while (active.get()) {
                val count = audio.read(frame, 0, frame.size, AudioRecord.READ_BLOCKING)
                if (count > 0) {
                    val samples = if (count == frame.size) frame else frame.copyOf(count)
                    val score = detector?.accept(samples) ?: 0f
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (score >= cutoff && now - lastTriggerAt >= COOLDOWN_MS) {
                        lastTriggerAt = now
                        active.set(false)
                        onDetected(score)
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
            synchronized(this) {
                interpreter?.close()
                interpreter = null
                detector = null
                if (worker === Thread.currentThread()) worker = null
            }
        }
    }

    override fun close() {
        active.set(false)
        val audio = recorder
        try { if (audio?.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop() } catch (_: Exception) { }
        val thread = worker
        if (thread != null && thread !== Thread.currentThread()) {
            try { thread.join(700) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        }
        if (thread == null || !thread.isAlive) {
            synchronized(this) {
                try { audio?.release() } catch (_: Exception) { }
                recorder = null
                interpreter?.close()
                interpreter = null
                detector = null
                worker = null
            }
        }
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val FRAME_SAMPLES = 160 // 10 ms
        private const val COOLDOWN_MS = 2_500L
    }
}

internal data class KumarMicroTensors(
    val stride: Int,
    val inputScale: Float,
    val inputZeroPoint: Int,
    val outputScale: Float,
    val outputZeroPoint: Int
)

/** Streaming microWakeWord frontend + quantization + sliding probability window. */
internal class KumarMicroDetector(
    private val tensors: KumarMicroTensors,
    window: Int,
    private val invoke: (ByteArray) -> Int
) {
    private val frontend = MicroFrontend()
    private val pending = ShortArray(MicroFrontend.STEP)
    private var pendingCount = 0
    private val input = ByteArray(tensors.stride * MicroFrontend.CHANNELS)
    private var rows = 0
    private val probabilities = FloatArray(window.coerceAtLeast(1))
    private var seen = 0

    fun accept(samples: ShortArray): Float {
        var best = 0f
        var offset = 0
        while (offset < samples.size) {
            val n = minOf(MicroFrontend.STEP - pendingCount, samples.size - offset)
            System.arraycopy(samples, offset, pending, pendingCount, n)
            pendingCount += n
            offset += n
            if (pendingCount < MicroFrontend.STEP) continue
            pendingCount = 0
            val features = frontend.accept(pending) ?: continue
            val score = step(features)
            if (score > best) best = score
        }
        return best
    }

    private fun step(features: IntArray): Float {
        val base = rows * MicroFrontend.CHANNELS
        for (c in 0 until MicroFrontend.CHANNELS) {
            val q = Math.rint(features[c] * 0.0390625 / tensors.inputScale.toDouble() + tensors.inputZeroPoint)
            input[base + c] = q.coerceIn(-128.0, 127.0).toInt().toByte()
        }
        if (++rows < tensors.stride) return 0f
        rows = 0
        val raw = invoke(input)
        probabilities[seen % probabilities.size] =
            (raw - tensors.outputZeroPoint) * tensors.outputScale
        seen++
        if (seen < probabilities.size) return 0f
        return probabilities.sum() / probabilities.size
    }
}
