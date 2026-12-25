package com.kumar.jarvis

import android.app.Activity
import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Kumar Live Update: data-only configuration (colors and feature flags) from the Kumar server.
 * Nothing from the response is ever executed. Contract: docs/remote-config.md.
 * A missing endpoint, a bad payload or no network leaves the built-in values in place.
 */
object RemoteConfig {
    private const val KEY_JSON = "remote_config_json"
    private const val KEY_CHECKED = "remote_config_checked_at"
    private const val MAX_BYTES = 64 * 1024
    private const val INTERVAL_MS = 30 * 60_000L
    const val SCHEMA = 1

    /** Returns the config only if it is a supported JSON object. */
    internal fun parse(raw: String?): JSONObject? {
        if (raw.isNullOrBlank() || raw.length > MAX_BYTES) return null
        return try {
            JSONObject(raw).takeIf {
                val version = it.optInt("schema", 0)
                version in 1..SCHEMA
            }
        } catch (_: Exception) { null }
    }

    fun cached(ctx: Context): JSONObject? = parse(Brain.prefs(ctx).getString(KEY_JSON, null))

    /** Accepts only colors that keep text readable: dark surfaces, not too dark or too light accents. */
    internal fun apply(base: ThemeColors, config: JSONObject?): ThemeColors {
        val theme = config?.optJSONObject("theme") ?: return base
        fun pick(name: String, fallback: Int, range: ClosedFloatingPointRange<Double>): Int {
            val color = KumarTheme.parseHex(theme.optString(name)) ?: return fallback
            return if (KumarTheme.luminance(color) in range) color else fallback
        }
        val dark = 0.0..0.2
        val vivid = 0.08..0.7
        return base.copy(
            background = pick("background", base.background, dark),
            surface = pick("surface", base.surface, dark),
            card = pick("card", base.card, dark),
            divider = pick("divider", base.divider, 0.0..0.35),
            primary = pick("primary", base.primary, vivid),
            accent = pick("accent", base.accent, vivid),
        )
    }

    /** Feature switches are data-only. Unknown keys always use the caller's safe default. */
    fun flag(ctx: Context, name: String, fallback: Boolean): Boolean =
        cached(ctx)?.optJSONObject("features")?.optBoolean(name, fallback) ?: fallback

    /** Remote copy can change without shipping a new APK. Empty or oversized values are ignored. */
    fun text(ctx: Context, section: String, key: String, fallback: String, maxLength: Int = 240): String {
        val value = cached(ctx)?.optJSONObject(section)?.optString(key).orEmpty()
        return value.takeIf { it.isNotBlank() && it.length <= maxLength } ?: fallback
    }

    fun number(ctx: Context, section: String, key: String, fallback: Int, range: IntRange): Int {
        val value = cached(ctx)?.optJSONObject(section)?.optInt(key, fallback) ?: fallback
        return value.coerceIn(range)
    }

    /** Remote assets are references only, never executable content. */
    fun assetUrl(ctx: Context, name: String): String {
        val value = cached(ctx)?.optJSONObject("resources")?.optString(name).orEmpty().trim()
        if (value.length !in 9..2048 || value.any { it.isISOControl() }) return ""
        return try {
            val uri = java.net.URI(value)
            if (uri.scheme == "https" && !uri.host.isNullOrBlank() &&
                uri.userInfo == null && uri.fragment == null) value else ""
        } catch (_: Exception) { "" }
    }

    fun revision(ctx: Context): Long = cached(ctx)?.optLong("revision", 0L)?.coerceAtLeast(0L) ?: 0L

    /** Background refresh. A newer palette is applied immediately when the caller is an Activity. */
    fun refresh(ctx: Context) {
        val app = ctx.applicationContext
        val activity = ctx as? Activity
        val prefs = Brain.prefs(app)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(KEY_CHECKED, 0L) < INTERVAL_MS) return
        prefs.edit().putLong(KEY_CHECKED, now).apply()
        val base = (prefs.getString("url", Brain.DEFAULT_SERVER_URL) ?: Brain.DEFAULT_SERVER_URL).trim().trimEnd('/')
        if (!base.startsWith("https://")) return
        Thread {
            try {
                val c = URL("$base/jarvis/config").openConnection() as HttpURLConnection
                try {
                    c.instanceFollowRedirects = false
                    c.connectTimeout = 5000
                    c.readTimeout = 7000
                    c.setRequestProperty("Accept", "application/json")
                    if (c.responseCode != 200) return@Thread
                    val out = java.io.ByteArrayOutputStream()
                    c.inputStream.use { input ->
                        val buf = ByteArray(4096)
                        while (out.size() <= MAX_BYTES) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                    }
                    val raw = String(out.toByteArray(), Charsets.UTF_8)
                    val parsed = parse(raw) ?: return@Thread
                    val oldRevision = cached(app)?.optLong("revision", 0L) ?: 0L
                    val newRevision = parsed.optLong("revision", 0L).coerceAtLeast(0L)
                    if (newRevision > oldRevision) {
                        prefs.edit().putString(KEY_JSON, raw).apply()
                        activity?.runOnUiThread {
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                KumarTheme.load(activity)
                                activity.recreate()
                            }
                        }
                    } else if (oldRevision == 0L && parsed.length() > 0) {
                        prefs.edit().putString(KEY_JSON, raw).apply()
                        activity?.runOnUiThread {
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                KumarTheme.load(activity)
                                activity.recreate()
                            }
                        }
                    }
                } finally { c.disconnect() }
            } catch (_: Exception) { }
        }.start()
    }
}
