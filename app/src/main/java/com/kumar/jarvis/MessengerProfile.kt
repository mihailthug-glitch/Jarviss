package com.kumar.jarvis

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.text.util.Linkify
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * Profile 2.0: one screen for your own profile and other people's.
 * Everything shown comes from the server; missing server features are said so, never imitated.
 */

private val TABS = listOf("Публикации", "Медиа", "Вложения", "Обо мне")
private val ONLINE_GREEN = Color.rgb(52, 211, 120)
private val VIOLET = Color.rgb(139, 92, 246)

/** What one visible profile knows. Re-rendered from here after every server answer. */
internal class ProfileState(val userId: Long, val own: Boolean, val column: LinearLayout) {
    var user = JSONObject()
    var relation: JSONObject? = null
    var relationError: String? = null
    var offline = false
    var tab = 0
    var shared: List<JSONObject>? = null
    var sharedNote = ""
    var sharedLoading = false
}

// ---------------------------------------------------------------- loading

internal fun MessengerView.showUserProfile(userId: Long) {
    if (userId == 0L) return
    closeUserProfile()
    val overlay = FrameLayout(context).apply { setBackgroundColor(pal.bg); isClickable = true }
    val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 0, 0, dp(24))
    }
    overlay.addView(ScrollView(context).apply { isFillViewport = true; addView(column) }, FrameLayout.LayoutParams(-1, -1))
    peerProfileOverlay = overlay
    addView(overlay, FrameLayout.LayoutParams(-1, -1))
    overlay.bringToFront()
    Glass.appear(overlay, 24)

    val state = ProfileState(userId, false, column)
    fun alive() = peerProfileOverlay === overlay
    fun load() {
        profileNotice(state, "Загружаю профиль…", null)
        apiRequestCached(JSONObject().put("view", true).put("section", "profile").put("user_id", userId)) { data, error ->
            if (!alive()) return@apiRequestCached
            val user = data?.optJSONObject("user")
            if (user == null) {
                profileNotice(state, error ?: "Профиль не найден.") { load() }
                return@apiRequestCached
            }
            state.user = user
            state.offline = data.optBoolean("_cache_offline")
            renderProfile(state)
        }
        loadRelation(state, ::alive, cached = true)
    }
    load()
}

internal fun MessengerView.loadOwnProfileScreen() {
    val column = profileColumn ?: return
    profileRoot?.setBackgroundColor(pal.bg)
    val generation = ++profileGeneration
    val state = ProfileState(0L, true, column).also { it.tab = ownProfileTab }
    if (!profileLoaded) profileNotice(state, "Загружаю профиль Kumar…", null)
    apiRequestCached(JSONObject().put("view", true).put("section", "profile")) { data, error ->
        if (generation != profileGeneration) return@apiRequestCached
        val user = data?.optJSONObject("user")
        if (user == null) {
            if (profileLoaded) toast(error ?: "Не удалось обновить профиль.")
            else profileNotice(state, error ?: "Не удалось загрузить профиль.") { loadOwnProfileScreen() }
            return@apiRequestCached
        }
        state.user = user
        state.offline = data.optBoolean("_cache_offline")
        ownProfileChanged(user)
        renderProfile(state)
        profileLoaded = true
    }
}

private fun MessengerView.loadRelation(state: ProfileState, alive: () -> Boolean, cached: Boolean) {
    val body = JSONObject().put("view", true).put("section", "relation").put("target", state.userId)
    val done: (JSONObject?, String?) -> Unit = done@{ data, error ->
        if (!alive()) return@done
        val relation = data?.optJSONObject("relation")
        if (relation != null) { state.relation = relation; state.relationError = null }
        else state.relationError = error ?: "Сервер не сообщил статус."
        if (state.user.length() > 0) renderProfile(state)
    }
    if (cached) apiRequestCached(body, done) else apiRequest(body, callback = done)
}

private fun MessengerView.profileNotice(state: ProfileState, text: String, retry: (() -> Unit)?) {
    state.column.removeAllViews()
    if (!state.own) state.column.addView(flatIcon(R.drawable.ic_back, "Назад") { closeUserProfile() },
        LinearLayout.LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(8); topMargin = dp(8) })
    state.column.addView(tv(text, 14f, pal.muted).apply {
        gravity = Gravity.CENTER
        setPadding(dp(24), dp(72), dp(24), dp(16))
    })
    if (retry != null) state.column.addView(Glass.pillButton(context, "Повторить", true) { retry() },
        LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL })
}

// ---------------------------------------------------------------- screen

private fun MessengerView.renderProfile(state: ProfileState) {
    val column = state.column
    column.removeAllViews()
    val user = state.user
    profileHeader(state)
    if (state.offline) column.addView(tv("Нет связи — показана сохранённая копия.", 11.5f, pal.muted).apply {
        gravity = Gravity.CENTER
    }, block())
    profileActions(state)
    profileInfo(state)
    musicCard(state)
    marketShowcase(state)
    profileTabs(state)
}

private fun MessengerView.block(top: Int = 10) = LinearLayout.LayoutParams(-1, -2).apply {
    leftMargin = dp(12); rightMargin = dp(12); topMargin = dp(top)
}

private fun MessengerView.card() = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(dp(16), dp(14), dp(16), dp(14))
    background = round(pal.panel, 20, pal.stroke)
}

private fun MessengerView.profileHeader(state: ProfileState) {
    val user = state.user
    val name = user.optString("name").ifBlank { "Пользователь" }
    val accent = profileThemeColor(user.optJSONObject("market")?.optJSONObject("theme")?.optString("value").orEmpty())
        .takeIf { it != 0 } ?: KumarTheme.primary
    val header = FrameLayout(context).apply { clipChildren = false; clipToPadding = false }

    val cover = profilePhoto(user.optJSONObject("cover_photo"))
    val coverBox = FrameLayout(context).apply {
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(accent, Color.rgb(46, 27, 84), KumarTheme.background))
    }
    if (cover != null) coverBox.addView(ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setImageBitmap(cover)
        contentDescription = "Обложка профиля"
        setOnClickListener { showPhoto(cover) }
    }, FrameLayout.LayoutParams(-1, -1))
    coverBox.addView(View(context).apply {
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.argb(30, 0, 0, 0), Color.TRANSPARENT, pal.bg))
        isClickable = false
    }, FrameLayout.LayoutParams(-1, -1))
    header.addView(coverBox, FrameLayout.LayoutParams(-1, dp(178)))

    user.optJSONObject("market")?.optJSONObject("effect")?.optString("value")?.takeIf { it.isNotBlank() }?.let {
        header.addView(marketEffectView(it), FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            .apply { topMargin = dp(14) })
    }

    fun coverButton(res: Int, label: String, gravity: Int, action: () -> Unit) {
        val button = flatIcon(res, label, Color.WHITE, action).apply {
            background = round(Color.argb(140, 10, 4, 8), 24)
        }
        header.addView(button, FrameLayout.LayoutParams(dp(44), dp(44), gravity).apply {
            setMargins(dp(10), dp(10), dp(10), 0)
        })
    }
    if (!state.own) coverButton(R.drawable.ic_back, "Назад", Gravity.TOP or Gravity.START) { closeUserProfile() }
    else header.addView(chip("Обложка", pal.text) { coverMenu(cover != null) },
        FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(12), dp(12), 0) })

    val photo = profilePhoto(user.optJSONObject("avatar_photo"))
    val avatar = marketAvatarView(user, name.trim().take(1).uppercase(), 104)
    avatar.contentDescription = if (photo != null) "Открыть фото профиля" else "Фото профиля"
    avatar.setOnClickListener {
        when {
            photo != null -> showPhoto(photo)
            state.own -> pickProfileImage()
        }
    }
    header.addView(avatar, FrameLayout.LayoutParams(dp(104), dp(104), Gravity.START or Gravity.TOP).apply {
        leftMargin = dp(16); topMargin = dp(122)
    })
    state.column.addView(header, LinearLayout.LayoutParams(-1, dp(228)))

    val identity = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val marks = marketBadge(user)
    identity.addView(tv(if (marks.isBlank()) name else "$name $marks", 23f, marketNameColor(user), true).apply {
        maxLines = 2; ellipsize = TextUtils.TruncateAt.END
    })
    val username = user.optString("username").trim()
    if (username.isNotBlank()) identity.addView(tv("@$username", 14f, pal.muted))
    val online = user.optBoolean("online")
    identity.addView(tv(if (online) "● В сети" else "Не в сети", 12.5f, if (online) ONLINE_GREEN else pal.muted, online))
    val title = user.optString("custom_title").ifBlank { user.optString("donor_label") }
    if (title.isNotBlank()) identity.addView(tv(title, 12f, pal.accent, true))
    val kumarId = user.optString("kumar_id")
    if (kumarId.isNotBlank()) identity.addView(chip("Kumar ID $kumarId  ⧉", pal.muted) { copyText("Kumar ID", kumarId) },
        LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
    state.column.addView(identity, block(4))
}

private fun MessengerView.chip(label: String, color: Int, action: () -> Unit) =
    tv(label, 12f, color, true).apply {
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = round(pal.panel, 16, pal.stroke)
        setOnClickListener { action() }
        Glass.pressable(this)
    }

private fun MessengerView.button(label: String, primary: Boolean, action: () -> Unit) =
    Glass.pillButton(context, label, primary, action).apply {
        textSize = 12f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

private fun MessengerView.profileActions(state: ProfileState) {
    val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    fun add(view: View, weight: Float) {
        row.addView(view, LinearLayout.LayoutParams(if (weight > 0) 0 else -2, -2, weight).apply {
            if (row.childCount > 0) leftMargin = dp(8)
        })
    }
    val kumarId = state.user.optString("kumar_id")
    val isSelf = state.own || (kumarId.isNotBlank() && kumarId == ownProfile?.optString("kumar_id"))
    if (state.own) {
        add(button("Изменить профиль", true) { showEditProfile(state.user) }, 1f)
        add(button("Поделиться", false) { showShareProfile(state.user) }, 0f)
        add(button("⋯", false) { ownMenu(state.user) }, 0f)
    } else if (isSelf) {
        add(button("Это ваш профиль", false) { closeUserProfile(); onOpenProfile?.invoke() }, 1f)
        add(button("Поделиться", false) { showShareProfile(state.user) }, 0f)
    } else {
        add(friendButton(state), 1f)
        val inThisChat = activeConversation?.optJSONObject("peer")?.optLong("id", 0L) == state.userId
        if (state.relation?.optBoolean("blocked") != true) add(button(if (inThisChat) "В чат" else "Написать", false) {
            closeUserProfile()
            if (!inThisChat) openDm(state.userId)
        }, 0f)
        add(button("⋯", false) { peerMenu(state) }, 0f)
    }
    state.column.addView(row, block(12))
    val relation = state.relation ?: return
    if (isSelf) return
    val hints = listOfNotNull(
        "Подписан на вас".takeIf { relation.optBoolean("followed_by") },
        "Вы подписаны".takeIf { relation.optBoolean("following") },
    )
    if (hints.isNotEmpty()) state.column.addView(tv(hints.joinToString("  ·  "), 11.5f, pal.muted), block(6))
}

/** The single primary button: its label is the current relationship. */
private fun MessengerView.friendButton(state: ProfileState): TextView {
    val relation = state.relation
    if (relation == null) return if (state.relationError == null) button("Проверяю статус…", false) {}
        else button("Статус не загружен · Повторить", false) {
            loadRelation(state, { state.column.isAttachedToWindow }, cached = false)
        }
    return when {
        relation.optBoolean("blocked_by_me") -> button("Разблокировать", false) {
            relationAction(state, "unblock", "Пользователь разблокирован.")
        }
        relation.optBoolean("blocked") -> button("Взаимодействие ограничено", false) {
            toast("Между аккаунтами есть блокировка.")
        }
        relation.optBoolean("friends") -> button("✓ Вы друзья", false) {
            confirm("Удалить из друзей?", "Удалить") { relationAction(state, "friend_remove", "Удалён из друзей.") }
        }
        relation.optBoolean("pending_out") -> button("Заявка отправлена", false) { toast("Заявка ждёт ответа.") }
        relation.optBoolean("pending_in") -> button("Принять заявку", true) {
            relationAction(state, "friend_accept", "Теперь вы друзья!", relation.optString("request_id"))
        }
        else -> button("＋ ДОБАВИТЬ В ДРУЗЬЯ", true) { relationAction(state, "friend_request", "Заявка отправлена.") }
    }
}

private fun MessengerView.relationAction(state: ProfileState, action: String, success: String, requestId: String = "") {
    val key = "$action:${state.userId}"
    if (!profileActionsInFlight.add(key)) return
    val body = JSONObject().put("action", action).put("target", state.userId)
    if (requestId.isNotBlank()) body.put("request_id", requestId)
    apiRequest(body) { _, error ->
        profileActionsInFlight.remove(key)
        if (error != null) { toast(error); return@apiRequest }
        toast(success)
        val alive = { state.column.isAttachedToWindow }
        loadRelation(state, alive, cached = false)
        // Counters changed on the server too.
        apiRequest(JSONObject().put("view", true).put("section", "profile").put("user_id", state.userId)) { data, _ ->
            val user = data?.optJSONObject("user")
            if (user != null && alive()) { state.user = user; renderProfile(state) }
        }
    }
}

private fun MessengerView.confirm(title: String, yes: String, action: () -> Unit) {
    GlassDialog.Builder(context).setTitle(title)
        .setPositiveButton(yes) { _, _ -> action() }
        .setNegativeButton("Отмена").show()
}

private fun MessengerView.menu(title: String, items: List<Pair<String, () -> Unit>>) {
    GlassDialog.Builder(context).setTitle(title).bottom()
        .setItems(items.map { it.first }.toTypedArray()) { _, index -> items[index].second() }
        .show()
}

private fun MessengerView.peerMenu(state: ProfileState) {
    val user = state.user
    val relation = state.relation
    val kumarId = user.optString("kumar_id")
    val items = mutableListOf<Pair<String, () -> Unit>>()
    if (relation != null && !relation.optBoolean("blocked")) {
        if (relation.optBoolean("following")) items += "Отписаться" to { relationAction(state, "unfollow", "Подписка отменена.") }
        else items += "Подписаться" to { relationAction(state, "follow", "Подписка оформлена.") }
    }
    items += "Поделиться профилем" to { showShareProfile(user) }
    if (kumarId.isNotBlank()) items += "Скопировать ID" to { copyText("Kumar ID", kumarId) }
    if (relation != null) {
        if (relation.optBoolean("blocked_by_me")) items += "Разблокировать" to { relationAction(state, "unblock", "Пользователь разблокирован.") }
        else items += "Заблокировать" to {
            confirm("Заблокировать пользователя?", "Заблокировать") { relationAction(state, "block", "Пользователь заблокирован.") }
        }
    }
    menu(user.optString("name").ifBlank { "Профиль" }, items)
}

private fun MessengerView.ownMenu(user: JSONObject) {
    val items = mutableListOf<Pair<String, () -> Unit>>(
        "Сменить фото" to { pickProfileImage() },
        "Настройки" to { showSettings() },
    )
    val kumarId = user.optString("kumar_id")
    if (kumarId.isNotBlank()) items += "Скопировать ID" to { copyText("Kumar ID", kumarId) }
    if (user.optJSONObject("avatar_photo") != null) items += "Удалить фото" to { profileRemove("remove_avatar", "Фото удалено.") }
    menu("Мой профиль", items)
}

private fun MessengerView.coverMenu(hasCover: Boolean) {
    if (!hasCover) { pickProfileCover(); return }
    menu("Обложка", listOf(
        "Выбрать другую" to { pickProfileCover() },
        "Убрать обложку" to { profileRemove("remove_cover", "Обложка удалена.") },
    ))
}

private fun MessengerView.profileRemove(flag: String, success: String) {
    apiRequest(JSONObject().put("action", "profile_update").put(flag, true)) { _, error ->
        if (error != null) toast(error) else { toast(success); refreshProfileAppearance() }
    }
}

// ---------------------------------------------------------------- info, stats, lists

private fun MessengerView.profileInfo(state: ProfileState) {
    val user = state.user
    val info = card()
    val bio = user.optString("bio")
    if (bio.isNotBlank() || state.own) info.addView(tv(bio.ifBlank { "Расскажи о себе — нажми «Изменить профиль»." },
        14f, if (bio.isBlank()) pal.muted else pal.text).apply {
        setPadding(0, 0, 0, dp(12))
        if (bio.isNotBlank()) { Linkify.addLinks(this, Linkify.WEB_URLS); setLinkTextColor(pal.accent) }
    })
    val stats = LinearLayout(context)
    fun stat(key: String, label: String, action: () -> Unit) {
        stats.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(6))
            addView(tv(user.optInt(key).toString(), 18f, pal.text, true))
            addView(tv(label, 11f, pal.muted))
            setOnClickListener { action() }
            Glass.pressable(this)
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }
    stat("posts_count", "публикации") { state.tab = 0; keepTab(state); renderProfile(state) }
    stat("followers_count", "подписчики") { showPeople(state, "followers", "Подписчики") }
    stat("following_count", "подписки") { showPeople(state, "following", "Подписки") }
    stat("friends_count", "друзья") { showPeople(state, "friends", "Друзья") }
    info.addView(stats)
    state.column.addView(info, block())
}

private fun MessengerView.showPeople(state: ProfileState, section: String, title: String) {
    val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    list.addView(tv("Загружаю…", 13f, pal.muted))
    val dialog = GlassDialog.Builder(context).setTitle(title).bottom().setView(list).setNegativeButton("Закрыть").create()
    dialog.show()
    val target = if (state.own) ProfileLinks.userId(state.user.optString("kumar_id")) else state.userId
    val body = JSONObject().put("view", true).put("section", section).put("limit", 100)
    if (target != null) body.put("target", target)
    apiRequestCached(body) { data, error ->
        if (!dialog.isShowing) return@apiRequestCached
        list.removeAllViews()
        val rows = data?.optJSONArray(section)
        if (rows == null) { list.addView(tv(error ?: "Список недоступен.", 13f, pal.muted)); return@apiRequestCached }
        if (rows.length() == 0) list.addView(tv("Пока никого нет.", 13f, pal.muted))
        for (i in 0 until rows.length()) {
            val person = rows.optJSONObject(i) ?: continue
            val id = person.optLong("id", ProfileLinks.userId(person.optString("kumar_id")) ?: 0L)
            val name = person.optString("name").ifBlank { "Пользователь" }
            val row = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(7), 0, dp(7))
                setOnClickListener { if (id != 0L) { dialog.dismiss(); openProfileFromList(id) } }
                Glass.pressable(this)
            }
            row.addView(marketAvatarView(person, name.take(1).uppercase(), 42), LinearLayout.LayoutParams(dp(42), dp(42)))
            row.addView(tv(name, 14f, pal.text, true).apply {
                setPadding(dp(12), 0, 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, -2, 1f))
            list.addView(row)
        }
    }
}

private fun MessengerView.openProfileFromList(userId: Long) {
    // The overlay lives inside the Messenger tab, so switch there first.
    openMessengerTab?.invoke()
    showUserProfile(userId)
}

// ---------------------------------------------------------------- music and Market

private fun MessengerView.musicCard(state: ProfileState) {
    val market = state.user.optJSONObject("market")?.optJSONObject("music")
    val music = state.user.optJSONObject("intro_music")
    if (music == null && !state.own && market == null) return
    val card = card().apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    val title = market?.optString("title")?.ifBlank { market.optString("value") }.orEmpty()
    val playable = music != null && music.optString("data").isNotBlank() && (state.own || music.optBoolean("enabled", true))
    val play = tv("▶", 16f, Color.WHITE, true).apply {
        gravity = Gravity.CENTER
        background = round(if (playable) KumarTheme.primary else pal.stroke, 22)
        contentDescription = "Слушать приветствие"
    }
    if (playable) play.setOnClickListener { toggleGreeting(state, music!!, play) }
    card.addView(play, LinearLayout.LayoutParams(dp(44), dp(44)))
    val text = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
    text.addView(tv(title.ifBlank { "Музыкальное приветствие" }, 13.5f, pal.text, true).apply {
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
    })
    val seconds = (music?.optInt("duration_ms", 5000) ?: 0) / 1000
    text.addView(tv(when {
        music == null -> "Фрагмент не добавлен"
        !music.optBoolean("enabled", true) -> "Выключено для гостей · 0:0$seconds"
        else -> "0:0$seconds"
    }, 11.5f, pal.muted))
    card.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
    if (state.own) card.addView(chip(if (music == null) "Добавить" else "Изменить", pal.text) {
        if (music == null) pickProfileMusic() else menu("Приветствие", listOf(
            "Сменить фрагмент" to { pickProfileMusic() },
            "Удалить" to {
                apiRequest(JSONObject().put("action", "profile_music_update").put("remove", true)) { _, error ->
                    if (error != null) toast(error) else { toast("Музыка профиля удалена."); loadProfile() }
                }
            },
        ))
    })
    state.column.addView(card, block())
}

private fun MessengerView.toggleGreeting(state: ProfileState, music: JSONObject, button: TextView) {
    if (button.text == "■") {
        stopIntroGreeting()
        button.text = "▶"
        return
    }
    try {
        val bytes = Base64.decode(music.optString("data"), Base64.DEFAULT)
        if (bytes.isEmpty() || bytes.size > 120_000) { toast("Фрагмент недоступен."); return }
        val file = File(context.cacheDir, "profile_intro_${state.userId}.mp4")
        file.writeBytes(bytes)
        playIntroGreeting(file)
        button.text = "■"
        if (KumarTheme.animationsEnabled) button.animate().scaleX(1.15f).scaleY(1.15f).setDuration(180)
            .withEndAction { button.animate().scaleX(1f).scaleY(1f).setDuration(180).start() }.start()
        button.postDelayed({ button.text = "▶" }, 5200L)
    } catch (_: Exception) { toast("Не удалось воспроизвести фрагмент.") }
}

private data class ShowcaseItem(val kind: String, val emoji: String, val title: String)

private fun showcaseItems(user: JSONObject): List<ShowcaseItem> {
    val out = mutableListOf<ShowcaseItem>()
    val market = user.optJSONObject("market")
    listOf("frame" to "Рамка", "effect" to "Эффект", "badge" to "Значок", "exclusive" to "Эксклюзив",
        "theme" to "Тема", "color" to "Цвет ника", "avatar" to "Аватар").forEach { (slot, label) ->
        val item = market?.optJSONObject(slot) ?: return@forEach
        out += ShowcaseItem(label, item.optString("emoji"), item.optString("title").ifBlank { item.optString("value") })
    }
    fun addAll(array: JSONArray?, label: String) {
        for (i in 0 until minOf(array?.length() ?: 0, 8)) {
            val item = array?.optJSONObject(i)
            val title = if (item != null) item.optString("title").ifBlank { item.optString("name") }
                else array?.optString(i).orEmpty()
            if (title.isNotBlank()) out += ShowcaseItem(label, item?.optString("emoji").orEmpty(), title)
        }
    }
    addAll(market?.optJSONArray("stickers"), "Стикеры")
    addAll(user.optJSONArray("badges"), "Бейдж")
    addAll(user.optJSONArray("social_achievements"), "Достижение")
    return out
}

private fun MessengerView.marketShowcase(state: ProfileState) {
    val items = showcaseItems(state.user)
    if (items.isEmpty() && !state.own) return
    val card = card()
    card.addView(tv("ВИТРИНА MARKET", 11f, pal.accent, true))
    if (items.isEmpty()) card.addView(tv("Пока ничего не надето.", 12.5f, pal.muted).apply { setPadding(0, dp(6), 0, dp(6)) })
    else {
        val row = LinearLayout(context)
        items.forEach { item ->
            row.addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(10), dp(8), dp(10))
                background = round(pal.bg, 16, KumarTheme.alpha(VIOLET, 140))
                addView(tv(item.emoji.ifBlank { "◆" }, 20f, pal.text).apply { gravity = Gravity.CENTER })
                addView(tv(item.title, 11.5f, pal.text, true).apply {
                    gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                })
                addView(tv(item.kind, 10f, pal.muted).apply { gravity = Gravity.CENTER })
                setOnClickListener {
                    GlassDialog.Builder(context).setTitle(item.title).setMessage(item.kind)
                        .setPositiveButton("Открыть Market") { _, _ -> closeUserProfile(); onOpenMarket?.invoke() }
                        .setNegativeButton("Закрыть").show()
                }
                Glass.pressable(this)
            }, LinearLayout.LayoutParams(dp(104), -2).apply { rightMargin = dp(8) })
        }
        card.addView(android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
    }
    if (state.own) card.addView(button("Открыть Kumar Market", false) { onOpenMarket?.invoke() },
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    state.column.addView(card, block())
}

// ---------------------------------------------------------------- tabs

private fun MessengerView.keepTab(state: ProfileState) {
    if (state.own) ownProfileTab = state.tab
}

private fun MessengerView.profileTabs(state: ProfileState) {
    val strip = LinearLayout(context).apply {
        setPadding(dp(4), dp(4), dp(4), dp(4))
        background = round(pal.panel, 20, pal.stroke)
    }
    TABS.forEachIndexed { index, label ->
        val selected = index == state.tab
        strip.addView(tv(label, 11.5f, if (selected) Color.WHITE else pal.muted, selected).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(dp(2), dp(9), dp(2), dp(9))
            if (selected) background = round(KumarTheme.primary, 16)
            setOnClickListener { if (state.tab != index) { state.tab = index; keepTab(state); renderProfile(state) } }
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }
    state.column.addView(strip, block(14))
    val body = card()
    when (state.tab) {
        0 -> body.addView(tv("Публикации пока нельзя посмотреть в приложении: сервер их сюда не отдаёт.", 13f, pal.muted))
        1, 2 -> sharedTab(state, body, files = state.tab == 2)
        else -> aboutTab(state, body)
    }
    state.column.addView(body, block())
}

private fun MessengerView.sharedTab(state: ProfileState, body: LinearLayout, files: Boolean) {
    if (state.own) {
        body.addView(tv("Фото и файлы из переписки видны в профиле собеседника.", 13f, pal.muted))
        return
    }
    val all = state.shared
    if (all == null) {
        body.addView(tv("Ищу вложения в вашей переписке…", 13f, pal.muted))
        if (!state.sharedLoading) {
            state.sharedLoading = true
            loadSharedMedia(state.userId) { items, note ->
                state.shared = items
                state.sharedNote = note
                state.sharedLoading = false
                if (state.column.isAttachedToWindow) renderProfile(state)
            }
        }
        return
    }
    val items = all.filter { (it.optString("_gallery_kind") == "file") == files }
    if (state.sharedNote.isNotBlank()) body.addView(tv(state.sharedNote, 12f, pal.muted).apply { setPadding(0, 0, 0, dp(8)) })
    if (items.isEmpty()) {
        body.addView(tv(if (files) "Файлов в переписке нет." else "Фото и видео в переписке нет.", 13f, pal.muted))
        return
    }
    if (files) items.forEach { fileRow(body, it) } else mediaGrid(body, items)
}

private fun MessengerView.fileRow(body: LinearLayout, item: JSONObject) {
    val media = item.optJSONObject("media") ?: return
    val date = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
        .format(Date((item.optDouble("created", 0.0) * 1000).toLong()))
    body.addView(tv("📎  " + media.optString("name").ifBlank { "Файл" } + "\n" + date, 13f, pal.text).apply {
        setPadding(0, dp(8), 0, dp(8))
        setOnClickListener {
            if (media.optString("mime").lowercase().startsWith("video/")) {
                showSharedMediaItem(JSONObject(item.toString()).put("_gallery_kind", "video"))
            } else toast("Этот тип файла приложение пока не открывает.")
        }
    })
}

private fun MessengerView.mediaGrid(body: LinearLayout, items: List<JSONObject>) {
    items.chunked(3).forEach { chunk ->
        val row = LinearLayout(context)
        for (i in 0..2) {
            val tile = FrameLayout(context).apply { background = round(pal.bg, 12, pal.stroke); clipToOutline = true }
            val item = chunk.getOrNull(i)
            if (item != null) {
                if (item.optString("_gallery_kind") == "video") {
                    tile.addView(tv("▶", 24f, pal.accent, true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
                } else {
                    val image = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                    tile.addView(image, FrameLayout.LayoutParams(-1, -1))
                    decodeThumbnail(item.optJSONObject("media")?.optString("data").orEmpty(), image)
                }
                tile.setOnClickListener { showSharedMediaItem(item) }
            }
            tile.visibility = if (item == null) View.INVISIBLE else View.VISIBLE
            row.addView(tile, LinearLayout.LayoutParams(0, dp(96), 1f).apply { if (i > 0) leftMargin = dp(4) })
        }
        body.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
    }
}

private fun MessengerView.aboutTab(state: ProfileState, body: LinearLayout) {
    val user = state.user
    fun line(label: String, value: String) {
        if (value.isBlank()) return
        body.addView(tv(label, 10.5f, pal.muted, true))
        body.addView(tv(value, 14f, pal.text).apply { setPadding(0, dp(2), 0, dp(10)); setTextIsSelectable(true) })
    }
    line("Описание", user.optString("bio"))
    line("Username", user.optString("username").let { if (it.isBlank()) "" else "@$it" })
    line("Kumar ID", user.optString("kumar_id"))
    val interests = user.optJSONArray("interests")
    line("Интересы", (0 until (interests?.length() ?: 0)).joinToString(", ") { interests!!.optString(it) })
    val since = user.optDouble("registered_ts", 0.0)
    if (since > 0) line("В Kumar с", SimpleDateFormat("LLLL yyyy", Locale("ru")).format(Date((since * 1000).toLong())))
    if (body.childCount == 0) body.addView(tv("Пока ничего не указано.", 13f, pal.muted))
}

// ---------------------------------------------------------------- sharing and photos

private fun MessengerView.copyText(label: String, value: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
        ?.setPrimaryClip(ClipData.newPlainText(label, value))
    toast("$label скопирован")
}

private fun MessengerView.showShareProfile(user: JSONObject) {
    val id = user.optString("kumar_id")
    if (id.isBlank()) { toast("У профиля нет Kumar ID."); return }
    val link = ProfileLinks.link(id)
    val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
    try {
        val size = 440
        val matrix = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, size, size)
        val pixels = IntArray(size * size) { if (matrix[it % size, it / size]) Color.rgb(16, 10, 13) else Color.WHITE }
        box.addView(ImageView(context).apply {
            setImageBitmap(Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888))
            contentDescription = "QR-код профиля"
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = round(Color.WHITE, 16)
        }, LinearLayout.LayoutParams(dp(200), dp(200)))
    } catch (_: Exception) {
        box.addView(tv("Не удалось построить QR-код.", 13f, pal.muted))
    }
    box.addView(tv("Kumar ID $id", 14f, pal.text, true).apply { setPadding(0, dp(12), 0, dp(10)) })
    box.addView(button("Скопировать ID", false) { copyText("Kumar ID", id) }, LinearLayout.LayoutParams(-1, -2))
    box.addView(button("Скопировать ссылку", false) { copyText("Ссылка", link) },
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    box.addView(button("Отправить…", true) {
        val name = user.optString("name").ifBlank { "Профиль" }
        val share = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "$name в Kumar\nKumar ID: $id\n$link")
        try { context.startActivity(Intent.createChooser(share, "Поделиться профилем")) }
        catch (_: Exception) { toast("Не удалось открыть отправку.") }
    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    GlassDialog.Builder(context).setTitle("Поделиться профилем").bottom().setView(box)
        .setNegativeButton("Закрыть").show()
}

private fun MessengerView.showPhoto(bitmap: Bitmap) {
    val dialog = android.app.Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
    dialog.setContentView(ImageView(context).apply {
        setImageBitmap(bitmap)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundColor(Color.BLACK)
        contentDescription = "Закрыть фото"
        setOnClickListener { dialog.dismiss() }
    })
    dialog.show()
}
