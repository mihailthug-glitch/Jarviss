package com.kumar.jarvis

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.net.Uri
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.EditText
import android.text.InputType
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebChromeClient
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.abs

/** Authenticated Kumar Music room client. Playback state is corrected from server time after every update. */
class KumarMusicRoomView(
    private val ctx: Context,
    private val conversationId: String,
    private val onClose: () -> Unit
) : FrameLayout(ctx) {
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    private val player = ExoPlayer.Builder(ctx).build().apply {
        setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            true
        )
        setHandleAudioBecomingNoisy(true)
    }
    private var roomId = ""
    private var isHost = false
    private var loadedTrackId = ""
    private var tracks = JSONArray()
    private var queue = JSONArray()
    private var externalQueue = JSONArray()
    private var roomChat = JSONArray()
    private var currentExternal: JSONObject? = null
    private var externalKey = ""
    private var externalPlaying: Boolean? = null
    private var lastExternalSyncAt = 0L
    private var sharedPlaying = false
    private val externalPlayer = WebView(ctx)
    private val chatHost = LinearLayout(ctx)
    private val linkInput = EditText(ctx)
    private var currentTrack: JSONObject? = null
    private var pendingSyncPositionMs: Long? = null
    private var fragmentStop: Runnable? = null
    private var fragmentActiveUntil = 0L
    private val status = TextView(ctx)
    private val current = TextView(ctx)
    private val queueHost = LinearLayout(ctx)
    private val libraryHost = LinearLayout(ctx)
    private var closed = false
    private val playButton by lazy { button("▶  ИГРАТЬ") {} }
    private var queueSignature: String? = null
    private var chatSignature: String? = null
    private var refreshing = false

    private val refreshTask = object : Runnable {
        override fun run() {
            if (closed || roomId.isBlank()) return
            if (!refreshing) command("state", refreshOnly = true)
            ui.postDelayed(this, 1000L)
        }
    }

    init {
        setBackgroundColor(KumarTheme.background)
        buildUi()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                status.text = "Ошибка воспроизведения: " + (error.message ?: error.errorCodeName)
                current.text = "Не удалось открыть аудиофайл. Проверь доступность трека на сервере."
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) applyPendingSyncPosition()
                if (playbackState == Player.STATE_ENDED && !loadedTrackId.startsWith("fragment:")) command("next", JSONObject().put("ended_track_id", loadedTrackId))
            }
        })
        api(JSONObject().put("action", "create").put("conv_id", conversationId)) { data, error ->
            if (error != null) { status.text = error; return@api }
            roomId = data?.optJSONObject("room")?.optString("id").orEmpty()
            if (roomId.isBlank()) { status.text = "Сервер не создал комнату."; return@api }
            applyRoom(data)
            loadLibrary()
            ui.postDelayed(refreshTask, 1000L)
        }
    }

    private fun buildUi() {
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(16))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(KumarTheme.surface, KumarTheme.background)).apply {
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Color.rgb(130, 20, 44))
            }
        }
        // The whole panel scrolls, so queue and library are not squeezed on small screens.
        addView(ScrollView(ctx).apply { isFillViewport = true; addView(root) }, LayoutParams(-1, -1))
        val header = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(label("♫  KUMAR MUSIC", 17f, Color.WHITE, true),
            LinearLayout.LayoutParams(0, dp(42), 1f))
        header.addView(button("✕") { closePanel() })
        root.addView(header)
        status.text = "Создаю музыкальную комнату…"
        status.textSize = 11f
        status.setTextColor(KumarTheme.muted)
        root.addView(status)
        current.text = "Выбери трек из библиотеки"
        current.textSize = 15f
        current.setTextColor(Color.WHITE)
        current.setPadding(0, dp(12), 0, dp(10))
        root.addView(current)
        externalPlayer.setBackgroundColor(Color.BLACK)
        externalPlayer.visibility = GONE
        externalPlayer.settings.javaScriptEnabled = true
        externalPlayer.settings.domStorageEnabled = true
        externalPlayer.settings.mediaPlaybackRequiresUserGesture = false
        externalPlayer.webChromeClient = WebChromeClient()
        // The provider player reports the end of a track; the server advances the room once, however many clients report it.
        externalPlayer.addJavascriptInterface(object {
            @android.webkit.JavascriptInterface
            fun ended() {
                ui.post {
                    if (closed) return@post
                    val id = currentExternal?.optString("play_id").orEmpty()
                    if (id.isNotBlank()) command("external_ended", JSONObject().put("play_id", id))
                }
            }
        }, "KumarHost")
        externalPlayer.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                val host = Uri.parse(url.orEmpty()).host?.lowercase().orEmpty()
                return host !in setOf("www.youtube.com", "youtube.com", "m.youtube.com", "www.youtube-nocookie.com", "w.soundcloud.com", "soundcloud.com", "api.soundcloud.com", "www.google.com", "google.com", "googleapis.com")
            }
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                val command = if (sharedPlaying) "kumarPlay" else "kumarPause"
                externalPlayer.evaluateJavascript("(function(){var n=0;var t=setInterval(function(){if(window.$command){clearInterval(t);window.$command();}if(++n>24)clearInterval(t);},250);})()", null)
            }
        }
        root.addView(externalPlayer, LinearLayout.LayoutParams(-1, dp(190)))
        val controls = LinearLayout(ctx).apply { gravity = Gravity.CENTER }
        controls.addView(playButton.apply { setOnClickListener {
            if (currentExternal != null) {
                val resume = !sharedPlaying
                // Start/stop the provider player immediately in the tap callback; the
                // server update follows, so WebView autoplay policy does not lose the gesture.
                externalPlayer.evaluateJavascript(if (resume) "window.kumarPlay && window.kumarPlay()" else "window.kumarPause && window.kumarPause()", null)
                command(if (resume) "resume_external" else "pause_external")
            } else command(if (sharedPlaying) "pause" else "play")
        } })
        controls.addView(button("⏭") {
            val id = currentExternal?.optString("play_id").orEmpty()
            if (id.isNotBlank()) command("external_ended", JSONObject().put("play_id", id)) else command("next")
        }, LinearLayout.LayoutParams(-2, dp(42)).apply { leftMargin = dp(8) })
        controls.addView(button("↗ ФРАГМЕНТ") { shareFragment() }, LinearLayout.LayoutParams(-2, dp(42)).apply { leftMargin = dp(8) })
        root.addView(controls)
        root.addView(label("ЧАТ КОМНАТЫ", 10f, KumarTheme.accent, true).apply { setPadding(0, dp(12), 0, dp(6)) })
        chatHost.orientation = LinearLayout.VERTICAL
        root.addView(ScrollView(ctx).apply { isNestedScrollingEnabled = true; addView(chatHost) },
            LinearLayout.LayoutParams(-1, dp(100)))
        val linkRow = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        linkInput.hint = "Вставить ссылку YouTube / SoundCloud"
        linkInput.setSingleLine(true)
        linkInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        linkInput.setTextColor(Color.WHITE)
        linkInput.setHintTextColor(Color.GRAY)
        linkInput.setPadding(dp(8), dp(4), dp(8), dp(4))
        linkRow.addView(linkInput, LinearLayout.LayoutParams(0, dp(44), 1f))
        linkRow.addView(button("＋") { sendMusicLink() })
        root.addView(linkRow)
        root.addView(label("ОЧЕРЕДЬ", 10f, KumarTheme.accent, true).apply { setPadding(0, dp(12), 0, dp(6)) })
        queueHost.orientation = LinearLayout.VERTICAL
        root.addView(queueHost, LinearLayout.LayoutParams(-1, -2))
        root.addView(label("БИБЛИОТЕКА ТРЕКОВ", 10f, KumarTheme.accent, true).apply { setPadding(0, dp(12), 0, dp(6)) })
        libraryHost.orientation = LinearLayout.VERTICAL
        root.addView(libraryHost, LinearLayout.LayoutParams(-1, -2))
    }

    fun refresh() {
        if (!closed && roomId.isNotBlank()) command("state", refreshOnly = true)
    }

    /** Play a shared 1–60 second excerpt locally from its track and timestamp. */
    fun playFragment(trackId: String, startMs: Long, durationMs: Long) {
        if (closed || trackId.isBlank()) return
        val base = serverBase()
        if (!base.startsWith("https://", ignoreCase = true)) {
            toast("Для музыки нужен HTTPS адрес сервера.")
            return
        }
        fragmentStop?.let { ui.removeCallbacks(it) }
        val duration = durationMs.coerceIn(1000L, 60000L)
        fragmentActiveUntil = SystemClock.elapsedRealtime() + duration
        loadedTrackId = "fragment:$trackId"
        player.setMediaItem(MediaItem.fromUri("$base/music/${Uri.encode(trackId)}"), startMs.coerceAtLeast(0L))
        player.prepare()
        player.play()
        val stop = Runnable {
            if (!closed) {
                fragmentActiveUntil = 0L
                player.pause()
                refresh()
            }
        }
        fragmentStop = stop
        ui.postDelayed(stop, duration)
        current.text = "♫  Фрагмент • " + trackId
    }

    fun closePanel() {
        if (closed) return
        closed = true
        ui.removeCallbacks(refreshTask)
        fragmentStop?.let { ui.removeCallbacks(it) }
        if (roomId.isNotBlank()) api(JSONObject().put("action", "leave").put("room_id", roomId)) { _, _ -> }
        externalPlayer.stopLoading()
        externalPlayer.destroy()
        player.release()
        io.shutdown()
        (parent as? ViewGroup)?.removeView(this)
        onClose()
    }

    private fun loadLibrary() {
        apiCached(JSONObject().put("action", "library"), callback = { data, error ->
            if (error != null) {
                status.text = error
            } else {
                tracks = data?.optJSONArray("tracks") ?: JSONArray()
                renderLibrary()
            }
        })
    }

    /** Paint the saved track catalogue immediately, then refresh it from the server. */
    private fun apiCached(body: JSONObject, callback: (JSONObject?, String?) -> Unit) {
        val key = MessengerDataCache.keyForAction("/jarvis/messenger/music", body)
        if (key == null) { api(body, callback); return }
        val account = MessengerLocalCache.accountKey(ctx)
        io.execute {
            val cached = try { MessengerDataCache.get(ctx, account, key) } catch (_: Exception) { null }
            ui.post {
                if (cached != null && !closed) callback(JSONObject(cached.toString()), null)
                api(body) { fresh, error ->
                    if (fresh != null) callback(fresh, null)
                    else if (cached == null) callback(null, error)
                }
            }
        }
    }

    private fun command(action: String, extra: JSONObject = JSONObject(), refreshOnly: Boolean = false) {
        if (roomId.isBlank()) return
        val body = JSONObject().put("action", action).put("room_id", roomId)
        val keys = extra.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            body.put(key, extra.get(key))
        }
        if (refreshOnly) refreshing = true
        api(body) { data, error ->
            if (refreshOnly) refreshing = false
            if (error != null) {
                if (!refreshOnly) toast(error)
                return@api
            }
            applyRoom(data)
        }
    }

    private fun applyRoom(data: JSONObject?) {
        val room = data?.optJSONObject("room") ?: return
        isHost = room.optBoolean("is_host")
        sharedPlaying = room.optBoolean("playing")
        playButton.text = if (sharedPlaying) "⏸  ПАУЗА" else "▶  ИГРАТЬ"
        queue = room.optJSONArray("queue") ?: JSONArray()
        externalQueue = room.optJSONArray("external_queue") ?: JSONArray()
        roomChat = room.optJSONArray("chat") ?: JSONArray()
        currentExternal = room.optJSONObject("current_external")
        renderChat()
        currentTrack = room.optJSONObject("current_track")
        val external = currentExternal
        if (external != null) {
            val key = external.optString("provider") + "|" + external.optString("url") + "|" + external.optString("play_id")
            if (key != externalKey) {
                externalKey = key
                loadExternalPlayer(external, room.optLong("position_ms", 0L))
                externalPlaying = null
                lastExternalSyncAt = 0L
            }
            player.pause()
            externalPlayer.visibility = VISIBLE
            current.text = "♫  " + external.optString("title", external.optString("provider")) +
                "\n" + if (isHost) "Ты ведущий комнаты" else "Слушаешь вместе с комнатой"
            val playingNow = room.optBoolean("playing")
            if (externalPlaying != playingNow) {
                externalPlaying = playingNow
                externalPlayer.evaluateJavascript(if (playingNow) "window.kumarPlay && window.kumarPlay()" else "window.kumarPause && window.kumarPause()", null)
            }
            // Keep already-open YouTube/SoundCloud players aligned with server time.
            // A 5-second cadence avoids seek jitter while correcting network drift.
            val nowElapsed = SystemClock.elapsedRealtime()
            if (playingNow && nowElapsed - lastExternalSyncAt >= 3000L) {
                lastExternalSyncAt = nowElapsed
                val transit = (data?.optLong("_client_rtt_ms", 0L) ?: 0L).div(2).coerceIn(0L, 1500L)
                val positionMs = (room.optLong("position_ms", 0L) + transit).coerceAtLeast(0L)
                externalPlayer.evaluateJavascript("window.kumarSeek && window.kumarSeek($positionMs)", null)
            }
            status.text = "Комната " + room.optString("title") + "  •  " +
                (room.optJSONArray("members")?.length() ?: 1) + " участников"
            renderQueue()
            return
        } else {
            externalPlayer.visibility = GONE
            externalPlaying = null
            if (externalKey.isNotEmpty()) {
                externalKey = ""
                externalPlayer.loadUrl("about:blank")
            }
        }
        val track = currentTrack
        val id = track?.optString("track_id").orEmpty()
        if (SystemClock.elapsedRealtime() < fragmentActiveUntil) {
            renderQueue()
            return
        }
        val base = serverBase()
        if (id.isNotBlank() && !base.startsWith("https://", ignoreCase = true)) {
            status.text = "Для музыки нужен HTTPS адрес сервера."
            return
        }
        if (id != loadedTrackId) {
            loadedTrackId = id
            if (id.isBlank()) player.stop() else {
                pendingSyncPositionMs = null
                player.setMediaItem(MediaItem.fromUri("$base/music/${Uri.encode(id)}"))
                player.prepare()
            }
        }
        // Compensate for network transit: the server snapshot is created before
        // the response reaches this device, so half the measured RTT is a useful
        // estimate of one-way latency for synchronized listeners.
        val transitMs = if (room.optBoolean("playing")) {
            (data?.optLong("_client_rtt_ms", 0L) ?: 0L).div(2).coerceIn(0L, 1500L)
        } else 0L
        val serverPosition = room.optLong("position_ms", 0L) + transitMs
        if (id.isNotBlank()) {
            if (player.playbackState == Player.STATE_READY) {
                if (abs(player.currentPosition - serverPosition) > 900L) player.seekTo(serverPosition)
            } else {
                pendingSyncPositionMs = serverPosition
            }
        } else {
            pendingSyncPositionMs = null
        }
        if (room.optBoolean("playing")) player.play() else player.pause()
        current.text = if (track == null) "Ничего не играет" else
            "♫  " + track.optString("title", "Трек") + "\n" +
            (if (isHost) "Ты ведущий комнаты" else "Слушаешь вместе с комнатой")
        status.text = "Комната " + room.optString("title") + "  •  " +
            (room.optJSONArray("members")?.length() ?: 1) + " участников"
        renderQueue()
    }

    private fun applyPendingSyncPosition() {
        val target = pendingSyncPositionMs ?: return
        pendingSyncPositionMs = null
        if (abs(player.currentPosition - target) > 900L) player.seekTo(target)
    }

    private fun renderQueue() {
        val signature = "$queue|$externalQueue"
        if (signature == queueSignature) return
        queueSignature = signature
        queueHost.removeAllViews()
        if (queue.length() == 0 && externalQueue.length() == 0) queueHost.addView(label("Очередь пока пуста", 12f, Color.LTGRAY))
        for (i in 0 until queue.length()) {
            val item = queue.optJSONObject(i) ?: continue
            val row = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(6), dp(8), dp(6)) }
            row.addView(label((i + 1).toString() + ". " + item.optString("title"), 12f, Color.WHITE),
                LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(button("▶") { command("play", JSONObject().put("track_id", item.optString("track_id"))) })
            row.addView(button("−") { command("remove", JSONObject().put("queue_id", item.optString("queue_id"))) })
            queueHost.addView(row)
        }
        for (i in 0 until externalQueue.length()) {
            val item = externalQueue.optJSONObject(i) ?: continue
            val row = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(6), dp(8), dp(6)) }
            row.addView(label((queue.length() + i + 1).toString() + ". " + item.optString("title"), 12f, Color.WHITE),
                LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(button("▶") { command("play_external", JSONObject().put("queue_id", item.optString("queue_id"))) })
            queueHost.addView(row)
        }
    }

    private fun renderChat() {
        val signature = roomChat.toString()
        if (signature == chatSignature) return
        chatSignature = signature
        chatHost.removeAllViews()
        if (roomChat.length() == 0) {
            chatHost.addView(label("Пока нет ссылок. Отправь YouTube или SoundCloud.", 11f, Color.LTGRAY))
            return
        }
        for (i in 0 until roomChat.length()) {
            val item = roomChat.optJSONObject(i) ?: continue
            val provider = item.optString("provider").uppercase()
            val title = item.optString("title", provider)
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(5), dp(8), dp(5)) }
            row.addView(label("$provider  •  $title", 12f, Color.WHITE, true))
            row.addView(label(item.optString("url"), 10f, Color.rgb(190, 150, 160)))
            chatHost.addView(row)
        }
    }

    private fun sendMusicLink() {
        val link = linkInput.text?.toString()?.trim().orEmpty()
        if (link.isBlank()) return
        // Keep the link in the field if the server rejects it.
        api(JSONObject().put("action", "send_link").put("room_id", roomId).put("url", link)) { data, error ->
            if (error != null) toast(error) else {
                if (linkInput.text?.toString()?.trim() == link) linkInput.setText("")
                applyRoom(data)
            }
        }
    }

    private fun loadExternalPlayer(item: JSONObject, positionMs: Long) {
        val provider = item.optString("provider")
        val url = JSONObject.quote(item.optString("url"))
        val startSeconds = (positionMs.coerceAtLeast(0L) / 1000.0).toString()
        val html = if (provider == "youtube") {
            """
            <!doctype html><html><body style="margin:0;background:#000">
            <div id="player"></div>
            <script src="https://www.youtube.com/iframe_api"></script>
            <script>
            let p;
            function onYouTubeIframeAPIReady(){p=new YT.Player('player',{width:'100%',height:'190',videoId:extractVideo($url),playerVars:{playsinline:1,controls:1,rel:0,enablejsapi:1},events:{onStateChange:function(e){if(e.data===0&&window.KumarHost)KumarHost.ended()},onReady:function(){if(window.kumarTargetSeek!==undefined)p.seekTo(window.kumarTargetSeek,true);else if($startSeconds>0)p.seekTo($startSeconds,true);if(window.kumarWantPlay)p.playVideo()}}});}
            function extractVideo(u){try{let x=new URL(u);if(x.hostname==='youtu.be')return x.pathname.substring(1);if(x.pathname.startsWith('/shorts/'))return x.pathname.split('/')[2];return x.searchParams.get('v')||'';}catch(e){return '';}}
            window.kumarWantPlay=false;
            window.kumarPlay=function(){window.kumarWantPlay=true;if(p&&p.playVideo)p.playVideo()};
            window.kumarPause=function(){window.kumarWantPlay=false;if(p&&p.pauseVideo)p.pauseVideo()};
            window.kumarSeek=function(ms){let sec=ms/1000;window.kumarTargetSeek=sec;if(p&&p.getCurrentTime&&Math.abs(p.getCurrentTime()-sec)>1.0)p.seekTo(sec,true)};
            </script></body></html>
            """.trimIndent()
        } else {
            """
            <!doctype html><html><body style="margin:0;background:#000">
            <iframe id="sc" width="100%" height="190" scrolling="no" frameborder="0" allow="autoplay"
            src="about:blank"></iframe>
            <script src="https://w.soundcloud.com/player/api.js"></script>
            <script>
            let w; let ready=false; window.kumarWantPlay=false;
            window.onload=function(){let el=document.getElementById('sc');el.src='https://w.soundcloud.com/player/?url='+encodeURIComponent($url)+'&auto_play=false&visual=true';w=SC.Widget(el);w.bind(SC.Widget.Events.FINISH,function(){if(window.KumarHost)KumarHost.ended()});w.bind(SC.Widget.Events.READY,function(){ready=true;if(window.kumarTargetSeek!==undefined)w.seekTo(window.kumarTargetSeek);else if($positionMs>0)w.seekTo($positionMs);if(window.kumarWantPlay)w.play();});};
            window.kumarPlay=function(){window.kumarWantPlay=true;if(w&&ready)w.play()};
            window.kumarPause=function(){window.kumarWantPlay=false;if(w&&ready)w.pause()};
            window.kumarSeek=function(ms){window.kumarTargetSeek=ms;if(w&&ready)w.getPosition(function(pos){if(Math.abs(pos-ms)>1000)w.seekTo(ms);});};
            </script></body></html>
            """.trimIndent()
        }
        externalPlayer.loadDataWithBaseURL("https://www.youtube.com", html, "text/html", "UTF-8", null)
    }

    private fun renderLibrary() {
        libraryHost.removeAllViews()
        if (tracks.length() == 0) libraryHost.addView(label("Библиотека пуста. Загрузи треки в Kumar Music.", 12f, Color.LTGRAY))
        for (i in 0 until tracks.length()) {
            val track = tracks.optJSONObject(i) ?: continue
            val row = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(6), dp(8), dp(6)) }
            val name = label(track.optString("title", "Трек") + "\n" + track.optString("by"), 12f, Color.WHITE)
            row.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(button("＋") {
                command("enqueue", JSONObject().put("track_id", track.optString("id")))
            })
            libraryHost.addView(row)
        }
    }

    private fun shareFragment() {
        val track = currentTrack ?: run { toast("Сейчас ничего не играет."); return }
        command("share_fragment", JSONObject()
            .put("track_id", track.optString("track_id"))
            .put("start_ms", player.currentPosition.coerceAtLeast(0L))
            .put("duration_ms", 15000))
    }

    private fun api(body: JSONObject, callback: (JSONObject?, String?) -> Unit) {
        io.execute {
            var connection: HttpURLConnection? = null
            try {
                val requestStartedAt = SystemClock.elapsedRealtime()
                val token = Auth.accessToken(ctx)
                if (token.isBlank()) throw IllegalStateException("Войди в аккаунт Kumar.")
                val base = serverBase()
                val endpoint = URL("$base/jarvis/messenger/music")
                if (endpoint.protocol != "https" || endpoint.host.isNullOrBlank())
                    throw IllegalStateException("Kumar Music принимает запросы только по HTTPS.")
                connection = (endpoint.openConnection() as HttpURLConnection).apply {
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
                val raw = (if (code in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val json = if (raw.trimStart().startsWith("{")) JSONObject(raw) else JSONObject()
                json.put("_client_rtt_ms",
                    (SystemClock.elapsedRealtime() - requestStartedAt).coerceIn(0L, 10_000L))
                if (code !in 200..299 || !json.optBoolean("ok"))
                    throw IllegalStateException(json.optString("msg").ifBlank { "Ошибка Kumar Music (HTTP $code)." })
                MessengerDataCache.keyForAction("/jarvis/messenger/music", body)?.let { cacheKey ->
                    try { MessengerDataCache.put(ctx, MessengerLocalCache.accountKey(ctx), cacheKey, json) } catch (_: Exception) { }
                }
                ui.post { if (!closed) callback(json, null) }
            } catch (e: Exception) {
                ui.post { if (!closed) callback(null, e.message ?: "Нет связи с Kumar Music.") }
            } finally { connection?.disconnect() }
        }
    }

    private fun serverBase() = (Brain.prefs(ctx).getString("url", Brain.DEFAULT_SERVER_URL)
        ?: Brain.DEFAULT_SERVER_URL).trim().trimEnd('/')

    private fun button(textValue: String, action: () -> Unit) = TextView(ctx).apply {
        text = textValue; textSize = 13f; gravity = Gravity.CENTER
        setTextColor(Color.WHITE); setPadding(dp(14), dp(10), dp(14), dp(10))
        background = GradientDrawable().apply {
            setColor(Color.argb(40, 255, 255, 255)); cornerRadius = dp(12).toFloat()
            setStroke(dp(1), KumarTheme.alpha(KumarTheme.primary, 90))
        }
        setOnClickListener { action() }
        Glass.pressable(this)
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
    }

    private fun toast(value: String) = GlassToast.show(ctx, value, long = value.length > 40)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
