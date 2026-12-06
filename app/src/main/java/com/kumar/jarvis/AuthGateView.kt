package com.kumar.jarvis

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Full-screen sign-in / registration shown on launch while nobody is logged in.
 * Talks to [Auth] directly; [onSuccess] runs on the main thread after a successful login or registration.
 */
class AuthGateView(context: Context, private val onSuccess: () -> Unit) : FrameLayout(context) {
    private val red = Color.rgb(225, 29, 72)
    private val textColor = Color.rgb(248, 234, 240)
    private val muted = Color.rgb(176, 146, 160)
    private val ui = Handler(Looper.getMainLooper())
    private var registerMode = false
    private var busy = false

    private val title: TextView
    private val hint: TextView
    private val status: TextView
    private val user: EditText
    private val pass: EditText
    private val submit: Button
    private val switchMode: TextView

    init {
        isClickable = true
        isFocusableInTouchMode = true
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.rgb(33, 16, 23), Color.rgb(16, 10, 13), Color.rgb(16, 10, 13)))

        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(56), dp(24), dp(32))
        }
        val scroll = ScrollView(context).apply { isFillViewport = true; addView(column) }
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        column.addView(text("◆ KUMAR", 30f, textColor, true))
        column.addView(text("BLOOD GLASS", 11f, red, true))
        title = text("Вход в аккаунт", 20f, Color.WHITE, true)
        column.addView(title, lp(top = 36))
        hint = text("Введи логин и пароль. Войдёшь один раз — и приложение запомнит тебя, пока сам не выйдешь из аккаунта.", 12f, muted, false)
        column.addView(hint, lp(top = 8))

        user = field("Логин (латиница, цифры, . _ -)", false)
        pass = field("Пароль (минимум 8 символов)", true)
        column.addView(user, lp(top = 22))
        column.addView(pass, lp(top = 10))

        status = text("", 12f, Color.rgb(255, 110, 110), false)
        column.addView(status, lp(top = 10))

        submit = Button(context).apply {
            isAllCaps = false; textSize = 15f; setTextColor(Color.WHITE)
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.rgb(225, 29, 72), Color.rgb(159, 18, 57))).apply { cornerRadius = dp(15).toFloat() }
            setOnClickListener { go() }
        }
        column.addView(submit, lp(top = 14, height = dp(50)))

        switchMode = text("", 13f, red, true).apply {
            setPadding(dp(8), dp(14), dp(8), dp(14))
            setOnClickListener { if (!busy) { registerMode = !registerMode; status.text = ""; refresh() } }
        }
        column.addView(switchMode, lp(top = 6))
        refresh()
    }

    private fun refresh() {
        title.text = if (registerMode) "Создать аккаунт" else "Вход в аккаунт"
        submit.text = if (registerMode) "СОЗДАТЬ АККАУНТ" else "ВОЙТИ"
        switchMode.text = if (registerMode) "Уже есть аккаунт? Войти" else "Нет аккаунта? Зарегистрироваться"
        pass.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        pass.setOnEditorActionListener { _, _, _ -> go(); true }
    }

    private fun go() {
        if (busy) return
        val u = user.text.toString().trim()
        val p = pass.text.toString()
        if (u.isBlank() || p.isBlank()) { status.text = "Введи логин и пароль"; return }
        busy = true
        status.setTextColor(muted)
        status.text = if (registerMode) "Создаю аккаунт…" else "Входим…"
        submit.isEnabled = false
        val register = registerMode
        val app = context.applicationContext
        Thread {
            val result = if (register) Auth.register(app, u, p) else Auth.login(app, u, p)
            ui.post {
                busy = false
                submit.isEnabled = true
                if (result.ok) {
                    pass.setText("")
                    (parent as? ViewGroup)?.removeView(this)
                    onSuccess()
                } else {
                    status.setTextColor(Color.rgb(255, 110, 110))
                    status.text = result.message
                }
            }
        }.start()
    }

    private fun field(hintText: String, secret: Boolean) = EditText(context).apply {
        hint = hintText; textSize = 15f; setTextColor(Color.WHITE); setHintTextColor(muted)
        setSingleLine()
        inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = GradientDrawable().apply {
            setColor(Color.argb(235, 22, 12, 17)); cornerRadius = dp(12).toFloat(); setStroke(dp(1), Color.argb(130, 159, 18, 57))
        }
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean) = TextView(context).apply {
        text = value; textSize = size; setTextColor(color); gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun lp(top: Int = 0, height: Int = LinearLayout.LayoutParams.WRAP_CONTENT) =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height).apply { topMargin = dp(top) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
