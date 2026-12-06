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

/**
 * Full-screen outgoing call surface in the Kumar Blood Glass style.
 *
 * It is plain Android views with no WebRTC dependency, so the controller can show it the moment the user
 * taps "call" (before the server or the media session exist) and dismiss it once the peer connects.
 * Everything it triggers is injected as callbacks.
 */
class KumarOutgoingCallView(
    context: Context,
    peerName: String,
    private val video: Boolean,
    private val onHangup: () -> Unit,
    private val onMic: (Boolean) -> Unit,
    private val onCamera: (Boolean) -> Unit,
    private val onSpeaker: () -> String
) : FrameLayout(context) {
    private val red = Color.rgb(225, 29, 72)
    private val glass = Color.argb(235, 33, 16, 23)
    private val dimRed = Color.rgb(41, 25, 35)
    private val textColor = Color.rgb(248, 234, 240)
    private val muted = Color.rgb(176, 146, 160)
    private val rim = Color.rgb(159, 18, 57)

    /** Choices made on this screen before the media session exists; the controller applies them afterwards. */
    var micOn = true
        private set
    var cameraOn = video
        private set

    private val ui = Handler(Looper.getMainLooper())
    private val statusView: TextView
    private var baseStatus = "ЗВОНИМ"
    private var dots = 0
    private val rings = mutableListOf<ValueAnimator>()
    private var dismissed = false

    private val dotsTask = object : Runnable {
        override fun run() {
            dots = (dots + 1) % 4
            statusView.text = baseStatus + ".".repeat(dots) + " ".repeat(3 - dots)
            ui.postDelayed(this, 450L)
        }
    }

    init {
        isClickable = true // swallow touches so nothing underneath reacts during the call
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.rgb(33, 16, 23), Color.rgb(16, 10, 13), Color.rgb(16, 10, 13))
        )

        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(34), dp(20), dp(28))
        }
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        column.addView(label(if (video) "KUMAR  •  ИСХОДЯЩИЙ ВИДЕОЗВОНОК" else "KUMAR  •  ИСХОДЯЩИЙ ВЫЗОВ", 11f, red, true))
        column.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))

        // Avatar with a soft glow and three pulsing rings.
        val avatarBox = FrameLayout(context)
        val glow = View(context).apply {
            background = GradientDrawable().apply {
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = dp(150).toFloat()
                setGradientCenter(0.5f, 0.5f)
                colors = intArrayOf(Color.argb(110, 159, 18, 57), Color.TRANSPARENT)
            }
        }
        avatarBox.addView(glow, FrameLayout.LayoutParams(dp(300), dp(300), Gravity.CENTER))
        repeat(3) { i ->
            val ring = View(context).apply {
                alpha = 0f
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(2), red)
                }
            }
            avatarBox.addView(ring, FrameLayout.LayoutParams(dp(132), dp(132), Gravity.CENTER))
            rings.add(ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 2400L
                startDelay = i * 800L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    val t = it.animatedValue as Float
                    ring.scaleX = 1f + 1.1f * t
                    ring.scaleY = 1f + 1.1f * t
                    ring.alpha = (1f - t) * 0.55f
                }
            })
        }
        val initial = peerName.trim().take(1).ifBlank { "K" }.uppercase()
        val avatar = TextView(context).apply {
            text = initial
            gravity = Gravity.CENTER
            textSize = 52f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(41, 25, 35))
                setStroke(dp(3), red)
            }
        }
        avatarBox.addView(avatar, FrameLayout.LayoutParams(dp(132), dp(132), Gravity.CENTER))
        column.addView(avatarBox, LinearLayout.LayoutParams(dp(300), dp(300)))

        column.addView(label(peerName.ifBlank { "Kumar" }, 28f, Color.WHITE, true).apply {
            maxLines = 2
        })
        statusView = label("ЗВОНИМ", 15f, muted, true)
        column.addView(statusView)
        column.addView(View(context), LinearLayout.LayoutParams(1, 0, 1.2f))

        // Round action buttons in a glass panel.
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(14), dp(10), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.argb(190, 37, 7, 16))
                cornerRadius = dp(26).toFloat()
                setStroke(dp(1), rim)
            }
        }
        val speakerCaption = caption("ЗВУК")
        val speaker = roundButton("◖))", "Маршрут звука", glass)
        speaker.setOnClickListener {
            val route = try { onSpeaker() } catch (_: Exception) { "" }
            if (route.isNotBlank()) speakerCaption.text = route.take(10).uppercase()
        }
        panel.addView(actionColumn(speaker, speakerCaption), actionLp())

        if (video) {
            val camCaption = caption("КАМЕРА")
            val cam = roundButton("▣", "Камера", glass)
            cam.setOnClickListener {
                cameraOn = !cameraOn
                cam.background = circle(if (cameraOn) glass else dimRed)
                camCaption.text = if (cameraOn) "КАМЕРА" else "КАМ ВЫКЛ"
                onCamera(cameraOn)
            }
            panel.addView(actionColumn(cam, camCaption), actionLp())
        }

        val micCaption = caption("МИК")
        val mic = roundButton("🎙", "Микрофон", glass)
        mic.setOnClickListener {
            micOn = !micOn
            mic.text = if (micOn) "🎙" else "🔇"
            mic.background = circle(if (micOn) glass else red)
            micCaption.text = if (micOn) "МИК" else "МИК ВЫКЛ"
            onMic(micOn)
        }
        panel.addView(actionColumn(mic, micCaption), actionLp())
        column.addView(panel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // Big red hang-up button.
        val hangup = TextView(context).apply {
            text = "✕"
            textSize = 28f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            contentDescription = "Отменить вызов"
            background = circle(red)
            setOnClickListener { onHangup() }
        }
        column.addView(hangup, LinearLayout.LayoutParams(dp(76), dp(76)).apply { topMargin = dp(18) })
        column.addView(caption("ОТБОЙ"))
    }

    /** "ЗВОНИМ" -> "ВЫЗОВ" -> "СОЕДИНЕНИЕ". Animated dots are appended automatically. */
    fun setPhase(text: String) {
        if (dismissed) return
        baseStatus = text.uppercase()
        dots = 0
        statusView.text = baseStatus
        statusView.setTextColor(if (baseStatus.startsWith("СОЕД")) textColor else muted)
    }

    /** Remove the screen; [animated] fades it out so the call screen underneath is revealed smoothly. */
    fun dismiss(animated: Boolean) {
        if (dismissed) return
        dismissed = true
        ui.removeCallbacks(dotsTask)
        stopRings()
        val remove = { (parent as? ViewGroup)?.removeView(this); Unit }
        if (animated && isAttachedToWindow) animate().alpha(0f).setDuration(260L).withEndAction { remove() }.start()
        else remove()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (dismissed) return
        alpha = 0f
        animate().alpha(1f).setDuration(220L).start()
        rings.forEach { it.start() }
        ui.removeCallbacks(dotsTask)
        ui.postDelayed(dotsTask, 450L)
    }

    override fun onDetachedFromWindow() {
        ui.removeCallbacks(dotsTask)
        stopRings()
        super.onDetachedFromWindow()
    }

    private fun stopRings() {
        rings.forEach { it.cancel() }
    }

    private fun circle(fill: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
        setStroke(dp(1), rim)
    }

    private fun roundButton(symbol: String, description: String, fill: Int) = TextView(context).apply {
        text = symbol
        textSize = 22f
        gravity = Gravity.CENTER
        setTextColor(textColor)
        contentDescription = description
        background = circle(fill)
    }

    private fun actionColumn(button: View, caption: View) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        addView(button, LinearLayout.LayoutParams(dp(60), dp(60)))
        addView(caption)
    }

    private fun actionLp() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)

    private fun caption(value: String) = label(value, 10f, muted, true)

    private fun label(value: String, size: Float, color: Int, bold: Boolean) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(4), dp(5), dp(4), dp(5))
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
