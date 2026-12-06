package com.kumar.jarvis

import android.content.Context
import org.json.JSONObject
import java.util.Calendar

/**
 * Быстрые команды, которые выполняются прямо на телефоне, без сервера и ИИ.
 * tryHandle возвращает: null — команда не распознана (отправить на сервер),
 * "" — выполнено молча, иначе — фраза для озвучки.
 */
object LocalCommands {

    private val units = mapOf(
        "один" to 1, "одну" to 1, "одна" to 1, "два" to 2, "две" to 2, "три" to 3, "четыре" to 4,
        "пять" to 5, "шесть" to 6, "семь" to 7, "восемь" to 8, "девять" to 9
    )
    private val teens = mapOf(
        "десять" to 10, "одиннадцать" to 11, "двенадцать" to 12, "тринадцать" to 13, "четырнадцать" to 14,
        "пятнадцать" to 15, "шестнадцать" to 16, "семнадцать" to 17, "восемнадцать" to 18, "девятнадцать" to 19
    )
    private val tens = mapOf("двадцать" to 20, "тридцать" to 30, "сорок" to 40, "пятьдесят" to 50, "шестьдесят" to 60)

    private val numberWords: List<Pair<String, Int>> by lazy {
        val list = mutableListOf<Pair<String, Int>>()
        for ((t, tv) in tens) for ((u, uv) in units) list.add("$t $u" to tv + uv)
        for ((w, v) in tens) list.add(w to v)
        for ((w, v) in teens) list.add(w to v)
        for ((w, v) in units) list.add(w to v)
        list.sortedByDescending { it.first.length }
    }

    private fun normalize(raw: String): String {
        var s = raw.lowercase().replace("ё", "е")
        s = s.replace(Regex("[^\\p{L}\\p{N}: ]"), " ")
        s = s.replace(Regex("\\s+"), " ").trim()
        for ((w, v) in numberWords) s = s.replace(Regex("(?<![\\p{L}])$w(?![\\p{L}])"), v.toString())
        return s
    }

    @Volatile var lastResult: String = ""
    @Volatile private var lastAppLabel: String = ""
    @Volatile private var lastAppAt: Long = 0L

    private class Pending(val until: Long, val run: () -> String)
    @Volatile private var pending: Pending? = null

    private fun act(ctx: Context, type: String, vararg kv: Pair<String, Any>): String {
        val o = JSONObject().put("type", type)
        for ((k, v) in kv) o.put(k, v)
        val r = Actions.run(ctx, o)
        Bus.log("→ $type: $r")
        lastResult = r
        return r
    }

    private fun failed(r: String) = listOf("не нашёл", "не найден", "ошибка", "сначала", "не выполнен", "не удалось", "нет фонарика", "не дал")
        .any { r.contains(it) }

    private fun result(r: String, ok: String) = if (failed(r)) r else ok

    fun tryHandle(ctx: Context, raw: String): String? {
        val t = normalize(raw)
        if (t.isBlank()) return null

        // --- память ---
        val rawT = raw.trim()
        Regex("^(кумар[, ]+)?(запомни пожалуйста|запомни|запиши)[, ]+(?:что[, ]*)?(.+)$", RegexOption.IGNORE_CASE).find(rawT)?.let { m ->
            val fact = m.groupValues[3].trim().trimEnd('.', '!', '?', ',')
            return if (Memory.addFact(ctx, fact)) "Запомнил" else "Не удалось сохранить: данные могут быть чувствительными или хранилище недоступно"
        }
        Regex("^(кумар[, ]+)?забудь(?:[, ]+|[, ]*)(.*)$", RegexOption.IGNORE_CASE).find(rawT)?.let { m ->
            val rawQuery = m.groupValues[2].trim()
            val q = rawQuery.trimEnd('.', '!', '?', ',')
            val normalized = q.lowercase().replace('ё', 'е')
            if (rawQuery.isNotBlank() && q.isBlank()) return "Не понял, что именно забыть"
            val all = rawQuery.isBlank() || normalized in setOf("все", "все записи", "все данные", "всю память")
            val target = if (normalized.startsWith("что ")) q.drop(4).trim() else q
            if (!all && target.isBlank()) return "Не понял, что именно забыть"
            val n = Memory.forget(ctx, if (all) "" else target)
            return when { n > 0 -> "Забыл"; n < 0 -> "Не удалось обновить память: хранилище недоступно"; else -> "Такого я и не помнил" }
        }
        if (Regex("(что ты (помнишь|знаешь) (обо мне|про меня)|что ты обо мне знаешь|покажи память)").containsMatchIn(t)) {
            return Memory.overview(ctx)
        }
        // --- режим шёпота ---
        if (Regex("(выключи|отключи|убери) (режим )?шепот|говори (нормально|громко|обычно)|шепот (выключи|отключи)").containsMatchIn(t)) {
            Brain.prefs(ctx).edit().putBoolean("whisper", false).apply(); return "Говорю как обычно"
        }
        if (Regex("(включи )?(режим )?шепота|шепчи|говори шепотом|говори тише|тихий режим").containsMatchIn(t)) {
            Brain.prefs(ctx).edit().putBoolean("whisper", true).apply(); return "Окей, тише"
        }
        if (Regex("^(стоп|хватит|замолчи|тихо|отмена)$").matches(t)) return ""

        // --- сообщения и звонки в мессенджерах ---
        pending?.let { pd ->
            val fresh = System.currentTimeMillis() < pd.until
            pending = null
            if (fresh) {
                if (Regex("^(да|давай|отправляй|отправь|ага|угу|ок|окей|конечно|шли|подтверждаю)$").matches(t)) return result(pd.run(), "Сообщение подготовлено. Проверь текст и отправь вручную.")
                if (Regex("^(нет|не надо|не отправляй|отмена|отставить|стоп)$").matches(t)) return "Отменил"
            }
        }
        val appRe = "(ватсап|вацап|вотсап|whatsapp|телеграм|телеграмм|телеге|телегу|телега|telegram|вайбер|вайбере|viber)"
        fun appName(w: String) = when {
            w.startsWith("ват") || w.startsWith("вац") || w.startsWith("вот") || w.startsWith("whats") -> "WhatsApp"
            w.startsWith("теле") || w.startsWith("tele") -> "Telegram"
            else -> "Viber"
        }
        val cleaned = rawT.replace(Regex("[,!?]"), " ").replace(Regex("\\s+"), " ").trim()
        val msgA = Regex("^(?:кумар )?(?:напиши|отправь|пошли|скажи)(?: сообщение)? (?:в |во |через |по )?$appRe (\\S+) (.+)$", RegexOption.IGNORE_CASE).find(cleaned)
        val msgB = Regex("^(?:кумар )?(?:напиши|отправь|пошли|скажи)(?: сообщение)? (\\S+) (?:в |во |через |по )$appRe (?:что |текст )?(.+)$", RegexOption.IGNORE_CASE).find(cleaned)
        val (mApp, mWho, mText) = when {
            msgA != null -> Triple(msgA.groupValues[1], msgA.groupValues[2], msgA.groupValues[3])
            msgB != null -> Triple(msgB.groupValues[2], msgB.groupValues[1], msgB.groupValues[3])
            else -> Triple("", "", "")
        }
        if (mApp.isNotEmpty()) {
            val app = appName(mApp.lowercase())
            val who = mWho.trim()
            val text = mText.trim().replaceFirstChar { it.uppercase() }
            pending = Pending(System.currentTimeMillis() + 25000L) {
                act(ctx, "messenger_message", "app" to app, "contact" to who, "text" to text)
            }
            return "Подготовить сообщение для $who в $app: «$text»? Скажи «да» или «нет»?"
        }
        val callA = Regex("^(?:кумар )?(?:позвони|набери|вызови|звони)(?: в| через| по)? $appRe (\\S+)$", RegexOption.IGNORE_CASE).find(cleaned)
        val callB = Regex("^(?:кумар )?(?:позвони|набери|вызови|звони) (\\S+) (?:в |во |через |по )$appRe$", RegexOption.IGNORE_CASE).find(cleaned)
        val callPair = when {
            callA != null -> callA.groupValues[1] to callA.groupValues[2]
            callB != null -> callB.groupValues[2] to callB.groupValues[1]
            else -> null
        }
        if (callPair != null) {
            val app = appName(callPair.first.lowercase())
            val who = callPair.second.trim()
            return result(act(ctx, "messenger_call", "app" to app, "contact" to who), "Открыл чат с $who в $app. Нажми кнопку вызова самостоятельно.")
        }
        val chatM = Regex("^(?:кумар )?(?:открой|покажи) чат (?:с |со )?(\\S+) (?:в |во )$appRe$", RegexOption.IGNORE_CASE).find(cleaned)
        if (chatM != null) {
            val app = appName(chatM.groupValues[2].lowercase()); val who = chatM.groupValues[1]
            return result(act(ctx, "open_chat", "app" to app, "contact" to who), "Открываю чат с $who")
        }

        // --- время ---
        if (Regex("(который час|сколько времени|сколько сейчас времени|скажи время|сколько время)").containsMatchIn(t)) {
            val c = Calendar.getInstance()
            return "Сейчас %d:%02d".format(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
        }

        // --- навигация (молча) ---
        if (Regex("^(назад|вернись|вернись назад|нажми назад)$").matches(t)) { act(ctx, "back"); return "" }
        if (Regex("^(домой|на главную|на главный экран|главный экран|домашний экран|нажми домой)$").matches(t)) { act(ctx, "home"); return "" }
        if (Regex("(недавние|последние|открытые) приложения").containsMatchIn(t)) { act(ctx, "recents"); return "" }
        if (Regex("^(открой |покажи |опусти )?(шторку|уведомления)$").matches(t)) { act(ctx, "notifications"); return "" }
        if (Regex("^(прокрути|прокрутить|листай|пролистай|скролль|скроль|свайпни)( экран| страницу| ленту)?( вниз| вверх| наверх| ниже| выше)?$").matches(t)) {
            val up = Regex("(вверх|наверх|выше)").containsMatchIn(t)
            act(ctx, "scroll", "dir" to (if (up) "up" else "down")); return ""
        }
        if (Regex("(заблокируй|заблокировать|выключи) экран").containsMatchIn(t)) {
            return result(act(ctx, "lock_screen"), "")
        }

        // --- медиа и звук ---
        if (Regex("^(пауза|поставь на паузу|останови (музыку|песню|трек|воспроизведение)|стоп музыка|выключи музыку)$").matches(t)) {
            act(ctx, "media", "command" to "pause"); return ""
        }
        if (Regex("^(продолжи|играй|включи музыку|воспроизведи|продолжи музыку|плей)$").matches(t)) {
            act(ctx, "media", "command" to "play"); return ""
        }
        if (Regex("^(дальше|следующий|следующая|следующий трек|следующая песня|следующую песню|переключи (трек|песню)|включи следующий трек)$").matches(t)) {
            act(ctx, "media", "command" to "next"); return ""
        }
        if (Regex("^(предыдущий|предыдущая|предыдущий трек|предыдущая песня|прошлая песня|прошлый трек|включи предыдущий трек)$").matches(t)) {
            act(ctx, "media", "command" to "previous"); return ""
        }
        // громкость в процентах
        Regex("(увеличь|прибавь|добавь|повысь|подними|убавь|уменьши|понизь|снизь|убери|громче|погромче|тише|потише)(?: громкость| звук)?(?: на)? (\\d{1,3})").find(t)?.let { mt ->
            val up = Regex("^(увеличь|прибавь|добавь|повысь|подними|громче|погромче)").containsMatchIn(mt.groupValues[1])
            val n = mt.groupValues[2].toInt().coerceIn(0, 100)
            return result(act(ctx, "volume", "delta" to (if (up) n else -n)), "").ifBlank { "Громкость " + (if (up) "плюс " else "минус ") + n }
        }
        Regex("(?:громкост\\w*|звук)(?: на| в| до)? (\\d{1,3})").find(t)?.let { mt ->
            val n = mt.groupValues[1].toInt().coerceIn(0, 100)
            return result(act(ctx, "volume", "percent" to n), "Громкость $n")
        }
        if (Regex("(громкост\\w*|звук)(?: на| в| до)? (максимум|максимальн\\w*|полную)").containsMatchIn(t)) {
            return result(act(ctx, "volume", "percent" to 100), "Громкость максимум")
        }
        if (Regex("(громкост\\w*|звук)(?: на| в| до)? (минимум|минимальн\\w*)|^без звука$").containsMatchIn(t)) {
            return result(act(ctx, "volume", "percent" to 0), "Громкость минимум")
        }
        if (Regex("^(громче|погромче|прибавь звук|прибавь громкость|увеличь громкость)$").matches(t)) {
            act(ctx, "volume", "dir" to "up"); return ""
        }
        if (Regex("^(тише|потише|убавь звук|убавь громкость|уменьши громкость)$").matches(t)) {
            act(ctx, "volume", "dir" to "down"); return ""
        }
        if (Regex("(включи|зажги|включить) (фонарик|фонарь)").containsMatchIn(t)) {
            return result(act(ctx, "flashlight", "on" to true), "Фонарик включён")
        }
        if (Regex("(выключи|погаси|выключить) (фонарик|фонарь)").containsMatchIn(t)) {
            return result(act(ctx, "flashlight", "on" to false), "Фонарик выключен")
        }

        // --- таймер ---
        if (t.contains("таймер")) {
            var sec = 0
            var found = false
            for (m in Regex("(\\d+)\\s*(секунд\\w*|сек\\w*|минут\\w*|мин\\w*|час\\w*)").findAll(t)) {
                val n = m.groupValues[1].toIntOrNull() ?: continue
                val u = m.groupValues[2]
                sec += when {
                    u.startsWith("сек") -> n
                    u.startsWith("мин") -> n * 60
                    else -> n * 3600
                }
                found = true
            }
            if (t.contains("полчаса")) { sec += 1800; found = true }
            if (found && sec in 1..86400) {
                val r = act(ctx, "timer", "seconds" to sec)
                val label = if (sec % 3600 == 0) "${sec / 3600} ч" else if (sec % 60 == 0) "${sec / 60} мин" else "$sec сек"
                return result(r, "Таймер на $label")
            }
        }

        // --- будильник ---
        if (t.contains("будильник") || t.contains("разбуди")) {
            if (!Regex("(отмени|удали|выключи|отключи)").containsMatchIn(t)) {
                var h = -1
                var m = 0
                val colon = Regex("(\\d{1,2}):(\\d{2})").find(t) ?: Regex("(?<!\\d)(\\d{1,2}) (\\d{2})(?!\\d)").find(t)
                if (colon != null) {
                    h = colon.groupValues[1].toInt(); m = colon.groupValues[2].toInt()
                } else {
                    val hh = Regex("(?:на|в) (\\d{1,2})(?!\\d)").find(t) ?: Regex("(\\d{1,2})\\s*(?:час\\w*|утра|вечера|дня|ночи)").find(t)
                    if (hh != null) h = hh.groupValues[1].toInt()
                }
                if (h in 0..23 && m in 0..59) {
                    if (h in 1..11 && Regex("(вечера|дня)").containsMatchIn(t)) h += 12
                    val r = act(ctx, "alarm", "hour" to h, "minute" to m)
                    return result(r, "Будильник на %d:%02d".format(h, m))
                }
            }
        }

        // --- звонок ---
        Regex("^(позвони|набери|вызови|позвонить)( на номер| номер)? (.+)$").find(t)?.let { mt ->
            val target = mt.groupValues[3].trim()
            val digits = target.replace(" ", "")
            return if (digits.length >= 5 && digits.all { it.isDigit() || it == '+' }) {
                result(act(ctx, "call", "number" to digits), "Номер открыт в звонилке. Проверь его и нажми вызов самостоятельно.")
            } else {
                val r = act(ctx, "call", "contact" to target)
                result(r, "Открыл звонилку для $target. Проверь контакт и нажми вызов самостоятельно.")
            }
        }

        // --- YouTube: «включи там музыку кизару» после открытия Ютуба ---
        val ytContext = t.contains("ютуб") || t.contains("youtube") ||
            (lastAppLabel.contains("youtube", true) && System.currentTimeMillis() - lastAppAt < 90_000L)
        if (ytContext) {
            Regex("^(?:включи|поставь|запусти|вруби|воспроизведи|найди|поищи|покажи|включить)(?: там| мне)?(?: в ютубе| на ютубе| в ютуб| на ютуб| в youtube)?(?: музыку| песню| песни| трек| видео| клип| композицию)?(?: в ютубе| на ютубе| в ютуб| на ютуб| в youtube)? (.+)$")
                .find(t)?.let { mt ->
                    val q = mt.groupValues[1].replace(Regex("\\s*(?:в|на) (?:ютубе|ютуб|youtube)$"), "").trim()
                    if (q.isNotBlank() && q != "ютуб" && q != "youtube") {
                        val r = act(ctx, "open_url", "url" to "https://www.youtube.com/results?search_query=" + android.net.Uri.encode(q))
                        return result(r, "Ищу на YouTube: $q")
                    }
                }
        }

        // --- поиск ---
        Regex("^(найди|загугли|поищи|погугли|найти)( в гугле| в интернете| в google)? (.+)$").find(t)?.let { mt ->
            val q = mt.groupValues[3].trim()
            if (q.isNotBlank()) { act(ctx, "search", "query" to q); return "Ищу: $q" }
        }

        // --- открыть приложение ---
        Regex("^(открой|открыть|запусти|запустить|включи|зайди в|зайди на|перейди в|перейди на) (приложение )?(.+)$").find(t)?.let { mt ->
            val name = mt.groupValues[3].trim()
            val app = Actions.findApp(ctx, name)
            if (app != null) {
                val r = act(ctx, "open_app", "name" to name)
                val label = app.loadLabel(ctx.packageManager).toString()
                lastAppLabel = label; lastAppAt = System.currentTimeMillis()
                return result(r, "Открываю $label")
            }
        }
        return null
    }
}
