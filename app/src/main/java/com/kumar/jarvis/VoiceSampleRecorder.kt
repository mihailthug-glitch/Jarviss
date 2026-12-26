package com.kumar.jarvis

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.app.AlertDialog
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.media.AudioManager
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Records short labelled clips of the owner's voice (16 kHz mono PCM16 WAV) so the local «Кумар»
 * wake-word model can be fine-tuned on real speech. Clips stay in the app's private storage and are
 * only shared when the owner taps the share sheet at the end.
 */
internal object VoiceSampleRecorder {
    private const val RATE = 16_000
    private const val CLIP_MS = 1_600

    private data class Step(val kind: String, val phrase: String, val hint: String)

    private val negatives = listOf(
        "Привет", "Какая сегодня погода", "Включи музыку", "Комар", "Кумир", "Камаз", "Макар", "Кума",
        "Открой ютуб", "Спасибо", "Который час", "Сыграй что-нибудь", "Кумыс", "Марк", "Позвони маме"
    )
    private val hints = listOf("обычным голосом", "тише", "громче", "быстро", "с расстояния ~2 метра", "как будто зовёшь")

    private fun script(): List<Step> {
        val pos = (0 until 42).map { Step("positive", "Кумар", hints[it / 7]) }
        val neg = (0 until 30).map { Step("negative", negatives[it % negatives.size], "обычным голосом") }
        // Alternate so the same phrase is never repeated for long: ~3 positives, then ~2 negatives.
        val out = ArrayList<Step>()
        var p = 0; var n = 0
        while (p < pos.size || n < neg.size) {
            repeat(3) { if (p < pos.size) out += pos[p++] }
            repeat(2) { if (n < neg.size) out += neg[n++] }
        }
        return out
    }

    fun root(activity: Activity) = File(activity.getExternalFilesDir(null), "kumar_voice")

    fun start(activity: Activity, onFinished: () -> Unit) {
        val steps = script()
        val dir = root(activity).apply { deleteRecursively(); File(this, "positive").mkdirs(); File(this, "negative").mkdirs() }

        val title = TextView(activity).apply { textSize = 15f; gravity = Gravity.CENTER; text = "Подготовка…" }
        val phrase = TextView(activity).apply { textSize = 30f; gravity = Gravity.CENTER; setPadding(0, 24, 0, 8) }
        val hint = TextView(activity).apply { textSize = 15f; gravity = Gravity.CENTER }
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply { max = steps.size }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; setPadding(48, 32, 48, 8)
            addView(title); addView(phrase); addView(hint); addView(bar)
        }
        val cancelledFlag = java.util.concurrent.atomic.AtomicBoolean(false)
        val dialog = AlertDialog.Builder(activity).setTitle("Запись голоса для Кумара").setView(box)
            .setCancelable(false).setNegativeButton("Отмена") { _, _ -> cancelledFlag.set(true) }.create()
        dialog.show()

        // The wake-word service owns the microphone; release it for the session.
        activity.startService(Intent(activity, JarvisService::class.java).setAction(JarvisService.ACTION_STOP))

        Thread({
            val ui = { block: () -> Unit -> activity.runOnUiThread(block) }
            var failed: String? = null
            var saved = 0
            try {
                Thread.sleep(1200)
                if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    throw SecurityException("Разреши доступ к микрофону для записи голосового образца.")
                }
                val minBytes = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(minBytes, RATE * 2))
                check(rec.state == AudioRecord.STATE_INITIALIZED) { "Не удалось открыть микрофон" }
                val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 60)
                rec.startRecording()
                try {
                    for ((index, step) in steps.withIndex()) {
                        if (cancelledFlag.get()) break
                        ui {
                            title.text = "Фраза ${index + 1} из ${steps.size}" + if (step.kind == "negative") " (не слово активации)" else ""
                            phrase.text = "«${step.phrase}»"; hint.text = step.hint; bar.progress = index
                        }
                        Thread.sleep(900)
                        var pcm = ShortArray(0)
                        for (attempt in 0 until 2) {
                            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 80)
                            Thread.sleep(150)
                            rec.read(ShortArray(RATE / 20), 0, RATE / 20) // drop the beep tail
                            pcm = readClip(rec)
                            if (db(pcm) > -50.0) break
                            ui { hint.text = "Не слышно — повтори громче" }
                            Thread.sleep(500)
                        }
                        writeWav(File(File(dir, step.kind), "%s_%03d.wav".format(step.kind, index)), pcm)
                        saved++
                    }
                } finally {
                    try { rec.stop() } catch (_: Exception) { }
                    rec.release(); tone.release()
                }
            } catch (e: Throwable) {
                failed = e.message ?: e.javaClass.simpleName
            }
            ui {
                dialog.dismiss()
                onFinished()
                if (failed != null) {
                    AlertDialog.Builder(activity).setTitle("Запись не удалась").setMessage(failed).setPositiveButton("Ок", null).show()
                } else if (!cancelledFlag.get() && saved > 0) share(activity, dir, saved)
            }
        }, "Kumar-VoiceSamples").start()
    }

    private fun readClip(rec: AudioRecord): ShortArray {
        val total = RATE * CLIP_MS / 1000
        val out = ShortArray(total)
        var got = 0
        while (got < total) {
            val n = rec.read(out, got, total - got)
            if (n <= 0) break
            got += n
        }
        return out
    }

    private fun db(pcm: ShortArray): Double {
        var sum = 0.0
        for (s in pcm) { val v = s / 32768.0; sum += v * v }
        val rms = sqrt(sum / maxOf(1, pcm.size))
        return if (rms < 1e-9) -180.0 else 20.0 * log10(rms)
    }

    private fun writeWav(file: File, pcm: ShortArray) {
        val data = pcm.size * 2
        FileOutputStream(file).use { out ->
            fun le(v: Int, n: Int) { for (i in 0 until n) out.write((v shr (8 * i)) and 0xFF) }
            out.write("RIFF".toByteArray()); le(36 + data, 4); out.write("WAVEfmt ".toByteArray())
            le(16, 4); le(1, 2); le(1, 2); le(RATE, 4); le(RATE * 2, 4); le(2, 2); le(16, 2)
            out.write("data".toByteArray()); le(data, 4)
            for (s in pcm) le(s.toInt(), 2)
        }
    }

    private fun share(activity: Activity, dir: File, saved: Int) {
        val zip = File(activity.cacheDir, "updates/kumar-voice.zip").apply { parentFile?.mkdirs() }
        ZipOutputStream(FileOutputStream(zip)).use { z ->
            dir.walkTopDown().filter { it.isFile }.forEach { f ->
                z.putNextEntry(ZipEntry("${f.parentFile?.name}/${f.name}"))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", zip)
        val send = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        AlertDialog.Builder(activity).setTitle("Готово: записано $saved фраз")
            .setMessage("Отправь архив разработчику в чат с Claude (кнопка ниже). Записи остаются только на телефоне, пока ты сам их не отправишь.")
            .setPositiveButton("Отправить") { _, _ -> activity.startActivity(Intent.createChooser(send, "Отправить записи")) }
            .setNegativeButton("Позже", null).show()
    }
}
