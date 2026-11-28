package com.kumar.jarvis

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var logView: TextView
    private lateinit var url: EditText
    private lateinit var token: EditText

    private fun btn(text: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = text
        b.setOnClickListener { onClick() }
        return b
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val p = Brain.prefs(this)
        val pad = (16 * resources.displayMetrics.density).toInt()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(pad, pad, pad, pad)

        val title = TextView(this)
        title.text = "Кумар — голосовой Джарвис"
        title.textSize = 22f
        root.addView(title)

        url = EditText(this)
        url.hint = "Адрес бота, например https://kumar-bot.ethiodeploy.app"
        url.inputType = InputType.TYPE_TEXT_VARIATION_URI
        url.setText(p.getString("url", ""))
        root.addView(url)

        token = EditText(this)
        token.hint = "Токен (JARVIS_TOKEN)"
        token.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        token.setText(p.getString("token", ""))
        root.addView(token)

        root.addView(btn("Сохранить адрес и токен") {
            p.edit().putString("url", url.text.toString().trim())
                .putString("token", token.text.toString().trim()).apply()
            Bus.log("Сохранено")
        })
        root.addView(btn("1. Разрешения (микрофон, звонки, контакты)") {
            val perms = mutableListOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.CALL_PHONE,
                Manifest.permission.READ_CONTACTS
            )
            if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(perms.toTypedArray(), 1)
        })
        root.addView(btn("2. Спец. возможности → включи «Кумар»") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(btn("3. Поверх других окон → разреши") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        root.addView(btn("4. Не усыплять приложение (батарея)") {
            val pm = getSystemService(PowerManager::class.java)
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
                )
            } else Bus.log("Батарея уже не ограничивает Кумара")
        })
        root.addView(btn("▶ Запустить Кумара") {
            p.edit().putString("url", url.text.toString().trim())
                .putString("token", token.text.toString().trim()).apply()
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                Bus.log("Сначала нажми кнопку 1 и дай доступ к микрофону")
            } else {
                startForegroundService(Intent(this, JarvisService::class.java))
            }
        })
        root.addView(btn("■ Остановить") {
            startService(Intent(this, JarvisService::class.java).setAction(JarvisService.ACTION_STOP))
        })

        logView = TextView(this)
        logView.text = "Лог:\n"
        root.addView(logView)

        val sv = ScrollView(this)
        sv.addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(sv)

        Bus.listener = { line -> runOnUiThread { logView.append(line + "\n") } }
    }

    override fun onDestroy() {
        Bus.listener = null
        super.onDestroy()
    }
}
