package com.kumar.jarvis

import android.app.AlertDialog
import android.app.Activity
import android.content.pm.PackageManager
import android.content.Context
import android.content.ClipboardManager
import android.content.ClipData
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.ComponentName
import android.os.IBinder
import android.content.Intent
import android.media.AudioManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.webrtc.PeerConnection
import org.webrtc.IceCandidate
import org.webrtc.SessionDescription

class MPalette(val dark: Boolean) {
    val bg = Color.rgb(12, 3, 7)
    val panel = Color.argb(230, 43, 8, 18)
    val stroke = Color.rgb(125, 22, 42)
    val text = Color.rgb(255, 232, 235)
    val muted = Color.rgb(190, 145, 153)
    val accent = Color.rgb(220, 24, 52)
    val onAccent = Color.WHITE
    val ok = Color.rgb(70, 200, 120)
    val warn = Color.rgb(240, 170, 50)
}

object MessengerPrefs {
    fun p(ctx: Context) = ctx.getSharedPreferences("kumar_messenger", Context.MODE_PRIVATE)
    fun theme(ctx: Context) = p(ctx).getString("theme", "system") ?: "system"
    fun textScale(ctx: Context) = p(ctx).getFloat("text_scale", 1f)
    fun isDark(ctx: Context): Boolean = true
}

/** Настоящий клиент Kumar Messenger. REST хранит состояние, WebSocket сообщает об изменениях. */
class MessengerView(private val ctx: Context) : FrameLayout(ctx) {
    private var pal = MPalette(MessengerPrefs.isDark(ctx))
    private var filter = "all"
    private var query = ""
    private var serverState = "Подключаюсь к Kumar…"
    private var serverOk: Boolean? = null
    private var conversations = JSONArray()
    private var activeConvId: String? = null
    private var activeConversation: JSONObject? = null
    private var messages = JSONArray()
    private var listHost: LinearLayout? = null
    private var searchBox: EditText? = null
    private var messagesHost: LinearLayout? = null
    private var messagesScroll: ScrollView? = null
    private var chatInput: EditText? = null
    private var screenVisible = false
    private val callActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == KumarCallService.ACTION_HANGUP_EVENT && activeCallId != null) {
                finishCall(false)
                toast("Звонок завершён из уведомления.")
            }
        }
    }
    private var callActionReceiverRegistered = false
    private var socket: WebSocket? = null
    private var socketConnecting = false
    private var reconnectDelay = 2500L
    private var reconnectRunnable: Runnable? = null
    private var fallbackRunnable: Runnable? = null
    private var typingRunnable: Runnable? = null
    private var lastMarkedReadId = ""
    private var activeCallId: String? = null
    private val pendingIncomingInviteIds = mutableSetOf<String>()
    private var callCallerId = 0L
    private var callInitiator = false
    private var remoteSdpReady = false
    private var callSession: KumarCallSession? = null
    private var callUiListener: KumarCallUiListener? = null
    private var callService: KumarCallService.LocalBinder? = null
    private val callServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            callService = service as? KumarCallService.LocalBinder
            val binder = callService
            if (binder != null) {
                val serviceSession = binder.activeSession()
                if (callSession != null && serviceSession !== callSession) {
                    callService?.adoptSession(callSession!!)
                    callAudioRouter?.close()
                    callAudioRouter = null
                } else if (callSession == null && binder.activeCallId() != null && serviceSession != null) {
                    restoreActiveCallFromService(binder, serviceSession)
                }
                callUiListener?.let { callService?.setCallUiListener(it) }
            }
            syncActiveCallWithService()
        }
        override fun onServiceDisconnected(name: ComponentName?) { callService = null }
    }
    private var callServiceBindingRequested = false
    private var callScreen: KumarCallScreen? = null
    private var outgoingView: KumarOutgoingCallView? = null
    private var outgoingCancelled = false
    private var callImmersive = false
    private var callAudioRouter: KumarAudioRouter? = null
    private var callServiceWaitStartedAt = 0L
    private var iceRecoveryRunnable: Runnable? = null
    private var iceRestartInProgress = false
    private var callSetupTimeout: Runnable? = null
    private var callConnected = false
    private val pendingCallWire = ArrayDeque<String>()
    private val pendingIce = mutableListOf<IceCandidate>()
    private val pendingSignals = mutableListOf<Pair<String, JSONObject>>()
    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val wsClient = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    var onPalette: (MPalette) -> Unit = {}

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun sp(base: Float) = base * MessengerPrefs.textScale(ctx)
    private fun round(color: Int, r: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(r).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }
    private fun tv(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        text = s
        textSize = sp(size)
        setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
    }
    private fun iconButton(symbol: String, desc: String, action: () -> Unit) = TextView(ctx).apply {
        text = symbol
        textSize = 18f
        gravity = Gravity.CENTER
        setTextColor(pal.text)
        background = round(pal.panel, 20, pal.stroke)
        contentDescription = desc
        setOnClickListener { action() }
    }

    init {
        build()
        registerCallActionReceiver()
        bindCallService()
        checkServer()
    }

    private fun bindCallService() {
        if (callServiceBindingRequested) return
        try {
            callServiceBindingRequested = ctx.bindService(
                Intent(ctx, KumarCallService::class.java),
                callServiceConnection,
                Context.BIND_AUTO_CREATE
            )
        } catch (_: Exception) { callServiceBindingRequested = false }
    }

    private fun syncActiveCallWithService() {
        val id = activeCallId ?: return
        val token = Auth.accessToken(ctx)
        if (token.isBlank()) return
        val base = (Brain.prefs(ctx).getString("url", Brain.DEFAULT_SERVER_URL)
            ?: Brain.DEFAULT_SERVER_URL).trim().trimEnd('/')
        if (!base.startsWith("https://")) return
        callService?.setSignalingListener { event ->
            handler.post { handleRealtimeEvent(event, fromCallService = true) }
        }
        callService?.setCallInitiator(callInitiator)
        callService?.setActiveCall(id, base, token)
    }

    /** Rebuild only the call surface after Activity/View recreation; keep the service PeerConnection. */
    private fun restoreActiveCallFromService(
        binder: KumarCallService.LocalBinder,
        session: KumarCallSession
    ) {
        val id = binder.activeCallId() ?: return
        activeCallId = id
        callInitiator = binder.activeCallInitiator()
        callSession = session
        callConnected = binder.activePeerState() == PeerConnection.PeerConnectionState.CONNECTED
        val listener = object : KumarCallUiListener {
            override fun onRemoteVideo(track: org.webrtc.VideoTrack) {
                handler.post { callScreen?.attachRemote(track) }
            }
            override fun onPeerState(state: PeerConnection.PeerConnectionState) {
                handler.post { handleCallPeerState(state) }
            }
            override fun onCallError(message: String) { handler.post { toast(message) } }
            override fun onMicrophoneChanged(enabled: Boolean) {
                handler.post { callScreen?.setMicrophoneEnabled(enabled) }
            }
        }
        callUiListener = listener
        binder.setCallUiListener(listener)
        val video = binder.activeCallVideo()
        callScreen = KumarCallScreen(ctx, session.eglContext,
            onMic = { session.setMicrophoneEnabled(it) },
            onCamera = { session.setCameraEnabled(it) },
            onSwitchCamera = { session.switchCamera() },
            onAddParticipant = { toast("Групповые WebRTC-звонки пока не поддерживаются.") },
            onAudioRoute = { binder.nextAudioRoute() },
            onVideoQuality = { session.cycleVideoQuality() },
            onAdaptiveVideo = { session.setAdaptiveVideoEnabled(!session.isAdaptiveVideoEnabled) },
            onDiagnostics = { session.networkDiagnostics },
            onHangup = { finishCall(true) }
        ).also {
            it.attachLocal(session.localVideoTrack)
            it.setMicrophoneEnabled(session.isMicrophoneEnabled)
            it.setCameraEnabled(session.isCameraEnabled)
            it.setCallStatus(binder.activePeerState().name)
            attachCallView(it)
        }
        if (video && !session.isCameraEnabled) session.setCameraEnabled(true)
        if (callConnected) cancelCallSetupTimeout() else armCallSetupTimeout()
    }

    private fun registerCallActionReceiver() {
        if (callActionReceiverRegistered) return
        try {
            val filter = IntentFilter(KumarCallService.ACTION_HANGUP_EVENT)
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(callActionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                ctx.registerReceiver(callActionReceiver, filter)
            }
            callActionReceiverRegistered = true
        } catch (_: Exception) { }
    }

    private fun unregisterCallActionReceiver() {
        if (!callActionReceiverRegistered) return
        try { ctx.unregisterReceiver(callActionReceiver) } catch (_: Exception) { }
        callActionReceiverRegistered = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        registerCallActionReceiver()
        callUiListener?.let { callService?.setCallUiListener(it) }
    }

    override fun onDetachedFromWindow() {
        // Keep the receiver alive while a call is active: tab navigation detaches this view,
        // but the foreground call notification must still be able to end the session.
        if (activeCallId == null) unregisterCallActionReceiver()
        callService?.setCallUiListener(null)
        super.onDetachedFromWindow()
    }

    fun palette() = pal

    fun rebuild() {
        pal = MPalette(MessengerPrefs.isDark(ctx))
        build()
        onPalette(pal)
        if (screenVisible) {
            loadCurrentScreen()
            connectRealtime()
        }
    }

    fun handleIncomingCallPush(intent: Intent?) {
        if (intent?.getBooleanExtra(KumarFirebaseMessagingService.EXTRA_CALL_PUSH, false) != true) return
        val callId = intent.getStringExtra(KumarFirebaseMessagingService.EXTRA_CALL_ID).orEmpty()
        if (callId.isBlank()) return
        val event = JSONObject()
            .put("t", "call_invite")
            .put("call_id", callId)
            .put("conv_id", intent.getStringExtra(KumarFirebaseMessagingService.EXTRA_CONVERSATION_ID).orEmpty())
            .put("caller_name", intent.getStringExtra(KumarFirebaseMessagingService.EXTRA_CALLER_NAME).orEmpty())
            .put("video", intent.getBooleanExtra(KumarFirebaseMessagingService.EXTRA_CALL_VIDEO, false))
            .put("replayed", true)
        handleRealtimeEvent(event)
        intent.removeExtra(KumarFirebaseMessagingService.EXTRA_CALL_PUSH)
    }

    fun setScreenVisible(visible: Boolean) {
        if (screenVisible == visible) return
        screenVisible = visible
        if (visible) {
            loadCurrentScreen()
            connectRealtime()
            startFallbackRefresh()
        } else {
            // Messenger remains attached to the main activity. Keep realtime alive while
            // another in-app tab is selected so incoming calls can still be surfaced.
            // Android background delivery after the process is stopped requires push (FCM).
            stopFallbackRefresh()
        }
    }

    private fun loadCurrentScreen() {
        if (activeConvId == null) loadConversations() else loadMessages(silent = true)
    }

    private fun build() {
        // Rebuilding the Messenger surface (for example after a palette/settings change)
        // must never detach an active call UI from its live WebRTC session.
        removeAllViews()
        setBackgroundColor(pal.bg)
        if (activeConvId == null) buildHomeScreen() else buildChatScreen()
        callScreen?.let { screen ->
            if (activeCallId != null && screen.parent == null) attachCallView(screen)
        }
    }

    private fun buildHomeScreen() {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        addView(col, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val top = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(6))
        }
        val initial = (Brain.prefs(ctx).getString("profile_name", "") ?: "").trim().take(1).ifBlank { "K" }.uppercase()
        val avatar = TextView(ctx).apply {
            text = initial
            gravity = Gravity.CENTER
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(pal.onAccent)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(pal.accent) }
            setOnClickListener { showProfile() }
        }
        top.addView(avatar, LinearLayout.LayoutParams(dp(40), dp(40)))
        val title = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
        title.addView(tv("KUMAR MESSENGER", 15f, pal.text, true))
        title.addView(tv("единое пространство Kumar", 10f, pal.muted))
        top.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sz = dp(40)
        top.addView(iconButton("⌕", "Поиск чатов") { toggleSearch() }, LinearLayout.LayoutParams(sz, sz).apply { leftMargin = dp(6) })
        top.addView(iconButton("＋", "Новый чат") { showNewChat() }, LinearLayout.LayoutParams(sz, sz).apply { leftMargin = dp(6) })
        top.addView(iconButton("⚙", "Настройки мессенджера") { showSettings() }, LinearLayout.LayoutParams(sz, sz).apply { leftMargin = dp(6) })
        col.addView(top)

        val search = EditText(ctx).apply {
            hint = "Поиск по чатам"
            setHintTextColor(pal.muted)
            setTextColor(pal.text)
            textSize = sp(14f)
            setSingleLine()
            background = round(pal.panel, 16, pal.stroke)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            visibility = View.GONE
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { query = s?.toString().orEmpty().trim(); renderList() }
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            })
        }
        searchBox = search
        col.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(14); rightMargin = dp(14); topMargin = dp(4)
        })

        val chips = LinearLayout(ctx).apply { setPadding(dp(14), dp(10), dp(14), dp(6)) }
        val names = listOf("all" to "Все", "dm" to "Личные", "group" to "Группы", "unread" to "Непрочитанные", "fav" to "Избранное")
        for ((key, name) in names) {
            val on = key == filter
            val chip = tv(name, 13f, if (on) pal.onAccent else pal.text, on).apply {
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = round(if (on) pal.accent else pal.panel, 18, if (on) pal.accent else pal.stroke)
                setOnClickListener { filter = key; build(); renderList() }
            }
            chips.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) })
        }
        col.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(chips) })

        val host = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(20))
        }
        listHost = host
        col.addView(ScrollView(ctx).apply { isFillViewport = true; addView(host) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        renderList()
    }

    private fun renderList() {
        val host = listHost ?: return
        host.removeAllViews()
        val visible = mutableListOf<JSONObject>()
        for (i in 0 until conversations.length()) {
            val c = conversations.optJSONObject(i) ?: continue
            val type = c.optString("type", "dm")
            val unread = c.optInt("unread", 0)
            val title = c.optString("title", "Чат")
            val preview = messagePreview(c.optJSONObject("last_message"))
            if (filter == "dm" && type != "dm") continue
            if (filter == "group" && type != "group") continue
            if (filter == "unread" && unread <= 0) continue
            if (filter == "fav") continue
            if (query.isNotBlank() && !title.contains(query, true) && !preview.contains(query, true)) continue
            visible.add(c)
        }
        if (visible.isEmpty()) {
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(20), dp(28), dp(20), dp(24))
                background = round(pal.panel, 22, pal.stroke)
            }
            card.addView(tv("💬", 40f, pal.text).apply { gravity = Gravity.CENTER })
            val heading = when {
                query.isNotBlank() -> "Ничего не найдено"
                filter == "unread" -> "Непрочитанных сообщений нет"
                filter == "group" -> "Групп пока нет"
                filter == "dm" -> "Личных чатов пока нет"
                filter == "fav" -> "Избранных чатов пока нет"
                else -> "Пока тихо"
            }
            card.addView(tv(heading, 17f, pal.text, true).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
            val description = if (serverOk == true) "Найди пользователя по Kumar ID или имени и начни первый диалог."
                else "Добавь личный токен Jarviss и проверь связь с сервером Kumar."
            card.addView(tv(description, 12.5f, pal.muted).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
            card.addView(tv(if (serverOk == true) "＋ НАЙТИ СОБЕСЕДНИКА" else "ПРОВЕРИТЬ ПОДКЛЮЧЕНИЕ", 12f, pal.accent, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(12), dp(12), dp(4))
                setOnClickListener { if (serverOk == true) showNewChat() else checkServer() }
            })
            host.addView(card)
        } else {
            for (conv in visible) host.addView(conversationRow(conv))
        }
        host.addView(tv(serverState, 11f, when (serverOk) { true -> pal.ok; false -> pal.warn; else -> pal.muted }, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(10))
            setOnClickListener { checkServer() }
        })
    }

    private fun conversationRow(conv: JSONObject): View {
        val type = conv.optString("type", "dm")
        val peer = conv.optJSONObject("peer")
        val name = conv.optString("title", peer?.optString("name") ?: "Чат")
        val last = conv.optJSONObject("last_message")
        val preview = messagePreview(last)
        val unread = conv.optInt("unread", 0)
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(11), dp(12), dp(11))
            background = round(pal.panel, 18, pal.stroke)
            setOnClickListener { openConversation(conv) }
        }
        val avatar = TextView(ctx).apply {
            text = if (type == "group") "👥" else name.trim().take(1).ifBlank { "K" }.uppercase()
            gravity = Gravity.CENTER
            textSize = if (type == "group") 20f else 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(pal.onAccent)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(pal.accent) }
        }
        row.addView(avatar, LinearLayout.LayoutParams(dp(48), dp(48)))
        val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(11), 0, dp(8), 0) }
        val titleLine = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        titleLine.addView(tv(name, 14f, pal.text, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (conv.optBoolean("online") && type == "dm") titleLine.addView(tv("●", 9f, pal.ok))
        info.addView(titleLine)
        info.addView(tv(preview.ifBlank { "Начните общение" }, 12f, pal.muted).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
        row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val right = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        right.addView(tv(formatTime(last?.optDouble("created") ?: conv.optDouble("updated_ts")), 10f, pal.muted))
        if (unread > 0) right.addView(tv(unread.coerceAtMost(99).toString(), 10f, pal.onAccent, true).apply {
            gravity = Gravity.CENTER
            background = round(pal.accent, 20)
            setPadding(dp(7), dp(3), dp(7), dp(3))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(5) })
        row.addView(right)
        return row
    }

    private fun toggleSearch() {
        val s = searchBox ?: return
        if (s.visibility == View.VISIBLE) {
            s.setText("")
            s.visibility = View.GONE
        } else {
            s.visibility = View.VISIBLE
            s.requestFocus()
        }
    }

    private fun showNewChat() {
        val input = EditText(ctx).apply {
            hint = "Имя, @username или Kumar ID"
            setSingleLine()
            setTextColor(pal.text)
            setHintTextColor(pal.muted)
        }
        val box = FrameLayout(ctx).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val d = dialog().setTitle("Новый диалог")
            .setMessage("Найди пользователя Kumar и начни личную переписку.")
            .setView(box)
            .setPositiveButton("Найти", null)
            .setNegativeButton("Отмена", null)
            .create()
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val q = input.text.toString().trim()
                if (q.isBlank()) {
                    input.error = "Введи имя или Kumar ID"
                    return@setOnClickListener
                }
                d.dismiss()
                searchUsers(q)
            }
        }
        d.show()
    }

    private fun searchUsers(q: String) {
        apiRequest(JSONObject().put("view", true).put("section", "users").put("q", q).put("limit", 20)) { data, error ->
            if (error != null) {
                toast(error)
                return@apiRequest
            }
            val users = data?.optJSONArray("users") ?: JSONArray()
            if (users.length() == 0) {
                dialog().setTitle("Никого не нашли").setMessage("Проверь имя, username или Kumar ID.")
                    .setPositiveButton("OK", null).show()
                return@apiRequest
            }
            val labels = Array(users.length()) { i ->
                val u = users.optJSONObject(i) ?: JSONObject()
                val username = u.optString("username")
                val online = if (u.optBoolean("online")) " ● онлайн" else ""
                u.optString("name", "Пользователь") + online + "\n" +
                    (if (username.isNotBlank()) "@$username · " else "") + u.optString("kumar_id", "")
            }
            dialog().setTitle("Результаты поиска").setItems(labels) { _, which ->
                val user = users.optJSONObject(which) ?: return@setItems
                openDm(user.optLong("id", 0L))
            }.setNegativeButton("Закрыть", null).show()
        }
    }

    private fun openDm(target: Long) {
        if (target == 0L || target == Long.MIN_VALUE || kotlin.math.abs(target) > 1_000_000_000_000_000L) {
            toast("У пользователя некорректный Kumar ID.")
            return
        }
        apiRequest(JSONObject().put("action", "open_dm").put("target", target)) { data, error ->
            if (error != null) {
                toast(error)
                return@apiRequest
            }
            val conv = data?.optJSONObject("conversation") ?: return@apiRequest
            activeConversation = conv
            activeConvId = conv.optString("id")
            messages = JSONArray()
            lastMarkedReadId = ""
            build()
            loadMessages(silent = false)
            if (screenVisible) connectRealtime()
        }
    }

    private fun openConversation(conv: JSONObject) {
        activeConversation = conv
        activeConvId = conv.optString("id")
        messages = JSONArray()
        lastMarkedReadId = ""
        build()
        loadMessages(silent = false)
    }

    private fun buildChatScreen() {
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        addView(root, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val conv = activeConversation ?: JSONObject()
        val peer = conv.optJSONObject("peer")
        val name = conv.optString("title", peer?.optString("name") ?: "Чат")
        val top = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(10), dp(12), dp(10))
            background = round(pal.panel, 0)
        }
        top.addView(iconButton("‹", "Назад к чатам") { closeConversation() }, LinearLayout.LayoutParams(dp(42), dp(42)))
        val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
        info.addView(tv(name, 15f, pal.text, true))
        val subtitle = if (conv.optBoolean("online")) "● в сети"
            else if (conv.optString("type") == "group") conv.optInt("members_count").toString() + " участников"
            else "Kumar Messenger"
        info.addView(tv(subtitle, 10f, if (conv.optBoolean("online")) pal.ok else pal.muted))
        top.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(iconButton("☎", "Голосовой звонок") { startCall(false) }, LinearLayout.LayoutParams(dp(42), dp(42)))
        top.addView(iconButton("▣", "Видеозвонок") { startCall(true) }, LinearLayout.LayoutParams(dp(42), dp(42)))
        top.addView(iconButton("⋮", "Информация о чате") { showConversationInfo() }, LinearLayout.LayoutParams(dp(42), dp(42)))
        root.addView(top)

        val host = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        messagesHost = host
        val scroll = ScrollView(ctx).apply { isFillViewport = true; addView(host) }
        messagesScroll = scroll
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val composer = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = round(pal.panel, 0)
        }
        val input = EditText(ctx).apply {
            hint = "Сообщение…"
            setTextColor(pal.text)
            setHintTextColor(pal.muted)
            textSize = sp(14f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 1
            maxLines = 4
            background = round(pal.bg, 18, pal.stroke)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { scheduleTyping() }
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            })
        }
        chatInput = input
        composer.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val send = TextView(ctx).apply {
            text = "➤"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(pal.onAccent)
            background = round(pal.accent, 24)
            contentDescription = "Отправить сообщение"
            setOnClickListener { sendText() }
        }
        composer.addView(send, LinearLayout.LayoutParams(dp(44), dp(44)).apply { leftMargin = dp(8) })
        root.addView(composer)
        renderMessages()
    }

    private fun closeConversation() {
        activeConvId = null
        activeConversation = null
        messages = JSONArray()
        chatInput = null
        messagesHost = null
        messagesScroll = null
        build()
        loadConversations()
    }

    private fun showConversationInfo() {
        val conv = activeConversation ?: return
        val peer = conv.optJSONObject("peer")
        val message = if (conv.optString("type") == "group") {
            "Группа\nУчастников: " + conv.optInt("members_count") + "\nID: " + conv.optString("id")
        } else {
            "Личный диалог\n" + (peer?.optString("name") ?: conv.optString("title")) +
                "\nKumar ID: " + (peer?.optString("kumar_id") ?: "—")
        }
        dialog().setTitle("Информация о чате").setMessage(message).setPositiveButton("OK", null).show()
    }

    private fun renderMessages() {
        val host = messagesHost ?: return
        host.removeAllViews()
        if (messages.length() == 0) {
            host.addView(tv("Это начало вашей переписки. Напиши первое сообщение 👋", 13f, pal.muted).apply {
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(30), dp(20), dp(30))
            })
            return
        }
        for (i in 0 until messages.length()) {
            val msg = messages.optJSONObject(i) ?: continue
            val mine = msg.has("status") && !msg.isNull("status")
            val author = msg.optJSONObject("author")
            val type = msg.optString("type", "text")
            val body = when (type) {
                "image" -> "📷 Фото"
                "voice" -> "🎙 Голосовое сообщение"
                "file" -> "📎 " + (msg.optJSONObject("media")?.optString("name") ?: "Файл")
                "call" -> callLabel(msg, mine)
                else -> msg.optString("text", "")
            }
            val missedIncoming = type == "call" && !mine && msg.optJSONObject("call")?.optString("outcome") in listOf("missed", "cancelled")
            val bubble = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(6))
                background = round(if (mine) pal.accent else pal.panel, 18, if (mine) pal.accent else pal.stroke)
            }
            if (!mine && activeConversation?.optString("type") == "group") {
                bubble.addView(tv(author?.optString("name") ?: "Участник", 10f, pal.accent, true))
            }
            val bodyText = tv(body, 14f, if (mine) pal.onAccent else if (missedIncoming) Color.rgb(255, 92, 92) else pal.text)
            bodyText.maxWidth = (resources.displayMetrics.widthPixels * 0.78f).toInt()
            bubble.addView(bodyText)
            val meta = if (mine) {
                val status = when (msg.optString("status")) {
                    "read", "delivered" -> "✓✓"
                    else -> "✓"
                }
                formatTime(msg.optDouble("created")) + "  " + status
            } else formatTime(msg.optDouble("created"))
            bubble.addView(tv(meta, 9f, if (mine) Color.DKGRAY else pal.muted).apply {
                gravity = Gravity.END
                setPadding(0, dp(3), 0, 0)
            })
            val line = LinearLayout(ctx).apply {
                gravity = if (mine) Gravity.END else Gravity.START
                addView(bubble, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            host.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(7)
            })
        }
        messagesScroll?.post { messagesScroll?.fullScroll(View.FOCUS_DOWN) }
    }

    private fun sendText() {
        val cid = activeConvId ?: return
        val input = chatInput ?: return
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        input.isEnabled = false
        val body = JSONObject()
            .put("action", "send")
            .put("conv_id", cid)
            .put("type", "text")
            .put("text", text)
            .put("idempotency_key", UUID.randomUUID().toString())
        apiRequest(body) { _, error ->
            input.isEnabled = true
            if (error != null) showDiagnosticError(error) else {
                input.setText("")
                loadMessages(silent = true)
            }
        }
    }

    private fun scheduleTyping() {
        val cid = activeConvId ?: return
        typingRunnable?.let { handler.removeCallbacks(it) }
        val task = Runnable { apiRequest(JSONObject().put("action", "typing").put("conv_id", cid)) { _, _ -> } }
        typingRunnable = task
        handler.postDelayed(task, 450)
    }

    private fun loadConversations() {
        apiRequest(JSONObject().put("view", true).put("section", "list")) { data, error ->
            if (error != null) {
                serverState = "⚠ " + error
                serverOk = false
                renderList()
                return@apiRequest
            }
            conversations = data?.optJSONArray("conversations") ?: JSONArray()
            serverState = "● Kumar подключён"
            serverOk = true
            renderList()
        }
    }

    private fun loadMessages(silent: Boolean) {
        val cid = activeConvId ?: return
        apiRequest(JSONObject().put("view", true).put("section", "messages").put("conv_id", cid).put("limit", 60)) { data, error ->
            if (error != null) {
                if (!silent) toast(error)
                return@apiRequest
            }
            val next = data?.optJSONArray("messages") ?: JSONArray()
            val changed = next.toString() != messages.toString()
            messages = next
            if (changed || !silent) renderMessages()
            val newLast = messages.optJSONObject(messages.length() - 1)?.optString("id").orEmpty()
            if (newLast.isNotBlank() && newLast != lastMarkedReadId) {
                lastMarkedReadId = newLast
                apiRequest(JSONObject().put("action", "read").put("conv_id", cid).put("last_id", newLast)) { _, _ -> }
            }
        }
    }

    private fun checkServer() {
        if (!Auth.isLoggedIn(ctx)) {
            serverState = "Войди в аккаунт в настройках приложения"
            serverOk = false
            renderList()
            return
        }
        serverState = "Проверяю авторизацию и Messenger API…"
        serverOk = null
        renderList()
        apiRequest(JSONObject().put("view", true).put("section", "list")) { data, error ->
            if (error != null) {
                serverState = "⚠ " + error
                serverOk = false
            } else {
                conversations = data?.optJSONArray("conversations") ?: JSONArray()
                serverState = "● Kumar Messenger подключён"
                serverOk = true
            }
            renderList()
        }
    }

    private fun apiRequest(body: JSONObject, callback: (JSONObject?, String?) -> Unit) {
        if (!Auth.isLoggedIn(ctx)) {
            handler.post { callback(null, "Сессия отсутствует.\nВойди в аккаунт в настройках приложения.") }
            return
        }
        io.execute {
            var connection: HttpURLConnection? = null
            val startedAt = System.currentTimeMillis()
            var endpoint = "не определён"
            val action = body.optString("action").ifBlank {
                if (body.optBoolean("view")) "view:${body.optString("section", "list")}" else "unknown"
            }
            try {
                val token = Auth.accessToken(ctx)
                if (token.isBlank()) throw IllegalStateException("Сессия истекла. Войди в аккаунт заново.")
                val base = (Brain.prefs(ctx).getString("url", Brain.DEFAULT_SERVER_URL) ?: Brain.DEFAULT_SERVER_URL).trim().trimEnd('/')
                if (!base.startsWith("https://")) throw IllegalStateException("Для Messenger требуется HTTPS.")
                endpoint = "$base/jarvis/messenger"
                connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10000
                    readTimeout = 15000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $token")
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "application/json")
                }
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val json = try {
                    if (raw.trim().startsWith("{")) JSONObject(raw) else null
                } catch (_: Exception) { null }
                val elapsed = System.currentTimeMillis() - startedAt
                if (status !in 200..299) {
                    val serverMessage = json?.optString("msg")?.takeIf { it.isNotBlank() }
                        ?: raw.trim().take(500).ifBlank { "Сервер не прислал текст ошибки." }
                    val hint = when (status) {
                        400 -> "Сервер отклонил параметры запроса."
                        401 -> "Авторизация не принята. Перезайди в аккаунт."
                        403 -> "Недостаточно прав для этого действия."
                        404 -> "Маршрут или запрошенный ресурс не найден."
                        408 -> "Сервер не успел обработать запрос."
                        429 -> "Слишком много запросов. Подожди немного."
                        in 500..599 -> "Внутренняя ошибка сервера."
                        else -> "HTTP-ошибка при обращении к серверу."
                    }
                    throw IllegalStateException(
                        "Не удалось выполнить действие Messenger.\n\n" +
                        "Причина: $hint\nHTTP: $status\nДействие: $action\n" +
                        "Адрес: $endpoint\nВремя ответа: ${elapsed} мс\n" +
                        "Ответ сервера: $serverMessage"
                    )
                }
                if (json == null) {
                    throw IllegalStateException(
                        "Сервер вернул некорректный JSON.\nHTTP: $status\nДействие: $action\n" +
                        "Адрес: $endpoint\nВремя ответа: ${elapsed} мс\n" +
                        "Начало ответа: ${raw.trim().take(500).ifBlank { "(пусто)" }}"
                    )
                }
                if (!json.optBoolean("ok", true)) {
                    val serverMessage = json.optString("msg").ifBlank { "Сервер вернул ok=false." }
                    throw IllegalStateException(
                        "Сервер отклонил действие.\nHTTP: $status\nДействие: $action\n" +
                        "Адрес: $endpoint\nВремя ответа: ${elapsed} мс\nПричина: $serverMessage"
                    )
                }
                handler.post { callback(json, null) }
            } catch (e: Exception) {
                val message = e.message?.take(900) ?: "Нет связи с сервером."
                val diagnostic = if (message.contains("HTTP:") || message.contains("Адрес:")) message else {
                    val elapsed = System.currentTimeMillis() - startedAt
                    val kind = when (e) {
                        is java.net.SocketTimeoutException -> "Тайм-аут соединения или ответа."
                        is java.net.UnknownHostException -> "Не удалось найти сервер по адресу."
                        is javax.net.ssl.SSLException -> "Ошибка защищённого HTTPS-соединения."
                        else -> "Сетевая или клиентская ошибка: ${e.javaClass.simpleName}."
                    }
                    "$kind\nДействие: $action\nАдрес: $endpoint\n" +
                    "Время до ошибки: ${elapsed} мс\nПодробности: $message"
                }
                handler.post { callback(null, diagnostic) }
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun showDiagnosticError(report: String) {
        val safeReport = report.take(1400)
        dialog()
            .setTitle("Диагностика Messenger")
            .setMessage(safeReport)
            .setPositiveButton("КОПИРОВАТЬ ОТЧЁТ") { _, _ ->
                val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Kumar Messenger diagnostic", safeReport))
                toast("Отчёт скопирован. Токены и пароли не включены.")
            }
            .setNegativeButton("ЗАКРЫТЬ", null)
            .show()
    }

    /** Call UI is hosted above the whole Activity (bottom tab bar included), not inside the Messenger tab. */
    private fun callHost(): ViewGroup = (ctx as? Activity)?.findViewById<ViewGroup>(android.R.id.content) ?: this

    private fun attachCallView(view: View) {
        if (view.parent != null) return
        view.keepScreenOn = true
        callHost().addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        setCallImmersive(true)
    }

    private fun detachCallView(view: View?) {
        if (view == null) return
        (view.parent as? ViewGroup)?.removeView(view)
        if (callScreen?.parent == null && outgoingView?.parent == null) setCallImmersive(false)
    }

    /** Hide the status and navigation bars while a call is on screen; restore them afterwards. */
    private fun setCallImmersive(on: Boolean) {
        val window = (ctx as? Activity)?.window ?: return
        if (callImmersive == on) return
        callImmersive = on
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val controller = window.insetsController ?: return
                if (on) {
                    controller.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    controller.hide(android.view.WindowInsets.Type.systemBars())
                } else controller.show(android.view.WindowInsets.Type.systemBars())
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = if (on) {
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                } else View.SYSTEM_UI_FLAG_VISIBLE
            }
        } catch (_: Exception) { }
    }

    /** Full-screen "calling…" screen: shown right after the tap, before the server or WebRTC are ready. */
    private fun showOutgoingCall(video: Boolean) {
        hideOutgoingCall()
        val conv = activeConversation ?: JSONObject()
        val name = conv.optString("title").ifBlank { conv.optJSONObject("peer")?.optString("name").orEmpty() }.ifBlank { "Kumar" }
        val view = KumarOutgoingCallView(ctx, name, video,
            onHangup = { hangupOutgoing() },
            onMic = { on ->
                callSession?.setMicrophoneEnabled(on)
                callScreen?.setMicrophoneEnabled(on)
            },
            onCamera = { on ->
                callSession?.setCameraEnabled(on)
                callScreen?.setCameraEnabled(callSession?.isCameraEnabled ?: on)
            },
            onSpeaker = { callService?.nextAudioRoute()?.takeIf { it.isNotBlank() } ?: callAudioRouter?.nextRoute().orEmpty() }
        )
        outgoingView = view
        attachCallView(view)
    }

    private fun hideOutgoingCall(animated: Boolean = false) {
        val view = outgoingView ?: return
        outgoingView = null
        view.dismiss(animated)
        if (callScreen?.parent == null) setCallImmersive(false)
    }

    /** Cancel button on the outgoing screen. Before the server answered there is no call id yet. */
    private fun hangupOutgoing() {
        if (activeCallId != null) { finishCall(true); return }
        outgoingCancelled = true
        stopCallForeground()
        hideOutgoingCall()
    }

    private fun startCall(video: Boolean) {
        if (activeCallId != null || outgoingView != null) { toast("Звонок уже активен."); return }
        if (socket == null) { connectRealtime(); toast("Подключаю канал. Повтори вызов через секунду."); return }
        val permissions = if (video) arrayOf(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.CAMERA)
            else arrayOf(android.Manifest.permission.RECORD_AUDIO)
        val missing = permissions.filter { ctx.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            (ctx as? Activity)?.requestPermissions(missing.toTypedArray(), 7421)
            toast(if (video) "Разреши доступ к микрофону и камере и повтори вызов." else "Разреши доступ к микрофону и повтори вызов.")
            return
        }
        val convId = activeConvId ?: run { toast("Сначала открой чат."); return }
        if (!startCallForeground(video)) return
        outgoingCancelled = false
        showOutgoingCall(video)
        callRequest(JSONObject().put("action", "start").put("conv_id", convId).put("video", video)) { data, error ->
            if (error != null) {
                stopCallForeground()
                hideOutgoingCall()
                if (!outgoingCancelled) toast(error)
                outgoingCancelled = false
                return@callRequest
            }
            val call = data?.optJSONObject("call") ?: run {
                stopCallForeground()
                hideOutgoingCall()
                if (!outgoingCancelled) toast("Сервер не вернул данные звонка.")
                outgoingCancelled = false
                return@callRequest
            }
            if (outgoingCancelled) {
                // The user hung up while the server was still creating the call: close it on the server too.
                outgoingCancelled = false
                val cancelledId = call.optString("id")
                if (cancelledId.isNotBlank()) callRequest(JSONObject().put("action", "leave").put("call_id", cancelledId)) { _, _ -> }
                return@callRequest
            }
            outgoingView?.setPhase("ВЫЗОВ")
            activeCallId = call.optString("id")
            callInitiator = true
            syncActiveCallWithService()
            armCallSetupTimeout()
            createCallMedia(call.optJSONArray("ice_servers"), video)
        }
    }

    private fun startCallForeground(video: Boolean): Boolean {
        return try {
            val action = if (video) KumarCallService.ACTION_START_VIDEO else KumarCallService.ACTION_START_VOICE
            val intent = Intent(ctx, KumarCallService::class.java).setAction(action)
            if (android.os.Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent) else ctx.startService(intent)
            true
        } catch (e: Exception) {
            toast("Не удалось включить режим активного звонка: ${e.message ?: "ошибка Android"}")
            false
        }
    }

    private fun stopCallForeground() {
        try {
            callService?.endCall(notifyServer = false)
            ctx.stopService(Intent(ctx, KumarCallService::class.java))
        } catch (_: Exception) { }
    }

    private fun callRequest(body: JSONObject, callback: (JSONObject?, String?) -> Unit) {
        io.execute {
            var connection: HttpURLConnection? = null
            try {
                val token = Auth.accessToken(ctx)
                if (token.isBlank()) throw IllegalStateException("Войди в аккаунт Kumar.")
                val base = (Brain.prefs(ctx).getString("url", Brain.DEFAULT_SERVER_URL) ?: Brain.DEFAULT_SERVER_URL).trim().trimEnd('/')
                connection = (URL("$base/jarvis/messenger/call").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8000
                    readTimeout = 12000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $token")
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val raw = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                // Some reverse proxies return a plain integer/body for 404 or 5xx.
                // Never feed that response to JSONObject: it throws the confusing
                // "Value 404 of type java.lang.Integer" parse error.
                val json = if (raw.trimStart().startsWith("{")) {
                    try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
                } else JSONObject()
                if (code !in 200..299 || !json.optBoolean("ok")) {
                    val serverMessage = json.optString("msg").ifBlank { "" }
                    val message = when (code) {
                        404 -> "Сервер пока не поддерживает звонки (HTTP 404). Нужно обновить backend Kumar и перезапустить сервер."
                        401 -> "Сессия истекла. Выйди из аккаунта и войди снова."
                        403 -> "Нет доступа к звонкам в этом чате."
                        409 -> serverMessage.ifBlank { "В этом чате уже идёт звонок." }
                        429 -> "Слишком много попыток. Подожди немного."
                        in 500..599 -> "Ошибка сервера звонков (HTTP $code). Попробуй позже."
                        else -> serverMessage.ifBlank { "Ошибка запуска звонка (HTTP $code)." }
                    }
                    throw IllegalStateException(message)
                }
                handler.post { callback(json, null) }
            } catch (e: Exception) {
                handler.post { callback(null, e.message ?: "Ошибка звонка.") }
            } finally { connection?.disconnect() }
        }
    }

    private fun createCallMedia(servers: JSONArray?, video: Boolean) {
        if (callService == null) {
            if (callServiceWaitStartedAt == 0L) callServiceWaitStartedAt = android.os.SystemClock.elapsedRealtime()
            bindCallService()
            if (android.os.SystemClock.elapsedRealtime() - callServiceWaitStartedAt < 4000L) {
                handler.postDelayed({
                    if (activeCallId != null && callSession == null) createCallMedia(servers, video)
                }, 150L)
                return
            }
        }
        callServiceWaitStartedAt = 0L
        val ice = mutableListOf<PeerConnection.IceServer>()
        for (i in 0 until (servers?.length() ?: 0)) {
            val item = servers?.optJSONObject(i) ?: continue
            val urls = item.optJSONArray("urls") ?: JSONArray().put(item.optString("urls"))
            val values = (0 until urls.length()).map { urls.optString(it) }.filter { it.isNotBlank() }
            if (values.isNotEmpty()) {
                val builder = PeerConnection.IceServer.builder(values)
                if (item.has("username")) builder.setUsername(item.optString("username"))
                if (item.has("credential")) builder.setPassword(item.optString("credential"))
                ice.add(builder.createIceServer())
            }
        }
        // Normally the foreground service owns audio focus and routing.
        // Keep a local fallback only if Android has not bound the service yet.
        if (callService == null) {
            var restoreMicAfterFocus = false
            callAudioRouter = KumarAudioRouter(ctx) { hasFocus ->
                handler.post {
                    if (!hasFocus) {
                        restoreMicAfterFocus = callSession?.isMicrophoneEnabled == true
                        callSession?.setMicrophoneEnabled(false)
                        callScreen?.setMicrophoneEnabled(false)
                    } else if (restoreMicAfterFocus) {
                        callSession?.setMicrophoneEnabled(true)
                        callScreen?.setMicrophoneEnabled(true)
                        restoreMicAfterFocus = false
                    }
                }
            }.also { it.start() }
        }
        val uiListener = object : KumarCallUiListener {
            override fun onRemoteVideo(track: org.webrtc.VideoTrack) {
                handler.post { callScreen?.attachRemote(track) }
            }
            override fun onPeerState(state: PeerConnection.PeerConnectionState) {
                handler.post { handleCallPeerState(state) }
            }
            override fun onCallError(message: String) {
                handler.post { toast(message) }
            }
            override fun onMicrophoneChanged(enabled: Boolean) {
                handler.post { callScreen?.setMicrophoneEnabled(enabled) }
            }
        }
        callUiListener = uiListener
        callService?.setCallUiListener(uiListener)
        val session = try {
            callService?.createSession(ice) ?: KumarCallSession(ctx, ice,
                onLocalIce = { candidate ->
                    sendCallSignal("ice", JSONObject().put("candidate", candidate.sdp).put("mid", candidate.sdpMid).put("mline", candidate.sdpMLineIndex))
                },
                onRemoteVideo = { track -> handler.post { callScreen?.attachRemote(track) } },
                onState = { state -> handler.post { handleCallPeerState(state) } },
                onError = { message -> handler.post { toast(message) } }
            )
        } catch (e: Exception) {
            toast("Не удалось запустить звонок: " + (e.message ?: "ошибка"))
            finishCall(true)
            return
        }
        callSession = session
        callScreen = KumarCallScreen(ctx, session.eglContext,
            onMic = { session.setMicrophoneEnabled(it) },
            onCamera = { session.setCameraEnabled(it) },
            onSwitchCamera = { session.switchCamera() },
            onAddParticipant = { toast("Групповые WebRTC-звонки ещё подключаются. Пока доступен звонок один на один.") },
            onAudioRoute = { callService?.nextAudioRoute()?.takeIf { it.isNotBlank() } ?: callAudioRouter?.nextRoute().orEmpty() },
            onVideoQuality = { callSession?.cycleVideoQuality().orEmpty() },
            onAdaptiveVideo = { callSession?.setAdaptiveVideoEnabled(!(callSession?.isAdaptiveVideoEnabled ?: false)) ?: false },
            onDiagnostics = { session.networkDiagnostics },
            onHangup = { finishCall(true) }
        ).also {
            it.attachLocal(session.localVideoTrack)
            attachCallView(it)
            outgoingView?.bringToFront() // the outgoing screen stays on top until the peer answers
        }
        if (video) {
            session.setCameraEnabled(true)
            callScreen?.setCameraEnabled(session.isCameraEnabled)
        }
        outgoingView?.let { ring ->
            // Choices made on the outgoing screen before the media session existed.
            if (!ring.micOn) { session.setMicrophoneEnabled(false); callScreen?.setMicrophoneEnabled(false) }
            if (video && !ring.cameraOn) { session.setCameraEnabled(false); callScreen?.setCameraEnabled(false) }
        }
        val queued = pendingSignals.toList()
        pendingSignals.clear()
        queued.forEach { handleCallSignal(it.first, it.second) }
    }

    private fun handleCallPeerState(state: PeerConnection.PeerConnectionState) {
        callScreen?.setCallStatus(state.name)
        if (state == PeerConnection.PeerConnectionState.CONNECTING) outgoingView?.setPhase("СОЕДИНЕНИЕ")
        if (state == PeerConnection.PeerConnectionState.CONNECTED) hideOutgoingCall(true)
        when (state) {
            PeerConnection.PeerConnectionState.CONNECTED -> {
                callConnected = true
                iceRecoveryRunnable?.let { handler.removeCallbacks(it) }
                iceRecoveryRunnable = null
                iceRestartInProgress = false
                cancelCallSetupTimeout()
            }
            PeerConnection.PeerConnectionState.DISCONNECTED -> if (callService == null) scheduleIceRecovery(false)
            PeerConnection.PeerConnectionState.FAILED -> if (callService == null) scheduleIceRecovery(true)
            else -> Unit
        }
    }

    private fun scheduleIceRecovery(immediate: Boolean) {
        if (!callInitiator || activeCallId == null || (iceRestartInProgress && callService == null)) return
        iceRecoveryRunnable?.let { handler.removeCallbacks(it) }
        val task = Runnable {
            iceRecoveryRunnable = null
            restartCallIce()
        }
        iceRecoveryRunnable = task
        handler.postDelayed(task, if (immediate) 0L else 3500L)
    }

    private fun restartCallIce() {
        if (!callInitiator || activeCallId == null || iceRestartInProgress) return
        callService?.let {
            it.restartIce()
            return
        }
        if (socket == null) return
        iceRestartInProgress = true
        callSession?.createIceRestartOffer { offer ->
            if (offer == null) {
                iceRestartInProgress = false
                return@createIceRestartOffer
            }
            sendCallSignal("offer", JSONObject().put("sdp", offer.description).put("type", offer.type.canonicalForm()))
        } ?: run { iceRestartInProgress = false }
    }

    private fun flushPendingCallWire() {
        val ws = socket ?: return
        while (pendingCallWire.isNotEmpty()) {
            if (!ws.send(pendingCallWire.first())) break
            pendingCallWire.removeFirst()
        }
    }

    private fun createCallOffer() {
        callSession?.createOffer { offer ->
            if (offer == null) { finishCall(true); return@createOffer }
            sendCallSignal("offer", JSONObject().put("sdp", offer.description).put("type", offer.type.canonicalForm()))
        }
    }

    private fun handleCallSignal(kind: String, data: JSONObject) {
        val session = callSession
        if (session == null) { pendingSignals.add(kind to data); return }
        when (kind) {
            "offer" -> session.setRemoteDescription(SessionDescription.Type.OFFER, data.optString("sdp")) { ok ->
                if (ok) {
                    remoteSdpReady = true
                    pendingIce.toList().forEach(session::addRemoteIce)
                    pendingIce.clear()
                    session.createAnswer { answer ->
                        if (answer != null) sendCallSignal("answer", JSONObject().put("sdp", answer.description).put("type", answer.type.canonicalForm()))
                    }
                }
            }
            "answer" -> session.setRemoteDescription(SessionDescription.Type.ANSWER, data.optString("sdp")) { ok ->
                if (ok) {
                    remoteSdpReady = true
                    pendingIce.toList().forEach(session::addRemoteIce)
                    pendingIce.clear()
                }
            }
            "ice" -> {
                val candidate = IceCandidate(data.optString("mid"), data.optInt("mline"), data.optString("candidate"))
                if (remoteSdpReady) session.addRemoteIce(candidate) else pendingIce.add(candidate)
            }
        }
    }

    private fun sendCallSignal(kind: String, data: JSONObject) {
        if (activeCallId == null) return
        val service = callService
        if (service != null) {
            service.sendCallSignal(kind, data)
            return
        }
        val id = activeCallId ?: return
        val wire = JSONObject().put("t", "call_signal").put("call_id", id).put("kind", kind).put("data", data).toString()
        val ws = socket
        if (ws == null || !ws.send(wire)) {
            if (pendingCallWire.size >= 256) pendingCallWire.removeFirst()
            pendingCallWire.addLast(wire)
        }
    }

    private fun finishCall(notify: Boolean) {
        val id = activeCallId
        callService?.setSignalingListener(null)
        stopCallForeground()
        activeCallId = null
        callConnected = false
        if (!isAttachedToWindow) unregisterCallActionReceiver()
        cancelCallSetupTimeout()
        if (notify && !id.isNullOrBlank()) callRequest(JSONObject().put("action", "leave").put("call_id", id)) { _, _ -> }
        callScreen?.release()
        val endingScreen = callScreen
        callScreen = null
        hideOutgoingCall()
        detachCallView(endingScreen)
        setCallImmersive(false)
        val endingSession = callSession
        callService?.clearSession(endingSession)
        endingSession?.close()
        callSession = null
        callServiceWaitStartedAt = 0L
        callAudioRouter?.close()
        callAudioRouter = null
        pendingIce.clear()
        pendingSignals.clear()
        remoteSdpReady = false
        callInitiator = false
        iceRecoveryRunnable?.let { handler.removeCallbacks(it) }
        iceRecoveryRunnable = null
        iceRestartInProgress = false
        pendingCallWire.clear()
    }

    private fun armCallSetupTimeout() {
        cancelCallSetupTimeout()
        callConnected = false
        val task = Runnable {
            callSetupTimeout = null
            if (activeCallId != null && !callConnected) {
                toast("Не удалось установить соединение за 45 секунд. Завершаю вызов.")
                finishCall(true)
            }
        }
        callSetupTimeout = task
        handler.postDelayed(task, 45_000L)
    }

    private fun cancelCallSetupTimeout() {
        callSetupTimeout?.let { handler.removeCallbacks(it) }
        callSetupTimeout = null
    }

    private fun connectRealtime() {
        if ((!screenVisible && activeCallId == null) || socket != null || socketConnecting) return
        if (!Auth.isLoggedIn(ctx)) return
        socketConnecting = true
        io.execute {
            var connection: HttpURLConnection? = null
            try {
                val token = Auth.accessToken(ctx)
                if (token.isBlank()) throw IllegalStateException("Not signed in")
                val base = (Brain.prefs(ctx).getString("url", Brain.DEFAULT_SERVER_URL) ?: Brain.DEFAULT_SERVER_URL).trim().trimEnd('/')
                if (!base.startsWith("https://")) throw IllegalStateException("HTTPS required")
                connection = (URL("$base/jarvis/messenger/ws-ticket").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8000
                    readTimeout = 8000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $token")
                }
                val status = connection.responseCode
                val raw = (if (status in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val json = if (raw.isNotBlank()) JSONObject(raw) else JSONObject()
                if (status !in 200..299 || !json.optBoolean("ok")) throw IllegalStateException(json.optString("msg", "Не удалось открыть realtime."))
                val ticket = json.optString("ticket")
                val wsBase = base.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
                val encoded = URLEncoder.encode(ticket, "UTF-8")
                val request = Request.Builder().url("$wsBase/jarvis/messenger/ws?ticket=$encoded").build()
                handler.post {
                    // The Messenger tab may be hidden while a call is active.
                    // Keep the authenticated signalling socket reconnectable until hangup.
                    if (!screenVisible && activeCallId == null) {
                        socketConnecting = false
                        return@post
                    }
                    socket = wsClient.newWebSocket(request, object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            socketConnecting = false
                            reconnectDelay = 2500L
                            handler.post {
                                if (socket === webSocket) {
                                    flushPendingCallWire()
                                    if (activeCallId != null && callInitiator) scheduleIceRecovery(true)
                                    if (screenVisible) loadCurrentScreen()
                                }
                            }
                        }
                        override fun onMessage(webSocket: WebSocket, text: String) {
                            try {
                                val event = JSONObject(text)
                                handler.post { handleRealtimeEvent(event) }
                            } catch (_: Exception) {}
                        }
                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            handler.post {
                                if (socket === webSocket) socket = null
                                socketConnecting = false
                                if (activeCallId != null) callScreen?.setCallStatus("СВЯЗЬ ПОТЕРЯНА • ВОССТАНАВЛИВАЮ")
                                scheduleReconnect()
                            }
                        }
                        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                            handler.post {
                                if (socket === webSocket) socket = null
                                socketConnecting = false
                                if (activeCallId != null) callScreen?.setCallStatus("ПЕРЕПОДКЛЮЧЕНИЕ…")
                                scheduleReconnect()
                            }
                        }
                    })
                }
            } catch (_: Exception) {
                handler.post {
                    socketConnecting = false
                    scheduleReconnect()
                }
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun handleRealtimeEvent(event: JSONObject, fromCallService: Boolean = false) {
        when (event.optString("t")) {
            "hello" -> {
                reconnectDelay = 2500L
                if (fromCallService && activeCallId != null && callInitiator) scheduleIceRecovery(true)
            }
            "call_invite" -> {
                val id = event.optString("call_id")
                val video = event.optBoolean("video")
                val callerName = event.optString("caller_name").trim().ifBlank { "Пользователь Kumar" }
                if (id.isBlank() || id == activeCallId || !pendingIncomingInviteIds.add(id)) return
                handler.post {
                    if (id == activeCallId) {
                        pendingIncomingInviteIds.remove(id)
                        return@post
                    }
                    dialog().setTitle(if (video) "Видеозвонок от $callerName" else "Звонок от $callerName")
                        .setMessage("Входящий вызов. Принять?")
                        .setPositiveButton("Принять") { _, _ ->
                            val required = if (video) arrayOf(
                                android.Manifest.permission.RECORD_AUDIO,
                                android.Manifest.permission.CAMERA
                            ) else arrayOf(android.Manifest.permission.RECORD_AUDIO)
                            val missing = required.filter {
                                ctx.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
                            }
                            if (missing.isNotEmpty()) {
                                (ctx as? Activity)?.requestPermissions(missing.toTypedArray(), 7421)
                                pendingIncomingInviteIds.remove(id)
                                callRequest(JSONObject().put("action", "decline").put("call_id", id)) { _, _ -> }
                                toast("Не хватает разрешения на микрофон или камеру. Разреши доступ и попроси перезвонить.")
                            } else if (startCallForeground(video)) {
                                callRequest(JSONObject().put("action", "join").put("call_id", id)) { data, error ->
                                    if (error != null) {
                                        pendingIncomingInviteIds.remove(id)
                                        stopCallForeground()
                                        toast(error)
                                        return@callRequest
                                    }
                                    pendingIncomingInviteIds.remove(id)
                                    activeCallId = id
                                    callInitiator = false
                                    syncActiveCallWithService()
                                    armCallSetupTimeout()
                                    createCallMedia(data?.optJSONObject("call")?.optJSONArray("ice_servers"), video)
                                }
                            } else {
                                pendingIncomingInviteIds.remove(id)
                            }
                        }.setNegativeButton("Отклонить") { _, _ ->
                            pendingIncomingInviteIds.remove(id)
                            callRequest(JSONObject().put("action", "decline").put("call_id", id)) { _, _ -> }
                        }.setOnCancelListener {
                            pendingIncomingInviteIds.remove(id)
                        }.show()
                }
            }
            "call_joined", "call_signal", "call_left", "call_ended", "call_error" -> {
                if (!fromCallService && event.optString("call_id") == activeCallId) {
                    // Forward the main Messenger socket event as a safety net while the
                    // service-owned socket is connecting. The service deduplicates both paths.
                    callService?.acceptSignalingEvent(event)
                    if (callService != null) return
                }
                when (event.optString("t")) {
                    "call_joined" -> {
                        if (callInitiator && event.optString("call_id") == activeCallId) createCallOffer()
                    }
                    "call_signal" -> if (event.optString("call_id") == activeCallId)
                        handleCallSignal(event.optString("kind"), event.optJSONObject("data") ?: JSONObject())
                    "call_left", "call_ended" -> {
                        val endedId = event.optString("call_id")
                        pendingIncomingInviteIds.remove(endedId)
                        if (endedId == activeCallId) finishCall(false)
                    }
                    "call_error" -> toast(event.optString("msg", "Ошибка звонка."))
                }
            }
            "invalidate", "read", "typing", "conversation" -> {
                val cid = event.optString("conv_id")
                if (activeConvId != null && (cid.isBlank() || cid == activeConvId)) loadMessages(silent = true)
                else loadConversations()
            }
        }
    }

    private fun scheduleReconnect() {
        if (!screenVisible && activeCallId == null) return
        reconnectRunnable?.let { handler.removeCallbacks(it) }
        val delay = reconnectDelay
        reconnectDelay = (reconnectDelay * 2).coerceAtMost(30000L)
        val task = Runnable { connectRealtime() }
        reconnectRunnable = task
        handler.postDelayed(task, delay)
    }

    private fun stopRealtime() {
        reconnectRunnable?.let { handler.removeCallbacks(it) }
        reconnectRunnable = null
        socket?.close(1000, "Messenger hidden")
        socket = null
        socketConnecting = false
    }

    private fun startFallbackRefresh() {
        stopFallbackRefresh()
        val task = object : Runnable {
            override fun run() {
                if (!screenVisible) return
                loadCurrentScreen()
                handler.postDelayed(this, 15000)
            }
        }
        fallbackRunnable = task
        handler.postDelayed(task, 15000)
    }

    private fun stopFallbackRefresh() {
        fallbackRunnable?.let { handler.removeCallbacks(it) }
        fallbackRunnable = null
    }

    private fun showProfile() {
        apiRequest(JSONObject().put("view", true).put("section", "profile")) { data, error ->
            if (error != null) {
                toast(error)
                return@apiRequest
            }
            val user = data?.optJSONObject("user") ?: JSONObject()
            val username = user.optString("username").ifBlank { "не задан" }
            val info = user.optString("name", "Пользователь") + "\nKumar ID: " +
                user.optString("kumar_id", "—") + "\nUsername: @" + username
            dialog().setTitle("Профиль Kumar").setMessage(info).setPositiveButton("OK", null).show()
        }
    }

    private fun showSettings() {
        val themes = arrayOf("Как в системе", "Тёмная", "Светлая")
        val keys = arrayOf("system", "dark", "light")
        val sizes = arrayOf("Мелкий", "Обычный", "Крупный")
        val items = arrayOf(
            "Оформление: " + themes[keys.indexOf(MessengerPrefs.theme(ctx)).coerceAtLeast(0)],
            "Размер текста: " + sizes[when { MessengerPrefs.textScale(ctx) < 0.95f -> 0; MessengerPrefs.textScale(ctx) > 1.05f -> 2; else -> 1 }],
            "Проверить авторизацию и сервер",
            "О приложении (build " + Updater.currentBuild(ctx) + ")"
        )
        dialog().setTitle("Настройки мессенджера").setItems(items) { _, i ->
            when (i) {
                0 -> dialog().setTitle("Оформление").setItems(themes) { _, j ->
                    MessengerPrefs.p(ctx).edit().putString("theme", keys[j]).apply()
                    rebuild()
                }.show()
                1 -> dialog().setTitle("Размер текста").setItems(sizes) { _, j ->
                    MessengerPrefs.p(ctx).edit().putFloat("text_scale", floatArrayOf(0.9f, 1f, 1.15f)[j]).apply()
                    rebuild()
                }.show()
                2 -> checkServer()
                3 -> dialog().setTitle("Kumar Messenger").setMessage(
                    "Jarviss build " + Updater.currentBuild(ctx) + ".\nЛичные диалоги, поиск пользователей и realtime подключены к Kumar API."
                ).setPositiveButton("OK", null).show()
            }
        }.setNegativeButton("Закрыть", null).show()
    }

    private fun messagePreview(message: JSONObject?): String {
        if (message == null) return ""
        return when (message.optString("type", "text")) {
            "image" -> "📷 Фото"
            "voice" -> "🎙 Голосовое сообщение"
            "file" -> "📎 Файл"
            "call" -> callLabel(message, message.has("status") && !message.isNull("status"))
            else -> message.optString("text", "")
        }
    }

    /** Text of a call record: kind, direction/outcome and, for completed calls, the duration. */
    private fun callLabel(message: JSONObject, mine: Boolean): String {
        val call = message.optJSONObject("call") ?: return message.optString("text", "Звонок")
        val icon = if (call.optBoolean("video")) "📹" else "📞"
        val kind = if (call.optBoolean("video")) "видеозвонок" else "звонок"
        val secs = call.optInt("duration")
        val dur = "%d:%02d".format(secs / 60, secs % 60)
        return when (call.optString("outcome")) {
            "completed" -> "$icon ${if (mine) "Исходящий" else "Входящий"} $kind · $dur"
            "declined" -> if (mine) "$icon Собеседник отклонил $kind" else "$icon Ты отклонил $kind"
            "cancelled" -> if (mine) "$icon Отменённый $kind" else "$icon Пропущенный $kind"
            else -> if (mine) "$icon Нет ответа" else "$icon Пропущенный $kind"
        }
    }

    private fun formatTime(seconds: Double): String {
        if (seconds <= 0.0) return ""
        return try {
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date((seconds * 1000).toLong()))
        } catch (_: Exception) { "" }
    }

    private fun dialog() = AlertDialog.Builder(
        ctx,
        if (pal.dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert
    )

    private fun toast(message: String) {
        Toast.makeText(ctx, message, Toast.LENGTH_LONG).show()
    }
}
