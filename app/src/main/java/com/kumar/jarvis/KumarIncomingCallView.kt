package com.kumar.jarvis

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Full-screen incoming call in the Kumar Blood Glass style with big Answer / Decline buttons. */
class KumarIncomingCallView(
    context: Context,
    peerName: String,
    video: Boolean,
    private val onAccept: () -> Unit,
    private val onDecline: () -> Unit
) : FrameLayout(context) {
    private val red = Color.rgb(225, 29, 72)
    private val green = Color.rgb(36, 176, 88)
    private val textColor = Color.rgb(248, 234, 240)
    private val muted = Color.rgb(176, 146, 160)
    private val ui = Handler(Looper.getMainLooper())
    private val status: TextView
    private val rings = mutableListOf<ValueAnimator>()
    private var dots = 0
    private var dismissed = false

    private val dotsTask = object : Runnable {
        override fun run() {
            dots = (dots + 1) % 4
            status.text = "ЗВОНИТ" + ".".repeat(dots) + " ".repeat(3 - dots)
            ui.postDelayed(this, 450L)
        }
    }

    init {
        isClickable = true
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.rgb(33, 16, 23), Color.rgb(16, 10, 13), Color.rgb(16, 10, 13)))
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(40), dp(20), dp(44))
        }
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        column.addView(label(if (video) "KUMAR  •  ВХОДЯЩИЙ ВИДЕОЗВОНОК" else "KUMAR  •  ВХОДЯЩИЙ ЗВОНОК", 11f, red))
        column.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))

        val box = FrameLayout(context)
        box.addView(View(context).apply {
            background = GradientDrawable().apply {
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = dp(150).toFloat()
                setGradientCenter(0.5f, 0.5f)
                colors = intArrayOf(Color.argb(110, 159, 18, 57), Color.TRANSPARENT)
            }
        }, FrameLayout.LayoutParams(dp(300), dp(300), Gravity.CENTER))
        repeat(3) { i ->
            val ring = View(context).apply {
                alpha = 0f
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.TRANSPARENT); setStroke(dp(2), red) }
            }
            box.addView(ring, FrameLayout.LayoutParams(dp(132), dp(132), Gravity.CENTER))
            rings.add(ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 2400L; startDelay = i * 800L; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
                addUpdateListener {
                    val t = it.animatedValue as Float
                    ring.scaleX = 1f + 1.1f * t; ring.scaleY = 1f + 1.1f * t; ring.alpha = (1f - t) * 0.55f
                }
            })
        }
        box.addView(TextView(context).apply {
            text = peerName.trim().take(1).ifBlank { "K" }.uppercase()
            gravity = Gravity.CENTER; textSize = 52f; typeface = Typeface.DEFAULT_BOLD; setTextColor(textColor)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(41, 25, 35)); setStroke(dp(3), red) }
        }, FrameLayout.LayoutParams(dp(132), dp(132), Gravity.CENTER))
        column.addView(box, LinearLayout.LayoutParams(dp(300), dp(300)))
        column.addView(label(peerName.ifBlank { "Kumar" }, 28f, Color.WHITE).apply { maxLines = 2 })
        status = label("ЗВОНИТ", 15f, muted)
        column.addView(status)
        column.addView(View(context), LinearLayout.LayoutParams(1, 0, 1.4f))

        val buttons = LinearLayout(context).apply { gravity = Gravity.CENTER }
        buttons.addView(actionButton("✕", "ОТКЛОНИТЬ", red) { if (!dismissed) onDecline() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        buttons.addView(actionButton(if (video) "▣" else "✆", "ОТВЕТИТЬ", green) { if (!dismissed) onAccept() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        column.addView(buttons, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    fun dismiss() {
        if (dismissed) return
        dismissed = true
        ui.removeCallbacks(dotsTask)
        rings.forEach { it.cancel() }
        (parent as? ViewGroup)?.removeView(this)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (dismissed) return
        rings.forEach { it.start() }
        ui.removeCallbacks(dotsTask)
        ui.postDelayed(dotsTask, 450L)
    }

    override fun onDetachedFromWindow() {
        ui.removeCallbacks(dotsTask)
        rings.forEach { it.cancel() }
        super.onDetachedFromWindow()
    }

    private fun actionButton(symbol: String, caption: String, color: Int, click: () -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        addView(TextView(context).apply {
            text = symbol; textSize = 30f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE); contentDescription = caption
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
            setOnClickListener { click() }
        }, LinearLayout.LayoutParams(dp(78), dp(78)))
        addView(label(caption, 11f, muted))
    }

    private fun label(value: String, size: Float, color: Int) = TextView(context).apply {
        text = value; textSize = size; setTextColor(color); gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD; setPadding(dp(4), dp(6), dp(4), dp(6))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
