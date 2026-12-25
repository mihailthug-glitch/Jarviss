package com.kumar.jarvis

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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

/** Public community directory. Communities reuse the existing, permission-checked group chat engine. */
class KumarCommunitiesView(private val ctx: Context) : FrameLayout(ctx) {
    var onOpenConversation: ((JSONObject) -> Unit)? = null
    private val density = resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).toInt()
    private val root = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(24))
    }
    private val items = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val status = TextView(ctx).apply {
        text = "Загружаю сообщества…"
        textSize = 12f
        setTextColor(KumarTheme.muted)
    }
    private var search = ""

    private fun cardBackground() = GradientDrawable().apply {
        setColor(KumarTheme.card)
        cornerRadius = dp(20).toFloat()
        setStroke(dp(1), KumarTheme.divider)
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(ctx).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
        }

    init {
        setBackgroundColor(KumarTheme.background)
        addView(ScrollView(ctx).apply {
            isFillViewport = true
            addView(root)
        }, LayoutParams(-1, -1))

        val header = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val title = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        title.addView(label("Сообщества", 24f, KumarTheme.text, true))
        title.addView(label("Находи людей по интересам или создавай своё пространство", 12f, KumarTheme.muted).apply {
            setPadding(0, dp(4), 0, 0)
        })
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(label("↻", 23f, KumarTheme.text, true).apply {
            gravity = Gravity.CENTER
            contentDescription = "Обновить сообщества"
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { refresh() }
        })
        root.addView(header)

        val create = TextView(ctx).apply {
            text = "＋  Создать сообщество"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(KumarTheme.primary, KumarTheme.accent)).apply { cornerRadius = dp(16).toFloat() }
            setOnClickListener { showCreateDialog() }
        }
        root.addView(create, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })

        val input = EditText(ctx).apply {
            hint = "Поиск сообществ"
            setTextColor(KumarTheme.text)
            setHintTextColor(KumarTheme.muted)
            textSize = 14f
            singleLine = true
            background = GradientDrawable().apply {
                setColor(KumarTheme.surface)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), KumarTheme.divider)
            }
            setPadding(dp(14), dp(11), dp(14), dp(11))
            setOnEditorActionListener { _, _, _ ->
                search = text.toString().trim()
                refresh()
                true
            }
        }
        root.addView(input, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        root.addView(label("ОТКРЫТЫЕ ПРОСТРАНСТВА", 10f, KumarTheme.muted, true).apply {
            setPadding(dp(2), dp(20), 0, dp(8))
        })
        root.addView(status)
        root.addView(items, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        refresh()
    }

    fun refresh() {
        if (!Auth.isLoggedIn(ctx)) {
            status.text = "Войди в аккаунт Kumar, чтобы находить сообщества."
            items.removeAllViews()
            return
        }
        status.text = "Ищу сообщества…"
        request(JSONObject().put("view", true).put("section", "communities")
            .put("q", search).put("limit", 60)) { data, error ->
            if (error != null) {
                status.text = error
                return@request
            }
            render(data?.optJSONArray("communities") ?: JSONArray())
        }
    }

    private fun render(rows: JSONArray) {
        items.removeAllViews()
        status.text = if (rows.length() == 0) "Пока нет сообществ. Создай первое!" else "Найдено: ${rows.length()}"
        for (i in 0 until rows.length()) {
            val item = rows.optJSONObject(i) ?: continue
            val cid = item.optString("id")
            val title = item.optString("title").ifBlank { "Сообщество" }
            val description = item.optString("description").ifBlank { "Открытое сообщество Kumar" }
            val joined = item.optBoolean("joined")
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = cardBackground()
            }
            val avatar = TextView(ctx).apply {
                text = title.trim().take(1).uppercase()
                textSize = 20f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    intArrayOf(KumarTheme.primary, KumarTheme.accent)).apply { shape = GradientDrawable.OVAL }
            }
            row.addView(avatar, LinearLayout.LayoutParams(dp(48), dp(48)))
            val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, dp(8), 0) }
            info.addView(label(title, 14f, KumarTheme.text, true).apply { maxLines = 1 })
            info.addView(label(description, 11.5f, KumarTheme.muted).apply {
                maxLines = 2
                setPadding(0, dp(3), 0, 0)
            })
            info.addView(label("${item.optInt("members_count")} участников", 10.5f, KumarTheme.muted).apply {
                setPadding(0, dp(5), 0, 0)
            })
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            val action = TextView(ctx).apply {
                text = if (joined) "Открыть" else "Вступить"
                textSize = 11.5f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(dp(11), dp(10), dp(11), dp(10))
                background = GradientDrawable().apply {
                    setColor(if (joined) KumarTheme.surface else KumarTheme.primary)
                    cornerRadius = dp(13).toFloat()
                    setStroke(dp(1), KumarTheme.accent)
                }
                setOnClickListener {
                    if (cid.isBlank()) return@setOnClickListener
                    isEnabled = false
                    request(JSONObject().put("action", "join_community").put("conv_id", cid)) { data, error ->
                        isEnabled = true
                        if (error != null) {
                            android.widget.Toast.makeText(ctx, error, android.widget.Toast.LENGTH_SHORT).show()
                        } else {
                            val conversation = data?.optJSONObject("conversation")
                            if (conversation != null) onOpenConversation?.invoke(conversation)
                            refresh()
                        }
                    }
                }
            }
            row.addView(action)
            items.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
        }
    }

    private fun showCreateDialog() {
        val form = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val name = EditText(ctx).apply {
            hint = "Название сообщества"
            setTextColor(KumarTheme.text)
            setHintTextColor(KumarTheme.muted)
            maxLines = 1
        }
        val about = EditText(ctx).apply {
            hint = "Описание и тематика"
            setTextColor(KumarTheme.text)
            setHintTextColor(KumarTheme.muted)
            minLines = 2
            maxLines = 4
        }
        form.addView(name)
        form.addView(about)
        val dlg = AlertDialog.Builder(ctx)
            .setTitle("Новое сообщество")
            .setView(form)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Создать", null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val title = name.text.toString().trim()
                val description = about.text.toString().trim()
                if (title.isBlank()) {
                    name.error = "Введи название"
                    return@setOnClickListener
                }
                dlg.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                request(JSONObject().put("action", "create_community")
                    .put("title", title).put("description", description)) { data, error ->
                    if (error != null) {
                        dlg.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                        android.widget.Toast.makeText(ctx, error, android.widget.Toast.LENGTH_LONG).show()
                    } else {
                        dlg.dismiss()
                        data?.optJSONObject("conversation")?.let { onOpenConversation?.invoke(it) }
                        refresh()
                    }
                }
            }
        }
        dlg.show()
    }

    private fun request(body: JSONObject, done: (JSONObject?, String?) -> Unit) {
        Thread {
            var connection: HttpURLConnection? = null
            var data: JSONObject? = null
            var error: String? = null
            try {
                val base = (Brain.prefs(ctx).getString("url", Brain.DEFAULT_SERVER_URL)
                    ?: Brain.DEFAULT_SERVER_URL).trim().trimEnd('/')
                connection = (URL("$base/jarvis/messenger").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer ${Auth.accessToken(ctx)}")
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                data = JSONObject(stream?.bufferedReader()?.use { it.readText() }.orEmpty())
                if (code !in 200..299 || !data.optBoolean("ok", false)) {
                    error = data.optString("msg").ifBlank { "Не удалось выполнить запрос." }
                }
            } catch (e: Exception) {
                error = e.message ?: "Нет связи с сервером."
            } finally {
                connection?.disconnect()
            }
            post { done(data, error) }
        }.start()
    }
}
