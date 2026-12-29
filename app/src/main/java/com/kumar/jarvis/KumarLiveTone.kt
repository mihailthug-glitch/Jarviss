package com.kumar.jarvis

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min

/** Natural-profile finishing. Keep the model's real pitch and timing intact. */
internal object KumarLiveTone {
    const val VERSION = "kumar-live-v1"
    const val DEEP_SPEAKER = 8
    const val ENERGETIC_SPEAKER = 5
    const val STEPS = 8
    const val SPEED = 1.02f

    fun process(samples: FloatArray, sampleRate: Int): FloatArray {
        require(sampleRate in 8000..96000)
        if (samples.isEmpty()) return samples
        val out = FloatArray(samples.size)
        val pole = exp(-2.0 * Math.PI * 58.0 / sampleRate).toFloat()
        val lowAlpha = (1.0 - exp(-2.0 * Math.PI * 180.0 / sampleRate)).toFloat()
        val attack = (1.0 - exp(-1.0 / (.012 * sampleRate))).toFloat()
        val release = (1.0 - exp(-1.0 / (.11 * sampleRate))).toFloat()
        var prev = 0f
        var high = 0f
        var low = 0f
        var env = 0f
        var peak = 0f
        for (i in samples.indices) {
            val x = samples[i].takeIf { it.isFinite() } ?: 0f
            high = pole * (high + x - prev)
            prev = x
            low += lowAlpha * (high - low)
            val y = high + .12f * low
            val mag = abs(y)
            env += (if (mag > env) attack else release) * (mag - env)
            val gain = if (env > .42f) (.42f + (env - .42f) / 3f) / env else 1f
            out[i] = y * gain
            peak = maxOf(peak, abs(out[i]))
        }
        val scale = if (peak > .01f) min(2.4f, .86f / peak) else 1f
        val fade = (sampleRate * .004f).toInt().coerceAtLeast(1)
        for (i in out.indices) {
            val edge = min(1f, min(i.toFloat() / fade, (out.lastIndex - i).toFloat() / fade))
            out[i] = (out[i] * scale * edge).coerceIn(-.86f, .86f)
        }
        return out
    }

    /** Preserve punctuation; remove display-only Markdown, never rewrite words. */
    fun spokenText(text: String): String =
        text.replace("**", "").replace("__", "")
            .replace(Regex("""\r?\n+"""), " ")
            .replace(Regex("""\s+"""), " ").trim()
}
