package com.kumar.jarvis.wakeword

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class HeedPreprocessorTest {
    @Test
    fun silenceIsRejectedByEnergyGate() {
        val processor = HeedPreprocessor()
        repeat(10) { processor.ingest(ShortArray(1600)) }
        assertFalse(processor.energyPasses())
    }

    @Test
    fun speechLikeToneProducesFiniteCmnFeatures() {
        val processor = HeedPreprocessor()
        val pcm = ShortArray(16_000) { i ->
            (sin(2.0 * Math.PI * 220.0 * i / 16_000.0) * 5000.0).toInt().toShort()
        }
        processor.ingest(pcm)
        assertTrue(processor.energyPasses())
        val features = processor.features()
        assertEquals(40 * 101, features.size)
        assertTrue(features.all { it.isFinite() })
        for (mel in 0 until 40) {
            var mean = 0.0
            for (frame in 0 until 101) mean += features[mel * 101 + frame]
            assertEquals(0.0, mean / 101.0, 1e-4)
        }
    }

    /** Deterministic test signal; the same formula generated the reference values below. */
    private fun signal(scale: Double) = ShortArray(32_000) { i ->
        val x = (4000.0 * sin(2.0 * Math.PI * 220.0 * i / 16000.0) +
            2500.0 * sin(2.0 * Math.PI * 1250.0 * i / 16000.0 + 0.5 * sin(2.0 * Math.PI * 3.0 * i / 16000.0))) *
            (0.2 + 0.8 * Math.pow(sin(Math.PI * i / 16000.0), 2.0)) * scale
        x.toLong().toShort()
    }

    private fun streamedFeatures(scale: Double, chunk: Int): FloatArray {
        val processor = HeedPreprocessor()
        val pcm = signal(scale)
        var offset = 0
        var features = FloatArray(0)
        while (offset < pcm.size) {
            val n = minOf(chunk, pcm.size - offset)
            processor.ingest(pcm.copyOfRange(offset, offset + n))
            offset += n
            if (processor.energyPasses()) features = processor.features().copyOf()
        }
        return features
    }

    // Values from heed/audio.py (scipy sosfilt HPF + 50/60 Hz notches, peak_normalize, torch-equivalent log_mel + CMN).
    private val points = listOf(0 to 0, 3 to 10, 10 to 50, 20 to 100, 25 to 0, 39 to 100, 15 to 77, 30 to 33)
    private val referenceNormal = floatArrayOf(6.7163f, -1.2677f, 1.1032f, 9.3158f, 8.9602f, 6.5865f, 0.1266f, 0.1168f)
    private val referenceQuiet = floatArrayOf(6.6881f, -1.2744f, 1.3379f, 4.8861f, 3.4725f, 0.1247f, 0.1281f, -0.4645f)

    private fun assertMatches(expected: FloatArray, features: FloatArray) {
        assertEquals(40 * 101, features.size)
        points.forEachIndexed { k, (mel, frame) ->
            assertEquals("mel=$mel frame=$frame", expected[k].toDouble(), features[mel * 101 + frame].toDouble(), 0.01)
        }
    }

    @Test
    fun matchesHeedReferenceFeatures() = assertMatches(referenceNormal, streamedFeatures(1.0, 1600))

    @Test
    fun matchesReferenceForQuietMicrophone() = assertMatches(referenceQuiet, streamedFeatures(0.05, 1600))

    @Test
    fun incrementalCacheDoesNotDependOnChunking() {
        // Window gain changes between steps (the signal envelope grows); cached mel frames must not
        // keep an older gain, otherwise features differ with the audio chunk size.
        val a = streamedFeatures(1.0, 1600)
        val b = streamedFeatures(1.0, 3200)
        val c = streamedFeatures(1.0, 800)
        for (i in a.indices) {
            assertEquals(a[i].toDouble(), b[i].toDouble(), 0.01)
            assertEquals(a[i].toDouble(), c[i].toDouble(), 0.01)
        }
    }

    @Test
    fun outputTensorContainersAndSigmoid() {
        assertEquals(0.5f, HeedScore.probability(floatArrayOf(0f)), 1e-6f)
        assertEquals(0.5f, HeedScore.probability(arrayOf(floatArrayOf(0f))), 1e-6f)
        assertEquals(0.9526f, HeedScore.probability(floatArrayOf(3f)), 1e-3f)
        assertEquals(0.9526f, HeedScore.probability(arrayOf(floatArrayOf(3f))), 1e-3f)
        assertEquals(0.0474f, HeedScore.probability(floatArrayOf(-3f)), 1e-3f)
        // threshold in wake.json is a probability, so a logit of 0.35 (p=0.587) must not pass 0.588
        assertTrue(HeedScore.probability(floatArrayOf(0.35f)) < 0.588f)
    }
}
