package com.kumar.jarvis

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import org.json.JSONObject

object Actions {

    private val aliases = mapOf(
        "ютуб" to "youtube", "телега" to "telegram", "телеграм" to "telegram",
        "гугл" to "google", "хром" to "chrome", "камера" to "camera",
        "настройки" to "settings", "ватсап" to "whatsapp", "вотсап" to "whatsapp",
        "инстаграм" to "instagram", "тикток" to "tiktok", "карты" to "maps",
        "музыка" to "music", "спотифай" to "spotify", "почта" to "gmail",
        "калькулятор" to "calculator", "галерея" to "gallery", "фото" to "photos"
    )

    private fun launch(ctx: Context, i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        (KumarAccessibility.instance ?: ctx).startActivity(i)
    }

    /** Выполняет одно действие. Возвращает короткий результат для истории. */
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
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    launch(ctx, i); "alarm ok"
                }
                "timer" -> {
                    val i = Intent(AlarmClock.ACTION_SET_TIMER)
                        .putExtra(AlarmClock.EXTRA_LENGTH, a.optInt("seconds", 60))
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    launch(ctx, i); "timer ok"
                }
                "open_url" -> {
                    val u = Uri.parse(a.optString("url"))
                    if (u.scheme != "https") "ссылка заблокирована: разрешён только HTTPS"
                    else { launch(ctx, Intent(Intent.ACTION_VIEW, u)); "url ok" }
                }
                "search" -> {
                    val q = Uri.encode(a.optString("query"))
                    launch(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$q"))); "search ok"
                }
                "click" -> needA11y { it.click(a.optString("text")) }
                "type" -> needA11y { it.typeText(a.optString("text")) }
                "enter" -> needA11y { it.enter() }
                "scroll" -> needA11y { it.scroll(a.optString("dir") != "up") }
                "back" -> needA11y { it.global(AccessibilityService.GLOBAL_ACTION_BACK) }
                "home" -> needA11y { it.global(AccessibilityService.GLOBAL_ACTION_HOME) }
                "recents" -> needA11y { it.global(AccessibilityService.GLOBAL_ACTION_RECENTS) }
                "notifications" -> needA11y { it.global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS) }
                "wait" -> { Thread.sleep(a.optLong("ms", 1000).coerceIn(100, 5000)); "waited" }
                else -> "неизвестное действие: $type"
            }
        } catch (e: Exception) {
            "ошибка $type: ${e.message}"
        }
    }

    private fun needA11y(block: (KumarAccessibility) -> Boolean): String {
        val s = KumarAccessibility.instance ?: return "включи спец. возможности для Кумара"
        return if (block(s)) "ok" else "не получилось"
    }

    private fun openApp(ctx: Context, nameRaw: String): String {
        val name = nameRaw.trim().lowercase()
        if (name.isEmpty()) return "нет названия"
        val want = aliases[name] ?: name
        val pm = ctx.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(main, 0)
        val found = apps.firstOrNull { it.loadLabel(pm).toString().lowercase() == want }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(want) }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(name) }
            ?: apps.firstOrNull { it.activityInfo.packageName.lowercase().contains(want) }
            ?: return "приложение «$nameRaw» не найдено"
        val i = pm.getLaunchIntentForPackage(found.activityInfo.packageName) ?: return "не могу запустить"
        launch(ctx, i)
        Thread.sleep(1500)
        return "открыто ${found.loadLabel(pm)}"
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
            ?: return "контакт «$contact» не найден (или нет доступа к контактам)"
        val uri = Uri.parse("tel:" + Uri.encode(num))
        launch(ctx, Intent(Intent.ACTION_DIAL, uri))
        return "открыт номер $num. Вызов нужно подтвердить вручную."
    }

    private fun sms(ctx: Context, to: String, text: String): String {
        val num = if (to.firstOrNull()?.let { it.isDigit() || it == '+' } == true) to else findNumber(ctx, to)
            ?: return "контакт «$to» не найден"
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(num))).putExtra("sms_body", text)
        launch(ctx, i)
        return "SMS подготовлено для $num (нажми отправить)"
    }
}
