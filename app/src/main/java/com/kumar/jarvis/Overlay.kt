package com.kumar.jarvis

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** Всплывающее окно поверх всех приложений в стиле Jarviss. Без разрешения «Поверх других окон» показывает Toast. */
object Overlay {
    private val main = Handler(Looper.getMainLooper())
    private var view: View? = null
    private var wm: WindowManager? = null
    private val hide = Runnable { remove() }

    fun enabled(ctx: Context) = Brain.prefs(ctx).getBoolean("overlay_enabled", true)

    fun show(ctx: Context, title: String, body: String, ms: Long = 4000L) {
        val app = ctx.applicationContext
        if (!enabled(app) || body.isBlank()) return
        main.post {
            if (!Settings.canDrawOverlays(app)) {
                Toast.makeText(app, "$title: $body", Toast.LENGTH_SHORT).show()
                return@post
            }
            try {
                remove()
                val dm = app.resources.displayMetrics
                val d = dm.density
                fun dp(v: Int) = (v * d).toInt()
                val card = LinearLayout(app).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(12), dp(16), dp(14))
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        intArrayOf(Color.rgb(20, 27, 40), Color.rgb(29, 39, 57))
                    ).apply {
                        cornerRadius = dp(18).toFloat()
                        setStroke(dp(1), Color.rgb(111, 226, 244))
                    }
                    alpha = 0f
                }
                card.addView(TextView(app).apply {
                    text = "◆ " + title.uppercase()
                    textSize = 11f
                    setTextColor(Color.rgb(111, 226, 244))
                    setTypeface(null, Typeface.BOLD)
                })
                card.addView(TextView(app).apply {
                    text = body
                    textSize = 15f
                    setTextColor(Color.WHITE)
                    maxLines = 6
                    setPadding(0, dp(4), 0, 0)
                })
                card.setOnClickListener { remove() }
                val lp = WindowManager.LayoutParams(
                    dm.widthPixels - dp(24),
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT
                )
                lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                lp.y = dp(40)
                val w = app.getSystemService(WindowManager::class.java)
                w.addView(card, lp)
                wm = w
                view = card
                card.animate().alpha(1f).setDuration(150).start()
                main.postDelayed(hide, ms)
            } catch (e: Exception) {
                Toast.makeText(app, "$title: $body", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun remove() {
        main.removeCallbacks(hide)
        val v = view
        view = null
        if (v != null) {
            try { wm?.removeView(v) } catch (_: Exception) { }
        }
    }
}
