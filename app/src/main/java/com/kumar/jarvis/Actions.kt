package com.kumar.jarvis

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.view.KeyEvent
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject

object Actions {
    private val aliases = mapOf(
        "ютуб" to "youtube", "телега" to "telegram", "телеграм" to "telegram", "телеграмм" to "telegram",
        "гугл" to "google", "хром" to "chrome", "камера" to "camera",
        "настройки" to "настройки", "ватсап" to "whatsapp", "вотсап" to "whatsapp",
        "инстаграм" to "instagram", "тикток" to "tiktok", "карты" to "maps",
        "музыка" to "music", "спотифай" to "spotify", "почта" to "gmail",
        "калькулятор" to "calculator", "галерея" to "gallery", "фото" to "photos",
        "вайбер" to "viber"
    )

    private fun launch(ctx: Context, i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val starter: Context = KumarAccessibility.instance ?: ctx
        if (Looper.myLooper() == Looper.getMainLooper()) {
            starter.startActivity(i)
            return
        }
        val latch = CountDownLatch(1)
        val failure = AtomicReference<Exception?>(null)
        Handler(Looper.getMainLooper()).post {
            try { starter.startActivity(i) } catch (e: Exception) { failure.set(e) }
            finally { latch.countDown() }
        }
        if (!latch.await(5, TimeUnit.SECONDS)) throw IllegalStateException("Android не подтвердил запуск приложения")
        failure.get()?.let { throw it }
    }

    /** Человеческое описание действия для окна диалога. */
    fun describe(a: JSONObject): String = when (a.optString("type")) {
        "open_app" -> "Открываю «${a.optString("name")}»"
        "call" -> "Открываю звонилку: ${a.optString("contact").ifBlank { a.optString("number") }}"
        "sms" -> "Готовлю SMS для ${a.optString("to")}"
        "open_chat" -> "Открываю чат в ${a.optString("app")}"
        "messenger_message" -> "Готовлю сообщение в ${a.optString("app")}"
        "messenger_call" -> "Открываю чат для звонка в ${a.optString("app")}"
        "alarm" -> "Ставлю будильник на %d:%02d".format(a.optInt("hour"), a.optInt("minute"))
        "timer" -> "Запускаю таймер на ${a.optInt("seconds", 60)} сек"
        "media" -> "Управляю музыкой: ${a.optString("command", "play_pause")}"
        "play_music" -> "Ищу трек «${a.optString("query")}»"
        "settings_panel" -> "Открываю настройки: ${a.optString("target")}"
        "app_info" -> "Открываю настройки приложения «${a.optString("name")}»"
        "maps_search" -> "Ищу на карте: ${a.optString("query")}"
        "share_text" -> "Открываю меню отправки текста"
        "volume" -> if (a.has("percent")) "Громкость: ${a.optInt("percent")}%" else if (a.has("delta")) "Меняю громкость на ${a.optInt("delta")}%" else "Меняю громкость"
        "flashlight" -> if (a.optBoolean("on", true)) "Включаю фонарик" else "Выключаю фонарик"
        "lock_screen" -> "Блокирую экран"
        "power_menu" -> "Открываю меню питания"
        "open_url" -> "Открываю ссылку"
        "search" -> "Ищу: ${a.optString("query")}"
        "click" -> "Нажимаю «${a.optString("text")}»"
        "long_press" -> "Удерживаю «${a.optString("text")}»"
        "swipe" -> "Свайп: ${a.optString("dir")}"
        "type" -> "Ввожу текст"
        "enter" -> "Нажимаю Enter"
        "scroll" -> if (a.optString("dir") == "up") "Листаю вверх" else "Листаю вниз"
        "back" -> "Назад"
        "home" -> "Домой"
        "recents" -> "Недавние приложения"
        "notifications" -> "Открываю шторку"
        "wait" -> "Жду"
        else -> "Выполняю команду"
    }

    private fun hasText(a: JSONObject, key: String, max: Int): Boolean {
        val value = a.optString(key).trim()
        return value.isNotEmpty() && value.length <= max
    }

    private fun isNumber(a: JSONObject, key: String): Boolean = a.opt(key) is Number

    private fun validPhone(value: String): Boolean {
        val phone = value.trim()
        return phone.length in 3..32 && phone.any { it.isDigit() } &&
            phone.all { it.isDigit() || it in "+(). -" }
    }

    private fun phoneFieldIsValid(a: JSONObject, key: String): Boolean {
        val value = a.optString(key).trim()
        return value.isEmpty() || (a.has(key) && validPhone(value))
    }

    /** Validate every model-produced action again on-device before touching Android APIs. */
    private fun isValidAction(a: JSONObject): Boolean {
        val type = a.optString("type")
        return when (type) {
            "open_app" -> hasText(a, "name", 80)
            "call" -> if (a.has("number") && a.optString("number").isNotBlank()) validPhone(a.optString("number"))
                else hasText(a, "contact", 80)
            "sms" -> hasText(a, "to", 80) && hasText(a, "text", 1000)
            "open_chat" -> hasText(a, "app", 20) && phoneFieldIsValid(a, "phone") &&
                (hasText(a, "contact", 80) || hasText(a, "phone", 32) || hasText(a, "username", 64))
            "messenger_message" -> hasText(a, "app", 20) && hasText(a, "text", 1000) && phoneFieldIsValid(a, "phone") &&
                (hasText(a, "contact", 80) || hasText(a, "phone", 32) || hasText(a, "username", 64))
            "messenger_call" -> hasText(a, "app", 20) && phoneFieldIsValid(a, "phone") &&
                (hasText(a, "contact", 80) || hasText(a, "phone", 32) || hasText(a, "username", 64))
            "alarm" -> isNumber(a, "hour") && a.optInt("hour") in 0..23 &&
                isNumber(a, "minute") && a.optInt("minute") in 0..59 &&
                (!a.has("label") || a.optString("label").length <= 100)
            "timer" -> isNumber(a, "seconds") && a.optLong("seconds") in 1L..86400L
            "media" -> a.optString("command", "play_pause") in setOf("play", "pause", "play_pause", "next", "previous")
            "play_music" -> hasText(a, "query", 200) && (!a.has("app") || a.optString("app").length <= 40)
            "settings_panel" -> a.optString("target") in setOf("internet", "wifi", "bluetooth", "nfc", "volume", "display", "location", "battery", "privacy", "security", "sound", "apps")
            "app_info" -> hasText(a, "name", 80)
            "maps_search" -> hasText(a, "query", 200)
            "share_text" -> hasText(a, "text", 2000) && (!a.has("subject") || a.optString("subject").length <= 120)
            "volume" -> when {
                a.has("percent") -> isNumber(a, "percent") && a.optInt("percent") in 0..100
                a.has("delta") -> isNumber(a, "delta") && a.optInt("delta") in -100..100
                else -> a.optString("dir", "up") in setOf("up", "down")
            }
            "flashlight" -> !a.has("on") || a.opt("on") is Boolean
            "lock_screen", "power_menu", "enter", "back", "home", "recents", "notifications" -> true
            "open_url" -> try {
                val uri = Uri.parse(a.optString("url"))
                uri.scheme == "https" && !uri.host.isNullOrBlank() && a.optString("url").length <= 2048
            } catch (_: Exception) { false }
            "search" -> hasText(a, "query", 200)
            "click", "long_press" -> hasText(a, "text", 100)
            "swipe" -> a.optString("dir") in setOf("up", "down", "left", "right")
            "type" -> hasText(a, "text", 1000)
            "scroll" -> a.optString("dir") in setOf("up", "down")
            "wait" -> isNumber(a, "ms") && a.optLong("ms") in 100L..5000L
            else -> false
        }
    }

    fun run(ctx: Context, a: JSONObject, showOverlay: Boolean = true): String {
        val type = a.optString("type")
        if (!isValidAction(a)) {
            Bus.log("Отклонено небезопасное или некорректное действие: $type")
            return "действие отклонено: некорректные параметры или неизвестная команда"
        }
        if (showOverlay) AssistantCard.action(ctx, describe(a))
        val result = runInternal(ctx, a, type)
        if (showOverlay) AssistantCard.action(ctx, describe(a) + " — " + result)
        return result
    }

    private fun runInternal(ctx: Context, a: JSONObject, type: String): String {
        return try {
            when (type) {
                "open_app" -> openApp(ctx, a.optString("name"))
                "call" -> call(ctx, a.optString("number"), a.optString("contact"))
                "sms" -> sms(ctx, a.optString("to"), a.optString("text"))
                "open_chat" -> openChat(ctx, a.optString("app"), a.optString("contact"), a.optString("phone"), a.optString("username"))
                "messenger_message" -> messengerMessage(ctx, a.optString("app"), a.optString("contact"), a.optString("phone"), a.optString("username"), a.optString("text"))
                "messenger_call" -> messengerCall(ctx, a.optString("app"), a.optString("contact"), a.optString("phone"), a.optString("username"))
                "alarm" -> {
                    val i = Intent(AlarmClock.ACTION_SET_ALARM)
                        .putExtra(AlarmClock.EXTRA_HOUR, a.optInt("hour"))
                        .putExtra(AlarmClock.EXTRA_MINUTES, a.optInt("minute"))
                        .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label"))
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    launch(ctx, i); "будильник поставлен"
                }
                "timer" -> {
                    val i = Intent(AlarmClock.ACTION_SET_TIMER)
                        .putExtra(AlarmClock.EXTRA_LENGTH, a.optInt("seconds", 60).coerceIn(1, 86400))
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    launch(ctx, i); "таймер запущен"
                }
                "media" -> media(ctx, a.optString("command", "play_pause"))
                "play_music" -> playMusic(ctx, a.optString("query"), a.optString("app"))
                "settings_panel" -> settingsPanel(ctx, a.optString("target"))
                "app_info" -> appInfo(ctx, a.optString("name"))
                "maps_search" -> mapsSearch(ctx, a.optString("query"))
                "share_text" -> shareText(ctx, a.optString("text"), a.optString("subject"))
                "flashlight" -> flashlight(ctx, a.optBoolean("on", true))
                "volume" -> volume(ctx, a)
                "lock_screen" -> needA11y { if (android.os.Build.VERSION.SDK_INT >= 28) it.global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) else false }
                "power_menu" -> needA11y { it.global(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG) }
                "open_url" -> {
                    val u = Uri.parse(a.optString("url"))
                    if (u.scheme != "https" || u.host.isNullOrBlank()) "ссылка заблокирована: разрешён только HTTPS"
                    else {
                        val view = Intent(Intent.ACTION_VIEW, u)
                        val host = u.host.orEmpty().lowercase()
                        if (host == "youtu.be" || host.endsWith("youtube.com")) {
                            val yt = "com.google.android.youtube"
                            if (ctx.packageManager.getLaunchIntentForPackage(yt) != null) view.setPackage(yt)
                        }
                        launch(ctx, view); "ссылка открыта"
                    }
                }
                "search" -> {
                    val q = Uri.encode(a.optString("query"))
                    launch(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$q"))); "поиск открыт"
                }
                "click" -> KumarAccessibility.instance?.clickResult(a.optString("text"))
                    ?: "сначала включи специальные возможности для Кумара в настройках Android"
                "long_press" -> KumarAccessibility.instance?.longPressResult(a.optString("text"))
                    ?: "сначала включи специальные возможности для Кумара в настройках Android"
                "swipe" -> needA11y { it.swipe(a.optString("dir")) }
                "type" -> KumarAccessibility.instance?.typeTextResult(a.optString("text"))
                    ?: "сначала включи специальные возможности для Кумара в настройках Android"
                "enter" -> needA11y { it.enter() }
                "scroll" -> needA11y { it.scroll(a.optString("dir") != "up") }
                "back" -> needA11y { it.global(AccessibilityService.GLOBAL_ACTION_BACK) }
                "home" -> needA11y { it.global(AccessibilityService.GLOBAL_ACTION_HOME) }
                "recents" -> needA11y { it.global(AccessibilityService.GLOBAL_ACTION_RECENTS) }
                "notifications" -> needA11y { it.global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS) }
                "wait" -> { Thread.sleep(a.optLong("ms", 1000).coerceIn(100, 5000)); "ожидание завершено" }
                else -> "неизвестное действие: $type"
            }
        } catch (e: Exception) { "ошибка $type: ${e.message ?: "неизвестная ошибка"}" }
    }

    private fun playMusic(ctx: Context, query: String, appRaw: String): String {
        val encoded = Uri.encode(query)
        val app = normalize(appRaw)
        val target = when (app) {
            "spotify", "спотифай" -> "com.spotify.music" to "https://open.spotify.com/search/$encoded"
            "soundcloud", "саундклауд" -> "com.soundcloud.android" to "https://soundcloud.com/search?q=$encoded"
            "youtube music", "ютуб музыка", "ютуб мьюзик" -> "com.google.android.apps.youtube.music" to "https://music.youtube.com/search?q=$encoded"
            "yandex music", "яндекс музыка" -> "ru.yandex.music" to "https://music.yandex.ru/search?text=$encoded"
            "youtube", "ютуб" -> "com.google.android.youtube" to "https://www.youtube.com/results?search_query=$encoded"
            else -> {
                val music = "com.google.android.apps.youtube.music"
                if (ctx.packageManager.getLaunchIntentForPackage(music) != null) music to "https://music.youtube.com/search?q=$encoded"
                else "com.google.android.youtube" to "https://www.youtube.com/results?search_query=$encoded"
            }
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target.second))
        if (ctx.packageManager.getLaunchIntentForPackage(target.first) != null) intent.setPackage(target.first)
        launch(ctx, intent)
        return "открыл поиск «$query». Выбери подходящий трек."
    }

    private fun settingsPanel(ctx: Context, target: String): String {
        val action = when (target) {
            "internet" -> if (android.os.Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIRELESS_SETTINGS
            "wifi" -> if (android.os.Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "nfc" -> if (android.os.Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_NFC else Settings.ACTION_NFC_SETTINGS
            "volume" -> if (android.os.Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_VOLUME else Settings.ACTION_SOUND_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "privacy" -> Settings.ACTION_PRIVACY_SETTINGS
            "security" -> Settings.ACTION_SECURITY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "apps" -> Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS
            else -> return "неизвестный раздел настроек"
        }
        launch(ctx, Intent(action))
        return "открыл настройки: $target"
    }

    private fun appInfo(ctx: Context, name: String): String {
        val found = findApp(ctx, name) ?: return "не нашёл приложение «$name»"
        val pkg = found.activityInfo.packageName
        launch(ctx, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
        return "открыл настройки приложения ${found.loadLabel(ctx.packageManager)}"
    }

    private fun mapsSearch(ctx: Context, query: String): String {
        val uri = Uri.parse("geo:0,0?q=${Uri.encode(query)}")
        val intent = Intent(Intent.ACTION_VIEW, uri)
        val maps = "com.google.android.apps.maps"
        if (ctx.packageManager.getLaunchIntentForPackage(maps) != null) intent.setPackage(maps)
        launch(ctx, intent)
        return "открыл поиск на карте: $query"
    }

    private fun shareText(ctx: Context, text: String, subject: String): String {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            if (subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
        }
        launch(ctx, Intent.createChooser(send, "Поделиться через"))
        return "открыл меню «Поделиться». Выбери приложение и сам подтверди отправку."
    }

    private fun needA11y(block: (KumarAccessibility) -> Boolean): String {
        val service = KumarAccessibility.instance ?: return "сначала включи специальные возможности для Кумара в настройках Android"
        return if (block(service)) "готово" else "действие не выполнено: элемент не найден или Android запретил действие"
    }

    private fun normalize(s: String) = s.lowercase().replace("ё", "е").trim()

    fun findApp(ctx: Context, nameRaw: String): android.content.pm.ResolveInfo? {
        val name = normalize(nameRaw)
        if (name.isBlank()) return null
        val wanted = normalize(aliases[name] ?: name)
        val pm = ctx.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, PackageManager.MATCH_ALL)
        val distinct = apps.distinctBy { it.activityInfo.packageName }
        val exact = distinct.filter { normalize(it.loadLabel(pm).toString()) == wanted || normalize(it.activityInfo.packageName) == wanted }
        if (exact.isNotEmpty()) return exact.singleOrNull()
        return distinct.filter { val label = normalize(it.loadLabel(pm).toString()); wanted.length >= 3 && label.contains(wanted) }.singleOrNull()
    }

    private fun openApp(ctx: Context, nameRaw: String): String {
        if (nameRaw.isBlank()) return "скажи название приложения"
        val found = findApp(ctx, nameRaw) ?: return "не нашёл приложение «$nameRaw». Проверь, что оно установлено."
        val intent = ctx.packageManager.getLaunchIntentForPackage(found.activityInfo.packageName) ?: return "Android не дал открыть «$nameRaw»"
        launch(ctx, intent)
        return "открыто: ${found.loadLabel(ctx.packageManager)}"
    }

    private fun flashlight(ctx: Context, on: Boolean): String {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return "на этом телефоне нет фонарика"
        cm.setTorchMode(id, on)
        return if (on) "фонарик включён" else "фонарик выключен"
    }

    private fun volume(ctx: Context, a: JSONObject): String {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val idx = when {
            a.has("percent") -> Math.round(a.optInt("percent").coerceIn(0, 100) * max / 100.0).toInt()
            a.has("delta") -> {
                val d = a.optInt("delta")
                var change = Math.round(d * max / 100.0).toInt()
                if (change == 0 && d != 0) change = if (d > 0) 1 else -1
                cur + change
            }
            else -> cur + (if (a.optString("dir", "up") == "down") -2 else 2)
        }.coerceIn(0, max)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, idx, AudioManager.FLAG_SHOW_UI)
        return "громкость ${Math.round(idx * 100.0 / max).toInt()}%"
    }

    private fun messengerPackage(app: String): String? = when (normalize(app)) {
        "whatsapp", "ватсап", "вотсап", "вацап" -> "com.whatsapp"
        "telegram", "телеграм", "телега" -> "org.telegram.messenger"
        "viber", "вайбер" -> "com.viber.voip"
        else -> null
    }

    private fun digits(phone: String) = phone.filter { it.isDigit() }

    /** Номер в международном формате (только цифры). Берём из контактов по имени, если модель номер не знает. */
    private fun e164(ctx: Context, raw: String): String {
        val d = raw.filter { it.isDigit() || it == '+' }
        if (d.startsWith("+")) return d.filter { it.isDigit() }
        val iso = try {
            val tm = ctx.getSystemService(android.telephony.TelephonyManager::class.java)
            (tm?.simCountryIso?.takeIf { it.isNotBlank() } ?: tm?.networkCountryIso.orEmpty()).uppercase()
        } catch (_: Exception) { "" }.ifBlank { java.util.Locale.getDefault().country }
        val f = try { android.telephony.PhoneNumberUtils.formatNumberToE164(d, iso) } catch (_: Exception) { null }
        return (f ?: d).filter { it.isDigit() }
    }

    private fun resolveNumber(ctx: Context, contact: String, phone: String): String {
        val given = digits(phone)
        if (given.isNotBlank()) return given
        if (contact.isBlank()) return ""
        return findNumber(ctx, contact)?.let { e164(ctx, it) } ?: ""
    }

    private fun chatUri(p: String, number: String, user: String, text: String?): Uri? {
        val t = if (text.isNullOrBlank()) "" else text
        return when (p) {
            "com.whatsapp" -> if (number.isNotBlank()) Uri.parse("https://wa.me/$number" + if (t.isNotEmpty()) "?text=${Uri.encode(t)}" else "") else null
            "org.telegram.messenger" -> {
                // Telegram supports prefilled UTF-8 drafts on both resolve links.
                val base = when {
                    user.isNotBlank() -> "tg://resolve?domain=${Uri.encode(user)}"
                    number.isNotBlank() -> "tg://resolve?phone=$number"
                    else -> return null
                }
                val draft = if (t.startsWith("@")) " $t" else t
                Uri.parse(base + if (draft.isNotEmpty()) "&text=${Uri.encode(draft)}" else "")
            }
            else -> if (number.isNotBlank()) Uri.parse("viber://chat?number=${Uri.encode("+$number")}") else null
        }
    }

    private fun openChat(ctx: Context, app: String, contact: String, phone: String, username: String): String {
        val p = messengerPackage(normalize(app)) ?: return "укажи мессенджер: WhatsApp, Telegram или Viber"
        val number = resolveNumber(ctx, contact, phone)
        val user = username.trim().removePrefix("@")
        val uri = chatUri(p, number, user, null)
            ?: return "не нашёл номер контакта «$contact»: проверь имя в контактах и доступ к контактам"
        return try {
            launch(ctx, Intent(Intent.ACTION_VIEW, uri).setPackage(p))
            "открываю чат в $app"
        } catch (_: Exception) {
            val i = ctx.packageManager.getLaunchIntentForPackage(p) ?: return "$app не установлен"
            launch(ctx, i); "открыл $app, но чат с $contact не открылся"
        }
    }

    /** Сообщения всегда только подготавливаются. Никакой флаг от модели не может нажать «Отправить». */
    private fun messengerMessage(ctx: Context, app: String, contact: String, phone: String, username: String, text: String): String {
        if (text.isBlank()) return "не услышал текст сообщения"
        val p = messengerPackage(normalize(app)) ?: return "укажи WhatsApp, Telegram или Viber"
        val number = resolveNumber(ctx, contact, phone)
        val user = username.trim().removePrefix("@")
        val uri = chatUri(p, number, user, text)
            ?: return "не нашёл номер или username контакта «$contact»: проверь контакт и разрешения"
        return try {
            launch(ctx, Intent(Intent.ACTION_VIEW, uri).setPackage(p))
            if (p == "com.whatsapp" || p == "org.telegram.messenger") "запрошено открытие чата с черновиком в $app. Проверь получателя и текст, отправь вручную."
            else "запрошено открытие чата в $app. Черновик через ссылку недоступен."
        } catch (_: Exception) {
            "не смог открыть $app: приложение не установлено или не поддерживает ссылку"
        }
    }

    /** Звонок в мессенджере только открывает чат. Нажатие кнопки вызова остаётся за человеком. */
    private fun messengerCall(ctx: Context, app: String, contact: String, phone: String, username: String): String {
        val opened = openChat(ctx, app, contact, phone, username)
        return if (opened.startsWith("открываю")) {
            "$opened. Чтобы позвонить, нажми кнопку вызова самостоятельно."
        } else opened
    }

    private fun media(ctx: Context, command: String): String {
        val key = when (normalize(command)) {
            "play", "включить", "старт" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause", "пауза", "стоп" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next", "следующая", "дальше" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "предыдущая", "назад" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        return "медиа-команда отправлена"
    }

    private fun findNumber(ctx: Context, name: String): String? {
        if (ctx.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val clean = name.trim()
        val tries = linkedSetOf(clean)
        if (clean.length > 3) tries.add(clean.dropLast(1))
        if (clean.length > 4) tries.add(clean.dropLast(2))
        for (q in tries) {
            val c = ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
                arrayOf("%$q%"), null
            ) ?: continue
            c.use {
                val numbers = linkedMapOf<String, String>()
                while (it.moveToNext()) {
                    val raw = it.getString(0) ?: continue
                    val normalized = e164(ctx, raw)
                    if (normalized.isNotBlank()) numbers[normalized] = raw
                    if (numbers.size > 1) return null
                }
                if (numbers.size == 1) return numbers.values.first()
            }
        }
        return null
    }

    private fun call(ctx: Context, number: String, contact: String): String {
        val num = if (number.isNotBlank()) number else findNumber(ctx, contact)
            ?: return "контакт не найден или не выдан доступ к контактам"
        val uri = Uri.parse("tel:" + Uri.encode(num))
        launch(ctx, Intent(Intent.ACTION_DIAL, uri))
        return "номер $num открыт в звонилке. Проверь контакт и нажми вызов самостоятельно."
    }

    private fun sms(ctx: Context, to: String, text: String): String {
        val num = if (to.firstOrNull()?.let { it.isDigit() || it == '+' } == true) to else findNumber(ctx, to)
            ?: return "контакт не найден или не выдан доступ к контактам"
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(num))).putExtra("sms_body", text)
        launch(ctx, i)
        return "сообщение подготовлено. Нажми «Отправить»."
    }
}
