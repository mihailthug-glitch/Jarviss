package com.kumar.jarvis

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject

object Actions {
    private val aliases = mapOf(
        "ютуб" to "youtube", "телега" to "telegram", "телеграм" to "telegram",
        "гугл" to "google", "хром" to "chrome", "камера" to "camera",
        "настройки" to "настройки", "ватсап" to "whatsapp", "вотсап" to "whatsapp",
        "инстаграм" to "instagram", "тикток" to "tiktok", "карты" to "maps",
        "музыка" to "music", "спотифай" to "spotify", "почта" to "gmail",
        "калькулятор" to "calculator", "галерея" to "gallery", "фото" to "photos"
    )

    // Start activities on Android's main thread. Voice commands are processed on a
    // worker thread; dispatching UI launches there can be unreliable on some devices.
    private fun launch(ctx: Context, i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (Looper.myLooper() == Looper.getMainLooper()) {
            ctx.startActivity(i)
            return
        }
        val latch = CountDownLatch(1)
        val failure = AtomicReference<Exception?>(null)
        Handler(Looper.getMainLooper()).post {
            try {
                ctx.startActivity(i)
            } catch (e: Exception) {
                failure.set(e)
            } finally {
                latch.countDown()
            }
        }
        if (!latch.await(5, TimeUnit.SECONDS)) {
            throw IllegalStateException("Android не подтвердил запуск приложения за 5 секунд")
        }
        failure.get()?.let { throw it }
    }

    fun run(ctx: Context, a: JSONObject): String {
        val type = a.optString("type")
        return try {
            when (type) {
                "open_app" -> openApp(ctx, a.optString("name"))
                "call" -> call(ctx, a.optString("number"), a.optString("contact"))
                "sms" -> sms(ctx, a.optString("to"), a.optString("text"))
                "alarm" -> {
                    val i = Intent(AlarmClock.ACTION_SET_ALARM)
                        .putExtra(AlarmClock.EXTRA_HOUR, a.optInt("hour"))
                        .putExtra(AlarmClock.EXTRA_MINUTES, a.optInt("minute"))
                        .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label"))
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    launch(ctx, i); "открыт экран создания будильника"
                }
                "timer" -> {
                    val i = Intent(AlarmClock.ACTION_SET_TIMER)
                        .putExtra(AlarmClock.EXTRA_LENGTH, a.optInt("seconds", 60).coerceIn(1, 86400))
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    launch(ctx, i); "открыт экран таймера"
                }
                "open_url" -> {
                    val u = Uri.parse(a.optString("url"))
                    if (u.scheme != "https" || u.host.isNullOrBlank()) "ссылка заблокирована: разрешён только HTTPS"
                    else { launch(ctx, Intent(Intent.ACTION_VIEW, u)); "ссылка открыта" }
                }
                "search" -> {
                    val q = Uri.encode(a.optString("query"))
                    launch(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$q"))); "поиск открыт"
                }
                "click" -> needA11y { it.click(a.optString("text")) }
                "type" -> needA11y { it.typeText(a.optString("text")) }
                "enter" -> needA11y { it.enter() }
                "scroll" -> needA11y { it.scroll(a.optString("dir") != "up") }
                "back" -> needA11y { it.global(AccessibilityService.GLOBAL_ACTION_BACK) }
                "home" -> needA11y { it.global(AccessibilityService.GLOBAL_ACTION_HOME) }
                "recents" -> needA11y { it.global(AccessibilityService.GLOBAL_ACTION_RECENTS) }
                "notifications" -> needA11y { it.global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS) }
                "wait" -> { Thread.sleep(a.optLong("ms", 1000).coerceIn(100, 5000)); "ожидание завершено" }
                else -> "неизвестное действие: $type"
            }
        } catch (e: Exception) {
            "ошибка $type: ${e.message ?: "неизвестная ошибка"}"
        }
    }

    private fun needA11y(block: (KumarAccessibility) -> Boolean): String {
        val service = KumarAccessibility.instance ?: return "сначала включи специальные возможности для Кумара в настройках Android"
        return if (block(service)) "готово" else "действие не выполнено: элемент не найден или Android запретил действие"
    }

    private fun normalize(s: String) = s.lowercase().replace("ё", "е").trim()

    private fun openApp(ctx: Context, nameRaw: String): String {
        val name = normalize(nameRaw)
        if (name.isBlank()) return "скажи название приложения"
        val wanted = normalize(aliases[name] ?: name)
        val pm = ctx.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, PackageManager.MATCH_ALL)
        val found = apps.firstOrNull { normalize(it.loadLabel(pm).toString()) == wanted }
            ?: apps.firstOrNull {
                val label = normalize(it.loadLabel(pm).toString())
                label.contains(wanted) || wanted.contains(label)
            }
            ?: apps.firstOrNull { normalize(it.activityInfo.packageName).contains(wanted.replace(" ", "")) }
            ?: return "не нашёл приложение «$nameRaw». Проверь, что оно установлено."
        val intent = pm.getLaunchIntentForPackage(found.activityInfo.packageName)
            ?: return "Android не дал открыть «$nameRaw»"
        launch(ctx, intent)
        return "команда запуска отправлена: ${found.loadLabel(pm)} (${found.activityInfo.packageName})"
    }

    private fun findNumber(ctx: Context, name: String): String? {
        if (ctx.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val c = ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
            arrayOf("%$name%"), null
        ) ?: return null
        c.use { if (it.moveToFirst()) return it.getString(0) }
        return null
    }

    private fun call(ctx: Context, number: String, contact: String): String {
        val num = if (number.isNotBlank()) number else findNumber(ctx, contact)
            ?: return "контакт не найден или не выдан доступ к контактам"
        launch(ctx, Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(num))))
        return "открыт номер $num. Вызов подтверди вручную."
    }

    private fun sms(ctx: Context, to: String, text: String): String {
        val num = if (to.firstOrNull()?.let { it.isDigit() || it == '+' } == true) to else findNumber(ctx, to)
            ?: return "контакт не найден или не выдан доступ к контактам"
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(num))).putExtra("sms_body", text)
        launch(ctx, i)
        return "сообщение подготовлено. Нажми «Отправить»."
    }
}