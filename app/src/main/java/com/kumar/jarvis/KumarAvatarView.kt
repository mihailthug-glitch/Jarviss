package com.kumar.jarvis

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lightweight, locally-rendered Kumar identity.
 * No network images, video, or extra libraries are required.
 */
class KumarAvatarView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = value * density

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = RectF()
    private var phase = 0f
    private var animator: ValueAnimator? = null

    init {
        contentDescription = "Анимированный аватар Кумара"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        isFocusable = false
    }

    private fun startAnimation() {
        if (animator != null || !KumarTheme.animationsEnabled || !isShown || windowVisibility != VISIBLE || !isAttachedToWindow ||
            context.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2800L
            repeatCount = 3
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                val next = it.animatedValue as Float
                if (kotlin.math.abs(next - phase) >= 0.025f) { phase = next; invalidate() }
            }
            start()
        }
    }

    private fun stopAnimation() {
        animator?.cancel()
        animator = null
        phase = 0f
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startAnimation()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) startAnimation() else stopAnimation()
    }

    override fun onDetachedFromWindow() {
        stopAnimation()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val unit = minOf(width, height).toFloat()
        if (unit <= 0f) return
        val scale = unit / dp(156f)
        val breath = if (KumarTheme.animationsEnabled) phase else 0.35f
        val pulse = 1f + 0.025f * sin(breath * Math.PI * 2.0).toFloat()
        val radius = dp(48f) * scale * pulse

        // Soft ambient glow.
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(
            cx, cy, dp(73f) * scale,
            intArrayOf(0x55FF2447, 0x22B5122B, 0x00101018),
            floatArrayOf(0f, 0.58f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, dp(73f) * scale, paint)
        paint.shader = null

        // Two orbital rings give the avatar a deliberate, finished silhouette.
        canvas.save()
        canvas.rotate(-24f + breath * 22f, cx, cy)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1.25f) * scale
        paint.color = 0x77FF5368
        bounds.set(cx - dp(65f) * scale, cy - dp(25f) * scale,
            cx + dp(65f) * scale, cy + dp(25f) * scale)
        canvas.drawOval(bounds, paint)
        paint.color = 0x338FA6C8
        bounds.inset(dp(7f) * scale, dp(-7f) * scale)
        canvas.drawOval(bounds, paint)
        paint.style = Paint.Style.FILL
        val orbitAngle = breath * Math.PI * 2.0
        canvas.drawCircle(
            cx + cos(orbitAngle).toFloat() * dp(65f) * scale,
            cy + sin(orbitAngle).toFloat() * dp(25f) * scale,
            dp(3f) * scale, paint.apply { color = 0xFFFF7180.toInt() }
        )
        canvas.restore()

        // Main dark glass sphere with a red illuminated core.
        paint.shader = RadialGradient(
            cx - radius * 0.28f, cy - radius * 0.34f, radius * 1.65f,
            intArrayOf(0xFF4A1723.toInt(), 0xFF21131D.toInt(), 0xFF090A11.toInt()),
            floatArrayOf(0f, 0.48f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, paint)
        paint.shader = null

        // Thin glossy rim and lower reflection.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1.5f) * scale
        paint.color = 0xAAFF5368.toInt()
        canvas.drawCircle(cx, cy, radius, paint)
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(
            cx, cy + radius * 0.78f, radius * 0.9f,
            intArrayOf(0x55FF304D, 0x00FF304D),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius * 0.98f, paint)
        paint.shader = null

        // Minimal expressive face: luminous eyes and a calm voice-line smile.
        val eyeY = cy - radius * 0.12f
        val eyeOffset = radius * 0.34f
        val eyeGlow = 0.72f + 0.28f * pulse
        paint.color = 0xFFFF7182.toInt()
        paint.alpha = (255 * eyeGlow).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx - eyeOffset, eyeY, dp(3.2f) * scale, paint)
        canvas.drawCircle(cx + eyeOffset, eyeY, dp(3.2f) * scale, paint)
        paint.alpha = 255
        paint.color = 0xFFFF9AA6.toInt()
        canvas.drawCircle(cx - eyeOffset, eyeY, dp(1.1f) * scale, paint)
        canvas.drawCircle(cx + eyeOffset, eyeY, dp(1.1f) * scale, paint)

        val smile = Path().apply {
            moveTo(cx - radius * 0.25f, cy + radius * 0.22f)
            quadTo(cx, cy + radius * 0.42f, cx + radius * 0.25f, cy + radius * 0.22f)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = dp(2.2f) * scale
        paint.color = 0xFFFF5368.toInt()
        canvas.drawPath(smile, paint)
        paint.style = Paint.Style.FILL
    }
}
