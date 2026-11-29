package com.kumar.jarvis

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
import android.widget.TextView

/** Плавающая кнопка 🎙 поверх экрана: нажал — Кумар слушает одну команду. Можно перетаскивать. */
object Bubble {
    private val main = Handler(Looper.getMainLooper())
    private var view: View? = null
    private var wm: WindowManager? = null

    fun show(ctx: Context) {
        val app = ctx.applicationContext
        main.post {
            if (view != null || !Settings.canDrawOverlays(app)) return@post
            try {
                val dm = app.resources.displayMetrics
                val size = (52 * dm.density).toInt()
                val margin = (8 * dm.density).toInt()
                val slop = 10 * dm.density
                val b = TextView(app).apply {
                    text = "🎙"
                    textSize = 22f
                    gravity = Gravity.CENTER
                    alpha = 0.9f
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.rgb(20, 27, 40))
                        setStroke((2 * dm.density).toInt(), Color.rgb(111, 226, 244))
                    }
                }
                val lp = WindowManager.LayoutParams(
                    size, size,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT
                )
                lp.gravity = Gravity.TOP or Gravity.START
                lp.x = dm.widthPixels - size - margin
                lp.y = dm.heightPixels / 2
                val w = app.getSystemService(WindowManager::class.java)
                var downX = 0f
                var downY = 0f
                var startX = 0
                var startY = 0
                var dragged = false
                b.setOnTouchListener { v, e ->
                    when (e.action) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = e.rawX; downY = e.rawY
                            startX = lp.x; startY = lp.y
                            dragged = false
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = e.rawX - downX
                            val dy = e.rawY - downY
                            if (dragged || Math.abs(dx) > slop || Math.abs(dy) > slop) {
                                dragged = true
                                lp.x = (startX + dx).toInt().coerceIn(0, dm.widthPixels - size)
                                lp.y = (startY + dy).toInt().coerceIn(0, dm.heightPixels - size)
                                try { w.updateViewLayout(v, lp) } catch (_: Exception) { }
                            }
                            true
                        }
                        MotionEvent.ACTION_UP -> {
                            if (!dragged) {
                                try {
                                    app.startService(Intent(app, JarvisService::class.java).setAction(JarvisService.ACTION_LISTEN))
                                } catch (ex: Exception) {
                                    Bus.log("Кнопка: ${ex.message}")
                                }
                            }
                            true
                        }
                        else -> false
                    }
                }
                w.addView(b, lp)
                wm = w
                view = b
            } catch (e: Exception) {
                Bus.log("Плавающая кнопка: ${e.message}")
            }
        }
    }

    fun hide() {
        main.post {
            val v = view
            view = null
            if (v != null) try { wm?.removeView(v) } catch (_: Exception) { }
        }
    }
}
