package com.kumar.jarvis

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
    private const val MAX_BYTES = 32 * 1024
    private const val INTERVAL_MS = 6 * 3600_000L
    const val SCHEMA = 1

    /** Returns the config only if it is a supported JSON object. */
    internal fun parse(raw: String?): JSONObject? {
        if (raw.isNullOrBlank() || raw.length > MAX_BYTES) return null
        return try {
            JSONObject(raw).takeIf { it.optInt("schema", 0) == SCHEMA }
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

    fun flag(ctx: Context, name: String, fallback: Boolean): Boolean =
        cached(ctx)?.optJSONObject("features")?.optBoolean(name, fallback) ?: fallback

    /** Background refresh; new values take effect the next time the UI is built. */
    fun refresh(ctx: Context) {
        val app = ctx.applicationContext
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
                    if (parse(raw) != null) prefs.edit().putString(KEY_JSON, raw).apply()
                } finally { c.disconnect() }
            } catch (_: Exception) { }
        }.start()
    }
}
