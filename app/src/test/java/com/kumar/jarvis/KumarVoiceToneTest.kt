package com.kumar.jarvis

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class KumarVoiceToneTest {
    @Test fun signatureLowersPitchAndPreservesFiniteBoundedAudio() {
        val rate = 22050
        val input = FloatArray(rate) { i -> (0.7 * sin(2 * PI * 120 * i / rate)).toFloat() }
        val out = KumarVoiceTone.process(input, rate)
        assertTrue(out.size > input.size)
        assertTrue(out.all { it.isFinite() && abs(it) <= 0.90001f })
        val crossings = (1 until out.size).count { out[it-1] < 0 && out[it] >= 0 }
        val freq = crossings.toDouble()*rate/out.size
        assertTrue("frequency $freq", freq in 104.0..112.0)
    }
    @Test fun silenceDoesNotCreateSoundOrNoise() {
        assertTrue(KumarVoiceTone.process(FloatArray(22050), 22050).all { it == 0f })
        assertTrue(KumarVoiceTone.process(floatArrayOf(), 22050).isEmpty())
    }
    @Test fun settingsAreDeterministicAndVersioned() {
        val signal = floatArrayOf(0f, .2f, -.3f, .1f, 0f)
        assertArrayEquals(KumarVoiceTone.process(signal, 22050), KumarVoiceTone.process(signal, 22050), 0f)
        assertTrue(KumarVoiceTone.VERSION.isNotBlank())
    }
}
