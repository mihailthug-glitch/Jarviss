package com.kumar.jarvis

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

/** Full-screen Blood Glass call surface. All media/session work is injected by the call controller. */
class KumarCallScreen(
    context: Context,
    private val eglContext: EglBase.Context,
    private val onMic: (Boolean) -> Unit,
    private val onCamera: (Boolean) -> Unit,
    private val onSwitchCamera: () -> Unit,
    private val onAddParticipant: () -> Unit,
    private val onAudioRoute: () -> String,
    private val onVideoQuality: () -> String,
    private val onAdaptiveVideo: () -> Boolean,
    private val onDiagnostics: () -> String,
    private val onHangup: () -> Unit,
    private val groupCall: Boolean = false
) : FrameLayout(context) {
    private val red = KumarTheme.accent
    private val glass = KumarTheme.alpha(KumarTheme.surface, 235)
    private val textColor = KumarTheme.text
    private val muted = KumarTheme.muted
    private val remoteRenderer = SurfaceViewRenderer(context)
    private val participantGrid = KumarCallParticipantGrid(context, eglContext)
    private val participantTracks = linkedMapOf<Int, Pair<String, VideoTrack?>>()
    private val localRenderer = SurfaceViewRenderer(context)
    // SurfaceView must not carry its own background (it is drawn over the video), so the
    // rounded border of the local picture-in-picture lives on this frame.
    private val localFrame = FrameLayout(context)
    private lateinit var topOverlay: View
    private lateinit var bottomOverlay: View
    private var compactMode = false
    private lateinit var remotePlaceholder: TextView
    private val micButton: TextView
    private val cameraButton: TextView
    private val switchCameraButton: TextView
    private lateinit var audioButton: TextView
    private lateinit var qualityButton: TextView
    private lateinit var adaptiveButton: TextView
    private val status: TextView
    private val diagnostics: TextView
    private val timerHandler = Handler(Looper.getMainLooper())
    private val diagnosticsTask = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) return
            val snapshot = onDiagnostics()
            diagnostics.text = snapshot
            diagnostics.contentDescription = snapshot
            diagnostics.setTextColor(
                when {
                    snapshot.contains("ХОРОШАЯ") -> Color.rgb(115, 235, 166)
                    snapshot.contains("СРЕДНЯЯ") -> Color.rgb(255, 194, 92)
                    snapshot.contains("СЛАБАЯ") -> Color.rgb(255, 92, 112)
                    else -> muted
                }
            )
            timerHandler.postDelayed(this, 2000L)
        }
    }
    private var connectedAt = 0L
    private var callIsConnected = false
    private val callTimer = object : Runnable {
        override fun run() {
            if (!callIsConnected || connectedAt == 0L) return
            val elapsed = ((SystemClock.elapsedRealtime() - connectedAt) / 1000L).coerceAtLeast(0L)
            val minutes = elapsed / 60L
            val seconds = elapsed % 60L
            status.text = "РАЗГОВОР • %02d:%02d".format(minutes, seconds)
            timerHandler.postDelayed(this, 1000L)
        }
    }
    private var micOn = true
    private var cameraOn = false
    private var remoteTrack: VideoTrack? = null
    private var localTrack: VideoTrack? = null

    init {
        setBackgroundColor(KumarTheme.background)
        remoteRenderer.init(eglContext, object : RendererCommon.RendererEvents {
            override fun onFirstFrameRendered() { post { remotePlaceholder.visibility = View.GONE } }
            override fun onFrameResolutionChanged(videoWidth: Int, videoHeight: Int, rotation: Int) {
                post { remotePlaceholder.visibility = View.GONE }
            }
        })
        remoteRenderer.setEnableHardwareScaler(true)
        remoteRenderer.setScalingType(org.webrtc.RendererCommon.ScalingType.SCALE_ASPECT_FILL)
        remoteRenderer.setZOrderMediaOverlay(false)
        remoteRenderer.setMirror(false)
        addView(remoteRenderer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        participantGrid.visibility = View.GONE
        addView(participantGrid, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val scrim = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(KumarTheme.alpha(KumarTheme.background, 190), Color.TRANSPARENT, KumarTheme.alpha(KumarTheme.background, 210))
            )
        }
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        remotePlaceholder = label("ЖДЁМ ВИДЕО СОБЕСЕДНИКА\n(его камера выключена или ещё подключается)", 13f, muted, true)
        addView(remotePlaceholder, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        val top = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(18), dp(18), dp(12))
            background = shape(glass, dp(22), KumarTheme.primary)
        }
        top.addView(label("KUMAR // SECURE CALL", 11f, red, true))
        status = label("СОЕДИНЕНИЕ...", 13f, textColor, true)
        top.addView(status)
        diagnostics = label("СЕТЬ • СБОР ДАННЫХ", 9f, muted, false).apply { maxLines = 2 }
        top.addView(diagnostics)
        val topLp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
            setMargins(dp(16), dp(20), dp(16), 0)
        }
        topOverlay = top
        addView(topOverlay, topLp)

        localRenderer.init(eglContext, null)
        localRenderer.setEnableHardwareScaler(true)
        localRenderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
        // Both renderers are SurfaceViews. Explicit overlay ordering is required for
        // the local picture-in-picture to appear above the remote video on Android.
        localRenderer.setZOrderMediaOverlay(true)
        localRenderer.setMirror(true)
        localFrame.background = shape(KumarTheme.surface, dp(16), red)
        localFrame.clipToOutline = true
        localFrame.clipChildren = true
        localFrame.clipToPadding = true
        localFrame.setPadding(dp(2), dp(2), dp(2), dp(2))
        localFrame.visibility = View.GONE // shown only while the camera is on
        localFrame.addView(localRenderer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        // Keep the self-preview inside the usable screen bounds on narrow phones and with display cut-outs.
        val localLp = LayoutParams(dp(100), dp(138), Gravity.END or Gravity.TOP).apply {
            setMargins(0, dp(112), dp(12), 0)
        }
        localFrame.isClickable = true
        addView(localFrame, localLp)
        val dragLocalPreview = object : View.OnTouchListener {
            var downX = 0f
            var downY = 0f
            var startTranslationX = 0f
            var startTranslationY = 0f
            override fun onTouch(view: View?, event: android.view.MotionEvent): Boolean {
                val parent = localFrame.parent as? ViewGroup ?: return false
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX; downY = event.rawY
                        startTranslationX = localFrame.translationX
                        startTranslationY = localFrame.translationY
                        return true
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val minX = -localFrame.left.toFloat()
                        val maxX = (parent.width - localFrame.right).toFloat()
                        val minY = -localFrame.top.toFloat()
                        val maxY = (parent.height - localFrame.bottom).toFloat()
                        localFrame.translationX = (startTranslationX + event.rawX - downX).coerceIn(minX, maxX)
                        localFrame.translationY = (startTranslationY + event.rawY - downY).coerceIn(minY, maxY)
                        return true
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> return true
                }
                return false
            }
        }
        localFrame.setOnTouchListener(dragLocalPreview)
        localRenderer.setOnTouchListener(dragLocalPreview)

        val bottom = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = shape(KumarTheme.alpha(KumarTheme.card, 218), dp(22), KumarTheme.primary)
        }
        val primaryRow = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            orientation = LinearLayout.HORIZONTAL
        }
        val secondaryRow = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            orientation = LinearLayout.HORIZONTAL
        }
        micButton = control(micText(true), "Выключить микрофон", false) {
            setMicrophoneEnabled(!micOn)
            onMic(micOn)
        }
        cameraButton = control(cameraText(false), "Включить камеру", false) {
            setCameraEnabled(!cameraOn)
            onCamera(cameraOn)
        }
        primaryRow.addView(micButton, weightLp())
        primaryRow.addView(cameraButton, weightLp())
        switchCameraButton = control("⇄\nПоворот", "Сменить камеру", false, onSwitchCamera)
        primaryRow.addView(switchCameraButton, weightLp())
        switchCameraButton.visibility = View.GONE
        if (groupCall) primaryRow.addView(control("＋\nДобавить", "Добавить участника", false, onAddParticipant), weightLp())
        audioButton = control("◖))\nЗвук", "Нажми, чтобы переключить динамик, разговорный динамик или Bluetooth", false) {
            val route = onAudioRoute()
            audioButton.text = "◖))\n" + route
            audioButton.contentDescription = "Звук: $route. Нажми, чтобы переключить."
        }
        secondaryRow.addView(audioButton, weightLp())
        qualityButton = control("HD\nКачество", "Нажми, чтобы изменить качество видео", false) {
            val quality = onVideoQuality()
            qualityButton.text = "HD\n" + quality
            qualityButton.contentDescription = "Качество видео: $quality."
        }
        if (!groupCall) secondaryRow.addView(qualityButton, weightLp())
        adaptiveButton = control("AUTO\nСеть: вкл", "Автоадаптация качества", false) {
            val enabled = onAdaptiveVideo()
            adaptiveButton.text = if (enabled) "AUTO\nСеть: вкл" else "AUTO\nСеть: выкл"
            adaptiveButton.background = shape(if (enabled) glass else KumarTheme.card, dp(14), red)
        }
        if (!groupCall) secondaryRow.addView(adaptiveButton, weightLp())
        val controlsPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(primaryRow)
            addView(secondaryRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            })
        }
        val compactBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val more = TextView(context).apply {
            text = "⌃  Показать кнопки"
            textSize = 12f
            setTextColor(textColor)
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            background = shape(glass, dp(16), red)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val hang = TextView(context).apply {
            text = "✕  Завершить звонок"
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            background = shape(KumarTheme.accent, dp(16), Color.rgb(255, 80, 105))
            setPadding(dp(18), dp(12), dp(18), dp(12))
            setOnClickListener { onHangup() }
        }
        compactBar.addView(more, LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(6) })
        compactBar.addView(hang, LinearLayout.LayoutParams(0, dp(46), 1.15f).apply { leftMargin = dp(6) })
        bottom.addView(controlsPanel)
        bottom.addView(compactBar)
        var controlsExpanded = false
        val hideControls = Runnable {
            controlsExpanded = false
            controlsPanel.visibility = View.GONE
            more.text = "⌃  Показать кнопки"
        }
        fun toggleControls() {
            controlsExpanded = !controlsExpanded
            timerHandler.removeCallbacks(hideControls)
            controlsPanel.visibility = if (controlsExpanded) View.VISIBLE else View.GONE
            more.text = if (controlsExpanded) "⌄  Скрыть кнопки" else "⌃  Показать кнопки"
            if (controlsExpanded) timerHandler.postDelayed(hideControls, 5000L)
        }
        more.setOnClickListener { toggleControls() }
        remoteRenderer.setOnClickListener { if (!controlsExpanded) toggleControls() else {
            timerHandler.removeCallbacks(hideControls)
            timerHandler.postDelayed(hideControls, 5000L)
        } }
        localFrame.setOnClickListener { if (!controlsExpanded) toggleControls() else {
            timerHandler.removeCallbacks(hideControls)
            timerHandler.postDelayed(hideControls, 5000L)
        } }
        bottomOverlay = bottom
        addView(bottomOverlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(14), 0, dp(14), dp(12))
        })
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        timerHandler.removeCallbacks(diagnosticsTask)
        timerHandler.post(diagnosticsTask)
    }

    override fun onDetachedFromWindow() {
        timerHandler.removeCallbacks(diagnosticsTask)
        super.onDetachedFromWindow()
    }

    fun setCallStatus(value: String) {
        when (value.uppercase()) {
            "CONNECTED" -> {
                callIsConnected = true
                if (connectedAt == 0L) connectedAt = SystemClock.elapsedRealtime()
                status.setTextColor(Color.rgb(115, 235, 166))
                timerHandler.removeCallbacks(callTimer)
                timerHandler.post(callTimer)
            }
            "DISCONNECTED" -> {
                callIsConnected = false
                timerHandler.removeCallbacks(callTimer)
                status.text = "СВЯЗЬ ПРЕРВАНА • ВОССТАНАВЛИВАЕМ"
                status.setTextColor(Color.rgb(255, 194, 92))
            }
            "FAILED" -> {
                callIsConnected = false
                timerHandler.removeCallbacks(callTimer)
                status.text = "ПЕРЕЗАПУСК СОЕДИНЕНИЯ"
                status.setTextColor(Color.rgb(255, 92, 112))
            }
            "CONNECTING", "NEW" -> {
                callIsConnected = false
                timerHandler.removeCallbacks(callTimer)
                status.text = "УСТАНАВЛИВАЕМ СОЕДИНЕНИЕ"
                status.setTextColor(textColor)
            }
            "CLOSED" -> {
                callIsConnected = false
                timerHandler.removeCallbacks(callTimer)
                status.text = "ЗВОНОК ЗАВЕРШЁН"
                status.setTextColor(muted)
            }
            else -> {
                status.text = value.uppercase()
                status.setTextColor(textColor)
            }
        }
    }
    /** Keep the local camera preview within the call card, including compact PiP mode. */
    fun setCompactMode(compact: Boolean) {
        compactMode = compact
        // A preview dragged in full screen must not end up outside the small window.
        localFrame.translationX = 0f
        localFrame.translationY = 0f
        if (::topOverlay.isInitialized) topOverlay.visibility = if (compact) View.GONE else View.VISIBLE
        if (::bottomOverlay.isInitialized) bottomOverlay.visibility = if (compact) View.GONE else View.VISIBLE
        val lp = localFrame.layoutParams as? LayoutParams ?: return
        lp.width = dp(if (compact) 58 else 100)
        lp.height = dp(if (compact) 80 else 138)
        lp.topMargin = dp(if (compact) 42 else 112)
        lp.rightMargin = dp(if (compact) 8 else 12)
        localFrame.layoutParams = lp
        localFrame.clipToOutline = true
        localFrame.clipChildren = true
        localFrame.clipToPadding = true
        localRenderer.clipToOutline = true
    }

    private fun micText(on: Boolean) = if (on) "🎙\nМикрофон" else "🔇\nМикрофон выкл."
    private fun cameraText(on: Boolean) = if (on) "▣\nКамера" else "▣\nКамера выкл."

    fun setMicrophoneEnabled(enabled: Boolean) {
        micOn = enabled
        micButton.text = micText(enabled)
        micButton.contentDescription = if (enabled) "Выключить микрофон" else "Включить микрофон"
        micButton.background = shape(if (enabled) glass else red, dp(14), red)
    }
    fun setCameraEnabled(enabled: Boolean) {
        cameraOn = enabled
        cameraButton.text = cameraText(enabled)
        cameraButton.contentDescription = if (enabled) "Выключить камеру" else "Включить камеру"
        cameraButton.background = shape(if (enabled) glass else KumarTheme.card, dp(14), red)
        switchCameraButton.visibility = if (enabled) View.VISIBLE else View.GONE
        localFrame.visibility = if (enabled) View.VISIBLE else View.GONE
    }
    fun attachRemote(track: VideoTrack?) {
        remoteTrack?.removeSink(remoteRenderer)
        remoteTrack = track
        track?.addSink(remoteRenderer)
        if (track == null) remotePlaceholder.visibility = View.VISIBLE
    }
    fun attachLocal(track: VideoTrack?) {
        localTrack?.removeSink(localRenderer)
        localTrack = track
        track?.addSink(localRenderer)
    }
    fun setParticipantVideo(uid: Int, track: VideoTrack?, label: String = "Участник $uid") {
        if (uid <= 0) return
        participantTracks[uid] = label to track
        participantGrid.setParticipants(participantTracks)
        val showGrid = participantTracks.isNotEmpty()
        participantGrid.visibility = if (showGrid) View.VISIBLE else View.GONE
        remoteRenderer.visibility = if (showGrid) View.INVISIBLE else View.VISIBLE
        remotePlaceholder.visibility = if (showGrid) View.GONE else View.VISIBLE
    }
    fun removeParticipant(uid: Int) {
        participantTracks.remove(uid)
        participantGrid.setParticipants(participantTracks)
        val showGrid = participantTracks.isNotEmpty()
        participantGrid.visibility = if (showGrid) View.VISIBLE else View.GONE
        remoteRenderer.visibility = if (showGrid) View.INVISIBLE else View.VISIBLE
        remotePlaceholder.visibility = if (showGrid) View.GONE else View.VISIBLE
    }
    fun release() {
        connectedAt = 0L
        callIsConnected = false
        timerHandler.removeCallbacks(callTimer)
        timerHandler.removeCallbacks(diagnosticsTask)
        remoteTrack?.removeSink(remoteRenderer)
        localTrack?.removeSink(localRenderer)
        participantTracks.clear()
        participantGrid.release()
        remoteTrack = null
        localTrack = null
        remoteRenderer.release()
        localRenderer.release()
    }

    private fun control(symbol: String, description: String, active: Boolean, action: () -> Unit) =
        TextView(context).apply {
            text = symbol
            contentDescription = description
            gravity = Gravity.CENTER
            maxLines = 2
            includeFontPadding = false
            setPadding(dp(2), dp(4), dp(2), dp(4))
            setAutoSizeTextTypeUniformWithConfiguration(8, 11, 1, TypedValue.COMPLEX_UNIT_SP)
            setTextColor(textColor)
            typeface = Typeface.DEFAULT_BOLD
            background = shape(if (active) red else glass, dp(14), red)
            setOnClickListener { action() }
        }
    private fun label(value: String, size: Float, color: Int, bold: Boolean) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(4), dp(5), dp(4), dp(5))
    }
    private fun weightLp() = LinearLayout.LayoutParams(0, dp(76), 1f).apply {
        setMargins(dp(3), 0, dp(3), 0)
    }
    private fun shape(color: Int, radius: Int, stroke: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
        setStroke(dp(1), stroke)
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
