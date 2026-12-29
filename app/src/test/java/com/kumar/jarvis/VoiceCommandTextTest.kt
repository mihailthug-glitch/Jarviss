package com.kumar.jarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandTextTest {
    @Test fun complexGoalsNeverUseOfflineShortcut() {
        assertTrue(VoiceCommandText.useLocalFastPath("включи фонарик"))
        assertFalse(VoiceCommandText.useLocalFastPath("открой приложение и выбери двадцатую строку"))
        assertFalse(VoiceCommandText.useLocalFastPath("включи фонарик, если темно, и открой настройки"))
        assertFalse(VoiceCommandText.useLocalFastPath("найди в приложении третий контакт"))
    }

    @Test fun extractsRussianWakeWordCommand() {
        assertEquals("включи фонарик", VoiceCommandText.commandAfterWake("Кумар, включи фонарик"))
    }

    @Test fun acceptsCommonRecognitionVariants() {
        assertEquals("открой Telegram", VoiceCommandText.commandAfterWake("Кумер открой Telegram"))
        assertEquals("открой YouTube", VoiceCommandText.commandAfterWake("Комар, открой YouTube"))
        assertEquals("включи музыку", VoiceCommandText.commandAfterWake("Камар включи музыку"))
        assertEquals("поставь таймер", VoiceCommandText.commandAfterWake("Kumar, поставь таймер"))
        assertEquals("", VoiceCommandText.commandAfterWake("Кумарчик"))
    }


    @Test fun acceptsAllRequestedRussianWakeWordAliases() {
        val aliases = listOf("Кума", "Кум", "Кумер", "Комар", "Кумыс", "Комер", "Комерс")
        aliases.forEach { alias ->
            assertEquals("открой Telegram", VoiceCommandText.commandAfterWake("$alias, открой Telegram"))
            assertEquals("", VoiceCommandText.commandAfterWake(alias))
        }
    }

    @Test fun acceptsRequestedAliasesForStopCommands() {
        val aliases = listOf("Кума", "Кум", "Кумер", "Комар", "Кумыс", "Комер", "Комерс")
        aliases.forEach { alias ->
            assertTrue(VoiceCommandText.isStopCommand("$alias, стоп"))
        }
    }

    @Test fun doesNotMatchNewAliasesInsideOtherWords() {
        assertNull(VoiceCommandText.commandAfterWake("кумушка"))
        assertNull(VoiceCommandText.commandAfterWake("кумысный"))
        assertNull(VoiceCommandText.commandAfterWake("комерский"))
        assertNull(VoiceCommandText.commandAfterWake("закум"))
    }

    @Test fun doesNotMatchWakeWordInsideAnotherWord() {
        assertNull(VoiceCommandText.commandAfterWake("закумарить"))
        assertNull(VoiceCommandText.commandAfterWake("кумарский"))
    }

    @Test fun prefersCommandHypothesisOverBareWakeWord() {
        assertEquals("включи фонарик", VoiceCommandText.bestCommand(
            listOf("Кумар", "Кумар, включи фонарик"), wakeRequired = true
        ))
    }

    @Test fun manualListeningAcceptsCommandsWithoutWakeWord() {
        assertEquals("включи фонарик", VoiceCommandText.bestCommand(
            listOf("Кумар", "включи фонарик"), wakeRequired = false
        ))
        assertEquals("", VoiceCommandText.bestCommand(listOf("Кумар"), wakeRequired = true))
        assertEquals("включи фонарик", VoiceCommandText.bestCommand(
            listOf("Кумар", "включи фонарик"), wakeRequired = true
        ))
        assertNull(VoiceCommandText.bestCommand(listOf("включи фонарик"), wakeRequired = true))
    }

    @Test fun splitsCompoundCommands() {
        assertEquals(listOf("включи Ютуб", "включи там музыку кизару"),
            VoiceCommandText.splitCommands("включи Ютуб и включи там музыку кизару"))
        assertEquals(listOf("открой телеграм", "поставь таймер на 5 минут"),
            VoiceCommandText.splitCommands("открой телеграм, а потом поставь таймер на 5 минут"))
        assertEquals(listOf("включи Ютуб", "найди кизару"),
            VoiceCommandText.splitCommands("включи Ютуб и потом найди кизару"))
    }

    @Test fun splitsWhenRecognizerDropsConjunction() {
        assertEquals(listOf("включи ютуб", "включи там музыку кизару"),
            VoiceCommandText.splitCommands("включи ютуб включи там музыку кизару"))
    }

    @Test fun doesNotSplitInsideOneCommand() {
        assertEquals(listOf("найди кошки и собаки"), VoiceCommandText.splitCommands("найди кошки и собаки"))
        assertEquals(listOf("напиши маме привет и позвони мне"), VoiceCommandText.splitCommands("напиши маме привет и позвони мне"))
        assertEquals(listOf("включи фонарик"), VoiceCommandText.splitCommands("включи фонарик"))
    }

    @Test fun recognizesStopPhrases() {
        assertTrue(VoiceCommandText.isStopCommand("Кумар, стоп!"))
        assertTrue(VoiceCommandText.isStopCommand("хватит"))
        assertTrue(VoiceCommandText.isStopCommand("Кумер, остановись"))
        assertTrue(VoiceCommandText.isStopCommand("Комар, стоп"))
        assertTrue(VoiceCommandText.isStopCommand("Камар, хватит"))
        assertFalse(VoiceCommandText.isStopCommand("останови музыку"))
    }
}
