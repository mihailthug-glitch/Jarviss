package com.kumar.jarvis

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.view.View
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import java.io.File

/**
 * Запись видеокружка на CameraX: живой превью, переключение камеры и сегменты записи.
 * Один экземпляр на одну запись. После [release] его нельзя открыть снова.
 */
class KumarCircleCamera(
    private val ctx: Context,
    private val onDone: (List<File>, Boolean) -> Unit,
    private val onError: (String) -> Unit,
) : LifecycleOwner {

    private val registry = LifecycleRegistry(this)
    override fun getLifecycle(): Lifecycle = registry

    val previewView: PreviewView = PreviewView(ctx).apply {
        scaleType = PreviewView.ScaleType.FILL_CENTER
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
    }

    var front = true
        private set
    private var provider: ProcessCameraProvider? = null
    private var capture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var segmentFile: File? = null
    private val segments = mutableListOf<File>()
    private var userStopping = false
    private var sendOnStop = false
    private var pendingRestart = false
    private var released = false
    private var switching = false
    private var camera: androidx.camera.core.Camera? = null
    var paused = false
        private set
    var torch = false
        private set

    init {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    /** Поднимает превью. [onBound] вызывается, когда камера готова к записи. */
    fun open(onBound: () -> Unit) {
        if (released) return
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            try {
                provider = future.get()
                bind(onBound)
            } catch (e: Exception) {
                onError("Камера недоступна: " + (e.message ?: "ошибка"))
            }
        }, ContextCompat.getMainExecutor(ctx))
    }

    private fun bind(onBound: () -> Unit) {
        val p = provider ?: return
        if (released) return
        val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(Quality.SD))
            .setTargetVideoEncodingBitRate(700_000)
            .build()
        val newCapture = VideoCapture.withOutput(recorder)
        try {
            p.unbindAll()
            camera = p.bindToLifecycle(this, selector, preview, newCapture)
            capture = newCapture
            switching = false
            if (torch) camera?.cameraControl?.enableTorch(!front)
            onBound()
        } catch (e: Exception) {
            onError("Не удалось открыть " + (if (front) "фронтальную" else "основную") + " камеру.")
        }
    }

    /** Начинает новый сегмент записи. Вызывать после [open]. */
    fun begin() {
        // Remove abandoned recording segments from an earlier force-stop or camera failure.
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        ctx.cacheDir.listFiles()?.filter {
            it.isFile && it.name.startsWith("video_note_") && it.lastModified() < cutoff
        }?.forEach { runCatching { it.delete() } }
        val cap = capture ?: return
        if (recording != null || released) return
        val file = File(ctx.cacheDir, "video_note_${System.nanoTime()}.mp4")
        segmentFile = file
        var pending = cap.output.prepareRecording(ctx, FileOutputOptions.Builder(file).build())
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            pending = pending.withAudioEnabled()
        }
        recording = pending.start(ContextCompat.getMainExecutor(ctx)) { event -> onEvent(event) }
    }

    /** Переключает камеру. Если идёт запись, текущий сегмент закрывается и пишется новый с другой камеры. */
    fun flip() {
        if (released || switching) return
        switching = true
        paused = false
        front = !front
        val rec = recording
        if (rec != null) {
            pendingRestart = true
            rec.stop()
        } else {
            capture?.let { bind { } }
        }
    }

    fun togglePause(): Boolean {
        val rec = recording ?: return paused
        paused = !paused
        if (paused) rec.pause() else rec.resume()
        return paused
    }

    /** У фронтальной камеры фонарика нет: там экран сам светлеет. */
    fun toggleTorch(): Boolean {
        torch = !torch
        camera?.cameraControl?.enableTorch(torch && !front)
        return torch
    }

    /** Останавливает запись. [send] = true: отправить склеенные сегменты, false: отменить. */
    fun stop(send: Boolean) {
        if (released) return
        sendOnStop = send
        val rec = recording
        if (rec == null) {
            finishAll()
            return
        }
        userStopping = true
        rec.stop()
    }

    private fun onEvent(event: VideoRecordEvent) {
        if (event !is VideoRecordEvent.Finalize) return
        recording = null
        val file = segmentFile
        segmentFile = null
        if (released) {
            file?.delete()
            segments.forEach { it.delete() }
            segments.clear()
            return
        }
        val ok = event.error == VideoRecordEvent.Finalize.ERROR_NONE ||
            event.error == VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED ||
            event.error == VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED
        if (file != null && ok && file.exists() && file.length() > 0L) segments += file else file?.delete()
        if (userStopping) {
            userStopping = false
            pendingRestart = false
            finishAll()
            return
        }
        if (pendingRestart) {
            pendingRestart = false
            bind { begin() }
            return
        }
        if (!ok) onError("Запись кружка прервалась.")
    }

    private fun finishAll() {
        val result = segments.toList()
        segments.clear()
        onDone(result, sendOnStop)
    }

    /** Освобождает камеру. Файлы сегментов не трогает: их забирает [onDone]. */
    fun release() {
        if (released) return
        released = true
        val activeSegment = segmentFile
        segmentFile = null
        try { recording?.close() } catch (_: Exception) {}
        recording = null
        runCatching { activeSegment?.delete() }
        segments.forEach { runCatching { it.delete() } }
        segments.clear()
        try { provider?.unbindAll() } catch (_: Exception) {}
        registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    }

    /** Нужен, чтобы превью можно было встроить в любой контейнер. */
    fun detachPreview(): View {
        (previewView.parent as? android.view.ViewGroup)?.removeView(previewView)
        return previewView
    }
}
