package com.kumar.jarvis

import android.Manifest
import android.app.Activity
import android.app.PictureInPictureParams
import android.util.Rational
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {
    private var messengerView: MessengerView? = null
    private var feedView: KumarFeedView? = null
    private var authGate: AuthGateView? = null
    private var lockView: View? = null
    private var backHandler: (() -> Boolean)? = null
    private var leftAt = 0L
    private val REQUEST_UNLOCK = 42
    private var secureFlagTemporarilyClearedForPip = false

    /** Blocks screenshots, screen recording and the app-switcher preview while the setting is on (default on). */
    private fun applySecureScreen() {
        if (Brain.prefs(this).getBoolean("secure_screen", false)) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun appLockEnabled() = Brain.prefs(this).getBoolean("app_lock", false) &&
        (getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager).isDeviceSecure

    /** Covers the app until the device PIN, pattern or fingerprint is entered. */
    private fun showAppLock() {
        if (lockView?.parent != null) { requestUnlock(); return }
        val cover = android.widget.FrameLayout(this).apply {
            setBackgroundColor(KumarTheme.background); isClickable = true
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                addView(TextView(this@MainActivity).apply { text = "🔒"; textSize = 54f; gravity = Gravity.CENTER })
                addView(TextView(this@MainActivity).apply { text = "Kumar заблокирован"; textSize = 18f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(18)) })
                addView(Glass.pillButton(this@MainActivity, "Разблокировать", true) { requestUnlock() })
            }, android.widget.FrameLayout.LayoutParams(-1, -1))
        }
        lockView = cover
        addContentView(cover, ViewGroup.LayoutParams(-1, -1))
        requestUnlock()
    }

    private fun requestUnlock() {
        val km = getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager
        @Suppress("DEPRECATION")
        val intent = km.createConfirmDeviceCredentialIntent("Kumar", "Подтверди, что это ты") ?: return
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_UNLOCK)
    }

    /** Sign-in screen over everything until the user is logged in; then the UI is rebuilt for the new account. */
    private fun showAuthGate() {
        if (authGate?.parent != null) return
        val gate = AuthGateView(this) { authGate = null; recreate() }
        authGate = gate
        addContentView(gate, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || appLockEnabled() || lockView?.parent != null) return
        val messenger = messengerView ?: return
        if (!messenger.prepareForSystemPip()) return
        try {
            // FLAG_SECURE makes Android render a black PiP surface on several devices.
            // Temporarily clear it only for the active video call, then restore it on return.
            secureFlagTemporarilyClearedForPip = window.attributes.flags and
                android.view.WindowManager.LayoutParams.FLAG_SECURE != 0
            if (secureFlagTemporarilyClearedForPip) {
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            }
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(9, 16))
                .build()
            if (!enterPictureInPictureMode(params)) {
                messenger.onSystemPipChanged(false)
                if (secureFlagTemporarilyClearedForPip) applySecureScreen()
                secureFlagTemporarilyClearedForPip = false
            }
        } catch (_: Exception) {
            messenger.onSystemPipChanged(false)
            if (secureFlagTemporarilyClearedForPip) applySecureScreen()
            secureFlagTemporarilyClearedForPip = false
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        messengerView?.onSystemPipChanged(isInPictureInPictureMode)
        if (!isInPictureInPictureMode && secureFlagTemporarilyClearedForPip) {
            applySecureScreen()
            secureFlagTemporarilyClearedForPip = false
        }
    }

    override fun onStart() {
        super.onStart()
        if (skipLockOnce) { skipLockOnce = false; isFirstStart = false; return }  // never hide an incoming call behind the lock
        // Re-lock when coming back after more than 30 seconds away (or on a cold start).
        if (appLockEnabled() && Auth.isLoggedIn(this) && (leftAt == 0L && lockView == null && isFirstStart || leftAt > 0L && System.currentTimeMillis() - leftAt > 30_000L)) showAppLock()
        isFirstStart = false
    }

    private var isFirstStart = true
    private var skipLockOnce = false

    override fun onStop() {
        super.onStop()
        if (lockView == null) leftAt = System.currentTimeMillis()
        // Stop showing over the lock screen as soon as the app leaves the foreground.
        showOverLockScreen(false)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (authGate?.parent != null) { moveTaskToBack(true); return }
        if (backHandler?.invoke() == true) return
        // At the root, Back backgrounds Kumar instead of destroying its task and active services.
        moveTaskToBack(true)
    }
    /** The Activity methods exist from Android 8.1; Android 8.0 needs the window flags. */
    private fun showOverLockScreen(show: Boolean) {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(show)
            setTurnScreenOn(show)
        } else {
            @Suppress("DEPRECATION")
            val flags = android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            if (show) window.addFlags(flags) else window.clearFlags(flags)
        }
    }

    private var openMessengerTab: (() -> Unit)? = null
    companion object {
        private const val DEFAULT_SERVER_URL = "https://kumar-os.duckdns.org"
        private const val REQUEST_MIC_START = 10
        private const val REQUEST_GENERAL_PERMISSIONS = 11
        private const val REQUEST_MIC_TEXT_COMMAND = 12
        private const val REQUEST_PERMISSION_WIZARD = 13
        private const val REQUEST_MIC_LISTEN_ONCE = 14
        private const val REQUEST_MIC_WAKE_WORD = 15
        private const val REQUEST_RUNTIME_PERMISSION = 16
        private var promptedBuild = 0 // one update prompt per app launch
    }

    private var pendingApk: java.io.File? = null
    private var pendingTextCommandAction: (() -> Unit)? = null

    private fun installApk(file: java.io.File) {
        if (android.os.Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            pendingApk = file
            GlassToast.show(this, "Разреши установку из Kumar и вернись назад: обновление продолжится.", true)
            try { startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) } catch (_: Exception) {}
            return
        }
        pendingApk = null
        try {
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { GlassToast.show(this, "Не удалось открыть установку: ${e.message}", true) }
    }

    /** Downloads the new APK with a progress bar and opens the system installer. */
    private fun downloadAndInstall(info: Updater.Info, fallback: () -> Unit) {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(8), dp(4), dp(8)) }
        val status = TextView(this).apply { text = "Скачиваю обновление… 0%"; setTextColor(Color.WHITE); textSize = 14f }
        val track = FrameLayout(this).apply { background = GradientDrawable().apply { setColor(Color.argb(60, 255, 255, 255)); cornerRadius = dp(3).toFloat() } }
        val fill = View(this).apply { background = GradientDrawable().apply { setColor(Glass.red); cornerRadius = dp(3).toFloat() } }
        track.addView(fill, FrameLayout.LayoutParams(0, dp(6)))
        col.addView(status)
        col.addView(track, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6)).apply { topMargin = dp(12) })
        val dlg = GlassDialog.Builder(this).setTitle("Обновление Kumar build ${info.build}").setView(col).setCancelable(false).show()
        Updater.download(this, info, { pc ->
            status.text = "Скачиваю обновление… $pc%"
            fill.layoutParams = fill.layoutParams.apply { width = track.width * pc / 100 }
        }) { file, err ->
            try { dlg.dismiss() } catch (_: Exception) {}
            if (file != null) installApk(file)
            else { GlassToast.show(this, "Не удалось скачать: $err", true); fallback() }
        }
    }
    private lateinit var logView: TextView
    private lateinit var url: EditText
    private lateinit var userField: EditText
    private lateinit var passField: EditText
    private lateinit var accountState: TextView
    private val liveSwitches = mutableMapOf<String, Switch>()
    private val switchHandlers = mutableMapOf<String, (Boolean) -> Unit>()
    private var permissionWizardRunning = false
    private var permissionWizardStep = 0
    private val bg = KumarTheme.background
    private val panel = KumarTheme.alpha(KumarTheme.surface, 235)
    private val cyan = KumarTheme.accent
    private val silver = KumarTheme.text
    private val muted = KumarTheme.muted
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = GradientDrawable().apply {
            setColor(KumarTheme.alpha(KumarTheme.surface, 235)); cornerRadius = dp(18).toFloat(); setStroke(dp(1), KumarTheme.alpha(KumarTheme.primary, 90))
        }
    }
    private fun label(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
    }
    private fun add(parent: LinearLayout, view: View, top: Int = 8) {
        parent.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) })
    }
    private fun button(s: String, primary: Boolean = false, action: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; textSize = 14f; setTypeface(null, Typeface.BOLD)
        stateListAnimator = null; elevation = 0f
        minHeight = dp(48); minimumHeight = dp(48)
        setTextColor(if (primary) Color.WHITE else silver)
        background = if (primary) GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(KumarTheme.accent, KumarTheme.primary))
            .apply { cornerRadius = dp(16).toFloat() }
        else GradientDrawable().apply { setColor(Color.argb(22, 255, 255, 255)); cornerRadius = dp(16).toFloat(); setStroke(dp(1), KumarTheme.alpha(KumarTheme.primary, 90)) }
        setOnClickListener { action() }
        Glass.pressable(this)
    }
    private fun edit(h: String, v: String, secret: Boolean = false) = EditText(this).apply {
        hint = h; setText(v); textSize = 14f; setTextColor(Color.WHITE); setHintTextColor(muted)
        inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = GradientDrawable().apply { setColor(KumarTheme.alpha(KumarTheme.surface, 235)); cornerRadius = dp(12).toFloat(); setStroke(dp(1), KumarTheme.alpha(KumarTheme.primary, 130)) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KumarFirebaseMessagingService.ensureUpdateChannel(this)
        applySecureScreen()
        window.statusBarColor = bg; window.navigationBarColor = bg
        val p = Brain.prefs(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(24)); setBackgroundColor(bg)
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(root) }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(label("Настройки", 24f, silver, true), LinearLayout.LayoutParams(0, dp(44), 1f))
        add(root, head, 0)

        val updateBox = card().apply { visibility = View.GONE }
        val updateTitle = label("", 15f, Color.WHITE, true)
        val updateNotes = label("", 12f, muted)
        updateBox.addView(updateTitle)
        add(updateBox, updateNotes, 4)
        var updateInfo: Updater.Info? = null
        fun openUpdate(u: Updater.Info) {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u.apkUrl))) }
            catch (_: Exception) { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u.pageUrl))) } catch (_: Exception) { log("Не удалось открыть ссылку: ${u.apkUrl}") } }
            log("Открыл загрузку. После скачивания открой файл из «Загрузок» и нажми «Обновить».")
        }
        add(updateBox, button("⬇  СКАЧАТЬ ОБНОВЛЕНИЕ", true) {
            val u = updateInfo ?: return@button
            downloadAndInstall(u) { openUpdate(u) }
        }, 10)
        add(updateBox, button("НАПОМНИТЬ ПОЗЖЕ") {
            updateInfo?.let { info -> getSharedPreferences("kumar_update_prompt", MODE_PRIVATE).edit().putInt("deferred_build", info.build).apply() }
            updateBox.visibility = View.GONE
        }, 6)
        add(root, updateBox, 12)
        fun showUpdate(info: Updater.Info?, force: Boolean) {
            if (info == null) return
            updateInfo = info
            updateTitle.text = "🆕 Доступна новая версия: build ${info.build}"
            updateNotes.text = "У тебя build ${Updater.currentBuild(this)}." + (if (info.notes.isNotBlank()) "\n" + info.notes.lines().take(12).joinToString("\n") else "")
            updateBox.visibility = View.VISIBLE
        }
        // One pop-up per new build, on whichever tab the user is on (the banner above lives only on the AI tab).
        fun promptUpdate(info: Updater.Info) {
            if (isFinishing || isDestroyed) return
            if (intent?.getBooleanExtra(KumarFirebaseMessagingService.EXTRA_CALL_PUSH, false) == true) return // never cover an incoming call
            val updatePrefs = getSharedPreferences("kumar_update_prompt", MODE_PRIVATE)
            val deferredBuild = updatePrefs.getInt("deferred_build", 0)
            val deferredUntil = updatePrefs.getLong("deferred_until", 0L)
            if (deferredBuild > 0 && Updater.currentBuild(this) >= deferredBuild) {
                updatePrefs.edit().remove("deferred_build").remove("deferred_until").apply()
            } else if (deferredBuild == info.build && System.currentTimeMillis() < deferredUntil) {
                return
            } else if (deferredBuild == info.build) {
                updatePrefs.edit().remove("deferred_build").remove("deferred_until").apply()
            }
            if (promptedBuild >= info.build) return
            promptedBuild = info.build
            val notes = info.notes.lines().map { it.trim() }
                .filter { it.isNotBlank() && !it.equals("Signed release APK", ignoreCase = true) }
                .take(12).joinToString("\n")
            GlassDialog.Builder(this)
                .setTitle("🆕 Вышла новая версия Kumar")
                .setMessage("Сборка ${info.build}, у тебя ${Updater.currentBuild(this)}." +
                    (if (notes.isNotBlank()) "\n\n$notes" else "") +
                    "\n\nПриложение скачает обновление и предложит установить его поверх.")
                .setPositiveButton("Скачать и установить") { _, _ ->
                    updatePrefs.edit().remove("deferred_build").remove("deferred_until").apply()
                    downloadAndInstall(info) { openUpdate(info) }
                }
                .setNegativeButton("Напомнить позже") { _, _ ->
                    updatePrefs.edit().putInt("deferred_build", info.build).putLong("deferred_until", System.currentTimeMillis() + 24 * 3600_000L).apply()
                }
                .show()
        }
        // Wait until the Activity content is attached before showing GlassDialog.
        // The previous callback could beat setContentView() on a fast network and lose the popup.
        root.post outer@{
            if (!isFinishing && !isDestroyed) {
                Updater.check(this, false) { info, _ ->
                    root.post inner@{
                        if (isFinishing || isDestroyed) return@inner
                        showUpdate(info, false)
                        if (info != null) promptUpdate(info)
                    }
                }
            }
        }

        // Settings only: the assistant dialog itself lives in Chats.
        onReply = { answer -> messengerView?.addKumarAiLine("assistant", answer) }
        fun sendPhoneCommand(text: String) {
            val command = Intent(this, JarvisService::class.java)
                .setAction(JarvisService.ACTION_COMMAND).putExtra(JarvisService.EXTRA_TEXT, text.take(500))
            try { if (JarvisService.running) startService(command) else startForegroundService(command) }
            catch (e: Exception) { log("❌ Не удалось отправить команду: ${e.message}"); messengerView?.updateKumarAgentStatus("Готов") }
        }

        // --- Account ---
        val account = card()
        add(account, label("АККАУНТ", 11f, cyan, true), 0)
        accountState = label(accountText(), 13f, silver)
        add(account, accountState, 8)
        userField = edit("Логин (латиница, цифры, . _ -)", Auth.username(this)).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        passField = edit("Пароль (минимум 8 символов)", "", true)
        url = edit("HTTPS адрес сервера", p.getString("url", DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL)
        if (!Auth.isLoggedIn(this)) {
            add(account, userField, 8); add(account, passField, 8)
            add(account, button("Войти", primary = true, action = { authenticate(register = false) }), 8)
            add(account, button("Создать аккаунт", action = { authenticate(register = true) }), 8)
        } else {
            add(account, button("Выйти из аккаунта", action = {
                Auth.logout(this)
                accountState.text = accountText()
                shortToast("Ты вышел из аккаунта")
                showAuthGate()
            }), 8)
        }
        add(root, account, 12)

        val look = card()
        add(look, label("ОФОРМЛЕНИЕ", 11f, cyan, true), 0)
        val themeRow = LinearLayout(this)
        listOf(KumarTheme.BLOOD to "Blood Glass", KumarTheme.BLACK to "Pure Black").forEachIndexed { i, (id, name) ->
            val selected = KumarTheme.current(this) == id
            themeRow.addView(button(if (selected) "✓ $name" else name, selected) {
                if (KumarTheme.current(this) != id) { KumarTheme.setTheme(this, id); recreate() }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i == 0) rightMargin = dp(5) else leftMargin = dp(5) })
        }
        add(look, themeRow, 10)
        addSwitch(look, "reduce_motion", "Меньше анимаций", "Отключает переходы и пульсации. Системная настройка «Удалить анимации» учитывается автоматически.", KumarTheme.isReduceMotion(this)) { enabled ->
            KumarTheme.setReduceMotion(this, enabled)
        }
        add(root, look, 12)

        val voice = card()
        add(voice, label("КУМАР: ГОЛОС", 11f, cyan, true), 0)
        addSwitch(voice, "always_listen", "Активация голосом «Кумар»", "Выключено по умолчанию. Включи вручную, если хочешь, чтобы Кумар постоянно ждал слово активации в фоне. При выключении режим не включится снова сам.", p.getBoolean("always_listen", false)) { enabled ->
            if (enabled && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                p.edit().putBoolean("always_listen", false).apply()
                log("❌ Не включено: сначала разреши доступ к микрофону.")
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC_WAKE_WORD)
            } else {
                p.edit().putBoolean("always_listen", enabled).apply()
                log(if (enabled) "✅ Постоянная активация Кумара включена." else "⏸ Кумар выключен и не будет запускаться автоматически.")
                if (JarvisService.running) {
                    startService(Intent(this, JarvisService::class.java).setAction(JarvisService.ACTION_STOP))
                    if (enabled) window.decorView.postDelayed({
                        p.edit().putBoolean("always_listen", true).apply()
                        startKumarOrRequestPermission()
                    }, 450)
                } else if (enabled) {
                    startKumarOrRequestPermission()
                }
            }
        }
        addSwitch(voice, "conversation", "Разговор без слова «Кумар»", "После ответа ИИ Кумар ещё 6 секунд слушает продолжение без кнопки.", p.getBoolean("conversation", true)) { enabled ->
            p.edit().putBoolean("conversation", enabled).apply(); log(if (enabled) "✅ Режим диалога включён." else "⏸ Режим диалога выключен.")
        }
        addSwitch(voice, "barge_in", "Перебивать ответ голосом (экспериментально)", "Во время озвучки Кумар слушает слово активации: скажи «Кумар» и новую команду, чтобы прервать ответ. «Кумар, стоп» полностью отменяет текущую речь. Микрофон активен во время озвучки; функция выключена по умолчанию.", p.getBoolean("barge_in", false)) { enabled ->
            p.edit().putBoolean("barge_in", enabled).apply(); log(if (enabled) "✅ Перебивание включено." else "⏸ Перебивание выключено.")
        }
        addSwitch(voice, "neural_voice", "Локальный нейроголос", "Озвучка на телефоне. Интернет нужен только для первой загрузки модели, текст на сервер TTS не отправляется.", p.getBoolean("neural_voice", true)) { enabled ->
            p.edit().putBoolean("neural_voice", enabled).apply()
            log(if (enabled) "✅ Локальный нейроголос включён." else "⏸ Используется установленный системный офлайн-голос.")
        }
        addSwitch(voice, "live_voice", "Kumar · Live (по умолчанию)", "Более естественная русская речь. Первый запуск: ≈129 МБ, затем полностью локальная озвучка. Требуется принятие лицензии модели.", p.getBoolean("live_voice", true)) { enabled ->
            p.edit().putBoolean("live_voice", enabled).apply()
            if (enabled) {
                p.edit().putBoolean("neural_voice", true).apply()
                ensureLiveVoiceConsent {
                    refreshDashboard()
                    if (p.getBoolean("live_voice", false)) log("Выбран Kumar Live — локальный голос.")
                }
            } else log("Kumar Live выключен; используется предыдущий локальный профиль.")
        }
        addSwitch(voice, "live_energetic", "Live · энергичный тембр", "Выключено по умолчанию: глубокий спокойный голос, выбранный владельцем. Включено: более энергичная интонация.", p.getBoolean("live_energetic", false)) { enabled ->
            p.edit().putBoolean("live_energetic", enabled).apply()
            log(if (enabled) "Live: энергичный тембр." else "Live: глубокий тембр.")
        }
        addSwitch(voice, "signature_voice", "Kumar · Signature (резерв)", "Если Live выключен: прежний фирменный баритон, модель ≈67 МБ. Выкл. — классический Дмитрий.", p.getBoolean("signature_voice", true)) { enabled ->
            p.edit().putBoolean("signature_voice", enabled).apply()
            log(if (enabled) "Выбран фирменный голос Кумара." else "Выбран классический Дмитрий.")
        }
        add(voice, button("ПРОСЛУШАТЬ ЛОКАЛЬНЫЙ ГОЛОС") { previewLocalVoice() }, 8)
        addSwitch(voice, "whisper", "Режим шёпота", "Кумар говорит тихо и дольше ждёт конец фразы. Голосом: «Кумар, говори нормально».", p.getBoolean("whisper", false)) { enabled ->
            p.edit().putBoolean("whisper", enabled).apply(); log(if (enabled) "🤫 Шёпот включён." else "⏸ Шёпот выключен.")
        }
        val serviceState = label("Проверка состояния…", 12f, muted).apply { tag = "service_state" }
        add(voice, serviceState, 10)
        val helperRow = LinearLayout(this)
        helperRow.addView(button("Запустить") { startKumarOrRequestPermission() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(5) })
        helperRow.addView(button("Остановить") {
            p.edit().putBoolean("always_listen", false).apply()
            liveSwitches["always_listen"]?.isChecked = false
            startService(Intent(this, JarvisService::class.java).setAction(JarvisService.ACTION_STOP))
            window.decorView.postDelayed({ refreshDashboard() }, 500)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(5) })
        add(voice, helperRow, 8)
        add(root, voice, 12)

        val screen = card()
        add(screen, label("ПОВЕРХ ДРУГИХ ПРИЛОЖЕНИЙ", 11f, cyan, true), 0)
        addSwitch(screen, "overlay_enabled", "Всплывающие окна", "Ответы и карточки поверх других приложений.", p.getBoolean("overlay_enabled", true)) { enabled ->
            if (enabled && !Settings.canDrawOverlays(this)) { p.edit().putBoolean("overlay_enabled", false).apply(); log("⚠️ Нужен доступ «Поверх других окон»."); openOverlaySettings() }
            else { p.edit().putBoolean("overlay_enabled", enabled).apply(); log(if (enabled) "✅ Всплывающие окна включены." else "⏸ Всплывающие окна выключены.") }
        }
        addSwitch(screen, "bubble_enabled", "Активация кнопкой на экране", "Показывает плавающую кнопку микрофона поверх приложений. Выключено по умолчанию: основной способ — голос «Кумар».", p.getBoolean("bubble_enabled", false)) { enabled ->
            if (enabled && !Settings.canDrawOverlays(this)) { p.edit().putBoolean("bubble_enabled", false).apply(); log("⚠️ Не включено: разреши показ поверх других окон."); openOverlaySettings() }
            else { p.edit().putBoolean("bubble_enabled", enabled).apply(); if (enabled && JarvisService.running) Bubble.show(this) else Bubble.hide(); log(if (enabled) "✅ Плавающая кнопка включена." else "⏸ Плавающая кнопка выключена.") }
        }
        addSwitch(screen, "hud_enabled", "HUD-панель", "Полупрозрачная панель поверх приложений: статус, время, заряд, последняя фраза и ответ.", p.getBoolean("hud_enabled", false)) { enabled ->
            if (enabled && !Settings.canDrawOverlays(this)) { p.edit().putBoolean("hud_enabled", false).apply(); log("⚠️ Нужен доступ «Поверх других окон»."); openOverlaySettings() }
            else { p.edit().putBoolean("hud_enabled", enabled).apply(); if (enabled && JarvisService.running) Hud.show(this) else if (!enabled) Hud.hide(); log(if (enabled) "✅ HUD включён." else "⏸ HUD выключен.") }
        }
        add(root, screen, 12)

        val privacy = card()
        add(privacy, label("ПРИВАТНОСТЬ И БЕЗОПАСНОСТЬ", 11f, cyan, true), 0)
        addSwitch(privacy, "app_lock", "Блокировка приложения", "Просит PIN, графический ключ или отпечаток при входе и после 30 секунд вне приложения.", p.getBoolean("app_lock", false)) { enabled ->
            val secure = (getSystemService(KEYGUARD_SERVICE) as android.app.KeyguardManager).isDeviceSecure
            if (enabled && !secure) {
                p.edit().putBoolean("app_lock", false).apply()
                liveSwitches["app_lock"]?.isChecked = false
                shortToast("Сначала включи блокировку экрана (PIN, ключ или отпечаток) в настройках Android.")
            } else p.edit().putBoolean("app_lock", enabled).apply()
        }
        addSwitch(privacy, "secure_screen", "Запрет скриншотов", "Скрывает содержимое приложения от скриншотов, записи экрана и превью в списке приложений.", p.getBoolean("secure_screen", false)) { enabled ->
            p.edit().putBoolean("secure_screen", enabled).apply()
            applySecureScreen()
        }
        addSwitch(privacy, "share_screen_context", "Передача экрана для ИИ", "После включения агент передаёт модели видимые элементы интерфейса во время команды. Текст полей ввода скрыт; защищённые экраны блокируются.", p.getBoolean("share_screen_context", false)) { enabled ->
            p.edit().putBoolean("share_screen_context", enabled).apply()
            if (!enabled) p.edit().putBoolean("share_screen_vision", false).apply()
            log(if (enabled) "✅ Передача элементов экрана включена." else "⏸ Передача экрана выключена.")
        }
        addSwitch(privacy, "share_screen_vision", "Vision · изображения окна", "Android 14+. Во время явной команды отправляет до трёх уменьшенных снимков активного окна серверу и модели. По умолчанию выключено. Не включай, если на экране личные данные.", p.getBoolean("share_screen_vision", false)) { enabled ->
            if (enabled && (Build.VERSION.SDK_INT < 34 || !p.getBoolean("share_screen_context", false))) {
                p.edit().putBoolean("share_screen_vision", false).apply()
                shortToast("Нужны Android 14+ и разрешение передачи контекста экрана.")
            } else p.edit().putBoolean("share_screen_vision", enabled).apply()
        }
        add(privacy, button("ПАМЯТЬ КУМАРА: ПОКАЗАТЬ", action = {
            GlassDialog.Builder(this).setTitle("Память Кумара").setMessage(Memory.overview(this)).setPositiveButton("Закрыть").show()
        }), 8)
        add(privacy, button("ПАМЯТЬ КУМАРА: ОЧИСТИТЬ ВСЁ", action = {
            val n = Memory.forget(this, "")
            log("Память очищена: удалено записей $n.")
            shortToast("Память очищена: удалено записей $n")
        }), 8)
        add(root, privacy, 12)

        val permissions = card()
        add(permissions, label("СОСТОЯНИЕ РАЗРЕШЕНИЙ", 11f, cyan, true), 0)
        addSwitch(permissions, "permission_mic", "Микрофон", "Нужен для голосовых команд.", checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { requestRuntimePermission(Manifest.permission.RECORD_AUDIO, "микрофон") }
        addSwitch(permissions, "permission_contacts", "Контакты", "Нужны только для поиска номера по имени при звонке или открытии чата.", checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) { requestRuntimePermission(Manifest.permission.READ_CONTACTS, "контакты") }
        addSwitch(permissions, "permission_a11y", "Управление приложениями", "Нужно для нажатий, прокрутки и блокировки экрана.", isAccessibilityEnabled()) { openAccessibilitySettings() }
        addSwitch(permissions, "permission_overlay", "Поверх других окон", "Нужно для плавающей кнопки и карточек.", Settings.canDrawOverlays(this)) { openOverlaySettings() }
        addSwitch(permissions, "permission_notifications", "Уведомления", "Нужно для кнопок управления в шторке.", Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) { if (Build.VERSION.SDK_INT >= 33) requestRuntimePermission(Manifest.permission.POST_NOTIFICATIONS, "уведомления") }
        addSwitch(permissions, "permission_battery", "Работа без ограничений батареи", "Помогает Android не останавливать помощника в фоне.", getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) { openBatterySettings() }
        add(root, permissions, 12)

        val logs = card()
        add(logs, label("СИСТЕМНЫЙ ЖУРНАЛ", 11f, cyan, true), 0)
        logView = label("💎 Кумар готов к настройке.", 12f, silver)
        add(logs, logView, 8)
        add(logs, button("СКОПИРОВАТЬ ЖУРНАЛ") { copyText(logView.text.toString()) }, 8)
        add(root, logs, 12)

        val advanced = card()
        add(advanced, label("ДЛЯ ОПЫТНЫХ", 11f, cyan, true), 0)
        add(advanced, url, 8)
        add(advanced, button("СОХРАНИТЬ АДРЕС СЕРВЕРА", action = {
            val endpoint = url.text.toString().trim().trimEnd('/')
            if (!endpoint.startsWith("https://")) log("Адрес не сохранён: сервер должен использовать HTTPS.")
            else {
                if (endpoint != (p.getString("url", "") ?: "")) Auth.logout(this)  // другой сервер — другие аккаунты
                p.edit().putString("url", endpoint).apply()
                accountState.text = accountText()
                log("Адрес сохранён.")
            }
        }), 8)
        add(advanced, button("ЗАПИСАТЬ МОЙ ГОЛОС ДЛЯ «КУМАР» (обучение активации)", action = {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                log("⚠️ Сначала разреши доступ к микрофону.")
            } else {
                log("🎙 Идёт запись голоса: говори фразы, которые показаны на экране.")
                VoiceSampleRecorder.start(this) {
                    if (Brain.prefs(this).getBoolean("always_listen", false)) startKumarOrRequestPermission()
                }
            }
        }), 8)
        add(advanced, button("ПРОВЕРКА ВСЕХ ФУНКЦИЙ", action = { runSelfTest() }), 8)
        add(root, advanced, 12)

        val about = card()
        add(about, label("О ПРИЛОЖЕНИИ", 11f, cyan, true), 0)
        add(about, button("ПРОВЕРИТЬ ОБНОВЛЕНИЯ (сейчас build ${Updater.currentBuild(this)})", action = {
            log("⏳ Проверяю обновления…")
            Updater.check(this, true) { info, err ->
                if (info != null) { showUpdate(info, true); log("🆕 Есть build ${info.build}. Кнопка «Скачать обновление» вверху экрана.") }
                else (if (err != null) "⚠️ Не удалось проверить: $err" else "✅ У тебя последняя версия.").let { log(it); shortToast(it) }
            }
        }), 8)
        add(root, about, 12)

        // The settings root and the permissions sub-page share one scroll.
        var currentPanel = "home"
        lateinit var links: LinearLayout
        fun showPanel(which: String) {
            currentPanel = which
            val home = which == "home"
            for (section in listOf(account, look, voice, screen, privacy, links, about)) section.visibility = if (home) View.VISIBLE else View.GONE
            permissions.visibility = if (which == "permissions") View.VISIBLE else View.GONE
            advanced.visibility = View.GONE
            logs.visibility = View.GONE
            if (home) window.statusBarColor = bg
        }
        links = card()
        add(links, button("Разрешения и доступы") { showPanel("permissions") }, 0)
        add(links, button("Для опытных: сервер и диагностика") {
            val show = advanced.visibility != View.VISIBLE
            advanced.visibility = if (show) View.VISIBLE else View.GONE
            logs.visibility = advanced.visibility
        }, 8)
        add(root, links, 12)
        // Keep the order: main sections, links, then the hidden expert blocks, "about" last.
        for (section in listOf(advanced, logs, about)) { root.removeView(section); add(root, section, 12) }
        permissions.addView(button("← Назад") { showPanel("home") }, 0)
        showPanel("home")
        // Главная лента Kumar и остальные разделы приложения.
        val messenger = MessengerView(this).also { messengerView = it }
        val communities = KumarCommunityView(this)
        val feed = KumarFeedView(this).also { view ->
            feedView = view
            view.onForwardPost = { author, body -> messenger.forwardFeedPost(author, body) }
        }
        val content = FrameLayout(this)
        messenger.onKumarTalk = { talkNow() }
        messenger.onKumarPhoneCommand = { sendPhoneCommand(it) }
        messenger.onKumarCancelCommand = {
            if (JarvisService.running) startService(Intent(this, JarvisService::class.java).setAction(JarvisService.ACTION_CANCEL))
        }
        content.addView(feed, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        content.addView(messenger, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val communityPage = KumarPull.wrap(communities) { done -> communities.onSelected(); KumarPull.later(communities, done) }
        content.addView(communityPage, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val christmasTree = ChristmasTreeView(this)
        val treePage = KumarPull.wrap(christmasTree) { done -> christmasTree.refresh(); KumarPull.later(christmasTree, done) }
        val treeShell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = "‹  Назад в профиль"; textSize = 14f; setTextColor(KumarTheme.text)
                setPadding(dp(18), dp(14), dp(18), dp(12))
                setOnClickListener { messenger.onOpenProfile?.invoke() }
            }, LinearLayout.LayoutParams(-1, -2))
            addView(treePage, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        content.addView(treeShell, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val market = KumarMarketView(this)
        val marketPage = KumarPull.wrap(market) { done -> market.onSelected(); KumarPull.later(market, done) }
        content.addView(marketPage, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val profile = messenger.profilePage()
        val profilePage = KumarPull.wrap(profile) { done -> messenger.loadProfile(); KumarPull.later(profile, done) }
        content.addView(profilePage, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // Старый AI dashboard сохраняем как Settings: переключатели, диагностика и разрешения не теряются.
        val settingsPage = KumarPull.wrap(scroll) { done ->
            accountState.text = accountText()
            refreshDashboard()
            RemoteConfig.refresh(this)
            Updater.check(this, true) { info, _ -> root.post { showUpdate(info, false); done() } }
        }
        val settingsShell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = "Настройки мессенджера  ›"
                textSize = 13f
                setTextColor(Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), 0, dp(14), 0)
                background = GradientDrawable().apply {
                    cornerRadius = dp(20).toFloat()
                    setColor(KumarTheme.accent)
                }
                setOnClickListener { messenger.openMessengerSettings() }
            }, LinearLayout.LayoutParams(-2, dp(40)).apply {
                gravity = Gravity.END
                leftMargin = dp(16); rightMargin = dp(16); topMargin = dp(8); bottomMargin = dp(8)
            })
            addView(settingsPage, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        content.addView(settingsShell, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val snowOverlay = ChristmasSnowView(this).apply {
            visibility = if (MessengerPrefs.p(this@MainActivity).getBoolean("christmas_theme", true)) View.VISIBLE else View.GONE
        }
        content.addView(snowOverlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val bar = LinearLayout(this).apply { setPadding(dp(10), dp(6), dp(10), dp(8)) }
        fun tab(icon: Int, name: String) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(0, dp(7), 0, dp(7))
            addView(ImageView(this@MainActivity).apply { setImageResource(icon); tag = "icon" }, LinearLayout.LayoutParams(dp(22), dp(22)))
            addView(TextView(this@MainActivity).apply {
                text = name; textSize = 10f; gravity = Gravity.CENTER; setTypeface(null, Typeface.BOLD)
                tag = "name"; maxLines = 1; includeFontPadding = false
                setAutoSizeTextTypeUniformWithConfiguration(7, 10, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                setPadding(0, dp(2), 0, 0)
            })
            Glass.pressable(this)
        }
        val tabHome = tab(R.drawable.ic_home_feed, "Главная")
        val tabMsg = tab(R.drawable.ic_chat, "Чаты")
        val tabCommunities = tab(R.drawable.ic_communities, "Сообщества")
        val tabWallet = tab(R.drawable.ic_wallet, "Market")
        val tabProfile = tab(R.drawable.ic_person, "Профиль")
        val tabSettings = tab(R.drawable.ic_settings, "Настройки")
        for (item in listOf(tabHome, tabMsg, tabCommunities, tabWallet, tabProfile, tabSettings)) {
            bar.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(3)
            })
        }
        val frame = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        frame.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        frame.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        var current = 0
        fun paint() {
            val mp = messenger.palette()
            val accent = mp.accent
            val dim = mp.muted
            bar.setBackgroundColor(mp.glass)
            window.navigationBarColor = mp.panel
            val navItems = listOf(
                tabHome to 0, tabMsg to 1, tabCommunities to 2,
                tabWallet to 3, tabProfile to 4, tabSettings to 5
            )
            val selectedPage = if (current == 6) 4 else current
            for ((t, pageIndex) in navItems) {
                val on = pageIndex == selectedPage
                val tint = if (on) accent else dim
                t.background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(if (on) (accent and 0x00FFFFFF) or (0x2A shl 24) else Color.TRANSPARENT)
                }
                (t.getChildAt(0) as ImageView).setColorFilter(tint)
                (t.getChildAt(1) as TextView).setTextColor(tint)
            }
        }
        fun select(idx: Int, animate: Boolean) {
            val pages = listOf<View>(feed, messenger, communityPage, marketPage, profilePage, settingsShell, treeShell)
            val forward = idx > current
            current = idx
            p.edit().putString("nav_tab", listOf("home", "msg", "communities", "market", "profile", "settings", "tree")[idx]).apply()
            bar.visibility = if (idx >= 6 || (idx == 1 && messenger.isConversationOpen())) View.GONE else View.VISIBLE
            for ((i, page) in pages.withIndex()) {
                page.animate().cancel()
                page.alpha = 1f; page.translationX = 0f
                page.visibility = if (i == idx) View.VISIBLE else View.GONE
            }
            if (animate && KumarTheme.animationsEnabled) {
                val show = pages[idx]
                show.alpha = 0f; show.translationX = dp(if (forward) 24 else -24).toFloat()
                show.animate().alpha(1f).translationX(0f).setDuration(180).start()
            }
            paint()
            messenger.setScreenVisible(idx == 1)
            if (idx == 2) communities.onSelected()
            if (idx == 3) market.onSelected()
            if (idx == 4) messenger.loadProfile()
            if (idx == 5) refreshDashboard()
            if (idx == 6) christmasTree.refresh()
            window.statusBarColor = messenger.palette().bg
        }
        messenger.onOpenProfile = { if (current != 4) select(4, true) }
        messenger.onOpenAppSettings = { if (current != 5) select(5, true) }
        messenger.onOpenTree = { if (current != 6) select(6, true) }
        messenger.onConversationVisibilityChanged = { hidden ->
            if (current == 1) bar.visibility = if (hidden) View.GONE else View.VISIBLE
        }
        messenger.onFestiveThemeChanged = { enabled ->
            snowOverlay.visibility = if (enabled) View.VISIBLE else View.GONE
        }
        messenger.onOpenFeedPost = { postId ->
            if (current != 0) select(0, true)
            feedView?.openPost(postId)
        }
        messenger.onOpenMarket = { if (current != 3) select(3, true) }
        messenger.ensureOwnProfile()
        market.onOpenProfile = { if (current != 4) select(4, true) }
        market.onItemsChanged = { messenger.refreshProfileAppearance() }
        openMessengerTab = { if (current != 1) select(1, false) }
        backHandler = {
            if (current == 1) {
                messenger.handleBackPressed()
            } else if (current >= 5) {
                select(4, true)
                true
            } else if (currentPanel != "home") {
                showPanel("home")
                true
            } else {
                select(1, true)
                true
            }
        }
        messenger.onPalette = { paint(); window.statusBarColor = it.bg }
        tabHome.setOnClickListener { if (current != 0) select(0, true) }
        tabMsg.setOnClickListener { if (current != 1) select(1, true) }
        tabCommunities.setOnClickListener { if (current != 2) select(2, true) }
        tabWallet.setOnClickListener { if (current != 3) select(3, true) }
        tabProfile.setOnClickListener { if (current != 4) select(4, true) }
        tabSettings.setOnClickListener { if (current != 5) select(5, true) }
        setContentView(frame)
        select(current, false)
        consumeIncomingCallIntent(intent)
        if (!Auth.isLoggedIn(this)) showAuthGate()
        Bus.listener = { line ->
            runOnUiThread {
                log(line)
                if (line.startsWith("AI Agent: ")) messengerView?.updateKumarAgentStatus(line.removePrefix("AI Agent: "))
                for (prefix in listOf("Кумар: ", "Кумар (Википедия): ")) {
                    if (line.startsWith(prefix)) onReply?.invoke(line.removePrefix(prefix))
                }
                if (line.startsWith("Сервер недоступен") || line.startsWith("Ошибка: ")) onReply?.invoke("⚠️ $line")
                refreshDashboard()
            }
        }
        RemoteConfig.refresh(this)
        refreshDashboard()
        window.decorView.post { showPermissionWizardIfNeeded() }
    }


    private fun addSwitch(parent: LinearLayout, key: String, title: String, description: String, checked: Boolean, changed: (Boolean) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(6), dp(8))
            background = GradientDrawable().apply { setColor(KumarTheme.alpha(KumarTheme.card, 220)); cornerRadius = dp(13).toFloat(); setStroke(dp(1), KumarTheme.alpha(KumarTheme.divider, 150)) }
        }
        val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textCol.addView(label(title, 14f, silver, true))
        textCol.addView(label(description, 10f, muted))
        row.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = Switch(this).apply { isChecked = checked; Glass.styleSwitch(this) }
        liveSwitches[key] = sw
        switchHandlers[key] = changed
        switchTitles[key] = title
        sw.setOnCheckedChangeListener(switchListener(key))
        row.addView(sw)
        add(parent, row, 8)
    }

    private val switchTitles = mutableMapOf<String, String>()

    /** Switch handler that also tells the user, on screen, whether the feature ended up ON or OFF. */
    private fun switchListener(key: String) = android.widget.CompoundButton.OnCheckedChangeListener { _, checked ->
        switchHandlers[key]?.invoke(checked)
        refreshDashboard()
        if (key.startsWith("permission_")) return@OnCheckedChangeListener // Android shows its own dialog / settings screen
        val title = switchTitles[key] ?: return@OnCheckedChangeListener
        window.decorView.postDelayed({
            val on = liveSwitches[key]?.isChecked ?: checked  // refreshDashboard() has already corrected a refused switch
            toastState(title, on)
        }, 250)
    }

    private fun shortToast(text: String) = GlassToast.show(this, text)

    private fun toastState(title: String, on: Boolean) {
        GlassToast.show(this, (if (on) "✅ ВКЛЮЧЕНО: " else "⏸ ВЫКЛЮЧЕНО: ") + title)
    }

    private fun isAccessibilityEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabled.split(':').any { it.contains(packageName, true) }
    }

    private fun refreshDashboard() {
        if (!::logView.isInitialized) return
        val p = Brain.prefs(this)
        val states = mapOf(
            "always_listen" to p.getBoolean("always_listen", false),
            "share_screen_context" to p.getBoolean("share_screen_context", false),
            "share_screen_vision" to p.getBoolean("share_screen_vision", false),
            "overlay_enabled" to (p.getBoolean("overlay_enabled", true) && Settings.canDrawOverlays(this)),
            "bubble_enabled" to (p.getBoolean("bubble_enabled", false) && Settings.canDrawOverlays(this)),
            "neural_voice" to p.getBoolean("neural_voice", true),
            "live_voice" to p.getBoolean("live_voice", true),
            "live_energetic" to p.getBoolean("live_energetic", false),
            "permission_mic" to (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED),
            "permission_contacts" to (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED),
            "permission_a11y" to isAccessibilityEnabled(),
            "permission_overlay" to Settings.canDrawOverlays(this),
            "permission_notifications" to (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED),
            "permission_battery" to getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        )
        states.forEach { (key, value) ->
            liveSwitches[key]?.let { sw ->
                if (sw.isChecked != value) {
                    sw.setOnCheckedChangeListener(null)
                    sw.isChecked = value
                    sw.setOnCheckedChangeListener(switchListener(key))
                }
            }
        }
        findViewByTag(window.decorView, "service_state")?.let { view ->
            (view as? TextView)?.apply {
                text = if (JarvisService.running) "● Кумар работает" else "○ Кумар остановлен"
                setTextColor(if (JarvisService.running) Color.rgb(80, 220, 150) else muted)
            }
        }
    }

    private fun findViewByTag(view: View, value: String): View? {
        if (view.tag == value) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) findViewByTag(view.getChildAt(i), value)?.let { return it }
        return null
    }

    private fun requestRuntimePermission(permission: String, name: String) {
        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) { log("✅ $name уже разрешён."); return }
        log("⏳ Запрашиваю разрешение: $name…")
        requestPermissions(arrayOf(permission), REQUEST_RUNTIME_PERMISSION)
    }

    private fun openAccessibilitySettings() {
        log("⏳ Открываю специальные возможности. Найди Jarviss / Кумар и включи переключатель.")
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun openOverlaySettings() {
        if (Settings.canDrawOverlays(this)) { log("✅ Доступ «Поверх других окон» уже включён."); return }
        log("⏳ Открываю системное разрешение «Поверх других окон».")
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
    }

    private fun openBatterySettings() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) { log("✅ Ограничение батареи уже снято."); return }
        if (Build.VERSION.SDK_INT >= 23) startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        else startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }

    private fun showPermissionWizardIfNeeded() {
        val prefs = Brain.prefs(this)
        if (prefs.getBoolean("permission_wizard_seen", false) || permissionWizardRunning) return
        GlassDialog.Builder(this)
            .setTitle("Настройка Jarviss")
            .setMessage("Проверим разрешения, необходимые функциям Кумара. Для некоторых доступов Android откроет системные настройки. Ты можешь отказаться от любого разрешения.")
            .setCancelable(true)
            .setNegativeButton("Позже") { _, _ -> prefs.edit().putBoolean("permission_wizard_seen", true).apply(); log("Настройку разрешений можно пройти позже в разделе «Состояние разрешений».") }
            .setPositiveButton("Проверить и настроить") { _, _ -> permissionWizardRunning = true; permissionWizardStep = 0; runPermissionWizardStep() }
            .show()
    }

    private fun runPermissionWizardStep() {
        when (permissionWizardStep++) {
            0 -> {
                val missing = mutableListOf<String>()
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) missing.add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) missing.add(Manifest.permission.POST_NOTIFICATIONS)
                if (missing.isNotEmpty()) {
                    GlassDialog.Builder(this).setTitle("Разрешения Android")
                        .setMessage("Запросим доступ к микрофону и уведомлениям. Контакты и дополнительные доступы можно включить отдельно, когда они понадобятся.")
                        .setNegativeButton("Пропустить") { _, _ -> runPermissionWizardStep() }
                        .setPositiveButton("Запросить") { _, _ -> requestPermissions(missing.toTypedArray(), REQUEST_PERMISSION_WIZARD) }
                        .show()
                } else runPermissionWizardStep()
            }
            1 -> if (!isAccessibilityEnabled()) {
                GlassDialog.Builder(this).setTitle("Управление приложениями")
                    .setMessage("Чтобы Кумар мог нажимать кнопки, прокручивать экран, возвращаться назад и блокировать экран, включи службу специальных возможностей Jarviss. Android покажет системное предупреждение. Включай её только если доверяешь приложению.")
                    .setNegativeButton("Пропустить") { _, _ -> runPermissionWizardStep() }
                    .setPositiveButton("Открыть настройки") { _, _ -> openAccessibilitySettings() }
                    .show()
            } else runPermissionWizardStep()
            2 -> if (!Settings.canDrawOverlays(this)) {
                GlassDialog.Builder(this).setTitle("Плавающая кнопка и окна")
                    .setMessage("Для плавающей кнопки и карточек поверх других приложений нужно разрешение «Показывать поверх других приложений». Найди Jarviss и включи доступ.")
                    .setNegativeButton("Пропустить") { _, _ -> runPermissionWizardStep() }
                    .setPositiveButton("Открыть настройки") { _, _ -> openOverlaySettings() }
                    .show()
            } else runPermissionWizardStep()
            3 -> if (!getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) {
                GlassDialog.Builder(this).setTitle("Работа в фоне")
                    .setMessage("Некоторые телефоны останавливают помощника ради экономии батареи. Можно разрешить Jarviss работать без оптимизации. Это необязательно и немного увеличит расход батареи.")
                    .setNegativeButton("Оставить как есть") { _, _ -> runPermissionWizardStep() }
                    .setPositiveButton("Настроить") { _, _ -> openBatterySettings() }
                    .show()
            } else runPermissionWizardStep()
            else -> {
                permissionWizardRunning = false
                Brain.prefs(this).edit().putBoolean("permission_wizard_seen", true).apply()
                log("✅ Первичная проверка разрешений завершена.")
                refreshDashboard()
            }
        }
    }

    private fun consumeIncomingCallIntent(source: Intent?) {
        if (source?.getBooleanExtra(KumarFirebaseMessagingService.EXTRA_CALL_PUSH, false) == true) {
            skipLockOnce = true
            // Show over the lock screen only for an incoming call (never for normal launches).
            showOverLockScreen(true)
            openMessengerTab?.invoke()
            messengerView?.handleIncomingCallPush(source)
            return
        }
        if (source?.getBooleanExtra(KumarFirebaseMessagingService.EXTRA_MESSAGE_PUSH, false) == true) {
            openMessengerTab?.invoke()
            messengerView?.handleIncomingMessagePush(source)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_UNLOCK) {
            if (resultCode == Activity.RESULT_OK) { (lockView?.parent as? ViewGroup)?.removeView(lockView); lockView = null; leftAt = 0L }
            return
        }
        if (requestCode == KumarFeedView.REQUEST_PICK_FEED_MEDIA && resultCode == Activity.RESULT_OK) feedView?.onMediaPicked(data?.data)
        if (requestCode == MessengerView.REQUEST_PICK_IMAGE && resultCode == Activity.RESULT_OK) messengerView?.onImagePicked(data?.data)
        if (requestCode == MessengerView.REQUEST_PICK_VIDEO && resultCode == Activity.RESULT_OK) messengerView?.onVideoPicked(data?.data)
        if (requestCode == MessengerView.REQUEST_PICK_PROFILE_IMAGE) {
            if (resultCode == Activity.RESULT_OK) messengerView?.onProfileImagePicked(data?.data)
            else messengerView?.onProfileImagePickCancelled()
        }
        if (requestCode == MessengerView.REQUEST_PICK_PROFILE_COVER && resultCode == Activity.RESULT_OK) messengerView?.onProfileCoverPicked(data?.data)
        if (requestCode == MessengerView.REQUEST_PICK_PROFILE_MUSIC && resultCode == Activity.RESULT_OK) messengerView?.onProfileMusicPicked(data?.data)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeIncomingCallIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        KumarPushRegistration.sync(this)
        messengerView?.ensureKeyPublished()
        pendingApk?.let { file ->
            if (file.exists() && (android.os.Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls())) installApk(file)
        }
        if (::logView.isInitialized && !Auth.isLoggedIn(this)) showAuthGate()  // session ended (revoked or logged out)
        else if (Brain.prefs(this).getBoolean("always_listen", false) && !JarvisService.running &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            try { startForegroundService(Intent(this, JarvisService::class.java)) } catch (_: Exception) { }
        }
        if (::logView.isInitialized) {
            refreshDashboard()
            if (permissionWizardRunning) window.decorView.post { runPermissionWizardStep() }
            else if (Auth.isLoggedIn(this) && Brain.prefs(this).getBoolean("permission_wizard_seen", false))
                window.decorView.post { ensureLiveVoiceConsent { } }
        }
    }

    /** Кнопка «Говорить»: запускает помощника, если он не работает, и сразу слушает одну команду. */
    private fun talkNow() = ensureLiveVoiceConsent { talkNowAfterVoiceConsent() }

    private fun talkNowAfterVoiceConsent() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            log("Нужно разрешение на микрофон.")
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC_LISTEN_ONCE)
            return
        }
        val intent = Intent(this, JarvisService::class.java).setAction(JarvisService.ACTION_LISTEN)
        try {
            if (JarvisService.running) startService(intent) else startForegroundService(intent)
            log("✅ Команда прослушивания отправлена. Жду речь…")
            shortToast("🎙 Слушаю…")
        } catch (e: Exception) { log("❌ Не удалось запустить микрофон: ${e.message ?: "ошибка Android"}") }
    }

    private fun startKumarOrRequestPermission() = ensureLiveVoiceConsent { startKumarAfterVoiceConsent() }

    private fun startKumarAfterVoiceConsent() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            log("Нужно разрешение на микрофон. После подтверждения Кумар запустится автоматически.")
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC_START)
            return
        }
        try {
            startForegroundService(Intent(this, JarvisService::class.java))
            log("✅ Команда запуска отправлена. Проверяю состояние…")
            window.decorView.postDelayed({
                refreshDashboard()
                shortToast(if (JarvisService.running) "✅ Кумар запущен и работает" else "⚠ Кумар не запустился — смотри журнал")
            }, 700)
        } catch (e: Exception) { log("❌ Не удалось запустить Кумара: ${e.message ?: "ошибка Android"}") }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_MIC_START) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                log("Микрофон разрешён. Запускаю Кумара…")
                startForegroundService(Intent(this, JarvisService::class.java))
            } else {
                log("Разрешение на микрофон не выдано. Без него голосовое управление не работает.")
            }
        } else if (requestCode == REQUEST_GENERAL_PERMISSIONS) {
            val micGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            log(if (micGranted) "Разрешения проверены. Микрофон доступен." else "Микрофон не разрешён.")
        } else if (requestCode == REQUEST_MIC_TEXT_COMMAND) {
            val action = pendingTextCommandAction
            pendingTextCommandAction = null
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                action?.invoke()
            } else {
                log("Микрофон не разрешён. Текстовая команда не отправлена.")
                refreshDashboard()
            }
        } else if (requestCode == REQUEST_PERMISSION_WIZARD) {
            log("Ответ Android получен. Проверяю следующие разрешения…")
            window.decorView.post { runPermissionWizardStep() }
        } else if (requestCode == REQUEST_MIC_LISTEN_ONCE) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                val listenIntent = Intent(this, JarvisService::class.java).setAction(JarvisService.ACTION_LISTEN)
                if (JarvisService.running) startService(listenIntent) else startForegroundService(listenIntent)
                log("Микрофон разрешён. Слушаю одну команду…")
            } else log("Микрофон не разрешён. Голосовая команда не запущена.")
        } else if (requestCode == REQUEST_MIC_WAKE_WORD) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                Brain.prefs(this).edit().putBoolean("always_listen", true).apply()
                liveSwitches["always_listen"]?.isChecked = true
                log("Микрофон разрешён. Включаю активацию словом «Кумар».")
                startKumarOrRequestPermission()
            } else {
                Brain.prefs(this).edit().putBoolean("always_listen", false).apply()
                liveSwitches["always_listen"]?.isChecked = false
                log("Микрофон не разрешён. Активация словом осталась выключена.")
            }
        } else if (requestCode == REQUEST_RUNTIME_PERMISSION) {
            log("Ответ Android получен. Обновляю состояние функций…")
            refreshDashboard()
        }
    }

    private fun mark(ok: Boolean, okText: String, badText: String) = (if (ok) "✅ " else "❌ ") + (if (ok) okText else badText)

    /** Показывает в журнале, какие функции готовы, а что мешает им работать. */
    private fun runSelfTest() {
        log("— ПРОВЕРКА —")
        fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        log(mark(granted(Manifest.permission.RECORD_AUDIO), "Микрофон разрешён", "Микрофон: нажми «Разрешения»"))
        log(mark(android.speech.SpeechRecognizer.isRecognitionAvailable(this), "Распознавание речи доступно", "Нет службы распознавания речи (нужно приложение Google)"))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) log(mark(android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(this), "Локальное распознавание поддерживается Android", "Локальный распознаватель недоступен: будет использован системный режим"))
        val enabledList = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        val a11yOn = enabledList.contains(packageName)
        log(mark(KumarAccessibility.instance != null, "Спец. возможности работают (нажатия, прокрутка, назад/домой, блокировка)",
            if (a11yOn) "Спец. возможности включены, но не подключились: выключи и включи заново" else "Спец. возможности ВЫКЛЮЧЕНЫ: без них не работают нажатия, прокрутка, назад, домой, блокировка. Если Android не даёт включить: Настройки → Приложения → Jarviss → ⋮ → «Разрешить ограниченные настройки»"))
        log(mark(Settings.canDrawOverlays(this), "Окна поверх экрана разрешены", "Нет разрешения «поверх других окон»: не будет всплывающих окон и плавающей кнопки"))
        if (Build.VERSION.SDK_INT >= 33) log(mark(granted(Manifest.permission.POST_NOTIFICATIONS), "Уведомления разрешены", "Уведомления запрещены: не будет кнопки в шторке"))
        log(mark(granted(Manifest.permission.READ_CONTACTS), "Контакты доступны", "Контакты не разрешены: «позвони маме» не найдёт номер"))
        log("Звонки всегда открываются в системной звонилке: вызов подтверждаешь ты.")
        if (Build.VERSION.SDK_INT >= 31) log(mark(granted(Manifest.permission.BLUETOOTH_CONNECT), "Bluetooth: окно наушников доступно", "Bluetooth не разрешён: не будет окна с наушниками"))
        val pm = getSystemService(PowerManager::class.java)
        log(mark(pm.isIgnoringBatteryOptimizations(packageName), "Батарея не ограничивает Кумара", "Батарея может усыплять Кумара: нажми «Настройки батареи»"))
        log(mark(packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH), "Фонарик есть", "Фонарика нет"))
        log(mark(JarvisService.running, "Помощник запущен", "Помощник не запущен: нажми «Говорить»"))
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val appsCount = packageManager.queryIntentActivities(launcher, PackageManager.MATCH_ALL).size
        log(mark(appsCount > 0, "Список приложений виден ($appsCount)", "Список приложений пуст: «открой …» не заработает"))
        log(mark(Auth.isLoggedIn(this), "Вход выполнен: ${Auth.username(this)}", "Ты не вошёл: введи логин и пароль в настройках (или создай аккаунт)"))
        val base = (Brain.prefs(this).getString("url", "") ?: "").trim().trimEnd('/')
        Thread {
            val line = try {
                val c = java.net.URL(base).openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 6000
                c.readTimeout = 6000
                val code = c.responseCode
                c.disconnect()
                mark(code < 500, "Бот отвечает (HTTP $code)", "Бот недоступен (HTTP $code)")
            } catch (e: Exception) {
                "❌ Бот недоступен: ${e.message ?: "нет связи"}"
            }
            runOnUiThread { log(line); log("— КОНЕЦ ПРОВЕРКИ —") }
        }.start()
    }

    private fun accountText() = if (Auth.isLoggedIn(this)) "✅ Аккаунт: ${Auth.username(this)}" else "Ты не вошёл в аккаунт"

    /** Вход или регистрация: адрес сервера берётся из поля, запрос идёт в фоне. */
    private fun authenticate(register: Boolean) {
        val endpoint = url.text.toString().trim().trimEnd('/')
        if (!endpoint.startsWith("https://")) { log("Нужен адрес сервера с HTTPS."); return }
        val username = userField.text.toString()
        val password = passField.text.toString()
        val p = Brain.prefs(this)
        if (endpoint != (p.getString("url", "") ?: "")) { Auth.logout(this); p.edit().putString("url", endpoint).apply() }
        log(if (register) "⏳ Создаю аккаунт…" else "⏳ Вхожу…")
        Thread {
            val result = if (register) Auth.register(this, username, password) else Auth.login(this, username, password)
            runOnUiThread {
                log((if (result.ok) "✅ " else "❌ ") + result.message)
                if (result.ok) {
                    passField.setText("")
                    // Login happens after onResume on this screen, so register FCM immediately.
                    KumarPushRegistration.sync(this@MainActivity)
                }
                accountState.text = accountText()
            }
        }.start()
    }

    /** The on-screen journal is capped so a long session does not keep growing the text layout. */
    private fun log(s: String) {
        if (!::logView.isInitialized) return
        logView.append("\n$s")
        if (logView.length() > 8_000) logView.text = logView.text.toString().takeLast(6_000).substringAfter('\n')
    }

    private fun copyText(text: String) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Kumar", text))
        shortToast("Скопировано")
    }

    private var voicePreviewPlayer: android.media.MediaPlayer? = null
    private var voicePreviewGeneration = 0

    private var liveConsentShowing = false

    /** One-time informed model licence acceptance. Default selection remains
     * Live after acceptance; declining keeps the existing offline voice. */
    private fun ensureLiveVoiceConsent(force: Boolean = false, then: () -> Unit) {
        val prefs = Brain.prefs(this)
        if (!prefs.getBoolean("live_voice", true) || prefs.getBoolean(LocalPiperTts.LIVE_LICENSE_ACCEPTED, false) ||
            (!force && !prefs.getBoolean("neural_voice", true))) { then(); return }
        if (liveConsentShowing || isFinishing || isDestroyed) return
        val license = runCatching { assets.open("licences/supertonic-3.txt").bufferedReader().use { it.readText() } }.getOrNull()
        if (license.isNullOrBlank()) {
            shortToast("Лицензия модели недоступна. Используется предыдущий локальный голос.")
            then()
            return
        }
        liveConsentShowing = true
        val view = ScrollView(this).apply {
            addView(TextView(this@MainActivity).apply {
                setPadding(dp(18), dp(12), dp(18), dp(12))
                setTextIsSelectable(true)
                text = "Kumar Live использует модель Supertone Supertonic 3 (OpenRAIL-M). " +
                    "Модель скачается один раз (≈129 МБ) и будет синтезировать речь на устройстве. " +
                    "Используй её законно и соблюдай ограничения использования из лицензии ниже.\n\n" + license
            })
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Kumar Live · лицензия модели")
            .setView(view)
            .setPositiveButton("Принять и включить") { _, _ ->
                prefs.edit().putBoolean(LocalPiperTts.LIVE_LICENSE_ACCEPTED, true)
                    .putBoolean("live_voice", true).putBoolean("neural_voice", true).apply()
                liveConsentShowing = false
                refreshDashboard()
                then()
            }
            .setNegativeButton("Оставить Signature") { _, _ ->
                prefs.edit().putBoolean("live_voice", false).apply()
                liveConsentShowing = false
                refreshDashboard()
                then()
            }
            .setOnCancelListener {
                prefs.edit().putBoolean("live_voice", false).apply()
                liveConsentShowing = false
                refreshDashboard()
            }
            .show()
    }

    /** Explicit sample, independent of AI or the microphone. */
    private fun previewLocalVoice() = ensureLiveVoiceConsent(force = true) { previewLocalVoiceInternal() }

    private fun previewLocalVoiceInternal() {
        if (JarvisService.running) {
            startService(Intent(this, JarvisService::class.java).setAction(JarvisService.ACTION_PREVIEW_VOICE))
            return
        }
        val gen = ++voicePreviewGeneration
        voicePreviewPlayer?.release()
        voicePreviewPlayer = null
        val profile = LocalPiperTts.selected(this)
        shortToast(if (LocalPiperTts.isModelInstalled(this, profile)) "Готовлю образец…" else "Загружаю локальную модель…")
        LocalPiperTts.prepare(this, profile = profile, forceRetry = true,
            onProgress = { percent -> if (gen == voicePreviewGeneration && percent == 100) log("Локальная модель установлена.") }
        ) prepared@{ ok, error ->
            if (gen != voicePreviewGeneration || isFinishing || isDestroyed) return@prepared
            if (!ok) { shortToast("Голос пока недоступен: ${error.orEmpty().take(100)}"); return@prepared }
            LocalPiperTts.synthesize(this, JarvisService.VOICE_PREVIEW_TEXT, profile = profile, forceFresh = true) synthesized@{ file, synthError ->
                if (gen != voicePreviewGeneration || isFinishing || isDestroyed || JarvisService.running) return@synthesized
                if (file == null) { shortToast("Не удалось создать образец: ${synthError.orEmpty().take(100)}"); return@synthesized }
                try {
                    val player = android.media.MediaPlayer.create(this, android.net.Uri.fromFile(file))
                        ?: error("Плеер не открыл файл")
                    voicePreviewPlayer = player
                    player.setOnCompletionListener {
                        if (voicePreviewPlayer === player) voicePreviewPlayer = null
                        player.release()
                    }
                    player.start()
                } catch (_: Exception) {
                    voicePreviewPlayer?.release()
                    voicePreviewPlayer = null
                    shortToast("Не удалось воспроизвести локальный образец.")
                }
            }
        }
    }

    private var onReply: ((String) -> Unit)? = null

    override fun onDestroy() {
        voicePreviewGeneration++
        voicePreviewPlayer?.release()
        voicePreviewPlayer = null
        Bus.listener = null
        onReply = null
        permissionWizardRunning = false
        messengerView?.dispose()
        super.onDestroy()
    }
}
