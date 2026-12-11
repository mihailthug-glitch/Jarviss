package com.kumar.jarvis

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Shared ten-slot community Christmas tree, persisted by Kumar's backend. */
class ChristmasTreeView(private val ctx: Context) : FrameLayout(ctx) {
    private val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(18), dp(18), dp(24)) }
    private val status = TextView(ctx)
    private val slotsHost = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val ornaments = arrayOf("🔴", "🔵", "🟡", "🟢", "🟣", "⭐", "🎀", "🔔", "❄️", "🎁")
    private val names = arrayOf("Красный шар", "Синий шар", "Золотой шар", "Зелёный шар", "Фиолетовый шар", "Звезда", "Бант", "Колокольчик", "Снежинка", "Подарок")
    private var mySlot = 0
    private lateinit var treeGraphic: TextView
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun panel() = GradientDrawable().apply { setColor(Color.argb(225, 39, 18, 27)); cornerRadius = dp(18).toFloat(); setStroke(dp(1), Color.argb(100, 225, 29, 72)) }
    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        this.text = text; textSize = size; setTextColor(color); if (bold) setTypeface(null, Typeface.BOLD)
    }
    init {
        setBackgroundColor(Color.rgb(16, 10, 13))
        val scroll = ScrollView(ctx).apply { isFillViewport = true; addView(root) }
        addView(scroll, LayoutParams(-1, -1))
        root.addView(label("🎄 Наша новогодняя ёлочка", 23f, Color.WHITE, true))
        root.addView(label("10 мест. Каждый аккаунт может повесить одну игрушку.", 13f, Color.LTGRAY).apply { setPadding(0, dp(7), 0, dp(12)) })
        treeGraphic = label("             ⭐\n            🌲\n           🌲🌲\n          🌲🌲🌲\n         🌲🌲🌲🌲\n        🌲🌲🌲🌲🌲\n             🪵", 25f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(14)); background = panel()
        }
        root.addView(treeGraphic, LinearLayout.LayoutParams(-1, dp(220)).apply { bottomMargin = dp(12) })
        status.text = "Загружаю общую ёлочку…"
        status.setTextColor(Color.LTGRAY)
        root.addView(status)
        root.addView(slotsHost)
        refresh()
    }
    private fun request(body: JSONObject, done: (JSONObject?, String?) -> Unit) {
        Thread {
            var result: JSONObject? = null
            var error: String? = null
            var c: HttpURLConnection? = null
            try {
                val base = (Brain.prefs(ctx).getString("url", Brain.DEFAULT_SERVER_URL) ?: Brain.DEFAULT_SERVER_URL).trim().trimEnd('/')
                c = (URL("$base/jarvis/messenger").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; connectTimeout = 10000; readTimeout = 15000; doOutput = true
                    setRequestProperty("Authorization", "Bearer ${Auth.accessToken(ctx)}")
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val stream = if (c.responseCode in 200..299) c.inputStream else c.errorStream
                val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                result = JSONObject(raw)
                if (c.responseCode !in 200..299 || !result.optBoolean("ok", false)) error = result.optString("msg", "Не удалось выполнить запрос.")
            } catch (e: Exception) { error = e.message ?: "Нет связи с сервером." }
            finally { c?.disconnect() }
            post { done(result, error) }
        }.start()
    }
    fun refresh() {
        status.text = "Обновляю общую ёлочку…"
        request(JSONObject().put("view", true).put("section", "christmas_tree")) { data, error ->
            if (error != null) { status.text = "Не удалось загрузить ёлочку: $error"; return@request }
            val list = data?.optJSONArray("ornaments") ?: JSONArray()
            mySlot = data?.optInt("mine_slot") ?: 0
            render(list)
        }
    }
    private fun render(list: JSONArray) {
        loaded = true
        val bySlot = mutableMapOf<Int, JSONObject>()
        for (i in 0 until list.length()) list.optJSONObject(i)?.let { bySlot[it.optInt("slot")] = it }
        status.text = if (mySlot > 0) "Ты уже украсил ёлочку! Твоя игрушка: место №$mySlot." else "Выбери свободное место и повесь свою игрушку."
        val o = (1..10).map { slot -> if (bySlot.containsKey(slot)) ornaments[slot - 1] else " " }
        treeGraphic.text = listOf(
            "             ⭐",
            "            🌲",
            "           🌲${o[0]}${o[1]}🌲",
            "          ${o[2]}🌲${o[3]}🌲",
            "         🌲${o[4]}🌲${o[5]}🌲${o[6]}",
            "        ${o[7]}🌲${o[8]}🌲${o[9]}🌲",
            "             🪵"
        ).joinToString("\\n")
        slotsHost.removeAllViews()
        for (slot in 1..10) {
            val owner = bySlot[slot]
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10)); background = panel()
            }
            row.addView(label(ornaments[slot - 1], 27f, Color.WHITE), LinearLayout.LayoutParams(dp(42), dp(44)))
            val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            info.addView(label("Место $slot · ${names[slot - 1]}", 13f, Color.WHITE, true))
            val ownerRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            if (owner == null) {
                ownerRow.addView(label("Свободно", 12f, Color.LTGRAY))
            } else {
                val photo = owner.optJSONObject("avatar_photo")
                val encoded = photo?.optString("data").orEmpty()
                val avatar = android.widget.ImageView(ctx).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(90, 45, 60)) }
                    clipToOutline = true
                    if (encoded.isNotBlank()) try {
                        val bytes = Base64.decode(encoded.substringAfter("base64,", encoded), Base64.DEFAULT)
                        setImageBitmap(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
                    } catch (_: Exception) { }
                }
                ownerRow.addView(avatar, LinearLayout.LayoutParams(dp(26), dp(26)).apply { rightMargin = dp(7) })
                ownerRow.addView(label("Поставил: ${owner.optString("name", "Пользователь")}", 12f, Color.LTGRAY))
            }
            info.addView(ownerRow)
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            val button = TextView(ctx).apply {
                text = when { owner != null -> "Занято"; mySlot > 0 -> "Уже есть"; else -> "Повесить" }
                textSize = 12f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); setPadding(dp(10), dp(9), dp(10), dp(9))
                background = GradientDrawable().apply { setColor(if (owner == null && mySlot == 0) Color.rgb(190, 25, 60) else Color.rgb(75, 58, 65)); cornerRadius = dp(12).toFloat() }
                isEnabled = owner == null && mySlot == 0
                setOnClickListener { plant(slot) }
            }
            row.addView(button)
            slotsHost.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }
    private fun plant(slot: Int) {
        status.text = "Вешаю игрушку…"
        request(JSONObject().put("action", "christmas_tree_plant").put("slot", slot)) { _, error ->
            if (error != null) status.text = error else status.text = "🎄 Игрушка появилась у всех пользователей!"
            refresh()
        }
    }
}
