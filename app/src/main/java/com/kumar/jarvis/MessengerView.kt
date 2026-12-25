package com.kumar.jarvis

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
import android.net.Uri
import android.media.AudioManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import android.animation.ObjectAnimator
import android.view.animation.AccelerateDecelerateInterpolator
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.MediaMetadataRetriever
import android.widget.ImageView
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
import android.widget.SeekBar
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.VideoEncoderSettings
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ExportException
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
import java.text.BreakIterator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import org.webrtc.PeerConnection
import org.webrtc.IceCandidate
import org.webrtc.SessionDescription

class MPalette(val dark: Boolean, scheme: String = "blood") {
    val bg = if (dark) KumarTheme.background else Color.rgb(246, 243, 246)
    val panel = if (dark) KumarTheme.surface else Color.rgb(255, 255, 255)
    val stroke = when (scheme) {
        "ocean" -> Color.rgb(35, 115, 190)
        "violet" -> Color.rgb(135, 75, 190)
        "emerald" -> Color.rgb(35, 145, 105)
        else -> KumarTheme.alpha(KumarTheme.primary, 130)
    }
    val text = if (dark) KumarTheme.text else Color.rgb(30, 24, 30)
    val muted = if (dark) KumarTheme.muted else Color.rgb(105, 94, 105)
    val accent = when (scheme) {
        "ocean" -> Color.rgb(25, 125, 215)
        "violet" -> Color.rgb(145, 75, 210)
        "emerald" -> Color.rgb(20, 150, 105)
        else -> KumarTheme.accent
    }
    val onAccent = Color.WHITE
    private fun shade(c: Int, f: Float) = Color.rgb((Color.red(c) * f).toInt(), (Color.green(c) * f).toInt(), (Color.blue(c) * f).toInt())
    /** Quieter bubble colours: red stays an accent, not the colour of the whole chat. */
    val bubbleOut = if (!dark) accent else if (scheme == "blood") KumarTheme.primary else shade(accent, 0.72f)
    val bubbleIn = if (dark) KumarTheme.card else Color.rgb(255, 255, 255)
    val glass = if (dark) KumarTheme.alpha(KumarTheme.surface, 238) else Color.argb(240, 255, 255, 255)
    val hair = if (dark) Color.argb(48, 255, 255, 255) else Color.argb(36, 0, 0, 0)
    val cardFill = if (dark) KumarTheme.card else Color.rgb(255, 255, 255)
    val ok = Color.rgb(70, 200, 120)
    val warn = Color.rgb(240, 170, 50)
}

object MessengerPrefs {
    fun p(ctx: Context) = ctx.getSharedPreferences("kumar_messenger", Context.MODE_PRIVATE)
    fun theme(ctx: Context) = p(ctx).getString("theme", "system") ?: "system"
    fun textScale(ctx: Context) = p(ctx).getFloat("text_scale", 1f)
    fun scheme(ctx: Context) = p(ctx).getString("scheme", "blood") ?: "blood"
    fun isDark(ctx: Context): Boolean = when (theme(ctx)) {
        "dark" -> true
        "light" -> false
        else -> (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_NO
    }
}

/** Настоящий клиент Kumar Messenger. REST хранит состояние, WebSocket сообщает об изменениях. */
class MessengerView(private val ctx: Context) : FrameLayout(ctx) {
    private var pal = MPalette(MessengerPrefs.isDark(ctx), MessengerPrefs.scheme(ctx))
    private var filter = "all"
    private var query = ""
    private var serverState = "Подключаюсь к Kumar…"
    private var serverOk: Boolean? = null
    private var conversations = JSONArray()
    private var activeConvId: String? = null
    private var activeKumarAi = false
    private var kumarAiMessages = JSONArray()
    private var kumarAiHost: LinearLayout? = null
    private var kumarAiScroll: ScrollView? = null
    private var kumarAiInput: EditText? = null
    private var activeConversation: JSONObject? = null
    private var messages = JSONArray()
    private var listHost: LinearLayout? = null
    private var searchBox: EditText? = null
    private var peopleResults: List<JSONObject> = emptyList()
    private var peopleQuery = ""
    private var peopleLoading = false
    private var messageHits: List<JSONObject> = emptyList()
    private var searchRunnable: Runnable? = null
    private var replyTo: JSONObject? = null
    private var replyBar: LinearLayout? = null
    private val messageViews = HashMap<String, View>()
    private var headerSubtitle: TextView? = null
    private var peerTyping = false
    private var typingClear: Runnable? = null
    private var peerKey = ""
    private var peerKeyState = E2ee.Pin.NEW
    private var e2eeReady = false
    private var lockButton: TextView? = null
    private val decrypted = HashMap<String, JSONObject?>()
    private val decrypting = mutableSetOf<String>()
    private var decryptRenderPending = false
    private var myKeyPublished = false
    private var keyBootstrapPending = false
    private var messagesHost: LinearLayout? = null
    private var messagesScroll: ScrollView? = null
    private var pinnedMessageBar: LinearLayout? = null
    private var chatInput: EditText? = null
    private var recordingPanel: LinearLayout? = null
    private var recordingWaveform: KumarWaveformView? = null
    private var recordingCaption: TextView? = null
    private var recordingGestureActive = false
    private var recordingCancelled = false
    private var recordingStartX = 0f
    private var recordingStartY = 0f
    private var recordingLocked = false
    private var recordingHint: TextView? = null
    private var recordingCancelButton: TextView? = null
    private var recordingSendButton: TextView? = null
    private var recordingFlipButton: TextView? = null
    private var recordingActionButton: View? = null
    private var recordingLongPressTriggered = false
    private var pendingRecordingStart: Runnable? = null
    private var videoCaptureMode = false
    private var recordModeButton: ImageView? = null
    private var videoCamera: android.hardware.Camera? = null
    private var videoRecorder: MediaRecorder? = null
    private var videoFrontFacing = true
    private val videoSegmentFiles = mutableListOf<java.io.File>()
    private var videoPreview: android.view.TextureView? = null
    private var videoPreviewSurface: android.view.Surface? = null
    private var videoPreviewReady = false
    private var videoPendingStart = false
    private var videoStopRequested = false
    private var videoStopShouldSend = true
    private var videoPendingCid = ""
    private var videoOutputFile: java.io.File? = null
    private var videoStartedAt = 0L
    private var screenVisible = false
    private var chatsTitleTapCount = 0
    private var chatsTitleLastTapAt = 0L
    private var pendingAdminAvatarPick = false
    private var pendingGroupAvatarConvId: String? = null
    private val snowmanAnimations = mutableSetOf<String>()
    private val snowmanViews = mutableMapOf<String, TextView>()
    private val snowmanIdleAnimations = mutableMapOf<String, ObjectAnimator>()
    private val historyBackfills = mutableSetOf<String>()
    private val chatPreloadInFlight = mutableSetOf<String>()
    private val chatPreloadLastAt = mutableMapOf<String, Long>()
    private var chatPreloadRunning = false
    private var lastListRenderSignature = ""
    private var lastListRenderHost: LinearLayout? = null
    private var lastMessageRenderSignature = ""
    private var lastMessageRenderConversation = ""
    private var lastMessageRenderHost: LinearLayout? = null
    private val imageDecodeInFlight = mutableSetOf<String>()
    private val imageDecodeTargets = mutableMapOf<String, MutableList<ImageView>>()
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
    private var activeCallConvId: String? = null
    private val incomingCallConvIds = mutableMapOf<String, String>()
    private var activeCallVideo = false
    private var systemPipActive = false
    private var miniBeforeSystemPip = false
    private var introGreetingGeneration = 0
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
                syncActiveCallWithService()
                val serviceSession = binder.activeSession()
                if (callSession != null && serviceSession !== callSession) {
                    callService?.adoptSession(callSession!!)
                    callAudioRouter?.close()
                    callAudioRouter = null
                } else if (callSession == null && binder.activeCallId() != null && serviceSession != null) {
                    restoreActiveCallFromService(binder, serviceSession)
                } else if (callSession == null && binder.activeCallId() != null && binder.isGroupMeshActive()) {
                    restoreGroupActiveCallFromService(binder)
                }
                callUiListener?.let { callService?.setCallUiListener(it) }
            }
        }
        override fun onServiceDisconnected(name: ComponentName?) { callService = null }
    }
    private var callServiceBindingRequested = false
    private var callScreen: KumarCallScreen? = null
    private var miniCallHost: FrameLayout? = null
    private var musicPanel: KumarMusicRoomView? = null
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
    // Messenger REST, profile loading, media work and key recovery must not block one another.
    // A small bounded pool keeps requests concurrent without creating an unbounded thread per action.
    private val io = ThreadPoolExecutor(4, 4, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue<Runnable>(),
        ThreadPoolExecutor.DiscardPolicy())
    private val wsClient = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    var onPalette: (MPalette) -> Unit = {}
    var onOwnProfileUpdated: (() -> Unit)? = null
    var onOpenMarket: (() -> Unit)? = null
    var onOpenAppSettings: (() -> Unit)? = null
    var onOpenTree: (() -> Unit)? = null
    var onConversationVisibilityChanged: ((Boolean) -> Unit)? = null
    var onFestiveThemeChanged: ((Boolean) -> Unit)? = null

    fun openMessengerSettings() = showSettings()
    private var ownProfile: JSONObject? = null
    private var ownProfileLoaded = false
    private var ownProfileLoading = false
    private var ownProfileRefreshPending = false
    private var ownAvatarHost: FrameLayout? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun sp(base: Float) = base * MessengerPrefs.textScale(ctx)
    private fun round(color: Int, r: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(r).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }
    private fun accentGradient(r: Int) = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(pal.accent, pal.bubbleOut)).apply {
        cornerRadius = dp(r).toFloat()
    }

    /** Message bubble with a tighter corner on the sender's side. */
    private fun bubbleShape(mine: Boolean, grouped: Boolean) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        if (mine) intArrayOf(pal.bubbleOut, shadeColor(pal.bubbleOut, 0.82f)) else intArrayOf(pal.bubbleIn, pal.bubbleIn)
    ).apply {
        val big = dp(20).toFloat()
        val small = dp(6).toFloat()
        val top = if (grouped) small else big
        cornerRadii = if (mine) floatArrayOf(big, big, top, top, small, small, big, big)
            else floatArrayOf(top, top, big, big, big, big, small, small)
        if (!mine) setStroke(dp(1), pal.hair)
    }

    private fun shadeColor(c: Int, f: Float) = Color.rgb((Color.red(c) * f).toInt(), (Color.green(c) * f).toInt(), (Color.blue(c) * f).toInt())

    private fun tv(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        text = s
        textSize = sp(size)
        setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
    }
    /** Flat vector icon button without a frame: the minimal look used in headers and the composer. */
    private fun flatIcon(res: Int, desc: String, tint: Int = pal.text, action: () -> Unit) = ImageView(ctx).apply {
        setImageResource(res)
        setColorFilter(tint)
        setPadding(dp(10), dp(10), dp(10), dp(10))
        contentDescription = desc
        background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(Color.argb(50, 255, 255, 255)), null,
            GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) })
        setOnClickListener { action() }
    }

    private var actionButton: ImageView? = null

    /** One smart button: microphone while the field is empty, send when there is text, stop while recording. */
    private fun refreshActionButton() {
        val b = actionButton ?: return
        val hasText = chatInput?.text?.toString()?.isNotBlank() == true
        val recording = recorder != null || videoRecorder != null || videoPendingStart
        recordModeButton?.apply {
            visibility = if (hasText || recording) View.GONE else View.VISIBLE
            setImageResource(if (videoCaptureMode) R.drawable.ic_mic else R.drawable.ic_video)
            setColorFilter(if (videoCaptureMode) pal.onAccent else pal.muted)
            background = if (videoCaptureMode) round(pal.accent, 20) else round(pal.panel, 20, pal.hair)
            contentDescription = if (videoCaptureMode) "Переключить на запись голосового" else "Переключить на запись видеокружка"
        }
        b.setImageResource(when {
            recording -> R.drawable.ic_stop
            hasText -> R.drawable.ic_send
            videoCaptureMode -> R.drawable.ic_video
            else -> R.drawable.ic_mic
        })
        val filled = recording || hasText || videoCaptureMode
        b.setColorFilter(if (filled) pal.onAccent else pal.muted)
        b.background = if (filled) round(if (recording) KumarTheme.accent else pal.accent, 24) else null
        b.setPadding(dp(11), dp(11), dp(11), dp(11))
        b.contentDescription = when {
            recording -> "Запись идёт. Отпусти, чтобы отправить, или смахни влево, чтобы удалить"
            hasText -> "Отправить сообщение"
            else -> if (videoCaptureMode) "Удерживай, чтобы записать видеокружок" else "Удерживай, чтобы записать голосовое сообщение"
        }
    }

    private fun conversationById(id: String): JSONObject? {
        for (i in 0 until conversations.length()) {
            val item = conversations.optJSONObject(i) ?: continue
            if (item.optString("id") == id) return item
        }
        return null
    }

    private fun isPinned(id: String) = conversationById(id)?.optBoolean("pinned") == true
    private fun isFavorite(id: String) = conversationById(id)?.optBoolean("favorite") == true

    private fun togglePin(id: String) {
        apiRequest(JSONObject().put("action", "pin_conv").put("conv_id", id)
            .put("enabled", !isPinned(id))) { _, error ->
            if (error != null) toast(error) else loadConversations()
        }
    }

    private fun toggleFavorite(id: String) {
        apiRequest(JSONObject().put("action", "favorite_conv").put("conv_id", id)
            .put("enabled", !isFavorite(id))) { _, error ->
            if (error != null) toast(error) else loadConversations()
        }
    }

    private fun toggleArchive(id: String, archived: Boolean) {
        apiRequest(JSONObject().put("action", "archive").put("conv_id", id)
            .put("enabled", !archived)) { _, error ->
            if (error != null) toast(error) else loadConversations()
        }
    }

    private fun showConvMenu(conv: JSONObject) {
        val id = conv.optString("id")
        val labels = arrayOf(
            "Открыть чат",
            if (isPinned(id)) "Открепить чат" else "Закрепить чат",
            if (isFavorite(id)) "Убрать из избранного" else "В избранное",
            if (conv.optBoolean("archived")) "Вернуть из архива" else "В архив"
        )
        dialog().bottom().setTitle(conv.optString("title", "Чат")).setItems(labels) { _, i ->
            when (i) {
                0 -> openConversation(conv)
                1 -> togglePin(id)
                2 -> toggleFavorite(id)
                3 -> toggleArchive(id, conv.optBoolean("archived"))
            }
        }.show()
    }

    private fun dayLabel(seconds: Double): String {
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = (seconds * 1000).toLong() }
        val now = java.util.Calendar.getInstance()
        fun same(a: java.util.Calendar, b: java.util.Calendar) =
            a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR) && a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)
        if (same(cal, now)) return "Сегодня"
        now.add(java.util.Calendar.DAY_OF_YEAR, -1)
        if (same(cal, now)) return "Вчера"
        return SimpleDateFormat("d MMMM", Locale.getDefault()).format(cal.time)
    }

    private fun showChatMenu() {
        val dm = isDm()
        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        fun item(label: String, run: () -> Unit) { labels += label; actions += run }
        val convType = activeConversation?.optString("type")
        if (dm) item("Профиль собеседника") { showUserProfile(peerId()) }
        else if (convType == "group") {
            item("О группе") { showConversationInfo() }
            item("Добавить участников") { showGroupMemberIdsDialog() }
            item("Покинуть группу") {
                val cid = activeConvId ?: return@item
                dialog().setTitle("Покинуть группу?").setMessage("Ты больше не будешь получать сообщения этой группы.")
                    .setNegativeButton("Отмена", null).setPositiveButton("Выйти") { _, _ ->
                        apiRequest(JSONObject().put("action", "leave").put("conv_id", cid)) { _, error ->
                            if (error != null) toast(error) else {
                                activeConversation = null; activeConvId = null; build(); loadConversations()
                            }
                        }
                    }.show()
            }
        } else item("О Kumar CHAT") { showConversationInfo() }
        item("📌  Закреплённые сообщения") { showPinnedMessages() }
        item("Уведомления чата") { showNotificationSettings() }
        item("Поиск по чату") { showChatSearch() }
        item("Kumar Music") { showMusicRoomForCurrentChat() }
        item("Исчезающие сообщения") { showSecurityMenu() }
        dialog().bottom().setItems(labels.toTypedArray()) { _, i -> actions[i]() }.show()
    }

    // ---- profile of another user, same card as the bottom "Профиль" tab ----
    private var peerProfileOverlay: FrameLayout? = null

    private fun closeUserProfile() {
        peerProfileOverlay?.let { (it.parent as? ViewGroup)?.removeView(it) }
        peerProfileOverlay = null
    }

    private fun loadPeerRelationship(targetId: Long, host: LinearLayout) {
        host.removeAllViews()
        host.addView(tv("Загружаю действия профиля…", 12f, pal.muted))
        apiRequest(JSONObject().put("view", true).put("section", "relation").put("target", targetId)) { data, error ->
            if (error != null) {
                host.removeAllViews()
                host.addView(tv("Не удалось загрузить связь: $error", 12f, pal.muted))
                return@apiRequest
            }
            val relation = data?.optJSONObject("relation") ?: JSONObject()
            host.removeAllViews()
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = round(pal.panel, 18, pal.stroke)
            }
            card.addView(tv("СВЯЗЬ", 10.5f, pal.accent, true))
            fun action(label: String, primary: Boolean = false, callback: () -> Unit) =
                Glass.pillButton(ctx, label, primary, callback).apply { textSize = 11f }
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val friends = relation.optBoolean("friends")
            val pendingOut = relation.optBoolean("pending_out")
            val pendingIn = relation.optBoolean("pending_in")
            val blockedByMe = relation.optBoolean("blocked_by_me")
            val blocked = relation.optBoolean("blocked")
            when {
                friends -> {
                    row.addView(action("✓ Вы друзья", false) { toast("Вы уже друзья.") },
                        LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
                    row.addView(action("Удалить", false) {
                        apiRequest(JSONObject().put("action", "friend_remove").put("target", targetId)) { _, err ->
                            if (err != null) toast(err) else { toast("Пользователь удалён из друзей."); loadPeerRelationship(targetId, host) }
                        }
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }
                pendingOut -> row.addView(action("Заявка отправлена", false) { toast("Заявка уже ожидает ответа.") }, LinearLayout.LayoutParams(-1, -2))
                pendingIn -> row.addView(action("Принять заявку", true) {
                    val requestId = relation.optString("request_id")
                    apiRequest(JSONObject().put("action", "friend_accept").put("target", targetId)
                        .put("request_id", requestId)) { _, err ->
                        if (err != null) toast(err) else { toast("Теперь вы друзья!"); loadPeerRelationship(targetId, host) }
                    }
                }, LinearLayout.LayoutParams(-1, -2))
                blocked -> row.addView(action("Взаимодействие ограничено", false) { toast("Между аккаунтами есть блокировка.") }, LinearLayout.LayoutParams(-1, -2))
                else -> row.addView(action("＋ Добавить в друзья", true) {
                    apiRequest(JSONObject().put("action", "friend_request").put("target", targetId)) { _, err ->
                        if (err != null) toast(err) else { toast("Заявка отправлена."); loadPeerRelationship(targetId, host) }
                    }
                }, LinearLayout.LayoutParams(-1, -2))
            }
            card.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
            if (!blocked || blockedByMe) {
                val secondary = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val following = relation.optBoolean("following")
                secondary.addView(action(if (following) "Отписаться" else "Подписаться", false) {
                    val verb = if (following) "unfollow" else "follow"
                    apiRequest(JSONObject().put("action", verb).put("target", targetId)) { _, err ->
                        if (err != null) toast(err) else { toast(if (following) "Подписка отменена." else "Подписка оформлена."); loadPeerRelationship(targetId, host) }
                    }
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
                secondary.addView(action(if (blockedByMe) "Разблокировать" else "Заблокировать", false) {
                    val verb = if (blockedByMe) "unblock" else "block"
                    apiRequest(JSONObject().put("action", verb).put("target", targetId)) { _, err ->
                        if (err != null) toast(err) else { toast(if (blockedByMe) "Пользователь разблокирован." else "Пользователь заблокирован."); loadPeerRelationship(targetId, host) }
                    }
                }, LinearLayout.LayoutParams(0, -2, 1f))
                card.addView(secondary, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
            }
            host.addView(card)
        }
    }

    private fun resolveSharedMediaMessage(message: JSONObject, conversationId: String, peerPublicKey: String): JSONObject? {
        if (message.optString("type") != "e2e") return message
        if (peerPublicKey.isBlank()) return null
        val plain = E2ee.decrypt(ctx, peerPublicKey, conversationId, message.optString("text")) ?: return null
        val payload = try { JSONObject(plain) } catch (_: Exception) { return null }
        val copy = try { JSONObject(message.toString()) } catch (_: Exception) { return null }
        copy.put("type", payload.optString("t", "text"))
        copy.put("text", payload.optString("text"))
        payload.optJSONObject("media")?.let { copy.put("media", it) } ?: copy.remove("media")
        return copy
    }

    private fun loadSharedMedia(targetId: Long, host: LinearLayout) {
        host.removeAllViews()
        host.addView(tv("Ищу фото и видео из вашей переписки…", 12f, pal.muted))
        fun findConversation(list: JSONArray) {
            val conversation = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
                .firstOrNull { it.optString("type") == "dm" && it.optJSONObject("peer")?.optLong("id", 0L) == targetId }
            val convId = conversation?.optString("id").orEmpty()
            if (convId.isBlank()) {
                renderSharedMedia(host, emptyList(), "У вас пока нет личной переписки с этим пользователем.")
                return
            }
            apiRequest(JSONObject().put("view", true).put("section", "e2ee_key").put("user_id", targetId)) { keyData, keyError ->
                val peerKey = if (keyError == null) keyData?.optString("key").orEmpty() else ""
                val found = mutableListOf<JSONObject>()
                fun page(beforeId: String?, pageNumber: Int) {
                    val request = JSONObject().put("view", true).put("section", "messages")
                        .put("conv_id", convId).put("limit", 40)
                    beforeId?.takeIf { it.isNotBlank() }?.let { request.put("before_id", it) }
                    apiRequest(request) { pageData, pageError ->
                        if (pageError != null) {
                            renderSharedMedia(host, found, "Не удалось дочитать историю: $pageError")
                            return@apiRequest
                        }
                        val rows = pageData?.optJSONArray("messages") ?: JSONArray()
                        for (i in 0 until rows.length()) {
                            if (found.size >= 24) break
                            val raw = rows.optJSONObject(i) ?: continue
                            if (raw.optBoolean("deleted")) continue
                            val decoded = resolveSharedMediaMessage(raw, convId, peerKey) ?: continue
                            val type = decoded.optString("type")
                            val media = decoded.optJSONObject("media") ?: continue
                            val mime = media.optString("mime").lowercase()
                            val isPhoto = type == "image" || mime.startsWith("image/")
                            val isVideo = mime.startsWith("video/")
                            if (isPhoto || isVideo) {
                                decoded.put("_gallery_kind", if (isVideo) "video" else "image")
                                found += decoded
                            }
                        }
                        val firstId = rows.optJSONObject(0)?.optString("id").orEmpty()
                        val hasMore = pageData?.optBoolean("has_more") == true
                        if (hasMore && firstId.isNotBlank() && pageNumber < 12 && found.size < 24) {
                            page(firstId, pageNumber + 1)
                        } else {
                            found.sortByDescending { it.optDouble("created", 0.0) }
                            renderSharedMedia(host, found,
                                if (peerKey.isBlank()) "Часть защищённых вложений нельзя показать без ключа собеседника на этом устройстве." else "")
                        }
                    }
                }
                page(null, 0)
            }
        }
        val cached = conversations
        if (cached.length() > 0) findConversation(cached)
        else apiRequest(JSONObject().put("view", true).put("section", "list")) { listData, error ->
            if (error != null) renderSharedMedia(host, emptyList(), "Не удалось загрузить список диалогов: $error")
            else {
                val list = listData?.optJSONArray("conversations") ?: JSONArray()
                conversations = list
                findConversation(list)
            }
        }
    }

    private fun renderSharedMedia(host: LinearLayout, items: List<JSONObject>, note: String) {
        host.removeAllViews()
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = round(pal.panel, 18, pal.stroke)
        }
        card.addView(tv("ОБЩИЕ ВЛОЖЕНИЯ", 10.5f, pal.accent, true))
        card.addView(tv("Фото и видео из личного чата · ${items.size}", 12f, pal.muted).apply {
            setPadding(0, dp(4), 0, dp(9))
        })
        if (items.isEmpty()) {
            card.addView(tv(note.ifBlank { "Фото и видео пока не отправляли." }, 12f, pal.muted))
        } else {
            var index = 0
            while (index < items.size) {
                val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                for (offset in 0..1) {
                    val item = items.getOrNull(index + offset) ?: continue
                    val video = item.optString("_gallery_kind") == "video"
                    val media = item.optJSONObject("media") ?: JSONObject()
                    val tile = FrameLayout(ctx).apply {
                        background = round(pal.bg, 13, pal.stroke)
                        isClickable = true
                        isFocusable = true
                        setOnClickListener { showSharedMediaItem(item) }
                    }
                    if (video) {
                        val videoInfo = LinearLayout(ctx).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER
                            addView(tv("▶", 27f, pal.accent, true))
                            addView(tv("ВИДЕО", 10f, pal.text, true))
                            addView(tv(media.optString("name").ifBlank { "Видео" }, 9.5f, pal.muted).apply {
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            })
                        }
                        tile.addView(videoInfo, FrameLayout.LayoutParams(-1, dp(112)))
                    } else {
                        try {
                            val bytes = Base64.decode(media.optString("data"), Base64.DEFAULT)
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                            var sample = 1
                            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 420) sample *= 2
                            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                                BitmapFactory.Options().apply { inSampleSize = sample })
                            if (bitmap != null) tile.addView(ImageView(ctx).apply {
                                setImageBitmap(bitmap)
                                scaleType = ImageView.ScaleType.CENTER_CROP
                            }, FrameLayout.LayoutParams(-1, dp(112)))
                            else tile.addView(tv("📷 Фото", 13f, pal.muted).apply { gravity = Gravity.CENTER },
                                FrameLayout.LayoutParams(-1, dp(112)))
                        } catch (_: Exception) {
                            tile.addView(tv("📷 Фото", 13f, pal.muted).apply { gravity = Gravity.CENTER },
                                FrameLayout.LayoutParams(-1, dp(112)))
                        }
                    }
                    row.addView(tile, LinearLayout.LayoutParams(0, dp(112), 1f).apply {
                        if (offset == 0) rightMargin = dp(5) else leftMargin = dp(5)
                        bottomMargin = dp(8)
                    })
                }
                card.addView(row)
                index += 2
            }
        }
        host.addView(card)
    }

    private fun showSharedMediaItem(item: JSONObject) {
        val media = item.optJSONObject("media") ?: return
        val kind = item.optString("_gallery_kind")
        val date = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
            .format(Date((item.optDouble("created", 0.0) * 1000).toLong()))
        if (kind == "video") {
            try {
                val bytes = Base64.decode(media.optString("data"), Base64.DEFAULT)
                if (bytes.isEmpty()) { toast("Видео недоступно."); return }
                val mime = media.optString("mime").lowercase()
                val ext = when (mime) {
                    "video/webm" -> "webm"
                    "video/3gpp" -> "3gp"
                    else -> "mp4"
                }
                val file = java.io.File(ctx.cacheDir, "shared_video_${item.optString("id")}.$ext")
                if (!file.exists() || file.length() != bytes.size.toLong()) file.writeBytes(bytes)
                val player = android.widget.VideoView(ctx).apply {
                    setVideoPath(file.absolutePath)
                    layoutParams = LinearLayout.LayoutParams(-1, dp(250))
                }
                val dialog = GlassDialog.Builder(ctx).setTitle("Видео из переписки · $date")
                    .setView(player).setNegativeButton("Закрыть").create()
                dialog.setOnDismissListener { try { player.stopPlayback() } catch (_: Exception) {} }
                dialog.show()
                player.setOnPreparedListener { it.start() }
                player.setOnErrorListener { _, _, _ -> toast("Этот видеоформат не поддерживается проигрывателем Android."); true }
            } catch (_: Exception) { toast("Не удалось открыть видео.") }
        } else {
            val bytes = try { Base64.decode(media.optString("data"), Base64.DEFAULT) } catch (_: Exception) { return }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return
            val preview = ImageView(ctx).apply {
                setImageBitmap(bitmap)
                adjustViewBounds = true
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(pal.bg)
            }
            GlassDialog.Builder(ctx).setTitle("Фото из переписки · $date").setView(preview)
                .setPositiveButton("Закрыть").show()
        }
    }

    private fun showUserProfile(userId: Long) {
        if (userId == 0L) return
        closeUserProfile()
        val overlay = FrameLayout(ctx).apply { setBackgroundColor(pal.bg); isClickable = true }
        val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(8), dp(14), dp(20)) }
        val peerScroll = ScrollView(ctx).apply { isFillViewport = true; addView(column) }
        overlay.addView(KumarPull.wrap(peerScroll) { showUserProfile(userId) }, FrameLayout.LayoutParams(-1, -1))
        val header = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(flatIcon(R.drawable.ic_back, "Назад") { closeUserProfile() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        header.addView(tv("Профиль", 18f, pal.text, true).apply { setPadding(dp(6), 0, 0, 0) })
        column.addView(header)
        column.addView(tv("Загружаю профиль…", 14f, pal.muted).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(80), dp(16), dp(16)) })
        peerProfileOverlay = overlay
        addView(overlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        overlay.bringToFront()
        Glass.appear(overlay, 24)
        apiRequest(JSONObject().put("view", true).put("section", "profile").put("user_id", userId)) { data, error ->
            if (peerProfileOverlay !== overlay) return@apiRequest
            column.removeAllViews()
            column.addView(header)
            if (error != null) {
                column.addView(tv(error, 14f, pal.muted).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(60), dp(16), dp(16)) })
                column.addView(Glass.pillButton(ctx, "Повторить", true) { showUserProfile(userId) }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
                return@apiRequest
            }
            val user = data?.optJSONObject("user") ?: JSONObject()
            column.addView(profileCard(user, false), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            val relationHost = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            column.addView(relationHost, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            loadPeerRelationship(userId, relationHost)
            val mediaHost = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            column.addView(mediaHost, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            loadSharedMedia(userId, mediaHost)
            val inThisChat = activeConversation?.optJSONObject("peer")?.optLong("id", 0L) == userId
            column.addView(Glass.pillButton(ctx, if (inThisChat) "Вернуться в чат" else "Написать", true) {
                closeUserProfile()
                if (!inThisChat) openDm(userId)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }
    }

    private fun iconButton(symbol: String, desc: String, action: () -> Unit) = TextView(ctx).apply {
        text = symbol
        textSize = 18f
        gravity = Gravity.CENTER
        setTextColor(pal.text)
        background = round(pal.panel, 20, pal.stroke)
        contentDescription = desc
        setOnClickListener { action() }
        Glass.pressable(this)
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

    private fun restoreGroupActiveCallFromService(binder: KumarCallService.LocalBinder) {
        val id = binder.activeCallId() ?: return
        val eglContext = binder.groupEglContext() ?: return
        activeCallId = id
        callInitiator = binder.activeCallInitiator()
        activeCallVideo = binder.activeCallVideo()
        val listener = object : KumarCallUiListener {
            override fun onRemoteVideo(track: org.webrtc.VideoTrack) {}
            override fun onParticipantVideo(uid: Int, track: org.webrtc.VideoTrack) {
                handler.post { callScreen?.setParticipantVideo(uid, track) }
            }
            override fun onParticipantState(uid: Int, state: PeerConnection.PeerConnectionState) {
                handler.post {
                    callScreen?.setParticipantVideo(uid, null)
                    if (state == PeerConnection.PeerConnectionState.CONNECTED) {
                        callConnected = true
                        cancelCallSetupTimeout()
                        callScreen?.setCallStatus("CONNECTED")
                    }
                }
            }
            override fun onParticipantLeft(uid: Int) { handler.post { callScreen?.removeParticipant(uid) } }
            override fun onCameraChanged(enabled: Boolean) {
                handler.post { callScreen?.setCameraEnabled(enabled) }
            }
            override fun onPeerState(state: PeerConnection.PeerConnectionState) {}
            override fun onCallError(message: String) { handler.post { toast(message) } }
            override fun onMicrophoneChanged(enabled: Boolean) {
                handler.post { callScreen?.setMicrophoneEnabled(enabled) }
            }
        }
        callUiListener = listener
        binder.setCallUiListener(listener)
        callScreen = KumarCallScreen(
            ctx, eglContext,
            onMic = { binder.setGroupMicrophoneEnabled(it) },
            onCamera = { enabled ->
                if (enabled && ctx.checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    callScreen?.setCameraEnabled(false)
                    (ctx as? Activity)?.requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 7422)
                    toast("Разреши доступ к камере и нажми кнопку камеры ещё раз.")
                } else binder.setGroupCameraEnabled(enabled)
            },
            onSwitchCamera = { binder.switchGroupCamera() },
            onAddParticipant = { showCallInviteDialog() },
            onAudioRoute = { binder.nextAudioRoute() },
            onVideoQuality = { "АВТО" },
            onAdaptiveVideo = { false },
            onDiagnostics = { "ГРУППОВОЙ ЗВОНОК • MESH" },
            onHangup = { finishCall(true) },
            groupCall = true
        ).also { screen ->
            screen.attachLocal(binder.groupLocalVideoTrack())
            screen.setMicrophoneEnabled(binder.groupMicrophoneEnabled())
            screen.setCameraEnabled(binder.groupCameraEnabled())
            binder.groupRemoteVideos().forEach { (uid, track) -> screen.setParticipantVideo(uid, track) }
            screen.setCallStatus("ГРУППОВОЙ ЗВОНОК")
            attachCallView(screen)
        }
        if (callConnected) cancelCallSetupTimeout() else armCallSetupTimeout()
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
        activeCallVideo = binder.activeCallVideo()
        val listener = object : KumarCallUiListener {
            override fun onRemoteVideo(track: org.webrtc.VideoTrack) {
                handler.post { callScreen?.attachRemote(track) }
            }
            override fun onParticipantVideo(uid: Int, track: org.webrtc.VideoTrack) {
                handler.post { callScreen?.setParticipantVideo(uid, track) }
            }
            override fun onParticipantState(uid: Int, state: PeerConnection.PeerConnectionState) {
                handler.post {
                    callScreen?.setParticipantVideo(uid, null)
                    if (state == PeerConnection.PeerConnectionState.CONNECTED) {
                        handleCallPeerState(PeerConnection.PeerConnectionState.CONNECTED)
                    } else if (callService?.groupPeerIds()?.isEmpty() == true) {
                        handleCallPeerState(state)
                    }
                }
            }
            override fun onParticipantLeft(uid: Int) { handler.post { callScreen?.removeParticipant(uid) } }
            override fun onCameraChanged(enabled: Boolean) {
                handler.post { callScreen?.setCameraEnabled(enabled) }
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
            onCamera = { setDirectCallCamera(session, it) },
            onSwitchCamera = { session.switchCamera() },
            onAddParticipant = { showCallInviteDialog() },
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
        if (video && !session.isCameraEnabled) setDirectCallCamera(session, true)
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
        stopVoicePlayback()
        if (recorder != null) stopRecording(recordingActionButton ?: actionButton ?: View(ctx), false, activeConvId.orEmpty())
        if (videoRecorder != null || videoPendingStart) finishVideoCircleRecording(false, videoPendingCid)
        callService?.setCallUiListener(null)
        introGreetingGeneration++
        stopIntroGreeting()
        super.onDetachedFromWindow()
    }

    fun palette() = pal

    /** Frees the socket, timers and threads when the activity is destroyed. A live call keeps them. */
    fun dispose() {
        if (activeCallId != null) return
        screenVisible = false
        stopRealtime()
        stopFallbackRefresh()
        handler.removeCallbacksAndMessages(null)
        unregisterCallActionReceiver()
        io.shutdown()
    }

    /** No polling while the app is in the background; FCM covers delivery there. */
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (!screenVisible) return
        if (visibility == View.VISIBLE) {
            if (fallbackRunnable == null) { loadCurrentScreen(); connectRealtime(); startFallbackRefresh() }
        } else stopFallbackRefresh()
    }

    /** Back first collapses an active call, then returns from a chat to the conversation list. */
    fun handleBackPressed(): Boolean {
        if (peerProfileOverlay != null) { closeUserProfile(); return true }
        if (activeKumarAi) { closeKumarAiChat(); return true }
        if (activeConvId == null && searchBox?.visibility == View.VISIBLE) { toggleSearch(); return true }
        if (musicPanel != null) {
            musicPanel?.closePanel()
            return true
        }
        if (activeCallId != null && callScreen != null && miniCallHost == null) {
            collapseCallView()
            return true
        }
        if (activeConvId != null) {
            closeConversation()
            return true
        }
        return false
    }

    private fun collapseCallView() {
        val screen = callScreen ?: return
        screen.setCompactMode(true)
        (screen.parent as? ViewGroup)?.removeView(screen)
        val mini = FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                setColor(Color.rgb(15, 4, 9)); cornerRadius = dp(18).toFloat()
                setStroke(dp(1), pal.accent)
            }
            clipChildren = true
            clipToPadding = true
            elevation = dp(12).toFloat()
        }
        mini.addView(screen, FrameLayout.LayoutParams(-1, -1))
        // Transparent gesture layer: no controls cover the remote video in compact mode.
        val gestureLayer = View(ctx).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            var downX = 0f
            var downY = 0f
            var startX = 0f
            var startY = 0f
            var dragged = false
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX; downY = event.rawY
                        startX = mini.x; startY = mini.y
                        dragged = false
                        true
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downX
                        val dy = event.rawY - downY
                        if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > dp(5)) dragged = true
                        if (dragged) {
                            val maxX = (this@MessengerView.width - mini.width).coerceAtLeast(0).toFloat()
                            val maxY = (this@MessengerView.height - mini.height).coerceAtLeast(0).toFloat()
                            mini.x = (startX + dx).coerceIn(0f, maxX)
                            mini.y = (startY + dy).coerceIn(0f, maxY)
                        }
                        true
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        if (!dragged) expandCallView() else {
                            // Snap the mini window to the nearest side.
                            val right = (this@MessengerView.width - mini.width - dp(10)).coerceAtLeast(0).toFloat()
                            val target = if (mini.x + mini.width / 2f < this@MessengerView.width / 2f) dp(10).toFloat() else right
                            mini.animate().x(target).setDuration(200).start()
                        }
                        true
                    }
                    android.view.MotionEvent.ACTION_CANCEL -> true
                    else -> true
                }
            }
        }
        mini.addView(gestureLayer, FrameLayout.LayoutParams(-1, -1))
        addView(mini, LayoutParams(dp(154), dp(218), Gravity.TOP or Gravity.END).apply {
            setMargins(0, dp(66), dp(10), 0)
        })
        miniCallHost = mini
        setCallImmersive(false)
        mini.bringToFront()
        Glass.appear(mini, -12)
    }

    fun hasActiveVideoCall(): Boolean = activeCallId != null && activeCallVideo && callScreen != null

    /** Put the live call renderer in the Activity content so Android PiP displays video. */
    fun prepareForSystemPip(): Boolean {
        if (!hasActiveVideoCall()) return false
        val screen = callScreen ?: return false
        miniBeforeSystemPip = miniCallHost != null
        miniCallHost?.let { mini ->
            (mini.parent as? ViewGroup)?.removeView(mini)
            miniCallHost = null
        }
        (screen.parent as? ViewGroup)?.removeView(screen)
        screen.setCompactMode(true)
        callHost().addView(screen, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        systemPipActive = true
        setCallImmersive(false)
        screen.bringToFront()
        return true
    }

    fun onSystemPipChanged(inPip: Boolean) {
        if (inPip) {
            systemPipActive = true
            callScreen?.setCompactMode(true)
            setCallImmersive(false)
            return
        }
        if (!systemPipActive) return
        systemPipActive = false
        if (activeCallId == null) return
        if (miniBeforeSystemPip) {
            callScreen?.setCompactMode(false)
            collapseCallView()
        } else {
            callScreen?.setCompactMode(false)
            setCallImmersive(true)
        }
    }

    private fun expandCallView() {
        val screen = callScreen ?: return
        val mini = miniCallHost ?: return
        screen.setCompactMode(false)
        miniCallHost = null
        (screen.parent as? ViewGroup)?.removeView(screen)
        (mini.parent as? ViewGroup)?.removeView(mini)
        callHost().addView(screen, FrameLayout.LayoutParams(-1, -1))
        setCallImmersive(true)
    }

    fun rebuild() {
        pal = MPalette(MessengerPrefs.isDark(ctx), MessengerPrefs.scheme(ctx))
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
        val convId = intent.getStringExtra(KumarFirebaseMessagingService.EXTRA_CONVERSATION_ID).orEmpty()
        if (convId.isNotBlank()) incomingCallConvIds[callId] = convId
        val event = JSONObject()
            .put("t", "call_invite")
            .put("call_id", callId)
            .put("conv_id", convId)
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
            introGreetingGeneration++
            stopIntroGreeting()
        }
    }

    private var fallbackRefreshCount = 0

    private fun loadCurrentScreen() {
        if (activeKumarAi) {
            loadKumarAiHistory()
        } else if (activeConvId == null) {
            loadConversations()
        } else {
            fallbackRefreshCount++
            // Poll only the tail between periodic full reconciliations. WebSocket invalidations
            // still request a full page so edits, reactions and deletes are reflected immediately.
            loadMessages(silent = true, incremental = fallbackRefreshCount % 4 != 0)
        }
    }

    private fun build() {
        // Rebuilding the Messenger surface (for example after a palette/settings change)
        // must never detach an active call UI from its live WebRTC session.
        val persistentMini = miniCallHost
        val persistentMusic = musicPanel
        persistentMini?.let { (it.parent as? ViewGroup)?.removeView(it) }
        persistentMusic?.let { (it.parent as? ViewGroup)?.removeView(it) }
        val persistentPeer = peerProfileOverlay
        persistentPeer?.let { (it.parent as? ViewGroup)?.removeView(it) }
        removeAllViews()
        setBackgroundColor(pal.bg)
        if (activeKumarAi) buildKumarAiScreen() else if (activeConvId == null) buildHomeScreen() else buildChatScreen()
        callScreen?.let { screen ->
            if (activeCallId != null && screen.parent == null && miniCallHost == null) attachCallView(screen)
        }
        persistentMini?.let { mini ->
            if (miniCallHost != null) {
                addView(mini, LayoutParams(dp(154), dp(218), Gravity.TOP or Gravity.END).apply {
                    setMargins(0, dp(66), dp(10), 0)
                })
                mini.bringToFront()
            }
        }
        persistentMusic?.let { panel ->
            if (musicPanel != null) {
                addView(panel, LayoutParams(-1, -1))
                panel.bringToFront()
            }
        }
        persistentPeer?.let { overlay ->
            if (peerProfileOverlay != null) {
                addView(overlay, LayoutParams(-1, -1))
                overlay.bringToFront()
            }
        }
        onConversationVisibilityChanged?.invoke(activeConvId != null || activeKumarAi)
    }

    fun isConversationOpen(): Boolean = activeConvId != null || activeKumarAi

    private fun buildHomeScreen() {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        addView(col, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val top = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(8), dp(2))
        }
        val accountAvatar = FrameLayout(ctx)
        ownAvatarHost = accountAvatar
        top.addView(accountAvatar, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(10) })
        renderOwnAvatar(accountAvatar, 36)
        val chatsHeading = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        chatsHeading.addView(tv("Чаты", 24f, pal.text, true))
        chatsHeading.isClickable = true
        chatsHeading.isFocusable = true
        chatsHeading.setPadding(dp(6), dp(6), dp(6), dp(6))
        chatsHeading.contentDescription = "Чаты. Пять нажатий открывают панель администратора."
        chatsHeading.setOnClickListener { handleChatsTitleTap() }
        val festiveTree = ChristmasTreeIconView(ctx).apply {
            contentDescription = "Новогодняя ёлочка"
            setOnClickListener { handleChatsTitleTap() }
        }
        festiveTree.isClickable = false
        festiveTree.visibility = if (MessengerPrefs.p(ctx).getBoolean("christmas_theme", true)) View.VISIBLE else View.GONE
        chatsHeading.addView(festiveTree, LinearLayout.LayoutParams(dp(25), dp(29)).apply {
            leftMargin = dp(7)
        })
        top.addView(chatsHeading, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(flatIcon(R.drawable.ic_search, "Поиск чатов") { toggleSearch() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        top.addView(flatIcon(R.drawable.ic_plus, "Новый чат") { showNewChat() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        col.addView(top)

        val search = EditText(ctx).apply {
            hint = "Поиск людей, чатов и сообщений"
            setHintTextColor(pal.muted)
            setTextColor(pal.text)
            textSize = sp(14f)
            setSingleLine()
            background = round(pal.panel, 16, pal.stroke)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setText(query)
            visibility = if (query.isNotBlank()) View.VISIBLE else View.GONE
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { query = s?.toString().orEmpty().trim(); renderList(); scheduleGlobalSearch() }
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            })
        }
        searchBox = search
        col.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(14); rightMargin = dp(14); topMargin = dp(4)
        })

        val chips = LinearLayout(ctx).apply { setPadding(dp(14), dp(10), dp(14), dp(6)) }
        val unreadTotal = (0 until conversations.length()).sumOf { conversations.optJSONObject(it)?.optInt("unread", 0) ?: 0 }
        val names = mutableListOf(
            "all" to "Все", "dm" to "Личные", "group" to "Группы",
            "fav" to "Избранное", "archived" to "Архив"
        )
        if (unreadTotal > 0) names += "unread" to "Новые $unreadTotal"
        if (filter == "unread" && unreadTotal == 0) filter = "all"
        for ((key, name) in names) {
            val on = key == filter
            val chip = tv(name, 13f, if (on) pal.onAccent else pal.text, on).apply {
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = if (on) accentGradient(18) else round(pal.cardFill, 18, pal.hair)
                setTextColor(if (on) pal.onAccent else pal.muted)
                setOnClickListener {
                    val wasArchived = filter == "archived"
                    filter = key
                    build()
                    if (key == "archived" || wasArchived) loadConversations() else renderList()
                }
            }
            chips.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) })
        }
        col.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(chips) })

        val host = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(20))
        }
        listHost = host
        lastListRenderSignature = ""
        val chatListScroll = ScrollView(ctx).apply {
            isFillViewport = true
            clipToPadding = false
            addView(host)
        }
        col.addView(KumarPull.wrap(chatListScroll) { done -> checkServer(); loadConversations(done) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        renderList()
    }

    private fun renderList() {
        val host = listHost ?: return
        val signature = buildString {
            append(filter).append('|').append(query).append('|').append(serverState).append('|').append(serverOk)
            append('|').append(peopleQuery).append('|').append(peopleLoading)
            for (i in 0 until conversations.length()) {
                val conv = conversations.optJSONObject(i) ?: continue
                val last = conv.optJSONObject("last_message")
                append('|').append(conv.optString("id")).append(':').append(conv.optString("title").hashCode())
                append(':').append(conv.optInt("unread")).append(':').append(conv.optDouble("updated_ts"))
                append(':').append(conv.optBoolean("favorite")).append(':').append(conv.optBoolean("archived"))
                append(':').append(isPinned(conv.optString("id")))
                append(':').append(conv.optJSONObject("peer")?.optBoolean("verified"))
                append(':').append(conv.optJSONObject("avatar")?.optString("data")?.hashCode() ?: 0)
                append(':').append(conv.optJSONObject("peer")?.optJSONObject("avatar_photo")?.optString("data")?.hashCode() ?: 0)
                append(':').append(last?.optString("id")).append(':').append(last?.optString("status"))
                append(':').append(last?.optString("text").hashCode()).append(':').append(conv.optJSONArray("typing")?.length() ?: 0)
            }
            for (user in peopleResults) append("|u:").append(user.optLong("id")).append(':').append(user.optString("name").hashCode())
            for (hit in messageHits) append("|h:").append(hit.optString("id"))
        }
        if (host === lastListRenderHost && signature == lastListRenderSignature) return
        lastListRenderHost = host
        lastListRenderSignature = signature
        host.removeAllViews()
        if (query.isBlank() && filter == "all") host.addView(kumarAiRow(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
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
            if (filter == "fav" && !c.optBoolean("favorite")) continue
            if (filter == "archived" && !c.optBoolean("archived")) continue
            if (query.isNotBlank() && !title.contains(query, true) && !preview.contains(query, true)) continue
            visible.add(c)
        }
        visible.sortBy { if (isPinned(it.optString("id"))) 0 else 1 }
        val searching = query.length >= 2
        if (searching) {
            host.addView(sectionTitle("ЛЮДИ"))
            val fresh = peopleQuery == query
            if (peopleLoading && !fresh) host.addView(tv("Ищу…", 12f, pal.muted).apply { setPadding(dp(6), dp(4), 0, dp(8)) })
            else if (peopleResults.isEmpty()) host.addView(tv("Никого не нашли. Проверь имя, @username или Kumar ID.", 12f, pal.muted).apply { setPadding(dp(6), dp(4), dp(6), dp(8)) })
            else for (u in peopleResults) host.addView(personCard(u), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
            if (visible.isNotEmpty()) host.addView(sectionTitle("ЧАТЫ"))
        }
        if (visible.isEmpty() && searching) {
            // people results above already explain the empty state
        } else if (visible.isEmpty()) {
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
            for (conv in visible) host.addView(conversationRow(conv), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        }
        if (searching && messageHits.isNotEmpty()) {
            host.addView(sectionTitle("СООБЩЕНИЯ"))
            for (hit in messageHits) host.addView(messageHitRow(hit), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        }
        host.addView(tv(serverState, 11f, when (serverOk) { true -> pal.ok; false -> pal.warn; else -> pal.muted }, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(10))
            setOnClickListener { checkServer() }
        })
    }


    private fun kumarAiRow(): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(14), dp(12))
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(KumarTheme.alpha(pal.accent, 55)),
                round(pal.cardFill, 18, pal.accent), null)
            setOnClickListener { openKumarAiChat() }
        }
        val avatar = FrameLayout(ctx).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(255, 54, 75), Color.rgb(115, 7, 28))).apply { cornerRadius = dp(17).toFloat() }
            addView(tv("K", 27f, Color.WHITE, true).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(-1, -1))
        }
        row.addView(avatar, LinearLayout.LayoutParams(dp(52), dp(52)))
        val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
        info.addView(tv("Кумар ИИ", 15f, pal.text, true))
        info.addView(tv("Личный диалог • история хранится на сервере", 11.5f, pal.muted).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(tv("›", 26f, pal.accent, true))
        return row
    }

    private fun openKumarAiChat() {
        activeKumarAi = true
        activeConvId = null
        activeConversation = null
        kumarAiMessages = JSONArray()
        build()
        loadKumarAiHistory()
    }

    private fun closeKumarAiChat() {
        activeKumarAi = false
        kumarAiInput = null
        kumarAiHost = null
        kumarAiScroll = null
        build()
        loadConversations()
    }

    private fun buildKumarAiScreen() {
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(pal.bg) }
        addView(root, LayoutParams(-1, -1))
        val top = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(14), dp(8))
            background = round(pal.panel, 0)
            elevation = dp(3).toFloat()
        }
        top.addView(flatIcon(R.drawable.ic_back, "Назад к чатам") { closeKumarAiChat() },
            LinearLayout.LayoutParams(dp(44), dp(44)))
        val avatar = FrameLayout(ctx).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(255, 54, 75), Color.rgb(115, 7, 28))).apply { cornerRadius = dp(14).toFloat() }
            addView(tv("K", 24f, Color.WHITE, true).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(-1, -1))
        }
        top.addView(avatar, LinearLayout.LayoutParams(dp(40), dp(40)))
        val title = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
        title.addView(tv("Кумар ИИ", 15f, pal.text, true))
        title.addView(tv("Личный чат", 11f, pal.muted))
        top.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(tv("⋮", 22f, pal.muted, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(4), dp(4), dp(4))
            setOnClickListener {
                GlassDialog.Builder(ctx).bottom().setItems(arrayOf("Очистить историю")) { _, _ ->
                    GlassDialog.Builder(ctx).setTitle("Очистить историю?")
                        .setMessage("Все сообщения этого AI-диалога будут удалены.")
                        .setNegativeButton("Отмена")
                        .setPositiveButton("Очистить") { _, _ ->
                            kumarChatRequest(JSONObject().put("action", "clear")) { data, error ->
                                if (error != null) toast(error) else {
                                    kumarAiMessages = data?.optJSONArray("messages") ?: JSONArray()
                                    renderKumarAiMessages()
                                }
                            }
                        }.show()
                }.show()
            }
        })
        root.addView(top)

        val host = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        kumarAiHost = host
        val scroll = ScrollView(ctx).apply { isFillViewport = true; addView(host) }
        kumarAiScroll = scroll
        root.addView(KumarPull.wrap(scroll) { done -> loadKumarAiHistory(done) }, LinearLayout.LayoutParams(-1, 0, 1f))
        val actions = LinearLayout(ctx).apply { setPadding(dp(10), dp(2), dp(10), dp(6)) }
        actions.addView(Glass.pillButton(ctx, "🎙  Говорить", true) { onKumarTalk?.invoke() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        actions.addView(Glass.pillButton(ctx, "⚡  Выполнить на телефоне", false) {
            val command = kumarAiInput?.text?.toString()?.trim().orEmpty()
            if (command.isEmpty()) toast("Сначала напиши команду.")
            else {
                kumarAiInput?.setText("")
                addKumarAiLine("user", command)
                onKumarPhoneCommand?.invoke(command)
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(actions)
        val composer = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(7), dp(8), dp(7))
            background = round(pal.glass, 26, pal.hair)
        }
        val input = EditText(ctx).apply {
            hint = "Напиши Кумару…"
            setTextColor(pal.text); setHintTextColor(pal.muted); textSize = sp(14f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 1; maxLines = 4
            background = round(pal.bg, 20, pal.stroke)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        kumarAiInput = input
        composer.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        composer.addView(tv("➤", 21f, pal.onAccent, true).apply {
            gravity = Gravity.CENTER
            background = round(pal.accent, 22)
            setPadding(dp(13), dp(9), dp(13), dp(9))
            setOnClickListener { sendKumarAiMessage() }
            Glass.pressable(this)
        }, LinearLayout.LayoutParams(dp(46), dp(46)).apply { leftMargin = dp(8) })
        root.addView(composer, LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = dp(8); rightMargin = dp(8); bottomMargin = dp(8)
        })
        renderKumarAiMessages()
    }

    /** Render the safe Markdown subset returned by Kumar AI without exposing raw markers. */
    private fun formatKumarAiMarkdown(raw: String): CharSequence {
        val out = android.text.SpannableStringBuilder()
        val lines = raw.replace("\r\n", "\n").replace("\r", "\n").split('\n')
        lines.forEachIndexed { index, original ->
            val line = original.trimStart()
            val heading = Regex("^#{1,6}\\s+").find(line)
            val bullet = line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ")
            val content = when {
                heading != null -> line.substring(heading.range.last + 1)
                bullet -> "•  " + line.substring(2)
                else -> original
            }
            val start = out.length
            var pos = 0
            while (pos < content.length) {
                val boldAt = content.indexOf("**", pos)
                if (boldAt < 0) { out.append(content.substring(pos)); break }
                out.append(content.substring(pos, boldAt))
                val close = content.indexOf("**", boldAt + 2)
                if (close < 0) { out.append(content.substring(boldAt)); break }
                val boldStart = out.length
                out.append(content.substring(boldAt + 2, close))
                if (out.length > boldStart) out.setSpan(android.text.style.StyleSpan(Typeface.BOLD), boldStart, out.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                pos = close + 2
            }
            if (heading != null && out.length > start) {
                out.setSpan(android.text.style.StyleSpan(Typeface.BOLD), start, out.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(android.text.style.RelativeSizeSpan(1.08f), start, out.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (index < lines.lastIndex) out.append('\n')
        }
        return out
    }
    private fun renderKumarAiMessages() {
        val host = kumarAiHost ?: return
        host.removeAllViews()
        if (kumarAiMessages.length() == 0) {
            host.addView(KumarAvatarView(ctx), LinearLayout.LayoutParams(dp(132), dp(132)).apply {
                gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(20)
            })
            host.addView(tv("Я Кумар. Пиши сюда, история нашего диалога будет доступна после повторного входа.", 13f, pal.muted).apply {
                gravity = Gravity.CENTER; setPadding(dp(24), dp(28), dp(24), dp(28))
            })
        }
        for (i in 0 until kumarAiMessages.length()) {
            val item = kumarAiMessages.optJSONObject(i) ?: continue
            val mine = item.optString("role") == "user"
            val line = LinearLayout(ctx).apply {
                gravity = if (mine) Gravity.END else Gravity.START
                setPadding(0, dp(3), 0, dp(3))
            }
            val bubble = TextView(ctx).apply {
                text = formatKumarAiMarkdown(item.optString("text"))
                textSize = sp(14f); setTextColor(pal.text)
                setPadding(dp(13), dp(10), dp(13), dp(10))
                background = round(if (mine) pal.bubbleOut else pal.cardFill, 17,
                    if (mine) pal.accent else pal.hair)
                maxWidth = (resources.displayMetrics.widthPixels * 0.78f).toInt()
            }
            line.addView(bubble)
            host.addView(line, LinearLayout.LayoutParams(-1, -2))
        }
        kumarAiScroll?.post { kumarAiScroll?.fullScroll(View.FOCUS_DOWN) }
    }

    var onKumarTalk: (() -> Unit)? = null
    var onKumarPhoneCommand: ((String) -> Unit)? = null

    /** Shows a voice or phone-command exchange in the open Kumar AI dialog. */
    fun addKumarAiLine(role: String, text: String) {
        if (!activeKumarAi || text.isBlank()) return
        kumarAiMessages.put(JSONObject().put("role", role).put("text", text))
        renderKumarAiMessages()
    }

    private fun loadKumarAiHistory(onDone: (() -> Unit)? = null) {
        kumarChatRequest(JSONObject().put("action", "history")) { data, error ->
            onDone?.invoke()
            if (!activeKumarAi) return@kumarChatRequest
            if (data != null) {
                kumarAiMessages = data.optJSONArray("messages") ?: JSONArray()
                renderKumarAiMessages()
            } else if (error != null) toast(error)
        }
    }

    private fun sendKumarAiMessage() {
        val input = kumarAiInput ?: return
        val value = input.text.toString().trim()
        if (value.isBlank()) return
        if (value.length > 2000) { toast("Максимум 2000 символов."); return }
        input.setText("")
        val pending = JSONObject().put("role", "user").put("text", value).put("ts", System.currentTimeMillis() / 1000.0)
        kumarAiMessages.put(pending)
        renderKumarAiMessages()
        kumarChatRequest(JSONObject().put("action", "send").put("text", value)) { data, error ->
            if (!activeKumarAi) return@kumarChatRequest
            if (data != null) {
                kumarAiMessages = data.optJSONArray("messages") ?: kumarAiMessages
                renderKumarAiMessages()
            } else {
                toast(error ?: "Кумар пока не ответил. Сообщение сохранено на сервере.")
                loadKumarAiHistory()
            }
        }
    }

    private fun kumarChatRequest(body: JSONObject, callback: (JSONObject?, String?) -> Unit) {
        if (!Auth.isLoggedIn(ctx)) { callback(null, "Сначала войди в аккаунт."); return }
        io.execute {
            var connection: HttpURLConnection? = null
            try {
                val token = Auth.accessToken(ctx)
                if (token.isBlank()) throw IllegalStateException("Сессия истекла. Войди снова.")
                val base = (Brain.prefs(ctx).getString("url", Brain.DEFAULT_SERVER_URL) ?: Brain.DEFAULT_SERVER_URL).trim().trimEnd('/')
                if (!base.startsWith("https://")) throw IllegalStateException("Для чата требуется HTTPS.")
                connection = (URL("$base/jarvis/kumar-chat").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; connectTimeout = 10000; readTimeout = 60000; doOutput = true
                    setRequestProperty("Authorization", "Bearer $token")
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "application/json")
                }
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val json = try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
                if (status in 200..299 && json.optBoolean("ok")) {
                    handler.post { callback(json, null) }
                } else {
                    val message = json.optString("msg").ifBlank { "Ошибка чата: HTTP $status" }
                    handler.post { callback(null, message) }
                }
            } catch (e: Exception) {
                val message = e.message ?: "Нет связи с сервером."
                handler.post { callback(null, message) }
            } finally { connection?.disconnect() }
        }
    }

    private fun conversationRow(conv: JSONObject): View {
        val type = conv.optString("type", "dm")
        val peer = conv.optJSONObject("peer")
        val name = conv.optString("title", peer?.optString("name") ?: "Чат")
        val last = conv.optJSONObject("last_message")
        val rawPreview = messagePreview(last)
        val mineLast = last != null && last.has("status") && !last.isNull("status")
        val lastStatus = last?.optString("status").orEmpty()
        val preview = if (mineLast) {
            val label = when (lastStatus) {
                "read" -> "Прочитано"
                "delivered" -> "Доставлено"
                else -> "Отправлено"
            }
            val glyph = when (lastStatus) {
                "read", "delivered" -> "✓✓"
                else -> "✓"
            }
            glyph + " " + label + " " + relativeAge(last?.optDouble("status_at") ?: last?.optDouble("created") ?: 0.0)
        } else if (type == "group" && last != null) {
            val author = last.optJSONObject("author")
            val authorName = author?.optString("name").orEmpty().ifBlank { author?.optString("nickname").orEmpty() }
            (if (authorName.isNotBlank()) "$authorName: " else "") + rawPreview
        } else rawPreview
        val unread = conv.optInt("unread", 0)
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(10), dp(12), dp(10))
            // Glass card; unread chats get an accent rim.
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(KumarTheme.alpha(pal.accent, 45)),
                round(pal.cardFill, 18, if (unread > 0) KumarTheme.alpha(pal.accent, 120) else pal.hair),
                null)
            setOnClickListener { openConversation(conv) }
            setOnLongClickListener { showConvMenu(conv); true }
        }
        val avatar = conversationAvatarView(conv, if (type == "group" || type == "global") "K" else name.trim().take(1).ifBlank { "K" }.uppercase(), 54, type == "group" || type == "global")
        row.addView(avatar, LinearLayout.LayoutParams(dp(54), dp(54)))
        val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(11), 0, dp(8), 0) }
        val titleLine = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        val peerBadge = marketBadge(peer)
        titleLine.addView(tv("", 15f, marketNameColor(peer), true).apply { text = VerifiedBadge.name(ctx, name + (if (peerBadge.isNotBlank()) " $peerBadge" else ""), peer?.optBoolean("verified") == true); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (isFavorite(conv.optString("id"))) titleLine.addView(tv("★", 13f, pal.accent, true), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(4) })
        if (isPinned(conv.optString("id"))) titleLine.addView(ImageView(ctx).apply { setImageResource(R.drawable.ic_pin); setColorFilter(pal.muted) }, LinearLayout.LayoutParams(dp(13), dp(13)).apply { rightMargin = dp(4) })
        if (conv.optBoolean("online") && type == "dm") titleLine.addView(tv("●", 9f, pal.ok))
        info.addView(titleLine)
        val typingNow = (conv.optJSONArray("typing")?.length() ?: 0) > 0
        info.addView(tv(if (typingNow) "печатает…" else preview.ifBlank { "Начните общение" }, 12f,
            if (typingNow) pal.accent else if (mineLast && lastStatus == "read") Color.rgb(100, 181, 246) else pal.muted).apply {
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
            (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.hideSoftInputFromWindow(s.windowToken, 0)
        } else {
            s.visibility = View.VISIBLE
            Glass.appear(s, -8, 160)
            focusSearch()
        }
    }

    private fun focusSearch() {
        val s = searchBox ?: return
        s.requestFocus()
        (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.showSoftInput(s, 0)
    }

    /** Debounced server search for people and messages while the user types in the top search box. */
    private fun scheduleGlobalSearch() {
        searchRunnable?.let { handler.removeCallbacks(it) }
        val q = query
        if (q.length < 2) {
            peopleResults = emptyList(); messageHits = emptyList(); peopleQuery = ""; peopleLoading = false
            renderList()
            return
        }
        peopleLoading = true
        renderList()
        val task = Runnable {
            apiRequest(JSONObject().put("view", true).put("section", "users").put("q", q).put("limit", 20)) { data, error ->
                if (q != query) return@apiRequest
                peopleLoading = false
                peopleQuery = q
                peopleResults = if (error != null) emptyList() else data?.optJSONArray("users").let { a ->
                    List(a?.length() ?: 0) { i -> a!!.optJSONObject(i) ?: JSONObject() }
                }
                renderList()
            }
            apiRequest(JSONObject().put("view", true).put("section", "search").put("q", q).put("limit", 8)) { data, error ->
                if (q != query) return@apiRequest
                messageHits = if (error != null) emptyList() else data?.optJSONArray("results").let { a ->
                    List(a?.length() ?: 0) { i -> a!!.optJSONObject(i) ?: JSONObject() }
                }
                renderList()
            }
        }
        searchRunnable = task
        handler.postDelayed(task, 350)
    }

    private fun sectionTitle(text: String) = tv(text, 11f, pal.accent, true).apply { setPadding(dp(4), dp(14), dp(4), dp(6)) }

    private fun personCard(u: JSONObject): View {
        val name = u.optString("name", "Пользователь")
        val username = u.optString("username")
        val online = u.optBoolean("online")
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = round(pal.panel, 18, pal.stroke)
            setOnClickListener { openDm(u.optLong("id", 0L)) }
        }
        val box = FrameLayout(ctx)
        box.addView(marketAvatarView(u, name.trim().take(1).ifBlank { "K" }.uppercase(), 48),
            FrameLayout.LayoutParams(dp(48), dp(48)))
        if (online) box.addView(View(ctx).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(pal.ok); setStroke(dp(2), pal.panel) }
        }, FrameLayout.LayoutParams(dp(14), dp(14), Gravity.BOTTOM or Gravity.END))
        row.addView(box, LinearLayout.LayoutParams(dp(48), dp(48)))
        val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
        info.addView(tv("", 14f, marketNameColor(u), true).apply { text = VerifiedBadge.name(ctx, name + marketBadge(u).let { if (it.isNotBlank()) " $it" else "" }, u.optBoolean("verified"), 16); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        val sub = buildString {
            if (username.isNotBlank()) append("@").append(username)
            val kid = u.optString("kumar_id")
            if (kid.isNotBlank()) { if (isNotEmpty()) append("  ·  "); append(kid) }
        }
        if (sub.isNotBlank()) info.addView(tv(sub, 11.5f, pal.muted).apply { maxLines = 1 })
        val status = if (online) "● в сети" else lastSeenText(u.optDouble("last_active_ts", 0.0))
        if (status.isNotBlank()) info.addView(tv(status, 11f, if (online) pal.ok else pal.muted))
        row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(tv("Написать", 12f, pal.onAccent, true).apply {
            background = round(pal.accent, 16)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { openDm(u.optLong("id", 0L)) }
        })
        return row
    }

    private fun lastSeenText(ts: Double): String {
        if (ts <= 0.0) return ""
        val min = ((System.currentTimeMillis() / 1000.0 - ts) / 60).toLong()
        return when {
            min < 1 -> "был(а) только что"
            min < 60 -> "был(а) $min мин назад"
            min < 60 * 24 -> "был(а) ${min / 60} ч назад"
            min < 60 * 24 * 7 -> "был(а) ${min / (60 * 24)} дн назад"
            else -> "был(а) давно"
        }
    }

    private fun messageHitRow(hit: JSONObject): View {
        val msg = hit.optJSONObject("message") ?: JSONObject()
        val cid = hit.optString("conv_id")
        val conv = (0 until conversations.length()).mapNotNull { conversations.optJSONObject(it) }.firstOrNull { it.optString("id") == cid }
        val title = conv?.optString("title").orEmpty().ifBlank { "Чат" }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = round(pal.panel, 16, pal.stroke)
            addView(tv(title + "  ·  " + formatTime(msg.optDouble("created")), 11f, pal.accent, true))
            addView(tv(msg.optString("text"), 13f, pal.text).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
            setOnClickListener { if (conv != null) openConversation(conv) }
        }
    }

    private fun showNewChat() {
        dialog().bottom().setTitle("Новый диалог")
            .setItems(arrayOf("Личный чат", "Создать группу")) { _, which ->
                if (which == 0) {
                    focusSearch()
                    toast("Введи имя, @username или Kumar ID")
                } else showCreateGroup()
            }.show()
    }

    /** Accepts both numeric Kumar IDs and @usernames/plain usernames. */
    private fun parseGroupMembers(raw: String): Pair<List<Long>, List<String>> {
        val ids = linkedSetOf<Long>()
        val usernames = linkedSetOf<String>()
        raw.split(Regex("[,;\\s]+")).forEach { token ->
            val value = token.trim()
            if (value.isBlank()) return@forEach
            val numeric = value.removePrefix("@").toLongOrNull()
            if (numeric != null && numeric != 0L) {
                ids += numeric
            } else {
                val username = value.removePrefix("@").lowercase(Locale.ROOT)
                if (username.matches(Regex("[a-z0-9_.-]{2,32}"))) usernames += username
            }
        }
        return ids.take(49) to usernames.take(49 - ids.size.coerceAtMost(49))
    }

    private fun showCreateGroup() {
        val form = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val title = EditText(ctx).apply {
            hint = "Название группы"
            setSingleLine()
            setTextColor(pal.text)
            setHintTextColor(pal.muted)
            background = round(pal.panel, 12, pal.stroke)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val members = EditText(ctx).apply {
            hint = "Kumar ID или @username через запятую (необязательно)"
            setTextColor(pal.text)
            setHintTextColor(pal.muted)
            background = round(pal.panel, 12, pal.stroke)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
        }
        form.addView(title)
        form.addView(members, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        dialog().setTitle("Новая группа").setView(form)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Создать") { _, _ ->
                val groupTitle = title.text.toString().trim()
                if (groupTitle.isBlank()) { toast("Укажи название группы."); return@setPositiveButton }
                val (ids, usernames) = parseGroupMembers(members.text.toString())
                val request = JSONObject().put("action", "create_group").put("title", groupTitle)
                    .put("members", JSONArray(ids))
                    .put("member_usernames", JSONArray(usernames))
                apiRequest(request) { data, error ->
                    if (error != null) { toast(error); return@apiRequest }
                    val conv = data?.optJSONObject("conversation") ?: return@apiRequest
                    loadConversations()
                    openConversation(conv)
                    toast("Группа создана.")
                }
            }.show()
    }

    private fun showGroupMemberIdsDialog() {
        val input = EditText(ctx).apply {
            hint = "Kumar ID или @username через запятую"
            setTextColor(pal.text)
            setHintTextColor(pal.muted)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
        }
        dialog().setTitle("Добавить участников").setView(input)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Добавить") { _, _ ->
                val (ids, usernames) = parseGroupMembers(input.text.toString())
                val cid = activeConvId ?: return@setPositiveButton
                if (ids.isEmpty() && usernames.isEmpty()) { toast("Укажи Kumar ID или @username."); return@setPositiveButton }
                apiRequest(JSONObject().put("action", "add_members").put("conv_id", cid)
                    .put("members", JSONArray(ids)).put("member_usernames", JSONArray(usernames))) { _, error ->
                    if (error != null) toast(error) else {
                        toast("Участники добавлены.")
                        loadConversations()
                    }
                }
            }.show()
    }

    private fun handleChatsTitleTap() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - chatsTitleLastTapAt > 1800L) chatsTitleTapCount = 0
        chatsTitleLastTapAt = now
        chatsTitleTapCount++
        if (chatsTitleTapCount >= 5) {
            chatsTitleTapCount = 0
            openAdminEntry()
        }
    }

    private fun openAdminEntry() {
        val saved = MessengerPrefs.p(ctx).getString("admin_token", "").orEmpty()
        if (saved.isNotBlank()) {
            apiRequest(JSONObject().put("action", "admin_check").put("admin_token", saved)) { _, error ->
                if (error == null) showAdminPanel(saved)
                else {
                    MessengerPrefs.p(ctx).edit().remove("admin_token").apply()
                    requestAdminSession()
                }
            }
            return
        }
        requestAdminSession()
    }

    /** Server grants an admin session automatically when the linked Telegram identity has admin rights. */
    private fun requestAdminSession() {
        apiRequest(JSONObject().put("action", "admin_login")) { data, error ->
            if (error == null) {
                val token = data?.optString("admin_token").orEmpty()
                if (token.isBlank()) { toast("Сервер не выдал админ-сессию."); return@apiRequest }
                MessengerPrefs.p(ctx).edit().putString("admin_token", token).apply()
                showAdminPanel(token)
            } else {
                requestAdminPassword()
            }
        }
    }

    private fun requestAdminPassword() {
        val password = EditText(ctx).apply {
            hint = "Админ-пароль"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setTextColor(pal.text)
            setHintTextColor(pal.muted)
        }
        dialog().setTitle("KUMAR ADMIN").setMessage("Подтверди доступ к панели управления.")
            .setView(password).setNegativeButton("Отмена", null)
            .setPositiveButton("Войти") { _, _ ->
                apiRequest(JSONObject().put("action", "admin_login").put("password", password.text.toString())) { data, error ->
                    if (error != null) { toast(error); return@apiRequest }
                    val token = data?.optString("admin_token").orEmpty()
                    if (token.isBlank()) { toast("Сервер не выдал админ-сессию."); return@apiRequest }
                    MessengerPrefs.p(ctx).edit().putString("admin_token", token).apply()
                    showAdminPanel(token)
                }
            }.show()
    }

    private fun showAdminPanel(token: String) {
        dialog().setTitle("KUMAR ADMIN")
            .setItems(arrayOf("Профиль Kumar CHAT", "Сообщение всем", "Бан / мут по username", "🎄 Новогоднее push-уведомление", "✓ Синяя галочка")) { _, which ->
                when (which) {
                    0 -> loadAdminGlobalProfile(token)
                    1 -> showKumarChatManagement(token)
                    2 -> showModerationMenu(token)
                    3 -> confirmChristmasPushAnnouncement(token)
                    4 -> showVerificationDialog(token)
                }
            }
            .setNegativeButton("Закрыть", null).show()
    }

    private fun showVerificationDialog(token: String) {
        val form = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(4))
        }
        val username = EditText(ctx).apply {
            hint = "@username"
            setTextColor(pal.text)
            setHintTextColor(pal.muted)
            setSingleLine()
        }
        val grant = android.widget.CheckBox(ctx).apply {
            text = "Выдать синюю галочку"
            isChecked = true
            setTextColor(pal.text)
        }
        form.addView(tv("УКАЖИ USERNAME ПОЛЬЗОВАТЕЛЯ", 10f, pal.muted, true))
        form.addView(username)
        form.addView(grant)
        dialog().setTitle("Верификация аккаунта").setView(form)
            .setMessage("Галочка подтверждает подлинность аккаунта.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Применить") { _, _ ->
                val name = username.text.toString().trim().removePrefix("@")
                if (name.isBlank()) { toast("Укажи username."); return@setPositiveButton }
                apiRequest(JSONObject().put("action", "admin_verify_user")
                    .put("admin_token", token)
                    .put("username", name)
                    .put("verified", grant.isChecked)) { _, error ->
                    if (error != null) toast(error)
                    else toast(if (grant.isChecked) "Синяя галочка выдана." else "Синяя галочка снята.")
                }
            }.show()
    }

    private fun loadAdminGlobalProfile(token: String) {
        apiRequest(JSONObject().put("action", "admin_global_profile").put("admin_token", token)) { data, error ->
            if (error != null) { toast(error); return@apiRequest }
            val conv = data?.optJSONObject("conversation") ?: JSONObject()
            showAdminGlobalProfileEditor(token, conv)
        }
    }

    private fun showAdminGlobalProfileEditor(token: String, conv: JSONObject) {
        val form = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(4))
        }
        fun field(hintText: String, value: String, multiline: Boolean = false) = EditText(ctx).apply {
            hint = hintText
            setText(value)
            setTextColor(pal.text)
            setHintTextColor(pal.muted)
            textSize = 14f
            inputType = if (multiline) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            if (multiline) { minLines = 3; maxLines = 5 } else setSingleLine()
            background = round(pal.bg, 12, pal.stroke)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val title = field("Название чата", conv.optString("title"))
        val description = field("Описание Kumar CHAT", conv.optString("description"), true)
        form.addView(tv("НАЗВАНИЕ", 10f, pal.muted, true))
        form.addView(title, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(5); bottomMargin = dp(10) })
        form.addView(tv("ОПИСАНИЕ", 10f, pal.muted, true))
        form.addView(description, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(5); bottomMargin = dp(8) })
        form.addView(tv("АВАТАРКА", 10f, pal.muted, true))
        form.addView(tv("📷  ИЗМЕНИТЬ АВАТАРКУ", 12f, pal.accent, true).apply {
            minHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener {
                pendingAdminAvatarPick = true
                try {
                    (ctx as? Activity)?.startActivityForResult(
                        Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), REQUEST_PICK_PROFILE_IMAGE
                    )
                } catch (_: Exception) {
                    pendingAdminAvatarPick = false
                    toast("Не удалось открыть выбор изображения.")
                }
            }
        })
        dialog().setTitle("ПРОФИЛЬ KUMAR CHAT").setView(form)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить") { _, _ ->
                val newTitle = title.text.toString().trim()
                val newDescription = description.text.toString().trim()
                if (newTitle.isBlank()) { toast("Название не может быть пустым."); return@setPositiveButton }
                apiRequest(JSONObject().put("action", "admin_update_global_profile")
                    .put("admin_token", token).put("title", newTitle).put("description", newDescription)) { _, err ->
                    if (err != null) toast(err) else {
                        toast("Профиль Kumar CHAT обновлён.")
                        loadConversations()
                    }
                }
            }.show()
    }

    private fun showModerationMenu(token: String) {
        val actions = arrayOf("Забанить пользователя", "Снять бан", "Мут на 24 часа", "Снять мут")
        val modes = arrayOf("ban", "unban", "mute", "unmute")
        dialog().setTitle("МОДЕРАЦИЯ ПО USERNAME")
            .setItems(actions) { _, which ->
                val username = EditText(ctx).apply {
                    hint = "username без @"
                    setSingleLine()
                    setTextColor(pal.text)
                    setHintTextColor(pal.muted)
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                }
                dialog().setTitle(actions[which]).setView(username)
                    .setNegativeButton("Отмена", null)
                    .setPositiveButton("Применить") { _, _ ->
                        val name = username.text.toString().trim().removePrefix("@")
                        if (name.isBlank()) { toast("Укажи username."); return@setPositiveButton }
                        val request = JSONObject().put("action", "admin_moderate_user")
                            .put("admin_token", token).put("username", name).put("mode", modes[which])
                        if (modes[which] == "mute") request.put("duration_sec", 86400)
                        apiRequest(request) { data, err ->
                            if (err != null) {
                                if (err.contains("сессия", true) || err.contains("админ", true))
                                    MessengerPrefs.p(ctx).edit().remove("admin_token").apply()
                                toast(err)
                            } else toast(data?.optString("msg").orEmpty().ifBlank { "Готово." })
                        }
                    }.show()
            }.setNegativeButton("Закрыть", null).show()
    }

    private fun confirmChristmasPushAnnouncement(token: String) {
        val title = "Новогоднее обновление"
        val body = "Рекомендуем обновиться до последней версии"
        dialog().setTitle("Отправить всем пользователям?")
            .setMessage("$title\n$body\n\nУведомление будет отправлено на устройства с зарегистрированным FCM-токеном.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Отправить push") { _, _ ->
                apiRequest(JSONObject()
                    .put("action", "admin_send_push_announcement")
                    .put("admin_token", token)) { data, error ->
                    if (error != null) {
                        if (error.contains("сессия", true) || error.contains("админ", true)) {
                            MessengerPrefs.p(ctx).edit().remove("admin_token").apply()
                        }
                        toast(error)
                    } else {
                        val sent = data?.optInt("sent", 0) ?: 0
                        val devices = data?.optInt("devices", 0) ?: 0
                        toast("Push отправлен: $sent из $devices устройств.")
                    }
                }
            }.show()
    }

    private fun showKumarChatManagement(token: String) {
        val input = EditText(ctx).apply {
            hint = "Сообщение для всех пользователей"
            setTextColor(pal.text)
            setHintTextColor(pal.muted)
            minLines = 3
            maxLines = 7
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        dialog().setTitle("Управление Kumar CHAT")
            .setMessage("Сообщение будет опубликовано от имени KUMAR.")
            .setView(input).setNegativeButton("Отмена", null)
            .setPositiveButton("Отправить всем") { _, _ ->
                val text = input.text.toString().trim()
                if (text.isBlank()) { toast("Напиши сообщение."); return@setPositiveButton }
                apiRequest(JSONObject().put("action", "admin_send_global").put("admin_token", token).put("text", text)) { _, error ->
                    if (error != null) {
                        if (error.contains("сессия", true) || error.contains("админ", true)) {
                            MessengerPrefs.p(ctx).edit().remove("admin_token").apply()
                        }
                        toast(error)
                    } else {
                        toast("Сообщение отправлено всем в Kumar CHAT.")
                        loadConversations()
                    }
                }
            }.show()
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
            loadPeerKey()
            loadMessages(silent = false)
            if (screenVisible) connectRealtime()
        }
    }

    private fun openConversation(conv: JSONObject) {
        stopIntroGreeting()
        introGreetingGeneration++
        activeConversation = conv
        activeConvId = conv.optString("id")
        lastMessageRenderSignature = ""
        lastMessageRenderConversation = ""
        lastMarkedReadId = ""
        // Paint the locally stored conversation before any network request starts.
        messages = MessengerLocalCache.load(ctx, MessengerLocalCache.accountKey(ctx), activeConvId.orEmpty())
        build()
        renderMessages()
        loadPeerKey()
        loadMessages(silent = true)
        loadPeerGreeting(conv)
        Glass.appear(this, 16)
    }

    private fun buildChatScreen() {
        val wallpaper = when (MessengerPrefs.p(ctx).getInt("chat_wallpaper", 0)) {
            1 -> Color.rgb(9, 10, 14)
            2 -> Color.rgb(28, 12, 20)
            3 -> Color.rgb(16, 8, 30)
            else -> pal.bg
        }
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(wallpaper) }
        addView(root, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val conv = activeConversation ?: JSONObject()
        val peer = conv.optJSONObject("peer")
        val name = conv.optString("title", peer?.optString("name") ?: "Чат")
        val top = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(8), dp(8))
            background = round(pal.panel, 0)
            elevation = dp(4).toFloat()
        }
        top.addView(flatIcon(R.drawable.ic_back, "Назад к чатам") { closeConversation() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        val who = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { if (isDm()) showUserProfile(peerId()) else showConversationInfo() }
        }
        who.addView(conversationAvatarView(conv,
            if (conv.optString("type") == "group" || conv.optString("type") == "global") "K" else name.trim().take(1).ifBlank { "K" }.uppercase(),
            38, conv.optString("type") == "group" || conv.optString("type") == "global"), LinearLayout.LayoutParams(dp(38), dp(38)))
        val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, dp(6), 0) }
        info.addView(tv("", 16f, marketNameColor(conv.optJSONObject("peer")), true).apply { text = VerifiedBadge.name(ctx, name + marketBadge(peer).let { if (it.isNotBlank()) " $it" else "" }, peer?.optBoolean("verified") == true); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        headerSubtitle = tv("", 11f, pal.muted).also { info.addView(it) }
        updateHeaderStatus()
        who.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(who, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (conv.optString("type") != "global") {
            top.addView(flatIcon(R.drawable.ic_video, "Видеозвонок") { startCall(true) }, LinearLayout.LayoutParams(dp(44), dp(44)))
            // Group calls are wired only after multi-peer WebRTC is active; avoid offering a false button meanwhile.
            val callButton = flatIcon(R.drawable.ic_call, "Голосовой звонок", pal.onAccent) { startCall(false) }.apply {
                setPadding(dp(9), dp(9), dp(9), dp(9))
                background = round(pal.accent, 20)
                Glass.pressable(this)
            }
            top.addView(callButton, LinearLayout.LayoutParams(dp(38), dp(38)).apply { leftMargin = dp(4); rightMargin = dp(2) })
        }
        top.addView(flatIcon(R.drawable.ic_more, "Меню чата") { showChatMenu() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        root.addView(top)

        val host = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        messagesHost = host
        val pinnedBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13), dp(9), dp(13), dp(9))
            background = round(pal.glass, 12, pal.hair)
            visibility = View.GONE
            setOnClickListener { showPinnedMessages() }
        }
        pinnedMessageBar = pinnedBar
        root.addView(pinnedBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(10); rightMargin = dp(10); topMargin = dp(8)
        })
        val scroll = ScrollView(ctx).apply { isFillViewport = true; addView(host) }
        messagesScroll = scroll
        root.addView(KumarPull.wrap(scroll) { done -> loadMessages(silent = true, onLoaded = done) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val bar = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(6), dp(8), dp(6))
            background = round(pal.panel, 0)
            visibility = View.GONE
        }
        replyBar = bar
        root.addView(bar)
        updateReplyBar()

        val recordPanel = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13), dp(7), dp(13), dp(7))
            background = round(pal.glass, 16, pal.hair)
            visibility = View.GONE
        }
        val recordInfo = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val recordTitle = tv("Запись голосового", 11.5f, pal.accent, true)
        val recordHint = tv("Вверх: закрепить · влево: отмена", 9.5f, pal.muted)
        recordingCaption = recordTitle
        recordingHint = recordHint
        recordInfo.addView(recordTitle)
        recordInfo.addView(recordHint, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        recordPanel.addView(recordInfo, LinearLayout.LayoutParams(0, -2, 1f))
        val wave = KumarWaveformView(ctx).apply { colors(pal.accent, pal.muted) }
        recordingWaveform = wave
        recordPanel.addView(wave, LinearLayout.LayoutParams(0, dp(30), 1f).apply {
            leftMargin = dp(7); rightMargin = dp(2)
        })
        val preview = android.view.TextureView(ctx).apply {
            visibility = View.GONE
            isOpaque = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.BLACK)
                setStroke(dp(2), pal.accent)
            }
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: android.graphics.SurfaceTexture, width: Int, height: Int) {
                    videoPreviewReady = true
                    videoPreviewSurface = android.view.Surface(surface)
                    if (videoPendingStart) prepareVideoCircleRecording(surface, videoPendingCid)
                }
                override fun onSurfaceTextureSizeChanged(surface: android.graphics.SurfaceTexture, width: Int, height: Int) {
                    if (videoPendingStart) prepareVideoCircleRecording(surface, videoPendingCid)
                }
                override fun onSurfaceTextureDestroyed(surface: android.graphics.SurfaceTexture): Boolean {
                    videoPreviewReady = false
                    if (videoRecorder != null) finishVideoCircleRecording(false, videoPendingCid)
                    videoPreviewSurface?.release()
                    videoPreviewSurface = null
                    return true
                }
                override fun onSurfaceTextureUpdated(surface: android.graphics.SurfaceTexture) {}
            })
        }
        videoPreview = preview
        recordPanel.addView(preview, LinearLayout.LayoutParams(dp(58), dp(58)).apply { leftMargin = dp(6) })
        val recordControls = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }

        fun recordControl(label: String, description: String, color: Int, action: () -> Unit) =
            TextView(ctx).apply {
                text = label
                contentDescription = description
                textSize = 19f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                    setStroke(dp(1), Color.argb(80, 255, 255, 255))
                }
                isClickable = true
                setOnClickListener { action() }
            }
        val flip = recordControl("⇄", "Переключить фронтальную и основную камеру", Color.rgb(65, 65, 75)) {
            switchVideoCircleCamera()
        }
        recordingFlipButton = flip
        recordControls.addView(flip, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(8) })
        flip.visibility = View.GONE
        val cancel = recordControl("×", "Отменить запись", Color.rgb(180, 34, 55)) {
            cancelActiveRecording()
        }
        recordingCancelButton = cancel
        recordControls.addView(cancel, LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(8) })
        cancel.visibility = View.GONE
        val finish = recordControl("✓", "Завершить и отправить запись", Color.rgb(35, 145, 95)) {
            finishLockedRecording()
        }
        recordingSendButton = finish
        recordControls.addView(finish, LinearLayout.LayoutParams(dp(44), dp(44)))
        finish.visibility = View.GONE
        recordPanel.addView(recordControls, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(5) })
        recordPanel.clipToOutline = true

        recordingPanel = recordPanel
        root.addView(recordPanel, LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = dp(8); rightMargin = dp(8); bottomMargin = dp(6)
        })

        val composer = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = round(pal.glass, 28, pal.hair)
        }
        val input = EditText(ctx).apply {
            hint = "Сообщение…"
            setTextColor(pal.text)
            setHintTextColor(pal.muted)
            textSize = sp(14f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 1
            maxLines = 4
            val ring = round(pal.bg, 20, pal.stroke)
            background = ring
            setOnFocusChangeListener { _, focused ->
                android.animation.ValueAnimator.ofArgb(if (focused) pal.stroke else pal.accent, if (focused) pal.accent else pal.stroke).apply {
                    duration = 180
                    addUpdateListener { ring.setStroke(dp(1), it.animatedValue as Int) }
                }.start()
            }
            setPadding(dp(14), dp(10), dp(14), dp(10))
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { scheduleTyping(); refreshActionButton() }
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            })
        }
        chatInput = input
        composer.addView(flatIcon(R.drawable.ic_plus, "Прикрепить") { showAttachMenu() }, LinearLayout.LayoutParams(dp(42), dp(42)))
        composer.addView(flatIcon(R.drawable.ic_sticker, "Стикеры") { showMarketStickerPicker() },
            LinearLayout.LayoutParams(dp(38), dp(42)))
        composer.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(2) })
        val action = ImageView(ctx)
        actionButton = action
        action.setOnClickListener {
            if (chatInput?.text?.toString()?.isNotBlank() == true) sendText()
        }
        action.setOnTouchListener { view, event ->
            if (KumarTheme.animationsEnabled) {
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.94f).scaleY(0.94f).alpha(0.86f).setDuration(80).start()
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                        view.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(150).start()
                }
            }
            if (chatInput?.text?.toString()?.isNotBlank() == true) return@setOnTouchListener false
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    recordingStartX = event.rawX
                    recordingStartY = event.rawY
                    recordingLocked = false
                    recordingActionButton = view
                    recordingCancelled = false
                    recordingLongPressTriggered = false
                    val start = Runnable {
                        recordingLongPressTriggered = true
                        recordingGestureActive = if (videoCaptureMode) startVideoCircleRecording() else startVoiceRecording(view)
                    }
                    pendingRecordingStart = start
                    handler.postDelayed(start, 180L)
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (!recordingLongPressTriggered || !recordingGestureActive || recordingCancelled) return@setOnTouchListener true
                    val dx = event.rawX - recordingStartX
                    val dy = event.rawY - recordingStartY
                    if (!recordingLocked && dy <= -dp(72) && kotlin.math.abs(dy) > kotlin.math.abs(dx)) {
                        recordingLocked = true
                        recordingCaption?.text = "Запись закреплена"
                        recordingHint?.text = "Можешь отпустить палец · ✓ отправить · × отменить"
                        recordingSendButton?.visibility = View.VISIBLE
                    } else if (!recordingLocked && dx <= -dp(88)) {
                        recordingCancelled = true
                        recordingCaption?.text = "Отпусти, чтобы удалить запись"
                        recordingHint?.text = "Запись будет отменена"
                    }
                    true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    pendingRecordingStart?.let { handler.removeCallbacks(it) }
                    pendingRecordingStart = null
                    if (!recordingLongPressTriggered) {
                        return@setOnTouchListener true
                    }
                    if (!recordingGestureActive && recorder == null && videoRecorder == null && !videoPendingStart) {
                        recordingLongPressTriggered = false
                        return@setOnTouchListener true
                    }
                    if (recordingLocked && event.actionMasked == android.view.MotionEvent.ACTION_UP && !recordingCancelled) {
                        recordingGestureActive = false
                        return@setOnTouchListener true
                    }
                    val shouldSend = event.actionMasked == android.view.MotionEvent.ACTION_UP && !recordingCancelled
                    recordingGestureActive = false
                    val cid = activeConvId
                    if (cid != null) {
                        if (videoCaptureMode) finishVideoCircleRecording(shouldSend, cid)
                        else stopRecording(view, shouldSend, cid)
                    }
                    true
                }
                else -> true
            }
        }
        val modeButton = flatIcon(R.drawable.ic_video, "Переключить режим записи") {
            videoCaptureMode = !videoCaptureMode
            refreshActionButton()
        }
        recordModeButton = modeButton
        Glass.pressable(modeButton)
        composer.addView(modeButton, LinearLayout.LayoutParams(dp(38), dp(42)).apply { leftMargin = dp(4) })
        composer.addView(action, LinearLayout.LayoutParams(dp(44), dp(44)).apply { leftMargin = dp(4) })
        refreshActionButton()
        root.addView(composer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(8); rightMargin = dp(8); bottomMargin = dp(8)
        })
        renderMessages()
    }

    private fun closeConversation() {
        introGreetingGeneration++
        stopIntroGreeting()
        stopVoicePlayback()
        if (recorder != null) stopRecording(recordingActionButton ?: actionButton ?: View(ctx), false, activeConvId.orEmpty())
        if (videoRecorder != null || videoPendingStart) finishVideoCircleRecording(false, activeConvId.orEmpty())
        replyTo = null
        activeConvId = null
        activeConversation = null
        messages = JSONArray()
        chatInput = null
        messagesHost = null
        lastMessageRenderHost = null
        lastMessageRenderSignature = ""
        messagesScroll = null
        build()
        loadConversations()
    }

    private fun showNotificationSettings() {
        val cid = activeConvId ?: return
        val conv = activeConversation ?: JSONObject()
        val mode = conv.optString("notification_mode").ifBlank {
            if (conv.optBoolean("muted")) "none" else "all"
        }
        val modeLabels = arrayOf("Все сообщения", "Только упоминания @username", "Без уведомлений")
        val modeValues = arrayOf("all", "mentions", "none")
        val selected = modeValues.indexOf(mode).coerceAtLeast(0)
        val form = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(6))
        }
        form.addView(tv("КАКИЕ УВЕДОМЛЕНИЯ ПОЛУЧАТЬ", 11f, pal.muted, true))
        val radioGroup = android.widget.RadioGroup(ctx).apply {
            orientation = android.widget.RadioGroup.VERTICAL
            setPadding(0, dp(4), 0, dp(8))
        }
        modeLabels.forEachIndexed { index, label ->
            radioGroup.addView(android.widget.RadioButton(ctx).apply {
                id = View.generateViewId()
                text = label
                tag = modeValues[index]
                setTextColor(pal.text)
                isChecked = index == selected
            })
        }
        form.addView(radioGroup)
        val sound = android.widget.CheckBox(ctx).apply {
            text = "Звук уведомлений"
            setTextColor(pal.text)
            isChecked = conv.optBoolean("notification_sound", true)
        }
        val preview = android.widget.CheckBox(ctx).apply {
            text = "Показывать текст сообщения"
            setTextColor(pal.text)
            isChecked = conv.optBoolean("notification_preview", true)
        }
        form.addView(sound)
        form.addView(preview)
        dialog().setTitle("Уведомления чата").setView(form)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить") { _, _ ->
                val checked = radioGroup.findViewById<android.widget.RadioButton>(radioGroup.checkedRadioButtonId)
                val selectedMode = checked?.tag?.toString() ?: "all"
                apiRequest(JSONObject().put("action", "set_notifications").put("conv_id", cid)
                    .put("mode", selectedMode).put("sound", sound.isChecked)
                    .put("preview", preview.isChecked)) { _, error ->
                    if (error != null) toast(error) else {
                        toast("Настройки уведомлений сохранены.")
                        loadConversations()
                    }
                }
            }.show()
    }

    private fun showRenameGroupDialog(convId: String, currentTitle: String) {
        val input = EditText(ctx).apply {
            setText(currentTitle)
            setSelection(text.length)
            hint = "Название группы"
            setTextColor(pal.text)
            setHintTextColor(pal.muted)
            setSingleLine()
            filters = arrayOf(android.text.InputFilter.LengthFilter(60))
        }
        dialog().setTitle("Изменить название группы").setView(input)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить") { _, _ ->
                val title = input.text?.toString()?.trim().orEmpty()
                if (title.isBlank()) {
                    toast("Название не может быть пустым.")
                    return@setPositiveButton
                }
                apiRequest(JSONObject().put("action", "update_group")
                    .put("conv_id", convId).put("title", title)) { data, error ->
                    if (error != null) {
                        toast(error)
                    } else {
                        data?.optJSONObject("conversation")?.let { updated ->
                            activeConversation = updated
                        } ?: activeConversation?.put("title", title)
                        loadConversations()
                        toast("Название группы обновлено.")
                    }
                }
            }.show()
    }

    private fun showEditGroupDescriptionDialog(convId: String, currentDescription: String) {
        val input = EditText(ctx).apply {
            setText(currentDescription)
            hint = "Описание группы"
            setTextColor(pal.text)
            setHintTextColor(pal.muted)
            textSize = sp(14f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 3
            maxLines = 5
            filters = arrayOf(android.text.InputFilter.LengthFilter(500))
        }
        dialog().setTitle("Описание группы").setMessage("Расскажи участникам, для чего эта группа.")
            .setView(input)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить") { _, _ ->
                val description = input.text?.toString()?.trim().orEmpty()
                apiRequest(JSONObject().put("action", "update_group")
                    .put("conv_id", convId).put("description", description)) { data, error ->
                    if (error != null) toast(error) else {
                        data?.optJSONObject("conversation")?.let { activeConversation = it }
                        activeConversation?.put("description", description)
                        loadConversations()
                        toast("Описание группы обновлено.")
                    }
                }
            }.show()
    }

    private fun showGroupMemberActions(
        convId: String,
        userId: Long,
        userName: String,
        memberRole: String,
        myRole: String,
        onChanged: () -> Unit
    ) {
        if (myRole != "owner" && myRole != "admin") {
            toast("У тебя нет прав управления группой.")
            return
        }
        if (memberRole == "owner" || userId == 0L) return
        val actions = mutableListOf<Pair<String, String>>()
        if (myRole == "owner") {
            if (memberRole == "admin") actions += "Снять права администратора" to "demote"
            else actions += "Назначить администратором" to "promote"
        }
        if (myRole == "owner" || memberRole == "member") {
            actions += "Удалить из группы" to "remove"
        }
        if (actions.isEmpty()) return
        dialog().setTitle(userName).setItems(actions.map { it.first }.toTypedArray()) { _, which ->
            val selected = actions[which]
            fun execute() {
                apiRequest(JSONObject().put("action", "manage_member")
                    .put("conv_id", convId).put("target_id", userId)
                    .put("operation", selected.second)) { _, error ->
                    if (error != null) {
                        toast(error)
                    } else {
                        toast(when (selected.second) {
                            "promote" -> "Пользователь назначен администратором."
                            "demote" -> "Права администратора сняты."
                            else -> "Участник удалён из группы."
                        })
                        loadConversations()
                        onChanged()
                    }
                }
            }
            if (selected.second == "remove") {
                dialog().setTitle("Удалить участника?")
                    .setMessage("$userName больше не сможет читать и отправлять сообщения в этой группе.")
                    .setNegativeButton("Отмена", null)
                    .setPositiveButton("Удалить") { _, _ -> execute() }.show()
            } else execute()
        }.show()
    }

    private fun showConversationInfo() {
        val conv = activeConversation ?: return
        val peer = conv.optJSONObject("peer")
        val type = conv.optString("type")
        val convId = conv.optString("id")
        val isGroupChat = type == "group" || type == "global"
        val title = conv.optString("title").ifBlank { peer?.optString("name") ?: "Чат" }
        val (kind, detail) = when (type) {
            "group" -> "Группа · участников: ${conv.optInt("members_count")}" to "ID: $convId"
            "global" -> "Общий чат · участников: ${conv.optInt("members_count")}" to "Все зарегистрированные пользователи Kumar."
            else -> "Личный диалог" to "Kumar ID: ${peer?.optString("kumar_id") ?: "—"}"
        }
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(2), dp(8), dp(2), dp(8))
        }
        val avatar = conversationAvatarView(conv, title.trim().take(1).uppercase().ifBlank { "K" }, 88, isGroupChat)
        avatar.contentDescription = "Аватар чата"
        card.addView(avatar, LinearLayout.LayoutParams(dp(88), dp(88)))
        card.addView(tv(title, 19f, pal.text, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(4))
            contentDescription = "Название чата"
        })
        card.addView(tv(kind, 12.5f, pal.accent, true).apply { gravity = Gravity.CENTER })
        card.addView(tv(detail, 12.5f, pal.muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
            setTextIsSelectable(true)
        })
        conv.optString("description").takeIf { it.isNotBlank() }?.let { description ->
            card.addView(tv(description, 13f, pal.text).apply {
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(10), dp(12), 0)
                setTextIsSelectable(true)
            })
        }

        var groupAvatarEdit: TextView? = null
        var groupDescriptionEdit: TextView? = null
        if (type == "group") {
            card.addView(tv("✎  Изменить название группы", 12.5f, pal.accent, true).apply {
                gravity = Gravity.CENTER
                background = round(pal.panel, 12, pal.hair)
                setPadding(dp(14), dp(11), dp(14), dp(11))
                setOnClickListener { showRenameGroupDialog(convId, title) }
            }, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(12)
                leftMargin = dp(4)
                rightMargin = dp(4)
            })
            groupDescriptionEdit = tv("☰  Изменить описание группы", 12.5f, pal.accent, true).apply {
                gravity = Gravity.CENTER
                background = round(pal.panel, 12, pal.hair)
                setPadding(dp(14), dp(11), dp(14), dp(11))
                visibility = View.GONE
                setOnClickListener { showEditGroupDescriptionDialog(convId, conv.optString("description")) }
            }
            card.addView(groupDescriptionEdit, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(7)
                leftMargin = dp(4)
                rightMargin = dp(4)
            })
            groupAvatarEdit = tv("📷  Изменить аватар группы", 12.5f, pal.accent, true).apply {
                gravity = Gravity.CENTER
                background = round(pal.panel, 12, pal.hair)
                setPadding(dp(14), dp(11), dp(14), dp(11))
                visibility = View.GONE
                setOnClickListener {
                    pendingGroupAvatarConvId = convId
                    try {
                        (ctx as? Activity)?.startActivityForResult(
                            Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), REQUEST_PICK_PROFILE_IMAGE
                        )
                    } catch (_: Exception) {
                        pendingGroupAvatarConvId = null
                        toast("Не удалось открыть выбор изображения.")
                    }
                }
            }
            card.addView(groupAvatarEdit, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(7)
                leftMargin = dp(4)
                rightMargin = dp(4)
            })
        }

        if (isGroupChat) {
            var reloadMembers: (() -> Unit)? = null
            card.addView(View(ctx).apply { setBackgroundColor(pal.hair) }, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(18); bottomMargin = dp(14) })
            val titleRow = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
            titleRow.addView(tv("УЧАСТНИКИ", 13f, pal.text, true), LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) })
            titleRow.addView(tv("↻ Обновить", 11.5f, pal.accent, true).apply { setPadding(dp(10), dp(7), dp(10), dp(7)); setOnClickListener { reloadMembers?.invoke() } })
            card.addView(titleRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
            if (type == "group") card.addView(tv("＋ Добавить участников", 12f, pal.accent, true).apply {
                gravity = Gravity.CENTER; background = round(pal.panel, 12, pal.hair); setPadding(dp(12), dp(10), dp(12), dp(10))
                setOnClickListener { showGroupMemberIdsDialog() }
            }, LinearLayout.LayoutParams(-1, -2).apply { leftMargin = dp(4); rightMargin = dp(4); bottomMargin = dp(9) })
            val memberSearch = EditText(ctx).apply {
                hint = "Найти участника по имени или @username"; setSingleLine(); textSize = sp(12.5f)
                setTextColor(pal.text); setHintTextColor(pal.muted); background = round(pal.panel, 12, pal.hair)
                setPadding(dp(12), dp(9), dp(12), dp(9))
            }
            card.addView(memberSearch, LinearLayout.LayoutParams(-1, -2).apply { leftMargin = dp(4); rightMargin = dp(4); bottomMargin = dp(8) })
            val membersHost = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), 0, dp(4), 0) }
            card.addView(membersHost, LinearLayout.LayoutParams(-1, -2))
            var memberEntries = emptyList<JSONObject>()
            var memberMyRole = "member"
            var memberLoadError: String? = null
            fun renderMembers() {
                membersHost.removeAllViews()
                if (memberLoadError != null) {
                    membersHost.addView(tv("Не удалось загрузить участников: " + memberLoadError, 12f, pal.muted).apply { setPadding(dp(12), dp(12), dp(12), dp(12)) }); return
                }
                if (memberEntries.isEmpty()) {
                    membersHost.addView(tv("Участников пока нет.", 12f, pal.muted).apply { setPadding(dp(12), dp(12), dp(12), dp(12)) }); return
                }
                val needle = memberSearch.text?.toString()?.trim()?.removePrefix("@").orEmpty()
                val filtered = memberEntries.filter { entry ->
                    val user = entry.optJSONObject("user") ?: JSONObject()
                    val name = user.optString("name").ifBlank { user.optString("nickname") }
                    needle.isBlank() || name.contains(needle, true) || user.optString("username").contains(needle, true)
                }
                membersHost.addView(tv("Показано " + filtered.size + " из " + memberEntries.size, 10.5f, pal.muted).apply { setPadding(dp(10), dp(3), dp(10), dp(7)) })
                if (filtered.isEmpty()) {
                    membersHost.addView(tv("Никого не нашли. Проверь имя или username.", 12f, pal.muted).apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(18), dp(12), dp(18)) }); return
                }
                for (entry in filtered) {
                    val user = entry.optJSONObject("user") ?: continue
                    val userId = user.optLong("id", 0L)
                    val name = user.optString("name").ifBlank { user.optString("nickname").ifBlank { user.optString("username").ifBlank { "Пользователь" } } }
                    val username = user.optString("username").takeIf { it.isNotBlank() }?.let { "@$it" } ?: ""
                    val role = when (entry.optString("role")) { "owner" -> "Создатель"; "admin" -> "Администратор"; else -> "Участник" }
                    val row = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(9), dp(8), dp(10), dp(8))
                        background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(KumarTheme.alpha(pal.accent, 38)), round(Color.TRANSPARENT, 14), null)
                        isClickable = userId != 0L; isFocusable = userId != 0L; contentDescription = "Открыть профиль " + name
                        if (userId != 0L) setOnClickListener { showUserProfile(userId) }
                    }
                    row.addView(marketAvatarView(user, name.trim().take(1).uppercase().ifBlank { "?" }, 42), LinearLayout.LayoutParams(dp(42), dp(42)))
                    val labels = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(11), 0, 0, 0) }
                    labels.addView(tv(name, 13.5f, pal.text, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    labels.addView(tv(listOf(username, role).filter { it.isNotBlank() }.joinToString(" · "), 10.5f, pal.muted).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
                    if (type == "group" && !entry.optBoolean("is_me") && userId != 0L) {
                        val mutedByMe = entry.optBoolean("muted_by_me")
                        row.addView(tv(if (mutedByMe) "🔕" else "🔔", 17f, if (mutedByMe) pal.accent else pal.muted).apply {
                            gravity = Gravity.CENTER
                            setPadding(dp(7), dp(6), dp(7), dp(6))
                            contentDescription = if (mutedByMe) "Включить уведомления от $name" else "Отключить уведомления от $name"
                            setOnClickListener {
                                apiRequest(JSONObject().put("action", "set_sender_mute")
                                    .put("conv_id", convId).put("target_id", userId)
                                    .put("enabled", !mutedByMe)) { _, error ->
                                    if (error != null) toast(error) else {
                                        toast(if (mutedByMe) "Уведомления от $name включены." else "Уведомления от $name отключены.")
                                        reloadMembers?.invoke()
                                    }
                                }
                            }
                        })
                    }
                    row.addView(tv("›", 22f, pal.muted), LinearLayout.LayoutParams(dp(20), dp(32)))
                    if (memberMyRole == "owner" || memberMyRole == "admin") {
                        row.addView(tv("⋮", 22f, pal.accent, true).apply {
                            gravity = Gravity.CENTER
                            setPadding(dp(10), dp(2), dp(4), dp(2))
                            contentDescription = "Управление участником " + name
                            setOnClickListener {
                                showGroupMemberActions(convId, userId, name, entry.optString("role"), memberMyRole) {
                                    reloadMembers?.invoke()
                                }
                            }
                        }, LinearLayout.LayoutParams(-2, dp(36)))
                    }
                    membersHost.addView(row, LinearLayout.LayoutParams(-1, -2))
                }
            }
            memberSearch.addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { renderMembers() }
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            })
            fun loadMembers() {
                memberLoadError = null
                membersHost.removeAllViews()
                membersHost.addView(tv("Загружаю участников…", 12f, pal.muted).apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(18), dp(12), dp(18)) })
                apiRequestCached(JSONObject().put("view", true).put("section", "members").put("conv_id", convId)) { data, error ->
                    memberLoadError = error
                    memberMyRole = data?.optString("my_role", "member") ?: "member"
                    val canManageGroup = memberMyRole == "owner" || memberMyRole == "admin"
                    groupAvatarEdit?.visibility = if (canManageGroup) View.VISIBLE else View.GONE
                    groupDescriptionEdit?.visibility = if (canManageGroup) View.VISIBLE else View.GONE
                    memberEntries = if (error == null) { val array = data?.optJSONArray("members") ?: JSONArray(); (0 until array.length()).mapNotNull { array.optJSONObject(it) } } else emptyList()
                    renderMembers()
                }
            }
            reloadMembers = { loadMembers() }
            loadMembers()
        }
        val scroll = ScrollView(ctx).apply {
            isFillViewport = false
            addView(card, ViewGroup.LayoutParams(-1, -2))
        }
        dialog().bottom().setTitle("Информация о чате").setView(scroll)
            .setPositiveButton("Закрыть", null).show()
    }

    private fun updatePinnedMessageBar() {
        val bar = pinnedMessageBar ?: return
        val pinnedItems = (0 until messages.length()).mapNotNull { messages.optJSONObject(it) }
            .filter { it.optBoolean("pinned") && !it.optBoolean("deleted") }
        bar.removeAllViews()
        if (pinnedItems.isEmpty()) { bar.visibility = View.GONE; return }
        val pinned = pinnedItems.last()
        bar.visibility = View.VISIBLE
        bar.addView(tv("📌", 18f, pal.accent), LinearLayout.LayoutParams(dp(28), dp(28)))
        val details = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        details.addView(tv("Закреплённые сообщения · " + pinnedItems.size, 10f, pal.accent, true))
        val preview = resolve(pinned).optString("text").ifBlank {
            when (pinned.optString("type")) {
                "image" -> "📷 Фото"
                "voice" -> "🎙 Голосовое сообщение"
                "file" -> "📎 Файл"
                "poll" -> "📊 Опрос"
                else -> "Открыть список закреплений"
            }
        }
        details.addView(tv(preview, 12f, pal.text).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        bar.addView(details, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(tv("›", 22f, pal.muted))
        bar.contentDescription = "Открыть историю закреплённых сообщений"
    }

    private fun showPinnedMessages() {
        val cid = activeConvId ?: return
        val list = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val scroll = ScrollView(ctx).apply {
            isFillViewport = true
            addView(list)
        }
        val dlg = dialog().bottom().setTitle("Закреплённые сообщения")
            .setView(scroll).setNegativeButton("Закрыть", null).create()
        list.addView(tv("Загружаю закрепления…", 12f, pal.muted).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(24), dp(12), dp(24))
        })
        dlg.show()
        apiRequestCached(JSONObject().put("view", true).put("section", "pinned").put("conv_id", cid)) { data, error ->
            if (cid != activeConvId || !dlg.isShowing) return@apiRequestCached
            list.removeAllViews()
            if (error != null) {
                list.addView(tv(error, 12f, pal.warn).apply { setPadding(dp(12), dp(18), dp(12), dp(18)) })
                return@apiRequestCached
            }
            val items = data?.optJSONArray("messages") ?: JSONArray()
            if (items.length() == 0) {
                list.addView(tv("В этом чате пока нет закреплённых сообщений.", 13f, pal.muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(28), dp(12), dp(28))
                })
                return@apiRequestCached
            }
            list.addView(tv("Всего закреплено: " + items.length(), 10.5f, pal.muted).apply {
                setPadding(dp(5), dp(2), dp(5), dp(9))
            })
            for (i in 0 until items.length()) {
                val raw = items.optJSONObject(i) ?: continue
                val msg = resolve(raw)
                val author = msg.optJSONObject("author")?.optString("name").orEmpty().ifBlank { "Участник" }
                val preview = when {
                    msg.optString("type") == "e2e" -> "🔒 Зашифрованное сообщение"
                    msg.optString("text").isNotBlank() -> msg.optString("text")
                    msg.optString("type") == "image" -> "📷 Фото"
                    msg.optString("type") == "voice" -> "🎙 Голосовое сообщение"
                    msg.optString("type") == "file" -> "📎 " + (msg.optJSONObject("media")?.optString("name") ?: "Файл")
                    msg.optString("type") == "poll" -> "📊 " + (msg.optJSONObject("poll")?.optString("question") ?: "Опрос")
                    else -> "Сообщение"
                }
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(11), dp(10), dp(11))
                    background = round(pal.panel, 12, pal.hair)
                    setOnClickListener {
                        dlg.dismiss()
                        val id = raw.optString("id")
                        if (messageViews.containsKey(id)) scrollToMessage(id) else loadMessagesAround(id)
                    }
                }
                row.addView(tv("📌", 19f, pal.accent), LinearLayout.LayoutParams(dp(30), dp(34)))
                val details = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                details.addView(tv(author + " · " + formatTime(msg.optDouble("created")), 10.5f, pal.accent, true))
                details.addView(tv(preview, 13f, pal.text).apply {
                    maxLines = 3
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                row.addView(details, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(tv("›", 22f, pal.muted))
                list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(7)
                })
            }
        }
    }

    private fun loadMessagesAround(messageId: String) {
        val cid = activeConvId ?: return
        apiRequest(JSONObject().put("view", true).put("section", "messages")
            .put("conv_id", cid).put("around_id", messageId).put("limit", 60)) { data, error ->
            if (cid != activeConvId) return@apiRequest
            if (error != null) { toast(error); return@apiRequest }
            val next = data?.optJSONArray("messages") ?: JSONArray()
            val byId = linkedMapOf<String, JSONObject>()
            for (i in 0 until messages.length()) {
                messages.optJSONObject(i)?.let { byId[it.optString("id")] = it }
            }
            for (i in 0 until next.length()) {
                next.optJSONObject(i)?.let { byId[it.optString("id")] = it }
            }
            messages = JSONArray().apply {
                byId.values.sortedBy { it.optDouble("created") }.forEach { put(it) }
            }
            MessengerLocalCache.merge(ctx, MessengerLocalCache.accountKey(ctx), cid, next)
            renderMessages()
            scrollToMessage(messageId)
        }
    }

    private fun renderMessages() {
        val host = messagesHost ?: return
        // Skip expensive bubble reconstruction when a refresh returned identical content.
        val scroll = messagesScroll
        val nearBottom = scroll == null || host.height - (scroll.scrollY + scroll.height) < dp(120)
        val firstRender = host.childCount == 0
        val renderConversation = activeConvId.orEmpty()
        val signature = buildString {
            append(renderConversation).append('|').append(messages.length())
            for (i in 0 until messages.length()) {
                val raw = messages.optJSONObject(i) ?: continue
                val msg = resolve(raw)
                append('|').append(msg.optString("id")).append(':').append(msg.optString("type"))
                append(':').append(msg.optString("text").hashCode()).append(':').append(msg.optDouble("created"))
                append(':').append(msg.optString("status")).append(':').append(msg.optDouble("status_at"))
                append(':').append(msg.optDouble("edited_ts")).append(':').append(msg.optBoolean("deleted"))
                append(':').append(msg.optJSONObject("author")?.optString("name").hashCode())
                append(':').append(msg.optBoolean("pinned")).append(':').append(msg.optJSONArray("reactions")?.toString()?.hashCode() ?: 0)
                append(':').append(msg.optDouble("expires_at"))
            }
        }
        if (!firstRender && host === lastMessageRenderHost && renderConversation == lastMessageRenderConversation && signature == lastMessageRenderSignature) return
        lastMessageRenderHost = host
        lastMessageRenderConversation = renderConversation
        lastMessageRenderSignature = signature
        val last = messages.optJSONObject(messages.length() - 1)
        val lastId = last?.optString("id").orEmpty()
        val isNewLast = !firstRender && lastId.isNotBlank() && !messageViews.containsKey(lastId)
        val ownNew = isNewLast && last != null && MessengerMessageModel.from(resolve(last)).mine
        host.removeAllViews()
        messageViews.clear()
        updatePinnedMessageBar()
        if (messages.length() == 0) {
            host.addView(tv("Это начало вашей переписки. Напиши первое сообщение 👋", 13f, pal.muted).apply {
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(30), dp(20), dp(30))
            })
            return
        }
        val nowSec = System.currentTimeMillis() / 1000.0
        var prevKey = ""
        var prevTs = 0.0
        var prevDay = ""
        for (i in 0 until messages.length()) {
            val raw = messages.optJSONObject(i) ?: continue
            val msg = resolve(raw)
            val model = MessengerMessageModel.from(msg)
            val expires = model.expiresAt
            if (expires > 0.0 && expires < nowSec) continue
            val mine = model.mine
            val ts = msg.optDouble("created")
            val authorId = msg.optJSONObject("author")?.optLong("id", 0L) ?: 0L
            val groupKey = if (mine) "me" else authorId.toString() + model.authorName
            val dayKey = if (ts > 0.0) SimpleDateFormat("yyyyDDD", Locale.US).format(Date((ts * 1000).toLong())) else ""
            val newDay = dayKey.isNotEmpty() && dayKey != prevDay
            if (newDay) host.addView(tv(dayLabel(ts), 11f, pal.muted, true).apply {
                setPadding(dp(12), dp(4), dp(12), dp(4))
                background = round(pal.glass, 12, pal.hair)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(12); bottomMargin = dp(4)
            })
            val sameGroup = !newDay && groupKey == prevKey && ts - prevTs < 300.0 && model.type != "call"
            val type = model.type
            val body = if (msg.optBoolean("deleted")) "Сообщение удалено" else when (type) {
                "location", "poll" -> ""
                "image", "voice" -> msg.optString("text", "")
                "file" -> "📎 " + (msg.optJSONObject("media")?.optString("name") ?: "Файл")
                "call" -> callLabel(msg, mine)
                else -> msg.optString("text", "")
            }
            val missedIncoming = model.missedIncoming
            val bubble = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(6))
                background = bubbleShape(mine, sameGroup)
            }
            if (!mine && activeConversation?.optString("type") in setOf("group", "global")) {
                if (!sameGroup) {
                    val authorRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    authorRow.addView(marketAvatarView(msg.optJSONObject("author"), model.authorName.trim().take(1).ifBlank { "K" }.uppercase(), 22),
                        LinearLayout.LayoutParams(dp(22), dp(22)).apply { rightMargin = dp(6) })
                    val systemAuthor = msg.optJSONObject("author")?.optBoolean("system") == true || model.authorName == "KUMAR"
                    val authorLabel = tv(model.authorName + if (systemAuthor) " ◆" else marketBadge(msg.optJSONObject("author")).let { if (it.isNotBlank()) " $it" else "" },
                        11f, if (systemAuthor) Color.rgb(255, 35, 75) else marketNameColor(msg.optJSONObject("author")).takeIf { it != pal.text } ?: pal.accent, true).apply {
                        if (!systemAuthor && authorId != 0L) setOnClickListener { showUserProfile(authorId) }
                    }
                    if (msg.optJSONObject("author")?.optBoolean("verified") == true) {
                        authorLabel.text = VerifiedBadge.name(ctx, authorLabel.text.toString(), true, 14)
                    }
                    authorRow.addView(authorLabel)
                    // Cancels itself when the row is removed; the old animator ran forever per re-render.
                    if (systemAuthor) animateMarketPulse(authorLabel, 720L)
                    bubble.addView(authorRow)
                }
            }
            quoteViewFor(msg, mine)?.let { bubble.addView(it) }
            mediaViewFor(msg, type, mine)?.let { bubble.addView(it) }
            if (body.isNotBlank()) {
                val fragment = Regex("""kumar://music-fragment/([A-Za-z0-9_-]+)\?start=(\d+)&duration=(\d+)""").find(body)
                val bodyText = tv(body, if (isStickerText(body)) 44f else 14f,
                    if (fragment != null) pal.accent else if (mine) pal.onAccent else if (missedIncoming) Color.rgb(255, 92, 92) else pal.text)
                bodyText.maxWidth = (resources.displayMetrics.widthPixels * 0.78f).toInt()
                if (fragment != null) {
                    bodyText.setOnClickListener {
                        val cid = activeConvId ?: return@setOnClickListener
                        val match = fragment
                        val panel = musicPanel ?: KumarMusicRoomView(ctx, cid) {
                            musicPanel = null
                            build()
                        }.also { created ->
                            musicPanel = created
                            addView(created, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                            created.bringToFront()
                        }
                        panel.playFragment(match.groupValues[1], match.groupValues[2].toLongOrNull() ?: 0L,
                            match.groupValues[3].toLongOrNull() ?: 15000L)
                    }
                }
                bubble.addView(bodyText)
            }
            reactionsViewFor(msg, mine)?.let { bubble.addView(it) }
            val messageStatus = msg.optString("status")
            val statusGlyph = when (messageStatus) {
                "read", "delivered" -> "✓✓"
                "sent" -> "✓"
                else -> ""
            }
            val meta = formatTime(msg.optDouble("created")) + if (mine && statusGlyph.isNotBlank()) "  $statusGlyph" else ""
            val metaFull = (if (raw.optString("type") == "e2e") "🔒 " else "") +
                (if (msg.optBoolean("pinned")) "📌 " else "") +
                (if (expires > 0.0) "⏱ " else "") + meta +
                (if (msg.optDouble("edited_ts") > 0.0) " · изменено" else "")
            val metaColor = if (mine && messageStatus == "read") Color.rgb(100, 181, 246)
                else if (mine) Color.argb(220, 255, 255, 255) else pal.muted
            bubble.addView(tv(metaFull, 9f, metaColor).apply {
                gravity = Gravity.END
                setPadding(0, dp(3), 0, 0)
            })
            val line = LinearLayout(ctx).apply {
                gravity = if (mine) Gravity.END else Gravity.START
                addView(bubble, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            if (type != "call") {
                bubble.setOnLongClickListener { showMessageMenu(msg, mine, raw.optString("type")); true }
                attachSwipeToReply(bubble, msg)
            }
            messageViews[msg.optString("id")] = line
            host.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = if (sameGroup) dp(2) else dp(8)
            })
            prevKey = groupKey; prevTs = ts; if (dayKey.isNotEmpty()) prevDay = dayKey
        }
        updatePinnedMessageBar()
        if (isNewLast) messageViews[lastId]?.let { Glass.appear(it) }
        if (firstRender || nearBottom || ownNew) messagesScroll?.post {
            val target = messagesScroll ?: return@post
            // scrollTo instead of fullScroll so the message field keeps focus.
            if (firstRender) target.scrollTo(0, host.height) else target.smoothScrollTo(0, host.height)
        }
    }

    private fun sendText() {
        val input = chatInput ?: return
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        // Clear immediately: network confirmation must not lock the composer.
        // If sending fails, restore the text only when the user has not typed a new one.
        input.setText("")
        refreshActionButton()
        sendPayload("text", text, null) { error ->
            if (error != null && input.text.isNullOrBlank()) {
                input.setText(text)
                input.setSelection(input.text.length)
                refreshActionButton()
            }
        }
    }

    /** Single unified picker: frequent items first, then built-in packs and Market stickers. */
    private fun showMarketStickerPicker() {
        if (activeConvId.isNullOrBlank()) return
        apiRequest(JSONObject().put("view", true).put("section", "profile")) { data, error ->
            if (error != null) { toast(error); return@apiRequest }
            val prefs = MessengerPrefs.p(ctx)
            val usage = runCatching {
                JSONObject(prefs.getString("sticker_usage", "{}") ?: "{}")
            }.getOrDefault(JSONObject())
            val recent = usage.keys().asSequence().toList()
                .sortedByDescending { usage.optInt(it) }
                .take(24)
            val builtIn = linkedMapOf(
                "Кумар" to "🩸🔥💀🕷🦇🖤🕯👁⛓🌹⚡",
                "Эмоции" to "😀😂🥹😍😎🤯🥶😡😭🙄🤔😴",
                "Жесты" to "👍👎👏🙌🤝🙏💪✌🫶🤙👀🤞",
                "Разное" to "🎉🎁🍕☕🚀💎🏆🌙🎧📌💡"
            )
            val marketStickers = mutableListOf<String>()
            val packs = data?.optJSONObject("user")?.optJSONObject("market")?.optJSONArray("stickers")
            for (i in 0 until (packs?.length() ?: 0)) {
                val pack = packs?.optString(i).orEmpty()
                val iterator = BreakIterator.getCharacterInstance(Locale.ROOT)
                iterator.setText(pack)
                var start = iterator.first()
                var end = iterator.next()
                while (end != BreakIterator.DONE) {
                    val value = pack.substring(start, end).trim()
                    if (value.isNotEmpty()) marketStickers += value
                    start = end
                    end = iterator.next()
                }
            }
            val scroll = ScrollView(ctx)
            val grid = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(12))
            }
            var dlg: android.app.Dialog? = null
            fun addGroup(title: String, values: List<String>) {
                val unique = values.distinct().filter { it.isNotBlank() }
                if (unique.isEmpty()) return
                grid.addView(tv(title, 11f, pal.accent, true).apply {
                    setPadding(dp(4), dp(12), dp(4), dp(7))
                })
                unique.chunked(5).forEach { items ->
                    val line = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                    }
                    items.forEach { sticker ->
                        line.addView(tv(sticker, 27f, pal.text).apply {
                            gravity = Gravity.CENTER
                            background = round(pal.panel, 14, pal.stroke)
                            setPadding(dp(7), dp(8), dp(7), dp(8))
                            contentDescription = "Отправить стикер $sticker"
                            setOnClickListener {
                                usage.put(sticker, usage.optInt(sticker) + 1)
                                prefs.edit().putString("sticker_usage", usage.toString()).apply()
                                dlg?.dismiss()
                                sendPayload("text", sticker, null) { }
                            }
                            Glass.pressable(this)
                        }, LinearLayout.LayoutParams(0, dp(50), 1f).apply {
                            leftMargin = dp(3); rightMargin = dp(3); bottomMargin = dp(6)
                        })
                    }
                    repeat((5 - items.size).coerceAtLeast(0)) {
                        line.addView(View(ctx), LinearLayout.LayoutParams(0, dp(50), 1f))
                    }
                    grid.addView(line)
                }
            }
            val recentSet = recent.toSet()
            addGroup("Наиболее часто используемые", recent)
            builtIn.forEach { (name, pack) ->
                val values = pack.codePoints().toArray().map { String(Character.toChars(it)) }
                addGroup(name, values.filterNot { it in recentSet })
            }
            addGroup("Из Kumar Market", marketStickers.filterNot { it in recentSet })
            scroll.addView(grid)
            val built = dialog().bottom().setTitle("Стикеры").setView(scroll)
                .setNegativeButton("Закрыть", null).create()
            dlg = built
            built.show()
        }
    }

    private fun scheduleTyping() {
        val cid = activeConvId ?: return
        typingRunnable?.let { handler.removeCallbacks(it) }
        val task = Runnable { apiRequest(JSONObject().put("action", "typing").put("conv_id", cid)) { _, _ -> } }
        typingRunnable = task
        handler.postDelayed(task, 450)
    }

    private fun loadConversations(onComplete: (() -> Unit)? = null) {
        ensureKeyPublished()
        apiRequestCached(JSONObject().put("view", true).put("section", "list")
            .put("archived", filter == "archived")
            .put("archived_only", filter == "archived")) { data, error ->
            if (data?.optBoolean("_cache_preview") == true) {
                conversations = data.optJSONArray("conversations") ?: JSONArray()
                val offline = data.optBoolean("_cache_offline")
                serverState = if (offline) "⚠ Офлайн · показан локальный кэш" else "● Локальный кэш · синхронизация…"
                serverOk = !offline
                renderList()
                if (offline) onComplete?.invoke()
                return@apiRequestCached
            }
            if (error != null) {
                serverState = "⚠ " + error
                serverOk = false
                renderList()
                onComplete?.invoke()
                return@apiRequestCached
            }
            conversations = data?.optJSONArray("conversations") ?: JSONArray()
            serverState = "● Kumar подключён"
            serverOk = true
            activeConvId?.let { id ->
                (0 until conversations.length()).mapNotNull { conversations.optJSONObject(it) }.firstOrNull { it.optString("id") == id }
                    ?.let { activeConversation = it; updateHeaderStatus() }
            }
            renderList()
            preloadConversationCaches()
            onComplete?.invoke()
        }
    }

    /**
     * Warm the local cache for the most relevant chats while the conversation list is visible.
     * Requests are deliberately serialized and incremental so opening the list never floods the API.
     */
    /**
     * Background mirror: sync recent messages and progressively backfill every conversation.
     * Requests are serialized and throttled; opening a chat always takes priority.
     */
    private fun preloadConversationCaches() {
        if (activeConvId != null || chatPreloadRunning || conversations.length() == 0) return
        val now = System.currentTimeMillis()
        val accountKey = MessengerLocalCache.accountKey(ctx)
        val queue = mutableListOf<Pair<String, String>>()
        for (i in 0 until conversations.length()) {
            val conv = conversations.optJSONObject(i) ?: continue
            val cid = conv.optString("id")
            if (cid.isBlank() || chatPreloadInFlight.contains(cid)) continue
            if (now - (chatPreloadLastAt[cid] ?: 0L) < 60_000L) continue
            queue += cid to MessengerLocalCache.latestMessageId(ctx, accountKey, cid)
        }
        if (queue.isEmpty()) return
        chatPreloadRunning = true
        var index = 0
        fun nextConversation() {
            if (activeConvId != null || index >= queue.size) {
                chatPreloadRunning = false
                return
            }
            val (cid, latestId) = queue[index++]
            chatPreloadInFlight.add(cid)
            chatPreloadLastAt[cid] = System.currentTimeMillis()
            val request = JSONObject().put("view", true).put("section", "messages")
                .put("conv_id", cid).put("limit", 60)
            if (latestId.isNotBlank()) request.put("since_id", latestId)
            apiRequest(request) { data, _ ->
                val page = data?.optJSONArray("messages") ?: JSONArray()
                io.execute {
                    if (page.length() > 0) MessengerLocalCache.merge(ctx, accountKey, cid, page)
                    handler.post {
                        if (activeConvId != null) {
                            chatPreloadInFlight.remove(cid)
                            chatPreloadRunning = false
                            return@post
                        }
                        val cursor = MessengerLocalCache.oldestMessageId(ctx, accountKey, cid)
                            .ifBlank { page.optJSONObject(0)?.optString("id").orEmpty() }
                        if (!MessengerLocalCache.isHistoryComplete(ctx, accountKey, cid) && cursor.isNotBlank()) {
                            preloadOlderConversationPage(cid, cursor, accountKey) {
                                chatPreloadInFlight.remove(cid)
                                handler.postDelayed({ nextConversation() }, 350L)
                            }
                        } else {
                            if (page.length() == 0) MessengerLocalCache.markHistoryComplete(ctx, accountKey, cid)
                            chatPreloadInFlight.remove(cid)
                            handler.postDelayed({ nextConversation() }, 350L)
                        }
                    }
                }
            }
        }
        nextConversation()
    }

    private fun preloadOlderConversationPage(
        convId: String,
        beforeId: String,
        accountKey: String,
        onComplete: () -> Unit
    ) {
        if (activeConvId != null || beforeId.isBlank()) { onComplete(); return }
        val request = JSONObject().put("view", true).put("section", "messages")
            .put("conv_id", convId).put("before_id", beforeId).put("limit", 100)
        apiRequest(request) { data, error ->
            if (error != null || activeConvId != null) { onComplete(); return@apiRequest }
            val page = data?.optJSONArray("messages") ?: JSONArray()
            val hasMore = data?.optBoolean("has_more") == true
            val nextCursor = page.optJSONObject(0)?.optString("id").orEmpty()
            io.execute {
                if (page.length() > 0) MessengerLocalCache.merge(ctx, accountKey, convId, page)
                val finished = page.length() == 0 || !hasMore || nextCursor.isBlank() || nextCursor == beforeId
                if (finished) MessengerLocalCache.markHistoryComplete(ctx, accountKey, convId)
                handler.post {
                    if (finished || activeConvId != null) onComplete()
                    else handler.postDelayed({
                        preloadOlderConversationPage(convId, nextCursor, accountKey, onComplete)
                    }, 350L)
                }
            }
        }
    }

    private fun mergeMessageArrays(first: JSONArray, second: JSONArray): JSONArray {
        val byId = linkedMapOf<String, JSONObject>()
        for (source in listOf(first, second)) {
            for (i in 0 until source.length()) {
                source.optJSONObject(i)?.let { item ->
                    val id = item.optString("id")
                    if (id.isNotBlank()) byId[id] = item
                }
            }
        }
        return JSONArray().apply {
            byId.values.sortedBy { it.optDouble("created", 0.0) }.forEach { put(it) }
        }
    }

    private fun refreshActiveHistoryFromCache(cid: String, accountKey: String) {
        if (cid != activeConvId) return
        io.execute {
            val cached = MessengerLocalCache.load(ctx, accountKey, cid)
            handler.post {
                if (cid == activeConvId) {
                    messages = cached
                    lastMessageRenderSignature = ""
                    renderMessages()
                }
            }
        }
    }

    private fun backfillConversationHistory(cid: String, beforeId: String) {
        if (beforeId.isBlank() || !historyBackfills.add(cid)) return
        val accountKey = MessengerLocalCache.accountKey(ctx)
        fun fetchPage(cursor: String) {
            apiRequest(JSONObject().put("view", true).put("section", "messages")
                .put("conv_id", cid).put("before_id", cursor).put("limit", 100)) { data, error ->
                if (error != null) {
                    historyBackfills.remove(cid)
                    refreshActiveHistoryFromCache(cid, accountKey)
                    return@apiRequest
                }
                val page = data?.optJSONArray("messages") ?: JSONArray()
                val hasMore = data?.optBoolean("has_more") == true
                val nextCursor = page.optJSONObject(0)?.optString("id").orEmpty()
                io.execute {
                    if (page.length() == 0 || !hasMore || nextCursor.isBlank() || nextCursor == cursor) {
                        if (page.length() > 0) MessengerLocalCache.merge(ctx, accountKey, cid, page)
                        MessengerLocalCache.markHistoryComplete(ctx, accountKey, cid)
                    } else {
                        MessengerLocalCache.merge(ctx, accountKey, cid, page)
                    }
                    handler.post {
                        if (page.length() == 0 || !hasMore || nextCursor.isBlank() || nextCursor == cursor) {
                            historyBackfills.remove(cid)
                            refreshActiveHistoryFromCache(cid, accountKey)
                        } else {
                            handler.postDelayed({ fetchPage(nextCursor) }, 420L)
                        }
                    }
                }
            }
        }
        fetchPage(beforeId)
    }

    private fun loadMessages(silent: Boolean, incremental: Boolean = false, onLoaded: (() -> Unit)? = null) {
        val cid = activeConvId ?: return
        val request = JSONObject().put("view", true).put("section", "messages").put("conv_id", cid).put("limit", 60)
        val currentLastId = messages.optJSONObject(messages.length() - 1)?.optString("id").orEmpty()
        if (incremental && currentLastId.isNotBlank()) request.put("since_id", currentLastId)
        apiRequest(request) { data, error ->
            // The reply may arrive after the user opened another chat.
            if (cid != activeConvId) return@apiRequest
            if (error != null) {
                if (!silent) toast(error)
                onLoaded?.invoke()
                return@apiRequest
            }
            val next = data?.optJSONArray("messages") ?: JSONArray()
            val nowTyping = (data?.optJSONArray("typing")?.length() ?: 0) > 0
            if (nowTyping != peerTyping) { peerTyping = nowTyping; updateHeaderStatus() }
            if (nowTyping) {
                typingClear?.let { handler.removeCallbacks(it) }
                typingClear = Runnable { peerTyping = false; updateHeaderStatus() }.also { handler.postDelayed(it, 5000) }
            }
            val existingById = HashMap<String, JSONObject>(messages.length())
            for (i in 0 until messages.length()) {
                messages.optJSONObject(i)?.let { existingById[it.optString("id")] = it }
            }
            var changed = false
            for (i in 0 until next.length()) {
                val incoming = next.optJSONObject(i) ?: continue
                val id = incoming.optString("id")
                if (id.isBlank() || existingById[id]?.toString() != incoming.toString()) changed = true
            }
            if (changed) messages = mergeMessageArrays(messages, next)
            io.execute { MessengerLocalCache.merge(ctx, MessengerLocalCache.accountKey(ctx), cid, next) }
            if (changed || !silent) renderMessages()
            if (!incremental) {
                val hasMore = data?.optBoolean("has_more") == true
                val firstServerId = next.optJSONObject(0)?.optString("id").orEmpty()
                if (hasMore && !MessengerLocalCache.isHistoryComplete(ctx, MessengerLocalCache.accountKey(ctx), cid)) {
                    backfillConversationHistory(cid, firstServerId)
                } else if (!hasMore) {
                    MessengerLocalCache.markHistoryComplete(ctx, MessengerLocalCache.accountKey(ctx), cid)
                }
            }
            val newLast = messages.optJSONObject(messages.length() - 1)?.optString("id").orEmpty()
            if (newLast.isNotBlank() && newLast != lastMarkedReadId) {
                lastMarkedReadId = newLast
                apiRequest(JSONObject().put("action", "read").put("conv_id", cid).put("last_id", newLast)) { _, _ -> }
            }
            onLoaded?.invoke()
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
            if (error == null) preloadConversationCaches()
        }
    }

    /** Paints a saved read response first, then refreshes it from the server. */
    private fun apiRequestCached(body: JSONObject, callback: (JSONObject?, String?) -> Unit) {
        val cacheKey = MessengerDataCache.keyFor(body)
        if (cacheKey == null) { apiRequest(body, callback = callback); return }
        val accountKey = MessengerLocalCache.accountKey(ctx)
        io.execute {
            val cached = try { MessengerDataCache.get(ctx, accountKey, cacheKey) } catch (_: Exception) { null }
            handler.post {
                if (cached != null) callback(JSONObject(cached.toString()).put("_cache_preview", true), null)
                apiRequest(body) { fresh, error ->
                    if (fresh != null) callback(fresh, null)
                    else if (cached == null) callback(null, error)
                    else callback(JSONObject(cached.toString()).put("_cache_preview", true).put("_cache_offline", true), null)
                }
            }
        }
    }

    private fun apiRequest(body: JSONObject, retried: Boolean = false, callback: (JSONObject?, String?) -> Unit) {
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
                MessengerDataCache.keyFor(body)?.let { cacheKey ->
                    try { MessengerDataCache.put(ctx, MessengerLocalCache.accountKey(ctx), cacheKey, json) } catch (_: Exception) { }
                }
                handler.post { callback(json, null) }
            } catch (e: Exception) {
                // Reads are safe to repeat once after a transport error; actions are never resent.
                if (!retried && body.optBoolean("view") && e is java.io.IOException && e !is java.net.UnknownHostException) {
                    apiRequest(body, true, callback)
                    return@execute
                }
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
    private var incomingView: KumarIncomingCallView? = null
    private var incomingCallId: String? = null
    private var ringtone: android.media.Ringtone? = null

    private fun showIncomingCall(id: String, video: Boolean, callerName: String) {
        introGreetingGeneration++
        stopIntroGreeting()
        hideIncomingCall(null)
        incomingCallId = id
        val view = KumarIncomingCallView(ctx, callerName, video,
            onAccept = { acceptIncoming(id, video) },
            onDecline = {
                pendingIncomingInviteIds.remove(id)
                hideIncomingCall(id)
                callRequest(JSONObject().put("action", "decline").put("call_id", id)) { _, _ -> }
            })
        incomingView = view
        attachCallView(view)
        try {
            ringtone = android.media.RingtoneManager.getRingtone(ctx, android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_RINGTONE))?.apply { play() }
        } catch (_: Exception) {}
        // Never ring forever: the server expires the invite, so drop the screen after a minute.
        handler.postDelayed({ if (incomingCallId == id) { pendingIncomingInviteIds.remove(id); hideIncomingCall(id) } }, 60_000L)
    }

    /** Remove the incoming screen (all of them when [id] is null, otherwise only when it is for that call). */
    private fun hideIncomingCall(id: String?) {
        if (id != null && id != incomingCallId) return
        try { ringtone?.stop() } catch (_: Exception) {}
        ringtone = null
        incomingView?.dismiss()
        detachCallView(incomingView)
        incomingView = null
        incomingCallId = null
    }

    fun handleIncomingMessagePush(intent: Intent?) {
        if (intent?.getBooleanExtra(KumarFirebaseMessagingService.EXTRA_MESSAGE_PUSH, false) != true) return
        val convId = intent.getStringExtra(KumarFirebaseMessagingService.EXTRA_MESSAGE_CONVERSATION_ID).orEmpty()
        if (convId.isBlank()) return
        intent.removeExtra(KumarFirebaseMessagingService.EXTRA_MESSAGE_PUSH)
        handler.post {
            apiRequest(JSONObject().put("view", true).put("section", "conv").put("conv_id", convId)) { data, error ->
                if (error != null) { toast(error); return@apiRequest }
                val conv = data?.optJSONObject("conversation") ?: return@apiRequest
                openConversation(conv)
            }
        }
    }

    private fun acceptIncoming(id: String, video: Boolean) {
        val required = if (video) arrayOf(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.CAMERA)
            else arrayOf(android.Manifest.permission.RECORD_AUDIO)
        val missing = required.filter { ctx.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        hideIncomingCall(id)
        if (missing.isNotEmpty()) {
            (ctx as? Activity)?.requestPermissions(missing.toTypedArray(), 7421)
            pendingIncomingInviteIds.remove(id)
            callRequest(JSONObject().put("action", "decline").put("call_id", id)) { _, _ -> }
            toast("Не хватает разрешения на микрофон или камеру. Разреши доступ и попроси перезвонить.")
            return
        }
        // Answering from the lock screen: ask for the PIN/fingerprint, the call keeps going meanwhile.
        (ctx as? Activity)?.let { a ->
            try { (a.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager).requestDismissKeyguard(a, null) } catch (_: Exception) {}
        }
        if (!startCallForeground(video)) { pendingIncomingInviteIds.remove(id); return }
        callRequest(JSONObject().put("action", "join").put("call_id", id)) { data, error ->
            pendingIncomingInviteIds.remove(id)
            if (error != null) {
                stopCallForeground()
                toast(error)
                return@callRequest
            }
            activeCallId = id
            activeCallConvId = incomingCallConvIds[id] ?: activeConvId
            activeCallVideo = video
            callInitiator = false
            syncActiveCallWithService()
            armCallSetupTimeout()
            val call = data?.optJSONObject("call") ?: JSONObject()
            createCallMedia(
                call.optJSONArray("ice_servers"), video,
                call.optInt("self_uid"),
                call.optJSONArray("joined").toIntList(),
                call.optBoolean("group", (call.optJSONArray("participants")?.length() ?: 0) > 2)
            )
        }
    }

    private fun callHost(): ViewGroup = (ctx as? Activity)?.findViewById<ViewGroup>(android.R.id.content) ?: this

    private fun attachCallView(view: View) {
        miniCallHost?.let { mini ->
            (mini.parent as? ViewGroup)?.removeView(mini)
            miniCallHost = null
        }
        if (view.parent != null) return
        view.keepScreenOn = true
        callHost().addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        setCallImmersive(true)
    }

    private fun detachCallView(view: View?) {
        if (view == null) return
        (view.parent as? ViewGroup)?.removeView(view)
        if (callScreen?.parent == null && outgoingView?.parent == null && incomingView?.parent == null) setCallImmersive(false)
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
        introGreetingGeneration++
        stopIntroGreeting()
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
        activeCallConvId = convId
        if (!startCallForeground(video)) return
        activeCallVideo = video
        outgoingCancelled = false
        showOutgoingCall(video)
        callRequest(JSONObject().put("action", "start").put("conv_id", convId).put("video", video)) { data, error ->
            if (error != null) {
                stopCallForeground()
                activeCallVideo = false
                hideOutgoingCall()
                if (!outgoingCancelled) toast(error)
                outgoingCancelled = false
                return@callRequest
            }
            val call = data?.optJSONObject("call") ?: run {
                stopCallForeground()
                activeCallVideo = false
                hideOutgoingCall()
                if (!outgoingCancelled) toast("Сервер не вернул данные звонка.")
                outgoingCancelled = false
                return@callRequest
            }
            if (outgoingCancelled) {
                // The user hung up while the server was still creating the call: close it on the server too.
                outgoingCancelled = false
                activeCallVideo = false
                val cancelledId = call.optString("id")
                if (cancelledId.isNotBlank()) callRequest(JSONObject().put("action", "leave").put("call_id", cancelledId)) { _, _ -> }
                return@callRequest
            }
            outgoingView?.setPhase("ВЫЗОВ")
            activeCallId = call.optString("id")
            callInitiator = true
            syncActiveCallWithService()
            armCallSetupTimeout()
            createCallMedia(
                call.optJSONArray("ice_servers"), video,
                call.optInt("self_uid"),
                call.optJSONArray("joined").toIntList(),
                call.optBoolean("group", (call.optJSONArray("participants")?.length() ?: 0) > 2)
            )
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

    private fun showCallInviteDialog() {
        val callId = activeCallId ?: run { toast("Нет активного звонка."); return }
        val convId = activeCallConvId ?: activeConvId ?: run {
            toast("Не удалось определить групповой чат этого звонка.")
            return
        }
        callRequest(JSONObject().put("action", "state").put("call_id", callId)) { stateData, stateError ->
            if (stateError != null) { toast(stateError); return@callRequest }
            val call = stateData?.optJSONObject("call") ?: JSONObject()
            if (!call.optBoolean("group")) {
                toast("Добавлять участников можно в групповом звонке.")
                return@callRequest
            }
            val participants = mutableSetOf<Int>()
            val joined = mutableSetOf<Int>()
            val current = call.optJSONArray("participants")
            val currentJoined = call.optJSONArray("joined")
            for (i in 0 until (current?.length() ?: 0)) {
                current?.optInt(i)?.takeIf { it != 0 }?.let(participants::add)
            }
            for (i in 0 until (currentJoined?.length() ?: 0)) {
                currentJoined?.optInt(i)?.takeIf { it != 0 }?.let(joined::add)
            }
            val slots = (8 - participants.size).coerceAtLeast(0)
            apiRequest(JSONObject().put("view", true).put("section", "members").put("conv_id", convId)) { membersData, membersError ->
                if (membersError != null) { toast(membersError); return@apiRequest }
                val members = membersData?.optJSONArray("members") ?: JSONArray()
                val candidates = mutableListOf<Triple<Int, String, Boolean>>()
                for (i in 0 until members.length()) {
                    val member = members.optJSONObject(i) ?: continue
                    val user = member.optJSONObject("user") ?: continue
                    val uid = user.optInt("id")
                    if (uid == 0 || uid in joined) continue
                    val alreadyInvited = uid in participants
                    val name = user.optString("name").ifBlank { user.optString("nickname") }.ifBlank { "Пользователь $uid" }
                    val username = user.optString("username").trim().removePrefix("@")
                    val suffix = if (alreadyInvited) "  ·  повторить приглашение" else ""
                    candidates += Triple(uid, (name + if (username.isNotBlank()) "  @$username" else "  ·  $uid") + suffix, alreadyInvited)
                }
                if (candidates.isEmpty()) {
                    toast("Нет новых участников. Сначала добавь человека в группу, затем пригласи его в звонок.")
                    return@apiRequest
                }
                val selected = linkedSetOf<Int>()
                val labels = candidates.map { it.second }.toTypedArray()
                GlassDialog.Builder(ctx).bottom()
                    .setTitle("Добавить в звонок")
                    .setMessage("Выбери участников группы. В одном звонке может быть до 8 человек.")
                    .setMultiChoiceItems(labels) { _, which, checked ->
                        val id = candidates[which].first
                        if (checked) selected.add(id) else selected.remove(id)
                    }
                    .setNegativeButton("Отмена")
                    .setPositiveButtonStayOpen("Пригласить") { dialog, _ ->
                        if (selected.isEmpty()) {
                            toast("Сначала выбери участников.")
                            return@setPositiveButtonStayOpen
                        }
                        val newSelected = selected.count { it !in participants }
                        if (newSelected > slots) {
                            toast("В звонке максимум 8 участников. Можно выбрать ещё $slots.")
                            return@setPositiveButtonStayOpen
                        }
                        callRequest(JSONObject().put("action", "invite").put("call_id", callId)
                            .put("members", JSONArray(selected.toList()))) { result, error ->
                            if (error != null) toast(error) else {
                                val count = result?.optJSONArray("invited")?.length() ?: selected.size
                                (dialog as? android.app.Dialog)?.dismiss()
                                toast("Приглашение отправлено: $count")
                            }
                        }
                    }
                    .show()
            }
        }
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

    private fun setDirectCallCamera(session: KumarCallSession, enabled: Boolean) {
        if (enabled && ctx.checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            callScreen?.setCameraEnabled(false)
            (ctx as? Activity)?.requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 7422)
            toast("Разреши доступ к камере и нажми кнопку камеры ещё раз.")
            return
        }
        try {
            val binder = callService
            if (binder?.activeSession() === session) {
                binder.setCallCameraEnabled(enabled)
            } else {
                session.setCameraEnabled(enabled)
                callScreen?.setCameraEnabled(session.isCameraEnabled)
            }
        } catch (error: Exception) {
            callScreen?.setCameraEnabled(session.isCameraEnabled)
            toast("Не удалось включить камеру: ${error.message ?: "ошибка"}")
        }
    }

    private fun createCallMedia(
        servers: JSONArray?,
        video: Boolean,
        selfUid: Int = 0,
        joinedRoster: List<Int> = emptyList(),
        groupCall: Boolean = false
    ) {
        val mediaCallId = activeCallId ?: return
        if (callService == null) {
            if (callServiceWaitStartedAt == 0L) callServiceWaitStartedAt = android.os.SystemClock.elapsedRealtime()
            bindCallService()
            if (android.os.SystemClock.elapsedRealtime() - callServiceWaitStartedAt < 4000L) {
                handler.postDelayed({
                    if (activeCallId != null && callSession == null) createCallMedia(servers, video, selfUid, joinedRoster, groupCall)
                }, 150L)
                return
            }
            if (groupCall) {
                callServiceWaitStartedAt = 0L
                toast("Не удалось подключить службу группового звонка. Повтори вызов.")
                finishCall(true)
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
            override fun onParticipantVideo(uid: Int, track: org.webrtc.VideoTrack) {
                handler.post { callScreen?.setParticipantVideo(uid, track) }
            }
            override fun onParticipantState(uid: Int, state: PeerConnection.PeerConnectionState) {
                handler.post {
                    if (state == PeerConnection.PeerConnectionState.CONNECTED) {
                        handleCallPeerState(PeerConnection.PeerConnectionState.CONNECTED)
                    } else if (callService?.groupPeerIds()?.isEmpty() == true) {
                        handleCallPeerState(state)
                    }
                }
            }
            override fun onCameraChanged(enabled: Boolean) {
                handler.post { callScreen?.setCameraEnabled(enabled) }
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
        if (groupCall) {
            if (selfUid == 0 || callService == null) {
                toast("Сервер не передал ID участника для группового звонка.")
                finishCall(true)
                return
            }
            try {
                callService?.startGroupMesh(ice, selfUid, joinedRoster)
                val eglContext = callService?.groupEglContext()
                    ?: throw IllegalStateException("Не удалось создать общий медиадвижок")
                callScreen = KumarCallScreen(
                    ctx, eglContext,
                    onMic = { callService?.setGroupMicrophoneEnabled(it) },
                    onCamera = { enabled ->
                        if (enabled && ctx.checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                            callScreen?.setCameraEnabled(false)
                            (ctx as? Activity)?.requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 7422)
                            toast("Разреши доступ к камере и нажми кнопку камеры ещё раз.")
                        } else callService?.setGroupCameraEnabled(enabled)
                    },
                    onSwitchCamera = { callService?.switchGroupCamera() },
                    onAddParticipant = { showCallInviteDialog() },
                    onAudioRoute = { callService?.nextAudioRoute()?.takeIf { it.isNotBlank() }.orEmpty() },
                    onVideoQuality = { "АВТО" },
                    onAdaptiveVideo = { false },
                    onDiagnostics = { "ГРУППОВОЙ ЗВОНОК • MESH" },
                    onHangup = { finishCall(true) },
                    groupCall = true
                ).also { screen ->
                    screen.attachLocal(callService?.groupLocalVideoTrack())
                    screen.setMicrophoneEnabled(true)
                    attachCallView(screen)
                    outgoingView?.bringToFront()
                }
                if (video) {
                    callService?.setGroupCameraEnabled(true)
                    callScreen?.setCameraEnabled(true)
                }
                outgoingView?.let { ring ->
                    if (!ring.micOn) {
                        callService?.setGroupMicrophoneEnabled(false)
                        callScreen?.setMicrophoneEnabled(false)
                    }
                    if (video && !ring.cameraOn) {
                        callService?.setGroupCameraEnabled(false)
                        callScreen?.setCameraEnabled(false)
                    }
                }
            } catch (error: Exception) {
                toast("Не удалось запустить групповой звонок: " + (error.message ?: "ошибка"))
                finishCall(true)
            }
            return
        }
        val session = try {
            callService?.createSession(ice) ?: KumarCallSession(ctx, ice,
                onLocalIce = { candidate ->
                    handler.post {
                        if (activeCallId == mediaCallId) {
                            sendCallSignal("ice", JSONObject().put("candidate", candidate.sdp)
                                .put("mid", candidate.sdpMid).put("mline", candidate.sdpMLineIndex))
                        }
                    }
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
            onCamera = { setDirectCallCamera(session, it) },
            onSwitchCamera = { session.switchCamera() },
            onAddParticipant = { showCallInviteDialog() },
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
            setDirectCallCamera(session, true)
            callScreen?.setCameraEnabled(session.isCameraEnabled)
        }
        outgoingView?.let { ring ->
            // Choices made on the outgoing screen before the media session existed.
            if (!ring.micOn) { session.setMicrophoneEnabled(false); callScreen?.setMicrophoneEnabled(false) }
            if (video && !ring.cameraOn) setDirectCallCamera(session, false)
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
        val session = callSession ?: return
        val callId = activeCallId ?: return
        iceRestartInProgress = true
        session.createIceRestartOffer { offer ->
            handler.post {
                if (activeCallId != callId || callSession !== session) return@post
                if (offer == null) {
                    iceRestartInProgress = false
                    return@post
                }
                sendCallSignal("offer", JSONObject().put("sdp", offer.description)
                    .put("type", offer.type.canonicalForm()))
            }
        }
    }

    private fun flushPendingCallWire() {
        val ws = socket ?: return
        while (pendingCallWire.isNotEmpty()) {
            if (!ws.send(pendingCallWire.first())) break
            pendingCallWire.removeFirst()
        }
    }

    private fun createCallOffer() {
        val session = callSession ?: return
        val callId = activeCallId ?: return
        session.createOffer { offer ->
            handler.post {
                if (activeCallId != callId || callSession !== session) return@post
                if (offer == null) {
                    finishCall(true)
                    return@post
                }
                sendCallSignal("offer", JSONObject().put("sdp", offer.description)
                    .put("type", offer.type.canonicalForm()))
            }
        }
    }

    private fun handleCallSignal(kind: String, data: JSONObject) {
        val session = callSession
        if (session == null) {
            // Signalling can arrive before the media engine is ready. Keep this
            // bounded so a malformed peer cannot grow memory without limit.
            if (pendingSignals.size >= 128) pendingSignals.removeAt(0)
            pendingSignals.add(kind to data)
            return
        }
        val callId = activeCallId ?: return
        when (kind) {
            "offer", "answer" -> {
                val sdp = data.optString("sdp")
                if (sdp.isBlank() || sdp.length > 256_000) return
                val type = if (kind == "offer") SessionDescription.Type.OFFER else SessionDescription.Type.ANSWER
                // A renegotiation/ICE restart creates a new remote-description
                // window. Buffer candidates until that description is accepted.
                remoteSdpReady = false
                session.setRemoteDescription(type, sdp) { ok ->
                    // WebRTC invokes this callback off the UI thread. Serialize
                    // call state and queued ICE changes with incoming WS events.
                    handler.post {
                        if (activeCallId != callId || callSession !== session) return@post
                        if (!ok) {
                            toast("Не удалось применить описание WebRTC ($kind).")
                            return@post
                        }
                        remoteSdpReady = true
                        pendingIce.toList().forEach(session::addRemoteIce)
                        pendingIce.clear()
                        if (kind == "offer") {
                            session.createAnswer { answer ->
                                handler.post {
                                    if (activeCallId != callId || callSession !== session) return@post
                                    if (answer != null) sendCallSignal("answer",
                                        JSONObject().put("sdp", answer.description)
                                            .put("type", answer.type.canonicalForm()))
                                }
                            }
                        }
                    }
                }
            }
            "ice" -> {
                val mid = data.optString("mid")
                if (mid.length > 128) return
                val mline = data.optInt("mline", -1)
                val value = data.optString("candidate")
                if (mline !in 0..65535 || value.isBlank() || value.length > 8192) return
                val candidate = IceCandidate(mid, mline, value)
                if (remoteSdpReady) session.addRemoteIce(candidate)
                else if (pendingIce.size < 256) pendingIce.add(candidate)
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
        activeCallConvId = null
        activeCallVideo = false
        systemPipActive = false
        callConnected = false
        if (!isAttachedToWindow) unregisterCallActionReceiver()
        cancelCallSetupTimeout()
        if (notify && !id.isNullOrBlank()) callRequest(JSONObject().put("action", "leave").put("call_id", id)) { _, _ -> }
        callScreen?.release()
        miniCallHost?.let { mini -> (mini.parent as? ViewGroup)?.removeView(mini) }
        miniCallHost = null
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
                val inviteConvId = event.optString("conv_id")
                if (id.isNotBlank() && inviteConvId.isNotBlank()) incomingCallConvIds[id] = inviteConvId
                if (id.isBlank() || id == activeCallId || !pendingIncomingInviteIds.add(id)) return
                handler.post {
                    if (id == activeCallId) {
                        pendingIncomingInviteIds.remove(id)
                        return@post
                    }
                    showIncomingCall(id, video, callerName)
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
                        hideIncomingCall(endedId)
                        if (endedId == activeCallId) finishCall(false)
                    }
                    "call_error" -> toast(event.optString("msg", "Ошибка звонка."))
                }
            }
            "music_room" -> musicPanel?.refresh()
            "snowman_hit" -> {
                val cid = event.optString("conv_id")
                val messageId = event.optString("msg_id")
                if (cid == activeConvId && messageId.isNotBlank()) {
                    val deleteAt = (event.optDouble("delete_at", 0.0) * 1000.0).toLong()
                    loadMessages(silent = true) { playSnowmanHit(messageId, deleteAt) }
                }
            }
            "snowman_delete" -> {
                val cid = event.optString("conv_id")
                val messageId = event.optString("msg_id")
                if (cid == activeConvId && messageId.isNotBlank()) finishSnowmanHit(messageId)
                else if (cid.isNotBlank()) loadConversations()
            }
            "invalidate", "read", "delivery", "typing", "conversation" -> {
                val cid = event.optString("conv_id")
                if (activeConvId != null && (cid.isBlank() || cid == activeConvId)) loadMessages(silent = true)
                else loadConversations()
            }
        }
    }

    private fun playSnowmanHit(messageId: String, deleteAtMillis: Long) {
        if (deleteAtMillis > 0L && System.currentTimeMillis() >= deleteAtMillis) {
            loadMessages(silent = true)
            return
        }
        if (!snowmanAnimations.add(messageId)) return
        val target = messageViews[messageId]
        if (target == null) {
            snowmanAnimations.remove(messageId)
            return
        }
        val targetLocation = IntArray(2)
        val rootLocation = IntArray(2)
        target.getLocationOnScreen(targetLocation)
        getLocationOnScreen(rootLocation)
        val endX = (targetLocation[0] - rootLocation[0] + target.width / 2f - dp(25))
            .coerceIn(0f, (width - dp(50)).coerceAtLeast(0).toFloat())
        val endY = (targetLocation[1] - rootLocation[1] + target.height / 2f - dp(25))
            .coerceIn(0f, (height - dp(50)).coerceAtLeast(0).toFloat())
        // Snowman enters from the composer side and walks directly to the real message bubble.
        val startX = (width - dp(72)).coerceAtLeast(0).toFloat()
        val startY = (height - dp(170)).coerceAtLeast(0).toFloat()
        val snowman = TextView(ctx).apply {
            text = "⛄"
            textSize = 39f
            gravity = Gravity.CENTER
            elevation = dp(40).toFloat()
            contentDescription = "Снеговик подходит к сообщению"
        }
        addView(snowman, LayoutParams(dp(50), dp(50), Gravity.TOP or Gravity.START))
        snowmanViews[messageId] = snowman
        snowman.translationX = startX
        snowman.translationY = startY
        snowman.scaleX = 0.78f
        snowman.scaleY = 0.78f
        snowman.animate().translationX(endX).translationY(endY).rotationBy(360f)
            .scaleX(1.08f).scaleY(1.08f).setDuration(1050L)
            .setInterpolator(AccelerateDecelerateInterpolator()).withEndAction {
                // A gentle idle bounce keeps the snowman beside the message until the
                // server's shared five-second deletion event reaches both participants.
                val idle = ObjectAnimator.ofFloat(snowman, "translationY", endY, endY - dp(5), endY).apply {
                    duration = 900L
                    repeatCount = ObjectAnimator.INFINITE
                }
                snowmanIdleAnimations[messageId] = idle
                idle.start()
            }.start()
    }

    private fun finishSnowmanHit(messageId: String) {
        val target = messageViews[messageId]
        val snowman = snowmanViews.remove(messageId)
        snowmanIdleAnimations.remove(messageId)?.cancel()
        if (target != null) {
            target.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).setDuration(260L).start()
        }
        if (snowman != null) {
            snowman.animate().alpha(0f).scaleX(0.55f).scaleY(0.55f).rotationBy(-180f)
                .setDuration(300L).withEndAction {
                    (snowman.parent as? ViewGroup)?.removeView(snowman)
                }.start()
        }
        handler.postDelayed({
            snowmanAnimations.remove(messageId)
            loadMessages(silent = true)
        }, 320L)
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

    /** Рисует аватар с предметами Kumar Market. Профиль и список чатов используют один источник стиля. */
    private fun marketFrameColor(value: String): Int = when (value.lowercase()) {
        "crimson" -> KumarTheme.accent
        "gold" -> Color.rgb(245, 196, 81)
        "neon" -> Color.rgb(34, 211, 238)
        else -> try { if (value.startsWith("#")) Color.parseColor(value) else 0 } catch (_: Exception) { 0 }
    }

    private fun marketNameColor(user: JSONObject?): Int {
        val value = user?.optJSONObject("market")?.optJSONObject("color")?.optString("value").orEmpty()
        return try { if (value.startsWith("#")) Color.parseColor(value) else pal.text } catch (_: Exception) { pal.text }
    }

    private fun marketBadge(user: JSONObject?): String {
        val style = user?.optJSONObject("market")
        val badge = style?.optJSONObject("badge")?.optString("value").orEmpty()
        val exclusive = style?.optJSONObject("exclusive")?.optString("value").orEmpty()
        return listOf(badge, exclusive.takeIf { it.isNotBlank() }?.let { "👑 $it" }.orEmpty())
            .filter { it.isNotBlank() }.joinToString(" ")
    }

    /** Persistent, attachment-aware pulse so purchased profile effects remain visible while the card is open. */
    private fun animateMarketPulse(view: View, duration: Long = 820L) {
        if (!KumarTheme.animationsEnabled) return
        val pulse = ObjectAnimator.ofFloat(view, View.ALPHA, 0.58f, 1f).apply {
            this.duration = duration
            repeatMode = android.animation.ValueAnimator.REVERSE
            repeatCount = android.animation.ValueAnimator.INFINITE
        }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (!pulse.isStarted) pulse.start()
            }
            override fun onViewDetachedFromWindow(v: View) {
                pulse.cancel()
            }
        })
        if (view.isAttachedToWindow) pulse.start()
    }

    private fun marketEffectView(value: String): View {
        val (label, foreground, bgColor) = when (value.lowercase()) {
            "flame" -> Triple("🔥  ПЛАМЯ  🔥", Color.rgb(255, 190, 110), Color.rgb(74, 20, 7))
            "sparks" -> Triple("✦  ИСКРЫ  ✨", Color.rgb(255, 190, 230), Color.rgb(70, 13, 43))
            else -> Triple("✨  $value  ✨", Color.WHITE, Color.rgb(58, 18, 38))
        }
        return tv(label, 12f, foreground, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(13), dp(7), dp(13), dp(7))
            background = round(bgColor, 18, foreground)
            animateMarketPulse(this, 680L)
        }
    }

    private fun marketAvatarView(user: JSONObject?, fallback: String, sizeDp: Int, group: Boolean = false): View {
        val style = user?.optJSONObject("market")
        val avatarValue = style?.optJSONObject("avatar")?.optString("value").orEmpty()
        val photo = user?.optJSONObject("avatar_photo")
        val frameValue = style?.optJSONObject("frame")?.optString("value").orEmpty()
        val frame = marketFrameColor(frameValue)
        val inset = if (frame != 0) dp(3) else 0
        val circle = FrameLayout(ctx).apply {
            setPadding(inset, inset, inset, inset)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(pal.bg)
                setStroke(dp(if (frame != 0) 2 else 1), if (frame != 0) frame else pal.stroke)
            }
        }
        val child: View = when {
            avatarValue.isNotBlank() -> TextView(ctx).apply {
                text = avatarValue
                gravity = Gravity.CENTER
                textSize = sizeDp * 0.48f
                setTextColor(pal.text)
            }
            photo?.optString("data").orEmpty().isNotBlank() -> ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(pal.panel) }
                val avatar = cachedImage(photo!!.optString("data"))
                if (avatar != null) setImageBitmap(avatar) else setImageResource(android.R.drawable.sym_def_app_icon)
            }
            else -> TextView(ctx).apply {
                text = fallback
                gravity = Gravity.CENTER
                textSize = if (group) 20f else 16f
                setTypeface(null, Typeface.BOLD)
                setTextColor(pal.onAccent)
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(pal.accent) }
            }
        }
        circle.addView(child, FrameLayout.LayoutParams(-1, -1))
        val root = FrameLayout(ctx)
        val boxPx = dp(sizeDp)
        root.addView(circle, FrameLayout.LayoutParams(-1, -1).apply {
            if (!group) setMargins((boxPx * 0.07f).toInt(), (boxPx * 0.14f).toInt(), (boxPx * 0.07f).toInt(), 0)
        })
        if (!group && MessengerPrefs.p(ctx).getBoolean("christmas_theme", true)) {
            val santaHat = SantaHatView(ctx).apply {
                contentDescription = "Новогодняя шапочка"
                elevation = dp(3).toFloat()
            }
            root.addView(
                santaHat,
                FrameLayout.LayoutParams((boxPx * 0.44f).toInt(), (boxPx * 0.34f).toInt(), Gravity.TOP or Gravity.START).apply {
                    leftMargin = (boxPx * 0.01f).toInt()
                    topMargin = 0
                }
            )
        }
        if (frame != 0 && frameValue.equals("neon", true)) {
            val glow = View(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(3), Color.rgb(34, 211, 238))
                }
            }
            circle.addView(glow, FrameLayout.LayoutParams(-1, -1))
            animateMarketPulse(glow, 620L)
        }
        return root
    }

    private fun conversationAvatarView(conv: JSONObject, fallback: String, sizeDp: Int, group: Boolean): View {
        val encoded = conv.optJSONObject("avatar")?.optString("data").orEmpty()
        if (encoded.isBlank()) return marketAvatarView(conv.optJSONObject("peer"), fallback, sizeDp, group)
        val bitmap = cachedImage(encoded) ?: return marketAvatarView(conv.optJSONObject("peer"), fallback, sizeDp, group)
        val image = ImageView(ctx).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(pal.panel)
                setStroke(dp(1), pal.stroke)
            }
        }
        return FrameLayout(ctx).apply {
            addView(image, FrameLayout.LayoutParams(-1, -1))
            contentDescription = "Аватар чата"
        }
    }

    /** Shared compact profile card for peer previews and profile overlays. */
    private fun profileCard(user: JSONObject, own: Boolean): LinearLayout {
        val name = user.optString("name", "Пользователь").ifBlank { "Пользователь" }
        val username = user.optString("username").ifBlank { "не задан" }
        val id = user.optString("kumar_id").ifBlank { "—" }
        val style = user.optJSONObject("market")
        val theme = when (style?.optJSONObject("theme")?.optString("value")) {
            "blood" -> KumarTheme.primary
            "ice" -> Color.rgb(56, 189, 248)
            "gold" -> Color.rgb(245, 196, 81)
            else -> pal.stroke
        }
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(13), dp(14), dp(13))
            background = round(pal.panel, 22, theme)
        }
        val cover = profilePhoto(user.optJSONObject("cover_photo"))
        if (cover != null) card.addView(ImageView(ctx).apply {
            setImageBitmap(cover)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = round(pal.bg, 16)
            clipToOutline = true
        }, LinearLayout.LayoutParams(-1, dp(96)).apply { bottomMargin = dp(10) })

        val identity = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val avatar = marketAvatarView(user, name.take(1).uppercase().ifBlank { "K" }, 68)
        identity.addView(avatar, LinearLayout.LayoutParams(dp(76), dp(76)))
        val details = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
        val marks = listOf(style?.optJSONObject("badge")?.optString("value").orEmpty(),
            style?.optJSONObject("exclusive")?.optString("value")?.let { "👑 $it" }.orEmpty())
            .filter { it.isNotBlank() }.joinToString(" ")
        details.addView(tv("", 18f, marketNameColor(user), true).apply {
            text = VerifiedBadge.name(ctx, name + if (marks.isNotBlank()) " $marks" else "", user.optBoolean("verified"), 20)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        details.addView(tv("@$username", 12f, pal.muted))
        details.addView(tv(if (user.optBoolean("online")) "● В сети" else "Kumar ID · $id",
            10.5f, if (user.optBoolean("online")) pal.ok else pal.muted))
        identity.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(identity)

        style?.optJSONObject("effect")?.optString("value")?.takeIf { it.isNotBlank() }?.let {
            card.addView(marketEffectView(it), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(9) })
        }
        val bio = user.optString("bio").ifBlank { "Описание пока не добавлено." }
        card.addView(tv(bio, 13f, pal.text).apply { setPadding(0, dp(12), 0, dp(10)) })
        val divider = View(ctx).apply { setBackgroundColor(pal.hair) }
        card.addView(divider, LinearLayout.LayoutParams(-1, dp(1)).apply { bottomMargin = dp(9) })
        val idRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        idRow.addView(tv("Kumar ID", 11f, pal.muted), LinearLayout.LayoutParams(0, -2, 1f))
        idRow.addView(tv(id, 12f, pal.accent, true).apply {
            setOnClickListener {
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                    ?.setPrimaryClip(ClipData.newPlainText("Kumar ID", id))
                toast("Kumar ID скопирован")
            }
        })
        card.addView(idRow)
        val music = user.optJSONObject("intro_music")
        if (music != null) {
            card.addView(tv(if (music.optBoolean("enabled", true)) "♫ Музыкальное приветствие включено"
                else "♫ Музыкальное приветствие выключено", 11f, pal.muted).apply {
                setPadding(0, dp(8), 0, 0)
            })
        }
        if (own) card.addView(profileAction("Изменить музыку") { pickProfileMusic() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        return card
    }

    /** Opens the bottom "Профиль" tab; set by MainActivity. */
    var onOpenProfile: (() -> Unit)? = null
    var onOpenFeedPost: ((Long) -> Unit)? = null
    private var profileColumn: LinearLayout? = null
    private var profileRoot: ScrollView? = null
    private var profileLoaded = false
    private var profileGeneration = 0

    fun profilePage(): View = profileRoot ?: ScrollView(ctx).apply {
        isFillViewport = true
        clipToPadding = false
        setBackgroundColor(pal.bg)
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(24))
        }
        addView(column)
        profileColumn = column
        profileRoot = this
    }

    private fun profileMessage(text: String, retry: Boolean) {
        val column = profileColumn ?: return
        column.removeAllViews()
        column.addView(tv(text, 14f, pal.muted).apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(80), dp(16), dp(16))
        })
        if (retry) column.addView(Glass.pillButton(ctx, "Повторить", true) { loadProfile() },
            LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
    }

    fun ensureOwnProfile(force: Boolean = false) {
        if (ownProfileLoading) {
            if (force) ownProfileRefreshPending = true
            return
        }
        if (ownProfileLoaded && !force) return
        ownProfileLoading = true
        apiRequestCached(JSONObject().put("view", true).put("section", "profile")) { data, error ->
            if (data?.optBoolean("_cache_preview") == true) {
                ownProfile = data.optJSONObject("user")
                ownProfileLoaded = ownProfile != null
                ownAvatarHost?.let { renderOwnAvatar(it, 36) }
                onOwnProfileUpdated?.invoke()
                if (data.optBoolean("_cache_offline")) ownProfileLoading = false
                return@apiRequestCached
            }
            ownProfileLoading = false
            if (error == null) {
                ownProfile = data?.optJSONObject("user")
                ownProfileLoaded = ownProfile != null
                ownAvatarHost?.let { renderOwnAvatar(it, 36) }
                onOwnProfileUpdated?.invoke()
            }
            if (ownProfileRefreshPending) {
                ownProfileRefreshPending = false
                ownProfileLoaded = false
                ensureOwnProfile(force = true)
            }
        }
    }

    fun renderOwnAvatar(container: FrameLayout, sizeDp: Int = 22) {
        container.removeAllViews()
        val user = ownProfile
        val fallback = user?.optString("name").orEmpty().trim().take(1).ifBlank { "K" }.uppercase()
        val avatar = marketAvatarView(user, fallback, sizeDp)
        avatar.contentDescription = "Открыть мой профиль"
        avatar.setOnClickListener { onOpenProfile?.invoke() }
        Glass.pressable(avatar)
        container.addView(avatar, FrameLayout.LayoutParams(dp(sizeDp), dp(sizeDp), Gravity.CENTER))
        if (user == null) ensureOwnProfile()
    }

    fun refreshProfileAppearance() {
        ownProfileLoaded = false
        if (ownProfileLoading) ownProfileRefreshPending = true
        if (profileRoot?.isShown == true) loadProfile()
        else ensureOwnProfile(force = true)
        if (screenVisible) {
            if (activeConvId == null) loadConversations() else loadMessages(silent = true)
        }
    }

    private fun profilePhoto(photo: JSONObject?): Bitmap? = cachedImage(photo?.optString("data").orEmpty())

    private fun profileThemeColor(value: String): Int = when (value.lowercase()) {
        "blood" -> KumarTheme.primary
        "ice" -> Color.rgb(56, 189, 248)
        "gold" -> Color.rgb(245, 196, 81)
        else -> 0
    }

    private fun profileAction(label: String, primary: Boolean = false, action: () -> Unit): TextView =
        Glass.pillButton(ctx, label, primary, action).apply {
            textSize = 10.5f
            setPadding(dp(7), dp(13), dp(7), dp(13))
            maxLines = 2
        }

    /**
     * Minimal profile surface: one identity card, a short action row and grouped details.
     * Editing, wardrobe, music and privacy controls stay available, but are no longer
     * scattered across several competing cards.
     */
    private fun renderOwnProfile(user: JSONObject) {
        val column = profileColumn ?: return
        ownProfile = user
        ownProfileLoaded = true
        ownAvatarHost?.let { renderOwnAvatar(it, 36) }
        onOwnProfileUpdated?.invoke()

        val market = user.optJSONObject("market")
        val themeAccent = profileThemeColor(market?.optJSONObject("theme")?.optString("value").orEmpty())
            .takeIf { it != 0 } ?: pal.accent
        val name = user.optString("name", "Пользователь").ifBlank { "Пользователь" }
        val username = user.optString("username").trim()
        val id = user.optString("kumar_id").ifBlank { "—" }
        val coverPhoto = profilePhoto(user.optJSONObject("cover_photo"))
        val about = user.optString("bio").ifBlank { "Добавь пару слов о себе." }

        column.removeAllViews()
        column.setPadding(dp(14), dp(12), dp(14), dp(28))

        val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(tv("Профиль", 22f, pal.text, true), LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(profileAction("Изменить") { showEditProfile(user) })
        top.addView(profileAction("Настройки") { onOpenAppSettings?.invoke() ?: showSettings() }.apply {
            setPadding(dp(10), dp(11), dp(10), dp(11))
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) })
        column.addView(top)
        val hero = FrameLayout(ctx).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(themeAccent, pal.panel, pal.bg)).apply { cornerRadius = dp(24).toFloat() }
            clipToOutline = true
        }
        if (coverPhoto != null) hero.addView(ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageBitmap(coverPhoto)
            alpha = 0.62f
        }, FrameLayout.LayoutParams(-1, -1))
        hero.addView(View(ctx).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(12, 0, 0, 0), Color.argb(205, 0, 0, 0)))
        }, FrameLayout.LayoutParams(-1, -1))
        val identity = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(22), dp(14), dp(18))
        }
        val avatarSize = 66
        val avatar = marketAvatarView(user, name.take(1).uppercase().ifBlank { "K" }, avatarSize).apply {
            contentDescription = "Сменить аватар"
            setOnClickListener { pickProfileImage() }
        }
        Glass.pressable(avatar)
        identity.addView(avatar, LinearLayout.LayoutParams(dp(avatarSize), dp(avatarSize)))
        val details = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(13), 0, 0, 0) }
        val displayName = name + marketBadge(user).let { if (it.isNotBlank()) " $it" else "" }
        details.addView(tv("", 18f, marketNameColor(user), true).apply {
            val verified = user.optBoolean("verified")
            text = VerifiedBadge.name(ctx, displayName, verified, 22)
            if (verified) setOnClickListener { dialog().setMessage(VerifiedBadge.INFO).setPositiveButton("Понятно", null).show() }
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        details.addView(tv(if (username.isNotBlank()) "@$username" else "Аккаунт Kumar", 12f, Color.rgb(224, 218, 226)))
        val title = user.optString("custom_title").ifBlank { user.optString("donor_label") }
        if (title.isNotBlank()) details.addView(tv(title, 11f, Color.WHITE, true))
        details.addView(tv(if (user.optBoolean("online")) "● В сети" else "Kumar ID · $id",
            11f, if (user.optBoolean("online")) pal.ok else Color.rgb(215, 208, 218)))
        identity.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
        val coverButton = tv("▧", 18f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            background = round(Color.argb(150, 12, 8, 12), 28)
            contentDescription = "Изменить обложку"
            setOnClickListener { pickProfileCover() }
        }
        hero.addView(coverButton, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP or Gravity.END)
            .apply { setMargins(0, dp(10), dp(10), 0) })
        hero.addView(identity, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        market?.optJSONObject("effect")?.optString("value")?.takeIf { it.isNotBlank() }?.let {
            hero.addView(marketEffectView(it), FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START)
                .apply { setMargins(dp(12), dp(12), 0, 0) })
        }
        column.addView(hero, LinearLayout.LayoutParams(-1, dp(138)).apply { topMargin = dp(12) })

        val quick = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        quick.addView(profileAction("Оформление") { onOpenMarket?.invoke() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(5) })
        quick.addView(profileAction("Поделиться") {
            val share = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, if (id == "—") "Мой профиль Kumar" else "Мой Kumar ID: $id")
            try { ctx.startActivity(Intent.createChooser(share, "Поделиться профилем")) }
            catch (_: Exception) { toast("Не удалось открыть отправку.") }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(5) })
        column.addView(quick, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })

        val stats = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(13), dp(8), dp(13))
            background = round(pal.panel, 18, pal.hair)
        }
        fun stat(value: Int, caption: String) = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(tv(value.toString(), 17f, pal.text, true))
            addView(tv(caption, 10f, pal.muted))
        }
        stats.addView(stat(user.optInt("posts_count"), "публикации"), LinearLayout.LayoutParams(0, -2, 1f))
        stats.addView(stat(user.optInt("followers_count"), "подписчики"), LinearLayout.LayoutParams(0, -2, 1f))
        stats.addView(stat(user.optInt("following_count"), "подписки"), LinearLayout.LayoutParams(0, -2, 1f))
        column.addView(stats, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        val aboutCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(13), dp(15), dp(13))
            background = round(pal.panel, 18, pal.hair)
        }
        aboutCard.addView(tv("О СЕБЕ", 10f, pal.muted, true))
        aboutCard.addView(tv(about, 13f, pal.text).apply { setPadding(0, dp(6), 0, dp(8)) })
        val idRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        idRow.addView(tv("Kumar ID", 11f, pal.muted), LinearLayout.LayoutParams(0, -2, 1f))
        idRow.addView(tv(id, 12f, pal.text, true).apply {
            setOnClickListener {
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                    ?.setPrimaryClip(ClipData.newPlainText("Kumar ID", id))
                toast("Kumar ID скопирован")
            }
        })
        aboutCard.addView(idRow)
        column.addView(aboutCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        val wardrobe = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(13), dp(15), dp(13))
            background = round(pal.panel, 18, pal.hair)
        }
        val wardrobeHead = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        wardrobeHead.addView(tv("ОФОРМЛЕНИЕ", 10f, pal.muted, true), LinearLayout.LayoutParams(0, -2, 1f))
        wardrobeHead.addView(tv("Открыть Market  ›", 11f, pal.accent, true).apply {
            setOnClickListener { onOpenMarket?.invoke() }
        })
        wardrobe.addView(wardrobeHead)
        val slots = listOf("avatar" to "Аватар", "frame" to "Рамка", "theme" to "Тема",
            "color" to "Цвет имени", "effect" to "Эффект", "badge" to "Значок")
        val equipped = slots.mapNotNull { (slot, label) ->
            val item = market?.optJSONObject(slot) ?: return@mapNotNull null
            val value = item.optString("title").ifBlank { item.optString("value") }
            if (value.isBlank()) null else "$label · $value"
        }
        wardrobe.addView(tv(if (equipped.isEmpty()) "Пока нет активных предметов. Собери свой стиль в Market."
            else equipped.joinToString("   •   "), 12f, pal.text).apply {
            setPadding(0, dp(8), 0, 0)
        })
        column.addView(wardrobe, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        val treeSection = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(15), dp(14), dp(15), dp(14))
            background = round(pal.panel, 18, pal.hair)
            isClickable = true
            isFocusable = true
            contentDescription = "Открыть новогоднюю ёлочку"
            setOnClickListener { onOpenTree?.invoke() }
        }
        val treeBadge = FrameLayout(ctx).apply {
            background = round(KumarTheme.alpha(pal.accent, 28), 15, KumarTheme.alpha(pal.accent, 85))
            addView(tv("🎄", 25f, pal.text).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER))
        }
        treeSection.addView(treeBadge, LinearLayout.LayoutParams(dp(48), dp(48)))
        val treeLabels = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
            addView(tv("НОВОГОДНЯЯ ЁЛОЧКА", 11f, pal.text, true))
            addView(tv("Укрась её вместе с пользователями Kumar", 11f, pal.muted).apply {
                setPadding(0, dp(4), 0, 0)
                maxLines = 2
            })
        }
        treeSection.addView(treeLabels, LinearLayout.LayoutParams(0, -2, 1f))
        treeSection.addView(tv("›", 28f, pal.accent, true))
        Glass.pressable(treeSection)
        column.addView(treeSection, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        val music = user.optJSONObject("intro_music")
        val musicCard = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(15), dp(12), dp(15), dp(12))
            background = round(pal.panel, 18, pal.hair)
        }
        val musicInfo = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        musicInfo.addView(tv("МУЗЫКАЛЬНОЕ ПРИВЕТСТВИЕ", 9.5f, pal.muted, true))
        musicInfo.addView(tv(if (music?.optBoolean("enabled", true) == true) "Настроено" else "Не настроено",
            12f, pal.text, true).apply { setPadding(0, dp(4), 0, 0) })
        musicCard.addView(musicInfo, LinearLayout.LayoutParams(0, -2, 1f))
        musicCard.addView(profileAction("Выбрать трек") { pickProfileMusic() })
        column.addView(musicCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        if (!profileLoaded) Glass.appear(hero)
        profileLoaded = true
    }

    private fun loadProfilePosts() {
        val column = profileColumn ?: return
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(13), dp(15), dp(13))
            background = round(pal.panel, 18, pal.hair)
        }
        card.addView(tv("АКТИВНОСТЬ", 10f, pal.muted, true))
        card.addView(tv("Загружаю публикации…", 12f, pal.muted).apply { setPadding(0, dp(8), 0, 0) })
        column.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        io.execute {
            val result = runCatching {
                val token = Auth.accessToken(ctx)
                val base = (Brain.prefs(ctx).getString("url", "https://kumar-os.duckdns.org")
                    ?: "https://kumar-os.duckdns.org").trimEnd('/')
                val connection = java.net.URL(base + "/jarvis/feed").openConnection() as java.net.HttpURLConnection
                try {
                    connection.requestMethod = "POST"
                    connection.connectTimeout = 10000
                    connection.readTimeout = 15000
                    connection.doOutput = true
                    connection.setRequestProperty("Authorization", "Bearer " + token)
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    connection.outputStream.use { it.write(JSONObject().put("action", "profile_posts").put("limit", 20).toString().toByteArray(Charsets.UTF_8)) }
                    val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
                    JSONObject(stream?.bufferedReader()?.use { it.readText() } ?: "{}")
                } finally { connection.disconnect() }
            }.getOrNull()
            handler.post {
                if (card.parent == null) return@post
                card.removeAllViews()
                card.addView(tv("АКТИВНОСТЬ", 10f, pal.muted, true))
                val posts = result?.optJSONArray("posts") ?: JSONArray()
                if (result?.optBoolean("ok") != true || posts.length() == 0) {
                    card.addView(tv(if (result?.optBoolean("ok") == true) "Пока нет публикаций." else "Не удалось загрузить активность.",
                        12f, pal.muted).apply { setPadding(0, dp(8), 0, 0) })
                } else {
                    for (i in 0 until posts.length()) {
                        val post = posts.optJSONObject(i) ?: continue
                        val preview = post.optString("body").ifBlank { "Публикация с медиа" }.take(120)
                        val row = tv("↗  $preview", 12f, pal.text).apply {
                            setPadding(0, dp(10), 0, dp(10))
                            isClickable = true
                            setOnClickListener { onOpenFeedPost?.invoke(post.optLong("id")) }
                        }
                        card.addView(row)
                        if (i < posts.length() - 1) card.addView(View(ctx).apply { setBackgroundColor(pal.hair) },
                            LinearLayout.LayoutParams(-1, dp(1)))
                    }
                }
            }
        }
    }

    fun loadProfile() {
        val column = profileColumn ?: return
        profileRoot?.setBackgroundColor(pal.bg)
        if (!profileLoaded) profileMessage("Загружаю профиль Kumar…", false)
        val generation = ++profileGeneration
        apiRequest(JSONObject().put("view", true).put("section", "profile")) { data, error ->
            if (generation != profileGeneration) return@apiRequest
            if (error != null) {
                if (profileLoaded) toast(error) else profileMessage(error, true)
                return@apiRequest
            }
            val user = data?.optJSONObject("user") ?: JSONObject()
            renderOwnProfile(user)
            loadProfilePosts()
        }
    }

    private fun pickProfileImage() {
        try {
            (ctx as? Activity)?.startActivityForResult(
                Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), REQUEST_PICK_PROFILE_IMAGE
            )
        } catch (_: Exception) { toast("Не удалось открыть выбор изображения.") }
    }

    private fun pickProfileCover() {
        try {
            (ctx as? Activity)?.startActivityForResult(
                Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), REQUEST_PICK_PROFILE_COVER
            )
        } catch (_: Exception) { toast("Не удалось открыть выбор обложки.") }
    }

    private fun showEditProfile(user: JSONObject) {
        val form = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(4))
        }
        fun field(hint: String, value: String, multiline: Boolean = false, username: Boolean = false) = EditText(ctx).apply {
            this.hint = hint
            setText(value)
            setTextColor(pal.text)
            setHintTextColor(pal.muted)
            textSize = 14f
            inputType = when {
                multiline -> android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                username -> android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                else -> android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            }
            if (multiline) { minLines = 3; maxLines = 5 } else setSingleLine()
            background = round(pal.bg, 12, pal.stroke)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val nickname = field("Никнейм", user.optString("nickname").ifBlank { user.optString("name") })
        val username = field("Username без @", user.optString("username"), username = true)
        val bio = field("Описание профиля (до 300 символов)", user.optString("bio"), true)
        form.addView(tv("НИКНЕЙМ", 10f, pal.muted, true))
        form.addView(nickname, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(5); bottomMargin = dp(10) })
        form.addView(tv("USERNAME", 10f, pal.muted, true))
        form.addView(username, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(5); bottomMargin = dp(10) })
        form.addView(tv("ОПИСАНИЕ", 10f, pal.muted, true))
        form.addView(bio, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(5) })
        form.addView(tv("ФОТО ПРОФИЛЯ", 10f, pal.muted, true).apply { setPadding(0, dp(12), 0, dp(4)) })
        form.addView(tv("📷  СМЕНИТЬ АВАТАРКУ", 12f, pal.accent, true).apply {
            setPadding(dp(10), dp(12), dp(10), dp(12))
            setOnClickListener { pickProfileImage() }
        })
        form.addView(tv("▧  СМЕНИТЬ ОБЛОЖКУ", 12f, pal.accent, true).apply {
            setPadding(dp(10), dp(10), dp(10), dp(12))
            setOnClickListener { pickProfileCover() }
        })
        dialog().setTitle("РЕДАКТИРОВАТЬ ПРОФИЛЬ").setView(form)
            .setPositiveButton("СОХРАНИТЬ") { _, _ ->
                val nick = nickname.text.toString().trim()
                val about = bio.text.toString().trim()
                val newUsername = username.text.toString().trim().removePrefix("@")
                val oldUsername = user.optString("username").trim()
                val body = JSONObject().put("action", "profile_update")
                    .put("nickname", nick).put("bio", about)
                if (newUsername.isNotBlank() && newUsername != oldUsername) body.put("username", newUsername)
                apiRequest(body) { _, err ->
                    if (err != null) toast(err) else { toast("Профиль обновлён."); loadProfile(); build() }
                }
            }.setNegativeButton("ОТМЕНА", null).show()
    }

    fun onProfileImagePickCancelled() {
        pendingAdminAvatarPick = false
        pendingGroupAvatarConvId = null
    }

    fun onProfileImagePicked(uri: Uri?) {
        if (uri == null) {
            pendingAdminAvatarPick = false
            pendingGroupAvatarConvId = null
            return
        }
        val groupAvatarCid = pendingGroupAvatarConvId
        if (groupAvatarCid != null) {
            pendingGroupAvatarConvId = null
            toast("Обновляю аватар группы…")
            io.execute {
                val bytes = try { shrinkImage(uri) } catch (_: Exception) { null }
                if (bytes == null) {
                    handler.post { toast("Не удалось подготовить изображение.") }
                    return@execute
                }
                val avatar = JSONObject().put("mime", "image/jpeg")
                    .put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
                apiRequest(JSONObject().put("action", "update_group")
                    .put("conv_id", groupAvatarCid).put("avatar", avatar)) { data, err ->
                    if (err != null) {
                        toast(err)
                    } else {
                        data?.optJSONObject("conversation")?.let { activeConversation = it }
                        loadConversations()
                        toast("Аватар группы обновлён.")
                    }
                }
            }
            return
        }
        if (pendingAdminAvatarPick) {
            pendingAdminAvatarPick = false
            val token = MessengerPrefs.p(ctx).getString("admin_token", "").orEmpty()
            if (token.isBlank()) { toast("Админ-сессия истекла. Войди снова."); return }
            toast("Обновляю аватар Kumar CHAT…")
            io.execute {
                val bytes = try { shrinkImage(uri) } catch (_: Exception) { null }
                if (bytes == null) { handler.post { toast("Не удалось подготовить изображение.") }; return@execute }
                val payload = JSONObject().put("action", "admin_update_global_profile").put("admin_token", token)
                    .put("avatar", JSONObject().put("mime", "image/jpeg").put("data", Base64.encodeToString(bytes, Base64.NO_WRAP)))
                apiRequest(payload) { _, err ->
                    if (err != null) toast(err) else { toast("Аватар Kumar CHAT обновлён."); loadConversations() }
                }
            }
            return
        }
        toast("Обновляю аватарку…")
        io.execute {
            val bytes = try { shrinkImage(uri) } catch (_: Exception) { null }
            if (bytes == null) { handler.post { toast("Не удалось подготовить изображение.") }; return@execute }
            val payload = JSONObject().put("action", "profile_update").put("avatar",
                JSONObject().put("mime", "image/jpeg").put("data", Base64.encodeToString(bytes, Base64.NO_WRAP)))
            apiRequest(payload) { _, err ->
                if (err != null) toast(err) else {
                    toast("Аватарка обновлена.")
                    ownProfileLoaded = false
                    loadProfile()
                    build()
                }
            }
        }
    }

    fun onProfileCoverPicked(uri: Uri?) {
        if (uri == null) return
        toast("Подготавливаю обложку…")
        io.execute {
            // Messenger API has a 1 MB JSON limit; keep the binary cover safely below it after Base64 encoding.
            val bytes = try { shrinkImage(uri, maxBytes = 600_000, maxSideLimit = 1920) } catch (_: Exception) { null }
            if (bytes == null) {
                handler.post { toast("Не удалось подготовить обложку. Попробуй другое фото.") }
                return@execute
            }
            val payload = JSONObject().put("action", "profile_update").put("cover",
                JSONObject().put("mime", "image/jpeg").put("data", Base64.encodeToString(bytes, Base64.NO_WRAP)))
            apiRequest(payload) { _, err ->
                if (err != null) toast(err) else {
                    toast("Обложка обновлена.")
                    ownProfileLoaded = false
                    loadProfile()
                    build()
                }
            }
        }
    }

    private fun pickProfileMusic() {
        try {
            (ctx as? Activity)?.startActivityForResult(
                Intent(Intent.ACTION_GET_CONTENT).setType("audio/*"), REQUEST_PICK_PROFILE_MUSIC
            )
        } catch (_: Exception) { toast("Не удалось открыть выбор аудиофайла.") }
    }

    fun onProfileMusicPicked(uri: Uri?) {
        if (uri == null) return
        val duration = try {
            MediaMetadataRetriever().let { retriever ->
                retriever.setDataSource(ctx, uri)
                val d = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                retriever.release()
                d
            }
        } catch (_: Exception) { 0L }
        if (duration < 5000L) { toast("Песня должна быть длиннее 5 секунд."); return }
        val maxStart = (duration - 5000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val preview = TextView(ctx).apply { text = "Выбери начало отрывка. Длина будет ровно 5 секунд."; setTextColor(pal.muted); textSize = 12f }
        val seek = SeekBar(ctx).apply { max = maxStart; progress = 0 }
        val time = tv("Начало: 0:00", 12f, pal.accent, true)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                time.text = "Начало: %d:%02d".format(progress / 60000, (progress / 1000) % 60)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(4))
            addView(preview)
            addView(time)
            addView(seek)
            addView(tv("▶  ПРОСЛУШАТЬ ФРАГМЕНТ", 12f, pal.accent, true).apply {
                setPadding(0, dp(10), 0, dp(8))
                setOnClickListener { previewProfileClip(uri, seek.progress.toLong()) }
            })
        }
        dialog().setTitle("МУЗЫКА ПРОФИЛЯ • 5 СЕКУНД").setView(box)
            .setPositiveButton("СОХРАНИТЬ ФРАГМЕНТ") { _, _ -> exportProfileClip(uri, seek.progress.toLong()) }
            .setNegativeButton("ОТМЕНА", null).show()
    }

    private fun previewProfileClip(uri: Uri, startMs: Long) {
        try {
            introPlayer?.release()
            introPlayer = MediaPlayer().apply {
                setDataSource(ctx, uri)
                setOnPreparedListener { player ->
                    player.seekTo(startMs.toInt())
                    player.start()
                    handler.postDelayed({
                        try { if (player.isPlaying) player.stop() } catch (_: Exception) {}
                        try { player.release() } catch (_: Exception) {}
                        if (introPlayer === player) introPlayer = null
                    }, 5000L)
                }
                setOnErrorListener { player, _, _ -> player.release(); if (introPlayer === player) introPlayer = null; true }
                prepareAsync()
            }
        } catch (_: Exception) { toast("Не удалось прослушать этот аудиофайл.") }
    }

    private fun exportProfileClip(uri: Uri, startMs: Long) {
        val out = java.io.File(ctx.cacheDir, "kumar_profile_intro_" + System.currentTimeMillis() + ".mp4")
        toast("Обрезаю и кодирую 5-секундный фрагмент…")
        try {
            val clipping = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(startMs)
                .setEndPositionMs(startMs + 5000L)
                .build()
            val item = MediaItem.Builder().setUri(uri).setClippingConfiguration(clipping).build()
            val edited = EditedMediaItem.Builder(item).setRemoveVideo(true).build()
            val transformer = Transformer.Builder(ctx)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        try {
                            val bytes = out.readBytes()
                            out.delete()
                            if (bytes.isEmpty() || bytes.size > 120_000) {
                                toast("Фрагмент получился слишком большим. Выбери другой файл.")
                                return
                            }
                            val payload = JSONObject().put("action", "profile_music_update").put("music",
                                JSONObject().put("mime", "audio/mp4")
                                    .put("duration_ms", 5000)
                                    .put("data", Base64.encodeToString(bytes, Base64.NO_WRAP)))
                            apiRequest(payload) { _, err ->
                                if (err != null) toast(err) else { toast("Музыкальное приветствие сохранено!"); loadProfile() }
                            }
                        } catch (e: Exception) { toast("Не удалось сохранить аудио: " + (e.message ?: "ошибка")) }
                    }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        out.delete()
                        toast("Не удалось обрезать аудио. Попробуй MP3, M4A или WAV.")
                    }
                }).build()
            transformer.start(edited, out.absolutePath)
        } catch (e: Exception) {
            out.delete()
            toast("Не удалось обработать аудио: " + (e.message ?: "неподдерживаемый формат"))
        }
    }

    private fun loadPeerGreeting(conv: JSONObject) {
        if (!MessengerPrefs.p(ctx).getBoolean("play_profile_greetings", true)) return
        if (conv.optString("type") != "dm") return
        val peerId = conv.optJSONObject("peer")?.optLong("id", 0L) ?: return
        if (peerId == 0L) return
        val conversationId = conv.optString("id")
        val generation = ++introGreetingGeneration
        apiRequest(JSONObject().put("view", true).put("section", "profile").put("user_id", peerId)) { data, error ->
            if (error != null || generation != introGreetingGeneration || activeConvId != conversationId) return@apiRequest
            val music = data?.optJSONObject("user")?.optJSONObject("intro_music") ?: return@apiRequest
            if (!music.optBoolean("enabled", true)) return@apiRequest
            val encoded = music.optString("data")
            if (encoded.isBlank()) return@apiRequest
            try {
                val bytes = Base64.decode(encoded, Base64.DEFAULT)
                if (bytes.isEmpty() || bytes.size > 120_000) return@apiRequest
                val file = java.io.File(ctx.cacheDir, "peer_intro_" + peerId + ".mp4")
                file.writeBytes(bytes)
                playIntroGreeting(file)
            } catch (_: Exception) { }
        }
    }

    private fun stopIntroGreeting() {
        introFadeRunnable?.let { handler.removeCallbacks(it) }
        introFadeRunnable = null
        try { introPlayer?.stop() } catch (_: Exception) {}
        try { introPlayer?.release() } catch (_: Exception) {}
        introPlayer = null
    }

    private fun playIntroGreeting(file: java.io.File) {
        try {
            stopIntroGreeting()
            val player = MediaPlayer()
            introPlayer = player
            player.setDataSource(file.absolutePath)
            player.setOnPreparedListener {
                if (introPlayer !== player) { player.release(); return@setOnPreparedListener }
                player.setVolume(0.30f, 0.30f)
                player.start()
                val started = System.currentTimeMillis()
                val fade = object : Runnable {
                    override fun run() {
                        val elapsed = System.currentTimeMillis() - started
                        val left = (1f - elapsed / 5000f).coerceIn(0f, 1f)
                        val volume = 0.30f * left
                        try { player.setVolume(volume, volume) } catch (_: Exception) {}
                        if (elapsed >= 5000L) {
                            try { player.stop() } catch (_: Exception) {}
                            try { player.release() } catch (_: Exception) {}
                            if (introPlayer === player) introPlayer = null
                        } else handler.postDelayed(this, 100L)
                    }
                }
                introFadeRunnable = fade
                handler.post(fade)
            }
            player.setOnErrorListener { p, _, _ -> p.release(); if (introPlayer === p) introPlayer = null; true }
            player.prepareAsync()
        } catch (_: Exception) { try { introPlayer?.release() } catch (_: Exception) {}; introPlayer = null }
    }

    private fun showSettings() {
        val page = android.app.Dialog(ctx)
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(12))
            setBackgroundColor(pal.bg)
        }
        val header = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(2), dp(9), dp(2), dp(16)) }
        val title = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        title.addView(tv("НАСТРОЙКИ МЕССЕНДЖЕРА", 17f, pal.text, true))
        title.addView(tv("Оформление и поведение чатов", 11f, pal.muted).apply { setPadding(0, dp(4), 0, 0) })
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        val close = TextView(ctx).apply {
            text = "×"; textSize = 27f; gravity = Gravity.CENTER; setTextColor(pal.text)
            background = round(pal.panel, 22, pal.hair); contentDescription = "Закрыть настройки"
        }
        header.addView(close, LinearLayout.LayoutParams(dp(42), dp(42)))
        root.addView(header)
        val scroll = ScrollView(ctx).apply { clipToPadding = false; isFillViewport = true }
        val content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(2), 0, dp(24)) }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        fun section(name: String, hint: String) {
            val label = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(2), dp(16), dp(2), dp(8)) }
            label.addView(tv(name.uppercase(), 10.5f, pal.accent, true))
            label.addView(tv(hint, 10f, pal.muted).apply { setPadding(0, dp(3), 0, 0) })
            content.addView(label)
        }
        fun item(name: String, description: String, value: String = "›", action: () -> Unit) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(13), dp(12), dp(13))
                background = round(pal.panel, 16, pal.hair); isClickable = true; isFocusable = true
                setOnClickListener { action() }
            }
            val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(tv(name, 13f, pal.text, true))
            texts.addView(tv(description, 10.5f, pal.muted).apply { setPadding(0, dp(4), dp(8), 0); maxLines = 2 })
            row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(tv(value, 11f, pal.accent, true))
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
        }
        fun choose(title: String, options: Array<String>, callback: (Int) -> Unit) {
            dialog().setTitle(title).setItems(options) { _, index -> callback(index) }.setNegativeButton("Отмена", null).show()
        }
        val themes = arrayOf("Как в системе", "Тёмная", "Светлая")
        val keys = arrayOf("system", "dark", "light")
        val schemes = arrayOf("Blood Red", "Ocean", "Violet", "Emerald")
        val schemeKeys = arrayOf("blood", "ocean", "violet", "emerald")
        val wallpapers = arrayOf("Стандартные обои", "Чёрный графит", "Красный градиент", "Фиолетовый космос")
        val sizes = arrayOf("Мелкий", "Обычный", "Крупный")
        val prefs = MessengerPrefs.p(ctx)
        section("Внешний вид", "Настрой интерфейс под себя")
        item("Тема приложения", "Системная, тёмная или светлая", themes[keys.indexOf(MessengerPrefs.theme(ctx)).coerceAtLeast(0)]) {
            choose("Оформление", themes) { index -> prefs.edit().putString("theme", keys[index]).apply(); page.dismiss(); rebuild() }
        }
        item("Цветовая схема", "Акцент и оттенки интерфейса", schemes[schemeKeys.indexOf(prefs.getString("scheme", "blood")).coerceAtLeast(0)]) {
            choose("Цветовая схема", schemes) { index -> prefs.edit().putString("scheme", schemeKeys[index]).apply(); page.dismiss(); rebuild() }
        }
        item("Обои чатов", "Фон переписки", wallpapers[prefs.getInt("chat_wallpaper", 0).coerceIn(0, 3)]) {
            choose("Обои чатов", wallpapers) { index -> prefs.edit().putInt("chat_wallpaper", index).apply(); page.dismiss(); rebuild() }
        }
        item("Размер текста", "Комфортный размер сообщений",
            sizes[when { MessengerPrefs.textScale(ctx) < 0.95f -> 0; MessengerPrefs.textScale(ctx) > 1.05f -> 2; else -> 1 }]) {
            choose("Размер текста", sizes) { index -> prefs.edit().putFloat("text_scale", floatArrayOf(0.9f, 1f, 1.15f)[index]).apply(); page.dismiss(); rebuild() }
        }
        item("Новогоднее оформление", "Снег и праздничные детали", if (prefs.getBoolean("christmas_theme", true)) "ВКЛ" else "ВЫКЛ") {
            val enabled = !prefs.getBoolean("christmas_theme", true)
            prefs.edit().putBoolean("christmas_theme", enabled).apply()
            onFestiveThemeChanged?.invoke(enabled)
            toast(if (enabled) "Новогоднее оформление включено." else "Новогоднее оформление выключено.")
            page.dismiss(); rebuild()
        }
        section("Профиль и музыка", "Анимации и звуковые приветствия")
        item("Анимированный аватар", "Показывать анимацию аватара", if (prefs.getBoolean("animated_avatar", true)) "ВКЛ" else "ВЫКЛ") {
            val enabled = !prefs.getBoolean("animated_avatar", true)
            prefs.edit().putBoolean("animated_avatar", enabled).apply()
            toast(if (enabled) "Анимация аватара включена." else "Анимация аватара выключена.")
            page.dismiss(); rebuild()
        }
        item("Моё музыкальное приветствие", "Разрешить музыку в своём профиле", if (prefs.getBoolean("profile_intro_enabled", true)) "ВКЛ" else "ВЫКЛ") {
            val enabled = !prefs.getBoolean("profile_intro_enabled", true)
            prefs.edit().putBoolean("profile_intro_enabled", enabled).apply()
            apiRequest(JSONObject().put("action", "profile_music_update").put("enabled", enabled)) { _, err ->
                if (err != null) toast(err) else toast(if (enabled) "Музыкальное приветствие включено." else "Музыкальное приветствие выключено.")
            }
        }
        item("Приветствия собеседников", "Проигрывать музыку в чужих профилях", if (prefs.getBoolean("play_profile_greetings", true)) "ВКЛ" else "ВЫКЛ") {
            val enabled = !prefs.getBoolean("play_profile_greetings", true)
            prefs.edit().putBoolean("play_profile_greetings", enabled).apply()
            if (!enabled) {
                introFadeRunnable?.let { handler.removeCallbacks(it) }
                try { introPlayer?.stop() } catch (_: Exception) {}
                try { introPlayer?.release() } catch (_: Exception) {}
                introPlayer = null
            }
            toast(if (enabled) "Музыка собеседников включена." else "Музыка собеседников отключена.")
            page.dismiss(); rebuild()
        }
        section("Дополнительно", "Сервис и информация")
        item("Kumar Music", "Музыкальные комнаты и совместное прослушивание") { page.dismiss(); showMusicRoomInfo() }
        item("Проверить авторизацию и сервер", "Диагностика подключения") { page.dismiss(); checkServer() }
        item("О приложении", "Kumar Messenger · build " + Updater.currentBuild(ctx)) {
            dialog().setTitle("Kumar Messenger").setMessage(
                "Jarviss build " + Updater.currentBuild(ctx) + ".\nПрофиль с QR-кодом, локальная персонализация, чаты и звонки."
            ).setPositiveButton("OK", null).show()
        }
        page.setContentView(root)
        close.setOnClickListener { page.dismiss() }
        page.show()
        page.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(pal.bg))
            setLayout(-1, -1)
            setWindowAnimations(android.R.style.Animation_Activity)
        }
    }


    private fun showMusicRoomInfo() {
        if (activeConvId != null) { showMusicRoomForCurrentChat(); return }
        dialog().setTitle("Kumar Music")
            .setMessage("Открой личный или групповой чат и нажми ♫ в заголовке. Комната привязана к чату: участники смогут войти, добавлять треки в общую очередь и слушать синхронно.")
            .setPositiveButton("Понятно", null).show()
    }

    private fun showMusicRoomForCurrentChat() {
        val cid = activeConvId ?: run {
            toast("Сначала открой чат, с которым хочешь слушать музыку.")
            return
        }
        musicPanel?.let { return }
        val panel = KumarMusicRoomView(ctx, cid) {
            musicPanel = null
            build()
        }
        musicPanel = panel
        addView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        panel.bringToFront()
        Glass.appear(panel, 40, 260)
    }

    // ---- media in chat: photos, voice messages, call-back ----
    /** Decoded images, bounded to an eighth of the heap; rendering no longer re-decodes Base64. */
    private val bitmapCache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8 / 1024).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }

    private fun cachedImage(encoded: String): Bitmap? {
        if (encoded.isBlank()) return null
        val key = "img:" + encoded.length + ":" + encoded.hashCode()
        bitmapCache.get(key)?.let { return it }
        return try {
            val bytes = Base64.decode(encoded, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also { bitmapCache.put(key, it) }
        } catch (_: Exception) { null }
    }
    private var voicePlayer: MediaPlayer? = null
    private var introPlayer: MediaPlayer? = null
    private var introFadeRunnable: Runnable? = null
    private var playingVoiceId: String? = null
    private var preparingVoiceId: String? = null
    private var voiceLoadGeneration = 0
    private var voiceWaveform: KumarWaveformView? = null
    private var voiceElapsedLabel: TextView? = null
    private var recorder: MediaRecorder? = null
    private var recordFile: java.io.File? = null
    private var recordStartedAt = 0L
    private val recordingMeterTask = object : Runnable {
        override fun run() {
            val active = recorder ?: return
            val level = runCatching { active.maxAmplitude.toFloat() / 32767f }.getOrDefault(0f)
            recordingWaveform?.setAmplitude(level)
            if (!recordingCancelled) {
                val elapsed = ((System.currentTimeMillis() - recordStartedAt) / 1000L).coerceAtLeast(0L)
                recordingCaption?.text = "Запись  %02d:%02d".format(elapsed / 60L, elapsed % 60L)
            }
            handler.postDelayed(this, 90L)
        }
    }
    private val voicePlaybackTicker = object : Runnable {
        override fun run() {
            val player = voicePlayer ?: return
            val duration = runCatching { player.duration }.getOrDefault(0)
            val position = runCatching { player.currentPosition }.getOrDefault(0)
            if (duration > 0) {
                voiceWaveform?.setProgress(position.toFloat() / duration.toFloat())
                voiceElapsedLabel?.text = "${mediaTime(position)} / ${mediaTime(duration)}"
            }
            if (runCatching { player.isPlaying }.getOrDefault(false)) handler.postDelayed(this, 75L)
        }
    }

    private fun mediaTime(milliseconds: Int): String {
        val seconds = (milliseconds.coerceAtLeast(0) / 1000)
        return "%d:%02d".format(seconds / 60, seconds % 60)
    }

    /** Round video-note preview with a real frame thumbnail and a clear play affordance. */
    private fun videoNoteBubble(id: String, media: JSONObject, mine: Boolean): View {
        val size = (resources.displayMetrics.widthPixels * 0.38f).toInt().coerceIn(dp(132), dp(164))
        val frame = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                topMargin = dp(4)
                bottomMargin = dp(4)
            }
            clipToOutline = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(40, 16, 25))
                setStroke(dp(2), if (mine) Color.WHITE else pal.accent)
            }
            elevation = dp(3).toFloat()
            contentDescription = "Видеокружок, длительность ${media.optInt("duration")} секунд"
            setOnClickListener { playVideoAttachment(id, media) }
        }
        val thumbnail = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (mine) KumarTheme.alpha(pal.accent, 190) else Color.rgb(77, 20, 38))
            }
            clipToOutline = true
        }
        frame.addView(thumbnail, FrameLayout.LayoutParams(-1, -1))
        frame.addView(View(ctx).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(10, 0, 0, 0), Color.argb(100, 0, 0, 0))
            ).apply { shape = GradientDrawable.OVAL }
        }, FrameLayout.LayoutParams(-1, -1))
        frame.addView(TextView(ctx).apply {
            text = "▶"
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(165, 12, 12, 16))
                setStroke(dp(1), Color.argb(180, 255, 255, 255))
            }
            elevation = dp(4).toFloat()
        }, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER))
        val seconds = media.optInt("duration").coerceAtLeast(0)
        frame.addView(TextView(ctx).apply {
            text = "%d:%02d".format(seconds / 60, seconds % 60)
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.argb(170, 0, 0, 0))
            }
            setPadding(dp(7), dp(3), dp(7), dp(3))
        }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(8)
        })
        val file = java.io.File(ctx.cacheDir, "chat_video_${id}.mp4")
        val encoded = media.optString("data")
        if (file.exists() || encoded.isNotBlank()) {
            io.execute {
                val bitmap = try {
                    if (!file.exists()) {
                        val bytes = Base64.decode(encoded, Base64.DEFAULT)
                        if (bytes.size > 450_000 || bytes.isEmpty()) throw IllegalStateException("Invalid video")
                        file.writeBytes(bytes)
                    }
                    val retriever = android.media.MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(file.absolutePath)
                        retriever.getFrameAtTime(0, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    } finally {
                        retriever.release()
                    }
                } catch (_: Exception) { null }
                if (bitmap != null) handler.post {
                    if (thumbnail.isAttachedToWindow) thumbnail.setImageBitmap(bitmap)
                }
            }
        }
        return frame
    }

    private fun mediaViewFor(msg: JSONObject, type: String, mine: Boolean): View? {
        val id = msg.optString("id")
        when (type) {
            "location" -> {
                val parts = msg.optString("text").split(",")
                if (parts.size != 2) return null
                return tv("📍 Геопозиция\n${parts[0]}, ${parts[1]}\nОткрыть на карте", 13f, if (mine) pal.onAccent else pal.text, true).apply {
                    setPadding(0, dp(2), 0, dp(2))
                    setOnClickListener {
                        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${parts[0]},${parts[1]}?q=${parts[0]},${parts[1]}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        catch (_: Exception) { toast("Нет приложения с картами.") }
                    }
                }
            }
            "poll" -> return pollView(msg, mine)
            "call" -> {
                val call = msg.optJSONObject("call") ?: return null
                return tv("↻  Перезвонить", 12f, if (mine) pal.onAccent else pal.accent, true).apply {
                    setPadding(0, dp(6), 0, dp(2))
                    setOnClickListener { startCall(call.optBoolean("video")) }
                }
            }
            "image" -> {
                val media = msg.optJSONObject("media") ?: return null
                val width = (resources.displayMetrics.widthPixels * 0.6f).toInt()
                val image = ImageView(ctx).apply {
                    adjustViewBounds = true
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    background = round(pal.panel, 12)
                    contentDescription = media.optString("name").ifBlank { "Фото" }
                    layoutParams = LinearLayout.LayoutParams(width, dp(170))
                }
                val cachedBitmap = bitmapCache.get(id)
                if (cachedBitmap != null) {
                    image.setImageBitmap(cachedBitmap)
                    image.layoutParams = image.layoutParams.apply {
                        height = (width.toFloat() * cachedBitmap.height / cachedBitmap.width.coerceAtLeast(1)).toInt().coerceIn(dp(100), dp(420))
                    }
                } else {
                    val encoded = media.optString("data")
                    val shouldDecode = synchronized(imageDecodeInFlight) {
                        imageDecodeTargets.getOrPut(id) { mutableListOf() }.add(image)
                        imageDecodeInFlight.add(id)
                    }
                    if (shouldDecode && encoded.isBlank()) synchronized(imageDecodeInFlight) {
                        imageDecodeInFlight.remove(id)
                        imageDecodeTargets.remove(id)
                    }
                    if (shouldDecode && encoded.isNotBlank()) io.execute {
                        val decoded = try {
                            val bytes = Base64.decode(encoded, Base64.DEFAULT)
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                            var sample = 1
                            while (bounds.outWidth / sample > 1100 || bounds.outHeight / sample > 1400) sample *= 2
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                        } catch (_: Exception) { null }
                        val targets = synchronized(imageDecodeInFlight) {
                            imageDecodeInFlight.remove(id)
                            imageDecodeTargets.remove(id)?.toList().orEmpty()
                        }
                        if (decoded != null) bitmapCache.put(id, decoded)
                        handler.post {
                            for (target in targets) {
                                if (decoded != null) {
                                    target.setImageBitmap(decoded)
                                    target.layoutParams = target.layoutParams.apply {
                                        height = (width.toFloat() * decoded.height / decoded.width.coerceAtLeast(1)).toInt().coerceIn(dp(100), dp(420))
                                    }
                                } else target.contentDescription = "Не удалось загрузить фото"
                            }
                        }
                    }
                }
                return image
            }
            "file" -> {
                val media = msg.optJSONObject("media") ?: return null
                if (!media.optString("mime").lowercase().startsWith("video/")) return null
                if (media.optString("name") == "video_note") return videoNoteBubble(id, media, mine)
                return tv("▶  Видео · " + media.optString("name").ifBlank { "Открыть" }, 13f,
                    if (mine) pal.onAccent else pal.accent, true).apply {
                    setPadding(0, dp(7), dp(8), dp(4))
                    setOnClickListener { playVideoAttachment(id, media) }
                }
            }
            "voice" -> {
                val media = msg.optJSONObject("media") ?: return null
                val seconds = media.optInt("duration").coerceAtLeast(0)
                val label = "%d:%02d".format(seconds / 60, seconds % 60)
                val isCurrent = playingVoiceId == id
                val playing = isCurrent && runCatching { voicePlayer?.isPlaying == true }.getOrDefault(false)
                val preparing = preparingVoiceId == id
                val foreground = if (mine) pal.onAccent else pal.text
                val secondary = if (mine) Color.argb(190, 255, 255, 255) else pal.muted
                val accent = if (mine) pal.onAccent else pal.accent
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(11), dp(10), dp(13), dp(10))
                    background = round(if (mine) Color.argb(28,255,255,255) else pal.panel, 19,
                        if (mine) Color.argb(70,255,255,255) else pal.hair)
                    layoutParams = LinearLayout.LayoutParams(
                        (resources.displayMetrics.widthPixels * 0.68f).toInt().coerceIn(dp(228), dp(316)),
                        -2
                    )
                    contentDescription = "Голосовое сообщение, длительность $label"
                }
                val play = TextView(ctx).apply {
                    text = when { preparing -> "…" ; playing -> "Ⅱ" ; else -> "▶" }
                    textSize = if (preparing) 20f else 17f
                    gravity = Gravity.CENTER; setTextColor(accent)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (mine) Color.argb(48,255,255,255) else KumarTheme.alpha(pal.accent,42))
                        setStroke(dp(1), if (mine) Color.argb(85,255,255,255) else KumarTheme.alpha(pal.accent,90))
                    }
                    elevation = dp(2).toFloat()
                    contentDescription = when {
                        preparing -> "Загружается голосовое сообщение"
                        playing -> "Пауза голосового сообщения"
                        isCurrent -> "Продолжить голосовое сообщение"
                        else -> "Воспроизвести голосовое сообщение"
                    }
                    setOnClickListener { toggleVoice(id, media.optString("data")) }
                }
                row.addView(play, LinearLayout.LayoutParams(dp(46), dp(46)))
                val content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
                val meta = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                meta.addView(tv("ГОЛОСОВОЕ", 9f, secondary, true), LinearLayout.LayoutParams(0, -2, 1f))
                val elapsed = tv(if (isCurrent) "${mediaTime(runCatching { voicePlayer?.currentPosition ?: 0 }.getOrDefault(0))} / $label" else "0:00 / $label", 10f, foreground, true)
                if (isCurrent) voiceElapsedLabel = elapsed
                meta.addView(elapsed)
                content.addView(meta)
                val wave = KumarWaveformView(ctx).apply {
                    colors(accent, if (mine) Color.argb(90,255,255,255) else pal.muted)
                    if (isCurrent) {
                        voiceWaveform = this
                        val duration = runCatching { voicePlayer?.duration ?: 0 }.getOrDefault(0)
                        val position = runCatching { voicePlayer?.currentPosition ?: 0 }.getOrDefault(0)
                        if (duration > 0) setProgress(position.toFloat() / duration)
                    }
                    setSeekEnabled(isCurrent && !preparing && voicePlayer != null)
                    onSeek = { progress ->
                        val player = voicePlayer
                        if (playingVoiceId == id && player != null) {
                            val duration = runCatching { player.duration }.getOrDefault(0)
                            if (duration > 0) {
                                val position = (duration * progress).toInt()
                                try {
                                    player.seekTo(position)
                                    elapsed.text = "${mediaTime(position)} / ${mediaTime(duration)}"
                                } catch (_: IllegalStateException) {
                                    toast("Не удалось перемотать голосовое.")
                                }
                            }
                        }
                    }
                    contentDescription = "Перемотать голосовое сообщение"
                }
                content.addView(wave, LinearLayout.LayoutParams(-1, dp(30)).apply { topMargin = dp(4) })
                row.addView(content, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) })
                return row
            }
        }
        return null
    }

    private fun setAssistantMediaHold(hold: Boolean) {
        if (!JarvisService.running) return
        val action = if (hold) JarvisService.ACTION_MEDIA_HOLD else JarvisService.ACTION_MEDIA_RELEASE
        runCatching { ctx.startService(Intent(ctx, JarvisService::class.java).setAction(action)) }
    }

    private fun stopVoicePlayback(releaseAssistant: Boolean = true) {
        voiceLoadGeneration++
        handler.removeCallbacks(voicePlaybackTicker)
        preparingVoiceId = null
        playingVoiceId = null
        voiceWaveform = null
        voiceElapsedLabel = null
        voicePlayer?.let { player ->
            runCatching { player.stop() }
            runCatching { player.reset() }
            runCatching { player.release() }
        }
        voicePlayer = null
        if (releaseAssistant) setAssistantMediaHold(false)
    }

    private fun toggleVoice(id: String, base64: String) {
        if (preparingVoiceId == id) {
            stopVoicePlayback()
            renderMessages()
            return
        }
        if (playingVoiceId == id && voicePlayer != null) {
            val player = voicePlayer ?: return
            if (runCatching { player.isPlaying }.getOrDefault(false)) {
                try {
                    player.pause()
                } catch (_: IllegalStateException) {
                    stopVoicePlayback()
                    renderMessages()
                    toast("Не удалось поставить голосовое на паузу.")
                    return
                }
                handler.removeCallbacks(voicePlaybackTicker)
                setAssistantMediaHold(false)
            } else {
                setAssistantMediaHold(true)
                try {
                    player.start()
                } catch (_: IllegalStateException) {
                    stopVoicePlayback()
                    toast("Не удалось продолжить голосовое.")
                    renderMessages()
                    return
                }
                handler.post(voicePlaybackTicker)
            }
            renderMessages()
            return
        }
        stopVoicePlayback(releaseAssistant = false)
        val generation = ++voiceLoadGeneration
        playingVoiceId = id
        preparingVoiceId = id
        setAssistantMediaHold(true)
        renderMessages()
        io.execute {
            try {
                val file = java.io.File(ctx.cacheDir, "voice_" + id + ".m4a")
                if (!file.exists() || file.length() == 0L) {
                    val bytes = Base64.decode(base64, Base64.DEFAULT)
                    if (bytes.isEmpty()) throw IllegalStateException("Empty voice message")
                    val temporary = java.io.File(ctx.cacheDir, "voice_${id}_$generation.tmp")
                    try {
                        temporary.writeBytes(bytes)
                        if (!temporary.renameTo(file) && (!file.exists() || file.length() == 0L)) {
                            throw IllegalStateException("Could not cache voice message")
                        }
                    } finally {
                        temporary.delete()
                    }
                }
                handler.post {
                    if (preparingVoiceId != id || voiceLoadGeneration != generation) return@post
                    if (!isAttachedToWindow) {
                        stopVoicePlayback()
                        return@post
                    }
                    val player = MediaPlayer()
                    voicePlayer = player
                    try {
                        player.setDataSource(file.absolutePath)
                        player.setOnPreparedListener { prepared ->
                            if (voicePlayer !== prepared || playingVoiceId != id || voiceLoadGeneration != generation) return@setOnPreparedListener
                            try {
                                prepared.start()
                                preparingVoiceId = null
                                renderMessages()
                                handler.removeCallbacks(voicePlaybackTicker)
                                handler.post(voicePlaybackTicker)
                            } catch (_: IllegalStateException) {
                                stopVoicePlayback()
                                renderMessages()
                                toast("Не удалось запустить голосовое.")
                            }
                        }
                        player.setOnCompletionListener { completed ->
                            if (voicePlayer !== completed || playingVoiceId != id || voiceLoadGeneration != generation) return@setOnCompletionListener
                            stopVoicePlayback()
                            renderMessages()
                        }
                        player.setOnErrorListener { failed, _, _ ->
                            if (voicePlayer === failed && voiceLoadGeneration == generation) {
                                stopVoicePlayback()
                                renderMessages()
                                toast("Не удалось воспроизвести голосовое.")
                            }
                            true
                        }
                        player.prepareAsync()
                    } catch (_: Exception) {
                        stopVoicePlayback()
                        renderMessages()
                        toast("Не удалось воспроизвести голосовое.")
                    }
                }
            } catch (_: Exception) {
                handler.post {
                    if (preparingVoiceId == id && voiceLoadGeneration == generation) {
                        stopVoicePlayback()
                        renderMessages()
                        toast("Не удалось загрузить голосовое.")
                    }
                }
            }
        }
    }

    private fun pickImage() {
        val act = ctx as? android.app.Activity ?: return
        try { act.startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), REQUEST_PICK_IMAGE) }
        catch (_: Exception) { toast("Не нашёл приложение для выбора фото.") }
    }

    /** Called by the activity with the picked image; shrinks it under the server limit (150 KB) and sends it. */
    fun onImagePicked(uri: Uri?) {
        val cid = activeConvId ?: return
        if (uri == null) return
        toast("Отправляю фото…")
        io.execute {
            val bytes = try { shrinkImage(uri) } catch (_: Exception) { null }
            handler.post {
                if (bytes == null) { toast("Не удалось подготовить фото."); return@post }
                sendMedia(cid, "image", "image/jpeg", bytes, 0)
            }
        }
    }

    private fun shrinkImage(uri: Uri, maxBytes: Int = 90_000, maxSideLimit: Int = 1280): ByteArray? {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var maxSide = maxSideLimit
        while (maxSide >= 320) {
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            var quality = 88
            while (quality >= 35) {
                val out = java.io.ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
                if (out.size() <= maxBytes) {
                    val result = out.toByteArray()
                    bmp.recycle()
                    return result
                }
                quality -= 8
            }
            bmp.recycle()
            maxSide = maxSide * 3 / 4
        }
        return null
    }

    private fun sendMedia(cid: String, type: String, mime: String, bytes: ByteArray, duration: Int, name: String = "") {
        val media = JSONObject().put("mime", mime).put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
        if (duration > 0) media.put("duration", duration)
        if (name.isNotBlank()) media.put("name", name.take(80))
        sendPayload(type, "", media, targetConversationId = cid) { }
    }

    private fun pickVideo() {
        val act = ctx as? Activity ?: return
        try {
            act.startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("video/*"), REQUEST_PICK_VIDEO)
        } catch (_: Exception) { toast("Не удалось открыть выбор видео.") }
    }

    /** Sends a short video clip small enough for the chat's encrypted JSON envelope. */
    fun onVideoPicked(uri: Uri?) {
        val cid = activeConvId ?: return
        if (uri == null) return
        toast("Подготавливаю видео…")
        io.execute {
            try {
                val resolver = ctx.contentResolver
                val mime = resolver.getType(uri)?.lowercase()?.substringBefore(';').orEmpty()
                if (mime !in setOf("video/mp4", "video/webm", "video/3gpp")) {
                    handler.post { toast("Поддерживаются MP4, WebM и 3GP.") }
                    return@execute
                }
                val bytes = java.io.ByteArrayOutputStream()
                val input = resolver.openInputStream(uri) ?: throw IllegalStateException("Не удалось открыть файл.")
                input.use { stream ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        if (bytes.size() + count > 450_000) {
                            handler.post { toast("Для отправки видео должно быть не больше 450 КБ. Выбери короткий клип.") }
                            return@execute
                        }
                        bytes.write(buffer, 0, count)
                    }
                }
                val name = try {
                    resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else ""
                    }.orEmpty()
                } catch (_: Exception) { "" }
                val payload = bytes.toByteArray()
                if (payload.isEmpty()) throw IllegalStateException("Видео пустое.")
                handler.post { sendMedia(cid, "file", mime, payload, 0, name.ifBlank { "video" }) }
            } catch (e: Exception) {
                val message = e.message ?: "Не удалось подготовить видео."
                handler.post { toast(message) }
            }
        }
    }

    private fun playCircleVideo(file: java.io.File) {
        stopVoicePlayback(releaseAssistant = false)
        val player = MediaPlayer()
        var outputSurface: android.view.Surface? = null
        var prepared = false
        var seeking = false
        val page = android.app.Dialog(ctx)
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(dp(22), dp(14), dp(22), dp(24)); setBackgroundColor(pal.bg)
        }
        val header = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; orientation = LinearLayout.HORIZONTAL }
        header.addView(tv("ВИДЕОКРУЖОК", 12f, pal.accent, true), LinearLayout.LayoutParams(0,-2,1f))
        val close = TextView(ctx).apply {
            text = "×"; textSize = 27f; gravity = Gravity.CENTER; setTextColor(pal.text)
            background = round(pal.cardFill,20,pal.hair)
            contentDescription = "Закрыть видеокружок"
        }
        header.addView(close, LinearLayout.LayoutParams(dp(42),dp(42)))
        root.addView(header, LinearLayout.LayoutParams(-1,-2))
        val stage = FrameLayout(ctx).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(pal.panel); setStroke(dp(2),pal.accent) }
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) { outline.setOval(0,0,view.width,view.height) }
            }
            elevation = dp(6).toFloat()
        }
        val texture = android.view.TextureView(ctx).apply { isOpaque = false }
        stage.addView(texture, FrameLayout.LayoutParams(-1,-1))
        val play = TextView(ctx).apply {
            text = "…"; textSize = 22f; gravity = Gravity.CENTER; setTextColor(pal.text)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(KumarTheme.alpha(pal.bg,205)); setStroke(dp(1),KumarTheme.alpha(pal.text,160)) }
            elevation = dp(5).toFloat()
            contentDescription = "Пауза или продолжить видеокружок"
        }
        stage.addView(play, FrameLayout.LayoutParams(dp(54),dp(54),Gravity.CENTER))
        val availableWidth = resources.displayMetrics.widthPixels - dp(44)
        val availableHeight = resources.displayMetrics.heightPixels - dp(250)
        val circleSize = minOf(availableWidth, availableHeight).coerceAtLeast(dp(180)).coerceAtMost(dp(380))
        root.addView(stage, LinearLayout.LayoutParams(circleSize,circleSize).apply { gravity = Gravity.CENTER; topMargin = dp(16) })
        val timeLabel = tv("Загружаю видео…",11f,pal.muted,true).apply {
            gravity = Gravity.CENTER; setPadding(0,dp(14),0,dp(3))
        }
        root.addView(timeLabel, LinearLayout.LayoutParams(-1,-2))
        val seek = SeekBar(ctx).apply { max = 1000; progress = 0 }
        root.addView(seek, LinearLayout.LayoutParams(-1,-2))
        val ticker = object : Runnable {
            override fun run() {
                if (!page.isShowing || !prepared) return
                val duration = runCatching { player.duration }.getOrDefault(0)
                val position = runCatching { player.currentPosition }.getOrDefault(0)
                if (duration > 0) {
                    if (!seeking) seek.progress = (position.toLong()*1000L/duration).toInt().coerceIn(0,1000)
                    timeLabel.text = "${mediaTime(position)} / ${mediaTime(duration)}"
                }
                play.text = if (runCatching { player.isPlaying }.getOrDefault(false)) "Ⅱ" else "▶"
                page.window?.decorView?.postDelayed(this,120L)
            }
        }
        fun togglePlayback() {
            if (!prepared) return
            try {
                if (player.isPlaying) player.pause() else player.start()
                play.text = if (player.isPlaying) "Ⅱ" else "▶"
            } catch (_: IllegalStateException) {
                toast("Не удалось управлять воспроизведением.")
                page.dismiss()
            }
        }
        stage.setOnClickListener { togglePlayback() }
        play.setOnClickListener { togglePlayback() }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                if (fromUser && prepared) {
                    try {
                        player.seekTo((player.duration.toLong()*value/1000L).toInt())
                    } catch (_: IllegalStateException) {
                        toast("Не удалось перемотать видеокружок.")
                    }
                }
            }
            override fun onStartTrackingTouch(bar: SeekBar?) { seeking = true }
            override fun onStopTrackingTouch(bar: SeekBar?) { seeking = false }
        })
        page.setContentView(root)
        page.setOnDismissListener {
            page.window?.decorView?.removeCallbacks(ticker)
            runCatching { player.stop() }; runCatching { player.reset() }; runCatching { player.release() }
            outputSurface?.release(); outputSurface = null
            setAssistantMediaHold(false)
        }
        close.setOnClickListener { page.dismiss() }
        player.setOnPreparedListener {
            if (!page.isShowing) return@setOnPreparedListener
            prepared = true
            try {
                it.start()
            } catch (_: IllegalStateException) {
                toast("Не удалось запустить видеокружок.")
                page.dismiss()
                return@setOnPreparedListener
            }
            play.text = "Ⅱ"
            timeLabel.text = "0:00 / ${mediaTime(it.duration)}"
            page.window?.decorView?.post(ticker)
        }
        player.setOnVideoSizeChangedListener { _, videoWidth, videoHeight ->
            if (!page.isShowing) return@setOnVideoSizeChangedListener
            val width = texture.width; val height = texture.height
            if (videoWidth > 0 && videoHeight > 0 && width > 0 && height > 0) {
                val scale = maxOf(width.toFloat()/videoWidth,height.toFloat()/videoHeight)
                texture.setTransform(android.graphics.Matrix().apply {
                    setScale(videoWidth*scale/width,videoHeight*scale/height,width/2f,height/2f)
                })
            }
        }
        player.setOnCompletionListener {
            play.text = "▶"
            seek.progress = 0
            timeLabel.text = "0:00 / ${mediaTime(runCatching { it.duration }.getOrDefault(0))}"
            runCatching { it.seekTo(0) }
        }
        player.setOnErrorListener { _,_,_ -> toast("Не удалось воспроизвести видеокружок."); page.dismiss(); true }
        try {
            player.setDataSource(file.absolutePath)
            texture.surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surfaceTexture: android.graphics.SurfaceTexture,width: Int,height: Int) {
                    if (!page.isShowing) return
                    if (outputSurface != null) return
                    outputSurface = android.view.Surface(surfaceTexture)
                    try {
                        player.setSurface(outputSurface)
                        player.prepareAsync()
                    } catch (_: IllegalStateException) {
                        toast("Не удалось подготовить видеокружок.")
                        page.dismiss()
                    }
                }
                override fun onSurfaceTextureSizeChanged(surfaceTexture: android.graphics.SurfaceTexture,width: Int,height: Int) {}
                override fun onSurfaceTextureDestroyed(surfaceTexture: android.graphics.SurfaceTexture): Boolean = false
                override fun onSurfaceTextureUpdated(surfaceTexture: android.graphics.SurfaceTexture) {}
            }
            setAssistantMediaHold(true)
            page.show()
            page.window?.apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(pal.bg))
                setLayout(-1,-1); setWindowAnimations(android.R.style.Animation_Activity)
                addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        } catch (_: Exception) {
            page.dismiss()
            setAssistantMediaHold(false)
            toast("Не удалось открыть видеокружок.")
        }
    }

private fun playVideoAttachment(id: String, media: JSONObject) {
        try {
            val encoded = media.optString("data")
            val bytes = Base64.decode(encoded, Base64.DEFAULT)
            if (bytes.isEmpty() || bytes.size > 450_000) {
                toast("Видео недоступно или слишком большое.")
                return
            }
            val mime = media.optString("mime").lowercase()
            val ext = when (mime) {
                "video/webm" -> "webm"
                "video/3gpp" -> "3gp"
                else -> "mp4"
            }
            val file = java.io.File(ctx.cacheDir, "chat_video_$id.$ext")
            if (!file.exists() || file.length() != bytes.size.toLong()) file.writeBytes(bytes)
            if (media.optString("name") == "video_note") {
                playCircleVideo(file)
                return
            }
            stopVoicePlayback(releaseAssistant = false)
            setAssistantMediaHold(true)
            val player = android.widget.VideoView(ctx).apply {
                setVideoPath(file.absolutePath)
                layoutParams = LinearLayout.LayoutParams(-1, dp(250))
            }
            val dlg = GlassDialog.Builder(ctx).setTitle(media.optString("name").ifBlank { "Видео из чата" })
                .setView(player).setNegativeButton("Закрыть").create()
            dlg.setOnDismissListener {
                try { player.stopPlayback() } catch (_: Exception) {}
                setAssistantMediaHold(false)
            }
            dlg.show()
            player.setOnPreparedListener { it.start() }
            player.setOnErrorListener { _, _, _ -> toast("Этот видеоформат не поддерживается."); true }
        } catch (_: Exception) {
            setAssistantMediaHold(false)
            toast("Не удалось открыть видео.")
        }
    }

    /** A voice note starts on press and is finalized on release. */
    @Suppress("DEPRECATION")
    private fun startVoiceRecording(button: View): Boolean {
        val cid = activeConvId ?: return false
        if (recorder != null) return true
        if (ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            (ctx as? android.app.Activity)?.requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 14)
            toast("Разреши доступ к микрофону и повтори.")
            return false
        }
        if (activeCallId != null) { toast("Во время звонка запись недоступна."); return false }
        stopVoicePlayback(releaseAssistant = false)
        setAssistantMediaHold(true)
        return try {
            val file = java.io.File(ctx.cacheDir, "rec_" + System.currentTimeMillis() + ".m4a")
            recorder = MediaRecorder().apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(32000)
                setAudioSamplingRate(24000)
                setMaxDuration(60_000)
                setOutputFile(file.absolutePath)
                setOnInfoListener { _, what, _ ->
                    if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) handler.post {
                        if (recorder != null) stopRecording(button, true, cid)
                        recordingGestureActive = false
                    }
                }
                prepare()
                start()
            }
            recordFile = file
            recordStartedAt = System.currentTimeMillis()
            recordingCancelled = false
            recordingPanel?.visibility = View.VISIBLE
            recordingPanel?.let { Glass.appear(it, 10, 160) }
            recordingLocked = false
            recordingCancelButton?.visibility = View.VISIBLE
            recordingSendButton?.visibility = View.GONE
            recordingFlipButton?.visibility = View.GONE
            recordingHint?.text = "Вверх: закрепить · влево: отмена"
            recordingCaption?.text = "Запись  00:00"
            recordingWaveform?.setAmplitude(0f)
            chatInput?.isEnabled = false
            handler.removeCallbacks(recordingMeterTask)
            handler.post(recordingMeterTask)
            refreshActionButton()
            true
        } catch (_: Exception) {
            recorder?.release()
            recorder = null
            recordFile?.delete()
            recordFile = null
            recordingPanel?.visibility = View.GONE
            chatInput?.isEnabled = true
            setAssistantMediaHold(false)
            toast("Не удалось начать запись.")
            false
        }
    }

    private fun setVideoRecordingLayout(active: Boolean) {
        val panel = recordingPanel ?: return
        val info = recordingCaption?.parent as? View
        val controls = recordingFlipButton?.parent as? View
        if (active) {
            panel.orientation = LinearLayout.VERTICAL
            panel.gravity = Gravity.CENTER_HORIZONTAL
            panel.setPadding(dp(16), dp(12), dp(16), dp(12))
            panel.background = round(pal.glass, 22, pal.accent)
            info?.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) }
            recordingWaveform?.visibility = View.GONE
            videoPreview?.apply {
                visibility = View.VISIBLE
                val previewSize = (resources.displayMetrics.widthPixels - dp(80)).coerceAtLeast(dp(180)).coerceAtMost(dp(340))
                layoutParams = LinearLayout.LayoutParams(previewSize, previewSize).apply {
                    gravity = Gravity.CENTER; topMargin = dp(8); bottomMargin = dp(8)
                }
            }
            controls?.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { gravity = Gravity.CENTER_HORIZONTAL }
        } else {
            panel.orientation = LinearLayout.HORIZONTAL
            panel.gravity = Gravity.CENTER_VERTICAL
            panel.setPadding(dp(13), dp(7), dp(13), dp(7))
            panel.background = round(pal.glass, 16, pal.hair)
            info?.layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            recordingWaveform?.visibility = View.VISIBLE
            videoPreview?.apply {
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(dp(58), dp(58)).apply { leftMargin = dp(6) }
            }
            controls?.layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(5) }
        }
        panel.requestLayout()
    }

    private fun startVideoCircleRecording(): Boolean {
        val cid = activeConvId ?: return false
        if (ctx.checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED ||
            ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            (ctx as? Activity)?.requestPermissions(
                arrayOf(android.Manifest.permission.CAMERA, android.Manifest.permission.RECORD_AUDIO), 15
            )
            toast("Разреши доступ к камере и микрофону, затем повтори.")
            return false
        }
        if (activeCallId != null) { toast("Во время звонка запись видеокружка недоступна."); return false }
        val preview = videoPreview ?: return false
        stopVoicePlayback(releaseAssistant = false)
        setAssistantMediaHold(true)
        videoPendingCid = cid
        videoPendingStart = true
        videoStopRequested = false
        videoFrontFacing = true
        videoSegmentFiles.forEach { it.delete() }
        videoSegmentFiles.clear()
        videoOutputFile = null
        videoStartedAt = System.currentTimeMillis()
        recordingLocked = false
        recordingPanel?.visibility = View.VISIBLE
        recordingPanel?.let { Glass.appear(it, 14, 180) }
        recordingCancelButton?.visibility = View.VISIBLE
        recordingSendButton?.visibility = View.GONE
        recordingFlipButton?.visibility = View.VISIBLE
        recordingFlipButton?.text = "⇄"
        recordingHint?.text = "⇄ камера · вверх закрепить · × отмена"
        recordingCaption?.text = "Подготовка камеры…"
        recordingWaveform?.visibility = View.GONE
        setVideoRecordingLayout(true)
        preview.visibility = View.VISIBLE
        chatInput?.isEnabled = false
        refreshActionButton()
        preview.post {
            val surfaceTexture = preview.surfaceTexture
            if (videoPendingStart && preview.isAvailable && surfaceTexture != null) {
                prepareVideoCircleRecording(surfaceTexture, cid)
            }
        }
        return true
    }

    @Suppress("DEPRECATION")
    private fun prepareVideoCircleRecording(surfaceTexture: android.graphics.SurfaceTexture, cid: String) {
        val previewSurface = videoPreviewSurface ?: return
        if (!videoPendingStart || videoRecorder != null || !previewSurface.isValid) return
        videoPendingStart = false
        try {
            val cameraInfo = android.hardware.Camera.CameraInfo()
            val wantedFacing = if (videoFrontFacing) android.hardware.Camera.CameraInfo.CAMERA_FACING_FRONT
                else android.hardware.Camera.CameraInfo.CAMERA_FACING_BACK
            var cameraId = -1
            for (i in 0 until android.hardware.Camera.getNumberOfCameras()) {
                android.hardware.Camera.getCameraInfo(i, cameraInfo)
                if (cameraInfo.facing == wantedFacing) {
                    cameraId = i
                    break
                }
            }
            if (cameraId < 0 && android.hardware.Camera.getNumberOfCameras() > 0) cameraId = 0
            if (cameraId < 0) throw IllegalStateException("Камера не найдена.")
            val info = android.hardware.Camera.CameraInfo()
            android.hardware.Camera.getCameraInfo(cameraId, info)
            videoFrontFacing = info.facing == android.hardware.Camera.CameraInfo.CAMERA_FACING_FRONT
            val camera = android.hardware.Camera.open(cameraId)
            videoCamera = camera
            val params = camera.parameters
            val previewSize = params.supportedPreviewSizes
                ?.minByOrNull { kotlin.math.abs(it.width - 640) + kotlin.math.abs(it.height - 480) }
            previewSize?.let { params.setPreviewSize(it.width, it.height) }
            runCatching { camera.parameters = params }
            camera.setDisplayOrientation(if (info.facing == android.hardware.Camera.CameraInfo.CAMERA_FACING_FRONT) 270 else 90)
            camera.setPreviewTexture(surfaceTexture)
            camera.startPreview()
            camera.unlock()

            val sizes = params.supportedVideoSizes ?: params.supportedPreviewSizes
            val videoSize = sizes?.minByOrNull { kotlin.math.abs(it.width - 480) + kotlin.math.abs(it.height - 640) }
            val width = videoSize?.width ?: 640
            val height = videoSize?.height ?: 480
            val file = java.io.File(
                ctx.cacheDir,
                "video_note_" + videoStartedAt + "_segment_" + videoSegmentFiles.size + ".mp4"
            )
            videoOutputFile = file
            val rec = MediaRecorder()
            videoRecorder = rec
            rec.setCamera(camera)
            rec.setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
            rec.setVideoSource(MediaRecorder.VideoSource.CAMERA)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            rec.setVideoEncodingBitRate(160_000)
            rec.setAudioEncodingBitRate(24_000)
            rec.setVideoFrameRate(15)
            rec.setVideoSize(width, height)
            val elapsedBeforeSegment = (System.currentTimeMillis() - videoStartedAt).coerceAtLeast(0L)
            val remainingDuration = (15_000L - elapsedBeforeSegment).coerceAtLeast(500L)
            rec.setMaxDuration(remainingDuration.toInt())
            rec.setMaxFileSize(420_000L)
            rec.setOutputFile(file.absolutePath)
            rec.setPreviewDisplay(previewSurface)
            rec.setOrientationHint(info.orientation)
            rec.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED ||
                    what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED
                ) handler.post {
                    recordingGestureActive = false
                    finishVideoCircleRecording(true, cid)
                }
            }
            rec.setOnErrorListener { _, _, _ ->
                handler.post { finishVideoCircleRecording(false, cid); toast("Не удалось записать видеокружок.") }
            }
            rec.prepare()
            rec.start()
            recordingCaption?.text = "Запись видео  00:00"
            val meter = object : Runnable {
                override fun run() {
                    if (videoRecorder == null) return
                    val seconds = ((System.currentTimeMillis() - videoStartedAt) / 1000L).coerceAtLeast(0L)
                    recordingCaption?.text = "Запись видео  %02d:%02d".format(seconds / 60L, seconds % 60L)
                    handler.postDelayed(this, 250L)
                }
            }
            videoTimerTask?.let { handler.removeCallbacks(it) }
            videoTimerTask = meter
            handler.post(meter)
            if (videoStopRequested) finishVideoCircleRecording(videoStopShouldSend, cid)
        } catch (e: Exception) {
            videoPendingStart = false
            releaseVideoCapture()
            videoOutputFile?.delete()
            videoOutputFile = null
            videoSegmentFiles.forEach { it.delete() }
            videoSegmentFiles.clear()
            recordingPanel?.visibility = View.GONE
            setVideoRecordingLayout(false)
            recordingWaveform?.visibility = View.VISIBLE
            recordingCancelButton?.visibility = View.GONE
            recordingSendButton?.visibility = View.GONE
            recordingFlipButton?.visibility = View.GONE
            recordingLocked = false
            recordingCaption?.text = "Запись голосового"
            videoPreview?.visibility = View.GONE
            chatInput?.isEnabled = true
            setAssistantMediaHold(false)
            refreshActionButton()
            toast(e.message ?: "Не удалось открыть камеру.")
        }
    }

    private var videoTimerTask: Runnable? = null

    private fun stopVideoSegment(): Boolean {
        val rec = videoRecorder ?: return false
        videoRecorder = null
        var valid = true
        try { rec.stop() } catch (_: Exception) { valid = false }
        runCatching { rec.reset() }
        runCatching { rec.release() }
        releaseVideoCameraOnly()
        val file = videoOutputFile
        videoOutputFile = null
        if (valid && file != null && file.exists() && file.length() > 0L) {
            videoSegmentFiles += file
            return true
        }
        file?.delete()
        return false
    }

    private fun switchVideoCircleCamera() {
        if (videoRecorder == null || videoPendingStart || !videoCaptureMode && recordingPanel?.visibility != View.VISIBLE) return
        if (android.hardware.Camera.getNumberOfCameras() < 2) {
            toast("На этом устройстве доступна только одна камера.")
            return
        }
        val cid = videoPendingCid.ifBlank { activeConvId.orEmpty() }
        if (cid.isBlank()) return
        val stopped = stopVideoSegment()
        if (!stopped) {
            finishVideoCircleRecording(false, cid)
            toast("Не удалось переключить камеру. Запись отменена.")
            return
        }
        if (System.currentTimeMillis() - videoStartedAt >= 14_500L) {
            finishVideoCircleRecording(true, cid)
            return
        }
        videoFrontFacing = !videoFrontFacing
        recordingFlipButton?.text = "⇄"
        recordingCaption?.text = if (videoFrontFacing) "Переключаю на фронтальную…" else "Переключаю на основную…"
        videoPendingCid = cid
        videoPendingStart = true
        val preview = videoPreview
        val surfaceTexture = preview?.surfaceTexture
        if (preview?.isAvailable == true && surfaceTexture != null && videoPreviewSurface?.isValid == true) {
            prepareVideoCircleRecording(surfaceTexture, cid)
        }
        else {
            videoPendingStart = false
            finishVideoCircleRecording(false, cid)
            toast("Предпросмотр камеры недоступен. Запись отменена.")
        }
    }

    private fun finishVideoCircleRecording(send: Boolean, cid: String) {
        if (videoPendingStart && send) {
            videoStopRequested = true
            videoStopShouldSend = send
            return
        }
        if (videoPendingStart) {
            videoPendingStart = false
            videoStopRequested = false
        }
        var valid = true
        if (videoRecorder != null) valid = stopVideoSegment()
        val seconds = ((System.currentTimeMillis() - videoStartedAt) / 1000L).toInt()
        handler.removeCallbacks(videoTimerTask ?: Runnable {})
        videoTimerTask = null
        releaseVideoCapture()
        setAssistantMediaHold(false)
        recordingPanel?.visibility = View.GONE
        setVideoRecordingLayout(false)
        recordingWaveform?.visibility = View.VISIBLE
        recordingCancelButton?.visibility = View.GONE
        recordingSendButton?.visibility = View.GONE
        recordingFlipButton?.visibility = View.GONE
        recordingLocked = false
        videoPreview?.visibility = View.GONE
        recordingCaption?.text = "Запись голосового"
        recordingHint?.text = "Вверх: закрепить · влево: отмена"
        chatInput?.isEnabled = true
        videoPendingStart = false
        videoStopRequested = false
        videoOutputFile?.delete()
        videoOutputFile = null
        refreshActionButton()
        val parts = videoSegmentFiles.toList()
        videoSegmentFiles.clear()
        if (!send || !valid || parts.isEmpty() || seconds < 1) {
            parts.forEach { it.delete() }
            if (send) toast("Удерживай кнопку хотя бы секунду, чтобы записать видеокружок.")
            return
        }
        if (parts.size == 1) {
            val bytes = runCatching { parts.first().readBytes() }.getOrDefault(ByteArray(0))
            parts.forEach { it.delete() }
            if (bytes.isEmpty() || bytes.size > 450_000) {
                toast("Видеокружок не поместился в лимит отправки. Попробуй записать короче.")
                return
            }
            sendMedia(cid, "file", "video/mp4", bytes, seconds, "video_note")
            return
        }
        combineVideoSegments(parts, cid, seconds)
    }

    private fun combineVideoSegments(parts: List<java.io.File>, cid: String, seconds: Int) {
        val output = java.io.File(ctx.cacheDir, "video_note_merged_" + System.currentTimeMillis() + ".mp4")
        try {
            val items = parts.map { file ->
                EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(file))).build()
            }
            val sequenceBuilder = EditedMediaItemSequence.Builder(items.first())
            for (index in 1 until items.size) sequenceBuilder.addItem(items[index])
            val composition = Composition.Builder(sequenceBuilder.build()).build()
            val encoderFactory = DefaultEncoderFactory.Builder(ctx)
                .setRequestedVideoEncoderSettings(
                    VideoEncoderSettings.Builder().setBitrate(150_000).build()
                )
                .setRequestedAudioEncoderSettings(
                    AudioEncoderSettings.Builder().setBitrate(24_000).build()
                )
                .build()
            val transformer = Transformer.Builder(ctx)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(encoderFactory)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        try {
                            val bytes = output.readBytes()
                            if (bytes.isEmpty() || bytes.size > 450_000) {
                                toast("Видеокружок вышел за лимит размера. Попробуй короче.")
                            } else {
                                sendMedia(cid, "file", "video/mp4", bytes, seconds, "video_note")
                            }
                        } catch (e: Exception) {
                            toast("Не удалось подготовить видеокружок: " + (e.message ?: "ошибка"))
                        } finally {
                            output.delete()
                            parts.forEach { it.delete() }
                        }
                    }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        output.delete()
                        parts.forEach { it.delete() }
                        toast("Не удалось склеить запись с двух камер. Попробуй без переключения камеры.")
                    }
                })
                .build()
            transformer.start(composition, output.absolutePath)
            toast("Подготавливаю видеокружок…")
        } catch (e: Exception) {
            output.delete()
            parts.forEach { it.delete() }
            toast("Не удалось объединить фрагменты: " + (e.message ?: "ошибка"))
        }
    }

    @Suppress("DEPRECATION")
    private fun releaseVideoCameraOnly() {
        val camera = videoCamera
        videoCamera = null
        try { camera?.lock() } catch (_: Exception) {}
        try { camera?.stopPreview() } catch (_: Exception) {}
        try { camera?.release() } catch (_: Exception) {}
    }

    private fun releaseVideoCapture() {
        val rec = videoRecorder
        videoRecorder = null
        try { rec?.reset() } catch (_: Exception) {}
        try { rec?.release() } catch (_: Exception) {}
        releaseVideoCameraOnly()
        videoOutputFile?.delete()
        videoOutputFile = null
    }

    private fun cancelActiveRecording() {
        val cid = activeConvId ?: return
        recordingCancelled = true
        recordingLocked = false
        recordingGestureActive = false
        if (videoCaptureMode) finishVideoCircleRecording(false, cid)
        else stopRecording(recordingActionButton ?: actionButton ?: View(ctx), false, cid)
    }

    private fun finishLockedRecording() {
        val cid = activeConvId ?: return
        if (!recordingLocked) return
        recordingLocked = false
        recordingGestureActive = false
        if (videoCaptureMode) finishVideoCircleRecording(true, cid)
        else stopRecording(recordingActionButton ?: actionButton ?: View(ctx), true, cid)
    }

    private fun stopRecording(button: View, send: Boolean, cid: String) {
        handler.removeCallbacks(recordingMeterTask)
        val r = recorder ?: return
        recorder = null
        val seconds = ((System.currentTimeMillis() - recordStartedAt) / 1000).toInt()
        var ok = true
        try { r.stop() } catch (_: Exception) { ok = false }
        r.release()
        setAssistantMediaHold(false)
        recordingPanel?.visibility = View.GONE
        recordingWaveform?.setAmplitude(0f)
        recordingCancelButton?.visibility = View.GONE
        recordingSendButton?.visibility = View.GONE
        recordingFlipButton?.visibility = View.GONE
        recordingLocked = false
        recordingCaption?.text = "Запись голосового"
        recordingHint?.text = "Вверх: закрепить · влево: отмена"
        chatInput?.isEnabled = true
        refreshActionButton()
        val file = recordFile
        recordFile = null
        if (!send || !ok || file == null || seconds < 1) {
            file?.delete()
            if (send) toast("Удерживай кнопку хотя бы секунду.")
            return
        }
        val bytes = file.readBytes()
        file.delete()
        if (bytes.size > 120_000) { toast("Запись слишком длинная."); return }
        sendMedia(cid, "voice", "audio/mp4", bytes, seconds)
    }



    // ---- end-to-end encryption, disappearing messages, attachments ----
    private fun isDm() = activeConversation?.optString("type") == "dm"
    private fun peerId() = activeConversation?.optJSONObject("peer")?.optLong("id", 0L) ?: 0L
    private fun encryptionActive() = isDm() && myKeyPublished && e2eeReady &&
        peerKey.isNotBlank() && peerKeyState != E2ee.Pin.CHANGED

    private fun updateLockIcon() {
        updateHeaderStatus()
        lockButton?.text = "⚙"
    }

    /** New messages are plain chat payloads. Keep legacy E2E decryption below for old history only. */
    fun ensureKeyPublished() {
        // Intentionally disabled: do not generate or publish E2E identity keys.
        keyBootstrapPending = false
    }

    private fun publishLocalE2eeKey() {
        io.execute {
            val mine = try { E2ee.myPublicKey(ctx) } catch (_: Exception) { "" }
            handler.post {
                if (mine.isBlank() || myKeyPublished) {
                    keyBootstrapPending = false
                    return@post
                }
                apiRequest(JSONObject().put("action", "e2ee_set_key").put("key", mine)) { _, error ->
                    keyBootstrapPending = false
                    myKeyPublished = error == null
                }
            }
        }
    }

    /** Publishes our public key once, then fetches and pins the peer's key before anything is sent or shown. */
    private fun loadPeerKey() {
        peerKey = ""; peerKeyState = E2ee.Pin.NEW; e2eeReady = !isDm(); decrypted.clear(); decrypting.clear()
        updateLockIcon()
        if (!isDm()) return
        val cid = activeConvId
        ensureKeyPublished()
        apiRequest(JSONObject().put("view", true).put("section", "e2ee_key").put("user_id", peerId())) { data, error ->
                    if (cid != activeConvId) return@apiRequest
                    val key = if (error == null) data?.optString("key").orEmpty() else ""
                    if (key.isNotBlank()) {
                        peerKey = key
                        peerKeyState = E2ee.checkPin(ctx, peerId(), key)
                    }
                    e2eeReady = error == null
                    decrypted.clear()
                    updateLockIcon()
                    renderMessages()
                }
    }

    /** For an encrypted message returns a copy with the decrypted type/text/media; other messages unchanged. */
    private fun resolve(msg: JSONObject): JSONObject {
        if (msg.optString("type") != "e2e") return msg
        val id = msg.optString("id")
        val cached = decrypted[id]
        val payload = if (decrypted.containsKey(id)) cached else {
            if (peerKey.isBlank()) null else {
                if (decrypting.add(id)) {
                    val cid = activeConvId.orEmpty()
                    val key = peerKey
                    val blob = msg.optString("text")
                    io.execute {
                        val plain = E2ee.decrypt(ctx, key, cid, blob)
                        val parsed = plain?.let { try { JSONObject(it) } catch (_: Exception) { null } }
                        handler.post {
                            decrypting.remove(id)
                            if (cid == activeConvId && key == peerKey) {
                                decrypted[id] = parsed
                                if (!decryptRenderPending) {
                                    decryptRenderPending = true
                                    handler.postDelayed({
                                        decryptRenderPending = false
                                        renderMessages()
                                    }, 100)
                                }
                            }
                        }
                    }
                }
                null
            }
        }
        val copy = JSONObject(msg.toString())
        if (payload == null) {
            copy.put("type", "text")
            copy.put("text", when {
                !e2eeReady -> "🔒 Подключаю шифрование…"
                decrypting.contains(id) -> "🔒 Расшифровываю…"
                peerKey.isBlank() -> "🔒 Нет открытого ключа собеседника."
                else -> "🔒 Не удалось расшифровать: проверь синхронизацию ключей."
            })
            copy.remove("media")
        } else {
            copy.put("type", payload.optString("t", "text"))
            copy.put("text", payload.optString("text"))
            payload.optJSONObject("media")?.let { copy.put("media", it) } ?: copy.remove("media")
        }
        return copy
    }

    private fun ttlSeconds(cid: String) = Brain.prefs(ctx).getInt("ttl_$cid", 0)

    /** Single exit for everything the user sends: encrypts in direct chats, attaches reply and disappearing timer. */
    private fun sendPayload(
        type: String,
        text: String,
        media: JSONObject?,
        extra: ((JSONObject) -> Unit)? = null,
        targetConversationId: String? = null,
        done: (String?) -> Unit
    ) {
        val cid = targetConversationId ?: activeConvId ?: run { done("no chat"); return }
        val body = JSONObject().put("action", "send").put("conv_id", cid).put("idempotency_key", UUID.randomUUID().toString())
        if (cid == activeConvId) {
            replyTo?.optString("id")?.takeIf { it.isNotBlank() }?.let { body.put("reply_to", it) }
        }
        ttlSeconds(cid).takeIf { it > 0 }?.let { body.put("ttl", it) }
        // Plain message payload for both direct and group chats. The API remains protected by
        // authenticated HTTPS; message bodies are not passed to third-party AI services.
        body.put("type", type).put("text", text)
        media?.let { body.put("media", it) }
        extra?.invoke(body)
        apiRequest(body) { data, error ->
            if (error != null) showDiagnosticError(error) else {
                if (cid == activeConvId) {
                    replyTo = null
                    updateReplyBar()
                }
                // The send response already contains the canonical message. Render it
                // immediately instead of making a second REST round-trip to fetch it.
                val sent = data?.optJSONObject("message")
                if (sent != null && cid == activeConvId) {
                    val byId = linkedMapOf<String, JSONObject>()
                    for (i in 0 until messages.length()) {
                        messages.optJSONObject(i)?.let { byId[it.optString("id")] = it }
                    }
                    byId[sent.optString("id")] = sent
                    val ordered = byId.values.sortedBy { it.optDouble("created", 0.0) }
                    messages = JSONArray().apply { ordered.forEach { put(it) } }
                    sent?.let { MessengerLocalCache.merge(ctx, MessengerLocalCache.accountKey(ctx), cid, JSONArray().put(it)) }
                    renderMessages()
                } else if (data?.optBoolean("snowman_triggered") != true) {
                    loadMessages(silent = true)
                }
            }
            done(error)
        }
    }

    private fun showSecurityMenu() {
        // The menu now contains only the disappearing-message timer.
        showTtlPicker()
    }

    private fun showKeySyncMenu() {
        dialog().setTitle("Синхронизация шифрования")
            .setMessage("Создай зашифрованную резервную копию ключа на этом устройстве. На втором устройстве войди в тот же аккаунт и восстанови её с той же секретной фразой. Фраза не отправляется на сервер.")
            .setItems(arrayOf("Создать / обновить резервную копию", "Восстановить ключ на этом устройстве")) { _, which ->
                if (which == 0) createE2eeBackup() else restoreE2eeBackup()
            }
            .setNegativeButton("Закрыть", null).show()
    }

    private fun keyBackupPassphrase(title: String, onCancel: () -> Unit = {}, onSubmit: (CharArray) -> Unit) {
        val field = EditText(ctx).apply {
            hint = "Секретная фраза, минимум 10 символов"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(pal.text)
            setHintTextColor(pal.muted)
        }
        dialog().setTitle(title)
            .setMessage("Запомни фразу или сохрани её в надёжном менеджере паролей. Без неё восстановить ключ невозможно.")
            .setView(field)
            .setNegativeButton("Отмена") { _, _ -> onCancel() }
            .setPositiveButton("Продолжить") { _, _ ->
                val value = field.text.toString()
                if (value.length < 10) {
                    toast("Фраза должна содержать минимум 10 символов.")
                    return@setPositiveButton
                }
                onSubmit(value.toCharArray())
            }.show()
    }

    private fun createE2eeBackup() {
        keyBackupPassphrase("Создать резервную копию") { passphrase ->
            io.execute {
                val blob = E2ee.exportAccountBackup(ctx, passphrase)
                passphrase.fill('\u0000')
                handler.post {
                    if (blob.isNullOrBlank()) {
                        toast("Не удалось создать резервную копию ключа.")
                        return@post
                    }
                    apiRequest(JSONObject().put("action", "e2ee_backup_set").put("backup", blob)) { _, error ->
                        if (error != null) toast(error)
                        else toast("Зашифрованная копия сохранена. На втором устройстве выбери «Восстановить ключ».")
                    }
                }
            }
        }
    }

    private fun restoreE2eeBackup() {
        keyBootstrapPending = true
        keyBackupPassphrase("Восстановить ключ", onCancel = { keyBootstrapPending = false }) { passphrase ->
            apiRequest(JSONObject().put("view", true).put("section", "e2ee_backup")) { data, error ->
                if (error != null) {
                    passphrase.fill('\u0000')
                    keyBootstrapPending = false
                    toast(error)
                    return@apiRequest
                }
                val blob = data?.optString("backup").orEmpty()
                if (blob.isBlank()) {
                    passphrase.fill('\u0000')
                    keyBootstrapPending = false
                    toast("Резервной копии нет. Сначала создай её на старом устройстве.")
                    return@apiRequest
                }
                io.execute {
                    val restored = E2ee.importAccountBackup(ctx, passphrase, blob)
                    passphrase.fill('\u0000')
                    val pub = if (restored) E2ee.myPublicKey(ctx) else ""
                    handler.post {
                        if (!restored || pub.isBlank()) {
                            keyBootstrapPending = false
                            toast("Не удалось восстановить ключ. Проверь секретную фразу.")
                            return@post
                        }
                        apiRequest(JSONObject().put("action", "e2ee_set_key").put("key", pub)) { _, publishError ->
                            if (publishError != null) {
                                keyBootstrapPending = false
                                toast(publishError)
                            } else {
                                myKeyPublished = true
                                keyBootstrapPending = false
                                decrypted.clear()
                                loadPeerKey()
                                toast("Ключ восстановлен. Старые зашифрованные сообщения теперь доступны на этом устройстве.")
                            }
                        }
                    }
                }
            }
        }
    }

    private fun ttlLabel(sec: Int) = when (sec) {
        0 -> "выкл"; 30 -> "30 секунд"; 300 -> "5 минут"; 3600 -> "1 час"; 86400 -> "1 день"; 604800 -> "1 неделя"; else -> "$sec с"
    }

    private fun showTtlPicker() {
        val cid = activeConvId ?: return
        val values = listOf(0, 30, 300, 3600, 86400, 604800)
        dialog().setTitle("Исчезающие сообщения")
            .setItems(values.map { ttlLabel(it) }.toTypedArray()) { _, which ->
                Brain.prefs(ctx).edit().putInt("ttl_$cid", values[which]).apply()
                toast(if (values[which] == 0) "Новые сообщения не исчезают." else "Новые сообщения исчезнут через " + ttlLabel(values[which]) + ".")
            }.setNegativeButton("Отмена", null).show()
    }

    private fun showSafetyNumber() {
        if (peerKey.isBlank()) { toast("У собеседника ещё нет ключа шифрования. Пусть обновит приложение и откроет чат."); return }
        val builder = dialog().setTitle("Код безопасности")
            .setMessage("Сравни этот код с собеседником лично или по другому каналу. Если коды совпадают, никто не вклинился в переписку.\n\n" +
                E2ee.safetyNumber(ctx, peerKey) + "\n\nСообщения шифруются на устройствах, сервер видит только шифртекст. Чтобы читать старую переписку на втором устройстве, перенеси ключ через зашифрованную резервную копию в меню «Защита чата».")
            .setPositiveButton("Закрыть", null)
        if (peerKeyState == E2ee.Pin.CHANGED) builder.setNegativeButton("Принять новый ключ") { _, _ ->
            E2ee.acceptKey(ctx, peerId(), peerKey); peerKeyState = E2ee.Pin.SAME; decrypted.clear(); updateLockIcon(); renderMessages()
        }
        builder.show()
    }

    private fun showAttachMenu() {
        val items = mutableListOf("📷  Фото", "🎬  Видео", "📍  Геопозиция")
        if (activeConversation?.optString("type") in setOf("group", "global")) items += "📊  Опрос"
        dialog().bottom().setItems(items.toTypedArray()) { _, which ->
            when (items[which].substring(3).trim()) {
                "Фото" -> pickImage()
                "Видео" -> pickVideo()
                "Геопозиция" -> shareLocation()
                "Опрос" -> showPollCreator()
            }
        }.show()
    }

    private fun isStickerText(t: String) = t.isNotBlank() && t.length <= 12 && t.all { it.code > 0x2000 || it.isSurrogate() }

    private fun showStickers() {
        val packs = linkedMapOf(
            "Эмоции" to "😀😂🥹😍😎🤯🥶😡😭🙄🤔😴",
            "Жесты" to "👍👎👏🙌🤝🙏💪✌🫶🤙👀🤞",
            "Кумар" to "🩸🔥💀🗡⚔🕷🦇🖤🕯👁⛓🌹",
            "Разное" to "🎉🎁🍕☕🚀💎🏆⚡🌙🎧📌💡"
        )
        var dlg: GlassDialog? = null
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        for ((title, set) in packs) {
            col.addView(tv(title.uppercase(), 11f, pal.accent, true).apply { setPadding(dp(4), dp(10), 0, dp(4)) })
            val cps = set.codePoints().toArray().map { String(Character.toChars(it)) }
            for (rowItems in cps.chunked(6)) {
                val row = LinearLayout(ctx)
                for (e in rowItems) row.addView(tv(e, 30f, pal.text).apply {
                    gravity = Gravity.CENTER
                    setOnClickListener { dlg?.dismiss(); sendPayload("text", e, null) { } }
                }, LinearLayout.LayoutParams(0, dp(54), 1f))
                col.addView(row)
            }
        }
        val built = dialog().setTitle("Стикеры").setView(ScrollView(ctx).apply { addView(col) }).setNegativeButton("Закрыть", null).create()
        dlg = built
        built.show()
    }

    private fun showPollCreator() {
        val question = EditText(ctx).apply { hint = "Вопрос"; Glass.styleField(this) }
        val options = EditText(ctx).apply {
            hint = "Варианты, каждый с новой строки (2–8)"; Glass.styleField(this)
            minLines = 3; gravity = Gravity.TOP
        }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(question)
            addView(options, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        }
        dialog().setTitle("Новый опрос").setView(box)
            .setPositiveButton("Отправить") { _, _ ->
                val opts = options.text.lines().map { it.trim() }.filter { it.isNotBlank() }.take(8)
                val q = question.text.toString().trim()
                if (q.isBlank() || opts.size < 2) { toast("Нужен вопрос и минимум 2 варианта."); return@setPositiveButton }
                sendPayload("poll", q, null, extra = { b -> b.put("question", q).put("options", JSONArray(opts)) }) { }
            }.setNegativeButton("Отмена", null).show()
    }

    private fun pollView(msg: JSONObject, mine: Boolean): View? {
        val poll = msg.optJSONObject("poll") ?: return null
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv("📊 " + poll.optString("question"), 14f, if (mine) pal.onAccent else pal.text, true))
        val total = poll.optInt("total")
        val mineVote = poll.optInt("my_vote", -1)
        val options = poll.optJSONArray("options") ?: JSONArray()
        for (i in 0 until options.length()) {
            val o = options.optJSONObject(i) ?: continue
            val votes = o.optInt("votes")
            val pct = if (total > 0) votes * 100 / total else 0
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, 0) }
            row.addView(tv((if (i == mineVote) "✓ " else "○ ") + o.optString("text") + "   " + votes + " · " + pct + "%", 13f, if (mine) pal.onAccent else pal.text, i == mineVote))
            row.addView(android.widget.ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progress = pct; progressTintList = android.content.res.ColorStateList.valueOf(Glass.red); progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.argb(70, 255, 255, 255)) },
                LinearLayout.LayoutParams(dp(220), dp(6)))
            row.setOnClickListener {
                val cid = activeConvId ?: return@setOnClickListener
                apiRequest(JSONObject().put("action", "vote").put("conv_id", cid).put("msg_id", msg.optString("id")).put("option", i)) { _, error ->
                    if (error != null) toast(error) else loadMessages(silent = true)
                }
            }
            col.addView(row)
        }
        col.addView(tv("Всего голосов: $total", 10f, if (mine) Color.DKGRAY else pal.muted).apply { setPadding(0, dp(6), 0, 0) })
        return col
    }

    @Suppress("MissingPermission")
    private fun shareLocation() {
        val act = ctx as? Activity ?: return
        val fine = android.Manifest.permission.ACCESS_FINE_LOCATION
        val coarse = android.Manifest.permission.ACCESS_COARSE_LOCATION
        if (ctx.checkSelfPermission(fine) != PackageManager.PERMISSION_GRANTED && ctx.checkSelfPermission(coarse) != PackageManager.PERMISSION_GRANTED) {
            act.requestPermissions(arrayOf(fine, coarse), 15)
            toast("Разреши геопозицию и выбери «Геопозиция» ещё раз.")
            return
        }
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
        val loc = listOf("gps", "network", "passive").mapNotNull { try { lm.getLastKnownLocation(it) } catch (_: Exception) { null } }.maxByOrNull { it.time }
        if (loc == null) { toast("Не удалось определить место. Включи геолокацию и попробуй снова."); return }
        val coords = "%.5f,%.5f".format(java.util.Locale.US, loc.latitude, loc.longitude)
        dialog().setTitle("Отправить геопозицию?")
            .setMessage("Собеседник увидит твою точку на карте: $coords")
            .setPositiveButton("Отправить") { _, _ -> sendPayload("location", coords, null) { } }
            .setNegativeButton("Отмена", null).show()
    }

    // ---- presence, reply, reactions, forward, in-chat search ----
    private val reactionEmojis = listOf("👍", "🔥", "😂", "😮", "😢", "😡")

    private fun updateHeaderStatus() {
        val view = headerSubtitle ?: return
        val conv = activeConversation ?: return
        val group = conv.optString("type") == "group"
        val peer = conv.optJSONObject("peer")
        val (text, color) = when {
            peerTyping -> "печатает…" to pal.accent
            group -> (conv.optInt("members_count").toString() + " участников") to pal.muted
            conv.optBoolean("online") -> "● в сети" to pal.ok
            else -> lastSeenText(peer?.optDouble("last_active_ts", 0.0) ?: 0.0).ifBlank { "Kumar Messenger" } to pal.muted
        }
        val lock = if (isDm()) when {
            peerKeyState == E2ee.Pin.CHANGED -> "⚠ "
            peerKey.isNotBlank() -> "🔒 "
            else -> ""
        } else ""
        view.text = lock + text
        view.setTextColor(color)
    }

    private fun messageById(id: String): JSONObject? =
        (0 until messages.length()).mapNotNull { messages.optJSONObject(it) }.firstOrNull { it.optString("id") == id }?.let { resolve(it) }

    private fun previewOf(msg: JSONObject): String = when (msg.optString("type", "text")) {
        "image" -> "📷 Фото"
        "voice" -> "🎙 Голосовое"
        "file" -> "📎 Файл"
        "call" -> "📞 Звонок"
        "location" -> "📍 Геопозиция"
        "poll" -> "📊 " + msg.optString("text")
        else -> msg.optString("text")
    }.ifBlank { "Сообщение" }

    private fun setReply(msg: JSONObject?) {
        replyTo = msg
        updateReplyBar()
        if (msg != null) focusInputAndKeyboard()
    }

    private fun focusInputAndKeyboard() {
        val input = chatInput ?: return
        input.requestFocus()
        (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.showSoftInput(input, 0)
    }

    private fun updateReplyBar() {
        val bar = replyBar ?: return
        bar.removeAllViews()
        val target = replyTo
        if (target == null) { bar.visibility = View.GONE; return }
        bar.visibility = View.VISIBLE
        val who = target.optJSONObject("author")?.optString("name").orEmpty().ifBlank { "Сообщение" }
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv("↩ Ответ: $who", 11f, pal.accent, true))
        col.addView(tv(previewOf(target), 12f, pal.muted).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        bar.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(tv("✕", 16f, pal.text, true).apply {
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { setReply(null) }
        })
    }

    private fun quoteViewFor(msg: JSONObject, mine: Boolean): View? {
        val id = msg.optString("reply_to")
        if (id.isBlank() || msg.isNull("reply_to")) return null
        val original = messageById(id)
        val who = original?.optJSONObject("author")?.optString("name").orEmpty().ifBlank { if (original == null) "Сообщение" else "Ты" }
        val text = original?.let { previewOf(it) } ?: "Сообщение вне загруженной истории"
        val accent = if (mine) pal.onAccent else pal.accent
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = round(if (mine) Color.argb(40, 0, 0, 0) else pal.bg, 10)
            addView(tv(who, 10.5f, accent, true))
            addView(tv(text, 12f, if (mine) pal.onAccent else pal.muted).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) }
            setOnClickListener { scrollToMessage(id) }
        }
    }

    private fun reactionsViewFor(msg: JSONObject, mine: Boolean): View? {
        val reactions = msg.optJSONObject("reactions") ?: return null
        if (reactions.length() == 0) return null
        val myReaction = msg.optString("my_reaction")
        val row = LinearLayout(ctx).apply { setPadding(0, dp(4), 0, 0) }
        val keys = reactions.keys().asSequence().toList()
        for (key in keys) {
            val count = reactions.optInt(key)
            if (count <= 0) continue
            val mineHere = key == myReaction
            row.addView(tv("$key $count", 12f, if (mine) pal.onAccent else pal.text, mineHere).apply {
                setPadding(dp(8), dp(3), dp(8), dp(3))
                background = round(if (mineHere) Color.argb(70, 255, 255, 255) else Color.argb(36, 255, 255, 255), 12, if (mineHere) pal.accent else null)
                setOnClickListener { react(msg, key) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(5) })
        }
        return row
    }

    private fun react(msg: JSONObject, emoji: String) {
        val cid = activeConvId ?: return
        val enabled = msg.optString("my_reaction") != emoji
        apiRequest(JSONObject().put("action", "react").put("conv_id", cid).put("msg_id", msg.optString("id"))
            .put("reaction", emoji).put("enabled", enabled)) { _, error ->
            if (error != null) toast(error) else loadMessages(silent = true)
        }
    }

    /** Drag a bubble to the right to reply to it. */
    private fun attachSwipeToReply(bubble: View, msg: JSONObject) {
        val slop = android.view.ViewConfiguration.get(ctx).scaledTouchSlop
        var downX = 0f; var downY = 0f; var dragging = false; var fired = false
        bubble.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; dragging = false; fired = false }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (!dragging && dx > slop && dx > Math.abs(dy) * 1.5f) {
                        dragging = true
                        v.cancelLongPress()
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (dragging) {
                        v.translationX = dx.coerceIn(0f, dp(90).toFloat())
                        if (!fired && dx > dp(64)) { fired = true; v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) }
                    }
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        v.animate().translationX(0f).setDuration(150).start()
                        if (fired && e.actionMasked == android.view.MotionEvent.ACTION_UP) setReply(msg)
                    }
                    dragging = false
                }
            }
            dragging
        }
    }

    private fun showMessageMenu(msg: JSONObject, mine: Boolean, storedType: String = msg.optString("type")) {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(6)) }
        var dlg: GlassDialog? = null
        val deleted = msg.optBoolean("deleted")
        val emojiRow = LinearLayout(ctx).apply { gravity = Gravity.CENTER }
        if (!deleted) {
            for (e in reactionEmojis) {
                val chosen = msg.optString("my_reaction") == e
                emojiRow.addView(tv(e, 24f, pal.text).apply {
                    gravity = Gravity.CENTER
                    background = if (chosen) round(pal.accent, 20) else null
                    setOnClickListener { dlg?.dismiss(); react(msg, e) }
                }, LinearLayout.LayoutParams(0, dp(46), 1f))
            }
            col.addView(emojiRow)
        }
        fun action(label: String, run: () -> Unit) = col.addView(tv(label, 15f, pal.text).apply {
            setPadding(dp(8), dp(13), dp(8), dp(13))
            setOnClickListener { dlg?.dismiss(); run() }
        })
        if (!deleted) {
            action("↩  Ответить") { setReply(msg) }
            action("↪  Переслать") { forwardMessage(msg) }
            if (msg.optString("text").isNotBlank()) action("⧉  Копировать текст") {
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager)
                    ?.setPrimaryClip(android.content.ClipData.newPlainText("Kumar", msg.optString("text")))
                toast("Скопировано")
            }
            val currentlyPinned = msg.optBoolean("pinned")
            action(if (currentlyPinned) "📌  Открепить сообщение" else "📌  Закрепить сообщение") {
                val cid = activeConvId ?: return@action
                apiRequest(JSONObject().put("action", "pin").put("conv_id", cid)
                    .put("msg_id", msg.optString("id")).put("enabled", !currentlyPinned)) { _, error ->
                    if (error != null) toast(error) else loadMessages(silent = true)
                }
            }
            if (mine && storedType == "text") action("✏️  Изменить сообщение") {
                showEditMessageDialog(msg)
            }
        }
        if (mine && !deleted) action("🗑  Удалить у всех") {
            val cid = activeConvId ?: return@action
            apiRequest(JSONObject().put("action", "delete").put("conv_id", cid).put("msg_id", msg.optString("id"))) { _, error ->
                if (error != null) toast(error) else loadMessages(silent = true)
            }
        }
        val built = dialog().bottom().setView(col).create()
        dlg = built
        built.show()
    }

    private fun showEditMessageDialog(msg: JSONObject) {
        val input = EditText(ctx).apply {
            setText(msg.optString("text"))
            setTextColor(pal.text)
            setHintTextColor(pal.muted)
            minLines = 2
            maxLines = 8
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = round(pal.panel, 14, pal.stroke)
            setSelection(text.length)
        }
        dialog().setTitle("Изменить сообщение").setView(input)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Сохранить") { _, _ ->
                val updated = input.text.toString().trim()
                if (updated.isBlank()) {
                    toast("Сообщение не может быть пустым.")
                    return@setPositiveButton
                }
                val cid = activeConvId ?: return@setPositiveButton
                apiRequest(JSONObject().put("action", "edit").put("conv_id", cid)
                    .put("msg_id", msg.optString("id")).put("text", updated)) { _, error ->
                    if (error != null) toast(error) else loadMessages(silent = true)
                }
            }.show()
    }

    /** Opens the existing chat picker to forward a feed publication into any conversation. */
    fun forwardFeedPost(author: String, body: String) {
        val safeAuthor = author.trim().ifBlank { "Пользователь Kumar" }.take(80)
        val safeBody = body.trim().take(4000)
        if (safeBody.isBlank()) { toast("В этой публикации нет текста для пересылки."); return }
        val message = JSONObject()
            .put("type", "text")
            .put("text", safeBody)
            .put("author", JSONObject().put("name", safeAuthor))
        forwardMessage(message)
    }

    private fun forwardMessage(msg: JSONObject) {
        val convs = (0 until conversations.length()).mapNotNull { conversations.optJSONObject(it) }
        if (convs.isEmpty()) { toast("Нет чатов для пересылки."); return }
        val titles = convs.map { it.optString("title", "Чат") }.toTypedArray()
        dialog().setTitle("Переслать в…").setItems(titles) { _, which ->
            val target = convs[which].optString("id")
            val author = msg.optJSONObject("author")?.optString("name").orEmpty().ifBlank { "Kumar" }
            val type = msg.optString("type", "text").takeIf { it in listOf("text", "image", "voice", "file") } ?: "text"
            val original = msg.optString("text")
            val text = if (type == "text") "↪ Переслано от $author:\n$original" else original
            forwardTo(convs[which], type, text, msg.optJSONObject("media"))
        }.setNegativeButton("Отмена", null).show()
    }

    /** Forward messages as ordinary chat payloads in both direct and group conversations. */
    private fun forwardTo(target: JSONObject, type: String, text: String, media: JSONObject?) {
        val cid = target.optString("id")
        val body = JSONObject().put("action", "send").put("conv_id", cid)
            .put("idempotency_key", UUID.randomUUID().toString())
        ttlSeconds(cid).takeIf { it > 0 }?.let { body.put("ttl", it) }
        body.put("type", type).put("text", text)
        media?.let { body.put("media", it) }
        apiRequest(body) { _, error ->
            if (error != null) toast(error) else toast("Переслано")
        }
    }

    private fun scrollToMessage(id: String) {
        val view = messageViews[id]
        if (view == null) { toast("Сообщение старше загруженной истории."); return }
        messagesScroll?.post { messagesScroll?.smoothScrollTo(0, (view.top - dp(40)).coerceAtLeast(0)) }
        view.animate().alpha(0.25f).setDuration(220).withEndAction { view.animate().alpha(1f).setDuration(420).start() }.start()
    }

    private fun showChatSearch() {
        val cid = activeConvId ?: return
        val input = EditText(ctx).apply {
            hint = "Поиск по этому чату"
            setSingleLine()
            Glass.styleField(this)
        }
        val results = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(input)
            addView(ScrollView(ctx).apply { addView(results) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300)).apply { topMargin = dp(8) })
        }
        val dlg = dialog().setTitle("Поиск по чату").setView(box).setNegativeButton("Закрыть", null).create()
        var task: Runnable? = null
        input.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                task?.let { handler.removeCallbacks(it) }
                val q = s?.toString().orEmpty().trim()
                results.removeAllViews()
                if (q.length < 2) return
                task = Runnable {
                    apiRequest(JSONObject().put("view", true).put("section", "search").put("conv_id", cid).put("q", q).put("limit", 30)) { data, error ->
                        results.removeAllViews()
                        if (error != null) { results.addView(tv(error, 12f, pal.warn)); return@apiRequest }
                        val found = mutableListOf<JSONObject>()
                        val list = data?.optJSONArray("results")
                        for (i in 0 until (list?.length() ?: 0)) list?.optJSONObject(i)?.optJSONObject("message")?.let { found.add(it) }
                        // Encrypted messages are unreadable for the server, so search their plaintext
                        // locally. This is a user-triggered operation, separate from background rendering.
                        if (peerKey.isNotBlank()) {
                            for (i in 0 until messages.length()) {
                                val raw = messages.optJSONObject(i) ?: continue
                                if (raw.optString("type") != "e2e") continue
                                val plaintext = E2ee.decrypt(ctx, peerKey, cid, raw.optString("text")) ?: continue
                                val payload = try { JSONObject(plaintext) } catch (_: Exception) { continue }
                                val searchable = payload.optString("text")
                                if (!searchable.contains(q, true)) continue
                                val copy = JSONObject(raw.toString())
                                copy.put("type", payload.optString("t", "text"))
                                copy.put("text", searchable)
                                payload.optJSONObject("media")?.let { copy.put("media", it) } ?: copy.remove("media")
                                found.add(copy)
                            }
                        }
                        if (found.isEmpty()) { results.addView(tv("Ничего не найдено", 13f, pal.muted).apply { setPadding(0, dp(12), 0, 0) }); return@apiRequest }
                        for (m in found) {
                            val who = m.optJSONObject("author")?.optString("name").orEmpty()
                            results.addView(LinearLayout(ctx).apply {
                                orientation = LinearLayout.VERTICAL
                                setPadding(dp(4), dp(10), dp(4), dp(10))
                                addView(tv(who + "  ·  " + formatTime(m.optDouble("created")), 10.5f, pal.accent, true))
                                addView(tv(m.optString("text"), 13f, pal.text).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END })
                                setOnClickListener { dlg.dismiss(); scrollToMessage(m.optString("id")) }
                            })
                        }
                    }
                }.also { handler.postDelayed(it, 350) }
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })
        dlg.show()
        input.requestFocus()
    }

    private fun messagePreview(message: JSONObject?): String {
        if (message == null) return ""
        return when (message.optString("type", "text")) {
            "image" -> "📷 Фото"
            "voice" -> "🎙 Голосовое сообщение"
            "file" -> "📎 Файл"
            "call" -> callLabel(message, message.has("status") && !message.isNull("status"))
            "e2e" -> "🔒 Зашифрованное сообщение"
            "location" -> "📍 Геопозиция"
            "poll" -> "📊 " + message.optString("text")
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

    private fun relativeAge(seconds: Double): String {
        if (seconds <= 0.0) return ""
        val elapsed = ((System.currentTimeMillis() / 1000.0) - seconds).toLong().coerceAtLeast(0L)
        return when {
            elapsed < 60L -> "только что"
            elapsed < 3600L -> "${elapsed / 60L} мин. назад"
            elapsed < 86400L -> "${elapsed / 3600L} ч. назад"
            elapsed < 172800L -> "вчера"
            else -> SimpleDateFormat("d MMM", Locale.getDefault()).format(Date((seconds * 1000).toLong()))
        }
    }

    private fun formatTime(seconds: Double): String {
        if (seconds <= 0.0) return ""
        return try {
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date((seconds * 1000).toLong()))
        } catch (_: Exception) { "" }
    }

    private fun dialog() = GlassDialog.Builder(ctx)

    private fun toast(message: String) {
        GlassToast.show(ctx, message, long = message.length > 40)
    }

    companion object {
        const val REQUEST_PICK_IMAGE = 41
        const val REQUEST_PICK_PROFILE_IMAGE = 43
        const val REQUEST_PICK_PROFILE_MUSIC = 44
        const val REQUEST_PICK_PROFILE_COVER = 45
        const val REQUEST_PICK_VIDEO = 46
    }
    private fun JSONArray?.toIntList(): List<Int> {
        val array = this ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            array.optInt(index).takeIf { it != 0 }
        }.distinct()
    }

}
