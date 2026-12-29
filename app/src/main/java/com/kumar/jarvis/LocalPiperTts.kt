package com.kumar.jarvis

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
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
 * On-device Russian voices. Only the model archive is downloaded once.
 * Synthesis and the Kumar signature tone remain on the device.
 */
object LocalPiperTts {
    enum class Profile(val modelName: String, val label: String, val revision: String, val archiveSha: String?) {
        LIVE("sherpa-onnx-supertonic-3-tts-int8-2026-05-11", "Kumar · Live", KumarLiveTone.VERSION,
            "82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427"),
        KUMAR("ru_RU-denis-medium", "Kumar · Signature", KumarVoiceTone.VERSION,
            "efa4c18e0b5e32b81d1b6df36b9d312831e5d545200e27848ef926a4cd930300"),
        DMITRI("ru_RU-dmitri-medium", "Дмитрий · классический", "dmitri-v1", null);
        val directory: String get() = if (this == LIVE) modelName else "vits-piper-$modelName"
        val url: String get() = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/$directory.tar.bz2"
    }

    private const val MAX_DOWNLOAD_BYTES = 150_000_000L
    private const val MAX_EXTRACT_BYTES = 180_000_000L
    private const val DOWNLOAD_COOLDOWN_MS = 90_000L
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    // All native engine lifecycle operations run on the same worker.
    private var engine: OfflineTts? = null
    private var engineProfile: Profile? = null
    private val retryAt = mutableMapOf<Profile, Long>()

    const val LIVE_LICENSE_ACCEPTED = "supertonic3_license_accepted_v1"

    fun selected(context: Context): Profile {
        val prefs = Brain.prefs(context.applicationContext)
        // Live is the default profile, but its model is only used after
        // the owner/device user accepts the one-time model licence.
        if (prefs.getBoolean("live_voice", true) && prefs.getBoolean(LIVE_LICENSE_ACCEPTED, false)) return Profile.LIVE
        return if (prefs.getBoolean("signature_voice", true)) Profile.KUMAR else Profile.DMITRI
    }

    private fun liveSpeaker(context: Context): Int =
        if (Brain.prefs(context.applicationContext).getBoolean("live_energetic", false))
            KumarLiveTone.ENERGETIC_SPEAKER else KumarLiveTone.DEEP_SPEAKER

    fun installedFallback(context: Context, profile: Profile): Profile? = when (profile) {
        Profile.LIVE -> listOf(Profile.KUMAR, Profile.DMITRI).firstOrNull { isModelInstalled(context, it) }
        Profile.KUMAR -> Profile.DMITRI.takeIf { isModelInstalled(context, it) }
        Profile.DMITRI -> null
    }

    fun prepare(
        context: Context,
        profile: Profile = selected(context),
        forceRetry: Boolean = false,
        onProgress: (Int) -> Unit = {},
        callback: (Boolean, String?) -> Unit
    ) {
        val app = context.applicationContext
        executor.execute {
            try {
                ensureModel(app, profile, forceRetry) { percent -> main.post { onProgress(percent) } }
                main.post { callback(true, null) }
            } catch (e: Exception) {
                main.post { callback(false, e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    fun synthesize(
        context: Context,
        text: String,
        profile: Profile = selected(context),
        forceFresh: Boolean = false,
        onProgress: (Int) -> Unit = {},
        callback: (File?, String?) -> Unit
    ) {
        val app = context.applicationContext
        executor.execute {
            var temp: File? = null
            try {
                // Model/profile changes never reuse a stale recording.
                if (profile == Profile.LIVE) check(Brain.prefs(app).getBoolean(LIVE_LICENSE_ACCEPTED, false)) {
                    "Сначала прими лицензию модели Kumar Live"
                }
                val speech = if (profile == Profile.LIVE) KumarLiveTone.spokenText(text.take(900)) else text.take(900)
                val speaker = if (profile == Profile.LIVE) liveSpeaker(app) else 0
                val cacheDir = File(app.cacheDir, "local-piper").apply { mkdirs() }
                val key = sha256((profile.revision + ":" + speaker + "\u0000" + speech).toByteArray(Charsets.UTF_8)).take(24)
                val output = File(cacheDir, "$key.wav")
                if (!forceFresh && output.isFile && output.length() > 1024L) {
                    output.setLastModified(System.currentTimeMillis())
                    main.post { callback(output, null) }
                    return@execute
                }
                ensureModel(app, profile, false) { percent -> main.post { onProgress(percent) } }
                if (engineProfile != profile || engine == null) {
                    releaseEngine()
                    engine = createEngine(File(app.filesDir, profile.directory), profile)
                    engineProfile = profile
                }
                val tts = checkNotNull(engine)
                val audio = if (profile == Profile.LIVE) tts.generateWithConfig(
                    text = speech,
                    config = GenerationConfig(sid = speaker, numSteps = KumarLiveTone.STEPS,
                        speed = KumarLiveTone.SPEED, extra = mapOf("lang" to "ru"))
                ) else tts.generate(speech, speed = if (profile == Profile.KUMAR) KumarVoiceTone.SYNTH_SPEED else 1f)
                check(audio.samples.isNotEmpty()) { "Модель не создала аудио" }
                val processed = when (profile) {
                    Profile.LIVE -> GeneratedAudio(KumarLiveTone.process(audio.samples, audio.sampleRate), audio.sampleRate)
                    Profile.KUMAR -> GeneratedAudio(KumarVoiceTone.process(audio.samples, audio.sampleRate), audio.sampleRate)
                    Profile.DMITRI -> audio
                }
                val staging = File(cacheDir, "$key.tmp.wav")
                temp = staging
                check(processed.save(staging.absolutePath) && staging.length() > 1024L) { "Не удалось записать локальное аудио" }
                if (!staging.renameTo(output)) {
                    staging.copyTo(output, overwrite = true)
                    staging.delete()
                }
                // Cache is private, bounded, and used only to avoid repeat CPU work.
                cacheDir.listFiles()?.filter { it.name.endsWith(".wav") }
                    ?.sortedByDescending { it.lastModified() }
                    ?.drop(30)?.forEach { it.delete() }
                main.post { callback(output, null) }
            } catch (e: Exception) {
                main.post { callback(null, e.message ?: e.javaClass.simpleName) }
            } finally { temp?.delete() }
        }
    }

    fun isModelInstalled(context: Context, profile: Profile = selected(context)): Boolean =
        installed(File(context.applicationContext.filesDir, profile.directory), profile)

    private fun filesPresent(dir: File, profile: Profile): Boolean =
        if (profile == Profile.LIVE) listOf("duration_predictor.int8.onnx", "text_encoder.int8.onnx",
            "vector_estimator.int8.onnx", "vocoder.int8.onnx", "tts.json", "unicode_indexer.bin", "voice.bin")
            .all { File(dir, it).length() > 0L }
        else File(dir, "${profile.modelName}.onnx").length() > 1024L &&
            File(dir, "tokens.txt").length() > 0L && File(dir, "espeak-ng-data").isDirectory

    private fun installed(dir: File, profile: Profile): Boolean =
        filesPresent(dir, profile) && (profile.archiveSha == null ||
            runCatching { File(dir, ".verified").readText().trim() == profile.archiveSha }.getOrDefault(false))

    private fun createEngine(dir: File, profile: Profile): OfflineTts {
        check(installed(dir, profile)) { "Файлы локального голоса неполные" }
        val modelConfig = if (profile == Profile.LIVE) OfflineTtsModelConfig(
            supertonic = OfflineTtsSupertonicModelConfig(
                durationPredictor = File(dir, "duration_predictor.int8.onnx").absolutePath,
                textEncoder = File(dir, "text_encoder.int8.onnx").absolutePath,
                vectorEstimator = File(dir, "vector_estimator.int8.onnx").absolutePath,
                vocoder = File(dir, "vocoder.int8.onnx").absolutePath,
                ttsJson = File(dir, "tts.json").absolutePath,
                unicodeIndexer = File(dir, "unicode_indexer.bin").absolutePath,
                voiceStyle = File(dir, "voice.bin").absolutePath,
            ),
            numThreads = 2,
            provider = "cpu",
        ) else OfflineTtsModelConfig(
            vits = OfflineTtsVitsModelConfig(
                model = File(dir, "${profile.modelName}.onnx").absolutePath,
                tokens = File(dir, "tokens.txt").absolutePath,
                dataDir = File(dir, "espeak-ng-data").absolutePath,
            ),
            numThreads = 2,
            provider = "cpu",
        )
        return OfflineTts(config = OfflineTtsConfig(model = modelConfig))
    }

    private fun ensureModel(context: Context, profile: Profile, force: Boolean, onProgress: (Int) -> Unit) {
        if (profile == Profile.LIVE) check(Brain.prefs(context).getBoolean(LIVE_LICENSE_ACCEPTED, false)) {
            "Сначала прими лицензию модели Kumar Live"
        }
        val dir = File(context.filesDir, profile.directory)
        if (installed(dir, profile)) return
        val now = SystemClock.elapsedRealtime()
        if (!force && now < (retryAt[profile] ?: 0L)) error("Загрузка голоса временно недоступна; повтор позже")
        try {
            download(dir, profile, onProgress)
            retryAt.remove(profile)
        } catch (e: Exception) {
            retryAt[profile] = SystemClock.elapsedRealtime() + DOWNLOAD_COOLDOWN_MS
            throw e
        }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    private fun download(dir: File, profile: Profile, onProgress: (Int) -> Unit) {
        val archive = File(dir.parentFile, "${profile.directory}.tar.bz2.part")
        val staging = File(dir.parentFile, "${profile.directory}.extracting")
        dir.parentFile?.mkdirs()
        archive.delete()
        staging.deleteRecursively()
        try {
            val connection = (URL(profile.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 45000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Kumar-Jarviss-Android")
            }
            val digest = MessageDigest.getInstance("SHA-256")
            try {
                connection.connect()
                check(connection.responseCode in 200..299 && connection.url.protocol == "https") {
                    "Не удалось скачать голос: HTTP ${connection.responseCode}"
                }
                val totalBytes = connection.contentLengthLong
                check(totalBytes <= MAX_DOWNLOAD_BYTES) { "Архив голоса слишком большой" }
                var downloaded = 0L
                var lastReported = -1
                connection.inputStream.use { input ->
                    FileOutputStream(archive).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            downloaded += count
                            check(downloaded <= MAX_DOWNLOAD_BYTES) { "Архив голоса слишком большой" }
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            if (totalBytes > 0L) {
                                val percent = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 99)
                                if (percent != lastReported) {
                                    onProgress(percent)
                                    lastReported = percent
                                }
                            }
                        }
                    }
                }
                check(downloaded > 0 && (totalBytes <= 0L || downloaded == totalBytes)) { "Архив голоса загружен не полностью" }
            } finally { connection.disconnect() }

            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            check(profile.archiveSha == null || profile.archiveSha == hash) { "Проверка целостности модели не прошла" }
            staging.mkdirs()
            val root = staging.canonicalFile
            var extracted = 0L
            var entries = 0
            TarArchiveInputStream(BufferedInputStream(BZip2CompressorInputStream(archive.inputStream()))).use { tar ->
                while (true) {
                    val entry = tar.nextTarEntry ?: break
                    check(++entries <= 4096 && entry.size >= 0 && entry.size <= MAX_EXTRACT_BYTES - extracted) { "Архив модели превышает лимит" }
                    check(entry.isDirectory || (entry.isFile && !entry.isSymbolicLink && !entry.isLink)) { "Недопустимый элемент архива модели" }
                    val target = File(staging, entry.name)
                    val canonical = target.canonicalFile
                    check(canonical.path == root.path || canonical.path.startsWith(root.path + File.separator)) { "Некорректный путь в архиве модели" }
                    if (entry.isDirectory) target.mkdirs()
                    else {
                        target.parentFile?.mkdirs()
                        FileOutputStream(target).use { out ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val count = tar.read(buffer)
                                if (count < 0) break
                                extracted += count
                                check(extracted <= MAX_EXTRACT_BYTES) { "Архив модели превышает лимит" }
                                out.write(buffer, 0, count)
                            }
                        }
                    }
                }
            }
            val extractedRoot = File(staging, profile.directory).takeIf { it.isDirectory } ?: staging
            check(filesPresent(extractedRoot, profile)) { "Архив русского голоса повреждён или имеет неизвестную структуру" }
            profile.archiveSha?.let { File(extractedRoot, ".verified").writeText(it) }
            if (dir.exists()) dir.deleteRecursively()
            if (!extractedRoot.renameTo(dir)) {
                check(extractedRoot.copyRecursively(dir, overwrite = true)) { "Не удалось сохранить модель" }
            }
            check(installed(dir, profile)) { "Модель голоса не установлена" }
            onProgress(100)
        } finally {
            staging.deleteRecursively()
            archive.delete()
        }
    }

    private fun releaseEngine() {
        try { engine?.release() } catch (_: Exception) { }
        engine = null
        engineProfile = null
    }

    fun shutdown() {
        executor.execute { releaseEngine() }
    }
}
