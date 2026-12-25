package com.kumar.jarvis

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Native discovery and creation UI for Kumar Communities. */
class KumarCommunityView(private val ctx: Context) : FrameLayout(ctx) {
    private var section = "discover"
    private var query = ""
    private var rows = JSONArray()
    private val column = LinearLayout(ctx)
    private val list = LinearLayout(ctx)
    private val status = TextView(ctx)
    private var search: EditText? = null
    private var loading = false

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(ctx).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
        }
    private fun panel() = GradientDrawable().apply {
        setColor(KumarTheme.card)
        cornerRadius = dp(18).toFloat()
        setStroke(dp(1), Color.argb(75, 255, 255, 255))
    }
    private fun pill(label: String, active: Boolean, action: () -> Unit) =
        TextView(ctx).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (active) Color.WHITE else KumarTheme.text)
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(if (active) KumarTheme.accent else KumarTheme.surface)
                setStroke(dp(1), if (active) KumarTheme.accent else Color.argb(65, 255, 255, 255))
            }
            setPadding(dp(16), dp(10), dp(16), dp(10))
            isClickable = true
            setOnClickListener { action() }
        }

    init {
        setBackgroundColor(KumarTheme.background)
        val scroll = ScrollView(ctx).apply {
            isFillViewport = true
            addView(column)
        }
        addView(scroll, LayoutParams(-1, -1))
        column.orientation = LinearLayout.VERTICAL
        column.setPadding(dp(16), dp(16), dp(16), dp(28))

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val heading = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        heading.addView(text("Сообщества", 24f, KumarTheme.text, true))
        heading.addView(text("Находи людей и создавай своё пространство", 12f, KumarTheme.muted).apply {
            setPadding(0, dp(4), 0, 0)
        })
        header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(pill("+ Создать", true) { showCreateDialog() })
        column.addView(header)

        val filters = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(16), 0, dp(10))
        }
        filters.addView(pill("Для тебя", section == "discover") {
            section = "discover"; refresh()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        filters.addView(pill("Мои", section == "mine") {
            section = "mine"; refresh()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
        column.addView(filters)

        val searchRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = panel()
            setPadding(dp(10), dp(4), dp(6), dp(4))
        }
        search = EditText(ctx).apply {
            hint = "Найти сообщество"
            setTextColor(KumarTheme.text)
            setHintTextColor(KumarTheme.muted)
            textSize = 14f
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT
            background = null
            setOnEditorActionListener { _, _, _ -> query = text.toString().trim(); refresh(); true }
        }
        searchRow.addView(search, LinearLayout.LayoutParams(0, dp(44), 1f))
        searchRow.addView(pill("Найти", false) {
            query = search?.text?.toString()?.trim().orEmpty()
            refresh()
        })
        column.addView(searchRow)

        status.text = "Загружаю сообщества…"
        status.textSize = 12f
        status.setTextColor(KumarTheme.muted)
        status.setPadding(dp(4), dp(16), dp(4), dp(8))
        column.addView(status)
        column.addView(list)
        refresh()
    }

    fun onSelected() = refresh()

    fun refresh() {
        if (loading) return
        loading = true
        status.text = "Загружаю сообщества…"
        request(JSONObject()
            .put("view", true)
            .put("section", "communities")
            .put("community_section", section)
            .put("q", query)
            .put("limit", 30)) { data, error ->
            loading = false
            if (error != null) {
                status.text = error
                return@request
            }
            rows = data?.optJSONArray("communities") ?: JSONArray()
            render()
        }
    }

    private fun render() {
        list.removeAllViews()
        status.text = when {
            rows.length() == 0 && section == "mine" -> "У тебя пока нет сообществ. Создай первое."
            rows.length() == 0 -> "Пока ничего не найдено. Попробуй другое название."
            else -> "Найдено сообществ: ${rows.length()}"
        }
        for (i in 0 until rows.length()) {
            val item = rows.optJSONObject(i) ?: continue
            val id = item.optString("id")
            val title = item.optString("title").ifBlank { "Сообщество" }
            val description = item.optString("description").ifBlank { "Пока без описания." }
            val members = item.optInt("members_count")
            val member = item.optBoolean("is_member")
            val pending = item.optBoolean("pending_request")
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = panel()
                setPadding(dp(14), dp(14), dp(14), dp(12))
                isClickable = true
                setOnClickListener { openCommunity(item) }
            }
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val avatar = FrameLayout(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.rgb(90, 15, 34))
                    setStroke(dp(1), KumarTheme.accent)
                }
                addView(text(title.trim().take(1).uppercase(), 21f, Color.WHITE, true).apply {
                    gravity = Gravity.CENTER
                }, FrameLayout.LayoutParams(-1, -1))
            }
            row.addView(avatar, LinearLayout.LayoutParams(dp(48), dp(48)))
            val labels = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(11), 0, dp(8), 0)
            }
            labels.addView(text(title, 15f, KumarTheme.text, true))
            labels.addView(text("@${item.optString("slug")} · $members участников", 11f, KumarTheme.muted).apply {
                setPadding(0, dp(4), 0, 0)
            })
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            val badge = if (item.optBoolean("public", true)) "Открытое" else "Закрытое"
            row.addView(text(badge, 10f, KumarTheme.accent, true))
            card.addView(row)
            card.addView(text(description, 12f, KumarTheme.muted).apply {
                maxLines = 2
                setPadding(0, dp(10), 0, dp(10))
            })
            val actions = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val actionText = when {
                member -> "Ты участник"
                pending -> "Заявка отправлена"
                else -> if (item.optBoolean("public", true)) "Вступить" else "Подать заявку"
            }
            actions.addView(text(actionText, 11f, if (member || pending) KumarTheme.muted else KumarTheme.accent, true),
                LinearLayout.LayoutParams(0, -2, 1f))
            actions.addView(pill("Открыть", false) { openCommunity(item) })
            if (!member && !pending) {
                actions.addView(pill(if (item.optBoolean("public", true)) "Вступить" else "Подать заявку", true) {
                    join(id)
                }.apply {
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(7) })
            }
            card.addView(actions)
            list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
    }

    private fun join(id: String) {
        request(JSONObject().put("action", "community_join").put("id", id)) { data, error ->
            if (error != null) toast(error)
            else {
                toast(if (data?.optString("status") == "requested") "Заявка отправлена." else "Ты вступил в сообщество.")
                refresh()
            }
        }
    }

    private fun openCommunity(item: JSONObject) {
        val id = item.optString("id")
        request(JSONObject().put("view", true).put("section", "community")
            .put("id", id).put("with_members", true)) { data, error ->
            if (error != null) { toast(error); return@request }
            val community = data?.optJSONObject("community") ?: item
            val content = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(8), dp(18), dp(8))
            }
            content.addView(text(community.optString("description").ifBlank { "Это сообщество пока без описания." },
                13f, KumarTheme.text))
            content.addView(text("${community.optInt("members_count")} участников · " +
                if (community.optBoolean("public", true)) "открытое" else "закрытое",
                11f, KumarTheme.muted).apply { setPadding(0, dp(12), 0, 0) })
            val isMember = community.optBoolean("is_member")
            val pending = community.optBoolean("pending_request")
            val privateCommunity = !community.optBoolean("public", true)
            val actionLabel = when {
                isMember -> "Выйти"
                pending -> "Заявка отправлена"
                privateCommunity -> "Подать заявку"
                else -> "Вступить"
            }
            val dialog = GlassDialog.Builder(ctx)
                .setTitle(community.optString("title", "Сообщество"))
                .setView(content)
                .setNegativeButton("Закрыть")
            if (!pending) {
                dialog.setPositiveButton(actionLabel) { _, _ ->
                    request(JSONObject().put("action", if (isMember) "community_leave" else "community_join")
                        .put("id", id)) { result, joinError ->
                        if (joinError != null) toast(joinError) else {
                            toast(when {
                                isMember -> "Ты вышел из сообщества."
                                result?.optString("status") == "requested" -> "Заявка отправлена."
                                else -> "Ты вступил в сообщество."
                            })
                            refresh()
                        }
                    }
                }
            }
            dialog.show()
        }
    }

    private fun showCreateDialog() {
        val title = EditText(ctx).apply { hint = "Название сообщества"; Glass.styleField(this) }
        val slug = EditText(ctx).apply {
            hint = "Адрес (например, gamers_club)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            Glass.styleField(this)
        }
        val description = EditText(ctx).apply {
            hint = "Описание"
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP
            Glass.styleField(this)
        }
        val open = Switch(ctx).apply {
            text = "Публичное сообщество"
            isChecked = true
            setTextColor(KumarTheme.text)
            Glass.styleSwitch(this)
        }
        val form = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(6), dp(20), dp(4))
            addView(title)
            addView(slug, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(description, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(open, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        GlassDialog.Builder(ctx).setTitle("Новое сообщество").setView(form)
            .setNegativeButton("Отмена")
            .setPositiveButtonStayOpen("Создать") { dialog, _ ->
                val name = title.text.toString().trim()
                if (name.length < 2) {
                    title.error = "Минимум 2 символа"
                    return@setPositiveButtonStayOpen
                }
                val slugValue = slug.text.toString().trim().lowercase()
                if (slugValue.isNotBlank() && !Regex("^[a-z0-9_]{3,30}$").matches(slugValue)) {
                    slug.error = "3–30 символов: латиница, цифры и _"
                    return@setPositiveButtonStayOpen
                }
                title.isEnabled = false
                slug.isEnabled = false
                description.isEnabled = false
                open.isEnabled = false
                request(JSONObject().put("action", "community_create")
                    .put("title", name)
                    .put("slug", slugValue)
                    .put("description", description.text.toString().trim())
                    .put("public", open.isChecked)) { _, error ->
                    if (error != null) {
                        title.isEnabled = true
                        slug.isEnabled = true
                        description.isEnabled = true
                        open.isEnabled = true
                        toast(error)
                    } else {
                        dialog.dismiss()
                        section = "mine"
                        refresh()
                    }
                }
            }.show()
    }

    private fun toast(message: String) {
        GlassToast.show(ctx, message, long = message.length > 40)
    }

    private fun request(body: JSONObject, done: (JSONObject?, String?) -> Unit) {
        Thread {
            var result: JSONObject? = null
            var error: String? = null
            var connection: HttpURLConnection? = null
            try {
                val base = (Brain.prefs(ctx).getString("url", Brain.DEFAULT_SERVER_URL)
                    ?: Brain.DEFAULT_SERVER_URL).trim().trimEnd('/')
                connection = (URL("$base/jarvis/messenger").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10000
                    readTimeout = 15000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer ${Auth.accessToken(ctx)}")
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                result = JSONObject(stream?.bufferedReader()?.use { it.readText() } ?: "{}")
                if (code !in 200..299 || !result.optBoolean("ok", false)) {
                    error = result.optString("msg").ifBlank { "Не удалось выполнить запрос." }
                }
            } catch (e: Exception) {
                error = e.message ?: "Нет связи с сервером."
            } finally {
                connection?.disconnect()
            }
            post { done(result, error) }
        }.start()
    }
}
