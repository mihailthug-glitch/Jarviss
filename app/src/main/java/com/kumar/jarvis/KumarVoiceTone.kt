package com.kumar.jarvis

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min

/**
 * Original Kumar voice profile: a small pitch/formant shift, warm low-mid
 * shelf, restrained presence, and soft compression. Linear-time CPU DSP,
 * no extra inference model or network, no artificial hiss or distortion loop.
 */
internal object KumarVoiceTone {
    const val VERSION = "kumar-baritone-v1"
    const val SYNTH_SPEED = 1.04f
    const val PITCH = 0.90f

    fun process(samples: FloatArray, sampleRate: Int): FloatArray {
        require(sampleRate in 8000..96000)
        if (samples.isEmpty()) return samples
        // Pitch down by about 1.8 semitones, compensated by the generation
        // speed above so the delivery remains natural, only slightly slower.
        val len = (samples.size / PITCH).toInt().coerceAtLeast(1)
        val out = FloatArray(len)
        val hpPole = exp(-2.0 * Math.PI * 62.0 / sampleRate).toFloat()
        val lowAlpha = (1.0 - exp(-2.0 * Math.PI * 175.0 / sampleRate)).toFloat()
        val presenceAlpha = (1.0 - exp(-2.0 * Math.PI * 2300.0 / sampleRate)).toFloat()
        val attack = (1.0 - exp(-1.0 / (0.012 * sampleRate))).toFloat()
        val release = (1.0 - exp(-1.0 / (0.12 * sampleRate))).toFloat()
        var prevIn = 0f
        var prevHigh = 0f
        var low = 0f
        var smoothPresence = 0f
        var envelope = 0f
        var peak = 0f
        for (i in out.indices) {
            val pos = i * PITCH
            val left = floor(pos).toInt().coerceIn(0, samples.lastIndex)
            val right = min(left + 1, samples.lastIndex)
            val frac = pos - left
            val a = samples[left].takeIf { it.isFinite() } ?: 0f
            val b = samples[right].takeIf { it.isFinite() } ?: 0f
            val x = a + (b - a) * frac
            val high = hpPole * (prevHigh + x - prevIn)
            prevIn = x
            prevHigh = high
            low += lowAlpha * (high - low)
            val body = high + 0.24f * low
            smoothPresence += presenceAlpha * (body - smoothPresence)
            val clear = body + 0.07f * (body - smoothPresence)
            val magnitude = abs(clear)
            envelope += (if (magnitude > envelope) attack else release) * (magnitude - envelope)
            val gain = if (envelope > 0.35f) (0.35f + (envelope - 0.35f) / 3f) / envelope else 1f
            val voiced = clear * gain * 1.12f
            val warm = voiced / (1f + 0.18f * abs(voiced))
            out[i] = warm
            peak = maxOf(peak, abs(warm))
        }
        // Never clip or amplify near-silence. Tiny edge fades avoid clicks.
        val scale = if (peak > 0.01f) min(1.15f, 0.90f / peak) else 1f
        val fade = (sampleRate * 0.006f).toInt().coerceAtLeast(1)
        for (i in out.indices) {
            val edge = min(1f, min(i.toFloat() / fade, (out.lastIndex - i).toFloat() / fade))
            out[i] = (out[i] * scale * edge).coerceIn(-0.90f, 0.90f)
        }
        return out
    }
}
