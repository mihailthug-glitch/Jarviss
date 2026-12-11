package com.kumar.jarvis

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.os.Handler
import android.os.Looper
import kotlin.random.Random

/** Subtle, slow top-to-bottom snowfall. Positions are normalized and motion is time-based. */
class ChristmasSnowView(context: Context) : View(context) {
    private data class Flake(
        var x: Float,
        var y: Float,
        var radiusDp: Float,
        var speedDpPerSecond: Float,
        var alpha: Int,
        var sway: Float
    )

    private val flakes = MutableList(22) {
        Flake(
            Random.nextFloat(), Random.nextFloat(),
            0.65f + Random.nextFloat() * 0.85f,
            22f + Random.nextFloat() * 20f,
            24 + Random.nextInt(43),
            -0.0007f + Random.nextFloat() * 0.0014f
        )
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handler = Handler(Looper.getMainLooper())
    private var active = false
    private var lastFrameNs = 0L

    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            val now = System.nanoTime()
            val dt = if (lastFrameNs == 0L) 0f else ((now - lastFrameNs) / 1_000_000_000f).coerceIn(0f, 0.06f)
            lastFrameNs = now
            val h = height.coerceAtLeast(1).toFloat()
            val density = resources.displayMetrics.density
            flakes.forEach { flake ->
                // 22–42 dp/s means a gentle fall lasting many seconds on a phone screen.
                flake.y += (flake.speedDpPerSecond * density * dt) / h
                flake.x += flake.sway * dt
                if (flake.y > 1.015f) {
                    flake.y = -0.015f
                    flake.x = Random.nextFloat()
                }
                if (flake.x < -0.02f) flake.x = 1.02f
                if (flake.x > 1.02f) flake.x = -0.02f
            }
            invalidate()
            handler.postDelayed(this, 32L)
        }
    }

    init {
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setLayerType(View.LAYER_TYPE_HARDWARE, null)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val density = resources.displayMetrics.density
        flakes.forEach { flake ->
            paint.color = Color.WHITE
            paint.alpha = flake.alpha
            canvas.drawCircle(flake.x * w, flake.y * h, flake.radiusDp * density, paint)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        active = true
        lastFrameNs = 0L
        handler.post(tick)
    }

    override fun onDetachedFromWindow() {
        active = false
        lastFrameNs = 0L
        handler.removeCallbacks(tick)
        super.onDetachedFromWindow()
    }
}
