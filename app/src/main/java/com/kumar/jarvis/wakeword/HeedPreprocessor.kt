package com.kumar.jarvis.wakeword

import kotlin.math.*

/**
 * Kotlin port of Heed's reference preprocessing contract:
 * causal 100 Hz Butterworth HPF + 50/60 Hz notches, 512 FFT,
 * 400-sample periodic Hann, 40 HTK mel bins, log-power and per-bin CMN.
 * Model input is channels-first [1, 40, 101].
 */
internal class HeedPreprocessor {
    companion object {
        const val SAMPLE_RATE = 16_000
        private const val WINDOW = 16_000
        private const val FFT = 512
        private const val HOP = 160
        private const val WIN = 400
        private const val MELS = 40
        private const val FRAMES = 101
        private const val BINS = 257
        private const val ENERGY_FLOOR = -55.0
        private val TARGET_PEAK = 10.0.pow(-3.0 / 20.0)
    }

    private data class Section(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double)
    private data class Stage(val sections: List<Section>, val zi: List<Pair<Double, Double>>) {
        val s1 = DoubleArray(sections.size)
        val s2 = DoubleArray(sections.size)
        var initialized = false
        fun process(x: DoubleArray) {
            if (x.isEmpty()) return
            if (!initialized) {
                val x0 = x[0]
                for (i in sections.indices) {
                    s1[i] = zi[i].first * x0
                    s2[i] = zi[i].second * x0
                }
                initialized = true
            }
            for (i in sections.indices) {
                val c = sections[i]
                var z1 = s1[i]
                var z2 = s2[i]
                for (n in x.indices) {
                    val v = x[n]
                    val y = c.b0 * v + z1
                    z1 = c.b1 * v + z2 - c.a1 * y
                    z2 = c.b2 * v - c.a2 * y
                    x[n] = y
                }
                s1[i] = z1
                s2[i] = z2
            }
        }
    }

    private val stages = listOf(
        Stage(listOf(
            Section(0.9042459858119793, -1.8084919716239587, 0.9042459858119793, -1.9243597360235134, 0.9258444923331056),
            Section(1.0, -2.0, 1.0, -1.935283933705594, 0.9367771186738887),
            Section(1.0, -2.0, 1.0, -1.9557989964479017, 0.9573080099893462),
            Section(1.0, -2.0, 1.0, -1.9832678076605255, 0.9847980149995752)
        ), listOf(
            -0.9042459858119207 to 0.9042459858119251,
            0.0 to 0.0, 0.0 to 0.0, 0.0 to 0.0
        )),
        Stage(listOf(Section(0.9996728578106041, -1.9989603227048798, 0.9996728578106046, -1.9989603227048796, 0.9993457156212082)),
            listOf(0.00032714218982763185 to 0.0003271421889648693)),
        Stage(listOf(Section(0.9996074550501642, -1.9986599884535616, 0.9996074550501639, -1.9986599884535616, 0.999214910100328)),
            listOf(0.0003925449500836464 to 0.0003925449495881815))
    )

    private val audio = FloatArray(WINDOW)
    private val melBuffer = FloatArray(MELS * FRAMES)
    private val output = FloatArray(MELS * FRAMES)
    private var filled = 0
    private var pendingSamples = 0
    private var initialized = false
    private var peakNormalizeGain = 1.0
    private val hann = DoubleArray(WIN) { 0.5 - 0.5 * cos(2.0 * PI * it / WIN) }
    private val melWeights = buildMelWeights()
    private val fftRe = DoubleArray(FFT)
    private val fftIm = DoubleArray(FFT)
    private val fftPower = DoubleArray(BINS)
    private val fftCos = DoubleArray(FFT / 2) { cos(-2.0 * PI * it / FFT) }
    private val fftSin = DoubleArray(FFT / 2) { sin(-2.0 * PI * it / FFT) }
    private val bitReverse = IntArray(FFT) { i -> Integer.reverse(i) ushr (32 - 9) }

    fun ingest(pcm: ShortArray, count: Int = pcm.size) {
        if (count <= 0) return
        val tmp = DoubleArray(count) { pcm[it].toDouble() / 32768.0 }
        stages.forEach { it.process(tmp) }
        if (count >= WINDOW) {
            for (i in 0 until WINDOW) audio[i] = tmp[count - WINDOW + i].toFloat()
            filled = WINDOW
        } else {
            System.arraycopy(audio, count, audio, 0, WINDOW - count)
            for (i in 0 until count) audio[WINDOW - count + i] = tmp[i].toFloat()
            filled = min(WINDOW, filled + count)
        }
        pendingSamples = min(WINDOW, pendingSamples + count)
    }

    fun energyPasses(): Boolean {
        if (filled < WINDOW) return false
        var sum = 0.0
        for (v in audio) sum += v.toDouble() * v
        val rms = sqrt(sum / WINDOW)
        val db = if (rms < 1e-9) -180.0 else 20.0 * log10(rms)
        return db >= ENERGY_FLOOR
    }

    fun features(): FloatArray {
        // The Heed training/export contract peak-normalizes each one-second
        // filtered window to -3 dBFS before log-mel extraction. Without this,
        // device microphone gain changes the feature distribution dramatically.
        var peak = 0.0
        for (sample in audio) peak = max(peak, abs(sample.toDouble()))
        peakNormalizeGain = if (peak > 1e-9) TARGET_PEAK / peak else 1.0

        val advance = min(FRAMES, pendingSamples / HOP)
        pendingSamples -= advance * HOP
        if (!initialized || advance >= FRAMES - 3) {
            for (frame in 0 until FRAMES) computeFrame(frame)
            initialized = true
        } else if (advance > 0) {
            for (mel in 0 until MELS) {
                val base = mel * FRAMES
                System.arraycopy(melBuffer, base + advance, melBuffer, base, FRAMES - advance)
            }
            computeFrame(0)
            computeFrame(1)
            val firstChanged = max(2, FRAMES - advance - 2)
            for (frame in firstChanged until FRAMES) computeFrame(frame)
        }
        for (mel in 0 until MELS) {
            val base = mel * FRAMES
            var mean = 0.0
            for (frame in 0 until FRAMES) mean += melBuffer[base + frame]
            mean /= FRAMES
            for (frame in 0 until FRAMES) output[base + frame] = (melBuffer[base + frame] - mean).toFloat()
        }
        return output
    }

    private fun computeFrame(frame: Int) {
        val re = fftRe
        val im = fftIm
        val power = fftPower
        val start = frame * HOP - FFT / 2
        for (n in 0 until FFT) {
            var idx = start + n
            if (idx < 0) idx = -idx
            else if (idx >= WINDOW) idx = 2 * (WINDOW - 1) - idx
            idx = idx.coerceIn(0, WINDOW - 1)
            val wIndex = n - (FFT - WIN) / 2
            re[n] = if (wIndex in 0 until WIN) audio[idx] * peakNormalizeGain * hann[wIndex] else 0.0
            im[n] = 0.0
        }
        fft(re, im)
        for (k in 0 until BINS) power[k] = re[k] * re[k] + im[k] * im[k]
        for (mel in 0 until MELS) {
            var acc = 0.0
            for (k in 0 until BINS) acc += melWeights[mel][k] * power[k]
            melBuffer[mel * FRAMES + frame] = ln(max(acc, 1e-9)).toFloat()
        }
    }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        for (i in 0 until FFT) {
            val j = bitReverse[i]
            if (j > i) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= FFT) {
            val half = len / 2
            val step = FFT / len
            var base = 0
            while (base < FFT) {
                var tw = 0
                for (k in 0 until half) {
                    val wr = fftCos[tw]
                    val wi = fftSin[tw]
                    val a = base + k
                    val b = a + half
                    val xr = re[b] * wr - im[b] * wi
                    val xi = re[b] * wi + im[b] * wr
                    re[b] = re[a] - xr
                    im[b] = im[a] - xi
                    re[a] += xr
                    im[a] += xi
                    tw += step
                }
                base += len
            }
            len = len shl 1
        }
    }

    private fun buildMelWeights(): Array<DoubleArray> {
        fun hzToMel(hz: Double) = 2595.0 * log10(1.0 + hz / 700.0)
        fun melToHz(mel: Double) = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)
        val lo = hzToMel(0.0)
        val hi = hzToMel(SAMPLE_RATE / 2.0)
        val points = DoubleArray(MELS + 2) { melToHz(lo + (hi - lo) * it / (MELS + 1)) }
        val weights = Array(MELS) { DoubleArray(BINS) }
        for (m in 0 until MELS) {
            val left = points[m]
            val center = points[m + 1]
            val right = points[m + 2]
            for (k in 0 until BINS) {
                val freq = SAMPLE_RATE * k.toDouble() / FFT
                val rising = (freq - left) / (center - left + 1e-9)
                val falling = (right - freq) / (right - center + 1e-9)
                weights[m][k] = max(0.0, min(rising, falling))
            }
        }
        return weights
    }
}
