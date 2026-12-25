package com.kumar.jarvis

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.abs

/** Lightweight animated waveform used by in-progress and sent voice notes. */
class KumarWaveformView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val heights = FloatArray(42) { i ->
        val wave = (sin(i * 0.79) * 0.5 + 0.5).toFloat()
        0.18f + wave * 0.72f
    }
    private var amplitude = 0f
    private var progress = 0f
    private var livePhase = 0f
    private var accent = KumarTheme.accent
    private var secondary = KumarTheme.muted

    fun colors(active: Int, inactive: Int) {
        accent = active
        secondary = inactive
        invalidate()
    }

    fun setAmplitude(value: Float) {
        amplitude = value.coerceIn(0f, 1f)
        livePhase += 0.72f
        invalidate()
    }

    fun setProgress(value: Float) {
        progress = value.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val gap = 2.2f * density
        val barWidth = max(1.5f * density, (width - gap * (heights.size - 1)) / heights.size)
        val center = height / 2f
        val maxHeight = height * 0.88f
        heights.forEachIndexed { index, base ->
            val live = if (amplitude > 0f) {
                amplitude * (0.12f + abs(sin(livePhase + index * 0.71f)) * 0.62f)
            } else 0f
            val h = (maxHeight * (base * 0.72f + live)).coerceAtMost(maxHeight).coerceAtLeast(3f * density)
            val left = index * (barWidth + gap)
            paint.color = if (index.toFloat() / heights.size <= progress) accent else secondary
            paint.alpha = if (index.toFloat() / heights.size <= progress) 245 else 150
            val rect = RectF(left, center - h / 2f, left + barWidth, center + h / 2f)
            canvas.drawRoundRect(rect, barWidth, barWidth, paint)
        }
    }
}
