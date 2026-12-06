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
}
