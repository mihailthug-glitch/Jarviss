package com.kumar.jarvis.wakeword

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class KumarMicroDetectorTest {
    @Test
    fun streamsThreeFeatureRowsAndAveragesTheConfiguredWindow() {
        val calls = AtomicInteger()
        val detector = KumarMicroDetector(
            KumarMicroTensors(
                stride = 3,
                inputScale = 0.101960785f,
                inputZeroPoint = -128,
                outputScale = 1f / 256f,
                outputZeroPoint = 0
            ),
            window = 2
        ) {
            calls.incrementAndGet()
            250
        }
        val frame = ShortArray(MicroFrontend.STEP)

        repeat(7) { assertEquals(0f, detector.accept(frame), 0.00001f) }
        val score = detector.accept(frame)

        assertEquals(2, calls.get())
        assertEquals(250f / 256f, score, 0.00001f)
    }
}
