package com.kumar.jarvis

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Диалоговое окно ассистента внизу экрана (как у Google Assistant):
 * статус с анимацией, то, что ты сказал, что Кумар делает и его ответ.
 */
object AssistantCard {
    enum class Mode { LISTENING, THINKING, WORKING, SPEAKING, DONE, ERROR }

    private val main = Handler(Looper.getMainLooper())
    private var root: LinearLayout? = null
    private var wm: WindowManager? = null
    private var chip: TextView? = null
    private var userV: TextView? = null
    private var actionV: TextView? = null
    private var answerV: TextView? = null
    private var bars: List<View> = emptyList()
    private var mode = Mode.DONE
    private var dots = 0
    private var density = 1f
    private val hide = Runnable { dismiss() }

    private val ticker = object : Runnable {
        override fun run() {
            if (mode == Mode.THINKING || mode == Mode.WORKING) {
                dots = (dots + 1) % 4
                chip?.text = label(mode) + ".".repeat(dots)
                main.postDelayed(this, 380)
            }
        }
    }

    private fun label(m: Mode) = when (m) {
        Mode.LISTENING -> "Слушаю"
        Mode.THINKING -> "Думаю"
        Mode.WORKING -> "Выполняю"
        Mode.SPEAKING -> "Говорю"
        Mode.DONE -> "Готово"
        Mode.ERROR -> "Ошибка"
    }

    private fun color(m: Mode) = when (m) {
        Mode.LISTENING -> Color.rgb(111, 226, 244)
        Mode.THINKING, Mode.WORKING -> Color.rgb(255, 190, 70)
        Mode.SPEAKING -> Color.rgb(90, 225, 150)
        Mode.DONE -> Color.rgb(151, 166, 188)
        Mode.ERROR -> Color.rgb(255, 100, 100)
    }

    private fun ensure(ctx: Context): Boolean {
        if (root != null) return true
        val app = ctx.applicationContext
        if (!Overlay.enabled(app) || !Settings.canDrawOverlays(app)) return false
        try {
            val dm = app.resources.displayMetrics
            density = dm.density
            val d = density
            fun dp(v: Int) = (v * d).toInt()
            val card = LinearLayout(app).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(14), dp(18), dp(16))
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(Color.rgb(16, 22, 34), Color.rgb(27, 37, 55))
                ).apply {
                    cornerRadius = dp(24).toFloat()
                    setStroke(dp(1), Color.rgb(65, 86, 113))
                }
                alpha = 0f
                translationY = dp(40).toFloat()
            }
            val top = LinearLayout(app).apply { gravity = Gravity.CENTER_VERTICAL; orientation = LinearLayout.HORIZONTAL }
            val title = TextView(app).apply {
                text = "◆ КУМАР"; textSize = 11f; setTextColor(Color.rgb(111, 226, 244)); setTypeface(null, Typeface.BOLD)
            }
            val status = TextView(app).apply {
                text = ""; textSize = 12f; setTypeface(null, Typeface.BOLD); setPadding(dp(10), 0, 0, 0)
            }
            val close = TextView(app).apply {
                text = "✕"; textSize = 16f; setTextColor(Color.rgb(151, 166, 188)); setPadding(dp(12), dp(4), 0, dp(4))
                setOnClickListener {
                    // Explicitly closing the assistant card means "stop talking and cancel this turn".
                    try {
                        app.startService(Intent(app, JarvisService::class.java).setAction(JarvisService.ACTION_CANCEL))
                    } catch (_: Exception) { }
                    dismiss()
                }
            }
            top.addView(title)
            top.addView(status, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            top.addView(close)
            card.addView(top)

            val eq = LinearLayout(app).apply { gravity = Gravity.CENTER; orientation = LinearLayout.HORIZONTAL }
            val list = ArrayList<View>()
            repeat(7) {
                val v = View(app).apply {
                    background = GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setColor(Color.rgb(111, 226, 244)) }
                    scaleY = 0.2f
                }
                eq.addView(v, LinearLayout.LayoutParams(dp(5), dp(30)).apply { leftMargin = dp(3); rightMargin = dp(3) })
                list.add(v)
            }
            card.addView(eq, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

            val user = TextView(app).apply {
                textSize = 14f; setTextColor(Color.rgb(151, 166, 188)); setTypeface(null, Typeface.ITALIC); visibility = View.GONE
            }
            val action = TextView(app).apply {
                textSize = 13f; setTextColor(Color.rgb(111, 226, 244)); visibility = View.GONE; maxLines = 4
            }
            val answer = TextView(app).apply {
                textSize = 17f; setTextColor(Color.WHITE); visibility = View.GONE; maxLines = 8
            }
            card.addView(user, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
            card.addView(action, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
            card.addView(answer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

            val lp = WindowManager.LayoutParams(
                dm.widthPixels - dp(24),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            lp.y = dp(48)
            val w = app.getSystemService(WindowManager::class.java)
            w.addView(card, lp)
            wm = w
            root = card
            chip = status
            userV = user
            actionV = action
            answerV = answer
            bars = list
            card.animate().alpha(1f).translationY(0f).setDuration(220).start()
            return true
        } catch (e: Exception) {
            Bus.log("Окно диалога: ${e.message}")
            root = null
            return false
        }
    }

    private fun setMode(m: Mode) {
        mode = m
        chip?.setTextColor(color(m))
        chip?.text = label(m)
        main.removeCallbacks(ticker)
        if (m == Mode.THINKING || m == Mode.WORKING) { dots = 0; main.postDelayed(ticker, 380) }
        val tint = color(m)
        bars.forEach { ((it.background) as? GradientDrawable)?.setColor(tint) }
        if (m != Mode.LISTENING && m != Mode.SPEAKING) bars.forEach { it.animate().scaleY(0.2f).setDuration(200).start() }
        if (m == Mode.THINKING || m == Mode.WORKING || m == Mode.SPEAKING) startWave()
    }

    private val wave = object : Runnable {
        var phase = 0
        override fun run() {
            if (root == null || (mode != Mode.THINKING && mode != Mode.WORKING && mode != Mode.SPEAKING)) return
            phase++
            bars.forEachIndexed { i, v ->
                val t = Math.sin((phase + i * 1.3) / 1.6)
                val amp = if (mode == Mode.SPEAKING) 0.55 else 0.35
                v.animate().scaleY((0.35 + amp * (0.5 + 0.5 * t)).toFloat()).setDuration(160).start()
            }
            main.postDelayed(this, 170)
        }
    }

    private fun startWave() { main.removeCallbacks(wave); main.post(wave) }

    private fun show(ctx: Context, m: Mode, block: () -> Unit = {}) {
        main.post {
            if (!ensure(ctx)) return@post
            main.removeCallbacks(hide)
            setMode(m)
            block()
        }
    }

    private fun setText(v: TextView?, s: String) {
        v?.text = s
        v?.visibility = if (s.isBlank()) View.GONE else View.VISIBLE
    }

    /** Новая сессия: чистим окно и показываем «Слушаю». */
    fun listening(ctx: Context) { Hud.state("СЛУШАЮ", Color.rgb(111, 226, 244)); Hud.heard(""); Hud.answer(""); listeningCard(ctx) }
    /** Окно не создаём, пока нет команды: оно появляется только когда Кумар думает/выполняет/отвечает. Уже открытое окно просто переводим в «Слушаю». */
    private fun listeningCard(ctx: Context) = main.post {
        if (root == null) return@post
        main.removeCallbacks(hide)
        setMode(Mode.LISTENING)
        setText(userV, ""); setText(actionV, ""); setText(answerV, "")
    }

    fun user(ctx: Context, text: String) = main.post {
        Hud.heard(text)
        if (root != null) setText(userV, "«" + text.take(200) + "»")
    }

    fun thinking(ctx: Context) { Hud.state("ДУМАЮ", Color.rgb(255, 190, 70)); show(ctx, Mode.THINKING) }

    fun action(ctx: Context, text: String) { Hud.state("ВЫПОЛНЯЮ", Color.rgb(255, 190, 70)); Hud.answer(text); actionCard(ctx, text) }
    private fun actionCard(ctx: Context, text: String) = show(ctx, Mode.WORKING) { setText(actionV, "⚙ " + text.take(300)) }

    fun answer(ctx: Context, text: String) {
        Hud.answer(text)
        val app = ctx.applicationContext
        main.post {
            if (!ensure(app)) {
                if (text.isNotBlank() && Overlay.enabled(app)) Toast.makeText(app, text, Toast.LENGTH_SHORT).show()
                return@post
            }
            main.removeCallbacks(hide)
            setText(answerV, text.take(500))
        }
    }

    fun speaking(ctx: Context) { Hud.state("ГОВОРЮ", Color.rgb(90, 225, 150)); show(ctx, Mode.SPEAKING) }

    fun done(ctx: Context, delayMs: Long = 3500L) = main.post {
        Hud.state(if (Brain.prefs(ctx).getBoolean("always_listen", true)) "ЖДУ «КУМАР»" else "ГОТОВ")
        if (root == null) return@post
        setMode(Mode.DONE)
        main.removeCallbacks(hide)
        main.postDelayed(hide, delayMs)
    }

    fun error(ctx: Context, text: String) {
        Hud.state("ОШИБКА", Color.rgb(255, 100, 100)); Hud.answer(text)
        val app = ctx.applicationContext
        main.post {
            if (!ensure(app)) {
                if (text.isNotBlank() && Overlay.enabled(app)) Toast.makeText(app, text, Toast.LENGTH_SHORT).show()
                return@post
            }
            setMode(Mode.ERROR)
            setText(answerV, text)
            main.removeCallbacks(hide)
            main.postDelayed(hide, 4000L)
        }
    }

    /** Уровень голоса 0..1 — двигает полоски, пока слушаем. */
    fun rms(level: Float) = main.post {
        if (root == null || mode != Mode.LISTENING) return@post
        val weights = floatArrayOf(0.5f, 0.8f, 1f, 0.9f, 1f, 0.75f, 0.5f)
        bars.forEachIndexed { i, v ->
            val jitter = ((System.nanoTime() / 1_000_000L + i * 37) % 100) / 100f * 0.25f
            v.animate().scaleY((0.2f + level * weights[i % weights.size] * 0.9f + jitter * level).coerceIn(0.2f, 1f)).setDuration(90).start()
        }
    }

    fun dismiss() {
        main.removeCallbacks(hide)
        main.removeCallbacks(ticker)
        main.removeCallbacks(wave)
        val v = root
        root = null
        if (v != null) {
            v.animate().alpha(0f).translationY(40f * density).setDuration(180).withEndAction {
                try { wm?.removeView(v) } catch (_: Exception) { }
            }.start()
        }
    }
}
