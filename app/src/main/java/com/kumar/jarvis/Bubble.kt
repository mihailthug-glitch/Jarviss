package com.kumar.jarvis

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Плавающая кнопка 🎙 с состояниями и анимацией:
 * серая — выключена, зелёная дышит — ждёт слово «Кумар», голубая пульсирует — слушает,
 * жёлтая вращается — думает, зелёные волны — говорит, красная — ошибка.
 * Нажатие: если выключена — слушать, если включена — отмена.
 */
object Bubble {
    enum class State { IDLE, ARMED, LISTENING, THINKING, SPEAKING, ERROR }

    private val main = Handler(Looper.getMainLooper())
    private var container: FrameLayout? = null
    private var core: TextView? = null
    private var ring: View? = null
    private var wm: WindowManager? = null
    private var state = State.IDLE
    private val anims = ArrayList<android.animation.Animator>()
    private var density = 1f

    private fun tint(s: State) = when (s) {
        State.IDLE -> Color.rgb(120, 130, 146)
        State.ARMED -> Color.rgb(80, 220, 140)
        State.LISTENING -> Color.rgb(111, 226, 244)
        State.THINKING -> Color.rgb(255, 190, 70)
        State.SPEAKING -> Color.rgb(90, 225, 150)
        State.ERROR -> Color.rgb(255, 100, 100)
    }

    private fun icon(s: State) = when (s) {
        State.THINKING -> "⚙"
        State.SPEAKING -> "🔊"
        State.ERROR -> "⚠"
        else -> "🎙"
    }

    fun show(ctx: Context) {
        val app = ctx.applicationContext
        main.post {
            if (container != null || !Settings.canDrawOverlays(app)) return@post
            try {
                val dm = app.resources.displayMetrics
                density = dm.density
                fun dp(v: Int) = (v * density).toInt()
                val full = dp(78)
                val coreSize = dp(50)
                val margin = dp(4)
                val slop = 10 * density
                val box = FrameLayout(app)
                val r = View(app).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.TRANSPARENT); setStroke(dp(3), Color.WHITE) }
                    alpha = 0f
                }
                val c = TextView(app).apply {
                    textSize = 22f
                    gravity = Gravity.CENTER
                }
                box.addView(r, FrameLayout.LayoutParams(coreSize, coreSize, Gravity.CENTER))
                box.addView(c, FrameLayout.LayoutParams(coreSize, coreSize, Gravity.CENTER))
                val lp = WindowManager.LayoutParams(
                    full, full,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT
                )
                lp.gravity = Gravity.TOP or Gravity.START
                lp.x = dm.widthPixels - full - margin
                lp.y = dm.heightPixels / 2
                val w = app.getSystemService(WindowManager::class.java)
                var downX = 0f
                var downY = 0f
                var startX = 0
                var startY = 0
                var dragged = false
                box.setOnTouchListener { v, e ->
                    when (e.action) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; dragged = false; true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = e.rawX - downX
                            val dy = e.rawY - downY
                            if (dragged || Math.abs(dx) > slop || Math.abs(dy) > slop) {
                                dragged = true
                                lp.x = (startX + dx).toInt().coerceIn(0, dm.widthPixels - full)
                                lp.y = (startY + dy).toInt().coerceIn(0, dm.heightPixels - full)
                                try { w.updateViewLayout(v, lp) } catch (_: Exception) { }
                            }
                            true
                        }
                        MotionEvent.ACTION_UP -> {
                            if (!dragged) onTap(app)
                            true
                        }
                        else -> false
                    }
                }
                w.addView(box, lp)
                wm = w
                container = box
                core = c
                ring = r
                apply()
            } catch (e: Exception) {
                Bus.log("Плавающая кнопка: ${e.message}")
            }
        }
    }

    private fun onTap(app: Context) {
        val action = if (state == State.IDLE || state == State.ARMED || state == State.ERROR) JarvisService.ACTION_LISTEN else JarvisService.ACTION_CANCEL
        try {
            app.startService(Intent(app, JarvisService::class.java).setAction(action))
        } catch (ex: Exception) {
            Bus.log("Кнопка: ${ex.message}")
        }
    }

    fun setState(s: State) {
        main.post {
            if (state == s && container != null) return@post
            state = s
            apply()
            if (s == State.ERROR) main.postDelayed({ if (state == State.ERROR) { state = State.IDLE; apply() } }, 1500L)
        }
    }

    /** Уровень голоса 0..1: кнопка «дышит» в такт речи. */
    fun rms(level: Float) {
        main.post {
            if (state != State.LISTENING) return@post
            val k = 1f + 0.28f * level
            core?.animate()?.scaleX(k)?.scaleY(k)?.setDuration(90)?.start()
        }
    }

    private fun apply() {
        val c = core ?: return
        val r = ring ?: return
        anims.forEach { it.cancel() }
        anims.clear()
        val t = tint(state)
        fun dp(v: Int) = (v * density).toInt()
        c.text = icon(state)
        c.rotation = 0f
        c.scaleX = 1f; c.scaleY = 1f; c.translationX = 0f
        c.alpha = if (state == State.IDLE) 0.8f else 1f
        c.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.rgb(20, 27, 40))
            setStroke(dp(2), t)
        }
        (r.background as? GradientDrawable)?.setStroke(dp(3), t)
        r.alpha = 0f; r.scaleX = 1f; r.scaleY = 1f

        fun pulse(durationMs: Long, to: Float, startAlpha: Float) {
            val a = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = durationMs
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    val f = it.animatedValue as Float
                    val s = 1f + (to - 1f) * f
                    r.scaleX = s; r.scaleY = s
                    r.alpha = startAlpha * (1f - f)
                }
            }
            a.start(); anims.add(a)
        }
        when (state) {
            State.IDLE -> {}
            State.ARMED -> pulse(2400, 1.35f, 0.35f)
            State.LISTENING -> pulse(900, 1.5f, 0.7f)
            State.SPEAKING -> pulse(700, 1.45f, 0.6f)
            State.THINKING -> {
                val a = ObjectAnimator.ofFloat(c, View.ROTATION, 0f, 360f).apply {
                    duration = 1100; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
                }
                a.start(); anims.add(a)
            }
            State.ERROR -> {
                val a = ObjectAnimator.ofFloat(c, View.TRANSLATION_X, 0f, -8f * density, 8f * density, -6f * density, 6f * density, 0f).apply { duration = 450 }
                a.start(); anims.add(a)
            }
        }
    }

    fun hide() {
        main.post {
            anims.forEach { it.cancel() }
            anims.clear()
            val v = container
            container = null; core = null; ring = null
            if (v != null) try { wm?.removeView(v) } catch (_: Exception) { }
        }
    }
}
