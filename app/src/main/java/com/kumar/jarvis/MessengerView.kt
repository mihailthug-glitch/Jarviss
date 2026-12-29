@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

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
import androidx.media3.transformer.Effects
import androidx.media3.effect.Presentation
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
    private var kumarAgentMessages = JSONArray()
    private var kumarAgentMode = true
    private var kumarAgentRunning = false
    private var kumarAiStatus: TextView? = null
    private var kumarAiSending = false
    private var kumarAiRevision = 0
    private var kumarAiScope = ""
    private fun currentAiScope() = Auth.username(ctx) + "|" + Brain.prefs(ctx).getString("url", "")
    private fun checkAiScope() {
        val scope = currentAiScope()
        if (scope != kumarAiScope) {
            kumarAiScope = scope
            kumarAiMessages = JSONArray()
            kumarAgentMessages = JSONArray()
            kumarAiSending = false
            kumarAgentRunning = false
            kumarAiRevision++
        }
    }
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
    private var e2eeOwnerScope = ""
    private var e2eeIdentityGeneration = 0L
    private var peerKeyState = E2ee.Pin.NEW
    private var e2eeReady = false
    private var lockButton: TextView? = null
    private val decrypted = HashMap<String, JSONObject?>()
    private val decrypting = mutableSetOf<String>()
    private var decryptRenderPending = false
    private var olderMessagesLoading = false
    private var olderMessagesHasMore = false
    private var myKeyPublished = false
    private var keyBootstrapPending = false
    private var keyPublishInFlight = false
    private val keyPublishWaiters = mutableListOf<(Boolean) -> Unit>()
    private var messagesHost: LinearLayout? = null
    private var messagesScroll: ScrollView? = null
    private var pinnedMessageBar: LinearLayout? = null
    private var chatInput: EditText? = null
    private val draftShelf = MessengerPersonalVault.drafts
    private var unreadChip: TextView? = null
    private var chatInputScope = ""
    private var recoveryButton: TextView? = null

    private fun draftScope(): String = (if (Auth.isLoggedIn(ctx)) MessengerLocalCache.accountKey(ctx) else "")
        .also { MessengerPersonalVault.bind(ctx, it, it.isNotBlank() && E2ee.accountScope(ctx).startsWith("uid_")) }

    private fun refreshRecoveryButton() {
        val cid = activeConvId ?: return
        val count = draftShelf.failures(draftScope(), cid).size
        recoveryButton?.apply {
            text = "⚠ Неотправленные: $count · восстановить"
            visibility = if (count > 0) View.VISIBLE else View.GONE
        }
    }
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
    private var recordingPauseButton: TextView? = null
    private var recordingFlipButton: TextView? = null
    private var recordingActionButton: View? = null
    private var recordingLongPressTriggered = false
    private var pendingRecordingStart: Runnable? = null
    private var videoCaptureMode = false
    private var videoPreview: View? = null
    private var circleCam: KumarCircleCamera? = null
    private var circleOverlay: KumarCircleRecorderView? = null
    private var circleStopping = false
    private var circleElapsed = 0L
    private var circleTickAt = 0L
    private var circleSeconds = 0
    private var videoTimerTask: Runnable? = null
    private var videoPendingCid = ""
    private var videoStartedAt = 0L
    private var screenVisible = false
    private var chatsTitleTapCount = 0
    private var chatsTitleLastTapAt = 0L
    private var pendingAdminAvatarPick = false
    private var pendingGroupAvatarConvId: String? = null
    private val snowmanAnimations = mutableSetOf<String>()
    private val snowmanViews = mutableMapOf<String, TextView>()
    private val snowmanIdleAnimations = mutableMapOf<String, ObjectAnimator>()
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
            syncActiveCallWithService()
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

    /** One smart button: microphone while empty, send with text, animated microphone while recording. */
    private fun refreshActionButton() {
        val b = actionButton ?: return
        val hasText = chatInput?.text?.toString()?.isNotBlank() == true
        val recording = recorder != null || circleCam != null
        setActionIcon(when {
            recording -> R.drawable.ic_mic
            hasText -> R.drawable.ic_send
            videoCaptureMode -> R.drawable.ic_video
            else -> R.drawable.ic_mic
        })
        val filled = recording || hasText || videoCaptureMode
        b.setColorFilter(if (filled) pal.onAccent else pal.muted)
        b.background = if (filled) GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.rgb(255, 67, 82), Color.rgb(166, 8, 34))
        ).apply {
            cornerRadius = dp(30).toFloat()
            setStroke(dp(1), Color.argb(190, 255, 111, 124))
        } else null
        b.elevation = if (recording) dp(8).toFloat() else dp(2).toFloat()
        b.setPadding(dp(15), dp(15), dp(15), dp(15))
        b.contentDescription = when {
            recording -> "Запись идёт. Вверх — закрепить, влево — удалить"
            hasText -> "Отправить сообщение"
            else -> if (videoCaptureMode) "Нажми для режима голоса; удерживай для видеокружка" else "Нажми для режима видео; удерживай для голосового сообщения"
        }
    }

    private var actionIconRes = 0

    /** Replace the drawable directly: never animate the ImageView itself, so its icon cannot fade out or fight touch feedback. */
    private fun setActionIcon(res: Int) {
        val button = actionButton ?: return
        if (res == actionIconRes && button.drawable != null) return
        actionIconRes = res
        button.animate().cancel()
        button.alpha = 1f
        button.rotation = 0f
        button.scaleX = 1f
        button.scaleY = 1f
        button.setImageResource(res)
    }

    /** Панель записи выезжает снизу с затуханием. */
    private fun animateRecordPanelIn() {
        val p = recordingPanel ?: return
        if (!KumarTheme.animationsEnabled) return
        p.animate().cancel()
        p.alpha = 0f
        p.translationY = dp(24).toFloat()
        p.animate().alpha(1f).translationY(0f).setDuration(240)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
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
        item("🔖  Мои закладки чата") { showPersonalMarks(activeConvId) }
        item("Уведомления чата") { showNotificationSettings() }
        item("Поиск по чату") { showChatSearch() }
        item("Kumar Music") { showMusicRoomForCurrentChat() }
        item(if (dm) "🔒  Защита чата" else "Исчезающие сообщения") { showSecurityMenu() }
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
            onHangup = { finishCall(true) }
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
        if (video && !session.isCameraEnabled) session.setCameraEnabled(true)
        if (callConnected) cancelCallSetupTimeout() else armCallSetupTimeout()
    }

    private fun registerCallActionReceiver() {
        if (callActionReceiverRegistered) return
        try {
            val filter = IntentFilter(KumarCallService.ACTION_HANGUP_EVENT)
            androidx.core.content.ContextCompat.registerReceiver(
                ctx, callActionReceiver, filter,
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
            )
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
        introGreetingGeneration++
        stopIntroGreeting()
        MessengerPersonalVault.flush()
        super.onDetachedFromWindow()
    }

    fun palette() = pal

    /** Frees the socket, timers and threads when the activity is destroyed. A live call keeps them. */
    fun dispose() {
        MessengerPersonalVault.flush()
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
        if (visibility != View.VISIBLE) MessengerPersonalVault.flush()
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
            // AI history is loaded on entry or manual refresh, never by messenger polling.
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
        top.addView(flatIcon(R.drawable.ic_pin, "Мои закладки") { showPersonalMarks() }, LinearLayout.LayoutParams(dp(42), dp(44)))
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
        val names = listOf(
            "all" to "Все", "focus" to "Важное", "unread" to "Новые",
            "drafts" to "Черновики", "dm" to "Личные", "group" to "Группы",
            "fav" to "Избранное", "archived" to "Архив"
        )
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
            if (key == "unread") unreadChip = chip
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
        val scope = draftScope()
        val unread = (0 until conversations.length()).mapNotNull { conversations.optJSONObject(it) }
            .filter { !it.optBoolean("archived") }.sumOf { it.optInt("unread", 0).coerceIn(0, 100000) }
        unreadChip?.text = if (unread == 0) "Новые" else "Новые " + if (unread > 99) "99+" else unread.toString()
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
                append(':').append(draftShelf.hasWork(scope, conv.optString("id")))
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
            val hasDraft = draftShelf.hasWork(scope, c.optString("id"))
            if (filter != "archived" && c.optBoolean("archived")) continue
            if (filter == "unread" && unread <= 0) continue
            if (filter == "drafts" && !hasDraft) continue
            if (filter == "focus" && !hasDraft && unread <= 0 && !c.optBoolean("pinned") && !c.optBoolean("favorite")) continue
            if (filter == "fav" && !c.optBoolean("favorite")) continue
            if (filter == "archived" && !c.optBoolean("archived")) continue
            if (query.isNotBlank() && !title.contains(query, true) && !preview.contains(query, true)) continue
            visible.add(c)
        }
        if (filter == "focus") visible.sortBy {
            inboxPriority(it.optBoolean("pinned"), it.optInt("unread"),
                draftShelf.hasWork(scope, it.optString("id")), it.optBoolean("favorite"))
        } else visible.sortBy { if (isPinned(it.optString("id"))) 0 else 1 }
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
                filter == "focus" -> "Всё важное прочитано"
                filter == "drafts" -> "Черновиков пока нет"
                filter == "group" -> "Групп пока нет"
                filter == "dm" -> "Личных чатов пока нет"
                filter == "fav" -> "Избранных чатов пока нет"
                else -> "Пока тихо"
            }
            card.addView(tv(heading, 17f, pal.text, true).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
            val description = if (filter == "drafts") "Черновики остаются на устройстве. " + MessengerPersonalVault.status()
                else if (filter == "focus") "Здесь закреплённые, новые, избранные чаты и черновики."
                else if (serverOk == true) "Найди пользователя по Kumar ID или имени и начни первый диалог."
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
            for (conv in visible) host.addView(conversationRow(conv, scope), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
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
        checkAiScope()
        build()
        if (!kumarAgentMode) loadKumarAiHistory()
    }

    private fun closeKumarAiChat() {
        activeKumarAi = false
        kumarAiInput = null
        kumarAiHost = null
        kumarAiScroll = null
        kumarAiStatus = null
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
        top.addView(KumarAvatarView(ctx), LinearLayout.LayoutParams(dp(54), dp(54)))
        val title = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
        title.addView(tv("KUMAR AI · Studio", 17f, pal.text, true))
        kumarAiStatus = tv(if (kumarAgentRunning) "Агент работает" else "●  Готов к работе", 11f, pal.accent)
        title.addView(kumarAiStatus!!)
        top.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(tv("⋮", 22f, pal.muted, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(4), dp(4), dp(4))
            setOnClickListener {
                if (kumarAgentMode) {
                    if (kumarAgentRunning) { toast("Сначала останови текущую задачу."); return@setOnClickListener }
                    GlassDialog.Builder(ctx).setTitle("Очистить локальную историю?")
                        .setNegativeButton("Отмена")
                        .setPositiveButton("Очистить") { _, _ ->
                            AgentGoalState.session.clear(); kumarAgentMessages = JSONArray(); renderKumarAiMessages()
                        }.show()
                    return@setOnClickListener
                }
                if (kumarAiSending) { toast("Дождись ответа."); return@setOnClickListener }
                GlassDialog.Builder(ctx).bottom().setItems(arrayOf("Очистить историю")) { _, _ ->
                    GlassDialog.Builder(ctx).setTitle("Очистить историю?")
                        .setMessage("Все сообщения этого AI-диалога будут удалены.")
                        .setNegativeButton("Отмена")
                        .setPositiveButton("Очистить") { _, _ ->
                            val revision = ++kumarAiRevision
                            val scope = currentAiScope()
                            kumarChatRequest(JSONObject().put("action", "clear")) { data, error ->
                                if (revision != kumarAiRevision || scope != currentAiScope()) return@kumarChatRequest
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
        val modes = LinearLayout(ctx).apply { setPadding(dp(12), dp(9), dp(12), dp(6)) }
        modes.addView(Glass.pillButton(ctx, "Диалог", !kumarAgentMode) {
            if (kumarAgentMode) { kumarAgentMode = false; build(); loadKumarAiHistory() }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        modes.addView(Glass.pillButton(ctx, "⚡ Агент", kumarAgentMode) {
            if (!kumarAgentMode) { kumarAgentMode = true; build() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(modes)
        root.addView(tv(if (kumarAgentMode) "АНАЛИЗ → ДЕЙСТВИЕ → ПРОВЕРКА" else "ЛИЧНЫЙ ДИАЛОГ · ИСТОРИЯ", 10f, pal.muted, true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(6))
        })
        if (kumarAgentMode) {
            val advanced = LinearLayout(ctx).apply { setPadding(dp(12), 0, dp(12), dp(6)) }
            val visionOn = Brain.prefs(ctx).getBoolean("share_screen_vision", false)
            advanced.addView(Glass.pillButton(ctx, if (visionOn) "👁 Vision · ON" else "👁 Vision · OFF", visionOn) {
                showAgentVisionDialog()
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
            advanced.addView(Glass.pillButton(ctx, if (AgentSkills.pending(ctx)) "● Обучение" else "Навыки · ${AgentSkills.list(ctx).size}", false) {
                showAgentSkills()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            root.addView(advanced)
        }
        val host = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        kumarAiHost = host
        val scroll = ScrollView(ctx).apply { isFillViewport = true; addView(host) }
        kumarAiScroll = scroll
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val actions = LinearLayout(ctx).apply { setPadding(dp(10), dp(2), dp(10), dp(6)) }
        actions.addView(Glass.pillButton(ctx, "🎙  Голос", false) { onKumarTalk?.invoke() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        actions.addView(Glass.pillButton(ctx, "■  Остановить", false) {
            onKumarCancelCommand?.invoke()
            updateKumarAgentStatus("Остановлено")
        }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(actions)
        val composer = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(7), dp(8), dp(7))
            background = round(pal.glass, 26, pal.hair)
        }
        val input = EditText(ctx).apply {
            hint = if (kumarAgentMode) "Что сделать на телефоне?" else "Спроси Кумара…"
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
            setOnClickListener { if (kumarAgentMode) sendKumarAgentMessage() else sendKumarAiMessage() }
            Glass.pressable(this)
        }, LinearLayout.LayoutParams(dp(46), dp(46)).apply { leftMargin = dp(8) })
        root.addView(composer, LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = dp(8); rightMargin = dp(8); bottomMargin = dp(8)
        })
        renderKumarAiMessages()
    }

    private fun showAgentVisionDialog() {
        val prefs = Brain.prefs(ctx)
        if (prefs.getBoolean("share_screen_vision", false)) {
            prefs.edit().putBoolean("share_screen_vision", false).apply()
            toast("Vision выключен"); build(); return
        }
        if (android.os.Build.VERSION.SDK_INT < 34) { toast("Vision требует Android 14 или новее."); return }
        GlassDialog.Builder(ctx).setTitle("Включить Vision?")
            .setMessage("Только во время твоих команд Кумар передаёт серверу и модели доступные элементы интерфейса и до трёх уменьшенных снимков активного окна. Снимки не записываются локально. Не включай, если на экране личные данные. Защищённые окна и поля ввода исключены. Нажатия по изображению без доступного элемента не выполняются.")
            .setNegativeButton("Отмена")
            .setPositiveButton("Разрешить") { _, _ ->
                prefs.edit().putBoolean("share_screen_context", true).putBoolean("share_screen_vision", true).apply()
                toast("Vision включён"); build()
            }.show()
    }

    private fun showAgentSkills() {
        if (kumarAgentRunning) { toast("Сначала останови текущую задачу."); return }
        if (AgentSkills.pending(ctx)) {
            GlassDialog.Builder(ctx).setTitle("Обучение навыку")
                .setMessage("Запись ограничена 90 секундами и 12 шагами. Сохраняются только безопасные названия действий; сначала ты увидишь результат.")
                .setNegativeButton("Отменить запись") { _, _ ->
                    KumarAccessibility.instance?.stopTeaching(discard = true)
                    AgentSkills.discard(); build()
                }
                .setPositiveButton("Завершить и проверить") { _, _ ->
                    KumarAccessibility.instance?.stopTeaching()
                    val skill = AgentSkills.finish(ctx)
                    if (skill == null || skill.steps.isEmpty()) {
                        AgentSkills.discard(); toast("Нет записанных действий."); build()
                    } else reviewAgentSkill(skill)
                }.show()
            return
        }
        val skills = AgentSkills.list(ctx)
        val options = listOf("＋ Обучить новый навык") + skills.map { it.goal }
        GlassDialog.Builder(ctx).setTitle("Навыки Кумара · ${skills.size}/12")
            .setItems(options.toTypedArray()) { _, index ->
                if (index == 0) teachAgentSkill()
                else skills.getOrNull(index - 1)?.let { skill ->
                    GlassDialog.Builder(ctx).setTitle(skill.goal).setMessage(skill.steps.joinToString("\n"))
                        .setNegativeButton("Удалить") { _, _ ->
                            GlassDialog.Builder(ctx).setTitle("Удалить этот навык?")
                                .setNegativeButton("Отмена").setPositiveButton("Удалить") { _, _ ->
                                    if (AgentSkills.remove(ctx, skill.goal)) { toast("Навык удалён"); build() } else toast("Не удалось удалить.")
                                }.show()
                        }
                        .setPositiveButton("Запустить") { _, _ ->
                            kumarAiInput?.setText("навык: " + skill.goal)
                            sendKumarAgentMessage()
                        }.show()
                }
            }.show()
    }

    private fun teachAgentSkill() {
        if (JarvisService.running) { toast("Останови голосового ассистента перед обучением."); return }
        val service = KumarAccessibility.instance
        if (service == null) { toast("Сначала включи спецвозможности в настройках Android."); return }
        val goal = EditText(ctx).apply {
            hint = "Например: открой настройки Wi-Fi"
            setSingleLine(true); setTextColor(pal.text); setHintTextColor(pal.muted)
            filters = arrayOf(android.text.InputFilter.LengthFilter(AgentSkillModel.MAX_GOAL))
        }
        GlassDialog.Builder(ctx).setTitle("Покажи, как выполнить задачу")
            .setMessage("Введи цель и нажми Начать. Перейди в нужное приложение и сделай действия вручную. Кумар запишет названия нажатых элементов, приложения и прокрутку, но не введённый текст и не изображения. Вернись сюда и проверь запись перед сохранением.")
            .setView(goal).setNegativeButton("Отмена")
            .setPositiveButton("Начать") { _, _ ->
                if (service.startTeaching(goal.text.toString())) {
                    toast("Обучение началось. Вернись в Навыки для завершения."); build()
                } else toast("Не удалось начать. Проверь цель, разрешения, состояние ассистента и лимит 12 навыков.")
            }.show()
    }

    private fun reviewAgentSkill(skill: AgentSkill) {
        GlassDialog.Builder(ctx).setTitle("Сохранить навык?")
            .setMessage(skill.goal + "\n\n" + skill.steps.joinToString("\n") + "\n\nХранится на телефоне. При запуске подсказки отправляются модели; экран проверяется заново, это не автоматический повтор нажатий.")
            .setNegativeButton("Отменить") { _, _ -> AgentSkills.discard(); build() }
            .setPositiveButton("Сохранить") { _, _ ->
                if (AgentSkills.save(ctx, skill)) { toast("Навык сохранён"); build() }
                else toast("Не удалось сохранить. Возможно, достигнут лимит навыков.")
            }.show()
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
        val entries = if (kumarAgentMode) kumarAgentMessages else kumarAiMessages
        if (entries.length() == 0) {
            val hero = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(18), dp(8), dp(18), dp(20))
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    intArrayOf(pal.panel, pal.bg, pal.cardFill)).apply {
                    cornerRadius = dp(26).toFloat(); setStroke(dp(1), pal.hair)
                }
            }
            hero.addView(KumarAvatarView(ctx), LinearLayout.LayoutParams(dp(154), dp(154)))
            hero.addView(tv(if (kumarAgentMode) "Твой личный агент" else "Твой личный Кумар", 21f, pal.text, true).apply { gravity = Gravity.CENTER })
            hero.addView(tv(if (kumarAgentMode) "Напиши цель. Кумар сам разбивает её на шаги и проверяет результат."
                else "Задай любой вопрос, обсуди идею или попроси помочь разобраться.", 13f, pal.muted).apply {
                gravity = Gravity.CENTER; setPadding(dp(8), dp(8), dp(8), dp(14))
            })
            if (kumarAgentMode) {
                for (suggestion in listOf("Открой настройки Wi-Fi", "Найди в приложении нужный раздел", "Открой приложение и перейди к нужному элементу")) {
                    hero.addView(Glass.pillButton(ctx, suggestion, false) {
                        kumarAiInput?.setText(suggestion)
                        kumarAiInput?.setSelection(suggestion.length)
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
                }
            }
            host.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        for (i in 0 until entries.length()) {
            val item = entries.optJSONObject(i) ?: continue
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
    var onKumarCancelCommand: (() -> Unit)? = null

    fun updateKumarAgentStatus(status: String) {
        checkAiScope()
        kumarAgentRunning = status != "Готов" && status != "Остановлено"
        kumarAiStatus?.text = "●  $status"
    }

    private fun sendKumarAgentMessage() {
        checkAiScope()
        if (kumarAgentRunning) { toast("Агент уже выполняет задачу. Можно остановить её."); return }
        if (AgentSkills.pending(ctx)) { toast("Сначала закончи или отмени обучение в Навыках."); return }
        val input = kumarAiInput ?: return
        val command = input.text.toString().trim()
        if (command.isBlank()) return
        if (command.length > 500) { toast("Максимум 500 символов для команды."); return }
        if (onKumarPhoneCommand == null) { toast("Агент недоступен."); return }
        input.setText("")
        kumarAgentMessages.put(JSONObject().put("role", "user").put("text", command))
        updateKumarAgentStatus("Анализ")
        renderKumarAiMessages()
        onKumarPhoneCommand?.invoke(command)
    }

    /** Shows a voice or phone-command exchange in the open Kumar AI dialog. */
    fun addKumarAiLine(role: String, text: String) {
        checkAiScope()
        if (text.isBlank()) return
        kumarAgentMessages.put(JSONObject().put("role", role).put("text", text))
        if (activeKumarAi && kumarAgentMode) renderKumarAiMessages()
    }

    private fun loadKumarAiHistory(onDone: (() -> Unit)? = null) {
        checkAiScope()
        if (kumarAiSending || kumarAgentMode) { onDone?.invoke(); return }
        val revision = ++kumarAiRevision
        val scope = currentAiScope()
        kumarChatRequest(JSONObject().put("action", "history")) { data, error ->
            onDone?.invoke()
            if (!activeKumarAi || kumarAgentMode || revision != kumarAiRevision || scope != currentAiScope()) return@kumarChatRequest
            if (data != null) {
                kumarAiMessages = data.optJSONArray("messages") ?: JSONArray()
                renderKumarAiMessages()
            } else if (error != null) toast(error)
        }
    }

    private fun sendKumarAiMessage() {
        val input = kumarAiInput ?: return
        checkAiScope()
        if (kumarAiSending) { toast("Кумар ещё отвечает."); return }
        val value = input.text.toString().trim()
        if (value.isBlank()) return
        if (value.length > 2000) { toast("Максимум 2000 символов."); return }
        input.setText("")
        val pending = JSONObject().put("role", "user").put("text", value).put("ts", System.currentTimeMillis() / 1000.0)
        kumarAiSending = true
        val revision = ++kumarAiRevision
        val scope = currentAiScope()
        kumarAiMessages.put(pending)
        renderKumarAiMessages()
        kumarChatRequest(JSONObject().put("action", "send").put("text", value)) { data, error ->
            if (scope != currentAiScope() || revision != kumarAiRevision) return@kumarChatRequest
            kumarAiSending = false
            if (data != null) {
                kumarAiMessages = data.optJSONArray("messages") ?: kumarAiMessages
                if (activeKumarAi && !kumarAgentMode) renderKumarAiMessages()
            } else {
                toast(error ?: "Кумар пока не ответил. Проверь историю перед повтором.")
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
                    instanceFollowRedirects = false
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

    private fun conversationRow(conv: JSONObject, scope: String): View {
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
        val hasDraft = draftShelf.hasWork(scope, conv.optString("id"))
        info.addView(tv(if (hasDraft) "✎ Черновик" else if (typingNow) "печатает…" else preview.ifBlank { "Начните общение" }, 12f,
            if (hasDraft) pal.warn else if (typingNow) pal.accent else if (mineLast && lastStatus == "read") Color.rgb(100, 181, 246) else pal.muted).apply {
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
            if (activeConvId != conv.optString("id")) replyTo = null
            activeKumarAi = false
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
        if (activeConvId != conv.optString("id")) replyTo = null
        activeKumarAi = false
        activeConversation = conv
        activeConvId = conv.optString("id")
        lastMessageRenderSignature = ""
        lastMessageRenderConversation = ""
        lastMarkedReadId = ""
        olderMessagesLoading = false
        olderMessagesHasMore = false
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
        val nameLine = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        nameLine.addView(tv("", 15f, marketNameColor(conv.optJSONObject("peer")), true).apply {
            text = VerifiedBadge.name(ctx, name + marketBadge(peer).let { if (it.isNotBlank()) " $it" else "" }, peer?.optBoolean("verified") == true)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        lockButton = null
        if (conv.optString("type") == "dm") {
            val keyButton = tv("🔑", 15f, pal.text, true).apply {
                gravity = Gravity.CENTER
                contentDescription = "Показать публичные ключи шифрования для сверки"
                setPadding(dp(3), dp(3), dp(3), dp(3))
                setOnClickListener { showKeyVerification() }
                Glass.pressable(this)
            }
            nameLine.addView(keyButton, LinearLayout.LayoutParams(dp(30), dp(30)))

            lockButton = tv("🔒 …", 9f, pal.ok, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(4), dp(6), dp(4))
                background = round(pal.glass, 10, pal.hair)
                contentDescription = "Сквозное шифрование личного чата"
                setOnClickListener { showEncryptionInfo() }
                Glass.pressable(this)
            }
            nameLine.addView(lockButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)).apply {
                leftMargin = dp(3)
            })
        }
        info.addView(nameLine)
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
        val scroll = ScrollView(ctx).apply {
            isFillViewport = true
            addView(host)
        }
        messagesScroll = scroll
        val jump = tv("↓", 24f, pal.onAccent, true).apply {
            gravity = Gravity.CENTER
            contentDescription = "Перейти к последним сообщениям"
            background = accentGradient(24)
            elevation = dp(4).toFloat()
            visibility = View.GONE
            setOnClickListener { scroll.smoothScrollTo(0, host.height) }
        }
        fun updateJump() {
            jump.visibility = if (host.height - scroll.scrollY - scroll.height > dp(160)) View.VISIBLE else View.GONE
        }
        scroll.setOnScrollChangeListener { _, scrollY, _, _, _ ->
            updateJump()
            if (scrollY <= dp(72)) loadOlderMessages()
        }
        host.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateJump() }
        val messageArea = FrameLayout(ctx).apply {
            addView(KumarPull.wrap(scroll) { done -> loadMessages(silent = true, onLoaded = done) }, FrameLayout.LayoutParams(-1, -1))
            addView(jump, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = dp(14); bottomMargin = dp(12)
            })
        }
        root.addView(messageArea, LinearLayout.LayoutParams(-1, 0, 1f))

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
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.rgb(35, 13, 20), Color.rgb(15, 13, 19), Color.rgb(20, 12, 17))
            ).apply {
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.argb(105, 255, 46, 68))
            }
            visibility = View.GONE
        }
        val recordInfo = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val recordTitle = tv("●  00:00", 14f, Color.rgb(255, 70, 86), true)
        val recordHint = tv("", 9.5f, pal.muted).apply { visibility = View.GONE }
        recordingCaption = recordTitle
        recordingHint = recordHint
        recordInfo.addView(recordTitle)
        recordPanel.addView(recordInfo, LinearLayout.LayoutParams(0, -2, 1f))
        val wave = KumarWaveformView(ctx).apply { colors(pal.accent, pal.muted) }
        recordingWaveform = wave
        recordPanel.addView(wave, LinearLayout.LayoutParams(0, dp(30), 1f).apply {
            leftMargin = dp(7); rightMargin = dp(2)
        })
        val preview = View(ctx).apply { visibility = View.GONE }
        videoPreview = preview
        recordPanel.addView(preview, LinearLayout.LayoutParams(0, 0))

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
        recordPanel.addView(flip, LinearLayout.LayoutParams(dp(36), dp(36)).apply { leftMargin = dp(5) })
        flip.visibility = View.GONE
        val cancel = recordControl("×", "Отменить запись", Color.rgb(180, 34, 55)) {
            cancelActiveRecording()
        }
        recordingCancelButton = cancel
        recordPanel.addView(cancel, LinearLayout.LayoutParams(dp(36), dp(36)).apply { leftMargin = dp(5) })
        cancel.visibility = View.GONE
        val finish = recordControl("✓", "Завершить и отправить запись", Color.rgb(220, 30, 56)) {
            if (videoCaptureMode) finishLockedRecording()
            else activeConvId?.let { stopRecording(recordingActionButton ?: actionButton ?: View(ctx), true, it) }
        }
        recordingSendButton = finish
        recordPanel.addView(finish, LinearLayout.LayoutParams(dp(36), dp(36)).apply { leftMargin = dp(5) })
        finish.visibility = View.GONE
        val pause = recordControl("Ⅱ", "Приостановить запись", Color.rgb(47, 37, 47)) {
            if (videoCaptureMode) {
                circleCam?.let { cam ->
                    if (!circleReviewMode || !cam.paused) circleOverlay?.setPaused(cam.togglePause())
                }
            } else toggleVoiceRecordingPause()
        }
        recordingPauseButton = pause
        recordPanel.addView(pause, LinearLayout.LayoutParams(dp(36), dp(36)).apply { leftMargin = dp(5) })
        pause.visibility = View.GONE

        recordingPanel = recordPanel
        root.addView(recordPanel, LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = dp(8); rightMargin = dp(8); bottomMargin = dp(6)
        })

        val scope = draftScope()
        val draftCid = activeConvId.orEmpty()
        val recovery = tv("", 12f, pal.warn, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            visibility = View.GONE
            setOnClickListener {
                if (scope != draftScope() || draftCid != activeConvId) return@setOnClickListener
                val field = chatInput ?: return@setOnClickListener
                if (field.text.isNotBlank()) { toast("Сначала отправь или очисти текущий черновик."); return@setOnClickListener }
                draftShelf.recover(scope, draftCid)?.let { recovered ->
                    MessengerPersonalVault.changed()
                    field.setText(recovered)
                    field.setSelection(field.text.length)
                    toast("Текст восстановлен. Проверь историю перед повторной отправкой.")
                }
                refreshRecoveryButton()
            }
        }
        recoveryButton = recovery
        root.addView(recovery, LinearLayout.LayoutParams(-1, -2))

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
            isSaveEnabled = false
            setText(draftShelf.text(scope, draftCid))
            setSelection(text.length)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    if (scope != draftScope() || draftCid != activeConvId || chatInput !== this@apply) return
                    draftShelf.save(scope, draftCid, s?.toString().orEmpty())
                    MessengerPersonalVault.changed()
                    scheduleTyping()
                    refreshActionButton()
                }
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            })
        }
        chatInput = input
        chatInputScope = scope
        refreshRecoveryButton()
        composer.addView(flatIcon(R.drawable.ic_plus, "Прикрепить") { showAttachMenu() }, LinearLayout.LayoutParams(dp(42), dp(42)))
        composer.addView(flatIcon(R.drawable.ic_sticker, "Стикеры") { showMarketStickerPicker() },
            LinearLayout.LayoutParams(dp(38), dp(42)))
        composer.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(2) })
        val action = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            isClickable = true
            isFocusable = true
        }
        actionButton = action
        action.setOnClickListener {
            if (chatInput?.text?.toString()?.isNotBlank() == true) sendText()
        }
        action.setOnTouchListener { view, event ->
            if (chatInput?.text?.toString()?.isNotBlank() == true) return@setOnTouchListener false
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                    // Запись уже закреплена: нажатие отправляет её, а не переключает режим.
                    if (recordingLocked) {
                        finishLockedRecording()
                        pendingRecordingStart = null
                        recordingLongPressTriggered = false
                        return@setOnTouchListener true
                    }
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
                        recordingHint?.text = "Запись закреплена · отправить или удалить"
                        recordingSendButton?.visibility = View.VISIBLE
                        circleOverlay?.setLocked(true)
                    } else if (!recordingLocked && dx <= -dp(88)) {
                        recordingCancelled = true
                        recordingCaption?.text = "Отпусти, чтобы удалить запись"
                        recordingHint?.text = "Запись будет отменена"
                        circleOverlay?.showCancelHint()
                    }
                    true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    if (recordingLocked) {
                        recordingGestureActive = false
                        return@setOnTouchListener true
                    }
                    // Касание, которым отправили закреплённую запись, режим не переключает.
                    if (pendingRecordingStart == null && !recordingLongPressTriggered) return@setOnTouchListener true
                    pendingRecordingStart?.let { handler.removeCallbacks(it) }
                    pendingRecordingStart = null
                    if (!recordingLongPressTriggered) {
                        if (event.actionMasked == android.view.MotionEvent.ACTION_UP) {
                            videoCaptureMode = !videoCaptureMode
                            refreshActionButton()
                        }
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
        composer.addView(action, LinearLayout.LayoutParams(dp(54), dp(54)).apply { leftMargin = dp(8) })
        refreshActionButton()
        root.addView(composer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(8); rightMargin = dp(8); bottomMargin = dp(8)
        })
        renderMessages()
    }

    private fun closeConversation() {
        MessengerPersonalVault.flush()
        if (circleCam != null) cancelActiveRecording()
        introGreetingGeneration++
        stopIntroGreeting()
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
        val scope = draftScope()
        apiRequest(JSONObject().put("view", true).put("section", "messages")
            .put("conv_id", cid).put("around_id", messageId).put("limit", 60)) { data, error ->
            if (cid != activeConvId || scope != draftScope()) return@apiRequest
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
            append("|voice:").append(playingVoiceId.orEmpty())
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
                "file" -> (msg.optString("text").takeIf { it.startsWith("↪ Переслано от ") }?.plus("\n") ?: "") +
                    "📎 " + (msg.optJSONObject("media")?.optString("name") ?: "Файл")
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
        val cid = activeConvId ?: return
        val scope = draftScope()
        if (scope != chatInputScope) {
            input.setText("")
            toast("Аккаунт изменился. Открой чат заново.")
            return
        }
        input.setText("")
        MessengerPersonalVault.flush()
        refreshActionButton()
        sendPayload("text", text, null, expectedConvId = cid) { error ->
            if (error == null || scope != draftScope()) return@sendPayload
            draftShelf.fail(scope, cid, text)
            MessengerPersonalVault.changed()
            MessengerPersonalVault.flush()
            if (activeConvId == cid && chatInputScope == scope) {
                val current = chatInput
                if (current != null && current.text.isBlank()) {
                    current.setText(draftShelf.text(scope, cid).ifBlank { text })
                    current.setSelection(current.text.length)
                }
                refreshRecoveryButton()
                refreshActionButton()
            } else if (activeConvId == null) renderList()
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
        if (chatInput?.text.isNullOrBlank()) return
        val scope = draftScope()
        val task = Runnable {
            if (activeConvId == cid && scope == draftScope() && !chatInput?.text.isNullOrBlank())
                apiRequest(JSONObject().put("action", "typing").put("conv_id", cid)) { _, _ -> }
        }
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
            val authenticatedUserId = data?.optLong("self_id", 0L) ?: 0L
            if (authenticatedUserId != 0L) {
                runCatching { E2ee.bindServerAccount(ctx, authenticatedUserId) }
                    .onSuccess { syncE2eeAccountScope() }
                    .onFailure { toast("Не удалось привязать локальное хранилище к аккаунту: ${it.message}") }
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
     * Background mirror: sync one recent page for the eight most recent chats.
     * Older history is fetched only while the user scrolls inside a conversation.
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
            // Warm only the most recent chats. Older conversations are cached on demand,
            // avoiding a burst of history downloads and unbounded local storage.
            if (queue.size >= 8) break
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
                        // Cache only the newest page during background warmup.
                        // Older pages are fetched when the user actually scrolls upward.
                        if (page.length() == 0 || data?.optBoolean("has_more") != true) {
                            MessengerLocalCache.markHistoryComplete(ctx, accountKey, cid)
                        }
                        chatPreloadInFlight.remove(cid)
                        handler.postDelayed({ nextConversation() }, 350L)
                    }
                }
            }
        }
        nextConversation()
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

    /** Avoid a blank short viewport by filling it with older pages, without loading the full archive. */
    private fun fillShortHistoryViewport() {
        val scroll = messagesScroll ?: return
        val host = messagesHost ?: return
        scroll.post {
            if (activeConvId != null && scroll.scrollY <= dp(72) &&
                host.height <= scroll.height + dp(24) && olderMessagesHasMore
            ) loadOlderMessages()
        }
    }

    /** Load one older page only when the user reaches the top of the chat. */
    private fun loadOlderMessages() {
        val cid = activeConvId ?: return
        if (!olderMessagesHasMore || olderMessagesLoading || messages.length() == 0) return
        val beforeId = messages.optJSONObject(0)?.optString("id").orEmpty()
        if (beforeId.isBlank()) return
        val scroll = messagesScroll ?: return
        val host = messagesHost ?: return
        olderMessagesLoading = true
        val previousHeight = host.height
        val previousScrollY = scroll.scrollY
        apiRequest(JSONObject().put("view", true).put("section", "messages")
            .put("conv_id", cid).put("before_id", beforeId).put("limit", 60)) { data, error ->
            olderMessagesLoading = false
            if (cid != activeConvId || error != null) return@apiRequest
            val page = data?.optJSONArray("messages") ?: JSONArray()
            val nextCursor = page.optJSONObject(0)?.optString("id").orEmpty()
            if (page.length() == 0 || nextCursor.isBlank() || nextCursor == beforeId) {
                olderMessagesHasMore = false
                MessengerLocalCache.markHistoryComplete(ctx, MessengerLocalCache.accountKey(ctx), cid)
                return@apiRequest
            }
            olderMessagesHasMore = data?.optBoolean("has_more") == true
            messages = mergeMessageArrays(page, messages)
            io.execute { MessengerLocalCache.merge(ctx, MessengerLocalCache.accountKey(ctx), cid, page) }
            lastMessageRenderSignature = ""
            renderMessages()
            scroll.post {
                val delta = (host.height - previousHeight).coerceAtLeast(0)
                scroll.scrollTo(0, previousScrollY + delta)
                fillShortHistoryViewport()
            }
        }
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
                olderMessagesHasMore = data?.optBoolean("has_more") == true
                if (!olderMessagesHasMore) {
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
        if (accountKey.isBlank()) { apiRequest(body, callback = callback); return }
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
                    instanceFollowRedirects = false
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
                val cacheAccountKey = MessengerLocalCache.accountKey(ctx)
                if (cacheAccountKey.isNotBlank()) {
                    MessengerDataCache.keyFor(body)?.let { cacheKey ->
                        try { MessengerDataCache.put(ctx, cacheAccountKey, cacheKey, json) } catch (_: Exception) { }
                    }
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
                if (!base.startsWith("https://", ignoreCase = true)) throw IllegalStateException("Для звонков требуется HTTPS.")
                connection = (URL("$base/jarvis/messenger/call").openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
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

    private fun createCallMedia(
        servers: JSONArray?,
        video: Boolean,
        selfUid: Int = 0,
        joinedRoster: List<Int> = emptyList(),
        groupCall: Boolean = false
    ) {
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
                    onHangup = { finishCall(true) }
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
        if (session == null) {
            // Signalling can arrive before the media engine is ready. Keep this
            // bounded so a malformed peer cannot grow memory without limit.
            if (pendingSignals.size >= 128) pendingSignals.removeAt(0)
            pendingSignals.add(kind to data)
            return
        }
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
                        if (activeCallId == null || callSession !== session) return@post
                        if (!ok) {
                            toast("Не удалось применить описание WebRTC ($kind).")
                            return@post
                        }
                        remoteSdpReady = true
                        pendingIce.toList().forEach(session::addRemoteIce)
                        pendingIce.clear()
                        if (kind == "offer") {
                            session.createAnswer { answer ->
                                if (answer != null) sendCallSignal("answer",
                                    JSONObject().put("sdp", answer.description)
                                        .put("type", answer.type.canonicalForm()))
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
                if (!base.startsWith("https://", ignoreCase = true)) throw IllegalStateException("Для realtime требуется HTTPS.")
                connection = (URL("$base/jarvis/messenger/ws-ticket").openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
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
                val wsBase = base.replaceFirst(Regex("^https://", RegexOption.IGNORE_CASE), "wss://")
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
                // Realtime delivers updates while connected; poll only as a fallback.
                if (socket == null) loadCurrentScreen()
                handler.postDelayed(this, if (socket == null) 15_000L else 60_000L)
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
        val prefs = MessengerPrefs.p(ctx)
        val page = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
            isClickable = true
        }
        fun close() { removeView(page) }
        fun reopen() { removeView(page); showSettings() }
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(10), dp(12), dp(10))
            background = round(pal.panel, 0)
            elevation = dp(4).toFloat()
        }
        header.addView(flatIcon(R.drawable.ic_back, "Назад") { close() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        header.addView(tv("Настройки мессенджера", 17f, pal.text, true), LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
        page.addView(header, LinearLayout.LayoutParams(-1, -2))
        val content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(32)) }
        val scroll = ScrollView(ctx).apply { isFillViewport = true; addView(content) }
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        fun section(name: String) {
            content.addView(tv(name.uppercase(), 11f, pal.accent, true).apply { setPadding(dp(4), dp(18), 0, dp(8)) })
        }
        fun row(name: String, value: String, action: () -> Unit) {
            val item = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(14), dp(14), dp(14))
                background = round(pal.panel, 16, pal.hair)
                isClickable = true
                isFocusable = true
                setOnClickListener { action() }
            }
            item.addView(tv(name, 14f, pal.text, true), LinearLayout.LayoutParams(0, -2, 1f))
            item.addView(tv(value, 12f, pal.accent, true))
            content.addView(item, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        fun choose(title: String, options: Array<String>, onPick: (Int) -> Unit) {
            dialog().setTitle(title).setItems(options) { _, i -> onPick(i) }.setNegativeButton("Отмена", null).show()
        }
        fun onOff(value: Boolean) = if (value) "ВКЛ" else "ВЫКЛ"
        val themes = arrayOf("Как в системе", "Тёмная", "Светлая")
        val themeKeys = arrayOf("system", "dark", "light")
        val schemes = arrayOf("Blood Red", "Ocean", "Violet", "Emerald")
        val schemeKeys = arrayOf("blood", "ocean", "violet", "emerald")
        val wallpapers = arrayOf("Стандартные обои", "Чёрный графит", "Красный градиент", "Фиолетовый космос")
        val sizes = arrayOf("Мелкий", "Обычный", "Крупный")

        section("Внешний вид")
        row("Тема приложения", themes[themeKeys.indexOf(MessengerPrefs.theme(ctx)).coerceAtLeast(0)]) {
            choose("Тема приложения", themes) { i -> prefs.edit().putString("theme", themeKeys[i]).apply(); close(); rebuild() }
        }
        row("Цветовая схема", schemes[schemeKeys.indexOf(prefs.getString("scheme", "blood")).coerceAtLeast(0)]) {
            choose("Цветовая схема", schemes) { i -> prefs.edit().putString("scheme", schemeKeys[i]).apply(); close(); rebuild() }
        }
        row("Обои чатов", wallpapers[prefs.getInt("chat_wallpaper", 0).coerceIn(0, 3)]) {
            choose("Обои чатов", wallpapers) { i -> prefs.edit().putInt("chat_wallpaper", i).apply(); close(); rebuild() }
        }
        row("Размер текста", sizes[when { MessengerPrefs.textScale(ctx) < 0.95f -> 0; MessengerPrefs.textScale(ctx) > 1.05f -> 2; else -> 1 }]) {
            choose("Размер текста", sizes) { i ->
                prefs.edit().putFloat("text_scale", floatArrayOf(0.9f, 1f, 1.15f)[i]).apply(); close(); rebuild()
            }
        }
        row("Новогоднее оформление", onOff(prefs.getBoolean("christmas_theme", true))) {
            val enabled = !prefs.getBoolean("christmas_theme", true)
            prefs.edit().putBoolean("christmas_theme", enabled).apply()
            onFestiveThemeChanged?.invoke(enabled)
            toast(if (enabled) "Новогоднее оформление включено." else "Новогоднее оформление выключено.")
            close(); rebuild()
        }

        section("Личные данные")
        draftScope()
        row("Черновики и закладки", MessengerPersonalVault.status()) {
            dialog().setTitle("Личное хранилище")
                .setMessage("Черновики и ссылки на закладки хранятся только в этом телефоне, шифруются ключом Android Keystore и не синхронизируются с сервером.")
                .setNegativeButton("Закрыть", null).show()
        }
        row("Мои закладки", "Открыть") { close(); showPersonalMarks() }
        row("Очистить черновики и закладки", "Только здесь") {
            val scope = draftScope()
            if (scope.isBlank()) return@row
            dialog().setTitle("Очистить личное хранилище?")
                .setMessage("Будут удалены только локальные черновики и закладки этого аккаунта. Переписки и данные сервера не изменятся.")
                .setNegativeButton("Отмена", null).setPositiveButton("Очистить") { _, _ ->
                    if (scope == draftScope()) {
                        if (MessengerPersonalVault.clear()) {
                            chatInput?.setText("")
                            refreshRecoveryButton()
                            renderList()
                            toast("Личные черновики и закладки очищены.")
                        } else toast("Личное хранилище недоступно.")
                        reopen()
                    }
                }.show()
        }

        section("Профиль и музыка")
        row("Анимированный аватар", onOff(prefs.getBoolean("animated_avatar", true))) {
            val enabled = !prefs.getBoolean("animated_avatar", true)
            prefs.edit().putBoolean("animated_avatar", enabled).apply()
            reopen()
        }
        row("Моё музыкальное приветствие", onOff(prefs.getBoolean("profile_intro_enabled", true))) {
            val enabled = !prefs.getBoolean("profile_intro_enabled", true)
            prefs.edit().putBoolean("profile_intro_enabled", enabled).apply()
            apiRequest(JSONObject().put("action", "profile_music_update").put("enabled", enabled)) { _, err ->
                toast(err ?: if (enabled) "Музыкальное приветствие включено." else "Музыкальное приветствие выключено.")
            }
            reopen()
        }
        row("Приветствия собеседников", onOff(prefs.getBoolean("play_profile_greetings", true))) {
            val enabled = !prefs.getBoolean("play_profile_greetings", true)
            prefs.edit().putBoolean("play_profile_greetings", enabled).apply()
            if (!enabled) {
                introFadeRunnable?.let { handler.removeCallbacks(it) }
                try { introPlayer?.stop() } catch (_: Exception) {}
                try { introPlayer?.release() } catch (_: Exception) {}
                introPlayer = null
            }
            reopen()
        }
        row("Kumar Music", "Комнаты") { close(); showMusicRoomInfo() }

        section("Диагностика")
        row("Проверить сервер", "Тест") { close(); checkServer() }
        row("О приложении", "Build ${Updater.currentBuild(ctx)}") {
            dialog().setTitle("Kumar Messenger").setMessage(
                "Jarviss build " + Updater.currentBuild(ctx) + ".\nПрофиль с QR-кодом, локальная персонализация, чаты и звонки."
            ).setPositiveButton("OK", null).show()
        }
        addView(page, FrameLayout.LayoutParams(-1, -1))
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
    private var activeCircleVideo: android.widget.VideoView? = null
    private var voiceWaveform: KumarWaveformView? = null
    private var recorder: MediaRecorder? = null
    private var recordFile: java.io.File? = null
    private var recordStartedAt = 0L
    private var recordingElapsedMs = 0L
    private var recordingPaused = false
    private var recordingReviewMode = false
    private var circleReviewMode = false
    private val recordingMeterTask = object : Runnable {
        override fun run() {
            val active = recorder ?: return
            val elapsed = recordingElapsedMs + if (recordingPaused) 0L else
                (android.os.SystemClock.elapsedRealtime() - recordStartedAt).coerceAtLeast(0L)
            recordingCaption?.text = "●  %02d:%02d".format(elapsed / 60_000L, (elapsed / 1000L) % 60L)
            if (!recordingPaused) {
                val level = runCatching { active.maxAmplitude.toFloat() / 32767f }.getOrDefault(0f)
                recordingWaveform?.setAmplitude(level)
                if (elapsed >= 60_000L) {
                    try {
                        active.pause()
                        recordingElapsedMs = 60_000L
                        recordingPaused = true
                        recordingReviewMode = true
                        recordingLocked = true
                        recordingGestureActive = false
                        recordingCaption?.text = "●  01:00"
                        recordingHint?.text = "Лимит записи · отправить или удалить"
                        recordingPauseButton?.visibility = View.GONE
                        recordingSendButton?.visibility = View.VISIBLE
                        recordingCancelButton?.visibility = View.VISIBLE
                        recordingWaveform?.setAmplitude(0f)
                        refreshActionButton()
                        toast("Запись приостановлена. Отправь её или удали.")
                    } catch (_: RuntimeException) {
                        activeConvId?.let { stopRecording(recordingActionButton ?: actionButton ?: View(ctx), false, it) }
                        toast("Не удалось приостановить запись по лимиту.")
                        return
                    }
                }
            }
            if (!recordingPaused) handler.postDelayed(this, 90L)
        }
    }
    private val voicePlaybackTicker = object : Runnable {
        override fun run() {
            val player = voicePlayer ?: return
            val duration = player.duration
            if (duration > 0) voiceWaveform?.setProgress(player.currentPosition.toFloat() / duration.toFloat())
            if (runCatching { player.isPlaying }.getOrDefault(false)) handler.postDelayed(this, 75L)
        }
    }

    /** Round video-note preview with a real frame thumbnail and a clear play affordance. */
    private fun videoNoteBubble(id: String, media: JSONObject, mine: Boolean): View {
        val seconds = media.optInt("duration").coerceAtLeast(0)
        val total = "%d:%02d".format(seconds / 60, seconds % 60)
        val size = (resources.displayMetrics.widthPixels * 0.5f).toInt().coerceIn(dp(150), dp(200))
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(4), 0, dp(4))
        }
        val frame = FrameLayout(ctx).apply {
            clipToOutline = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(20, 12, 18))
                setStroke(dp(3), if (mine) Color.WHITE else pal.accent)
            }
            contentDescription = "Видеокружок, длительность $total"
        }
        val video = android.widget.VideoView(ctx)
        frame.addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        val badge = TextView(ctx).apply {
            text = "▶"
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.argb(150, 0, 0, 0)) }
        }
        frame.addView(badge, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))
        val seek = android.widget.SeekBar(ctx).apply {
            max = seconds * 1000
            progressTintList = android.content.res.ColorStateList.valueOf(pal.accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(pal.accent)
        }
        val timer = tv("0:00 / $total", 10.5f, pal.muted, true).apply { gravity = Gravity.CENTER }
        var prepared = false
        val tick = object : Runnable {
            override fun run() {
                if (!prepared) return
                seek.progress = video.currentPosition
                timer.text = "%d:%02d / %s".format(video.currentPosition / 60000, (video.currentPosition / 1000) % 60, total)
                if (video.isPlaying) handler.postDelayed(this, 250)
            }
        }
        fun showPlaying(playing: Boolean) {
            badge.text = if (playing) "❚❚" else "▶"
            badge.alpha = if (playing) 0.25f else 1f
        }
        fun stopCircle() {
            handler.removeCallbacks(tick)
            if (activeCircleVideo === video) activeCircleVideo = null
            try { video.stopPlayback() } catch (_: Exception) {}
            showPlaying(false)
        }
        seek.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: android.widget.SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser && prepared) video.seekTo(progress)
            }
            override fun onStartTrackingTouch(bar: android.widget.SeekBar) {}
            override fun onStopTrackingTouch(bar: android.widget.SeekBar) {}
        })
        frame.setOnClickListener {
            if (prepared) {
                if (video.isPlaying) {
                    video.pause(); handler.removeCallbacks(tick); showPlaying(false)
                } else {
                    activeCircleVideo?.takeIf { it !== video }?.let { try { it.pause() } catch (_: Exception) {} }
                    activeCircleVideo = video
                    video.start(); showPlaying(true); handler.post(tick)
                }
                return@setOnClickListener
            }
            val file = java.io.File(ctx.cacheDir, "chat_video_$id.mp4")
            val encoded = media.optString("data")
            if (!file.exists() && encoded.isBlank()) { toast("Видео недоступно."); return@setOnClickListener }
            io.execute {
                val ready = try {
                    if (!file.exists()) {
                        val bytes = Base64.decode(encoded, Base64.DEFAULT)
                        if (bytes.isEmpty() || bytes.size > 450_000) throw IllegalStateException("Invalid video")
                        file.writeBytes(bytes)
                    }
                    true
                } catch (_: Exception) { false }
                handler.post {
                    if (!ready) { toast("Не удалось открыть кружок."); return@post }
                    if (!frame.isAttachedToWindow) return@post
                    video.setVideoPath(file.absolutePath)
                    video.setOnPreparedListener { player ->
                        prepared = true
                        seek.max = player.duration.coerceAtLeast(1)
                        activeCircleVideo?.takeIf { it !== video }?.let { try { it.pause() } catch (_: Exception) {} }
                        activeCircleVideo = video
                        player.start()
                        showPlaying(true)
                        handler.post(tick)
                    }
                    video.setOnCompletionListener {
                        handler.removeCallbacks(tick)
                        seek.progress = 0
                        timer.text = "0:00 / $total"
                        showPlaying(false)
                        it.seekTo(0)
                    }
                    video.setOnErrorListener { _, _, _ -> toast("Этот формат кружка не поддерживается."); stopCircle(); true }
                }
            }
        }
        frame.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) { stopCircle() }
        })
        column.addView(frame, LinearLayout.LayoutParams(size, size).apply { gravity = Gravity.CENTER_HORIZONTAL })
        column.addView(seek, LinearLayout.LayoutParams(size, -2).apply { topMargin = dp(6) })
        column.addView(timer, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(2) })
        return column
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
            "voice" -> return voiceCardView(id, media = msg.optJSONObject("media") ?: return null, mine = mine)
        }
        return null
    }

    private fun toggleVoice(id: String, base64: String) {
        val wasPlaying = playingVoiceId == id
        handler.removeCallbacks(voicePlaybackTicker)
        voicePlayer?.let { try { it.stop() } catch (_: Exception) {}; it.release() }
        voicePlayer = null
        playingVoiceId = null
        voiceWaveform = null
        if (wasPlaying) { renderMessages(); return }
        try {
            val file = java.io.File(ctx.cacheDir, "voice_" + id + ".m4a")
            if (!file.exists()) file.writeBytes(Base64.decode(base64, Base64.DEFAULT))
            voicePlayer = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    playingVoiceId = null
                    voiceWaveform?.setProgress(0f)
                    voiceWaveform = null
                    release()
                    voicePlayer = null
                    handler.removeCallbacks(voicePlaybackTicker)
                    renderMessages()
                }
                setOnErrorListener { player, _, _ ->
                    playingVoiceId = null
                    voiceWaveform?.setProgress(0f)
                    voiceWaveform = null
                    player.release()
                    voicePlayer = null
                    handler.removeCallbacks(voicePlaybackTicker)
                    renderMessages()
                    toast("Не удалось воспроизвести голосовое.")
                    true
                }
                prepare()
                start()
            }
            playingVoiceId = id
            renderMessages()
            handler.post(voicePlaybackTicker)
        } catch (_: Exception) {
            voicePlayer?.let { runCatching { it.release() } }
            voicePlayer = null
            playingVoiceId = null
            voiceWaveform = null
            handler.removeCallbacks(voicePlaybackTicker)
            renderMessages()
            toast("Не удалось воспроизвести голосовое.")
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
        // Media preparation is asynchronous. Never let a picker/recorder started in one
        // conversation silently send its result into whichever chat happens to be open later.
        sendPayload(type, "", media, expectedConvId = cid) { }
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

    private fun voiceCardView(id: String, media: JSONObject, mine: Boolean): View {
        val secs = media.optInt("duration").coerceAtLeast(0)
        val label = "%d:%02d".format(secs / 60, secs % 60)
        val playing = playingVoiceId == id
        val accent = if (mine) pal.onAccent else pal.accent
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(12), dp(8))
            background = round(if (mine) Color.argb(40, 255, 255, 255) else pal.glass, 18)
            contentDescription = "Голосовое сообщение, длительность $label"
        }
        val play = TextView(ctx).apply {
            text = if (playing) "❚❚" else "▶"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(if (mine) pal.accent else pal.onAccent)
            background = round(accent, 22)
            contentDescription = if (playing) "Пауза" else "Воспроизвести"
            setOnClickListener { toggleVoice(id, media.optString("data")) }
        }
        card.addView(play, LinearLayout.LayoutParams(dp(44), dp(44)))
        val wave = KumarWaveformView(ctx).apply {
            colors(accent, if (mine) Color.argb(110, 255, 255, 255) else pal.muted)
            if (playing) voiceWaveform = this
        }
        card.addView(wave, LinearLayout.LayoutParams(0, dp(32), 1f).apply { leftMargin = dp(10); rightMargin = dp(10) })
        card.addView(tv(label, 11f, if (mine) pal.onAccent else pal.muted, true))
        return card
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
            val player = android.widget.VideoView(ctx).apply {
                setVideoPath(file.absolutePath)
                layoutParams = LinearLayout.LayoutParams(-1, dp(250))
            }
            val dlg = GlassDialog.Builder(ctx).setTitle(media.optString("name").ifBlank { "Видео из чата" })
                .setView(player).setNegativeButton("Закрыть").create()
            dlg.setOnDismissListener { try { player.stopPlayback() } catch (_: Exception) {} }
            dlg.show()
            player.setOnPreparedListener { it.start() }
            player.setOnErrorListener { _, _, _ -> toast("Этот видеоформат не поддерживается."); true }
        } catch (_: Exception) { toast("Не удалось открыть видео.") }
    }

    /** A voice note starts on press; release sends unless recording has been locked or paused. */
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
        return try {
            val file = java.io.File(ctx.cacheDir, "rec_" + System.currentTimeMillis() + ".m4a")
            recorder = MediaRecorder().apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(32000)
                setAudioSamplingRate(24000)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            recordFile = file
            recordStartedAt = android.os.SystemClock.elapsedRealtime()
            recordingElapsedMs = 0L
            recordingPaused = false
            recordingReviewMode = false
            recordingCancelled = false
            recordingPanel?.visibility = View.VISIBLE
            animateRecordPanelIn()
            recordingLocked = false
            recordingCancelButton?.visibility = View.VISIBLE
            recordingSendButton?.visibility = View.GONE
            recordingPauseButton?.visibility = View.VISIBLE
            recordingPauseButton?.text = "Ⅱ"
            recordingFlipButton?.visibility = View.GONE
            recordingHint?.text = "Вверх — закрепить · влево — удалить"
            recordingCaption?.text = "●  00:00"
            recordingWaveform?.setAmplitude(0f)
            chatInput?.isEnabled = false
            handler.removeCallbacks(recordingMeterTask)
            handler.post(recordingMeterTask)
            refreshActionButton()
            true
        } catch (_: Exception) {
            handler.removeCallbacks(recordingMeterTask)
            recorder?.release()
            recorder = null
            recordFile?.delete()
            recordFile = null
            recordingPanel?.visibility = View.GONE
            recordingPauseButton?.visibility = View.GONE
            chatInput?.isEnabled = true
            toast("Не удалось начать запись.")
            false
        }
    }

    private fun toggleVoiceRecordingPause() {
        val active = recorder ?: return
        try {
            if (recordingPaused) {
                if (recordingReviewMode) return
                active.resume()
                recordingPaused = false
                recordStartedAt = android.os.SystemClock.elapsedRealtime()
                recordingPauseButton?.text = "Ⅱ"
                recordingPauseButton?.contentDescription = "Приостановить запись"
                recordingHint?.text = if (recordingLocked) "Запись закреплена · можно отправить или удалить"
                    else "Вверх — закрепить · влево — удалить"
                handler.removeCallbacks(recordingMeterTask)
                handler.post(recordingMeterTask)
                refreshActionButton()
            } else {
                recordingElapsedMs += (android.os.SystemClock.elapsedRealtime() - recordStartedAt).coerceAtLeast(0L)
                active.pause()
                recordingPaused = true
                recordingLocked = true
                recordingPauseButton?.text = "▶"
                recordingPauseButton?.contentDescription = "Продолжить запись"
                recordingSendButton?.visibility = View.VISIBLE
                recordingHint?.text = "На паузе · отправить или удалить"
                recordingWaveform?.setAmplitude(0f)
                handler.removeCallbacks(recordingMeterTask)
                recordingMeterTask.run()
                refreshActionButton()
            }
        } catch (_: RuntimeException) {
            toast("Не удалось изменить состояние записи.")
        }
    }

    private val circleTick = object : Runnable {
        override fun run() {
            val cam = circleCam ?: return
            val now = android.os.SystemClock.elapsedRealtime()
            if (!cam.paused) circleElapsed += now - circleTickAt
            circleTickAt = now
            circleOverlay?.setTime(circleElapsed, 15_000L)
            if (circleElapsed >= 15_000L) {
                if (!cam.paused) {
                    circleOverlay?.setPaused(cam.togglePause())
                }
                circleReviewMode = true
                recordingLocked = true
                circleOverlay?.setReview(true)
                refreshActionButton()
                toast("Кружок приостановлен. Отправь его или удали.")
                return
            }
            handler.postDelayed(this, 50L)
        }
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
        if (circleStopping) return false
        circleCam?.release()
        videoPendingCid = cid
        videoStartedAt = System.currentTimeMillis()
        circleSeconds = 0
        recordingLocked = false
        circleReviewMode = false
        circleElapsed = 0L
        chatInput?.isEnabled = false

        val cam = KumarCircleCamera(
            ctx,
            onDone = { parts, send -> handler.post { onCircleDone(parts, send, cid) } },
            onError = { message -> handler.post { abortCircle(message) } },
        )
        circleCam = cam
        showCircleOverlay(cam)
        refreshActionButton()
        cam.open {
            handler.post {
                if (circleCam !== cam || circleStopping) return@post
                cam.begin()
                circleTickAt = android.os.SystemClock.elapsedRealtime()
                handler.removeCallbacks(circleTick)
                handler.post(circleTick)
            }
        }
        return true
    }

    private fun showCircleOverlay(cam: KumarCircleCamera) {
        hideCircleOverlay()
        val overlay = KumarCircleRecorderView(
            ctx, cam.detachPreview(), pal.accent,
            onFlip = { switchVideoCircleCamera() },
            onFlash = {
                val on = cam.toggleTorch()
                circleOverlay?.setFlash(on)
                circleOverlay?.setBackgroundColor(if (on && cam.front) Color.argb(245, 255, 244, 225) else Color.argb(238, 15, 8, 14))
            },
            onPause = {
                circleOverlay?.setPaused(cam.togglePause())
                refreshActionButton()
            },
            onCancel = { cancelActiveRecording() },
            onSend = {
                recordingLocked = false
                recordingGestureActive = false
                finishVideoCircleRecording(true, videoPendingCid)
            },
        )
        addView(overlay, FrameLayout.LayoutParams(-1, -1))
        circleOverlay = overlay
    }

    private fun hideCircleOverlay() {
        circleOverlay?.let { removeView(it) }
        circleOverlay = null
    }

    private fun resetVideoRecordingUi() {
        handler.removeCallbacks(circleTick)
        hideCircleOverlay()
        recordingPanel?.visibility = View.GONE
        recordingWaveform?.visibility = View.VISIBLE
        recordingCancelButton?.visibility = View.GONE
        recordingSendButton?.visibility = View.GONE
        recordingPauseButton?.visibility = View.GONE
        recordingFlipButton?.visibility = View.GONE
        recordingLocked = false
        circleReviewMode = false
        recordingCaption?.text = "●  00:00"
        recordingHint?.text = "Вверх — закрепить · влево — удалить"
        chatInput?.isEnabled = true
        refreshActionButton()
    }

    private fun switchVideoCircleCamera() {
        val cam = circleCam ?: return
        cam.flip()
        circleOverlay?.setPaused(false)
        circleOverlay?.setBackgroundColor(Color.argb(238, 15, 8, 14))
    }

    private fun abortCircle(message: String) {
        toast(message)
        circleCam?.release()
        circleCam = null
        circleStopping = false
        resetVideoRecordingUi()
    }

    private fun finishVideoCircleRecording(send: Boolean, cid: String) {
        val cam = circleCam ?: return
        if (circleStopping) return
        circleStopping = true
        circleSeconds = (circleElapsed / 1000L).toInt()
        resetVideoRecordingUi()
        cam.stop(send && circleSeconds >= 1)
        if (send && circleSeconds < 1) toast("Запиши хотя бы секунду.")
    }

    private fun onCircleDone(parts: List<java.io.File>, send: Boolean, cid: String) {
        circleCam?.release()
        circleCam = null
        circleStopping = false
        refreshActionButton()
        if (!send || parts.isEmpty() || circleSeconds < 1) {
            parts.forEach { it.delete() }
            if (send) toast("Удерживай кнопку хотя бы секунду, чтобы записать видеокружок.")
            return
        }
        combineVideoSegments(parts, cid, circleSeconds)
    }

    private fun combineVideoSegments(parts: List<java.io.File>, cid: String, seconds: Int, attempt: Int = 0) {
        val (side, videoBitrate) = listOf(384 to 170_000, 320 to 110_000, 240 to 70_000)[attempt]
        val output = java.io.File(ctx.cacheDir, "video_note_merged_" + System.nanoTime() + ".mp4")
        fun fail(message: String) {
            output.delete()
            parts.forEach { it.delete() }
            toast(message)
        }
        fun retryOrFail(message: String) {
            output.delete()
            if (attempt < 2) handler.post { combineVideoSegments(parts, cid, seconds, attempt + 1) }
            else fail(message)
        }
        try {
            val crop = Presentation.createForWidthAndHeight(side, side, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
            val items = parts.map { file ->
                // Смена частоты заставляет перекодировать звук, иначе он копируется как есть и съедает лимит.
                val audio = androidx.media3.common.audio.SonicAudioProcessor().apply { setOutputSampleRateHz(22_050) }
                EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(file)))
                    .setEffects(Effects(listOf(audio), listOf(crop)))
                    .build()
            }
            val sequenceBuilder = EditedMediaItemSequence.Builder(items.first())
            for (index in 1 until items.size) sequenceBuilder.addItem(items[index])
            val encoderFactory = DefaultEncoderFactory.Builder(ctx)
                .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(videoBitrate).build())
                .setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(32_000).build())
                .build()
            val transformer = Transformer.Builder(ctx)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(encoderFactory)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        val bytes = runCatching { output.readBytes() }.getOrDefault(ByteArray(0))
                        if (bytes.isEmpty() || bytes.size > 450_000) {
                            retryOrFail("Не получилось сжать кружок: ${bytes.size / 1024} КБ.")
                            return
                        }
                        output.delete()
                        parts.forEach { it.delete() }
                        sendMedia(cid, "file", "video/mp4", bytes, seconds, "video_note")
                    }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        retryOrFail("Не удалось подготовить кружок: " + exportException.errorCodeName)
                    }
                })
                .build()
            transformer.start(Composition.Builder(sequenceBuilder.build()).build(), output.absolutePath)
            if (attempt == 0) toast("Отправляю кружок…")
        } catch (e: Exception) {
            fail("Не удалось подготовить кружок: " + (e.message ?: "ошибка"))
        }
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
        val elapsed = recordingElapsedMs + if (recordingPaused) 0L else
            (android.os.SystemClock.elapsedRealtime() - recordStartedAt).coerceAtLeast(0L)
        val seconds = (elapsed / 1000L).toInt()
        var ok = true
        try { r.stop() } catch (_: Exception) { ok = false }
        r.release()
        recordingPanel?.visibility = View.GONE
        recordingWaveform?.setAmplitude(0f)
        recordingCancelButton?.visibility = View.GONE
        recordingSendButton?.visibility = View.GONE
        recordingPauseButton?.visibility = View.GONE
        recordingFlipButton?.visibility = View.GONE
        recordingLocked = false
        recordingPaused = false
        recordingReviewMode = false
        recordingElapsedMs = 0L
        recordingCaption?.text = "●  00:00"
        recordingHint?.text = "Вверх — закрепить · влево — удалить"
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
        val button = lockButton ?: return
        val (label, color, description) = when {
            peerKeyState == E2ee.Pin.CHANGED ->
                Triple("🔒 CHECK", pal.warn, "Ключ собеседника изменился. Требуется сверка.")
            keyBootstrapPending || !myKeyPublished || !e2eeReady || peerKey.isBlank() ->
                Triple("🔒 …", pal.muted, "Подготавливается сквозное шифрование.")
            encryptionActive() ->
                Triple("🔒 ON", pal.ok, "Сквозное шифрование включено.")
            else ->
                Triple("🔒 WAIT", pal.warn, "Шифрование ожидает проверки ключей.")
        }
        button.text = label
        button.setTextColor(color)
        button.contentDescription = description
        button.background = round(pal.glass, 10, pal.hair)
    }

    /** Reset transient E2EE state when the authenticated account changes. */
    private fun syncE2eeAccountScope() {
        val scope = E2ee.accountScope(ctx)
        if (scope == "pending" || scope == e2eeOwnerScope) return
        e2eeOwnerScope = scope
        val draftAccount = draftScope()
        if (chatInputScope != draftAccount) chatInput?.setText("")
        e2eeIdentityGeneration++
        myKeyPublished = false
        keyBootstrapPending = false
        keyPublishInFlight = false
        val staleWaiters = keyPublishWaiters.toList()
        keyPublishWaiters.clear()
        staleWaiters.forEach { it(false) }
        peerKey = ""
        peerKeyState = E2ee.Pin.NEW
        e2eeReady = false
        decrypted.clear()
        decrypting.clear()
        updateLockIcon()
    }

    /** Publish the account public key before allowing encrypted direct messages. */
    fun ensureKeyPublished() {
        if (!isDm() || myKeyPublished || keyBootstrapPending) return
        publishLocalE2eeKey()
    }

    private fun completeKeyPublication(success: Boolean) {
        keyPublishInFlight = false
        keyBootstrapPending = false
        myKeyPublished = success
        updateLockIcon()
        val callbacks = keyPublishWaiters.toList()
        keyPublishWaiters.clear()
        callbacks.forEach { it(success) }
    }

    private fun publishLocalE2eeKey(onComplete: ((Boolean) -> Unit)? = null) {
        if (myKeyPublished) {
            onComplete?.invoke(true)
            return
        }
        if (keyPublishInFlight) {
            onComplete?.let { keyPublishWaiters.add(it) }
            return
        }
        if (keyBootstrapPending) {
            onComplete?.invoke(false)
            return
        }
        onComplete?.let { keyPublishWaiters.add(it) }
        keyPublishInFlight = true
        keyBootstrapPending = true
        val generation = e2eeIdentityGeneration
        io.execute {
            val mine = try { E2ee.myPublicKey(ctx) } catch (_: Exception) { "" }
            handler.post {
                if (generation != e2eeIdentityGeneration) return@post
                if (mine.isBlank()) {
                    completeKeyPublication(false)
                    toast("Не удалось создать или сохранить ключ шифрования.")
                    return@post
                }
                apiRequest(JSONObject().put("action", "e2ee_set_key").put("key", mine)) { _, error ->
                    if (generation != e2eeIdentityGeneration) return@apiRequest
                    completeKeyPublication(error == null)
                    if (error != null) toast("Не удалось включить шифрование: $error")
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
        apiRequest(JSONObject().put("view", true).put("section", "e2ee_key").put("user_id", peerId())) { data, error ->
                    if (cid != activeConvId) return@apiRequest
                    val authenticatedUserId = data?.optLong("self_id", 0L) ?: 0L
                    val identityReady = authenticatedUserId != 0L && runCatching {
                        E2ee.bindServerAccount(ctx, authenticatedUserId)
                        syncE2eeAccountScope()
                    }.onFailure {
                        toast("Не удалось привязать ключи шифрования к аккаунту.")
                    }.isSuccess
                    if (identityReady) ensureKeyPublished()
                    val key = if (error == null) data?.optString("key").orEmpty() else ""
                    if (key.isNotBlank()) {
                        peerKey = key
                        peerKeyState = E2ee.checkPin(ctx, peerId(), key)
                    }
                    e2eeReady = identityReady && error == null && key.isNotBlank()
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
                        val parsed = plain?.let { E2eePayload.decode(it) }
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
                keyBootstrapPending || !myKeyPublished -> "🔒 Публикую ключ шифрования…"
                peerKey.isBlank() -> "🔒 У собеседника ещё нет ключа шифрования."
                !e2eeReady -> "🔒 Подключаю шифрование…"
                decrypting.contains(id) -> "🔒 Расшифровываю…"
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
        expectedConvId: String? = null,
        done: (String?) -> Unit
    ) {
        val activeCid = activeConvId
        val cid = expectedConvId ?: activeCid ?: run { done("no chat"); return }
        if (activeCid != cid) {
            val reason = "Чат изменился во время подготовки медиа. Отправка отменена."
            toast(reason)
            done(reason)
            return
        }
        val accountAtSend = MessengerLocalCache.accountKey(ctx)
        val replyAtSend = replyTo?.optString("id")?.takeIf { it.isNotBlank() }
        val body = JSONObject().put("action", "send").put("conv_id", cid).put("idempotency_key", UUID.randomUUID().toString())
        replyAtSend?.let { body.put("reply_to", it) }
        ttlSeconds(cid).takeIf { it > 0 }?.let { body.put("ttl", it) }
        if (isDm()) {
            if (!encryptionActive()) {
                ensureKeyPublished()
                val reason = when {
                    peerKeyState == E2ee.Pin.CHANGED -> "Ключ собеседника изменился. Сначала проверь код безопасности."
                    keyBootstrapPending || !myKeyPublished -> "Подготавливаю ключ шифрования. Повтори отправку через несколько секунд."
                    peerKey.isBlank() -> "У собеседника пока нет ключа шифрования. Пусть обновит Jarviss и откроет этот чат."
                    else -> "Не удалось безопасно подготовить шифрование. Сообщение не отправлено."
                }
                toast(reason)
                done(reason)
                return
            }
            val plaintext = E2eePayload.encode(type, text, media)
            val encrypted = E2ee.encrypt(ctx, peerKey, cid, plaintext)
            if (encrypted.isNullOrBlank()) {
                val reason = "Не удалось зашифровать сообщение. Оно не отправлено."
                toast(reason)
                done(reason)
                return
            }
            body.put("type", "e2e").put("text", encrypted)
        } else {
            body.put("type", type).put("text", text)
            media?.let { body.put("media", it) }
            extra?.invoke(body)
        }
        apiRequest(body) { data, error ->
            if (accountAtSend != MessengerLocalCache.accountKey(ctx)) {
                done("Аккаунт изменился.")
                return@apiRequest
            }
            if (error != null) showDiagnosticError(error) else {
                if (cid == activeConvId && replyTo?.optString("id") == replyAtSend) {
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
                } else if (cid == activeConvId && data?.optBoolean("snowman_triggered") != true) {
                    loadMessages(silent = true)
                }
            }
            done(error)
        }
    }

    private fun showSecurityMenu() {
        if (!isDm()) { showTtlPicker(); return }
        dialog().bottom().setTitle("Защита личного чата")
            .setItems(arrayOf("Исчезающие сообщения", "Синхронизация ключа", "Код безопасности")) { _, which ->
                when (which) {
                    0 -> showTtlPicker()
                    1 -> showKeySyncMenu()
                    2 -> showKeyVerification()
                }
            }.show()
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

    private fun showSafetyNumber() = showKeyVerification()

    /** Shows both public keys and the shared safety number; private material is never displayed. */
    private fun showKeyVerification() {
        if (!isDm()) return
        if (peerKey.isBlank()) {
            dialog().setTitle("🔑 Ключ собеседника пока недоступен")
                .setMessage("Попроси собеседника обновить Jarviss и открыть этот личный чат. Затем повтори сверку.")
                .setPositiveButton("Обновить ключ") { _, _ -> loadPeerKey() }
                .setNegativeButton("Закрыть", null)
                .show()
            return
        }

        if (!E2ee.hasLocalIdentity(ctx)) {
            toast("Ключ этого устройства ещё подготавливается. Попробуй через несколько секунд.")
            ensureKeyPublished()
            return
        }
        val myPublicKey = runCatching { E2ee.myPublicKey(ctx) }.getOrDefault("")
        if (myPublicKey.isBlank()) {
            toast("Не удалось прочитать публичный ключ этого устройства.")
            return
        }
        val safetyNumber = runCatching { E2ee.safetyNumber(ctx, peerKey) }.getOrDefault("")
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }

        content.addView(tv("КОД БЕЗОПАСНОСТИ", 10f, pal.accent, true))
        content.addView(tv("Сверьте этот 60-значный код на обоих устройствах лично или через другой доверенный канал. Он должен совпасть полностью.", 11f, pal.muted).apply {
            setPadding(0, dp(5), 0, dp(8))
        })
        content.addView(tv(safetyNumber, 16f, pal.text, true).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(12), dp(8), dp(12))
            background = round(pal.glass, 12, pal.stroke)
            setTextIsSelectable(true)
        })

        fun addPublicKeyBlock(label: String, key: String) {
            content.addView(tv(label, 10f, pal.accent, true).apply {
                setPadding(0, dp(12), 0, dp(5))
            })
            content.addView(tv(key, 9f, pal.text).apply {
                typeface = android.graphics.Typeface.MONOSPACE
                setTextIsSelectable(true)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = round(pal.panel, 10, pal.hair)
            })
        }
        addPublicKeyBlock("ТВОЙ ПУБЛИЧНЫЙ КЛЮЧ", myPublicKey)
        addPublicKeyBlock("ПУБЛИЧНЫЙ КЛЮЧ СОБЕСЕДНИКА", peerKey)

        if (peerKeyState == E2ee.Pin.CHANGED) {
            content.addView(tv("⚠ Ключ собеседника изменился. Не принимай его, пока не сверишь код другим способом.", 11f, pal.warn, true).apply {
                setPadding(0, dp(12), 0, 0)
            })
        } else {
            content.addView(tv("Приватный ключ не показывается и не передаётся серверу.", 10f, pal.muted).apply {
                setPadding(0, dp(10), 0, 0)
            })
        }

        val scroll = ScrollView(ctx).apply {
            isFillViewport = false
            addView(content)
        }
        val builder = dialog().setTitle("🔑 Сверка ключей").setView(scroll)
            .setPositiveButton("Скопировать код") { _, _ ->
                val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("Kumar safety number", safetyNumber))
                toast("Код безопасности скопирован.")
            }
        if (peerKeyState == E2ee.Pin.CHANGED) {
            builder.setNegativeButton("Принять новый ключ") { _, _ ->
                E2ee.acceptKey(ctx, peerId(), peerKey)
                peerKeyState = E2ee.Pin.SAME
                decrypted.clear()
                updateLockIcon()
                renderMessages()
            }
        } else {
            builder.setNegativeButton("Закрыть", null)
        }
        builder.show()
    }

    private fun showEncryptionInfo() {
        if (!isDm()) return
        val status = when {
            peerKeyState == E2ee.Pin.CHANGED -> "Ключ собеседника изменился. До сверки нельзя безопасно отправлять сообщения."
            !encryptionActive() -> "Шифрование ещё подготавливается. Новые сообщения не отправляются открытым текстом."
            else -> "Сквозное шифрование включено. Новые сообщения и вложения шифруются на устройстве до отправки."
        }
        dialog().setTitle("🔒 Сквозное шифрование · ON")
            .setMessage("$status\n\nПри пересылке приложение расшифровывает сообщение только на твоём устройстве и шифрует его заново для выбранного личного чата. Получатель увидит пересланный текст или вложение после расшифровки. Сервер не видит содержимое, но видит участников диалога, время отправки и служебные метаданные.\n\nШифрование действует автоматически во всех личных чатах. Переключателя OFF нет, чтобы случайно не отправить личные данные открытым текстом.")
            .setPositiveButton("Сверить ключи") { _, _ -> showKeyVerification() }
            .setNegativeButton("Закрыть", null)
            .show()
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
        view.text = text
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
        val markScope = draftScope()
        val markCid = activeConvId.orEmpty()
        val markId = msg.optString("id")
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
            if (markScope.isNotBlank() && markCid.isNotBlank() && canBookmark(msg)) {
                val exists = MessengerPersonalVault.marks.contains(markCid, markId)
                action(if (exists) "🔖  Удалить из моих закладок" else "🔖  В мои закладки") {
                    if (markScope == draftScope() && markCid == activeConvId) {
                        val added = MessengerPersonalVault.marks.toggle(MessageMark(markCid, markId, msg.optDouble("created", 0.0)))
                        MessengerPersonalVault.changed()
                        MessengerPersonalVault.flush()
                        toast(if (added) "Личная закладка сохранена" else "Закладка удалена")
                    }
                }
            }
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
            val original = msg.optString("text").trim()
            // Keep the forwarded origin visible for both text and media messages.
            // The target DM path below encrypts this decoded payload again for its recipient.
            val text = if (original.isBlank()) "↪ Переслано от $author"
                else "↪ Переслано от $author:\n$original"
            forwardTo(convs[which], type, text, msg.optJSONObject("media"))
        }.setNegativeButton("Отмена", null).show()
    }

    /** Forward messages without bypassing direct-message E2EE. */
    private fun forwardTo(target: JSONObject, type: String, text: String, media: JSONObject?) {
        val cid = target.optString("id")
        if (cid.isBlank()) { toast("Не удалось определить чат получателя."); return }
        val body = JSONObject().put("action", "send").put("conv_id", cid)
            .put("idempotency_key", UUID.randomUUID().toString())
        ttlSeconds(cid).takeIf { it > 0 }?.let { body.put("ttl", it) }

        fun send() {
            apiRequest(body) { _, error ->
                if (error != null) toast(error) else toast("Переслано")
            }
        }

        if (target.optString("type") == "dm") {
            val targetPeerId = target.optJSONObject("peer")?.optLong("id", 0L) ?: 0L
            if (targetPeerId == 0L) { toast("Не удалось определить собеседника."); return }
            publishLocalE2eeKey { published ->
                if (!published) { toast("Не удалось подготовить ключ шифрования. Пересылка отменена."); return@publishLocalE2eeKey }
                apiRequest(JSONObject().put("view", true).put("section", "e2ee_key").put("user_id", targetPeerId)) { data, error ->
                    if (error != null) { toast(error); return@apiRequest }
                    val targetKey = data?.optString("key").orEmpty()
                    if (targetKey.isBlank()) {
                        toast("У получателя ещё нет ключа шифрования. Открой с ним личный чат в обновлённом Jarviss.")
                        return@apiRequest
                    }
                    if (E2ee.checkPin(ctx, targetPeerId, targetKey) == E2ee.Pin.CHANGED) {
                        toast("Ключ получателя изменился. Открой этот чат и проверь код безопасности перед пересылкой.")
                        return@apiRequest
                    }
                    val encrypted = E2ee.encrypt(ctx, targetKey, cid, E2eePayload.encode(type, text, media))
                    if (encrypted.isNullOrBlank()) {
                        toast("Не удалось зашифровать пересылаемое сообщение.")
                        return@apiRequest
                    }
                    body.put("type", "e2e").put("text", encrypted)
                    send()
                }
            }
        } else {
            body.put("type", type).put("text", text)
            media?.let { body.put("media", it) }
            send()
        }
    }

    private fun scrollToMessage(id: String) {
        val view = messageViews[id]
        if (view == null) { toast("Сообщение старше загруженной истории."); return }
        messagesScroll?.post { messagesScroll?.smoothScrollTo(0, (view.top - dp(40)).coerceAtLeast(0)) }
        view.animate().alpha(0.25f).setDuration(220).withEndAction { view.animate().alpha(1f).setDuration(420).start() }.start()
    }

    private fun openPersonalReference(cid: String, id: String, scope: String) {
        if (activeConvId != cid || scope.isBlank() || scope != draftScope()) return
        val known = messageById(id)
        if (known != null && !locallyVisibleMessage(known, System.currentTimeMillis() / 1000.0)) {
            toast("Сообщение больше недоступно.")
            return
        }
        if (messageViews.containsKey(id)) {
            val current = known
            if (current != null && locallyVisibleMessage(current, System.currentTimeMillis() / 1000.0)) scrollToMessage(id)
            else toast("Сообщение больше недоступно.")
            return
        }
        io.execute {
            val cached = runCatching { MessengerLocalCache.around(ctx, scope, cid, id) }.getOrDefault(JSONArray())
            handler.post {
                if (activeConvId != cid || draftScope() != scope) return@post
                val target = (0 until cached.length()).mapNotNull { cached.optJSONObject(it) }
                    .firstOrNull { it.optString("id") == id }
                if (target == null) {
                    loadMessagesAround(id)
                } else if (!locallyVisibleMessage(target, System.currentTimeMillis() / 1000.0)) {
                    toast("Сообщение больше недоступно.")
                } else {
                    messages = mergeMessageArrays(cached, messages)
                    lastMessageRenderSignature = ""
                    renderMessages()
                    scrollToMessage(id)
                }
            }
        }
    }

    private fun showPersonalMarks(onlyCid: String? = null) {
        val scope = draftScope()
        if (scope.isBlank()) { toast("Сначала войди в аккаунт."); return }
        val host = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(8), dp(6), dp(8)) }
        val scroll = ScrollView(ctx).apply { addView(host) }
        val dlg = dialog().setTitle("Мои закладки").setView(scroll).setNegativeButton("Закрыть", null).create()
        fun render() {
            if (scope != draftScope()) { dlg.dismiss(); return }
            host.removeAllViews()
            val marks = MessengerPersonalVault.marks.list(onlyCid)
            if (marks.isEmpty()) host.addView(tv("Нажми и удерживай сообщение, чтобы добавить личную закладку.", 13f, pal.muted))
            for (mark in marks) {
                val conv = conversationById(mark.conversationId)
                val title = conv?.optString("title").orEmpty().ifBlank { "Чат" }
                val row = LinearLayout(ctx).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = round(pal.panel, 14, pal.hair)
                    setPadding(dp(12), dp(10), dp(6), dp(10))
                }
                val details = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(tv(title, 14f, pal.text, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    addView(tv(if (mark.created > 0) dayLabel(mark.created) + " · " + formatTime(mark.created) else "Перейти к сообщению", 12f, pal.muted))
                    setOnClickListener {
                        if (scope != draftScope()) return@setOnClickListener
                        dlg.dismiss()
                        fun open(conv: JSONObject) {
                            if (scope != draftScope()) return
                            if (activeConvId != mark.conversationId) openConversation(conv)
                            openPersonalReference(mark.conversationId, mark.messageId, scope)
                        }
                        val current = if (activeConvId == mark.conversationId) activeConversation else conv
                        if (current != null) open(current)
                        else apiRequest(JSONObject().put("view", true).put("section", "conv").put("conv_id", mark.conversationId)) { data, error ->
                            if (scope != draftScope()) return@apiRequest
                            if (error != null) toast(error) else data?.optJSONObject("conversation")?.let { open(it) }
                        }
                    }
                }
                row.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(tv("×", 21f, pal.muted, true).apply {
                    gravity = Gravity.CENTER
                    contentDescription = "Удалить закладку"
                    setOnClickListener {
                        if (scope == draftScope()) {
                            MessengerPersonalVault.marks.remove(mark.conversationId, mark.messageId)
                            MessengerPersonalVault.changed()
                            MessengerPersonalVault.flush()
                            render()
                        }
                    }
                }, LinearLayout.LayoutParams(dp(44), dp(44)))
                host.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            }
        }
        render()
        dlg.show()
    }

    private fun showChatSearch() {
        val cid = activeConvId ?: return
        val scope = draftScope()
        // Fail closed: personal chat queries are never transmitted, even if a key is unavailable.
        val localOnly = activeConversation?.optString("type") !in setOf("group", "global")
        val key = peerKey.takeIf { encryptionActive() }.orEmpty()
        val input = EditText(ctx).apply {
            hint = if (localOnly) "Локальный поиск" else "Поиск по этому чату"
            setSingleLine()
            Glass.styleField(this)
        }
        val results = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(input)
            if (localOnly) addView(tv("🔒 Локальная история · до 1200 текстовых сообщений, без отправки запроса", 11f, pal.muted))
            addView(ScrollView(ctx).apply { addView(results) }, LinearLayout.LayoutParams(-1, dp(300)).apply { topMargin = dp(8) })
        }
        val dlg = dialog().setTitle("Поиск по чату").setView(box).setNegativeButton("Закрыть", null).create()
        var task: Runnable? = null
        val generation = java.util.concurrent.atomic.AtomicInteger()
        fun valid(request: Int) = dlg.isShowing && request == generation.get() && activeConvId == cid && draftScope() == scope
        fun display(found: List<JSONObject>, error: String? = null) {
            results.removeAllViews()
            if (error != null) { results.addView(tv(error, 12f, pal.warn)); return }
            if (found.isEmpty()) {
                results.addView(tv(if (localOnly && key.isBlank()) "Нет совпадений. Для зашифрованных сообщений нужен ключ." else "Ничего не найдено", 13f, pal.muted))
                return
            }
            for (m in found.distinctBy { it.optString("id") }.take(30)) {
                if (m.optBoolean("deleted")) continue
                val who = m.optJSONObject("author")?.optString("name").orEmpty()
                results.addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(4), dp(10), dp(4), dp(10))
                    addView(tv(who + "  ·  " + formatTime(m.optDouble("created")), 10.5f, pal.accent, true))
                    addView(tv(m.optString("text"), 13f, pal.text).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END })
                    setOnClickListener {
                        if (activeConvId == cid && draftScope() == scope) {
                            dlg.dismiss()
                            val id = m.optString("id")
                            if (localOnly) openPersonalReference(cid, id, scope)
                            else if (messageViews.containsKey(id)) scrollToMessage(id) else loadMessagesAround(id)
                        }
                    }
                })
            }
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                task?.let { handler.removeCallbacks(it) }
                val request = generation.incrementAndGet()
                val q = s?.toString().orEmpty().trim()
                results.removeAllViews()
                if (q.length < 2) return
                task = Runnable {
                    if (!valid(request)) return@Runnable
                    if (localOnly) {
                        // Copy only search metadata off the UI thread; never retain mutable view objects.
                        val snapshot = (maxOf(0, messages.length() - 400) until messages.length())
                            .mapNotNull { messages.optJSONObject(it) }.map { m ->
                                JSONObject().put("id", m.optString("id")).put("type", m.optString("type"))
                                    .put("text", m.optString("text").takeIf { it.length <= 65536 }.orEmpty())
                                    .put("created", m.optDouble("created", 0.0))
                                    .put("deleted", m.optBoolean("deleted"))
                                    .put("expires", messageExpiry(m))
                                    .put("author", m.optJSONObject("author")?.let { JSONObject().put("name", it.optString("name")) })
                            }
                        val now = System.currentTimeMillis() / 1000.0
                        io.execute {
                            val found = mutableListOf<JSONObject>()
                            val candidates = LinkedHashMap<String, JSONObject>()
                            runCatching { MessengerLocalCache.searchCandidates(ctx, scope, cid) }.getOrDefault(emptyList())
                                .forEach { candidates[it.optString("id")] = it }
                            snapshot.forEach { candidates[it.optString("id")] = it }
                            for (raw in candidates.values.sortedByDescending { it.optDouble("created", 0.0) }.take(1200)) {
                                if (generation.get() != request) return@execute
                                if (!locallyVisibleMessage(raw, now)) continue
                                val text = if (raw.optString("type") == "e2e") {
                                    if (key.isBlank()) continue
                                    val plaintext = runCatching { E2ee.decrypt(ctx, key, cid, raw.optString("text")) }.getOrNull() ?: continue
                                    runCatching { JSONObject(plaintext).optString("text") }.getOrNull() ?: continue
                                } else raw.optString("text")
                                if (!text.contains(q, true)) continue
                                found.add(JSONObject().put("id", raw.optString("id")).put("text", text)
                                    .put("created", raw.optDouble("created", 0.0)).put("author", raw.optJSONObject("author")))
                                if (found.size >= 30) break
                            }
                            handler.post {
                                if (valid(request) && (!localOnly || key.isBlank() || (encryptionActive() && peerKey == key))) display(found)
                            }
                        }
                    } else {
                        apiRequest(JSONObject().put("view", true).put("section", "search").put("conv_id", cid).put("q", q).put("limit", 30)) { data, error ->
                            if (!valid(request)) return@apiRequest
                            val list = data?.optJSONArray("results")
                            val found = (0 until (list?.length() ?: 0)).mapNotNull { list?.optJSONObject(it)?.optJSONObject("message") }
                            display(found, error)
                        }
                    }
                }.also { handler.postDelayed(it, 350) }
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })
        dlg.setOnDismissListener { generation.incrementAndGet(); task?.let { handler.removeCallbacks(it) } }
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
