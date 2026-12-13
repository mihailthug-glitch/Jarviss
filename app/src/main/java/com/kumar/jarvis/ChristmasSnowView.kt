package com.kumar.jarvis

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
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


/** Small symmetrical tree with softly twinkling garland bulbs. */
class ChristmasTreeIconView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var phase = 0f
    private var animator: android.animation.ValueAnimator? = null
    private fun dp(v: Float) = v * resources.displayMetrics.density

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val save = canvas.save()
        canvas.scale(width / dp(25f), height / dp(29f))
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(245, 196, 81)
        val star = Path().apply {
            moveTo(12.5f, 0.8f); lineTo(13.7f, 4.1f); lineTo(17.2f, 4.2f)
            lineTo(14.4f, 6.2f); lineTo(15.5f, 9.5f); lineTo(12.5f, 7.5f)
            lineTo(9.5f, 9.5f); lineTo(10.6f, 6.2f); lineTo(7.8f, 4.2f)
            lineTo(11.3f, 4.1f); close()
        }
        canvas.drawPath(star, paint)
        paint.color = Color.rgb(24, 125, 76)
        listOf(
            floatArrayOf(12.5f, 6f, 4f, 14f, 21f),
            floatArrayOf(12.5f, 10f, 2f, 19f, 23f),
            floatArrayOf(12.5f, 14f, 0f, 24f, 25f)
        ).forEach { t ->
            canvas.drawPath(Path().apply {
                moveTo(t[0], t[1]); lineTo(t[2], t[3]); lineTo(t[4], t[3]); close()
            }, paint)
        }
        paint.color = Color.rgb(116, 70, 42)
        canvas.drawRect(11.1f, 23.2f, 13.9f, 28f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 0.85f
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = Color.rgb(248, 211, 105)
        canvas.drawPath(Path().apply { moveTo(7.1f, 13f); cubicTo(10f, 15f, 15f, 15f, 18f, 17f) }, paint)
        canvas.drawPath(Path().apply { moveTo(4.9f, 19f); cubicTo(9f, 21f, 16f, 21f, 20.1f, 22f) }, paint)
        paint.style = Paint.Style.FILL
        val bulbs = arrayOf(
            floatArrayOf(8f, 13.8f), floatArrayOf(13.2f, 14.6f), floatArrayOf(17.2f, 16.8f),
            floatArrayOf(6.5f, 19.3f), floatArrayOf(12.4f, 20.7f), floatArrayOf(18.5f, 21.7f)
        )
        bulbs.forEachIndexed { index, p ->
            val glow = (0.62f + 0.38f * kotlin.math.sin(phase + index * Math.PI.toFloat() / 3f)).coerceIn(0.25f, 1f)
            paint.color = when (index % 3) {
                0 -> Color.rgb(255, 90, 110)
                1 -> Color.rgb(100, 205, 255)
                else -> Color.rgb(255, 220, 95)
            }
            paint.alpha = (100 + 155 * glow).toInt()
            canvas.drawCircle(p[0], p[1], 1.05f, paint)
        }
        canvas.restoreToCount(save)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animator = android.animation.ValueAnimator.ofFloat(0f, (Math.PI * 2).toFloat()).apply {
            duration = 2400L
            repeatCount = android.animation.ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }
}

/** Santa cap worn at an angle on the upper-left edge of an avatar. Drawn on a 100 x 80 grid. */
class SantaHatView(context: Context) : View(context) {
    private fun fill(c: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c }
    private val red = fill(Color.rgb(215, 25, 63))
    private val shade = fill(Color.rgb(169, 15, 48))
    private val white = fill(Color.WHITE)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(48, 0, 0, 0); style = Paint.Style.STROKE; strokeWidth = 2f
    }
    private val cap = Path().apply {
        moveTo(14f, 62f)
        cubicTo(16f, 34f, 34f, 12f, 56f, 10f)
        cubicTo(74f, 8f, 88f, 18f, 92f, 40f)
        cubicTo(84f, 34f, 76f, 32f, 70f, 34f)
        cubicTo(78f, 44f, 82f, 52f, 84f, 62f)
        close()
    }
    private val fold = Path().apply {
        moveTo(56f, 10f)
        cubicTo(74f, 8f, 88f, 18f, 92f, 40f)
        cubicTo(84f, 34f, 76f, 32f, 70f, 34f)
        cubicTo(68f, 24f, 64f, 16f, 56f, 10f)
        close()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        canvas.save()
        canvas.rotate(-14f, width / 2f, height / 2f)
        canvas.scale(width / 100f, height / 80f)
        canvas.drawPath(cap, red)
        canvas.drawPath(fold, shade)
        canvas.drawRoundRect(8f, 56f, 90f, 76f, 10f, 10f, white)
        canvas.drawRoundRect(8f, 56f, 90f, 76f, 10f, 10f, outline)
        canvas.drawCircle(90f, 42f, 10f, white)
        canvas.drawCircle(90f, 42f, 10f, outline)
        canvas.restore()
    }
}
