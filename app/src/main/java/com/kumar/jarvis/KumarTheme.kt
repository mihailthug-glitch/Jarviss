package com.kumar.jarvis

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color

/** Colors of one theme. The only place where the app palette is defined. */
data class ThemeColors(
    val background: Int,
    val surface: Int,
    val card: Int,
    val primary: Int,
    val accent: Int,
    val text: Int,
    val muted: Int,
    val divider: Int,
)

/**
 * Central theme: Blood Glass or Pure Black, optionally adjusted by the cached remote config.
 * Screens read colors while they are built, so a theme change is applied with Activity.recreate().
 */
object KumarTheme {
    const val BLOOD = "blood"
    const val BLACK = "black"
    private const val KEY_THEME = "app_theme"
    private const val KEY_REDUCE_MOTION = "reduce_motion"

    val bloodGlass = ThemeColors(
        background = 0xFF09090D.toInt(), surface = 0xFF111116.toInt(), card = 0xFF17131B.toInt(),
        primary = 0xFFB5122B.toInt(), accent = 0xFFFF354F.toInt(), text = 0xFFFFFFFF.toInt(),
        muted = 0xFFA5A1AA.toInt(), divider = 0xFF29232D.toInt(),
    )
    val pureBlack = bloodGlass.copy(
        background = 0xFF000000.toInt(), surface = 0xFF0A0A0C.toInt(),
        card = 0xFF101013.toInt(), divider = 0xFF222226.toInt(),
    )

    @Volatile var colors: ThemeColors = bloodGlass
        private set
    @Volatile private var reduceMotion = false

    val background get() = colors.background
    val surface get() = colors.surface
    val card get() = colors.card
    val primary get() = colors.primary
    val accent get() = colors.accent
    val text get() = colors.text
    val muted get() = colors.muted
    val divider get() = colors.divider

    /** False when the user or the system asked for reduced motion. */
    val animationsEnabled: Boolean get() = !reduceMotion && ValueAnimator.areAnimatorsEnabled()

    fun alpha(color: Int, a: Int): Int = (color and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)

    fun current(ctx: Context): String = Brain.prefs(ctx).getString(KEY_THEME, BLOOD) ?: BLOOD

    fun isReduceMotion(ctx: Context): Boolean = Brain.prefs(ctx).getBoolean(KEY_REDUCE_MOTION, false)

    fun setTheme(ctx: Context, id: String) {
        Brain.prefs(ctx).edit().putString(KEY_THEME, id).apply()
        load(ctx)
    }

    fun setReduceMotion(ctx: Context, enabled: Boolean) {
        Brain.prefs(ctx).edit().putBoolean(KEY_REDUCE_MOTION, enabled).apply()
        load(ctx)
    }

    fun load(ctx: Context) {
        val id = current(ctx)
        val base = if (id == BLACK) pureBlack else bloodGlass
        // Remote colors style Blood Glass only; Pure Black always stays black.
        colors = if (id == BLACK) base else RemoteConfig.apply(base, RemoteConfig.cached(ctx))
        reduceMotion = isReduceMotion(ctx)
    }

    /** "#RRGGBB" only; anything else is ignored. */
    internal fun parseHex(value: String?): Int? {
        if (value == null || !Regex("^#[0-9A-Fa-f]{6}$").matches(value)) return null
        return (0xFF000000 or value.substring(1).toLong(16)).toInt()
    }

    internal fun luminance(color: Int): Double =
        (0.2126 * Color.red(color) + 0.7152 * Color.green(color) + 0.0722 * Color.blue(color)) / 255.0
}
