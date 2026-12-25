package com.kumar.jarvis

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.BitmapFactory
import android.util.Base64
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.sin


/** Symmetrical vector tree. Ornaments occupy fixed, evenly spaced positions. */
private class TreeGraphicView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val colors = listOf(
        Color.rgb(235, 65, 85), Color.rgb(70, 165, 245), Color.rgb(255, 205, 75),
        Color.rgb(80, 205, 130), Color.rgb(185, 115, 235), Color.rgb(255, 235, 150),
        Color.rgb(255, 115, 175), Color.rgb(255, 185, 70), Color.rgb(150, 225, 255),
        Color.rgb(240, 100, 100)
    )
    private val positions = listOf(
        0.36f to 0.34f, 0.64f to 0.34f,
        0.28f to 0.48f, 0.50f to 0.48f, 0.72f to 0.48f,
        0.22f to 0.63f, 0.40f to 0.63f, 0.60f to 0.63f, 0.78f to 0.63f,
        0.50f to 0.77f
    )
    private var occupied = emptySet<Int>()
    private var twinklePhase = 0f
    private var twinkleAnimator: ValueAnimator? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (KumarTheme.animationsEnabled && twinkleAnimator == null) {
            twinkleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 2600L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { twinklePhase = it.animatedValue as Float; invalidate() }
                start()
            }
        }
    }

    override fun onDetachedFromWindow() {
        twinkleAnimator?.cancel()
        twinkleAnimator = null
        twinklePhase = 0f
        super.onDetachedFromWindow()
    }

    fun setOrnaments(slots: Map<Int, JSONObject>) {
        occupied = slots.keys
        invalidate()
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val scale = resources.displayMetrics.density
        val top = dp(18f)
        val treeWidth = minOf(width * 0.68f, dp(220f))
        val treeHeight = minOf(height * 0.78f, dp(190f))
        val left = cx - treeWidth / 2f
        val bottom = top + treeHeight
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(245, 198, 76)
        val star = Path().apply {
            moveTo(cx, top); lineTo(cx + dp(5f), top + dp(11f)); lineTo(cx + dp(17f), top + dp(12f))
            lineTo(cx + dp(8f), top + dp(19f)); lineTo(cx + dp(11f), top + dp(30f))
            lineTo(cx, top + dp(23f)); lineTo(cx - dp(11f), top + dp(30f))
            lineTo(cx - dp(8f), top + dp(19f)); lineTo(cx - dp(17f), top + dp(12f))
            lineTo(cx - dp(5f), top + dp(11f)); close()
        }
        canvas.drawPath(star, paint)

        paint.color = Color.rgb(24, 125, 72)
        val tiers = listOf(
            floatArrayOf(0.50f, 0.12f, 0.30f, 0.43f, 0.70f),
            floatArrayOf(0.50f, 0.29f, 0.15f, 0.64f, 0.85f),
            floatArrayOf(0.50f, 0.47f, 0.02f, 0.86f, 0.98f)
        )
        tiers.forEach { t ->
            val p = Path().apply {
                moveTo(left + treeWidth * t[0], top + treeHeight * t[1])
                lineTo(left + treeWidth * t[2], top + treeHeight * t[3])
                lineTo(left + treeWidth * t[4], top + treeHeight * t[3])
                close()
            }
            canvas.drawPath(p, paint)
        }
        paint.color = Color.rgb(115, 70, 43)
        canvas.drawRoundRect(cx - dp(8f), top + treeHeight * 0.83f, cx + dp(8f), bottom + dp(23f), dp(2f), dp(2f), paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(2f)
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = Color.rgb(250, 210, 105)
        val garland = Path().apply {
            moveTo(cx - treeWidth * 0.27f, top + treeHeight * 0.42f)
            cubicTo(cx - treeWidth * 0.12f, top + treeHeight * 0.49f, cx + treeWidth * 0.12f, top + treeHeight * 0.49f, cx + treeWidth * 0.27f, top + treeHeight * 0.56f)
            cubicTo(cx + treeWidth * 0.13f, top + treeHeight * 0.65f, cx - treeWidth * 0.13f, top + treeHeight * 0.65f, cx - treeWidth * 0.43f, top + treeHeight * 0.75f)
        }
        canvas.drawPath(garland, paint)
        paint.style = Paint.Style.FILL
        positions.forEachIndexed { index, pair ->
            val x = left + treeWidth * pair.first
            val y = top + treeHeight * pair.second
            val shimmer = 0.5f + 0.5f * sin((twinklePhase + index * 0.17f) * Math.PI * 2.0).toFloat()
            paint.color = colors[index]
            paint.alpha = (22 + shimmer * 48).toInt()
            canvas.drawCircle(x, y, dp(9f), paint)
            paint.alpha = 255
            paint.color = if (index + 1 in occupied) colors[index] else Color.argb(110, 255, 230, 160)
            canvas.drawCircle(x, y, dp(if (index + 1 in occupied) 5f else 2.2f), paint)
            if (index + 1 in occupied) {
                paint.color = Color.WHITE
                canvas.drawCircle(x - dp(1.3f), y - dp(1.5f), dp(1.2f), paint)
            }
        }
    }
    private fun dp(value: Float) = value * resources.displayMetrics.density
}

/** Shared ten-slot community Christmas tree, persisted by Kumar's backend. */
class ChristmasTreeView(private val ctx: Context) : FrameLayout(ctx) {
    private val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(18), dp(18), dp(24)) }
    private val status = TextView(ctx)
    private val slotsHost = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val ornaments = arrayOf("🔴", "🔵", "🟡", "🟢", "🟣", "⭐", "🎀", "🔔", "❄️", "🎁")
    private val names = arrayOf("Красный шар", "Синий шар", "Золотой шар", "Зелёный шар", "Фиолетовый шар", "Звезда", "Бант", "Колокольчик", "Снежинка", "Подарок")
    private var mySlot = 0
    private lateinit var treeGraphic: TreeGraphicView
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
        treeGraphic = TreeGraphicView(ctx).apply {
            background = panel()
            contentDescription = "Ровная новогодняя ёлка с гирляндой и десятью местами для игрушек"
        }
        root.addView(treeGraphic, LinearLayout.LayoutParams(-1, dp(250)).apply { bottomMargin = dp(12) })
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
        val bySlot = mutableMapOf<Int, JSONObject>()
        for (i in 0 until list.length()) list.optJSONObject(i)?.let { bySlot[it.optInt("slot")] = it }
        status.text = if (mySlot > 0) "Ты уже украсил ёлочку! Твоя игрушка: место №$mySlot." else "Выбери свободное место и повесь свою игрушку."
        val o = (1..10).map { slot -> if (bySlot.containsKey(slot)) ornaments[slot - 1] else " " }
        (treeGraphic as TreeGraphicView).setOrnaments(bySlot)
        slotsHost.removeAllViews()
        for (slot in 1..10) {
            val owner = bySlot[slot]
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(7), dp(10), dp(7)); background = panel()
            }
            row.addView(label(ornaments[slot - 1], 23f, Color.WHITE), LinearLayout.LayoutParams(dp(34), dp(36)))
            val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            info.addView(label("Место $slot · ${names[slot - 1]}", 12f, Color.WHITE, true))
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
                textSize = 12f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); setPadding(dp(10), dp(10), dp(10), dp(10))
                minHeight = dp(48)
                contentDescription = when { owner != null -> "Место $slot занято"; mySlot > 0 -> "Ты уже повесил игрушку"; else -> "Повесить игрушку на место $slot" }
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
