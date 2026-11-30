package com.kumar.jarvis

import android.app.AlertDialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.net.HttpURLConnection
import java.net.URL

/** Палитра мессенджера: тёмная/светлая, по системе или по выбору в настройках. */
class MPalette(val dark: Boolean) {
    val bg = if (dark) Color.rgb(10, 14, 22) else Color.rgb(245, 247, 251)
    val panel = if (dark) Color.rgb(22, 30, 45) else Color.WHITE
    val stroke = if (dark) Color.rgb(48, 62, 84) else Color.rgb(219, 226, 238)
    val text = if (dark) Color.rgb(234, 240, 250) else Color.rgb(20, 28, 44)
    val muted = if (dark) Color.rgb(143, 160, 184) else Color.rgb(104, 118, 140)
    val accent = if (dark) Color.rgb(111, 226, 244) else Color.rgb(0, 132, 170)
    val onAccent = if (dark) Color.BLACK else Color.WHITE
    val ok = Color.rgb(70, 200, 120)
    val warn = Color.rgb(240, 170, 50)
}

/** Хранилище настроек мессенджера (тема, размер текста). Чаты и сообщения появятся с серверной частью (этап 2). */
object MessengerPrefs {
    fun p(ctx: Context) = ctx.getSharedPreferences("kumar_messenger", Context.MODE_PRIVATE)
    fun theme(ctx: Context) = p(ctx).getString("theme", "system") ?: "system"
    fun textScale(ctx: Context) = p(ctx).getFloat("text_scale", 1f)
    fun isDark(ctx: Context): Boolean = when (theme(ctx)) {
        "dark" -> true
        "light" -> false
        else -> (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }
}

/** Раздел Kumar Messenger. Живёт внутри MainActivity и не пересоздаётся при переключении вкладок. */
class MessengerView(private val ctx: Context) : FrameLayout(ctx) {
    private var pal = MPalette(MessengerPrefs.isDark(ctx))
    private var filter = "all"
    private var query = ""
    private var serverState = "Проверяю связь с сервером…"
    private var serverOk: Boolean? = null
    private var listHost: LinearLayout? = null
    private var searchBox: EditText? = null
    var onPalette: (MPalette) -> Unit = {}

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun sp(base: Float) = base * MessengerPrefs.textScale(ctx)

    private fun round(color: Int, r: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(r).toFloat(); if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun tv(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        text = s; textSize = sp(size); setTextColor(color); if (bold) setTypeface(null, Typeface.BOLD)
    }

    private fun iconButton(symbol: String, desc: String, action: () -> Unit) = TextView(ctx).apply {
        text = symbol; textSize = 18f; gravity = Gravity.CENTER; setTextColor(pal.text)
        background = round(pal.panel, 20, pal.stroke); contentDescription = desc
        setOnClickListener { action() }
    }

    init { build(); checkServer() }

    fun palette() = pal

    fun rebuild() {
        pal = MPalette(MessengerPrefs.isDark(ctx))
        build()
        onPalette(pal)
    }

    private fun build() {
        removeAllViews()
        setBackgroundColor(pal.bg)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        addView(col, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Шапка: логотип, аватар, поиск, новый чат, настройки
        val top = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(6)) }
        val initial = (Brain.prefs(ctx).getString("profile_name", "") ?: "").trim().take(1).ifBlank { "K" }.uppercase()
        val avatar = TextView(ctx).apply {
            text = initial; gravity = Gravity.CENTER; textSize = 16f; setTypeface(null, Typeface.BOLD); setTextColor(pal.onAccent)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(pal.accent) }
            setOnClickListener { showProfile() }
        }
        top.addView(avatar, LinearLayout.LayoutParams(dp(40), dp(40)))
        val title = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
        title.addView(tv("KUMAR MESSENGER", 15f, pal.text, true))
        title.addView(tv("часть Jarviss", 10f, pal.muted))
        top.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sz = dp(40)
        top.addView(iconButton("🔍", "Поиск") { toggleSearch() }, LinearLayout.LayoutParams(sz, sz).apply { leftMargin = dp(6) })
        top.addView(iconButton("✎", "Новый чат") { showNewChat() }, LinearLayout.LayoutParams(sz, sz).apply { leftMargin = dp(6) })
        top.addView(iconButton("⚙", "Настройки мессенджера") { showSettings() }, LinearLayout.LayoutParams(sz, sz).apply { leftMargin = dp(6) })
        col.addView(top)

        val search = EditText(ctx).apply {
            hint = "Поиск по контактам и сообщениям"; setHintTextColor(pal.muted); setTextColor(pal.text); textSize = sp(14f)
            setSingleLine(); background = round(pal.panel, 16, pal.stroke); setPadding(dp(14), dp(10), dp(14), dp(10))
            visibility = View.GONE
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { query = s?.toString().orEmpty().trim(); renderList() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        searchBox = search
        col.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(14); rightMargin = dp(14); topMargin = dp(4) })

        // Разделы
        val chips = LinearLayout(ctx).apply { setPadding(dp(14), dp(10), dp(14), dp(6)) }
        val names = listOf("all" to "Все чаты", "dm" to "Личные", "group" to "Группы", "unread" to "Непрочитанные", "fav" to "Избранное")
        for ((key, name) in names) {
            val on = key == filter
            val c = tv(name, 13f, if (on) pal.onAccent else pal.text, on).apply {
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = round(if (on) pal.accent else pal.panel, 18, if (on) pal.accent else pal.stroke)
                setOnClickListener { filter = key; build(); renderList() }
            }
            chips.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) })
        }
        col.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(chips) })

        val host = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(8), dp(14), dp(20)) }
        listHost = host
        col.addView(ScrollView(ctx).apply { isFillViewport = true; addView(host) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        renderList()
    }

    private fun renderList() {
        val host = listHost ?: return
        host.removeAllViews()
        // Чаты появятся на этапе 2 (сервер + WebSocket). Сейчас список честно пуст.
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(28), dp(20), dp(24)); background = round(pal.panel, 22, pal.stroke)
        }
        card.addView(tv("💬", 40f, pal.text).apply { gravity = Gravity.CENTER })
        val what = when {
            query.isNotEmpty() -> "Ничего не найдено по «$query»"
            filter == "all" -> "Чатов пока нет"
            filter == "dm" -> "Личных чатов пока нет"
            filter == "group" -> "Групп пока нет"
            filter == "unread" -> "Непрочитанных нет"
            else -> "Избранных чатов нет"
        }
        card.addView(tv(what, 17f, pal.text, true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        card.addView(tv("Серверная часть мессенджера (пользователи, чаты, realtime) делается следующим этапом. Сейчас готовы навигация, интерфейс-основа и настройки.", 12.5f, pal.muted).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        val status = tv(serverState, 12f, when (serverOk) { true -> pal.ok; false -> pal.warn; else -> pal.muted }, true).apply { gravity = Gravity.CENTER; setOnClickListener { checkServer() } }
        card.addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
        card.addView(tv("Нажми на статус, чтобы проверить заново", 10.5f, pal.muted).apply { gravity = Gravity.CENTER })
        host.addView(card)
    }

    private fun toggleSearch() {
        val s = searchBox ?: return
        if (s.visibility == View.VISIBLE) { s.setText(""); s.visibility = View.GONE }
        else { s.visibility = View.VISIBLE; s.requestFocus() }
    }

    /** Реальная проверка: достучаться до сервера Kumar по HTTPS. */
    fun checkServer() {
        serverState = "Проверяю связь с сервером…"; serverOk = null; renderList()
        val base = (Brain.prefs(ctx).getString("url", Brain.DEFAULT_SERVER_URL) ?: Brain.DEFAULT_SERVER_URL).trim().trimEnd('/')
        Thread {
            var ok = false
            var msg: String
            val t0 = System.currentTimeMillis()
            try {
                if (!base.startsWith("https://")) throw IllegalStateException("нужен HTTPS-адрес")
                val c = URL("$base/").openConnection() as HttpURLConnection
                c.connectTimeout = 5000; c.readTimeout = 5000
                val code = c.responseCode
                c.disconnect()
                ok = code in 200..399
                msg = if (ok) "✅ Сервер Kumar доступен (${System.currentTimeMillis() - t0} мс)" else "⚠️ Сервер ответил кодом $code"
            } catch (e: Exception) { msg = "⚠️ Нет связи с сервером: ${e.message ?: "ошибка"}" }
            post { serverState = msg; serverOk = ok; renderList() }
        }.start()
    }

    private fun dialog() = AlertDialog.Builder(ctx, if (pal.dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)

    private fun showNewChat() {
        dialog().setTitle("Новый чат")
            .setMessage("Чтобы начать переписку, нужен сервер мессенджера: поиск пользователей по Kumar ID и доставка сообщений. Он создаётся на этапе 2. Сейчас можно проверить связь с сервером Kumar.")
            .setPositiveButton("Проверить сервер") { _, _ -> checkServer() }
            .setNegativeButton("Закрыть", null).show()
    }

    private fun showProfile() {
        val input = EditText(ctx).apply { setText(Brain.prefs(ctx).getString("profile_name", "") ?: ""); hint = "Твоё имя в мессенджере"; setSingleLine() }
        dialog().setTitle("Профиль").setView(FrameLayout(ctx).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(input) })
            .setPositiveButton("Сохранить") { _, _ -> Brain.prefs(ctx).edit().putString("profile_name", input.text.toString().trim().take(40)).apply(); build() }
            .setNegativeButton("Отмена", null).show()
    }

    private fun showSettings() {
        val themes = arrayOf("Как в системе", "Тёмная", "Светлая")
        val keys = arrayOf("system", "dark", "light")
        val sizes = arrayOf("Мелкий", "Обычный", "Крупный")
        val items = arrayOf("Оформление: " + themes[keys.indexOf(MessengerPrefs.theme(ctx)).coerceAtLeast(0)],
            "Размер текста: " + sizes[when { MessengerPrefs.textScale(ctx) < 0.95f -> 0; MessengerPrefs.textScale(ctx) > 1.05f -> 2; else -> 1 }],
            "Проверить связь с сервером", "О приложении (build ${Updater.currentBuild(ctx)})")
        dialog().setTitle("Настройки мессенджера").setItems(items) { _, i ->
            when (i) {
                0 -> dialog().setTitle("Оформление").setItems(themes) { _, j -> MessengerPrefs.p(ctx).edit().putString("theme", keys[j]).apply(); rebuild() }.show()
                1 -> dialog().setTitle("Размер текста").setItems(sizes) { _, j ->
                    MessengerPrefs.p(ctx).edit().putFloat("text_scale", floatArrayOf(0.9f, 1f, 1.15f)[j]).apply(); rebuild()
                }.show()
                2 -> checkServer()
                3 -> dialog().setTitle("Kumar Messenger").setMessage("Часть приложения Jarviss, build ${Updater.currentBuild(ctx)}.\nСтатус: этап 1 — навигация и основа интерфейса. Чаты, звонки и медиа в разработке.").setPositiveButton("OK", null).show()
            }
        }.setNegativeButton("Закрыть", null).show()
    }
}
