package com.kumar.jarvis

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class KumarLiveToneTest {
    @Test fun liveVoicePreservesTimingAndPitch() {
        val rate = 24000
        val input = FloatArray(rate) { i -> (0.25 * sin(2 * PI * 120 * i / rate)).toFloat() }
        val out = KumarLiveTone.process(input, rate)
        assertEquals(input.size, out.size)
        assertTrue(out.all { it.isFinite() && abs(it) <= .86001f })
        val crossings = (1 until out.size).count { out[it-1] < 0 && out[it] >= 0 }
        assertTrue(crossings in 118..122)
    }

    @Test fun noArtificialNoiseAndPunctuationSurvives() {
        assertTrue(KumarLiveTone.process(FloatArray(1000),24000).all { it == 0f })
        assertEquals("Ну что, бро? Кумар на связи!", KumarLiveTone.spokenText("**Ну что, бро?**\nКумар на связи!"))
        assertNotEquals(KumarLiveTone.DEEP_SPEAKER,KumarLiveTone.ENERGETIC_SPEAKER)
    }
}
