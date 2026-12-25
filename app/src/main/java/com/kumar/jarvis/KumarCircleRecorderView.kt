package com.kumar.jarvis

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Экран записи кружка: большой круг с кольцом прогресса и все кнопки внизу, без перекрытий. */
class KumarCircleRecorderView(
    ctx: Context,
    preview: View,
    private val accent: Int,
    private val onFlip: () -> Unit,
    private val onFlash: () -> Unit,
    private val onPause: () -> Unit,
    private val onCancel: () -> Unit,
    private val onSend: () -> Unit,
) : FrameLayout(ctx) {

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private var progress = 0f
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = dp(4).toFloat()
    }
    private val ringBounds = RectF()

    private val ring = object : View(ctx) {
        override fun onDraw(canvas: Canvas) {
            val half = ringPaint.strokeWidth / 2
            ringBounds.set(half, half, width - half, height - half)
            ringPaint.color = Color.argb(60, 255, 255, 255)
            canvas.drawOval(ringBounds, ringPaint)
            ringPaint.color = Color.WHITE
            canvas.drawArc(ringBounds, -90f, 360f * progress, false, ringPaint)
        }
    }

    private val timer = TextView(ctx).apply {
        setTextColor(Color.WHITE)
        textSize = 16f
        setTypeface(null, Typeface.BOLD)
        text = "0:00,0"
    }
    private val hint = TextView(ctx).apply {
        textSize = 14f
        gravity = Gravity.CENTER
        maxLines = 1
    }
    private val pauseButton = icon(R.drawable.ic_rec_pause, "Пауза") { onPause() }
    private val cancelButton = TextView(ctx).apply {
        text = "×"
        textSize = 28f
        gravity = Gravity.CENTER
        setTextColor(Color.rgb(255, 71, 88))
        contentDescription = "Удалить запись"
        background = pill(Color.argb(170, 28, 18, 26))
        setOnClickListener { onCancel() }
    }
    private val flashButton = icon(R.drawable.ic_rec_flash_off, "Вспышка") { onFlash() }
    private var locked = false
    private var review = false

    private val circleArea = object : FrameLayout(ctx) {
        // Круг всегда вписывается в свободное место: клавиатура не заставит его залезть на кнопки.
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val height = MeasureSpec.getSize(heightMeasureSpec)
            val side = (minOf(width, height) - dp(16)).coerceAtLeast(0)
            val outer = MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY)
            val inner = MeasureSpec.makeMeasureSpec((side - dp(20)).coerceAtLeast(0), MeasureSpec.EXACTLY)
            getChildAt(0).measure(inner, inner)
            getChildAt(1).measure(outer, outer)
            setMeasuredDimension(width, height)
        }
    }

    init {
        setBackgroundColor(Color.argb(238, 15, 8, 14))
        isClickable = true

        val circle = FrameLayout(ctx).apply {
            setBackgroundColor(Color.BLACK)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setOval(0, 0, view.width, view.height)
            }
            clipToOutline = true
            addView(preview, LayoutParams(-1, -1))
        }
        circleArea.addView(circle, LayoutParams(0, 0, Gravity.CENTER))
        circleArea.addView(ring, LayoutParams(0, 0, Gravity.CENTER))

        val tools = LinearLayout(ctx).apply {
            background = pill(Color.argb(175, 48, 20, 31))
            setPadding(dp(4), 0, dp(4), 0)
            addView(icon(R.drawable.ic_rec_flip, "Сменить камеру") { onFlip() }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(flashButton, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        pauseButton.background = pill(Color.argb(175, 48, 20, 31))
        val middle = FrameLayout(ctx).apply {
            addView(tools, LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL))
            addView(pauseButton, LayoutParams(dp(48), dp(48), Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = dp(8) })
        }

        val dot = View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(235, 86, 80)) } }
        val bar = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = pill(Color.argb(210, 37, 17, 26))
            setPadding(dp(16), 0, dp(8), 0)
            addView(dot, LinearLayout.LayoutParams(dp(10), dp(10)))
            addView(timer, LinearLayout.LayoutParams(dp(76), -2).apply { leftMargin = dp(10) })
            addView(hint, LinearLayout.LayoutParams(0, -1, 1f))
        }
        val send = icon(R.drawable.ic_rec_send, "Отправить кружок") { onSend() }.apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(accent) }
            setPadding(dp(17), dp(17), dp(17), dp(17))
        }
        val bottom = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(cancelButton, LinearLayout.LayoutParams(dp(52), dp(52)).apply { rightMargin = dp(8) })
            addView(bar, LinearLayout.LayoutParams(0, dp(48), 1f))
            addView(send, LinearLayout.LayoutParams(dp(60), dp(60)).apply { leftMargin = dp(8) })
        }

        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            addView(circleArea, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(middle, LinearLayout.LayoutParams(-1, dp(56)))
            addView(bottom, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
        addView(column, LayoutParams(-1, -1))
        setLocked(false)

        if (KumarTheme.animationsEnabled) {
            alpha = 0f
            animate().alpha(1f).setDuration(180).start()
            circleArea.scaleX = 0.85f
            circleArea.scaleY = 0.85f
            circleArea.animate().scaleX(1f).scaleY(1f).setDuration(260)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }
    }

    private fun pill(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(30).toFloat() }

    private fun icon(res: Int, description: String, action: () -> Unit) = ImageView(context).apply {
        setImageResource(res)
        setColorFilter(Color.WHITE)
        setPadding(dp(12), dp(12), dp(12), dp(12))
        contentDescription = description
        setOnClickListener { action() }
    }

    /** Пока палец держат, показываем подсказку жестов, после закрепления появляется «Отмена». */
    fun setLocked(value: Boolean) {
        locked = value
        hint.text = when {
            review -> "Отправить или удалить"
            value -> "Отмена"
            else -> "‹ удалить · ↑ замок"
        }
        hint.setTextColor(if (value) Color.rgb(110, 180, 240) else Color.argb(170, 255, 255, 255))
        hint.setOnClickListener(if (value) OnClickListener { onCancel() } else null)
        pauseButton.visibility = if (value && !review) View.VISIBLE else View.INVISIBLE
    }

    fun showCancelHint() {
        if (!locked) hint.text = "Отпусти, чтобы удалить"
    }

    fun setReview(value: Boolean) {
        review = value
        setLocked(locked)
    }

    fun setTime(ms: Long, maxMs: Long) {
        timer.text = "%d:%02d,%d".format(ms / 60_000, (ms / 1000) % 60, (ms % 1000) / 100)
        progress = (ms.toFloat() / maxMs).coerceIn(0f, 1f)
        ring.invalidate()
    }

    fun setPaused(value: Boolean) = pauseButton.setImageResource(if (value) R.drawable.ic_rec_play else R.drawable.ic_rec_pause)

    fun setFlash(value: Boolean) = flashButton.setImageResource(if (value) R.drawable.ic_rec_flash else R.drawable.ic_rec_flash_off)
}
