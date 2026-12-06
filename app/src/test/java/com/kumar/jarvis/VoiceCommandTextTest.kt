package com.kumar.jarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandTextTest {
    @Test fun extractsRussianWakeWordCommand() {
        assertEquals("включи фонарик", VoiceCommandText.commandAfterWake("Кумар, включи фонарик"))
    }

    @Test fun acceptsCommonRecognitionVariants() {
        assertEquals("открой Telegram", VoiceCommandText.commandAfterWake("Кумер открой Telegram"))
        assertEquals("поставь таймер", VoiceCommandText.commandAfterWake("Kumar, поставь таймер"))
        assertEquals("", VoiceCommandText.commandAfterWake("Кумарчик"))
    }

    @Test fun doesNotMatchWakeWordInsideAnotherWord() {
        assertNull(VoiceCommandText.commandAfterWake("закумарить"))
        assertNull(VoiceCommandText.commandAfterWake("кумарский"))
    }

    @Test fun recognizesStopPhrases() {
        assertTrue(VoiceCommandText.isStopCommand("Кумар, стоп!"))
        assertTrue(VoiceCommandText.isStopCommand("хватит"))
        assertTrue(VoiceCommandText.isStopCommand("Кумер, остановись"))
        assertFalse(VoiceCommandText.isStopCommand("останови музыку"))
    }
}
