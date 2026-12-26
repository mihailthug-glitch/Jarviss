@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.kumar.jarvis

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.widget.ImageView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import java.io.File
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Главная: лента Kumar с серверными публикациями, лайками и комментариями. */
class KumarFeedView(private val ctx: Context) : FrameLayout(ctx) {
    private val ui = Handler(Looper.getMainLooper())
    private val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private var attachedMedia: JSONObject? = null
    private val mediaStatus = TextView(ctx).apply { textSize = 11f; setTextColor(Color.rgb(255, 145, 170)); visibility = GONE }
    private val composer = EditText(ctx).apply {
        hint = "Что нового?"
        setTextColor(KumarTheme.text)
        setHintTextColor(KumarTheme.muted)
        textSize = 15f
        maxLines = 6
        background = null
        setPadding(dp(4), dp(10), dp(4), dp(10))
    }
    private val officialToggle = TextView(ctx).apply {
        text = "○  От имени Kumar-Redaction"
        setTextColor(KumarTheme.muted)
        textSize = 12f
        setPadding(dp(4), dp(4), dp(4), dp(8))
        visibility = GONE
        tag = false
        setOnClickListener {
            tag = tag != true
            text = if (tag == true) "●  От имени Kumar-Redaction" else "○  От имени Kumar-Redaction"
        }
    }
    private val composerTools = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; visibility = GONE }
    private val scroll = ScrollView(ctx).apply { clipToPadding = false; isVerticalScrollBarEnabled = false }
    private val onRefreshed = mutableListOf<() -> Unit>()
    var onForwardPost: ((String, String) -> Unit)? = null
    private var cursor = 0L
    private var busy = false
    private var publishing = false

    init {
        setBackgroundColor(KumarTheme.background)
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        addView(root, LayoutParams(-1, -1))
        root.addView(TextView(ctx).apply {
            text = "Главная"
            textSize = 26f
            setTypeface(null, Typeface.BOLD)
            setTextColor(KumarTheme.text)
            setPadding(dp(18), dp(16), dp(18), dp(10))
        })

        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(14), dp(20))
        }
        val compose = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = panel()
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        compose.addView(composer, LinearLayout.LayoutParams(-1, -2))
        composerTools.addView(mediaStatus)
        composerTools.addView(officialToggle)
        composerTools.addView(LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
            addView(button("＋ Фото или видео") { pickMedia() })
            addView(button("Убрать") { attachedMedia = null; mediaStatus.visibility = GONE })
            addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
            addView(button("Опубликовать", true) { publish() })
        })
        compose.addView(composerTools)
        composer.setOnFocusChangeListener { _, focused -> if (focused) composerTools.visibility = VISIBLE }
        composer.setOnClickListener { composerTools.visibility = VISIBLE }
        column.addView(compose, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        column.addView(list)
        scroll.addView(column)
        // The composer must not grab focus (and expand) just because the feed opened.
        isFocusableInTouchMode = true
        root.addView(KumarPull.wrap(scroll) { done -> refresh(done) }, LinearLayout.LayoutParams(-1, 0, 1f))
        scroll.setOnScrollChangeListener { _, _, y, _, old ->
            if (y > old && y + scroll.height >= column.height - dp(240)) more()
        }
        refresh()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun panel() = GradientDrawable().apply {
        setColor(KumarTheme.card)
        cornerRadius = dp(18).toFloat()
    }
    private fun button(label: String, primary: Boolean = false, click: () -> Unit) =
        TextView(ctx).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = 13f
            setTextColor(if (primary) Color.WHITE else KumarTheme.muted)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            if (primary) {
                setTypeface(null, Typeface.BOLD)
                background = GradientDrawable().apply { setColor(KumarTheme.primary); cornerRadius = dp(18).toFloat() }
            }
            setOnClickListener { click() }
            Glass.pressable(this)
        }

    private fun call(data: JSONObject): JSONObject {
        val token = Auth.accessToken(ctx)
        if (token.isBlank()) return JSONObject().put("ok", false).put("msg", "Войди в аккаунт.")
        val base = (Brain.prefs(ctx).getString("url", "https://kumar-os.duckdns.org")
            ?: "https://kumar-os.duckdns.org").trimEnd('/')
        require(base.startsWith("https://", ignoreCase = true)) { "Для ленты требуется HTTPS." }
        val c = URL(base + "/jarvis/feed").openConnection() as HttpURLConnection
        return try {
            c.instanceFollowRedirects = false
            c.requestMethod = "POST"
            c.connectTimeout = 10000
            c.readTimeout = 20000
            c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer " + token)
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(data.toString().toByteArray(Charsets.UTF_8)) }
            val stream = if (c.responseCode in 200..299) c.inputStream else c.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            runCatching { JSONObject(raw) }.getOrElse {
                JSONObject().put("ok", false).put("msg", "Сервер ответил ошибкой HTTP ${c.responseCode}")
            }
        } finally { c.disconnect() }
    }

    private fun uploadMedia(bytes: ByteArray, mime: String): JSONObject {
        val token = Auth.accessToken(ctx)
        require(token.isNotBlank()) { "Войди в аккаунт." }
        val base = (Brain.prefs(ctx).getString("url", "https://kumar-os.duckdns.org")
            ?: "https://kumar-os.duckdns.org").trimEnd('/')
        require(base.startsWith("https://", ignoreCase = true)) { "Для загрузки медиа требуется HTTPS." }
        val c = URL(base + "/jarvis/media/upload").openConnection() as HttpURLConnection
        return try {
            c.instanceFollowRedirects = false
            c.requestMethod = "POST"
            c.connectTimeout = 15000
            c.readTimeout = 90000
            c.doOutput = true
            c.setFixedLengthStreamingMode(bytes.size)
            c.setRequestProperty("Authorization", "Bearer " + token)
            c.setRequestProperty("Content-Type", mime)
            c.outputStream.use { it.write(bytes) }
            val stream = if (c.responseCode in 200..299) c.inputStream else c.errorStream
            val response = JSONObject(stream?.bufferedReader()?.use { it.readText() } ?: "{}")
            if (!response.optBoolean("ok")) error(response.optString("msg", "Не удалось загрузить файл"))
            response.optJSONObject("media") ?: error("Сервер не вернул данные файла")
        } finally { c.disconnect() }
    }

    private fun downloadMedia(media: JSONObject, postId: Long): File {
        val mediaId = media.optString("id")
        val mime = media.optString("mime", "application/octet-stream")
        val ext = when (mime) {
            "image/jpeg" -> ".jpg"
            "image/png" -> ".png"
            "image/webp" -> ".webp"
            "image/gif" -> ".gif"
            "video/webm" -> ".webm"
            "video/quicktime" -> ".mov"
            "video/3gpp" -> ".3gp"
            else -> ".mp4"
        }
        val target = File(ctx.cacheDir, if (mediaId.isNotBlank()) "feed-media-$mediaId$ext" else "feed-legacy-$postId$ext")
        if (target.isFile && target.length() > 0) return target
        val legacy = media.optString("data")
        if (legacy.isNotBlank()) {
            val bytes = Base64.decode(legacy, Base64.DEFAULT)
            require(bytes.isNotEmpty() && bytes.size <= MAX_MEDIA_BYTES) { "Файл недоступен" }
            target.writeBytes(bytes)
            return target
        }
        require(mediaId.matches(Regex("^[0-9a-f]{32}$"))) { "Некорректный файл" }
        val token = Auth.accessToken(ctx)
        require(token.isNotBlank()) { "Войди в аккаунт." }
        val base = (Brain.prefs(ctx).getString("url", "https://kumar-os.duckdns.org")
            ?: "https://kumar-os.duckdns.org").trimEnd('/')
        require(base.startsWith("https://", ignoreCase = true)) { "Для скачивания медиа требуется HTTPS." }
        val c = URL(base + "/jarvis/media/" + mediaId).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.requestMethod = "GET"
            c.connectTimeout = 15000
            c.readTimeout = 90000
            c.setRequestProperty("Authorization", "Bearer " + token)
            if (c.responseCode !in 200..299) error("Не удалось скачать медиа (" + c.responseCode + ")")
            val temp = File(target.parentFile, target.name + ".tmp")
            c.inputStream.use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_MEDIA_BYTES) { "Файл превышает лимит 30 МБ" }
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (temp.length() <= 0) error("Пустой файл")
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            return target
        } finally { c.disconnect() }
    }

    fun refresh(done: (() -> Unit)? = null) {
        done?.let { onRefreshed += it }
        if (busy) return
        busy = true
        if (list.childCount == 0) empty("Загружаю ленту…")
        thread {
            val snap = runCatching { call(JSONObject().put("action", "snapshot")) }.getOrNull()
            val result = runCatching { call(JSONObject().put("action", "feed").put("limit", 20)) }.getOrNull()
            ui.post {
                busy = false
                officialToggle.visibility = if (snap?.optBoolean("admin") == true) VISIBLE else GONE
                if (result?.optBoolean("ok") != true) {
                    val message = result?.optString("msg")?.ifBlank { null } ?: "Не удалось загрузить ленту"
                    if (cursor > 0) GlassToast.show(ctx, message)
                    else { list.removeAllViews(); empty(message) }
                } else {
                    list.removeAllViews()
                    render(result.optJSONArray("posts") ?: JSONArray())
                    cursor = result.optLong("next_before")
                    if (list.childCount == 0) empty("Пока тихо. Опубликуй первую запись.")
                }
                onRefreshed.toList().also { onRefreshed.clear() }.forEach { it() }
            }
        }
    }

    private fun more() {
        if (busy || cursor <= 0) return
        busy = true
        val before = cursor
        thread {
            val result = runCatching { call(JSONObject().put("action", "feed").put("before", before).put("limit", 20)) }.getOrNull()
            ui.post {
                busy = false
                if (result?.optBoolean("ok") == true) {
                    render(result.optJSONArray("posts") ?: JSONArray())
                    cursor = result.optLong("next_before")
                }
            }
        }
    }

    private fun pickMedia() {
        try {
            val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
                addCategory(Intent.CATEGORY_OPENABLE)
            }
            (ctx as? android.app.Activity)?.startActivityForResult(intent, REQUEST_PICK_FEED_MEDIA)
                ?: empty("Не удалось открыть галерею")
        } catch (_: Exception) { empty("Не удалось открыть галерею") }
    }

    fun onMediaPicked(uri: Uri?) {
        if (uri == null) return
        mediaStatus.text = "Загружаю файл на сервер…"
        mediaStatus.visibility = VISIBLE
        thread {
            val result = runCatching {
                val resolver = ctx.contentResolver
                val mime = resolver.getType(uri) ?: "application/octet-stream"
                require(mime.startsWith("image/") || mime.startsWith("video/")) { "Выбери фото или видео." }
                val thumbnailBytes = if (mime.startsWith("video/")) makeVideoThumbnail(uri) else null
                if (mime.startsWith("video/")) require(thumbnailBytes != null) {
                    "Не удалось создать миниатюру видео. Попробуй другой файл."
                }
                val bytes = resolver.openInputStream(uri)?.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(32 * 1024)
                    var total = 0
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        require(total <= MAX_MEDIA_BYTES) { "Файл больше 30 МБ." }
                        out.write(buffer, 0, n)
                    }
                    out.toByteArray()
                } ?: error("Не удалось прочитать файл")
                require(bytes.isNotEmpty()) { "Файл пустой" }
                val uploaded = uploadMedia(bytes, mime)
                if (thumbnailBytes != null) {
                    val thumb = uploadMedia(thumbnailBytes, "image/jpeg")
                    uploaded.put("thumbnail_id", thumb.optString("id"))
                }
                uploaded
            }.fold({ it }, { JSONObject().put("error", it.message ?: "Ошибка загрузки файла") })
            ui.post {
                if (result.has("error")) {
                    attachedMedia = null
                    mediaStatus.text = result.optString("error")
                } else {
                    attachedMedia = result
                    mediaStatus.text = if (result.optString("kind") == "video") "🎬 Видео загружено в хранилище" else "🖼 Фото загружено в хранилище"
                }
                mediaStatus.visibility = VISIBLE
            }
        }
    }

    private fun makeVideoThumbnail(uri: Uri): ByteArray? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(ctx, uri)
            val frame = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return null
            val scaled = if (frame.width > 640) {
                Bitmap.createScaledBitmap(frame, 640, (frame.height * 640f / frame.width).toInt().coerceAtLeast(1), true)
            } else frame
            java.io.ByteArrayOutputStream().use { output ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 78, output)
                if (scaled !== frame) scaled.recycle()
                frame.recycle()
                output.toByteArray().takeIf { it.isNotEmpty() && it.size <= 512 * 1024 }
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun publish() {
        val text = composer.text.toString().trim()
        if (text.isBlank() && attachedMedia == null) { composer.error = "Напиши текст или прикрепи медиа"; return }
        val asKumar = officialToggle.tag == true
        if (publishing) return
        publishing = true
        GlassToast.show(ctx, "Публикую…")
        thread {
            val result = runCatching {
                call(JSONObject().put("action", "create").put("text", text).put("as_kumar", asKumar).apply { attachedMedia?.let { put("media", it) } })
            }.fold({ it }, { JSONObject().put("ok", false).put("msg", "Нет связи с сервером: ${it.message}") })
            ui.post {
                publishing = false
                if (result.optBoolean("ok")) {
                    composer.setText("")
                    attachedMedia = null
                    mediaStatus.visibility = GONE
                    officialToggle.tag = false
                    officialToggle.text = "○  От имени Kumar-Redaction"
                    composerTools.visibility = GONE
                    composer.clearFocus()
                    refresh()
                } else GlassDialog.Builder(ctx).setTitle("Не удалось опубликовать")
                    .setMessage(result.optString("msg").ifBlank { "Сервер не объяснил причину." })
                    .setPositiveButton("Понятно").show()
            }
        }
    }

    private fun render(rows: JSONArray) {
        for (i in 0 until rows.length()) {
            val p = rows.optJSONObject(i) ?: continue
            val a = p.optJSONObject("author") ?: JSONObject()
            val official = p.optBoolean("official")
            val verified = a.optBoolean("verified") || official
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = panel()
                setPadding(dp(14), dp(14), dp(14), dp(6))
            }
            card.addView(header(a, official, verified, p.optLong("created_ts")))
            val body = p.optString("body")
            if (body.isNotBlank()) card.addView(TextView(ctx).apply {
                text = body
                textSize = 15f
                setLineSpacing(0f, 1.2f)
                setTextColor(KumarTheme.text)
                setPadding(0, 0, 0, dp(10))
            })
            val media = p.optJSONObject("media")
            if (media != null) {
                if (media.optString("kind") == "image") {
                    val imageView = ImageView(ctx).apply {
                        adjustViewBounds = true
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        maxHeight = dp(340)
                    }
                    card.addView(imageView, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                    thread {
                        val bitmap = runCatching {
                            val file = downloadMedia(media, p.optLong("id"))
                            decodeScaled(file)
                        }.getOrNull()
                        ui.post { if (bitmap != null && imageView.parent != null) imageView.setImageBitmap(bitmap) }
                    }
                } else {
                    val videoBox = FrameLayout(ctx).apply {
                        background = panel()
                        minimumHeight = dp(210)
                    }
                    val thumbnailView = ImageView(ctx).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        visibility = if (media.optString("thumbnail_id").isNotBlank()) VISIBLE else GONE
                    }
                    videoBox.addView(thumbnailView, FrameLayout.LayoutParams(-1, -1))
                    card.addView(videoBox, LinearLayout.LayoutParams(-1, dp(230)).apply {
                        bottomMargin = dp(10)
                    })
                    thread {
                        val thumbFile = runCatching {
                            val thumbId = media.optString("thumbnail_id")
                            if (thumbId.isBlank()) null else downloadMedia(
                                JSONObject().put("id", thumbId).put("mime", "image/jpeg").put("kind", "image"),
                                p.optLong("id")
                            )
                        }.getOrNull()
                        val thumbBitmap = thumbFile?.let { runCatching { decodeScaled(it) }.getOrNull() }
                        ui.post {
                            if (thumbBitmap != null && thumbnailView.parent != null) thumbnailView.setImageBitmap(thumbBitmap)
                        }
                    }
                    val play = TextView(ctx).apply {
                        text = "▶"
                        textSize = 34f
                        gravity = Gravity.CENTER
                        setTextColor(Color.WHITE)
                    }
                    videoBox.addView(play, FrameLayout.LayoutParams(-1, -1))
                    play.setOnClickListener {
                    play.isEnabled = false
                    play.text = "…"
                    thread {
                        val mediaId = media.optString("id")
                        val token = Auth.accessToken(ctx)
                        val base = (Brain.prefs(ctx).getString("url", "https://kumar-os.duckdns.org")
                            ?: "https://kumar-os.duckdns.org").trimEnd('/')
                        val legacyFile = if (mediaId.isBlank()) {
                            runCatching { downloadMedia(media, p.optLong("id")) }.getOrNull()
                        } else null
                        ui.post {
                            if (videoBox.parent == null) return@post
                            if (mediaId.isBlank() && legacyFile == null) {
                                videoBox.addView(TextView(ctx).apply {
                                    text = "Не удалось загрузить видео"
                                    gravity = Gravity.CENTER
                                    setTextColor(Color.WHITE)
                                }, FrameLayout.LayoutParams(-1, -1))
                                return@post
                            }
                            val dataSourceFactory = if (mediaId.isNotBlank()) {
                                DefaultHttpDataSource.Factory().setDefaultRequestProperties(
                                    mapOf("Authorization" to "Bearer $token")
                                )
                            } else null
                            val builder = ExoPlayer.Builder(ctx)
                            if (dataSourceFactory != null) {
                                builder.setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
                            }
                            val player = builder.build()
                            val playerView = PlayerView(ctx).apply {
                                this.player = player
                                useController = true
                                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                                setShutterBackgroundColor(Color.TRANSPARENT)
                            }
                            player.addListener(object : Player.Listener {
                                override fun onPlaybackStateChanged(playbackState: Int) {
                                    if (playbackState == Player.STATE_READY) {
                                        ui.post { thumbnailView.visibility = GONE }
                                    }
                                }
                            })
                            val videoUri = if (mediaId.isNotBlank()) {
                                Uri.parse("$base/jarvis/media/$mediaId")
                            } else Uri.fromFile(legacyFile!!)
                            player.setMediaItem(MediaItem.fromUri(videoUri))
                            player.prepare()
                            player.playWhenReady = true
                            videoBox.removeView(play)
                            videoBox.addView(playerView, FrameLayout.LayoutParams(-1, -1))
                            playerView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                                override fun onViewAttachedToWindow(v: View) = Unit
                                override fun onViewDetachedFromWindow(v: View) {
                                    player.release()
                                    playerView.player = null
                                    playerView.removeOnAttachStateChangeListener(this)
                                }
                            })
                        }
                    }
                    }
                }
            }
            val liked = booleanArrayOf(p.optBoolean("liked"))
            val likes = intArrayOf(p.optInt("likes"))
            card.addView(LinearLayout(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL
                lateinit var like: TextView
                fun paintLike() {
                    like.text = (if (liked[0]) "♥  " else "♡  ") + likes[0]
                    like.setTextColor(if (liked[0]) KumarTheme.accent else KumarTheme.muted)
                }
                fun flip() {
                    liked[0] = !liked[0]
                    likes[0] += if (liked[0]) 1 else -1
                    paintLike()
                }
                like = button("") {
                    flip()
                    thread {
                        val ok = runCatching {
                            call(JSONObject().put("action", "like").put("post_id", p.optLong("id"))).optBoolean("ok")
                        }.getOrDefault(false)
                        if (!ok) ui.post { flip() }
                    }
                }
                paintLike()
                addView(like)
                addView(button("💬  " + p.optInt("comments")) { comments(p.optLong("id")) })
                addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                addView(button("Переслать") {
                    val author = a.optString("name", "Пользователь Kumar")
                    val forward = onForwardPost
                    if (forward == null) GlassToast.show(ctx, "Чаты ещё не готовы")
                    else forward(author, body)
                })
                if (p.optBoolean("can_delete")) {
                    addView(button("Удалить") {
                        confirmDeletePost(p.optLong("id"))
                    })
                }
            })
            list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
    }

    private fun confirmDeletePost(postId: Long) {
        if (postId <= 0) return
        GlassDialog.Builder(ctx)
            .setTitle("Удалить публикацию?")
            .setMessage("Запись исчезнет из ленты и профиля. Это действие нельзя отменить.")
            .setNegativeButton("Отмена")
            .setPositiveButton("Удалить") { _, _ ->
                thread {
                    val result = runCatching {
                        call(JSONObject().put("action", "delete").put("post_id", postId))
                    }.getOrNull()
                    ui.post {
                        if (result?.optBoolean("ok") == true) {
                            GlassToast.show(ctx, "Публикация удалена")
                            refresh()
                        } else {
                            val message = result?.optString("msg").orEmpty().ifBlank { "Не удалось удалить публикацию" }
                            GlassToast.show(ctx, message)
                        }
                    }
                }
            }
            .show()
    }

    private fun header(author: JSONObject, official: Boolean, verified: Boolean, created: Long) = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, dp(10))
        val name = author.optString("name", "Пользователь")
        val avatar = FrameLayout(ctx).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(KumarTheme.primary) }
            clipToOutline = true
            addView(TextView(ctx).apply {
                text = name.trim().take(1).uppercase().ifBlank { "K" }
                textSize = 16f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
            }, FrameLayout.LayoutParams(-1, -1))
            val photo = author.optJSONObject("avatar_photo")?.optString("data").orEmpty()
            if (photo.isNotBlank()) {
                val image = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                addView(image, FrameLayout.LayoutParams(-1, -1))
                thread {
                    val bitmap = runCatching {
                        val bytes = Base64.decode(photo, Base64.DEFAULT)
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    }.getOrNull()
                    if (bitmap != null) ui.post { image.setImageBitmap(bitmap) }
                }
            }
        }
        addView(avatar, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(10) })
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(ctx).apply {
                text = VerifiedBadge.name(ctx, name, verified)
                textSize = 14.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(KumarTheme.text)
                if (verified) setOnClickListener {
                    GlassDialog.Builder(ctx).setMessage(VerifiedBadge.INFO).setPositiveButton("Понятно").show()
                }
            })
            addView(TextView(ctx).apply {
                text = listOf(if (official) "Официальный аккаунт" else "", ago(created))
                    .filter { it.isNotBlank() }.joinToString(" · ")
                textSize = 11.5f
                setTextColor(KumarTheme.muted)
            })
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun ago(seconds: Long): String {
        if (seconds <= 0) return ""
        val passed = (System.currentTimeMillis() / 1000 - seconds).coerceAtLeast(0)
        return when {
            passed < 60 -> "только что"
            passed < 3600 -> "${passed / 60} мин назад"
            passed < 86400 -> "${passed / 3600} ч назад"
            else -> java.text.SimpleDateFormat("d MMM", java.util.Locale("ru")).format(java.util.Date(seconds * 1000))
        }
    }

    /** Photos from a camera are far larger than the screen; decoding them in full stalls scrolling. */
    private fun decodeScaled(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1080) sample *= 2
        return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    fun openPost(postId: Long) {
        if (postId <= 0) return
        busy = true
        list.removeAllViews()
        empty("Открываю публикацию…")
        thread {
            val result = runCatching { call(JSONObject().put("action", "post").put("post_id", postId)) }.getOrNull()
            ui.post {
                busy = false
                list.removeAllViews()
                if (result?.optBoolean("ok") == true) {
                    val rows = JSONArray().put(result.optJSONObject("post") ?: JSONObject())
                    render(rows)
                } else {
                    empty(result?.optString("msg") ?: "Не удалось открыть публикацию.")
                }
            }
        }
    }

    private fun comments(id: Long) {
        thread {
            val result = runCatching { call(JSONObject().put("action", "comments").put("post_id", id)) }.getOrNull()
            ui.post {
                val rows = result?.optJSONArray("comments") ?: JSONArray()
                val commentsList = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(2), dp(2), dp(2), dp(6))
                }
                if (rows.length() == 0) {
                    commentsList.addView(TextView(ctx).apply {
                        text = "Комментариев пока нет. Будь первым."
                        setTextColor(KumarTheme.muted)
                        textSize = 13f
                        setPadding(dp(4), dp(12), dp(4), dp(18))
                    })
                } else {
                    for (i in 0 until rows.length()) {
                        val row = rows.optJSONObject(i) ?: continue
                        val author = row.optJSONObject("author")?.optString("name").orEmpty().ifBlank { "Пользователь" }
                        val item = LinearLayout(ctx).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(dp(12), dp(10), dp(12), dp(10))
                            background = GradientDrawable().apply {
                                setColor(KumarTheme.alpha(KumarTheme.card, 230))
                                cornerRadius = dp(14).toFloat()
                                setStroke(dp(1), KumarTheme.alpha(KumarTheme.divider, 170))
                            }
                        }
                        item.addView(TextView(ctx).apply {
                            text = author
                            textSize = 12.5f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(KumarTheme.accent)
                        })
                        item.addView(TextView(ctx).apply {
                            text = row.optString("text")
                            textSize = 13f
                            setTextColor(KumarTheme.text)
                            setPadding(0, dp(4), 0, 0)
                        })
                        commentsList.addView(item, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
                    }
                }
                val commentScroll = ScrollView(ctx).apply {
                    isFillViewport = true
                    addView(commentsList)
                }
                val input = EditText(ctx).apply {
                    hint = "Написать комментарий…"
                    minLines = 1
                    maxLines = 4
                    textSize = 14f
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    Glass.styleField(this)
                }
                val box = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(commentScroll, LinearLayout.LayoutParams(-1, dp(270)))
                    addView(input, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
                }
                GlassDialog.Builder(ctx).bottom().setTitle("Комментарии").setView(box)
                    .setNegativeButton("Закрыть")
                    .setPositiveButtonStayOpen("Отправить") { dialog, _ ->
                        val comment = input.text.toString().trim()
                        if (comment.isBlank()) {
                            input.error = "Напиши комментарий"
                            return@setPositiveButtonStayOpen
                        }
                        input.isEnabled = false
                        thread {
                            val posted = runCatching {
                                call(JSONObject().put("action", "comment").put("post_id", id).put("text", comment))
                            }.getOrNull()
                            ui.post {
                                input.isEnabled = true
                                if (posted?.optBoolean("ok") == true) {
                                    (dialog as? android.app.Dialog)?.dismiss()
                                    GlassToast.show(ctx, "Комментарий отправлен")
                                    refresh()
                                } else {
                                    GlassToast.show(ctx, posted?.optString("msg").orEmpty().ifBlank { "Не удалось отправить комментарий" })
                                }
                            }
                        }
                    }.show()
            }
        }
    }

    companion object {
        const val REQUEST_PICK_FEED_MEDIA = 7412
        private const val MAX_MEDIA_BYTES = 30 * 1024 * 1024
    }

    private fun empty(message: String) {
        list.addView(TextView(ctx).apply {
            text = message; gravity = Gravity.CENTER
            setTextColor(Color.LTGRAY); setPadding(dp(12), dp(30), dp(12), dp(30))
        })
    }
}
