package com.kumar.jarvis

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    companion object { private const val DEFAULT_SERVER_URL = "https://kumar-bot.ethiodeploy.app" }
    private lateinit var logView: TextView
    private lateinit var url: EditText
    private lateinit var token: EditText
    private val bg = Color.rgb(8, 11, 18)
    private val panel = Color.rgb(20, 27, 40)
    private val cyan = Color.rgb(111, 226, 244)
    private val silver = Color.rgb(226, 235, 247)
    private val muted = Color.rgb(151, 166, 188)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(panel, Color.rgb(29, 39, 57))).apply {
            cornerRadius = dp(20).toFloat(); setStroke(dp(1), Color.rgb(65, 86, 113))
        }
    }
    private fun label(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
    }
    private fun add(parent: LinearLayout, view: View, top: Int = 8) {
        parent.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) })
    }
    private fun button(s: String, primary: Boolean = false, action: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; textSize = 14f; setTextColor(if (primary) Color.BLACK else silver)
        background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            if (primary) intArrayOf(cyan, Color.rgb(180, 248, 255)) else intArrayOf(Color.rgb(48, 62, 84), Color.rgb(35, 46, 65))).apply { cornerRadius = dp(15).toFloat() }
        setOnClickListener { action() }
    }
    private fun edit(h: String, v: String, secret: Boolean = false) = EditText(this).apply {
        hint = h; setText(v); textSize = 14f; setTextColor(Color.WHITE); setHintTextColor(muted)
        inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = GradientDrawable().apply { setColor(Color.rgb(11, 16, 25)); cornerRadius = dp(12).toFloat(); setStroke(dp(1), Color.rgb(65, 86, 113)) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg; window.navigationBarColor = bg
        val p = Brain.prefs(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(24)); setBackgroundColor(bg)
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(root) }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(label("◆ JARVISS", 19f, silver, true), LinearLayout.LayoutParams(0, dp(40), 1f))
        head.addView(label("DIAMOND EDITION", 10f, cyan, true))
        add(root, head, 0)

        val hero = card()
        val photo = ImageView(this).apply {
            setImageResource(R.drawable.jarvis_avatar); scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            background = GradientDrawable().apply { cornerRadius = dp(18).toFloat() }
        }
        hero.addView(photo, LinearLayout.LayoutParams(dp(180), dp(180)).apply { gravity = Gravity.CENTER })
        add(hero, label("ДОБРО ПОЖАЛОВАТЬ", 11f, cyan, true), 14)
        add(hero, label("Я Кумар. Твой личный помощник.", 21f, Color.WHITE, true), 6)
        add(hero, label("Нажми «ГОВОРИТЬ» и дай команду. Я слушаю только после нажатия.", 13f, muted), 6)
        add(hero, label("ПРИВАТНОСТЬ: распознавание выполняет системный сервис Android. Текст команды отправляется на HTTPS-сервер. Текст экрана передаётся только после отдельного включения этой функции.", 11f, muted), 10)
        add(root, hero, 12)

        val controls = card()
        add(controls, label("УПРАВЛЕНИЕ ПОМОЩНИКОМ", 11f, cyan, true), 0)
        add(controls, button("🎙  ГОВОРИТЬ", true) { talkNow() }, 10)
        add(controls, button("◆  ЗАПУСТИТЬ КУМАРА") { startKumarOrRequestPermission() }, 8)
        add(controls, button("■  ОСТАНОВИТЬ ПОМОЩНИКА") {
            startService(Intent(this, JarvisService::class.java).setAction(JarvisService.ACTION_STOP))
        }, 8)
        add(root, controls, 12)

        val setup = card()
        add(setup, label("ПОДКЛЮЧЕНИЕ И ЗАЩИТА", 11f, cyan, true), 0)
        url = edit("HTTPS адрес сервера", p.getString("url", DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL)
        token = edit("Токен сервера (зашифруется)", SecretStore.get(this), true)
        add(setup, url, 10); add(setup, token, 8)
        add(setup, label("Адрес сервера уже заполнен. Личный токен выдаёт администратор сервиса после регистрации. Не используй общий токен из чата и не вставляй секреты в публичный APK.", 11f, muted), 8)
        add(setup, button("СОХРАНИТЬ НАСТРОЙКИ", action = {
            val endpoint = url.text.toString().trim().trimEnd('/')
            if (!endpoint.startsWith("https://")) log("Настройки не сохранены: сервер должен использовать HTTPS.")
            else {
                p.edit().putString("url", endpoint).apply()
                SecretStore.put(this, token.text.toString().trim())
                log("Настройки сохранены. Токен защищён Android Keystore.")
            }
        }), 8)
        add(setup, button("ВКЛЮЧИТЬ УПРАВЛЕНИЕ ПРИЛОЖЕНИЯМИ", action = {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            log("В настройках Android найди Кумар и включи специальные возможности. Это даст возможность нажимать кнопки и листать экран.")
        }), 8)
        add(setup, button("РАЗРЕШИТЬ ЧТЕНИЕ ТЕКСТА ЭКРАНА ДЛЯ ИИ", action = {
            val enabled = !p.getBoolean("share_screen_context", false)
            p.edit().putBoolean("share_screen_context", enabled).apply()
            log(if (enabled) "Передача видимого текста экрана включена. Не используй её в банковских и приватных приложениях." else "Передача текста экрана выключена.")
        }), 8)
        add(setup, button("РЕЖИМ: ВСЕГДА СЛУШАТЬ «КУМАР» / ТОЛЬКО ПО КНОПКЕ", action = {
            val always = !p.getBoolean("always_listen", false)
            p.edit().putBoolean("always_listen", always).apply()
            log(if (always) "Режим: всегда слушаю слово «Кумар». Перезапусти помощника." else "Режим: слушаю только после кнопки «Говорить» в уведомлении (тишина, без писка). Перезапусти помощника.")
        }), 8)
        add(setup, button("РАЗРЕШЕНИЯ: МИКРОФОН, ЗВОНКИ, КОНТАКТЫ", action = {
            val perms = mutableListOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS)
            if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT >= 31) perms.add(Manifest.permission.BLUETOOTH_CONNECT)
            requestPermissions(perms.toTypedArray(), 11)
        }), 8)
        add(setup, button("ОКНА ПОВЕРХ ЭКРАНА: РАЗРЕШИТЬ", action = {
            if (Settings.canDrawOverlays(this)) log("Окна поверх экрана уже разрешены.")
            else startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }), 8)
        add(setup, button("ВСПЛЫВАЮЩИЕ ОКНА: ВКЛ / ВЫКЛ", action = {
            val on = !p.getBoolean("overlay_enabled", true)
            p.edit().putBoolean("overlay_enabled", on).apply()
            log(if (on) "Всплывающие окна включены (ответы, наушники)." else "Всплывающие окна выключены.")
        }), 8)
        add(setup, button("ПЛАВАЮЩАЯ КНОПКА 🎙: ВКЛ / ВЫКЛ", action = {
            val on = !p.getBoolean("bubble_enabled", true)
            p.edit().putBoolean("bubble_enabled", on).apply()
            if (!on) Bubble.hide() else if (JarvisService.running) Bubble.show(this)
            log(if (on) "Плавающая кнопка включена (нужно разрешение «поверх других окон»). Нажми на неё и говори." else "Плавающая кнопка выключена.")
        }), 8)
        add(setup, button("HUD-ПАНЕЛЬ ПОВЕРХ ПРИЛОЖЕНИЙ: ВКЛ / ВЫКЛ", action = {
            val on = !p.getBoolean("hud_enabled", false)
            p.edit().putBoolean("hud_enabled", on).apply()
            if (!on) Hud.hide() else if (JarvisService.running) Hud.show(this)
            log(if (on) "HUD включён: статус, время, заряд, последняя фраза и ответ. Касания проходят сквозь панель." else "HUD выключен.")
        }), 8)
        add(setup, button("РЕЖИМ ШЁПОТА: ВКЛ / ВЫКЛ", action = {
            val on = !p.getBoolean("whisper", false)
            p.edit().putBoolean("whisper", on).apply()
            log(if (on) "Шёпот: Кумар говорит тихо, пауза до конца фразы дольше. Голосом: «Кумар, говори нормально»." else "Шёпот выключен.")
        }), 8)
        add(setup, button("ПЕРЕБИВАНИЕ «КУМАР, СТОП»: ВКЛ / ВЫКЛ", action = {
            val on = !p.getBoolean("barge_in", true)
            p.edit().putBoolean("barge_in", on).apply()
            log(if (on) "Пока Кумар говорит, он слушает «Кумар, стоп». Если у тебя мешают писки или эхо — выключи." else "Перебивание выключено (останавливать можно нажатием на плавающую кнопку).")
        }), 8)
        add(setup, button("РАЗГОВОР БЕЗ СЛОВА «КУМАР» ПОСЛЕ ОТВЕТА: ВКЛ / ВЫКЛ", action = {
            val on = !p.getBoolean("conversation", true)
            p.edit().putBoolean("conversation", on).apply()
            log(if (on) "После ответа ИИ Кумар ещё 6 секунд слушает продолжение без кнопки." else "После ответа Кумар сразу замолкает.")
        }), 8)
        add(setup, button("ПАМЯТЬ КУМАРА: ПОКАЗАТЬ", action = {
            val f = Memory.facts(this)
            log(if (f.isEmpty()) "Память пуста. Скажи: «Кумар, запомни, что меня зовут …»" else "Память (${f.size}):\n" + f.joinToString("\n") { "• $it" })
        }), 8)
        add(setup, button("ПАМЯТЬ КУМАРА: ОЧИСТИТЬ ВСЁ", action = {
            val n = Memory.forget(this, "")
            log("Память очищена ($n фактов и история разговоров).")
        }), 8)
        add(setup, button("НЕЙРОГОЛОС (МУЖСКОЙ) / СИСТЕМНЫЙ", action = {
            val on = !p.getBoolean("neural_voice", true)
            p.edit().putBoolean("neural_voice", on).apply()
            log(if (on) "Голос: нейросетевой мужской (Дмитрий) с сервера. Если сервер недоступен — системный." else "Голос: системный (быстрее, но звучит проще).")
        }), 8)
        add(setup, button("ПРОВЕРКА ВСЕХ ФУНКЦИЙ", action = { runSelfTest() }), 8)
        add(setup, button("НАСТРОЙКИ БАТАРЕИ", action = {
            val pm = getSystemService(PowerManager::class.java)
            if (!pm.isIgnoringBatteryOptimizations(packageName))
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            else log("Ограничение батареи уже отключено.")
        }), 8)
        add(root, setup, 12)

        val logs = card()
        add(logs, label("СИСТЕМНЫЙ ЖУРНАЛ", 11f, cyan, true), 0)
        logView = label("💎 Кумар готов к настройке.", 12f, silver)
        add(logs, logView, 8); add(root, logs, 12)
        setContentView(scroll)
        Bus.listener = { line -> runOnUiThread { log(line) } }
    }

    /** Кнопка «Говорить»: запускает помощника, если он не работает, и сразу слушает одну команду. */
    private fun talkNow() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            log("Нужно разрешение на микрофон.")
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 10)
            return
        }
        val intent = Intent(this, JarvisService::class.java).setAction(JarvisService.ACTION_LISTEN)
        if (JarvisService.running) startService(intent) else startForegroundService(intent)
    }

    private fun startKumarOrRequestPermission() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            log("Нужно разрешение на микрофон. После подтверждения Кумар запустится автоматически.")
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 10)
            return
        }
        startForegroundService(Intent(this, JarvisService::class.java))
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 10) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                log("Микрофон разрешён. Запускаю Кумара…")
                startForegroundService(Intent(this, JarvisService::class.java))
            } else {
                log("Разрешение на микрофон не выдано. Без него голосовое управление не работает.")
            }
        } else if (requestCode == 11) {
            val micGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            log(if (micGranted) "Разрешения проверены. Микрофон доступен." else "Микрофон не разрешён.")
        }
    }

    private fun mark(ok: Boolean, okText: String, badText: String) = (if (ok) "✅ " else "❌ ") + (if (ok) okText else badText)

    /** Показывает в журнале, какие функции готовы, а что мешает им работать. */
    private fun runSelfTest() {
        log("— ПРОВЕРКА —")
        fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        log(mark(granted(Manifest.permission.RECORD_AUDIO), "Микрофон разрешён", "Микрофон: нажми «Разрешения»"))
        log(mark(android.speech.SpeechRecognizer.isRecognitionAvailable(this), "Распознавание речи доступно", "Нет службы распознавания речи (нужно приложение Google)"))
        val enabledList = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        val a11yOn = enabledList.contains(packageName)
        log(mark(KumarAccessibility.instance != null, "Спец. возможности работают (нажатия, прокрутка, назад/домой, блокировка)",
            if (a11yOn) "Спец. возможности включены, но не подключились: выключи и включи заново" else "Спец. возможности ВЫКЛЮЧЕНЫ: без них не работают нажатия, прокрутка, назад, домой, блокировка. Если Android не даёт включить: Настройки → Приложения → Jarviss → ⋮ → «Разрешить ограниченные настройки»"))
        log(mark(Settings.canDrawOverlays(this), "Окна поверх экрана разрешены", "Нет разрешения «поверх других окон»: не будет всплывающих окон и плавающей кнопки"))
        if (Build.VERSION.SDK_INT >= 33) log(mark(granted(Manifest.permission.POST_NOTIFICATIONS), "Уведомления разрешены", "Уведомления запрещены: не будет кнопки в шторке"))
        log(mark(granted(Manifest.permission.READ_CONTACTS), "Контакты доступны", "Контакты не разрешены: «позвони маме» не найдёт номер"))
        log(mark(granted(Manifest.permission.CALL_PHONE), "Звонки разрешены (звоню сразу)", "Звонки не разрешены: откроется набор номера"))
        if (Build.VERSION.SDK_INT >= 31) log(mark(granted(Manifest.permission.BLUETOOTH_CONNECT), "Bluetooth: окно наушников доступно", "Bluetooth не разрешён: не будет окна с наушниками"))
        val pm = getSystemService(PowerManager::class.java)
        log(mark(pm.isIgnoringBatteryOptimizations(packageName), "Батарея не ограничивает Кумара", "Батарея может усыплять Кумара: нажми «Настройки батареи»"))
        log(mark(packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH), "Фонарик есть", "Фонарика нет"))
        log(mark(JarvisService.running, "Помощник запущен", "Помощник не запущен: нажми «Говорить»"))
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val appsCount = packageManager.queryIntentActivities(launcher, PackageManager.MATCH_ALL).size
        log(mark(appsCount > 0, "Список приложений виден ($appsCount)", "Список приложений пуст: «открой …» не заработает"))
        log(mark(SecretStore.get(this).isNotBlank(), "Токен сохранён", "Токен не задан: вставь персональный токен и нажми «Сохранить»"))
        val base = (Brain.prefs(this).getString("url", "") ?: "").trim().trimEnd('/')
        Thread {
            val line = try {
                val c = java.net.URL(base).openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 6000
                c.readTimeout = 6000
                val code = c.responseCode
                c.disconnect()
                mark(code < 500, "Бот отвечает (HTTP $code)", "Бот недоступен (HTTP $code)")
            } catch (e: Exception) {
                "❌ Бот недоступен: ${e.message ?: "нет связи"}"
            }
            runOnUiThread { log(line); log("— КОНЕЦ ПРОВЕРКИ —") }
        }.start()
    }

    private fun log(s: String) { if (::logView.isInitialized) logView.append("\n$s") }
    override fun onDestroy() { Bus.listener = null; super.onDestroy() }
}
