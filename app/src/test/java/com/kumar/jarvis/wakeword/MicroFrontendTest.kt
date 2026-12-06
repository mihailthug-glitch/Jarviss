package com.kumar.jarvis.wakeword

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class MicroFrontendTest {
    @Test
    fun emitsFortyFeaturesAfterThreeTenMillisecondFrames() {
        val frontend = MicroFrontend()
        val frame = ShortArray(MicroFrontend.STEP)

        assertNull(frontend.accept(frame))
        assertNull(frontend.accept(frame))
        val features = frontend.accept(frame)

        assertNotNull(features)
        assertEquals(MicroFrontend.CHANNELS, features!!.size)
        assertEquals(40, features.size)
        assertEquals(true, features.all { it in 0..65535 })
    }

    @Test
    fun acceptsOffsetFramesWithoutChangingFeatureWidth() {
        val frontend = MicroFrontend()
        val source = ShortArray(MicroFrontend.STEP + 8)
        val features = frontend.accept(source, 8)
        assertNull(features)
        assertNotNull(frontend.accept(ShortArray(MicroFrontend.STEP)))
        assertEquals(MicroFrontend.CHANNELS, frontend.accept(ShortArray(MicroFrontend.STEP))!!.size)
    }
}
