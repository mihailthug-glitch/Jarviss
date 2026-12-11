package com.kumar.jarvis

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.os.Handler
import android.os.Looper
import kotlin.random.Random

/** Lightweight decorative snowfall. It never intercepts touches and pauses off-screen. */
class ChristmasSnowView(context: Context) : View(context) {
    private data class Flake(var x: Float, var y: Float, var radius: Float, var speed: Float, var drift: Float, var alpha: Int)
    private val flakes = MutableList(34) {
        Flake(Random.nextFloat(), Random.nextFloat(), 0.8f + Random.nextFloat() * 1.4f,
            0.10f + Random.nextFloat() * 0.22f, -0.07f + Random.nextFloat() * 0.14f,
            38 + Random.nextInt(65))
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handler = Handler(Looper.getMainLooper())
    private var active = false
    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            val h = height.coerceAtLeast(1).toFloat()
            val w = width.coerceAtLeast(1).toFloat()
            flakes.forEach {
                it.y += it.speed * resources.displayMetrics.density
                it.x += it.drift * 0.00045f
                if (it.y > 1.03f) { it.y = -0.03f; it.x = Random.nextFloat() }
                if (it.x < -0.03f) it.x = 1.03f
                if (it.x > 1.03f) it.x = -0.03f
            }
            invalidate()
            handler.postDelayed(this, 48L)
        }
    }
    init { isClickable = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        flakes.forEach {
            paint.color = android.graphics.Color.WHITE
            paint.alpha = it.alpha
            canvas.drawCircle(it.x * w, it.y * h, it.radius * resources.displayMetrics.density, paint)
        }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); active = true; handler.post(tick) }
    override fun onDetachedFromWindow() { active = false; handler.removeCallbacks(tick); super.onDetachedFromWindow() }
}
