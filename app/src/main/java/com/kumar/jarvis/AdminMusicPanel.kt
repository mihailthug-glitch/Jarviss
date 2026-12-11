package com.kumar.jarvis

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.util.Base64
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Admin UI: choose a Kumar user with FCM, pick any audio file, set volume, send.
 * Call [show] from the existing admin panel (5 taps on «Чаты»).
 */
object AdminMusicPanel {
    private val io = Executors.newSingleThreadExecutor()

    fun show(ctx: Context) {
        val passwordBox = EditText(ctx).apply {
            hint = "Админ-пароль"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(ctx)
            .setTitle("Включить музыку")
            .setMessage("Введи админ-пароль (JARVISS_ADMIN_PASSWORD), затем выбери пользователя и файл.")
            .setView(passwordBox)
            .setPositiveButton("Далее") { _, _ ->
                val password = passwordBox.text?.toString().orEmpty()
                if (password.isBlank()) {
                    Toast.makeText(ctx, "Нужен пароль", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                loadUsers(ctx, password)
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun loadUsers(ctx: Context, password: String) {
        Toast.makeText(ctx, "Загружаю пользователей…", Toast.LENGTH_SHORT).show()
        io.execute {
            try {
                val body = JSONObject().put("password", password)
                val resp = postJson(ctx, "/jarvis/admin/users", body)
                val users = resp.optJSONArray("users") ?: JSONArray()
                (ctx as? Activity)?.runOnUiThread {
                    if (!resp.optBoolean("ok")) {
                        Toast.makeText(ctx, resp.optString("msg", "Ошибка"), Toast.LENGTH_LONG).show()
                        return@runOnUiThread
                    }
                    if (users.length() == 0) {
                        Toast.makeText(ctx, "Нет пользователей с FCM-токеном", Toast.LENGTH_LONG).show()
                        return@runOnUiThread
                    }
                    pickUser(ctx, password, users)
                }
            } catch (e: Exception) {
                (ctx as? Activity)?.runOnUiThread {
                    Toast.makeText(ctx, "Сеть: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun pickUser(ctx: Context, password: String, users: JSONArray) {
        val names = Array(users.length()) { i ->
            val u = users.getJSONObject(i)
            val name = u.optString("name").ifBlank { u.optString("username") }
            val devices = u.optInt("devices", 0)
            "$name  ·  id=${u.optLong("id")}  ·  $devices уст."
        }
        AlertDialog.Builder(ctx)
            .setTitle("Кому отправить")
            .setItems(names) { _, which ->
                val user = users.getJSONObject(which)
                val targetId = user.optLong("id")
                pickFile(ctx, password, targetId, user.optString("name"))
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun pickFile(ctx: Context, password: String, targetId: Long, targetName: String) {
        val activity = ctx as? Activity ?: return
        // Store pending in prefs so MainActivity can finish the flow after onActivityResult.
        activity.getSharedPreferences("kumar_admin_music", Context.MODE_PRIVATE).edit()
            .putString("password", password)
            .putLong("target_id", targetId)
            .putString("target_name", targetName)
            .apply()
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "audio/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        try {
            activity.startActivityForResult(
                Intent.createChooser(intent, "Выбери аудио"),
                REQUEST_AUDIO
            )
            Toast.makeText(ctx, "Выбери файл, затем укажи громкость", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(ctx, "Не удалось открыть выбор файла: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /** Call from MainActivity.onActivityResult when requestCode == REQUEST_AUDIO. */
    fun onAudioPicked(ctx: Context, uri: Uri?) {
        if (uri == null) return
        val prefs = ctx.getSharedPreferences("kumar_admin_music", Context.MODE_PRIVATE)
        val password = prefs.getString("password", "").orEmpty()
        val targetId = prefs.getLong("target_id", 0L)
        val targetName = prefs.getString("target_name", "").orEmpty()
        if (password.isBlank() || targetId == 0L) return

        val volumeBar = SeekBar(ctx).apply {
            max = 100
            progress = 80
        }
        val label = TextView(ctx).apply {
            text = "Громкость: 80%"
            setPadding(24, 16, 24, 8)
        }
        volumeBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                label.text = "Громкость: $progress%"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 16, 32, 8)
            addView(TextView(ctx).apply {
                text = "Кому: $targetName\nФайл выбран. Укажи громкость и отправь."
                setPadding(0, 0, 0, 12)
            })
            addView(label)
            addView(volumeBar)
        }
        AlertDialog.Builder(ctx)
            .setTitle("Отправить открытку")
            .setView(box)
            .setPositiveButton("Отправить") { _, _ ->
                val vol = (volumeBar.progress / 100f).coerceIn(0.05f, 1f)
                send(ctx, password, targetId, uri, vol)
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun send(ctx: Context, password: String, targetId: Long, uri: Uri, volume: Float) {
        Toast.makeText(ctx, "Отправляю…", Toast.LENGTH_SHORT).show()
        io.execute {
            try {
                val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("Не прочитать файл")
                if (bytes.size > 4 * 1024 * 1024) throw IllegalStateException("Файл больше 4 МБ")
                val mime = ctx.contentResolver.getType(uri) ?: "audio/mpeg"
                val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                val body = JSONObject()
                    .put("password", password)
                    .put("target_uid", targetId)
                    .put("audio_base64", b64)
                    .put("mime", mime)
                    .put("volume", volume.toDouble())
                    .put("title", "Вам открытка от администратора!")
                val resp = postJson(ctx, "/jarvis/admin/send-audio", body)
                (ctx as? Activity)?.runOnUiThread {
                    val msg = if (resp.optBoolean("ok"))
                        resp.optString("msg", "Отправлено")
                    else resp.optString("msg", "Ошибка")
                    Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                (ctx as? Activity)?.runOnUiThread {
                    Toast.makeText(ctx, "Ошибка: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun postJson(ctx: Context, path: String, body: JSONObject): JSONObject {
        val token = Auth.accessToken(ctx)
        if (token.isBlank()) throw IllegalStateException("Сначала войди в Kumar")
        val base = (Brain.prefs(ctx).getString("url", Brain.DEFAULT_SERVER_URL)
            ?: Brain.DEFAULT_SERVER_URL).trim().trimEnd('/')
        val c = URL("$base$path").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15000
            c.readTimeout = 60000
            c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val stream = if (c.responseCode in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.readText().orEmpty()
            return try {
                JSONObject(text)
            } catch (_: Exception) {
                JSONObject().put("ok", false).put("msg", "HTTP ${c.responseCode}")
            }
        } finally {
            c.disconnect()
        }
    }

    const val REQUEST_AUDIO = 71055
}
