package com.kumar.jarvis

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Calendar

/** HUD: тонкая полупрозрачная панель поверх приложений (статус, время, заряд, последняя фраза и ответ). Касания проходят сквозь неё. */
object Hud {
    private val main = Handler(Looper.getMainLooper())
    private var box: LinearLayout? = null
    private var wm: WindowManager? = null
    private var head: TextView? = null
    private var heardV: TextView? = null
    private var ansV: TextView? = null
    private var appCtx: Context? = null
    private var label = "ГОТОВ"
    private var tint = Color.rgb(90, 225, 150)

    fun enabled(ctx: Context) = Brain.prefs(ctx).getBoolean("hud_enabled", false)

    private val tick = object : Runnable {
        override fun run() { refreshHead(); if (box != null) main.postDelayed(this, 20000) }
    }

    private fun refreshHead() {
        val c = appCtx ?: return
        val cal = Calendar.getInstance()
        val bi = try { c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) } catch (_: Exception) { null }
        val pct = bi?.let { val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val s = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100); if (l >= 0) l * 100 / s else null }
        val whisper = Brain.prefs(c).getBoolean("whisper", false)
        head?.text = "● $label" + (if (whisper) "  🤫" else "") + "   %d:%02d".format(cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE)) + (pct?.let { "   🔋$it%" } ?: "")
        head?.setTextColor(tint)
    }

    fun show(ctx: Context) {
        val app = ctx.applicationContext
        main.post {
            if (box != null || !enabled(app) || !Settings.canDrawOverlays(app)) return@post
            try {
                appCtx = app
                val dm = app.resources.displayMetrics
                val d = dm.density
                fun dp(v: Int) = (v * d).toInt()
                val b = LinearLayout(app).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(8), dp(12), dp(9))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(16).toFloat(); setColor(KumarTheme.alpha(KumarTheme.background, 170)); setStroke(dp(1), KumarTheme.alpha(KumarTheme.accent, 110))
                    }
                }
                val h = TextView(app).apply { textSize = 11f; setTypeface(Typeface.MONOSPACE, Typeface.BOLD) }
                val u = TextView(app).apply { textSize = 12f; setTextColor(Color.argb(200, 170, 185, 205)); maxLines = 1; visibility = View.GONE; setTypeface(null, Typeface.ITALIC) }
                val a = TextView(app).apply { textSize = 12.5f; setTextColor(Color.argb(235, 255, 255, 255)); maxLines = 3; visibility = View.GONE }
                b.addView(h); b.addView(u); b.addView(a)
                val lp = WindowManager.LayoutParams(
                    (dm.widthPixels * 0.62f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT
                )
                lp.gravity = Gravity.TOP or Gravity.START
                lp.x = dp(8); lp.y = dp(36)
                val w = app.getSystemService(WindowManager::class.java)
                w.addView(b, lp)
                wm = w; box = b; head = h; heardV = u; ansV = a
                refreshHead()
                main.removeCallbacks(tick); main.postDelayed(tick, 20000)
            } catch (e: Exception) { Bus.log("HUD: ${e.message}"); box = null }
        }
    }

    fun hide() = main.post {
        main.removeCallbacks(tick)
        val v = box; box = null
        if (v != null) try { wm?.removeView(v) } catch (_: Exception) { }
    }

    fun state(text: String, color: Int = Color.rgb(90, 225, 150)) = main.post { label = text; tint = color; refreshHead() }

    fun heard(text: String) = main.post {
        heardV?.text = if (text.isBlank()) "" else "«" + text.take(120) + "»"
        heardV?.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
    }

    fun answer(text: String) = main.post {
        ansV?.text = text.take(240)
        ansV?.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
    }
}
