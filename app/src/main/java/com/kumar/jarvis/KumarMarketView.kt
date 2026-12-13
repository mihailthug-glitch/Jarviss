package com.kumar.jarvis

import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Kumar Wallet / Kumar Market / «Мои покупки». Вся финансовая логика на сервере (`/jarviss/wallet`, `/jarviss/market`). */
class KumarMarketView(private val ctx: Context) : FrameLayout(ctx) {
    private val ui = Handler(Looper.getMainLooper())
    private val bgColor = Color.rgb(14, 5, 8)
    private val content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val tabsRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    private var section = "wallet"
    private var historyFilter = "all"
    private var category = ""
    private var balance: Long? = null
    private var updatedAt = 0L
    private var walletId = ""
    private var seq = 0
    private var cachedCategories: JSONArray = JSONArray()

    /** Вызывается, когда из «Покупок» нужно открыть профиль. */
    var onOpenProfile: (() -> Unit)? = null
    var onItemsChanged: (() -> Unit)? = null

    init {
        setBackgroundColor(bgColor)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(ctx).apply {
            text = "Kumar Wallet & Market"; textSize = 20f; setTextColor(Glass.text); setTypeface(null, Typeface.BOLD)
            setPadding(dp(18), dp(18), dp(18), dp(4))
        })
        tabsRow.setPadding(dp(14), dp(6), dp(14), dp(8))
        col.addView(tabsRow)
        val scroll = ScrollView(ctx).apply { isFillViewport = false; clipToPadding = false }
        content.setPadding(dp(14), dp(4), dp(14), dp(24))
        scroll.addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        col.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(col, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        paintTabs()
    }

    private fun dp(v: Int) = Glass.dp(ctx, v)

    fun onSelected() {
        val my = ++seq
        loading()
        api("/jarviss/market", JSONObject().put("action", "link_status")) { st, j ->
            if (my != seq) return@api
            if (st == 200 && j?.optBoolean("linked") == true) show(section)
            else if (st == 200) showLink()
            else message(errorText(st, j)) { onSelected() }
        }
    }

    private var linkPoll: Runnable? = null
    private var linkCode: JSONObject? = null

    private fun stopLinkPoll() { linkPoll?.let { ui.removeCallbacks(it) }; linkPoll = null }

    override fun onDetachedFromWindow() { stopLinkPoll(); super.onDetachedFromWindow() }

    /** Первый вход в Market: подключение аккаунта к Telegram-кошельку через /klogin. */
    private fun showLink(newCode: Boolean = false) {
        stopLinkPoll()
        seq++
        paintTabs()
        content.removeAllViews()
        val c = card(20)
        c.addView(tv("Подключи Telegram", 18f, Glass.text, true))
        c.addView(tv("Kumar Wallet показывает твои настоящие Napas из Telegram-бота Kumar. Один раз подтверди, что этот аккаунт — твой.", 13f, Glass.muted).apply { setPadding(0, dp(6), 0, dp(8)) })
        add(c, 8)
        val box = card(20)
        add(box, 12)
        fun render(info: JSONObject) {
            box.removeAllViews()
            val code = info.optString("code")
            box.addView(tv("1. Открой Telegram-бота Kumar\n2. Отправь ему команду:", 13.5f, Glass.text))
            box.addView(tv("/klogin $code", 22f, Color.rgb(245, 196, 81), true).apply { setPadding(0, dp(12), 0, dp(6)); typeface = Typeface.MONOSPACE })
            box.addView(tv("3. Нажми «Подтвердить» в ответе бота.\nКод одноразовый и действует ${info.optInt("expires_in") / 60} минут. Никому его не показывай.", 12f, Glass.muted))
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(14), 0, 0) }
            row.addView(Glass.pillButton(ctx, "Копировать команду", true) {
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("klogin", "/klogin $code"))
                GlassToast.show(ctx, "Команда скопирована")
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
            row.addView(Glass.pillButton(ctx, "Новый код", false) { requestCode(::render, box) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            box.addView(row)
            box.addView(tv("Жду подтверждения…", 12f, Glass.muted).apply { setPadding(0, dp(12), 0, 0) })
            startLinkPoll()
        }
        requestCode(::render, box)
    }

    private fun requestCode(render: (JSONObject) -> Unit, box: LinearLayout) {
        box.removeAllViews()
        box.addView(tv("Получаю код…", 13f, Glass.muted))
        api("/jarviss/market", JSONObject().put("action", "link_start")) { st, j ->
            if (st == 200 && j?.optBoolean("linked") == true) { show(section); return@api }
            if (st == 200 && j?.optString("code").orEmpty().isNotBlank()) { linkCode = j; render(j!!) }
            else {
                box.removeAllViews()
                box.addView(tv(errorText(st, j), 13f, Glass.text))
                box.addView(Glass.pillButton(ctx, "Повторить", true) { requestCode(render, box) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
            }
        }
    }

    private fun startLinkPoll() {
        stopLinkPoll()
        val r = object : Runnable {
            override fun run() {
                if (!isAttachedToWindow || visibility != View.VISIBLE) { linkPoll = null; return }
                api("/jarviss/market", JSONObject().put("action", "link_status")) { st, j ->
                    if (linkPoll == null) return@api
                    if (st == 200 && j?.optBoolean("linked") == true) { stopLinkPoll(); GlassToast.show(ctx, "Telegram подключён"); show(section) }
                    else linkPoll?.let { ui.postDelayed(it, 3000) }
                }
            }
        }
        linkPoll = r
        ui.postDelayed(r, 3000)
    }

    private fun show(s: String) {
        section = s; paintTabs()
        when (s) { "wallet" -> loadWallet(); "market" -> loadMarket(); else -> loadInventory() }
    }

    private fun paintTabs() {
        tabsRow.removeAllViews()
        for ((id, name) in listOf("wallet" to "Кошелёк", "market" to "Магазин", "inv" to "Мои покупки")) {
            val on = id == section
            tabsRow.addView(TextView(ctx).apply {
                text = name; textSize = 13f; setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER
                setTextColor(if (on) Color.WHITE else Glass.muted)
                setPadding(dp(8), dp(9), dp(8), dp(9))
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(if (on) KumarTheme.alpha(KumarTheme.primary, 200) else Color.argb(40, 255, 255, 255))
                }
                setOnClickListener { if (id != section) show(id) }
                Glass.pressable(this)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        }
    }

    // ---------- сеть ----------
    private fun api(path: String, body: JSONObject, done: (Int, JSONObject?) -> Unit) {
        Thread({
            var status = 0
            var json: JSONObject? = null
            try {
                for (attempt in 0..1) {
                    val token = Auth.accessToken(ctx)
                    if (token.isBlank()) { status = 401; json = null; break }
                    val base = (Brain.prefs(ctx).getString("url", Brain.DEFAULT_SERVER_URL) ?: Brain.DEFAULT_SERVER_URL).trim().trimEnd('/')
                    if (!base.startsWith("https://")) throw IllegalStateException("https")
                    val c = (URL("$base$path").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"; connectTimeout = 10000; readTimeout = 15000; doOutput = true
                        setRequestProperty("Authorization", "Bearer $token")
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    }
                    c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                    status = c.responseCode
                    val raw = (if (status in 200..299) c.inputStream else c.errorStream)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    json = try { if (raw.trim().startsWith("{")) JSONObject(raw) else null } catch (_: Exception) { null }
                    if (status == 401 && attempt == 0) { Auth.expireAccess(ctx); continue }
                    break
                }
            } catch (_: Exception) {
                status = 0; json = null
            }
            val s = status; val j = json
            ui.post {
                // Аккаунт ещё не привязан к Telegram-кошельку: показываем подключение вместо ошибки.
                if (s == 403 && j?.optString("code") == "link_required") showLink() else done(s, j)
            }
        }, "Kumar-Market").start()
    }

    private fun errorText(status: Int, json: JSONObject?): String = when {
        status == 0 -> "Сервер недоступен. Проверь интернет и попробуй ещё раз."
        status == 401 -> "Сессия истекла. Войди в аккаунт заново."
        json != null && json.optString("msg").isNotBlank() -> json.optString("msg")
        else -> "Ошибка сервера ($status). Попробуй позже."
    }

    /** Cache safe read-only catalog, inventory and wallet-history data before refreshing it. */
    private fun apiCached(path: String, body: JSONObject, done: (Int, JSONObject?) -> Unit) {
        val key = MessengerDataCache.keyForAction(path, body)
        if (key == null) { api(path, body, done); return }
        val account = MessengerLocalCache.accountKey(ctx)
        Thread({
            val cached = try { MessengerDataCache.get(ctx, account, key) } catch (_: Exception) { null }
            ui.post {
                if (cached != null) done(200, JSONObject(cached.toString()).put("_cache_preview", true))
                api(path, body) { status, fresh ->
                    if (status == 200 && fresh != null) {
                        try { MessengerDataCache.put(ctx, account, key, fresh) } catch (_: Exception) { }
                        done(status, fresh)
                    } else if (cached == null) done(status, fresh)
                    else done(200, JSONObject(cached.toString()).put("_cache_preview", true).put("_cache_offline", true))
                }
            }
        }, "Kumar-Market-Cache").start()
    }

    // ---------- виджеты ----------
    private fun tv(text: String, size: Float, color: Int = Glass.text, bold: Boolean = false) = TextView(ctx).apply {
        this.text = text; textSize = size; setTextColor(color); if (bold) setTypeface(null, Typeface.BOLD)
    }

    private fun card(radius: Int = 18): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(14))
        background = Glass.panel(ctx, radius)
    }

    private fun add(v: View, top: Int = 10) {
        content.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) })
    }

    private fun loading() {
        content.removeAllViews()
        val b = ProgressBar(ctx).apply { isIndeterminate = true; indeterminateTintList = android.content.res.ColorStateList.valueOf(Glass.red) }
        add(LinearLayout(ctx).apply { gravity = Gravity.CENTER; setPadding(0, dp(60), 0, 0); addView(b) })
    }

    private fun message(text: String, retry: (() -> Unit)? = null) {
        content.removeAllViews()
        val c = card()
        c.addView(tv(text, 14f, Glass.text))
        if (retry != null) c.addView(Glass.pillButton(ctx, "Повторить", true) { retry() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        add(c, 24)
    }

    private fun money(v: Long) = String.format(Locale.US, "%,d", v).replace(',', ' ') + " Napas"
    private fun dateText(ts: Double) = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale("ru")).format(Date((ts * 1000).toLong()))

    private fun rarityColor(r: String) = when (r) {
        "rare" -> Color.rgb(56, 189, 248); "epic" -> Color.rgb(168, 85, 247); "legendary" -> Color.rgb(245, 196, 81)
        "exclusive" -> Color.rgb(251, 113, 133); else -> Color.rgb(156, 163, 175)
    }

    private fun parseColor(s: String, fallback: Int) = try { Color.parseColor(s) } catch (_: Exception) { fallback }

    private fun chip(text: String, on: Boolean, click: () -> Unit) = TextView(ctx).apply {
        this.text = text; textSize = 12.5f; setTypeface(null, Typeface.BOLD)
        setTextColor(if (on) Color.WHITE else Glass.muted); setPadding(dp(12), dp(7), dp(12), dp(7))
        background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(if (on) KumarTheme.alpha(KumarTheme.primary, 220) else Color.argb(40, 255, 255, 255)) }
        setOnClickListener { click() }; Glass.pressable(this)
    }

    private fun chipRow(items: List<Pair<String, String>>, selected: String, pick: (String) -> Unit): View {
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        for ((id, name) in items) row.addView(chip(name, id == selected) { pick(id) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(6) })
        return HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    }

    private fun previewBox(item: JSONObject, sizeDp: Int): View {
        val pv = item.optJSONObject("preview")
        val from = parseColor(pv?.optString("from").orEmpty(), Color.rgb(60, 10, 20))
        val to = parseColor(pv?.optString("to").orEmpty(), Glass.red)
        return TextView(ctx).apply {
            text = pv?.optString("emoji").orEmpty().ifBlank { "🎁" }; textSize = sizeDp / 2.4f; gravity = Gravity.CENTER
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(from, to)).apply {
                cornerRadius = dp(16).toFloat(); setStroke(dp(1), rarityColor(item.optString("rarity")))
            }
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        }
    }

    // ---------- кошелёк ----------
    private fun loadWallet() {
        val my = ++seq
        loading()
        api("/jarviss/wallet", JSONObject().put("action", "balance")) { st, j ->
            if (my != seq || section != "wallet") return@api
            if (st == 200 && j?.optBoolean("ok") == true) {
                balance = j.optLong("balance"); updatedAt = System.currentTimeMillis(); walletId = j.optString("wallet_id")
                apiCached("/jarviss/wallet", JSONObject().put("action", "history").put("kind", historyFilter), done = { st2, j2 ->
                    if (my == seq && section == "wallet") {
                        renderWallet(if (st2 == 200 && j2?.optBoolean("ok") == true) j2.optJSONArray("items") ?: JSONArray() else null, if (st2 == 200) "" else errorText(st2, j2))
                    }
                })
            } else {
                balance = null
                message(errorText(st, j)) { loadWallet() }
            }
        }
    }

    private fun renderWallet(history: JSONArray?, historyError: String) {
        content.removeAllViews()
        val c = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(18), dp(18), dp(18))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(120, 12, 40), Color.rgb(40, 4, 14), Color.rgb(18, 3, 9))).apply {
                cornerRadius = dp(22).toFloat(); setStroke(dp(1), KumarTheme.alpha(KumarTheme.accent, 150))
            }
        }
        c.addView(tv("KUMAR WALLET", 11f, Color.argb(200, 255, 210, 220), true))
        val amount = tv(money(0), 30f, Color.WHITE, true).apply { setPadding(0, dp(10), 0, dp(4)) }
        c.addView(amount)
        c.addView(tv("Обновлено ${SimpleDateFormat("HH:mm:ss", Locale("ru")).format(Date(updatedAt))}", 11.5f, Color.argb(180, 255, 220, 228)))
        val target = balance ?: 0L
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 650
            addUpdateListener { amount.text = money((target * (it.animatedValue as Float)).toLong()) }
            start()
        }
        val idRow = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, 0) }
        idRow.addView(tv("ID: $walletId", 12.5f, Color.argb(210, 255, 220, 228)), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        idRow.addView(Glass.pillButton(ctx, "Копировать", false) {
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("wallet", walletId))
            GlassToast.show(ctx, "ID кошелька скопирован")
        })
        c.addView(idRow)
        add(c, 6)
        val actions = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(Glass.pillButton(ctx, "Обновить", false) { loadWallet() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        actions.addView(Glass.pillButton(ctx, "В Kumar Market", true) { show("market") }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        add(actions, 12)
        add(tv("Последние операции", 15f, Glass.text, true), 18)
        add(chipRow(listOf("all" to "Все", "topup" to "Пополнения", "purchase" to "Покупки", "transfer" to "Переводы", "refund" to "Возвраты"), historyFilter) {
            historyFilter = it; loadWallet()
        }, 8)
        if (history == null) { add(card().apply { addView(tv(historyError.ifBlank { "История недоступна." }, 13f)) }, 10); return }
        if (history.length() == 0) { add(card().apply { addView(tv("Операций пока нет.", 13f, Glass.muted)) }, 10); return }
        for (i in 0 until history.length()) {
            val h = history.getJSONObject(i)
            val amountV = h.optLong("amount")
            val row = card(14).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(10)) }
            val left = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            left.addView(tv(h.optString("title").take(60), 13.5f, Glass.text, true))
            left.addView(tv(dateText(h.optDouble("ts")) + statusSuffix(h.optString("status")), 11.5f, Glass.muted))
            row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(tv((if (amountV > 0) "+" else "") + money(amountV), 13.5f, if (amountV > 0) Color.rgb(74, 222, 128) else Color.rgb(251, 113, 133), true))
            row.setOnClickListener { showOperation(h) }
            Glass.pressable(row)
            add(row, 8)
        }
    }

    private fun statusSuffix(s: String) = when (s) { "failed_refunded" -> " · возвращено"; "pending" -> " · в обработке"; else -> "" }

    private fun showOperation(h: JSONObject) {
        val kind = mapOf("topup" to "Пополнение", "purchase" to "Покупка в Market", "transfer" to "Перевод", "refund" to "Возврат", "debit" to "Списание")[h.optString("kind")] ?: "Операция"
        val text = "$kind\nСумма: ${money(h.optLong("amount"))}\nБаланс после: ${money(h.optLong("balance_after"))}\nДата: ${dateText(h.optDouble("ts"))}\nСтатус: ${when (h.optString("status")) { "completed" -> "выполнено"; "failed_refunded" -> "не выполнено, Napas возвращены"; else -> h.optString("status") }}" +
            (if (h.optString("order_id").isNotBlank()) "\nЗаказ: ${h.optString("order_id")}" else "")
        GlassDialog.Builder(ctx).setTitle(h.optString("title").take(60)).setMessage(text).setPositiveButton("Закрыть").show()
    }

    // ---------- магазин ----------
    private fun loadMarket() {
        val my = ++seq
        loading()
        apiCached("/jarviss/market", JSONObject().put("action", "catalog").put("category", if (category == "__all__") "" else category), done = { st, j ->
            if (my == seq && section == "market") {
                if (st == 200 && j?.optBoolean("ok") == true) {
                    cachedCategories = j.optJSONArray("categories") ?: JSONArray()
                    renderMarket(j.optJSONArray("items") ?: JSONArray())
                } else message(errorText(st, j)) { loadMarket() }
            }
        })
    }

    private fun renderMarket(items: JSONArray) {
        content.removeAllViews()
        if (category.isBlank()) {
            add(tv("Выбери раздел", 17f, Glass.text, true), 8)
            add(tv("Цифровые предметы для твоего профиля и Kumar World", 12.5f, Glass.muted), 4)
            val cats = mutableListOf(Triple("__all__", "🛍️", "Все товары"))
            for (i in 0 until cachedCategories.length()) {
                val c = cachedCategories.getJSONObject(i)
                cats += Triple(c.optString("id"), c.optString("emoji", "✨"), c.optString("title"))
            }
            val grid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            var index = 0
            while (index < cats.size) {
                val line = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                for (offset in 0..1) {
                    val entry = cats.getOrNull(index + offset) ?: continue
                    val tile = card(16).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = dp(82)
                        isClickable = true
                        isFocusable = true
                        addView(tv(entry.second, 23f, Glass.text, true))
                        addView(tv(entry.third, 12.5f, Glass.text, true).apply { setPadding(0, dp(5), 0, 0) })
                        setOnClickListener { category = entry.first; loadMarket() }
                        Glass.pressable(this)
                    }
                    line.addView(tile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (offset == 0) rightMargin = dp(7) else leftMargin = dp(7)
                        bottomMargin = dp(10)
                    })
                }
                grid.addView(line)
                index += 2
            }
            add(grid, 12)
            return
        }
        val selected = (0 until cachedCategories.length()).map { cachedCategories.getJSONObject(it) }
            .firstOrNull { it.optString("id") == category }
        val header = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(Glass.pillButton(ctx, "← Разделы", false) {
            category = ""
            loadMarket()
        })
        header.addView(tv(if (category == "__all__") "Все товары" else selected?.optString("title") ?: "Товары", 17f, Glass.text, true).apply {
            setPadding(dp(12), 0, 0, 0)
        })
        add(header, 6)
        if (items.length() == 0) {
            add(card().apply { addView(tv("В этом разделе пока нет товаров.", 13.5f, Glass.muted)) }, 14)
            return
        }
        for (i in 0 until items.length()) add(itemCard(items.getJSONObject(i)), 10)
    }

    private fun itemCard(item: JSONObject): View {
        val row = card().apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(previewBox(item, 64))
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        col.addView(tv(item.optString("title"), 15f, Glass.text, true))
        col.addView(tv(item.optString("rarity_label"), 11.5f, rarityColor(item.optString("rarity")), true))
        col.addView(tv(item.optString("desc"), 12f, Glass.muted))
        val status = item.optString("status")
        col.addView(tv(when (status) {
            "owned" -> "✓ Уже приобретено"; "sold_out" -> "Закончился"; "disabled" -> "Недоступно"
            else -> money(item.optLong("price")) + (if (!item.isNull("stock_left")) " · осталось ${item.optInt("stock_left")}" else "")
        }, 13.5f, if (status == "available") Color.rgb(245, 196, 81) else Glass.muted, true).apply { setPadding(0, dp(4), 0, 0) })
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.setOnClickListener { showItem(item) }
        Glass.pressable(row)
        return row
    }

    private fun showItem(item: JSONObject) {
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(8), dp(4), dp(8), dp(4)) }
        body.addView(previewBox(item, 110))
        body.addView(tv(item.optString("desc"), 13.5f, Glass.text).apply { setPadding(0, dp(12), 0, dp(6)); gravity = Gravity.CENTER })
        body.addView(tv("${item.optString("rarity_label")} · ${item.optString("category")}", 12f, rarityColor(item.optString("rarity")), true))
        val b = GlassDialog.Builder(ctx).setTitle(item.optString("title")).setView(body).bottom()
        if (item.optString("status") == "available") b.setPositiveButton("Купить за ${money(item.optLong("price"))}") { _, _ -> confirmPurchase(item) }
        else b.setPositiveButton(if (item.optString("status") == "owned") "В мои покупки" else "Закрыть") { _, _ -> if (item.optString("status") == "owned") show("inv") }
        b.setNegativeButton("Назад").show()
    }

    private fun confirmPurchase(item: JSONObject) {
        val opId = "op-" + UUID.randomUUID().toString().replace("-", "")
        val price = item.optLong("price")
        val bal = balance
        val text = "Цена: ${money(price)}\nТвой баланс: ${if (bal == null) "неизвестен (обнови кошелёк)" else money(bal)}" +
            (if (bal != null) "\nПосле покупки: ${money(bal - price)}" else "")
        GlassDialog.Builder(ctx).setTitle("Купить «${item.optString("title")}»?").setMessage(text)
            .setPositiveButton("Подтвердить") { _, _ -> sendPurchase(item, opId, 0) }
            .setNegativeButton("Отмена").show()
    }

    private fun sendPurchase(item: JSONObject, opId: String, attempt: Int) {
        GlassToast.show(ctx, "Оформляю покупку…")
        api("/jarviss/market", JSONObject().put("action", "buy").put("item_id", item.optString("id")).put("op_id", opId)) { st, j ->
            if (st == 200 && j?.optBoolean("ok") == true) {
                j.optLong("balance", -1).takeIf { it >= 0 }?.let { balance = it; updatedAt = System.currentTimeMillis() }
                onItemsChanged?.invoke()
                GlassDialog.Builder(ctx).setTitle("Покупка выполнена").setMessage("«${item.optString("title")}» теперь в твоих покупках.\nБаланс: ${money(balance ?: 0)}")
                    .setPositiveButton("Мои покупки") { _, _ -> show("inv") }.setNegativeButton("Остаться в магазине") { _, _ -> loadMarket() }.show()
            } else if (st == 0 && attempt < 1) {
                // Сеть оборвалась: тот же op_id безопасно повторить, повторного списания не будет.
                GlassDialog.Builder(ctx).setTitle("Нет связи с сервером").setMessage("Не знаю, прошла ли покупка. Повторю её с тем же номером операции: двойного списания не будет.")
                    .setPositiveButton("Проверить") { _, _ -> sendPurchase(item, opId, attempt + 1) }.setNegativeButton("Отмена").show()
            } else {
                GlassDialog.Builder(ctx).setTitle("Покупка не выполнена").setMessage(errorText(st, j)).setPositiveButton("Ок") { _, _ -> loadMarket() }.show()
            }
        }
    }

    // ---------- инвентарь ----------
    private fun loadInventory() {
        val my = ++seq
        loading()
        apiCached("/jarviss/market", JSONObject().put("action", "inventory"), done = { st, j ->
            if (my == seq && section == "inv") {
                if (st == 200 && j?.optBoolean("ok") == true) renderInventory(j.optJSONArray("items") ?: JSONArray())
                else message(errorText(st, j)) { loadInventory() }
            }
        })
    }

    private fun renderInventory(items: JSONArray) {
        content.removeAllViews()
        add(Glass.pillButton(ctx, "Открыть профиль", false) { onOpenProfile?.invoke() }, 6)
        if (items.length() == 0) {
            add(card().apply {
                addView(tv("Здесь появятся купленные товары.", 14f, Glass.text))
                addView(Glass.pillButton(ctx, "В магазин", true) { show("market") }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
            }, 14)
            return
        }
        for (i in 0 until items.length()) {
            val item = items.getJSONObject(i)
            val row = card().apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(previewBox(item, 56))
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
            col.addView(tv(item.optString("title"), 14.5f, Glass.text, true))
            col.addView(tv("Куплено ${dateText(item.optDouble("acquired_ts"))}" + (if (item.optInt("owned_count") > 1) " · ×${item.optInt("owned_count")}" else ""), 11.5f, Glass.muted))
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (item.optBoolean("equippable")) {
                val on = item.optBoolean("active")
                row.addView(Glass.pillButton(ctx, if (on) "Снять" else "Надеть", !on) { equip(item.optString("id"), !on) })
            } else row.addView(tv("В коллекции", 11.5f, Glass.muted))
            add(row, 8)
        }
    }

    private fun equip(id: String, on: Boolean) {
        api("/jarviss/market", JSONObject().put("action", "equip").put("item_id", id).put("on", on)) { st, j ->
            if (st == 200 && j?.optBoolean("ok") == true) {
                GlassToast.show(ctx, j.optString("msg"))
                onItemsChanged?.invoke()
                loadInventory()
            }
            else GlassToast.show(ctx, errorText(st, j), true)
        }
    }
}
