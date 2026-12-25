package com.kumar.jarvis

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/** Проверка новой версии в GitHub Releases. Tag build-signed-N совпадает с versionCode; старые build-N versionName тоже поддерживаются. */
object Updater {
    const val REPO = "mihailthug-glitch/Jarviss"
    data class Info(val build: Int, val apkUrl: String, val pageUrl: String, val notes: String)

    internal fun releaseBuildNumber(versionName: String?, versionCode: Int): Int =
        Regex("^build-(\\d+)$").find(versionName.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
            ?: versionCode

    fun currentBuild(ctx: Context): Int = try {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        val code = if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else @Suppress("DEPRECATION") pi.versionCode
        releaseBuildNumber(pi.versionName, code)
    } catch (_: Exception) { 0 }

    /** cb вызывается в главном потоке: (новая версия или null, текст ошибки или null). */
    fun check(ctx: Context, force: Boolean, cb: (Info?, String?) -> Unit) {
        val app = ctx.applicationContext
        val p = Brain.prefs(app)
        val now = System.currentTimeMillis()
        if (!force && now - p.getLong("update_checked_at", 0L) < 3 * 3600_000L) {
            // свежая проверка уже была — показываем сохранённый результат
            val b = p.getInt("update_build", 0)
            val u = p.getString("update_url", "") ?: ""
            if (b > currentBuild(app) && u.isNotBlank()) {
                post { cb(Info(b, u, p.getString("update_page", u) ?: u, p.getString("update_notes", "") ?: ""), null) }
            }
            return
        }
        Thread {
            var result: Info? = null
            var err: String? = null
            try {
                val c = URL("https://api.github.com/repos/$REPO/releases?per_page=15").openConnection() as HttpURLConnection
                c.connectTimeout = 6000; c.readTimeout = 8000
                c.setRequestProperty("Accept", "application/vnd.github+json")
                c.setRequestProperty("User-Agent", "KumarJarviss")
                if (c.responseCode != 200) err = "GitHub ответил ${c.responseCode}"
                else {
                    val arr = JSONArray(c.inputStream.use { String(it.readBytes(), Charsets.UTF_8) })
                    var best = -1
                    for (i in 0 until arr.length()) {
                        val r = arr.getJSONObject(i)
                        if (r.optBoolean("draft") || r.optBoolean("prerelease")) continue
                        val n = Regex("^build-signed-(\\d+)$").find(r.optString("tag_name"))?.groupValues?.get(1)?.toIntOrNull() ?: continue
                        if (n <= best) continue
                        val assets = r.optJSONArray("assets") ?: continue
                        var apk = ""
                        for (j in 0 until assets.length()) {
                            val a = assets.getJSONObject(j)
                            if (a.optString("name").endsWith(".apk")) { apk = a.optString("browser_download_url"); break }
                        }
                        if (apk.isBlank()) continue
                        best = n
                        result = Info(n, apk, r.optString("html_url", apk), r.optString("body", "").take(1800))
                    }
                }
                c.disconnect()
            } catch (e: Exception) { err = e.message ?: "нет связи" }
            val info = result
            p.edit().putLong("update_checked_at", now)
                .putInt("update_build", info?.build ?: 0)
                .putString("update_url", info?.apkUrl ?: "")
                .putString("update_page", info?.pageUrl ?: "")
                .putString("update_notes", info?.notes ?: "")
                .apply()
            post { cb(if (info != null && info.build > currentBuild(app)) info else null, err) }
        }.start()
    }

    /** Downloads the APK into the app cache; callbacks run on the main thread. */
    fun download(ctx: Context, info: Info, onProgress: (Int) -> Unit, done: (java.io.File?, String?) -> Unit) {
        val app = ctx.applicationContext
        Thread {
            var file: java.io.File? = null
            var err: String? = null
            try {
                val dir = java.io.File(app.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
                val out = java.io.File(dir, "Jarviss-${info.build}.apk")
                val c = URL(info.apkUrl).openConnection() as HttpURLConnection
                c.connectTimeout = 10000; c.readTimeout = 20000
                c.setRequestProperty("User-Agent", "KumarJarviss")
                if (c.responseCode != 200) throw IllegalStateException("Сервер ответил ${c.responseCode}")
                val total = c.contentLengthLong
                c.inputStream.use { input ->
                    out.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        var read = 0L
                        var last = -1
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            o.write(buf, 0, n)
                            read += n
                            if (total > 0) {
                                val pc = (read * 100 / total).toInt()
                                if (pc != last) { last = pc; post { onProgress(pc) } }
                            }
                        }
                    }
                }
                c.disconnect()
                if (out.length() < 1_000_000L) throw IllegalStateException("Файл загружен не полностью")
                file = out
            } catch (e: Exception) { err = e.message ?: "нет связи" }
            post { done(file, err) }
        }.start()
    }

    private fun post(r: () -> Unit) = Handler(Looper.getMainLooper()).post(r)
}
