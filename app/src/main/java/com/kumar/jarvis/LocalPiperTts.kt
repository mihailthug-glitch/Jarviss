package com.kumar.jarvis

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * On-device Russian Piper voice. The model is downloaded once into app-private storage;
 * synthesis itself is fully offline. No Kumar server or API token is used for speech.
 */
object LocalPiperTts {
    private const val MODEL_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-ru_RU-dmitri-medium.tar.bz2"
    private const val MODEL_DIR = "vits-piper-ru_RU-dmitri-medium"
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var engine: OfflineTts? = null

    fun prepare(context: Context, onProgress: (Int) -> Unit = {}, callback: (Boolean, String?) -> Unit) {
        val app = context.applicationContext
        executor.execute {
            try {
                ensureModel(File(app.filesDir, MODEL_DIR)) { percent -> main.post { onProgress(percent) } }
                main.post { callback(true, null) }
            } catch (e: Exception) {
                main.post { callback(false, e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    fun synthesize(
        context: Context,
        text: String,
        onProgress: (Int) -> Unit = {},
        callback: (File?, String?) -> Unit
    ) {
        val app = context.applicationContext
        executor.execute {
            try {
                val cacheDir = File(app.cacheDir, "local-piper").apply { mkdirs() }
                val key = MessageDigest.getInstance("SHA-256")
                    .digest(text.toByteArray(Charsets.UTF_8))
                    .take(12).joinToString("") { "%02x".format(it) }
                val output = File(cacheDir, "$key.wav")
                if (output.isFile && output.length() > 1024L) {
                    output.setLastModified(System.currentTimeMillis())
                    main.post { callback(output, null) }
                    return@execute
                }
                val modelDir = File(app.filesDir, MODEL_DIR)
                ensureModel(modelDir) { percent -> main.post { onProgress(percent) } }
                val tts = engine ?: synchronized(this) {
                    engine ?: createEngine(modelDir).also { engine = it }
                }
                val audio = tts.generate(text.take(900))
                val temp = File(cacheDir, "$key.tmp.wav")
                audio.save(temp.absolutePath)
                if (!temp.renameTo(output)) {
                    temp.copyTo(output, overwrite = true)
                    temp.delete()
                }
                cacheDir.listFiles()?.filter { it.name.endsWith(".wav") }
                    ?.sortedByDescending { it.lastModified() }
                    ?.drop(40)?.forEach { it.delete() }
                main.post { callback(output, null) }
            } catch (e: Exception) {
                main.post { callback(null, e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    fun isModelInstalled(context: Context): Boolean {
        val dir = File(context.applicationContext.filesDir, MODEL_DIR)
        return File(dir, "ru_RU-dmitri-medium.onnx").isFile &&
            File(dir, "tokens.txt").isFile &&
            File(dir, "espeak-ng-data").isDirectory
    }

    private fun createEngine(dir: File): OfflineTts {
        val model = File(dir, "ru_RU-dmitri-medium.onnx")
        val tokens = File(dir, "tokens.txt")
        val espeak = File(dir, "espeak-ng-data")
        check(model.isFile && tokens.isFile && espeak.isDirectory) {
            "Файлы локального голоса неполные"
        }
        val vits = OfflineTtsVitsModelConfig(
            model = model.absolutePath,
            tokens = tokens.absolutePath,
            dataDir = espeak.absolutePath,
        )
        return OfflineTts(
            config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = vits,
                    numThreads = 2,
                    provider = "cpu",
                )
            )
        )
    }

    private fun ensureModel(dir: File, onProgress: (Int) -> Unit) {
        val model = File(dir, "ru_RU-dmitri-medium.onnx")
        val tokens = File(dir, "tokens.txt")
        val espeak = File(dir, "espeak-ng-data")
        if (model.isFile && tokens.isFile && espeak.isDirectory) return

        val archive = File(dir.parentFile, "$MODEL_DIR.tar.bz2")
        dir.parentFile?.mkdirs()
        val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 60000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Kumar-Jarviss-Android")
        }
        try {
            connection.connect()
            check(connection.responseCode in 200..299) {
                "Не удалось скачать голос: HTTP ${connection.responseCode}"
            }
            val totalBytes = connection.contentLengthLong
            var downloaded = 0L
            var lastReported = -1
            connection.inputStream.use { input ->
                FileOutputStream(archive).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        downloaded += count
                        if (totalBytes > 0L) {
                            val percent = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 99)
                            if (percent != lastReported) {
                                lastReported = percent
                                onProgress(percent)
                            }
                        }
                    }
                    output.fd.sync()
                }
            }
        } finally {
            connection.disconnect()
        }

        val staging = File(dir.parentFile, "$MODEL_DIR.extracting")
        staging.deleteRecursively()
        staging.mkdirs()
        try {
            TarArchiveInputStream(
                BufferedInputStream(BZip2CompressorInputStream(archive.inputStream()))
            ).use { tar ->
                while (true) {
                    val entry = tar.nextTarEntry ?: break
                    val target = File(staging, entry.name)
                    val root = staging.canonicalFile
                    check(target.canonicalFile.path == root.path ||
                        target.canonicalFile.path.startsWith(root.path + File.separator)) {
                        "Некорректный путь в архиве модели"
                    }
                    if (entry.isDirectory) target.mkdirs()
                    else {
                        target.parentFile?.mkdirs()
                        FileOutputStream(target).use { tar.copyTo(it, 64 * 1024) }
                    }
                }
            }
            val extractedRoot = File(staging, MODEL_DIR).takeIf { it.isDirectory } ?: staging
            check(File(extractedRoot, "ru_RU-dmitri-medium.onnx").isFile &&
                File(extractedRoot, "tokens.txt").isFile &&
                File(extractedRoot, "espeak-ng-data").isDirectory) {
                "Архив русского голоса повреждён или имеет неизвестную структуру"
            }
            dir.deleteRecursively()
            if (!extractedRoot.renameTo(dir)) {
                extractedRoot.copyRecursively(dir, overwrite = true)
            }
            onProgress(100)
        } finally {
            staging.deleteRecursively()
            archive.delete()
        }
    }

    fun shutdown() {
        synchronized(this) {
            try { engine?.release() } catch (_: Exception) { }
            engine = null
        }
    }
}
